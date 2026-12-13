package org.dendrite.core.launch;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.dendrite.core.fs.GameDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 启动前自检测试。
 *
 * <p>它要回答的是用户现场那个问题："为什么我点启动就崩，启动器却只说退出码 1？"
 * 自检必须在拉起 JVM 之前指出缺什么、怎么修。
 */
class LaunchPreflightTest {

    private static final String VERSION_26_4 = """
            {
              "id": "26.4",
              "type": "release",
              "mainClass": "net.minecraft.client.main.Main",
              "javaVersion": { "component": "java-runtime-epsilon", "majorVersion": 25 },
              "assetIndex": { "id": "36", "sha1": "d6b9", "size": 626816 },
              "assets": "36",
              "libraries": [
                { "downloads": { "artifact": { "path": "org/ow2/asm/asm/9.7/asm-9.7.jar" } } }
              ],
              "arguments": {
                "jvm": [
                  "-Djava.library.path=${natives_directory}/java",
                  "-Djna.tmpdir=${natives_directory}/jna",
                  "-Dorg.lwjgl.system.SharedLibraryExtractPath=${natives_directory}/lwjgl",
                  "-Dio.netty.native.workdir=${natives_directory}/netty",
                  "-cp", "${classpath}"
                ],
                "game": [
                  "--username", "${auth_player_name}",
                  "--version", "${version_name}",
                  "--assetsDir", "${assets_root}",
                  "--assetIndex", "${assets_index_name}",
                  "--clientId", "${clientid}",
                  "--xuid", "${auth_xuid}"
                ]
              }
            }
            """;

    private static Path javaExecutable() {
        String name = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
                ? "java.exe" : "java";
        return Path.of(System.getProperty("java.home"), "bin", name);
    }

    private static LaunchCommandBuilder.LaunchSpec spec(String versionId, String javaPath) {
        return new LaunchCommandBuilder.LaunchSpec(
                versionId, GameDirectory.Isolation.ISOLATED, javaPath,
                4096, 512, List.of(), List.of(),
                "Player", "uuid", "0", "legacy",
                854, 480, "", LaunchMark.create(versionId, versionId));
    }

    /** 准备 26.4 风格的完整安装；缺失项由调用方删。 */
    private static GameDirectory prepare(Path root, boolean withAssets) throws Exception {
        GameDirectory game = GameDirectory.of(root);
        Files.createDirectories(game.versionsDir().resolve("26.4"));
        Files.writeString(game.versionJson("26.4"), VERSION_26_4, StandardCharsets.UTF_8);
        Files.writeString(game.versionJar("26.4"), "fake-client-jar", StandardCharsets.UTF_8);
        Path library = game.librariesDir().resolve("org/ow2/asm/asm/9.7/asm-9.7.jar");
        Files.createDirectories(library.getParent());
        Files.writeString(library, "fake-lib", StandardCharsets.UTF_8);

        if (withAssets) {
            JsonObject objects = new JsonObject();
            for (int i = 0; i < 2; i++) {
                byte[] payload = ("asset-" + i).getBytes(StandardCharsets.UTF_8);
                String hash = sha1(payload);
                Path object = game.assetObjectsDir().resolve(hash.substring(0, 2)).resolve(hash);
                Files.createDirectories(object.getParent());
                Files.write(object, payload);
                JsonObject entry = new JsonObject();
                entry.addProperty("hash", hash);
                entry.addProperty("size", payload.length);
                objects.add("minecraft/test/" + i + ".png", entry);
            }
            JsonObject index = new JsonObject();
            index.add("objects", objects);
            Files.createDirectories(game.assetIndexesDir());
            Files.writeString(game.assetIndexesDir().resolve("36.json"), index.toString(),
                    StandardCharsets.UTF_8);
        }
        return game;
    }

    private static String sha1(byte[] data) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-1").digest(data)).toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static LaunchCommandBuilder.Built build(GameDirectory game, String javaPath)
            throws Exception {
        return LaunchCommandBuilder.build(game, spec("26.4", javaPath));
    }

    /**
     * 按"本机已装 Java 25"执行自检（26.4 的 javaVersion.majorVersion 是 25）。
     * 真实探测会拿到测试 JVM 自己的版本（可能是 21/17），所以这里注入 25。
     */
    private static LaunchPreflight.Report check26x(GameDirectory game,
                                                   LaunchCommandBuilder.Built built,
                                                   int maxMemoryMb) {
        return LaunchPreflight.check(game, "26.4", built, maxMemoryMb, 25);
    }

    @Test
    void passesForComplete26xInstall(@TempDir Path root) throws Exception {
        GameDirectory game = prepare(root, true);
        LaunchCommandBuilder.Built built = build(game, javaExecutable().toString());

        LaunchPreflight.Report report = check26x(game, built, 4096);

        assertTrue(report.ok(), "完整安装应通过自检：" + report.logSummary());
        assertTrue(report.notes().stream().anyMatch(n -> n.contains("启动前自检通过")),
                "日志里要写明自检通过：" + report.notes());
        // 26.x：natives 由游戏按 ${natives_directory}/lwjgl 等自行解压，不能误判缺失
        assertTrue(report.notes().stream().anyMatch(n -> n.contains("natives")),
                "应说明 26.x 的 natives 由游戏自行解压：" + report.notes());
    }

    @Test
    void blocksLaunchWhenAssetObjectsMissing(@TempDir Path root) throws Exception {
        GameDirectory game = prepare(root, true);
        // 删掉一个资源对象，模拟"安装显示成功但资源没下全"的故障现场
        try (var stream = Files.list(game.assetObjectsDir())) {
            Path firstSubdir = stream.findFirst().orElseThrow();
            try (var objects = Files.list(firstSubdir)) {
                Files.delete(objects.findFirst().orElseThrow());
            }
        }
        LaunchCommandBuilder.Built built = build(game, javaExecutable().toString());

        LaunchPreflight.Report report = check26x(game, built, 4096);

        assertFalse(report.ok());
        assertTrue(report.issues().stream().anyMatch(i -> i.message().contains("资源文件缺失")),
                "必须指出资源文件缺失：" + report.logSummary());
        assertTrue(report.issues().stream().anyMatch(
                        i -> i.code().equals(LaunchPreflight.CODE_INSTALL_INCOMPLETE)),
                "问题代码应为安装不完整");
        assertTrue(report.userMessage().contains("重新安装"),
                "错误信息必须告诉用户怎么办：" + report.userMessage());
    }

    @Test
    void blocksLaunchWhenAssetIndexMissing(@TempDir Path root) throws Exception {
        GameDirectory game = prepare(root, true);
        Files.delete(game.assetIndexesDir().resolve("36.json"));
        LaunchCommandBuilder.Built built = build(game, javaExecutable().toString());

        LaunchPreflight.Report report = check26x(game, built, 4096);

        assertFalse(report.ok());
        assertTrue(report.issues().stream().anyMatch(i -> i.message().contains("资源索引缺失")),
                report.logSummary());
    }

    @Test
    void blocksLaunchWhenClasspathEntryMissing(@TempDir Path root) throws Exception {
        GameDirectory game = prepare(root, true);
        Files.delete(game.librariesDir().resolve("org/ow2/asm/asm/9.7/asm-9.7.jar"));
        LaunchCommandBuilder.Built built = build(game, javaExecutable().toString());

        LaunchPreflight.Report report = check26x(game, built, 4096);

        assertFalse(report.ok());
        assertTrue(report.issues().stream().anyMatch(i -> i.message().contains("缺少")
                        && i.message().contains("库文件")),
                "库缺失必须在类路径检查里被指出：" + report.logSummary());
    }

    @Test
    void blocksLaunchWhenJavaPathIsGone(@TempDir Path root) throws Exception {
        GameDirectory game = prepare(root, true);
        LaunchCommandBuilder.Built built = build(game, root.resolve("gone-java.exe").toString());

        LaunchPreflight.Report report = check26x(game, built, 4096);

        assertFalse(report.ok());
        assertEquals(LaunchPreflight.CODE_JAVA_NOT_FOUND, report.issues().get(0).code());
        assertTrue(report.issues().get(0).message().contains("找不到 Java"));
    }

    @Test
    void blocksLaunchWhenJavaIsTooOld(@TempDir Path root) throws Exception {
        GameDirectory game = prepare(root, true);
        LaunchCommandBuilder.Built built = build(game, javaExecutable().toString());

        // 26.4 的 javaVersion.majorVersion 是 25；注入"实际只有 Java 21"的现场
        LaunchPreflight.Report report = LaunchPreflight.check(game, "26.4", built, 4096, 21);

        assertFalse(report.ok());
        assertEquals(LaunchPreflight.CODE_JAVA_UNSUPPORTED, report.issues().get(0).code());
        assertTrue(report.issues().get(0).message().contains("需要 Java 25"),
                report.issues().get(0).message());
    }

    @Test
    void blocksLaunchWhenOldFormatNativesNotExtracted(@TempDir Path root) throws Exception {
        String oldStyle = """
                {
                  "id": "1.7.10",
                  "mainClass": "net.minecraft.client.main.Main",
                  "libraries": [
                    { "name": "org.lwjgl.lwjgl:lwjgl:2.9.1",
                      "natives": { "windows": "natives-windows" },
                      "downloads": { "classifiers": {
                        "natives-windows": { "path": "org/lwjgl/lwjgl/2.9.1/lwjgl-2.9.1-natives-windows.jar" }
                      } } }
                  ]
                }
                """;
        GameDirectory game = GameDirectory.of(root);
        Files.createDirectories(game.versionsDir().resolve("1.7.10"));
        Files.writeString(game.versionJson("1.7.10"), oldStyle, StandardCharsets.UTF_8);
        Files.writeString(game.versionJar("1.7.10"), "fake-client-jar", StandardCharsets.UTF_8);
        LaunchCommandBuilder.Built built = LaunchCommandBuilder.build(game,
                spec("1.7.10", javaExecutable().toString()));

        LaunchPreflight.Report report = LaunchPreflight.check(game, "1.7.10", built, 2048);

        assertFalse(report.ok());
        assertTrue(report.issues().stream().anyMatch(i -> i.message().contains("本地库（natives）")),
                "旧格式版本缺 natives 必须在启动前报错：" + report.logSummary());
    }

    @Test
    void notesLowMemoryWithoutBlocking(@TempDir Path root) throws Exception {
        GameDirectory game = prepare(root, true);
        LaunchCommandBuilder.Built built = build(game, javaExecutable().toString());

        LaunchPreflight.Report report = check26x(game, built, 512);

        assertTrue(report.ok(), "内存偏低只是提示，不应阻断：" + report.logSummary());
        assertTrue(report.notes().stream().anyMatch(n -> n.contains("内存上限")),
                "应提示内存偏低：" + report.notes());
    }

    @Test
    void detectsNativesDeclarationAndCountsLibraries() {
        JsonObject withNatives = JsonParser.parseString("""
                { "libraries": [ { "name": "a:b:1", "natives": { "windows": "natives-windows" } } ] }
                """).getAsJsonObject();
        assertTrue(LaunchPreflight.declaresNatives(withNatives));
        assertFalse(LaunchPreflight.declaresNatives(JsonParser.parseString(
                "{\"libraries\":[{\"name\":\"a:b:1\"}]}").getAsJsonObject()));
        assertEquals(0, LaunchPreflight.countNativeLibraries(null));
    }
}
