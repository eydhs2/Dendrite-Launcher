/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/construct/HintPane.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.construct;

import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import org.xycraft.launcher.ui.Svg;

/**
 * 提示条（信息 / 警告 / 错误），对标 HMCL 的 {@code construct/HintPane}。
 *
 * <p>配色由 CSS 的 {@code .hint.info/.warning/.error} 控制（图标与文字同色）。
 */
public class HintPane extends HBox {

    public enum Type {
        INFO("info", Svg.INFO),
        WARNING("warning", Svg.WARNING),
        ERROR("error", Svg.WARNING);

        private final String styleClass;
        private final Svg icon;

        Type(String styleClass, Svg icon) {
            this.styleClass = styleClass;
            this.icon = icon;
        }
    }

    public HintPane(Type type, String text) {
        this(type, createLabel(text));
    }

    public HintPane(Type type, Node content) {
        getStyleClass().addAll("hint", type.styleClass);
        setSpacing(8.0d);
        setAlignment(Pos.CENTER_LEFT);

        VBox box = new VBox(content);
        HBox.setHgrow(box, Priority.ALWAYS);
        getChildren().setAll(type.icon.createIcon(16), box);
    }

    private static Label createLabel(String text) {
        Label label = new Label(text);
        label.setWrapText(true);
        label.getStyleClass().add("hint-text");
        return label;
    }
}
