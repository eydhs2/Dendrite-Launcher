package org.dendrite.core.install;

import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.ResumableDownloader;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.proto.v1.LoaderKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cleanroom / Forbric 共用的「GitHub 发行版 → 无头 installer」路径的离线回归。
 *
 * <p>fixture 是 2026-11 抓的**真实 API 响应裁剪版**（只留一个发行版与关键资产），
 * 校验值也是当次实测的真实 digest，所以这些断言同时钉住了三件事：
 * <ol>
 *   <li>只挑 installer jar，不误挑 {@code -universal.jar} / {@code .zip} / {@code .bat}；</li>
 *   <li>{@code sha256:<hex>} 能被正确规整成下载校验用的期望值（拿不到就必须拒绝安装）；</li>
 *   <li>版本目录名契约（{@code Cleanroom-<ver>} / {@code <MC>-forbric>}）与命令行参数。</li>
 * </ol>
 */
class GitHubReleaseInstallerTest {

    /** CleanroomMC/Cleanroom 的 0.7.14-alpha（assets 顺序与 CI 上传顺序一致）。 */
    private static final String CLEANROOM_FIXTURE = """
            [
              {
                "tag_name": "0.7.14-alpha",
                "name": "0.7.14-alpha",
                "prerelease": false,
                "published_at": "2026-10-28T21:40:59Z",
                "assets": [
                  { "name": "cleanroom-0.7.14-alpha-universal.jar",
                    "browser_download_url": "https://github.com/CleanroomMC/Cleanroom/releases/download/0.7.14-alpha/cleanroom-0.7.14-alpha-universal.jar",
                    "digest": "sha256:501971a551194469da102e43202d454cb80de954efd3f2915f37f43eb28c591d" },
                  { "name": "cleanroom-0.7.14-alpha.zip",
                    "browser_download_url": "https://github.com/CleanroomMC/Cleanroom/releases/download/0.7.14-alpha/cleanroom-0.7.14-alpha.zip",
                    "digest": "sha256:117705e59789c9a173c73787adbdc50ff8a16c579f13a95e5cceba4f67525f04" },
                  { "name": "cleanroom-0.7.14-alpha-installer.jar",
                    "browser_download_url": "https://github.com/CleanroomMC/Cleanroom/releases/download/0.7.14-alpha/cleanroom-0.7.14-alpha-installer.jar",
                    "digest": "sha256:03e0e55217271c90792762ab4acf94f123a0a20b60a3d13932e035d40ed4daca" }
                ]
              },
              {
                "tag_name": "0.7.13-alpha",
                "name": "0.7.13-alpha",
                "prerelease": false,
                "published_at": "2026-10-28T12:42:55Z",
                "assets": [
                  { "name": "cleanroom-0.7.13-alpha-installer.jar",
                    "browser_download_url": "https://github.com/CleanroomMC/Cleanroom/releases/download/0.7.13-alpha/cleanroom-0.7.13-alpha-installer.jar",
                    "digest": "sha256:6cb0be649d526fc2ef76905db513befc0d7cb08293a80e771430d2378b3c1bd3" }
                ]
              }
            ]
            """;

    /** Ray-T-r/Minecraft-Forbric-mod-loader 的 v0.3.1-beta2（资产顺序照真实响应）。 */
    private static final String FORBRIC_FIXTURE = """
            [
              {
                "tag_name": "v0.3.1-beta2",
                "name": "v0.3.1-beta2",
                "prerelease": true,
                "published_at": "2026-10-02T13:54:24Z",
                "assets": [
                  { "name": "Forbric-Installer.bat",
                    "browser_download_url": "https://github.com/Ray-T-r/Minecraft-Forbric-mod-loader/releases/download/v0.3.1-beta2/Forbric-Installer.bat",
                    "digest": "sha256:8b6b25e31d0ede93ee17687e1359e69daa9fa2120210cdfddfd97bf7013fca1f" },
                  { "name": "Forbric-Installer.command",
                    "browser_download_url": "https://github.com/Ray-T-r/Minecraft-Forbric-mod-loader/releases/download/v0.3.1-beta2/Forbric-Installer.command",
                    "digest": "sha256:f8d3954f1bfeb399a7632b8c031acf3badefcccf0359d3da4767554685a6872c" },
                  { "name": "forbric-kernel-installer-0.3.1-beta2.jar",
                    "browser_download_url": "https://github.com/Ray-T-r/Minecraft-Forbric-mod-loader/releases/download/v0.3.1-beta2/forbric-kernel-installer-0.3.1-beta2.jar",
                    "digest": "sha256:920d29654f0cd70143787446c01d2ea32a48d5c5d453f53b0503c1db17b2f313" },
                  { "name": "forbric-kernel-installer-0.3.1-beta2.zip",
                    "browser_download_url": "https://github.com/Ray-T-r/Minecraft-Forbric-mod-loader/releases/download/v0.3.1-beta2/forbric-kernel-installer-0.3.1-beta2.zip",
                    "digest": "sha256:8f0671af42642f7eed59b4a2bc6d233f4c80a46070e86afca0bebed0a86a4307" }
                ]
              },
              {
                "tag_name": "v0.3.0",
                "name": "v0.3.0",
                "prerelease": false,
                "published_at": "2026-09-28T03:38:04Z",
                "assets": [
                  { "name": "forbric-kernel-installer-0.3.0.jar",
                    "browser_download_url": "https://github.com/Ray-T-r/Minecraft-Forbric-mod-loader/releases/download/v0.3.0/forbric-kernel-installer-0.3.0.jar",
                    "digest": "sha256:3ca893ec9e753bbdfcfa6f496794e80d1418d0c0239ea767cfdc12f4c1056a62" }
                ]
              }
            ]
            """;

    // ------------------------------------------------------------------
    //  口味映射与版本 id 契约
    // ------------------------------------------------------------------

    @Test
    void flavorMappingCoversExactlyCleanroomAndForbric() {
        assertEquals(GitHubReleaseInstaller.Flavor.CLEANROOM,
                GitHubReleaseInstaller.Flavor.of(LoaderKind.LOADER_KIND_CLEANROOM));
        assertEquals(GitHubReleaseInstaller.Flavor.FORBRIC,
                GitHubReleaseInstaller.Flavor.of(LoaderKind.LOADER_KIND_FORBRIC));

        // 其余加载器各有自己的路径，不能误落到这里
        assertNull(GitHubReleaseInstaller.Flavor.of(LoaderKind.LOADER_KIND_FABRIC));
        assertNull(GitHubReleaseInstaller.Flavor.of(LoaderKind.LOADER_KIND_QUILT));
        assertNull(GitHubReleaseInstaller.Flavor.of(LoaderKind.LOADER_KIND_FORGE));
        assertNull(GitHubReleaseInstaller.Flavor.of(LoaderKind.LOADER_KIND_LITELOADER));
        assertNull(GitHubReleaseInstaller.Flavor.of(LoaderKind.LOADER_KIND_MORROW));
        assertNull(GitHubReleaseInstaller.Flavor.of(LoaderKind.LOADER_KIND_VANILLA));

        assertEquals(LoaderKind.LOADER_KIND_CLEANROOM,
                GitHubReleaseInstaller.Flavor.CLEANROOM.kind());
        assertEquals("CleanroomMC/Cleanroom", GitHubReleaseInstaller.Flavor.CLEANROOM.repo());
        assertEquals("Ray-T-r/Minecraft-Forbric-mod-loader",
                GitHubReleaseInstaller.Flavor.FORBRIC.repo());
    }

    @Test
    void expectedVersionIdsMatchWhatTheInstallersWrite() {
        // 实测：Cleanroom installer 的 client 模式写 versions/Cleanroom-<ver>/Cleanroom-<ver>.json
        assertEquals("Cleanroom-0.7.14-alpha", GitHubReleaseInstaller.Flavor.CLEANROOM
                .expectedVersionId("0.7.14-alpha", "1.12.2"));
        // 实测：Forbric installer 写 versions/<MC>-forbric/<MC>-forbric.json（--mc 默认 26.2）
        assertEquals("26.2-forbric",
                GitHubReleaseInstaller.Flavor.FORBRIC.expectedVersionId("0.3.1-beta2", "26.2"));
        // MC 未知时不猜版本目录名，交给"扫 versions/"兜底
        assertEquals("",
                GitHubReleaseInstaller.Flavor.FORBRIC.expectedVersionId("0.3.1-beta2", ""));
        assertEquals("",
                GitHubReleaseInstaller.Flavor.FORBRIC.expectedVersionId("0.3.1-beta2", null));
    }

    @Test
    void minecraftVersionIsReadBackFromForbricVersionDirectory() {
        assertEquals("26.2", GitHubReleaseInstaller.minecraftOf(
                GitHubReleaseInstaller.Flavor.FORBRIC, "26.2-forbric"));
        assertEquals("1.21.1", GitHubReleaseInstaller.minecraftOf(
                GitHubReleaseInstaller.Flavor.FORBRIC, "1.21.1-forbric"));
        assertEquals("", GitHubReleaseInstaller.minecraftOf(
                GitHubReleaseInstaller.Flavor.FORBRIC, "forge-47.2.0"));
        assertEquals("", GitHubReleaseInstaller.minecraftOf(
                GitHubReleaseInstaller.Flavor.CLEANROOM, "26.2-forbric"));
    }

    @Test
    void cleanroomOnlyAcceptsItsOwnMinecraftVersion() {
        // 这条在任何网络请求之前就该拦住：Cleanroom 的 install_profile.json 把 minecraft 钉在 1.12.2
        assertThrows(IOException.class, () -> releases(GitHubReleaseInstaller.Flavor.CLEANROOM, "1.20.1"));
        assertEquals("1.12.2", GitHubReleaseInstaller.Flavor.CLEANROOM.supportedMinecraft());
        assertEquals("", GitHubReleaseInstaller.Flavor.FORBRIC.supportedMinecraft(),
                "Forbric 由 installer 自己钉版本，启动器不该替它限定 MC");
    }

    // ------------------------------------------------------------------
    //  解析
    // ------------------------------------------------------------------

    @Test
    void cleanroomPicksInstallerJarAndKeepsRealDigest() {
        List<GitHubReleaseInstaller.Release> releases = GitHubReleaseInstaller.parseReleases(
                GitHubReleaseInstaller.Flavor.CLEANROOM, CLEANROOM_FIXTURE, "1.12.2");
        assertEquals(2, releases.size());

        GitHubReleaseInstaller.Release newest = releases.get(0);
        assertEquals("0.7.14-alpha", newest.version(), "版本号取自 installer 资产名");
        assertEquals("0.7.14-alpha", newest.tag());
        assertEquals("cleanroom-0.7.14-alpha-installer.jar", newest.assetName(),
                "不能挑到 -universal.jar 或 .zip");
        assertEquals("03e0e55217271c90792762ab4acf94f123a0a20b60a3d13932e035d40ed4daca",
                newest.sha256(), "GitHub 的 sha256: 前缀要剥掉");
        assertFalse(newest.prerelease());

        assertEquals("0.7.13-alpha", releases.get(1).version(), "按发布时间倒序");
        assertTrue(releases.get(1).assetUrl().startsWith("https://github.com/"));
    }

    @Test
    void forbricPicksKernelInstallerAndIgnoresZipAndScripts() {
        List<GitHubReleaseInstaller.Release> releases = GitHubReleaseInstaller.parseReleases(
                GitHubReleaseInstaller.Flavor.FORBRIC, FORBRIC_FIXTURE, "26.2");
        assertEquals(2, releases.size());

        GitHubReleaseInstaller.Release newest = releases.get(0);
        assertEquals("0.3.1-beta2", newest.version(), "tag 的 v 前缀不参与版本号");
        assertEquals("forbric-kernel-installer-0.3.1-beta2.jar", newest.assetName());
        assertEquals("920d29654f0cd70143787446c01d2ea32a48d5c5d453f53b0503c1db17b2f313",
                newest.sha256());
        assertTrue(newest.prerelease());

        assertEquals("0.3.0", releases.get(1).version(), "稳定版仍要列出来（用户可显式选）");
        assertFalse(releases.get(1).prerelease());
    }

    @Test
    void assetWithoutDigestKeepsEmptyChecksumSoInstallCanRefuse() {
        String noDigest = """
                [
                  {
                    "tag_name": "v9.9.9",
                    "prerelease": false,
                    "published_at": "2026-11-01T00:00:00Z",
                    "assets": [
                      { "name": "forbric-kernel-installer-9.9.9.jar",
                        "browser_download_url": "https://example.invalid/x.jar" }
                    ]
                  }
                ]
                """;
        List<GitHubReleaseInstaller.Release> releases = GitHubReleaseInstaller.parseReleases(
                GitHubReleaseInstaller.Flavor.FORBRIC, noDigest, "26.2");
        assertEquals(1, releases.size());
        assertEquals("", releases.get(0).sha256(),
                "没有 digest 就必须留空：安装阶段据此拒绝下载，而不是跳过校验");
    }

    @Test
    void nonSha256DigestIsNotMistakenForAVerifiedChecksum() {
        String md5Digest = """
                [
                  {
                    "tag_name": "v1.0.0",
                    "prerelease": false,
                    "published_at": "2026-11-01T00:00:00Z",
                    "assets": [
                      { "name": "forbric-kernel-installer-1.0.0.jar",
                        "browser_download_url": "https://example.invalid/x.jar",
                        "digest": "md5:0123456789abcdef0123456789abcdef" }
                    ]
                  }
                ]
                """;
        assertEquals("", GitHubReleaseInstaller.parseReleases(
                GitHubReleaseInstaller.Flavor.FORBRIC, md5Digest, "26.2").get(0).sha256());
        assertEquals("", FileDigest.parseGithubSha256("sha256:not-hex"));
        assertEquals("", FileDigest.parseGithubSha256(null));
        assertEquals("", FileDigest.parseGithubSha256(""));
        assertEquals("ab".repeat(32), FileDigest.parseGithubSha256("sha256:" + "AB".repeat(32)));
    }

    @Test
    void brokenPayloadYieldsEmptyInsteadOfThrowing() {
        for (String json : List.of("", "  ", "{不是数组", "{}", "[]", "null", "[1,2,3]",
                "[{\"tag_name\":\"x\"}]", "[{\"assets\":\"nope\"}]")) {
            assertTrue(GitHubReleaseInstaller.parseReleases(
                    GitHubReleaseInstaller.Flavor.FORBRIC, json, "26.2").isEmpty(), json);
        }
        assertTrue(GitHubReleaseInstaller.parseReleases(
                GitHubReleaseInstaller.Flavor.FORBRIC, null, "26.2").isEmpty());
    }

    @Test
    void unsafeVersionFromAssetNameIsSkipped() {
        // 资产名来自外部，版本号会拼进路径：含 .. 或分隔符一律跳过
        String hostile = """
                [
                  {
                    "tag_name": "v1",
                    "prerelease": false,
                    "published_at": "2026-11-01T00:00:00Z",
                    "assets": [
                      { "name": "forbric-kernel-installer-../../evil.jar",
                        "browser_download_url": "https://example.invalid/x.jar",
                        "digest": "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa" }
                    ]
                  }
                ]
                """;
        assertTrue(GitHubReleaseInstaller.parseReleases(
                GitHubReleaseInstaller.Flavor.FORBRIC, hostile, "26.2").isEmpty());
    }

    @Test
    void safeVersionIdRejectsPathEscapes() {
        assertTrue(GitHubReleaseInstaller.isSafeVersionId("0.7.14-alpha"));
        assertTrue(GitHubReleaseInstaller.isSafeVersionId("26.2-forbric"));
        assertTrue(GitHubReleaseInstaller.isSafeVersionId("0.3.1-beta2"));
        for (String bad : new String[]{null, "", "  ", "..", "../evil", "a/b", "a\\b",
                "26.2 forbric", "a b"}) {
            assertFalse(GitHubReleaseInstaller.isSafeVersionId(bad), String.valueOf(bad));
        }
    }

    // ------------------------------------------------------------------
    //  命令行
    // ------------------------------------------------------------------

    @Test
    void cleanroomRunsClientModeHeadlessWithYesAndJson(@TempDir Path root) {
        List<String> args = GitHubReleaseInstaller.applicationArguments(
                GitHubReleaseInstaller.Flavor.CLEANROOM, root, "");
        assertEquals(List.of("client", "--dir", root.toString(), "--yes", "--json", "--no-gui"),
                args, "Cleanroom 的安装入口是 client 子命令（--help 实测）");

        List<String> withJava = GitHubReleaseInstaller.applicationArguments(
                GitHubReleaseInstaller.Flavor.CLEANROOM, root, "C:/jdk25/bin/java.exe");
        assertEquals(List.of("client", "--dir", root.toString(), "--yes", "--json", "--no-gui",
                "--java", "C:/jdk25/bin/java.exe"), withJava, "Java 25 未在 PATH 时要能显式指定");
    }

    @Test
    void forbricRunsWithDirOnlyAndNeverInventsMinecraftVersion(@TempDir Path root) {
        assertEquals(List.of("--dir", root.toString()),
                GitHubReleaseInstaller.applicationArguments(
                        GitHubReleaseInstaller.Flavor.FORBRIC, root, "C:/jdk21/bin/java.exe"),
                "Forbric 的 installer 用自己钉的版本，多传 --mc 会让它组装一个必然失败的版本");
    }

    @Test
    void cleanroomJsonEventsBecomeReadableMessages() {
        assertEquals("安装器阶段：Looking for Java 25",
                GitHubReleaseInstaller.describeLine(GitHubReleaseInstaller.Flavor.CLEANROOM,
                        "{\"event\":\"stage\",\"name\":\"Looking for Java 25\"}"));
        assertEquals("安装器报告成功",
                GitHubReleaseInstaller.describeLine(GitHubReleaseInstaller.Flavor.CLEANROOM,
                        "{\"event\":\"result\",\"ok\":true,\"root\":\"/tmp\"}"));
        assertTrue(GitHubReleaseInstaller.describeLine(GitHubReleaseInstaller.Flavor.CLEANROOM,
                        "{\"event\":\"result\",\"ok\":false,\"message\":\"network down\"}")
                .contains("network down"));
        // 非 JSON 行原样透出（错误原因往往就在这种行里），空行丢掉
        assertEquals("plain output", GitHubReleaseInstaller.describeLine(
                GitHubReleaseInstaller.Flavor.FORBRIC, "  plain output  "));
        assertEquals("{broken", GitHubReleaseInstaller.describeLine(
                GitHubReleaseInstaller.Flavor.CLEANROOM, "{broken"));
        assertNull(GitHubReleaseInstaller.describeLine(
                GitHubReleaseInstaller.Flavor.CLEANROOM, "   "));
        assertNull(GitHubReleaseInstaller.describeLine(
                GitHubReleaseInstaller.Flavor.CLEANROOM, null));
    }

    // ------------------------------------------------------------------
    //  摘要工具
    // ------------------------------------------------------------------

    @Test
    void fileDigestVerifiesAgainstExternalExpectation(@TempDir Path root) throws Exception {
        Path file = Files.writeString(root.resolve("payload.bin"), "dendrite", StandardCharsets.UTF_8);
        // 已知答案：sha256("dendrite") 由独立工具算出后固定在这里（等价于"外部权威校验值"）
        String knownAnswer = "58c942cd4ea1cbf7199a5faf099f2bf6bf1ed6a6735633e156ba35cb461c7a4e";
        assertEquals(knownAnswer, FileDigest.sha256(file));
        assertTrue(FileDigest.matchesSha256(file, knownAnswer));
        assertTrue(FileDigest.matchesSha256(file, knownAnswer.toUpperCase()),
                "期望值大小写不同不算不匹配");
        assertFalse(FileDigest.matchesSha256(file,
                "0000000000000000000000000000000000000000000000000000000000000000"));
        assertThrows(IllegalArgumentException.class,
                () -> FileDigest.matchesSha256(file, "not-a-sha256"));
        assertEquals("7dd9d5070138dc846e782bd4dc0a1f8aae40bca9", FileDigest.sha1(file));
    }

    @Test
    void sha1SidecarAcceptsBothBareAndSha1sumFormats() {
        String hash = "f88852339ad79b7d66cc7f3d5caaebfac7356dfe";
        assertEquals(hash, FileDigest.parseSha1Sidecar(hash));
        assertEquals(hash, FileDigest.parseSha1Sidecar("  " + hash + "  liteloader-1.10.2.jar\n"));
        assertEquals("", FileDigest.parseSha1Sidecar("<html>404</html>"));
        assertEquals("", FileDigest.parseSha1Sidecar(""));
        assertEquals("", FileDigest.parseSha1Sidecar(null));
        assertEquals(hash, FileDigest.parseSha1(hash.toUpperCase()));
    }

    @Test
    void catalogStyleListingKeepsAssetAndDigestForEveryRelease() {
        List<GitHubReleaseInstaller.Release> parsed = GitHubReleaseInstaller.parseReleases(
                GitHubReleaseInstaller.Flavor.FORBRIC, FORBRIC_FIXTURE, "26.2");
        assertEquals(2, parsed.size());
        for (GitHubReleaseInstaller.Release release : parsed) {
            assertTrue(release.assetUrl().contains("github.com"),
                    "资产地址必须来自 GitHub Releases：" + release.assetUrl());
            assertEquals(64, release.sha256().length(), "每个可安装发行版都要有 sha256");
            assertTrue(GitHubReleaseInstaller.isSafeVersionId(release.version()));
        }
    }

    // ------------------------------------------------------------------

    /** 只构造对象就能触发的"无网络快速失败"路径（不支持请求的 MC 时在请求前就拒绝）。 */
    private static List<GitHubReleaseInstaller.Release> releases(
            GitHubReleaseInstaller.Flavor flavor, String minecraftVersion) throws Exception {
        try (ResumableDownloader downloader = new ResumableDownloader(2, 1)) {
            GitHubReleaseInstaller installer = new GitHubReleaseInstaller(
                    MirrorRules.bmclApi(), downloader,
                    GameDirectory.of(Path.of(System.getProperty("java.io.tmpdir"))));
            return installer.releases(flavor, minecraftVersion);
        }
    }
}
