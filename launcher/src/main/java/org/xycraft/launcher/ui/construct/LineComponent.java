/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/construct/LineComponent.java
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
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;

/**
 * 设置行：左侧「标题 + 说明」，右侧任意控件，对标 HMCL 的 {@code construct/LineComponent}。
 */
public class LineComponent extends StackPane {

    private final Label titleLabel = new Label();
    private final Label subtitleLabel = new Label();
    private final StackPane trailingBox = new StackPane();
    private final HBox container = new HBox();

    public LineComponent() {
        getStyleClass().add("line-component");

        titleLabel.getStyleClass().add("title-label");
        subtitleLabel.getStyleClass().add("subtitle-label");
        subtitleLabel.setWrapText(true);
        subtitleLabel.visibleProperty().bind(subtitleLabel.textProperty().isNotEmpty());
        subtitleLabel.managedProperty().bind(subtitleLabel.textProperty().isNotEmpty());

        VBox textBox = new VBox(1.0d, titleLabel, subtitleLabel);
        textBox.setAlignment(Pos.CENTER_LEFT);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        container.getStyleClass().add("line-component-container");
        container.setAlignment(Pos.CENTER_LEFT);
        container.setSpacing(12.0d);
        container.getChildren().setAll(textBox, spacer, trailingBox);

        HBox.setHgrow(textBox, Priority.ALWAYS);
        StackPane.setAlignment(trailingBox, Pos.CENTER_RIGHT);

        getChildren().setAll(container);
    }

    public LineComponent(String title) {
        this();
        setTitle(title);
    }

    public LineComponent(String title, String subtitle) {
        this();
        setTitle(title);
        setSubtitle(subtitle);
    }

    public void setTitle(String title) {
        titleLabel.setText(title == null ? "" : title);
    }

    public void setSubtitle(String subtitle) {
        subtitleLabel.setText(subtitle == null ? "" : subtitle);
    }

    public String getTitle() {
        return titleLabel.getText();
    }

    public String getSubtitle() {
        return subtitleLabel.getText();
    }

    /** 设置右侧控件（文本框、开关、按钮等）。 */
    public void setTrailing(Node node) {
        trailingBox.getChildren().setAll(node);
    }

    /** 是否让整行零内边距（用于嵌入子列表）。 */
    public void setNoPadding(boolean value) {
        if (value) {
            if (!getStyleClass().contains("no-padding")) {
                getStyleClass().add("no-padding");
            }
        } else {
            getStyleClass().remove("no-padding");
        }
    }

    public HBox container() {
        return container;
    }
}
