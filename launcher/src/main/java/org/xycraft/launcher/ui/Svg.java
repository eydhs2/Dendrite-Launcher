/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/SVG.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui;

import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.FillRule;
import javafx.scene.shape.SVGPath;

/**
 * 内置矢量图标，对标 HMCL 的 {@code ui/SVG}。
 *
 * <p>路径数据统一使用 24×24 视口；颜色**不**在 Java 侧设置，完全由 CSS 的 {@code .svg}
 * 规则决定，因此标题栏（on-primary-container）、侧边栏（on-surface）、选中态
 * （on-secondary-container）可复用同一份路径。
 */
public enum Svg {

    HOME("M12 2.5 L21.6 11.2 L19.1 11.2 L19.1 21.4 L13.9 21.4 L13.9 15.4 L10.1 15.4 "
            + "L10.1 21.4 L4.9 21.4 L4.9 11.2 L2.4 11.2 Z", false),

    FORMAT_LIST_BULLETED("M3 5 H5.2 V7.2 H3 Z M7.4 5 H21 V7.2 H7.4 Z "
            + "M3 10.9 H5.2 V13.1 H3 Z M7.4 10.9 H21 V13.1 H7.4 Z "
            + "M3 16.8 H5.2 V19 H3 Z M7.4 16.8 H21 V19 H7.4 Z", false),

    GRID("M3 3 H10.6 V10.6 H3 Z M13.4 3 H21 V10.6 H13.4 Z "
            + "M3 13.4 H10.6 V21 H3 Z M13.4 13.4 H21 V21 H13.4 Z", false),

    DOWNLOAD("M11 2.6 H13 V13.2 H16.9 L12 19.8 L7.1 13.2 H11 Z M3.4 20 H20.6 V22.4 H3.4 Z", false),

    PERSON("M12 2.2 C14.9 2.2 17.2 4.5 17.2 7.4 C17.2 10.3 14.9 12.6 12 12.6 "
            + "C9.1 12.6 6.8 10.3 6.8 7.4 C6.8 4.5 9.1 2.2 12 2.2 Z "
            + "M12 14.4 C16.9 14.4 20.9 17 20.9 20.2 V21.8 H3.1 V20.2 C3.1 17 7.1 14.4 12 14.4 Z", false),

    SETTINGS("M9.4 2.2 H14.6 L15.3 5.1 C15.9 5.35 16.5 5.65 17 6 L19.8 5.3 L22.4 9.8 L20.3 11.9 "
            + "C20.4 12.6 20.4 13.4 20.3 14.1 L22.4 16.2 L19.8 20.7 L17 20 "
            + "C16.5 20.35 15.9 20.65 15.3 20.9 L14.6 23.8 H9.4 L8.7 20.9 C8.1 20.65 7.5 20.35 7 20 "
            + "L4.2 20.7 L1.6 16.2 L3.7 14.1 C3.6 13.4 3.6 12.6 3.7 11.9 L1.6 9.8 L4.2 5.3 L7 6 "
            + "C7.5 5.65 8.1 5.35 8.7 5.1 Z "
            + "M12 8.6 C10.12 8.6 8.6 10.12 8.6 12 C8.6 13.88 10.12 15.4 12 15.4 "
            + "C13.88 15.4 15.4 13.88 15.4 12 C15.4 10.12 13.88 8.6 12 8.6 Z", true),

    INFO("M12 2.4 C17.3 2.4 21.6 6.7 21.6 12 C21.6 17.3 17.3 21.6 12 21.6 C6.7 21.6 2.4 17.3 2.4 12 "
            + "C2.4 6.7 6.7 2.4 12 2.4 Z M11 7 H13 V9.2 H11 Z M11 10.9 H13 V17 H11 Z", true),

    WARNING("M12 2.4 L22.6 21.6 L1.4 21.6 Z M11 8.8 H13 V15.6 H11 Z M11 17.2 H13 V19.2 H11 Z", true),

    HELP("M12 2.4 C17.3 2.4 21.6 6.7 21.6 12 C21.6 17.3 17.3 21.6 12 21.6 C6.7 21.6 2.4 17.3 2.4 12 "
            + "C2.4 6.7 6.7 2.4 12 2.4 Z "
            + "M12 6.6 C10.2 6.6 8.9 7.7 8.7 9.4 H10.9 C11 8.7 11.4 8.3 12 8.3 "
            + "C12.7 8.3 13.1 8.7 13.1 9.3 C13.1 9.9 12.8 10.2 12.2 10.7 "
            + "C11.4 11.3 11 11.9 11 12.9 H13 C13 12.6 13.2 12.3 13.7 11.9 "
            + "C14.6 11.2 15.2 10.5 15.2 9.3 C15.2 7.7 13.8 6.6 12 6.6 Z "
            + "M11 14.4 H13 V16.6 H11 Z", true),

    MINIMIZE("M4 10.6 H20 V12.8 H4 Z", false),

    CLOSE("M5.9 4.5 L12 10.6 L18.1 4.5 L19.5 5.9 L13.4 12 L19.5 18.1 L18.1 19.5 "
            + "L12 13.4 L5.9 19.5 L4.5 18.1 L10.6 12 L4.5 5.9 Z", false),

    ARROW_DROP_UP("M12 8.2 L18.6 15.8 H5.4 Z", false),

    ARROW_DROP_DOWN("M12 15.8 L5.4 8.2 H18.6 Z", false),

    ARROW_BACK("M20.2 10.9 H8.1 L13.6 5.4 L12.2 4 L4.2 12 L12.2 20 L13.6 18.6 L8.1 13.1 H20.2 Z", false),

    REFRESH("M12 4.2 C16.3 4.2 19.8 7.7 19.8 12 C19.8 16.3 16.3 19.8 12 19.8 "
            + "C8.7 19.8 5.9 17.7 4.9 14.8 H7.2 C8.1 16.7 9.9 17.9 12 17.9 "
            + "C15.3 17.9 17.9 15.3 17.9 12 C17.9 8.7 15.3 6.1 12 6.1 Z", false),

    PLAY("M8 4.6 L19 12 L8 19.4 Z", false),

    CONTENTS("M3.2 4.4 H8.1 V9.3 H3.2 Z M10.6 4.4 H15.5 V9.3 H10.6 Z M3.2 11.8 H8.1 V16.7 H3.2 Z "
            + "M10.6 11.8 H15.5 V16.7 H10.6 Z M18 4.4 H20.8 V19.6 H18 Z", false),

    CHAT("M3.2 4.2 H20.8 V16 H11.4 L6.4 20.2 V16 H3.2 Z", false);

    private final String path;
    private final boolean evenOdd;

    Svg(String path, boolean evenOdd) {
        this.path = path;
        this.evenOdd = evenOdd;
    }

    /**
     * 生成指定边长的图标节点。
     *
     * @param size 图标边长（像素）
     * @return 固定尺寸、鼠标穿透、颜色由 CSS 决定的图标容器
     */
    public Node createIcon(double size) {
        SVGPath shape = new SVGPath();
        // 与 HMCL 相同：路径前缀两个空子路径，把节点几何边界锁定为 24×24，
        // 避免不同图标实际笔画范围差异导致布局抖动。
        shape.setContent("M24 24ZM0 0Z" + path);
        shape.setFillRule(evenOdd ? FillRule.EVEN_ODD : FillRule.NON_ZERO);
        shape.getStyleClass().add("svg");
        double scale = size / 24.0d;
        shape.setScaleX(scale);
        shape.setScaleY(scale);

        StackPane holder = new StackPane(shape);
        holder.setMinSize(size, size);
        holder.setPrefSize(size, size);
        holder.setMaxSize(size, size);
        holder.setMouseTransparent(true);
        holder.setPickOnBounds(false);
        return holder;
    }

    /**
     * 生成图标节点，并把填充色绑定到外部可观察属性（主题切换时自动跟随）。
     *
     * @param size  图标边长
     * @param paint 填充色来源
     */
    public Node createIcon(double size, javafx.beans.value.ObservableValue<javafx.scene.paint.Paint> paint) {
        Node holder = createIcon(size);
        if (holder instanceof StackPane pane && !pane.getChildren().isEmpty()
                && pane.getChildren().get(0) instanceof SVGPath shape) {
            shape.fillProperty().bind(paint);
        }
        return holder;
    }
}
