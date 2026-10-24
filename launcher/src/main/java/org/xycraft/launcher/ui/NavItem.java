package org.xycraft.launcher.ui;

import javafx.animation.Interpolator;
import javafx.animation.ScaleTransition;
import javafx.animation.TranslateTransition;
import javafx.css.PseudoClass;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/**
 * 侧边栏导航条目：图标 + 主标题 + 副标题 + 选中指示条。
 *
 * <p>选中/取消选中通过伪类 {@code :selected} 交给 CSS 处理，
 * 同时用短促的缩放动画驱动左侧指示条，避免硬切换的生硬感。
 */
final class NavItem extends HBox {

    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    private static final Duration ANIMATION = Duration.millis(180);

    private final String sectionId;
    private final Region indicator;
    private final VBox textBox;
    private boolean selected;

    NavItem(AppSection section, Runnable onActivate) {
        this.sectionId = section.id();
        getStyleClass().add("nav-item");
        setAlignment(Pos.CENTER_LEFT);
        setSpacing(10.0d);
        setCursor(Cursor.HAND);
        setFocusTraversable(true);

        indicator = new Region();
        indicator.getStyleClass().add("nav-indicator");
        indicator.setPrefWidth(3.0d);
        indicator.setMinWidth(3.0d);
        indicator.setMaxWidth(3.0d);
        indicator.setPrefHeight(22.0d);
        indicator.setScaleY(0.0d);

        Label title = new Label(section.title());
        title.getStyleClass().add("nav-title");
        Label subtitle = new Label(section.subtitle());
        subtitle.getStyleClass().add("nav-subtitle");
        subtitle.setMaxWidth(150.0d);
        textBox = new VBox(1.0d, title, subtitle);
        textBox.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(textBox, javafx.scene.layout.Priority.ALWAYS);

        getChildren().addAll(indicator, section.icon().get(), textBox);

        setOnMouseClicked(event -> onActivate.run());
        setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.ENTER || event.getCode() == KeyCode.SPACE) {
                onActivate.run();
            }
        });
    }

    String sectionId() {
        return sectionId;
    }

    void setSelected(boolean value) {
        if (selected == value) {
            return;
        }
        selected = value;
        pseudoClassStateChanged(SELECTED, value);

        ScaleTransition indicatorAnimation = new ScaleTransition(ANIMATION, indicator);
        indicatorAnimation.setToY(value ? 1.0d : 0.0d);
        indicatorAnimation.setInterpolator(Interpolator.EASE_BOTH);
        indicatorAnimation.play();

        TranslateTransition textShift = new TranslateTransition(ANIMATION, textBox);
        textShift.setToX(value ? 2.0d : 0.0d);
        textShift.setInterpolator(Interpolator.EASE_BOTH);
        textShift.play();
    }

    boolean isSelected() {
        return selected;
    }
}
