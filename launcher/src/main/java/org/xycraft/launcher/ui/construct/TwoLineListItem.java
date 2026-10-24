package org.xycraft.launcher.ui.construct;

import javafx.beans.property.SimpleStringProperty;
import javafx.beans.property.StringProperty;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * 双行文本列表项（主标题 + 副标题），对标 HMCL 的 {@code construct/TwoLineListItem}。
 *
 * <p>CSS 依赖的层级结构与 HMCL 完全一致：
 * {@code .two-line-list-item > .first-line > .title}、{@code .two-line-list-item > HBox > .subtitle}。
 */
public class TwoLineListItem extends VBox {

    private final Label titleLabel = new Label();
    private final Label subtitleLabel = new Label();
    private final HBox firstLine = new HBox();
    private final HBox secondLine = new HBox();
    private final StringProperty title = new SimpleStringProperty(this, "title", "");
    private final StringProperty subtitle = new SimpleStringProperty(this, "subtitle", "");

    public TwoLineListItem() {
        getStyleClass().add("two-line-list-item");

        titleLabel.getStyleClass().add("title");
        subtitleLabel.getStyleClass().add("subtitle");
        subtitleLabel.setWrapText(true);

        firstLine.getStyleClass().add("first-line");
        firstLine.setAlignment(Pos.CENTER_LEFT);
        firstLine.getChildren().add(titleLabel);

        secondLine.setAlignment(Pos.CENTER_LEFT);
        secondLine.getChildren().add(subtitleLabel);

        titleLabel.textProperty().bind(title);
        subtitleLabel.textProperty().bind(subtitle);
        subtitleLabel.visibleProperty().bind(subtitle.isNotEmpty());
        subtitleLabel.managedProperty().bind(subtitle.isNotEmpty());

        setSpacing(1.0d);
        getChildren().setAll(firstLine, secondLine);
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

    /** 在首行标题后追加一个标记（如版本号、加载器名称）。 */
    public void addTag(Label tag) {
        firstLine.getChildren().add(tag);
    }
}
