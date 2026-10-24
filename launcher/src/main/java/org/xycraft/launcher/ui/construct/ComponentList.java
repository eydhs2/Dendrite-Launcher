package org.xycraft.launcher.ui.construct;

import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

/**
 * 设置分组卡片，对标 HMCL 的 {@code construct/ComponentList}：
 * 一个标题 + 若干 {@link LineComponent}，整体作为一个圆角卡片呈现。
 */
public class ComponentList extends VBox {

    private final VBox content = new VBox();

    public ComponentList(String title) {
        getStyleClass().add("component-list");

        Label header = new Label(title);
        header.getStyleClass().add("component-list-header");

        content.getStyleClass().add("component-list-content");

        setSpacing(4.0d);
        getChildren().setAll(header, content);
    }

    public ComponentList add(Node node) {
        node.getStyleClass().add("component-list-item");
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
}
