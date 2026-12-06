package org.dendrite.core.grpc;

import com.google.protobuf.Empty;
import io.grpc.stub.StreamObserver;
import org.dendrite.core.fs.DataRoot;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.fs.LauncherConfig;
import org.dendrite.core.instance.Instance;
import org.dendrite.core.instance.InstanceStore;
import org.dendrite.core.java.JavaPathResolver;
import org.dendrite.proto.v1.CoreServiceGrpc;
import org.dendrite.proto.v1.InstanceDefaults;
import org.dendrite.proto.v1.InstanceInfo;
import org.dendrite.proto.v1.LaunchRequest;
import org.dendrite.proto.v1.UpdateInstanceDefaultsRequest;
import org.dendrite.proto.v1.UpdateInstanceRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「全局默认 Java + 实例级 javaPath 可清空」的端到端接线回归（不联网、不启动进程）。
 *
 * <p>守的是 M3 接线依赖的四件事：
 * <ol>
 *   <li>设置页写入的默认 Java 会落盘、读回、并在 {@code GetInstanceDefaults} 里回显；</li>
 *   <li>{@code clear_java_path} 能真的清空默认 Java / 实例 Java（恢复自动选择），
 *       而不是像空串那样被当成「不修改」；</li>
 *   <li>旧客户端（不认识新字段，只做全量提交）不会误清用户已选的默认 Java；</li>
 *   <li>启动解析顺序是「实例 &gt; 全局默认 &gt; 自动选择」，且清空后确实回落到下一层。</li>
 * </ol>
 */
class DefaultJavaWiringTest {

    private static final String GLOBAL_JAVA = "C:\\Program Files\\Java\\jdk-21\\bin\\java.exe";
    private static final String INSTANCE_JAVA = "C:\\Program Files\\Java\\jdk-17\\bin\\java.exe";

    /** 只收一个结果的极简 observer。 */
    private static final class Capture<T> implements StreamObserver<T> {
        private final AtomicReference<T> value = new AtomicReference<>();
        private Throwable error;

        @Override
        public void onNext(T item) {
            value.set(item);
        }

        @Override
        public void onError(Throwable throwable) {
            error = throwable;
        }

        @Override
        public void onCompleted() {
        }

        T result() {
            assertNull(error, "调用不应失败：" + error);
            return value.get();
        }

        String errorMessage() {
            return error == null ? null : String.valueOf(error.getMessage());
        }
    }

    private static CoreServiceImpl service(DataRoot dataRoot, LauncherConfig config) {
        return new CoreServiceImpl(null, dataRoot, GameDirectory.of(Path.of("game")), config, "test");
    }

    private static UpdateInstanceDefaultsRequest defaultsRequest(String javaPath, boolean clear) {
        return UpdateInstanceDefaultsRequest.newBuilder()
                .setMaxMemoryMb(6144)
                .setIsolation("isolated")
                .setWindowWidth(1600)
                .setWindowHeight(900)
                .addExtraJvmArgs("-XX:+UseG1GC")
                .setJavaPath(javaPath == null ? "" : javaPath)
                .setClearJavaPath(clear)
                .build();
    }

    private static String readConfig(Path configDir) throws Exception {
        return Files.readString(configDir.resolve("config.json"), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------
    //  proto：新字段必须用新 tag，旧 tag 不动
    // ------------------------------------------------------------------

    @Test
    void protoFieldsUseAppendedTags() {
        assertEquals(7, InstanceDefaults.getDescriptor().findFieldByName("java_path").getNumber(),
                "InstanceDefaults.java_path 必须是新 tag 7（1~6 保持旧语义）");
        assertEquals(7, UpdateInstanceDefaultsRequest.getDescriptor()
                .findFieldByName("java_path").getNumber(), "请求的 java_path 与响应字段号对齐");
        assertEquals(8, UpdateInstanceDefaultsRequest.getDescriptor()
                .findFieldByName("clear_java_path").getNumber(), "显式清空位用新 tag 8");
        assertEquals(2, UpdateInstanceRequest.getDescriptor()
                .findFieldByName("clear_java_path").getNumber(), "UpdateInstanceRequest.clear_java_path = 2");
    }

    @Test
    void updateInstanceDefaultsRpcNowTakesTheDedicatedRequestType() {
        var method = CoreServiceGrpc.getUpdateInstanceDefaultsMethod();
        var schema = (io.grpc.protobuf.ProtoMethodDescriptorSupplier) method.getSchemaDescriptor();
        assertNotNull(schema);
        assertEquals("UpdateInstanceDefaultsRequest", schema.getMethodDescriptor()
                .getInputType().getName(), "写入默认值的入参必须是带 clear_java_path 的请求消息");
        assertEquals("InstanceDefaults", schema.getMethodDescriptor()
                .getOutputType().getName(), "响应保持 InstanceDefaults（旧客户端可继续读）");
    }

    // ------------------------------------------------------------------
    //  全局默认 Java：读 / 写 / 清空 / 持久化
    // ------------------------------------------------------------------

    @Test
    void getInstanceDefaultsReturnsConfiguredDefaultJava(@TempDir Path root) throws Exception {
        Path configDir = root.resolve("config");
        LauncherConfig config = LauncherConfig.defaults();
        config.setDefaultJavaPath(GLOBAL_JAVA);
        try (DataRoot dataRoot = DataRoot.open(configDir)) {
            Capture<InstanceDefaults> capture = new Capture<>();
            service(dataRoot, config).getInstanceDefaults(Empty.getDefaultInstance(), capture);
            assertEquals(GLOBAL_JAVA, capture.result().getJavaPath());
        }
    }

    @Test
    void updateInstanceDefaultsSetsAndPersistsDefaultJava(@TempDir Path root) throws Exception {
        Path configDir = root.resolve("config");
        LauncherConfig config = LauncherConfig.defaults();
        try (DataRoot dataRoot = DataRoot.open(configDir)) {
            Capture<InstanceDefaults> capture = new Capture<>();
            service(dataRoot, config).updateInstanceDefaults(
                    defaultsRequest(GLOBAL_JAVA, false), capture);
            assertEquals(GLOBAL_JAVA, capture.result().getJavaPath(), "响应要回显生效值");
        }

        String json = readConfig(configDir);
        assertTrue(json.contains("\"defaultJavaPath\""), "默认 Java 必须落盘：" + json);
        LauncherConfig reloaded = LauncherConfig.load(configDir);
        assertEquals(GLOBAL_JAVA, reloaded.defaultJavaPath(), "重启 Core 后仍然生效");
        assertEquals(6144, reloaded.instanceDefaults().maxMemoryMb(), "同时提交的其它默认值也要生效");
    }

    @Test
    void clearJavaPathRestoresAutomaticSelectionEvenWithStaleValue(@TempDir Path root) throws Exception {
        Path configDir = root.resolve("config");
        LauncherConfig config = LauncherConfig.defaults();
        config.setDefaultJavaPath(GLOBAL_JAVA);
        config.save(configDir);
        try (DataRoot dataRoot = DataRoot.open(configDir)) {
            Capture<InstanceDefaults> capture = new Capture<>();
            // 同时带 java_path 与 clear 时，clear 必须赢（UI 从"已选"切回"自动选择"就走这条）
            service(dataRoot, config).updateInstanceDefaults(
                    defaultsRequest(GLOBAL_JAVA, true), capture);
            assertEquals("", capture.result().getJavaPath(), "clear 必须清空，而不是又写回去");
        }
        assertEquals("", LauncherConfig.load(configDir).defaultJavaPath(),
                "清空后落盘也是未设置，重启后仍是自动选择");
    }

    @Test
    void oldClientFullSubmissionDoesNotWipeDefaultJava(@TempDir Path root) throws Exception {
        Path configDir = root.resolve("config");
        LauncherConfig config = LauncherConfig.defaults();
        config.setDefaultJavaPath(GLOBAL_JAVA);
        config.save(configDir);
        try (DataRoot dataRoot = DataRoot.open(configDir)) {
            Capture<InstanceDefaults> capture = new Capture<>();
            // 旧客户端不认识 java_path：全量提交时它是空串、也没有 clear 语义。
            // 语义必须是「保持现状」，否则用户每次改内存都会把默认 Java 清掉。
            service(dataRoot, config).updateInstanceDefaults(
                    defaultsRequest("", false), capture);
            assertEquals(GLOBAL_JAVA, capture.result().getJavaPath(), "空串 + 未清空 = 不修改");
        }
        assertEquals(GLOBAL_JAVA, LauncherConfig.load(configDir).defaultJavaPath());
    }

    // ------------------------------------------------------------------
    //  实例级 javaPath：显式清空 → 恢复跟随全局默认
    // ------------------------------------------------------------------

    @Test
    void instanceClearJavaPathRestoresFallback(@TempDir Path root) throws Exception {
        Path configDir = root.resolve("config");
        InstanceStore store = InstanceStore.open(configDir);
        Instance base = new Instance("inst-1", "实例", "1.20.1", INSTANCE_JAVA, 4096, 0,
                854, 480, GameDirectory.Isolation.ISOLATED, "", "", List.of(), List.of(),
                123L, 0L, 0L);
        store.put(base);
        InstanceServiceImpl service = new InstanceServiceImpl(
                GameDirectory.of(root.resolve("game")), store, id -> false, LauncherConfig.defaults());

        // 1) 不带 clear、java_path 传空串：历史语义 = 不修改（旧客户端回归保护）
        Capture<InstanceInfo> kept = new Capture<>();
        service.updateInstance(UpdateInstanceRequest.newBuilder()
                .setInstance(InstanceInfo.newBuilder()
                        .setInstanceId(base.id())
                        .setJavaPath("")
                        .setNotes("只改备注"))
                .build(), kept);
        assertEquals(INSTANCE_JAVA, kept.result().getJavaPath(), "空串仍表示「不修改」");
        assertEquals(INSTANCE_JAVA, InstanceStore.open(configDir).byId(base.id()).orElseThrow().javaPath());
        assertEquals("只改备注", kept.result().getNotes(), "其它字段照常更新");

        // 2) clear_java_path = true：实例 Java 被清空，启动时会回落到全局默认
        Capture<InstanceInfo> cleared = new Capture<>();
        service.updateInstance(UpdateInstanceRequest.newBuilder()
                .setInstance(InstanceInfo.newBuilder()
                        .setInstanceId(base.id())
                        .setJavaPath(INSTANCE_JAVA))   // 故意同时带旧值，clear 必须赢
                .setClearJavaPath(true)
                .build(), cleared);
        assertEquals("", cleared.result().getJavaPath(), "clear_java_path 必须真的清掉实例 pin");
        assertEquals("", InstanceStore.open(configDir).byId(base.id()).orElseThrow().javaPath(),
                "清空要落盘，重启后仍然是自动选择");
    }

    // ------------------------------------------------------------------
    //  启动优先级：实例 > 全局默认 > 自动选择
    // ------------------------------------------------------------------

    private static Instance instanceWithJava(String javaPath) {
        return new Instance("inst", "实例", "1.20.1", javaPath, 2048, 0,
                854, 480, GameDirectory.Isolation.ISOLATED, "", "", List.of(), List.of(),
                0L, 0L, 0L);
    }

    private static LaunchRequest requestWithJava(String javaPath) {
        return LaunchRequest.newBuilder().setJavaPath(javaPath).build();
    }

    @Test
    void launchPrefersInstanceJavaOverGlobalDefault() {
        JavaPathResolver.Resolution resolution = GameServiceImpl.resolveJavaPath(
                requestWithJava(""), instanceWithJava(INSTANCE_JAVA), () -> GLOBAL_JAVA);
        assertEquals(INSTANCE_JAVA, resolution.javaPath());
        assertEquals(JavaPathResolver.Source.INSTANCE, resolution.source());
    }

    @Test
    void launchFallsBackToGlobalDefaultWhenInstanceHasNoJava() {
        JavaPathResolver.Resolution resolution = GameServiceImpl.resolveJavaPath(
                requestWithJava(""), instanceWithJava(""), () -> GLOBAL_JAVA);
        assertEquals(GLOBAL_JAVA, resolution.javaPath());
        assertEquals(JavaPathResolver.Source.DEFAULT, resolution.source());
    }

    @Test
    void launchFallsBackToAutomaticSelectionWhenNothingConfigured() {
        JavaPathResolver.Resolution resolution = GameServiceImpl.resolveJavaPath(
                requestWithJava(""), instanceWithJava(""), () -> "");
        assertEquals(JavaPathResolver.Source.AUTO, resolution.source());
        assertTrue(resolution.automatic());
        assertEquals("", resolution.javaPath());

        // 没有实例、也没有全局默认（老兼容模式）同样应回落到自动选择
        assertEquals(JavaPathResolver.Source.AUTO,
                GameServiceImpl.resolveJavaPath(null, null, null).source());
    }

    @Test
    void clearingDefaultJavaAfterPinFallsBackToAutomatic() {
        // 用户先选了默认 Java（→ 全局默认生效），再点「自动选择」（clearDefaultJavaPath）
        Supplier<String> pinned = () -> GLOBAL_JAVA;
        assertEquals(JavaPathResolver.Source.DEFAULT,
                GameServiceImpl.resolveJavaPath(requestWithJava(""), instanceWithJava(""), pinned).source());

        LauncherConfig config = LauncherConfig.defaults();
        config.setDefaultJavaPath(GLOBAL_JAVA);
        config.clearDefaultJavaPath();
        assertEquals(JavaPathResolver.Source.AUTO,
                GameServiceImpl.resolveJavaPath(requestWithJava(""), instanceWithJava(""),
                        config::defaultJavaPath).source(),
                "清空后启动解析必须真的回到自动选择");
    }

    @Test
    void explicitLaunchRequestStillWinsOverInstancePin() {
        // 保留旧行为：LaunchRequest.java_path 是临时覆盖，优先级最高
        JavaPathResolver.Resolution resolution = GameServiceImpl.resolveJavaPath(
                requestWithJava("C:\\Temp\\jdk-8\\bin\\java.exe"),
                instanceWithJava(INSTANCE_JAVA), () -> GLOBAL_JAVA);
        assertEquals(JavaPathResolver.Source.REQUEST, resolution.source());
        assertFalse(resolution.automatic());
    }
}
