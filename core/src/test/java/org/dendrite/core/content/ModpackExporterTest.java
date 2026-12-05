package org.dendrite.core.content;

import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.fs.LauncherConfig;
import org.dendrite.core.instance.Instance;
import org.dendrite.core.instance.InstanceStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 整合包导出的离线回归（真实 zip，不联网）。
 *
 * <p>守四件事：
 * <ol>
 *   <li>导出的索引必须是合法 {@code formatVersion=1}，且 {@code files} 为空——
 *       本地 jar 没有可信下载地址，宁可全放 overrides 也不伪造元数据；</li>
 *   <li>加载器版本要写对（Fabric 原样、Forge 去掉 {@code 1.20.1-} 前缀）；</li>
 *   <li>默认不打包存档，显式要求才打包；</li>
 *   <li>日志/崩溃报告这类噪音目录永远不打包。</li>
 * </ol>
 */
class ModpackExporterTest {

    /**
     * 把游戏目录钉在临时目录里，并断言解析结果确实落在其中。
     *
     * <p>{@code resolve(root, null)} 会忽略传入的目录而回落到平台默认的
     * {@code .minecraft}——测试绝不能那样写，否则会往用户的真实游戏目录里
     * 造假文件（本类曾经踩过一次）。这里显式走配置项，并加一道守卫：
     * 一旦解析逃出临时目录就立刻失败，而不是静默污染。
     */
    private static GameDirectory gameAt(Path root) {
        LauncherConfig config = LauncherConfig.defaults();
        config.setGameDirectory(root.toString());
        GameDirectory game = GameDirectory.resolve(root.resolve("cfg"), config);
        if (!game.root().startsWith(root.toAbsolutePath().normalize())) {
            throw new IllegalStateException(
                    "测试游戏目录解析到了临时目录之外（检查 DENDRITE_GAME_DIR 等环境变量）：" + game.root());
        }
        return game;
    }


    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    /** 读 zip 里的某个条目；不存在返回 null。 */
    private static String entryOf(Path zipFile, String name) throws IOException {
        try (ZipFile zip = new ZipFile(zipFile.toFile())) {
            ZipEntry entry = zip.getEntry(name);
            if (entry == null) {
                return null;
            }
            try (InputStream in = zip.getInputStream(entry)) {
                return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
    }

    private static List<String> entriesOf(Path zipFile) throws IOException {
        try (ZipFile zip = new ZipFile(zipFile.toFile())) {
            List<String> names = new ArrayList<>();
            zip.entries().asIterator().forEachRemaining(entry -> names.add(entry.getName()));
            return names;
        }
    }

    @Test
    void loaderLibraryNamesMapToModrinthDependencyKeys() {
        assertEquals("fabric-loader",
                ModpackExporter.loaderOf("net.fabricmc:fabric-loader:0.15.7")[0]);
        assertEquals("0.15.7", ModpackExporter.loaderOf("net.fabricmc:fabric-loader:0.15.7")[1]);
        assertEquals("quilt-loader",
                ModpackExporter.loaderOf("org.quiltmc:quilt-loader:0.20.0")[0]);
        assertEquals("neoforge", ModpackExporter.loaderOf("net.neoforged:neoforge:21.1.80")[0]);
        // Forge 的坐标带 MC 前缀，Modrinth 只要后半段
        String[] forge = ModpackExporter.loaderOf("net.minecraftforge:forge:1.20.1-47.2.0");
        assertEquals("forge", forge[0]);
        assertEquals("47.2.0", forge[1]);
        // 不是加载器的库返回 null
        assertTrue(ModpackExporter.loaderOf("com.google.guava:guava:32.1.2-jre") == null);
        assertTrue(ModpackExporter.loaderOf("bad-coordinate") == null);
    }

    @Test
    void indexJsonIsValidModrinthFormat(@TempDir Path tmp) {
        GameDirectory game = gameAt(tmp);
        Instance instance = Instance.create("测试实例", "1.20.1-测试", GameDirectory.Isolation.ISOLATED);
        ModpackExporter exporter = new ModpackExporter(game, null);
        String json = exporter.indexJson(
                new ModpackExporter.ExportParams(instance.id(), tmp.resolve("out.mrpack"),
                        "我的整合包", "2.0.0", false),
                new ModpackExporter.ModpackFacts("1.20.1", "fabric-loader", "0.15.7"));

        var root = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        assertEquals(1, root.get("formatVersion").getAsInt());
        assertEquals("minecraft", root.get("game").getAsString());
        assertEquals("我的整合包", root.get("name").getAsString());
        assertEquals("2.0.0", root.get("versionId").getAsString());
        assertEquals(0, root.getAsJsonArray("files").size(), "files 必须为空：不伪造下载地址");
        var deps = root.getAsJsonObject("dependencies");
        assertEquals("1.20.1", deps.get("minecraft").getAsString());
        assertEquals("0.15.7", deps.get("fabric-loader").getAsString());
    }

    @Test
    void vanillaInstanceOmitsLoaderDependency(@TempDir Path tmp) {
        ModpackExporter exporter = new ModpackExporter(gameAt(tmp), null);
        String json = exporter.indexJson(
                new ModpackExporter.ExportParams("id", tmp.resolve("x.mrpack"), "", "", false),
                new ModpackExporter.ModpackFacts("1.21.1", null, ""));
        var root = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        var deps = root.getAsJsonObject("dependencies");
        assertEquals(1, deps.size(), "原版只声明 minecraft");
        assertEquals("1.0.0", root.get("versionId").getAsString(), "版本号缺省 1.0.0");
        assertNotNull(root.get("summary"));
    }

    @Test
    void includesModsAndConfigButNotLogsByDefault(@TempDir Path tmp) throws IOException {
        Path home = tmp.resolve("home");
        Path gameDir = tmp.resolve("game");
        Files.createDirectories(home);
        GameDirectory game = gameAt(gameDir);

        // 造一个实例：版本 JSON 声明 fabric loader
        String versionId = "fabric-loader-0.15.7-1.20.1";
        Path versionJson = gameDir.resolve("versions").resolve(versionId)
                .resolve(versionId + ".json");
        write(versionJson, """
                { "id": "%s", "inheritsFrom": "1.20.1",
                  "libraries": [ { "name": "net.fabricmc:fabric-loader:0.15.7" } ] }
                """.formatted(versionId));

        InstanceStore store = InstanceStore.open(home);
        Instance instance = store.put(Instance.create("导出测试", versionId,
                GameDirectory.Isolation.ISOLATED));

        Path dataDir = game.instanceDataDir(versionId, GameDirectory.Isolation.ISOLATED);
        write(dataDir.resolve("mods/sodium.jar"), "fake-jar");
        write(dataDir.resolve("config/sodium-options.json"), "{}");
        write(dataDir.resolve("options.txt"), "fov:0.5");
        write(dataDir.resolve("logs/latest.log"), "should not be included");
        write(dataDir.resolve("crash-reports/crash.txt"), "should not be included");
        write(dataDir.resolve("saves/world/level.dat"), "save data");

        Path output = tmp.resolve("out.mrpack");
        ModpackExporter.Outcome outcome = new ModpackExporter(game, store).export(
                new ModpackExporter.ExportParams(instance.id(), output, "导出测试", "1.0.0", false));

        assertTrue(Files.isRegularFile(output));
        assertEquals(outcome.bytes(), Files.size(output));
        List<String> entries = entriesOf(output);
        assertTrue(entries.contains("modrinth.index.json"));
        assertTrue(entries.contains("overrides/mods/sodium.jar"));
        assertTrue(entries.contains("overrides/config/sodium-options.json"));
        assertTrue(entries.contains("overrides/options.txt"));
        assertFalse(entries.stream().anyMatch(name -> name.startsWith("overrides/logs/")),
                "日志不该被打包");
        assertFalse(entries.stream().anyMatch(name -> name.startsWith("overrides/crash-reports/")),
                "崩溃报告不该被打包");
        assertFalse(entries.stream().anyMatch(name -> name.startsWith("overrides/saves/")),
                "默认不打包存档");

        String index = entryOf(output, "modrinth.index.json");
        var deps = com.google.gson.JsonParser.parseString(index).getAsJsonObject()
                .getAsJsonObject("dependencies");
        assertEquals("1.20.1", deps.get("minecraft").getAsString(), "应该取 inheritsFrom 作为 MC 版本");
        assertEquals("0.15.7", deps.get("fabric-loader").getAsString());
        // 只打进 3 个文件：sodium.jar / sodium-options.json / options.txt
        assertEquals(3, outcome.fileCount());
    }

    @Test
    void includeSavesAddsSaveDirectory(@TempDir Path tmp) throws IOException {
        Path home = tmp.resolve("home2");
        Path gameDir = tmp.resolve("game2");
        Files.createDirectories(home);
        GameDirectory game = gameAt(gameDir);

        String versionId = "1.20.1";
        write(gameDir.resolve("versions").resolve(versionId).resolve(versionId + ".json"),
                "{ \"id\": \"1.20.1\" }");
        InstanceStore store = InstanceStore.open(home);
        Instance instance = store.put(Instance.create("存档导出", versionId,
                GameDirectory.Isolation.ISOLATED));
        Path dataDir = game.instanceDataDir(versionId, GameDirectory.Isolation.ISOLATED);
        write(dataDir.resolve("saves/world/level.dat"), "save data");

        Path output = tmp.resolve("with-saves.mrpack");
        new ModpackExporter(game, store).export(
                new ModpackExporter.ExportParams(instance.id(), output, "存档导出", "", true));
        assertTrue(entriesOf(output).contains("overrides/saves/world/level.dat"));
    }

    @Test
    void unknownInstanceFailsWithReadableMessage(@TempDir Path tmp) {
        ModpackExporter exporter = new ModpackExporter(gameAt(tmp), InstanceStore.open(tmp.resolve("h")));
        IOException failure = assertThrows(IOException.class, () -> exporter.export(
                new ModpackExporter.ExportParams("不存在的实例", tmp.resolve("x.mrpack"), "", "", false)));
        assertTrue(failure.getMessage().contains("实例不存在"), failure.getMessage());
    }
}
