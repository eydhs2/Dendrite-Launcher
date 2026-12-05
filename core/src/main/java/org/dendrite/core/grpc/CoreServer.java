package org.dendrite.core.grpc;

import io.grpc.Server;
import io.grpc.ServerServiceDefinition;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Core 的 gRPC 服务端骨架。
 *
 * <p>落实 PROJECT_REQUIREMENTS.md 的三条硬约束：
 * <ul>
 *   <li><b>R1 冷启动握手</b>：端口用 {@code 0} 让系统分配，避免端口冲突/多开；
 *       真实端口通过 stdout 的 {@code DENDRITE_CORE_READY} 行回传给 Rust，
 *       Rust 解析该行后才建 Channel。</li>
 *   <li><b>R2 孤儿进程</b>：作为最后一道保险，{@code DENDRITE_PARENT_PID} 存在时
 *       轮询父进程存活，父进程消失即自杀（Rust 侧还有 Job Object 兜底）。</li>
 *   <li><b>R8 内存/线程</b>：用 Java 21 虚拟线程作为 RPC 执行器，
 *       每个流一个虚拟线程，阻塞式读日志不再占用平台线程。</li>
 * </ul>
 */
public final class CoreServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(CoreServer.class);

    /** 握手标记，Rust 侧按行解析以此开头的内容。 */
    public static final String HANDSHAKE_PREFIX = "DENDRITE_CORE_READY ";

    private final Server server;
    private final ExecutorService executor;
    private final int port;
    private final String token;

    private CoreServer(Server server, ExecutorService executor, int port, String token) {
        this.server = server;
        this.executor = executor;
        this.port = port;
        this.token = token;
    }

    /**
     * 启动服务端。
     *
     * @param bindPort   期望端口；0 表示由系统分配
     * @param token      访问令牌
     * @param services   要注册的服务
     * @param output     握手输出流（测试时可替换）
     */
    public static CoreServer start(int bindPort, String token,
                                   List<ServerServiceDefinition> services,
                                   PrintStream output) throws IOException {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("必须提供访问令牌");
        }

        ExecutorService executor = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("dendrite-rpc-", 0).factory());

        NettyServerBuilder builder = NettyServerBuilder
                // 只绑 loopback，绝不 0.0.0.0
                .forAddress(new InetSocketAddress("127.0.0.1", bindPort))
                .executor(executor)
                .intercept(new TokenInterceptor(token))
                .maxInboundMessageSize(16 * 1024 * 1024)
                .keepAliveTime(30, TimeUnit.SECONDS)
                .keepAliveTimeout(10, TimeUnit.SECONDS)
                .permitKeepAliveWithoutCalls(true);

        for (ServerServiceDefinition service : services) {
            builder.addService(service);
        }

        Server server = builder.build().start();
        int actualPort = server.getPort();

        CoreServer coreServer = new CoreServer(server, executor, actualPort, token);

        output.println(HANDSHAKE_PREFIX + "{\"port\":" + actualPort
                + ",\"pid\":" + ProcessHandle.current().pid()
                + ",\"protocol\":\"v1\""
                + ",\"token\":" + quote(token) + "}");
        output.flush();

        LOG.info("Core 已就绪：127.0.0.1:{}（虚拟线程执行器，{} 个服务）",
                actualPort, services.size());

        coreServer.startParentWatchdog();
        return coreServer;
    }

    private static String quote(String value) {
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    /**
     * 父进程看门狗：Rust 侧应当同时用 Job Object 托管子进程，这里是第二道保险，
     * 覆盖"Rust 进程被强杀但 Job Object 未生效"的边角情况。
     */
    private void startParentWatchdog() {
        String parentPidEnv = System.getenv("DENDRITE_PARENT_PID");
        if (parentPidEnv == null || parentPidEnv.isBlank()) {
            return;
        }
        long parentPid;
        try {
            parentPid = Long.parseLong(parentPidEnv.trim());
        } catch (NumberFormatException e) {
            LOG.warn("DENDRITE_PARENT_PID 非法，看门狗未启用：{}", parentPidEnv);
            return;
        }
        Thread.ofVirtual().name("dendrite-parent-watchdog").start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                boolean alive = ProcessHandle.of(parentPid).map(ProcessHandle::isAlive).orElse(false);
                if (!alive) {
                    LOG.warn("父进程 {} 已消失，Core 主动退出", parentPid);
                    close();
                    // 交给 JVM 退出流程；若上方的 server 关闭卡住也会被主线程兜底
                    System.exit(0);
                }
            }
        });
        LOG.info("父进程看门狗已启用：parentPid={}", parentPid);
    }

    public int port() {
        return port;
    }

    public String token() {
        return token;
    }

    /** 阻塞直到服务端终止。 */
    public void awaitTermination() throws InterruptedException {
        server.awaitTermination();
    }

    @Override
    public void close() {
        if (!server.isShutdown()) {
            server.shutdown();
            try {
                if (!server.awaitTermination(3, TimeUnit.SECONDS)) {
                    server.shutdownNow();
                }
            } catch (InterruptedException e) {
                server.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        executor.shutdownNow();
    }
}
