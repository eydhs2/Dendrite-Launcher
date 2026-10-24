package org.xycraft.launcher.ui;

import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.Circle;
import javafx.scene.shape.FillRule;
import javafx.scene.shape.SVGPath;

/**
 * 侧边栏与操作区的矢量图标集合。
 *
 * <p>全部使用 24×24 视口路径，颜色交给 CSS（{@code .nav-icon}）控制，
 * 因此选中态、悬停态无需在 Java 侧重复着色。
 */
public final class Icons {

    private static final double ICON_BOX = 22.0d;

    private static final String HOME = "M12 2.5 L21.6 11.2 L19.1 11.2 L19.1 21.4 L13.9 21.4 "
            + "L13.9 15.4 L10.1 15.4 L10.1 21.4 L4.9 21.4 L4.9 11.2 L2.4 11.2 Z";

    private static final String LAYERS = "M3 3 H10.6 V10.6 H3 Z M13.4 3 H21 V10.6 H13.4 Z "
            + "M3 13.4 H10.6 V21 H3 Z M13.4 13.4 H21 V21 H13.4 Z";

    private static final String DOWNLOAD = "M11 2.6 H13 V13.2 H16.9 L12 19.8 L7.1 13.2 H11 Z "
            + "M3.4 20 H20.6 V22.4 H3.4 Z";

    private static final String ACCOUNT_BODY = "M12 13.6 C17 13.6 21 16.4 21 19.9 L21 21.4 L3 21.4 "
            + "L3 19.9 C3 16.4 7 13.6 12 13.6 Z";

    private static final String WARNING = "M12 2.4 L22.6 21.6 L1.4 21.6 Z "
            + "M11 8.8 H13 V15.6 H11 Z M11 17.2 H13 V19.2 H11 Z";

    private static final String SETTINGS = "M9.4 2.2 H14.6 L15.3 5.1 C15.9 5.35 16.5 5.65 17 6 "
            + "L19.8 5.3 L22.4 9.8 L20.3 11.9 C20.4 12.6 20.4 13.4 20.3 14.1 L22.4 16.2 L19.8 20.7 "
            + "L17 20 C16.5 20.35 15.9 20.65 15.3 20.9 L14.6 23.8 H9.4 L8.7 20.9 "
            + "C8.1 20.65 7.5 20.35 7 20 L4.2 20.7 L1.6 16.2 L3.7 14.1 C3.6 13.4 3.6 12.6 3.7 11.9 "
            + "L1.6 9.8 L4.2 5.3 L7 6 C7.5 5.65 8.1 5.35 8.7 5.1 Z "
            + "M12 8.6 C10.12 8.6 8.6 10.12 8.6 12 C8.6 13.88 10.12 15.4 12 15.4 "
            + "C13.88 15.4 15.4 13.88 15.4 12 C15.4 10.12 13.88 8.6 12 8.6 Z";

    private Icons() {
    }

    /** 首页。 */
    public static Node home() {
        return box(filled(HOME));
    }

    /** 实例 / 版本集合。 */
    public static Node layers() {
        return box(filled(LAYERS));
    }

    /** 下载与安装。 */
    public static Node download() {
        return box(filled(DOWNLOAD));
    }

    /** 账号。 */
    public static Node account() {
        Circle head = shade(new Circle(12, 7.2, 4.7));
        SVGPath body = filled(ACCOUNT_BODY);
        return box(new Group(head, body));
    }

    /** 崩溃分析与诊断。 */
    public static Node warning() {
        SVGPath path = filled(WARNING);
        path.setFillRule(FillRule.EVEN_ODD);
        return box(path);
    }

    /** 设置。 */
    public static Node settings() {
        SVGPath path = filled(SETTINGS);
        path.setFillRule(FillRule.EVEN_ODD);
        return box(path);
    }

    private static SVGPath filled(String content) {
        SVGPath path = new SVGPath();
        path.setContent(content);
        path.getStyleClass().add("nav-icon");
        return path;
    }

    private static Circle shade(Circle circle) {
        circle.getStyleClass().add("nav-icon");
        return circle;
    }

    private static Node box(Node icon) {
        StackPane holder = new StackPane(icon);
        holder.setMinSize(ICON_BOX, ICON_BOX);
        holder.setPrefSize(ICON_BOX, ICON_BOX);
        holder.setMaxSize(ICON_BOX, ICON_BOX);
        holder.getStyleClass().add("nav-icon-box");
        return holder;
    }
}
