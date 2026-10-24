package org.xycraft.launcher.core;

import org.slf4j.Logger;

import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.util.Locale;

/**
 * 渲染与缩放参数，对标 HMCL 的 {@code Controllers.initialize} 字体抗锯齿决策与
 * {@code Launcher.main} 中的 UI 缩放处理。
 *
 * <p>必须在 JavaFX 工具包启动之前调用：这些是 JavaFX/Prism 读取一次的系统属性。
 *
 * <h2>可配置项</h2>
 * <pre>
 *   -Dprism.lcdtext=true|false        强制子像素/灰阶抗锯齿
 *   -Dxycraft.uiScale=1.5             界面整体缩放（也支持 "150%" 与 "144dpi" 写法；
 *   XYCRAFT_UI_SCALE=1.5              环境变量优先级低于系统属性）
 * </pre>
 *
 * <h2>默认策略（与 HMCL 一致）</h2>
 * <p>Windows 且显示缩放 &gt; 100% 时关闭子像素抗锯齿：Windows 的 ClearType 子像素几何
 * 只在 1:1 缩放下成立，缩放后开启反而会让笔画出现彩色镶边与粗细不匀。
 */
public final class RenderHints {

    /** UI 缩放覆盖的系统属性名。 */
    public static final String UI_SCALE_PROPERTY = "xycraft.uiScale";
    /** UI 缩放覆盖的环境变量名。 */
    public static final String UI_SCALE_ENV = "XYCRAFT_UI_SCALE";

    private static final double MIN_UI_SCALE = 0.5d;
    private static final double MAX_UI_SCALE = 4.0d;

    private RenderHints() {
    }

    /**
     * 计算并写入渲染相关系统属性。
     *
     * @param logger 用于记录实际决策的日志器
     */
    public static void apply(Logger logger) {
        applyTextAntialiasing(logger);
        applyUiScale(logger);
    }

    private static void applyTextAntialiasing(Logger logger) {
        if (System.getProperty("prism.lcdtext") != null) {
            logger.info("文本抗锯齿: 沿用外部指定 prism.lcdtext={}", System.getProperty("prism.lcdtext"));
            return;
        }
        boolean hidpiOnWindows = isWindows() && displayScale() > 1.0d;
        boolean lcdText = !hidpiOnWindows;
        System.setProperty("prism.lcdtext", Boolean.toString(lcdText));
        logger.info("文本抗锯齿: prism.lcdtext={}（Windows 高 DPI: {}，显示缩放: {}）",
                lcdText, hidpiOnWindows, displayScale());
    }

    private static void applyUiScale(Logger logger) {
        String raw = firstNonBlank(System.getProperty(UI_SCALE_PROPERTY), System.getenv(UI_SCALE_ENV));
        if (raw == null) {
            logger.info("界面缩放: 使用系统默认（显示缩放 {}）", displayScale());
            return;
        }
        Double scale = parseScale(raw);
        if (scale == null) {
            logger.warn("界面缩放: 无法解析 \"{}\"，回退到系统默认", raw);
            return;
        }
        double clamped = Math.max(MIN_UI_SCALE, Math.min(MAX_UI_SCALE, scale));
        String property = isWindows() ? "glass.win.uiScale" : "glass.gtk.uiScale";
        System.setProperty(property, Double.toString(clamped));
        logger.info("界面缩放: {} = {}（原始输入 \"{}\"）", property, clamped, raw);
    }

    /**
     * 解析缩放值，支持 {@code 1.5}、{@code 150%}、{@code 144dpi} 三种写法。
     *
     * @return 缩放倍数；无法解析时返回 {@code null}
     */
    static Double parseScale(String raw) {
        String value = raw.trim().toLowerCase(Locale.ROOT);
        try {
            if (value.endsWith("%")) {
                double percent = Double.parseDouble(value.substring(0, value.length() - 1).trim());
                return percent <= 0 ? null : percent / 100.0d;
            }
            if (value.endsWith("dpi")) {
                double dpi = Double.parseDouble(value.substring(0, value.length() - 3).trim());
                return dpi <= 0 ? null : dpi / 96.0d;
            }
            double factor = Double.parseDouble(value);
            return factor <= 0 ? null : factor;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 当前显示器缩放倍数（96 DPI = 1.0），探测失败时返回 1.0。 */
    public static double displayScale() {
        try {
            if (GraphicsEnvironment.isHeadless()) {
                return 1.0d;
            }
            GraphicsConfiguration configuration = GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .getDefaultScreenDevice().getDefaultConfiguration();
            double scale = configuration.getDefaultTransform().getScaleX();
            return scale <= 0 ? 1.0d : scale;
        } catch (RuntimeException e) {
            return 1.0d;
        }
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate.trim();
            }
        }
        return null;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}
