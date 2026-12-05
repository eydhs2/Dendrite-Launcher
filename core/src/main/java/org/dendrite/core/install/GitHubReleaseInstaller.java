package org.dendrite.core.install;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.dendrite.core.download.DownloadResult;
import org.dendrite.core.download.DownloadSpec;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.NetworkPolicy;
import org.dendrite.core.download.ResumableDownloader;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.proto.v1.DownloadSource;
import org.dendrite.proto.v1.FileTransferProgress;
import org.dendrite.proto.v1.InstallLogLine;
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
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 「只在 GitHub Releases 发版」的加载器安装器：**Cleanroom 与 Forbric 共用一套流程**。
 *
 * <p>为什么它们能共用：两家的自动安装方式在骨架上完全一致——
 * <ol>
 *   <li>发行版只在 GitHub Releases 上（没有 maven / meta API 能列出"哪个版本对哪个 MC"）；</li>
 *   <li>发行物里都有一个 **installer jar**，并且都支持**无头命令行**，由它自己下库、
 *       自己写 {@code versions/<id>/<id>.json}；</li>
 *   <li>GitHub 的 asset API 提供 {@code digest}（{@code sha256:<hex>}），
 *       这是**外部权威校验值**，可以在下载前就钉死。</li>
 * </ol>
 * 差异只有三处，全部收进 {@link Flavor}：
 *
 * <table>
 *   <caption>两家 installer 的差异（均于 2026-11 实测）</caption>
 *   <tr><th></th><th>Cleanroom</th><th>Forbric</th></tr>
 *   <tr><td>资产名</td><td>{@code cleanroom-<ver>-installer.jar}</td>
 *       <td>{@code forbric-kernel-installer-<ver>.jar}</td></tr>
 *   <tr><td>无头调用</td><td>{@code client --dir <game> --yes --json --no-gui}</td>
 *       <td>{@code --dir <game>}[{@code --mc <ver>}]</td></tr>
 *   <tr><td>版本目录</td><td>{@code versions/Cleanroom-<ver>/}</td>
 *       <td>{@code versions/<MC>-forbric/}</td></tr>
 * </table>
 *
 * <p><b>校验策略</b>：只认 GitHub API 给的 sha256 digest。拿不到 digest 就**拒绝安装**
 * （报错原文会写进用户可见消息）——绝不出现"下载完自己算一遍哈希再和自己比"的自证。
 *
 * <p><b>关于 --mc</b>：Forbric 的 installer 有自己的"钉版"（{@code Pins}：当前发行版钉
 * mc=26.2 / forge=26.2-65.0.1 / neoforge=26.2.0.88），给它一个不在钉版里的 {@code --mc}
 * 会让它花上十几分钟去组装一个必然失败的游戏。所以这里**不传 --mc**，装完再按产物
 * 版本目录名如实回报实际装到哪个 MC 上；确实比请求的版本不同就给 warning。
 */
public final class GitHubReleaseInstaller {

    private static final Logger LOG = LoggerFactory.getLogger(GitHubReleaseInstaller.class);

    private static final String API_ROOT = "https://api.github.com/repos/";

    /**
     * installer 默认超时。
     *
     * <p>Forbric 首次安装要下载 Forge/NeoForge 并把两个修补版合并成一个游戏 jar，
     * 官方文档写明"好几次分钟"、磁盘峰值约 730MB；Cleanroom 要下 1.12.2 与十几个库。
     * 20 分钟（ForgeInstaller 的默认值）在慢网下不够，这里给 45 分钟。
     */
    private static final long DEFAULT_TIMEOUT_MS = 45L * 60 * 1000;

    /**
     * installer 运行次数上限。
     *
     * <p>这类 installer 与 Forge 的 installer-tools 一样，自己的下载器失败即整体退出，
     * 但**已下载的产物会留在本地**（Forbric 在 {@code .forbric-build/}，Cleanroom 在
     * installer 缓存里），所以重跑一次几乎必然成功。两次足够覆盖常见网络抖动，
     * 又不至于把一次真的要 20 分钟的失败重演三遍。
     */
    private static final int INSTALLER_ATTEMPTS = 2;

    /** 支持的加载器及其发行版规则（规则来自各自官方发行物，实测见类注释）。 */
    public enum Flavor {
        CLEANROOM(LoaderKind.LOADER_KIND_CLEANROOM, "Cleanroom", "CleanroomMC/Cleanroom",
                Pattern.compile("^cleanroom-(.+)-installer\\.jar$"), "1.12.2"),
        FORBRIC(LoaderKind.LOADER_KIND_FORBRIC, "Forbric",
                "Ray-T-r/Minecraft-Forbric-mod-loader",
                Pattern.compile("^forbric-kernel-installer-(.+)\\.jar$"), "");

        private final LoaderKind kind;
        private final String displayName;
        private final String repo;
        private final Pattern installerAsset;
        private final String supportedMinecraft;

        Flavor(LoaderKind kind, String displayName, String repo, Pattern installerAsset,
               String supportedMinecraft) {
            this.kind = kind;
            this.displayName = displayName;
            this.repo = repo;
            this.installerAsset = installerAsset;
            this.supportedMinecraft = supportedMinecraft;
        }

        public LoaderKind kind() {
            return kind;
        }

        public String displayName() {
            return displayName;
        }

        public String repo() {
            return repo;
        }

        /**
         * 该加载器是否只支持某一个固定 MC 版本。
         *
         * <p>Cleanroom 的 {@code install_profile.json} 里 {@code minecraft} 恒为 1.12.2，
         * 拿别的版本去装只会在 installer 内部失败，所以提前拦住并给出可读原因。
         *
         * @return 固定版本号；空串表示由 installer 自己决定（Forbric 钉自己的版本）
         */
        public String supportedMinecraft() {
            return supportedMinecraft;
        }

        /** 资产名 → 加载器版本号；不是 installer 资产时返回 null。 */
        public String installerVersion(String assetName) {
            if (assetName == null) {
                return null;
            }
            Matcher matcher = installerAsset.matcher(assetName.trim());
            return matcher.matches() ? matcher.group(1) : null;
        }

        /**
         * installer 会写出的版本目录名。
         *
         * @param minecraftVersion Forbric 用（{@code <MC>-forbric}）；Cleanroom 忽略它
         */
        public String expectedVersionId(String loaderVersion, String minecraftVersion) {
            return switch (this) {
                case CLEANROOM -> "Cleanroom-" + loaderVersion;
                case FORBRIC -> {
                    if (minecraftVersion == null || minecraftVersion.isBlank()) {
                        yield "";
                    }
                    yield minecraftVersion.trim() + "-forbric";
                }
            };
        }

        /** 协议枚举 → 安装口味；不支持返回 null。 */
        public static Flavor of(LoaderKind kind) {
            if (kind == LoaderKind.LOADER_KIND_CLEANROOM) {
                return CLEANROOM;
            }
            if (kind == LoaderKind.LOADER_KIND_FORBRIC) {
                return FORBRIC;
            }
            return null;
        }
    }

    /** 一条可安装的发行版（只保留 installer 资产）。 */
    public record Release(
            String version,
            String tag,
            boolean prerelease,
            String publishedAt,
            String assetName,
            String assetUrl,
            /** GitHub API 给的 {@code sha256:<hex>} 规整后的 64 位小写十六进制；空串表示拿不到。 */
            String sha256) {
    }

    /** 安装参数。 */
    public record InstallParams(
            String minecraftVersion,
            String loaderVersion,
            String javaPath,
            MirrorRules.Mode mirrorMode,
            long timeoutMs) {

        public InstallParams {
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

    public GitHubReleaseInstaller(MirrorRules mirrors, ResumableDownloader downloader,
                                 GameDirectory game) {
        this.mirrors = mirrors;
        this.downloader = downloader;
        this.game = game;
        this.http = NetworkPolicy.newClientBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20))
                .build();
    }

    // ------------------------------------------------------------------
    //  发行版清单
    // ------------------------------------------------------------------

    /**
     * 拉取某个加载器的可安装发行版（新 → 旧）。
     *
     * @param minecraftVersion 目标 MC；Cleanroom 会据此拦掉不支持的版本
     */
    public List<Release> releases(Flavor flavor, String minecraftVersion) throws IOException {
        String fixed = flavor.supportedMinecraft();
        if (!fixed.isEmpty() && minecraftVersion != null && !minecraftVersion.isBlank()
                && !fixed.equals(minecraftVersion.trim())) {
            throw new IOException(flavor.displayName() + " 只支持 Minecraft " + fixed
                    + "（官方 install_profile.json 固定为 " + fixed + "），不支持 "
                    + minecraftVersion.trim());
        }
        String body = fetchText(API_ROOT + flavor.repo() + "/releases?per_page=30");
        return parseReleases(flavor, body, minecraftVersion);
    }

    /** 版本列表（给 UI 用）。 */
    public List<LoaderVersion> listLoaderVersions(Flavor flavor, String minecraftVersion)
            throws IOException {
        List<Release> releases = releases(flavor, minecraftVersion);
        List<LoaderVersion> versions = new ArrayList<>(releases.size());
        for (int index = 0; index < releases.size(); index++) {
            Release release = releases.get(index);
            StringBuilder note = new StringBuilder();
            if (release.prerelease()) {
                note.append("预发布 · ");
            }
            note.append(release.assetName());
            if (release.sha256().isEmpty()) {
                note.append(" · 该资产无 sha256，无法校验，不能自动安装");
            }
            versions.add(LoaderVersion.newBuilder()
                    .setVersion(release.version())
                    .setIsLatest(index == 0)
                    .setIsRecommended(index == 0 && !release.prerelease())
                    .setNote(note.toString())
                    .build());
        }
        LOG.info("{} 发行版：{} 共 {} 个可安装", flavor.displayName(), flavor.repo(), versions.size());
        return versions;
    }

    /**
     * 纯解析：从 GitHub {@code /releases} 响应里挑出 installer 资产。
     *
     * <p>只认资产名匹配 {@link Flavor} 里那条正则的 jar。同一发行版里还有
     * {@code -universal.jar} / {@code .zip} / {@code .bat}，它们**不是**安装入口，
     * 混进来会装错或直接跑不起来。
     */
    static List<Release> parseReleases(Flavor flavor, String json, String minecraftVersion) {
        List<Release> releases = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return releases;
        }
        JsonArray array;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonArray()) {
                return releases;
            }
            array = parsed.getAsJsonArray();
        } catch (JsonParseException e) {
            return releases;
        }
        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject release = element.getAsJsonObject();
            String tag = stringOf(release, "tag_name");
            boolean prerelease = release.has("prerelease") && release.get("prerelease").isJsonPrimitive()
                    && release.get("prerelease").getAsBoolean();
            String published = stringOf(release, "published_at");
            if (!release.has("assets") || !release.get("assets").isJsonArray()) {
                continue;
            }
            for (JsonElement assetElement : release.getAsJsonArray("assets")) {
                if (!assetElement.isJsonObject()) {
                    continue;
                }
                JsonObject asset = assetElement.getAsJsonObject();
                String name = stringOf(asset, "name");
                String url = stringOf(asset, "browser_download_url");
                String version = flavor.installerVersion(name);
                if (version == null || version.isBlank() || url.isBlank()) {
                    continue;
                }
                if (!isSafeVersionId(version)) {
                    LOG.warn("{} 的资产名里的版本号不安全，已跳过：{}", flavor.displayName(), name);
                    continue;
                }
                releases.add(new Release(version, tag, prerelease, published, name, url,
                        FileDigest.parseGithubSha256(stringOf(asset, "digest"))));
                break;
            }
        }
        // 新版在前：tag 不一定能直接比较（0.3.1-beta2 vs 0.3.0），按发布时间排最稳
        releases.sort(Comparator.comparing(Release::publishedAt).reversed());
        return releases;
    }

    private static String stringOf(JsonObject object, String key) {
        if (!object.has(key) || object.get(key).isJsonNull() || !object.get(key).isJsonPrimitive()) {
            return "";
        }
        return object.get(key).getAsString();
    }

    /**
     * 版本号 / 版本目录名是否安全。
     *
     * <p>这些字符串来自 GitHub 资产名与 {@code versions/} 目录列表，都要拼进路径。
     * 只放行"字母数字 + . _ + -"，其余（尤其 {@code ..} 与路径分隔符）一律拒绝：
     * 一个 {@code ../..} 就能把安装写到游戏目录外面去。
     */
    static boolean isSafeVersionId(String id) {
        if (id == null || id.isBlank()) {
            return false;
        }
        String value = id.trim();
        if (value.contains("..")) {
            return false;
        }
        return value.matches("[A-Za-z0-9._+-]+");
    }

    // ------------------------------------------------------------------
    //  安装
    // ------------------------------------------------------------------

    /**
     * 下载并运行官方 installer。
     *
     * @param emit      进度回调（调用方补 task_id / sequence）
     * @param cancelled 取消检查；返回 true 时尽快中止
     */
    public InstallOutcome install(Flavor flavor, InstallParams params,
                                  Consumer<InstallProgress> emit, BooleanSupplier cancelled)
            throws IOException {

        long startedAt = System.nanoTime();
        List<String> warnings = new ArrayList<>();
        String name = flavor.displayName();

        // ---- 阶段 1：选发行版 ----
        emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.02,
                "正在读取 " + name + " 的 GitHub 发行版…"));
        List<Release> releases = releases(flavor, params.minecraftVersion());
        if (releases.isEmpty()) {
            throw new IOException("GitHub 上没有可用于 " + params.minecraftVersion() + " 的 "
                    + name + " 安装包（" + flavor.repo() + " 的 Releases 无 installer 资产）");
        }
        Release release = select(releases, params.loaderVersion());
        if (release == null) {
            throw new IOException("找不到 " + name + " 发行版 " + params.loaderVersion()
                    + "；可选：" + releases.stream().map(Release::version).toList());
        }
        if (release.sha256().isEmpty()) {
            // 没有外部校验值就不装：这是硬规矩，不给"跳过校验"的开关
            throw new IOException("GitHub 没有为 " + release.assetName()
                    + " 提供 sha256 digest，缺少可信校验值，拒绝自动安装");
        }

        String minecraftVersion = params.minecraftVersion() == null
                ? "" : params.minecraftVersion().trim();
        String expectedId = flavor.expectedVersionId(release.version(), minecraftVersion);
        emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.05,
                "已选定 " + name + " " + release.version() + "（" + release.assetName() + "）"));

        checkCancelled(cancelled);

        // ---- 阶段 2：准备目录（installer 的 launcher_profiles.json 前置条件）----
        Path gameRoot = game.root();
        Files.createDirectories(gameRoot);
        ForgeInstaller.ensureLauncherProfiles(gameRoot);

        // ---- 阶段 3：下载 installer（强制 sha256）----
        Path installerJar = Files.createTempFile("dendrite-"
                + flavor.name().toLowerCase(Locale.ROOT) + "-", "-installer.jar");
        try {
            emit.accept(stage(InstallStage.INSTALL_STAGE_DOWNLOADING, 0.08,
                    "正在下载 " + release.assetName() + "…"));
            long bytes = downloadInstaller(release, installerJar, params, emit, cancelled);
            emit.accept(InstallProgress.newBuilder()
                    .setStage(InstallStage.INSTALL_STAGE_DOWNLOADING)
                    .setStageProgress(1.0)
                    .setOverallProgress(0.15)
                    .setMessage(name + " 安装包已下载并通过 SHA-256 校验")
                    .setTransfer(FileTransferProgress.newBuilder()
                            .setCurrentFile(release.assetName())
                            .setBytesReceived(bytes)
                            .setBytesTotal(bytes)
                            .setSource(DownloadSource.DOWNLOAD_SOURCE_CUSTOM)
                            .setCurrentFileUrl(release.assetUrl())
                            .build())
                    .build());

            checkCancelled(cancelled);

            // ---- 阶段 4：无头运行 installer（含重试）----
            runWithRetry(flavor, params, installerJar, gameRoot, release, emit, cancelled,
                    warnings);

            checkCancelled(cancelled);

            // ---- 阶段 5：校验产物 ----
            emit.accept(stage(InstallStage.INSTALL_STAGE_FINALIZING, 0.97,
                    "正在校验 " + name + " 版本配置…"));
            String versionId = verifyVersion(minecraftVersion, expectedId, release, flavor,
                    warnings);

            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;
            emit.accept(InstallProgress.newBuilder()
                    .setStage(InstallStage.INSTALL_STAGE_COMPLETED)
                    .setStageProgress(1.0)
                    .setOverallProgress(1.0)
                    .setMessage(name + " " + release.version() + " 安装完成")
                    .setSummary(InstallSummary.newBuilder()
                            .setSuccess(true)
                            .setInstalledVersionId(versionId)
                            .setLoader(flavor.kind())
                            .setLoaderVersion(release.version())
                            .setTotalDownloadedBytes(bytes)
                            .setElapsedMs(elapsedMs)
                            .addAllWarnings(warnings)
                            .build())
                    .build());

            LOG.info("{} 安装完成：versionId={} loader={} 用时 {} ms", name, versionId,
                    release.version(), elapsedMs);
            return new InstallOutcome(versionId, release.version(), elapsedMs, warnings);
        } finally {
            try {
                Files.deleteIfExists(installerJar);
            } catch (IOException e) {
                LOG.debug("清理 installer 临时文件失败：{}", installerJar);
            }
        }
    }

    /** 指定版本优先；没指定就选最新非预发布，再退到最新。 */
    private static Release select(List<Release> releases, String loaderVersion) {
        if (loaderVersion != null && !loaderVersion.isBlank()) {
            String wanted = loaderVersion.trim();
            for (Release release : releases) {
                if (release.version().equalsIgnoreCase(wanted)
                        || release.tag().equalsIgnoreCase(wanted)) {
                    return release;
                }
            }
            return null;
        }
        for (Release release : releases) {
            if (!release.prerelease()) {
                return release;
            }
        }
        return releases.get(0);
    }

    // ------------------------------------------------------------------
    //  下载
    // ------------------------------------------------------------------

    private long downloadInstaller(Release release, Path target, InstallParams params,
                                   Consumer<InstallProgress> emit, BooleanSupplier cancelled)
            throws IOException {
        String expected = FileDigest.parseSha256(release.sha256());
        if (expected.isEmpty()) {
            throw new IOException("缺少可信 sha256（" + release.assetName() + "），拒绝下载");
        }
        List<String> candidates = mirrors.resolve(release.assetUrl(), params.mirrorMode());
        LOG.info("下载 {}（sha256 {}，候选 {}）", release.assetName(), expected, candidates);
        DownloadResult result = downloader.download(
                // DownloadSpec 只支持 SHA1，GitHub 只给 SHA256：这里先原样落盘，
                // 下面立刻用 API 给的 sha256 校验，对不上就删除并报错。
                new DownloadSpec(release.assetName(), candidates, target, null, -1),
                progress -> emit.accept(InstallProgress.newBuilder()
                        .setStage(InstallStage.INSTALL_STAGE_DOWNLOADING)
                        .setStageProgress(progress.ratio() < 0 ? 0 : Math.max(0, progress.ratio()))
                        .setOverallProgress(0.08 + 0.07 * Math.max(0, progress.ratio()))
                        .setMessage("正在下载 " + release.assetName())
                        .setTransfer(FileTransferProgress.newBuilder()
                                .setCurrentFile(release.assetName())
                                .setBytesReceived(progress.bytesDownloaded())
                                .setBytesTotal(progress.bytesTotal())
                                .setBytesPerSecond(progress.bytesPerSecond())
                                .setEtaSeconds(progress.etaSeconds())
                                .setSource(DownloadSource.DOWNLOAD_SOURCE_CUSTOM)
                                .setCurrentFileUrl(release.assetUrl())
                                .build())
                        .build()));
        checkCancelled(cancelled);

        String actual = FileDigest.sha256(target);
        if (!expected.equals(actual)) {
            Files.deleteIfExists(target);
            throw new IOException("installer SHA-256 校验失败：" + release.assetName()
                    + " 期望 " + expected + "，实际 " + actual + "（已删除下载结果）");
        }
        return result.bytes();
    }

    // ------------------------------------------------------------------
    //  子进程
    // ------------------------------------------------------------------

    /**
     * installer 的命令行参数（不含 JVM 参数，纯函数，便于离线断言）。
     *
     * <p>Cleanroom 的 {@code client} 模式是它的安装入口（{@code --help} 实测列出
     * {@code client / server / mmc / list-versions / uninstall / version}）；
     * {@code --yes} 跳过"这不像 Minecraft 目录"的安全检查（我们自己的目录本来就只保证有
     * {@code versions/}）；{@code --json} 让它输出 NDJSON 事件，进度能解析得干净；
     * {@code --no-gui} 明确走文本界面，避免无显示环境里退化成 AWT 初始化失败。
     *
     * <p>Forbric 只认 {@code --dir}（{@code --help} 实测）；有没有参数决定它开窗口还是走无头。
     */
    static List<String> applicationArguments(Flavor flavor, Path gameRoot, String javaPath) {
        List<String> args = new ArrayList<>();
        switch (flavor) {
            case CLEANROOM -> {
                args.add("client");
                args.add("--dir");
                args.add(gameRoot.toString());
                args.add("--yes");
                args.add("--json");
                args.add("--no-gui");
                if (javaPath != null && !javaPath.isBlank()) {
                    args.add("--java");
                    args.add(javaPath);
                }
            }
            case FORBRIC -> {
                args.add("--dir");
                args.add(gameRoot.toString());
            }
        }
        return List.copyOf(args);
    }

    private void runWithRetry(Flavor flavor, InstallParams params, Path installerJar,
                              Path gameRoot, Release release, Consumer<InstallProgress> emit,
                              BooleanSupplier cancelled, List<String> warnings) throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                runInstaller(flavor, params, installerJar, gameRoot, release, emit, cancelled,
                        warnings);
                return;
            } catch (InstallCancelledException e) {
                throw e;
            } catch (IOException e) {
                if (attempt >= INSTALLER_ATTEMPTS
                        || !ForgeInstaller.isRetryableInstallerFailure(e)) {
                    throw e;
                }
                long backoffMs = 3000L * attempt;
                LOG.warn("{} installer 第 {}/{} 次运行失败，{}ms 后重试：{}", flavor.displayName(),
                        attempt, INSTALLER_ATTEMPTS, backoffMs, e.toString());
                emit.accept(stage(InstallStage.INSTALL_STAGE_RUNNING_INSTALLER, 0.16,
                        "安装器下载依赖失败（" + shorten(e.getMessage()) + "），"
                                + (backoffMs / 1000) + " 秒后自动重试（已下载的产物会复用）"));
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

    private void runInstaller(Flavor flavor, InstallParams params, Path installerJar, Path gameRoot,
                              Release release, Consumer<InstallProgress> emit,
                              BooleanSupplier cancelled, List<String> warnings) throws IOException {

        List<String> command = new ArrayList<>();
        command.add(ForgeInstaller.windowlessJava(params.javaPath()));
        // 代理参数必须在 -jar 之前：写在后面会被当成应用参数静默丢掉
        List<String> proxyArgs = NetworkPolicy.jvmProxyArgs();
        if (!proxyArgs.isEmpty()) {
            command.addAll(proxyArgs);
            LOG.info("安装器走代理：{}", NetworkPolicy.describe());
        }
        // 无显示环境下强制 headless：Forbric 的 Main 会先问 GraphicsEnvironment
        command.add("-Djava.awt.headless=true");
        command.add("-jar");
        command.add(installerJar.toString());
        command.addAll(applicationArguments(flavor, gameRoot, params.javaPath()));

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(gameRoot.toFile());
        builder.redirectErrorStream(true);
        LOG.info("运行 {} 安装器：{}", flavor.displayName(), String.join(" ", command));

        emit.accept(stage(InstallStage.INSTALL_STAGE_RUNNING_INSTALLER, 0.16,
                "正在运行 " + flavor.displayName() + " 官方安装器…"));

        Process process = builder.start();
        List<String> failures = java.util.Collections.synchronizedList(new ArrayList<>());

        Thread reader = Thread.ofVirtual().name("release-installer-output").start(() -> {
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                int lines = 0;
                double progress = 0.16;
                while ((line = in.readLine()) != null) {
                    lines++;
                    progress = Math.min(0.95, progress + 0.0006);
                    String message = describeLine(flavor, line);
                    if (message == null) {
                        continue;
                    }
                    emitLine(emit, flavor, message, progress);
                    String lower = message.toLowerCase(Locale.ROOT);
                    if (lower.contains("failed") || lower.contains("error")
                            || lower.contains("cannot") || lower.contains("\"ok\":false")) {
                        failures.add(message);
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
                    if (!process.waitFor(5, TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                    }
                    throw new InstallCancelledException();
                }
                if (System.nanoTime() > deadline) {
                    process.destroyForcibly();
                    throw new IOException(flavor.displayName() + " 安装器超时（"
                            + params.timeoutMs() / 1000 + " 秒）");
                }
                if (!process.waitFor(400, TimeUnit.MILLISECONDS)) {
                    continue;
                }
            }
            reader.join(Duration.ofSeconds(5).toMillis());
            int exit = process.exitValue();
            LOG.info("{} 安装器退出码：{}", flavor.displayName(), exit);
            if (exit != 0) {
                String last = failures.isEmpty()
                        ? "" : "：" + failures.get(failures.size() - 1);
                throw new IOException(flavor.displayName() + " 安装器退出码 " + exit + last);
            }
            // Cleanroom 用退出码表达结果，但 --json 里 ok:false 也可能配 0 退出，这里兜一层
            synchronized (failures) {
                if (!failures.isEmpty()) {
                    warnings.addAll(failures);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new IOException("等待安装器时被中断", e);
        }
    }

    /**
     * 把 installer 的一行输出变成给用户看的文本；空行等噪音返回 null。
     *
     * <p>Cleanroom 加了 {@code --json} 之后输出是 NDJSON，直接丢给用户太吵：
     * {@code {"event":"stage","name":"…"}} 只取阶段名，其它事件原样保留（里面含错误原因）。
     */
    static String describeLine(Flavor flavor, String line) {
        if (line == null) {
            return null;
        }
        String trimmed = line.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (flavor == Flavor.CLEANROOM && trimmed.startsWith("{") && trimmed.contains("\"event\"")) {
            try {
                JsonObject event = JsonParser.parseString(trimmed).getAsJsonObject();
                String name = event.has("event") ? event.get("event").getAsString() : "";
                if ("stage".equals(name) && event.has("name")) {
                    return "安装器阶段：" + event.get("name").getAsString();
                }
                if ("plan".equals(name)) {
                    return "安装计划：" + (event.has("version")
                            ? event.get("version").getAsString() : "");
                }
                if ("result".equals(name)) {
                    boolean ok = event.has("ok") && event.get("ok").getAsBoolean();
                    return ok ? "安装器报告成功"
                            : "安装器报告失败：" + (event.has("message")
                                    ? event.get("message").getAsString() : trimmed);
                }
            } catch (RuntimeException e) {
                // 不是合法 JSON 就按普通日志输出，别把信息吞掉
                return trimmed;
            }
        }
        return trimmed;
    }

    private void emitLine(Consumer<InstallProgress> emit, Flavor flavor, String message,
                          double progress) {
        String lower = message.toLowerCase(Locale.ROOT);
        LogLevel level = lower.contains("failed") || lower.contains("error")
                || lower.contains("cannot") ? LogLevel.LOG_LEVEL_WARN : LogLevel.LOG_LEVEL_INFO;
        emit.accept(InstallProgress.newBuilder()
                .setStage(InstallStage.INSTALL_STAGE_RUNNING_INSTALLER)
                .setStageProgress(progress)
                .setOverallProgress(progress)
                .setMessage(message)
                .setLog(InstallLogLine.newBuilder()
                        .setLevel(level)
                        .setText("[" + flavor.displayName() + "] " + message)
                        .build())
                .build());
    }

    // ------------------------------------------------------------------
    //  产物校验
    // ------------------------------------------------------------------

    /**
     * 校验 installer 真的写出了版本 JSON，返回最终版本 id。
     *
     * <p>先按契约找 {@code versions/<expected>/<expected>.json}；找不到就扫一遍
     * {@code versions/} 找"像这个加载器"的目录（Forbric 的 MC 版本由 installer 自己钉，
     * 与我们猜的可能不同）。两者都没有就报错——绝不返回"安装成功但找不到版本"。
     */
    private String verifyVersion(String minecraftVersion, String expectedId, Release release,
                                 Flavor flavor, List<String> warnings) throws IOException {
        if (!expectedId.isEmpty() && isSafeVersionId(expectedId)) {
            Path json = game.versionJson(expectedId);
            if (Files.isRegularFile(json)) {
                checkVersionJsonContract(json, expectedId, flavor, warnings);
                String installedMc = minecraftOf(flavor, expectedId);
                if (flavor == Flavor.FORBRIC && !minecraftVersion.isEmpty()
                        && !installedMc.isEmpty() && !installedMc.equals(minecraftVersion)) {
                    warnings.add("Forbric 发行版把基础版本钉在 " + installedMc
                            + "（installer 自身决定），未使用请求的 " + minecraftVersion);
                }
                return expectedId;
            }
        }
        String scanned = findInstalledVersion(flavor);
        if (scanned == null) {
            throw new IOException(flavor.displayName() + " 安装完成但 versions/ 里找不到"
                    + (expectedId.isEmpty() ? "" : " " + expectedId + " 或") + " 该加载器的版本配置");
        }
        Path json = game.versionJson(scanned);
        checkVersionJsonContract(json, scanned, flavor, warnings);
        warnings.add("安装器的版本目录名为 " + scanned + "（已自动识别）");
        String installedMc = minecraftOf(flavor, scanned);
        if (flavor == Flavor.FORBRIC && !minecraftVersion.isEmpty()
                && !installedMc.isEmpty() && !installedMc.equals(minecraftVersion)) {
            warnings.add("Forbric 发行版把基础版本钉在 " + installedMc
                    + "（installer 自身决定），未使用请求的 " + minecraftVersion);
        }
        return scanned;
    }

    /**
     * 版本 JSON 的最小契约：能解析成 JSON 对象、{@code id} 与目录名一致、带 {@code mainClass}。
     *
     * <p>{@code id} 不一致是**硬错误**：启动阶段按目录名找版本、按 json 的 id 认自己，
     * 两者不一致会表现为"装好了但启动时找不到版本"。{@code mainClass} 缺失只记 warning
     * ——上游哪天换了字段名也不该让一次十几分钟的安装白装，但必须让用户知道。
     */
    private static void checkVersionJsonContract(Path json, String versionId, Flavor flavor,
                                                 List<String> warnings) throws IOException {
        checkVersionJsonContractText(() -> {
            try {
                return Files.readString(json, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }, json.toString(), versionId, flavor, warnings);
    }

    /** 契约校验的实际逻辑（与文件系统解耦，便于离线用字符串夹具测试）。 */
    static void checkVersionJsonContractText(java.util.function.Supplier<String> reader,
                                             String label, String versionId, Flavor flavor,
                                             List<String> warnings) throws IOException {
        String text;
        try {
            text = reader.get();
        } catch (RuntimeException e) {
            // 传进来的是"读文件"的 lambda：读不到就抛在这里（未检查异常）
            throw new IOException(flavor.displayName() + " 版本配置无法读取：" + label, e);
        }
        JsonObject object;
        try {
            JsonElement parsed = JsonParser.parseString(text);
            if (!parsed.isJsonObject()) {
                throw new IOException(flavor.displayName() + " 版本配置不是 JSON 对象：" + label);
            }
            object = parsed.getAsJsonObject();
        } catch (JsonParseException e) {
            throw new IOException(flavor.displayName() + " 版本配置不是合法 JSON：" + label, e);
        }
        if (object.has("mainClass") && object.get("mainClass").isJsonPrimitive()
                && !object.get("mainClass").getAsString().isBlank()) {
            LOG.info("{} 版本配置 mainClass={}", flavor.displayName(),
                    object.get("mainClass").getAsString());
        } else {
            warnings.add(flavor.displayName() + " 的版本配置没有 mainClass，启动前请手动检查：" + label);
        }
        if (object.has("id") && !versionId.equals(object.get("id").getAsString())) {
            throw new IOException(flavor.displayName() + " 版本配置里的 id（"
                    + object.get("id").getAsString() + "）与目录名（" + versionId + "）不一致");
        }
    }

    /** {@code versions/} 里像本加载器的目录名（取最近修改的一个）。 */
    private String findInstalledVersion(Flavor flavor) {
        Path versionsDir = game.versionsDir();
        if (!Files.isDirectory(versionsDir)) {
            return null;
        }
        try (var stream = Files.list(versionsDir)) {
            return stream.filter(Files::isDirectory)
                    .map(Path::getFileName)
                    .map(Path::toString)
                    .filter(GitHubReleaseInstaller::isSafeVersionId)
                    .filter(name -> matchesLoaderDir(flavor, name))
                    .filter(name -> Files.isRegularFile(versionsDir.resolve(name).resolve(name + ".json")))
                    .max(Comparator.comparingLong(name ->
                            versionsDir.resolve(name).toFile().lastModified()))
                    .orElse(null);
        } catch (IOException e) {
            LOG.debug("扫描 versions/ 失败：{}", e.toString());
            return null;
        }
    }

    private static boolean matchesLoaderDir(Flavor flavor, String dirName) {
        String lower = dirName.toLowerCase(Locale.ROOT);
        return switch (flavor) {
            case CLEANROOM -> lower.startsWith("cleanroom-");
            case FORBRIC -> lower.endsWith("-forbric");
        };
    }

    /** 版本目录名 → MC 版本（Forbric：{@code <mc>-forbric}）；取不到返回空串。 */
    static String minecraftOf(Flavor flavor, String versionId) {
        if (flavor != Flavor.FORBRIC || versionId == null) {
            return "";
        }
        String lower = versionId.toLowerCase(Locale.ROOT);
        if (!lower.endsWith("-forbric")) {
            return "";
        }
        return versionId.substring(0, versionId.length() - "-forbric".length());
    }

    // ------------------------------------------------------------------

    private String fetchText(String url) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "DendriteLauncher")
                .header("Accept", "application/vnd.github+json")
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();
        try {
            HttpResponse<String> response = http.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() / 100 != 2) {
                String hint = response.statusCode() == 403 || response.statusCode() == 429
                        ? "（GitHub API 限流：未认证请求每小时 60 次，稍后重试）" : "";
                throw new IOException("HTTP " + response.statusCode() + " @" + url + hint);
            }
            return response.body();
        } catch (IOException e) {
            throw e instanceof java.net.http.HttpTimeoutException
                    ? new IOException("读取 GitHub 发行版超时 @" + url, e)
                    : new IOException("读取 GitHub 发行版失败 @" + url, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("请求被中断 @" + url, e);
        }
    }

    private static String shorten(String message) {
        if (message == null || message.isBlank()) {
            return "未知原因";
        }
        String single = message.replace('\n', ' ').replace('\r', ' ').trim();
        return single.length() <= 80 ? single : single.substring(0, 80) + "…";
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
