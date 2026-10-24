/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/construct/AdvancedListItemSkin.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.construct;

import javafx.css.PseudoClass;
import javafx.scene.control.SkinBase;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.BorderPane;
import javafx.event.ActionEvent;

/**
 * {@link AdvancedListItem} 的皮肤，对标 HMCL 的 {@code AdvancedListItemSkin}。
 *
 * <p>布局：{@code BorderPane.container}（左图形 / 中间双行文本 / 右图形），
 * 选中态通过伪类 {@code :selected} 交给 CSS 着色。
 */
public class AdvancedListItemSkin extends SkinBase<AdvancedListItem> {

    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");

    public AdvancedListItemSkin(AdvancedListItem skinnable) {
        super(skinnable);

        BorderPane container = new BorderPane();
        container.getStyleClass().add("container");
        container.setPickOnBounds(false);

        TwoLineListItem item = new TwoLineListItem();
        item.setMouseTransparent(true);
        item.titleProperty().bind(skinnable.titleProperty());
        item.subtitleProperty().bind(skinnable.subtitleProperty());
        container.setCenter(item);

        container.leftProperty().bind(skinnable.leftGraphicProperty());
        container.rightProperty().bind(skinnable.rightGraphicProperty());

        skinnable.activeProperty().addListener((observable, oldValue, newValue) ->
                skinnable.pseudoClassStateChanged(SELECTED, newValue));
        skinnable.pseudoClassStateChanged(SELECTED, skinnable.isActive());

        skinnable.addEventHandler(MouseEvent.MOUSE_CLICKED, event -> {
            if (event.getButton() == MouseButton.PRIMARY) {
                skinnable.fireEvent(new ActionEvent());
                event.consume();
            }
        });

        getChildren().setAll(container);
    }
}
