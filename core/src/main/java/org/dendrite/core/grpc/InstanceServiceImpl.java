package org.dendrite.core.grpc;

import com.google.protobuf.Empty;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.fs.LauncherConfig;
import org.dendrite.core.instance.Instance;
import org.dendrite.core.instance.InstanceDetails;
import org.dendrite.core.instance.InstanceIconResolver;
import org.dendrite.core.instance.InstanceScanEntry;
import org.dendrite.core.instance.InstanceScanIssue;
import org.dendrite.core.instance.InstanceScanResult;
import org.dendrite.core.instance.InstanceScanner;
import org.dendrite.core.instance.InstanceStore;
import org.dendrite.proto.v1.CloneInstanceRequest;
import org.dendrite.proto.v1.CreateInstanceRequest;
import org.dendrite.proto.v1.DeleteInstanceRequest;
import org.dendrite.proto.v1.DeleteInstanceResponse;
import org.dendrite.proto.v1.InstanceAvailability;
import org.dendrite.proto.v1.InstanceIconSource;
import org.dendrite.proto.v1.InstanceInfo;
import org.dendrite.proto.v1.InstanceIsolationMode;
import org.dendrite.proto.v1.InstanceList;
import org.dendrite.proto.v1.InstanceRef;
import org.dendrite.proto.v1.InstanceScanIssueList;
import org.dendrite.proto.v1.InstanceScanProblem;
import org.dendrite.proto.v1.InstanceScanProblemKind;
import org.dendrite.proto.v1.InstanceScanStats;
import org.dendrite.proto.v1.InstanceServiceGrpc;
import org.dendrite.proto.v1.LoaderKind;
import org.dendrite.proto.v1.UpdateInstanceRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

/**
 * {@code InstanceService} 实现：实例扫描 + 清单叠加层的增删改查与克隆。
 *
 * <p>P0-B 之后的核心语义（对齐 HMCL 的行为、实现自研）：
 * <ul>
 *   <li><b>扫描优先</b>：{@code versions/<id>} 里每个目录直接是一个可玩条目，
 *       不需要用户先「创建实例」；</li>
 *   <li><b>清单叠加</b>：{@link InstanceStore} 只存用户覆盖（显示名/图标/隔离/Java/内存/参数）。
 *       叠加层按 {@code versionId} 关联扫描条目；叠加层指向的版本不在磁盘上 → 标「缺失」；</li>
 *   <li><b>纯扫描条目的 instance_id = 版本目录名</b>：这样即便没有叠加层，
 *       旧的启动/删除调用方（把 instance_id 当版本 ID）仍然可用，不需要改 {@code GameService}；</li>
 *   <li>用户对纯扫描条目改任一设置时，Core **自动建叠加层**；显式「转为独立实例」则用
 *       {@code CreateInstance(isolation=ISOLATED)}。</li>
 * </ul>
 */
public final class InstanceServiceImpl extends InstanceServiceGrpc.InstanceServiceImplBase {

    private static final Logger LOG = LoggerFactory.getLogger(InstanceServiceImpl.class);

    private final GameDirectory game;
    private final InstanceStore store;
    private final Predicate<String> isRunning;
    /** 新实例默认值的来源；为空时用内置缺省（兼容老调用方与测试）。 */
    private final LauncherConfig launcherConfig;
    /** 只读扫描器（带增量缓存；同一 Core 进程内复用）。 */
    private final InstanceScanner scanner;

    public InstanceServiceImpl(GameDirectory game, InstanceStore store,
                               Predicate<String> isRunning) {
        this(game, store, isRunning, null, new InstanceScanner(game));
    }

    public InstanceServiceImpl(GameDirectory game, InstanceStore store,
                               Predicate<String> isRunning, LauncherConfig launcherConfig) {
        this(game, store, isRunning, launcherConfig, new InstanceScanner(game));
    }

    /** 完整构造（测试/接线可注入扫描器，以便复用缓存或伪造扫描结果）。 */
    public InstanceServiceImpl(GameDirectory game, InstanceStore store,
                               Predicate<String> isRunning, LauncherConfig launcherConfig,
                               InstanceScanner scanner) {
        this.game = game;
        this.store = store;
        this.isRunning = isRunning == null ? id -> false : isRunning;
        this.launcherConfig = launcherConfig;
        this.scanner = scanner == null ? new InstanceScanner(game) : scanner;
    }

    /** 当前生效的新实例默认值。 */
    private LauncherConfig.InstanceDefaults defaults() {
        return launcherConfig == null
                ? LauncherConfig.defaults().instanceDefaults()
                : launcherConfig.instanceDefaults();
    }

    // ------------------------------------------------------------------

    @Override
    public void listInstances(Empty request, StreamObserver<InstanceList> observer) {
        try {
            InstanceScanResult scan = scanner.scan();
            List<InstanceInfo> infos = merge(scan);
            observer.onNext(InstanceList.newBuilder()
                    .addAllInstances(infos)
                    .setDefaultInstanceId(nullToEmpty(defaultInstanceId()))
                    .addAllScanProblems(scan.issues().stream()
                            .map(InstanceServiceImpl::toProtoProblem).toList())
                    .setScanStats(toProtoStats(scan.stats()))
                    .build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("读取实例列表失败", e));
        }
    }

    @Override
    public void listInstanceScanIssues(Empty request,
                                       StreamObserver<InstanceScanIssueList> observer) {
        try {
            InstanceScanResult scan = scanner.scan();
            observer.onNext(InstanceScanIssueList.newBuilder()
                    .addAllProblems(scan.issues().stream()
                            .map(InstanceServiceImpl::toProtoProblem).toList())
                    .setStats(toProtoStats(scan.stats()))
                    .build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("读取实例识别问题失败", e));
        }
    }

    @Override
    public void getInstance(InstanceRef request, StreamObserver<InstanceInfo> observer) {
        try {
            InstanceScanResult scan = scanner.scan();
            Optional<Instance> found = store.resolve(request.getInstanceId());
            if (found.isPresent()) {
                Instance instance = found.get();
                observer.onNext(toProto(instance, scan.byId(instance.versionId()).orElse(null)));
            } else {
                Optional<InstanceScanEntry> entry = scan.byId(request.getInstanceId());
                if (entry.isEmpty()) {
                    observer.onError(Status.NOT_FOUND
                            .withDescription("实例不存在：" + request.getInstanceId())
                            .asRuntimeException());
                    return;
                }
                observer.onNext(toProtoScanned(entry.get()));
            }
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("读取实例失败", e));
        }
    }

    @Override
    public void createInstance(CreateInstanceRequest request,
                               StreamObserver<InstanceInfo> observer) {
        try {
            String versionId = request.getGameVersion();
            if (versionId == null || versionId.isBlank()) {
                observer.onError(Status.INVALID_ARGUMENT
                        .withDescription("必须指定 game_version（要绑定的版本目录名）")
                        .asRuntimeException());
                return;
            }
            // 「未指定」交给全局默认值：老客户端不传 isolation / 内存时也跟随用户在设置页里的选择
            LauncherConfig.InstanceDefaults defaults = defaults();
            GameDirectory.Isolation isolation = switch (request.getIsolation()) {
                case INSTANCE_ISOLATION_MODE_SHARED -> GameDirectory.Isolation.SHARED;
                case INSTANCE_ISOLATION_MODE_ISOLATED -> GameDirectory.Isolation.ISOLATED;
                default -> defaults.isolated()
                        ? GameDirectory.Isolation.ISOLATED : GameDirectory.Isolation.SHARED;
            };

            Instance instance = new Instance(
                    Instance.newId(),
                    request.getName().isBlank() ? versionId : request.getName(),
                    versionId,
                    request.getJavaPath(),
                    request.getMaxMemoryMb() > 0 ? request.getMaxMemoryMb() : defaults.maxMemoryMb(),
                    0,
                    defaults.windowWidth(),
                    defaults.windowHeight(),
                    isolation,
                    request.getIconPath(),
                    "",
                    defaults.extraJvmArgs(),
                    defaults.extraGameArgs(),
                    System.currentTimeMillis(),
                    0,
                    0);

            store.put(instance);
            ensureInstanceDirs(instance);
            LOG.info("已创建实例：{}（版本 {}，隔离 {}）",
                    instance.name(), instance.versionId(), isolation);
            observer.onNext(toProto(instance, findScanned(instance.versionId()).orElse(null)));
            observer.onCompleted();
        } catch (IllegalArgumentException e) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage())
                    .asRuntimeException());
        } catch (RuntimeException e) {
            observer.onError(internal("创建实例失败", e));
        }
    }

    @Override
    public void updateInstance(UpdateInstanceRequest request,
                               StreamObserver<InstanceInfo> observer) {
        try {
            InstanceInfo patch = request.getInstance();
            Optional<Instance> existing = store.resolve(patch.getInstanceId());
            Instance base;
            if (existing.isPresent()) {
                base = existing.get();
            } else {
                // 扫描优先：对「纯扫描条目」改设置时，Core 懒创建叠加层。
                Optional<Instance> adopted = adoptScanned(patch, request.getClearJavaPath());
                if (adopted.isEmpty()) {
                    observer.onError(Status.NOT_FOUND
                            .withDescription("实例不存在：" + patch.getInstanceId())
                            .asRuntimeException());
                    return;
                }
                base = adopted.get();
            }

            GameDirectory.Isolation isolation = patch.getIsolation()
                    == InstanceIsolationMode.INSTANCE_ISOLATION_MODE_SHARED
                    ? GameDirectory.Isolation.SHARED : base.isolation();

            // Java：clear_java_path 是「显式清空」（恢复跟随全局默认 / 自动选择）；
            // 不传时保持历史语义——空串 = 不修改，避免旧客户端整包提交误清清实例 pin。
            String javaPath = request.getClearJavaPath()
                    ? ""
                    : patch.getJavaPath().isBlank() ? base.javaPath() : patch.getJavaPath();

            Instance updated = new Instance(
                    base.id(),
                    patch.getName().isBlank() ? base.name() : patch.getName(),
                    base.versionId(),
                    javaPath,
                    patch.getMaxMemoryMb() > 0 ? patch.getMaxMemoryMb() : base.maxMemoryMb(),
                    patch.getMinMemoryMb() >= 0 ? patch.getMinMemoryMb() : base.minMemoryMb(),
                    patch.getGameWindowWidth() > 0 ? patch.getGameWindowWidth() : base.windowWidth(),
                    patch.getGameWindowHeight() > 0 ? patch.getGameWindowHeight() : base.windowHeight(),
                    isolation,
                    // 客户端整包提交：空路径明确清除自定义图标，恢复自动发现。
                    patch.getIconPath(),
                    patch.getNotes().isBlank() ? base.notes() : patch.getNotes(),
                    patch.getExtraJvmArgsCount() > 0
                            ? patch.getExtraJvmArgsList() : base.extraJvmArgs(),
                    patch.getExtraGameArgsCount() > 0
                            ? patch.getExtraGameArgsList() : base.extraGameArgs(),
                    base.createdAtMs(),
                    base.lastPlayedAtMs(),
                    base.totalPlayTimeMs());

            store.put(updated);
            ensureInstanceDirs(updated);
            LOG.info("已更新实例：{}（Java：{}）", updated.id(),
                    updated.javaPath().isBlank() ? "自动选择" : updated.javaPath());
            observer.onNext(toProto(updated, findScanned(updated.versionId()).orElse(null)));
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("更新实例失败", e));
        }
    }

    @Override
    public void deleteInstance(DeleteInstanceRequest request,
                               StreamObserver<DeleteInstanceResponse> observer) {
        try {
            Optional<Instance> found = store.resolve(request.getInstanceId());
            if (found.isEmpty()) {
                // 纯扫描条目没有叠加层可删：如实说明，绝不动磁盘（识别只读）。
                Optional<InstanceScanEntry> scanned = findScanned(request.getInstanceId());
                observer.onNext(DeleteInstanceResponse.newBuilder()
                        .setDeleted(false)
                        .setReason(scanned.isPresent()
                                ? "该条目直接来自磁盘 versions 目录，没有可删除的实例配置；"
                                + "如需删除游戏文件请到游戏目录手动处理"
                                : "实例不存在")
                        .build());
                observer.onCompleted();
                return;
            }
            Instance instance = found.get();

            if (isRunning.test(instance.id())) {
                observer.onNext(DeleteInstanceResponse.newBuilder()
                        .setDeleted(false)
                        .setReason("该实例正在运行，请先停止游戏")
                        .build());
                observer.onCompleted();
                return;
            }

            store.remove(instance.id());

            String reason = "";
            if (request.getDeleteGameFiles()) {
                boolean shared = store.instances().stream()
                        .anyMatch(other -> other.versionId().equals(instance.versionId()));
                if (shared) {
                    reason = "还有其它实例使用同一版本，已保留游戏文件";
                } else {
                    deleteRecursively(game.versionDir(instance.versionId()));
                    reason = "已删除实例与游戏文件";
                }
            } else {
                reason = "已删除实例配置（游戏文件保留）";
            }

            LOG.info("已删除实例 {}：{}", instance.id(), reason);
            observer.onNext(DeleteInstanceResponse.newBuilder()
                    .setDeleted(true)
                    .setReason(reason)
                    .build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("删除实例失败", e));
        }
    }

    @Override
    public void cloneInstance(CloneInstanceRequest request,
                              StreamObserver<InstanceInfo> observer) {
        try {
            Optional<Instance> found = store.resolve(request.getSourceInstanceId());
            if (found.isEmpty()) {
                observer.onError(Status.NOT_FOUND
                        .withDescription("源实例不存在：" + request.getSourceInstanceId()
                                + "（扫描条目需要先「转为独立实例」才能克隆）")
                        .asRuntimeException());
                return;
            }
            Instance source = found.get();
            String newName = request.getNewName().isBlank()
                    ? source.name() + " - 副本" : request.getNewName();

            // 克隆产生新的实例 ID，但复用同一个版本；隔离模式下需要复制数据目录
            Instance clone = new Instance(
                    Instance.newId(),
                    newName,
                    source.versionId(),
                    source.javaPath(),
                    source.maxMemoryMb(),
                    source.minMemoryMb(),
                    source.windowWidth(),
                    source.windowHeight(),
                    source.isolation(),
                    source.iconPath(),
                    source.notes(),
                    source.extraJvmArgs(),
                    source.extraGameArgs(),
                    System.currentTimeMillis(),
                    0,
                    0);

            // 隔离模式下每个实例的数据目录就是 versions/<id>，因此克隆需要独立版本目录
            if (source.isolation() == GameDirectory.Isolation.ISOLATED) {
                String clonedVersionId = source.versionId() + "-copy-" + clone.id().substring(0, 6);
                copyVersionDir(source.versionId(), clonedVersionId,
                        request.getCopyMods(), request.getCopySaves(), request.getCopyConfig());
                clone = new Instance(
                        clone.id(), clone.name(), clonedVersionId, clone.javaPath(),
                        clone.maxMemoryMb(), clone.minMemoryMb(), clone.windowWidth(),
                        clone.windowHeight(), clone.isolation(), clone.iconPath(), clone.notes(),
                        clone.extraJvmArgs(), clone.extraGameArgs(), clone.createdAtMs(), 0, 0);
            }

            store.put(clone);
            ensureInstanceDirs(clone);
            LOG.info("已克隆实例：{} -> {}（版本 {}）",
                    source.id(), clone.id(), clone.versionId());
            observer.onNext(toProto(clone, findScanned(clone.versionId()).orElse(null)));
            observer.onCompleted();
        } catch (IOException e) {
            observer.onError(Status.INTERNAL
                    .withDescription("克隆实例失败：" + e.getMessage()).asRuntimeException());
        } catch (RuntimeException e) {
            observer.onError(internal("克隆实例失败", e));
        }
    }

    // ------------------------------------------------------------------
    //  扫描结果 + 叠加层合并
    // ------------------------------------------------------------------

    /** 合并规则：叠加层（用户覆盖）在前并保留其配置；纯扫描条目追加；失效叠加层标「缺失」。 */
    private List<InstanceInfo> merge(InstanceScanResult scan) {
        List<InstanceInfo> infos = new ArrayList<>();
        Set<String> claimedVersions = new HashSet<>();
        for (Instance instance : store.instances()) {
            InstanceScanEntry entry = scan.byId(instance.versionId()).orElse(null);
            claimedVersions.add(instance.versionId());
            infos.add(toProto(instance, entry));
        }
        for (InstanceScanEntry entry : scan.entries()) {
            if (claimedVersions.contains(entry.id())) {
                continue; // 同一版本只出现一次：叠加层赢
            }
            infos.add(toProtoScanned(entry));
        }
        // 排序：缺失的排最后，其余按显示名（UI 会再按「最近游玩」重排，这里只保证确定性）。
        infos.sort(Comparator
                .comparingInt((InstanceInfo info) -> info.getAvailability()
                        == InstanceAvailability.INSTANCE_AVAILABILITY_MISSING ? 1 : 0)
                .thenComparing(InstanceInfo::getName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(InstanceInfo::getInstanceId));
        return infos;
    }

    /** 默认实例：叠加层里记录的默认项；没有叠加层时为空（UI 取列表第一项即可）。 */
    private String defaultInstanceId() {
        String stored = store.defaultInstanceId();
        if (stored != null && !stored.isBlank()) {
            return stored;
        }
        return "";
    }

    /**
     * 为「纯扫描条目」懒创建叠加层（用户在 UI 里改了显示名/内存/Java 等）。
     *
     * <p>默认隔离模式用 **SHARED**：扫描到的版本本来就是「游戏目录里已存在的一堆文件」，
     * 擅自切到 ISOLATED 会让用户已装好的 mods/saves 突然"消失"。要隔离请走
     * {@code CreateInstance(isolation=ISOLATED)}（即 UI 的「转为独立实例」）。
     */
    private Optional<Instance> adoptScanned(InstanceInfo patch, boolean clearJavaPath) {
        Optional<InstanceScanEntry> entry = findScanned(patch.getInstanceId());
        if (entry.isEmpty()) {
            return Optional.empty();
        }
        LauncherConfig.InstanceDefaults defaults = defaults();
        GameDirectory.Isolation isolation = patch.getIsolation()
                == InstanceIsolationMode.INSTANCE_ISOLATION_MODE_ISOLATED
                ? GameDirectory.Isolation.ISOLATED
                : patch.getIsolation() == InstanceIsolationMode.INSTANCE_ISOLATION_MODE_SHARED
                ? GameDirectory.Isolation.SHARED
                : GameDirectory.Isolation.SHARED;
        Instance adopted = new Instance(
                Instance.newId(),
                patch.getName().isBlank() ? entry.get().defaultDisplayName() : patch.getName(),
                entry.get().id(),
                clearJavaPath ? "" : patch.getJavaPath(),
                patch.getMaxMemoryMb() > 0 ? patch.getMaxMemoryMb() : defaults.maxMemoryMb(),
                Math.max(0, patch.getMinMemoryMb()),
                patch.getGameWindowWidth() > 0 ? patch.getGameWindowWidth() : defaults.windowWidth(),
                patch.getGameWindowHeight() > 0 ? patch.getGameWindowHeight() : defaults.windowHeight(),
                isolation,
                patch.getIconPath(),
                patch.getNotes(),
                patch.getExtraJvmArgsList(),
                patch.getExtraGameArgsList(),
                System.currentTimeMillis(),
                0,
                0);
        store.put(adopted);
        ensureInstanceDirs(adopted);
        LOG.info("已为扫描到的版本 {} 创建叠加层：{}", entry.get().id(), adopted.id());
        return Optional.of(adopted);
    }

    private Optional<InstanceScanEntry> findScanned(String versionId) {
        if (versionId == null || versionId.isBlank()) {
            return Optional.empty();
        }
        return scanner.scan().byId(versionId);
    }

    // ------------------------------------------------------------------
    //  Proto 转换
    // ------------------------------------------------------------------

    private InstanceInfo toProto(Instance instance, InstanceScanEntry entry) {
        boolean available = entry != null;
        boolean classic = entry != null && entry.classic();
        String versionId = instance.versionId();
        GameDirectory.Isolation isolation = instance.isolation();
        LauncherConfig.InstanceDefaults defaults = defaults();

        String gameVersion;
        LoaderKind loader;
        String loaderVersion;
        String mainClass;
        boolean hasOptifine;
        if (entry != null) {
            gameVersion = entry.gameVersion();
            loader = entry.loader();
            loaderVersion = entry.loaderVersion();
            mainClass = entry.mainClass();
            hasOptifine = entry.hasOptifine();
        } else {
            InstanceDetails.Details details = InstanceDetails.resolve(game, instance);
            gameVersion = details.gameVersion();
            loader = details.loader();
            loaderVersion = details.loaderVersion();
            mainClass = "";
            hasOptifine = loader == LoaderKind.LOADER_KIND_OPTIFINE;
        }

        Path versionDir = entry != null ? entry.directory() : safeVersionDir(versionId);
        InstanceIconResolver.Resolved icon =
                InstanceIconResolver.resolveWithOrigin(instance.iconPath(), versionDir, loader);
        Path dataDir = game.instanceDataDir(versionId, isolation);
        boolean versionInstalled = isConventionalManifestPresent(versionId);

        return baseBuilder(instance.id(), instance.name(), versionId, gameVersion, loader,
                loaderVersion, isolation, dataDir, instance.javaPath(),
                instance.maxMemoryMb(), instance.minMemoryMb(),
                instance.windowWidth(), instance.windowHeight(),
                instance.iconPath(), icon, instance.createdAtMs(), instance.lastPlayedAtMs(),
                instance.totalPlayTimeMs(),
                safeCountMods(versionId, isolation),
                isRunning.test(instance.id()), instance.notes(),
                instance.extraJvmArgs(), instance.extraGameArgs(), versionInstalled,
                available ? InstanceAvailability.INSTANCE_AVAILABILITY_AVAILABLE
                        : InstanceAvailability.INSTANCE_AVAILABILITY_MISSING,
                entry != null ? entry.directory() : safeVersionDir(versionId),
                entry == null ? null : entry.manifestPath(),
                entry != null && entry.manifestConventional(),
                entry != null && entry.hasPrimaryJar(),
                mainClass,
                entry != null ? entry.lastModifiedMs() : 0L,
                classic,
                hasOptifine,
                true)
                .build();
    }

    private InstanceInfo toProtoScanned(InstanceScanEntry entry) {
        LauncherConfig.InstanceDefaults defaults = defaults();
        // 扫描条目默认共享（mods/saves 留在游戏目录），与叠加层的默认隔离模式保持一致。
        GameDirectory.Isolation isolation = GameDirectory.Isolation.SHARED;
        InstanceIconResolver.Resolved icon =
                InstanceIconResolver.resolveWithOrigin("", entry.directory(), entry.loader());
        Path dataDir = game.instanceDataDir(entry.id(), isolation);
        return baseBuilder(entry.id(), entry.defaultDisplayName(), entry.id(),
                entry.gameVersion(), entry.loader(), entry.loaderVersion(), isolation, dataDir,
                "", defaults.maxMemoryMb(), 0, defaults.windowWidth(), defaults.windowHeight(),
                "", icon, 0L, 0L, 0L,
                safeCountMods(entry.id(), isolation),
                isRunning.test(entry.id()), "",
                List.of(), List.of(),
                isConventionalManifestPresent(entry.id()),
                InstanceAvailability.INSTANCE_AVAILABILITY_AVAILABLE,
                entry.directory(),
                entry.manifestPath(),
                entry.manifestConventional(),
                entry.hasPrimaryJar(),
                entry.mainClass(), entry.lastModifiedMs(), entry.classic(), entry.hasOptifine(),
                false)
                .build();
    }

    /**
     * 公共字段装配（叠加层/扫描条目两条路径必须产出一致形状的消息，
     * 否则「创建后立刻列表」这类相等性断言会漂移）。
     */
    private InstanceInfo.Builder baseBuilder(String instanceId, String name, String versionId,
                                             String gameVersion,
                                             LoaderKind loader,
                                             String loaderVersion,
                                             GameDirectory.Isolation isolation,
                                             Path dataDir, String javaPath,
                                             int maxMemoryMb, int minMemoryMb,
                                             int windowWidth, int windowHeight,
                                             String iconPath, InstanceIconResolver.Resolved icon,
                                             long createdAtMs, long lastPlayedAtMs,
                                             long totalPlayTimeMs, int modCount,
                                             boolean running, String notes,
                                             List<String> extraJvmArgs,
                                             List<String> extraGameArgs,
                                             boolean versionInstalled,
                                             InstanceAvailability availability,
                                             Path sourceDir, Path manifestPath,
                                             boolean manifestConventional,
                                             boolean hasPrimaryJar,
                                             String mainClass, long lastModifiedMs,
                                             boolean classic, boolean hasOptifine,
                                             boolean hasOverlay) {
        return InstanceInfo.newBuilder()
                .setInstanceId(instanceId)
                .setName(name)
                .setGameVersion(nullToEmpty(gameVersion))
                .setLoader(loader)
                .setLoaderVersion(nullToEmpty(loaderVersion))
                .setIsolation(isolation == GameDirectory.Isolation.SHARED
                        ? InstanceIsolationMode.INSTANCE_ISOLATION_MODE_SHARED
                        : InstanceIsolationMode.INSTANCE_ISOLATION_MODE_ISOLATED)
                .setMinecraftDir(dataDir == null ? "" : dataDir.toString())
                .setJavaPath(nullToEmpty(javaPath))
                .setMaxMemoryMb(maxMemoryMb)
                .setMinMemoryMb(minMemoryMb)
                .setGameWindowWidth(windowWidth)
                .setGameWindowHeight(windowHeight)
                .setIconPath(nullToEmpty(iconPath))
                .setIconDataUrl(icon.icon().dataUrl())
                .setDefaultIconKey(icon.icon().defaultKey())
                .setCreatedAtMs(createdAtMs)
                .setLastPlayedAtMs(lastPlayedAtMs)
                .setTotalPlayTimeMs(totalPlayTimeMs)
                .setModCount(modCount)
                .setIsRunning(running)
                .setNotes(nullToEmpty(notes))
                .addAllExtraJvmArgs(extraJvmArgs == null ? List.of() : extraJvmArgs)
                .addAllExtraGameArgs(extraGameArgs == null ? List.of() : extraGameArgs)
                // 版本是否真的在当前生效目录里：切目录后旧实例会变成 false，界面要能提示
                .setVersionInstalled(versionInstalled)
                // ---- 扫描优先 / 清单叠加（P0-B 新字段） ----
                .setAvailability(availability)
                .setVersionId(versionId)
                .setSourceDir(sourceDir == null ? "" : sourceDir.toString())
                .setManifestPath(manifestPath == null ? "" : manifestPath.toString())
                .setManifestIsConventional(manifestConventional)
                .setHasPrimaryJar(hasPrimaryJar)
                .setIconSource(toProtoIconSource(icon.origin()))
                .setHasOverlay(hasOverlay)
                .setMainClass(nullToEmpty(mainClass))
                .setLastModifiedMs(lastModifiedMs)
                .setIsClassic(classic)
                .setHasOptifine(hasOptifine);
    }

    private static InstanceIconSource toProtoIconSource(InstanceIconResolver.Origin origin) {
        return switch (origin) {
            case USER_CUSTOM -> InstanceIconSource.INSTANCE_ICON_SOURCE_USER_CUSTOM;
            case DIRECTORY -> InstanceIconSource.INSTANCE_ICON_SOURCE_DIRECTORY;
            case LOADER -> InstanceIconSource.INSTANCE_ICON_SOURCE_LOADER;
            case NONE -> InstanceIconSource.INSTANCE_ICON_SOURCE_VERSION;
        };
    }

    private static InstanceScanProblem toProtoProblem(InstanceScanIssue issue) {
        return InstanceScanProblem.newBuilder()
                .setDirectoryPath(issue.directory() == null ? "" : issue.directory().toString())
                .setDirectoryId(nullToEmpty(issue.directoryId()))
                .setManifestPath(issue.manifestPath() == null ? "" : issue.manifestPath().toString())
                .setKind(switch (issue.kind()) {
                    case INVALID_ID -> InstanceScanProblemKind.INSTANCE_SCAN_PROBLEM_KIND_INVALID_ID;
                    case EMPTY_DIRECTORY ->
                            InstanceScanProblemKind.INSTANCE_SCAN_PROBLEM_KIND_EMPTY_DIRECTORY;
                    case NO_MANIFEST ->
                            InstanceScanProblemKind.INSTANCE_SCAN_PROBLEM_KIND_NO_MANIFEST;
                    case MALFORMED_MANIFEST ->
                            InstanceScanProblemKind.INSTANCE_SCAN_PROBLEM_KIND_MALFORMED_MANIFEST;
                    case MISSING_PRIMARY_JAR ->
                            InstanceScanProblemKind.INSTANCE_SCAN_PROBLEM_KIND_MISSING_PRIMARY_JAR;
                    case MISSING_PARENT ->
                            InstanceScanProblemKind.INSTANCE_SCAN_PROBLEM_KIND_MISSING_PARENT;
                    case PARENT_CYCLE ->
                            InstanceScanProblemKind.INSTANCE_SCAN_PROBLEM_KIND_PARENT_CYCLE;
                    case NESTED_VERSION ->
                            InstanceScanProblemKind.INSTANCE_SCAN_PROBLEM_KIND_NESTED_VERSION;
                    case IO_ERROR -> InstanceScanProblemKind.INSTANCE_SCAN_PROBLEM_KIND_IO_ERROR;
                })
                .setMessage(nullToEmpty(issue.message()))
                .setDetail(nullToEmpty(issue.detail()))
                .setBlocking(issue.blocking())
                .build();
    }

    private static InstanceScanStats toProtoStats(org.dendrite.core.instance.InstanceScanStats stats) {
        return InstanceScanStats.newBuilder()
                .setGameDirectory(nullToEmpty(stats.gameDirectory()))
                .setScannedDirectories(stats.scannedDirectories())
                .setCacheHits(stats.cacheHits())
                .setFailedDirectories(stats.failedDirectories())
                .setElapsedMs(stats.elapsedMs())
                .setScannedAtMs(stats.scannedAtMs())
                .setIncremental(stats.incremental())
                .setClassicInstances(stats.classicInstances())
                .build();
    }

    // ------------------------------------------------------------------
    //  文件系统小工具
    // ------------------------------------------------------------------

    private Path safeVersionDir(String versionId) {
        try {
            return game.versionDir(versionId);
        } catch (IllegalArgumentException e) {
            return game.versionsDir().resolve(versionId == null ? "" : versionId);
        }
    }

    private boolean isConventionalManifestPresent(String versionId) {
        try {
            return Files.isRegularFile(game.versionJson(versionId));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private int safeCountMods(String versionId, GameDirectory.Isolation isolation) {
        try {
            return InstanceDetails.countMods(game, versionId, isolation);
        } catch (IllegalArgumentException e) {
            return 0;
        }
    }

    private void ensureInstanceDirs(Instance instance) {
        try {
            game.ensureLayout(instance.versionId(), instance.isolation());
        } catch (IOException e) {
            LOG.warn("创建实例目录结构失败：{}（{}）", instance.id(), e.toString());
        }
    }

    private void copyVersionDir(String fromVersion, String toVersion,
                                boolean copyMods, boolean copySaves, boolean copyConfig)
            throws IOException {
        Path from = game.versionDir(fromVersion);
        Path to = game.versionDir(toVersion);
        if (!Files.isDirectory(from)) {
            throw new IOException("源版本目录不存在：" + from);
        }
        Files.createDirectories(to);

        // 版本元数据与本体必须复制，否则新实例无法启动
        for (String name : new String[]{fromVersion + ".json", fromVersion + ".jar"}) {
            Path source = from.resolve(name);
            if (Files.isRegularFile(source)) {
                String targetName = name.replace(fromVersion, toVersion);
                Files.copy(source, to.resolve(targetName),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }

        if (copyMods) {
            copyDirectory(from.resolve("mods"), to.resolve("mods"));
        }
        if (copySaves) {
            copyDirectory(from.resolve("saves"), to.resolve("saves"));
        }
        if (copyConfig) {
            copyDirectory(from.resolve("config"), to.resolve("config"));
        }
    }

    private static void copyDirectory(Path from, Path to) throws IOException {
        if (!Files.isDirectory(from)) {
            return;
        }
        try (var stream = Files.walk(from)) {
            for (Path source : stream.toList()) {
                Path relative = from.relativize(source);
                Path target = to.resolve(relative.toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(source, target,
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void deleteRecursively(Path path) {
        if (!Files.exists(path)) {
            return;
        }
        try (var stream = Files.walk(path)) {
            stream.sorted(Comparator.reverseOrder()).forEach(item -> {
                try {
                    Files.deleteIfExists(item);
                } catch (IOException e) {
                    LOG.warn("删除失败：{}（{}）", item, e.toString());
                }
            });
        } catch (IOException e) {
            LOG.warn("遍历删除失败：{}（{}）", path, e.toString());
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static RuntimeException internal(String what, RuntimeException cause) {
        LOG.error("{}：{}", what, cause.toString());
        return Status.INTERNAL.withDescription(what + "：" + cause.getMessage())
                .asRuntimeException();
    }
}
