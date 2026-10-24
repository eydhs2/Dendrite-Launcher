/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/construct/AdvancedListBox.java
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
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.Pane;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import org.xycraft.launcher.ui.Svg;

/**
 * 侧边栏列表容器，对标 HMCL 的 {@code construct/AdvancedListBox}：
 * 无边框滚动区域 + 分组标题 + 条目，悬停时才显示滚动条。
 */
public class AdvancedListBox extends ScrollPane {

    private final VBox container = new VBox();

    public AdvancedListBox() {
        setContent(container);
        setFitToHeight(true);
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
        setVbarPolicy(ScrollBarPolicy.NEVER);
        setPannable(false);

        container.getStyleClass().add("advanced-list-box-content");

        addEventFilter(javafx.scene.input.MouseEvent.MOUSE_ENTERED, event -> {
            if (container.getHeight() > getHeight()) {
                setVbarPolicy(ScrollBarPolicy.AS_NEEDED);
            }
        });
        addEventFilter(javafx.scene.input.MouseEvent.MOUSE_EXITED,
                event -> setVbarPolicy(ScrollBarPolicy.NEVER));
    }

    public AdvancedListBox add(Node child) {
        if (child instanceof Pane || child instanceof AdvancedListItem) {
            container.getChildren().add(child);
        } else {
            StackPane pane = new StackPane(child);
            pane.getStyleClass().add("advanced-list-box-item");
            container.getChildren().add(pane);
        }
        return this;
    }

    public AdvancedListBox startCategory(String category) {
        return add(new ClassTitle(category));
    }

    /**
     * 追加一个导航条目。
     *
     * @param title    条目标题
     * @param leftIcon 左侧图标，可为 {@code null}
     * @param onAction 点击动作
     */
    public AdvancedListItem addNavigationDrawerItem(String title, Svg leftIcon, Runnable onAction) {
        AdvancedListItem item = new AdvancedListItem();
        item.getStyleClass().add("navigation-drawer-item");
        item.setTitle(title);
        if (leftIcon != null) {
            item.setLeftIcon(leftIcon);
        }
        if (onAction != null) {
            item.setOnAction(event -> onAction.run());
        }
        add(item);
        return item;
    }

    public void setSpacing(double spacing) {
        container.setSpacing(spacing);
    }

    public void clear() {
        container.getChildren().clear();
    }
}
