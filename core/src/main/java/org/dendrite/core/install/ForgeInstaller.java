package org.dendrite.core.install;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.dendrite.core.download.DownloadSpec;
import org.dendrite.core.download.MetaRace;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.NetworkPolicy;
import org.dendrite.core.download.ResumableDownloader;
import org.dendrite.core.download.SharedHttp;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.proto.v1.DownloadSource;
import org.dendrite.proto.v1.InstallProgress;
import org.dendrite.proto.v1.InstallStage;
import org.dendrite.proto.v1.InstallSummary;
import org.dendrite.proto.v1.LoaderKind;
import org.dendrite.proto.v1.LoaderVersion;
import org.dendrite.proto.v1.LogLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Forge / NeoForge 安装器：**跑官方 installer**（而不是自己实现 processors）。
 *
 * <p>为什么先选这条路：Forge 1.13 之后走 `install_profile.json` 的 processors 流水线
 * （binpatch / jarsplitter / 特殊 source 注入），自己实现等于把 Forge 的安装逻辑重写一遍，
 * 一旦上游改了 spec 就得跟着改。官方 installer 支持无头调用：
 *
 * <pre>java -jar forge-&lt;mc&gt;-&lt;ver&gt;-installer.jar --installClient &lt;gameDir&gt;</pre>
 *
 * 它会自己下库、自己打补丁、自己写 {@code versions/&lt;id&gt;/&lt;id&gt;.json}。
 * 代价是进度只能靠解析它的 stdout，以及必须先满足它的两个前置条件：
 *
 * <ol>
 *   <li>目标目录里**必须有 {@code launcher_profiles.json}** —— 否则它直接报
 *       "There is no Minecraft launcher profile ... you need to run the launcher first!" 并退出；</li>
 *   <li>需要有可用的 Java；它会用自己所在 JVM 的 Java 继续干活，所以拉起它的那个 Java
 *       必须够新（1.20.1 要 17+，1.21 要 21）。</li>
 * </ol>
 *
 * <p>进度模型：按它输出的行做**阶段推进**（连接 → 下载 → 打补丁 → 注入 profile），
 * 每个阶段内部用行数做缓慢插值，避免进度条长时间不动。原始行同时以 log 帧回传，
 * 用户想看得细可以在控制台里翻。
 */
public final class ForgeInstaller {

    private static final Logger LOG = LoggerFactory.getLogger(ForgeInstaller.class);

    /** Forge 的 promotions 清单（recommended / latest）。 */
    private static final String FORGE_PROMOTIONS =
            "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json";
    private static final String FORGE_MAVEN = "https://maven.minecraftforge.net";
    /** Forge maven 的版本索引（完整构建列表；promotions 只给 recommended/latest 两个点）。 */
    private static final String FORGE_MAVEN_METADATA =
            FORGE_MAVEN + "/net/minecraftforge/forge/maven-metadata.xml";
    /** NeoForge 的版本清单（maven API）。 */
    private static final String NEOFORGE_VERSIONS =
            "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge";
    private static final String NEOFORGE_MAVEN = "https://maven.neoforged.net";

    /** maven-metadata.xml 里的 {@code <version>…</version>} 条目。 */
    private static final Pattern MAVEN_METADATA_VERSION =
            Pattern.compile("<version>([^<]+)</version>");

    /** installer 子进程的默认超时。它要下几十个库并打上千个补丁，给足 20 分钟。 */
    private static final long DEFAULT_TIMEOUT_MS = 20 * 60 * 1000L;

    /**
     * 官方 installer 的运行次数上限。
     *
     * <p>它的下载器没有重试，任一库读超时就会整体失败；已下载的库会留在本地，
     * 因此重跑几乎必然成功。三次足够覆盖常见网络抖动，又不会把真的坏网络拖成无限重试。
     */
    private static final int INSTALLER_ATTEMPTS = 3;

    /** 支持的加载器及其元数据来源。 */
    public enum Flavor {
        FORGE("Forge", LoaderKind.LOADER_KIND_FORGE, DownloadSource.DOWNLOAD_SOURCE_FORGE_MAVEN),
        NEOFORGE("NeoForge", LoaderKind.LOADER_KIND_NEOFORGE,
                DownloadSource.DOWNLOAD_SOURCE_NEOFORGE_MAVEN);

        private final String displayName;
        private final LoaderKind kind;
        private final DownloadSource downloadSource;

        Flavor(String displayName, LoaderKind kind, DownloadSource downloadSource) {
            this.displayName = displayName;
            this.kind = kind;
            this.downloadSource = downloadSource;
        }

        public LoaderKind kind() {
            return kind;
        }

        public String displayName() {
            return displayName;
        }

        /** 协议枚举 → 口味；不支持返回 null。 */
        public static Flavor of(LoaderKind kind) {
            if (kind == LoaderKind.LOADER_KIND_FORGE) {
                return FORGE;
            }
            if (kind == LoaderKind.LOADER_KIND_NEOFORGE) {
                return NEOFORGE;
            }
            return null;
        }
    }

    /** 安装参数。 */
    public record InstallParams(
            String minecraftVersion,
            String loaderVersion,
            String javaPath,
            MirrorRules.Mode mirrorMode,
            long timeoutMs) {

        public InstallParams {
            if (minecraftVersion == null || minecraftVersion.isBlank()) {
                throw new IllegalArgumentException("必须指定 Minecraft 版本");
            }
            if (mirrorMode == null) {
                mirrorMode = MirrorRules.Mode.PREFER_OFFICIAL;
            }
            if (timeoutMs <= 0) {
                timeoutMs = DEFAULT_TIMEOUT_MS;
            }
        }
    }

    /** 安装结果。 */
    public record InstallOutcome(String versionId, String loaderVersion, long elapsedMs,
                                 List<String> warnings) {
    }

    private final MirrorRules mirrors;
    private final ResumableDownloader downloader;
    private final GameDirectory game;
    private final HttpClient http;

    public ForgeInstaller(MirrorRules mirrors, ResumableDownloader downloader, GameDirectory game) {
        this.mirrors = mirrors;
        this.downloader = downloader;
        this.game = game;
        // 共享长生命周期客户端（连接池复用 DNS/TCP/TLS），不再每个 InstallServiceImpl 新建
        this.http = SharedHttp.client();
    }

    // ------------------------------------------------------------------
    //  版本清单
    // ------------------------------------------------------------------

    /**
     * 列出可安装的加载器版本（新 → 旧）。
     *
     * @param includeSnapshots 是否包含 NeoForge 预发布构建；Forge promotions 仍只提供稳定点
     */
    public List<LoaderVersion> listLoaderVersions(Flavor flavor, String minecraftVersion,
                                                  boolean includeSnapshots) throws IOException {
        List<String> versions = switch (flavor) {
            case FORGE -> forgeVersions(minecraftVersion);
            case NEOFORGE -> neoForgeVersions(minecraftVersion, includeSnapshots);
        };
        if (versions.isEmpty()) {
            LOG.info("{} 没有适用于 MC {} 的版本", flavor.displayName(), minecraftVersion);
            return List.of();
        }

        // 新 → 旧
        List<String> sorted = new ArrayList<>(versions);
        sorted.sort(Comparator.comparing((String v) -> v, MetaLoaderInstaller::compareVersions)
                .reversed());

        List<LoaderVersion> result = new ArrayList<>(sorted.size());
        for (int i = 0; i < sorted.size(); i++) {
            result.add(LoaderVersion.newBuilder()
                    .setVersion(sorted.get(i))
                    .setIsRecommended(i == 0)
                    .setIsLatest(i == 0)
                    .setNote(flavor == Flavor.FORGE && i == 0 ? "推荐版本" : "")
                    .build());
        }
        LOG.info("{} 版本：MC {} 共 {} 个", flavor.displayName(), minecraftVersion, result.size());
        return result;
    }

    /**
     * Forge 版本清单：优先**完整 maven 清单**，失败回退 promotions。
     *
     * <p>为什么改：promotions_slim 只有该 MC 的 recommended / latest 两个点，界面上
     * Forge 永远只显示 2 个版本，而上游（maven）里 1.20.1 有上百个构建——这正是用户
     * 反馈的"加载器版本数量严重不符"。完整清单来自 maven 的 {@code maven-metadata.xml}，
     * 与官方 installer 实际可安装的版本一一对应。
     */
    private List<String> forgeVersions(String minecraftVersion) throws IOException {
        try {
            List<String> versions = forgeMavenVersions(minecraftVersion);
            LOG.info("Forge 版本清单来源：{}（MC {} 共 {} 个构建）",
                    FORGE_MAVEN_METADATA, minecraftVersion, versions.size());
            return versions;
        } catch (IOException mavenFailure) {
            if (Thread.currentThread().isInterrupted()) {
                throw mavenFailure;
            }
            LOG.warn("Forge maven 版本清单失败，回退官方 promotions：{}", mavenFailure.toString());
            return forgePromotions(minecraftVersion);
        }
    }

    /** 完整构建列表：镜像/官方竞速拉 maven-metadata.xml，过滤出该 MC 的构建号。 */
    private List<String> forgeMavenVersions(String minecraftVersion) throws IOException {
        return MetaRace.first(mirrors.resolve(FORGE_MAVEN_METADATA, MirrorRules.Mode.PREFER_MIRROR),
                url -> parseForgeVersionsXml(fetchText(url), minecraftVersion)).value();
    }

    /**
     * 解析 maven-metadata.xml，返回该 Minecraft 版本下的全部 Forge 构建号（纯函数，离线可测）。
     *
     * <p>条目形如 {@code 1.20.1-47.4.0}：按 {@code <mc>-} 前缀过滤后只留构建号。
     * 没有任何匹配时抛 {@link IOException}，让上层回退 promotions（而不是把
     * "maven 元数据拿到了但里面没有这个版本"当成正常空列表）。
     */
    static List<String> parseForgeVersionsXml(String xml, String minecraftVersion) throws IOException {
        if (xml == null || xml.isBlank()) {
            throw new IOException("Forge maven 元数据为空");
        }
        String prefix = minecraftVersion + "-";
        LinkedHashSet<String> builds = new LinkedHashSet<>();
        Matcher matcher = MAVEN_METADATA_VERSION.matcher(xml);
        while (matcher.find()) {
            String full = matcher.group(1).trim();
            if (full.length() > prefix.length() && full.startsWith(prefix)) {
                builds.add(full.substring(prefix.length()));
            }
        }
        if (builds.isEmpty()) {
            throw new IOException("Forge maven 元数据里没有 " + minecraftVersion + " 的构建");
        }
        return new ArrayList<>(builds);
    }

    /** Forge 的 promotions 只给出 recommended / latest 两个稳定点（maven 不可用时的兜底）。 */
    private List<String> forgePromotions(String minecraftVersion) throws IOException {
        JsonElement json = fetchJson(FORGE_PROMOTIONS);
        if (!json.isJsonObject() || !json.getAsJsonObject().has("promos")
                || !json.getAsJsonObject().get("promos").isJsonObject()) {
            throw new IOException("无法获取 Forge promotions 清单");
        }
        JsonObject promos = json.getAsJsonObject().getAsJsonObject("promos");
        List<String> versions = new ArrayList<>(2);
        for (String channel : new String[]{"recommended", "latest"}) {
            String key = minecraftVersion + "-" + channel;
            if (promos.has(key) && promos.get(key).isJsonPrimitive()) {
                String value = promos.get(key).getAsString();
                if (!versions.contains(value)) {
                    versions.add(value);
                }
            }
        }
        return versions;
    }

    /**
     * NeoForge 的版本号与 MC 版本有固定映射：{@code 1.21.1 → 21.1.x}、{@code 1.20.6 → 20.6.x}。
     *
     * <p>直接用 maven 的版本清单过滤，比维护一张映射表可靠。
     */
    private List<String> neoForgeVersions(String minecraftVersion, boolean includeSnapshots)
            throws IOException {
        String bmclUrl = mirrors.resolveFirst(
                MirrorRules.BMCLAPI_ROOT + "/neoforge/list/" + minecraftVersion,
                MirrorRules.Mode.PREFER_MIRROR);
        List<String> candidates = new ArrayList<>(2);
        candidates.add(NEOFORGE_VERSIONS);
        if (bmclUrl != null && !bmclUrl.isBlank() && !candidates.contains(bmclUrl)) {
            candidates.add(bmclUrl);
        }
        try {
            // 官方 maven API 与 BMCLAPI 的 JSON 结构不同，按命中的 URL 选解析器；
            // 并行竞速避免官方不可达时白等（实测 maven.neoforged.net 在部分网络下直接超时）。
            List<String> versions = MetaRace.first(candidates, url -> {
                JsonElement json = fetchJson(url);
                return url.contains("bangbang93")
                        ? parseBmclNeoForgeVersions(json, minecraftVersion, includeSnapshots)
                        : parseNeoForgeVersions(json, minecraftVersion, includeSnapshots);
            }).value();
            LOG.info("NeoForge 清单：MC {} 共 {} 个版本", minecraftVersion, versions.size());
            return versions;
        } catch (IOException officialFailure) {
            if (Thread.currentThread().isInterrupted()) {
                throw officialFailure;
            }
            // 官方与 BMCLAPI 都失败才报错；合法空清单不补造版本。
            IOException failure = new IOException("NeoForge 官方与 BMCLAPI 版本清单均失败",
                    officialFailure);
            throw failure;
        }
    }

    /** 解析官方的 {versions:[...]} 清单，包内可见以便离线测试。 */
    static List<String> parseNeoForgeVersions(JsonElement json, String minecraftVersion,
                                              boolean includeSnapshots) throws IOException {
        if (json == null || !json.isJsonObject() || !json.getAsJsonObject().has("versions")
                || !json.getAsJsonObject().get("versions").isJsonArray()) {
            throw new IOException("NeoForge 官方版本清单必须包含 versions 数组");
        }
        String prefix = neoForgePrefix(minecraftVersion);
        JsonArray array = json.getAsJsonObject().getAsJsonArray("versions");
        List<String> versions = new ArrayList<>();
        for (JsonElement element : array) {
            if (!isJsonString(element)) {
                throw new IOException("NeoForge 官方 versions 数组元素必须为字符串");
            }
            String version = element.getAsString();
            if (matchesNeoForgeVersion(version, prefix, includeSnapshots)) {
                versions.add(version);
            }
        }
        return versions;
    }

    /** BMCLAPI 返回对象数组；只信任匹配的 MC 与版本号，不使用清单中的下载路径。 */
    static List<String> parseBmclNeoForgeVersions(JsonElement json, String minecraftVersion,
                                                  boolean includeSnapshots) throws IOException {
        if (json == null || !json.isJsonArray()) {
            throw new IOException("BMCLAPI NeoForge 版本清单必须为数组");
        }
        String prefix = neoForgePrefix(minecraftVersion);
        List<String> versions = new ArrayList<>();
        for (JsonElement element : json.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                throw new IOException("BMCLAPI NeoForge 清单元素必须为对象");
            }
            JsonObject entry = element.getAsJsonObject();
            if (!isJsonString(entry.get("mcversion")) || !isJsonString(entry.get("version"))) {
                throw new IOException("BMCLAPI NeoForge 清单必须包含字符串 mcversion 与 version");
            }
            String version = entry.get("version").getAsString();
            if (minecraftVersion.equals(entry.get("mcversion").getAsString())
                    && matchesNeoForgeVersion(version, prefix, includeSnapshots)) {
                versions.add(version);
            }
        }
        return versions;
    }

    private static boolean isJsonString(JsonElement element) {
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString();
    }

    private static boolean matchesNeoForgeVersion(String version, String prefix,
                                                   boolean includeSnapshots) {
        if (prefix == null || !version.startsWith(prefix + ".")) {
            return false;
        }
        String build = version.substring(prefix.length() + 1);
        // 正式安装只选数字构建号；显式允许时才接纳 beta、rc、SNAPSHOT 等后缀。
        return build.matches(includeSnapshots ? "[0-9]+(?:-[0-9A-Za-z][0-9A-Za-z.-]*)?" : "[0-9]+");
    }

    /**
     * MC 版本 → NeoForge 版本前缀。
     *
     * <p>规则来自 NeoForge 的发布约定：把 {@code 1.a.b} 变成 {@code a.b}。
     * {@code 1.20.1} 例外 —— 那会儿还叫 {@code net.neoforged:forge:47.x}，不在本清单里。
     */
    static String neoForgePrefix(String minecraftVersion) {
        if (minecraftVersion == null || !minecraftVersion.startsWith("1.")) {
            return null;
        }
        String rest = minecraftVersion.substring(2);
        return rest.contains(".") ? rest : null;
    }

    // ------------------------------------------------------------------
    //  安装
    // ------------------------------------------------------------------

    /**
     * 下载并运行官方 installer。
     *
     * @param emit      进度回调（调用方补 task_id / sequence）
     * @param cancelled 取消检查
     */
    public InstallOutcome install(Flavor flavor, InstallParams params,
                                  Consumer<InstallProgress> emit, BooleanSupplier cancelled)
            throws IOException {

        long startedAt = System.nanoTime();
        List<String> warnings = new ArrayList<>();

        // ---- 阶段 1：确定版本 ----
        emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.02,
                "正在确定 " + flavor.displayName() + " 版本…"));
        String loaderVersion = params.loaderVersion();
        if (loaderVersion == null || loaderVersion.isBlank()) {
            List<LoaderVersion> versions = listLoaderVersions(flavor, params.minecraftVersion(), false);
            if (versions.isEmpty()) {
                throw new IOException("该 Minecraft 版本没有可用的 " + flavor.displayName());
            }
            loaderVersion = versions.get(0).getVersion();
            emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.04,
                    "已自动选择 " + flavor.displayName() + " " + loaderVersion));
        }

        checkCancelled(cancelled);

        // ---- 阶段 2：准备目标目录（installer 的两个前置条件）----
        Path gameRoot = game.root();
        Files.createDirectories(gameRoot);
        ensureLauncherProfiles(gameRoot);

        // installClient 会读写 versions/，但不会替我们装原版；
        // 原版缺失时启动阶段拿不到 inheritsFrom，所以这里先补上（由调用方决定是否装资源）。
        Path vanillaJson = game.versionDir(params.minecraftVersion())
                .resolve(params.minecraftVersion() + ".json");
        if (!Files.isRegularFile(vanillaJson)) {
            throw new IOException("原版 " + params.minecraftVersion()
                    + " 尚未安装，无法安装 " + flavor.displayName() + "。请先安装原版游戏。");
        }

        checkCancelled(cancelled);

        // ---- 阶段 3：下载 installer ----
        String installerUrl = installerUrl(flavor, params.minecraftVersion(), loaderVersion);
        Path installerJar = Files.createTempFile("dendrite-" + flavor.name().toLowerCase(Locale.ROOT)
                + "-", "-installer.jar");
        try {
            emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.06,
                    "正在下载 " + flavor.displayName() + " 安装器…"));
            List<String> candidates = mirrors.resolve(installerUrl, params.mirrorMode());
            String installerSha1 = fetchInstallerSha1(installerUrl, params.mirrorMode());
            checkCancelled(cancelled);
            // 所有候选共用同一校验和，不能在镜像回退时换哈希或跳过校验。
            var download = downloader.download(
                    new DownloadSpec(flavor.displayName() + "-installer.jar",
                            candidates, installerJar, installerSha1, -1),
                    progress -> emit.accept(InstallProgress.newBuilder()
                            .setStage(InstallStage.INSTALL_STAGE_DOWNLOADING)
                            .setStageProgress(progress.ratio() < 0 ? 0.2 : Math.max(0, progress.ratio()))
                            .setOverallProgress(0.06 + 0.08 * Math.max(0, progress.ratio()))
                            .setMessage("正在下载 " + flavor.displayName() + " 安装器")
                            .setTransfer(org.dendrite.proto.v1.FileTransferProgress.newBuilder()
                                    .setCurrentFile(flavor.displayName() + "-installer.jar")
                                    .setBytesReceived(progress.bytesDownloaded())
                                    .setBytesTotal(progress.bytesTotal())
                                    .setBytesPerSecond(progress.bytesPerSecond())
                                    .setEtaSeconds(progress.etaSeconds())
                                    // 下载器的实时回调不携带候选 URL，成功前不冒充官方来源。
                                    .setSource(DownloadSource.DOWNLOAD_SOURCE_UNSPECIFIED)
                                    .build())
                            .build()));
            emit.accept(InstallProgress.newBuilder()
                    .setStage(InstallStage.INSTALL_STAGE_DOWNLOADING)
                    .setStageProgress(1.0)
                    .setOverallProgress(0.14)
                    .setMessage(flavor.displayName() + " 安装器已下载并通过 SHA1 校验")
                    .setTransfer(org.dendrite.proto.v1.FileTransferProgress.newBuilder()
                            .setCurrentFile(flavor.displayName() + "-installer.jar")
                            .setBytesReceived(download.bytes())
                            .setBytesTotal(download.bytes())
                            .setSource(installerDownloadSource(flavor, download.sourceUrl()))
                            .setCurrentFileUrl(download.sourceUrl())
                            .build())
                    .build());
            LOG.info("已下载 {} installer：{}（{} 字节，来源 {}，SHA1 {}）", flavor.displayName(),
                    installerJar, download.bytes(),
                    download.fromCache() ? "本地缓存" : download.sourceUrl(), installerSha1);

            checkCancelled(cancelled);

            // ---- 阶段 4：运行 installer ----
            emit.accept(stage(InstallStage.INSTALL_STAGE_RUNNING_INSTALLER, 0.16,
                    "正在运行 " + flavor.displayName() + " 官方安装器…"));
            runInstallerWithRetry(flavor, params, installerJar, gameRoot, emit, cancelled, warnings);

            checkCancelled(cancelled);

            // ---- 阶段 5：校验产物 ----
            String expected = expectedVersionId(flavor, params.minecraftVersion(), loaderVersion);
            Path versionJson = game.versionDir(expected).resolve(expected + ".json");
            String versionId = expected;
            if (!Files.isRegularFile(versionJson)) {
                // installer 自己命名（NeoForge 有时带后缀），退一步扫一遍 versions/
                versionId = findInstalledVersion(flavor, loaderVersion);
                if (versionId == null) {
                    throw new IOException("安装器报告成功，但 versions/ 里找不到 "
                            + flavor.displayName() + " " + loaderVersion + " 的版本配置");
                }
                versionJson = game.versionDir(versionId).resolve(versionId + ".json");
                warnings.add("安装器的版本目录名为 " + versionId + "（已自动识别）");
            }

            emit.accept(stage(InstallStage.INSTALL_STAGE_FINALIZING, 0.98, "正在完成安装…"));
            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;

            emit.accept(InstallProgress.newBuilder()
                    .setStage(InstallStage.INSTALL_STAGE_COMPLETED)
                    .setStageProgress(1.0)
                    .setOverallProgress(1.0)
                    .setMessage(flavor.displayName() + " " + loaderVersion + " 安装完成")
                    .setSummary(InstallSummary.newBuilder()
                            .setSuccess(true)
                            .setInstalledVersionId(versionId)
                            .setLoader(flavor.kind)
                            .setLoaderVersion(loaderVersion)
                            .setElapsedMs(elapsedMs)
                            .addAllWarnings(warnings)
                            .build())
                    .build());

            LOG.info("{} 安装完成：versionId={} loader={} 用时 {} ms",
                    flavor.displayName(), versionId, loaderVersion, elapsedMs);
            return new InstallOutcome(versionId, loaderVersion, elapsedMs, warnings);
        } finally {
            try {
                Files.deleteIfExists(installerJar);
            } catch (IOException e) {
                LOG.debug("清理 installer 临时文件失败：{}", installerJar);
            }
        }
    }

    // ------------------------------------------------------------------
    //  子进程
    // ------------------------------------------------------------------

    /**
     * 带重试地运行官方 installer。
     *
     * <p>为什么必须重试：NeoForge / Forge 的 installer（installer-tools）自己的下载器
     * **没有重试**，只要有一个库读超时（受限网络 + 代理长连接很常见）就直接
     * {@code These libraries failed to download. Try again.} 并退出 1。
     * 而它已经下好的库会留在 {@code libraries/} 里，所以重跑一次几乎必然成功。
     *
     * <p>只对**网络类**失败重试（下载失败 / 读超时 / 连接重置），
     * 取消与确定性错误（例如缺 Java、原版没装）不重试——那只会把同一个错误重演三遍。
     */
    private void runInstallerWithRetry(Flavor flavor, InstallParams params, Path installerJar,
                                       Path gameRoot, Consumer<InstallProgress> emit,
                                       BooleanSupplier cancelled, List<String> warnings)
            throws IOException {
        for (int attempt = 1; ; attempt++) {
            warnings.clear();
            try {
                runInstaller(flavor, params, installerJar, gameRoot, emit, cancelled, warnings);
                return;
            } catch (InstallCancelledException e) {
                throw e;
            } catch (IOException e) {
                if (attempt >= INSTALLER_ATTEMPTS || !isRetryableInstallerFailure(e)) {
                    throw e;
                }
                long backoffMs = Math.min(8000L, 2000L * attempt);
                LOG.warn("{} installer 第 {}/{} 次运行失败，{}ms 后重试：{}",
                        flavor.displayName(), attempt, INSTALLER_ATTEMPTS, backoffMs, e.toString());
                emit.accept(stage(InstallStage.INSTALL_STAGE_RUNNING_INSTALLER, 0.16,
                        "安装器下载依赖失败（" + shorten(e.getMessage()) + "），"
                                + (backoffMs / 1000) + " 秒后自动重试（第 " + (attempt + 1) + "/"
                                + INSTALLER_ATTEMPTS + " 次；已下载的库会复用）"));
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("等待安装器重试时被中断", interrupted);
                }
                checkCancelled(cancelled);
            }
        }
    }

    /** 只把网络抖动当可重试；其它错误原样抛出。 */
    static boolean isRetryableInstallerFailure(IOException failure) {
        if (failure == null) {
            return false;
        }
        String message = failure.getMessage() == null ? "" : failure.getMessage().toLowerCase(Locale.ROOT);
        return message.contains("failed to download")
                || message.contains("these libraries failed")
                || message.contains("read timed out")
                || message.contains("sockettimeout")
                || message.contains("connection reset")
                || message.contains("timed out")
                || message.contains("超时")
                || message.contains("error during installation");
    }

    private static String shorten(String message) {
        if (message == null || message.isBlank()) {
            return "未知原因";
        }
        String single = message.replace('\n', ' ').replace('\r', ' ').trim();
        return single.length() <= 80 ? single : single.substring(0, 80) + "…";
    }

    private void runInstaller(Flavor flavor, InstallParams params, Path installerJar, Path gameRoot,
                              Consumer<InstallProgress> emit, BooleanSupplier cancelled,
                              List<String> warnings) throws IOException {

        List<String> command = new ArrayList<>();
        command.add(windowlessJava(params.javaPath()));
        // 官方 installer 用 HttpURLConnection 下库，只认 -Dhttp(s).proxyHost；
        // 代理参数必须放在 -jar 之前，写在后面会被当成应用参数静默失效。
        List<String> proxyArgs = NetworkPolicy.jvmProxyArgs();
        if (!proxyArgs.isEmpty()) {
            command.addAll(proxyArgs);
            LOG.info("安装器走代理：{}", NetworkPolicy.describe());
            emit.accept(stage(InstallStage.INSTALL_STAGE_RUNNING_INSTALLER, 0.16,
                    "安装器将经代理 " + NetworkPolicy.describe() + " 下载依赖"));
        }
        command.add("-jar");
        command.add(installerJar.toString());
        command.add("--installClient");
        command.add(gameRoot.toString());

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(gameRoot.toFile());
        builder.redirectErrorStream(true);
        LOG.info("运行安装器：{}", String.join(" ", command));

        Process process = builder.start();

        // 用虚拟线程读输出：installer 输出很多，阻塞读会占住调用线程
        Thread reader = Thread.ofVirtual().name("forge-installer-output").start(() -> {
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                int lines = 0;
                double progress = 0.16;
                while ((line = in.readLine()) != null) {
                    lines++;
                    progress = Math.min(0.95, progress + 0.0009);
                    emitLog(emit, line, progress);
                    if (line.contains("You need to run the launcher first")
                            || line.contains("There was an error during installation")) {
                        synchronized (warnings) {
                            warnings.add(line.trim());
                        }
                    }
                    if (lines % 40 == 0) {
                        emit.accept(stage(InstallStage.INSTALL_STAGE_RUNNING_INSTALLER, progress,
                                "安装器输出 " + lines + " 行…"));
                    }
                }
            } catch (IOException e) {
                LOG.debug("读取安装器输出结束：{}", e.toString());
            }
        });

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(params.timeoutMs());
        try {
            while (process.isAlive()) {
                if (cancelled.getAsBoolean()) {
                    process.destroy();
                    process.waitFor(5, TimeUnit.SECONDS);
                    if (process.isAlive()) {
                        process.destroyForcibly();
                    }
                    throw new InstallCancelledException();
                }
                if (System.nanoTime() > deadline) {
                    process.destroyForcibly();
                    throw new IOException("安装器超时（" + params.timeoutMs() / 1000 + " 秒）");
                }
                if (!process.waitFor(400, TimeUnit.MILLISECONDS)) {
                    continue;
                }
            }
            reader.join(Duration.ofSeconds(5).toMillis());
            int exit = process.exitValue();
            LOG.info("安装器退出码：{}", exit);
            if (exit != 0) {
                synchronized (warnings) {
                    throw new IOException(flavor.displayName() + " 安装器退出码 " + exit
                            + (warnings.isEmpty() ? "" : "：" + warnings.get(warnings.size() - 1)));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new IOException("等待安装器时被中断", e);
        }
    }

    private void emitLog(Consumer<InstallProgress> emit, String line, double progress) {
        if (line == null || line.isBlank()) {
            return;
        }
        String trimmed = line.trim();
        // installer 会输出上千行 "Patching ..."，全都当成正文日志即可；
        // 只有错误/关键节点升级成 WARN，方便用户扫。
        LogLevel level = trimmed.startsWith("Patching") ? LogLevel.LOG_LEVEL_DEBUG
                : trimmed.contains("error") || trimmed.contains("failed")
                        ? LogLevel.LOG_LEVEL_WARN
                        : LogLevel.LOG_LEVEL_INFO;
        emit.accept(InstallProgress.newBuilder()
                .setStage(InstallStage.INSTALL_STAGE_RUNNING_INSTALLER)
                .setStageProgress(progress)
                .setOverallProgress(progress)
                .setMessage(trimmed)
                .setLog(org.dendrite.proto.v1.InstallLogLine.newBuilder()
                        .setLevel(level)
                        .setText(trimmed)
                        .build())
                .build());
    }

    // ------------------------------------------------------------------
    //  URL / 命名
    // ------------------------------------------------------------------

    /** Forge 与 NeoForge 的 installer 坐标规则不同，这里统一算出来。 */
    static String installerUrl(Flavor flavor, String minecraftVersion, String loaderVersion) {
        return switch (flavor) {
            case FORGE -> FORGE_MAVEN + "/net/minecraftforge/forge/"
                    + minecraftVersion + "-" + loaderVersion + "/forge-"
                    + minecraftVersion + "-" + loaderVersion + "-installer.jar";
            case NEOFORGE -> NEOFORGE_MAVEN + "/releases/net/neoforged/neoforge/"
                    + loaderVersion + "/neoforge-" + loaderVersion + "-installer.jar";
        };
    }

    /** installer 会写出的版本目录名。 */
    static String expectedVersionId(Flavor flavor, String minecraftVersion, String loaderVersion) {
        return flavor == Flavor.FORGE
                ? minecraftVersion + "-forge-" + loaderVersion
                : "neoforge-" + loaderVersion;
    }

    /** 兜底：扫 versions/ 找匹配加载器的目录。 */
    private String findInstalledVersion(Flavor flavor, String loaderVersion) {
        Path versionsDir = game.versionsDir();
        if (!Files.isDirectory(versionsDir)) {
            return null;
        }
        boolean forge = flavor == Flavor.FORGE;
        try (var stream = Files.list(versionsDir)) {
            return stream.filter(Files::isDirectory)
                    .map(path -> path.getFileName().toString())
                    .filter(name -> {
                        String lower = name.toLowerCase(Locale.ROOT);
                        if (forge) {
                            return lower.contains("-forge-" + loaderVersion.toLowerCase(Locale.ROOT));
                        }
                        return lower.startsWith("neoforge-")
                                && lower.contains(loaderVersion.toLowerCase(Locale.ROOT));
                    })
                    .findFirst()
                    .orElse(null);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * 保证 {@code launcher_profiles.json} 存在。
     *
     * <p>官方 installer 用这个文件判断"目标目录是不是一个 Minecraft 目录"，
     * 缺了它就直接退出（实测报 "you need to run the launcher first!"）。
     * 我们自己就是启动器，所以替它写一个最小可用的即可。
     */
    static void ensureLauncherProfiles(Path gameRoot) {
        Path file = gameRoot.resolve("launcher_profiles.json");
        if (Files.isRegularFile(file)) {
            return;
        }
        String json = "{\"profiles\":{},\"settings\":{\"gameDir\":\"\",\"javaDir\":\"\","
                + "\"javaArgs\":\"\",\"lastUsed\":\"\"},\"version\":3}";
        try {
            Files.writeString(file, json, StandardCharsets.UTF_8);
            LOG.info("已写入 launcher_profiles.json（官方 installer 的前置条件）：{}", file);
        } catch (IOException e) {
            LOG.warn("写入 launcher_profiles.json 失败：{}", e.toString());
        }
    }

    /** 与启动链路一致：Windows 上优先用 javaw，避免弹控制台窗口。 */
    static String windowlessJava(String javaPath) {
        return org.dendrite.core.launch.LaunchCommandBuilder.preferWindowlessJava(javaPath);
    }

    // ------------------------------------------------------------------

    private String fetchInstallerSha1(String installerUrl, MirrorRules.Mode mode) throws IOException {
        IOException failure = new IOException("所有候选源均无法提供有效 installer SHA1：" + installerUrl);
        // 旁文件遵守同一镜像模式；只用第一个有效哈希，后续下载候选不能替换它。
        for (String url : mirrors.resolve(installerUrl + ".sha1", mode)) {
            try {
                String sha1 = parseInstallerSha1(fetchText(url));
                LOG.info("installer SHA1 来源：{}，SHA1 {}", url, sha1);
                return sha1;
            } catch (IOException e) {
                failure.addSuppressed(new IOException("读取 installer SHA1 失败：" + url, e));
                if (Thread.currentThread().isInterrupted()) {
                    throw failure;
                }
                LOG.warn("installer SHA1 候选失败 {}：{}", url, e.toString());
            }
        }
        throw failure;
    }

    /** Maven SHA1 旁文件只能包含 40 位十六进制，允许首尾空白并统一为小写。 */
    static String parseInstallerSha1(String text) throws IOException {
        String sha1 = text == null ? "" : text.trim();
        if (!sha1.matches("[0-9a-fA-F]{40}")) {
            throw new IOException("installer SHA1 旁文件不是有效的 40 位十六进制");
        }
        return sha1.toLowerCase(Locale.ROOT);
    }

    /** 使用实际成功 URL 判定来源，未知镜像不标成官方或 BMCLAPI。 */
    static DownloadSource installerDownloadSource(Flavor flavor, String sourceUrl) {
        if (sourceUrl == null || sourceUrl.isBlank()) {
            return DownloadSource.DOWNLOAD_SOURCE_UNSPECIFIED;
        }
        String host = URI.create(sourceUrl).getHost();
        String officialHost = URI.create(flavor == Flavor.FORGE ? FORGE_MAVEN : NEOFORGE_MAVEN).getHost();
        if (officialHost.equalsIgnoreCase(host)) {
            return flavor.downloadSource;
        }
        if (URI.create(MirrorRules.BMCLAPI_ROOT).getHost().equalsIgnoreCase(host)) {
            return DownloadSource.DOWNLOAD_SOURCE_BMCLAPI;
        }
        return DownloadSource.DOWNLOAD_SOURCE_CUSTOM;
    }

    private JsonElement fetchJson(String url) throws IOException {
        String text = fetchText(url);
        try {
            return JsonParser.parseString(text);
        } catch (JsonParseException e) {
            throw new IOException("JSON 清单解析失败 @" + url, e);
        }
    }

    private String fetchText(String url) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "DendriteLauncher")
                .timeout(Duration.ofSeconds(20))
                .GET()
                .build();
        // 请求自身的 timeout 不覆盖所有同步 DNS/响应体卡住场景；整体任务也必须有界。
        var task = new java.util.concurrent.FutureTask<HttpResponse<String>>(() -> http.send(
                request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)));
        Thread.ofVirtual().name("installer-metadata-http").start(task);
        try {
            HttpResponse<String> response = task.get(20_100, TimeUnit.MILLISECONDS);
            if (response.statusCode() / 100 != 2) {
                throw new IOException("HTTP " + response.statusCode() + " @" + url);
            }
            return response.body();
        } catch (java.util.concurrent.TimeoutException e) {
            task.cancel(true);
            throw new java.net.http.HttpTimeoutException("安装器元数据请求整体超时 @" + url);
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof IOException io) {
                throw io;
            }
            throw new IOException("安装器元数据请求失败 @" + url, e.getCause());
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            throw new IOException("请求被中断 @" + url, e);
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
