/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/FXUtils.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

/**
 * JavaFX 通用小工具，对标 HMCL 的 {@code FXUtils} 中最常用的那几个。
 */
public final class FXUtils {

    private FXUtils() {
    }

    /** 固定控件宽度（同时锁 min/pref/max，避免父容器拉伸）。 */
    public static <T extends Region> T setLimitWidth(T region, double width) {
        region.setMinWidth(width);
        region.setPrefWidth(width);
        region.setMaxWidth(width);
        return region;
    }

    /** 固定控件高度。 */
    public static <T extends Region> T setLimitHeight(T region, double height) {
        region.setMinHeight(height);
        region.setPrefHeight(height);
        region.setMaxHeight(height);
        return region;
    }

    /** 用左键单击事件驱动动作，并避免事件继续冒泡。 */
    public static void onClicked(Node node, Runnable action) {
        node.addEventHandler(MouseEvent.MOUSE_CLICKED, event -> {
            if (event.getButton() == MouseButton.PRIMARY) {
                action.run();
                event.consume();
            }
        });
    }

    /**
     * 构造 40×40 的标题栏图标按钮（HMCL {@code .jfx-decorator-button} 等价物）。
     */
    public static StackPane newTitleBarButton(Svg icon, Runnable action) {
        Node graphic = icon.createIcon(18);
        StackPane button = new StackPane(graphic);
        button.getStyleClass().add("jfx-decorator-button");
        button.setAlignment(Pos.CENTER);
        button.setMinSize(40, 40);
        button.setPrefSize(40, 40);
        button.setMaxSize(40, 40);
        button.setFocusTraversable(false);
        onClicked(button, action);
        return button;
    }
}
