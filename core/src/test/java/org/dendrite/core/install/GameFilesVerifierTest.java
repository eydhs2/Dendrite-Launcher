package org.dendrite.core.install;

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
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 安装/启动共用的文件完整性检查测试。
 *
 * <p>这个检查存在的意义就是"安装器说成功不算数，磁盘上齐了才算数"，
 * 因此测试也直接构造磁盘夹具来验证它能不能发现缺口。
 */
class GameFilesVerifierTest {

    private static String sha1(byte[] data) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-1").digest(data)).toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static JsonObject versionJson(String assetIndexId) {
        String json = """
                {
                  "id": "26.4",
                  "mainClass": "net.minecraft.client.main.Main",
                  %s
                  "libraries": [
                    { "downloads": { "artifact": { "path": "org/ow2/asm/asm/9.7/asm-9.7.jar" } } },
                    { "downloads": { "artifact": { "path": "com/mojang/logging/1.1.1/logging-1.1.1.jar" } } },
                    { "name": "org.lwjgl:lwjgl:3.4.3:natives-windows-arm64",
                      "downloads": { "artifact": { "path": "org/lwjgl/lwjgl/3.4.3/lwjgl-3.4.3-natives-windows-arm64.jar" } } }
                  ]
                }
                """.formatted(assetIndexId == null
                ? ""
                : "\"assetIndex\": { \"id\": \"" + assetIndexId + "\" },");
        return JsonParser.parseString(json).getAsJsonObject();
    }

    /** 建一个"已装好"的最小游戏目录，返回资产对象 hash 列表。 */
    private static java.util.List<String> prepareCompleteInstall(Path root, boolean withAssets)
            throws Exception {
        GameDirectory game = GameDirectory.of(root);
        Files.createDirectories(game.versionsDir().resolve("26.4"));
        Files.writeString(game.versionJar("26.4"), "fake-client-jar", StandardCharsets.UTF_8);
        Files.createDirectories(game.librariesDir().resolve("org/ow2/asm/asm/9.7"));
        Files.writeString(game.librariesDir().resolve("org/ow2/asm/asm/9.7/asm-9.7.jar"),
                "fake-lib", StandardCharsets.UTF_8);
        Files.createDirectories(game.librariesDir().resolve("com/mojang/logging/1.1.1"));
        Files.writeString(game.librariesDir().resolve("com/mojang/logging/1.1.1/logging-1.1.1.jar"),
                "fake-lib", StandardCharsets.UTF_8);

        java.util.List<String> hashes = new java.util.ArrayList<>();
        if (!withAssets) {
            return hashes;
        }
        JsonObject objects = new JsonObject();
        for (int i = 0; i < 3; i++) {
            byte[] payload = ("asset-" + i).getBytes(StandardCharsets.UTF_8);
            String hash = sha1(payload);
            hashes.add(hash);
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
        return hashes;
    }

    @Test
    void completeInstallReportsComplete(@TempDir Path root) throws Exception {
        prepareCompleteInstall(root, true);
        GameDirectory game = GameDirectory.of(root);
        GameFilesVerifier.Report report = GameFilesVerifier.verify(game,
                game.versionJar("26.4"), versionJson("36"));

        assertTrue(report.complete(), "完整安装应判定为完整：" + GameFilesVerifier.describe(report));
        assertEquals(0, report.librariesMissing());
        assertEquals(3, report.assetsTotal());
        assertEquals(0, report.assetsMissing());
        assertFalse(report.assetsIndexMissing());
        // arm64 natives 在 x64 机器上不应计入"当前平台需要的库"
        assertTrue(report.librariesTotal() <= 2, "架构不兼容的 natives 不应计入：" + report.librariesTotal());
    }

    @Test
    void detectsMissingLibrary(@TempDir Path root) throws Exception {
        prepareCompleteInstall(root, true);
        GameDirectory game = GameDirectory.of(root);
        Files.delete(game.librariesDir().resolve("org/ow2/asm/asm/9.7/asm-9.7.jar"));

        GameFilesVerifier.Report report = GameFilesVerifier.verify(game,
                game.versionJar("26.4"), versionJson("36"));

        assertFalse(report.complete());
        assertEquals(1, report.librariesMissing());
        assertTrue(report.missingLibraries().get(0).contains("asm-9.7.jar"));
    }

    @Test
    void detectsMissingAssetObjectAndSizeMismatch(@TempDir Path root) throws Exception {
        java.util.List<String> hashes = prepareCompleteInstall(root, true);
        GameDirectory game = GameDirectory.of(root);
        Path first = game.assetObjectsDir()
                .resolve(hashes.get(0).substring(0, 2)).resolve(hashes.get(0));
        Files.delete(first);
        Path second = game.assetObjectsDir()
                .resolve(hashes.get(1).substring(0, 2)).resolve(hashes.get(1));
        Files.write(second, new byte[]{1, 2, 3}); // 大小与索引不符

        GameFilesVerifier.Report report = GameFilesVerifier.verify(game,
                game.versionJar("26.4"), versionJson("36"));

        assertFalse(report.complete());
        assertEquals(2, report.assetsMissing(),
                "缺失与大小不符都应算缺失：" + report.missingAssetSamples());
        assertEquals(3, report.assetsTotal());
    }

    @Test
    void detectsMissingAssetIndex(@TempDir Path root) throws Exception {
        prepareCompleteInstall(root, true);
        GameDirectory game = GameDirectory.of(root);
        Files.delete(game.assetIndexesDir().resolve("36.json"));

        GameFilesVerifier.Report report = GameFilesVerifier.verify(game,
                game.versionJar("26.4"), versionJson("36"));

        assertFalse(report.complete());
        assertTrue(report.assetsIndexMissing(), "索引缺失必须单独标记");
        assertEquals(0, report.assetsTotal());
    }

    @Test
    void detectsMissingClientJar(@TempDir Path root) throws Exception {
        prepareCompleteInstall(root, false);
        GameDirectory game = GameDirectory.of(root);
        Files.delete(game.versionJar("26.4"));

        GameFilesVerifier.Report report = GameFilesVerifier.verify(game,
                game.versionJar("26.4"), versionJson("36"));

        assertFalse(report.clientJarPresent());
        assertTrue(report.assetsIndexMissing(), "索引 JSON 没准备好时应标记为缺失");
    }
}
