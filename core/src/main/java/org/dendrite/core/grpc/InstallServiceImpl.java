package org.dendrite.core.grpc;

import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.ResumableDownloader;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.install.ForgeInstaller;
import org.dendrite.core.install.GitHubReleaseInstaller;
import org.dendrite.core.install.GitHubReleaseCatalog;
import org.dendrite.core.install.InstallCancelledException;
import org.dendrite.core.install.LiteLoaderInstaller;
import org.dendrite.core.install.MetaLoaderInstaller;
import org.dendrite.core.install.VanillaInstaller;
import org.dendrite.proto.v1.ErrorCode;
import org.dendrite.proto.v1.ErrorDetail;
import org.dendrite.proto.v1.InstallProgress;
import org.dendrite.proto.v1.InstallServiceGrpc;
import org.dendrite.proto.v1.InstallStage;
import org.dendrite.proto.v1.ListLoaderVersionsRequest;
import org.dendrite.proto.v1.ListLoaderVersionsResponse;
import org.dendrite.proto.v1.LoaderKind;
import org.dendrite.proto.v1.LoaderRequest;

import java.io.IOException;
import java.util.List;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * {@code InstallService} 实现。
 *
 * <p>流式设计要点（对应 launcher.proto 文件头第 2、3、5 条约定）：
 * <ul>
 *   <li>每条 {@link InstallProgress} 由 {@link StreamingSink} 统一补
 *       {@code task_id} / {@code sequence} / {@code timestamp_ms}；</li>
 *   <li><b>背压合并</b>：下游没准备好时，可丢弃的进度帧只保留"最新一帧"，
 *       绝不阻塞安装线程——与日志流"宁可丢帧也不能卡住游戏"同一原则；</li>
 *   <li>客户端取消（gRPC cancel 或 CancelTask）后安装器立即中止，已下载的
 *       {@code .part} 保留以便续传；</li>
 *   <li>失败通过**终止性的 error 分支**回传，而不是仅靠 gRPC Status——
 *       因为此时流里可能已经发出大量成功进度，需要表达"到 80% 才失败"。</li>
 * </ul>
 */
public final class InstallServiceImpl extends InstallServiceGrpc.InstallServiceImplBase {

    private static final Logger LOG = LoggerFactory.getLogger(InstallServiceImpl.class);

    private final GameDirectory game;
    private final MirrorRules mirrors;
    private final ResumableDownloader downloader;
    private final org.dendrite.core.instance.InstanceStore instanceStore;
    private final org.dendrite.core.java.JavaDiscovery javaDiscovery;

    public InstallServiceImpl(GameDirectory game, MirrorRules mirrors,
                              ResumableDownloader downloader,
                              org.dendrite.core.instance.InstanceStore instanceStore,
                              org.dendrite.core.java.JavaDiscovery javaDiscovery) {
        this.game = game;
        this.mirrors = mirrors;
        this.downloader = downloader;
        this.instanceStore = instanceStore;
        this.javaDiscovery = javaDiscovery;
    }

    @Override
    public void listLoaders(com.google.protobuf.Empty request,
                            StreamObserver<org.dendrite.proto.v1.ListLoadersResponse> observer) {
        try {
            List<org.dendrite.proto.v1.LoaderDescriptor> descriptors =
                    org.dendrite.core.install.LoaderCatalog.all().stream()
                            .map(catalog -> org.dendrite.proto.v1.LoaderDescriptor.newBuilder()
                                    .setKind(catalog.kind())
                                    .setId(catalog.id())
                                    .setDisplayName(catalog.displayName())
                                    .setCategory(catalog.category())
                                    .setOfficialUrl(catalog.officialUrl())
                                    .setInstallNotes(catalog.installNotes())
                                    .setInstallImplemented(catalog.implemented())
                                    .addAllCaveats(catalog.caveats())
                                    .build())
                            .toList();
            observer.onNext(org.dendrite.proto.v1.ListLoadersResponse.newBuilder()
                    .addAllLoaders(descriptors)
                    .build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    /** 把「为什么这个加载器还不能自动安装」讲清楚，而不是笼统的 UNIMPLEMENTED。 */
    private static String unsupportedReason(LoaderKind kind) {
        org.dendrite.core.install.LoaderCatalog.Descriptor descriptor =
                org.dendrite.core.install.LoaderCatalog.byKind(kind);
        if (descriptor == null) {
            return "未收录该加载器：" + kind.name();
        }
        StringBuilder reason = new StringBuilder("「")
                .append(descriptor.displayName())
                .append("」暂不支持自动安装。安装方式：")
                .append(descriptor.installNotes());
        if (!descriptor.caveats().isEmpty()) {
            reason.append(" 已知限制：").append(String.join("；", descriptor.caveats()));
        }
        return reason.toString();
    }

    /**
     * 清单条目 → 协议条目：标注考古分级，并在要求完整清单时追加失传条目。
     *
     * <p>抽成静态方法是为了能离线回归（不需要网络、不需要 gRPC）。
     * 两条纪律：分级只是**标注**，不改官方字段；失传条目的 `url` 必须为空、
     * `lost=true`，界面据此禁用安装入口。
     */
    static java.util.List<org.dendrite.proto.v1.GameVersionEntry> buildVersionEntries(
            java.util.List<VanillaInstaller.ManifestVersion> versions, boolean includeLost) {
        java.util.List<org.dendrite.proto.v1.GameVersionEntry> entries =
                new java.util.ArrayList<>(versions.size() + 8);
        java.util.List<String> publishedIds = new java.util.ArrayList<>(versions.size());
        for (VanillaInstaller.ManifestVersion version : versions) {
            publishedIds.add(version.id());
            var entry = org.dendrite.proto.v1.GameVersionEntry.newBuilder()
                    .setId(version.id())
                    .setType(version.type())
                    .setReleasedAtMs(version.releasedAtMs())
                    .setUrl(version.url());
            org.dendrite.core.legacy.LegacyEra era =
                    org.dendrite.core.legacy.LegacyEra.classify(version.id()).orElse(null);
            if (era != null) {
                entry.setEra(era.key())
                        .setEraLabel(era.label())
                        .setJavaMajor(era.javaMajor())
                        .setNotes(era.summary());
            }
            entries.add(entry.build());
        }
        if (!includeLost) {
            return java.util.List.copyOf(entries);
        }
        java.util.Map<org.dendrite.core.legacy.LegacyEra,
                org.dendrite.core.legacy.LegacyCatalog.EraStats> stats =
                org.dendrite.core.legacy.LegacyCatalog.statsOf(publishedIds);
        for (org.dendrite.core.legacy.LegacyCatalog.LostVersion lost
                : org.dendrite.core.legacy.LegacyCatalog.lostVersions(stats::get)) {
            entries.add(org.dendrite.proto.v1.GameVersionEntry.newBuilder()
                    .setId(lost.id())
                    .setType("lost")
                    .setLost(true)
                    .setEra(lost.era().key())
                    .setEraLabel(lost.era().label())
                    .setJavaMajor(lost.era().javaMajor())
                    .setNotes(lost.notes())
                    .build());
        }
        return java.util.List.copyOf(entries);
    }

    @Override
    public void listGameVersions(org.dendrite.proto.v1.ListGameVersionsRequest request,
                                 StreamObserver<org.dendrite.proto.v1.ListGameVersionsResponse> observer) {
        try {
            VanillaInstaller installer = newVanillaInstaller();
            VanillaInstaller.GameVersionList list = installer.listGameVersions(
                    request.getIncludeSnapshots(),
                    request.getLimit(),
                    MirrorRules.Mode.PREFER_MIRROR);

            var builder = org.dendrite.proto.v1.ListGameVersionsResponse.newBuilder()
                    .setFetchedFrom(list.fetchedFrom());
            builder.addAllVersions(buildVersionEntries(list.versions(), request.getIncludeSnapshots()));
            observer.onNext(builder.build());
            observer.onCompleted();
        } catch (IOException | RuntimeException e) {
            LOG.warn("ListGameVersions 失败", e);
            observer.onError(Status.UNAVAILABLE
                    .withDescription("获取版本清单失败：" + e.getMessage())
                    .asRuntimeException());
        }
    }

    @Override
    public void listLoaderVersions(ListLoaderVersionsRequest request,
                                   StreamObserver<ListLoaderVersionsResponse> observer) {
        if (request.getMinecraftVersion().isBlank()) {
            observer.onError(Status.INVALID_ARGUMENT
                    .withDescription("必须提供 minecraft_version").asRuntimeException());
            return;
        }

        // Cleanroom / Forbric：官方在 GitHub Releases 发 installer jar，无头跑它
        GitHubReleaseInstaller.Flavor githubFlavor = GitHubReleaseInstaller.Flavor.of(request.getLoader());
        if (githubFlavor != null) {
            try {
                var versions = newGitHubReleaseInstaller()
                        .listLoaderVersions(githubFlavor, request.getMinecraftVersion());
                observer.onNext(ListLoaderVersionsResponse.newBuilder()
                        .setMinecraftVersion(request.getMinecraftVersion())
                        .setLoader(request.getLoader())
                        .addAllVersions(versions)
                        .setUnsupportedReason(versions.isEmpty()
                                ? "该来源没有可安装的 " + githubFlavor.displayName()
                                        + " 发行版（GitHub Releases 为空、不可达，或资产没有 sha256）"
                                : "")
                        .build());
                observer.onCompleted();
            } catch (IOException | RuntimeException e) {
                LOG.warn("{} 版本列表获取失败", githubFlavor.displayName(), e);
                observer.onError(Status.UNAVAILABLE
                        .withDescription("获取 " + githubFlavor.displayName() + " 版本列表失败："
                                + e.getMessage()).asRuntimeException());
            }
            return;
        }
        // Morrow：官方没有 installer，发行物在 Windows 上跑不起来 → 如实说明，不假装能装
        if (request.getLoader() == LoaderKind.LOADER_KIND_MORROW) {
            observer.onNext(ListLoaderVersionsResponse.newBuilder()
                    .setMinecraftVersion(request.getMinecraftVersion())
                    .setLoader(request.getLoader())
                    .setUnsupportedReason(unsupportedReason(request.getLoader()))
                    .build());
            observer.onCompleted();
            return;
        }
        // LiteLoader：官方只有 versions.json + 一个 jar，版本 JSON 由我们拼
        if (LiteLoaderInstaller.handles(loaderIdOf(request.getLoader()))) {
            try {
                var options = new LiteLoaderInstaller(game).listOptions(request.getMinecraftVersion());
                var builder = ListLoaderVersionsResponse.newBuilder()
                        .setMinecraftVersion(request.getMinecraftVersion())
                        .setLoader(request.getLoader());
                for (int index = 0; index < options.size(); index++) {
                    var option = options.get(index);
                    builder.addVersions(org.dendrite.proto.v1.LoaderVersion.newBuilder()
                            .setVersion(option.version())
                            .setNote(option.build())
                            .setIsLatest(index == 0)
                            .build());
                }
                builder.setUnsupportedReason(options.isEmpty()
                        ? "该 Minecraft 版本没有 LiteLoader（它已停更，只覆盖 1.5.2～1.12.2）" : "");
                observer.onNext(builder.build());
                observer.onCompleted();
            } catch (IOException | InterruptedException | RuntimeException e) {
                LOG.warn("LiteLoader 版本列表获取失败", e);
                observer.onError(Status.UNAVAILABLE
                        .withDescription("获取 LiteLoader 版本列表失败：" + e.getMessage())
                        .asRuntimeException());
            }
            return;
        }
        // Forge / NeoForge：把官方 installer 当执行器，版本清单来自各自 maven
        ForgeInstaller.Flavor installerFlavor = ForgeInstaller.Flavor.of(request.getLoader());
        if (installerFlavor != null) {
            try {
                // 同上：加载器版本要全集（NeoForge 的预发布也会列出来，note 已标注）
                var versions = newForgeInstaller().listLoaderVersions(installerFlavor,
                        request.getMinecraftVersion(), true);
                observer.onNext(ListLoaderVersionsResponse.newBuilder()
                        .setMinecraftVersion(request.getMinecraftVersion())
                        .setLoader(request.getLoader())
                        .addAllVersions(versions)
                        .setUnsupportedReason(versions.isEmpty()
                                ? "该 Minecraft 版本没有可用的 "
                                        + installerFlavor.displayName() + " 版本" : "")
                        .build());
                observer.onCompleted();
            } catch (IOException | RuntimeException e) {
                LOG.warn("{} 版本列表获取失败", installerFlavor.displayName(), e);
                observer.onError(Status.UNAVAILABLE
                        .withDescription("获取 " + installerFlavor.displayName() + " 版本列表失败："
                                + e.getMessage()).asRuntimeException());
            }
            return;
        }

        MetaLoaderInstaller.Flavor flavor = MetaLoaderInstaller.Flavor.of(request.getLoader());
        if (flavor == null) {
            observer.onError(Status.UNIMPLEMENTED
                    .withDescription(unsupportedReason(request.getLoader()))
                    .asRuntimeException());
            return;
        }

        try {
            MetaLoaderInstaller installer = newMetaLoaderInstaller();
            // 加载器版本**一律返回全集**（不按稳定版过滤）。
            // 之前的 bug：这里传 request.getIncludeSnapshots()（界面默认 false），
            // 而 Forge/NeoForge 的元数据没有 stable 字段、Quilt 只能靠版本号猜，
            // 于是被当成"不稳定"过滤掉 —— 表现就是"版本数量明显不足，有时一个都没有"。
            // 不稳定构建会在 note 里标注，由用户自己选，而不是替他藏起来。
            var versions = installer.listLoaderVersions(flavor, request.getMinecraftVersion(),
                    true, MirrorRules.Mode.PREFER_MIRROR);

            observer.onNext(ListLoaderVersionsResponse.newBuilder()
                    .setMinecraftVersion(request.getMinecraftVersion())
                    .setLoader(request.getLoader())
                    .addAllVersions(versions)
                    .setUnsupportedReason(versions.isEmpty()
                            ? "该 Minecraft 版本没有可用的 " + flavor.displayName() + " Loader" : "")
                    .build());
            observer.onCompleted();
        } catch (IOException | RuntimeException e) {
            LOG.warn("ListLoaderVersions 失败", e);
            observer.onError(Status.UNAVAILABLE
                    .withDescription("获取 " + flavor.displayName() + " 版本列表失败："
                            + e.getMessage())
                    .asRuntimeException());
        }
    }

    @Override
    public void installLoader(LoaderRequest request, StreamObserver<InstallProgress> observer) {
        String taskId = request.getTaskId().isBlank()
                ? java.util.UUID.randomUUID().toString()
                : request.getTaskId();

        StreamingSink sink = new StreamingSink(observer, taskId);

        // LiteLoader：下载官方 jar（md5 校验）+ 凭空生成版本 JSON
        if (LiteLoaderInstaller.handles(loaderIdOf(request.getLoader()))) {
            installLiteLoader(request, sink);
            return;
        }
        // Cleanroom / Forbric：官方 installer jar 无头运行
        GitHubReleaseInstaller.Flavor githubFlavor = GitHubReleaseInstaller.Flavor.of(request.getLoader());
        if (githubFlavor != null) {
            installViaGitHubInstaller(githubFlavor, request, sink, taskId);
            return;
        }
        // Morrow：官方没有 installer（发行物只有 Linux natives 的 agent jar），如实拒绝
        if (request.getLoader() == LoaderKind.LOADER_KIND_MORROW) {
            sink.fail(ErrorCode.ERROR_CODE_LOADER_UNSUPPORTED,
                    unsupportedReason(request.getLoader()), false);
            return;
        }
        // Forge / NeoForge 走官方 installer（另一条完全不同的执行路径）
        ForgeInstaller.Flavor installerFlavor = ForgeInstaller.Flavor.of(request.getLoader());
        if (installerFlavor != null) {
            installViaOfficialInstaller(installerFlavor, request, sink, taskId);
            return;
        }

        MetaLoaderInstaller.Flavor flavor = MetaLoaderInstaller.Flavor.of(request.getLoader());
        if (flavor == null) {
            sink.fail(ErrorCode.ERROR_CODE_LOADER_UNSUPPORTED,
                    unsupportedReason(request.getLoader()), false);
            return;
        }
        if (request.getMinecraftVersion().isBlank()) {
            sink.fail(ErrorCode.ERROR_CODE_INVALID_ARGUMENT, "必须提供目标 Minecraft 版本", false);
            return;
        }

        try {
            MetaLoaderInstaller installer = newMetaLoaderInstaller();
            MetaLoaderInstaller.InstallParams params = new MetaLoaderInstaller.InstallParams(
                    request.getMinecraftVersion(),
                    request.getLoaderVersion().isBlank() ? null : request.getLoaderVersion(),
                    MirrorRules.Mode.PREFER_MIRROR,
                    request.getDownload().getMaxConcurrency() > 0
                            ? request.getDownload().getMaxConcurrency() : 8);

            MetaLoaderInstaller.InstallOutcome outcome =
                    installer.install(flavor, params, sink::emit, sink::isCancelled);

            LOG.info("{} 安装完成：task={} versionId={} loader={} libs={} bytes={}",
                    flavor.displayName(),
                    taskId, outcome.versionId(), outcome.loaderVersion(),
                    outcome.libraryCount(), outcome.downloadedBytes());
            sink.complete();
        } catch (InstallCancelledException e) {
            LOG.info("安装被取消：task={}", taskId);
            sink.fail(ErrorCode.ERROR_CODE_TASK_CANCELLED, "安装已取消", true);
        } catch (IOException | RuntimeException e) {
            LOG.error("{} 安装失败：task={}", flavor.displayName(), taskId, e);
            sink.fail(ErrorCode.ERROR_CODE_LOADER_INSTALL_FAILED,
                    flavor.displayName() + " 安装失败："
                            + (e.getMessage() == null ? e.toString() : e.getMessage()), true);
        }
    }

    @Override
    public void installGame(org.dendrite.proto.v1.InstallGameRequest request,
                            StreamObserver<InstallProgress> observer) {
        String taskId = request.getTaskId().isBlank()
                ? java.util.UUID.randomUUID().toString()
                : request.getTaskId();
        StreamingSink sink = new StreamingSink(observer, taskId);

        if (request.getMinecraftVersion().isBlank()) {
            sink.fail(ErrorCode.ERROR_CODE_INVALID_ARGUMENT, "必须提供 minecraft_version", false);
            return;
        }

        try {
            org.dendrite.core.install.VanillaInstaller installer = new org.dendrite.core.install.VanillaInstaller(
                    mirrors, downloader, game);

            org.dendrite.core.install.VanillaInstaller.InstallParams params =
                    new org.dendrite.core.install.VanillaInstaller.InstallParams(
                            request.getMinecraftVersion(),
                            request.getInstallAssets(),
                            request.getInstallNatives(),
                            MirrorRules.Mode.PREFER_MIRROR,
                            request.getDownload().getMaxConcurrency() > 0
                                    ? request.getDownload().getMaxConcurrency() : 8);

            var outcome = installer.install(params, sink::emit, sink::isCancelled);
            LOG.info("原版安装完成：task={} version={} libs={} assets={} bytes={}",
                    taskId, outcome.versionId(), outcome.libraryCount(),
                    outcome.assetCount(), outcome.downloadedBytes());
            sink.complete();
        } catch (InstallCancelledException e) {
            sink.fail(ErrorCode.ERROR_CODE_TASK_CANCELLED, "安装已取消", true);
        } catch (IOException | RuntimeException e) {
            LOG.error("原版安装失败：task={}", taskId, e);
            sink.fail(ErrorCode.ERROR_CODE_LOADER_INSTALL_FAILED,
                    "原版安装失败："
                            + (e.getMessage() == null ? e.toString() : e.getMessage()), true);
        }
    }

    // ------------------------------------------------------------------

    /**
     * 整合包导入（`.mrpack`）。
     *
     * <p>两种来源都支持：
     * <ul>
     *   <li>{@code modpack_path} —— 用户本地的 .mrpack 文件，直接导入；</li>
     *   <li>{@code remote} —— 在线整合包。先按项目/版本找到 .mrpack 文件并下载到临时目录，
     *       导入完成后删掉临时文件，对用户来说就是"一键装整合包"。</li>
     * </ul>
     *
     * <p>CurseForge 的整合包是 zip + `manifest.json`，与 Modrinth 的 `.mrpack` 是两套格式，
     * 这里明确拒绝而不是硬塞进同一个解析器。
     */
    @Override
    public void installModpack(org.dendrite.proto.v1.InstallModpackRequest request,
                               StreamObserver<InstallProgress> observer) {
        String taskId = request.getTaskId().isBlank()
                ? java.util.UUID.randomUUID().toString()
                : request.getTaskId();
        StreamingSink sink = new StreamingSink(observer, taskId);

        java.nio.file.Path modpackFile = null;
        boolean temporary = false;

        try {
            switch (request.getSourceCase()) {
                case MODPACK_PATH -> {
                    if (request.getModpackPath().isBlank()) {
                        sink.fail(ErrorCode.ERROR_CODE_INVALID_ARGUMENT, "整合包路径为空", false);
                        return;
                    }
                    modpackFile = java.nio.file.Path.of(request.getModpackPath());
                }
                case REMOTE -> {
                    var ref = request.getRemote();
                    if (ref.getSource() == org.dendrite.proto.v1.ContentSource
                            .CONTENT_SOURCE_CURSEFORGE) {
                        sink.fail(ErrorCode.ERROR_CODE_UNIMPLEMENTED,
                                "在线浏览只接了 Modrinth；CurseForge 整合包请下载 zip 后走"
                                        + "「导入本地的整合包文件」（manifest.json 格式已支持）。",
                                false);
                        return;
                    }
                    sink.emit(downloadStage(0.01, "正在定位整合包文件…"));
                    modpackFile = downloadRemoteModpack(ref, sink);
                    temporary = true;
                    if (modpackFile == null) {
                        return; // 已发出错误
                    }
                }
                default -> {
                    sink.fail(ErrorCode.ERROR_CODE_INVALID_ARGUMENT,
                            "必须提供整合包文件路径，或选择在线整合包", false);
                    return;
                }
            }

            org.dendrite.core.content.ModpackImporter importer =
                    new org.dendrite.core.content.ModpackImporter(game, mirrors, downloader, instanceStore, javaDiscovery);

            var outcome = importer.importPack(
                    new org.dendrite.core.content.ModpackImporter.ImportParams(
                            modpackFile,
                            request.getInstanceName(),
                            true,
                            request.getOverwrite(),
                            MirrorRules.Mode.PREFER_MIRROR,
                            request.getDownload().getMaxConcurrency() > 0
                                    ? request.getDownload().getMaxConcurrency() : 8),
                    sink::emit, sink::isCancelled);

            LOG.info("整合包导入完成：task={} instance={} version={} files={} overrides={} bytes={}",
                    taskId, outcome.instanceName(), outcome.versionId(),
                    outcome.fileCount(), outcome.overriddenCount(), outcome.downloadedBytes());
            sink.complete();
        } catch (InstallCancelledException e) {
            sink.fail(ErrorCode.ERROR_CODE_TASK_CANCELLED, "导入已取消", true);
        } catch (IOException | RuntimeException e) {
            LOG.error("整合包导入失败：task={}", taskId, e);
            sink.fail(ErrorCode.ERROR_CODE_LOADER_INSTALL_FAILED,
                    "整合包导入失败：" + (e.getMessage() == null ? e.toString() : e.getMessage()),
                    true);
        } finally {
            if (temporary && modpackFile != null) {
                try {
                    java.nio.file.Files.deleteIfExists(modpackFile);
                } catch (IOException e) {
                    LOG.debug("清理临时整合包失败：{}", modpackFile);
                }
            }
        }
    }

    /**
     * 找到并下载在线整合包的 `.mrpack`，返回本地临时文件路径。
     *
     * <p>失败时已经向 sink 发过终止性错误，返回 null。
     */
    private java.nio.file.Path downloadRemoteModpack(
            org.dendrite.proto.v1.ModpackRef ref, StreamingSink sink) {
        if (ref.getProjectId().isBlank()) {
            sink.fail(ErrorCode.ERROR_CODE_INVALID_ARGUMENT, "在线整合包缺少 project_id", false);
            return null;
        }

        final org.dendrite.core.content.ModrinthClient client =
                new org.dendrite.core.content.ModrinthClient(mirrors);
        final java.util.List<org.dendrite.core.content.ModrinthClient.Version> versions;
        try {
            versions = client.listVersions(ref.getProjectId(), "",
                    org.dendrite.proto.v1.LoaderKind.LOADER_KIND_UNSPECIFIED, 50);
        } catch (RuntimeException e) {
            sink.fail(ErrorCode.ERROR_CODE_MIRROR_UNAVAILABLE,
                    "获取整合包版本失败：" + e.getMessage(), true);
            return null;
        }
        if (versions.isEmpty()) {
            sink.fail(ErrorCode.ERROR_CODE_NOT_FOUND,
                    "该项目没有可用的整合包版本：" + ref.getProjectId(), false);
            return null;
        }

        org.dendrite.core.content.ModrinthClient.Version version = ref.getVersionId().isBlank()
                ? versions.get(0)
                : versions.stream()
                        .filter(candidate -> candidate.versionId().equals(ref.getVersionId()))
                        .findFirst()
                        .orElse(null);
        if (version == null) {
            sink.fail(ErrorCode.ERROR_CODE_NOT_FOUND,
                    "找不到指定的整合包版本：" + ref.getVersionId(), false);
            return null;
        }

        org.dendrite.core.content.ModrinthClient.File packFile = version.files().stream()
                .filter(file -> file.fileName().toLowerCase(java.util.Locale.ROOT)
                        .endsWith(".mrpack"))
                .findFirst()
                .orElse(null);
        if (packFile == null) {
            sink.fail(ErrorCode.ERROR_CODE_NOT_FOUND,
                    "该版本没有 .mrpack 文件（可能不是 Modrinth 格式的整合包）", false);
            return null;
        }

        try {
            java.nio.file.Path target = java.nio.file.Files.createTempFile("dendrite-modpack-", ".mrpack");
            sink.emit(downloadStage(0.01, "正在下载整合包 " + packFile.fileName() + "…"));
            downloader.download(
                    new org.dendrite.core.download.DownloadSpec(
                            packFile.fileName(),
                            mirrors.resolve(packFile.url(), MirrorRules.Mode.PREFER_OFFICIAL),
                            target,
                            packFile.sha1().length() == 40 ? packFile.sha1() : null,
                            packFile.size()),
                    progress -> sink.emit(downloadStage(
                            0.01 + 0.02 * Math.max(0, progress.ratio()),
                            "正在下载整合包 " + packFile.fileName())));
            return target;
        } catch (IOException | RuntimeException e) {
            sink.fail(ErrorCode.ERROR_CODE_DOWNLOAD_FAILED,
                    "下载整合包失败：" + e.getMessage(), true);
            return null;
        }
    }

    private static InstallProgress downloadStage(double overall, String message) {
        return InstallProgress.newBuilder()
                .setStage(InstallStage.INSTALL_STAGE_DOWNLOADING)
                .setStageProgress(Math.max(0, Math.min(1, overall)))
                .setOverallProgress(Math.max(0, Math.min(1, overall)))
                .setMessage(message)
                .build();
    }

    // ------------------------------------------------------------------

    /**
     * Forge / NeoForge：下载并运行官方 installer。
     *
     * <p>与元数据型加载器（Fabric/Quilt）的区别在于"谁来干活"：
     * 那边是我们自己拼版本 JSON，这边是官方 installer 自己下库、自己打补丁、
     * 自己写 {@code versions/<id>/<id>.json}。我们只负责准备环境、喂 Java、收进度。
     */
    /**
     * LiteLoader 安装：下载官方 jar（md5 校验）并写出继承原版的版本 JSON。
     *
     * <p>进度只有几个阶段（下载 → 校验 → 写 JSON），没有 installer 子进程，
     * 所以不走 {@code installViaOfficialInstaller} 那条路。
     */
    /** 把协议枚举转成加载器短 id（与 {@link LoaderCatalog} 里的 id 一致）。 */
    private static String loaderIdOf(org.dendrite.proto.v1.LoaderKind kind) {
        return switch (kind) {
            case LOADER_KIND_VANILLA -> "vanilla";
            case LOADER_KIND_FABRIC -> "fabric";
            case LOADER_KIND_QUILT -> "quilt";
            case LOADER_KIND_LEGACY_FABRIC -> "legacyfabric";
            case LOADER_KIND_FORGE -> "forge";
            case LOADER_KIND_NEOFORGE -> "neoforge";
            case LOADER_KIND_LITELOADER -> "liteloader";
            case LOADER_KIND_OPTIFINE -> "optifine";
            case LOADER_KIND_CLEANROOM -> "cleanroom";
            case LOADER_KIND_FORBRIC -> "forbric";
            case LOADER_KIND_MORROW -> "morrow";
            default -> "";
        };
    }
    private void installLiteLoader(LoaderRequest request, StreamingSink sink) {
        try {
            sink.emit(downloadStage(0.02, "解析 LiteLoader 版本清单…"));
            var installer = new LiteLoaderInstaller(game);
            var options = installer.listOptions(request.getMinecraftVersion());
            if (options.isEmpty()) {
                sink.fail(ErrorCode.ERROR_CODE_LOADER_UNSUPPORTED,
                        "该 Minecraft 版本没有 LiteLoader（它已停更，只覆盖 1.5.2～1.12.2）", false);
                return;
            }
            var option = options.stream()
                    .filter(item -> request.getLoaderVersion().isBlank()
                            || item.version().equalsIgnoreCase(request.getLoaderVersion()))
                    .findFirst()
                    .orElse(options.get(0));

            sink.emit(downloadStage(0.2, "下载 LiteLoader " + option.version()));
            var outcome = installer.install(request.getMinecraftVersion(), option, message -> {
                LOG.info("{}", message);
                sink.emit(downloadStage(0.6, message));
            });

            LOG.info("LiteLoader 安装完成：task={} versionId={} loader={} bytes={}",
                    request.getTaskId(), outcome.versionId(), option.version(), outcome.bytes());
            sink.emit(downloadStage(0.98, "版本 JSON 已就绪"));
            sink.complete();
        } catch (IOException | InterruptedException | RuntimeException e) {
            LOG.warn("LiteLoader 安装失败", e);
            sink.fail(ErrorCode.ERROR_CODE_LOADER_INSTALL_FAILED,
                    "LiteLoader 安装失败：" + e.getMessage(), true);
        }
    }
    private void installViaOfficialInstaller(ForgeInstaller.Flavor flavor,
                                             LoaderRequest request, StreamingSink sink,
                                             String taskId) {
        if (request.getMinecraftVersion().isBlank()) {
            sink.fail(ErrorCode.ERROR_CODE_INVALID_ARGUMENT, "必须提供目标 Minecraft 版本", false);
            return;
        }

        String javaPath = request.getJavaPath();
        if (javaPath == null || javaPath.isBlank()) {
            javaPath = pickJavaFor(request.getMinecraftVersion());
        }
        if (javaPath == null || javaPath.isBlank()) {
            sink.fail(ErrorCode.ERROR_CODE_JAVA_NOT_FOUND,
                    "没有找到可用的 Java，无法运行 " + flavor.displayName() + " 安装器", false);
            return;
        }
        sink.emit(InstallProgress.newBuilder()
                .setStage(InstallStage.INSTALL_STAGE_RESOLVING)
                .setStageProgress(0.01)
                .setOverallProgress(0.01)
                .setMessage("将使用 Java：" + javaPath)
                .setLog(org.dendrite.proto.v1.InstallLogLine.newBuilder()
                        .setLevel(org.dendrite.proto.v1.LogLevel.LOG_LEVEL_INFO)
                        .setText("[启动器] 将使用 Java：" + javaPath)
                        .build())
                .build());

        try {
            ForgeInstaller installer = newForgeInstaller();
            var outcome = installer.install(
                    flavor,
                    new ForgeInstaller.InstallParams(
                            request.getMinecraftVersion(),
                            request.getLoaderVersion().isBlank() ? null : request.getLoaderVersion(),
                            javaPath,
                            MirrorRules.Mode.PREFER_OFFICIAL,
                            request.getInstallerTimeoutMs() > 0
                                    ? request.getInstallerTimeoutMs() : 0),
                    sink::emit, sink::isCancelled);

            LOG.info("{} 安装完成：task={} versionId={} loader={} 用时 {} ms",
                    flavor.displayName(), taskId, outcome.versionId(),
                    outcome.loaderVersion(), outcome.elapsedMs());
            sink.complete();
        } catch (InstallCancelledException e) {
            sink.fail(ErrorCode.ERROR_CODE_TASK_CANCELLED, "安装已取消", true);
        } catch (IOException | RuntimeException e) {
            LOG.error("{} 安装失败：task={}", flavor.displayName(), taskId, e);
            sink.fail(ErrorCode.ERROR_CODE_LOADER_INSTALL_FAILED,
                    flavor.displayName() + " 安装失败："
                            + (e.getMessage() == null ? e.toString() : e.getMessage()), true);
        }
    }

    /**
     * Cleanroom / Forbric：下载官方 installer jar（SHA256 校验）并无头运行它。
     *
     * <p>与 Forge 那条路径的区别只在"怎么跑"：Forge 用 {@code --installClient}，
     * 这两家各用自己的参数（Cleanroom: {@code client --dir … --yes}；
     * Forbric: {@code --dir …}），具体命令由 {@link GitHubReleaseInstaller} 里各自的分支决定。
     * 前置条件一样：目标目录里得先有原版，installer 会读原版版本 JSON 做合并。
     */
    private void installViaGitHubInstaller(GitHubReleaseInstaller.Flavor flavor,
                                           LoaderRequest request, StreamingSink sink, String taskId) {
        if (request.getMinecraftVersion().isBlank() && flavor.supportedMinecraft().isEmpty()) {
            sink.fail(ErrorCode.ERROR_CODE_INVALID_ARGUMENT, "必须提供目标 Minecraft 版本", false);
            return;
        }
        String javaPath = request.getJavaPath().isBlank() ? pickJavaFor(request.getMinecraftVersion())
                : request.getJavaPath();
        try {
            GitHubReleaseInstaller.InstallOutcome outcome = newGitHubReleaseInstaller().install(
                    flavor,
                    new GitHubReleaseInstaller.InstallParams(
                            request.getMinecraftVersion(),
                            request.getLoaderVersion().isBlank() ? null : request.getLoaderVersion(),
                            javaPath,
                            MirrorRules.Mode.PREFER_OFFICIAL,
                            request.getInstallerTimeoutMs() > 0 ? request.getInstallerTimeoutMs() : 0),
                    sink::emit, sink::isCancelled);

            LOG.info("{} 安装完成：task={} versionId={} loader={} 用时 {} ms",
                    flavor.displayName(), taskId, outcome.versionId(),
                    outcome.loaderVersion(), outcome.elapsedMs());
            sink.complete();
        } catch (InstallCancelledException e) {
            sink.fail(ErrorCode.ERROR_CODE_TASK_CANCELLED, "安装已取消", true);
        } catch (IOException | RuntimeException e) {
            LOG.error("{} 安装失败：task={}", flavor.displayName(), taskId, e);
            sink.fail(ErrorCode.ERROR_CODE_LOADER_INSTALL_FAILED,
                    flavor.displayName() + " 安装失败："
                            + (e.getMessage() == null ? e.toString() : e.getMessage()), true);
        }
    }

    /** 按目标 MC 版本挑一个最合适的 Java（installer 与游戏共用同一套评分）。 */
    private String pickJavaFor(String minecraftVersion) {
        if (javaDiscovery == null) {
            return null;
        }
        try {
            var runtimes = javaDiscovery.scan(org.dendrite.core.java.JavaDiscovery.ScanOptions.defaults());
            int required = org.dendrite.core.java.JavaSuitability.requiredMajor(minecraftVersion);
            org.dendrite.core.java.JavaRuntimeInfo best = null;
            int bestScore = -1;
            for (var runtime : runtimes) {
                int score = org.dendrite.core.java.JavaSuitability.score(runtime, required);
                if (score > bestScore) {
                    bestScore = score;
                    best = runtime;
                }
            }
            return best == null ? null : best.executable().toString();
        } catch (RuntimeException e) {
            LOG.warn("扫描 Java 失败：{}", e.toString());
            return null;
        }
    }

    private ForgeInstaller newForgeInstaller() {
        return new ForgeInstaller(mirrors, downloader, game);
    }
    private MetaLoaderInstaller newMetaLoaderInstaller() {
        return new MetaLoaderInstaller(mirrors, downloader, game);
    }
    private GitHubReleaseInstaller newGitHubReleaseInstaller() {
        return new GitHubReleaseInstaller(mirrors, downloader, game);
    }

    private VanillaInstaller newVanillaInstaller() {
        return new VanillaInstaller(mirrors, downloader, game);
    }

    /**
     * 进度流适配器：负责补齐信封字段、做背压合并、处理取消与终止。
     */
    private static final class StreamingSink {

        private final StreamObserver<InstallProgress> observer;
        private final String taskId;
        private final AtomicLong sequence = new AtomicLong();
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final AtomicBoolean terminated = new AtomicBoolean();

        /** 下游未就绪时只保留最新的一帧可丢弃进度。 */
        private final Object lock = new Object();
        private InstallProgress pending;

        private StreamingSink(StreamObserver<InstallProgress> observer, String taskId) {
            this.observer = observer;
            this.taskId = taskId;

            if (observer instanceof ServerCallStreamObserver<InstallProgress> server) {
                server.setOnCancelHandler(() -> {
                    cancelled.set(true);
                    LOG.info("客户端取消了安装流：task={}", taskId);
                });
                // 注意：这里刻意**不**调用 disableAutoRequest()。
                // 自动流控由 gRPC 处理，我们只借助 isReady() 决定是否合并进度帧；
                // 手动 request(1) 的窗口管理一旦出错就会死锁，收益不抵风险。
            }
        }

        boolean isCancelled() {
            return cancelled.get();
        }

        void emit(InstallProgress progress) {
            if (cancelled.get() || terminated.get()) {
                return;
            }
            InstallProgress enriched = enrich(progress);

            synchronized (lock) {
                if (isDroppable(enriched)) {
                    if (!isReady()) {
                        pending = enriched;   // 只保留最新，内存有界
                        return;
                    }
                }
                flushPendingLocked();
                safeOnNext(enriched);
            }
        }

        void complete() {
            if (terminated.compareAndSet(false, true)) {
                synchronized (lock) {
                    flushPendingLocked();
                }
                safeOnCompleted();
            }
        }

        void fail(ErrorCode code, String message, boolean retryable) {
            if (!terminated.compareAndSet(false, true)) {
                return;
            }
            InstallProgress failure = InstallProgress.newBuilder()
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
                    .build();
            synchronized (lock) {
                pending = null;
                safeOnNext(failure);
            }
            safeOnCompleted();
        }

        private InstallProgress enrich(InstallProgress progress) {
            return progress.toBuilder()
                    .setTaskId(taskId)
                    .setSequence(sequence.incrementAndGet())
                    .setTimestampMs(System.currentTimeMillis())
                    .build();
        }

        /** 传输进度帧可丢；阶段/汇总/错误帧必须送达。 */
        private static boolean isDroppable(InstallProgress progress) {
            return progress.hasTransfer();
        }

        private boolean isReady() {
            if (observer instanceof ServerCallStreamObserver<InstallProgress> server) {
                return server.isReady();
            }
            return true;
        }

        private void flushPendingLocked() {
            if (pending != null) {
                safeOnNext(pending);
                pending = null;
            }
        }

        private void safeOnNext(InstallProgress progress) {
            try {
                observer.onNext(progress);
            } catch (RuntimeException e) {
                cancelled.set(true);
                LOG.debug("发送进度帧失败（客户端可能已断开）：{}", e.toString());
            }
        }

        private void safeOnCompleted() {
            try {
                observer.onCompleted();
            } catch (RuntimeException e) {
                LOG.debug("关闭进度流失败：{}", e.toString());
            }
        }
    }
}


