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
