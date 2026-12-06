package org.dendrite.core.install;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link VanillaInstaller#parseManifest} 的离线单元测试：
 * 版本清单解析是纯函数，语义必须稳定——release 过滤、类型透传、releaseTime 解析、limit 截断。
 */
class VanillaInstallerManifestTest {

    private static final String MANIFEST = """
            {
              "latest": { "release": "1.21.4", "snapshot": "25w4a" },
              "versions": [
                {
                  "id": "25w4a",
                  "type": "snapshot",
                  "url": "https://piston-meta.mojang.com/v1/packages/aa/25w4a.json",
                  "releaseTime": "2025-01-22T13:19:16+00:00"
                },
                {
                  "id": "1.21.4",
                  "type": "release",
                  "url": "https://piston-meta.mojang.com/v1/packages/bb/1.21.4.json",
                  "releaseTime": "2024-12-03T10:13:32+00:00"
                },
                {
                  "id": "1.16.5",
                  "type": "release",
                  "url": "https://piston-meta.mojang.com/v1/packages/cc/1.16.5.json",
                  "releaseTime": "2021-01-14T16:05:32+00:00"
                },
                {
                  "id": "b1.7.3",
                  "type": "old_beta",
                  "url": "https://piston-meta.mojang.com/v1/packages/dd/b1.7.3.json"
                }
              ]
            }
            """;

    @Test
    void filtersSnapshotsByDefault() {
        VanillaInstaller.GameVersionList list =
                VanillaInstaller.parseManifest(MANIFEST, false, 0,
                        "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json");

        assertEquals(2, list.versions().size());
        assertTrue(list.versions().stream().allMatch(v -> v.type().equals("release")));
        assertEquals("mojang", list.fetchedFrom());
    }

    @Test
    void includesSnapshotsWhenRequested() {
        VanillaInstaller.GameVersionList list =
                VanillaInstaller.parseManifest(MANIFEST, true, 0,
                        "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json");

        assertEquals(4, list.versions().size());
        assertEquals("25w4a", list.versions().get(0).id());
        assertEquals("snapshot", list.versions().get(0).type());
        assertEquals("old_beta", list.versions().get(3).type());
        // 缺 releaseTime 时允许为 0，不影响安装
        assertEquals(0, list.versions().get(3).releasedAtMs());
    }

    @Test
    void parsesReleaseTimeAndLimit() {
        VanillaInstaller.GameVersionList list =
                VanillaInstaller.parseManifest(MANIFEST, false, 1,
                        "https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json");

        assertEquals(1, list.versions().size());
        assertEquals("bmclapi", list.fetchedFrom());
        // 2024-12-03T10:13:32Z
        assertEquals(1733220812000L, list.versions().get(0).releasedAtMs());
        assertEquals("1.21.4", list.versions().get(0).id());
    }

    @Test
    void rejectsBrokenManifest() {
        boolean thrown = false;
        try {
            VanillaInstaller.parseManifest("{ not-json", true, 0, "https://example.com/x.json");
        } catch (RuntimeException expected) {
            thrown = true;
        }
        assertTrue(thrown, "损坏的清单必须抛异常而不是返回空列表");
    }

    @Test
    void keepsRawManifestForDiskCache() {
        VanillaInstaller.GameVersionList list =
                VanillaInstaller.parseManifest(MANIFEST, true, 0,
                        "https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json");
        assertEquals(MANIFEST, list.rawJson(), "原始清单要随解析结果一起带出（磁盘缓存需要）");
    }

    @Test
    void filtersCompleteManifestByRequest() {
        VanillaInstaller.GameVersionList complete =
                VanillaInstaller.parseManifest(MANIFEST, true, 0,
                        "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json");

        assertEquals(4, complete.versions().size());
        assertEquals(2, VanillaInstaller.filterVersions(complete.versions(), false, 0).size());
        assertEquals(3, VanillaInstaller.filterVersions(complete.versions(), true, 3).size());
        assertTrue(VanillaInstaller.filterVersions(complete.versions(), true, 0)
                .stream().anyMatch(version -> "old_beta".equals(version.type())));
        assertTrue(VanillaInstaller.filterVersions(java.util.List.of(), false, 0).isEmpty());
    }
}
