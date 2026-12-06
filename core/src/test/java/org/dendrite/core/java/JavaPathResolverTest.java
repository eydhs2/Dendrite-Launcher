package org.dendrite.core.java;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 启动 Java 路径优先级（实例 &gt; 全局默认 &gt; 自动选择）的离线回归。
 *
 * <p>守的是 M3「默认 Java 下拉 + 恢复自动选择」背后的真实能力：
 * <ol>
 *   <li>三层都配置时按固定顺序取；</li>
 *   <li>某一层为空时逐级回退，最终落到自动选择；</li>
 *   <li>空串/纯空白一律视为「没设置」，所以清空后自然恢复自动选择；</li>
 *   <li>来源标签正确——启动日志要能说清「这次用了哪一层」。</li>
 * </ol>
 */
class JavaPathResolverTest {

    private static final String INSTANCE_JAVA = "C:\\instances\\jdk-17\\bin\\java.exe";
    private static final String GLOBAL_JAVA = "C:\\Program Files\\Java\\jdk-21\\bin\\java.exe";
    private static final String REQUEST_JAVA = "C:\\Temp\\jdk-8\\bin\\java.exe";

    @Test
    void requestWinsOverInstanceAndDefault() {
        JavaPathResolver.Resolution resolution =
                JavaPathResolver.resolve(REQUEST_JAVA, INSTANCE_JAVA, GLOBAL_JAVA);
        assertEquals(REQUEST_JAVA, resolution.javaPath());
        assertEquals(JavaPathResolver.Source.REQUEST, resolution.source());
        assertFalse(resolution.automatic());
    }

    @Test
    void instanceWinsOverGlobalDefault() {
        JavaPathResolver.Resolution resolution =
                JavaPathResolver.resolve("", INSTANCE_JAVA, GLOBAL_JAVA);
        assertEquals(INSTANCE_JAVA, resolution.javaPath(), "实例 pin 必须优先于全局默认");
        assertEquals(JavaPathResolver.Source.INSTANCE, resolution.source());
        assertFalse(resolution.automatic());
    }

    @Test
    void globalDefaultUsedWhenInstanceHasNoJava() {
        JavaPathResolver.Resolution resolution =
                JavaPathResolver.resolve("", "", GLOBAL_JAVA);
        assertEquals(GLOBAL_JAVA, resolution.javaPath());
        assertEquals(JavaPathResolver.Source.DEFAULT, resolution.source());
        assertFalse(resolution.automatic());
    }

    @Test
    void everythingEmptyFallsBackToAutomaticSelection() {
        // 第 3 种组合：实例与全局默认都没设置 → 交给 JavaSuitability 评分自动挑选
        JavaPathResolver.Resolution resolution = JavaPathResolver.resolve(null, null, null);
        assertEquals("", resolution.javaPath());
        assertEquals(JavaPathResolver.Source.AUTO, resolution.source());
        assertTrue(resolution.automatic(), "三层都没有时必须报告 automatic，让调用方去扫描评分");
    }

    @Test
    void blankStringsCountAsUnset() {
        JavaPathResolver.Resolution resolution =
                JavaPathResolver.resolve("   ", "\t", "  ");
        assertEquals(JavaPathResolver.Source.AUTO, resolution.source());
    }

    @Test
    void whitespaceAroundConfiguredPathIsTrimmed() {
        JavaPathResolver.Resolution resolution =
                JavaPathResolver.resolve("", "  " + INSTANCE_JAVA + "  ", "");
        assertEquals(INSTANCE_JAVA, resolution.javaPath());
    }

    @Test
    void clearingTheOnlyConfiguredLayerRestoresAutomaticSelection() {
        // 场景：用户先在设置里挑了一个默认 Java，随后点「自动选择」清空 → 必须真的回到自动
        JavaPathResolver.Resolution pinned =
                JavaPathResolver.resolve("", "", GLOBAL_JAVA);
        assertEquals(JavaPathResolver.Source.DEFAULT, pinned.source());

        JavaPathResolver.Resolution cleared =
                JavaPathResolver.resolve("", "", "");
        assertEquals(JavaPathResolver.Source.AUTO, cleared.source());
        assertTrue(cleared.automatic());
    }
}
