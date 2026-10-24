package org.xycraft.launcher.ui.animation;

import javafx.util.Duration;

/**
 * 动画时长常量，对标 HMCL 的 {@code animation/Motion}。
 */
public final class Motion {

    /** 极短（图案切换、图标变形）。 */
    public static final Duration SHORT2 = Duration.millis(100);
    /** 短（按钮反馈、悬停）。 */
    public static final Duration SHORT4 = Duration.millis(200);
    /** 中等（页面切换）。 */
    public static final Duration MEDIUM1 = Duration.millis(300);
    /** 长（窗口展开/收起）。 */
    public static final Duration LONG2 = Duration.millis(500);

    private Motion() {
    }
}
