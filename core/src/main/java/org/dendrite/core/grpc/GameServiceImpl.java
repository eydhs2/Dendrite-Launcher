package org.dendrite.core.grpc;

import com.google.protobuf.Empty;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.dendrite.core.CoreMain;
import org.dendrite.core.crash.CrashAnalyzer;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.java.JavaDiscovery;
import org.dendrite.core.java.JavaPathResolver;
import org.dendrite.core.java.JavaRuntimeInfo;
import org.dendrite.core.java.JavaSuitability;
import org.dendrite.core.launch.GameProcess;
import org.dendrite.core.launch.LaunchCommandBuilder;
import org.dendrite.core.launch.LaunchMark;
import org.dendrite.core.launch.LaunchPreflight;
import org.dendrite.proto.v1.AttachConsoleRequest;
import org.dendrite.proto.v1.CrashHint;
import org.dendrite.proto.v1.ErrorCode;
import org.dendrite.proto.v1.ErrorDetail;
import org.dendrite.proto.v1.GameExited;
import org.dendrite.proto.v1.GameServiceGrpc;
import org.dendrite.proto.v1.InstanceRef;
import org.dendrite.proto.v1.LaunchLogResponse;
import org.dendrite.proto.v1.LaunchPhase;
import org.dendrite.proto.v1.LaunchRequest;
import org.dendrite.proto.v1.LaunchState;
import org.dendrite.proto.v1.LogChunk;
import org.dendrite.proto.v1.RunState;
import org.dendrite.proto.v1.RunningGames;
import org.dendrite.proto.v1.StopGameRequest;
import org.dendrite.proto.v1.StopGameResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * {@code GameService} 实现：启动、日志流、控制台重连、停止、运行态查询。
 *
 * <p>几条来自协议的硬约束在这里落地：
 * <ul>
 *   <li><b>单实例单运行</b>：同一 instance 并发启动直接返回
 *       {@code GAME_ALREADY_RUNNING}，不静默排队；</li>
 *   <li><b>客户端取消 ≠ 杀游戏</b>：取消只是关掉日志流，游戏继续跑，
 *       之后可用 {@code AttachConsole} 重连；</li>
 *   <li><b>日志帧可丢、状态帧必达</b>：与安装流相同的背压合并策略；</li>
 *   <li><b>崩溃自动诊断</b>：非 0 退出时把回放日志喂给决策树引擎，
 *       直接把结论塞进 {@code CrashHint}，省掉一次往返。</li>
 * </ul>
 *
 * <p><b>实例解析</b>：{@code LaunchRequest.instance.instance_id} 先按实例库解析
 * （拿到绑定的版本 + 隔离/Java/内存配置）；解析不到时按 P0-B 的「扫描优先」语义
 * 当成**版本目录名**（纯扫描条目）使用，见 {@link #DEFAULT_ISOLATION}。
 */
public final class GameServiceImpl extends GameServiceGrpc.GameServiceImplBase {

    private static final Logger LOG = LoggerFactory.getLogger(GameServiceImpl.class);

    /**
     * {@code instance_id} 在实例库里找不到时的隔离模式（P0-B「扫描优先」语义）。
     *
     * <p>为什么会走到这里：纯扫描条目的 {@code instance_id} 就是版本目录名，
     * 磁盘上有版本但还没有任何叠加层配置。这种版本是「游戏目录里已经存在的东西」，
     * 它的 mods/saves 通常就在 `.minecraft` 根目录——按共享模式启动才能看到用户已有的数据；
     * 若按隔离模式启动，会偷偷换到 `versions/<id>` 空目录，用户会以为存档/模组丢了。
     *
     * <p>要隔离请走「转为独立实例」（创建叠加层，isolation=ISOLATED）。
     */
    private static final GameDirectory.Isolation DEFAULT_ISOLATION =
            GameDirectory.Isolation.SHARED;

    private final GameDirectory game;
    private final JavaDiscovery javaDiscovery;
    private final CrashAnalyzer crashAnalyzer;
    private final Map<String, GameProcess> running = new ConcurrentHashMap<>();

    /** 账号来源；为 null 时退化为离线 Player（便于单元测试单独使用）。 */
    private final AuthServiceImpl authService;

    /** 实例来源；为 null 时退化为「instance_id 即版本 ID」的兼容模式。 */
    private final org.dendrite.core.instance.InstanceStore instanceStore;

    /**
     * 全局默认 Java 的来源；null 表示没有配置（等价于空串）。
     *
     * <p>用 Supplier 而不是直接持有 {@code LauncherConfig}：GameService 只关心
     * 「此刻的默认 Java 是什么」，不需要知道配置是怎么存、怎么改的；也便于单测注入。
     */
    private final java.util.function.Supplier<String> defaultJavaPath;

    public GameServiceImpl(GameDirectory game, JavaDiscovery javaDiscovery,
                           CrashAnalyzer crashAnalyzer, AuthServiceImpl authService,
                           org.dendrite.core.instance.InstanceStore instanceStore) {
        this(game, javaDiscovery, crashAnalyzer, authService, instanceStore, null);
    }

    /**
     * @param defaultJavaPath 全局默认 Java 的来源（通常传 {@code launcherConfig::defaultJavaPath}）；
     *                        null = 没有全局默认（旧调用方与测试路径）
     */
    public GameServiceImpl(GameDirectory game, JavaDiscovery javaDiscovery,
                           CrashAnalyzer crashAnalyzer, AuthServiceImpl authService,
                           org.dendrite.core.instance.InstanceStore instanceStore,
                           java.util.function.Supplier<String> defaultJavaPath) {
        this.game = game;
        this.javaDiscovery = javaDiscovery;
        this.crashAnalyzer = crashAnalyzer;
        this.authService = authService;
        this.instanceStore = instanceStore;
        this.defaultJavaPath = defaultJavaPath;
    }

    /** 某个实例是否正在运行（供 InstanceService 判断能否删除）。 */
    public boolean isRunning(String instanceId) {
        GameProcess process = running.get(instanceId);
        return process != null && process.isAlive();
    }

    /**
     * 是否还有真正活着的游戏。
     *
     * <p>给「切换游戏目录」用：那件事要重启 Core，重启会带走游戏监督，
     * 所以必须等玩家自己退出。已结束但没被清理的条目不算（否则会误挡）。
     */
    public boolean hasRunningGames() {
        for (GameProcess process : running.values()) {
            if (process.isAlive()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void launchGame(LaunchRequest request, StreamObserver<LaunchLogResponse> observer) {
        String instanceId = request.getInstance().getInstanceId();
        String taskId = request.getTaskId().isBlank()
                ? java.util.UUID.randomUUID().toString() : request.getTaskId();

        if (instanceId == null || instanceId.isBlank()) {
            observer.onError(Status.INVALID_ARGUMENT
                    .withDescription("必须指定 instance_id").asRuntimeException());
            return;
        }

        Sink sink = new Sink(observer, taskId);

        // 并发约束：同一实例只允许一个运行中进程
        GameProcess existing = running.get(instanceId);
        if (existing != null && existing.isAlive()) {
            sink.fail(ErrorCode.ERROR_CODE_GAME_ALREADY_RUNNING,
                    "该实例已经在运行（pid " + existing.pid() + "），请先停止或切换到该实例");
            return;
        }

        try {
            // 解析实例：拿到它绑定的版本与自己的 Java/内存/窗口/隔离配置。
            // 找不到实例时退化为兼容模式（把 instance_id 当版本 ID）。
            org.dendrite.core.instance.Instance instance = instanceStore == null ? null
                    : instanceStore.resolve(instanceId).orElse(null);
            String versionId = instance != null ? instance.versionId() : instanceId;
            GameDirectory.Isolation isolation = instance != null
                    ? instance.isolation() : DEFAULT_ISOLATION;

            // 本次启动的唯一标记：同时写进 JVM 参数与环境变量，便于进程反查
            LaunchMark mark = LaunchMark.create(instanceId, versionId);
            LaunchCommandBuilder.Built built =
                    buildLaunch(instanceId, versionId, isolation, instance, request, mark, sink);
            if (built == null) {
                return; // 已发出错误
            }

            // ---- 启动前自检：把"必然崩溃"的情况挡在拉起 JVM 之前 ----
            // 用户报告"点启动直接崩、根本玩不成"的现场就是：安装器静默漏了资源对象，
            // 游戏在资源重载阶段抛 NoSuchFileException。与其让玩家看到"退出码 1"，
            // 不如在这里给出一句能照做的中文原因。
            int effectiveMaxMemory = request.getMaxMemoryMb() > 0 ? request.getMaxMemoryMb()
                    : instance != null ? instance.maxMemoryMb() : 2048;
            LaunchPreflight.Report preflight =
                    LaunchPreflight.check(game, versionId, built, effectiveMaxMemory);
            for (String note : preflight.notes()) {
                sink.log("[启动器] " + note);
            }
            if (!preflight.ok()) {
                LOG.warn("启动前自检未通过：instance={} version={} {}",
                        instanceId, versionId, preflight.logSummary());
                sink.fail(preflightErrorCode(preflight),
                        "启动前自检未通过：" + preflight.userMessage());
                return;
            }

            sink.state(LaunchPhase.LAUNCH_PHASE_PREPARING,
                    "正在启动 Minecraft（主类 " + built.mainClass() + "）", 0);

            // 隔离模式下工作目录是 versions/<id>，共享模式是 .minecraft 根
            Path gameDir = game.instanceDataDir(versionId, isolation);
            Files.createDirectories(gameDir);

            // 未安装 natives 目录时给个中文提示，而不是让游戏报 UnsatisfiedLinkError
            if (!Files.isDirectory(built.nativesDirectory())) {
                sink.log("[启动器] 提示：natives 目录不存在（" + built.nativesDirectory()
                        + "），若启动失败请先安装该版本。");
            }

            Bridge bridge = new Bridge(instanceId, sink, built.rootVersionId(), instance);
            GameProcess process = GameProcess.start(built.command(), gameDir, mark.envVars(), bridge);
            bridge.bindProcess(process);

            running.put(instanceId, process);
            sink.state(LaunchPhase.LAUNCH_PHASE_JVM_LAUNCHING,
                    "游戏进程已启动（pid " + process.pid() + "）", (int) process.pid());
        } catch (IOException e) {
            LOG.error("启动失败：instance={}", instanceId, e);
            sink.fail(ErrorCode.ERROR_CODE_GAME_LAUNCH_FAILED, "启动失败：" + e.getMessage());
        } catch (RuntimeException e) {
            LOG.error("启动异常：instance={}", instanceId, e);
            sink.fail(ErrorCode.ERROR_CODE_GAME_LAUNCH_FAILED,
                    "启动异常：" + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    /** 自检问题代码 → proto 错误码：前端据此显示对应文案。 */
    private static ErrorCode preflightErrorCode(LaunchPreflight.Report report) {
        if (report.issues().isEmpty()) {
            return ErrorCode.ERROR_CODE_GAME_LAUNCH_FAILED;
        }
        return switch (report.issues().get(0).code()) {
            case LaunchPreflight.CODE_JAVA_NOT_FOUND -> ErrorCode.ERROR_CODE_JAVA_NOT_FOUND;
            case LaunchPreflight.CODE_JAVA_UNSUPPORTED -> ErrorCode.ERROR_CODE_JAVA_UNSUPPORTED;
            case LaunchPreflight.CODE_VERSION_NOT_FOUND -> ErrorCode.ERROR_CODE_VERSION_NOT_FOUND;
            default -> ErrorCode.ERROR_CODE_GAME_LAUNCH_FAILED;
        };
    }

    /** 构造启动命令；失败时已通过 sink 报错并返回 null。 */
    private LaunchCommandBuilder.Built buildLaunch(String instanceId, String versionId,
                                                   GameDirectory.Isolation isolation,
                                                   org.dendrite.core.instance.Instance instance,
                                                   LaunchRequest request,
                                                   LaunchMark mark, Sink sink) {
        // Java 路径优先级：请求 > 实例配置 > 全局默认 > 自动挑选
        // （顺序收敛在 JavaPathResolver，这里只负责把来源如实写进日志）
        JavaPathResolver.Resolution java = resolveJavaPath(request, instance, defaultJavaPath);
        String javaPath = java.javaPath();
        if (java.automatic()) {
            // 自动挑选最合适的 Java
            List<JavaRuntimeInfo> runtimes = javaDiscovery.scan(JavaDiscovery.ScanOptions.defaults());
            int required;
            try {
                required = LaunchCommandBuilder.requiredJavaMajor(game.versionsDir(), versionId);
            } catch (IOException e) {
                sink.fail(ErrorCode.ERROR_CODE_VERSION_NOT_FOUND, "无法读取版本 Java 要求：" + e.getMessage());
                return null;
            }

            // 加载器自带的 Java 下限：Fabric/Quilt 的现代版本与 NeoForge 的 class 文件
            // 是按 17/21 编译的（实测报错 "class file version 61.0 … up to 52.0"）。
            // 有些版本 JSON 由别的启动器生成、会把 javaVersion 写成 8，光看 JSON 会选错。
            int loaderFloor = loaderJavaFloor(versionId);
            if (required < loaderFloor) {
                sink.log("[启动器] 版本 JSON 声明 Java " + required + "，但加载器（" + versionId
                        + "）至少需要 Java " + loaderFloor + "，按 " + loaderFloor + " 选择运行时");
                required = loaderFloor;
            }
            // 考古版本走另一套规则：要求**恰好** javaVersion 声明的主版本（远古版本是 8）。
            // 为什么不能"越高越好"：LWJGL 2.9 与 launchwrapper 1.5/1.6 只在 Java 8 上有
            // 可靠组合，Java 17/21 上出现过 native 初始化失败与反射访问被拒。
            java.util.Optional<org.dendrite.core.legacy.LegacyEra> legacyEra =
                    org.dendrite.core.legacy.LegacyCatalog.classify(versionId);
            if (legacyEra.isPresent()) {
                int wanted = legacyEra.get().javaMajor();
                JavaRuntimeInfo exact = null;
                int exactScore = -1;
                for (JavaRuntimeInfo runtime : runtimes) {
                    if (runtime.majorVersion() != wanted) {
                        continue;
                    }
                    int score = JavaSuitability.score(runtime, wanted);
                    if (score > exactScore) {
                        exactScore = score;
                        exact = runtime;
                    }
                }
                if (exact == null) {
                    sink.fail(ErrorCode.ERROR_CODE_JAVA_NOT_FOUND,
                            "该版本属于「" + legacyEra.get().label() + "」阶段，需要 Java " + wanted
                                    + "（旧式 LWJGL 2 与 launchwrapper 只在 Java " + wanted
                                    + " 上可靠运行）。当前未探测到 Java " + wanted
                                    + "，请在「Java 管理」中安装或手动指定 Java " + wanted
                                    + " 的可执行文件。");
                    return null;
                }
                javaPath = exact.executable().toString();
                sink.log("[启动器] 考古版本兼容层：「" + legacyEra.get().label() + "」使用 Java "
                        + exact.majorVersion() + "（" + javaPath + "），不跟随最新运行时");
            } else {
                JavaRuntimeInfo best = null;
                int bestScore = -1;
                for (JavaRuntimeInfo runtime : runtimes) {
                    if (runtime.majorVersion() < required) {
                        continue; // 评分不是准入条件：不允许在仅有旧 Java 时仍选中它。
                    }
                    int score = JavaSuitability.score(runtime, required);
                    if (score > bestScore) {
                        bestScore = score;
                        best = runtime;
                    }
                }
                if (best == null) {
                    sink.fail(ErrorCode.ERROR_CODE_JAVA_NOT_FOUND,
                            "没有找到 Java " + required + " 或更高版本，请先安装并在设置中指定 Java 路径");
                    return null;
                }
                javaPath = best.executable().toString();
                sink.log("[启动器] 自动选择 Java：" + javaPath
                        + "（Java " + best.majorVersion() + "，评分 " + bestScore + "）");
            }
        } else {
            // 明确记下来源：以后排查「为什么用了 Java 8 / 为什么不是实例里那个」时，
            // 只看游戏日志就能判断是实例 pin、全局默认还是请求覆盖起了作用。
            sink.log("[启动器] 使用" + java.source().label() + "的 Java：" + javaPath);
        }

        // ---- 账号 ----
        // 取当前选中账号；没有账号时退化为离线 Player，保证"总能启动"
        org.dendrite.core.auth.Account account = authService == null ? null
                : authService.activeAccount().orElse(null);
        // 微软账号的 access token 只有 24 小时左右，启动前先续期一次：
        // 过期了就静默换新（refresh token 会轮换并落盘），换不出来再退化成离线身份，
        // 但要把原因写进日志，不能悄悄变成 Player 却不说。
        if (account != null && account.isMicrosoft() && authService != null) {
            boolean wasValid = account.tokenValid();
            account = authService.ensureMicrosoftTokenFresh(account);
            if (!account.tokenValid()) {
                sink.log("[启动器] 微软账号令牌续期失败，将用离线身份启动；"
                        + "请在「账户」页重新登录该账号");
            } else if (!wasValid) {
                sink.log("[启动器] 微软账号令牌已自动续期：" + account.username());
            }
        }
        String username = account != null ? account.username() : "Player";
        String uuid = account != null ? account.uuid()
                : org.dendrite.core.auth.Account.offlineUuid(username);
        String accessToken = (account != null && account.tokenValid())
                ? account.accessToken() : "0";
        String userType = account == null ? "legacy"
                : account.kind() == org.dendrite.core.auth.Account.Kind.MICROSOFT ? "msa" : "mojang";

        // 外置认证账号必须注入 authlib-injector，否则游戏会去连 Mojang 官方认证
        java.util.List<String> extraJvmArgs =
                new java.util.ArrayList<>(request.getExtraJvmArgsList());
        if (account != null && account.isExternal() && authService != null) {
            try {
                extraJvmArgs.addAll(authService.authlibJvmArgsFor(account));
                sink.log("[启动器] 已注入 authlib-injector：" + account.serverName());
            } catch (IOException e) {
                sink.fail(ErrorCode.ERROR_CODE_AUTH_FAILED,
                        "外置认证初始化失败：" + e.getMessage());
                return null;
            }
        }

        int maxMemory = request.getMaxMemoryMb() > 0 ? request.getMaxMemoryMb()
                : instance != null ? instance.maxMemoryMb() : 2048;
        int minMemory = request.getMinMemoryMb() > 0 ? request.getMinMemoryMb()
                : instance != null ? instance.minMemoryMb() : 0;
        int windowWidth = request.getWindow().getWidth() > 0 ? request.getWindow().getWidth()
                : instance != null ? instance.windowWidth() : 854;
        int windowHeight = request.getWindow().getHeight() > 0 ? request.getWindow().getHeight()
                : instance != null ? instance.windowHeight() : 480;

        // 实例自带的额外参数排在请求参数之前，便于用户临时覆盖
        java.util.List<String> gameArgs = new java.util.ArrayList<>();
        if (instance != null) {
            extraJvmArgs.addAll(0, instance.extraJvmArgs());
            gameArgs.addAll(instance.extraGameArgs());
        }
        gameArgs.addAll(request.getExtraGameArgsList());

        LaunchCommandBuilder.LaunchSpec spec = new LaunchCommandBuilder.LaunchSpec(
                versionId,
                isolation,
                javaPath,
                maxMemory,
                minMemory,
                extraJvmArgs,
                gameArgs,
                username,
                uuid,
                accessToken,
                userType,
                windowWidth,
                windowHeight,
                request.getServerAddress(),
                mark);

        try {
            return LaunchCommandBuilder.build(game, spec);
        } catch (IOException e) {
            sink.fail(ErrorCode.ERROR_CODE_VERSION_NOT_FOUND,
                    "无法构造启动命令：" + e.getMessage());
            return null;
        }
    }

    /**
     * 启动时的 Java 解析（包内可见：单测直接验证优先级，不必真的拉起游戏进程）。
     *
     * @param request 本次启动请求；null 视为「没有临时覆盖」
     * @param instance 实例；null 视为「没有实例配置」
     * @param defaultJavaPath 全局默认 Java 来源；null 视为未配置
     */
    static JavaPathResolver.Resolution resolveJavaPath(LaunchRequest request,
                                                       org.dendrite.core.instance.Instance instance,
                                                       java.util.function.Supplier<String> defaultJavaPath) {
        String requested = request == null ? "" : request.getJavaPath();
        String instancePath = instance == null ? "" : instance.javaPath();
        String globalDefault = defaultJavaPath == null ? "" : defaultJavaPath.get();
        return JavaPathResolver.resolve(requested, instancePath, globalDefault);
    }

    // ------------------------------------------------------------------

    @Override
    public void getRunState(InstanceRef request, StreamObserver<RunState> observer) {
        String instanceId = request.getInstanceId();
        GameProcess process = running.get(instanceId);

        RunState.Builder builder = RunState.newBuilder().setInstanceId(instanceId);
        if (process != null && process.isAlive()) {
            builder.setRunning(true)
                    .setPid((int) process.pid())
                    .setPhase(process.phase())
                    .setStartedAtMs(process.startedAtMs())
                    .setGameVersion(instanceId);
        } else {
            builder.setRunning(false);
            running.remove(instanceId);
        }
        observer.onNext(builder.build());
        observer.onCompleted();
    }

    @Override
    public void listRunningGames(Empty request, StreamObserver<RunningGames> observer) {
        RunningGames.Builder builder = RunningGames.newBuilder();
        List<String> stale = new ArrayList<>();
        for (Map.Entry<String, GameProcess> entry : running.entrySet()) {
            GameProcess process = entry.getValue();
            if (!process.isAlive()) {
                stale.add(entry.getKey());
                continue;
            }
            builder.addGames(RunState.newBuilder()
                    .setInstanceId(entry.getKey())
                    .setRunning(true)
                    .setPid((int) process.pid())
                    .setPhase(process.phase())
                    .setStartedAtMs(process.startedAtMs())
                    .setGameVersion(entry.getKey())
                    .build());
        }
        stale.forEach(running::remove);
        observer.onNext(builder.build());
        observer.onCompleted();
    }

    @Override
    public void stopGame(StopGameRequest request, StreamObserver<StopGameResponse> observer) {
        GameProcess process = running.get(request.getInstanceId());
        if (process == null) {
            observer.onError(Status.NOT_FOUND
                    .withDescription("该实例没有正在运行的游戏").asRuntimeException());
            return;
        }
        int exitCode = process.stop(request.getForce(),
                request.getGraceSeconds() > 0 ? request.getGraceSeconds() : 10);
        running.remove(request.getInstanceId());
        observer.onNext(StopGameResponse.newBuilder()
                .setStopped(true)
                .setExitCode(exitCode)
                .build());
        observer.onCompleted();
    }

    @Override
    public void attachConsole(AttachConsoleRequest request,
                              StreamObserver<LaunchLogResponse> observer) {
        GameProcess process = running.get(request.getInstanceId());
        if (process == null) {
            observer.onError(Status.NOT_FOUND
                    .withDescription("该实例没有正在运行的游戏，无法重连控制台")
                    .asRuntimeException());
            return;
        }

        Sink sink = new Sink(observer, "attach-" + request.getInstanceId());
        int limit = request.getMaxBacklogLines() > 0 ? request.getMaxBacklogLines() : 200;
        List<GameProcess.LogLine> history = process.backlog(limit);
        sink.logRaw("[启动器] 已重连控制台，回放最近 " + history.size() + " 行历史日志");

        for (GameProcess.LogLine line : history) {
            sink.logFrom(line);
        }
        if (request.getIncludeState()) {
            sink.state(process.phase(), "当前阶段", (int) process.pid());
        }
        // 回放完即结束：实时日志由下一次 LaunchGame 或后续订阅承接
        sink.complete();
    }

    // ------------------------------------------------------------------
    //  内部：把 GameProcess 回调桥接到 gRPC 流
    // ------------------------------------------------------------------

    private final class Bridge implements GameProcess.Listener {

        private final String instanceId;
        private final Sink sink;
        private final String versionId;
        private final org.dendrite.core.instance.Instance instance;

        /**
         * 走到过的最远阶段。
         *
         * <p>用来区分「游戏崩溃」与「启动失败」：只有游戏侧代码真的开始跑过
         * （MIXIN_LOADING 及之后）才叫崩溃；只到 preparing / jvmLaunching 就退出的，
         * 是环境问题（Java 版本、参数、库缺失），不该弹崩溃排查面板。
         */
        private volatile LaunchPhase furthestPhase = LaunchPhase.LAUNCH_PHASE_PREPARING;

        /** 运行中的进程引用，用来判断这次退出是不是被 StopGame 打断的。 */
        private volatile GameProcess process;

        private Bridge(String instanceId, Sink sink, String versionId,
                       org.dendrite.core.instance.Instance instance) {
            this.instanceId = instanceId;
            this.sink = sink;
            this.versionId = versionId;
            this.instance = instance;
        }

        private void bindProcess(GameProcess started) {
            this.process = started;
        }

        @Override
        public void onLog(org.dendrite.proto.v1.LogSource source,
                          org.dendrite.proto.v1.LogLevel level,
                          String text, long droppedLines) {
            sink.logWithDrop(source, level, text, droppedLines);
        }

        @Override
        public void onPhase(LaunchPhase phase, String message) {
            // EXITING / UNSPECIFIED 不是"进度"，不能把最远阶段回退
            if (phase != null
                    && phase != LaunchPhase.LAUNCH_PHASE_EXITING
                    && phase != LaunchPhase.LAUNCH_PHASE_UNSPECIFIED
                    && phase.getNumber() > furthestPhase.getNumber()) {
                furthestPhase = phase;
            }
            sink.state(phase, message == null ? "" : message, 0);
        }

        @Override
        public void onExit(int exitCode, long durationMs) {
            running.remove(instanceId);

            // 结算游玩时长（实例可能已被删除，失败不影响流程）
            if (instance != null && instanceStore != null) {
                try {
                    instanceStore.byId(instance.id()).ifPresent(current ->
                            instanceStore.put(current.addPlayTime(durationMs)));
                } catch (RuntimeException e) {
                    LOG.debug("记录游玩时长失败：{}", e.toString());
                }
            }

            LaunchPhase furthest = furthestPhase;
            boolean reachedGameplay =
                    furthest.getNumber() >= LaunchPhase.LAUNCH_PHASE_MIXIN_LOADING.getNumber();
            // 用户主动点「停止游戏」时退出码通常非 0（SIGTERM），那既不是崩溃也不是启动失败
            GameProcess current = process;
            boolean stoppedByUser = current != null && current.isStopRequested();
            // 崩溃 = 游戏侧跑起来过 + 非 0 退出 + 不是被我们自己停掉的
            boolean crashed = exitCode != 0 && reachedGameplay && !stoppedByUser;
            boolean launchFailed = exitCode != 0 && !reachedGameplay && !stoppedByUser;

            String logPath = writeTailLog(instanceId, durationMs);
            String crashReportPath = crashed ? findCrashReport() : "";

            CrashHint hint = null;
            if (crashed) {
                try {
                    // 用 sink 缓存的近期日志做诊断：进程已退出，从日志流里回捞最可靠
                    String logText = sink.recentLogText();
                    CrashAnalyzer.Analysis analysis = crashAnalyzer.analyze(
                            new CrashAnalyzer.CrashInput(logText, exitCode, versionId, "", "",
                                    List.of(), CrashAnalyzer.DEFAULT_MAX_LOG_BYTES));
                    hint = CrashHint.newBuilder()
                            .setCrashReportPath(crashReportPath)
                            .setAnalysisAvailable(true)
                            .setAnalysisIncluded(true)
                            .setAnalysis(ProtoMapper.toAnalysisProto(analysis))
                            .build();
                    LOG.info("游戏崩溃，已自动诊断：primary={}", analysis.primaryRuleId());
                } catch (RuntimeException e) {
                    LOG.warn("崩溃自动诊断失败：{}", e.toString());
                }
            } else if (launchFailed) {
                LOG.info("启动失败（未进入游戏侧代码，按环境问题处理，不做崩溃归因）：phase={} exit={}",
                        furthest, exitCode);
            }

            sink.exited(GameExited.newBuilder()
                    .setExitCode(exitCode)
                    .setDurationMs(durationMs)
                    .setCrashed(crashed)
                    .setReachedGameplay(reachedGameplay)
                    .setLaunchFailed(launchFailed)
                    .setFailurePhase(phaseName(furthest))
                    .setCrashReportPath(crashReportPath)
                    .setLastLogPath(logPath)
                    .build(), hint);
        }

        /** 阶段名（给前端展示"卡在哪一步用"）。 */
        private static String phaseName(LaunchPhase phase) {
            return switch (phase) {
                case LAUNCH_PHASE_PREPARING -> "preparing";
                case LAUNCH_PHASE_JVM_LAUNCHING -> "jvmLaunching";
                case LAUNCH_PHASE_MIXIN_LOADING -> "mixinLoading";
                case LAUNCH_PHASE_MODS_LOADING -> "modsLoading";
                case LAUNCH_PHASE_GAME_WINDOW_OPENED -> "gameWindowOpened";
                case LAUNCH_PHASE_IN_GAME -> "inGame";
                case LAUNCH_PHASE_EXITING -> "exiting";
                default -> "unknown";
            };
        }

        /**
         * 把本次启动的尾部日志落盘，供「打开日志文件」用。
         *
         * <p>为什么写副本而不是指游戏自己的 logs/latest.log：那个文件会被下一次启动覆盖，
         * 而且是游戏自己写的（崩在 JVM 层时它可能根本没有内容）。
         */
        private String writeTailLog(String instanceId, long durationMs) {
            try {
                String text = sink.recentLogText();
                if (text == null || text.isBlank()) {
                    return "";
                }
                java.nio.file.Path dir = game.root().resolve("logs").resolve("dendrite");
                java.nio.file.Files.createDirectories(dir);
                String stamp = java.time.LocalDateTime.now()
                        .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
                java.nio.file.Path file = dir.resolve(safe(instanceId) + "-" + stamp + ".log");
                java.nio.file.Files.writeString(file,
                        "# Dendrite Launcher 启动日志 · instance=" + instanceId
                                + " · durationMs=" + durationMs + "\n" + text,
                        java.nio.charset.StandardCharsets.UTF_8);
                return file.toString();
            } catch (IOException | RuntimeException e) {
                LOG.debug("写入启动日志副本失败（忽略）：{}", e.toString());
                return "";
            }
        }

        /** 最近的 crash-report 文件（没有就返回空串，不编造路径）。 */
        private String findCrashReport() {
            try {
                java.nio.file.Path dir = game.root().resolve("crash-reports");
                if (!java.nio.file.Files.isDirectory(dir)) {
                    return "";
                }
                try (var stream = java.nio.file.Files.list(dir)) {
                    return stream.filter(java.nio.file.Files::isRegularFile)
                            .max(java.util.Comparator.comparingLong(path -> {
                                try {
                                    return java.nio.file.Files.getLastModifiedTime(path).toMillis();
                                } catch (IOException e) {
                                    return 0L;
                                }
                            }))
                            .map(java.nio.file.Path::toString)
                            .orElse("");
                }
            } catch (IOException | RuntimeException e) {
                LOG.debug("查找崩溃报告失败（忽略）：{}", e.toString());
                return "";
            }
        }

        private static String safe(String value) {
            String cleaned = value == null ? "" : value.replaceAll("[\\\\/:*?\"<>|]", "-");
            return cleaned.isBlank() ? "instance" : cleaned;
        }
    }

    /**
     * 启动流适配器：补信封字段、背压合并、缓存近期日志用于崩溃诊断。
     */
    private static final class Sink {

        private static final int RECENT_LOG_LINES = 2000;

        private final StreamObserver<LaunchLogResponse> observer;
        private final String taskId;
        private final AtomicLong sequence = new AtomicLong();
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final AtomicBoolean terminated = new AtomicBoolean();
        private final Object lock = new Object();
        private final java.util.Deque<String> recentLog = new java.util.ArrayDeque<>();
        private LaunchLogResponse pending;

        private Sink(StreamObserver<LaunchLogResponse> observer, String taskId) {
            this.observer = observer;
            this.taskId = taskId;
            if (observer instanceof ServerCallStreamObserver<LaunchLogResponse> server) {
                server.setOnCancelHandler(() -> cancelled.set(true));
            }
        }

        boolean isCancelled() {
            return cancelled.get();
        }

        void log(String text) {
            logWithDrop(org.dendrite.proto.v1.LogSource.LOG_SOURCE_LAUNCHER,
                    org.dendrite.proto.v1.LogLevel.LOG_LEVEL_INFO, text, 0);
        }

        void logRaw(String text) {
            log(text);
        }

        void logFrom(GameProcess.LogLine line) {
            logWithDrop(line.source(), line.level(), line.text(), 0);
        }

        void logWithDrop(org.dendrite.proto.v1.LogSource source,
                         org.dendrite.proto.v1.LogLevel level,
                         String text, long dropped) {
            synchronized (recentLog) {
                if (recentLog.size() >= RECENT_LOG_LINES) {
                    recentLog.pollFirst();
                }
                recentLog.addLast(text);
            }
            emit(LaunchLogResponse.newBuilder()
                    .setLog(LogChunk.newBuilder()
                            .setSource(source)
                            .setLevel(level)
                            .setText(text == null ? "" : text)
                            .setDroppedLines(dropped)
                            .build())
                    .build(), true);
        }

        void state(LaunchPhase phase, String message, int pid) {
            emit(LaunchLogResponse.newBuilder()
                    .setState(LaunchState.newBuilder()
                            .setPhase(phase)
                            .setMessage(message == null ? "" : message)
                            .setPid(pid)
                            .build())
                    .build(), false);
        }

        void exited(GameExited exited, CrashHint hint) {
            // 注意：exited 与 crash_hint 是**同一个 oneof** 的两个分支。
            // 如果写在同一帧里后写的会覆盖前者（曾导致客户端永远收不到退出事件），
            // 因此这里必须分成两帧发送。
            emit(LaunchLogResponse.newBuilder().setExited(exited).build(), false);
            if (hint != null) {
                emit(LaunchLogResponse.newBuilder().setCrashHint(hint).build(), false);
            }
            complete();
        }

        void fail(ErrorCode code, String message) {
            if (!terminated.compareAndSet(false, true)) {
                return;
            }
            LaunchLogResponse frame = enrich(LaunchLogResponse.newBuilder()
                    .setError(ErrorDetail.newBuilder()
                            .setCode(code)
                            .setMessage(message)
                            .setRetryable(code == ErrorCode.ERROR_CODE_GAME_LAUNCH_FAILED)
                            .setTaskId(taskId)
                            .build())
                    .build());
            synchronized (lock) {
                pending = null;
                safeOnNext(frame);
            }
            safeOnCompleted();
        }

        void complete() {
            if (terminated.compareAndSet(false, true)) {
                synchronized (lock) {
                    flushPendingLocked();
                }
                safeOnCompleted();
            }
        }

        String recentLogText() {
            synchronized (recentLog) {
                return String.join("\n", recentLog);
            }
        }

        private void emit(LaunchLogResponse frame, boolean droppable) {
            if (cancelled.get() || terminated.get()) {
                return;
            }
            LaunchLogResponse enriched = enrich(frame);
            synchronized (lock) {
                if (droppable && !isReady()) {
                    pending = enriched;   // 只留最新一帧，内存有界
                    return;
                }
                flushPendingLocked();
                safeOnNext(enriched);
            }
        }

        private LaunchLogResponse enrich(LaunchLogResponse frame) {
            return frame.toBuilder()
                    .setTaskId(taskId)
                    .setSequence(sequence.incrementAndGet())
                    .setTimestampMs(System.currentTimeMillis())
                    .build();
        }

        private boolean isReady() {
            if (observer instanceof ServerCallStreamObserver<LaunchLogResponse> server) {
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

        private void safeOnNext(LaunchLogResponse frame) {
            try {
                observer.onNext(frame);
            } catch (RuntimeException e) {
                cancelled.set(true);
            }
        }

        private void safeOnCompleted() {
            try {
                observer.onCompleted();
            } catch (RuntimeException e) {
                LOG.debug("关闭启动流失败：{}", e.toString());
            }
        }
    }

    /**
     * 加载器隐含的 Java 下限：只抬高、不降低。
     *
     * <p>版本 JSON 里的 javaVersion 由生成它的启动器写入，可能是错的（实测见过 Fabric 1.20.1
     * 的 JSON 声明 8，而 loader 的 class 文件是 61.0 = Java 17，启动直接
     * UnsupportedClassVersionError）。
     */
    private static int loaderJavaFloor(String versionId) {
        if (versionId == null || versionId.isBlank()) {
            return 0;
        }
        String lower = versionId.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("neoforge")) {
            return 21;
        }
        if (lower.contains("fabric") || lower.contains("quilt")) {
            return 17;
        }
        return 0;
    }

}
