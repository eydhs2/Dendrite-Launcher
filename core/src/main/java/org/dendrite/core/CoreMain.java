package org.dendrite.core;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.dendrite.core.crash.CrashAnalyzer;
import org.dendrite.core.crash.DecisionTree;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.ResumableDownloader;
import org.dendrite.core.download.SharedHttp;
import org.dendrite.core.fs.DataRoot;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.fs.LauncherConfig;
import org.dendrite.core.grpc.CoreServer;
import org.dendrite.core.grpc.CoreServiceImpl;
import org.dendrite.core.grpc.AuthServiceImpl;
import org.dendrite.core.grpc.ContentServiceImpl;
import org.dendrite.core.grpc.CrashServiceImpl;
import org.dendrite.core.grpc.GameServiceImpl;
import org.dendrite.core.grpc.InstanceServiceImpl;
import org.dendrite.core.grpc.InstallServiceImpl;
import org.dendrite.core.grpc.TokenInterceptor;
import org.dendrite.core.java.JavaDiscovery;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;

/**
 * Core 进程入口。
 *
 * <p>启动顺序刻意如此（每一步失败都能给出明确原因，而不是整体挂掉）：
 * <ol>
 *   <li>解析并**加锁**数据目录（R7 单写者）</li>
 *   <li>加载崩溃决策树（数据驱动，加载失败直接暴露规则错误）</li>
 *   <li>启动 gRPC 服务（临时端口）并输出 stdout 握手行（R1）</li>
 *   <li>阻塞等待终止；父进程消失时由看门狗负责退出（R2）</li>
 * </ol>
 *
 * <p>可配置的环境变量：
 * <ul>
 *   <li>{@code DENDRITE_CORE_TOKEN} —— 访问令牌；未设置时自动生成并写入握手行</li>
 *   <li>{@code DENDRITE_CORE_PORT} —— 期望端口，默认 0（系统分配）</li>
 *   <li>{@code DENDRITE_HOME} —— 数据根目录</li>
 *   <li>{@code DENDRITE_PARENT_PID} —— 父进程 PID，用于看门狗</li>
 * </ul>
 */
public final class CoreMain {

    private static final Logger LOG = LoggerFactory.getLogger(CoreMain.class);

    /**
     * Core 版本号。
     *
     * <p>不再硬编码：统一取自 Gradle 生成的 {@code build-info.properties}
     * （唯一来源是 {@code gradle.properties} 的 {@code dendrite.version}）。
     */
    public static final String CORE_VERSION = org.dendrite.core.launch.LauncherBrand.VERSION;

    private CoreMain() {
    }

    public static void main(String[] args) throws Exception {
        // 必须是 main 的第一件事：InetAddress 在类初始化时读取该属性，
        // 晚于任何一次网络请求设置就等于没设置。可用 DENDRITE_PREFER_IPV4=0 关闭。
        org.dendrite.core.download.Ipv4Preference.apply();

        // 说明：日志由 logback.xml 定向到 stderr，保证 stdout 上**只有**握手行，
        // Rust 侧可以放心地逐行解析而不会被日志污染。

        String token = System.getenv("DENDRITE_CORE_TOKEN");
        if (token == null || token.isBlank()) {
            token = TokenInterceptor.newToken();
            LOG.info("未提供 DENDRITE_CORE_TOKEN，已自动生成（会随握手行输出）");
        }

        int desiredPort = parseIntOr(System.getenv("DENDRITE_CORE_PORT"), 0);

        // 配置目录：启动器自己的东西（config.json / 账号 / 日志 / 锁）
        Path configDirPath = DataRoot.resolve();
        LOG.info("启动器配置目录：{}", configDirPath);

        DataRoot configDir;
        try {
            configDir = DataRoot.open(configDirPath);
        } catch (IOException e) {
            System.err.println("DENDRITE_CORE_ERROR 配置目录已被占用：" + e.getMessage());
            System.exit(2);
            return;
        }

        try (configDir) {
            Files.createDirectories(configDir.resolve("logs"));

            // 游戏目录：标准 .minecraft，默认 %APPDATA%\.minecraft，可在配置/环境变量里改
            LauncherConfig launcherConfig = LauncherConfig.load(configDir.root());
            launcherConfig.markPortable(DataRoot.isPortable());
            // 出站代理必须在任何 HttpClient 构造之前定型：环境变量/系统属性优先，配置文件兜底
            org.dendrite.core.download.NetworkPolicy.configure(launcherConfig.httpProxy());
            // 共享 HttpClient 也在这里显式建一次：后续所有元数据请求复用它的连接池，
            // 这样第一次真正发请求时不必再付 DNS/TCP/TLS 的冷启动成本。
            SharedHttp.client();
            GameDirectory game = GameDirectory.resolve(configDir.root(), launcherConfig);
            // 来源（环境变量 / 配置文件 / 平台默认）已由 GameDirectory 自行记录日志
            LOG.info("游戏目录：{}", game.root());

            // 建好标准目录骨架，避免首次启动时各处零散创建
            try {
                game.ensureLayout(null, GameDirectory.Isolation.ISOLATED);
            } catch (IOException e) {
                LOG.warn("创建游戏目录结构失败：{}（{}）", game.root(), e.toString());
            }
            LOG.info("已安装版本：{}", game.installedVersions());

            DecisionTree tree = DecisionTree.loadFromResource("crash/crash-tree-v1.json");
            CrashAnalyzer analyzer = new CrashAnalyzer(tree);

            JavaDiscovery javaDiscovery = new JavaDiscovery(configDir.resolve("jre"));

            MirrorRules mirrors = MirrorRules.bmclApi();
            ResumableDownloader downloader = new ResumableDownloader(8, 3);

            // 账号：离线 / 外置认证（authlib-injector）
            org.dendrite.core.auth.AccountStore accountStore =
                    org.dendrite.core.auth.AccountStore.open(configDir.root());
            AuthServiceImpl authService = new AuthServiceImpl(configDir, accountStore);
            // 微软登录用的 Azure 应用 client id：配置文件 > 环境变量，注入给登录流程
            authService.onMicrosoftClientId(launcherConfig::effectiveMicrosoftClientId);
            LOG.info("账号数据：{} 个账号，{} 个外置认证服务器；微软登录 client id：{}",
                    accountStore.accounts().size(), accountStore.servers().size(),
                    launcherConfig.effectiveMicrosoftClientId().isBlank()
                            ? "未配置（微软登录不可用）"
                            : "已配置（来源 " + launcherConfig.microsoftClientIdSource() + "）");

            // 实例：扫描优先（P0-B）。磁盘 versions/ 里的每个目录会直接出现在列表里，
            // 不再在启动时批量 seed 成 instances.json 条目——叠加层只存用户真正改过的配置。
            org.dendrite.core.instance.InstanceStore instanceStore =
                    org.dendrite.core.instance.InstanceStore.open(configDir.root());

            CoreServiceImpl coreService =
                    new CoreServiceImpl(javaDiscovery, configDir, game, launcherConfig, CORE_VERSION);
            CrashServiceImpl crashService = new CrashServiceImpl(analyzer);
            // 版本清单 / 加载器版本缓存的落盘位置与配置目录同源（便携模式跟着走）
            Path cacheDir = configDir.resolve("cache");
            Files.createDirectories(cacheDir);
            InstallServiceImpl installService =
                    new InstallServiceImpl(game, mirrors, downloader, instanceStore, javaDiscovery,
                            cacheDir);
            GameServiceImpl gameService =
                    // 全局默认 Java 从配置实时读取：设置页保存后无需重启 Core 就能生效
                    new GameServiceImpl(game, javaDiscovery, analyzer, authService, instanceStore,
                            launcherConfig::defaultJavaPath);
            ContentServiceImpl contentService =
                    new ContentServiceImpl(game, instanceStore, mirrors, downloader, launcherConfig);

            CountDownLatch stopped = new CountDownLatch(1);
            CoreServer server = CoreServer.start(desiredPort, token,
                    List.of(coreService.bindService(),
                            crashService.bindService(),
                            installService.bindService(),
                            gameService.bindService(),
                            authService.bindService(),
                            new InstanceServiceImpl(game, instanceStore, gameService::isRunning,
                                    launcherConfig)
                                    .bindService(),
                            contentService.bindService()),
                    System.out);

            // 切目录要重启 Core：先把「有没有游戏在跑」的能力交给 CoreService
            coreService.onCheckGameRunning(gameService::hasRunningGames);

            coreService.onShutdown(() -> {
                LOG.info("Shutdown 请求已生效");
                stopped.countDown();
            });

            // 启动预热：后台把版本清单拉进磁盘缓存（以及顺手预热 DNS/TLS 连接）。
            // 用户从主页走到下载页通常要几秒，这点时间正好够；失败完全忽略。
            Thread.ofVirtual().name("dendrite-cache-prewarm").start(() -> {
                try {
                    // 先并行解析各元数据主机（本机 DNS 偶发十几秒，挪到后台等）
                    SharedHttp.warmMetadataHosts();
                    installService.prewarmCaches();
                } catch (RuntimeException e) {
                    LOG.debug("缓存预热失败（忽略）：{}", e.toString());
                }
            });

            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.close();
                downloader.close();
                stopped.countDown();
            }, "dendrite-shutdown-hook"));

            LOG.info("Core {} 就绪，监听 127.0.0.1:{}", CORE_VERSION, server.port());
            stopped.await();
            server.close();
            LOG.info("Core 已退出");
        }
    }

    private static int parseIntOr(String value, int fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(value.trim());
            return parsed >= 0 ? parsed : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
