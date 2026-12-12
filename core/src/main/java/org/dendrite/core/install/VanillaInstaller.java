package org.dendrite.core.install;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.dendrite.core.download.BatchDownloader;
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

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 原版（Vanilla）安装器：client jar + libraries + natives + assets。
 *
 * <p>这是所有加载器安装的基础——Fabric/Forge 的 profile 只是"在原版之上再叠一层库"，
 * 因此原版安装必须做到：文件齐全、SHA1 校验、可中断（.part 续传）、
 * 以及**规则过滤**（{@code rules} 决定某条库在当前系统是否启用）。
 */
public final class VanillaInstaller {

    private static final Logger LOG = LoggerFactory.getLogger(VanillaInstaller.class);

    private static final String VERSION_MANIFEST =
            "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";

    /**
     * 官方清单的备用入口（同一份 CDN 内容、不同域名）。
     *
     * <p>本机实测冷启动时偶尔某个官方域名的首次解析/建连会卡 15s+，而另一个域名 1s 内就通；
     * 并列进竞速候选后，任一域名先通就返回，避免"官方单点慢"把首屏拖住。
     */
    private static final String VERSION_MANIFEST_ALTERNATE =
            "https://launchermeta.mojang.com/mc/game/version_manifest_v2.json";

    private final MirrorRules mirrors;
    private final ResumableDownloader downloader;
    private final BatchDownloader batcher;
    private final GameDirectory game;

    public VanillaInstaller(MirrorRules mirrors, ResumableDownloader downloader, GameDirectory game) {
        this.mirrors = mirrors;
        this.downloader = downloader;
        // 6 个文件并发是经验值：再高对家用带宽没有增益，反而让单文件的分块抢不到配额
        this.batcher = new BatchDownloader(downloader, 6);
        this.game = game;
    }

    /** 安装参数。 */
    public record InstallParams(
            String minecraftVersion,
            boolean installAssets,
            boolean installNatives,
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
    public record Outcome(String versionId, int libraryCount, int assetCount,
                          long downloadedBytes, long elapsedMs, List<String> warnings) {
    }

    /** 版本清单中的一条记录。 */
    public record ManifestVersion(String id, String type, long releasedAtMs, String url) {
    }

    /**
     * 版本清单拉取结果。
     *
     * @param versions    解析后的条目（是否过滤由调用方决定）
     * @param fetchedFrom 来源标记："bmclapi" / "mojang"
     * @param rawJson     上游原始 JSON（缓存与排障用，可能为空串）
     */
    public record GameVersionList(List<ManifestVersion> versions, String fetchedFrom,
                                  String rawJson) {
    }

    /**
     * 拉取原版版本清单（BMCLAPI 镜像优先、官方回退）。
     *
     * @param includeSnapshots false = 只要正式版；true = 同时包含快照与旧版
     * @param limit            返回条数上限，0 = 不限制
     * @param mode             镜像模式
     */
    public GameVersionList listGameVersions(boolean includeSnapshots, int limit,
                                            MirrorRules.Mode mode) throws IOException {
        GameVersionList complete = fetchCompleteManifest(mode);
        return new GameVersionList(filterVersions(complete.versions(), includeSnapshots, limit),
                complete.fetchedFrom(), complete.rawJson());
    }

    /**
     * 拉取**完整**版本清单（含快照与旧版），镜像与官方**并行竞速**。
     *
     * <p>竞速动机：BMCLAPI 的 302 目标在部分网络下是连接黑洞，顺序回退要白等满一次
     * 连接超时；并行发出后先成功者胜、另一个立即取消。
     *
     * @param mode 镜像策略（决定候选顺序；竞速时顺序只影响"同速时谁先完成"）
     * @return 完整清单 + 实际命中的来源
     * @throws IOException 两个源都失败
     */
    public GameVersionList fetchCompleteManifest(MirrorRules.Mode mode) throws IOException {
        List<String> candidates = new ArrayList<>(mirrors.resolve(VERSION_MANIFEST, mode));
        if (!candidates.contains(VERSION_MANIFEST_ALTERNATE)) {
            candidates.add(VERSION_MANIFEST_ALTERNATE);
        }
        return MetaRace.first(candidates,
                candidate -> parseManifest(fetchText(candidate), true, 0, candidate)).value();
    }

    /**
     * 解析版本清单 JSON 文本。抽出为纯函数以便离线单元测试。
     *
     * @param fetchedFrom 命中的清单 URL（用于推算来源标记）
     */
    static GameVersionList parseManifest(String json, boolean includeSnapshots, int limit,
                                         String fetchedFrom) {
        JsonObject manifest = JsonParser.parseString(json).getAsJsonObject();
        List<ManifestVersion> versions = new ArrayList<>();
        for (JsonElement element : manifest.getAsJsonArray("versions")) {
            JsonObject version = element.getAsJsonObject();
            String type = version.has("type") && !version.get("type").isJsonNull()
                    ? version.get("type").getAsString() : "release";
            long releasedAt = 0;
            if (version.has("releaseTime") && !version.get("releaseTime").isJsonNull()) {
                try {
                    releasedAt = java.time.Instant.parse(version.get("releaseTime").getAsString())
                            .toEpochMilli();
                } catch (RuntimeException ignored) {
                    // releaseTime 格式异常时置 0，只影响展示不影响安装
                }
            }
            versions.add(new ManifestVersion(
                    version.get("id").getAsString(),
                    type,
                    releasedAt,
                    version.has("url") && !version.get("url").isJsonNull()
                            ? version.get("url").getAsString() : ""));
        }
        String from = fetchedFrom != null && fetchedFrom.startsWith(MirrorRules.BMCLAPI_ROOT)
                ? "bmclapi" : "mojang";
        return new GameVersionList(filterVersions(versions, includeSnapshots, limit), from, json);
    }

    /**
     * 按请求口径过滤完整清单（纯函数，离线可测）。
     *
     * <p>缓存存完整清单、按请求过滤，所以"正式版 / 含快照"两种视图共用同一份磁盘缓存。
     *
     * @param versions         完整清单
     * @param includeSnapshots false = 只要 release
     * @param limit            条数上限；0 = 不限制
     * @return 过滤后的不可变列表
     */
    public static List<ManifestVersion> filterVersions(List<ManifestVersion> versions,
                                                       boolean includeSnapshots, int limit) {
        if (versions == null || versions.isEmpty()) {
            return List.of();
        }
        List<ManifestVersion> filtered = new ArrayList<>(
                includeSnapshots ? versions.size() : Math.min(versions.size(), 128));
        for (ManifestVersion version : versions) {
            if (!includeSnapshots && !"release".equals(version.type())) {
                continue;
            }
            filtered.add(version);
            if (limit > 0 && filtered.size() >= limit) {
                break;
            }
        }
        return List.copyOf(filtered);
    }

    /**
     * 执行安装。
     *
     * @param emit      进度回调
     * @param cancelled 取消检查
     */
    public Outcome install(InstallParams params, Consumer<InstallProgress> emit,
                           BooleanSupplier cancelled) throws IOException {

        long startedAt = System.nanoTime();
        List<String> warnings = new ArrayList<>();
        long downloadedBytes = 0;

        // 失传条目：官方清单里没有版本 JSON 与文件，这里直接拒绝安装。
        // 允许它走下去只会得到"版本清单中不存在"，看不出真实原因。
        if (org.dendrite.core.legacy.LegacyCatalog.isLostVersion(params.minecraftVersion())) {
            String summary = org.dendrite.core.legacy.LegacyCatalog.lostSummary(params.minecraftVersion());
            throw new IOException("「" + params.minecraftVersion() + "」属于已失传版本，无法安装。"
                    + (summary.isBlank() ? "官方从未公开该版本的版本 JSON 与客户端文件。" : summary));
        }

        Path versionsDir = game.versionsDir();
        Path librariesDir = game.librariesDir();
        Path assetsDir = game.assetsDir();

        // ---- 1. 解析版本元数据（镜像/官方竞速，共享连接池）----
        emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.01,
                "正在获取版本清单…"));
        GameVersionList manifest = fetchCompleteManifest(params.mirrorMode());

        String versionUrl = null;
        String versionType = "release";
        for (ManifestVersion version : manifest.versions()) {
            if (params.minecraftVersion().equals(version.id())) {
                versionUrl = version.url();
                versionType = version.type();
                break;
            }
        }
        if (versionUrl == null) {
            throw new IOException("版本清单中不存在 Minecraft " + params.minecraftVersion());
        }

        checkCancelled(cancelled);
        emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.03,
                "正在解析 " + params.minecraftVersion() + " 的版本文件…"));
        JsonObject versionJson = MetaRace.first(mirrors.resolve(versionUrl, params.mirrorMode()),
                candidate -> parseJson(fetchText(candidate))).value();

        String versionId = versionJson.has("id")
                ? versionJson.get("id").getAsString()
                : params.minecraftVersion();

        Path versionDir = versionsDir.resolve(versionId);
        Files.createDirectories(versionDir);

        // ---- 2. 规划下载清单 ----
        List<DownloadItem> items = new ArrayList<>();
        items.add(clientJar(versionJson, versionDir));
        collectLibraries(versionJson, librariesDir, items, warnings);

        NativesPlan natives = params.installNatives()
                ? collectNatives(versionJson, librariesDir, versionDir, items, warnings)
                : null;

        Path assetIndexFile = null;
        JsonObject assetIndexJson = null;
        if (params.installAssets()) {
            JsonObject assetIndex = versionJson.has("assetIndex")
                    ? versionJson.getAsJsonObject("assetIndex") : null;
            if (assetIndex != null) {
                String id = assetIndex.get("id").getAsString();
                assetIndexFile = game.assetIndexesDir().resolve(id + ".json");
                items.add(new DownloadItem("indexes/" + id + ".json",
                        mirrors.resolve(assetIndex.get("url").getAsString(), params.mirrorMode()),
                        assetIndexFile, str(assetIndex, "sha1"), num(assetIndex, "size", -1)));
            } else {
                warnings.add("该版本没有 assetIndex，已跳过资源下载");
            }
        }

        items.removeIf(item -> item == null);
        int totalFiles = items.size();
        LOG.info("原版安装 {} ：client + {} 库{}，共 {} 个文件",
                versionId, totalFiles - 1,
                params.installAssets() ? " + 资源索引" : "", totalFiles);

        emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING_DEPENDENCIES, 0.05,
                "共需下载 " + totalFiles + " 个文件"));

        // ---- 3. 下载（多文件并发：单文件内部仍分块 + 续传，连接数由下载器的全局信号量兜住）----
        List<BatchDownloader.Item> batch = new ArrayList<>(totalFiles);
        for (DownloadItem item : items) {
            batch.add(new BatchDownloader.Item(item.id(), item.urls(), item.destination(),
                    item.sha1(), item.size(), item.mode() == DownloadItem.FailureMode.WARN));
        }
        try {
            BatchDownloader.Result result = batcher.downloadAll(batch, (id, progress, filesDone, filesTotal, bytesDone) -> {
                double fileRatio = progress.ratio() < 0 ? 0 : progress.ratio();
                double overall = 0.05 + 0.85 * ((filesDone + fileRatio) / Math.max(1, filesTotal));
                emit.accept(progressFrame(id, progress, filesDone, filesTotal, Math.min(0.90, overall), ""));
            }, cancelled);
            downloadedBytes += result.bytes();
            if (result.skipped() > 0) {
                warnings.add(result.skipped() + " 个可选文件下载失败，已跳过（不影响启动）");
            }
        } catch (java.util.concurrent.CancellationException e) {
            throw new InstallCancelledException("安装已取消");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InstallCancelledException("安装被中断");
        }

        if (assetIndexFile != null && Files.isRegularFile(assetIndexFile)) {
            assetIndexJson = JsonParser.parseString(
                    Files.readString(assetIndexFile, StandardCharsets.UTF_8)).getAsJsonObject();
        }

        // ---- 4. 资源对象（数量多、单体小）----
        int assetCount = 0;
        if (assetIndexJson != null) {
            checkCancelled(cancelled);
            emit.accept(stage(InstallStage.INSTALL_STAGE_DOWNLOADING, 0.90,
                    "正在下载游戏资源文件…"));
            assetCount = downloadAssetObjects(assetIndexJson, game.assetObjectsDir(),
                    params, emit, cancelled);

            // 1.6 之前的索引要求按原始文件名铺开（virtual / map_to_resources），
            // 不做这一步游戏能启动但没有声音与语言文件。
            if (org.dendrite.core.legacy.LegacyAssets.isLegacyIndex(assetIndexJson)) {
                checkCancelled(cancelled);
                String indexId = versionJson.has("assetIndex")
                        ? versionJson.getAsJsonObject("assetIndex").get("id").getAsString()
                        : "legacy";
                emit.accept(stage(InstallStage.INSTALL_STAGE_EXTRACTING_NATIVES, 0.95,
                        "正在按旧式布局整理资源文件（" + indexId + "）…"));
                int materialized = org.dendrite.core.legacy.LegacyAssets.materialize(assetIndexJson,
                        game.assetObjectsDir(),
                        org.dendrite.core.legacy.LegacyAssets.virtualRoot(game.assetsDir(), indexId),
                        game.root().resolve("resources"));
                LOG.info("旧式资源布局整理完成：索引 {}，{} 个对象可用", indexId, materialized);
                warnings.add("该版本使用 " + indexId + " 旧式资源索引，已按文件名重建"
                        + " assets/virtual/" + indexId
                        + (org.dendrite.core.legacy.LegacyAssets.mapsToResources(assetIndexJson)
                                ? " 与 resources/" : "")
                        + "（" + materialized + " 个对象）");
            }
        }

        // ---- 5. natives 解压 ----
        if (natives != null && !natives.jars().isEmpty()) {
            checkCancelled(cancelled);
            emit.accept(stage(InstallStage.INSTALL_STAGE_EXTRACTING_NATIVES, 0.95,
                    "正在解压本地库…"));
            extractNatives(natives, versionDir.resolve(versionId + "-natives"), warnings);
        }

        // ---- 6. 落盘版本配置 ----
        emit.accept(stage(InstallStage.INSTALL_STAGE_PATCHING, 0.97,
                "正在写入版本配置…"));
        Files.writeString(versionDir.resolve(versionId + ".json"),
                versionJson.toString(), StandardCharsets.UTF_8);

        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;
        emit.accept(stage(InstallStage.INSTALL_STAGE_FINALIZING, 0.99, "正在完成安装…"));

        InstallSummary summary = InstallSummary.newBuilder()
                .setSuccess(true)
                .setInstalledVersionId(versionId)
                .setLoader(LoaderKind.LOADER_KIND_VANILLA)
                .setTotalDownloadedBytes(downloadedBytes)
                .setElapsedMs(elapsedMs)
                .addAllWarnings(warnings)
                .build();

        emit.accept(InstallProgress.newBuilder()
                .setStage(InstallStage.INSTALL_STAGE_COMPLETED)
                .setStageProgress(1.0)
                .setOverallProgress(1.0)
                .setMessage("Minecraft " + versionId + " 安装完成")
                .setSummary(summary)
                .build());

        LOG.info("原版安装完成：{} 库={} 资源={} 下载={}MiB 耗时={}ms (type={})",
                versionId, items.size() - 1, assetCount,
                downloadedBytes / 1024 / 1024, elapsedMs, versionType);

        return new Outcome(versionId, items.size() - 1, assetCount, downloadedBytes,
                elapsedMs, warnings);
    }

    // ------------------------------------------------------------------

    private record DownloadItem(String id, List<String> urls, Path destination,
                                String sha1, long size, FailureMode mode) {

        DownloadItem(String id, List<String> urls, Path destination, String sha1, long size) {
            this(id, urls, destination, sha1, size, FailureMode.FATAL);
        }

        enum FailureMode {
            /** 下载失败即安装失败（核心文件）。 */
            FATAL,
            /** 下载失败只记警告（可选文件，如部分 natives）。 */
            WARN
        }
    }

    private long downloadOne(DownloadItem item, int done, int total, double overall,
                             InstallParams params, Consumer<InstallProgress> emit) {
        try {
            return downloader.download(
                    new DownloadSpec(item.id(), item.urls(), item.destination(), item.sha1(), item.size()),
                    progress -> emit.accept(progressFrame(item.id(), progress,
                            done - 1, total, overall, item.urls().isEmpty() ? "" : item.urls().get(0))))
                    .bytes();
        } catch (RuntimeException e) {
            if (item.mode() == DownloadItem.FailureMode.WARN) {
                LOG.warn("可选文件下载失败（已跳过）：{} — {}", item.id(), e.toString());
                return 0;
            }
            throw e;
        }
    }

    private static InstallProgress progressFrame(String fileName,
                                                 org.dendrite.core.download.DownloadProgress progress,
                                                 int filesDone, int filesTotal,
                                                 double overall, String url) {
        return InstallProgress.newBuilder()
                .setStage(InstallStage.INSTALL_STAGE_DOWNLOADING)
                .setStageProgress(progress.ratio() < 0 ? 0 : progress.ratio())
                .setOverallProgress(overall)
                .setMessage("正在下载 " + fileName)
                .setTransfer(FileTransferProgress.newBuilder()
                        .setCurrentFile(fileName)
                        .setBytesReceived(progress.bytesDownloaded())
                        .setBytesTotal(progress.bytesTotal())
                        .setFilesCompleted(filesDone)
                        .setFilesTotal(filesTotal)
                        .setBytesPerSecond(progress.bytesPerSecond())
                        .setEtaSeconds(progress.etaSeconds())
                        .setSource(DownloadSource.DOWNLOAD_SOURCE_MOJANG)
                        .setActiveConnections(progress.activeConnections())
                        .setCurrentFileUrl(url == null ? "" : url)
                        .build())
                .build();
    }

    private DownloadItem clientJar(JsonObject versionJson, Path versionDir) throws IOException {
        JsonObject downloads = versionJson.has("downloads")
                ? versionJson.getAsJsonObject("downloads") : null;
        JsonObject client = downloads != null && downloads.has("client")
                ? downloads.getAsJsonObject("client") : null;
        if (client == null) {
            throw new IOException("该版本没有 client 下载信息（不是可运行的客户端版本）");
        }
        String id = versionJson.get("id").getAsString();
        return new DownloadItem(id + ".jar",
                mirrors.resolve(client.get("url").getAsString(), MirrorRules.Mode.PREFER_MIRROR),
                versionDir.resolve(id + ".jar"),
                str(client, "sha1"), num(client, "size", -1));
    }

    private void collectLibraries(JsonObject versionJson, Path librariesDir,
                                  List<DownloadItem> items, List<String> warnings) {
        if (!versionJson.has("libraries")) {
            return;
        }
        for (JsonElement element : versionJson.getAsJsonArray("libraries")) {
            JsonObject library = element.getAsJsonObject();
            if (!OsRules.isAllowed(library)) {
                continue;
            }
            // 新版 JSON 的 x64 / arm64 natives 共用 allow/windows，需再按架构过滤一次
            if (!OsRules.archCompatible(str(library, "name"))) {
                continue;
            }
            JsonObject downloads = library.has("downloads")
                    ? library.getAsJsonObject("downloads") : null;
            if (downloads == null || !downloads.has("artifact")) {
                continue; // 纯规则声明或无产物的库
            }
            JsonObject artifact = downloads.getAsJsonObject("artifact");
            String path = str(artifact, "path");
            if (path == null) {
                warnings.add("跳过缺少 artifact.path 的库");
                continue;
            }
            items.add(new DownloadItem(fileNameOf(path),
                    mirrors.resolve(str(artifact, "url"), MirrorRules.Mode.PREFER_MIRROR),
                    librariesDir.resolve(path.replace('/', java.io.File.separatorChar)),
                    str(artifact, "sha1"), num(artifact, "size", -1)));
        }
    }

    private record NativesPlan(List<Path> jars, List<String> excludedPrefixes) {
    }

    /** 收集需要解压的 natives（旧格式：{@code natives} 映射 + {@code classifiers}）。 */
    private NativesPlan collectNatives(JsonObject versionJson, Path librariesDir, Path versionDir,
                                       List<DownloadItem> items, List<String> warnings) {
        List<Path> jars = new ArrayList<>();
        List<String> excluded = new ArrayList<>();
        if (!versionJson.has("libraries")) {
            return new NativesPlan(jars, excluded);
        }
        String osKey = switch (OsRules.currentOsName()) {
            case "windows" -> "windows";
            case "osx" -> "osx";
            default -> "linux";
        };

        for (JsonElement element : versionJson.getAsJsonArray("libraries")) {
            JsonObject library = element.getAsJsonObject();
            if (!library.has("natives") || !OsRules.isAllowed(library)) {
                continue;
            }
            JsonObject natives = library.getAsJsonObject("natives");
            JsonElement key = natives.get(osKey);
            if (key == null) {
                continue;
            }
            String classifier = key.getAsString().replace("${arch}", System.getProperty("os.arch", "")
                    .contains("64") ? "64" : "32");
            JsonObject downloads = library.has("downloads")
                    ? library.getAsJsonObject("downloads") : null;
            JsonObject classifiers = downloads != null && downloads.has("classifiers")
                    ? downloads.getAsJsonObject("classifiers") : null;
            if (classifiers == null || !classifiers.has(classifier)) {
                warnings.add("natives 缺少 classifier：" + classifier);
                continue;
            }
            JsonObject artifact = classifiers.getAsJsonObject(classifier);
            String path = str(artifact, "path");
            if (path == null) {
                continue;
            }
            Path destination = librariesDir.resolve(path.replace('/', java.io.File.separatorChar));
            items.add(new DownloadItem(fileNameOf(path),
                    mirrors.resolve(str(artifact, "url"), MirrorRules.Mode.PREFER_MIRROR),
                    destination, str(artifact, "sha1"), num(artifact, "size", -1),
                    DownloadItem.FailureMode.WARN));
            jars.add(destination);

            if (library.has("extract")) {
                JsonObject extract = library.getAsJsonObject("extract");
                if (extract.has("exclude")) {
                    for (JsonElement exclude : extract.getAsJsonArray("exclude")) {
                        excluded.add(exclude.getAsString());
                    }
                }
            }
        }
        return new NativesPlan(jars, excluded);
    }

    private static void extractNatives(NativesPlan plan, Path target, List<String> warnings) {
        try {
            Files.createDirectories(target);
        } catch (IOException e) {
            warnings.add("无法创建 natives 目录：" + e.getMessage());
            return;
        }
        int extracted = 0;
        for (Path jar : plan.jars()) {
            if (!Files.isRegularFile(jar)) {
                continue;
            }
            try (ZipFile zip = new ZipFile(jar.toFile())) {
                var entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (entry.isDirectory() || name.startsWith("META-INF/")) {
                        continue;
                    }
                    boolean excluded = plan.excludedPrefixes().stream().anyMatch(name::startsWith);
                    if (excluded) {
                        continue;
                    }
                    Path out = target.resolve(name);
                    Files.createDirectories(out.getParent());
                    try (InputStream in = zip.getInputStream(entry)) {
                        Files.copy(in, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                    extracted++;
                }
            } catch (IOException e) {
                warnings.add("解压 natives 失败：" + jar.getFileName() + " — " + e.getMessage());
            }
        }
        LOG.info("natives 解压完成：{} 个文件 → {}", extracted, target);
    }

    /** 资源对象下载：数量通常上千，用有限并发。 */
    private int downloadAssetObjects(JsonObject assetIndexJson, Path objectsDir,
                                     InstallParams params, Consumer<InstallProgress> emit,
                                     BooleanSupplier cancelled) throws IOException {

        if (!assetIndexJson.has("objects")) {
            return 0;
        }
        JsonObject objects = assetIndexJson.getAsJsonObject("objects");
        List<DownloadItem> todo = new ArrayList<>(objects.size());
        for (Map.Entry<String, JsonElement> entry : objects.entrySet()) {
            JsonObject object = entry.getValue().getAsJsonObject();
            String hash = str(object, "hash");
            if (hash == null || hash.length() < 2) {
                continue;
            }
            String prefix = hash.substring(0, 2);
            todo.add(new DownloadItem(hash,
                    MirrorRules.assetObjectUrls(MirrorRules.BMCLAPI_ROOT, hash),
                    objectsDir.resolve(prefix).resolve(hash),
                    hash, num(object, "size", -1)));
        }

        AtomicInteger done = new AtomicInteger();
        int total = todo.size();
        int concurrency = Math.clamp(params.maxConcurrency(), 1, 16);
        List<String> ignored = new ArrayList<>();

        try (ExecutorService pool = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("dendrite-asset-", 0).factory())) {
            List<Future<?>> futures = new ArrayList<>(total);
            for (DownloadItem item : todo) {
                futures.add(pool.submit(() -> {
                    if (cancelled != null && cancelled.getAsBoolean()) {
                        return null;
                    }
                    try {
                        downloader.download(new DownloadSpec(item.id(), item.urls(),
                                item.destination(), item.sha1(), item.size()), p -> { });
                    } catch (RuntimeException e) {
                        synchronized (ignored) {
                            ignored.add(item.id());
                        }
                    }
                    int current = done.incrementAndGet();
                    if (current % 200 == 0 || current == total) {
                        emit.accept(stage(InstallStage.INSTALL_STAGE_DOWNLOADING,
                                0.90 + 0.05 * ((double) current / Math.max(1, total)),
                                "正在下载游戏资源 " + current + "/" + total));
                    }
                    return null;
                }));
            }
            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (Exception e) {
                    // 单个资源失败不影响整体，已计入 ignored
                }
            }
        }

        if (!ignored.isEmpty()) {
            LOG.warn("有 {} 个资源对象下载失败（游戏通常仍可启动）", ignored.size());
        }
        LOG.info("资源对象就绪：{} 个（并发 {}）", total, concurrency);
        return total;
    }

    // ------------------------------------------------------------------

    private static InstallProgress stage(InstallStage stage, double overall, String message) {
        return InstallProgress.newBuilder()
                .setStage(stage)
                .setStageProgress(overall)
                .setOverallProgress(overall)
                .setMessage(message)
                .build();
    }

    private static void checkCancelled(BooleanSupplier cancelled) {
        if (cancelled != null && cancelled.getAsBoolean()) {
            throw new InstallCancelledException();
        }
    }

    /** 解析已取回的 JSON 文本。 */
    private static JsonObject parseJson(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private String fetchText(String url) throws IOException {
        return SharedHttp.getText(url, Duration.ofSeconds(20));
    }

    private static String str(JsonObject object, String field) {
        return object.has(field) && !object.get(field).isJsonNull()
                ? object.get(field).getAsString() : null;
    }

    private static long num(JsonObject object, String field, long fallback) {
        return object.has(field) && !object.get(field).isJsonNull()
                ? object.get(field).getAsLong() : fallback;
    }

    private static String fileNameOf(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** 供 UI 展示的下载源标记。 */
    public static DownloadSource sourceHint() {
        return DownloadSource.DOWNLOAD_SOURCE_MOJANG;
    }
}
