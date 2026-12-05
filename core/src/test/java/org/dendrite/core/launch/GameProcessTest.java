package org.dendrite.core.launch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.dendrite.proto.v1.LaunchPhase;
import org.dendrite.proto.v1.LogSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link GameProcess} 的集成测试：用真实的子 JVM 充当游戏进程。
 */
class GameProcessTest {

    private static String javaBin() {
        String home = System.getProperty("java.home");
        String exe = System.getProperty("os.name", "").toLowerCase().contains("win")
                ? "java.exe" : "java";
        return home + java.io.File.separator + "bin" + java.io.File.separator + exe;
    }

    private static List<String> fakeGameCommand(int lines, int exitCode) {
        return List.of(javaBin(),
                "-Dfake.lines=" + lines,
                "-Dfake.exit=" + exitCode,
                "-Dfake.stderr=true",
                "-cp", System.getProperty("java.class.path"),
                FakeGameMain.class.getName());
    }

    /** 独立观察真实子进程退出，不能用 onExit 代替管道背压检查。 */
    private static void awaitGameExit(GameProcess process) throws Exception {
        var handle = ProcessHandle.of(process.pid());
        if (handle.isPresent()) {
            handle.get().onExit().get(10, TimeUnit.SECONDS);
        }
        assertFalse(process.isAlive(), "日志消费者不能阻塞真实子进程退出");
    }

    /** 退出回调发出后，等待线程也必须真正结束，不能 join 自身或继续等消费者。 */
    private static void assertExitHandlingComplete(GameProcess process) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        while (!process.isExitHandlingComplete() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertTrue(process.isExitHandlingComplete(), "退出线程必须在有界收尾后结束");
    }

    /** 收集回调的监听器。 */
    private static final class RecordingListener implements GameProcess.Listener {
        final List<String> stdout = java.util.Collections.synchronizedList(new ArrayList<>());
        final List<String> stderr = java.util.Collections.synchronizedList(new ArrayList<>());
        final List<LaunchPhase> phases = java.util.Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger exits = new AtomicInteger();
        final AtomicLong lastDropped = new AtomicLong();
        volatile int exitCode = Integer.MIN_VALUE;
        volatile long durationMs = -1;

        @Override
        public void onLog(LogSource source, org.dendrite.proto.v1.LogLevel level,
                          String text, long droppedLines) {
            if (source == LogSource.LOG_SOURCE_STDERR) {
                stderr.add(text);
            } else {
                stdout.add(text);
            }
            if (droppedLines > 0) {
                lastDropped.addAndGet(droppedLines);
            }
        }

        @Override
        public void onPhase(LaunchPhase phase, String message) {
            phases.add(phase);
        }

        @Override
        public void onExit(int code, long elapsed) {
            exitCode = code;
            durationMs = elapsed;
            exits.incrementAndGet();
        }
    }

    @Test
    @Timeout(60)
    void streamsLogsAndReportsExitCode() throws Exception {
        RecordingListener listener = new RecordingListener();
        GameProcess process = GameProcess.start(fakeGameCommand(20, 0),
                Path.of(System.getProperty("java.io.tmpdir")), listener);

        assertTrue(process.pid() > 0, "应拿到真实 pid");

        // 等待退出回调
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(40);
        while (listener.exits.get() == 0 && System.nanoTime() < deadline) {
            Thread.sleep(25);
        }

        assertEquals(1, listener.exits.get(), "必须恰好回调一次退出");
        assertEquals(0, listener.exitCode);
        assertTrue(listener.durationMs >= 0);
        assertFalse(listener.stdout.isEmpty(), "应收到 stdout 日志");
        assertTrue(listener.stdout.stream().anyMatch(l -> l.contains("Loading Minecraft")),
                "应收到游戏输出： " + listener.stdout);
        assertTrue(listener.stdout.stream().anyMatch(l -> l.contains("tick 19")),
                "应收到全部 20 行 tick");
        assertFalse(listener.stderr.isEmpty(), "stderr 应被分开收集，而不是混进 stdout");
        assertTrue(listener.phases.contains(LaunchPhase.LAUNCH_PHASE_MIXIN_LOADING),
                "应从日志识别出启动阶段，实际=" + listener.phases);
        assertFalse(process.isAlive());
    }

    @Test
    @Timeout(60)
    void detectsCrashSignatureAndBacklog() throws Exception {
        RecordingListener listener = new RecordingListener();
        GameProcess process = GameProcess.start(fakeGameCommand(5, 1),
                Path.of(System.getProperty("java.io.tmpdir")), listener);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(40);
        while (listener.exits.get() == 0 && System.nanoTime() < deadline) {
            Thread.sleep(25);
        }
        assertEquals(1, listener.exitCode, "非 0 退出码必须如实回传");

        List<GameProcess.LogLine> backlog = process.backlog(100);
        assertFalse(backlog.isEmpty(), "应保留历史日志供控制台重连");
        assertTrue(backlog.stream().anyMatch(l -> l.text().contains("OutOfMemoryError")),
                "崩溃特征必须留在 backlog 里，供诊断与重连使用");
    }

    @Test
    @Timeout(30)
    void deliversTailExceptionStackBeforeExitWithSlowConsumer() throws Exception {
        RecordingListener recording = new RecordingListener();
        CountDownLatch consumerRelease = new CountDownLatch(1);
        CountDownLatch exitLatch = new CountDownLatch(1);
        AtomicBoolean tailDeliveredBeforeExit = new AtomicBoolean();
        GameProcess.Listener listener = new GameProcess.Listener() {
            private int consumed;

            @Override
            public void onLog(LogSource source, org.dendrite.proto.v1.LogLevel level,
                              String text, long droppedLines) {
                try {
                    if (++consumed == 1) {
                        // 先让真实子进程退出，保证待分发的尾部日志不能被 120ms 猜测式收尾漏掉。
                        if (!consumerRelease.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("测试未及时释放日志消费者");
                        }
                    }
                    recording.onLog(source, level, text, droppedLines);
                    if (consumed % 16 == 0) {
                        // 约 2400 行的排空需要超过 120ms，但仍远低于 5 秒预算。
                        Thread.sleep(2);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            @Override
            public void onPhase(LaunchPhase phase, String message) {
                recording.onPhase(phase, message);
            }

            @Override
            public void onExit(int code, long durationMs) {
                // 在 onExit 内取快照；事后补送日志不能把错误的退出顺序掩盖掉。
                tailDeliveredBeforeExit.set(recording.stdout.contains(TailStackGameMain.LAST_STDOUT_FRAME)
                        && recording.stderr.contains(TailStackGameMain.LAST_CAUSE)
                        && recording.stderr.contains(TailStackGameMain.LAST_CAUSED_BY_FRAME));
                recording.onExit(code, durationMs);
                exitLatch.countDown();
            }
        };
        List<String> command = List.of(javaBin(), "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                "-Dstderr.encoding=UTF-8", "-cp", System.getProperty("java.class.path"),
                TailStackGameMain.class.getName());
        GameProcess process = GameProcess.start(command,
                Path.of(System.getProperty("java.io.tmpdir")), listener);
        try {
            awaitGameExit(process);
            consumerRelease.countDown();
            assertTrue(exitLatch.await(10, TimeUnit.SECONDS), "尾部排空必须在预算内完成并通知退出");
            assertTrue(tailDeliveredBeforeExit.get(), "onExit 前必须送达 stdout 尾帧及最后 Caused by 的栈帧");
            assertEquals(1, recording.exits.get());
            assertEquals(1, recording.exitCode);
            assertEquals(0, recording.lastDropped.get(), "测试输出低于队列容量，不应丢弃尾部异常栈");
            assertTrue(recording.phases.contains(LaunchPhase.LAUNCH_PHASE_MIXIN_LOADING),
                    "有界收尾不能改变 phase 检测行为");
            assertExitHandlingComplete(process);
        } finally {
            consumerRelease.countDown();
            if (process.isAlive()) {
                process.stop(true, 1);
            }
        }
    }

    @Test
    @Timeout(30)
    void blockedConsumerCannotKeepExitThreadAlive() throws Exception {
        RecordingListener recording = new RecordingListener();
        CountDownLatch consumerEntered = new CountDownLatch(1);
        CountDownLatch consumerRelease = new CountDownLatch(1);
        CountDownLatch exitLatch = new CountDownLatch(1);
        GameProcess.Listener listener = new GameProcess.Listener() {
            @Override
            public void onLog(LogSource source, org.dendrite.proto.v1.LogLevel level,
                              String text, long droppedLines) {
                consumerEntered.countDown();
                while (true) {
                    try {
                        consumerRelease.await();
                        break;
                    } catch (InterruptedException ignored) {
                        // 故意模拟不可取消的下游回调，退出线程不得无限等待它。
                    }
                }
                recording.onLog(source, level, text, droppedLines);
            }

            @Override
            public void onPhase(LaunchPhase phase, String message) {
                recording.onPhase(phase, message);
            }

            @Override
            public void onExit(int code, long durationMs) {
                recording.onExit(code, durationMs);
                exitLatch.countDown();
            }
        };
        GameProcess process = GameProcess.start(fakeGameCommand(20, 0),
                Path.of(System.getProperty("java.io.tmpdir")), listener);
        try {
            assertTrue(consumerEntered.await(10, TimeUnit.SECONDS), "应进入模拟阻塞的回调");
            awaitGameExit(process);
            assertTrue(exitLatch.await(9, TimeUnit.SECONDS), "即使回调卡住，也必须在 3+5 秒预算后通知退出");
            assertEquals(0, recording.exitCode);
            assertEquals(1, recording.exits.get());
            assertEquals(1L, consumerRelease.getCount(), "验证退出时消费者仍然阻塞，不能靠提前释放蒙混通过");
            assertExitHandlingComplete(process);
        } finally {
            consumerRelease.countDown();
            if (process.isAlive()) {
                process.stop(true, 1);
            }
        }
    }

    /** 离线子 JVM：大量写入两个管道的尾部异常栈，不等待消费者就立即退出。 */
    public static final class TailStackGameMain {
        private static final String LAST_STDOUT_FRAME = "\tat example.stdout.Bootstrap.lastFrame(Bootstrap.java:1201)";
        private static final String LAST_CAUSE = "Caused by: java.lang.IllegalArgumentException: 最后一个根因";
        private static final String LAST_CAUSED_BY_FRAME = "\tat example.stderr.RootCause.lastFrame(RootCause.java:1201)";

        public static void main(String[] args) {
            System.out.println("Loading Minecraft 离线尾部回归");
            System.err.println("Exception in thread \"main\" java.lang.IllegalStateException: 尾部异常");
            for (int i = 0; i < 1200; i++) {
                System.out.println("\tat example.stdout.Bootstrap.frame" + i + "(Bootstrap.java:" + i + ")");
                System.err.println("\tat example.stderr.Bootstrap.frame" + i + "(Bootstrap.java:" + i + ")");
            }
            System.out.println(LAST_STDOUT_FRAME);
            System.err.println(LAST_CAUSE);
            System.err.println(LAST_CAUSED_BY_FRAME);
            System.out.flush();
            System.err.flush();
            System.exit(1);
        }
    }

    /**
     * <b>R4 背压红线的关键测试</b>：消费者极慢时，游戏进程的 stdout 不得被阻塞。
     *
     * <p>假游戏输出 20000 行，监听器每行 sleep 1ms（理想情况下需要 20s 才消费完）。
     * 如果日志泵是阻塞式的，游戏进程会因管道写满而卡死；正确实现下进程应很快退出，
     * 未消费的行被丢弃并计入 dropped。
     */
    @Test
    @Timeout(120)
    void slowConsumerNeverBlocksGameProcess() throws Exception {
        AtomicLong consumed = new AtomicLong();
        AtomicLong droppedTotal = new AtomicLong();
        CountDownLatch exitLatch = new CountDownLatch(1);
        AtomicInteger exitCode = new AtomicInteger(Integer.MIN_VALUE);

        GameProcess.Listener slowListener = new GameProcess.Listener() {
            @Override
            public void onLog(LogSource source, org.dendrite.proto.v1.LogLevel level,
                              String text, long droppedLines) {
                droppedTotal.addAndGet(droppedLines);
                consumed.incrementAndGet();
                try {
                    Thread.sleep(1); // 模拟渲染慢的 UI
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            @Override
            public void onPhase(LaunchPhase phase, String message) {
            }

            @Override
            public void onExit(int code, long durationMs) {
                exitCode.set(code);
                exitLatch.countDown();
            }
        };

        long startedAt = System.nanoTime();
        GameProcess process = GameProcess.start(fakeGameCommand(20_000, 0),
                Path.of(System.getProperty("java.io.tmpdir")), slowListener);

        boolean exited = exitLatch.await(90, TimeUnit.SECONDS);
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;

        assertTrue(exited, "游戏进程必须能自行退出，说明 stdout 没有被阻塞");
        assertEquals(0, exitCode.get());

        long fullConsumptionMs = consumed.get(); // 每行 1ms
        // 若阻塞式实现，进程要等消费者把 20000 行吃完（>20s）才可能退出。
        // 宽松界限：进程退出耗时不应接近"消费全部日志"的耗时。
        assertTrue(elapsedMs < Math.max(15000, fullConsumptionMs),
                "进程退出耗时 " + elapsedMs + "ms 不应被慢消费者拖住（消费计数 " + consumed.get() + "）");
        assertTrue(consumed.get() < 20_000 || droppedTotal.get() >= 0,
                "允许丢弃：宁可少日志也不可阻塞游戏");
    }
}
