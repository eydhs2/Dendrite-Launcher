/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/animation/ContainerAnimations.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.animation;

import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.TranslateTransition;
import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

/**
 * 页面容器过渡动画集合，对标 HMCL 的 {@code animation/ContainerAnimations}。
 */
public final class ContainerAnimations {

    /** 过渡动画生产者：把 {@code in} 节点以动画方式挂载到容器，并移除 {@code out}。 */
    @FunctionalInterface
    public interface AnimationProducer {
        void animate(StackPane container, Node in, Node out, Duration duration);
    }

    /** 纯淡入淡出。 */
    public static final AnimationProducer FADE = (container, in, out, duration) -> {
        in.setOpacity(0.0d);
        in.setTranslateX(0.0d);
        in.setTranslateY(0.0d);
        container.getChildren().add(in);

        FadeTransition fadeIn = new FadeTransition(duration, in);
        fadeIn.setFromValue(0.0d);
        fadeIn.setToValue(1.0d);
        fadeIn.setInterpolator(Interpolator.EASE_BOTH);

        if (out != null) {
            FadeTransition fadeOut = new FadeTransition(duration, out);
            fadeOut.setFromValue(1.0d);
            fadeOut.setToValue(0.0d);
            fadeOut.setOnFinished(event -> container.getChildren().remove(out));
            new ParallelTransition(fadeIn, fadeOut).play();
        } else {
            fadeIn.play();
        }
    };

    /** 新页面上滑入场（HMCL 前进方向的手感）。 */
    public static final AnimationProducer SLIDE_UP = (container, in, out, duration) -> {
        in.setOpacity(0.0d);
        in.setTranslateY(24.0d);
        container.getChildren().add(in);

        FadeTransition fadeIn = new FadeTransition(duration, in);
        fadeIn.setFromValue(0.0d);
        fadeIn.setToValue(1.0d);
        TranslateTransition slideIn = new TranslateTransition(duration, in);
        slideIn.setFromY(24.0d);
        slideIn.setToY(0.0d);
        slideIn.setInterpolator(Interpolator.SPLINE(0.25d, 0.1d, 0.25d, 1.0d));

        if (out != null) {
            FadeTransition fadeOut = new FadeTransition(duration, out);
            fadeOut.setFromValue(1.0d);
            fadeOut.setToValue(0.0d);
            fadeOut.setOnFinished(event -> container.getChildren().remove(out));
            new ParallelTransition(fadeIn, slideIn, fadeOut).play();
        } else {
            new ParallelTransition(fadeIn, slideIn).play();
        }
    };

    /** 新页面自右侧滑入（前进）。 */
    public static final AnimationProducer SLIDE_LEFT = (container, in, out, duration) -> {
        in.setOpacity(0.0d);
        in.setTranslateX(40.0d);
        container.getChildren().add(in);

        FadeTransition fadeIn = new FadeTransition(duration, in);
        fadeIn.setFromValue(0.0d);
        fadeIn.setToValue(1.0d);
        TranslateTransition slideIn = new TranslateTransition(duration, in);
        slideIn.setFromX(40.0d);
        slideIn.setToX(0.0d);
        slideIn.setInterpolator(Interpolator.SPLINE(0.25d, 0.1d, 0.25d, 1.0d));

        if (out != null) {
            TranslateTransition slideOut = new TranslateTransition(duration, out);
            slideOut.setFromX(0.0d);
            slideOut.setToX(-40.0d);
            FadeTransition fadeOut = new FadeTransition(duration, out);
            fadeOut.setFromValue(1.0d);
            fadeOut.setToValue(0.0d);
            slideOut.setOnFinished(event -> {
                container.getChildren().remove(out);
                out.setTranslateX(0.0d);
            });
            new ParallelTransition(fadeIn, slideIn, slideOut, fadeOut).play();
        } else {
            new ParallelTransition(fadeIn, slideIn).play();
        }
    };

    /** 无动画（首屏渲染）。 */
    public static final AnimationProducer NONE = (container, in, out, duration) -> {
        in.setOpacity(1.0d);
        in.setTranslateX(0.0d);
        in.setTranslateY(0.0d);
        container.getChildren().setAll(in);
        if (out != null && out != in) {
            container.getChildren().remove(out);
        }
    };

    private ContainerAnimations() {
    }
}
