package org.dendrite.core.install;

import com.google.gson.JsonParser;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.proto.v1.DownloadSource;
import org.dendrite.proto.v1.LoaderKind;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Forge / NeoForge 安装器的纯逻辑测试。
 *
 * <p>这三组东西一旦写错，症状都很隐蔽：URL 错了是 404（提示不明确）、
 * 版本目录名错了是"装成功了但找不到版本"、NeoForge 前缀映射错了是"没有可用版本"。
 * 所以全部钉死在测试里，不依赖网络。
 */
class ForgeInstallerTest {

    @Test
    void flavorMappingCoversOnlyForgeFamily() {
        assertEquals(ForgeInstaller.Flavor.FORGE,
                ForgeInstaller.Flavor.of(LoaderKind.LOADER_KIND_FORGE));
        assertEquals(ForgeInstaller.Flavor.NEOFORGE,
                ForgeInstaller.Flavor.of(LoaderKind.LOADER_KIND_NEOFORGE));

        // 元数据型加载器不能落到这里（它们有自己的安装器）
        assertNull(ForgeInstaller.Flavor.of(LoaderKind.LOADER_KIND_FABRIC));
        assertNull(ForgeInstaller.Flavor.of(LoaderKind.LOADER_KIND_QUILT));
        assertNull(ForgeInstaller.Flavor.of(LoaderKind.LOADER_KIND_VANILLA));
        assertNull(ForgeInstaller.Flavor.of(LoaderKind.LOADER_KIND_FORBRIC));
        assertNull(ForgeInstaller.Flavor.of(LoaderKind.LOADER_KIND_MORROW));
    }

    @Test
    void forgeInstallerUrlFollowsMavenLayout() {
        // 实测可下载：https://maven.minecraftforge.net/net/minecraftforge/forge/1.20.1-47.4.28/forge-1.20.1-47.4.28-installer.jar
        assertEquals(
                "https://maven.minecraftforge.net/net/minecraftforge/forge/1.20.1-47.4.28/"
                        + "forge-1.20.1-47.4.28-installer.jar",
                ForgeInstaller.installerUrl(ForgeInstaller.Flavor.FORGE, "1.20.1", "47.4.28"));
    }

    @Test
    void neoForgeInstallerUrlFollowsMavenLayout() {
        assertEquals(
                "https://maven.neoforged.net/releases/net/neoforged/neoforge/"
                        + "21.1.263/neoforge-21.1.263-installer.jar",
                ForgeInstaller.installerUrl(ForgeInstaller.Flavor.NEOFORGE, "1.21.1", "21.1.263"));
    }

    @Test
    void expectedVersionIdsMatchInstallerOutput() {
        // Forge 生成 "1.20.1-forge-47.4.28"（实测），NeoForge 生成 "neoforge-<ver>"
        assertEquals("1.20.1-forge-47.4.28",
                ForgeInstaller.expectedVersionId(ForgeInstaller.Flavor.FORGE, "1.20.1", "47.4.28"));
        assertEquals("neoforge-21.1.263",
                ForgeInstaller.expectedVersionId(ForgeInstaller.Flavor.NEOFORGE, "1.21.1", "21.1.263"));
    }

    @Test
    void neoForgePrefixMapsMinecraftVersions() {
        // NeoForge 的版本号 = MC 版本去掉前导 "1."
        assertEquals("21.1", ForgeInstaller.neoForgePrefix("1.21.1"));
        assertEquals("20.6", ForgeInstaller.neoForgePrefix("1.20.6"));
        assertEquals("20.4", ForgeInstaller.neoForgePrefix("1.20.4"));
        // 1.20.1 时代 NeoForge 还叫 net.neoforged:forge:47.x，不在 neoforge 清单里，
        // 所以按 "20.1." 前缀过滤会得到空列表 —— 调用方据此报"该版本没有 NeoForge"。
        assertEquals("20.1", ForgeInstaller.neoForgePrefix("1.20.1"));
        assertNull(ForgeInstaller.neoForgePrefix("b1.7.3"), "非 1.x 版本没有映射");
        assertNull(ForgeInstaller.neoForgePrefix(""), "空版本要安全返回");
        assertNull(ForgeInstaller.neoForgePrefix(null));
    }

    @Test
    void bmclNeoForgeArrayUsesVerifiedSchema() throws IOException {
        var json = JsonParser.parseString("""
                [
                  {"version":"21.1.264","mcversion":"1.21.1",
                   "installerPath":"/maven/net/neoforged/neoforge/21.1.264/neoforge-21.1.264-installer.jar"},
                  {"version":"21.1.265","mcversion":"1.21.1",
                   "installerPath":"/maven/net/neoforged/neoforge/21.1.265/neoforge-21.1.265-installer.jar"}
                ]
                """);
        assertEquals(List.of("21.1.264", "21.1.265"),
                ForgeInstaller.parseBmclNeoForgeVersions(json, "1.21.1", false));
    }

    @Test
    void bmclNeoForgeRequiresExactMinecraftAndVersionPrefix() throws IOException {
        var json = JsonParser.parseString("""
                [
                  {"version":"21.1.265","mcversion":"1.21.2"},
                  {"version":"21.1.266","mcversion":"1.21.1 "},
                  {"version":"21.10.1","mcversion":"1.21.1"},
                  {"version":"20.6.119","mcversion":"1.21.1"},
                  {"version":"21.1.264","mcversion":"1.21.1"}
                ]
                """);
        assertEquals(List.of("21.1.264"),
                ForgeInstaller.parseBmclNeoForgeVersions(json, "1.21.1", false));
    }

    @Test
    void bmclNeoForgePrereleasesRequireExplicitOptIn() throws IOException {
        var json = JsonParser.parseString("""
                [
                  {"version":"21.1.265","mcversion":"1.21.1"},
                  {"version":"21.1.266-beta","mcversion":"1.21.1"},
                  {"version":"21.1.267-rc.1","mcversion":"1.21.1"},
                  {"version":"21.1.268-SNAPSHOT","mcversion":"1.21.1"},
                  {"version":"21.1.invalid","mcversion":"1.21.1"},
                  {"version":"21.1.269/installer.jar","mcversion":"1.21.1"}
                ]
                """);
        assertEquals(List.of("21.1.265"),
                ForgeInstaller.parseBmclNeoForgeVersions(json, "1.21.1", false));
        assertEquals(List.of("21.1.265", "21.1.266-beta", "21.1.267-rc.1", "21.1.268-SNAPSHOT"),
                ForgeInstaller.parseBmclNeoForgeVersions(json, "1.21.1", true));
    }

    @Test
    void officialNeoForgeKeepsVersionsObjectAndFiltersPrereleases() throws IOException {
        var json = JsonParser.parseString("""
                {"versions":["21.1.265","21.1.266-beta","21.1.267-rc.1","21.1.268-SNAPSHOT",
                             "21.10.1","20.6.119","21.1.invalid","21.1.269/installer.jar"]}
                """);
        assertEquals(List.of("21.1.265"),
                ForgeInstaller.parseNeoForgeVersions(json, "1.21.1", false));
        assertEquals(List.of("21.1.265", "21.1.266-beta", "21.1.267-rc.1", "21.1.268-SNAPSHOT"),
                ForgeInstaller.parseNeoForgeVersions(json, "1.21.1", true));
    }

    @Test
    void bmclNeoForgeRejectsMalformedShapesInsteadOfReturningEmpty() {
        for (String json : List.of(
                "null", "{}", "{\"versions\":[]}", "[null]", "[true]", "[\"21.1.265\"]", "[{}]",
                "[{\"version\":\"21.1.265\"}]",
                "[{\"mcversion\":\"1.21.1\"}]",
                "[{\"version\":265,\"mcversion\":\"1.21.1\"}]",
                "[{\"version\":\"21.1.265\",\"mcversion\":null}]",
                "[{\"version\":\"21.1.265\",\"mcversion\":1211}]")) {
            assertThrows(IOException.class, () -> ForgeInstaller.parseBmclNeoForgeVersions(
                    JsonParser.parseString(json), "1.21.1", false), json);
        }
        assertThrows(IOException.class,
                () -> ForgeInstaller.parseBmclNeoForgeVersions(null, "1.21.1", false));
    }

    @Test
    void officialNeoForgeRejectsMalformedShapesInsteadOfReturningEmpty() {
        for (String json : List.of("null", "[]", "{}", "{\"versions\":null}",
                "{\"versions\":\"21.1.265\"}", "{\"versions\":[null]}",
                "{\"versions\":[265]}", "{\"versions\":[{}]}")) {
            assertThrows(IOException.class, () -> ForgeInstaller.parseNeoForgeVersions(
                    JsonParser.parseString(json), "1.21.1", false), json);
        }
        assertThrows(IOException.class,
                () -> ForgeInstaller.parseNeoForgeVersions(null, "1.21.1", false));
    }

    @Test
    void emptyOrUnmatchedNeoForgeListsDoNotInventVersions() throws IOException {
        assertTrue(ForgeInstaller.parseNeoForgeVersions(
                JsonParser.parseString("{\"versions\":[]}"), "1.21.1", false).isEmpty());
        assertTrue(ForgeInstaller.parseBmclNeoForgeVersions(
                JsonParser.parseString("[]"), "1.21.1", false).isEmpty());
        assertTrue(ForgeInstaller.parseBmclNeoForgeVersions(JsonParser.parseString("""
                [{"version":"21.1.265","mcversion":"1.21.2"}]
                """), "1.21.1", false).isEmpty());
        assertTrue(ForgeInstaller.parseNeoForgeVersions(
                JsonParser.parseString("{\"versions\":[\"21.1.265\"]}"), "b1.7.3", false).isEmpty());
    }

    @Test
    void installerSha1AcceptsOnlyHexAndNormalizesWhitespaceAndCase() throws IOException {
        String hash = "ABCD".repeat(10);
        assertEquals("abcd".repeat(10), ForgeInstaller.parseInstallerSha1(" \r\n" + hash + "\n\t"));
        assertEquals("0123456789abcdef0123456789abcdef01234567",
                ForgeInstaller.parseInstallerSha1("0123456789abcdef0123456789abcdef01234567"));
    }

    @Test
    void installerSha1RejectsMissingMalformedOrDecoratedHashes() {
        String hash = "a".repeat(40);
        for (String text : List.of("", " ", "a".repeat(39), "a".repeat(41), "g".repeat(40),
                hash + "  installer.jar", "\"" + hash + "\"", "<html>404</html>")) {
            assertThrows(IOException.class, () -> ForgeInstaller.parseInstallerSha1(text), text);
        }
        assertThrows(IOException.class, () -> ForgeInstaller.parseInstallerSha1(null));
    }

    @Test
    void installerAndSha1CandidatesFollowTheSameMirrorMode() {
        var mirrors = MirrorRules.bmclApi();
        for (ForgeInstaller.Flavor flavor : ForgeInstaller.Flavor.values()) {
            String official = ForgeInstaller.installerUrl(flavor,
                    flavor == ForgeInstaller.Flavor.NEOFORGE ? "1.21.1" : "1.20.1",
                    flavor == ForgeInstaller.Flavor.NEOFORGE ? "21.1.265" : "47.4.28");
            String mirrored = mirrors.resolveFirst(official, MirrorRules.Mode.PREFER_MIRROR);
            for (MirrorRules.Mode mode : MirrorRules.Mode.values()) {
                List<String> expected = switch (mode) {
                    case OFFICIAL_ONLY -> List.of(official);
                    case PREFER_OFFICIAL -> List.of(official, mirrored);
                    case PREFER_MIRROR -> List.of(mirrored, official);
                };
                assertEquals(expected, mirrors.resolve(official, mode));
                assertEquals(expected.stream().map(url -> url + ".sha1").toList(),
                        mirrors.resolve(official + ".sha1", mode));
            }
        }
        String neoForgeUrl = ForgeInstaller.installerUrl(
                ForgeInstaller.Flavor.NEOFORGE, "1.21.1", "21.1.265");
        assertEquals(MirrorRules.BMCLAPI_ROOT
                        + "/maven/net/neoforged/neoforge/21.1.265/neoforge-21.1.265-installer.jar",
                mirrors.resolveFirst(neoForgeUrl, MirrorRules.Mode.PREFER_MIRROR));
    }

    @Test
    void installerSourceUsesActualHostWithoutPretendingOfficial() {
        for (ForgeInstaller.Flavor flavor : ForgeInstaller.Flavor.values()) {
            String official = ForgeInstaller.installerUrl(flavor,
                    flavor == ForgeInstaller.Flavor.NEOFORGE ? "1.21.1" : "1.20.1",
                    flavor == ForgeInstaller.Flavor.NEOFORGE ? "21.1.265" : "47.4.28");
            assertEquals(flavor == ForgeInstaller.Flavor.FORGE
                            ? DownloadSource.DOWNLOAD_SOURCE_FORGE_MAVEN
                            : DownloadSource.DOWNLOAD_SOURCE_NEOFORGE_MAVEN,
                    ForgeInstaller.installerDownloadSource(flavor, official));
            assertEquals(DownloadSource.DOWNLOAD_SOURCE_BMCLAPI,
                    ForgeInstaller.installerDownloadSource(flavor,
                            MirrorRules.bmclApi().resolveFirst(official, MirrorRules.Mode.PREFER_MIRROR)));
            assertEquals(DownloadSource.DOWNLOAD_SOURCE_CUSTOM,
                    ForgeInstaller.installerDownloadSource(flavor,
                            MirrorRules.bmclApi("http://127.0.0.1:18080")
                                    .resolveFirst(official, MirrorRules.Mode.PREFER_MIRROR)));
        }
        assertEquals(DownloadSource.DOWNLOAD_SOURCE_UNSPECIFIED,
                ForgeInstaller.installerDownloadSource(ForgeInstaller.Flavor.NEOFORGE, ""));
        assertEquals(DownloadSource.DOWNLOAD_SOURCE_UNSPECIFIED,
                ForgeInstaller.installerDownloadSource(ForgeInstaller.Flavor.NEOFORGE, null));
    }

    @Test
    void displayNameAndKindAreStable() {
        assertEquals("Forge", ForgeInstaller.Flavor.FORGE.displayName());
        assertEquals("NeoForge", ForgeInstaller.Flavor.NEOFORGE.displayName());
        assertEquals(LoaderKind.LOADER_KIND_FORGE, ForgeInstaller.Flavor.FORGE.kind());
        assertEquals(LoaderKind.LOADER_KIND_NEOFORGE, ForgeInstaller.Flavor.NEOFORGE.kind());
    }

    @Test
    void paramsRejectMissingMinecraftVersion() {
        try {
            new ForgeInstaller.InstallParams("", "47.0.0", "", null, 0);
            throw new AssertionError("缺少 MC 版本时必须抛异常");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("Minecraft"), expected.getMessage());
        }
    }

    @Test
    void paramsDefaultToOfficialMirrorAndTimeout() {
        var params = new ForgeInstaller.InstallParams("1.20.1", "47.4.28", "", null, 0);
        // 安装参数默认优先官方；官方失败时允许按规则回退镜像。
        assertEquals(org.dendrite.core.download.MirrorRules.Mode.PREFER_OFFICIAL, params.mirrorMode());
        assertTrue(params.timeoutMs() > 0, "必须给安装器一个超时");
    }
}
