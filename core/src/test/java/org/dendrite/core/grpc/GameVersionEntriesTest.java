package org.dendrite.core.grpc;

import org.dendrite.core.install.VanillaInstaller;
import org.dendrite.core.legacy.LegacyEra;
import org.dendrite.proto.v1.GameVersionEntry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * `ListGameVersions` 映射的离线回归（不需要网络与 gRPC）。
 *
 * <p>守的是界面依赖的三条事实：
 * <ol>
 *   <li>考古版本带 `era` / `eraLabel` / `javaMajor`，现代版本三者必须为空/0；</li>
 *   <li>失传条目只在"要完整清单"时出现，且 `lost=true`、`url` 为空、`type="lost"`；</li>
 *   <li>失传条目的文案用的是**本次清单的真实统计**，不会漏成未替换的占位符。</li>
 * </ol>
 */
class GameVersionEntriesTest {

    private static VanillaInstaller.ManifestVersion version(String id, String type, long at) {
        return new VanillaInstaller.ManifestVersion(id, type, at, "https://example/" + id + ".json");
    }

    private static final List<VanillaInstaller.ManifestVersion> MANIFEST = List.of(
            version("1.21.1", "release", 1_725_000_000_000L),
            version("b1.7.3", "old_beta", 1_300_000_000_000L),
            version("a1.2.6", "old_alpha", 1_290_000_000_000L),
            version("inf-20100618", "old_alpha", 1_270_000_000_000L),
            version("c0.30_01c", "old_alpha", 1_260_000_000_000L),
            version("rd-132211", "old_alpha", 1_240_000_000_000L));

    @Test
    void legacyEntriesCarryEraMetadataAndModernOnesDoNot() {
        List<GameVersionEntry> entries = InstallServiceImpl.buildVersionEntries(MANIFEST, false);
        assertEquals(MANIFEST.size(), entries.size(), "不带失传条目时条目数应与清单一致");

        GameVersionEntry modern = entries.get(0);
        assertEquals("1.21.1", modern.getId());
        assertEquals("", modern.getEra());
        assertEquals("", modern.getEraLabel());
        assertEquals(0, modern.getJavaMajor());
        assertFalse(modern.getLost());

        GameVersionEntry beta = entries.get(1);
        assertEquals("b1.7.3", beta.getId());
        assertEquals(LegacyEra.BETA.key(), beta.getEra());
        assertEquals(LegacyEra.BETA.label(), beta.getEraLabel());
        assertEquals(8, beta.getJavaMajor());
        assertFalse(beta.getNotes().isBlank(), "考古条目要带分级说明");
        assertFalse(beta.getLost());

        assertEquals("rd-132211", entries.get(5).getId());
        assertEquals(LegacyEra.PRE_CLASSIC.key(), entries.get(5).getEra());
    }

    @Test
    void lostEntriesAppendedOnlyForFullListAndAreNotInstallable() {
        List<GameVersionEntry> full = InstallServiceImpl.buildVersionEntries(MANIFEST, true);
        assertTrue(full.size() > MANIFEST.size(), "完整清单必须追加失传条目");

        List<GameVersionEntry> lost = full.subList(MANIFEST.size(), full.size());
        assertFalse(lost.isEmpty());
        for (GameVersionEntry entry : lost) {
            assertTrue(entry.getLost(), "失传条目必须 lost=true：" + entry.getId());
            assertEquals("lost", entry.getType());
            assertEquals("", entry.getUrl(), "失传条目不能带详情 URL（没有官方元数据）");
            assertFalse(entry.getEra().isBlank());
            assertFalse(entry.getNotes().isBlank());
            assertFalse(entry.getNotes().contains("{published}"), "占位符必须已替换：" + entry.getId());
            assertEquals(0, entry.getReleasedAtMs(), "失传条目没有可信发布日期，不能编造");
        }
        assertTrue(lost.stream().anyMatch(entry -> LegacyEra.INDEV.key().equals(entry.getEra())),
                "必须有一条 Indev 失传条目");
        // 真实统计来自本次清单：Beta 收录 1 条
        String betaLost = lost.stream().filter(entry -> LegacyEra.BETA.key().equals(entry.getEra()))
                .findFirst().orElseThrow().getNotes();
        assertTrue(betaLost.contains("1 个 Beta"), "失传文案要用清单真实统计：" + betaLost);
    }
}
