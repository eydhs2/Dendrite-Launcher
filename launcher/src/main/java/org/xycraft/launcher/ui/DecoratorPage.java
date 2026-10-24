/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/decorator/DecoratorPage.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui;

import javafx.scene.Node;
import javafx.scene.layout.Region;

/**
 * 可被窗口装饰器承载的页面，对标 HMCL 的 {@code decorator/DecoratorPage}。
 *
 * <p>页面自身即根节点（{@link Region}），并负责向标题栏暴露标题信息。
 */
public interface DecoratorPage {

    /**
     * 页面根节点。
     */
    Region root();

    /**
     * 标题栏左侧的内容节点（图标 + 标题），为空时由 {@link #title()} 兜底。
     */
    default Node titleNode() {
        return null;
    }

    /** 标题栏文本，{@link #titleNode()} 不为空时可忽略。 */
    default String title() {
        return null;
    }

    /** 切入页面时是否需要播放过渡动画。 */
    default boolean animated() {
        return true;
    }

    /** 是否使用「自右滑入」过渡（默认上滑）。 */
    default boolean preferSlideLeft() {
        return true;
    }

    /** 标题栏是否显示刷新按钮。 */
    default boolean refreshable() {
        return false;
    }

    /** 点击刷新或重新切入页面时调用。 */
    default void refresh() {
    }
}
