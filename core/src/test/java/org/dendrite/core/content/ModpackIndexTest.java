package org.dendrite.core.content;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 整合包索引解析与安全落盘路径的离线测试。
 *
 * <p>样本刻意照着真实 `.mrpack`（Fabulously Optimized 5.4.1）的结构写：
 * 这些字段名一旦记错，导入就会静默少装文件或装错目录，而编译期毫无提示。
 */
class ModpackIndexTest {

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static final String SAMPLE = """
            {
              "formatVersion": 1,
              "game": "minecraft",
              "versionId": "5.4.1",
              "name": "Fabulously Optimized",
              "summary": "性能整合包",
              "files": [
                {
                  "path": "mods/advancementinfo.jar",
                  "hashes": { "sha1": "dfa603a2db09d6e303dd2991f016550ae156e3d1",
                              "sha512": "ff10a77" },
                  "downloads": ["https://cdn.modrinth.com/data/X/versions/Y/advancementinfo.jar"],
                  "fileSize": 43895
                },
                {
                  "path": "mods/server-only.jar",
                  "hashes": { "sha1": "1111111111111111111111111111111111111111" },
                  "downloads": ["https://cdn.modrinth.com/data/S/versions/T/server-only.jar"],
                  "fileSize": 10,
                  "env": { "client": "unsupported", "server": "required" }
                }
              ],
              "dependencies": { "minecraft": "1.20.1", "fabric-loader": "0.14.23" }
            }
            """;

    @Test
    void parsesRealisticIndex() {
        ModpackIndex.Parsed parsed = ModpackIndex.parse(json(SAMPLE));

        assertEquals(1, parsed.formatVersion());
        assertEquals("Fabulously Optimized", parsed.name());
        assertEquals("5.4.1", parsed.versionId());
        assertEquals("1.20.1", parsed.minecraftVersion());
        assertEquals("fabric", parsed.loaderId());
        assertEquals("0.14.23", parsed.loaderVersion());
        assertTrue(parsed.unsupportedLoaders().isEmpty());
        assertEquals(2, parsed.files().size());

        ModpackIndex.Entry first = parsed.files().get(0);
        assertEquals("mods/advancementinfo.jar", first.path());
        assertEquals(43895, first.size());
        assertEquals(40, first.sha1().length());
        assertTrue(first.url().startsWith("https://cdn.modrinth.com/"));
        assertTrue(first.clientSupported());
    }

    @Test
    void serverOnlyFilesAreMarkedUnsupportedForClient() {
        ModpackIndex.Parsed parsed = ModpackIndex.parse(json(SAMPLE));
        ModpackIndex.Entry serverOnly = parsed.files().get(1);
        assertFalse(serverOnly.clientSupported(),
                "env.client=unsupported 的文件不该装进客户端");
    }

    @Test
    void quiltLoaderIsRecognised() {
        ModpackIndex.Parsed parsed = ModpackIndex.parse(json("""
                { "formatVersion": 1, "game": "minecraft",
                  "dependencies": { "minecraft": "1.20.1", "quilt-loader": "0.24.0" },
                  "files": [] }
                """));
        assertEquals("quilt", parsed.loaderId());
        assertEquals("0.24.0", parsed.loaderVersion());
    }

    @Test
    void forgeAndNeoForgeAreRecognisedAsInstallable() {
        // 官方 installer 路径已接通，所以这两类现在是**能自动补齐**的加载器，
        // 不再进 unsupported（导入器会用 ForgeInstaller 跑官方安装器）。
        ModpackIndex.Parsed forge = ModpackIndex.parse(json("""
                { "formatVersion": 1, "game": "minecraft",
                  "dependencies": { "minecraft": "1.20.1", "forge": "47.2.0" },
                  "files": [] }
                """));
        assertEquals("forge", forge.loaderId());
        assertEquals("47.2.0", forge.loaderVersion());
        assertTrue(forge.unsupportedLoaders().isEmpty());

        ModpackIndex.Parsed neo = ModpackIndex.parse(json("""
                { "formatVersion": 1, "game": "minecraft",
                  "dependencies": { "minecraft": "1.20.1", "neoforge": "21.1.80" },
                  "files": [] }
                """));
        assertEquals("neoforge", neo.loaderId());
        assertEquals("21.1.80", neo.loaderVersion());
        assertTrue(neo.unsupportedLoaders().isEmpty());
    }

    @Test
    void loadersWeCannotInstallAreStillReportedNotSilentlyIgnored() {
        ModpackIndex.Parsed parsed = ModpackIndex.parse(json("""
                { "formatVersion": 1, "game": "minecraft",
                  "dependencies": { "minecraft": "1.12.2", "liteloader": "1.12.2" },
                  "files": [] }
                """));
        assertNull(parsed.loaderId(), "LiteLoader 没有自动安装路径");
        assertEquals(1, parsed.unsupportedLoaders().size());
        assertTrue(parsed.unsupportedLoaders().get(0).contains("liteloader 1.12.2"));
    }

    @Test
    void rejectsUnsupportedFormats() {
        assertThrows(IllegalArgumentException.class, () -> ModpackIndex.parse(json("""
                { "formatVersion": 2, "game": "minecraft", "dependencies": { "minecraft": "1.20.1" } }
                """)), "只支持 formatVersion=1");

        assertThrows(IllegalArgumentException.class, () -> ModpackIndex.parse(json("""
                { "formatVersion": 1, "game": "terraria", "dependencies": { "minecraft": "1.20.1" } }
                """)), "非 Minecraft 整合包要明确拒绝");

        assertThrows(IllegalArgumentException.class, () -> ModpackIndex.parse(json("""
                { "formatVersion": 1, "game": "minecraft", "dependencies": {} }
                """)), "缺少 minecraft 版本要明确拒绝");
    }

    @Test
    void missingOptionalFieldsDoNotBreakParsing() {
        ModpackIndex.Parsed parsed = ModpackIndex.parse(json("""
                { "formatVersion": 1, "game": "minecraft",
                  "dependencies": { "minecraft": "1.20.1" },
                  "files": [ { "path": "mods/a.jar" } ] }
                """));
        assertTrue(parsed.loaderId() == null);
        assertEquals(1, parsed.files().size());
        ModpackIndex.Entry entry = parsed.files().get(0);
        assertEquals("", entry.url(), "没有 downloads 时给空串，交给导入阶段判定");
        assertEquals("", entry.sha1());
        assertEquals(-1, entry.size());
        assertTrue(entry.clientSupported(), "缺 env 默认客户端可装");
    }

    @Test
    void dependencyMapIsPreserved() {
        ModpackIndex.Parsed parsed = ModpackIndex.parse(json(SAMPLE));
        assertEquals("1.20.1", parsed.extraDependencies().get("minecraft"));
        assertEquals("0.14.23", parsed.extraDependencies().get("fabric-loader"));
    }

    // ------------------------------------------------------------------
    //  路径安全：整合包是外部输入，不能让它写到实例目录之外
    // ------------------------------------------------------------------

    @Test
    void safeResolveRejectsTraversal() {
        Path root = Path.of("C:/game/versions/1.20.1").toAbsolutePath().normalize();

        Path ok = ModpackImporter.safeResolve(root, "mods/a.jar");
        assertTrue(ok != null && ok.startsWith(root));

        Path nested = ModpackImporter.safeResolve(root, "config/sub/dir/x.json");
        assertTrue(nested != null && nested.startsWith(root));

        for (String hostile : List.of("../evil.jar", "mods/../../evil.jar", "/abs/evil.jar",
                "..\\..\\evil.jar", "")) {
            assertNull(ModpackImporter.safeResolve(root, hostile),
                    "必须拒绝越界或空路径：" + hostile);
        }
    }

    @Test
    void safeResolveKeepsWindowsSeparatorsInside() {
        Path root = Path.of("C:/game/versions/1.20.1").toAbsolutePath().normalize();
        Path path = ModpackImporter.safeResolve(root, "config\\yosbr\\options.txt");
        assertTrue(path != null, "反斜杠要当成普通分隔符处理");
        assertTrue(path.startsWith(root));
        assertTrue(path.toString().endsWith("options.txt"));
    }
}
