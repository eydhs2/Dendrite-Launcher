package org.dendrite.core.content;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CurseForge 整合包清单解析的离线回归。
 *
 * <p>守三件事：
 * <ol>
 *   <li>加载器 id 的几种真实写法都要能拆对——尤其 Forge 的
 *       {@code forge-1.20.1-47.2.0}，把 MC 版本留在版本号里就会装不上；</li>
 *   <li>{@code modLoaders} 里有多项时要按 {@code primary} 选，没有 primary 用第一条；</li>
 *   <li>文件落盘路径只能取文件名本身——这个值最终用来拼路径，绝不能信。</li>
 * </ol>
 */
class CurseForgeModpackIndexTest {

    private static final String MANIFEST = """
            {
              "manifestType": "minecraftModpack",
              "manifestVersion": 1,
              "name": "Test Pack",
              "version": "2.3.1",
              "author": "Somebody",
              "minecraft": {
                "version": "1.20.1",
                "modLoaders": [ { "id": "forge-1.20.1-47.2.0", "primary": true } ]
              },
              "files": [
                { "projectID": 238222, "fileID": 4801234, "required": true },
                { "projectID": 306612, "fileID": 4700000, "required": false }
              ],
              "overrides": "overrides"
            }
            """;

    private static CurseForgeModpackIndex.Parsed parse(String json) {
        return CurseForgeModpackIndex.parse(JsonParser.parseString(json).getAsJsonObject());
    }

    @Test
    void parsesRealisticManifest() {
        CurseForgeModpackIndex.Parsed parsed = parse(MANIFEST);
        assertEquals("Test Pack", parsed.name());
        assertEquals("2.3.1", parsed.version());
        assertEquals("Somebody", parsed.author());
        assertEquals("1.20.1", parsed.minecraftVersion());
        assertEquals("forge", parsed.loaderId());
        assertEquals("47.2.0", parsed.loaderVersion(), "Forge 的 MC 前缀必须去掉");
        assertEquals("overrides", parsed.overridesDir());
        assertEquals(2, parsed.files().size());
        assertEquals(238222L, parsed.files().get(0).projectId());
        assertEquals(4801234L, parsed.files().get(0).fileId());
        assertTrue(parsed.files().get(0).required());
        assertEquals(false, parsed.files().get(1).required(), "required=false 要如实保留");
    }

    @Test
    void splitsTheLoaderIdFormsSeenInTheWild() {
        assertEquals("forge", CurseForgeModpackIndex.splitLoaderId("forge-47.2.0", "1.20.1")[0]);
        assertEquals("47.2.0", CurseForgeModpackIndex.splitLoaderId("forge-47.2.0", "1.20.1")[1]);
        assertEquals("47.2.0",
                CurseForgeModpackIndex.splitLoaderId("forge-1.20.1-47.2.0", "1.20.1")[1]);
        assertEquals("neoforge", CurseForgeModpackIndex.splitLoaderId("neoforge-21.1.80", "1.21.1")[0]);
        assertEquals("21.1.80",
                CurseForgeModpackIndex.splitLoaderId("neoforge-21.1.80", "1.21.1")[1]);
        assertEquals("fabric", CurseForgeModpackIndex.splitLoaderId("fabric-0.15.7", "1.20.1")[0]);
        assertEquals("quilt", CurseForgeModpackIndex.splitLoaderId("quilt-0.20.0", "1.20.1")[0]);
        // 认不出的加载器返回 null，而不是编一个名字
        assertNull(CurseForgeModpackIndex.splitLoaderId("liteloader-1.12.2", "1.12.2"));
        assertNull(CurseForgeModpackIndex.splitLoaderId("forge-", "1.20.1"));
        assertNull(CurseForgeModpackIndex.splitLoaderId("", "1.20.1"));
    }

    @Test
    void picksPrimaryLoaderAndFallsBackToFirst() {
        CurseForgeModpackIndex.Parsed primary = parse("""
                { "manifestType": "minecraftModpack",
                  "minecraft": { "version": "1.20.1", "modLoaders": [
                    { "id": "fabric-0.15.7" },
                    { "id": "forge-47.2.0", "primary": true } ] },
                  "files": [] }
                """);
        assertEquals("forge", primary.loaderId(), "有 primary 时必须选 primary");
        assertEquals("47.2.0", primary.loaderVersion());

        CurseForgeModpackIndex.Parsed noPrimary = parse("""
                { "manifestType": "minecraftModpack",
                  "minecraft": { "version": "1.20.1", "modLoaders": [ { "id": "fabric-0.15.7" } ] },
                  "files": [] }
                """);
        assertEquals("fabric", noPrimary.loaderId());
        assertEquals("0.15.7", noPrimary.loaderVersion());
    }

    @Test
    void unknownLoaderLeavesLoaderIdNullInsteadOfGuessing() {
        CurseForgeModpackIndex.Parsed parsed = parse("""
                { "manifestType": "minecraftModpack",
                  "minecraft": { "version": "1.12.2", "modLoaders": [ { "id": "liteloader-1.12.2" } ] },
                  "files": [] }
                """);
        assertNull(parsed.loaderId());
        assertEquals("1.12.2", parsed.minecraftVersion());
    }

    @Test
    void rejectsNonModpackAndMissingMinecraft() {
        assertThrows(IllegalArgumentException.class, () -> parse("""
                { "manifestType": "somethingElse", "minecraft": { "version": "1.20.1" } }
                """));
        assertThrows(IllegalArgumentException.class, () -> parse("""
                { "manifestType": "minecraftModpack", "name": "x" }
                """));
        assertThrows(IllegalArgumentException.class, () -> parse("""
                { "manifestType": "minecraftModpack", "minecraft": { "version": "" } }
                """));
    }

    @Test
    void skipsFileEntriesWithoutUsableIds() {
        CurseForgeModpackIndex.Parsed parsed = parse("""
                { "manifestType": "minecraftModpack",
                  "minecraft": { "version": "1.20.1", "modLoaders": [ { "id": "fabric-0.15.7" } ] },
                  "files": [
                    { "projectID": 1, "fileID": 2 },
                    { "projectID": 0, "fileID": 3 },
                    { "projectID": 4, "fileID": 0 },
                    { "fileID": 5 } ] }
                """);
        assertEquals(1, parsed.files().size());
    }

    @Test
    void targetPathKeepsOnlyFileName() {
        assertEquals("mods/jei-1.20.1-15.2.0.jar",
                CurseForgeModpackIndex.targetPath("jei-1.20.1-15.2.0.jar"));
        // 服务端或作者给的路径带目录时只取文件名，避免 ../ 穿越
        assertEquals("mods/evil.jar", CurseForgeModpackIndex.targetPath("../../evil.jar"));
        assertEquals("mods/evil.jar", CurseForgeModpackIndex.targetPath("a\\b\\evil.jar"));
        assertEquals("mods/unknown.jar", CurseForgeModpackIndex.targetPath(""));
        assertEquals("mods/unknown.jar", CurseForgeModpackIndex.targetPath(null));
    }

    @Test
    void customOverridesDirectoryIsHonoured() {
        CurseForgeModpackIndex.Parsed parsed = parse("""
                { "manifestType": "minecraftModpack",
                  "minecraft": { "version": "1.20.1", "modLoaders": [ { "id": "fabric-0.15.7" } ] },
                  "files": [], "overrides": "pack-configs" }
                """);
        assertEquals("pack-configs", parsed.overridesDir());
        // 没写 overrides 时用默认目录名
        assertEquals("overrides", parse("""
                { "manifestType": "minecraftModpack",
                  "minecraft": { "version": "1.20.1" }, "files": [] }
                """).overridesDir());
    }

    @Test
    void emptyFileListIsValid() {
        CurseForgeModpackIndex.Parsed parsed = parse("""
                { "manifestType": "minecraftModpack", "name": "Empty",
                  "minecraft": { "version": "1.20.1" } }
                """);
        assertEquals(List.of(), parsed.files());
        assertNull(parsed.loaderId(), "没有 modLoaders 时不该编一个加载器");
    }
}
