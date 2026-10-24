/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/construct/ClassTitle.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.construct;

import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.scene.text.Text;

/**
 * 侧边栏分组标题（大写类别 + 1px 分隔线），对标 HMCL 的 {@code construct/ClassTitle}。
 */
public class ClassTitle extends StackPane {

    public ClassTitle(String text) {
        this(new Text(text));
    }

    public ClassTitle(String text, Node rightNode) {
        this(new Text(text));
        VBox vbox = (VBox) getChildren().get(0);
        if (rightNode != null) {
            StackPane row = new StackPane(vbox, rightNode);
            StackPane.setAlignment(rightNode, javafx.geometry.Pos.CENTER_RIGHT);
            getChildren().setAll(row);
        }
    }

    private ClassTitle(Node content) {
        VBox vbox = new VBox();
        vbox.getChildren().add(content);
        Rectangle rectangle = new Rectangle();
        rectangle.widthProperty().bind(vbox.widthProperty());
        rectangle.setHeight(1.0d);
        vbox.getChildren().add(rectangle);
        getChildren().setAll(vbox);
        getStyleClass().add("class-title");
    }
}
