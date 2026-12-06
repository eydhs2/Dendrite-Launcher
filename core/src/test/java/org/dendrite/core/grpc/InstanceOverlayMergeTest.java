package org.dendrite.core.grpc;

import com.google.protobuf.Empty;
import io.grpc.stub.StreamObserver;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.fs.LauncherConfig;
import org.dendrite.core.instance.Instance;
import org.dendrite.core.instance.InstanceScanner;
import org.dendrite.core.instance.InstanceStore;
import org.dendrite.proto.v1.CreateInstanceRequest;
import org.dendrite.proto.v1.DeleteInstanceRequest;
import org.dendrite.proto.v1.DeleteInstanceResponse;
import org.dendrite.proto.v1.InstanceAvailability;
import org.dendrite.proto.v1.InstanceIconSource;
import org.dendrite.proto.v1.InstanceInfo;
import org.dendrite.proto.v1.InstanceIsolationMode;
import org.dendrite.proto.v1.InstanceList;
import org.dendrite.proto.v1.InstanceRef;
import org.dendrite.proto.v1.InstanceScanIssueList;
import org.dendrite.proto.v1.InstanceScanProblemKind;
import org.dendrite.proto.v1.LoaderKind;
import org.dendrite.proto.v1.UpdateInstanceRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 「扫描优先 + 清单叠加」的合并契约测试。
 *
 * <p>覆盖：扫描条目直接可见（无需创建实例）、不再自动 seed 写盘、叠加层按 versionId 合并、
 * 失效叠加层标「缺失」、懒创建叠加层、转为独立实例、扫描问题 RPC、图标来源、只读删除保护。
 */
class InstanceOverlayMergeTest {

    @TempDir
    Path root;

    private GameDirectory game;
    private Path configDir;
    private InstanceStore store;
    private InstanceServiceImpl service;

    @BeforeEach
    void setUp() throws IOException {
        game = GameDirectory.of(root.resolve("game"));
        Files.createDirectories(game.versionsDir());
        configDir = root.resolve("config");
        store = InstanceStore.open(configDir);
        service = new InstanceServiceImpl(game, store, id -> false, LauncherConfig.defaults());
    }

    // ------------------------------------------------------------------
    //  扫描优先：磁盘上的版本直接可见
    // ------------------------------------------------------------------

    @Test
    void scannedVersionsAppearWithoutAnyOverlay() throws IOException {
        versionDirWithJar("1.20.1");

        InstanceList list = capture(observer -> service.listInstances(Empty.getDefaultInstance(), observer));

        assertEquals(1, list.getInstancesCount());
        InstanceInfo info = list.getInstances(0);
        assertEquals("1.20.1", info.getInstanceId(), "纯扫描条目的 instance_id = 版本目录名");
        assertEquals("1.20.1", info.getVersionId());
        assertEquals("1.20.1", info.getName());
        assertFalse(info.getHasOverlay(), "没有叠加层配置，只是磁盘上的版本");
        assertEquals(InstanceAvailability.INSTANCE_AVAILABILITY_AVAILABLE, info.getAvailability());
        assertEquals(InstanceIsolationMode.INSTANCE_ISOLATION_MODE_SHARED, info.getIsolation());
        assertTrue(info.getSourceDir().endsWith("1.20.1"), info.getSourceDir());
        assertTrue(info.getManifestPath().endsWith("1.20.1.json"), info.getManifestPath());
        assertTrue(info.getManifestIsConventional());
        assertTrue(info.getHasPrimaryJar());
        assertEquals(InstanceIconSource.INSTANCE_ICON_SOURCE_VERSION, info.getIconSource(),
                "没有真实图标时如实标注 VERSION，UI 画版本色块");
        assertEquals("", list.getDefaultInstanceId(), "没有叠加层时没有默认实例");
        assertTrue(store.instances().isEmpty(), "列表不应偷偷写 instances.json");
    }

    @Test
    void listingDoesNotSeedOverlayToDisk() throws IOException {
        versionDirWithJar("1.20.1");
        versionDirWithJar("1.19.2");

        InstanceList ignored = capture(observer ->
                service.listInstances(Empty.getDefaultInstance(), observer));
        assertNotNull(ignored);

        assertFalse(Files.exists(configDir.resolve("instances.json")),
                "扫描优先后不再自动 seed：叠加层只存用户改过的配置");
        assertTrue(store.instances().isEmpty());
        assertEquals(0, store.instances().size());
    }

    @Test
    void overlayMergesIntoScannedVersionAndWins() throws IOException {
        versionDirWithJar("1.20.1");
        Instance managed = new Instance("managed-1", "我的 1.20.1", "1.20.1", "/java/bin/java",
                4096, 512, 1920, 1080, GameDirectory.Isolation.ISOLATED, "", "备注",
                List.of("-Dtest=true"), List.of("--demo"), 111L, 222L, 333L);
        store.put(managed);

        InstanceList list = capture(observer -> service.listInstances(Empty.getDefaultInstance(), observer));

        assertEquals(1, list.getInstancesCount(), "同一版本只能出现一次：叠加层赢");
        InstanceInfo info = list.getInstances(0);
        assertEquals("managed-1", info.getInstanceId());
        assertEquals("我的 1.20.1", info.getName());
        assertEquals("1.20.1", info.getVersionId());
        assertTrue(info.getHasOverlay());
        assertEquals(InstanceAvailability.INSTANCE_AVAILABILITY_AVAILABLE, info.getAvailability());
        assertEquals(InstanceIsolationMode.INSTANCE_ISOLATION_MODE_ISOLATED, info.getIsolation());
        assertEquals("/java/bin/java", info.getJavaPath());
        assertEquals(4096, info.getMaxMemoryMb());
        assertEquals(512, info.getMinMemoryMb());
        assertEquals(List.of("-Dtest=true"), info.getExtraJvmArgsList());
        assertEquals(222L, info.getLastPlayedAtMs());
        assertEquals("managed-1", list.getDefaultInstanceId());
    }

    @Test
    void overlayPointingToMissingVersionIsMarkedMissing() throws IOException {
        versionDirWithJar("1.20.1");
        store.put(new Instance("missing-1", "已失效实例", "gone-version", "", 2048, 0,
                854, 480, GameDirectory.Isolation.ISOLATED, "", "", List.of(), List.of(),
                0L, 0L, 0L));

        InstanceList list = capture(observer -> service.listInstances(Empty.getDefaultInstance(), observer));

        assertEquals(2, list.getInstancesCount());
        InstanceInfo missing = list.getInstances(1);
        assertEquals("missing-1", missing.getInstanceId());
        assertEquals(InstanceAvailability.INSTANCE_AVAILABILITY_MISSING, missing.getAvailability(),
                "失效叠加层必须能在列表里看出「缺失」");
        assertTrue(missing.getHasOverlay());
        assertFalse(missing.getVersionInstalled());
        assertEquals("gone-version", missing.getVersionId());
        assertEquals("gone-version", missing.getGameVersion(), "版本字段本身不该变，只是本目录没装");
        assertEquals("1.20.1", list.getInstances(0).getVersionId(), "可用的排前面");
    }

    @Test
    void fallbackManifestVersionIsVisibleWithManifestPath() throws IOException {
        versionDirWithJar("1.20.1");
        Path dir = versionDir("fallback-profile");
        writeJson(dir.resolve("custom-name.json"),
                manifest("fallback-profile", "1.20.1",
                        "net.fabricmc.loader.impl.launch.knot.KnotClient",
                        "net.fabricmc:fabric-loader:0.15.7"));

        instance("fallback-profile").ifPresentOrElse(info -> {
            assertEquals(LoaderKind.LOADER_KIND_FABRIC, info.getLoader());
            assertEquals("0.15.7", info.getLoaderVersion());
            assertEquals("1.20.1", info.getGameVersion());
            assertFalse(info.getManifestIsConventional());
            assertTrue(info.getManifestPath().endsWith("custom-name.json"), info.getManifestPath());
            assertFalse(info.getHasPrimaryJar(), "Fabric 子版本不带 jar 属于正常");
        }, () -> fail("回退清单版本应直接可见"));
    }

    // ------------------------------------------------------------------
    //  扫描问题列表
    // ------------------------------------------------------------------

    @Test
    void listInstancesCarriesScanProblemsAndStats() throws IOException {
        versionDir("bad-json");
        Path dir = game.versionsDir().resolve("bad-json");
        writeJson(dir.resolve("bad-json.json"), "{not json");
        versionDir("empty-dir");

        InstanceList list = capture(observer -> service.listInstances(Empty.getDefaultInstance(), observer));

        assertEquals(0, list.getInstancesCount());
        assertEquals(2, list.getScanProblemsCount(), "坏 JSON + 空目录都要带回来");
        assertTrue(list.getScanProblemsList().stream().anyMatch(problem ->
                problem.getKind() == InstanceScanProblemKind.INSTANCE_SCAN_PROBLEM_KIND_MALFORMED_MANIFEST));
        assertTrue(list.getScanProblemsList().stream().anyMatch(problem ->
                problem.getKind() == InstanceScanProblemKind.INSTANCE_SCAN_PROBLEM_KIND_EMPTY_DIRECTORY));
        assertTrue(list.getScanProblemsList().stream().allMatch(problem ->
                !problem.getDirectoryPath().isBlank() && problem.getBlocking()));
        assertEquals(2, list.getScanStats().getScannedDirectories());
        assertEquals(2, list.getScanStats().getFailedDirectories());
    }

    @Test
    void listInstanceScanIssuesRpcReturnsProblemsAndStats() throws IOException {
        Path dir = versionDir("bad-json");
        writeJson(dir.resolve("bad-json.json"), "{not json");

        InstanceScanIssueList issues = capture(observer -> service.listInstanceScanIssues(
                Empty.getDefaultInstance(), observer));

        assertEquals(1, issues.getProblemsCount());
        assertEquals(InstanceScanProblemKind.INSTANCE_SCAN_PROBLEM_KIND_MALFORMED_MANIFEST,
                issues.getProblems(0).getKind());
        assertTrue(issues.getProblems(0).getManifestPath().endsWith("bad-json.json"));
        assertEquals(1, issues.getStats().getScannedDirectories());
        assertTrue(issues.getStats().getElapsedMs() >= 0);
    }

    @Test
    void secondListUsesIncrementalScanCache() throws IOException {
        for (int i = 0; i < 5; i++) {
            versionDirWithJar("scan-" + i);
        }
        InstanceScanner scanner = new InstanceScanner(game);
        InstanceServiceImpl cachedService =
                new InstanceServiceImpl(game, store, id -> false, LauncherConfig.defaults(), scanner);

        InstanceList warmed = capture(observer ->
                cachedService.listInstances(Empty.getDefaultInstance(), observer));
        assertNotNull(warmed);
        InstanceList second = capture(observer -> cachedService.listInstances(Empty.getDefaultInstance(), observer));

        assertEquals(5, second.getScanStats().getCacheHits());
        assertTrue(second.getScanStats().getIncremental());
        assertEquals(5, second.getInstancesCount());
    }

    // ------------------------------------------------------------------
    //  叠加层懒创建 / 转为独立实例
    // ------------------------------------------------------------------

    @Test
    void updatingScannedEntryCreatesOverlayLazily() throws IOException {
        versionDirWithJar("1.20.1");

        InstanceInfo updated = capture(saved -> service.updateInstance(UpdateInstanceRequest
                .newBuilder()
                .setInstance(InstanceInfo.newBuilder()
                        .setInstanceId("1.20.1")
                        .setName("重命名后的实例")
                        .setMaxMemoryMb(6144))
                .build(), saved));

        assertNotEquals("1.20.1", updated.getInstanceId(), "改设置后应生成稳定的叠加层 ID");
        assertEquals("重命名后的实例", updated.getName());
        assertEquals(6144, updated.getMaxMemoryMb());
        assertTrue(updated.getHasOverlay());
        assertEquals(1, store.instances().size());
        assertEquals("1.20.1", store.instances().get(0).versionId());
        assertEquals(GameDirectory.Isolation.SHARED, store.instances().get(0).isolation(),
                "扫描条目默认共享：不能擅自把用户已有的 mods/saves 隔离掉");
    }

    @Test
    void promotingScannedEntryCreatesIndependentInstance() throws IOException {
        versionDirWithJar("1.20.1");

        InstanceInfo promoted = capture(created -> service.createInstance(CreateInstanceRequest
                .newBuilder()
                .setName("独立实例")
                .setGameVersion("1.20.1")
                .setIsolation(InstanceIsolationMode.INSTANCE_ISOLATION_MODE_ISOLATED)
                .setMaxMemoryMb(4096)
                .build(), created));

        assertNotEquals("1.20.1", promoted.getInstanceId());
        assertTrue(promoted.getHasOverlay());
        assertEquals("1.20.1", promoted.getVersionId());
        assertEquals(InstanceIsolationMode.INSTANCE_ISOLATION_MODE_ISOLATED, promoted.getIsolation());
        assertEquals(game.versionDir("1.20.1").toString(), promoted.getMinecraftDir());
        assertTrue(Files.isDirectory(game.versionDir("1.20.1").resolve("mods")),
                "隔离实例应建好独立数据目录骨架");
        InstanceList list = capture(observer -> service.listInstances(Empty.getDefaultInstance(), observer));
        assertEquals(1, list.getInstancesCount(), "同一版本不会因为「转为独立实例」出现两条");
        assertEquals(promoted.getInstanceId(), list.getInstances(0).getInstanceId());
    }

    @Test
    void deletingScanOnlyEntryDoesNotTouchDisk() throws IOException {
        versionDirWithJar("1.20.1");

        DeleteInstanceResponse response = capture(observer -> service.deleteInstance(
                DeleteInstanceRequest.newBuilder()
                .setInstanceId("1.20.1")
                .setDeleteGameFiles(true)
                .build(), observer));

        assertFalse(response.getDeleted());
        assertTrue(response.getReason().contains("磁盘"), response.getReason());
        assertTrue(Files.isRegularFile(game.versionDir("1.20.1").resolve("1.20.1.json")),
                "扫描条目删除不得动磁盘");
        assertTrue(store.instances().isEmpty());
    }

    @Test
    void deletingMissingOverlayRemovesOnlyConfiguration() throws IOException {
        store.put(new Instance("missing-1", "失效", "gone", "", 2048, 0, 854, 480,
                GameDirectory.Isolation.ISOLATED, "", "", List.of(), List.of(), 0L, 0L, 0L));

        DeleteInstanceResponse response = capture(observer -> service.deleteInstance(
                DeleteInstanceRequest.newBuilder()
                        .setInstanceId("missing-1").build(), observer));

        assertTrue(response.getDeleted());
        assertTrue(store.instances().isEmpty());
    }

    @Test
    void getInstanceWorksForScannedEntry() throws IOException {
        versionDirWithJar("1.20.1");

        InstanceInfo info = capture(saved -> service.getInstance(
                InstanceRef.newBuilder().setInstanceId("1.20.1").build(), saved));

        assertEquals("1.20.1", info.getInstanceId());
        assertFalse(info.getHasOverlay());
        assertEquals(InstanceAvailability.INSTANCE_AVAILABILITY_AVAILABLE, info.getAvailability());
    }

    // ------------------------------------------------------------------
    //  图标来源（不伪造）
    // ------------------------------------------------------------------

    @Test
    void iconSourceReflectsRealOrigin() throws Exception {
        versionDirWithJar("1.20.1");
        versionDirWithJar("with-icon");
        writePng(game.versionDir("with-icon").resolve("icon.png"), Color.BLUE);
        Path custom = root.resolve("custom.png");
        writePng(custom, Color.RED);
        store.put(new Instance("custom-icon", "自定义图标", "1.20.1", "", 2048, 0, 854, 480,
                GameDirectory.Isolation.SHARED, custom.toString(), "", List.of(), List.of(),
                0L, 0L, 0L));

        InstanceList list = capture(observer -> service.listInstances(Empty.getDefaultInstance(), observer));

        InstanceInfo withoutIcon = list.getInstancesList().stream()
                .filter(info -> info.getVersionId().equals("with-icon")).findFirst().orElseThrow();
        assertEquals(InstanceIconSource.INSTANCE_ICON_SOURCE_DIRECTORY,
                withoutIcon.getIconSource(), "版本目录 icon.png 应标记 DIRECTORY");
        InstanceInfo customIcon = list.getInstancesList().stream()
                .filter(info -> info.getInstanceId().equals("custom-icon")).findFirst().orElseThrow();
        assertEquals(InstanceIconSource.INSTANCE_ICON_SOURCE_USER_CUSTOM,
                customIcon.getIconSource(), "用户自定义图标应标记 USER_CUSTOM");
    }

    // ------------------------------------------------------------------
    //  工具
    // ------------------------------------------------------------------

    private interface Call<T> {
        void run(StreamObserver<T> observer);
    }

    private static <T> T capture(Call<T> call) {
        Capture<T> capture = new Capture<>();
        call.run(capture);
        return capture.single();
    }

    private java.util.Optional<InstanceInfo> instance(String versionId) {
        InstanceList list = capture(observer -> service.listInstances(Empty.getDefaultInstance(), observer));
        return list.getInstancesList().stream()
                .filter(info -> info.getInstanceId().equals(versionId)).findFirst();
    }

    private Path versionDir(String id) throws IOException {
        Path dir = game.versionsDir().resolve(id);
        Files.createDirectories(dir);
        return dir;
    }

    private void versionDirWithJar(String id) throws IOException {
        Path dir = versionDir(id);
        writeJson(dir.resolve(id + ".json"), manifest(id, null,
                "net.minecraft.client.main.Main"));
        Files.write(dir.resolve(id + ".jar"), new byte[0]);
    }

    private static void writeJson(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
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

    private static String manifest(String id, String inheritsFrom, String mainClass,
                                   String... libraries) {
        StringBuilder json = new StringBuilder("{\"id\":\"").append(id).append('"');
        if (inheritsFrom != null && !inheritsFrom.isBlank()) {
            json.append(",\"inheritsFrom\":\"").append(inheritsFrom).append('"');
        }
        if (mainClass != null && !mainClass.isBlank()) {
            json.append(",\"mainClass\":\"").append(mainClass).append('"');
        }
        if (libraries.length > 0) {
            json.append(",\"libraries\":[");
            for (int i = 0; i < libraries.length; i++) {
                if (i > 0) {
                    json.append(',');
                }
                json.append("{\"name\":\"").append(libraries[i]).append("\"}");
            }
            json.append(']');
        }
        return json.append('}').toString();
    }

    private static final class Capture<T> implements StreamObserver<T> {
        private final List<T> values = new ArrayList<>();
        private Throwable error;
        private boolean completed;

        @Override
        public void onNext(T value) {
            values.add(value);
        }

        @Override
        public void onError(Throwable throwable) {
            error = throwable;
        }

        @Override
        public void onCompleted() {
            completed = true;
        }

        T single() {
            assertNull(error, "调用不应失败：" + error);
            assertTrue(completed);
            assertEquals(1, values.size());
            return values.get(0);
        }
    }
}
