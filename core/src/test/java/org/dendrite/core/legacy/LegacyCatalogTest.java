package org.dendrite.core.legacy;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 考古分级的离线回归。
 *
 * <p>守三件事：
 * <ol>
 *   <li>id → 分级的判定必须与官方清单的 id 形态一致（尤其 {@code inf-} 不能被当成 Indev）；</li>
 *   <li>失传条目必须带说明，且文案里的 {@code {published}/{first}/{last}} 会被真实统计替换，
 *       不会把写死的旧数字留在界面上；</li>
 *   <li>资源文件缺失或格式错误要**明确报错**，不能静默返回空列表假装"没有失传版本"。</li>
 * </ol>
 */
class LegacyCatalogTest {

    @Test
    void classifiesOfficialManifestIds() {
        assertEquals(LegacyEra.PRE_CLASSIC, LegacyEra.classify("rd-132211").orElseThrow());
        assertEquals(LegacyEra.PRE_CLASSIC, LegacyEra.classify("rd-20090515").orElseThrow());
        assertEquals(LegacyEra.CLASSIC, LegacyEra.classify("c0.0.13a").orElseThrow());
        assertEquals(LegacyEra.CLASSIC, LegacyEra.classify("c0.30_01c").orElseThrow());
        assertEquals(LegacyEra.INFDEV, LegacyEra.classify("inf-20100618").orElseThrow());
        assertEquals(LegacyEra.ALPHA, LegacyEra.classify("a1.2.6").orElseThrow());
        assertEquals(LegacyEra.BETA, LegacyEra.classify("b1.7.3").orElseThrow());
        // 官方清单里没有 Indev，但识别规则必须留着：社区整合包会用 in-* 命名
        assertEquals(LegacyEra.INDEV, LegacyEra.classify("in-20091223-1457").orElseThrow());
    }

    @Test
    void modernVersionsAreNotLegacy() {
        for (String id : List.of("1.20.1", "1.21.1", "26.3", "25w14a", "1.8.9", "1.0", "12w01a")) {
            assertTrue(LegacyEra.classify(id).isEmpty(), "现代版本不应被判成考古版本：" + id);
        }
        assertTrue(LegacyEra.classify("").isEmpty());
        assertTrue(LegacyEra.classify(null).isEmpty());
        // 前缀相似但不带数字的 id 也不能误判
        assertTrue(LegacyEra.classify("c").isEmpty());
        assertTrue(LegacyEra.classify("abc").isEmpty());
    }

    @Test
    void statsCountEachEraAndKeepNewestOldest() {
        List<String> published = List.of(
                "b1.8.1", "b1.7.3", "b1.0",
                "a1.2.6", "a1.0.4",
                "inf-20100618",
                "c0.30_01c", "c0.0.11a",
                "rd-160052", "rd-132211",
                "1.21.1");
        Map<LegacyEra, LegacyCatalog.EraStats> stats = LegacyCatalog.statsOf(published);
        assertEquals(3, stats.get(LegacyEra.BETA).publishedCount());
        // 语义：earliest = 时间上最早，latest = 时间上最新（清单本身是新→旧）
        assertEquals("b1.0", stats.get(LegacyEra.BETA).earliestId());
        assertEquals("b1.8.1", stats.get(LegacyEra.BETA).latestId());
        assertEquals(2, stats.get(LegacyEra.ALPHA).publishedCount());
        assertEquals(1, stats.get(LegacyEra.INFDEV).publishedCount());
        assertEquals(2, stats.get(LegacyEra.CLASSIC).publishedCount());
        assertEquals(2, stats.get(LegacyEra.PRE_CLASSIC).publishedCount());
        assertEquals(0, stats.get(LegacyEra.INDEV).publishedCount(), "官方清单从未收录 Indev");
    }

    @Test
    void lostEntriesComeFromResourceAndExplainWhy() {
        Map<LegacyEra, LegacyCatalog.EraStats> stats = LegacyCatalog.statsOf(List.of("b1.8.1", "b1.0"));
        List<LegacyCatalog.LostVersion> lost = LegacyCatalog.lostVersions(stats::get);
        assertFalse(lost.isEmpty(), "必须至少有一条失传条目");
        for (LegacyCatalog.LostVersion entry : lost) {
            assertFalse(entry.id().isBlank());
            assertFalse(entry.name().isBlank());
            assertNotNull(entry.era());
            assertFalse(entry.notes().isBlank(), "失传条目必须说明原因：" + entry.id());
            assertFalse(entry.notes().contains("{published}"), "占位符必须已被替换：" + entry.id());
            assertFalse(entry.notes().contains("{earliest}"), "占位符必须已被替换：" + entry.id());
            assertFalse(entry.notes().contains("{latest}"), "占位符必须已被替换：" + entry.id());
        }
        LegacyCatalog.LostVersion indev = lost.stream()
                .filter(entry -> entry.era() == LegacyEra.INDEV).findFirst().orElseThrow();
        assertTrue(indev.notes().contains("未公开") || indev.notes().contains("没有"),
                "Indev 条目要说清「官方没有」这件事：" + indev.notes());
        assertTrue(indev.notes().contains("0"), "已收录数量应被真实统计替换：" + indev.notes());
    }

    @Test
    void unknownStatsRenderUnknownInsteadOfMakingUpNumbers() {
        List<LegacyCatalog.LostVersion> lost = LegacyCatalog.lostVersions(era -> null);
        assertFalse(lost.isEmpty());
        assertTrue(lost.stream().allMatch(entry -> entry.notes().contains("未知")),
                "没有统计时必须写「未知」，不能编数字");
    }

    @Test
    void lostIdsAreRecognisedAndModernIdsAreNot() {
        assertTrue(LegacyCatalog.isLostVersion("indev-era"));
        assertFalse(LegacyCatalog.isLostVersion("1.20.1"));
        assertFalse(LegacyCatalog.isLostVersion(""));
        assertTrue(LegacyCatalog.lostSummary("indev-era").contains("Indev"));
        assertFalse(LegacyCatalog.lostSummary("indev-era").contains("未知"), "安装期文案不能出现未替换的统计："
                + LegacyCatalog.lostSummary("indev-era"));
        assertEquals("", LegacyCatalog.lostSummary("1.20.1"));
    }

    @Test
    void resourceParsingRejectsBrokenData() {
        assertThrows(IllegalStateException.class, () -> LegacyCatalog.parse("{}"));
        assertThrows(IllegalStateException.class,
                () -> LegacyCatalog.parse("{\"entries\":[{\"id\":\"x\"}]}"));
        assertThrows(RuntimeException.class, () -> LegacyCatalog.parse("not json"));
        assertEquals(LegacyEra.BETA, LegacyEra.fromKey("beta"));
        assertEquals(LegacyEra.BETA, LegacyEra.fromKey("  BETA "));
        assertNull(LegacyEra.fromKey(""));
        assertNull(LegacyEra.fromKey("gamma"));
    }

    @Test
    void javaRequirementIsEightForEveryLegacyEra() {
        for (LegacyEra era : LegacyEra.chronological()) {
            assertEquals(8, era.javaMajor(), era + " 阶段官方 JSON 声明 Java 8");
            assertEquals(8, org.dendrite.core.java.JavaSuitability.requiredMajor(
                    switch (era) {
                        case PRE_CLASSIC -> "rd-132211";
                        case CLASSIC -> "c0.30_01c";
                        case INDEV -> "in-20091223-1457";
                        case INFDEV -> "inf-20100618";
                        case ALPHA -> "a1.2.6";
                        case BETA -> "b1.7.3";
                    }));
        }
    }
}
