package org.dendrite.core.java;

import java.util.List;
import java.util.Locale;

/**
 * Java 与目标版本的适配度评分。
 *
 * <p>纯函数，无 IO —— 便于单测，也便于 UI 在用户手动选 Java 时实时给出建议。
 */
public final class JavaSuitability {

    private JavaSuitability() {
    }

    /**
     * 目标 Minecraft 版本所需的 Java 主版本。
     *
     * <p>依据官方运行时要求：
     * <ul>
     *   <li>≤ 1.16.5 → Java 8</li>
     *   <li>1.17 → Java 16</li>
     *   <li>1.18 ~ 1.20.4 → Java 17</li>
     *   <li>≥ 1.20.5（含 1.21+、以及新的年份式版本号如 26.3）→ Java 21</li>
     * </ul>
     * 未知版本按 21 处理（宁可偏新，避免误导用户）。
     */
    public static int requiredMajor(String minecraftVersion) {
        if (minecraftVersion == null || minecraftVersion.isBlank()) {
            return 21;
        }
        String version = minecraftVersion.trim();
        // 考古版本（rd-* / c0.x / inf-* / a1.x / b1.x）：官方 JSON 声明 Java 8，
        // 且旧式 LWJGL 2 与 launchwrapper 只在 Java 8 上可靠运行。
        java.util.Optional<org.dendrite.core.legacy.LegacyEra> legacy =
                org.dendrite.core.legacy.LegacyEra.classify(version);
        if (legacy.isPresent()) {
            return legacy.get().javaMajor();
        }
        // 快照/特殊标记，交给默认值
        if (!version.matches("\\d+(\\.\\d+)*")) {
            return 21;
        }
        if (!version.startsWith("1.")) {
            // 新的年份.序号 版本号体系
            return 21;
        }

        String[] parts = version.split("\\.");
        int minor = parseIntSafe(parts.length > 1 ? parts[1] : null, -1);
        int patch = parseIntSafe(parts.length > 2 ? parts[2] : null, 0);
        if (minor < 0) {
            return 21;
        }
        if (minor <= 16) {
            return 8;
        }
        if (minor == 17) {
            return 16;
        }
        if (minor <= 19) {
            return 17;
        }
        if (minor == 20) {
            return patch >= 5 ? 21 : 17;
        }
        return 21;
    }

    private static int parseIntSafe(String value, int fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.replaceAll("\\D.*$", ""));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /**
     * 计算适配评分（0~100）。分越高越适合运行目标版本。
     *
     * @param runtime      被评估的运行时
     * @param requiredMajor 目标版本所需的 Java 主版本
     */
    public static int score(JavaRuntimeInfo runtime, int requiredMajor) {
        if (runtime == null) {
            return 0;
        }
        int score = 50;
        int major = runtime.majorVersion();

        if (major < requiredMajor) {
            // 版本太低：直接不可用，差距越大越糟
            int gap = requiredMajor - major;
            score -= Math.min(45, 25 + gap * 3);
        } else {
            int diff = major - requiredMajor;
            if (diff == 0) {
                // 正好等于目标主版本永远是最优解
                score += 45;
            } else if (diff <= 2) {
                score += 32;
            } else if (diff <= 4) {
                score += 18;
            } else {
                // 明显过新时降低推荐度，优先选择贴近目标的 LTS。
                // 评分不能代替实际兼容性证据；Forge 1.20.1 的模块重复导出不是 Java 21 所致。
                score -= 10;
            }
        }

        if (!runtime.is64Bit()) {
            // 32 位 JVM 装不下大整合包，这是经典的"内存给到 4G 却起不来"
            score -= 30;
        } else {
            score += 5;
        }

        List<String> features = runtime.features();
        if (features.contains("openj9")) {
            score -= 15; // 部分 Mixin/Forge 组合与 OpenJ9 不兼容
        }
        if (features.contains("ea")) {
            score -= 10;
        }

        return Math.clamp(score, 0, 100);
    }

    /** 给 UI 的一行中文说明。 */
    public static String explain(int score, int major, int requiredMajor) {
        if (major < requiredMajor) {
            return String.format(Locale.ROOT,
                    "Java %d 过低，该版本需要 Java %d 或更高", major, requiredMajor);
        }
        if (score >= 90) {
            return String.format(Locale.ROOT, "Java %d 完全匹配该版本要求", major);
        }
        if (score >= 70) {
            return String.format(Locale.ROOT, "Java %d 可用，推荐 Java %d", major, requiredMajor);
        }
        return String.format(Locale.ROOT,
                "Java %d 与该版本匹配度一般（推荐 Java %d）", major, requiredMajor);
    }
}
