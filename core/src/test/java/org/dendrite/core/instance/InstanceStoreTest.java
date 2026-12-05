package org.dendrite.core.instance;

import org.dendrite.core.fs.GameDirectory;
import org.dendrite.proto.v1.LoaderKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 实例存储与详情推断的测试。 */
class InstanceStoreTest {

    @Test
    void createAndPersist(@TempDir Path configDir) {
        InstanceStore store = InstanceStore.open(configDir);
        Instance created = store.put(Instance.create("我的整合包", "1.20.1",
                GameDirectory.Isolation.ISOLATED));

        assertEquals(1, store.instances().size());
        assertEquals(created.id(), store.defaultInstanceId(), "首个实例自动成为默认");

        InstanceStore reloaded = InstanceStore.open(configDir);
        assertEquals(1, reloaded.instances().size());
        assertEquals("我的整合包", reloaded.instances().get(0).name());
        assertEquals("1.20.1", reloaded.instances().get(0).versionId());
    }

    @Test
    void defaultsAreSane() {
        Instance instance = Instance.create("", "1.20.1", null);
        assertEquals("1.20.1", instance.name(), "未给名字时回退为版本 ID");
        assertEquals(2048, instance.maxMemoryMb());
        assertEquals(854, instance.windowWidth());
        assertEquals(480, instance.windowHeight());
        assertEquals(GameDirectory.Isolation.ISOLATED, instance.isolation());
    }

    @Test
    void rejectsMissingVersion() {
        assertThrows(IllegalArgumentException.class,
                () -> Instance.create("x", "", GameDirectory.Isolation.SHARED));
        assertThrows(IllegalArgumentException.class,
                () -> new Instance("id", "n", "", "", 0, 0, 0, 0, null, "", "",
                        List.of(), List.of(), 0, 0, 0));
    }

    @Test
    void resolveByIdOrVersionId(@TempDir Path configDir) {
        InstanceStore store = InstanceStore.open(configDir);
        Instance instance = store.put(Instance.create("A", "1.20.1",
                GameDirectory.Isolation.ISOLATED));

        assertTrue(store.resolve(instance.id()).isPresent());
        // 兼容早期"把版本 ID 当实例 ID"的调用方
        assertTrue(store.resolve("1.20.1").isPresent());
        assertTrue(store.resolve("不存在").isEmpty());
        assertTrue(store.resolve(null).isEmpty());
    }

    @Test
    void removeSwitchesDefault(@TempDir Path configDir) {
        InstanceStore store = InstanceStore.open(configDir);
        Instance a = store.put(Instance.create("A", "1.20.1", GameDirectory.Isolation.ISOLATED));
        Instance b = store.put(Instance.create("B", "1.19.2", GameDirectory.Isolation.ISOLATED));

        assertTrue(store.remove(a.id()));
        assertEquals(b.id(), store.defaultInstanceId());
        assertFalse(store.remove("不存在"));
    }

    @Test
    void playTimeAccounting() {
        Instance instance = Instance.create("A", "1.20.1", GameDirectory.Isolation.ISOLATED);
        assertEquals(0, instance.totalPlayTimeMs());

        Instance played = instance.addPlayTime(60_000);
        assertEquals(60_000, played.totalPlayTimeMs());
        // 负数时长不应让计数倒退
        assertEquals(60_000, played.addPlayTime(-5).totalPlayTimeMs());

        Instance marked = instance.markPlayedAt(12345L);
        assertEquals(12345L, marked.lastPlayedAtMs());
        // 两者互不干扰
        assertEquals(0, marked.totalPlayTimeMs());
    }

    @Test
    void seedsFromInstalledVersions(@TempDir Path gameRoot, @TempDir Path configDir)
            throws IOException {
        GameDirectory game = GameDirectory.of(gameRoot);
        game.ensureLayout(null, GameDirectory.Isolation.SHARED);
        for (String version : List.of("1.20.1", "1.19.2")) {
            Files.createDirectories(game.versionDir(version));
            Files.writeString(game.versionJson(version), "{}");
        }

        InstanceStore store = InstanceStore.open(configDir);
        List<Instance> created = store.seedFromVersions(game);
        assertEquals(2, created.size(), "应为每个已安装版本建一个实例");

        // 再跑一次不应重复创建
        assertTrue(store.seedFromVersions(game).isEmpty());
        assertEquals(2, store.instances().size());
    }

    @Test
    void corruptFileDegradesGracefully(@TempDir Path configDir) throws IOException {
        Files.writeString(configDir.resolve("instances.json"), "{ bad json");
        InstanceStore store = InstanceStore.open(configDir);
        assertTrue(store.instances().isEmpty());
        store.put(Instance.create("A", "1.20.1", GameDirectory.Isolation.ISOLATED));
        assertEquals(1, InstanceStore.open(configDir).instances().size());
    }

    @Test
    void duplicateIdOverwritesInsteadOfAppending(@TempDir Path configDir) {
        InstanceStore store = InstanceStore.open(configDir);
        Instance a = store.put(Instance.create("A", "1.20.1", GameDirectory.Isolation.ISOLATED));
        store.put(a.withName("改名后"));
        assertEquals(1, store.instances().size());
        assertEquals("改名后", store.instances().get(0).name());
    }

    // ------------------------------------------------------------------
    //  详情推断
    // ------------------------------------------------------------------

    @Test
    void detectsFabricFromVersionId(@TempDir Path gameRoot) throws IOException {
        GameDirectory game = GameDirectory.of(gameRoot);
        game.ensureLayout(null, GameDirectory.Isolation.SHARED);
        Instance instance = Instance.create("F", "fabric-loader-0.19.5-1.20.1",
                GameDirectory.Isolation.ISOLATED);

        InstanceDetails.Details details = InstanceDetails.resolve(game, instance);
        assertEquals(LoaderKind.LOADER_KIND_FABRIC, details.loader());
        assertEquals("0.19.5", details.loaderVersion());
        assertEquals("1.20.1", details.gameVersion());
    }

    @Test
    void detectsNeoForgeAndForge(@TempDir Path gameRoot) throws IOException {
        GameDirectory game = GameDirectory.of(gameRoot);
        game.ensureLayout(null, GameDirectory.Isolation.SHARED);

        Instance neo = Instance.create("N", "neoforge-21.1.216", GameDirectory.Isolation.ISOLATED);
        assertEquals(LoaderKind.LOADER_KIND_NEOFORGE,
                InstanceDetails.resolve(game, neo).loader());

        Instance forge = Instance.create("F", "1.18.2-forge-40.2.0",
                GameDirectory.Isolation.ISOLATED);
        assertEquals(LoaderKind.LOADER_KIND_FORGE,
                InstanceDetails.resolve(game, forge).loader());
    }

    @Test
    void vanillaWhenNoLoader(@TempDir Path gameRoot) throws IOException {
        GameDirectory game = GameDirectory.of(gameRoot);
        game.ensureLayout(null, GameDirectory.Isolation.SHARED);
        Files.createDirectories(game.versionDir("1.20.1"));
        Files.writeString(game.versionJson("1.20.1"), "{\"id\":\"1.20.1\"}");

        Instance instance = Instance.create("V", "1.20.1", GameDirectory.Isolation.ISOLATED);
        InstanceDetails.Details details = InstanceDetails.resolve(game, instance);
        assertEquals(LoaderKind.LOADER_KIND_VANILLA, details.loader());
        assertEquals("1.20.1", details.gameVersion());
    }

    @Test
    void inheritsFromBecomesGameVersion(@TempDir Path gameRoot) throws IOException {
        GameDirectory game = GameDirectory.of(gameRoot);
        game.ensureLayout(null, GameDirectory.Isolation.SHARED);
        Files.createDirectories(game.versionDir("my-custom-profile"));
        Files.writeString(game.versionJson("my-custom-profile"),
                "{\"id\":\"my-custom-profile\",\"inheritsFrom\":\"1.20.1\"}");

        Instance instance = Instance.create("C", "my-custom-profile",
                GameDirectory.Isolation.ISOLATED);
        assertEquals("1.20.1", InstanceDetails.resolve(game, instance).gameVersion());
    }

    @Test
    void countsModsInIsolatedDirectory(@TempDir Path gameRoot) throws IOException {
        GameDirectory game = GameDirectory.of(gameRoot);
        game.ensureLayout("1.20.1", GameDirectory.Isolation.ISOLATED);

        Path mods = game.modsDir("1.20.1", GameDirectory.Isolation.ISOLATED);
        Files.writeString(mods.resolve("sodium.jar"), "x");
        Files.writeString(mods.resolve("iris.jar"), "x");
        Files.writeString(mods.resolve("readme.txt"), "不是模组");

        Instance instance = Instance.create("A", "1.20.1", GameDirectory.Isolation.ISOLATED);
        assertEquals(2, InstanceDetails.resolve(game, instance).modCount(),
                "只统计 .jar");
    }

    @Test
    void idsAreUniqueAndShort() {
        String a = Instance.newId();
        String b = Instance.newId();
        assertNotEquals(a, b);
        assertEquals(12, a.length());
    }
}
