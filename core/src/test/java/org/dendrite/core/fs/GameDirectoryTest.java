package org.dendrite.core.fs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 游戏目录（{@code .minecraft}）与启动器配置目录的规范化测试。
 *
 * <p>重点验证三件事：目录结构符合 Minecraft 官方布局、隔离模式路径正确、
 * 游戏目录可被配置改变。
 */
class GameDirectoryTest {

    private static final boolean IS_WINDOWS =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

    @Test
    void defaultRootFollowsPlatformConvention() {
        Path configDir = Path.of(System.getProperty("java.io.tmpdir"), "dendrite-cfg-probe");
        Path root = GameDirectory.defaultRoot(configDir, LauncherConfig.defaults());

        assertTrue(root.isAbsolute(), "默认游戏目录必须是绝对路径：" + root);
        if (IS_WINDOWS) {
            assertTrue(root.getFileName().toString().equals(".minecraft"),
                    "Windows 默认应指向 .minecraft，实际=" + root);
            assertTrue(root.toString().toLowerCase(Locale.ROOT).contains("appdata")
                            || root.toString().contains("Roaming"),
                    "Windows 默认应位于 AppData/Roaming 下，实际=" + root);
        }
    }

    @Test
    void standardLayoutPaths() {
        GameDirectory game = GameDirectory.of(Path.of(System.getProperty("java.io.tmpdir"), "gd-layout"));
        Path root = game.root();

        assertEquals(root.resolve("versions"), game.versionsDir());
        assertEquals(root.resolve("libraries"), game.librariesDir());
        assertEquals(root.resolve("assets"), game.assetsDir());
        assertEquals(root.resolve("assets").resolve("indexes"), game.assetIndexesDir());
        assertEquals(root.resolve("assets").resolve("objects"), game.assetObjectsDir());

        assertEquals(root.resolve("versions").resolve("1.20.1").resolve("1.20.1.json"),
                game.versionJson("1.20.1"));
        assertEquals(root.resolve("versions").resolve("1.20.1").resolve("1.20.1.jar"),
                game.versionJar("1.20.1"));
        assertEquals(root.resolve("versions").resolve("1.20.1").resolve("1.20.1-natives"),
                game.nativesDir("1.20.1"));
    }

    @Test
    void isolationModeSwitchesDataDirectories() {
        GameDirectory game = GameDirectory.of(Path.of(System.getProperty("java.io.tmpdir"), "gd-iso"));
        Path root = game.root();

        // 共享模式：mods 直接在 .minecraft 下
        assertEquals(root.resolve("mods"),
                game.modsDir("1.20.1", GameDirectory.Isolation.SHARED));
        assertEquals(root.resolve("saves"),
                game.savesDir("1.20.1", GameDirectory.Isolation.SHARED));

        // 隔离模式：mods 在 versions/<id>/ 下（与 HMCL 的版本隔离一致）
        Path isolated = root.resolve("versions").resolve("1.20.1");
        assertEquals(isolated.resolve("mods"),
                game.modsDir("1.20.1", GameDirectory.Isolation.ISOLATED));
        assertEquals(isolated.resolve("saves"),
                game.savesDir("1.20.1", GameDirectory.Isolation.ISOLATED));
        assertEquals(isolated.resolve("config"),
                game.configDir("1.20.1", GameDirectory.Isolation.ISOLATED));

        // 两个实例在隔离模式下互不干扰
        assertNotEquals(game.modsDir("1.20.1", GameDirectory.Isolation.ISOLATED),
                game.modsDir("1.19.2", GameDirectory.Isolation.ISOLATED));
    }

    @Test
    void ensureLayoutCreatesStandardSkeleton(@TempDir Path gameRoot) throws IOException {
        GameDirectory game = GameDirectory.of(gameRoot);
        game.ensureLayout("1.20.1", GameDirectory.Isolation.ISOLATED);

        for (String relative : new String[]{
                "versions", "libraries", "assets/indexes", "assets/objects",
                "versions/1.20.1/mods", "versions/1.20.1/config", "versions/1.20.1/saves",
                "versions/1.20.1/resourcepacks", "versions/1.20.1/shaderpacks",
                "versions/1.20.1/logs", "versions/1.20.1/crash-reports",
                "versions/1.20.1/1.20.1-natives"}) {
            assertTrue(Files.isDirectory(gameRoot.resolve(relative)),
                    "应创建目录：" + relative);
        }
    }

    @Test
    void ensureLayoutWithNoVersionIdDoesNotThrow(@TempDir Path gameRoot) throws IOException {
        // 回归测试：启动阶段还没有"当前版本"，此时 ensureLayout(null, ISOLATED)
        // 曾因 versionDir(null) 的校验直接抛异常，导致 Core 起不来。
        GameDirectory game = GameDirectory.of(gameRoot);
        game.ensureLayout(null, GameDirectory.Isolation.ISOLATED);

        assertTrue(Files.isDirectory(gameRoot.resolve("versions")));
        assertTrue(Files.isDirectory(gameRoot.resolve("mods")), "无版本时应建在游戏目录根");
    }

    @Test
    void listsInstalledVersions() throws IOException {
        GameDirectory game = GameDirectory.of(java.nio.file.Path.of(
                System.getProperty("java.io.tmpdir"), "dendrite-vers-probe-" + System.nanoTime()));
        game.ensureLayout(null, GameDirectory.Isolation.SHARED);

        // 只有带 <id>.json 的目录才算已安装
        Files.createDirectories(game.versionDir("1.20.1"));
        Files.writeString(game.versionJson("1.20.1"), "{}");
        Files.createDirectories(game.versionDir("1.19.2"));
        Files.writeString(game.versionJson("1.19.2"), "{}");
        Files.createDirectories(game.versionDir("broken-without-json"));

        assertEquals(java.util.List.of("1.19.2", "1.20.1"), game.installedVersions());
    }

    @Test
    void rejectsPathTraversalInVersionId() {
        GameDirectory game = GameDirectory.of(Path.of(System.getProperty("java.io.tmpdir"), "gd-guard"));
        assertThrows(IllegalArgumentException.class, () -> game.versionDir("../../etc"));
        assertThrows(IllegalArgumentException.class, () -> game.versionDir("a/b"));
        assertThrows(IllegalArgumentException.class, () -> game.versionDir(""));
    }

    @Test
    void configuredGameDirectoryOverridesDefault(@TempDir Path configDir, @TempDir Path customGame)
            throws IOException {
        // 显式注入空环境，验证配置分支；运行测试时仍必须设置 DENDRITE_GAME_DIR 保证写盘隔离。
        LauncherConfig config = LauncherConfig.defaults();
        config.setGameDirectory(customGame.toString());
        config.save(configDir);

        // 重新加载，确认持久化生效
        LauncherConfig reloaded = LauncherConfig.load(configDir);
        assertEquals(customGame.toString(), reloaded.gameDirectory());

        Path resolved = GameDirectory.resolve(configDir, reloaded, java.util.Map.of()).root();
        assertEquals(customGame.toAbsolutePath().normalize(), resolved);
    }

    @Test
    void environmentGameDirectoryOverridesConfiguration(@TempDir Path configDir, @TempDir Path gameRoot) {
        LauncherConfig config = LauncherConfig.defaults();
        config.setGameDirectory(configDir.resolve("configured-game").toString());
        assertEquals(gameRoot.toAbsolutePath().normalize(), GameDirectory.resolve(configDir, config,
                java.util.Map.of("DENDRITE_GAME_DIR", gameRoot.toString())).root());
        assertEquals(configDir.resolve("configured-game").toAbsolutePath().normalize(),
                GameDirectory.resolve(configDir, config, java.util.Map.of("DENDRITE_GAME_DIR", "  ")).root());
    }

    @Test
    void blankConfiguredPathFallsBackToDefault(@TempDir Path configDir) {
        LauncherConfig config = LauncherConfig.defaults();
        config.setGameDirectory("   ");
        assertFalse(config.gameDirectory() != null, "空白路径应被视为未配置");
    }

    @Test
    void corruptConfigFallsBackToDefaults(@TempDir Path configDir) throws IOException {
        Files.writeString(configDir.resolve("config.json"), "{ this is not json");
        LauncherConfig config = LauncherConfig.load(configDir);
        assertEquals(null, config.gameDirectory());
    }
}
