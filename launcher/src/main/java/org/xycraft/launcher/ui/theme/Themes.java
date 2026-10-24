package org.xycraft.launcher.ui.theme;

import javafx.scene.Scene;
import javafx.scene.paint.Color;

import java.net.URL;

/**
 * 主题与配色，对标 HMCL 的 {@code theme/Themes}（简化为单套亮色 + 蓝色强调）。
 *
 * <p>样式表加载顺序与 HMCL 一致：先配色变量（{@code theme/*.css}），再组件样式（{@code root.css}）。
 * CSS 里的 {@code -monet-*} 查表颜色与下面这些常量保持同一来源。
 */
public final class Themes {

    // 与 assets/css/monet-blue.css 保持一致
    public static final Color PRIMARY = Color.web("#4352A5");
    public static final Color ON_PRIMARY = Color.web("#FFFFFF");
    public static final Color PRIMARY_CONTAINER = Color.web("#5C6BC0");
    public static final Color ON_PRIMARY_CONTAINER = Color.web("#F8F6FF");
    public static final Color SECONDARY_CONTAINER = Color.web("#D0D5FD");
    public static final Color SURFACE = Color.web("#FBF8FF");
    public static final Color SURFACE_CONTAINER = Color.web("#EFEDF5");
    public static final Color SURFACE_CONTAINER_LOW = Color.web("#F5F2FA");
    public static final Color ON_SURFACE = Color.web("#1B1B21");
    public static final Color ON_SURFACE_VARIANT = Color.web("#454651");
    public static final Color OUTLINE_VARIANT = Color.web("#C6C5D3");
    public static final Color ERROR = Color.web("#BA1A1A");

    private static final String[] STYLESHEETS = {
            "/assets/css/monet-blue.css",
            "/assets/css/brightness-light.css",
            "/assets/css/root.css"
    };

    private Themes() {
    }

    /** 把完整主题链挂到场景上。 */
    public static void apply(Scene scene) {
        for (String stylesheet : STYLESHEETS) {
            URL url = Themes.class.getResource(stylesheet);
            if (url == null) {
                throw new IllegalStateException("缺少主题样式表: " + stylesheet);
            }
            scene.getStylesheets().add(url.toExternalForm());
        }
    }

    /** 标题栏文字/图标颜色。 */
    public static Color titleFill() {
        return ON_PRIMARY_CONTAINER;
    }

    /** 标题栏背景色。 */
    public static Color titleBarBackground() {
        return PRIMARY_CONTAINER;
    }
}
