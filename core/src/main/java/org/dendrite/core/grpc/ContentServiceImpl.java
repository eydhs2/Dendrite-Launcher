package org.dendrite.core.grpc;

import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import org.dendrite.core.content.ContentProvider;
import org.dendrite.core.content.CurseForgeClient;
import org.dendrite.core.content.CurseForgeProvider;
import org.dendrite.core.content.ModrinthClient;
import org.dendrite.core.content.ModrinthProvider;
import org.dendrite.core.download.DownloadSpec;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.ResumableDownloader;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.fs.LauncherConfig;
import org.dendrite.core.instance.Instance;
import org.dendrite.core.instance.InstanceDetails;
import org.dendrite.core.content.ModScanner;
import org.dendrite.core.instance.InstanceStore;
import org.dendrite.proto.v1.ContentServiceGrpc;
import org.dendrite.proto.v1.ContentSource;
import org.dendrite.proto.v1.ContentTarget;
import org.dendrite.proto.v1.DownloadSource;
import org.dendrite.proto.v1.ErrorCode;
import org.dendrite.proto.v1.ErrorDetail;
import org.dendrite.proto.v1.FileTransferProgress;
import org.dendrite.proto.v1.InstallModRequest;
import org.dendrite.proto.v1.InstallProgress;
import org.dendrite.proto.v1.InstallStage;
import org.dendrite.proto.v1.InstallSummary;
import org.dendrite.proto.v1.ListModVersionsRequest;
import org.dendrite.proto.v1.ListModVersionsResponse;
import org.dendrite.proto.v1.LoaderKind;
import org.dendrite.proto.v1.ModDependency;
import org.dendrite.proto.v1.ModFile;
import org.dendrite.proto.v1.ModProject;
import org.dendrite.proto.v1.ModSortBy;
import org.dendrite.proto.v1.ModVersion;
import org.dendrite.proto.v1.SearchModsRequest;
import org.dendrite.proto.v1.SearchModsResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * {@code ContentService} 实现：多内容源的模组搜索与安装。
 *
 * <p>支持两个源（见 {@link ContentProvider}）：
 * <ul>
 *   <li><b>Modrinth</b> —— 官方 API，镜像备选，开箱即用；</li>
 *   <li><b>CurseForge</b> —— 配了 API Key 走官方源，否则走免 Key 镜像；
 *       文件 CDN 公开无需鉴权。</li>
 * </ul>
 * 两个源的差异被 Provider 抹平，**安装流水线只有一份**：下载、SHA1 校验、落盘、
 * 进度帧、取消、路径穿越防护都走同一段代码。
 *
 * <p>安装复用 {@link InstallProgress} 流信封，因此 UI 的进度条逻辑与
 * 安装加载器/原版完全一致，不需要额外分支。
 */
public final class ContentServiceImpl extends ContentServiceGrpc.ContentServiceImplBase {

    private static final Logger LOG = LoggerFactory.getLogger(ContentServiceImpl.class);

    private final GameDirectory game;
    private final InstanceStore instanceStore;
    private final ResumableDownloader downloader;
    private final MirrorRules mirrors;
    private final Map<ContentSource, ContentProvider> providers;

    /**
     * @param config 启动器配置（读取 CurseForge API Key；可为 null 表示只用镜像）
     */
    public ContentServiceImpl(GameDirectory game, InstanceStore instanceStore,
                              MirrorRules mirrors, ResumableDownloader downloader,
                              LauncherConfig config) {
        this.game = game;
        this.instanceStore = instanceStore;
        this.mirrors = mirrors;
        this.downloader = downloader;

        String apiKey = config == null ? "" : config.effectiveCurseforgeApiKey();
        CurseForgeClient curseForge = new CurseForgeClient(apiKey);
        ModrinthProvider modrinth = new ModrinthProvider(new ModrinthClient(mirrors));
        CurseForgeProvider cf = new CurseForgeProvider(curseForge);

        Map<ContentSource, ContentProvider> map = new EnumMap<>(ContentSource.class);
        map.put(ContentSource.CONTENT_SOURCE_MODRINTH, modrinth);
        map.put(ContentSource.CONTENT_SOURCE_CURSEFORGE, cf);
        // UNSPECIFIED 走 Modrinth：它是无需任何配置就能用的默认源
        map.put(ContentSource.CONTENT_SOURCE_UNSPECIFIED, modrinth);
        this.providers = map;

        LOG.info("内容源就绪：Modrinth · {}；CurseForge · {}",
                modrinth.backendDescription(), curseForge.backendDescription());
    }

    private ContentProvider provider(ContentSource source) {
        ContentProvider provider = providers.get(source);
        return provider == null ? providers.get(ContentSource.CONTENT_SOURCE_UNSPECIFIED) : provider;
    }

    // ------------------------------------------------------------------
    //  搜索
    // ------------------------------------------------------------------

    @Override
    public void searchMods(SearchModsRequest request, StreamObserver<SearchModsResponse> observer) {
        ContentProvider provider = provider(request.getSource());
        try {
            String projectType = request.getProjectType().isBlank()
                    ? "mod" : request.getProjectType();
            ContentProvider.Page page = provider.search(new ContentProvider.Query(
                    request.getQuery(),
                    request.getGameVersion(),
                    request.getLoader(),
                    projectType,
                    request.getLimit(),
                    request.getOffset(),
                    sortOf(request.getSort())));

            SearchModsResponse.Builder builder = SearchModsResponse.newBuilder()
                    .setTotalHits(page.totalHits())
                    .setOffset(page.offset())
                    .setHasMore(page.offset() + page.items().size() < page.totalHits());

            for (ContentProvider.Item item : page.items()) {
                builder.addProjects(toProto(item, provider.source()));
            }
            observer.onNext(builder.build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            LOG.warn("模组搜索失败（{}）：{}", provider.backendDescription(), e.toString());
            observer.onError(Status.UNAVAILABLE
                    .withDescription(provider.backendDescription() + " 搜索失败：" + e.getMessage())
                    .asRuntimeException());
        }
    }

    private static ModProject toProto(ContentProvider.Item item, ContentSource source) {
        return ModProject.newBuilder()
                .setProjectId(item.projectId())
                .setSlug(item.slug())
                .setTitle(item.title())
                .setDescription(item.description())
                .setIconUrl(item.iconUrl())
                .setDownloadCount(item.downloads())
                .setFollowerCount(item.follows())
                .setSource(source)
                .setLatestVersionId(item.latestVersionId())
                .addAllCategories(item.categories())
                .setProjectUrl(item.projectUrl())
                .setLicense(item.license())
                .setCompatible(item.compatible())
                .build();
    }

    // ------------------------------------------------------------------
    //  版本列表
    // ------------------------------------------------------------------

    @Override
    public void listModVersions(ListModVersionsRequest request,
                                StreamObserver<ListModVersionsResponse> observer) {
        ContentProvider provider = provider(request.getSource());
        try {
            ListModVersionsResponse.Builder builder = ListModVersionsResponse.newBuilder();
            for (ContentProvider.Release release : provider.listReleases(
                    request.getProjectId(), request.getGameVersion(), request.getLoader(),
                    request.getLimit())) {
                builder.addVersions(toProto(release));
            }
            observer.onNext(builder.build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            LOG.warn("获取模组版本失败（{}）：{}", provider.backendDescription(), e.toString());
            observer.onError(Status.UNAVAILABLE
                    .withDescription("获取模组版本失败：" + e.getMessage()).asRuntimeException());
        }
    }

    private static ModVersion toProto(ContentProvider.Release release) {
        ModVersion.Builder builder = ModVersion.newBuilder()
                .setVersionId(release.versionId())
                .setName(release.name())
                .setVersionNumber(release.versionNumber())
                .addAllGameVersions(release.gameVersions())
                .addAllLoaders(release.loaders())
                .setPublishedAtMs(release.publishedAtMs())
                .setDownloadCount(release.downloads());

        for (int i = 0; i < release.assets().size(); i++) {
            ContentProvider.Asset asset = release.assets().get(i);
            builder.addFiles(ModFile.newBuilder()
                    .setFileName(asset.fileName())
                    .setUrl(asset.url())
                    .setSizeBytes(asset.size())
                    .setSha1(asset.sha1())
                    // 第一个文件视为主文件（CurseForge 一个版本只有一个文件）
                    .setIsPrimary(i == 0)
                    .build());
        }
        for (ContentProvider.Dep dep : release.dependencies()) {
            builder.addDependencies(ModDependency.newBuilder()
                    .setProjectId(dep.projectId())
                    .setVersionId(dep.versionId())
                    .setRequired(dep.required())
                    .build());
        }
        return builder.build();
    }

    // ------------------------------------------------------------------
    //  安装
    // ------------------------------------------------------------------

    @Override
    public void installMod(InstallModRequest request, StreamObserver<InstallProgress> observer) {
        String taskId = request.getTaskId().isBlank()
                ? java.util.UUID.randomUUID().toString() : request.getTaskId();
        Sink sink = new Sink(observer, taskId);
        ContentProvider provider = provider(request.getSource());

        try {
            Optional<Instance> found = instanceStore.resolve(request.getInstanceId());
            if (found.isEmpty()) {
                sink.fail(ErrorCode.ERROR_CODE_INSTANCE_NOT_FOUND,
                        "实例不存在：" + request.getInstanceId(), false);
                return;
            }
            Instance instance = found.get();

            ContentTarget target = request.getTarget() == ContentTarget.CONTENT_TARGET_UNSPECIFIED
                    ? ContentTarget.CONTENT_TARGET_MOD
                    : request.getTarget();
            // 资源包与光影没有"加载器"概念，Modrinth 的 loaders 里也不会写 fabric/forge；
            // 继续按实例加载器过滤只会得到空结果，所以这两类一律不加加载器筛选。
            boolean loaderFiltered = target == ContentTarget.CONTENT_TARGET_MOD;

            sink.emit(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.02,
                    "正在解析" + targetLabel(target) + "版本（" + provider.backendDescription() + "）…"));

            // 只解析一次：InstanceDetails.resolve 要读版本 JSON 并推断加载器
            InstanceDetails.Details details = InstanceDetails.resolve(game, instance);
            LoaderKind loader = loaderFiltered ? details.loader() : LoaderKind.LOADER_KIND_UNSPECIFIED;
            String gameVersion = details.gameVersion();

            ContentProvider.Release release = pickRelease(
                    provider, request, gameVersion, loader, sink);
            if (release == null) {
                return; // 已发出错误
            }

            // 收集待下载文件：主文件 + （可选）依赖
            Map<String, ContentProvider.Asset> toDownload = new LinkedHashMap<>();
            ContentProvider.Asset primary = pickPrimaryAsset(release);
            if (primary != null) {
                toDownload.put(primary.fileName(), primary);
            }

            // 只有模组才有依赖概念；资源包/光影即使请求里开了也忽略
            if (request.getResolveDependencies() && loaderFiltered) {
                collectDependencies(provider, release, gameVersion, loader,
                        toDownload, 1, sink);
            }

            // 任何一个文件不可下载（CurseForge 作者可关闭分发）都提前失败，
            // 避免"下了一半才发现装不了"。
            List<String> undownloadable = new ArrayList<>();
            for (ContentProvider.Asset asset : toDownload.values()) {
                if (asset.url() == null || asset.url().isBlank()) {
                    undownloadable.add(asset.fileName());
                }
            }
            if (!undownloadable.isEmpty()) {
                sink.fail(ErrorCode.ERROR_CODE_NOT_FOUND,
                        "该项目作者禁止第三方分发下载（" + String.join("、", undownloadable)
                                + "），请到 CurseForge 官网手动下载后放入 " + targetDirName(target) + " 目录。",
                        false);
                return;
            }

            Path modsDir = targetDir(target, game, instance);
            Files.createDirectories(modsDir);

            if (request.getDryRun()) {
                sink.emit(InstallProgress.newBuilder()
                        .setStage(InstallStage.INSTALL_STAGE_COMPLETED)
                        .setOverallProgress(1.0)
                        .setStageProgress(1.0)
                        .setMessage("预览：" + toDownload.size() + " 个文件将被安装到 " + modsDir)
                        .setSummary(InstallSummary.newBuilder()
                                .setSuccess(true)
                                .setInstanceId(instance.id())
                                .setInstalledVersionId(release.versionId())
                                .addAllWarnings(toDownload.keySet())
                                .build())
                        .build());
                sink.complete();
                return;
            }

            List<ContentProvider.Asset> assets = new ArrayList<>(toDownload.values());
            int total = assets.size();
            long downloadedBytes = 0;
            int done = 0;
            long startedAt = System.currentTimeMillis();

            for (ContentProvider.Asset asset : assets) {
                if (sink.isCancelled()) {
                    sink.fail(ErrorCode.ERROR_CODE_TASK_CANCELLED, "安装已取消", true);
                    return;
                }
                done++;
                double overall = 0.05 + 0.9 * ((double) done / Math.max(1, total));
                sink.emit(stage(InstallStage.INSTALL_STAGE_DOWNLOADING, overall,
                        "正在下载 " + asset.fileName() + "（" + done + "/" + total + "）"));

                Path destination = modsDir.resolve(sanitize(asset.fileName()));
                int index = done;
                var result = downloader.download(
                        new DownloadSpec(
                                asset.fileName(),
                                mirrors.resolve(asset.url(), MirrorRules.Mode.PREFER_OFFICIAL),
                                destination,
                                sha1OrNull(asset.sha1()),
                                asset.size()),
                        progress -> sink.emit(InstallProgress.newBuilder()
                                .setStage(InstallStage.INSTALL_STAGE_DOWNLOADING)
                                .setStageProgress(progress.ratio() < 0 ? 0 : progress.ratio())
                                .setOverallProgress(overall)
                                .setMessage("正在下载 " + asset.fileName())
                                .setTransfer(FileTransferProgress.newBuilder()
                                        .setCurrentFile(asset.fileName())
                                        .setBytesReceived(progress.bytesDownloaded())
                                        .setBytesTotal(progress.bytesTotal())
                                        .setFilesCompleted(index - 1)
                                        .setFilesTotal(total)
                                        .setBytesPerSecond(progress.bytesPerSecond())
                                        .setEtaSeconds(progress.etaSeconds())
                                        .setSource(downloadSourceOf(provider.source()))
                                        .setActiveConnections(progress.activeConnections())
                                        .setCurrentFileUrl(asset.url())
                                        .build())
                                .build()));
                downloadedBytes += result.bytes();
            }

            sink.emit(InstallProgress.newBuilder()
                    .setStage(InstallStage.INSTALL_STAGE_COMPLETED)
                    .setOverallProgress(1.0)
                    .setStageProgress(1.0)
                    .setMessage("已安装 " + total + " 个文件到 " + modsDir)
                    .setSummary(InstallSummary.newBuilder()
                            .setSuccess(true)
                            .setInstanceId(instance.id())
                            .setInstalledVersionId(release.versionId())
                            .setTotalDownloadedBytes(downloadedBytes)
                            .setElapsedMs(System.currentTimeMillis() - startedAt)
                            .addAllWarnings(List.of())
                            .build())
                    .build());
            sink.complete();

            LOG.info("模组安装完成：source={} instance={} version={} files={} bytes={}",
                    provider.source(), instance.id(), release.versionNumber(), total,
                    downloadedBytes);
        } catch (IOException e) {
            LOG.error("安装模组失败", e);
            sink.fail(ErrorCode.ERROR_CODE_DOWNLOAD_FAILED, "安装失败：" + e.getMessage(), true);
        } catch (RuntimeException e) {
            LOG.error("安装模组异常", e);
            sink.fail(ErrorCode.ERROR_CODE_INTERNAL, "安装异常：" + e.getMessage(), false);
        }
    }

    /** 内容目标 → 中文名，用于提示文案。 */
    static String targetLabel(ContentTarget target) {
        return switch (target) {
            case CONTENT_TARGET_RESOURCEPACK -> "资源包";
            case CONTENT_TARGET_SHADER -> "光影";
            default -> "模组";
        };
    }

    /** 内容目标 → 落盘目录名（提示文案用）。 */
    static String targetDirName(ContentTarget target) {
        return switch (target) {
            case CONTENT_TARGET_RESOURCEPACK -> "resourcepacks";
            case CONTENT_TARGET_SHADER -> "shaderpacks";
            default -> "mods";
        };
    }

    /** 内容目标 → 实例内的落盘目录（遵循实例的隔离模式）。 */
    static Path targetDir(ContentTarget target, GameDirectory game, Instance instance) {
        return switch (target) {
            case CONTENT_TARGET_RESOURCEPACK ->
                    game.resourcePacksDir(instance.versionId(), instance.isolation());
            case CONTENT_TARGET_SHADER ->
                    game.shaderPacksDir(instance.versionId(), instance.isolation());
            default -> game.modsDir(instance.versionId(), instance.isolation());
        };
    }

    /** 选出主下载文件；没有可用文件时返回 null。 */
    private static ContentProvider.Asset pickPrimaryAsset(ContentProvider.Release release) {
        for (ContentProvider.Asset asset : release.assets()) {
            if (asset.fileName() != null && !asset.fileName().isBlank()) {
                return asset;
            }
        }
        return null;
    }

    /** 选定要安装的版本：指定了就校验兼容性，没指定就挑第一个兼容的。 */
    private ContentProvider.Release pickRelease(ContentProvider provider, InstallModRequest request,
                                                String gameVersion, LoaderKind loader, Sink sink) {
        List<ContentProvider.Release> releases;
        try {
            releases = provider.listReleases(request.getProjectId(), gameVersion, loader, 50);
        } catch (RuntimeException e) {
            sink.fail(ErrorCode.ERROR_CODE_MIRROR_UNAVAILABLE,
                    "无法获取版本列表：" + e.getMessage(), true);
            return null;
        }

        if (releases.isEmpty()) {
            sink.fail(ErrorCode.ERROR_CODE_NOT_FOUND,
                    "该项目没有与当前实例（" + gameVersion + " / "
                            + loader.name().replace("LOADER_KIND_", "").toLowerCase(Locale.ROOT)
                            + "）兼容的版本", false);
            return null;
        }
        if (!request.getVersionId().isBlank()) {
            for (ContentProvider.Release release : releases) {
                if (release.versionId().equals(request.getVersionId())) {
                    // 指定版本也要能下载，否则给出明确原因
                    if (!provider.allowsDistribution(request.getProjectId())) {
                        sink.fail(ErrorCode.ERROR_CODE_NOT_FOUND,
                                "该项目作者禁止第三方分发下载，请到官网手动下载", false);
                        return null;
                    }
                    return release;
                }
            }
            sink.fail(ErrorCode.ERROR_CODE_NOT_FOUND,
                    "找不到指定的版本：" + request.getVersionId(), false);
            return null;
        }
        ContentProvider.Release first = releases.get(0);
        if (!provider.allowsDistribution(request.getProjectId())) {
            sink.fail(ErrorCode.ERROR_CODE_NOT_FOUND,
                    "该项目作者禁止第三方分发下载，请到官网手动下载", false);
            return null;
        }
        return first;
    }

    /** 收集必需依赖（深度受限，避免环）。 */
    private void collectDependencies(ContentProvider provider, ContentProvider.Release release,
                                     String gameVersion, LoaderKind loader,
                                     Map<String, ContentProvider.Asset> into,
                                     int depth, Sink sink) {
        if (depth <= 0) {
            return;
        }
        for (ContentProvider.Dep dep : release.dependencies()) {
            if (!dep.required() || dep.projectId().isBlank()) {
                continue;
            }
            try {
                List<ContentProvider.Release> candidates =
                        provider.listReleases(dep.projectId(), gameVersion, loader, 1);
                if (candidates.isEmpty()) {
                    sink.emit(stage(InstallStage.INSTALL_STAGE_RESOLVING_DEPENDENCIES, 0.03,
                            "依赖「" + dep.projectId() + "」无兼容版本，已跳过"));
                    continue;
                }
                ContentProvider.Release candidate = candidates.get(0);
                ContentProvider.Asset asset = pickPrimaryAsset(candidate);
                if (asset != null) {
                    into.putIfAbsent(asset.fileName(), asset);
                    sink.emit(stage(InstallStage.INSTALL_STAGE_RESOLVING_DEPENDENCIES, 0.04,
                            "已加入必需依赖：" + asset.fileName()));
                }
                collectDependencies(provider, candidate, gameVersion, loader, into,
                        depth - 1, sink);
            } catch (RuntimeException e) {
                LOG.warn("解析依赖 {} 失败：{}", dep.projectId(), e.toString());
            }
        }
    }

    // ------------------------------------------------------------------

    private static DownloadSource downloadSourceOf(ContentSource source) {
        return source == ContentSource.CONTENT_SOURCE_CURSEFORGE
                ? DownloadSource.DOWNLOAD_SOURCE_CURSEFORGE
                : DownloadSource.DOWNLOAD_SOURCE_MODRINTH;
    }

    static ContentProvider.Sort sortOf(ModSortBy sort) {
        return switch (sort) {
            case MOD_SORT_BY_DOWNLOADS -> ContentProvider.Sort.DOWNLOADS;
            case MOD_SORT_BY_FOLLOWS -> ContentProvider.Sort.FOLLOWS;
            case MOD_SORT_BY_UPDATED -> ContentProvider.Sort.UPDATED;
            case MOD_SORT_BY_NEWEST -> ContentProvider.Sort.NEWEST;
            default -> ContentProvider.Sort.RELEVANCE;
        };
    }

    /** 文件名清洗：防止 `../` 之类的路径穿越。 */
    static String sanitize(String fileName) {
        String name = fileName == null ? "unknown.jar" : fileName;
        name = name.replace("\\", "_").replace("/", "_");
        if (name.contains("..")) {
            name = name.replace("..", "_");
        }
        return name.isBlank() ? "unknown.jar" : name;
    }

    /** SHA1 必须是 40 位小写十六进制，否则按"不校验"处理。 */
    static String sha1OrNull(String sha1) {
        if (sha1 == null) {
            return null;
        }
        String trimmed = sha1.trim().toLowerCase(Locale.ROOT);
        return trimmed.length() == 40 ? trimmed : null;
    }

    // ------------------------------------------------------------------
    //  本地模组检查
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    //  整合包导出
    // ------------------------------------------------------------------

    /**
     * 把实例导出成 `.mrpack`。
     *
     * <p>模组与配置全部走 `overrides/`（打包进 zip），`files[]` 留空：
     * 本地 jar 没有可信的原始下载地址，编一个只会导出"别人装不上"的包。
     * 细节见 {@link org.dendrite.core.content.ModpackExporter}。
     */
    @Override
    public void exportModpack(org.dendrite.proto.v1.ExportModpackRequest request,
                              StreamObserver<org.dendrite.proto.v1.ExportModpackResult> observer) {
        try {
            if (request.getOutputPath().isBlank()) {
                observer.onError(Status.INVALID_ARGUMENT
                        .withDescription("必须提供导出文件路径").asRuntimeException());
                return;
            }
            var exporter = new org.dendrite.core.content.ModpackExporter(game, instanceStore);
            var outcome = exporter.export(new org.dendrite.core.content.ModpackExporter.ExportParams(
                    request.getInstanceId(),
                    Path.of(request.getOutputPath()),
                    request.getPackName(),
                    request.getPackVersion(),
                    request.getIncludeSaves()));

            observer.onNext(org.dendrite.proto.v1.ExportModpackResult.newBuilder()
                    .setPath(outcome.path().toString())
                    .setFileCount(outcome.fileCount())
                    .setBytes(outcome.bytes())
                    .addAllWarnings(outcome.warnings())
                    .build());
            observer.onCompleted();
        } catch (java.io.IOException | RuntimeException e) {
            LOG.warn("导出整合包失败", e);
            observer.onError(Status.INTERNAL
                    .withDescription("导出整合包失败：" + e.getMessage())
                    .asRuntimeException());
        }
    }

    /**
     * 检查实例的 {@code mods/} 目录。
     *
     * <p>纯本地读取，不联网、不改文件：可以放心让界面随时点一下。
     * 检查项与判定依据见 {@link org.dendrite.core.content.ModScanner}。
     */
    @Override
    public void scanMods(org.dendrite.proto.v1.ScanModsRequest request,
                         StreamObserver<org.dendrite.proto.v1.ModScanReport> observer) {
        try {
            Optional<Instance> found = instanceStore.resolve(request.getInstanceId());
            if (found.isEmpty()) {
                observer.onError(Status.NOT_FOUND
                        .withDescription("实例不存在：" + request.getInstanceId())
                        .asRuntimeException());
                return;
            }
            Instance instance = found.get();
            Path modsDir = game.modsDir(instance.versionId(), instance.isolation());
            ModScanner.Report report = ModScanner.scan(modsDir, detectLoader(game, instance));

            // 缺失依赖按 jar 回填到对应 ScannedMod，方便界面直接列出"这个模组缺什么"
            Map<String, List<String>> missingByFile = new HashMap<>();
            for (ModScanner.Issue issue : report.issues()) {
                if (issue.kind() != ModScanner.Issue.Kind.MISSING_DEPENDENCY) {
                    continue;
                }
                String title = issue.title();
                int colon = title.indexOf('：');
                String deps = colon >= 0 ? title.substring(colon + 1) : title;
                for (String file : issue.files()) {
                    missingByFile.put(file, List.of(deps.split("、")));
                }
            }

            var builder = org.dendrite.proto.v1.ModScanReport.newBuilder()
                    .setInstanceId(instance.id())
                    .setJarCount(report.jarCount())
                    .setRecognisedMods(report.recognisedMods())
                    .setElapsedMs(report.elapsedMs())
                    .setHasFatal(report.hasFatal());
            for (ModScanner.ScannedMod mod : report.mods()) {
                builder.addMods(org.dendrite.proto.v1.ScannedMod.newBuilder()
                        .setFileName(mod.fileName())
                        .setModId(mod.modId())
                        .setName(mod.name())
                        .setVersion(mod.version())
                        .setLoaderFormat(mod.format().name().toLowerCase(java.util.Locale.ROOT))
                        .setSizeBytes(mod.sizeBytes())
                        .setRecognised(mod.recognised())
                        .addAllMissingDependencies(missingByFile.getOrDefault(mod.fileName(), List.of()))
                        .build());
            }
            for (ModScanner.Issue issue : report.issues()) {
                builder.addIssues(org.dendrite.proto.v1.ModIssue.newBuilder()
                        .setSeverity(issue.severity().name())
                        .setKind(issue.kind().name())
                        .setTitle(issue.title())
                        .setDetail(issue.detail())
                        .addAllFiles(issue.files())
                        .build());
            }
            observer.onNext(builder.build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            LOG.warn("ScanMods 失败", e);
            observer.onError(Status.INTERNAL
                    .withDescription("模组检查失败：" + e.getMessage())
                    .asRuntimeException());
        }
    }

    /**
     * 从**已安装版本的 JSON** 推断实例用的是哪种加载器。
     *
     * <p>为什么不用版本目录名猜：整合包里的目录名五花八门（`1.20.1-forge-47.4.28`、
     * `fabric-loader-0.20.1-1.20.1`、甚至作者自定义），而 libraries 里的加载器坐标是硬事实。
     * 读不到就返回空串——那样只跳过"加载器是否匹配"这一项检查，其它检查照做。
     */
    static String detectLoader(GameDirectory game, Instance instance) {
        Path versionJson = game.versionDir(instance.versionId())
                .resolve(instance.versionId() + ".json");
        if (!Files.isRegularFile(versionJson)) {
            return "";
        }
        try {
            var root = com.google.gson.JsonParser.parseString(
                    Files.readString(versionJson)).getAsJsonObject();
            if (!root.has("libraries") || !root.get("libraries").isJsonArray()) {
                return "";
            }
            boolean fabric = false;
            boolean quilt = false;
            boolean forge = false;
            boolean neoforge = false;
            for (var element : root.getAsJsonArray("libraries")) {
                if (!element.isJsonObject() || !element.getAsJsonObject().has("name")) {
                    continue;
                }
                String name = element.getAsJsonObject().get("name").getAsString();
                if (name.startsWith("net.fabricmc:fabric-loader:")) {
                    fabric = true;
                } else if (name.startsWith("org.quiltmc:quilt-loader:")) {
                    quilt = true;
                } else if (name.startsWith("net.neoforged:neoforge:")
                        || name.startsWith("net.neoforged.fancymodloader:")) {
                    neoforge = true;
                } else if (name.startsWith("net.minecraftforge:forge:")
                        || name.startsWith("net.minecraftforge:fmlloader:")) {
                    forge = true;
                }
            }
            if (quilt) {
                return "quilt";
            }
            if (fabric) {
                return "fabric";
            }
            if (neoforge) {
                return "neoforge";
            }
            if (forge) {
                return "forge";
            }
            return "";
        } catch (IOException | RuntimeException e) {
            LOG.debug("读取版本 JSON 判断加载器失败：{}（{}）", versionJson, e.toString());
            return "";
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

    /** 与 InstallServiceImpl 相同的流信封策略：补序号、背压合并、错误终止。 */
    private static final class Sink {
        private final StreamObserver<InstallProgress> observer;
        private final String taskId;
        private final AtomicLong sequence = new AtomicLong();
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final AtomicBoolean terminated = new AtomicBoolean();
        private final Object lock = new Object();
        private InstallProgress pending;

        private Sink(StreamObserver<InstallProgress> observer, String taskId) {
            this.observer = observer;
            this.taskId = taskId;
            if (observer instanceof ServerCallStreamObserver<InstallProgress> server) {
                server.setOnCancelHandler(() -> cancelled.set(true));
            }
        }

        boolean isCancelled() {
            return cancelled.get();
        }

        void emit(InstallProgress progress) {
            if (cancelled.get() || terminated.get()) {
                return;
            }
            InstallProgress enriched = progress.toBuilder()
                    .setTaskId(taskId)
                    .setSequence(sequence.incrementAndGet())
                    .setTimestampMs(System.currentTimeMillis())
                    .build();
            synchronized (lock) {
                if (enriched.hasTransfer() && !isReady()) {
                    pending = enriched;
                    return;
                }
                if (pending != null) {
                    safeOnNext(pending);
                    pending = null;
                }
                safeOnNext(enriched);
            }
        }

        void complete() {
            if (terminated.compareAndSet(false, true)) {
                safeOnCompleted();
            }
        }

        void fail(ErrorCode code, String message, boolean retryable) {
            if (!terminated.compareAndSet(false, true)) {
                return;
            }
            safeOnNext(InstallProgress.newBuilder()
                    .setTaskId(taskId)
                    .setSequence(sequence.incrementAndGet())
                    .setTimestampMs(System.currentTimeMillis())
                    .setStage(InstallStage.INSTALL_STAGE_FAILED)
                    .setMessage(message)
                    .setError(ErrorDetail.newBuilder()
                            .setCode(code)
                            .setMessage(message)
                            .setRetryable(retryable)
                            .setTaskId(taskId)
                            .build())
                    .build());
            safeOnCompleted();
        }

        private boolean isReady() {
            return !(observer instanceof ServerCallStreamObserver<InstallProgress> server)
                    || server.isReady();
        }

        private void safeOnNext(InstallProgress progress) {
            try {
                observer.onNext(progress);
            } catch (RuntimeException e) {
                cancelled.set(true);
            }
        }

        private void safeOnCompleted() {
            try {
                observer.onCompleted();
            } catch (RuntimeException e) {
                LOG.debug("关闭安装流失败：{}", e.toString());
            }
        }
    }
}
