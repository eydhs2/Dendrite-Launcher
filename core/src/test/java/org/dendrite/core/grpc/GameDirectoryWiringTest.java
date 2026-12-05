package org.dendrite.core.grpc;

import io.grpc.stub.StreamObserver;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.fs.LauncherConfig;
import org.dendrite.core.instance.InstanceStore;
import org.dendrite.proto.v1.AddGameDirectoryRequest;
import org.dendrite.proto.v1.GameDirectoryEntry;
import org.dendrite.proto.v1.GameDirectoryList;
import org.dendrite.proto.v1.InstanceInfo;
import org.dendrite.proto.v1.RemoveGameDirectoryRequest;
import org.dendrite.proto.v1.SetActiveGameDirectoryRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 多游戏目录管理的离线回归。
 *
 * <p>守四件事：
 * <ol>
 *   <li>清单里一定包含「当前生效」与「平台默认」，并且只有一个被标成生效；</li>
 *   <li>版本数是**真实统计**出来的（只数有版本 JSON 的目录），不是 0 也不是拍脑袋；</li>
 *   <li>添加是幂等的、移除当前目录要被拒绝、切到不存在的目录要被拒绝；</li>
 *   <li>切换后 `restart_required=true`，并且有游戏在跑时必须拒绝切换。</li>
 * </ol>
 */
class GameDirectoryWiringTest {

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
            return value.get();
        }

        String errorMessage() {
            return error == null ? null : String.valueOf(
                    ((io.grpc.StatusRuntimeException) error).getStatus().getDescription());
        }
    }

    /** 造一个"看起来像游戏目录"的目录：versions/<id>/<id>.json。 */
    private static void fakeVersion(Path gameRoot, String versionId) throws Exception {
        Path dir = gameRoot.resolve("versions").resolve(versionId);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(versionId + ".json"), "{\"id\":\"" + versionId + "\"}");
    }

    /** 造一个 CoreServiceImpl；DataRoot 要开锁，调用方负责 try-with-resources 关闭。 */
    private static CoreServiceImpl service(org.dendrite.core.fs.DataRoot dataRoot, Path gameRoot,
                                           LauncherConfig config, boolean anyRunning) {
        CoreServiceImpl impl = new CoreServiceImpl(
                null, dataRoot, GameDirectory.of(gameRoot), config, "test");
        impl.onCheckGameRunning(() -> anyRunning);
        return impl;
    }

    @Test
    void listContainsActiveAndPlatformDefaultWithRealVersionCounts(@TempDir Path root) throws Exception {
        Path configDir = root.resolve("config");
        Path gameRoot = root.resolve("minecraft");
        Files.createDirectories(configDir);
        fakeVersion(gameRoot, "1.20.1");
        fakeVersion(gameRoot, "1.21.1");

        LauncherConfig config = LauncherConfig.defaults();
        config.setGameDirectory(gameRoot.toString());
        try (var dataRoot = org.dendrite.core.fs.DataRoot.open(configDir)) {
            CoreServiceImpl impl = service(dataRoot, gameRoot, config, false);

        Capture<GameDirectoryList> capture = new Capture<>();
        impl.listGameDirectories(com.google.protobuf.Empty.getDefaultInstance(), capture);
        GameDirectoryList list = capture.result();

        assertNotNull(list);
        assertEquals(1, list.getDirectoriesList().stream().filter(GameDirectoryEntry::getIsActive).count(),
                "生效目录必须恰好一个");
        GameDirectoryEntry active = list.getDirectoriesList().stream()
                .filter(GameDirectoryEntry::getIsActive).findFirst().orElseThrow();
        assertEquals(gameRoot.toAbsolutePath().normalize().toString(), active.getPath());
        assertTrue(active.getExists());
        assertEquals(2, active.getVersionCount(), "版本数必须是真实统计");
        assertTrue(list.getDirectoriesList().stream().anyMatch(GameDirectoryEntry::getIsPlatformDefault),
                "清单里要能看到平台默认目录，用户才知道还能回到默认");
        }
    }

    @Test
    void addIsIdempotentAndRejectsMissingPaths(@TempDir Path root) throws Exception {
        Path configDir = root.resolve("config");
        Path gameRoot = root.resolve("minecraft");
        Path other = root.resolve("another-mc");
        Files.createDirectories(configDir);
        Files.createDirectories(other);
        fakeVersion(other, "1.16.5");

        LauncherConfig config = LauncherConfig.defaults();
        config.setGameDirectory(gameRoot.toString());
        try (var dataRoot = org.dendrite.core.fs.DataRoot.open(configDir)) {
            CoreServiceImpl impl = service(dataRoot, gameRoot, config, false);

        Capture<GameDirectoryList> first = new Capture<>();
        impl.addGameDirectory(AddGameDirectoryRequest.newBuilder()
                .setPath(other.toString()).build(), first);
        long afterFirst = first.result().getDirectoriesList().stream()
                .filter(entry -> entry.getPath().equals(other.toAbsolutePath().normalize().toString()))
                .count();
        assertEquals(1, afterFirst);

        Capture<GameDirectoryList> second = new Capture<>();
        impl.addGameDirectory(AddGameDirectoryRequest.newBuilder()
                .setPath(other.toString()).build(), second);
        long afterSecond = second.result().getDirectoriesList().stream()
                .filter(entry -> entry.getPath().equals(other.toAbsolutePath().normalize().toString()))
                .count();
        assertEquals(1, afterSecond, "重复添加不应产生两条");

        Capture<GameDirectoryList> missing = new Capture<>();
        impl.addGameDirectory(AddGameDirectoryRequest.newBuilder()
                .setPath(root.resolve("nope").toString()).build(), missing);
        assertNotNull(missing.errorMessage(), "不存在的目录必须被拒绝");
        assertTrue(missing.errorMessage().contains("不存在"), missing.errorMessage());
        }
    }

    @Test
    void removalRefusesActiveDirectory(@TempDir Path root) throws Exception {
        Path configDir = root.resolve("config");
        Path gameRoot = root.resolve("minecraft");
        Files.createDirectories(configDir);
        Files.createDirectories(gameRoot);

        LauncherConfig config = LauncherConfig.defaults();
        config.setGameDirectory(gameRoot.toString());
        try (var dataRoot = org.dendrite.core.fs.DataRoot.open(configDir)) {
            CoreServiceImpl impl = service(dataRoot, gameRoot, config, false);

        Capture<GameDirectoryList> capture = new Capture<>();
        impl.removeGameDirectory(RemoveGameDirectoryRequest.newBuilder()
                .setPath(gameRoot.toString()).build(), capture);
        assertNotNull(capture.errorMessage(), "移除当前生效目录必须被拒绝");
        assertTrue(capture.errorMessage().contains("当前生效"), capture.errorMessage());
        }
    }

    @Test
    void switchingSavesTargetAndAsksForRestart(@TempDir Path root) throws Exception {
        Path configDir = root.resolve("config");
        Path gameRoot = root.resolve("minecraft");
        Path other = root.resolve("other-mc");
        Files.createDirectories(configDir);
        Files.createDirectories(gameRoot);
        Files.createDirectories(other);

        LauncherConfig config = LauncherConfig.defaults();
        config.setGameDirectory(gameRoot.toString());
        try (var dataRoot = org.dendrite.core.fs.DataRoot.open(configDir)) {
            CoreServiceImpl impl = service(dataRoot, gameRoot, config, false);

        Capture<GameDirectoryList> capture = new Capture<>();
        impl.setActiveGameDirectory(SetActiveGameDirectoryRequest.newBuilder()
                .setPath(other.toString()).build(), capture);
        GameDirectoryList list = capture.result();

        assertNotNull(list, String.valueOf(capture.errorMessage()));
        assertTrue(list.getRestartRequired(), "切换必须声明需要重启才生效");
        assertEquals(other.toAbsolutePath().normalize().toString(), list.getActivePath());

        // 落盘的应该是新目录：重新加载配置要能看到
        LauncherConfig reloaded = LauncherConfig.load(configDir);
        assertEquals(other.toAbsolutePath().normalize().toString(),
                LauncherConfig.normalizeGameDirectory(reloaded.gameDirectory()));

        // 旧目录（原来的生效目录）此时应留在清单里，方便切回去
        assertTrue(reloaded.gameDirectories().stream()
                        .anyMatch(path -> path.equalsIgnoreCase(gameRoot.toAbsolutePath().normalize().toString())),
                "原目录要保留在清单里：" + reloaded.gameDirectories());
        }
    }

    @Test
    void switchingIsRefusedWhileGameIsRunning(@TempDir Path root) throws Exception {
        Path configDir = root.resolve("config");
        Path gameRoot = root.resolve("minecraft");
        Path other = root.resolve("other-mc");
        Files.createDirectories(configDir);
        Files.createDirectories(gameRoot);
        Files.createDirectories(other);

        LauncherConfig config = LauncherConfig.defaults();
        config.setGameDirectory(gameRoot.toString());
        config.save(configDir);
        try (var dataRoot = org.dendrite.core.fs.DataRoot.open(configDir)) {
            CoreServiceImpl impl = service(dataRoot, gameRoot, config, true);

        Capture<GameDirectoryList> capture = new Capture<>();
        impl.setActiveGameDirectory(SetActiveGameDirectoryRequest.newBuilder()
                .setPath(other.toString()).build(), capture);
        assertNotNull(capture.errorMessage(), "有游戏在跑时必须拒绝切换");
        assertTrue(capture.errorMessage().contains("正在运行"), capture.errorMessage());
        // 配置不能被改
        assertEquals(gameRoot.toAbsolutePath().normalize().toString(),
                LauncherConfig.normalizeGameDirectory(LauncherConfig.load(configDir).gameDirectory()));
        }
    }

    @Test
    void instanceReportsMissingVersionAfterSwitch(@TempDir Path root) throws Exception {
        Path configDir = root.resolve("config");
        Path gameRoot = root.resolve("minecraft");
        Files.createDirectories(configDir);
        fakeVersion(gameRoot, "1.20.1");

        GameDirectory game = GameDirectory.of(gameRoot);
        InstanceStore store = InstanceStore.open(configDir);
        var instance = store.put(org.dendrite.core.instance.Instance.create(
                "有版本的实例", "1.20.1", GameDirectory.Isolation.ISOLATED));
        InstanceServiceImpl impl = new InstanceServiceImpl(game, store, id -> false,
                LauncherConfig.defaults());

        Capture<InstanceInfo> present = new Capture<>();
        impl.getInstance(org.dendrite.proto.v1.InstanceRef.newBuilder()
                .setInstanceId(instance.id()).build(), present);
        assertTrue(present.result().getVersionInstalled(), "版本 JSON 在，应该报已安装");

        // 换一个没有该版本的目录：同一实例必须报告「版本缺失」
        Path emptyRoot = root.resolve("empty-mc");
        Files.createDirectories(emptyRoot);
        InstanceServiceImpl switched = new InstanceServiceImpl(
                GameDirectory.of(emptyRoot), store, id -> false, LauncherConfig.defaults());
        Capture<InstanceInfo> missing = new Capture<>();
        switched.getInstance(org.dendrite.proto.v1.InstanceRef.newBuilder()
                .setInstanceId(instance.id()).build(), missing);
        assertFalse(missing.result().getVersionInstalled(), "切到别的目录后该实例应显示版本缺失");
        assertEquals("1.20.1", missing.result().getGameVersion(),
                "版本字段本身不该变，只是「本目录没装」");
    }

    @Test
    void configKeepsRegisteredDirectoriesAcrossReload(@TempDir Path root) throws Exception {
        Path configDir = root.resolve("config");
        Files.createDirectories(configDir);
        LauncherConfig config = LauncherConfig.defaults();
        config.addGameDirectory(root.resolve("a").toString());
        config.addGameDirectory(root.resolve("b").toString());
        // 重复登记同一路径（大小写/尾部斜杠不同）不应产生第二条
        config.addGameDirectory(root.resolve("A").toString() + java.io.File.separator);
        config.save(configDir);

        LauncherConfig reloaded = LauncherConfig.load(configDir);
        List<String> dirs = reloaded.gameDirectories();
        assertEquals(2, dirs.size(), "登记清单要去重：" + dirs);
    }
}
