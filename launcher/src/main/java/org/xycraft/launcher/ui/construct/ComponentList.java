/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/construct/ComponentList.java、ui/construct/OptionsList.java、ui/construct/OptionsListSkin.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.construct;

import javafx.collections.ListChangeListener;
import javafx.css.PseudoClass;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

/**
 * 设置分组卡片，对标 HMCL 的 {@code construct/ComponentList} 与 {@code OptionsList}。
 *
 * <p>沿用 HMCL 的 CSS 类名：容器 {@code .options-list}、每行 {@code .options-list-item}，
 * 并用伪类 {@code :first} / {@code :last} 标记首尾行，由 CSS 只给首尾行加圆角——
 * 整组因此看起来是一张连续卡片，而不是若干独立方块。
 */
public class ComponentList extends VBox {

    private static final PseudoClass FIRST = PseudoClass.getPseudoClass("first");
    private static final PseudoClass LAST = PseudoClass.getPseudoClass("last");

    private final VBox content = new VBox();

    public ComponentList(String title) {
        getStyleClass().add("options-list");
        setSpacing(4.0d);

        Label header = new Label(title);
        header.getStyleClass().add("options-list-title");

        content.getStyleClass().add("options-list-content");
        content.getChildren().addListener((ListChangeListener<Node>) change -> refreshEdgePseudoClasses());

        getChildren().setAll(header, content);
    }

    public ComponentList add(Node node) {
        node.getStyleClass().add("options-list-item");
        content.getChildren().add(node);
        return this;
    }

    public ComponentList addAll(Node... nodes) {
        for (Node node : nodes) {
            add(node);
        }
        return this;
    }

    public VBox content() {
        return content;
    }

    /** 为首尾行打上伪类，供 CSS 做圆角与边框处理（与 HMCL 的 ComponentListSkin 行为一致）。 */
    private void refreshEdgePseudoClasses() {
        int size = content.getChildren().size();
        for (int index = 0; index < size; index++) {
            Node node = content.getChildren().get(index);
            node.pseudoClassStateChanged(FIRST, index == 0);
            node.pseudoClassStateChanged(LAST, index == size - 1);
        }
    }
}
