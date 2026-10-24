/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   theme/Themes.java、setting/StyleSheets.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.theme;

import javafx.scene.Scene;
import javafx.scene.paint.Color;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URL;

/**
 * 主题与配色，对标 HMCL 的 {@code theme/Themes}（简化为单套亮色 + 蓝色强调）。
 *
 * <p>样式表加载顺序与 HMCL 一致：先配色变量（{@code theme/*.css}），再组件样式（{@code root.css}）。
 * CSS 里的 {@code -monet-*} 查表颜色与下面这些常量保持同一来源。
 *
 * <p>字体可用系统属性 / 环境变量覆盖（对标 HMCL 的 {@code -Dhmcl.font.override} 与 {@code HMCL_FONT}）：
 * <pre>
 *   -Dxycraft.font.override="Microsoft YaHei UI"   指定字体族（需系统已安装）
 *   -Dxycraft.font.size=14                         指定基础字号（px）
 *   -Dprism.lcdtext=true                           启用子像素抗锯齿（默认灰阶）
 * </pre>
 */
public final class Themes {

    private static final Logger LOG = LoggerFactory.getLogger(Themes.class);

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

    /** 字体族覆盖的系统属性名。 */
    public static final String FONT_FAMILY_PROPERTY = "xycraft.font.override";
    /** 字体族覆盖的环境变量名。 */
    public static final String FONT_FAMILY_ENV = "XYCRAFT_FONT";
    /** 基础字号覆盖的系统属性名。 */
    public static final String FONT_SIZE_PROPERTY = "xycraft.font.size";

    private static final String[] STYLESHEETS = {
            "/assets/css/monet-blue.css",
            "/assets/css/brightness-light.css",
            "/assets/css/root.css"
    };

    private Themes() {
    }

    /** 把完整主题链挂到场景上，并应用可选的字体覆盖。 */
    public static void apply(Scene scene) {
        for (String stylesheet : STYLESHEETS) {
            URL url = Themes.class.getResource(stylesheet);
            if (url == null) {
                throw new IllegalStateException("缺少主题样式表: " + stylesheet);
            }
            scene.getStylesheets().add(url.toExternalForm());
        }
        applyFontOverrides(scene);
    }

    /**
     * 通过场景根节点的内联样式覆盖字体族/字号。
     *
     * <p>内联样式优先级高于样式表，可覆盖 {@code root.css} 的 {@code .root} 规则；
     * 字体属性沿控件树继承，因此一处设置即全局生效。
     */
    private static void applyFontOverrides(Scene scene) {
        String family = firstNonBlank(System.getProperty(FONT_FAMILY_PROPERTY), System.getenv(FONT_FAMILY_ENV));
        String size = System.getProperty(FONT_SIZE_PROPERTY);

        if (family == null && (size == null || size.isBlank())) {
            LOG.info("字体: 使用样式表默认（Microsoft YaHei UI / Segoe UI）");
            return;
        }

        StringBuilder inline = new StringBuilder();
        if (family != null) {
            inline.append("-fx-font-family: \"").append(family).append("\"; ");
        }
        if (size != null && !size.isBlank()) {
            inline.append("-fx-font-size: ").append(size.trim()).append("px; ");
        }
        scene.getRoot().setStyle(inline.toString());
        LOG.info("字体覆盖: family={}, size={}",
                family == null ? "(默认)" : family, size == null ? "(默认)" : size);
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate.trim();
            }
        }
        return null;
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
