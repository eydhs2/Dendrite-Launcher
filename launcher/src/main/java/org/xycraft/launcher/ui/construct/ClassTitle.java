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
