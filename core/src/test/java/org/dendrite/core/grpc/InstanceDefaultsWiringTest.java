package org.dendrite.core.grpc;

import io.grpc.stub.StreamObserver;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.fs.LauncherConfig;
import org.dendrite.core.instance.Instance;
import org.dendrite.core.instance.InstanceStore;
import org.dendrite.proto.v1.CreateInstanceRequest;
import org.dendrite.proto.v1.InstanceInfo;
import org.dendrite.proto.v1.InstanceIsolationMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 创建实例时「全局默认值」是否真的生效。
 *
 * <p>为什么值得单独测：默认值散落在配置、协议与业务三处，最容易出现
 * "设置页改了、新建实例还是 2048" 这种假通过。这里直接走服务实现，不碰网络。
 */
class InstanceDefaultsWiringTest {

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
    }

    private static Instance create(LauncherConfig config, @TempDir Path root,
                                  CreateInstanceRequest request) {
        GameDirectory game = GameDirectory.of(root.resolve("minecraft"));
        InstanceStore store = InstanceStore.open(root.resolve("config"));
        InstanceServiceImpl service = new InstanceServiceImpl(game, store, id -> false, config);
        Capture<InstanceInfo> capture = new Capture<>();
        service.createInstance(request, capture);
        String instanceId = capture.result().getInstanceId();
        return store.resolve(instanceId).orElseThrow();
    }

    @Test
    void createInstanceUsesGlobalDefaults(@TempDir Path root) {
        LauncherConfig config = LauncherConfig.defaults();
        config.applyInstanceDefaults(new LauncherConfig.InstanceDefaults(
                6144, false, 1600, 900,
                List.of("-XX:+UseG1GC"), List.of("--demo")));

        Instance instance = create(config, root, CreateInstanceRequest.newBuilder()
                .setName("默认值实例")
                .setGameVersion("1.20.1")
                .build());

        assertEquals(6144, instance.maxMemoryMb());
        assertFalse((instance.isolation() == GameDirectory.Isolation.ISOLATED), "默认值里的「共享」必须落到实例上");
        assertEquals(1600, instance.windowWidth());
        assertEquals(900, instance.windowHeight());
        assertEquals(List.of("-XX:+UseG1GC"), instance.extraJvmArgs());
        assertEquals(List.of("--demo"), instance.extraGameArgs());
    }

    @Test
    void explicitRequestValuesWinOverDefaults(@TempDir Path root) {
        LauncherConfig config = LauncherConfig.defaults();
        config.applyInstanceDefaults(new LauncherConfig.InstanceDefaults(
                6144, false, 1600, 900, List.of(), List.of()));

        Instance instance = create(config, root, CreateInstanceRequest.newBuilder()
                .setName("覆盖实例")
                .setGameVersion("1.20.1")
                .setMaxMemoryMb(3072)
                .setIsolation(InstanceIsolationMode.INSTANCE_ISOLATION_MODE_ISOLATED)
                .build());

        assertEquals(3072, instance.maxMemoryMb(), "显式请求要压过默认值");
        assertTrue((instance.isolation() == GameDirectory.Isolation.ISOLATED), "显式请求的隔离模式要压过默认值");
        // 请求里没有窗口字段，仍应跟随默认值
        assertEquals(1600, instance.windowWidth());
    }

    @Test
    void unspecifiedIsolationFollowsDefaults(@TempDir Path root) {
        LauncherConfig isolatedByDefault = LauncherConfig.defaults();
        Instance isolated = create(isolatedByDefault, root.resolve("a"),
                CreateInstanceRequest.newBuilder().setName("A").setGameVersion("1.20.1").build());
        assertTrue((isolated.isolation() == GameDirectory.Isolation.ISOLATED));

        LauncherConfig sharedByDefault = LauncherConfig.defaults();
        sharedByDefault.applyInstanceDefaults(new LauncherConfig.InstanceDefaults(
                2048, false, 854, 480, List.of(), List.of()));
        Instance shared = create(sharedByDefault, root.resolve("b"),
                CreateInstanceRequest.newBuilder().setName("B").setGameVersion("1.20.1").build());
        assertFalse((shared.isolation() == GameDirectory.Isolation.ISOLATED));
    }

    @Test
    void withoutConfigTheFallbackStaysSane(@TempDir Path root) {
        // 没有注入配置（老调用方/测试路径）：必须退化为可用缺省，而不是 0
        GameDirectory game = GameDirectory.of(root.resolve("minecraft"));
        InstanceStore store = InstanceStore.open(root.resolve("config"));
        InstanceServiceImpl service = new InstanceServiceImpl(game, store, id -> false);
        Capture<InstanceInfo> capture = new Capture<>();
        service.createInstance(CreateInstanceRequest.newBuilder()
                .setName("裸建").setGameVersion("1.20.1").build(), capture);
        Instance instance = store.resolve(capture.result().getInstanceId()).orElseThrow();
        assertEquals(LauncherConfig.FALLBACK_MAX_MEMORY_MB, instance.maxMemoryMb());
        assertEquals(LauncherConfig.FALLBACK_WINDOW_WIDTH, instance.windowWidth());
        assertTrue((instance.isolation() == GameDirectory.Isolation.ISOLATED));
        assertTrue(instance.extraJvmArgs().isEmpty());
    }

    @Test
    void extraArgsAreCopiedNotShared(@TempDir Path root) {
        // 默认值里的列表不能被实例直接持有（否则后续改设置会连带改已有实例）
        List<String> mutable = new ArrayList<>(List.of("-Xmx1G"));
        LauncherConfig config = LauncherConfig.defaults();
        config.applyInstanceDefaults(new LauncherConfig.InstanceDefaults(
                2048, true, 854, 480, mutable, List.of()));
        Instance first = create(config, root, CreateInstanceRequest.newBuilder()
                .setName("第一个").setGameVersion("1.20.1").build());
        mutable.add("-Xmx2G");
        assertEquals(List.of("-Xmx1G"), first.extraJvmArgs());
    }
}
