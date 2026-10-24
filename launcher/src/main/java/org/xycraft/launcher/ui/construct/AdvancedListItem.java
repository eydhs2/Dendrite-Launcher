/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/construct/AdvancedListItem.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.construct;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.event.ActionEvent;
import javafx.event.EventHandler;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Control;
import javafx.scene.control.Skin;
import javafx.scene.layout.BorderPane;

/**
 * 侧边栏条目，对标 HMCL 的 {@code construct/AdvancedListItem}。
 *
 * <p>作为 {@link Control} 暴露 title/subtitle/leftGraphic/rightGraphic/active 六个皮肤无关属性，
 * 具体布局由 {@link AdvancedListItemSkin} 负责，样式完全由 CSS 控制。
 */
public class AdvancedListItem extends Control {

    /** 左侧图形（图标容器）默认尺寸。 */
    public static final double LEFT_GRAPHIC_SIZE = 32.0d;
    /** 左侧图标边长。 */
    public static final double LEFT_ICON_SIZE = 20.0d;
    /** 左侧图标外边距。 */
    public static final Insets LEFT_ICON_MARGIN = new Insets(0, 6, 0, 6);

    private final ObjectProperty<Node> leftGraphic = new SimpleObjectProperty<>(this, "leftGraphic");
    private final ObjectProperty<Node> rightGraphic = new SimpleObjectProperty<>(this, "rightGraphic");
    private final StringProperty title = new SimpleStringProperty(this, "title", "");
    private final StringProperty subtitle = new SimpleStringProperty(this, "subtitle", "");
    private final BooleanProperty active = new SimpleBooleanProperty(this, "active");
    private final ObjectProperty<EventHandler<ActionEvent>> onAction =
            new SimpleObjectProperty<>(this, "onAction") {
                @Override
                protected void invalidated() {
                    setEventHandler(ActionEvent.ACTION, get());
                }
            };

    public AdvancedListItem() {
        getStyleClass().add("advanced-list-item");
        setFocusTraversable(false);
    }

    /** 设置左侧图形并应用 HMCL 的默认对齐与边距。 */
    public void setLeftGraphic(Node graphic) {
        if (graphic != null) {
            BorderPane.setAlignment(graphic, Pos.CENTER);
            BorderPane.setMargin(graphic, LEFT_ICON_MARGIN);
            graphic.setMouseTransparent(true);
        }
        leftGraphic.set(graphic);
    }

    public ObjectProperty<Node> leftGraphicProperty() {
        return leftGraphic;
    }

    public void setLeftIcon(org.xycraft.launcher.ui.Svg svg) {
        setLeftGraphic(svg.createIcon(LEFT_ICON_SIZE));
    }

    public ObjectProperty<Node> rightGraphicProperty() {
        return rightGraphic;
    }

    public void setRightGraphic(Node graphic) {
        if (graphic != null) {
            BorderPane.setAlignment(graphic, Pos.CENTER);
        }
        rightGraphic.set(graphic);
    }

    public StringProperty titleProperty() {
        return title;
    }

    public String getTitle() {
        return title.get();
    }

    public void setTitle(String value) {
        title.set(value == null ? "" : value);
    }

    public StringProperty subtitleProperty() {
        return subtitle;
    }

    public String getSubtitle() {
        return subtitle.get();
    }

    public void setSubtitle(String value) {
        subtitle.set(value == null ? "" : value);
    }

    public BooleanProperty activeProperty() {
        return active;
    }

    public boolean isActive() {
        return active.get();
    }

    public void setActive(boolean value) {
        active.set(value);
    }

    public ObjectProperty<EventHandler<ActionEvent>> onActionProperty() {
        return onAction;
    }

    public void setOnAction(EventHandler<ActionEvent> handler) {
        onAction.set(handler);
    }

    public EventHandler<ActionEvent> getOnAction() {
        return onAction.get();
    }

    @Override
    protected Skin<?> createDefaultSkin() {
        return new AdvancedListItemSkin(this);
    }
}
