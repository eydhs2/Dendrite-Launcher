package org.dendrite.core.launch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.dendrite.proto.v1.LaunchPhase;
import org.dendrite.proto.v1.LogLevel;
import org.dendrite.proto.v1.LogSource;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 游戏进程与其日志泵。
 *
 * <p><b>这是 PROJECT_REQUIREMENTS.md 风险 R4 的落地点，整个类都是围绕它设计的：</b>
 * 日志队列是有界的，满了就**丢弃最旧的行**并计数，读线程永远不会因为下游消费慢而阻塞。
 * 如果反过来让读线程等待消费者，游戏进程的 stdout 管道会被写满，游戏当场卡死——
 * 这是启动器里最隐蔽也最致命的一类 bug。
 *
 * <p>被丢弃的行数会累计到 {@link #droppedLines()}，并在下一帧日志里回填给 UI，
 * 让用户知道"这里省略了 N 行"，而不是静默丢数据。
 */
public final class GameProcess {

    private static final Logger LOG = LoggerFactory.getLogger(GameProcess.class);

    /** 日志队列容量：足够吸收突发，同时把内存钉死。 */
    private static final int QUEUE_CAPACITY = 4096;
    /** 供"重连控制台"回放的历史行数。 */
    private static final int BACKLOG_CAPACITY = 500;
    /** 两个读取线程共享收尾预算，避免管道迟迟不 EOF 时无限等待。 */
    private static final long PUMP_JOIN_BUDGET_NANOS = TimeUnit.SECONDS.toNanos(3);
    /** 消费者只获得有限的排空时间，不能拖住退出通知。 */
    private static final long DISPATCH_JOIN_BUDGET_NANOS = TimeUnit.SECONDS.toNanos(5);

    /** 日志与状态回调。实现必须**非阻塞**。 */
    public interface Listener {
        void onLog(LogSource source, LogLevel level, String text, long droppedLines);

        void onPhase(LaunchPhase phase, String message);

        void onExit(int exitCode, long durationMs);
    }

    /** 一条日志。 */
    public record LogLine(LogSource source, LogLevel level, String text) {
    }

    private final Process process;
    private final Listener listener;
    private final long startedAtMs = System.currentTimeMillis();

    private final BlockingQueue<LogLine> queue = new ArrayBlockingQueue<>(QUEUE_CAPACITY);
    private final AtomicLong droppedLines = new AtomicLong();
    private final AtomicBoolean finished = new AtomicBoolean();

    private final Deque<LogLine> backlog = new ArrayDeque<>();
    private final Object backlogLock = new Object();

    private Thread stdoutPump;
    private Thread stderrPump;
    private Thread dispatcher;
    private Thread waiter;
    private volatile LaunchPhase phase = LaunchPhase.LAUNCH_PHASE_JVM_LAUNCHING;

    private GameProcess(Process process, Listener listener) {
        this.process = process;
        this.listener = listener;
    }

    /**
     * 启动进程并开始泵日志。
     *
     * @param command    完整命令行
     * @param workDir    工作目录（通常是实例的 .minecraft）
     * @param listener   回调
     */
    public static GameProcess start(List<String> command, Path workDir, Listener listener)
            throws IOException {
        return start(command, workDir, java.util.Map.of(), listener);
    }

    /**
     * 启动进程并开始泵日志，同时注入额外环境变量（启动标记）。
     *
     * @param command   完整命令行
     * @param workDir   工作目录（隔离模式下是 versions/&lt;id&gt;）
     * @param extraEnv  额外环境变量；启动标记写在这里，
     *                  即使 JVM 参数被包装脚本改写仍能通过继承拿到
     * @param listener  回调
     */
    public static GameProcess start(List<String> command, Path workDir,
                                    java.util.Map<String, String> extraEnv, Listener listener)
            throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(workDir.toFile());
        if (extraEnv != null && !extraEnv.isEmpty()) {
            builder.environment().putAll(extraEnv);
        }
        // stdout 与 stderr 分开，UI 才能区分着色
        builder.redirectErrorStream(false);

        Process process = builder.start();
        GameProcess game = new GameProcess(process, listener);

        game.stdoutPump = startPump(process.getInputStream(), LogSource.LOG_SOURCE_STDOUT,
                "dendrite-game-stdout", game);
        game.stderrPump = startPump(process.getErrorStream(), LogSource.LOG_SOURCE_STDERR,
                "dendrite-game-stderr", game);
        game.dispatcher = Thread.ofVirtual().name("dendrite-game-dispatch").start(game::dispatchLoop);
        game.waiter = Thread.ofVirtual().name("dendrite-game-waiter").start(game::waitLoop);

        LOG.info("游戏进程已启动：pid={}", process.pid());
        return game;
    }

    private static Thread startPump(InputStream stream, LogSource source, String name, GameProcess game) {
        return Thread.ofVirtual().name(name).start(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    game.enqueue(new LogLine(source, classify(line), line));
                }
            } catch (IOException e) {
                LOG.debug("日志流读取结束：{}", e.toString());
            }
        });
    }

    /**
     * 入队。**永不阻塞**：队列满时丢弃最旧的一条。
     */
    private void enqueue(LogLine line) {
        synchronized (backlogLock) {
            if (backlog.size() >= BACKLOG_CAPACITY) {
                backlog.pollFirst();
            }
            backlog.addLast(line);
        }
        if (!queue.offer(line)) {
            // 满了：牺牲最旧的行，保证读线程立刻返回
            if (queue.poll() != null) {
                droppedLines.incrementAndGet();
            }
            if (!queue.offer(line)) {
                droppedLines.incrementAndGet();
            }
        }
    }

    /** 单线程分发：顺序、带丢帧计数、并做阶段识别。 */
    private void dispatchLoop() {
        while (true) {
            LogLine line;
            try {
                line = queue.poll(200, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (line == null) {
                if (finished.get() && queue.isEmpty()) {
                    return;
                }
                continue;
            }
            long dropped = droppedLines.getAndSet(0);
            try {
                listener.onLog(line.source(), line.level(), line.text(), dropped);
            } catch (RuntimeException e) {
                LOG.debug("日志回调异常（已忽略）：{}", e.toString());
            }
            detectPhase(line.text());
        }
    }

    /** 从日志行推断启动阶段，让 UI 能显示"正在加载模组…"而不是干等。 */
    private void detectPhase(String text) {
        PhaseHint hint = classifyPhase(text);
        // 阶段只前进不后退：远古版本的 IN_GAME 标记之后再出现 "Loading …" 之类
        // （例如切换语言重载资源）不能把界面打回"加载中"。
        // 枚举值本身就是时间顺序（1 PREPARING → 6 IN_GAME），因此直接比较编号。
        if (hint != null && hint.phase() != phase && hint.phase().getNumber() > phase.getNumber()) {
            phase = hint.phase();
            try {
                listener.onPhase(hint.phase(), hint.message());
            } catch (RuntimeException e) {
                LOG.debug("阶段回调异常（已忽略）：{}", e.toString());
            }
        }
    }

    /**
     * 单行日志 → 阶段（纯函数，便于离线回归）。
     *
     * <p>考古版本（2009～2011）走 launchwrapper + AlphaVanillaTweakInjector，输出与现代表现不同，
     * 下面每条匹配都来自真实运行日志（Classic 0.30 + 官方 launchwrapper 1.6）：
     * <pre>
     * 信息: Using tweak class name net.minecraft.launchwrapper.AlphaVanillaTweaker
     * 信息: Launching wrapped minecraft
     * AlphaVanillaTweakInjector.class.getClassLoader() = sun.misc.Launcher$AppClassLoader@14899482
     * Found likely Minecraft candidate: private com.mojang.minecraft.l com.mojang.minecraft.MinecraftApplet.minecraft
     * Loading current icons for window from: &lt;assets&gt;/virtual/pre-1.6/icons/icon_16x16.png …
     * </pre>
     */
    static PhaseHint classifyPhase(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        if (text.contains("Loading current icons for window")) {
            // 这一行由窗口初始化路径打印，出现它就意味着 GL 上下文与窗口已经建好；
            // 而这些版本**没有主菜单**，窗口起来就已经在世界里，因此直接记为 IN_GAME。
            return new PhaseHint(LaunchPhase.LAUNCH_PHASE_IN_GAME,
                    "远古版本窗口已创建（该版本没有主菜单，直接进入世界）");
        }
        if (text.contains("Launching wrapped minecraft") || text.contains("Using tweak class name")) {
            return new PhaseHint(LaunchPhase.LAUNCH_PHASE_MIXIN_LOADING,
                    "正在通过 launchwrapper 注入远古版本…");
        }
        if (text.contains("Found likely Minecraft candidate")) {
            return new PhaseHint(LaunchPhase.LAUNCH_PHASE_MODS_LOADING,
                    "正在定位远古版本主类…");
        }
        if (text.contains("Loading Minecraft") || text.contains("Preparing launch")) {
            return new PhaseHint(LaunchPhase.LAUNCH_PHASE_MIXIN_LOADING, "正在加载游戏核心…");
        }
        if (text.contains("Loading ") && text.contains(" mods")) {
            return new PhaseHint(LaunchPhase.LAUNCH_PHASE_MODS_LOADING, "正在加载模组…");
        }
        if (text.contains("LWJGL Version") || text.contains("Backend library:")) {
            return new PhaseHint(LaunchPhase.LAUNCH_PHASE_GAME_WINDOW_OPENED, "正在创建游戏窗口…");
        }
        if (text.contains("Sound engine started") || text.contains("Created:")
                || text.contains("Starting integrated minecraft server")) {
            return new PhaseHint(LaunchPhase.LAUNCH_PHASE_IN_GAME, "游戏已进入主界面");
        }
        return null;
    }

    /** 阶段推断结果。 */
    record PhaseHint(LaunchPhase phase, String message) {
    }

    private void waitLoop() {
        try {
            int exitCode = process.waitFor();
            // 子进程退出不代表管道已经读到 EOF；先等两个读取线程结束，再允许分发退出。
            // 只由等待线程 join，读线程仍只做非阻塞入队，不等待消费者；也不会 join 自身。
            long pumpDeadline = System.nanoTime() + PUMP_JOIN_BUDGET_NANOS;
            boolean stdoutDone = joinUntil(stdoutPump, pumpDeadline);
            boolean stderrDone = joinUntil(stderrPump, pumpDeadline);
            if (!stdoutDone || !stderrDone) {
                LOG.warn("游戏退出后日志读取超过 {}ms 预算，尾部日志可能不完整：pid={} stdout结束={} stderr结束={}",
                        TimeUnit.NANOSECONDS.toMillis(PUMP_JOIN_BUDGET_NANOS),
                        process.pid(), stdoutDone, stderrDone);
            }
            finished.set(true);
            if (!joinUntil(dispatcher, System.nanoTime() + DISPATCH_JOIN_BUDGET_NANOS)) {
                LOG.warn("游戏退出后日志分发超过 {}ms 预算，未完成回调或尾部日志可能丢失：pid={} 剩余队列={} 行",
                        TimeUnit.NANOSECONDS.toMillis(DISPATCH_JOIN_BUDGET_NANOS),
                        process.pid(), queue.size());
                // 超时后请求停止分发，但不再等待可能卡住的消费者，保证退出通知有界。
                dispatcher.interrupt();
            }
            long durationMs = System.currentTimeMillis() - startedAtMs;
            LOG.info("游戏进程退出：pid={} exitCode={} 耗时={}ms 丢弃日志={} 行",
                    process.pid(), exitCode, durationMs, droppedLines.get());
            try {
                listener.onExit(exitCode, durationMs);
            } catch (RuntimeException e) {
                LOG.debug("退出回调异常（已忽略）：{}", e.toString());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 使用单调时钟和剩余预算，绝不把零超时传给 join（零表示无限等待）。 */
    private static boolean joinUntil(Thread thread, long deadlineNanos) throws InterruptedException {
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos > 0) {
            thread.join(remainingNanos / 1_000_000L, (int) (remainingNanos % 1_000_000L));
        }
        return !thread.isAlive();
    }

    /** 只读收尾状态，供离线回归确认退出线程没有无限等待消费者。 */
    boolean isExitHandlingComplete() {
        return !waiter.isAlive();
    }

    private static LogLevel classify(String line) {
        String upper = line.toUpperCase(java.util.Locale.ROOT);
        if (upper.contains("/ERROR") || upper.contains("[ERROR]") || line.startsWith("ERROR")
                || upper.contains("EXCEPTION IN THREAD")) {
            return LogLevel.LOG_LEVEL_ERROR;
        }
        if (upper.contains("/WARN") || upper.contains("[WARN]")) {
            return LogLevel.LOG_LEVEL_WARN;
        }
        if (upper.contains("/DEBUG") || upper.contains("[DEBUG]")) {
            return LogLevel.LOG_LEVEL_DEBUG_GAME;
        }
        return LogLevel.LOG_LEVEL_INFO;
    }

    // ------------------------------------------------------------------

    public long pid() {
        return process.pid();
    }

    public boolean isAlive() {
        return process.isAlive();
    }

    public LaunchPhase phase() {
        return phase;
    }

    public long startedAtMs() {
        return startedAtMs;
    }

    public long droppedLines() {
        return droppedLines.get();
    }

    /** 取最近的历史日志（供 AttachConsole 回放）。 */
    public List<LogLine> backlog(int maxLines) {
        synchronized (backlogLock) {
            int limit = Math.clamp(maxLines, 0, BACKLOG_CAPACITY);
            if (limit == 0 || backlog.isEmpty()) {
                return List.of();
            }
            List<LogLine> snapshot = new ArrayList<>(limit);
            var iterator = backlog.descendingIterator();
            while (iterator.hasNext() && snapshot.size() < limit) {
                snapshot.add(iterator.next());
            }
            java.util.Collections.reverse(snapshot);
            return snapshot;
        }
    }

    /**
     * 是否由 StopGame（用户点"停止游戏"）触发的退出。
     *
     * <p>为什么要记：主动停止的退出码通常非 0（SIGTERM → 143 / Windows 下 1），
     * 但那不是崩溃。没有这个标记的话，每次"停止游戏"都会跑一遍崩溃决策树，
     * 日志里刷一条"游戏崩溃"，统计也会被污染。
     */
    private final java.util.concurrent.atomic.AtomicBoolean stopRequested =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** 本次退出是否由 StopGame 触发。 */
    public boolean isStopRequested() {
        return stopRequested.get();
    }

    /**
     * 停止游戏。
     *
     * @param force        是否直接强杀
     * @param graceSeconds 优雅退出的宽限秒数
     * @return 退出码；进程未退出返回 -1
     */
    public int stop(boolean force, int graceSeconds) {
        stopRequested.set(true);
        if (!process.isAlive()) {
            return process.exitValue();
        }
        if (force) {
            process.destroyForcibly();
        } else {
            process.destroy();
            try {
                if (!process.waitFor(Math.max(1, graceSeconds), TimeUnit.SECONDS)) {
                    LOG.warn("游戏未在 {}s 内退出，强制结束", graceSeconds);
                    process.destroyForcibly();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
            }
        }
        try {
            if (process.waitFor(Math.max(1, graceSeconds), TimeUnit.SECONDS)) {
                return process.exitValue();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return -1;
    }
}
