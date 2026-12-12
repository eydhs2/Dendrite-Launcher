package org.dendrite.core.launch;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import org.junit.jupiter.api.Test;

/**
 * 原生库架构过滤测试。
 *
 * <p>2026 版版本 JSON 把 {@code natives-windows} 与 {@code natives-windows-arm64}
 * 都标成 {@code allow/windows}（不带 arch 规则），若启动器只按 rules 过滤，x64 机器会去
 * 下载 arm64 原生库 → 镜像/官方没有该 artifact → 「所有候选源均下载失败」。
 * 本测试钉死「按 classifier 后缀再过滤一次」的行为。
 */
class OsRulesArchTest {

    private static final boolean ARM64 = System.getProperty("os.arch", "")
            .toLowerCase(Locale.ROOT).contains("a64");

    @Test
    void arm64ClassifiersAreRejectedOnX64() {
        if (ARM64) {
            return; // 本机是 arm64，另一组断言才有意义
        }
        assertFalse(OsRules.archCompatible("org.lwjgl:lwjgl-vma:3.4.3-mojang:natives-windows-arm64"),
                "x64 机器不应下载 windows-arm64 原生库");
        assertFalse(OsRules.archCompatible("org.lwjgl:lwjgl-freetype:3.4.3-mojang-2.15.0:natives-macos-arm64"),
                "x64 机器不应下载 macos-arm64 原生库");
    }

    @Test
    void plainClassifiersAreAcceptedOnX64() {
        if (ARM64) {
            return;
        }
        assertTrue(OsRules.archCompatible("org.lwjgl:lwjgl-vma:3.4.3-mojang:natives-windows"),
                "x64 机器应接受无架构后缀的 windows 原生库");
        assertTrue(OsRules.archCompatible("org.lwjgl:lwjgl:3.4.3-mojang"),
                "普通库（无 classifier）始终兼容");
        assertTrue(OsRules.archCompatible(null), "空值不拦截");
    }

    @Test
    void x86ClassifiersOnlyOn32Bit() {
        if (ARM64) {
            return;
        }
        assertFalse(OsRules.archCompatible("org.lwjgl:lwjgl:3.3.1:natives-windows-x86"),
                "x64 机器不接受 32 位专用分类器");
        assertTrue(OsRules.archCompatible("org.lwjgl:lwjgl:3.3.1:natives-windows-x86_64"),
                "x86_64 是 64 位分类器，应接受");
    }
}
