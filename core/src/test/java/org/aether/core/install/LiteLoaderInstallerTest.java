package org.aether.core.install;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * LiteLoader 安装器的离线回归。
 *
 * <p>fixture 是官方 `dl.liteloader.com/versions/versions.json` 的**真实结构裁剪版**
 * （保留 artefacts / snapshots 两种写法各一例），不联网也能验解析。
 *
 * <p>守三件事：解析出的版本/构建号/库/URL 正确；版本 JSON 的契约正确
 * （继承原版、launchwrapper 主类、--tweakClass）；原版没装时给出可读错误而不是 NPE。
 */
class LiteLoaderInstallerTest {

    /** 1.12.2 用 artefacts 写法，1.10 用 snapshots 写法。 */
    private static final String FIXTURE = """
            {
              "meta": { "version": "1.0" },
              "versions": {
                "1.12.2": {
                  "repo": {
                    "stream": "RELEASE",
                    "type": "m2",
                    "url": "http://dl.liteloader.com/repo/",
                    "classifier": ""
                  },
                  "artefacts": {
                    "com.mumfrey:liteloader": {
                      "latest": {
                        "tweakClass": "com.mumfrey.liteloader.launch.LiteLoaderTweaker",
                        "libraries": [
                          { "name": "net.minecraft:launchwrapper:1.12" },
                          { "name": "org.ow2.asm:asm-all:5.2" }
                        ],
                        "stream": "RELEASE",
                        "file": "liteloader-release.jar",
                        "version": "1.12.2",
                        "build": "1.12.2-r1",
                        "md5": "0123456789abcdef0123456789abcdef",
                        "timestamp": "1500000000"
                      }
                    }
                  }
                },
                "1.10": {
                  "repo": {
                    "stream": "SNAPSHOT",
                    "type": "m2",
                    "url": "http://repo.mumfrey.com/content/repositories/snapshots/"
                  },
                  "snapshots": {
                    "libraries": [ { "name": "net.minecraft:launchwrapper:1.12" } ],
                    "com.mumfrey:liteloader": {
                      "5e732dc446f9fe2abe5f9decaec40cde": {
                        "tweakClass": "com.mumfrey.liteloader.launch.LiteLoaderTweaker",
                        "libraries": [ { "name": "net.minecraft:launchwrapper:1.12" } ],
                        "file": "liteloader-1.10-SNAPSHOT.jar",
                        "version": "1.10-SNAPSHOT",
                        "build": "1.10-SNAPSHOT-rB840010-b4-4",
                        "md5": "5e732dc446f9fe2abe5f9decaec40cde"
                      }
                    }
                  }
                }
              }
            }
            """;

    @Test
    void parsesReleaseArtefactWithRepoUrl() {
        List<LiteLoaderInstaller.Option> options =
                LiteLoaderInstaller.parseOptions(FIXTURE, "1.12.2");
        assertEquals(1, options.size());
        LiteLoaderInstaller.Option option = options.get(0);
        assertEquals("1.12.2", option.version());
        assertEquals("1.12.2-r1", option.build());
        assertEquals("com.mumfrey.liteloader.launch.LiteLoaderTweaker", option.tweakClass());
        assertEquals(List.of("net.minecraft:launchwrapper:1.12", "org.ow2.asm:asm-all:5.2"),
                option.libraries());
        assertEquals("0123456789abcdef0123456789abcdef", option.md5());
        assertEquals("http://dl.liteloader.com/repo/com/mumfrey/liteloader/1.12.2/liteloader-release.jar",
                option.jarUrl());
    }

    @Test
    void parsesSnapshotStyleEntriesToo() {
        List<LiteLoaderInstaller.Option> options = LiteLoaderInstaller.parseOptions(FIXTURE, "1.10");
        assertEquals(1, options.size());
        assertEquals("1.10-SNAPSHOT", options.get(0).version());
        assertTrue(options.get(0).jarUrl().contains("/content/repositories/snapshots/"),
                options.get(0).jarUrl());
    }

    @Test
    void unknownMinecraftVersionYieldsNothingInsteadOfGuessing() {
        assertTrue(LiteLoaderInstaller.parseOptions(FIXTURE, "1.20.1").isEmpty(),
                "1.13+ 从没有 LiteLoader，不能凭空造一个");
        assertTrue(LiteLoaderInstaller.parseOptions("", "1.12.2").isEmpty());
        assertTrue(LiteLoaderInstaller.parseOptions("{ 不是 json", "1.12.2").isEmpty());
    }

    @Test
    void buildsInheritingVersionJsonWithTweakClass() {
        LiteLoaderInstaller.Option option = LiteLoaderInstaller.parseOptions(FIXTURE, "1.12.2").get(0);
        String json = LiteLoaderInstaller.buildVersionJson("1.12.2", "liteloader-1.12.2", option);
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();

        assertEquals("liteloader-1.12.2", root.get("id").getAsString());
        assertEquals("1.12.2", root.get("inheritsFrom").getAsString());
        assertEquals("net.minecraft.launchwrapper.Launch", root.get("mainClass").getAsString());
        String args = root.get("minecraftArguments").getAsString();
        assertTrue(args.contains("--tweakClass com.mumfrey.liteloader.launch.LiteLoaderTweaker"), args);
        assertTrue(args.contains("${auth_player_name}"), "带占位符才能被启动器替换：" + args);
        assertTrue(args.contains("${game_directory}"), args);

        var libraries = root.getAsJsonArray("libraries");
        assertTrue(libraries.size() >= 3, "应有 2 个依赖库 + liteloader 本体，实际 " + libraries.size());
        boolean hasSelf = false;
        for (var item : libraries) {
            if ("com.mumfrey:liteloader:1.12.2".equals(item.getAsJsonObject().get("name").getAsString())) {
                hasSelf = true;
            }
        }
        assertTrue(hasSelf, "classpath 里必须有 liteloader 本体");
    }

@Test
    void candidateUrlsCoverBothOfficialRepos() {
        List<String> urls = LiteLoaderInstaller.candidateUrls(
                "http://dl.liteloader.com/repo/", "1.12.2", "liteloader-release.jar");
        assertTrue(urls.size() >= 3, "至少要有 dl.liteloader.com 与 repo.mumfrey.com 两个候选：" + urls);
        assertTrue(urls.get(0).startsWith("http://dl.liteloader.com/repo/"), urls.get(0));
        assertTrue(urls.stream().anyMatch(url -> url.contains("repo.mumfrey.com")), String.valueOf(urls));
        // 每个候选都指向标准 maven 路径
        for (String url : urls) {
            assertTrue(url.endsWith("/com/mumfrey/liteloader/1.12.2/liteloader-release.jar"), url);
        }
    }
    @Test
    void installRefusesWhenVanillaIsMissing(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) {
        LiteLoaderInstaller installer = new LiteLoaderInstaller(root);
        LiteLoaderInstaller.Option option = LiteLoaderInstaller.parseOptions(FIXTURE, "1.12.2").get(0);
        java.io.IOException failure = assertThrows(java.io.IOException.class, () ->
                installer.install("1.12.2", option, message -> { }));
        assertTrue(failure.getMessage().contains("请先把 Minecraft 1.12.2 装好"),
                failure.getMessage());
        assertFalse(failure.getMessage().isBlank());
    }

    @Test
    void handlesOnlyLiteLoaderId() {
        assertTrue(LiteLoaderInstaller.handles("liteloader"));
        assertTrue(LiteLoaderInstaller.handles("  LiteLoader "));
        assertFalse(LiteLoaderInstaller.handles("fabric"));
        assertFalse(LiteLoaderInstaller.handles(null));
    }
}
