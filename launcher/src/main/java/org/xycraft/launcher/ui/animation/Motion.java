/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/animation/Motion.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.animation;

import javafx.animation.Interpolator;
import javafx.util.Duration;

/**
 * 动画时长常量，与 HMCL 的 {@code animation/Motion} 逐项对齐（16 档，50ms ~ 1000ms），
 * 并保留 HMCL 的 {@code EASE} 缓动曲线（Cubic 0.25/0.1/0.25/1，即 Material 标准缓动）。
 *
 * <p>命名规则：{@code SHORT/MEDIUM/LONG/EXTRA_LONG} 是时长档位，序号越大越长。
 * 统一使用这些常量而非魔法数字，便于以后一次性调快/调慢全部动效。
 */
public final class Motion {

    public static final Duration SHORT1 = Duration.millis(50);
    public static final Duration SHORT2 = Duration.millis(100);
    public static final Duration SHORT3 = Duration.millis(150);
    public static final Duration SHORT4 = Duration.millis(200);
    public static final Duration MEDIUM1 = Duration.millis(250);
    public static final Duration MEDIUM2 = Duration.millis(300);
    public static final Duration MEDIUM3 = Duration.millis(350);
    public static final Duration MEDIUM4 = Duration.millis(400);
    public static final Duration LONG1 = Duration.millis(450);
    public static final Duration LONG2 = Duration.millis(500);
    public static final Duration LONG3 = Duration.millis(550);
    public static final Duration LONG4 = Duration.millis(600);
    public static final Duration EXTRA_LONG1 = Duration.millis(700);
    public static final Duration EXTRA_LONG2 = Duration.millis(800);
    public static final Duration EXTRA_LONG3 = Duration.millis(900);
    public static final Duration EXTRA_LONG4 = Duration.millis(1000);

    /** Material 标准缓动曲线（与 HMCL 的 {@code FXUtils.SINE} / {@code Motion.EASE} 同源）。 */
    public static final Interpolator EASE = Interpolator.SPLINE(0.25d, 0.1d, 0.25d, 1.0d);

    private Motion() {
    }
}
