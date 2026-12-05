package org.dendrite.core.grpc;

import com.google.protobuf.Empty;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Server;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.instance.Instance;
import org.dendrite.core.instance.InstanceIconResolver;
import org.dendrite.core.instance.InstanceStore;
import org.dendrite.proto.v1.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class InstanceServiceImplTest {
    @TempDir Path root;

    @Test
    void readonlyIconFieldsUseAppendedProtocolNumbers() {
        assertEquals(13, InstanceInfo.getDescriptor().findFieldByName("icon_path").getNumber());
        assertEquals(22, InstanceInfo.getDescriptor().findFieldByName("icon_data_url").getNumber());
        assertEquals(23, InstanceInfo.getDescriptor().findFieldByName("default_icon_key").getNumber());
    }

    @Test
    void grpcCreateGetListUpdateAndCloneCarryIconsAndResetPersists() throws Exception {
        GameDirectory game = GameDirectory.of(root.resolve("game"));
        Path config = root.resolve("config");
        InstanceStore store = InstanceStore.open(config);
        String version = "fabric-loader-0.16.0-1.20.1";
        game.ensureLayout(version, GameDirectory.Isolation.SHARED);
        Files.writeString(game.versionJson(version), "{\"id\":\"" + version + "\"}");
        Path versionIcon = game.versionDir(version).resolve("icon.png");
        writePng(versionIcon, Color.BLUE);
        Path custom = root.resolve("custom.png");
        writePng(custom, Color.RED);
        Server server = NettyServerBuilder.forAddress(new java.net.InetSocketAddress("127.0.0.1", 0))
                .addService(new InstanceServiceImpl(game, store, id -> false)).build().start();
        ManagedChannel channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.getPort())
                .usePlaintext().build();
        try {
            var client = InstanceServiceGrpc.newBlockingStub(channel).withDeadlineAfter(20, TimeUnit.SECONDS);
            InstanceInfo created = client.createInstance(CreateInstanceRequest.newBuilder()
                    .setName("测试实例").setGameVersion(version).setMaxMemoryMb(3072)
                    .setIsolation(InstanceIsolationMode.INSTANCE_ISOLATION_MODE_SHARED)
                    .setIconPath(custom.toString()).build());
            assertEquals(custom.toString(), created.getIconPath());
            assertEquals("fabric", created.getDefaultIconKey());
            assertEquals(LoaderKind.LOADER_KIND_FABRIC, created.getLoader());
            assertEquals(Color.RED.getRGB(), pixel(created));

            InstanceRef ref = InstanceRef.newBuilder().setInstanceId(created.getInstanceId()).build();
            assertEquals(created, client.getInstance(ref));
            assertEquals(created, client.listInstances(Empty.getDefaultInstance()).getInstances(0));

            InstanceInfo retained = client.updateInstance(UpdateInstanceRequest.newBuilder()
                    .setInstance(created.toBuilder().setName("改名").setNotes("保留备注")
                            .addExtraJvmArgs("-Dtest=true")).build());
            assertEquals(custom.toString(), retained.getIconPath(), "整包更新未改路径应保留");
            assertEquals(Color.RED.getRGB(), pixel(retained));

            InstanceInfo reset = client.updateInstance(UpdateInstanceRequest.newBuilder()
                    .setInstance(retained.toBuilder().setIconPath("")
                            .setIconDataUrl("客户端伪造图片").setDefaultIconKey("伪造键")).build());
            assertEquals("", reset.getIconPath(), "空路径明确清除，不得保留旧值");
            assertEquals(Color.BLUE.getRGB(), pixel(reset), "清除后发现版本目录图标");
            assertEquals("fabric", reset.getDefaultIconKey());
            assertEquals("改名", reset.getName());
            assertEquals("保留备注", reset.getNotes());
            assertEquals(3072, reset.getMaxMemoryMb());
            assertEquals(List.of("-Dtest=true"), reset.getExtraJvmArgsList());
            assertEquals(retained.getCreatedAtMs(), reset.getCreatedAtMs());
            assertEquals("", InstanceStore.open(config).byId(created.getInstanceId()).orElseThrow().iconPath());
            String persisted = Files.readString(config.resolve("instances.json"));
            assertFalse(persisted.contains("iconDataUrl"));
            assertFalse(persisted.contains("icon_data_url"));
            assertFalse(persisted.contains("defaultIconKey"));
            assertFalse(persisted.contains("客户端伪造图片"));
            assertFalse(persisted.contains("data:image/png;base64,"));
            assertEquals(reset, client.getInstance(ref));
            assertEquals(reset, client.listInstances(Empty.getDefaultInstance()).getInstances(0));

            InstanceInfo clone = client.cloneInstance(CloneInstanceRequest.newBuilder()
                    .setSourceInstanceId(created.getInstanceId()).setNewName("副本").build());
            assertEquals("", clone.getIconPath());
            assertEquals(reset.getIconDataUrl(), clone.getIconDataUrl());

            // 自动发现失败时返回真正的类路径默认图标，而非配置路径或前端素材键。
            Files.writeString(versionIcon, "损坏图片");
            InstanceInfo fallback = client.getInstance(ref);
            assertEquals("", fallback.getIconPath());
            assertEquals(InstanceIconResolver.resolveIcon("", game.versionDir(version),
                    LoaderKind.LOADER_KIND_FABRIC).dataUrl(), fallback.getIconDataUrl());
            if (!fallback.getIconDataUrl().isEmpty()) {
                assertNotNull(decode(fallback.getIconDataUrl()));
            }
            assertEquals(2, client.listInstances(Empty.getDefaultInstance()).getInstancesCount(),
                    "默认素材缺失也不能使列表失败");
        } finally {
            channel.shutdownNow();
            server.shutdownNow();
            assertTrue(channel.awaitTermination(5, TimeUnit.SECONDS));
            assertTrue(server.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void listSurvivesBadCustomIconsAndDoesNotRewriteConfiguredPath() throws Exception {
        GameDirectory game = GameDirectory.of(root.resolve("game"));
        InstanceStore store = InstanceStore.open(root.resolve("config"));
        InstanceServiceImpl service = new InstanceServiceImpl(game, store, null);
        Path broken = root.resolve("broken.png");
        Files.writeString(broken, "损坏");
        for (String path : List.of(broken.toString(), root.resolve("missing.png").toString(), "\u0000")) {
            Capture<InstanceInfo> created = new Capture<>();
            service.createInstance(CreateInstanceRequest.newBuilder().setGameVersion("1.20.1")
                    .setName("坏图标").setIconPath(path).build(), created);
            assertEquals(path, created.single().getIconPath());
            assertEquals("grass", created.single().getDefaultIconKey());
            String expected = InstanceIconResolver.resolveIcon("", game.versionDir("1.20.1"),
                    LoaderKind.LOADER_KIND_VANILLA).dataUrl();
            assertEquals(expected, created.single().getIconDataUrl());
            if (!expected.isEmpty()) {
                assertNotNull(decode(created.single().getIconDataUrl()));
            }
        }
        Capture<InstanceList> listed = new Capture<>();
        service.listInstances(Empty.getDefaultInstance(), listed);
        assertEquals(3, listed.single().getInstancesCount());
        assertEquals(3, store.instances().size());
    }

    @Test
    void resetWithoutVersionIconReturnsDefaultAndPreservesOtherConfiguration() throws Exception {
        GameDirectory game = GameDirectory.of(root.resolve("game"));
        Path config = root.resolve("config");
        InstanceStore store = InstanceStore.open(config);
        Path custom = root.resolve("custom.png");
        writePng(custom, Color.RED);
        Instance base = new Instance("test-id", "原名", "1.20.1", "java-test", 4096, 512,
                1920, 1080, GameDirectory.Isolation.ISOLATED, custom.toString(), "备注",
                List.of("-Dtest=true"), List.of("--demo"), 123, 456, 789);
        store.put(base);
        InstanceServiceImpl service = new InstanceServiceImpl(game, store, id -> true);
        Capture<InstanceInfo> fetched = new Capture<>();
        service.getInstance(InstanceRef.newBuilder().setInstanceId(base.id()).build(), fetched);
        Capture<InstanceInfo> updated = new Capture<>();
        service.updateInstance(UpdateInstanceRequest.newBuilder().setInstance(fetched.single().toBuilder()
                .setIconPath("").setIconDataUrl("忽略只读数据")).build(), updated);
        InstanceInfo reset = updated.single();
        assertEquals("", reset.getIconPath());
        assertEquals("grass", reset.getDefaultIconKey());
        assertTrue(reset.getIsRunning());
        String expected = InstanceIconResolver.resolveIcon("", game.versionDir(base.versionId()),
                LoaderKind.LOADER_KIND_VANILLA).dataUrl();
        assertEquals(expected, reset.getIconDataUrl());
        if (!expected.isEmpty()) {
            assertNotNull(decode(reset.getIconDataUrl()));
        }
        Instance reloaded = InstanceStore.open(config).byId(base.id()).orElseThrow();
        assertEquals(new Instance(base.id(), base.name(), base.versionId(), base.javaPath(),
                base.maxMemoryMb(), base.minMemoryMb(), base.windowWidth(), base.windowHeight(),
                base.isolation(), "", base.notes(), base.extraJvmArgs(), base.extraGameArgs(),
                base.createdAtMs(), base.lastPlayedAtMs(), base.totalPlayTimeMs()), reloaded,
                "重置只能改变图标路径，其他持久化字段不变");
    }

    private static void writePng(Path path, Color color) throws Exception {
        BufferedImage image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        try {
            graphics.setColor(color);
            graphics.fillRect(0, 0, 16, 16);
        } finally {
            graphics.dispose();
        }
        assertTrue(ImageIO.write(image, "png", path.toFile()));
    }

    private static int pixel(InstanceInfo info) throws Exception {
        return decode(info.getIconDataUrl()).getRGB(0, 0);
    }

    private static BufferedImage decode(String data) throws Exception {
        assertTrue(data.startsWith("data:image/png;base64,"));
        var image = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder()
                .decode(data.substring("data:image/png;base64,".length()))));
        assertNotNull(image);
        return image;
    }

    private static final class Capture<T> implements StreamObserver<T> {
        private final List<T> values = new ArrayList<>();
        private Throwable error;
        private boolean completed;

        @Override public void onNext(T value) { values.add(value); }
        @Override public void onError(Throwable throwable) { error = throwable; }
        @Override public void onCompleted() { completed = true; }

        T single() {
            assertNull(error);
            assertTrue(completed);
            assertEquals(1, values.size());
            return values.get(0);
        }
    }
}
