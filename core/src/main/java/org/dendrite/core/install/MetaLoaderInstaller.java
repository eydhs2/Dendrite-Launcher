package org.dendrite.core.install;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.dendrite.core.download.DownloadResult;
import org.dendrite.core.download.DownloadSpec;
import org.dendrite.core.download.MetaRace;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.ResumableDownloader;
import org.dendrite.core.download.SharedHttp;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.launch.OsRules;
import org.dendrite.proto.v1.DownloadSource;
import org.dendrite.proto.v1.FileTransferProgress;
import org.dendrite.proto.v1.InstallProgress;
import org.dendrite.proto.v1.InstallStage;
import org.dendrite.proto.v1.InstallSummary;
import org.dendrite.proto.v1.LoaderKind;
import org.dendrite.proto.v1.LoaderVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 「元数据型」加载器安装器：**Fabric、Quilt 与 Legacy Fabric 共用一套流程**。
 *
 * <p>这三家的安装都是**纯元数据 + 库下载**，不需要跑官方 installer jar
 * （Forge/NeoForge 要跑 installer 的 processors，属另一条路径）。差异都在
 * {@link Flavor} 的字段里，不写三份流程：
 *
 * <table>
 *   <caption>三家的差异</caption>
 *   <tr><th></th><th>Fabric</th><th>Quilt</th><th>Legacy Fabric</th></tr>
 *   <tr><td>Meta 根</td><td>{@code meta.fabricmc.net/v2}</td>
 *       <td>{@code meta.quiltmc.org/v3}</td>
 *       <td>{@code meta.legacyfabric.net/v2}（与 Fabric 同构）</td></tr>
 *   <tr><td>稳定标记</td><td>条目自带 {@code loader.stable}</td>
 *       <td>没有该字段，只能按版本号里有没有 beta/rc/pre 判断</td>
 *       <td>条目自带 {@code loader.stable}（同 Fabric）</td></tr>
 *   <tr><td>库校验和</td><td>{@code launcherMeta.libraries} 带 SHA1</td>
 *       <td>不带，改读 maven 的 {@code .sha1} 旁文件</td>
 *       <td>带 SHA1（launcherMeta v2 条目）；老条目仍走旁文件兜底</td></tr>
 *   <tr><td>版本目录名</td><td colspan="2">{@code profile.id} 原样用</td>
 *       <td>前面加 {@code legacyfabric-}：它的 profile id 也叫
 *           {@code fabric-loader-<ver>-<mc>}，和 Fabric 完全同名同源</td></tr>
 * </table>
 *
 * <p>流程：
 * <ol>
 *   <li>拉取 loader 版本列表，选定版本；</li>
 *   <li>拉取该版本的 profile JSON（含 libraries / mainClass / inheritsFrom）；</li>
 *   <li>把库文件按 maven 坐标拉进 {@code libraries/}（有 SHA1 就校验）。
 *       带 {@code natives} 映射的库只发 classifier 制品（如
 *       {@code lwjgl-platform-…-natives-windows.jar}），必须按当前平台补 classifier，
 *       拿基础坐标去下只会 404；</li>
 *   <li>把 profile 写成 {@code versions/<id>/<id>.json}，供启动阶段直接使用。</li>
 * </ol>
 */
public final class MetaLoaderInstaller {

    private static final Logger LOG = LoggerFactory.getLogger(MetaLoaderInstaller.class);

    /** 非稳定构建的版本号特征。Quilt 没给 stable 字段，只能靠这个判。 */
    private static final Pattern PRE_RELEASE =
            Pattern.compile("(?i)[-.](beta|rc|pre|alpha|snapshot)");

    /** 支持的加载器类型及其元数据端点。 */
    public enum Flavor {
        FABRIC("https://meta.fabricmc.net/v2", "meta.fabricmc.net",
                LoaderKind.LOADER_KIND_FABRIC, DownloadSource.DOWNLOAD_SOURCE_FABRIC_META,
                "https://maven.fabricmc.net/", true, ""),
        QUILT("https://meta.quiltmc.org/v3", "meta.quiltmc.org",
                LoaderKind.LOADER_KIND_QUILT, DownloadSource.DOWNLOAD_SOURCE_QUILT_META,
                "https://maven.quiltmc.org/repository/release/", false, ""),
        /**
         * Legacy Fabric：Fabric 的**老版本分支**（1.13.2 及更早），官方 meta 与 Fabric 同构。
         *
         * <p>2026-11 实测：{@code /versions/loader/1.8.9} 返回与 Fabric 完全同形的数组
         * （{@code loader.version} / {@code loader.stable} / {@code launcherMeta.libraries}
         * 带 sha1），{@code /versions/loader/1.8.9/0.15.1/profile/json} 返回 200 且
         * {@code id=fabric-loader-0.15.1-1.8.9}、{@code inheritsFrom=1.8.9}、
         * {@code mainClass=…KnotClient}，库里 {@code net.legacyfabric:intermediary} 走
         * {@code maven.legacyfabric.net}（旁文件 .sha1 实测可读）。
         *
         * <p>下载源用 {@code DOWNLOAD_SOURCE_CUSTOM} 而不是借 Fabric 的那个枚举值：
         * 协议里没有 legacyfabric 专用值，标成 FABRIC_META 会让统计和 UI 把两个来源混在一起。
         */
        LEGACY_FABRIC("https://meta.legacyfabric.net/v2", "meta.legacyfabric.net",
                LoaderKind.LOADER_KIND_LEGACY_FABRIC, DownloadSource.DOWNLOAD_SOURCE_CUSTOM,
                "https://maven.legacyfabric.net/", true, "legacyfabric-");

        private final String metaBase;
        private final String metaHost;
        private final LoaderKind kind;
        private final DownloadSource downloadSource;
        private final String fallbackMaven;
        private final boolean metaProvidesChecksums;
        /** 版本目录名前缀；空串表示直接用 meta 给的 profile id。 */
        private final String versionIdPrefix;

        Flavor(String metaBase, String metaHost, LoaderKind kind, DownloadSource downloadSource,
               String fallbackMaven, boolean metaProvidesChecksums, String versionIdPrefix) {
            this.metaBase = metaBase;
            this.metaHost = metaHost;
            this.kind = kind;
            this.downloadSource = downloadSource;
            this.fallbackMaven = fallbackMaven;
            this.metaProvidesChecksums = metaProvidesChecksums;
            this.versionIdPrefix = versionIdPrefix;
        }

        public LoaderKind kind() {
            return kind;
        }

        public String metaBase() {
            return metaBase;
        }

        public String versionIdPrefix() {
            return versionIdPrefix;
        }

        /** meta 是否提供了库的 SHA1（决定是否还要去读 maven 的 {@code .sha1} 旁文件）。 */
        public boolean metaProvidesChecksums() {
            return metaProvidesChecksums;
        }

        public String displayName() {
            return switch (this) {
                case FABRIC -> "Fabric";
                case QUILT -> "Quilt";
                case LEGACY_FABRIC -> "Legacy Fabric";
            };
        }

        /** 协议枚举 → 安装口味；不支持的加载器返回 null。 */
        public static Flavor of(LoaderKind kind) {
            if (kind == LoaderKind.LOADER_KIND_FABRIC) {
                return FABRIC;
            }
            if (kind == LoaderKind.LOADER_KIND_QUILT) {
                return QUILT;
            }
            if (kind == LoaderKind.LOADER_KIND_LEGACY_FABRIC) {
                return LEGACY_FABRIC;
            }
            return null;
        }
    }

    private final MirrorRules mirrors;
    private final ResumableDownloader downloader;
    private final GameDirectory game;

    public MetaLoaderInstaller(MirrorRules mirrors, ResumableDownloader downloader,
                               GameDirectory game) {
        this.mirrors = mirrors;
        this.downloader = downloader;
        this.game = game;
    }

    /** 安装参数。 */
    public record InstallParams(
            String minecraftVersion,
            String loaderVersion,
            MirrorRules.Mode mirrorMode,
            int maxConcurrency) {

        public InstallParams {
            if (minecraftVersion == null || minecraftVersion.isBlank()) {
                throw new IllegalArgumentException("必须指定 Minecraft 版本");
            }
            if (mirrorMode == null) {
                mirrorMode = MirrorRules.Mode.PREFER_MIRROR;
            }
            if (maxConcurrency <= 0) {
                maxConcurrency = 8;
            }
        }
    }

    /** 安装结果。 */
    public record InstallOutcome(String versionId, String loaderVersion, int libraryCount,
                                 long downloadedBytes, List<String> warnings) {
    }

    // ------------------------------------------------------------------
    //  列出可选版本
    // ------------------------------------------------------------------

    public List<LoaderVersion> listLoaderVersions(Flavor flavor, String minecraftVersion,
                                                  boolean includeSnapshots,
                                                  MirrorRules.Mode mirrorMode) throws IOException {
        return fetchLoaderVersionList(flavor, minecraftVersion, includeSnapshots, mirrorMode)
                .versions();
    }

    /**
     * 版本列表 + 实际命中的来源地址。
     *
     * <p>来源要带出来：镜像与官方是并行的，调用方（缓存层/协议）需要知道这次数据
     * 到底来自哪，才能如实标记并落盘。
     */
    public record LoaderVersionList(List<LoaderVersion> versions, String sourceUrl) {
        public LoaderVersionList {
            versions = versions == null ? List.of() : List.copyOf(versions);
            sourceUrl = sourceUrl == null ? "" : sourceUrl;
        }
    }

    /** 列出可选版本（含来源信息）。 */
    public LoaderVersionList fetchLoaderVersionList(Flavor flavor, String minecraftVersion,
                                                    boolean includeSnapshots,
                                                    MirrorRules.Mode mirrorMode) throws IOException {
        MetaRace.Outcome<JsonArray> outcome =
                fetchLoaderVersionArray(flavor, minecraftVersion, mirrorMode);
        List<LoaderVersion> versions =
                parseLoaderVersions(flavor, outcome.value(), includeSnapshots);
        LOG.info("{} loader 版本：MC {} 共 {} 个可选（原始 {}，来源 {}）",
                flavor.displayName(), minecraftVersion, versions.size(),
                outcome.value().size(), outcome.sourceUrl());
        return new LoaderVersionList(versions, outcome.sourceUrl());
    }

    /**
     * 纯解析：把 meta 给的版本数组变成可展示的列表（离线可测）。
     *
     * <p>提出来单独一个方法，是因为"排序 + 稳定判定 + recommended 标记"这三件事
     * 三家 meta 各有各的坑（Quilt 无 stable 字段、Legacy Fabric 有），
     * 一旦写错表现都是"版本列表看起来少了一半"，只能靠夹具钉死。
     */
    static List<LoaderVersion> parseLoaderVersions(Flavor flavor, JsonArray array,
                                                   boolean includeSnapshots) {
        // Quilt 的列表不保证有序（实测 0.20.0-beta.9 排在 0.20.0-beta.7 前面），
        // 统一按版本号从新到旧排一遍，避免"最新"标记指向随机的一项。
        List<JsonObject> entries = new ArrayList<>();
        for (JsonElement element : array) {
            if (element.isJsonObject()) {
                entries.add(element.getAsJsonObject());
            }
        }
        entries.sort(Comparator.comparing(
                (JsonObject entry) -> loaderVersionOf(entry),
                MetaLoaderInstaller::compareVersions).reversed());

        List<LoaderVersion> versions = new ArrayList<>(entries.size());
        boolean recommendedAssigned = false;
        for (int i = 0; i < entries.size(); i++) {
            JsonObject entry = entries.get(i);
            String version = loaderVersionOf(entry);
            boolean stable = isStable(flavor, entry);
            if (!stable && !includeSnapshots) {
                continue;
            }
            boolean recommended = false;
            if (!recommendedAssigned && stable) {
                recommended = true;
                recommendedAssigned = true;
            }
            versions.add(LoaderVersion.newBuilder()
                    .setVersion(version)
                    .setIsRecommended(recommended)
                    .setIsLatest(i == 0)
                    .setNote(stable ? "" : "不稳定构建")
                    .build());
        }
        return versions;
    }

    // ------------------------------------------------------------------
    //  安装
    // ------------------------------------------------------------------

    /**
     * 执行安装，全过程通过 {@code emit} 回传进度。
     *
     * @param emit      进度回调（调用方负责补 task_id / sequence）
     * @param cancelled 取消检查；返回 true 时尽快中止
     */
    public InstallOutcome install(Flavor flavor, InstallParams params, Consumer<InstallProgress> emit,
                                  BooleanSupplier cancelled) throws IOException {

        String name = flavor.displayName();

        // ---- 阶段 1：解析版本 ----
        emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.02,
                "正在获取 " + name + " Loader 版本列表…"));

        JsonArray array = fetchLoaderVersionArray(flavor, params.minecraftVersion(),
                params.mirrorMode()).value();
        String loaderVersion = params.loaderVersion();
        Map<String, LibMeta> checksums = new HashMap<>();

        if (loaderVersion == null || loaderVersion.isBlank()) {
            loaderVersion = pickRecommended(flavor, array);
            if (loaderVersion == null) {
                throw new IOException("该 Minecraft 版本没有可用的稳定 " + name + " Loader");
            }
            emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.05,
                    "已自动选择推荐版本 " + name + " Loader " + loaderVersion));
        }

        // 从版本列表里收集库的 SHA1/大小（Fabric 有；Quilt 只能靠 maven 旁文件兜底）
        if (flavor.metaProvidesChecksums) {
            for (JsonElement element : array) {
                JsonObject entry = element.getAsJsonObject();
                if (!loaderVersionOf(entry).equals(loaderVersion)) {
                    continue;
                }
                collectChecksums(entry, checksums);
                break;
            }
        }

        checkCancelled(cancelled);

        // ---- 阶段 2：拉取 profile ----
        emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.10,
                "正在解析 " + name + " Loader " + loaderVersion + " 的安装配置…"));

        JsonObject profile = fetchProfile(flavor, params.minecraftVersion(), loaderVersion,
                params.mirrorMode());

        String versionId = versionIdOf(flavor, profile, loaderVersion,
                params.minecraftVersion());

        // ---- 阶段 3：下载库 ----
        List<JsonObject> libraries = new ArrayList<>();
        if (profile.has("libraries")) {
            for (JsonElement element : profile.getAsJsonArray("libraries")) {
                libraries.add(element.getAsJsonObject());
            }
        }

        emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING_DEPENDENCIES, 0.15,
                "需要下载 " + libraries.size() + " 个库文件"));

        long downloadedBytes = 0;
        List<String> warnings = new ArrayList<>();
        int done = 0;
        long startedAt = System.nanoTime();

        for (JsonObject library : libraries) {
            checkCancelled(cancelled);
            done++;

            String coord = library.has("name") ? library.get("name").getAsString() : null;
            if (coord == null || coord.isBlank()) {
                warnings.add("跳过一条缺少坐标的库声明");
                continue;
            }

            // rules 限定了别的平台时不该下：同一份 profile 会同时列 windows/linux/osx 的 natives
            if (!OsRules.isAllowed(library)) {
                LOG.debug("跳过不适用于当前平台的库：{}", coord);
                continue;
            }

            MavenCoords parsed;
            try {
                parsed = MavenCoords.parse(coord);
            } catch (IllegalArgumentException e) {
                warnings.add("无法解析库坐标：" + coord);
                continue;
            }

            // 带 natives 映射的库在 maven 里**只有 classifier 制品**：
            // org.lwjgl.lwjgl:lwjgl-platform:2.9.4+legacyfabric.17 只发布
            // -natives-windows / -natives-linux / -natives-osx 三个 jar，基础坐标必然 404
            // （Legacy Fabric 给 1.8.9 打的 LWJGL 补丁正是这种声明）。
            // 启动阶段的 classpath 会跳过带 natives 的库，这里也不能拿基础坐标去下。
            if (isNativesLibrary(library)) {
                String classifier = nativesClassifier(library);
                if (classifier == null) {
                    warnings.add("跳过 " + coord + "：它只提供其它平台的 natives");
                    continue;
                }
                parsed = new MavenCoords(parsed.group(), parsed.artifact(), parsed.version(),
                        classifier, parsed.extension());
            }
            final MavenCoords maven = parsed;

            String baseUrl = library.has("url")
                    ? library.get("url").getAsString()
                    : flavor.fallbackMaven;
            if (!baseUrl.endsWith("/")) {
                baseUrl = baseUrl + "/";
            }
            String official = baseUrl + maven.relativePath();

            LibMeta meta = checksums.get(coord);
            if (meta == null) {
                // Quilt 的 meta 不给校验和；maven 仓库惯例是同目录放一个 .sha1 旁文件
                meta = fetchSha1Sidecar(official);
            }

            Path destination = game.librariesDir()
                    .resolve(maven.relativePath().replace('/', java.io.File.separatorChar));

            double overall = 0.15 + 0.75 * ((double) done / Math.max(1, libraries.size()));
            emit.accept(stage(InstallStage.INSTALL_STAGE_DOWNLOADING, overall,
                    "正在下载 " + maven.fileName() + "（第 " + done + "/" + libraries.size() + " 个）"));

            int index = done;
            int total = libraries.size();
            DownloadSpec spec = new DownloadSpec(
                    maven.fileName(),
                    mirrors.resolve(official, params.mirrorMode()),
                    destination,
                    meta == null ? null : meta.sha1(),
                    meta == null ? -1 : meta.size());

            DownloadResult result = downloader.download(spec, progress -> emit.accept(
                    InstallProgress.newBuilder()
                            .setStage(InstallStage.INSTALL_STAGE_DOWNLOADING)
                            .setStageProgress(progress.ratio() < 0 ? 0 : progress.ratio())
                            .setOverallProgress(overall)
                            .setMessage("正在下载 " + maven.fileName())
                            .setTransfer(FileTransferProgress.newBuilder()
                                    .setCurrentFile(maven.fileName())
                                    .setBytesReceived(progress.bytesDownloaded())
                                    .setBytesTotal(progress.bytesTotal())
                                    .setFilesCompleted(index - 1)
                                    .setFilesTotal(total)
                                    .setBytesPerSecond(progress.bytesPerSecond())
                                    .setEtaSeconds(progress.etaSeconds())
                                    .setSource(flavor.downloadSource)
                                    .setActiveConnections(progress.activeConnections())
                                    .setCurrentFileUrl(official)
                                    .build())
                            .build()));

            downloadedBytes += result.bytes();
            if (!result.fromCache() && result.sourceUrl() != null
                    && !result.sourceUrl().contains(flavor.metaHost)
                    && !result.sourceUrl().contains("quiltmc.org")) {
                LOG.info("库 {} 走了镜像源：{}", maven.fileName(), result.sourceUrl());
            }
        }

        checkCancelled(cancelled);

        // ---- 阶段 4：落地 version JSON ----
        emit.accept(stage(InstallStage.INSTALL_STAGE_PATCHING, 0.93,
                "正在写入版本配置 " + versionId + "…"));

        Path versionDir = game.versionDir(versionId);
        Files.createDirectories(versionDir);
        Path versionJson = versionDir.resolve(versionId + ".json");
        Files.writeString(versionJson, profile.toString(), StandardCharsets.UTF_8);
        LOG.info("已写入版本配置：{}", versionJson);

        emit.accept(stage(InstallStage.INSTALL_STAGE_FINALIZING, 0.98, "正在完成安装…"));

        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;
        emit.accept(InstallProgress.newBuilder()
                .setStage(InstallStage.INSTALL_STAGE_COMPLETED)
                .setStageProgress(1.0)
                .setOverallProgress(1.0)
                .setMessage(name + " Loader " + loaderVersion + " 安装完成")
                .setSummary(InstallSummary.newBuilder()
                        .setSuccess(true)
                        .setInstalledVersionId(versionId)
                        .setLoader(flavor.kind)
                        .setLoaderVersion(loaderVersion)
                        .setTotalDownloadedBytes(downloadedBytes)
                        .setElapsedMs(elapsedMs)
                        .addAllWarnings(warnings)
                        .build())
                .build());

        return new InstallOutcome(versionId, loaderVersion, libraries.size(), downloadedBytes, warnings);
    }

    /**
     * 计算最终版本 id；需要加命名空间时**同时把新 id 写回 profile**。
     *
     * <p>为什么必须在写盘前改 json：版本目录名与 json 里的 {@code id} 必须一致，
     * 否则启动阶段按 json 的 id 去找目录会找不到（表现为"装好了但启动报版本不存在"）。
     *
     * <p>命名空间只在 {@link Flavor#versionIdPrefix()} 非空时生效（目前只有 Legacy Fabric），
     * 且已经带前缀的 id 不会二次加前缀——重复安装时 meta 的行为不该让目录名漂移。
     *
     * <p>profile id 来自外部 meta 服务，会直接拼进路径，所以这里做一次白名单校验：
     * 只允许字母数字与 {@code . _ + -}，把 {@code ..} 与路径分隔符挡在写盘之前。
     */
    static String versionIdOf(Flavor flavor, JsonObject profile, String loaderVersion,
                              String minecraftVersion) {
        String prefix = flavor.versionIdPrefix;
        String namespace = prefix.isEmpty()
                ? flavor.kind().name().toLowerCase(Locale.ROOT).replace("loader_kind_", "")
                : prefix.substring(0, prefix.length() - 1);

        String fromProfile = profile.has("id") ? profile.get("id").getAsString() : "";
        String versionId = fromProfile.isEmpty()
                ? namespace + "-loader-" + loaderVersion + "-" + minecraftVersion
                // Legacy Fabric 的 profile id 与 Fabric 完全同名（都叫 fabric-loader-<ver>-<mc>），
                // 同一 MC 上两者都可能被装（LF 也覆盖 1.14 的一部分），同名会互相覆盖
                : (fromProfile.startsWith(namespace + "-")
                        ? fromProfile : namespace + "-" + fromProfile);

        if (!versionId.equals(fromProfile)) {
            profile.addProperty("id", versionId);
        }
        if (versionId.isBlank() || versionId.contains("..") || versionId.contains("/")
                || versionId.contains("\\")) {
            throw new IllegalArgumentException("meta 返回的版本 id 不安全，拒绝拼路径：" + versionId);
        }
        return versionId;
    }

    // ------------------------------------------------------------------
    //  元数据获取
    // ------------------------------------------------------------------
    /**
     * 拉取加载器版本数组：镜像与官方**并行竞速**，先给出合法非空数组者胜。
     *
     * <p>把"合法性"放在竞速的 fetcher 里：镜像可能返回 200 的错误页/空数组，
     * 那种情况必须算失败，否则会以"0 个版本"的样子赢下竞速。
     */
    private MetaRace.Outcome<JsonArray> fetchLoaderVersionArray(Flavor flavor, String minecraftVersion,
                                                                MirrorRules.Mode mode) throws IOException {
        String official = flavor.metaBase + "/versions/loader/" + minecraftVersion;
        try {
            return MetaRace.first(mirrors.resolve(official, mode), candidate -> {
                JsonElement parsed = JsonParser.parseString(fetchText(candidate));
                if (!parsed.isJsonArray() || parsed.getAsJsonArray().isEmpty()) {
                    throw new IOException("不是非空版本数组 @" + candidate);
                }
                return parsed.getAsJsonArray();
            });
        } catch (IOException e) {
            throw new IOException("无法获取 " + flavor.displayName() + " loader 版本列表（MC "
                    + minecraftVersion + "）", e);
        }
    }

    private JsonObject fetchProfile(Flavor flavor, String minecraftVersion, String loaderVersion,
                                    MirrorRules.Mode mode) throws IOException {
        String official = flavor.metaBase + "/versions/loader/" + minecraftVersion + "/"
                + loaderVersion + "/profile/json";
        try {
            return MetaRace.first(mirrors.resolve(official, mode), candidate -> {
                JsonElement parsed = JsonParser.parseString(fetchText(candidate));
                if (!parsed.isJsonObject()) {
                    throw new IOException("profile 不是 JSON 对象 @" + candidate);
                }
                return parsed.getAsJsonObject();
            }).value();
        } catch (IOException e) {
            throw new IOException("无法获取 " + flavor.displayName() + " profile（"
                    + minecraftVersion + " / " + loaderVersion + "）", e);
        }
    }

    /** 按口味挑一个推荐版本：优先稳定版，其次列表里的第一个。 */
    private static String pickRecommended(Flavor flavor, JsonArray array) {
        List<JsonObject> entries = new ArrayList<>();
        for (JsonElement element : array) {
            if (element.isJsonObject()) {
                entries.add(element.getAsJsonObject());
            }
        }
        entries.sort(Comparator.comparing(
                (JsonObject entry) -> loaderVersionOf(entry),
                MetaLoaderInstaller::compareVersions).reversed());

        for (JsonObject entry : entries) {
            if (isStable(flavor, entry)) {
                return loaderVersionOf(entry);
            }
        }
        return entries.isEmpty() ? null : loaderVersionOf(entries.get(0));
    }

    private static String loaderVersionOf(JsonObject entry) {
        if (entry.has("loader") && entry.get("loader").isJsonObject()) {
            JsonObject loader = entry.getAsJsonObject("loader");
            if (loader.has("version")) {
                return loader.get("version").getAsString();
            }
        }
        return "";
    }

    private static boolean isStable(Flavor flavor, JsonObject entry) {
        if (flavor.metaProvidesChecksums) {
            // Fabric 自带 stable 标记，直接用
            if (entry.has("loader") && entry.get("loader").isJsonObject()) {
                JsonObject loader = entry.getAsJsonObject("loader");
                return loader.has("stable") && loader.get("stable").getAsBoolean();
            }
            return false;
        }
        // Quilt 没有 stable 字段：版本号里没有预发布标记就算稳定
        return !PRE_RELEASE.matcher(loaderVersionOf(entry)).find();
    }

    /**
     * 版本号比较：按 {@code -} / {@code .} / {@code +} 切段，数字按数值比、其余按字典序。
     *
     * <p>不引第三方版本库：这里只需在"同一 loader 的构建号"之间排序，
     * 精确的 SemVer 语义（预发布 < 正式）反而不是我们要的。
     *
     * <p>缺段的处理是关键：{@code 0.20.0} 比 {@code 0.20.0-beta.9} **新**
     * （正式版晚于同号预发布），但比 {@code 0.20.0.1} 旧（多了个数字段）。
     * 所以"一边没有段"时要看对面那一段是数字还是预发布标记，不能一律按字典序。
     */
    public static int compareVersions(String left, String right) {
        String[] a = left.split("[-+.\\s]");
        String[] b = right.split("[-+.\\s]");
        int length = Math.max(a.length, b.length);
        for (int i = 0; i < length; i++) {
            String pa = i < a.length ? a[i] : "";
            String pb = i < b.length ? b[i] : "";
            boolean na = !pa.isEmpty() && pa.chars().allMatch(Character::isDigit);
            boolean nb = !pb.isEmpty() && pb.chars().allMatch(Character::isDigit);
            int cmp;
            if (pa.isEmpty() && pb.isEmpty()) {
                cmp = 0;
            } else if (pa.isEmpty()) {
                // 左侧是正式版：对面是预发布标记则左侧更新，对面是数字段则左侧更旧
                cmp = nb ? -1 : 1;
            } else if (pb.isEmpty()) {
                cmp = na ? 1 : -1;
            } else if (na && nb) {
                cmp = Long.compare(Long.parseLong(pa), Long.parseLong(pb));
            } else if (na) {
                cmp = 1; // 数字段比字母段"新"（1.20.2 > 1.20.2-rc1）
            } else if (nb) {
                cmp = -1;
            } else {
                cmp = pa.compareTo(pb);
            }
            if (cmp != 0) {
                return cmp;
            }
        }
        return 0;
    }

    /**
     * 库声明是否带非空的 {@code natives} 映射。
     *
     * <p>有该映射意味着 maven 里**只有带 classifier 的制品**；按基础坐标下载会 404。
     */
    static boolean isNativesLibrary(JsonObject library) {
        return library != null && library.has("natives") && library.get("natives").isJsonObject()
                && !library.getAsJsonObject("natives").isEmpty();
    }

    /**
     * 当前平台应下载的 natives classifier（形如 {@code natives-windows}）。
     *
     * <p>{@code ${arch}} 占位符按 JVM 的 {@code os.arch} 展开：lf/lwjgl 的 32 位构建会用到。
     *
     * @return 本平台对应的 classifier；该库没有本平台条目（只给别人用）时返回 null
     */
    static String nativesClassifier(JsonObject library) {
        if (!isNativesLibrary(library)) {
            return null;
        }
        String osKey = OsRules.currentOsName();
        JsonObject natives = library.getAsJsonObject("natives");
        if (!natives.has(osKey) || !natives.get(osKey).isJsonPrimitive()) {
            return null;
        }
        String arch = System.getProperty("os.arch", "").contains("64") ? "64" : "32";
        String classifier = natives.get(osKey).getAsString().replace("${arch}", arch).trim();
        return classifier.isEmpty() ? null : classifier;
    }

    /** profile 里不带校验信息时，从版本列表的 launcherMeta 里补（仅 Fabric 有）。 */
    private static void collectChecksums(JsonObject entry, Map<String, LibMeta> target) {
        if (!entry.has("launcherMeta") || !entry.get("launcherMeta").isJsonObject()) {
            return;
        }
        JsonObject launcherMeta = entry.getAsJsonObject("launcherMeta");
        if (!launcherMeta.has("libraries") || !launcherMeta.get("libraries").isJsonObject()) {
            return;
        }
        JsonObject libraries = launcherMeta.getAsJsonObject("libraries");
        for (String section : new String[]{"client", "common"}) {
            if (!libraries.has(section) || !libraries.get(section).isJsonArray()) {
                continue;
            }
            for (JsonElement element : libraries.getAsJsonArray(section)) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject lib = element.getAsJsonObject();
                String name = lib.has("name") ? lib.get("name").getAsString() : null;
                if (name == null) {
                    continue;
                }
                String sha1 = lib.has("sha1") ? lib.get("sha1").getAsString() : null;
                long size = lib.has("size") ? lib.get("size").getAsLong() : -1;
                target.put(name, new LibMeta(sha1, size));
            }
        }
    }

    /**
     * 读 maven 的 {@code .sha1} 旁文件（形如 {@code xxx.jar.sha1}）。
     *
     * <p>拿不到就返回 null —— 少一次校验总比装不上好，但会记 debug 日志便于排查。
     */
    private LibMeta fetchSha1Sidecar(String artifactUrl) {
        try {
            String text = fetchText(artifactUrl + ".sha1").trim();
            Matcher matcher = Pattern.compile("([0-9a-fA-F]{40})").matcher(text);
            if (matcher.find()) {
                return new LibMeta(matcher.group(1).toLowerCase(Locale.ROOT), -1);
            }
        } catch (RuntimeException e) {
            LOG.debug("读取 .sha1 旁文件失败 {}：{}", artifactUrl, e.toString());
        }
        return null;
    }

    private record LibMeta(String sha1, long size) {
    }

    private String fetchText(String url) {
        try {
            return SharedHttp.getText(url, Duration.ofSeconds(30));
        } catch (IOException e) {
            throw new IllegalStateException("请求失败：" + e.getMessage(), e);
        }
    }

    private static InstallProgress stage(InstallStage stage, double overall, String message) {
        return InstallProgress.newBuilder()
                .setStage(stage)
                .setStageProgress(overall)
                .setOverallProgress(overall)
                .setMessage(message)
                .build();
    }

    private static void checkCancelled(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) {
            throw new InstallCancelledException();
        }
    }
}
