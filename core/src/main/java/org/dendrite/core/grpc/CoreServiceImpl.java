package org.dendrite.core.grpc;

import com.google.protobuf.Empty;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.dendrite.core.download.AdoptiumClient;
import org.dendrite.core.download.DownloadProgress;
import org.dendrite.core.download.NetworkPolicy;
import org.dendrite.core.fs.ExternalLauncherDetector;
import org.dendrite.core.fs.DataRoot;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.fs.LauncherConfig;
import org.dendrite.core.java.JavaDiscovery;
import org.dendrite.core.java.JavaRuntimeInfo;
import org.dendrite.core.java.JavaRuntimeInstaller;
import org.dendrite.core.java.JavaSuitability;
import org.dendrite.proto.v1.CancelTaskRequest;
import org.dendrite.proto.v1.CancelTaskResponse;
import org.dendrite.proto.v1.CoreServiceGrpc;
import org.dendrite.proto.v1.DiskInfo;
import org.dendrite.proto.v1.ErrorCode;
import org.dendrite.proto.v1.FileTransferProgress;
import org.dendrite.proto.v1.InstallJavaRuntimeRequest;
import org.dendrite.proto.v1.JavaCandidate;
import org.dendrite.proto.v1.JavaInstallProgress;
import org.dendrite.proto.v1.JavaInstallStage;
import org.dendrite.proto.v1.ListJavaCandidatesRequest;
import org.dendrite.proto.v1.ListJavaCandidatesResponse;
import org.dendrite.proto.v1.RemoveJavaRuntimeRequest;
import org.dendrite.proto.v1.RemoveJavaRuntimeResponse;
import org.dendrite.proto.v1.ExternalLauncher;
import org.dendrite.proto.v1.ExternalLauncherReport;
import org.dendrite.proto.v1.AddGameDirectoryRequest;
import org.dendrite.proto.v1.GameDirectoryEntry;
import org.dendrite.proto.v1.GameDirectoryList;
import org.dendrite.proto.v1.GetJavaEnvRequest;
import org.dendrite.proto.v1.HealthResponse;
import org.dendrite.proto.v1.InstanceDefaults;
import org.dendrite.proto.v1.JavaArch;
import org.dendrite.proto.v1.JavaEnvResponse;
import org.dendrite.proto.v1.JavaRuntime;
import org.dendrite.proto.v1.LauncherSettings;
import org.dendrite.proto.v1.OsFamily;
import org.dendrite.proto.v1.RemoveGameDirectoryRequest;
import org.dendrite.proto.v1.SetActiveGameDirectoryRequest;
import org.dendrite.proto.v1.SystemInfoResponse;
import org.dendrite.proto.v1.UpdateInstanceDefaultsRequest;
import org.dendrite.proto.v1.UpdateLauncherSettingsRequest;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * {@code CoreService} 实现：环境探测、健康检查、系统信息、任务取消。
 *
 * <p>注意所有方法都是**非阻塞**的：真正耗时的扫描放在调用线程之外
 * （这里由 gRPC 的虚拟线程执行器承接，因此直接同步实现也是安全的）。
 */
public final class CoreServiceImpl extends CoreServiceGrpc.CoreServiceImplBase {

    private static final Logger LOG = LoggerFactory.getLogger(CoreServiceImpl.class);

    private final JavaDiscovery javaDiscovery;
    private final DataRoot configDir;
    private final GameDirectory game;
    private final LauncherConfig launcherConfig;
    private final String coreVersion;
    private final long startedAtMillis = System.currentTimeMillis();

    /**
     * Java 一键安装：清单来源（Adoptium 官方 API）+ 落盘目标（配置目录 {@code jre/}）。
     *
     * <p>{@code jre/} 同时是 {@link JavaDiscovery} 的「启动器自带」扫描根，
     * 所以装完只需要让扫描缓存失效，下次 GetJavaEnv 就能看到它。
     */
    private final AdoptiumClient javaCatalog = new AdoptiumClient();
    private final JavaRuntimeInstaller javaInstaller;

    /** 已注册的可取消任务（阶段 2 只有占位，安装/启动任务接入后填充）。 */
    private final ConcurrentHashMap<String, AtomicBoolean> cancelFlags = new ConcurrentHashMap<>();
    private final AtomicReference<Runnable> shutdownHook = new AtomicReference<>(() -> { });

    /** 是否有游戏在跑（由 CoreMain 在 GameService 就绪后注入）。 */
    private volatile java.util.function.BooleanSupplier anyGameRunningCheck = () -> false;

    public CoreServiceImpl(JavaDiscovery javaDiscovery, DataRoot configDir, GameDirectory game,
                           LauncherConfig launcherConfig, String coreVersion) {
        this.javaDiscovery = javaDiscovery;
        this.configDir = configDir;
        this.game = game;
        this.launcherConfig = launcherConfig;
        this.coreVersion = coreVersion;
        this.javaInstaller = new JavaRuntimeInstaller(configDir.resolve("jre"));
    }

    public void onShutdown(Runnable hook) {
        shutdownHook.set(hook);
    }

    @Override
    public void health(Empty request, StreamObserver<HealthResponse> observer) {
        try {
            HealthResponse response = HealthResponse.newBuilder()
                    .setReady(true)
                    .setCoreVersion(coreVersion)
                    .setProtocolVersion("v1")
                    .setPid((int) ProcessHandle.current().pid())
                    .setDataRoot(game.root().toString())
                    .setConfigRoot(configDir.root().toString())
                    .setGameDirectoryIsDefault(launcherConfig.gameDirectory() == null)
                    .setUptimeMs(System.currentTimeMillis() - startedAtMillis)
                    .addCapabilities("crash-engine")
                    .addCapabilities("java-discovery")
                    .addCapabilities("downloader")
                    .addCapabilities("bmclapi")
                    .addCapabilities("content-modrinth")
                    .addCapabilities("content-curseforge")
                    // 配了 Key 才会走官方 API；没配则只有免 Key 镜像可用，
                    // UI 可以据此提示「内容可能略滞后官方」。
                    .addCapabilities(launcherConfig.effectiveCurseforgeApiKey().isEmpty()
                            ? "curseforge-mirror-only"
                            : "curseforge-official")
                    .setDataLockAcquired(true)
                    .build();
            observer.onNext(response);
            observer.onCompleted();
        } catch (RuntimeException e) {
            LOG.error("Health 失败", e);
            observer.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void getJavaEnv(GetJavaEnvRequest request, StreamObserver<JavaEnvResponse> observer) {
        try {
            long startedAt = System.nanoTime();
            JavaDiscovery.ScanOptions options = new JavaDiscovery.ScanOptions(
                    request.getForceRescan(),
                    request.getIncludeRegistryScan(),
                    request.getExtraSearchPathsList(),
                    request.getTimeoutMs() > 0 ? request.getTimeoutMs() : 15000);

            List<JavaRuntimeInfo> runtimes = javaDiscovery.scan(options);

            int requiredMajor = JavaSuitability.requiredMajor(request.getForMinecraftVersion());
            List<String> warnings = new ArrayList<>();

            JavaEnvResponse.Builder builder = JavaEnvResponse.newBuilder();
            int bestIndex = -1;
            int bestScore = -1;

            for (JavaRuntimeInfo info : runtimes) {
                if (request.getMinMajorVersion() > 0 && info.majorVersion() < request.getMinMajorVersion()) {
                    continue;
                }
                JavaRuntime proto = ProtoMapper.toProto(info, requiredMajor);
                builder.addRuntimes(proto);
                if (proto.getSuitabilityScore() > bestScore) {
                    bestScore = proto.getSuitabilityScore();
                    bestIndex = builder.getRuntimesCount() - 1;
                }
            }

            if (builder.getRuntimesCount() == 0) {
                warnings.add("没有检测到任何可用的 Java 运行时。请先安装 Java，或在设置中手动指定 java 路径。");
            } else if (bestScore < 50) {
                warnings.add(String.format(Locale.ROOT,
                        "已找到 %d 个 Java，但没有一个适合 Minecraft %s（需要 Java %d 左右）。",
                        builder.getRuntimesCount(),
                        request.getForMinecraftVersion().isBlank() ? "(未指定版本)" : request.getForMinecraftVersion(),
                        requiredMajor));
            }

            builder.setRecommendedIndex(bestIndex)
                    .setScanDurationMs((System.nanoTime() - startedAt) / 1_000_000L)
                    .setScannedFromCache(!request.getForceRescan())
                    .addAllWarnings(warnings);

            for (String location : standardSearchLocations()) {
                builder.addScannedLocations(location);
            }

            observer.onNext(builder.build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            LOG.error("GetJavaEnv 失败", e);
            observer.onError(Status.INTERNAL
                    .withDescription("Java 环境探测失败：" + e.getMessage())
                    .asRuntimeException());
        }
    }

    private static List<String> standardSearchLocations() {
        List<String> locations = new ArrayList<>();
        locations.add("JAVA_HOME");
        locations.add("PATH");
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            locations.add("注册表 HKLM\\SOFTWARE\\JavaSoft");
            String pf = System.getenv("ProgramFiles");
            if (pf != null) {
                locations.add(pf + "\\Java");
                locations.add(pf + "\\Eclipse Adoptium");
            }
        } else if (os.contains("mac")) {
            locations.add("/Library/Java/JavaVirtualMachines");
        } else {
            locations.add("/usr/lib/jvm");
        }
        return locations;
    }

    @Override
    public void getSystemInfo(Empty request, StreamObserver<SystemInfoResponse> observer) {
        try {
            SystemInfoResponse.Builder builder = SystemInfoResponse.newBuilder()
                    .setOsName(System.getProperty("os.name", ""))
                    .setOsVersion(System.getProperty("os.version", ""))
                    .setOsFamily(detectOsFamily())
                    .setOsArch(detectArch())
                    .setCpuLogicalCores(Runtime.getRuntime().availableProcessors())
                    .setCpuModel(System.getenv().getOrDefault("PROCESSOR_IDENTIFIER", ""))
                    .setLocale(Locale.getDefault().toLanguageTag())
                    .setDataRoot(game.root().toString())
                    .setConfigRoot(configDir.root().toString())
                    .setGameDirectoryIsDefault(launcherConfig.gameDirectory() == null)
                    .setPortableMode(launcherConfig.portable());

            com.sun.management.OperatingSystemMXBean osBean =
                    ManagementFactory.getOperatingSystemMXBean()
                            instanceof com.sun.management.OperatingSystemMXBean bean ? bean : null;
            if (osBean != null) {
                builder.setTotalMemoryBytes(osBean.getTotalMemorySize());
                builder.setFreeMemoryBytes(osBean.getFreeMemorySize());
            }

            for (File root : File.listRoots()) {
                builder.addDisks(DiskInfo.newBuilder()
                        .setMountPoint(root.getAbsolutePath())
                        .setTotalBytes(root.getTotalSpace())
                        .setFreeBytes(root.getFreeSpace())
                        .build());
            }

            observer.onNext(builder.build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            LOG.error("GetSystemInfo 失败", e);
            observer.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    /**
     * 读启动器设置。
     *
     * <p>把「配置文件里存的值」和「实际生效的值」分开给：代理会被系统属性或环境变量
     * 覆盖，界面若只显示配置值，用户会以为自己填的东西生效了，然后在排障时被误导。
     */
    @Override
    public void getLauncherSettings(Empty request, StreamObserver<LauncherSettings> observer) {
        try {
            observer.onNext(describeSettings());
            observer.onCompleted();
        } catch (RuntimeException e) {
            LOG.error("GetLauncherSettings 失败", e);
            observer.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    /**
     * 改启动器设置（出站代理 + 微软登录 client id）。
     *
     * <p>先校验再落盘：校验不过就整笔拒绝，绝不把"必然连不通"的地址或
     * 形态明显不对的 GUID 存下来。代理落盘后立刻
     * {@link NetworkPolicy#configure(String)}，让后续新建的连接生效；
     * 已经建好的 HttpClient 仍持有旧策略，所以界面要如实提示"重启启动器后全部生效"。
     */
    @Override
    public void updateLauncherSettings(UpdateLauncherSettingsRequest request,
                                       StreamObserver<LauncherSettings> observer) {
        String spec = request.getHttpProxy().trim();
        String problem = NetworkPolicy.validate(spec);
        if (problem != null) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(problem).asRuntimeException());
            return;
        }
        String clientId = request.getMicrosoftClientId().trim();
        if (!clientId.isEmpty() && !LauncherConfig.isValidMicrosoftClientId(clientId)) {
            observer.onError(Status.INVALID_ARGUMENT
                    .withDescription("Azure 应用 ID 应当形如 "
                            + "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx（32 位十六进制、四段连字符）")
                    .asRuntimeException());
            return;
        }
        try {
            launcherConfig.setHttpProxy(spec);
            launcherConfig.setMicrosoftClientId(clientId);
            launcherConfig.save(configDir.root());
            NetworkPolicy.configure(launcherConfig.httpProxy());
            LOG.info("启动器设置已更新：代理={}，微软 client id={}",
                    NetworkPolicy.describe(),
                    clientId.isEmpty() ? "（未配置）" : clientId.substring(0, 8) + "…");
            observer.onNext(describeSettings());
            observer.onCompleted();
        } catch (java.io.IOException e) {
            LOG.warn("保存启动器设置失败", e);
            observer.onError(Status.INTERNAL
                    .withDescription("保存设置失败：" + e.getMessage()).asRuntimeException());
        }
    }

    /** 读「新实例默认值」+ 全局默认 Java。 */
    @Override
    public void getInstanceDefaults(Empty request, StreamObserver<InstanceDefaults> observer) {
        observer.onNext(toDefaultsProto(
                launcherConfig.instanceDefaults(), launcherConfig.defaultJavaPath()));
        observer.onCompleted();
    }

    /**
     * 覆盖「新实例默认值」与全局默认 Java。
     *
     * <p>全量提交语义：提交什么就是什么。越界的数值由 {@link LauncherConfig} 收敛后再落盘，
     * 并把**生效后的值**回给界面，免得界面显示 99999 MB、实际存的是 65536。
     *
     * <p>默认 Java 的三种意图见 {@link UpdateInstanceDefaultsRequest}：
     * 非空 {@code java_path} = 设为它；{@code clear_java_path} = 恢复「自动选择」；
     * 两者都为空/假 = **保持现状**（这样旧客户端做全量提交时不会误清用户已选的默认 Java）。
     */
    @Override
    public void updateInstanceDefaults(UpdateInstanceDefaultsRequest request,
                                       StreamObserver<InstanceDefaults> observer) {
        try {
            String isolation = request.getIsolation().trim().toLowerCase(java.util.Locale.ROOT);
            if (!isolation.isEmpty() && !"isolated".equals(isolation) && !"shared".equals(isolation)) {
                observer.onError(Status.INVALID_ARGUMENT
                        .withDescription("隔离策略只能是 isolated 或 shared：" + request.getIsolation())
                        .asRuntimeException());
                return;
            }
            launcherConfig.applyInstanceDefaults(new LauncherConfig.InstanceDefaults(
                    request.getMaxMemoryMb(),
                    !"shared".equalsIgnoreCase(request.getIsolation().trim()),
                    request.getWindowWidth(),
                    request.getWindowHeight(),
                    request.getExtraJvmArgsList(),
                    request.getExtraGameArgsList()));
            applyDefaultJava(request);
            launcherConfig.save(configDir.root());
            LauncherConfig.InstanceDefaults effective = launcherConfig.instanceDefaults();
            LOG.info("新实例默认值已更新：内存 {} MB，隔离 {}，窗口 {}×{}；默认 Java：{}",
                    effective.maxMemoryMb(),
                    effective.isolated() ? "isolated" : "shared",
                    effective.windowWidth(), effective.windowHeight(),
                    launcherConfig.defaultJavaPath().isBlank()
                            ? "自动选择" : launcherConfig.defaultJavaPath());
            observer.onNext(toDefaultsProto(effective, launcherConfig.defaultJavaPath()));
            observer.onCompleted();
        } catch (IllegalArgumentException e) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage())
                    .asRuntimeException());
        } catch (java.io.IOException e) {
            LOG.warn("保存新实例默认值失败", e);
            observer.onError(Status.INTERNAL
                    .withDescription("保存设置失败：" + e.getMessage()).asRuntimeException());
        }
    }

    /**
     * 落实「全局默认 Java」的提交语义。
     *
     * <p>为什么空串不直接等于清除：{@code UpdateInstanceDefaults} 是全量提交，
     * 旧客户端根本不认识 {@code java_path}，传空串时本意是「没改这一项」。
     * 想恢复自动选择必须显式传 {@code clear_java_path=true}。
     */
    private void applyDefaultJava(UpdateInstanceDefaultsRequest request) {
        if (request.getClearJavaPath()) {
            launcherConfig.clearDefaultJavaPath();
            return;
        }
        String javaPath = request.getJavaPath() == null ? "" : request.getJavaPath().trim();
        if (!javaPath.isEmpty()) {
            launcherConfig.setDefaultJavaPath(javaPath);
        }
    }

    // ------------------------------------------------------------------
    //  游戏目录清单（多目录管理）
    // ------------------------------------------------------------------

    @Override
    public void listGameDirectories(Empty request,
                                    StreamObserver<GameDirectoryList> observer) {
        observer.onNext(describeGameDirectories(false));
        observer.onCompleted();
    }

    /**
     * 探测本机其它启动器。
     *
     * <p>只读目录结构（{@code instances/<name>/.minecraft} 与官方 {@code .minecraft}），
     * 不解析它们的配置文件、更不碰它们的账号令牌——那部分格式随版本变，猜错比不做更糟。
     */
    @Override
    public void detectExternalLaunchers(Empty request,
                                        StreamObserver<ExternalLauncherReport> observer) {
        try {
            ExternalLauncherReport.Builder builder = ExternalLauncherReport.newBuilder();
            for (ExternalLauncherDetector.Launcher launcher
                    : ExternalLauncherDetector.detect()) {
                builder.addLaunchers(ExternalLauncher.newBuilder()
                        .setKind(launcher.kind())
                        .setRoot(launcher.root())
                        .setExists(launcher.exists())
                        .addAllGameDirectories(launcher.gameDirectories())
                        .setInstanceCount(launcher.instanceCount())
                        .setNote(launcher.note())
                        .build());
            }
            observer.onNext(builder.build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            LOG.error("DetectExternalLaunchers 失败", e);
            observer.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void addGameDirectory(AddGameDirectoryRequest request,
                                 StreamObserver<GameDirectoryList> observer) {
        try {
            String normalized = LauncherConfig.normalizeGameDirectory(request.getPath());
            if (normalized == null) {
                observer.onError(Status.INVALID_ARGUMENT
                        .withDescription("游戏目录不能为空").asRuntimeException());
                return;
            }
            Path candidate = Path.of(normalized);
            if (!Files.isDirectory(candidate)) {
                observer.onError(Status.INVALID_ARGUMENT
                        .withDescription("目录不存在或不是文件夹：" + normalized).asRuntimeException());
                return;
            }
            launcherConfig.addGameDirectory(normalized);
            launcherConfig.save(configDir.root());
            LOG.info("已登记游戏目录：{}", normalized);
            observer.onNext(describeGameDirectories(false));
            observer.onCompleted();
        } catch (IllegalArgumentException e) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage())
                    .asRuntimeException());
        } catch (java.io.IOException e) {
            observer.onError(Status.INTERNAL
                    .withDescription("保存目录清单失败：" + e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void removeGameDirectory(RemoveGameDirectoryRequest request,
                                    StreamObserver<GameDirectoryList> observer) {
        try {
            // 「当前生效」要看 Core 真正在用的目录，而不是只看配置文件：
            // 生效目录也可能来自 DENDRITE_GAME_DIR 或平台默认，那些在 config 里是空的。
            String activePath = game.root().toAbsolutePath().normalize().toString();
            String target = LauncherConfig.normalizeGameDirectory(request.getPath());
            if (target != null && target.equalsIgnoreCase(activePath)) {
                observer.onError(Status.FAILED_PRECONDITION
                        .withDescription("不能移除当前生效的游戏目录，请先切换到别的目录")
                        .asRuntimeException());
                return;
            }
            boolean removed = launcherConfig.removeGameDirectory(request.getPath());
            if (!removed) {
                observer.onError(Status.NOT_FOUND
                        .withDescription("该目录不在清单里：" + request.getPath()).asRuntimeException());
                return;
            }
            launcherConfig.save(configDir.root());
            LOG.info("已从清单移除游戏目录：{}", request.getPath());
            observer.onNext(describeGameDirectories(false));
            observer.onCompleted();
        } catch (IllegalArgumentException e) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage())
                    .asRuntimeException());
        } catch (java.io.IOException e) {
            observer.onError(Status.INTERNAL
                    .withDescription("保存目录清单失败：" + e.getMessage()).asRuntimeException());
        }
    }

    /**
     * 切换生效的游戏目录。
     *
     * <p>只改配置，**不会**热切 {@link GameDirectory}：那个对象在启动时已经注入给所有服务，
     * 热替换会让"实例用它、安装器用另一个"这类半新半旧的状态出现。所以这里老实返回
     * {@code restart_required=true}，由外壳重启 Core 后生效。
     *
     * <p>有游戏在跑时直接拒绝：重启 Core 会带走游戏监督，切目录必须等玩家自己先退出。
     */
    @Override
    public void setActiveGameDirectory(SetActiveGameDirectoryRequest request,
                                       StreamObserver<GameDirectoryList> observer) {
        String normalized = LauncherConfig.normalizeGameDirectory(request.getPath());
        if (normalized == null) {
            observer.onError(Status.INVALID_ARGUMENT
                    .withDescription("游戏目录不能为空").asRuntimeException());
            return;
        }
        if (anyGameRunning()) {
            observer.onError(Status.FAILED_PRECONDITION
                    .withDescription("有游戏正在运行，切换游戏目录需要重启 Core——请先退出游戏")
                    .asRuntimeException());
            return;
        }
        Path platformDefault = GameDirectory.defaultRoot(configDir.root(), launcherConfig);
        boolean isPlatformDefault = normalized.equalsIgnoreCase(
                platformDefault.toAbsolutePath().normalize().toString());
        if (!isPlatformDefault) {
            // 允许切换到清单里登记过的目录；也允许直接切到一个已存在的目录（顺手登记）
            Path candidate = Path.of(normalized);
            if (!Files.isDirectory(candidate)) {
                observer.onError(Status.INVALID_ARGUMENT
                        .withDescription("目录不存在或不是文件夹：" + normalized).asRuntimeException());
                return;
            }
        }
        try {
            // 先改配置指针，再把「原来在用的目录」登记进清单——
            // 顺序不能反：addGameDirectory 会跳过"等于当前生效目录"的路径，
            // 反过来写就会让旧目录既不在清单里、也不再是生效目录，用户切不回去。
            launcherConfig.setGameDirectory(isPlatformDefault ? null : normalized);
            String currentPath = game.root().toAbsolutePath().normalize().toString();
            if (!currentPath.equalsIgnoreCase(
                    platformDefault.toAbsolutePath().normalize().toString())
                    && !currentPath.equalsIgnoreCase(normalized)) {
                launcherConfig.addGameDirectory(currentPath);
            }
            launcherConfig.save(configDir.root());
            LOG.info("已切换游戏目录为：{}（重启 Core 后生效）", normalized);
            observer.onNext(describeGameDirectories(true));
            observer.onCompleted();
        } catch (java.io.IOException e) {
            observer.onError(Status.INTERNAL
                    .withDescription("保存游戏目录失败：" + e.getMessage()).asRuntimeException());
        }
    }

    /** 由 CoreMain 在 GameService 就绪后注入，避免为了让 CoreService 拿到运行态而打乱构造顺序。 */
    public void onCheckGameRunning(java.util.function.BooleanSupplier check) {
        this.anyGameRunningCheck = check == null ? () -> false : check;
    }

    private boolean anyGameRunning() {
        try {
            return anyGameRunningCheck.getAsBoolean();
        } catch (RuntimeException e) {
            LOG.warn("查询运行态失败，按「有游戏在跑」处理：{}", e.toString());
            return true;
        }
    }

    /**
     * 组装目录清单：登记过的 + 当前生效的 + 平台默认，去重后按「生效优先、其次登记顺序」排。
     *
     * <p>版本数直接数 {@code versions/<id>/<id>.json}，让用户一眼看出哪个目录里真有游戏。
     */
    private GameDirectoryList describeGameDirectories(boolean restartRequired) {
        String activePath = game.root().toAbsolutePath().normalize().toString();
        // 配置改过但 Core 还没重启时，配置里的目标才是「重启后会生效的那个」
        String configured = launcherConfig.gameDirectory();
        Path platformDefault = GameDirectory.defaultRoot(configDir.root(), launcherConfig);
        String platformPath = platformDefault.toAbsolutePath().normalize().toString();

        java.util.LinkedHashMap<String, Path> candidates = new java.util.LinkedHashMap<>();
        candidates.put(activePath, Path.of(activePath));
        if (configured != null && !configured.isBlank()) {
            String normalized = LauncherConfig.normalizeGameDirectory(configured);
            if (normalized != null) {
                candidates.putIfAbsent(normalized, Path.of(normalized));
            }
        }
        candidates.putIfAbsent(platformPath, platformDefault);
        for (String registered : launcherConfig.gameDirectories()) {
            candidates.putIfAbsent(registered, Path.of(registered));
        }

        // 切换后配置目标优先展示为「生效」，这样界面刷新出来就是用户刚选的那个
        String target = restartRequired && configured != null
                ? LauncherConfig.normalizeGameDirectory(configured)
                : activePath;

        GameDirectoryList.Builder builder = GameDirectoryList.newBuilder()
                .setActivePath(target == null ? activePath : target)
                .setRestartRequired(restartRequired);
        for (var entry : candidates.entrySet()) {
            Path dir = entry.getValue();
            builder.addDirectories(GameDirectoryEntry.newBuilder()
                    .setPath(entry.getKey())
                    .setIsActive(entry.getKey().equalsIgnoreCase(target))
                    .setIsPlatformDefault(entry.getKey().equalsIgnoreCase(platformPath))
                    .setExists(Files.isDirectory(dir))
                    .setVersionCount(countInstalledVersions(dir))
                    .build());
        }
        return builder.build();
    }

    /** 数一个目录下的已安装版本数量（只数有版本 JSON 的，半截目录不算）。 */
    private static int countInstalledVersions(Path gameRoot) {
        Path versions = gameRoot.resolve("versions");
        if (!Files.isDirectory(versions)) {
            return 0;
        }
        try (var stream = Files.list(versions)) {
            return (int) stream
                    .filter(Files::isDirectory)
                    .filter(path -> Files.isRegularFile(path.resolve(path.getFileName() + ".json")))
                    .count();
        } catch (java.io.IOException e) {
            LOG.debug("统计游戏目录版本数失败：{}（{}）", gameRoot, e.toString());
            return 0;
        }
    }

    private static InstanceDefaults toDefaultsProto(LauncherConfig.InstanceDefaults defaults,
                                                    String defaultJavaPath) {
        return InstanceDefaults.newBuilder()
                .setMaxMemoryMb(defaults.maxMemoryMb())
                .setIsolation(defaults.isolated() ? "isolated" : "shared")
                .setWindowWidth(defaults.windowWidth())
                .setWindowHeight(defaults.windowHeight())
                .addAllExtraJvmArgs(defaults.extraJvmArgs())
                .addAllExtraGameArgs(defaults.extraGameArgs())
                // 全局默认 Java：空串 = 未设置（启动时自动挑选）
                .setJavaPath(defaultJavaPath == null ? "" : defaultJavaPath)
                .build();
    }

    private LauncherSettings describeSettings() {
        NetworkPolicy.Resolution resolution = NetworkPolicy.resolution();
        String msClientId = launcherConfig.effectiveMicrosoftClientId();
        return LauncherSettings.newBuilder()
                .setConfigRoot(configDir.root().toString())
                .setGameDirectory(game.root().toString())
                .setGameDirectoryIsDefault(launcherConfig.gameDirectory() == null)
                .setHttpProxy(launcherConfig.httpProxy() == null ? "" : launcherConfig.httpProxy())
                .setHttpProxyEffective(resolution.entry() == null ? "" : resolution.entry().label())
                .setHttpProxySource(resolution.source())
                .setHttpProxyExplicitDirect(resolution.explicitDirect())
                .addAllDownloadSources(describeDownloadSources())
                .addAllDownloadSourceDetails(describeDownloadSourceDetails())
                .setCurseforgeOfficial(!launcherConfig.effectiveCurseforgeApiKey().isBlank())
                // 只回显配置值本身；环境变量注入的 id 不回显全文，避免把别人的 id 打印到界面
                .setMicrosoftClientId(launcherConfig.microsoftClientId() == null
                        ? "" : launcherConfig.microsoftClientId())
                .setMicrosoftClientConfigured(!msClientId.isBlank())
                .setMicrosoftClientSource(launcherConfig.microsoftClientIdSource())
                .build();
    }

    /**
     * 把「下载源策略」摊开成可读条目。
     *
     * <p>这些行是**从真实规则表推出来的**（{@link org.dendrite.core.download.MirrorRules} 的 host 映射
     * 加上 CurseForge Key 状态），不是手写的宣传文案；镜像规则改了这里会跟着变。
     * 当前**只读**：镜像顺序由 Core 的候选回退决定，界面还改不了。
     */
    private List<String> describeDownloadSources() {
        List<String> lines = new ArrayList<>();
        int primary = 0;
        int fallbackOnly = 0;
        java.util.LinkedHashSet<String> mirrorHosts = new java.util.LinkedHashSet<>();
        for (org.dendrite.core.download.MirrorRules.Rule rule
                : org.dendrite.core.download.MirrorRules.bmclApi().rules()) {
            if (rule.fallbackOnly()) {
                fallbackOnly++;
            } else {
                primary++;
            }
            mirrorHosts.add(hostOf(rule.target()));
        }
        if (primary == 0 && fallbackOnly == 0) {
            lines.add("游戏资源：官方源直连");
        } else {
            String hosts = String.join("、", mirrorHosts);
            if (primary > 0) {
                lines.add("游戏资源：" + primary + " 条重写规则 · 镜像优先（" + hosts + "），失败回落官方源");
            }
            if (fallbackOnly > 0) {
                lines.add("游戏资源：另有 " + fallbackOnly + " 条仅在官方源不可用时启用");
            }
        }
        lines.add("模组内容：Modrinth 官方直连");
        lines.add(!launcherConfig.effectiveCurseforgeApiKey().isBlank()
                ? "CurseForge：官方接口优先（已配置 Key），失败回退免 Key 镜像"
                : "CurseForge：只走免 Key 镜像，内容可能略滞后官方");
        return lines;
    }

    /**
     * 下载源明细：原始 host → 镜像 映射，逐条返回。
     *
     * <p>界面上默认折叠：摘要只给"几条规则、镜像到哪些域名"，
     * 因为把几十条完整 URL 铺在设置页里会把整页撑爆（第一版就这么干过，排版直接错位）。
     */
    private List<String> describeDownloadSourceDetails() {
        List<String> details = new ArrayList<>();
        for (org.dendrite.core.download.MirrorRules.Rule rule
                : org.dendrite.core.download.MirrorRules.bmclApi().rules()) {
            details.add((rule.fallbackOnly() ? "[回退] " : "[优先] ")
                    + hostOf(rule.source()) + " → " + hostOf(rule.target()));
        }
        return details;
    }

    private static String hostOf(String url) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            return uri.getHost() == null ? url : uri.getHost();
        } catch (IllegalArgumentException e) {
            return url;
        }
    }

    private static OsFamily detectOsFamily() {        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return OsFamily.OS_FAMILY_WINDOWS;
        }
        if (os.contains("mac")) {
            return OsFamily.OS_FAMILY_MACOS;
        }
        return OsFamily.OS_FAMILY_LINUX;
    }

    private static JavaArch detectArch() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (arch.contains("aarch64") || arch.contains("arm64")) {
            return JavaArch.JAVA_ARCH_AARCH64;
        }
        if (arch.contains("64")) {
            return JavaArch.JAVA_ARCH_X86_64;
        }
        return JavaArch.JAVA_ARCH_X86;
    }

    // ------------------------------------------------------------------
    //  Java 一键安装（M4 收尾）
    // ------------------------------------------------------------------

    /**
     * 列出可安装的 Java 运行时。
     *
     * <p>顺手把「本机是否已经装了同一主版本」标出来——用户点下载之前最想知道的就是
     * "我到底缺不缺这个"。判断依据是 GetJavaEnv 同一套探测结果，不另立一份清单。
     */
    @Override
    public void listJavaCandidates(ListJavaCandidatesRequest request,
                                   StreamObserver<ListJavaCandidatesResponse> observer) {
        try {
            AdoptiumClient.Catalog catalog =
                    javaCatalog.latestFor(AdoptiumClient.DEFAULT_MAJORS, request.getForceRefresh());
            List<JavaRuntimeInfo> installed = javaDiscovery.scan(JavaDiscovery.ScanOptions.defaults());
            String managedRoot = javaInstaller.jreRoot().toString();

            ListJavaCandidatesResponse.Builder builder = ListJavaCandidatesResponse.newBuilder()
                    .setFromCache(catalog.fromCache())
                    .setElapsedMs(catalog.elapsedMs())
                    .addAllNotices(catalog.notices());

            for (AdoptiumClient.Release release : catalog.releases()) {
                JavaRuntimeInfo match = pickInstalled(installed, release.majorVersion(), managedRoot);
                JavaCandidate.Builder candidate = JavaCandidate.newBuilder()
                        .setMajorVersion(release.majorVersion())
                        .setReleaseName(release.releaseName())
                        .setVendor("Eclipse Temurin")
                        .setImageType(release.imageType())
                        .setArchiveType(release.archiveType())
                        .setOs(release.os())
                        .setArch(release.arch())
                        .setDownloadUrl(release.downloadUrl())
                        .setSizeBytes(release.sizeBytes())
                        .setChecksumSha256(release.sha256() == null ? "" : release.sha256())
                        .setSuits(AdoptiumClient.suits(release.majorVersion()))
                        .setInstalled(match != null);
                if (match != null) {
                    candidate.setInstalledPath(match.executable().toString())
                            .setInstalledVersion(match.versionString() == null ? "" : match.versionString())
                            .setManaged(match.home() != null
                                    && match.home().toAbsolutePath().normalize().startsWith(
                                    javaInstaller.jreRoot()));
                }
                builder.addCandidates(candidate.build());
            }

            observer.onNext(builder.build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            LOG.error("ListJavaCandidates 失败", e);
            observer.onError(Status.INTERNAL
                    .withDescription("读取 Java 发布清单失败：" + e.getMessage())
                    .asRuntimeException());
        }
    }

    /** 同主版本优先取「启动器自己装的」，其次取评分最高的那个。 */
    private static JavaRuntimeInfo pickInstalled(List<JavaRuntimeInfo> runtimes, int major, String managedRoot) {
        JavaRuntimeInfo fallback = null;
        for (JavaRuntimeInfo info : runtimes) {
            if (info.majorVersion() != major) {
                continue;
            }
            boolean managed = info.home() != null
                    && info.home().toAbsolutePath().normalize().startsWith(Path.of(managedRoot));
            if (managed) {
                return info;
            }
            if (fallback == null) {
                fallback = info;
            }
        }
        return fallback;
    }

    /**
     * 下载并安装一个 Java 运行时（流式）。
     *
     * <p>整件事跑在虚拟线程里：下载 200 MB 的 JDK 不能占着 gRPC 线程；
     * 取消走与其它长任务一致的 {@link #cancelTask} 旗标。
     */
    @Override
    public void installJavaRuntime(InstallJavaRuntimeRequest request,
                                   StreamObserver<JavaInstallProgress> observer) {
        String taskId = request.getTaskId() == null || request.getTaskId().isBlank()
                ? "java-install-" + System.nanoTime()
                : request.getTaskId();
        AtomicBoolean cancelled = registerCancellable(taskId);
        if (observer instanceof io.grpc.stub.ServerCallStreamObserver<JavaInstallProgress> server) {
            server.setOnCancelHandler(() -> {
                cancelled.set(true);
                LOG.info("客户端取消了 Java 安装：task={}", taskId);
            });
        }

        Thread.ofVirtual().name("dendrite-java-install-", 0).start(() -> {
            java.util.concurrent.atomic.AtomicLong sequence = new java.util.concurrent.atomic.AtomicLong();
            try {
                emitJava(observer, sequence, taskId, JavaInstallStage.JAVA_INSTALL_STAGE_RESOLVING,
                        0.01, "正在确认要安装的版本…", null, null);
                AdoptiumClient.Release release = resolveJavaRelease(request);
                String sha256 = request.getChecksumSha256();
                if (sha256 == null || !sha256.matches("(?i)[0-9a-f]{64}")) {
                    sha256 = javaCatalog.resolveSha256(release);
                }
                if (sha256 == null || sha256.isBlank()) {
                    throw new IllegalStateException("拿不到官方 SHA256，已拒绝安装（不允许跳过校验）");
                }

                JavaRuntimeInstaller.Installed installed = javaInstaller.install(
                        release, sha256,
                        step -> emitJava(observer, sequence, taskId, mapStage(step.stage()),
                                step.progress(), step.message(), step.transfer(), null),
                        cancelled::get);

                // 新装的运行时目录就在扫描根下：让缓存失效，UI 立刻能在列表里看到它
                javaDiscovery.invalidateCache();

                emitJava(observer, sequence, taskId, JavaInstallStage.JAVA_INSTALL_STAGE_COMPLETED,
                        1.0, "安装完成：Java " + installed.versionString(), null, installed);
                observer.onCompleted();
            } catch (JavaRuntimeInstaller.CancelledException e) {
                emitJava(observer, sequence, taskId, JavaInstallStage.JAVA_INSTALL_STAGE_CANCELLED,
                        0.0, "安装已取消", null, null);
                observer.onCompleted();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                emitJava(observer, sequence, taskId, JavaInstallStage.JAVA_INSTALL_STAGE_CANCELLED,
                        0.0, "安装被中断", null, null);
                observer.onCompleted();
            } catch (Exception e) {
                LOG.warn("Java 安装失败：{}", e.toString());
                emitJava(observer, sequence, taskId, JavaInstallStage.JAVA_INSTALL_STAGE_FAILED,
                        0.0, "安装失败：" + e.getMessage(), null, null,
                        e.getMessage() == null ? e.toString() : e.getMessage());
                observer.onCompleted();
            } finally {
                cancelFlags.remove(taskId);
            }
        });
    }

    /** 请求里要么给下载地址，要么给主版本；两条路径都要落到一条可信的官方发布上。 */
    private AdoptiumClient.Release resolveJavaRelease(InstallJavaRuntimeRequest request) throws Exception {
        if (!request.getDownloadUrl().isBlank()) {
            return new AdoptiumClient.Release(
                    request.getMajorVersion(),
                    request.getReleaseName().isBlank() ? "jdk-" + request.getMajorVersion() : request.getReleaseName(),
                    request.getReleaseName(),
                    "jdk",
                    AdoptiumClient.archiveTypeOf(request.getDownloadUrl(), request.getDownloadUrl()),
                    javaCatalog.os(),
                    javaCatalog.arch(),
                    request.getDownloadUrl(),
                    request.getSizeBytes(),
                    request.getChecksumSha256(),
                    "",
                    request.getReleaseName());
        }
        int major = request.getMajorVersion() > 0 ? request.getMajorVersion()
                : AdoptiumClient.DEFAULT_MAJORS.get(AdoptiumClient.DEFAULT_MAJORS.size() - 1);
        List<AdoptiumClient.Release> releases = javaCatalog.latest(major, false);
        if (releases.isEmpty()) {
            throw new IllegalStateException("Adoptium 没有返回 Java " + major + " 的安装包");
        }
        return releases.get(0);
    }

    @Override
    public void removeJavaRuntime(RemoveJavaRuntimeRequest request,
                                  StreamObserver<RemoveJavaRuntimeResponse> observer) {
        String raw = request.getPath() == null ? "" : request.getPath().trim();
        if (raw.isEmpty()) {
            observer.onNext(RemoveJavaRuntimeResponse.newBuilder()
                    .setRemoved(false).setReason("没有指定要删除的 Java 路径").build());
            observer.onCompleted();
            return;
        }
        Path target = Path.of(raw).toAbsolutePath().normalize();
        if (Files.isRegularFile(target) && target.getParent() != null
                && target.getParent().getParent() != null) {
            target = target.getParent().getParent();   // 传的是 bin/java.exe 时退回安装根目录
        }
        try {
            boolean removed = javaInstaller.remove(target);
            if (!removed) {
                observer.onNext(RemoveJavaRuntimeResponse.newBuilder()
                        .setRemoved(false)
                        .setReason("只能删除本启动器安装在 jre 目录里的运行时：" + target)
                        .build());
            } else {
                javaDiscovery.invalidateCache();
                LOG.info("已删除启动器管理的 Java 运行时：{}", target);
                observer.onNext(RemoveJavaRuntimeResponse.newBuilder().setRemoved(true).build());
            }
            observer.onCompleted();
        } catch (java.io.IOException e) {
            LOG.warn("删除 Java 运行时失败：{}", e.toString());
            observer.onNext(RemoveJavaRuntimeResponse.newBuilder()
                    .setRemoved(false).setReason("删除失败：" + e.getMessage()).build());
            observer.onCompleted();
        }
    }

    private static JavaInstallStage mapStage(JavaRuntimeInstaller.Stage stage) {
        return switch (stage) {
            case RESOLVING -> JavaInstallStage.JAVA_INSTALL_STAGE_RESOLVING;
            case DOWNLOADING -> JavaInstallStage.JAVA_INSTALL_STAGE_DOWNLOADING;
            case VERIFYING -> JavaInstallStage.JAVA_INSTALL_STAGE_VERIFYING;
            case EXTRACTING -> JavaInstallStage.JAVA_INSTALL_STAGE_EXTRACTING;
            case PROBING -> JavaInstallStage.JAVA_INSTALL_STAGE_PROBING;
            case COMPLETED -> JavaInstallStage.JAVA_INSTALL_STAGE_COMPLETED;
            case FAILED -> JavaInstallStage.JAVA_INSTALL_STAGE_FAILED;
            case CANCELLED -> JavaInstallStage.JAVA_INSTALL_STAGE_CANCELLED;
        };
    }

    private static void emitJava(StreamObserver<JavaInstallProgress> observer,
                                 java.util.concurrent.atomic.AtomicLong sequence,
                                 String taskId,
                                 JavaInstallStage stage,
                                 double progress,
                                 String message,
                                 DownloadProgress transfer,
                                 JavaRuntimeInstaller.Installed installed) {
        emitJava(observer, sequence, taskId, stage, progress, message, transfer, installed, null);
    }

    private static void emitJava(StreamObserver<JavaInstallProgress> observer,
                                 java.util.concurrent.atomic.AtomicLong sequence,
                                 String taskId,
                                 JavaInstallStage stage,
                                 double progress,
                                 String message,
                                 DownloadProgress transfer,
                                 JavaRuntimeInstaller.Installed installed,
                                 String failure) {
        JavaInstallProgress.Builder frame = JavaInstallProgress.newBuilder()
                .setTaskId(taskId)
                .setSequence(sequence.incrementAndGet())
                .setTimestampMs(System.currentTimeMillis())
                .setStage(stage)
                .setProgress(Math.max(0, Math.min(1, progress)))
                .setMessage(message == null ? "" : message);
        if (transfer != null) {
            frame.setTransfer(FileTransferProgress.newBuilder()
                    .setCurrentFile(transfer.id() == null ? "" : transfer.id())
                    .setBytesReceived(transfer.bytesDownloaded())
                    .setBytesTotal(transfer.bytesTotal())
                    .setBytesPerSecond(transfer.bytesPerSecond())
                    .setEtaSeconds(transfer.etaSeconds())
                    .setActiveConnections(transfer.activeConnections())
                    .build());
        }
        if (installed != null) {
            frame.setInstalledHome(installed.home().toString())
                    .setInstalledExecutable(installed.executable().toString())
                    .setInstalledVersion(installed.versionString() == null ? "" : installed.versionString());
        }
        if (failure != null) {
            frame.setError(org.dendrite.proto.v1.ErrorDetail.newBuilder()
                    .setCode(ErrorCode.ERROR_CODE_INTERNAL)
                    .setMessage(failure)
                    .setRetryable(true)
                    .setTaskId(taskId)
                    .build());
        }
        try {
            observer.onNext(frame.build());
        } catch (RuntimeException e) {
            LOG.debug("发送 Java 安装进度失败（客户端可能已断开）：{}", e.toString());
        }
    }

    @Override
    public void cancelTask(CancelTaskRequest request, StreamObserver<CancelTaskResponse> observer) {
        AtomicBoolean flag = cancelFlags.get(request.getTaskId());
        boolean wasRunning = flag != null;
        if (flag != null) {
            flag.set(true);
            cancelFlags.remove(request.getTaskId());
        }
        observer.onNext(CancelTaskResponse.newBuilder()
                .setCancelled(wasRunning)
                .setWasRunning(wasRunning)
                .build());
        observer.onCompleted();
    }

    @Override
    public void shutdown(Empty request, StreamObserver<Empty> observer) {
        LOG.info("收到 Shutdown 请求，准备退出");
        observer.onNext(Empty.getDefaultInstance());
        observer.onCompleted();
        // 异步触发，确保响应能先发出去
        Thread.ofVirtual().name("dendrite-shutdown").start(() -> {
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            shutdownHook.get().run();
        });
    }

    /** 注册一个可被 CancelTask 取消的任务，返回取消标志。 */
    public AtomicBoolean registerCancellable(String taskId) {
        AtomicBoolean flag = new AtomicBoolean(false);
        cancelFlags.put(taskId, flag);
        return flag;
    }
}
