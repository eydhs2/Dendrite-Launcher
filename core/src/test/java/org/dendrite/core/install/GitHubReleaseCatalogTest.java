package org.dendrite.core.install;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GitHub Releases 清单的离线回归。
 *
 * <p>fixture 按真实 API 返回结构裁剪（Forbric 的 installer jar、Morrow 的 client jar），
 * 断言：主资产挑得对、MC 版本能从资产名抠出来、按目标 MC 过滤生效、预发布被标注。
 */
class GitHubReleaseCatalogTest {

    private static final String FIXTURE = """
            [
              {
                "tag_name": "v1.0.7",
                "name": "v1.0.7",
                "prerelease": false,
                "published_at": "2026-09-01T10:00:00Z",
                "assets": [
                  { "name": "morrow-server-1.20.1-1.0.7.jar",
                    "browser_download_url": "https://example.invalid/server.jar" },
                  { "name": "morrow-client-1.20.1-1.0.7.jar",
                    "browser_download_url": "https://example.invalid/client.jar" }
                ]
              },
              {
                "tag_name": "v1.0.2",
                "name": "v1.0.2",
                "prerelease": false,
                "published_at": "2026-07-01T10:00:00Z",
                "assets": [
                  { "name": "morrow-client-1.20.1-1.0.2.jar",
                    "browser_download_url": "https://example.invalid/client-102.jar" }
                ]
              }
            ]
            """;

    private static final String FORBRIC_FIXTURE = """
            [
              {
                "tag_name": "v0.3.1-beta2",
                "name": "v0.3.1-beta2",
                "prerelease": true,
                "published_at": "2026-10-20T10:00:00Z",
                "assets": [
                  { "name": "Forbric-Installer.bat",
                    "browser_download_url": "https://example.invalid/installer.bat" },
                  { "name": "forbric-kernel-installer-0.3.1-beta2.jar",
                    "browser_download_url": "https://example.invalid/forbric.jar" }
                ]
              }
            ]
            """;

    @Test
    void morrowPicksClientJarAndParsesMinecraftVersion() {
        List<GitHubReleaseCatalog.Release> releases =
                GitHubReleaseCatalog.parse("morrow", FIXTURE, "1.20.1");
        assertEquals(2, releases.size());
        GitHubReleaseCatalog.Release newest = releases.get(0);
        assertEquals("1.0.7", newest.version());
        assertEquals("1.20.1", newest.minecraftVersion());
        assertEquals("morrow-client-1.20.1-1.0.7.jar", newest.assetName());
        assertEquals("https://example.invalid/client.jar", newest.assetUrl());
        assertFalse(newest.prerelease());
    }

    @Test
    void morrowFiltersOutOtherMinecraftVersions() {
        List<GitHubReleaseCatalog.Release> none =
                GitHubReleaseCatalog.parse("morrow", FIXTURE, "1.19.2");
        assertTrue(none.isEmpty(), "资产只支持 1.20.1，问 1.19.2 不该给");
    }

    @Test
    void forbricPicksKernelInstallerAndMarksPrerelease() {
        List<GitHubReleaseCatalog.Release> releases =
                GitHubReleaseCatalog.parse("forbric", FORBRIC_FIXTURE, "1.21.1");
        assertEquals(1, releases.size());
        GitHubReleaseCatalog.Release release = releases.get(0);
        assertEquals("0.3.1-beta2", release.version(), "tag 的 v 前缀要去掉");
        assertTrue(release.prerelease());
        assertEquals("forbric-kernel-installer-0.3.1-beta2.jar", release.assetName());
        assertEquals("", release.minecraftVersion(), "Forbric 资产名不带 MC 版本，不能瞎猜");
    }

    @Test
    void forbricIsListedForAnyMinecraftVersionBecauseAssetHasNoVersion() {
        // 资产名里没有 MC 版本 → 不按版本过滤，但 note 会写明"资产未标注 MC 版本"
        assertEquals(1, GitHubReleaseCatalog.parse("forbric", FORBRIC_FIXTURE, "1.20.1").size());
    }

    @Test
    void onlyKnownLoadersAreHandled() {
        assertTrue(GitHubReleaseCatalog.handles("forbric"));
        assertTrue(GitHubReleaseCatalog.handles("Morrow"));
        assertFalse(GitHubReleaseCatalog.handles("fabric"));
        assertNull(GitHubReleaseCatalog.repoOf("optifine"));
    }

    @Test
    void brokenPayloadYieldsEmptyInsteadOfThrowing() {
        assertTrue(GitHubReleaseCatalog.parse("morrow", "{不是数组", "1.20.1").isEmpty());
        assertTrue(GitHubReleaseCatalog.parse("morrow", "", "1.20.1").isEmpty());
        assertTrue(GitHubReleaseCatalog.parse("morrow", "[]", "1.20.1").isEmpty());
    }
}
