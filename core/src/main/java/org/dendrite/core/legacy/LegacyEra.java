package org.dendrite.core.legacy;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 考古分级：把 2009～2011 的远古版本按开发阶段归类。
 *
 * <p>为什么要有"分级"而不是散在代码里判断版本号：远古版本的行为差异是**成阶段**的，
 * 例如整个 Pre-Classic 都是 RubyDung 主类、整个 Classic/Infdev 都要
 * {@code AlphaVanillaTweaker}、整个 Alpha/Beta 都用旧式 {@code minecraftArguments}。
 * 把这些差异挂在分级上，兼容层就只需要按分级套规则，而不是给每个版本写一遍。
 *
 * <p>事实来源（可复核）：官方版本清单 {@code version_manifest_v2.json} 里的
 * {@code old_alpha} / {@code old_beta} 条目，以及每个版本自己的 {@code <id>.json}
 * （其中 {@code javaVersion.majorVersion}、{@code assetIndex}、{@code libraries}、
 * {@code minecraftArguments} 都是官方数据）。
 */
public enum LegacyEra {

    PRE_CLASSIC("pre_classic", "先经典版", "2009-05", 8,
            "RubyDung 时期的最早构建：只有方块与草，没有生存要素，主类是 com.mojang.rubydung.RubyDung。"),

    CLASSIC("classic", "经典版", "2009-05 ~ 2009-12", 8,
            "创造模式的前身：无限方块与飞行，靠 AlphaVanillaTweaker 注入启动。"),

    INDEV("indev", "Indev（试验版）", "2009 年底 ~ 2010 年初", 8,
            "第一批带生存要素的构建：生命、工具与洞穴光照；Mojang 从未在版本清单里公开它们。"),

    INFDEV("infdev", "Infdev（无限世界）", "2010-02 ~ 2010-06", 8,
            "无限世界试验版：地形生成器重写，为 Alpha 的无限地图打底。"),

    ALPHA("alpha", "Alpha", "2010-06 ~ 2010-12", 8,
            "生存模式成型：下界、生物群系与多人生存都在这一段。"),

    BETA("beta", "Beta", "2010-12 ~ 2011-11", 8,
            "正式版前夜：村庄、要塞、末影人与创造模式都在这一段定型。");

    private final String key;
    private final String label;
    private final String period;
    private final int javaMajor;
    private final String summary;

    LegacyEra(String key, String label, String period, int javaMajor, String summary) {
        this.key = key;
        this.label = label;
        this.period = period;
        this.javaMajor = javaMajor;
        this.summary = summary;
    }

    /** 协议与界面使用的稳定标识（小写下划线）。 */
    public String key() {
        return key;
    }

    /** 中文名。 */
    public String label() {
        return label;
    }

    /** 时间区间（只到年月，避免与具体构建的发布时间混淆）。 */
    public String period() {
        return period;
    }

    /**
     * 该阶段官方 JSON 声明的 Java 主版本。
     *
     * <p>远古版本全部声明 {@code javaVersion.majorVersion = 8}：LWJGL 2.9 与
     * launchwrapper 1.5/1.6 的组合在 Java 9+ 上没有可靠验证，因此兼容层要求**恰好 8**，
     * 而不是像现代版本那样"越高越好"。
     */
    public int javaMajor() {
        return javaMajor;
    }

    /** 一句话介绍（界面在版本详情里展示）。 */
    public String summary() {
        return summary;
    }

    /** 按协议标识反查；未知返回 null。 */
    public static LegacyEra fromKey(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        String normalized = key.trim().toLowerCase(Locale.ROOT);
        for (LegacyEra era : values()) {
            if (era.key.equals(normalized)) {
                return era;
            }
        }
        return null;
    }

    /**
     * 按官方版本清单的 id 判断考古分级。
     *
     * <p>规则来自 id 前缀本身（官方清单只按这个方式分组，没有额外的阶段字段）：
     * <ul>
     *   <li>{@code rd-*} → Pre-Classic（RubyDung 构建，如 {@code rd-132211}）</li>
     *   <li>{@code c*} → Classic（如 {@code c0.0.13a}、{@code c0.30_01c}）</li>
     *   <li>{@code in-*} → Indev（官方清单实际未收录，保留识别以便识别社区整合包）</li>
     *   <li>{@code inf-*} → Infdev</li>
     *   <li>{@code a*} → Alpha</li>
     *   <li>{@code b*} → Beta</li>
     * </ul>
     * 注意 {@code c} 与 {@code in/inf} 的判断顺序：先 {@code inf-} 再 {@code in-}，
     * 否则 {@code inf-20100618} 会被误判成 Indev。
     */
    public static Optional<LegacyEra> classify(String versionId) {
        if (versionId == null || versionId.isBlank()) {
            return Optional.empty();
        }
        String id = versionId.trim();
        String lower = id.toLowerCase(Locale.ROOT);
        if (lower.startsWith("rd-")) {
            return Optional.of(PRE_CLASSIC);
        }
        if (lower.startsWith("inf-")) {
            return Optional.of(INFDEV);
        }
        if (lower.startsWith("in-")) {
            return Optional.of(INDEV);
        }
        if (lower.startsWith("c") && lower.length() > 1 && Character.isDigit(lower.charAt(1))) {
            return Optional.of(CLASSIC);
        }
        if (lower.startsWith("a") && lower.length() > 1 && Character.isDigit(lower.charAt(1))) {
            return Optional.of(ALPHA);
        }
        if (lower.startsWith("b") && lower.length() > 1 && Character.isDigit(lower.charAt(1))) {
            return Optional.of(BETA);
        }
        return Optional.empty();
    }

    /** 全部考古分级（按时间顺序）。 */
    public static List<LegacyEra> chronological() {
        return List.of(PRE_CLASSIC, CLASSIC, INDEV, INFDEV, ALPHA, BETA);
    }
}
