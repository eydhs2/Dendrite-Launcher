package org.dendrite.core.smoke;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.grpc.Context;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import org.dendrite.proto.v1.CoreServiceGrpc;
import org.dendrite.proto.v1.CrashAnalysisResponse;
import org.dendrite.proto.v1.CrashFinding;
import org.dendrite.proto.v1.CrashRequest;
import org.dendrite.proto.v1.CrashServiceGrpc;
import org.dendrite.proto.v1.GetJavaEnvRequest;
import org.dendrite.proto.v1.HealthResponse;
import org.dendrite.proto.v1.JavaEnvResponse;
import org.dendrite.proto.v1.JavaRuntime;
import org.dendrite.proto.v1.LoaderKind;

import com.google.protobuf.Empty;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 阶段 2 的端到端冒烟客户端。
 *
 * <p>它**真实地**做完了 Rust 侧将来要做的事：
 * <ol>
 *   <li>用 {@code ProcessBuilder} 拉起一个独立的 Core JVM;</li>
 *   <li>从 stdout 读取 {@code DENDRITE_CORE_READY} 握手行，拿到真实端口与令牌；</li>
 *   <li>建立 gRPC 连接（带令牌 metadata），调用 {@code GetJavaEnv} 与 {@code AnalyzeCrash}；</li>
 *   <li>打印结果后调用 {@code Shutdown} 并回收子进程。</li>
 * </ol>
 *
 * <p>运行：{@code ./gradlew :core:smokeClient}
 */
public final class CoreSmokeClient {

    private static final String HANDSHAKE_PREFIX = "DENDRITE_CORE_READY ";
    private static volatile String smokeToken = "";

    public static void main(String[] args) throws Exception {
        boolean loaderOnly = "true".equalsIgnoreCase(System.getenv("DENDRITE_SMOKE_LOADER_ONLY"));
        boolean neoForgeOnly = "true".equalsIgnoreCase(System.getenv("DENDRITE_SMOKE_NEOFORGE_ONLY"));
        // 考古版本专项：安装 + 启动一个 2009～2011 的远古版本，验证兼容层（Java 8 / 旧式资源布局）
        boolean archaeology = "true".equalsIgnoreCase(System.getenv("DENDRITE_SMOKE_ARCHAEOLOGY"));
        // 整合包导出专项：装一个最小版本 → 建实例 → 走 ExportModpack RPC → 逐项校对 zip
        boolean exportCase = "true".equalsIgnoreCase(System.getenv("DENDRITE_SMOKE_EXPORT"));
        if ((neoForgeOnly ? 1 : 0) + (loaderOnly ? 1 : 0) + (archaeology ? 1 : 0)
                + (exportCase ? 1 : 0) > 1) {
            throw new IllegalArgumentException("四个快速冒烟模式不能同时启用");
        }
        String reuse = System.getenv("DENDRITE_SMOKE_DIR");
        String smokeVersionId = System.getenv("DENDRITE_SMOKE_VERSION_ID");
        if ((neoForgeOnly || archaeology || exportCase) && (reuse == null || reuse.isBlank())) {
            throw new IllegalArgumentException("专项冒烟必须显式指定临时 DENDRITE_SMOKE_DIR");
        }
        if (loaderOnly && (reuse == null || reuse.isBlank()
                || smokeVersionId == null || smokeVersionId.isBlank())) {
            throw new IllegalArgumentException("加载器快速冒烟必须显式指定 DENDRITE_SMOKE_DIR 与 DENDRITE_SMOKE_VERSION_ID");
        }
        // 快速重现只复用已安装的临时目录，校验必须早于 Core 启动与任何写入。
        Path home = reuse == null || reuse.isBlank()
                ? Files.createTempDirectory("dendrite-core-smoke")
                : Path.of(reuse.trim()).toAbsolutePath().normalize();
        LoaderKind smokeLoader = null;
        if (loaderOnly) {
            home = validateTemporaryHome(home);
            smokeVersionId = smokeVersionId.trim();
            smokeLoader = inferInstalledLoader(home, smokeVersionId);
        } else {
            if (reuse != null && !reuse.isBlank()) {
                home = validateTemporaryHome(home);
            }
            Files.createDirectories(home);
        }
        System.out.println("[smoke] 数据目录: " + home
                + (reuse == null || reuse.isBlank() ? "（新建）" : "（复用）"));

        Process core = spawnCore(home);
        int failures = 0;

        try {
            JsonObject handshake = readHandshake(core);
            int port = handshake.get("port").getAsInt();
            String token = handshake.get("token").getAsString();
            System.out.printf("[smoke] 握手成功: port=%d pid=%d protocol=%s%n",
                    port, handshake.get("pid").getAsInt(),
                    handshake.get("protocol").getAsString());

            // ---- 负向用例：快速重现不跑其它用例 ----
            if (!loaderOnly) {
                try (ChannelHolder bad = ChannelHolder.open(port, "wrong-token")) {
                    bad.core.withDeadlineAfter(10, TimeUnit.SECONDS).health(Empty.getDefaultInstance());
                    System.out.println("[FAIL] 错误令牌竟然通过了鉴权！");
                    failures++;
                } catch (io.grpc.StatusRuntimeException e) {
                    if (e.getStatus().getCode() == io.grpc.Status.Code.UNAUTHENTICATED) {
                        System.out.println("[PASS] 无有效令牌的调用被拒绝（UNAUTHENTICATED）");
                    } else {
                        System.out.println("[FAIL] 期望 UNAUTHENTICATED，实际: " + e.getStatus().getCode());
                        failures++;
                    }
                }
            }

            try (ChannelHolder holder = ChannelHolder.open(port, token)) {
                try {
                    // 明确选中离线 Player，复用目录也不能误用玩家的在线令牌。
                    var player = holder.auth.withDeadlineAfter(10, TimeUnit.SECONDS).addOfflineAccount(
                            org.dendrite.proto.v1.AddOfflineAccountRequest.newBuilder()
                                    .setUsername("Player").build());
                    holder.auth.withDeadlineAfter(10, TimeUnit.SECONDS).setActiveAccount(
                            org.dendrite.proto.v1.SetActiveAccountRequest.newBuilder()
                                    .setAccountId(player.getAccountId()).build());
                    // 离线且极快：每种冒烟模式都顺手把设置读写验一遍
                    failures += runLauncherSettingsCase(holder, home);
                    if (neoForgeOnly) {
                        failures += runInstallGameCase(holder, home, "1.21.1");
                        failures += runNeoForgeCase(holder, home);
                    } else if (archaeology) {
                        failures += runArchaeologyCase(holder, home);
                    } else if (exportCase) {
                        failures += runExportCase(holder, home);
                    } else if (loaderOnly) {
                        String label = smokeLoader.name().replace("LOADER_KIND_", "");
                        System.out.printf("%n[loader-only] 启动已安装版本 %s（%s），不查询或安装%n",
                                smokeVersionId, label);
                        failures += runLoaderLaunchCase(holder, home, label, smokeVersionId, smokeLoader);
                    } else {
                        failures += runFullCases(holder, home);
                    }
                } catch (Exception e) {
                    System.out.println("    [FAIL] 冒烟用例异常：" + redact(e.toString()));
                    failures++;
                } finally {
                    // 包括启动流 hasNext() 抛异常的路径，也必须请求 Core 正常关闭。
                    try {
                        holder.core.withDeadlineAfter(10, TimeUnit.SECONDS)
                                .shutdown(Empty.getDefaultInstance());
                    } catch (RuntimeException e) {
                        System.out.println("    [FAIL] Shutdown 失败：" + redact(e.toString()));
                        failures++;
                    }
                }
            }

            boolean exited = core.waitFor(10, TimeUnit.SECONDS);
            System.out.println("\n[17] Shutdown 后子进程退出: " + exited);
            if (!exited) {
                failures++;
                core.destroyForcibly();
            }
        } finally {
            if (core.isAlive()) {
                core.destroyForcibly();
            }
        }

        System.out.println();
        if (failures == 0) {
            System.out.println("=== 阶段 2 冒烟测试全部通过 ✔ ===");
        } else {
            System.out.println("=== 冒烟测试失败项: " + failures + " ===");
            System.exit(1);
        }
    }

    // ------------------------------------------------------------------

    private static int runFullCases(ChannelHolder holder, Path home) throws Exception {
        int failures = 0;
        // ---- 1. Health ----
        HealthResponse health = holder.core.health(Empty.getDefaultInstance());
        System.out.printf("%n[1] Health: ready=%s version=%s protocol=%s dataLock=%s capabilities=%s%n",
                health.getReady(), health.getCoreVersion(), health.getProtocolVersion(),
                health.getDataLockAcquired(), health.getCapabilitiesList());
        if (!health.getReady()) {
            failures++;
        }

        // ---- 2. GetJavaEnv ----
        System.out.println("\n[2] GetJavaEnv（真实扫描本机 Java）...");
        JavaEnvResponse javaEnv = holder.core.getJavaEnv(GetJavaEnvRequest.newBuilder()
                .setForMinecraftVersion("1.20.1")
                .setForceRescan(true)
                .build());
        System.out.printf("    扫描到 %d 个 Java 运行时，耗时 %d ms，推荐下标 %d%n",
                javaEnv.getRuntimesCount(), javaEnv.getScanDurationMs(), javaEnv.getRecommendedIndex());
        for (int i = 0; i < javaEnv.getRuntimesCount(); i++) {
            JavaRuntime runtime = javaEnv.getRuntimes(i);
            System.out.printf("    %s Java %-2d %-10s 评分=%-3d 64位=%s %s%n",
                    i == javaEnv.getRecommendedIndex() ? "*" : " ",
                    runtime.getMajorVersion(), runtime.getVendor(),
                    runtime.getSuitabilityScore(), runtime.getIs64Bit(), runtime.getPath());
        }
        for (String warning : javaEnv.getWarningsList()) {
            System.out.println("    [WARN] " + warning);
        }
        if (javaEnv.getRuntimesCount() == 0) {
            System.out.println("    [FAIL] 本机未探测到 Java");
            failures++;
        }

        // ---- 3～6. AnalyzeCrash ----
        System.out.println("\n[3] AnalyzeCrash：Java 版本过低场景");
        failures += runCrashCase(holder, "Java 版本过低", JAVA_TOO_OLD_LOG, 1,
                "java-too-old", "Java 版本过低");
        System.out.println("\n[4] AnalyzeCrash：模组缺少前置场景");
        failures += runCrashCase(holder, "模组缺前置", FABRIC_MISSING_DEP_LOG, 1,
                "mod-missing-dependency", "缺少前置模组");
        System.out.println("\n[5] AnalyzeCrash：内存不足场景");
        failures += runCrashCase(holder, "内存不足", OOM_LOG, 1, "out-of-memory", "内存不足");
        System.out.println("\n[6] AnalyzeCrash：无法识别的崩溃");
        failures += runCrashCase(holder, "未知崩溃", UNKNOWN_LOG, 1, "unknown", "未能定位明确原因");

        // ---- 7～9. 加载器与原版安装 ----
        System.out.println("\n[7] ListLoaderVersions：Fabric / MC 1.20.1");
        var loaderVersions = holder.install.listLoaderVersions(
                org.dendrite.proto.v1.ListLoaderVersionsRequest.newBuilder()
                        .setMinecraftVersion("1.20.1").setLoader(LoaderKind.LOADER_KIND_FABRIC).build());
        System.out.printf("    可用稳定版本 %d 个，推荐=%s%n", loaderVersions.getVersionsCount(),
                loaderVersions.getVersionsList().stream().filter(org.dendrite.proto.v1.LoaderVersion::getIsRecommended)
                        .map(org.dendrite.proto.v1.LoaderVersion::getVersion).findFirst().orElse("(无)"));
        if (loaderVersions.getVersionsCount() == 0) {
            System.out.println("    [FAIL] 未取得任何 Fabric 版本");
            failures++;
        }
        System.out.println("\n[8] InstallLoader：真实下载 Fabric 库文件（流式进度）");
        failures += runInstallCase(holder, home);
        System.out.println("\n[9] InstallGame：安装原版 1.20.1（client + libraries，跳过 assets）");
        failures += runInstallGameCase(holder, home);

        // ---- 10～14. 启动、内容与整合包链路 ----
        System.out.println("\n[10] GameService：LaunchGame 全链路（含看门狗）");
        failures += runLaunchCase(holder, home);
        System.out.println("\n[11] ContentService：Modrinth 搜索 + 安装模组到实例");
        failures += runContentCase(holder, home);
        System.out.println("\n[12] ContentService：CurseForge（免 Key 镜像）搜索 + 安装模组");
        failures += runCurseForgeCase(holder, home);
        System.out.println("\n[13] InstallService：安装 Quilt Loader");
        failures += runQuiltCase(holder, home);
        System.out.println("\n[14] InstallService：导入 .mrpack 整合包（含路径穿越防护）");
        failures += runModpackCase(holder, home);

        // ---- 15～16. 固定 Forge 重现版本，并可选验证 NeoForge ----
        System.out.println("\n[15] InstallService：安装 Forge 47.4.28（官方 installer 无头模式）");
        failures += runForgeCase(holder, home);
        if ("true".equalsIgnoreCase(System.getenv("DENDRITE_SMOKE_LAUNCH_FORGE"))) {
            System.out.println("\n[16] GameService：启动装有 Forge 的实例，等待进入主界面");
            failures += runLoaderLaunchCase(holder, home, "Forge", lastForgeVersionId, LoaderKind.LOADER_KIND_FORGE);
            System.out.println("\n[16b] InstallGame：原版 1.21.1（跳过 assets，安装 natives）");
            failures += runInstallGameCase(holder, home, "1.21.1");
            System.out.println("\n[16c] InstallLoader / GameService：NeoForge 21.1.x 安装并进入主界面");
            failures += runNeoForgeCase(holder, home);
        }
        return failures;
    }

    /** 拒绝真实目录以及通过符号链接或 Windows junction 逃离隔离目录的路径。 */
    private static Path validateTemporaryHome(Path home) throws Exception {
        Path temporaryRoot = Path.of(System.getProperty("java.io.tmpdir")).toRealPath();
        Path realHome = home.toRealPath();
        if (!Files.isDirectory(realHome) || realHome.equals(temporaryRoot)
                || !realHome.startsWith(temporaryRoot)) {
            throw new IllegalArgumentException("DENDRITE_SMOKE_DIR 必须是系统临时目录下已存在的独立子目录："
                    + temporaryRoot);
        }
        try (var entries = Files.walk(realHome)) {
            var iterator = entries.iterator();
            while (iterator.hasNext()) {
                Path entry = iterator.next();
                if (!entry.toRealPath().startsWith(realHome)) {
                    throw new IllegalArgumentException("冒烟目录包含指向外部的路径，拒绝启动：" + entry);
                }
            }
        }
        return realHome;
    }

    /**
     * 启动器设置读写（离线，毫秒级）。
     *
     * <p>守三件事：非法代理必须被拒绝且给出可读原因；合法值要真的落进
     * {@code config.json}；清空要真的把配置删掉。设置页"看起来保存成功但没写盘"
     * 是最容易蒙混过关的一类 bug，所以这里直接读文件核对。
     */
    private static int runLauncherSettingsCase(ChannelHolder holder, Path home) throws Exception {
        int failures = 0;
        System.out.println("\n[设置] 启动器设置读写");
        var initial = holder.core.withDeadlineAfter(10, TimeUnit.SECONDS)
                .getLauncherSettings(Empty.getDefaultInstance());
        if (initial.getConfigRoot().isBlank() || initial.getGameDirectory().isBlank()) {
            System.out.println("    [FAIL] 设置里目录信息为空");
            failures++;
        }
        System.out.printf("    初始：配置代理=%s，生效=%s，来源=%s%n",
                initial.getHttpProxy().isBlank() ? "（空）" : initial.getHttpProxy(),
                initial.getHttpProxyEffective().isBlank() ? "直连" : initial.getHttpProxyEffective(),
                initial.getHttpProxySource());

        // 1) 非法值：必须被拒绝，且原因里要提到正确格式
        try {
            holder.core.withDeadlineAfter(10, TimeUnit.SECONDS)
                    .updateLauncherSettings(org.dendrite.proto.v1.UpdateLauncherSettingsRequest.newBuilder()
                            .setHttpProxy("127.0.0.1").build());
            System.out.println("    [FAIL] 非法代理（缺端口）竟然被接受");
            failures++;
        } catch (io.grpc.StatusRuntimeException e) {
            String description = String.valueOf(e.getStatus().getDescription());
            boolean ok = e.getStatus().getCode() == io.grpc.Status.Code.INVALID_ARGUMENT
                    && description.contains("host:port");
            System.out.printf("    %s 非法代理被拒绝：%s%n", ok ? "[PASS]" : "[FAIL]", redact(description));
            if (!ok) {
                failures++;
            }
        }

        // 2) 合法值：回传值、config.json 落盘都要对上
        var saved = holder.core.withDeadlineAfter(10, TimeUnit.SECONDS)
                .updateLauncherSettings(org.dendrite.proto.v1.UpdateLauncherSettingsRequest.newBuilder()
                        .setHttpProxy("socks5://127.0.0.1:1080").build());
        Path configFile = home.resolve("config.json");
        String onDisk = Files.isRegularFile(configFile)
                ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        boolean savedEcho = "socks5://127.0.0.1:1080".equals(saved.getHttpProxy());
        boolean savedDisk = onDisk.contains("socks5://127.0.0.1:1080");
        if (savedEcho && savedDisk) {
            System.out.printf("    [PASS] 合法代理已保存并落盘（来源=%s）%n", saved.getHttpProxySource());
        } else {
            System.out.printf("    [FAIL] 代理保存异常：回传=%s 落盘=%s%n", savedEcho, savedDisk);
            failures++;
        }

        // 3) 清空：配置里不能再有那条代理
        var cleared = holder.core.withDeadlineAfter(10, TimeUnit.SECONDS)
                .updateLauncherSettings(org.dendrite.proto.v1.UpdateLauncherSettingsRequest.newBuilder()
                        .setHttpProxy("").build());
        String afterClear = Files.isRegularFile(configFile)
                ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        if (cleared.getHttpProxy().isBlank() && !afterClear.contains("socks5://127.0.0.1:1080")) {
            System.out.println("    [PASS] 清空代理后配置文件里不再有该值");
        } else {
            System.out.println("    [FAIL] 清空代理失败："
                    + redact(cleared.getHttpProxy()) + " / 文件仍含旧值="
                    + afterClear.contains("socks5://127.0.0.1:1080"));
            failures++;
        }

        // 4) 新实例默认值：越界值必须被收敛，且收敛结果要真的落盘
        var beforeDefaults = holder.core.withDeadlineAfter(10, TimeUnit.SECONDS)
                .getInstanceDefaults(Empty.getDefaultInstance());
        if (beforeDefaults.getMaxMemoryMb() < 256 || beforeDefaults.getWindowWidth() < 320) {
            System.out.printf("    [FAIL] 默认值本身不可用：%d MB / %dx%d%n",
                    beforeDefaults.getMaxMemoryMb(),
                    beforeDefaults.getWindowWidth(), beforeDefaults.getWindowHeight());
            failures++;
        }
        var clamped = holder.core.withDeadlineAfter(10, TimeUnit.SECONDS)
                .updateInstanceDefaults(org.dendrite.proto.v1.UpdateInstanceDefaultsRequest.newBuilder()
                        .setMaxMemoryMb(10)              // 低于下限
                        .setIsolation("shared")
                        .setWindowWidth(10)              // 低于下限
                        .setWindowHeight(99999)          // 高于上限
                        .addExtraJvmArgs("  -XX:+UseG1GC  ")
                        .addExtraJvmArgs("   ")          // 空行应被丢掉
                        .build());
        boolean clampedOk = clamped.getMaxMemoryMb() == 256
                && clamped.getWindowWidth() == 320
                && clamped.getWindowHeight() == 7680
                && "shared".equals(clamped.getIsolation())
                && clamped.getExtraJvmArgsCount() == 1
                && "-XX:+UseG1GC".equals(clamped.getExtraJvmArgs(0));
        String configAfterDefaults = Files.isRegularFile(configFile)
                ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        boolean persisted = configAfterDefaults.contains("\"defaultMaxMemoryMb\": 256")
                && configAfterDefaults.contains("\"defaultIsolation\": \"shared\"");
        if (clampedOk && persisted) {
            System.out.printf("    [PASS] 新实例默认值越界收敛并落盘（%d MB / %dx%d / %s / 参数 %d 条）%n",
                    clamped.getMaxMemoryMb(), clamped.getWindowWidth(), clamped.getWindowHeight(),
                    clamped.getIsolation(), clamped.getExtraJvmArgsCount());
        } else {
            System.out.printf("    [FAIL] 默认值收敛或落盘异常：收敛=%s 落盘=%s（%d MB / %dx%d）%n",
                    clampedOk, persisted, clamped.getMaxMemoryMb(),
                    clamped.getWindowWidth(), clamped.getWindowHeight());
            failures++;
        }
        // 恢复原值，别把临时目录以外的行为搞脏（这里虽然是临时目录，仍保持可复用）
        holder.core.withDeadlineAfter(10, TimeUnit.SECONDS)
                .updateInstanceDefaults(toUpdateDefaultsRequest(beforeDefaults));

        // 5) 多游戏目录：清单 → 添加 → 拒绝移除生效目录 → 切换（需重启）
        var dirs = holder.core.withDeadlineAfter(10, TimeUnit.SECONDS)
                .listGameDirectories(Empty.getDefaultInstance());
        long activeCount = dirs.getDirectoriesList().stream()
                .filter(org.dendrite.proto.v1.GameDirectoryEntry::getIsActive).count();
        boolean platformListed = dirs.getDirectoriesList().stream()
                .anyMatch(org.dendrite.proto.v1.GameDirectoryEntry::getIsPlatformDefault);
        if (activeCount == 1 && platformListed && !dirs.getActivePath().isBlank()) {
            System.out.printf("    [PASS] 游戏目录清单：%d 条，生效 %s（平台默认已列出）%n",
                    dirs.getDirectoriesCount(), redact(dirs.getActivePath()));
        } else {
            System.out.printf("    [FAIL] 目录清单异常：%d 条，生效标记 %d 个，平台默认列出=%s%n",
                    dirs.getDirectoriesCount(), activeCount, platformListed);
            failures++;
        }

        Path extraDir = home.resolve("extra-game-dir");
        Files.createDirectories(extraDir.resolve("versions").resolve("9.9.9"));
        Files.writeString(extraDir.resolve("versions").resolve("9.9.9").resolve("9.9.9.json"),
                "{\"id\":\"9.9.9\"}", StandardCharsets.UTF_8);
        var added = holder.core.withDeadlineAfter(10, TimeUnit.SECONDS).addGameDirectory(
                org.dendrite.proto.v1.AddGameDirectoryRequest.newBuilder()
                        .setPath(extraDir.toString()).build());
        boolean extraListed = added.getDirectoriesList().stream()
                .anyMatch(entry -> entry.getPath().equals(
                        extraDir.toAbsolutePath().normalize().toString())
                        && entry.getVersionCount() == 1);
        if (extraListed) {
            System.out.println("    [PASS] 已登记新目录，且版本数按真实目录统计（1 个）");
        } else {
            System.out.println("    [FAIL] 新登记目录没出现在清单里或版本数不对：" + added);
            failures++;
        }

        try {
            holder.core.withDeadlineAfter(10, TimeUnit.SECONDS).removeGameDirectory(
                    org.dendrite.proto.v1.RemoveGameDirectoryRequest.newBuilder()
                            .setPath(dirs.getActivePath()).build());
            System.out.println("    [FAIL] 竟然允许移除当前生效的游戏目录");
            failures++;
        } catch (io.grpc.StatusRuntimeException e) {
            boolean ok = e.getStatus().getCode() == io.grpc.Status.Code.FAILED_PRECONDITION
                    && String.valueOf(e.getStatus().getDescription()).contains("当前生效");
            System.out.printf("    %s 移除生效目录被拒绝：%s%n", ok ? "[PASS]" : "[FAIL]",
                    redact(String.valueOf(e.getStatus().getDescription())));
            if (!ok) {
                failures++;
            }
        }

        String originalActive = dirs.getActivePath();
        var switchedDirs = holder.core.withDeadlineAfter(10, TimeUnit.SECONDS).setActiveGameDirectory(
                org.dendrite.proto.v1.SetActiveGameDirectoryRequest.newBuilder()
                        .setPath(extraDir.toString()).build());
        String configAfterSwitch = Files.isRegularFile(configFile)
                ? Files.readString(configFile, StandardCharsets.UTF_8) : "";
        boolean switchedOk = switchedDirs.getRestartRequired()
                && extraDir.toAbsolutePath().normalize().toString().equals(switchedDirs.getActivePath())
                && configAfterSwitch.contains("extra-game-dir");
        if (switchedOk) {
            System.out.println("    [PASS] 切换目录已落盘并要求重启（restart_required=true）");
        } else {
            System.out.println("    [FAIL] 切换目录异常：restart_required="
                    + switchedDirs.getRestartRequired() + " active=" + switchedDirs.getActivePath()
                    + " 落盘=" + configAfterSwitch.contains("extra-game-dir"));
            failures++;
        }
        // 切回原目录（Core 此处不重启，配置回到原来的值即可）
        holder.core.withDeadlineAfter(10, TimeUnit.SECONDS).setActiveGameDirectory(
                org.dendrite.proto.v1.SetActiveGameDirectoryRequest.newBuilder()
                        .setPath(originalActive).build());
        return failures;
    }

    private static JsonObject readInstalledVersion(Path home, String versionId) throws Exception {        if (versionId == null || !versionId.matches("[A-Za-z0-9][A-Za-z0-9._+\\-]*")) {
            throw new IllegalArgumentException("必须指定有效的已安装版本 ID");
        }
        Path json = home.resolve("minecraft/versions").resolve(versionId).resolve(versionId + ".json");
        if (!Files.isRegularFile(json)) {
            throw new IllegalArgumentException("版本 JSON 未安装：" + json);
        }
        JsonObject version = JsonParser.parseString(Files.readString(json, StandardCharsets.UTF_8))
                .getAsJsonObject();
        if (!version.has("id") || !versionId.equals(version.get("id").getAsString())) {
            throw new IllegalArgumentException("版本 JSON 的 id 与安装汇总或指定版本不一致：" + json);
        }
        return version;
    }

    private static LoaderKind inferInstalledLoader(Path home, String versionId) throws Exception {
        JsonObject version = readInstalledVersion(home, versionId);
        List<String> libraries = new ArrayList<>();
        if (version.has("libraries")) {
            for (var library : version.getAsJsonArray("libraries")) {
                libraries.add(library.getAsJsonObject().get("name").getAsString());
            }
        }
        if (libraries.stream().anyMatch(name -> name.startsWith("net.neoforged:neoforge:")
                || name.startsWith("net.neoforged:fml") || name.startsWith("net.neoforged.fancymodloader:"))) {
            return LoaderKind.LOADER_KIND_NEOFORGE;
        }
        if (libraries.stream().anyMatch(name -> name.startsWith("net.minecraftforge:forge:")
                || name.startsWith("net.minecraftforge:fmlloader:"))) {
            return LoaderKind.LOADER_KIND_FORGE;
        }
        if (libraries.stream().anyMatch(name -> name.startsWith("org.quiltmc:quilt-loader:"))) {
            return LoaderKind.LOADER_KIND_QUILT;
        }
        if (libraries.stream().anyMatch(name -> name.startsWith("net.fabricmc:fabric-loader:"))) {
            return LoaderKind.LOADER_KIND_FABRIC;
        }
        if (version.has("mainClass")
                && "net.minecraft.client.main.Main".equals(version.get("mainClass").getAsString())) {
            return LoaderKind.LOADER_KIND_VANILLA;
        }
        // 考古版本（2009～2011）：主类是旧式 launchwrapper（Classic/Infdev/Alpha/Beta）
        // 或 RubyDung（Pre-Classic），它们仍然属于原版，只是启动入口不同。
        if (version.has("mainClass")) {
            String mainClass = version.get("mainClass").getAsString();
            if (mainClass.endsWith("launchwrapper.Launch") || mainClass.startsWith("com.mojang.rubydung.")) {
                return LoaderKind.LOADER_KIND_VANILLA;
            }
        }
        throw new IllegalArgumentException("无法从已安装版本 JSON 推断加载器：" + versionId);
    }

    private static String redact(String text) {
        String safe = smokeToken.isEmpty() ? text : text.replace(smokeToken, "[已隐藏令牌]");
        return safe.replaceAll("(?i)((?:--)?(?:access[_-]?token|client[_-]?token|dendrite-token|token)"
                + "[\\\"']?\\s*(?:[=:]\\s*|\\s+)[\\\"']?)[^\\s\\\"',}\\]]+", "$1[已隐藏令牌]");
    }

    private static Process spawnCore(Path home) throws Exception {
        String javaHome = System.getProperty("java.home");
        String javaBin = javaHome + java.io.File.separator + "bin" + java.io.File.separator
                + (System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java");
        String classpath = System.getProperty("java.class.path");

        List<String> command = new ArrayList<>(List.of(javaBin, "-cp", classpath,
                "org.dendrite.core.CoreMain"));

        ProcessBuilder builder = new ProcessBuilder(command);
        // 配置目录
        builder.environment().put("DENDRITE_HOME", home.toString());
        if (System.getenv("DENDRITE_LAUNCH_ID") == null) {
            builder.environment().remove("DENDRITE_LAUNCH_ID");
        }
        // 游戏目录：必须显式隔离到临时目录，否则冒烟会写进用户真实的
        // %APPDATA%\.minecraft，污染玩家现有存档与版本库。
        builder.environment().put("DENDRITE_GAME_DIR", home.resolve("minecraft").toString());
        // 不传 TOKEN，让 Core 自动生成并通过握手行回传（验证那条路径）
        builder.environment().remove("DENDRITE_CORE_TOKEN");
        builder.environment().remove("DENDRITE_CORE_PORT");
        // 看门狗：让 Core 盯着本进程，本进程消失时 Core 应自杀
        builder.environment().put("DENDRITE_PARENT_PID", String.valueOf(ProcessHandle.current().pid()));
        builder.redirectErrorStream(false);
        return builder.start();
    }

    private static JsonObject readHandshake(Process core) throws Exception {
        BufferedReader stdout = new BufferedReader(
                new InputStreamReader(core.getInputStream(), StandardCharsets.UTF_8));
        // stderr 另起线程转发，避免管道写满阻塞
        Thread.ofVirtual().name("core-stderr").start(() -> {
            try (BufferedReader err = new BufferedReader(
                    new InputStreamReader(core.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = err.readLine()) != null) {
                    System.out.println("[core] " + redact(line));
                }
            } catch (Exception ignored) {
                // 进程结束时正常退出
            }
        });

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (System.nanoTime() < deadline) {
            String line = stdout.readLine();
            if (line == null) {
                throw new IllegalStateException("Core 进程在握手前就退出了，退出码=" + core.exitValue());
            }
            if (line.startsWith(HANDSHAKE_PREFIX)) {
                JsonObject handshake = JsonParser.parseString(line.substring(HANDSHAKE_PREFIX.length()))
                        .getAsJsonObject();
                smokeToken = handshake.get("token").getAsString();
                // 握手原文含完整令牌，不能写入控制台或冒烟日志。
                return handshake;
            }
            System.out.println("[core] " + redact(line));
        }
        throw new IllegalStateException("等待 Core 握手超时");
    }

    private static int runCrashCase(ChannelHolder holder, String label, String log, int exitCode,
                                    String expectedRuleId, String expectedTitleFragment) {
        CrashAnalysisResponse response = holder.crash.analyzeCrash(CrashRequest.newBuilder()
                .setLogText(log)
                .setExitCode(exitCode)
                .setMinecraftVersion("1.20.1")
                .setMaxLogBytes(4 * 1024 * 1024)
                .setIncludeEvidence(true)
                .build());

        System.out.printf("    primary=%s  findings=%d  耗时=%dms  engine=%s%n",
                response.getPrimaryRuleId(), response.getFindingsCount(),
                response.getElapsedMs(), response.getEngineVersion());

        int failures = 0;
        if (!expectedRuleId.equals(response.getPrimaryRuleId())) {
            System.out.printf("    [FAIL] 期望 primary=%s，实际=%s%n", expectedRuleId, response.getPrimaryRuleId());
            failures++;
        }

        for (CrashFinding finding : response.getFindingsList()) {
            System.out.printf("    · [%s/%s] %s（置信度 %.2f）%n",
                    finding.getSeverity().name().replace("ADVICE_SEVERITY_", ""),
                    finding.getCategory().name().replace("CRASH_CATEGORY_", ""),
                    finding.getTitle(), finding.getConfidence());
            System.out.println("      路径: " + String.join(" → ", finding.getDecisionPathList()));
            System.out.println("      建议: " + finding.getAdvice());
            if (finding.getEvidenceCount() > 0) {
                System.out.printf("      证据: 第 %d 行 | %s%n",
                        finding.getEvidence(0).getLineNumber(),
                        redact(finding.getEvidence(0).getExcerpt()));
            }
            if (!finding.getActionsList().isEmpty()) {
                System.out.println("      可执行: " + finding.getActionsList());
            }
        }

        if (!response.getFindingsList().stream().anyMatch(f -> f.getTitle().contains(expectedTitleFragment))) {
            System.out.printf("    [FAIL] 没有找到包含「%s」的结论%n", expectedTitleFragment);
            failures++;
        }
        if (failures == 0) {
            System.out.println("    [PASS] " + label);
        }
        return failures;
    }

    /** 验证 InstallLoader 的流式进度与落盘结果。 */
    private static int runInstallCase(ChannelHolder holder, Path home) throws Exception {
        Path gameDir = home.resolve("minecraft");
        var request = org.dendrite.proto.v1.LoaderRequest.newBuilder()
                .setTaskId("smoke-install-fabric")
                .setMinecraftVersion("1.20.1")
                .setLoader(org.dendrite.proto.v1.LoaderKind.LOADER_KIND_FABRIC)
                .build();

        var iterator = holder.install.installLoader(request);

        int frames = 0;
        int transferFrames = 0;
        long lastSequence = 0;
        boolean sequenceMonotonic = true;
        String currentStage = "";
        String versionId = null;
        String loaderVersion = null;
        long reportedBytes = 0;
        int lastPercentShown = -10;

        while (iterator.hasNext()) {
            org.dendrite.proto.v1.InstallProgress progress = iterator.next();
            frames++;

            if (progress.getSequence() <= lastSequence) {
                sequenceMonotonic = false;
            }
            lastSequence = progress.getSequence();

            String stage = progress.getStage().name().replace("INSTALL_STAGE_", "");
            if (!stage.equals(currentStage)) {
                currentStage = stage;
                System.out.printf("    [%s] %s%n", stage, progress.getMessage());
            }

            if (progress.hasTransfer()) {
                transferFrames++;
                int percent = progress.getTransfer().getFilesCompleted() * 100
                        / Math.max(1, progress.getTransfer().getFilesTotal());
                if (percent >= lastPercentShown + 20) {
                    lastPercentShown = percent;
                    System.out.printf("        %d%% · %s · %.1f MiB/s%n",
                            percent, progress.getTransfer().getCurrentFile(),
                            progress.getTransfer().getBytesPerSecond() / 1024.0 / 1024.0);
                }
            }

            if (progress.hasSummary()) {
                versionId = progress.getSummary().getInstalledVersionId();
                loaderVersion = progress.getSummary().getLoaderVersion();
                reportedBytes = progress.getSummary().getTotalDownloadedBytes();
            }

            if (progress.hasError()) {
                System.out.printf("    [FAIL] 安装失败：%s%n", progress.getError().getMessage());
                return 1;
            }
        }

        int failures = 0;
        System.out.printf("    共收到 %d 帧（其中传输进度 %d 帧），sequence 单调递增=%s%n",
                frames, transferFrames, sequenceMonotonic);
        if (!sequenceMonotonic) {
            System.out.println("    [FAIL] sequence 必须严格单调递增");
            failures++;
        }
        if (transferFrames == 0) {
            // 复用目录时所有文件已经在缓存里，本来就不会有传输帧
            boolean reused = System.getenv("DENDRITE_SMOKE_DIR") != null;
            System.out.println(reused
                    ? "    [INFO] 复用目录，文件已在缓存中，没有传输帧属正常"
                    : "    [FAIL] 没有收到任何传输进度帧");
            if (!reused) {
                failures++;
            }
        }
        if (versionId == null) {
            System.out.println("    [FAIL] 没有收到安装汇总");
            return failures + 1;
        }

        // 落盘校验：版本 JSON 与库文件必须真实存在
        Path versionJson = gameDir.resolve("versions").resolve(versionId).resolve(versionId + ".json");
        boolean jsonExists = Files.isRegularFile(versionJson);
        long libraryCount = Files.isDirectory(gameDir.resolve("libraries"))
                ? Files.walk(gameDir.resolve("libraries")).filter(Files::isRegularFile).count()
                : 0;

        System.out.printf("    版本配置: %s (%s)%n", versionJson.getFileName(), jsonExists ? "存在" : "缺失");
        System.out.printf("    库文件: %d 个，汇总下载量 %.2f MiB%n", libraryCount, reportedBytes / 1024.0 / 1024.0);

        if (!jsonExists) {
            System.out.println("    [FAIL] 版本 JSON 未落盘");
            failures++;
        }
        if (libraryCount == 0) {
            System.out.println("    [FAIL] 没有任何库文件被下载");
            failures++;
        }
        if (failures == 0) {
            System.out.printf("    [PASS] Fabric Loader %s 安装完成%n", loaderVersion);
        }
        lastFabricVersionId = versionId;
        return failures;
    }

    /** 步骤 8 安装出的 Fabric 版本目录名，后续内容安装要绑到它上面。 */
    private static volatile String lastFabricVersionId;

    /** 步骤 11 建立的实例 ID，步骤 12（CurseForge）复用同一个实例。 */
    private static volatile String lastInstanceId;

    /**
     * 把「读到的默认值」转成「写入请求」，用于测试结束后恢复现场。
     *
     * <p>注意不能直接把 {@code InstanceDefaults} 当请求用：写入请求是另一个消息
     * （多一个 {@code clear_java_path}），这样「空串 = 保持现状」与「显式恢复自动选择」
     * 才能区分开。
     */
    private static org.dendrite.proto.v1.UpdateInstanceDefaultsRequest toUpdateDefaultsRequest(
            org.dendrite.proto.v1.InstanceDefaults defaults) {
        return org.dendrite.proto.v1.UpdateInstanceDefaultsRequest.newBuilder()
                .setMaxMemoryMb(defaults.getMaxMemoryMb())
                .setIsolation(defaults.getIsolation())
                .setWindowWidth(defaults.getWindowWidth())
                .setWindowHeight(defaults.getWindowHeight())
                .addAllExtraJvmArgs(defaults.getExtraJvmArgsList())
                .addAllExtraGameArgs(defaults.getExtraGameArgsList())
                .setJavaPath(defaults.getJavaPath())
                .build();
    }

    /**
     * 验证 ContentService：Modrinth 搜索 → 版本列表 → 建立实例 → 真实下载并安装一个模组。
     *
     * <p>这是跨语言全链路的收口用例：Rust UI 调用的正是这几个 RPC，
     * 而模组落盘位置、SHA1 校验、依赖解析都在这一条路径上。
     */
    private static int runContentCase(ChannelHolder holder, Path home) throws Exception {
        Path gameDir = home.resolve("minecraft");
        int failures = 0;

        // ---- 1) 搜索 ----
        var search = holder.content.searchMods(org.dendrite.proto.v1.SearchModsRequest.newBuilder()
                .setQuery("sodium")
                .setSource(org.dendrite.proto.v1.ContentSource.CONTENT_SOURCE_MODRINTH)
                .setGameVersion("1.20.1")
                .setLoader(org.dendrite.proto.v1.LoaderKind.LOADER_KIND_FABRIC)
                .setProjectType("mod")
                .setSort(org.dendrite.proto.v1.ModSortBy.MOD_SORT_BY_DOWNLOADS)
                .setLimit(10)
                .setOffset(0)
                .build());

        System.out.printf("    搜索命中 %d 个项目，返回 %d 个%n",
                search.getTotalHits(), search.getProjectsCount());
        if (search.getProjectsCount() == 0) {
            System.out.println("    [FAIL] Modrinth 搜索没有返回任何项目");
            return 1;
        }

        org.dendrite.proto.v1.ModProject project = search.getProjectsList().stream()
                .filter(p -> "sodium".equals(p.getSlug()))
                .findFirst()
                .orElse(search.getProjectsList().get(0));
        System.out.printf("    选中：%s (%s)，下载量 %d%n",
                project.getTitle(), project.getSlug(), project.getDownloadCount());
        if (project.getProjectId().isBlank()) {
            System.out.println("    [FAIL] 项目缺少 project_id");
            failures++;
        }

        // ---- 2) 分页：第二页不能与第一页完全相同 ----
        if (search.getHasMore()) {
            var page2 = holder.content.searchMods(org.dendrite.proto.v1.SearchModsRequest.newBuilder()
                    .setQuery("sodium")
                    .setSource(org.dendrite.proto.v1.ContentSource.CONTENT_SOURCE_MODRINTH)
                    .setGameVersion("1.20.1")
                    .setLoader(org.dendrite.proto.v1.LoaderKind.LOADER_KIND_FABRIC)
                    .setProjectType("mod")
                    .setSort(org.dendrite.proto.v1.ModSortBy.MOD_SORT_BY_DOWNLOADS)
                    .setLimit(10)
                    .setOffset(10)
                    .build());
            boolean overlap = !page2.getProjectsList().isEmpty()
                    && page2.getProjects(0).getProjectId()
                            .equals(search.getProjects(0).getProjectId());
            System.out.printf("    分页 offset=10 → %d 个，与首页重叠=%s%n",
                    page2.getProjectsCount(), overlap);
            if (overlap) {
                System.out.println("    [FAIL] 分页没有生效（offset 参数被忽略）");
                failures++;
            }
        }

        // ---- 3) 版本列表 ----
        var versions = holder.content.listModVersions(
                org.dendrite.proto.v1.ListModVersionsRequest.newBuilder()
                        .setSource(org.dendrite.proto.v1.ContentSource.CONTENT_SOURCE_MODRINTH)
                        .setProjectId(project.getProjectId())
                        .setGameVersion("1.20.1")
                        .setLoader(org.dendrite.proto.v1.LoaderKind.LOADER_KIND_FABRIC)
                        .setLimit(10)
                        .build());

        if (versions.getVersionsCount() == 0) {
            System.out.println("    [FAIL] 没有拿到任何兼容版本");
            return failures + 1;
        }
        var version = versions.getVersions(0);
        System.out.printf("    版本：%s（%d 个文件，%d 条依赖）%n",
                version.getVersionNumber(), version.getFilesCount(),
                version.getDependenciesCount());
        if (version.getFilesCount() == 0) {
            System.out.println("    [FAIL] 版本没有任何文件");
            return failures + 1;
        }
        var primaryFile = version.getFilesList().stream()
                .filter(org.dendrite.proto.v1.ModFile::getIsPrimary)
                .findFirst()
                .orElse(version.getFiles(0));
        String expectedSha1 = primaryFile.getSha1();

        // ---- 4) 建实例（绑定步骤 8 装好的 Fabric 版本）----
        String versionId = lastFabricVersionId;
        if (versionId == null || versionId.isBlank()) {
            System.out.println("    [FAIL] 步骤 8 未产出 Fabric 版本，无法验证模组安装");
            return failures + 1;
        }
        var instance = holder.instance.createInstance(
                org.dendrite.proto.v1.CreateInstanceRequest.newBuilder()
                        .setName("smoke-content")
                        .setGameVersion(versionId)
                        .setLoader(org.dendrite.proto.v1.LoaderKind.LOADER_KIND_FABRIC)
                        .setIsolation(org.dendrite.proto.v1.InstanceIsolationMode
                                .INSTANCE_ISOLATION_MODE_ISOLATED)
                        .setInstallNow(false)
                        .build());
        System.out.printf("    实例已建立：%s (%s)%n",
                instance.getName(), instance.getInstanceId());
        lastInstanceId = instance.getInstanceId();

        // ---- 5) 预览模式不能写盘 ----
        var dryRun = holder.content.installMod(org.dendrite.proto.v1.InstallModRequest.newBuilder()
                .setTaskId("smoke-mod-dryrun")
                .setInstanceId(instance.getInstanceId())
                .setSource(org.dendrite.proto.v1.ContentSource.CONTENT_SOURCE_MODRINTH)
                .setProjectId(project.getProjectId())
                .setVersionId(version.getVersionId())
                .setResolveDependencies(true)
                .setDryRun(true)
                .build());
        org.dendrite.proto.v1.InstallProgress drySummary = null;
        while (dryRun.hasNext()) {
            var frame = dryRun.next();
            if (frame.hasError()) {
                System.out.printf("    [FAIL] 预览失败：%s%n", frame.getError().getMessage());
                return failures + 1;
            }
            if (frame.hasSummary()) {
                drySummary = frame;
            }
        }
        if (drySummary == null) {
            System.out.println("    [FAIL] 预览没有回传汇总");
            failures++;
        }

        // ---- 6) 真装 ----
        var install = holder.content.installMod(org.dendrite.proto.v1.InstallModRequest.newBuilder()
                .setTaskId("smoke-mod-install")
                .setInstanceId(instance.getInstanceId())
                .setSource(org.dendrite.proto.v1.ContentSource.CONTENT_SOURCE_MODRINTH)
                .setProjectId(project.getProjectId())
                .setVersionId(version.getVersionId())
                .setResolveDependencies(true)
                .setDryRun(false)
                .build());

        int frames = 0;
        long lastSequence = 0;
        boolean monotonic = true;
        org.dendrite.proto.v1.InstallSummary summary = null;
        while (install.hasNext()) {
            var frame = install.next();
            frames++;
            if (frame.getSequence() <= lastSequence) {
                monotonic = false;
            }
            lastSequence = frame.getSequence();
            if (frame.hasTransfer()) {
                System.out.printf("        下载 %s · %.0f%% · %.1f MiB/s%n",
                        frame.getTransfer().getCurrentFile(),
                        frame.getTransfer().getBytesTotal() > 0
                                ? frame.getTransfer().getBytesReceived() * 100.0
                                        / frame.getTransfer().getBytesTotal()
                                : 0.0,
                        frame.getTransfer().getBytesPerSecond() / 1024.0 / 1024.0);
            }
            if (frame.hasError()) {
                System.out.printf("    [FAIL] 安装失败：%s%n", frame.getError().getMessage());
                return failures + 1;
            }
            if (frame.hasSummary()) {
                summary = frame.getSummary();
            }
        }

        System.out.printf("    共 %d 帧，sequence 单调递增=%s%n", frames, monotonic);
        if (!monotonic) {
            System.out.println("    [FAIL] sequence 必须严格单调递增");
            failures++;
        }
        if (summary == null) {
            System.out.println("    [FAIL] 安装没有回传汇总");
            return failures + 1;
        }

        // ---- 7) 落盘与校验 ----
        Path modsDir = gameDir.resolve("versions").resolve(versionId).resolve("mods");
        long jarCount = Files.isDirectory(modsDir)
                ? Files.walk(modsDir).filter(Files::isRegularFile).count()
                : 0;
        System.out.printf("    mods 目录：%s（%d 个文件，汇总 %.2f MiB）%n",
                modsDir, jarCount, summary.getTotalDownloadedBytes() / 1024.0 / 1024.0);

        if (jarCount == 0) {
            System.out.println("    [FAIL] mods 目录里没有落盘任何文件");
            failures++;
        } else if (!expectedSha1.isBlank()) {
            String actual = sha1Of(modsDir.resolve(primaryFile.getFileName()));
            System.out.printf("    SHA1 校验：期望 %s… / 实际 %s…%n",
                    expectedSha1.substring(0, 8),
                    actual.isBlank() ? "(文件不存在)" : actual.substring(0, 8));
            if (!expectedSha1.equalsIgnoreCase(actual)) {
                System.out.println("    [FAIL] 主文件 SHA1 不匹配");
                failures++;
            }
        }

        if (failures == 0) {
            System.out.println("    [PASS] 模组搜索与安装全链路通过");
        }
        return failures;
    }

    /**
     * 验证 CurseForge 源：搜索 → 文件列表 → 真实下载 → SHA1 与 CurseForge 上报值比对。
     *
     * <p>重点验证两件容易出错的事：
     * <ol>
     *   <li>没有 API Key 时走**免 Key 镜像**仍然可用（开箱即用）；</li>
     *   <li>{@code downloadUrl} 指向 CurseForge 公开 CDN（{@code edge.forgecdn.net}），
     *       下载下来的字节必须与接口给的 SHA1 一致。</li>
     * </ol>
     */
    private static int runCurseForgeCase(ChannelHolder holder, Path home) throws Exception {
        Path gameDir = home.resolve("minecraft");
        int failures = 0;

        var search = holder.content.searchMods(org.dendrite.proto.v1.SearchModsRequest.newBuilder()
                .setQuery("sodium")
                .setSource(org.dendrite.proto.v1.ContentSource.CONTENT_SOURCE_CURSEFORGE)
                .setGameVersion("1.20.1")
                .setLoader(org.dendrite.proto.v1.LoaderKind.LOADER_KIND_FABRIC)
                .setProjectType("mod")
                .setSort(org.dendrite.proto.v1.ModSortBy.MOD_SORT_BY_DOWNLOADS)
                .setLimit(10)
                .setOffset(0)
                .build());

        System.out.printf("    搜索命中 %d 个项目，返回 %d 个%n",
                search.getTotalHits(), search.getProjectsCount());
        if (search.getProjectsCount() == 0) {
            System.out.println("    [FAIL] CurseForge 搜索没有返回任何项目");
            return 1;
        }

        org.dendrite.proto.v1.ModProject project = search.getProjectsList().stream()
                .filter(p -> "sodium".equals(p.getSlug()))
                .findFirst()
                .orElse(search.getProjectsList().get(0));
        System.out.printf("    选中：%s（id=%s，下载 %d）来源=%s%n",
                project.getTitle(), project.getProjectId(), project.getDownloadCount(),
                project.getSource());
        if (project.getSource() != org.dendrite.proto.v1.ContentSource.CONTENT_SOURCE_CURSEFORGE) {
            System.out.println("    [FAIL] 返回项目的 source 不是 CURSEFORGE");
            failures++;
        }

        var versions = holder.content.listModVersions(
                org.dendrite.proto.v1.ListModVersionsRequest.newBuilder()
                        .setSource(org.dendrite.proto.v1.ContentSource.CONTENT_SOURCE_CURSEFORGE)
                        .setProjectId(project.getProjectId())
                        .setGameVersion("1.20.1")
                        .setLoader(org.dendrite.proto.v1.LoaderKind.LOADER_KIND_FABRIC)
                        .setLimit(10)
                        .build());
        if (versions.getVersionsCount() == 0) {
            System.out.println("    [FAIL] CurseForge 没有返回兼容文件");
            return failures + 1;
        }
        var version = versions.getVersions(0);
        var cfFile = version.getFiles(0);
        System.out.printf("    文件：%s（%d 字节，加载器 %s）%n",
                cfFile.getFileName(), cfFile.getSizeBytes(), version.getLoadersList());
        if (!cfFile.getUrl().contains("forgecdn.net")) {
            System.out.printf("    [WARN] 下载地址不是 forgecdn CDN：%s%n", cfFile.getUrl());
        }

        String instanceId = lastInstanceId;
        if (instanceId == null || instanceId.isBlank()) {
            System.out.println("    [FAIL] 前置步骤没有产出实例，无法验证安装");
            return failures + 1;
        }

        var install = holder.content.installMod(org.dendrite.proto.v1.InstallModRequest.newBuilder()
                .setTaskId("smoke-cf-install")
                .setInstanceId(instanceId)
                .setSource(org.dendrite.proto.v1.ContentSource.CONTENT_SOURCE_CURSEFORGE)
                .setProjectId(project.getProjectId())
                .setVersionId(version.getVersionId())
                .setResolveDependencies(true)
                .setDryRun(false)
                .build());

        int frames = 0;
        long lastSequence = 0;
        boolean monotonic = true;
        org.dendrite.proto.v1.InstallSummary summary = null;
        while (install.hasNext()) {
            var frame = install.next();
            frames++;
            if (frame.getSequence() <= lastSequence) {
                monotonic = false;
            }
            lastSequence = frame.getSequence();
            if (frame.hasTransfer()) {
                System.out.printf("        下载 %s（%d/%d）%n",
                        frame.getTransfer().getCurrentFile(),
                        frame.getTransfer().getFilesCompleted() + 1,
                        frame.getTransfer().getFilesTotal());
            }
            if (frame.hasError()) {
                System.out.printf("    [FAIL] 安装失败：%s%n", frame.getError().getMessage());
                return failures + 1;
            }
            if (frame.hasSummary()) {
                summary = frame.getSummary();
            }
        }

        System.out.printf("    共 %d 帧，sequence 单调递增=%s%n", frames, monotonic);
        if (!monotonic) {
            System.out.println("    [FAIL] sequence 必须严格单调递增");
            failures++;
        }
        if (summary == null) {
            System.out.println("    [FAIL] 安装没有回传汇总");
            return failures + 1;
        }

        Path jar = gameDir.resolve("versions").resolve(lastFabricVersionId)
                .resolve("mods").resolve(cfFile.getFileName());
        String actual = sha1Of(jar);
        System.out.printf("    落盘：%s（%s）%n", jar.getFileName(),
                actual.isBlank() ? "缺失" : "存在");
        System.out.printf("    SHA1（CurseForge 上报）= %.8s… / 实际 = %.8s…%n",
                cfFile.getSha1(), actual);
        if (actual.isBlank()) {
            System.out.println("    [FAIL] 文件未落盘");
            failures++;
        } else if (!cfFile.getSha1().equalsIgnoreCase(actual)) {
            System.out.println("    [FAIL] SHA1 与 CurseForge 上报值不一致");
            failures++;
        }
        if (Files.size(jar) != cfFile.getSizeBytes()) {
            System.out.printf("    [FAIL] 大小不一致：接口 %d / 实际 %d%n",
                    cfFile.getSizeBytes(), Files.size(jar));
            failures++;
        }

        if (failures == 0) {
            System.out.println("    [PASS] CurseForge 搜索与安装全链路通过");
        }
        return failures;
    }

    /**
     * 验证 Quilt 加载器安装：与 Fabric 同构的第二条元数据链路。
     *
     * <p>重点验证三处差异真的被处理了：Quilt meta 没有 `stable` 字段（要靠版本号判断）、
     * 库校验和要读 maven 的 `.sha1` 旁文件、版本号排序不能按字符串比。
     */
    private static int runQuiltCase(ChannelHolder holder, Path home) throws Exception {
        Path gameDir = home.resolve("minecraft");
        var request = org.dendrite.proto.v1.LoaderRequest.newBuilder()
                .setTaskId("smoke-install-quilt")
                .setMinecraftVersion("1.20.1")
                .setLoader(org.dendrite.proto.v1.LoaderKind.LOADER_KIND_QUILT)
                .build();

        String versionId = null;
        String loaderVersion = null;
        int frames = 0;
        long lastSequence = 0;
        boolean monotonic = true;
        String printedFile = "";

        var iterator = holder.install.installLoader(request);
        while (iterator.hasNext()) {
            var progress = iterator.next();
            frames++;
            if (progress.getSequence() <= lastSequence) {
                monotonic = false;
            }
            lastSequence = progress.getSequence();
            if (progress.hasTransfer()) {
                // 每个文件会来很多帧，只在"换文件"时打一行，避免日志被刷屏
                String current = progress.getTransfer().getCurrentFile();
                if (!current.equals(printedFile)) {
                    printedFile = current;
                    System.out.printf("        下载 %s（%d/%d）%n", current,
                            progress.getTransfer().getFilesCompleted() + 1,
                            progress.getTransfer().getFilesTotal());
                }
            }
            if (progress.hasError()) {
                System.out.printf("    [FAIL] Quilt 安装失败：%s%n", progress.getError().getMessage());
                return 1;
            }
            if (progress.hasSummary()) {
                versionId = progress.getSummary().getInstalledVersionId();
                loaderVersion = progress.getSummary().getLoaderVersion();
            }
        }

        int failures = 0;
        System.out.printf("    共 %d 帧，sequence 单调=%s，版本 %s / loader %s%n",
                frames, monotonic, versionId, loaderVersion);
        if (!monotonic) {
            failures++;
            System.out.println("    [FAIL] sequence 必须单调递增");
        }
        if (versionId == null) {
            System.out.println("    [FAIL] 没有收到 Quilt 安装汇总");
            return failures + 1;
        }
        if (!versionId.startsWith("quilt-loader-")) {
            System.out.println("    [FAIL] 版本 ID 不像 Quilt：" + versionId);
            failures++;
        }
        Path versionJson = gameDir.resolve("versions").resolve(versionId)
                .resolve(versionId + ".json");
        if (!Files.isRegularFile(versionJson)) {
            System.out.println("    [FAIL] Quilt 版本 JSON 未落盘");
            failures++;
        } else {
            String text = Files.readString(versionJson, java.nio.charset.StandardCharsets.UTF_8);
            if (!text.contains("org.quiltmc.loader")) {
                System.out.println("    [FAIL] 版本 JSON 里没有 Quilt Loader 痕迹");
                failures++;
            }
        }
        lastQuiltVersionId = versionId;
        if (failures == 0) {
            System.out.println("    [PASS] Quilt Loader " + loaderVersion + " 安装完成");
        }
        return failures;
    }

    /** 第 13 步产出的 Quilt 版本目录名。 */
    private static volatile String lastQuiltVersionId;

    /**
     * 验证整合包导入：自己造一个 `.mrpack`，把这个格式的每个关键点都真实走一遍。
     *
     * <p>为什么自己造而不是下个真整合包：真整合包动辄几十 MB、几十个文件，
     * 失败时很难判断是"我们的解析错了"还是"某个文件下载失败"。
     * 这里用一个文件 + 一份 overrides，外加一条**路径穿越尝试**，
     * 断言点是确定的：文件落对了位置、穿越被挡住。
     */
    private static int runModpackCase(ChannelHolder holder, Path home) throws Exception {
        int failures = 0;
        Path gameDir = home.resolve("minecraft");

        // 取一个真实可下载的模组文件（复用前面已经验证过的 Modrinth 渠道）
        var versions = holder.content.listModVersions(
                org.dendrite.proto.v1.ListModVersionsRequest.newBuilder()
                        .setSource(org.dendrite.proto.v1.ContentSource.CONTENT_SOURCE_MODRINTH)
                        .setProjectId("AANobbMI")
                        .setGameVersion("1.20.1")
                        .setLoader(org.dendrite.proto.v1.LoaderKind.LOADER_KIND_FABRIC)
                        .setLimit(1)
                        .build());
        if (versions.getVersionsCount() == 0) {
            System.out.println("    [FAIL] 取不到模组文件，无法验证整合包");
            return 1;
        }
        var modFile = versions.getVersions(0).getFiles(0);

        String fabricVersionId = lastFabricVersionId == null ? "" : lastFabricVersionId;
        String loaderVersion = fabricVersionId.startsWith("fabric-loader-")
                ? fabricVersionId.substring("fabric-loader-".length(), fabricVersionId.indexOf('-', 14))
                : "";
        if (loaderVersion.isBlank()) {
            System.out.println("    [FAIL] 前面没有装成 Fabric，无法构造整合包索引");
            return 1;
        }

        String index = """
                {
                  "formatVersion": 1,
                  "game": "minecraft",
                  "versionId": "1.0.0",
                  "name": "冒烟整合包",
                  "summary": "冒烟测试用的最小整合包",
                  "files": [
                    {
                      "path": "mods/%s",
                      "hashes": { "sha1": "%s" },
                      "downloads": ["%s"],
                      "fileSize": %d
                    }
                  ],
                  "dependencies": { "minecraft": "1.20.1", "fabric-loader": "%s" }
                }
                """.formatted(modFile.getFileName(), modFile.getSha1(), modFile.getUrl(),
                modFile.getSizeBytes(), loaderVersion);

        Path pack = home.resolve("smoke-pack.mrpack");
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(pack))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("modrinth.index.json"));
            zip.write(index.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();

            zip.putNextEntry(new java.util.zip.ZipEntry("overrides/config/dendrite-smoke.txt"));
            zip.write("hello-from-modpack".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();

            // 路径穿越尝试：正经实现必须把它挡在实例目录之外
            zip.putNextEntry(new java.util.zip.ZipEntry("overrides/../../../dendrite-evil.txt"));
            zip.write("should-never-land".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        System.out.printf("    已生成测试整合包：%s（%d 字节）%n", pack.getFileName(), Files.size(pack));

        var request = org.dendrite.proto.v1.InstallModpackRequest.newBuilder()
                .setTaskId("smoke-modpack")
                .setModpackPath(pack.toString())
                .build();

        int frames = 0;
        long lastSequence = 0;
        boolean monotonic = true;
        org.dendrite.proto.v1.InstallSummary summary = null;
        var iterator = holder.install.installModpack(request);
        while (iterator.hasNext()) {
            var progress = iterator.next();
            frames++;
            if (progress.getSequence() <= lastSequence) {
                monotonic = false;
            }
            lastSequence = progress.getSequence();
            if (progress.hasTransfer()) {
                System.out.printf("        下载 %s%n", progress.getTransfer().getCurrentFile());
            }
            if (progress.hasError()) {
                System.out.printf("    [FAIL] 整合包导入失败：%s%n",
                        progress.getError().getMessage());
                return 1;
            }
            if (progress.hasSummary()) {
                summary = progress.getSummary();
            }
        }

        System.out.printf("    共 %d 帧，sequence 单调=%s%n", frames, monotonic);
        if (!monotonic) {
            failures++;
            System.out.println("    [FAIL] sequence 必须单调递增");
        }
        if (summary == null) {
            System.out.println("    [FAIL] 没有收到导入汇总");
            return failures + 1;
        }
        System.out.printf("    实例 %s / 版本 %s / 下载 %d 字节 / 警告 %d 条%n",
                summary.getInstanceId(), summary.getInstalledVersionId(),
                summary.getTotalDownloadedBytes(), summary.getWarningsCount());
        for (String warning : summary.getWarningsList()) {
            System.out.println("      警告：" + warning);
        }

        Path versionDir = gameDir.resolve("versions").resolve(summary.getInstalledVersionId());
        Path modJar = versionDir.resolve("mods").resolve(modFile.getFileName());
        Path configFile = versionDir.resolve("config").resolve("dendrite-smoke.txt");
        Path outside = gameDir.resolve("dendrite-evil.txt");

        System.out.printf("    模组落盘 %s：%s%n", modJar.getFileName(),
                Files.isRegularFile(modJar) ? "存在" : "缺失");
        System.out.printf("    overrides 配置：%s%n", Files.isRegularFile(configFile) ? "存在" : "缺失");
        System.out.printf("    穿越文件是否被挡在实例外：%s%n",
                Files.exists(outside) ? "未挡住（严重）" : "已挡住");

        if (!Files.isRegularFile(modJar)) {
            System.out.println("    [FAIL] 整合包声明的模组没有落盘");
            failures++;
        } else {
            String actual = sha1Of(modJar);
            if (!actual.equalsIgnoreCase(modFile.getSha1())) {
                System.out.println("    [FAIL] 模组 SHA1 与索引不一致");
                failures++;
            }
        }
        if (!Files.isRegularFile(configFile)) {
            System.out.println("    [FAIL] overrides 没有铺开");
            failures++;
        }
        if (Files.exists(outside)) {
            System.out.println("    [FAIL] 路径穿越生效了：文件被写到实例目录之外");
            failures++;
        }

        if (failures == 0) {
            System.out.println("    [PASS] 整合包导入全链路通过");
        }
        return failures;
    }

    /**
     * 验证 Forge 安装：走官方 installer 的无头模式（`--installClient`）。
     *
     * <p>这条路径与 Fabric/Quilt 完全不同 —— 不是我们拼版本 JSON，而是把安装工作
     * 交给官方 jar。所以断言点也不同：不是"库文件数对不对"，而是
     * "能不能把版本目录和版本 JSON 生出来"。installer 会自己下几十个库并打上千个补丁，
     * 这一步通常要一到几分钟。
     */
    private static int runForgeCase(ChannelHolder holder, Path home) {
        lastForgeVersionId = null;
        var result = runInstallerCase(holder, home, "Forge", "1.20.1",
                LoaderKind.LOADER_KIND_FORGE, "47.4.28");
        lastForgeVersionId = result.versionId();
        return result.failures();
    }

    private record LoaderInstallResult(int failures, String versionId) { }

    /** Forge / NeoForge 共用安装流与汇总落盘断言，失败不得作为跳过通过。 */
    private static LoaderInstallResult runInstallerCase(ChannelHolder holder, Path home, String label,
                                                        String minecraftVersion, LoaderKind loader,
                                                        String loaderVersion) {
        var request = org.dendrite.proto.v1.LoaderRequest.newBuilder()
                .setTaskId("smoke-install-" + label.toLowerCase(java.util.Locale.ROOT))
                .setMinecraftVersion(minecraftVersion)
                .setLoader(loader)
                .setLoaderVersion(loaderVersion)
                .build();
        int failures = 0;
        int frames = 0;
        int logFrames = 0;
        long lastSequence = 0;
        org.dendrite.proto.v1.InstallSummary summary = null;
        try {
            var iterator = holder.install.installLoader(request);
            while (iterator.hasNext()) {
                var progress = iterator.next();
                frames++;
                if (progress.getSequence() <= lastSequence) {
                    System.out.println("    [FAIL] 安装 sequence 必须严格递增");
                    failures++;
                }
                lastSequence = progress.getSequence();
                if (progress.hasLog()) {
                    logFrames++;
                    System.out.println("    | " + redact(progress.getLog().getText()));
                } else {
                    System.out.printf("    [%s] %s%n", progress.getStage(), redact(progress.getMessage()));
                }
                if (progress.hasError()) {
                    System.out.println("    [FAIL] " + label + " 安装失败：" + redact(progress.getError().toString()));
                    failures++;
                }
                if (progress.hasSummary()) {
                    if (summary != null || progress.getStage()
                            != org.dendrite.proto.v1.InstallStage.INSTALL_STAGE_COMPLETED) {
                        System.out.println("    [FAIL] 安装汇总重复或未处于 COMPLETED 阶段");
                        failures++;
                    }
                    summary = progress.getSummary();
                    System.out.println("    安装汇总：" + redact(summary.toString()));
                }
            }
            System.out.printf("    共 %d 帧（安装器日志 %d 帧）%n", frames, logFrames);
            if (logFrames == 0) {
                System.out.println("    [FAIL] 没有把安装器输出转发成日志帧");
                failures++;
            }
            if (summary == null || !summary.getSuccess() || summary.getLoader() != loader
                    || !loaderVersion.equals(summary.getLoaderVersion())) {
                System.out.println("    [FAIL] 安装汇总缺失、失败或加载器/锁定版本不匹配");
                return new LoaderInstallResult(failures + 1, null);
            }
            String versionId = summary.getInstalledVersionId();
            JsonObject version = readInstalledVersion(home, versionId);
            // 加载器识别：**不假定** libraries 里一定出现加载器坐标。
            //
            // 实测（NeoForge 21.1.265 官方 installer 在我们控制的临时目录里写出的 profile）：
            // libraries 只有 fancymodloader / modlauncher 等依赖，加载器本体由
            // `--fml.neoForgeVersion` 与 `-DlibraryDirectory` 由 FML 自己按约定定位，
            // 因此旧断言"libraries 必须含 net.neoforged:neoforge" 会误报失败。
            // 这里改成校验**可验证的契约**：继承原版、mainClass 非空、launchTarget 参数、
            // 以及 FML 约定路径上的补丁产物真实存在。
            boolean inheritsVanilla = version.has("inheritsFrom")
                    && minecraftVersion.equals(version.get("inheritsFrom").getAsString());
            boolean hasMainClass = version.has("mainClass")
                    && !version.get("mainClass").getAsString().isBlank();
            String gameArgs = version.has("arguments")
                    && version.getAsJsonObject("arguments").has("game")
                    ? version.getAsJsonObject("arguments").getAsJsonArray("game").toString() : "";
            boolean declaresLoaderVersion = gameArgs.contains(loaderVersion);
            boolean declaresLaunchTarget = gameArgs.contains("--launchTarget");
            Path librariesDir = home.resolve("minecraft/libraries");
            boolean loaderPayloadPresent = loader == LoaderKind.LOADER_KIND_FORGE
                    ? Files.isRegularFile(librariesDir.resolve(
                            "net/minecraftforge/forge/" + minecraftVersion + "-" + loaderVersion
                                    + "/forge-" + minecraftVersion + "-" + loaderVersion
                                    + "-universal.jar"))
                    : Files.isRegularFile(librariesDir.resolve(
                            "net/neoforged/neoforge/" + loaderVersion
                                    + "/neoforge-" + loaderVersion + "-client.jar"));
            boolean loaderMatches = inferInstalledLoader(home, versionId) == loader;
            if (!inheritsVanilla || !hasMainClass || !loaderMatches || !declaresLoaderVersion
                    || !declaresLaunchTarget || !loaderPayloadPresent) {
                System.out.printf("    [FAIL] 版本 JSON 契约不满足：继承原版=%s mainClass=%s 加载器识别=%s "
                                + "声明版本=%s launchTarget=%s 补丁产物=%s%n",
                        inheritsVanilla, hasMainClass, loaderMatches, declaresLoaderVersion,
                        declaresLaunchTarget, loaderPayloadPresent);
                failures++;
            }
            if (loader == LoaderKind.LOADER_KIND_NEOFORGE && !declaresLaunchTarget) {
                // 单独再挡一次：没有 --launchTarget 的 NeoForge 一定起不来（FML 找不到入口）
                System.out.println("    [FAIL] NeoForge 缺少 --launchTarget，启动必然失败");
                failures++;
            }
            if (!Files.isRegularFile(home.resolve("minecraft/launcher_profiles.json"))) {
                System.out.println("    [FAIL] 缺少 launcher_profiles.json（installer 的前置条件）");
                failures++;
            }
            if (failures == 0) {
                System.out.printf("    [PASS] %s %s 安装完成，版本 JSON 已校验：%s%n",
                        label, loaderVersion, versionId);
            }
            return new LoaderInstallResult(failures, failures == 0 ? versionId : null);
        } catch (Exception e) {
            System.out.println("    [FAIL] " + label + " 安装/落盘校验异常：" + redact(e.toString()));
            return new LoaderInstallResult(failures + 1, null);
        }
    }

    private static int runNeoForgeCase(ChannelHolder holder, Path home) {
        try {
            var versions = holder.install.withDeadlineAfter(1, TimeUnit.MINUTES).listLoaderVersions(
                    org.dendrite.proto.v1.ListLoaderVersionsRequest.newBuilder()
                            .setMinecraftVersion("1.21.1").setLoader(LoaderKind.LOADER_KIND_NEOFORGE).build());
            var compatible = versions.getVersionsList().stream()
                    .filter(version -> version.getVersion().startsWith("21.1."))
                    .toList();
            String recommended = compatible.stream().filter(org.dendrite.proto.v1.LoaderVersion::getIsRecommended)
                    .map(org.dendrite.proto.v1.LoaderVersion::getVersion).findFirst().orElse("");
            String configured = System.getenv("DENDRITE_SMOKE_NEOFORGE_VERSION");
            String selected = configured == null || configured.isBlank() ? recommended : configured.trim();
            System.out.printf("    NeoForge 21.1.x 共 %d 个，推荐=%s，锁定=%s%n",
                    compatible.size(), recommended, selected);
            if (selected.isBlank() || compatible.stream().noneMatch(version -> selected.equals(version.getVersion()))) {
                System.out.println("    [FAIL] 未取得 21.1.x 推荐版本，或指定版本不在兼容清单中");
                return 1;
            }
            var result = runInstallerCase(holder, home, "NeoForge", "1.21.1",
                    LoaderKind.LOADER_KIND_NEOFORGE, selected);
            return result.failures() + runLoaderLaunchCase(holder, home, "NeoForge", result.versionId(),
                    LoaderKind.LOADER_KIND_NEOFORGE);
        } catch (Exception e) {
            System.out.println("    [FAIL] NeoForge 查询/启动异常：" + redact(e.toString()));
            return 1;
        }
    }

    /** 第 15 步产出的 Forge 版本目录名。 */
    private static volatile String lastForgeVersionId;

    /**
     * 考古版本验收：安装一个 2009～2011 的远古版本，并验证兼容层的三个关键点。
     *
     * <p>为什么单独一条用例：远古版本走的是同一条 InstallGame 链路，但**产物形态**不同——
     * 主类是旧式 launchwrapper / RubyDung、资源索引要求按原始文件名铺开、
     * 运行时必须是 Java 8。任何一条不满足，游戏会"启动成功但没有声音/语言"或直接卸载异常，
     * 这属于最容易被"能装能起"掩盖的问题。
     */
    private static int runArchaeologyCase(ChannelHolder holder, Path home) throws Exception {
        String versionId = System.getenv("DENDRITE_SMOKE_ARCHAEOLOGY_VERSION");
        if (versionId == null || versionId.isBlank()) {
            versionId = "c0.30_01c";   // Classic 0.30（官方清单里唯一带 map_to_resources 的经典构建之一）
        }
        final String target = versionId.trim();
        org.dendrite.core.legacy.LegacyEra era = org.dendrite.core.legacy.LegacyEra.classify(target)
                .orElseThrow(() -> new IllegalArgumentException("不是考古版本 id：" + target));
        System.out.printf("%n[考古] 目标版本 %s（%s 阶段，需 Java %d）%n",
                target, era.label(), era.javaMajor());

        // 失传条目必须被拒绝安装，且给出可读原因（不能走到"清单中不存在"）
        try {
            var iterator = holder.install.installGame(org.dendrite.proto.v1.InstallGameRequest.newBuilder()
                    .setTaskId("smoke-install-lost").setMinecraftVersion("indev-era").build());
            boolean rejected = false;
            String message = "";
            while (iterator.hasNext()) {
                var frame = iterator.next();
                if (frame.hasError()) {
                    rejected = true;
                    message = frame.getError().getMessage();
                }
            }
            if (!rejected) {
                System.out.println("    [FAIL] 已失传条目竟然进入了安装流程");
                return 1;
            }
            System.out.println("    [PASS] 失传条目被拒绝安装：" + redact(message));
        } catch (io.grpc.StatusRuntimeException e) {
            System.out.println("    [PASS] 失传条目被拒绝安装（RPC 直接失败）："
                    + redact(String.valueOf(e.getStatus().getDescription())));
        }

        // ---- 1. 安装（必须带资源：旧式布局只有装了资源才有东西可铺）----
        int failures = 0;
        var request = org.dendrite.proto.v1.InstallGameRequest.newBuilder()
                .setTaskId("smoke-install-archaeology")
                .setMinecraftVersion(target)
                .setInstallAssets(true)
                .setInstallNatives(true)
                .build();
        var iterator = holder.install.withDeadlineAfter(15, TimeUnit.MINUTES).installGame(request);
        int frames = 0;
        long lastSequence = 0;
        boolean monotonic = true;
        String installedId = null;
        boolean summaryValid = false;
        boolean legacyWarning = false;
        while (iterator.hasNext()) {
            var progress = iterator.next();
            frames++;
            if (progress.getSequence() <= lastSequence) {
                monotonic = false;
            }
            lastSequence = progress.getSequence();
            if (progress.hasLog()) {
                System.out.println("    | " + redact(progress.getLog().getText()));
            }
            if (progress.getMessage().contains("旧式")) {
                legacyWarning = true;
                System.out.println("    [兼容层] " + redact(progress.getMessage()));
            }
            if (progress.hasSummary()) {
                var summary = progress.getSummary();
                summaryValid = installedId == null && summary.getSuccess()
                        && target.equals(summary.getInstalledVersionId());
                installedId = summary.getInstalledVersionId();
                for (String warning : summary.getWarningsList()) {
                    System.out.println("    安装警告：" + redact(warning));
                    legacyWarning |= warning.contains("旧式资源索引");
                }
            }
            if (progress.hasError()) {
                System.out.println("    [FAIL] 考古版本安装失败：" + redact(progress.getError().getMessage()));
                return failures + 1;
            }
        }
        System.out.printf("    共 %d 帧，sequence 单调=%s%n", frames, monotonic);
        if (!monotonic || !summaryValid) {
            System.out.println("    [FAIL] 考古版本安装汇总缺失或不成功");
            return failures + 1;
        }

        // ---- 2. 兼容层产物断言 ----
        JsonObject version = readInstalledVersion(home, installedId);
        String mainClass = version.has("mainClass") ? version.get("mainClass").getAsString() : "";
        boolean legacyMainClass = mainClass.endsWith("launchwrapper.Launch")
                || mainClass.startsWith("com.mojang.rubydung.");
        if (!legacyMainClass) {
            System.out.println("    [FAIL] 考古版本 mainClass 不是旧式入口：" + mainClass);
            failures++;
        }
        boolean declaresJava8 = !version.has("javaVersion")
                || version.getAsJsonObject("javaVersion").get("majorVersion").getAsInt() == 8;
        if (!declaresJava8) {
            System.out.println("    [FAIL] 考古版本未声明 Java 8：" + version.get("javaVersion"));
            failures++;
        }

        Path gameDir = home.resolve("minecraft");
        String indexId = version.has("assetIndex")
                ? version.getAsJsonObject("assetIndex").get("id").getAsString() : "legacy";
        Path indexFile = gameDir.resolve("assets/indexes").resolve(indexId + ".json");
        if (!Files.isRegularFile(indexFile)) {
            System.out.println("    [FAIL] 资源索引未落盘：" + indexFile);
            failures++;
            return failures;
        }
        JsonObject index = com.google.gson.JsonParser.parseString(
                Files.readString(indexFile, StandardCharsets.UTF_8)).getAsJsonObject();
        boolean legacyIndex = org.dendrite.core.legacy.LegacyAssets.isLegacyIndex(index);
        boolean mapToResources = org.dendrite.core.legacy.LegacyAssets.mapsToResources(index);
        Path virtualRoot = org.dendrite.core.legacy.LegacyAssets.virtualRoot(
                gameDir.resolve("assets"), indexId);
        Path resourcesDir = gameDir.resolve("resources");
        long virtualFiles = Files.isDirectory(virtualRoot)
                ? Files.walk(virtualRoot).filter(Files::isRegularFile).count() : 0;
        long resourceFiles = Files.isDirectory(resourcesDir)
                ? Files.walk(resourcesDir).filter(Files::isRegularFile).count() : 0;
        System.out.printf("    资源布局：索引 %s（旧式=%s，map_to_resources=%s）"
                        + " virtual 文件=%d，resources 文件=%d%n",
                indexId, legacyIndex, mapToResources, virtualFiles, resourceFiles);
        if (!legacyIndex) {
            System.out.println("    [FAIL] 该版本索引不是旧式布局，兼容层没有被触发");
            failures++;
        }
        if (legacyIndex && virtualFiles == 0) {
            System.out.println("    [FAIL] assets/virtual/" + indexId + " 没有被铺开（会没有声音与语言）");
            failures++;
        }
        if (mapToResources && resourceFiles == 0) {
            System.out.println("    [FAIL] map_to_resources 要求 resources/ 也有文件");
            failures++;
        }
        if (!legacyWarning) {
            System.out.println("    [FAIL] 安装汇总里没有记录旧式资源布局这一事实");
            failures++;
        }
        if (failures == 0) {
            System.out.printf("    [PASS] 考古版本 %s 安装完成，兼容层产物已校验%n", installedId);
        }

        // ---- 3. 启动（Java 8 + 旧式启动参数）----
        failures += runLoaderLaunchCase(holder, home, "考古-" + installedId, installedId,
                LoaderKind.LOADER_KIND_VANILLA);
        return failures;
    }

    /**
     * 整合包导出专项（{@code DENDRITE_SMOKE_EXPORT=true}）。
     *
     * <p>用最小的考古版本当素材（几十 MB 而不是几百 MB），走完整链路：
     * 安装版本 → 建隔离实例 → 往实例的 {@code mods/}、{@code config/} 放真实文件
     * → 调 {@code ExportModpack} → 解包逐项校对。
     *
     * <p>校对的是「导出没有骗人」：索引是合法 Modrinth 格式、{@code files[]} 为空
     * （不伪造下载地址）、归档里的字节与源文件 sha1 一致、日志目录没被打进去。
     */
    private static int runExportCase(ChannelHolder holder, Path home) throws Exception {
        int failures = 0;
        String versionId = "c0.30_01c";

        // ---- 1. 装版本（只要版本 JSON + jar，不拉资源，快）----
        System.out.printf("%n[导出] 准备素材版本 %s%n", versionId);
        var installRequest = org.dendrite.proto.v1.InstallGameRequest.newBuilder()
                .setTaskId("smoke-export-install")
                .setMinecraftVersion(versionId)
                .setInstallAssets(false)
                .setInstallNatives(false)
                .build();
        String installedId = null;
        var iterator = holder.install.withDeadlineAfter(10, TimeUnit.MINUTES).installGame(installRequest);
        while (iterator.hasNext()) {
            var progress = iterator.next();
            if (progress.hasError()) {
                System.out.println("    [FAIL] 素材版本安装失败：" + redact(progress.getError().getMessage()));
                return failures + 1;
            }
            if (progress.hasSummary() && progress.getSummary().getSuccess()) {
                installedId = progress.getSummary().getInstalledVersionId();
            }
        }
        if (installedId == null || installedId.isBlank()) {
            System.out.println("    [FAIL] 素材版本没有安装成功，无法验证导出");
            return failures + 1;
        }

        // ---- 2. 建隔离实例 ----
        var instance = holder.instance.createInstance(
                org.dendrite.proto.v1.CreateInstanceRequest.newBuilder()
                        .setName("smoke-export")
                        .setGameVersion(installedId)
                        .setLoader(LoaderKind.LOADER_KIND_VANILLA)
                        .setIsolation(org.dendrite.proto.v1.InstanceIsolationMode
                                .INSTANCE_ISOLATION_MODE_ISOLATED)
                        .setInstallNow(false)
                        .build());
        System.out.printf("    实例：%s (%s)%n", instance.getName(), instance.getInstanceId());

        // ---- 3. 载荷：真实 jar + 一个配置文件 + 一个必须被忽略的日志 ----
        Path gameRoot = home.resolve("minecraft");
        Path instanceDir = gameRoot.resolve("versions").resolve(installedId);
        Path sourceJar = instanceDir.resolve(installedId + ".jar");
        if (!Files.isRegularFile(sourceJar)) {
            System.out.println("    [FAIL] 实例目录里没有版本 jar：" + sourceJar);
            return failures + 1;
        }
        String sourceSha1 = sha1Of(sourceJar);
        Path modsDir = instanceDir.resolve("mods");
        Files.createDirectories(modsDir);
        // 拿真实 jar 当载荷：只验证「字节原样进包」，不声称它是模组
        Path payload = modsDir.resolve("payload.jar");
        Files.copy(sourceJar, payload, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        Files.createDirectories(instanceDir.resolve("config"));
        Files.writeString(instanceDir.resolve("config").resolve("smoke.json"),
                "{\"smoke\":true}\n", StandardCharsets.UTF_8);
        Files.createDirectories(instanceDir.resolve("logs"));
        Files.writeString(instanceDir.resolve("logs").resolve("latest.log"),
                "这是一行绝不该进包的日志\n", StandardCharsets.UTF_8);
        Files.createDirectories(instanceDir.resolve("saves").resolve("world"));
        Files.writeString(instanceDir.resolve("saves").resolve("world").resolve("level.dat"),
                "私人存档\n", StandardCharsets.UTF_8);

        // ---- 4. 导出（不包含存档）----
        Path output = home.resolve("smoke-export.mrpack");
        var result = holder.content.withDeadlineAfter(5, TimeUnit.MINUTES).exportModpack(
                org.dendrite.proto.v1.ExportModpackRequest.newBuilder()
                        .setInstanceId(instance.getInstanceId())
                        .setOutputPath(output.toString())
                        .setPackName("冒烟导出包")
                        .setPackVersion("0.0.1")
                        .setIncludeSaves(false)
                        .build());
        System.out.printf("    导出：%d 个文件 / %d 字节 → %s%n",
                result.getFileCount(), result.getBytes(), result.getPath());

        if (!Files.isRegularFile(output)) {
            System.out.println("    [FAIL] 导出文件不存在：" + output);
            return failures + 1;
        }
        if (Files.size(output) != result.getBytes()) {
            System.out.printf("    [FAIL] 回报字节数 %d 与真实文件 %d 不一致%n",
                    result.getBytes(), Files.size(output));
            failures++;
        }

        // ---- 5. 解包校对 ----
        try (var zip = new java.util.zip.ZipFile(output.toFile())) {
            var entries = zip.stream().map(java.util.zip.ZipEntry::getName).toList();
            System.out.println("    zip 内容：" + entries);
            if (!entries.contains("modrinth.index.json")) {
                System.out.println("    [FAIL] 包里没有 modrinth.index.json");
                failures++;
            }
            if (!entries.contains("overrides/mods/payload.jar")) {
                System.out.println("    [FAIL] 模组没有进 overrides/mods/");
                failures++;
            }
            if (!entries.contains("overrides/config/smoke.json")) {
                System.out.println("    [FAIL] 配置没有进 overrides/config/");
                failures++;
            }
            if (entries.stream().anyMatch(name -> name.startsWith("overrides/logs/"))) {
                System.out.println("    [FAIL] 日志被打进了包");
                failures++;
            }
            if (entries.stream().anyMatch(name -> name.startsWith("overrides/saves/"))) {
                System.out.println("    [FAIL] 没要求含存档，存档却进包了");
                failures++;
            }

            var indexEntry = zip.getEntry("modrinth.index.json");
            if (indexEntry != null) {
                JsonObject index;
                try (var in = zip.getInputStream(indexEntry)) {
                    index = JsonParser.parseString(new String(in.readAllBytes(),
                            StandardCharsets.UTF_8)).getAsJsonObject();
                }
                if (index.get("formatVersion").getAsInt() != 1) {
                    System.out.println("    [FAIL] formatVersion 不是 1");
                    failures++;
                }
                var deps = index.getAsJsonObject("dependencies");
                String declaredMc = deps != null && deps.has("minecraft")
                        ? deps.get("minecraft").getAsString() : "";
                if (!installedId.equals(declaredMc)) {
                    System.out.printf("    [FAIL] dependencies.minecraft=%s，期望 %s%n",
                            declaredMc, installedId);
                    failures++;
                }
                if (deps != null && deps.has("forge")) {
                    System.out.println("    [FAIL] 原版实例却声明了 forge 依赖");
                    failures++;
                }
                int fileCount = index.has("files") ? index.getAsJsonArray("files").size() : -1;
                if (fileCount != 0) {
                    System.out.printf("    [FAIL] files[] 应为空（不伪造下载地址），实际 %d 条%n", fileCount);
                    failures++;
                }
                System.out.printf("    索引：formatVersion=1，minecraft=%s，files=%d%n",
                        declaredMc, fileCount);
            }

            var payloadEntry = zip.getEntry("overrides/mods/payload.jar");
            if (payloadEntry != null) {
                String packedSha1;
                try (var in = zip.getInputStream(payloadEntry)) {
                    packedSha1 = sha1OfStream(in);
                }
                if (!packedSha1.equals(sourceSha1)) {
                    System.out.printf("    [FAIL] 包里的 jar sha1 %s 与源文件 %s 不一致%n",
                            packedSha1, sourceSha1);
                    failures++;
                } else {
                    System.out.println("    [PASS] 打进包的 jar 与源文件 sha1 一致：" + packedSha1);
                }
            }
        }

        // 默认目录之外的私人数据不该出现
        if (result.getWarningsCount() > 0) {
            System.out.println("    导出警告：" + result.getWarningsList());
        }
        if (failures == 0) {
            System.out.printf("    [PASS] 整合包导出链路校验通过（%d 个文件，%d 字节）%n",
                    result.getFileCount(), result.getBytes());
        }
        return failures;
    }

    /** 计算流的 sha1（小写十六进制）：解包校验归档内字节用。 */
    private static String sha1OfStream(java.io.InputStream in) throws Exception {
        var digest = java.security.MessageDigest.getInstance("SHA-1");
        byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) > 0) {
            digest.update(buffer, 0, read);
        }
        var out = new StringBuilder();
        for (byte b : digest.digest()) {
            out.append(String.format("%02x", b));
        }
        return out.toString();
    }

    /**
     * 启动一个装了加载器的实例，并等到「进入主界面」为止。
     *
     * <p>这是 M1 的验收点：Forge 装成功不算赢，**能真的进游戏**才算。
     * 首次启动 Forge 会给客户端 jar 打补丁，可能要几分钟，所以这一步默认不跑
     * （由 {@code DENDRITE_SMOKE_LAUNCH_FORGE=true} 打开）。
     */
    private static int runLoaderLaunchCase(ChannelHolder holder, Path home, String label,
                                           String versionId, LoaderKind loader) throws Exception {
        try (var log = new SmokeGameLog(home, label)) {
            if (versionId == null || versionId.isBlank()) {
                log.line("    [FAIL] 没有成功安装的 " + label + " 版本，不能通过启动验证");
                return 1;
            }
            try {
                if (inferInstalledLoader(home, versionId) != loader) {
                    log.line("    [FAIL] 已安装版本 JSON 与请求加载器不一致：" + versionId);
                    return 1;
                }
                var instance = holder.instance.withDeadlineAfter(30, TimeUnit.SECONDS).createInstance(
                        org.dendrite.proto.v1.CreateInstanceRequest.newBuilder()
                                .setName("smoke-" + label.toLowerCase(java.util.Locale.ROOT))
                                .setGameVersion(versionId)
                                .setLoader(loader)
                                .setIsolation(org.dendrite.proto.v1.InstanceIsolationMode.INSTANCE_ISOLATION_MODE_ISOLATED)
                                .setInstallNow(false)
                                .build());
                var request = org.dendrite.proto.v1.LaunchRequest.newBuilder()
                        .setTaskId("smoke-launch-" + label.toLowerCase(java.util.Locale.ROOT))
                        .setInstance(org.dendrite.proto.v1.InstanceRef.newBuilder().setInstanceId(instance.getInstanceId()))
                        .setMaxMemoryMb(2048)
                        .setStreamLogs(true)
                        .setIncludeLogs(true)
                        .build();
                log.line("    启动 " + label + " 已安装版本 " + versionId + "（离线 Player）");
                return runGameStream(holder, request, label, log);
            } catch (Exception e) {
                log.line("    [FAIL] " + label + " 启动验证异常：" + e);
                return 1;
            }
        }
    }

    /** 独立看门狗不依赖阻塞的 hasNext()；停止后仍完整消费退出及随后独立的诊断帧。 */
    private static int runGameStream(ChannelHolder holder, org.dendrite.proto.v1.LaunchRequest request,
                                     String label, SmokeGameLog log) {
        String instanceId = request.getInstance().getInstanceId();
        Context.CancellableContext launchContext = Context.current().withCancellation();
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "smoke-" + label + "-watchdog");
            thread.setDaemon(true);
            return thread;
        });
        ScheduledFuture<?> watchdog = null;
        AtomicBoolean timedOut = new AtomicBoolean();
        AtomicBoolean stopFailed = new AtomicBoolean();
        AtomicBoolean streamEnded = new AtomicBoolean();
        int failures = 0;
        int frames = 0;
        int logFrames = 0;
        long lastSequence = 0;
        long startedAt = System.nanoTime();
        String phase = "";
        boolean reachedMenu = false;
        boolean stoppedAtMenu = false;
        boolean completedNormally = false;
        org.dendrite.proto.v1.GameExited exited = null;
        org.dendrite.proto.v1.CrashHint crashHint = null;
        try {
            watchdog = scheduler.schedule(() -> {
                if (!streamEnded.get()) {
                    timedOut.set(true);
                    log.line("    [FAIL] [看门狗] 启动流已运行 8 分钟，主动 StopGame");
                    stopSmokeGame(holder, instanceId, true, log, stopFailed);
                }
            }, 8, TimeUnit.MINUTES);
            java.util.Iterator<org.dendrite.proto.v1.LaunchLogResponse> iterator;
            Context previous = launchContext.attach();
            try {
                iterator = holder.game.withDeadlineAfter(9, TimeUnit.MINUTES).launchGame(request);
            } finally {
                // StopGame RPC 不能继承启动流的取消状态，否则 finally 无法回收游戏。
                launchContext.detach(previous);
            }
            while (iterator.hasNext()) {
                var frame = iterator.next();
                frames++;
                String envelope = "    [seq=" + frame.getSequence() + " time=" + frame.getTimestampMs() + "] ";
                if (frame.hasLog()) {
                    logFrames++;
                    // 加载器早期 stderr 的 Caused by 与全部栈帧必须原样保留，不过滤或截断。
                    log.line(envelope + "[" + frame.getLog().getSource() + "/" + frame.getLog().getLevel()
                            + " truncated=" + frame.getLog().getTruncated()
                            + " dropped=" + frame.getLog().getDroppedLines() + "] " + frame.getLog().getText());
                } else {
                    log.line(envelope + frame);
                }
                if (frame.getSequence() <= lastSequence) {
                    log.line("    [FAIL] 启动流 sequence 必须严格递增");
                    failures++;
                }
                lastSequence = frame.getSequence();
                if (frame.hasState()) {
                    phase = frame.getState().getPhase().name().replace("LAUNCH_PHASE_", "");
                    if (frame.getState().getPhase() == org.dendrite.proto.v1.LaunchPhase.LAUNCH_PHASE_IN_GAME
                            && !reachedMenu && exited == null) {
                        reachedMenu = true;
                        if (System.nanoTime() - startedAt >= TimeUnit.MINUTES.toNanos(8)) {
                            timedOut.set(true);
                        }
                        log.line("    已达到 IN_GAME，主动停止但继续等待退出、诊断及流正常结束");
                        stoppedAtMenu = stopSmokeGame(holder, instanceId, false, log, stopFailed);
                    }
                }
                if (frame.hasError()) {
                    log.line("    [FAIL] 启动流 error：" + frame.getError());
                    failures++;
                }
                if (frame.hasExited()) {
                    if (exited != null) {
                        log.line("    [FAIL] 重复收到退出帧");
                        failures++;
                    }
                    exited = frame.getExited();
                    if (!reachedMenu || !stoppedAtMenu) {
                        log.line("    [FAIL] 游戏提前退出，未在 IN_GAME 后由冒烟成功停止：code=" + exited.getExitCode());
                        failures++;
                    } else if (exited.getExitCode() != 0) {
                        // StopGame 在 Windows 上可能得到非零退出码，不能误判为启动阶段崩溃。
                        log.line("    冒烟主动停止后的退出码=" + exited.getExitCode() + "，仍消费完整崩溃诊断");
                    }
                    // exited 与 crash_hint 属于同一 oneof；绝不能在第一退出帧 break。
                }
                if (frame.hasCrashHint()) {
                    if (exited == null || crashHint != null) {
                        log.line("    [FAIL] crash_hint 必须位于独立退出帧之后且只能出现一次");
                        failures++;
                    }
                    crashHint = frame.getCrashHint();
                }
            }
            completedNormally = true;
            streamEnded.set(true);
            log.line("    启动流已正常消费至 EOF");
        } catch (RuntimeException e) {
            // 包含 launchGame、hasNext 与 next 的异常，deadline/cancellation 不能冒充正常 EOF。
            log.line("    [FAIL] 启动流异常：" + e);
            failures++;
        } finally {
            streamEnded.set(true);
            if (watchdog != null) {
                watchdog.cancel(true);
            }
            try {
                // 所有退出路径再次停止：NOT_FOUND 仅表示游戏已退出，不掩盖其它 RPC 错误。
                stopSmokeGame(holder, instanceId, true, log, stopFailed);
            } finally {
                launchContext.cancel(null);
                scheduler.shutdownNow();
                try {
                    if (!scheduler.awaitTermination(10, TimeUnit.SECONDS)) {
                        log.line("    [FAIL] 看门狗线程未回收");
                        stopFailed.set(true);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    stopFailed.set(true);
                    log.line("    [FAIL] 等待看门狗回收被中断");
                }
            }
        }
        if (!reachedMenu || timedOut.get()) {
            log.line("    [FAIL] 未在 8 分钟内达到 IN_GAME，最后阶段=" + phase);
            failures++;
        }
        if (!completedNormally || exited == null) {
            log.line("    [FAIL] 未收到退出帧并正常回收启动流");
            failures++;
        }
        // 主动 StopGame 导致的非零退出**不是崩溃**，Core 现在也不会发 crash_hint；
        // 所以这条断言只在"真的崩溃"（crashed=true）时才要求完整诊断。
        if (exited != null && exited.getCrashed()
                && (crashHint == null || !crashHint.getAnalysisAvailable()
                || !crashHint.getAnalysisIncluded() || !crashHint.hasAnalysis())) {
            log.line("    [FAIL] 崩溃退出未收到完整独立 crash_hint");
            failures++;
        }
        if (exited != null && !exited.getCrashed() && stoppedAtMenu
                && exited.getExitCode() != 0) {
            // 这种情况必须**没有** crash_hint：主动停止不该被当成崩溃
            if (crashHint != null) {
                log.line("    [FAIL] 主动停止后仍收到了崩溃诊断帧");
                failures++;
            } else {
                log.line("    [PASS] 主动停止未被误判为崩溃（无 crash_hint）");
            }
        }
        if (logFrames == 0 || stopFailed.get() || log.failed()) {
            log.line("    [FAIL] 缺少游戏日志、StopGame/看门狗失败或日志文件写入失败");
            failures++;
        }
        try {
            var state = holder.game.withDeadlineAfter(10, TimeUnit.SECONDS).getRunState(
                    org.dendrite.proto.v1.InstanceRef.newBuilder().setInstanceId(instanceId).build());
            log.line("    GetRunState: running=" + state.getRunning());
            if (state.getRunning()) {
                log.line("    [FAIL] 游戏仍在运行，未完成进程回收");
                failures++;
            }
        } catch (RuntimeException e) {
            log.line("    [FAIL] 运行态回收校验失败：" + e);
            failures++;
        }
        log.line("    共 " + frames + " 帧（日志 " + logFrames + " 帧），失败项=" + failures);
        if (failures == 0) {
            log.line("    [PASS] " + label + " 达到 IN_GAME，退出/诊断消费完成，游戏与启动流均已回收");
        }
        return failures;
    }

    private static boolean stopSmokeGame(ChannelHolder holder, String instanceId, boolean force,
                                          SmokeGameLog log, AtomicBoolean failed) {
        try {
            var stop = holder.game.withDeadlineAfter(force ? 5 : 20, TimeUnit.SECONDS).stopGame(
                    org.dendrite.proto.v1.StopGameRequest.newBuilder().setInstanceId(instanceId)
                            .setForce(force).setGraceSeconds(force ? 1 : 10).build());
            log.line("    StopGame(force=" + force + "): stopped=" + stop.getStopped()
                    + " exitCode=" + stop.getExitCode());
            if (!stop.getStopped()) {
                failed.set(true);
                log.line("    [FAIL] StopGame 未确认停止");
            }
            return stop.getStopped();
        } catch (io.grpc.StatusRuntimeException e) {
            if (e.getStatus().getCode() == io.grpc.Status.Code.NOT_FOUND) {
                log.line("    StopGame: NOT_FOUND（游戏已退出）");
            } else {
                failed.set(true);
                log.line("    [FAIL] StopGame 失败：" + e);
            }
        } catch (RuntimeException e) {
            failed.set(true);
            log.line("    [FAIL] StopGame 异常：" + e);
        }
        return false;
    }

    /** 控制台与 UTF-8 文件同步保存全量流，唯一删减是令牌脱敏。 */
    private static final class SmokeGameLog implements AutoCloseable {
        private final PrintWriter writer;

        private SmokeGameLog(Path home, String label) throws Exception {
            Path file = home.resolve("smoke-" + label.toLowerCase(java.util.Locale.ROOT) + "-game.log");
            writer = new PrintWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8));
            line("    游戏流日志：" + file);
        }

        private synchronized void line(String text) {
            String safe = redact(text);
            System.out.println(safe);
            writer.println(safe);
            writer.flush();
        }

        private synchronized boolean failed() {
            return writer.checkError();
        }

        @Override
        public synchronized void close() {
            writer.close();
            if (writer.checkError()) {
                throw new IllegalStateException("游戏流日志文件写入或关闭失败");
            }
        }
    }

    private static String sha1Of(Path file) {
        if (!Files.isRegularFile(file)) {
            return "";
        }
        try (var in = Files.newInputStream(file)) {
            var digest = java.security.MessageDigest.getInstance("SHA-1");
            byte[] buffer = new byte[1 << 16];
            int read;
            while ((read = in.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
            StringBuilder hex = new StringBuilder(40);
            for (byte b : digest.digest()) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 验证 InstallGame：真实下载原版 client + libraries。 */
    private static int runInstallGameCase(ChannelHolder holder, Path home) throws Exception {
        return runInstallGameCase(holder, home, "1.20.1");
    }

    private static int runInstallGameCase(ChannelHolder holder, Path home, String minecraftVersion) throws Exception {
        Path gameDir = home.resolve("minecraft");
        var request = org.dendrite.proto.v1.InstallGameRequest.newBuilder()
                .setTaskId("smoke-install-vanilla-" + minecraftVersion)
                .setMinecraftVersion(minecraftVersion)
                .setInstallAssets(false)   // 资源包体积巨大，冒烟跳过
                .setInstallNatives(true)
                .build();

        var iterator = holder.install.installGame(request);
        int frames = 0;
        String versionId = null;
        long lastSequence = 0;
        boolean monotonic = true;
        int libraries = 0;
        boolean summaryValid = false;

        while (iterator.hasNext()) {
            var progress = iterator.next();
            frames++;
            if (progress.getSequence() <= lastSequence) {
                monotonic = false;
            }
            lastSequence = progress.getSequence();

            if (progress.hasLog()) {
                System.out.println("    | " + redact(progress.getLog().getText()));
            }
            if (progress.hasTransfer()) {
                libraries = Math.max(libraries, progress.getTransfer().getFilesCompleted());
            }
            if (progress.hasSummary()) {
                var summary = progress.getSummary();
                summaryValid = versionId == null && summary.getSuccess()
                        && summary.getLoader() == LoaderKind.LOADER_KIND_VANILLA
                        && minecraftVersion.equals(summary.getInstalledVersionId())
                        && progress.getStage() == org.dendrite.proto.v1.InstallStage.INSTALL_STAGE_COMPLETED;
                versionId = summary.getInstalledVersionId();
                System.out.println("    安装汇总：" + redact(summary.toString()));
            }
            if (progress.hasError()) {
                System.out.printf("    [FAIL] 安装失败：%s%n", progress.getError().getMessage());
                return 1;
            }
        }

        int failures = 0;
        System.out.printf("    共 %d 帧，sequence 单调=%s，已下载文件数=%d%n",
                frames, monotonic, libraries);
        if (!monotonic) {
            System.out.println("    [FAIL] sequence 必须单调递增");
            failures++;
        }
        if (versionId == null || !summaryValid) {
            System.out.println("    [FAIL] 没有收到有效且成功的原版安装汇总");
            return failures + 1;
        }
        JsonObject installed = readInstalledVersion(home, versionId);
        if (!installed.has("mainClass")
                || !"net.minecraft.client.main.Main".equals(installed.get("mainClass").getAsString())) {
            System.out.println("    [FAIL] 原版版本 JSON 的 mainClass 不正确");
            failures++;
        }

        Path versionJson = gameDir.resolve("versions").resolve(versionId).resolve(versionId + ".json");
        Path clientJar = gameDir.resolve("versions").resolve(versionId).resolve(versionId + ".jar");
        long libraryCount = Files.isDirectory(gameDir.resolve("libraries"))
                ? Files.walk(gameDir.resolve("libraries")).filter(Files::isRegularFile).count() : 0;

        System.out.printf("    版本配置=%s client.jar=%s(%s) 库文件=%d 个%n",
                Files.isRegularFile(versionJson) ? "存在" : "缺失",
                clientJar.getFileName(),
                Files.isRegularFile(clientJar)
                        ? String.format("%.1f MiB", Files.size(clientJar) / 1024.0 / 1024.0) : "缺失",
                libraryCount);

        if (!Files.isRegularFile(versionJson) || !Files.isRegularFile(clientJar)) {
            System.out.println("    [FAIL] 原版核心文件未落盘");
            failures++;
        }
        if (libraryCount < 10) {
            System.out.println("    [FAIL] 库文件数量异常：" + libraryCount);
            failures++;
        }
        if (failures == 0) {
            System.out.printf("    [PASS] 原版 %s 安装完成%n", versionId);
        }
        return failures;
    }

    /** 原版也复用有界启动流，不再将提前退出或启动错误伪装成链路通过。 */
    private static int runLaunchCase(ChannelHolder holder, Path home) throws Exception {
        return runLoaderLaunchCase(holder, home, "Vanilla", "1.20.1", LoaderKind.LOADER_KIND_VANILLA);
    }

    /** 持有一个通道与带令牌的 stub。 */
    private static final class ChannelHolder implements AutoCloseable {
        private final ManagedChannel channel;
        final CoreServiceGrpc.CoreServiceBlockingStub core;
        final CrashServiceGrpc.CrashServiceBlockingStub crash;
        final org.dendrite.proto.v1.InstallServiceGrpc.InstallServiceBlockingStub install;
        final org.dendrite.proto.v1.GameServiceGrpc.GameServiceBlockingStub game;
        final org.dendrite.proto.v1.InstanceServiceGrpc.InstanceServiceBlockingStub instance;
        final org.dendrite.proto.v1.ContentServiceGrpc.ContentServiceBlockingStub content;
        final org.dendrite.proto.v1.AuthServiceGrpc.AuthServiceBlockingStub auth;

        private ChannelHolder(ManagedChannel channel,
                              CoreServiceGrpc.CoreServiceBlockingStub core,
                              CrashServiceGrpc.CrashServiceBlockingStub crash,
                              org.dendrite.proto.v1.InstallServiceGrpc.InstallServiceBlockingStub install,
                              org.dendrite.proto.v1.GameServiceGrpc.GameServiceBlockingStub game,
                              org.dendrite.proto.v1.InstanceServiceGrpc.InstanceServiceBlockingStub instance,
                              org.dendrite.proto.v1.ContentServiceGrpc.ContentServiceBlockingStub content,
                              org.dendrite.proto.v1.AuthServiceGrpc.AuthServiceBlockingStub auth) {
            this.channel = channel;
            this.core = core;
            this.crash = crash;
            this.install = install;
            this.game = game;
            this.instance = instance;
            this.content = content;
            this.auth = auth;
        }

        static ChannelHolder open(int port, String token) {
            ManagedChannel channel = ManagedChannelBuilder
                    .forAddress("127.0.0.1", port)
                    .usePlaintext()
                    .build();

            Metadata headers = new Metadata();
            headers.put(Metadata.Key.of("dendrite-token", Metadata.ASCII_STRING_MARSHALLER), token);
            var interceptor = MetadataUtils.newAttachHeadersInterceptor(headers);

            return new ChannelHolder(channel,
                    CoreServiceGrpc.newBlockingStub(channel).withInterceptors(interceptor),
                    CrashServiceGrpc.newBlockingStub(channel).withInterceptors(interceptor),
                    org.dendrite.proto.v1.InstallServiceGrpc.newBlockingStub(channel)
                            .withInterceptors(interceptor),
                    org.dendrite.proto.v1.GameServiceGrpc.newBlockingStub(channel)
                            .withInterceptors(interceptor),
                    org.dendrite.proto.v1.InstanceServiceGrpc.newBlockingStub(channel)
                            .withInterceptors(interceptor),
                    org.dendrite.proto.v1.ContentServiceGrpc.newBlockingStub(channel)
                            .withInterceptors(interceptor),
                    org.dendrite.proto.v1.AuthServiceGrpc.newBlockingStub(channel)
                            .withInterceptors(interceptor));
        }

        @Override
        public void close() {
            try {
                channel.shutdown().awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (!channel.isTerminated()) {
                channel.shutdownNow();
            }
        }
    }

    // ------------------------------------------------------------------
    //  测试用崩溃日志样本（真实格式）
    // ------------------------------------------------------------------

    private static final String JAVA_TOO_OLD_LOG = """
            2026-10-20 10:00:01 [main/INFO] Launching with Java 8
            java.lang.UnsupportedClassVersionError: net/fabricmc/loader/impl/launch/knot/KnotClient \
            has been compiled by a more recent version of the Java Runtime (class file version 61.0), \
            this version of the Java Runtime only recognizes class file versions up to 52.0
            \tat java.lang.ClassLoader.defineClass1(Native Method)
            \tat java.lang.ClassLoader.defineClass(ClassLoader.java:756)
            \tat java.security.SecureClassLoader.defineClass(SecureClassLoader.java:142)
            """;

    private static final String FABRIC_MISSING_DEP_LOG = """
            2026-10-20 10:00:02 [main/ERROR] Mod resolution failed
            net.fabricmc.loader.impl.discovery.ModResolutionException: Could not find required mod: \
            sodium requires fabric-api
            \tat net.fabricmc.loader.impl.discovery.ModDiscoverer.lookupProvides(ModDiscoverer.java:312)
            \tat net.fabricmc.loader.impl.discovery.ModDiscoverer.discoverMods(ModDiscoverer.java:158)
            \tat net.fabricmc.loader.impl.FabricLoaderImpl.load(FabricLoaderImpl.java:184)
            """;

    private static final String OOM_LOG = """
            2026-10-20 10:00:03 [main/ERROR] Out of memory
            java.lang.OutOfMemoryError: Java heap space
            \tat java.util.Arrays.copyOf(Arrays.java:3332)
            \tat net.minecraft.client.renderer.chunk.RenderChunk.rebuildChunk(RenderChunk.java:120)
            \tat net.minecraft.client.renderer.RenderGlobal.setupTerrain(RenderGlobal.java:850)
            There is insufficient memory for the Java Runtime Environment to continue.
            """;

    private static final String UNKNOWN_LOG = """
            2026-10-20 10:00:04 [main/INFO] Stopping!
            #@!@# Game crashed! Crash report saved to: #@!@# C:/games/instance/crash-reports/crash-2026.txt
            Process exited with code 1
            """;
}
