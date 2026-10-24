/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/decorator/Decorator.java、ui/decorator/MainWindowPane.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.decorator;

import javafx.animation.FadeTransition;
import javafx.animation.PauseTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.ScaleTransition;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.effect.BlurType;
import javafx.scene.effect.DropShadow;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.CornerRadii;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.Rectangle;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;
import org.xycraft.launcher.ui.DecoratorPage;
import org.xycraft.launcher.ui.FXUtils;
import org.xycraft.launcher.ui.Svg;
import org.xycraft.launcher.ui.animation.ContainerAnimations;
import org.xycraft.launcher.ui.animation.Motion;
import org.xycraft.launcher.ui.animation.TransitionPane;
import org.xycraft.launcher.ui.theme.Themes;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 自绘窗口装饰器，对标 HMCL 的 {@code decorator/Decorator} + {@code MainWindowPane}。
 *
 * <p>职责：
 * <ul>
 *     <li>无系统边框窗口（{@link StageStyle#TRANSPARENT}）：圆角、投影、自绘 40px 标题栏；</li>
 *     <li>标题栏：左侧返回键 + 页面标题，右侧帮助/最小化/关闭按钮，整条可拖动、双击最大化；</li>
 *     <li>八向边缘缩放；</li>
 *     <li>页面导航：新页面自右滑入、旧页淡出，返回时反向；标题栏内容随页面淡入切换；</li>
 *     <li>Toast 提示层。</li>
 * </ul>
 */
public final class Decorator {

    // 常量与 HMCL 的 Decorator / MainWindowPane 对齐：窗口阴影 8px、缩放热区 8px、圆角 8px、
    // 最小内容区 800×490（标题栏 40px 另计）。
    private static final double SHADOW_SIZE = 8.0d;
    private static final double RESIZE_BORDER = 8.0d;
    private static final double CORNER_RADIUS = 8.0d;
    private static final double TITLE_BAR_HEIGHT = 40.0d;
    private static final double MIN_CONTENT_WIDTH = 800.0d;
    private static final double MIN_CONTENT_HEIGHT = 450.0d + TITLE_BAR_HEIGHT;
    private static final double MIN_WIDTH = MIN_CONTENT_WIDTH + 2.0d * SHADOW_SIZE;
    private static final double MIN_HEIGHT = MIN_CONTENT_HEIGHT + 2.0d * SHADOW_SIZE;

    private final Stage stage;
    private final StackPane sceneRoot = new StackPane();
    private final StackPane shadowHolder = new StackPane();
    private final BorderPane frame = new BorderPane();
    private final StackPane contentContainer = new StackPane();
    private final TransitionPane pagePane = new TransitionPane();
    private final BorderPane titleBar = new BorderPane();
    private final TransitionPane navBarPane = new TransitionPane();
    private final Rectangle frameClip = new Rectangle();
    private final StackPane toastLayer = new StackPane();
    private final Deque<DecoratorPage> history = new ArrayDeque<>();

    private DecoratorPage currentPage;
    private boolean maximized;
    private Rectangle2D restoreBounds;

    private ResizeEdge resizeEdge = ResizeEdge.NONE;
    private double resizeStartX;
    private double resizeStartY;
    private double resizeStartWidth;
    private double resizeStartHeight;
    private double resizeStartStageX;
    private double resizeStartStageY;

    private double dragOffsetX;
    private double dragOffsetY;
    private boolean dragging;

    public Decorator(Stage stage, double width, double height) {
        this.stage = stage;
        stage.initStyle(StageStyle.TRANSPARENT);
        stage.setMinWidth(MIN_WIDTH);
        stage.setMinHeight(MIN_HEIGHT);

        buildFrame();
        buildTitleBar();

        Scene scene = new Scene(sceneRoot, width, height);
        scene.setFill(Color.TRANSPARENT);
        Themes.apply(scene);
        stage.setScene(scene);

        installResizeHandlers();
    }

    // ------------------------------------------------------------------ 构建

    private void buildFrame() {
        frame.getStyleClass().add("jfx-decorator");

        contentContainer.getStyleClass().add("jfx-decorator-content-container");
        pagePane.setPickOnBounds(false);
        contentContainer.getChildren().setAll(pagePane);
        frame.setCenter(contentContainer);

        frameClip.setArcWidth(CORNER_RADIUS * 2.0d);
        frameClip.setArcHeight(CORNER_RADIUS * 2.0d);
        frame.setClip(frameClip);
        frame.layoutBoundsProperty().addListener((observable, oldBounds, newBounds) -> {
            frameClip.setWidth(newBounds.getWidth());
            frameClip.setHeight(newBounds.getHeight());
        });

        DropShadow shadow = newWindowShadow();
        shadowHolder.setEffect(shadow);
        shadowHolder.getChildren().setAll(frame);

        toastLayer.setAlignment(Pos.BOTTOM_CENTER);
        toastLayer.setPickOnBounds(false);
        toastLayer.setMouseTransparent(true);

        sceneRoot.getStyleClass().add("window-root");
        sceneRoot.setPadding(new Insets(SHADOW_SIZE));
        sceneRoot.getChildren().setAll(shadowHolder, toastLayer);
    }

    /**
     * 窗口投影，参数取自 HMCL：{@code DropShadow(ONE_PASS_BOX, rgba(0,0,0,0.4), radius=10, spread=0.3)}。
     */
    private static DropShadow newWindowShadow() {
        return new DropShadow(BlurType.ONE_PASS_BOX, Color.rgb(0, 0, 0, 0.4d), 10.0d, 0.3d, 0.0d, 0.0d);
    }

    private void buildTitleBar() {
        titleBar.getStyleClass().add("jfx-tool-bar");
        titleBar.setPickOnBounds(false);
        titleBar.setMinHeight(TITLE_BAR_HEIGHT);
        titleBar.setPrefHeight(TITLE_BAR_HEIGHT);
        titleBar.setMaxHeight(TITLE_BAR_HEIGHT);

        navBarPane.setPickOnBounds(false);
        titleBar.setCenter(navBarPane);
        titleBar.setRight(createWindowButtons());
        frame.setTop(titleBar);

        capableDraggingWindow(titleBar);
        capableDraggingWindow(navBarPane);
    }

    private HBox createWindowButtons() {
        HBox buttons = new HBox();
        buttons.setAlignment(Pos.TOP_RIGHT);
        buttons.setMaxSize(Region.USE_PREF_SIZE, TITLE_BAR_HEIGHT);

        buttons.getChildren().setAll(
                FXUtils.newTitleBarButton(Svg.HELP, ControllersAccess::openAbout),
                FXUtils.newTitleBarButton(Svg.MINIMIZE, () -> stage.setIconified(true)),
                FXUtils.newTitleBarButton(Svg.CLOSE, () -> stage.fireEvent(
                        new javafx.stage.WindowEvent(stage, javafx.stage.WindowEvent.WINDOW_CLOSE_REQUEST))));
        return buttons;
    }

    // ------------------------------------------------------------------ 导航

    /** 跳转到指定页面。 */
    public void navigate(DecoratorPage page) {
        if (page == null) {
            return;
        }
        if (page == currentPage) {
            updateTitleBar(page);
            page.refresh();
            return;
        }
        if (currentPage != null) {
            history.push(currentPage);
        }
        showPage(page, true);
    }

    /** 将侧边栏主页面设为根页面（不入历史栈）。 */
    public void setHome(DecoratorPage page) {
        history.clear();
        currentPage = page;
        pagePane.getChildren().setAll(page.root());
        updateTitleBar(page);
    }

    /** 返回上一页。 */
    public void back() {
        if (history.isEmpty()) {
            return;
        }
        DecoratorPage previous = history.pop();
        currentPage = previous;
        pagePane.setContent(previous.root(), ContainerAnimations.SLIDE_LEFT, Motion.SHORT4);
        updateTitleBar(previous);
        previous.refresh();
    }

    private void showPage(DecoratorPage page, boolean animated) {
        currentPage = page;
        ContainerAnimations.AnimationProducer producer = animated && page.animated()
                ? faviconSlide(page)
                : ContainerAnimations.NONE;
        pagePane.setContent(page.root(), producer, Motion.SHORT4);
        updateTitleBar(page);
        page.refresh();
    }

    private ContainerAnimations.AnimationProducer faviconSlide(DecoratorPage page) {
        return page.preferSlideLeft() ? ContainerAnimations.SLIDE_LEFT : ContainerAnimations.SLIDE_UP;
    }

    private void updateTitleBar(DecoratorPage page) {
        HBox navBar = new HBox();
        navBar.setAlignment(Pos.CENTER_LEFT);
        capableDraggingWindow(navBar);

        if (!history.isEmpty()) {
            navBar.getChildren().add(FXUtils.newTitleBarButton(Svg.ARROW_BACK, this::back));
        }

        StackPane titleArea = new StackPane();
        titleArea.setAlignment(Pos.CENTER_LEFT);
        titleArea.setMinWidth(0);
        capableDraggingWindow(titleArea);
        HBox.setHgrow(titleArea, Priority.ALWAYS);

        Node titleContent = page.titleNode();
        if (titleContent != null) {
            titleArea.getChildren().setAll(titleContent);
            StackPane.setMargin(titleContent, new Insets(0, 0, 0, 8));
        } else if (page.title() != null) {
            Label titleLabel = new Label(page.title());
            titleLabel.setTextFill(Themes.titleFill());
            titleLabel.getStyleClass().add("jfx-decorator-title");
            titleLabel.setMinWidth(0);
            titleLabel.setMouseTransparent(true);
            titleArea.getChildren().setAll(titleLabel);
        }
        navBar.getChildren().add(titleArea);

        if (page.refreshable()) {
            navBar.getChildren().add(FXUtils.newTitleBarButton(Svg.REFRESH, () -> {
                page.refresh();
                showToast("已刷新");
            }));
        }

        navBarPane.setContent(navBar, ContainerAnimations.FADE, Motion.SHORT2);
    }

    // ------------------------------------------------------------------ Toast

    public void showToast(String message) {
        Label label = new Label(message);
        label.getStyleClass().add("toast-label");
        StackPane toast = new StackPane(label);
        toast.getStyleClass().add("toast");
        toast.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        StackPane.setMargin(toast, new Insets(0, 0, 36, 0));
        showToastNode(toast);
    }

    public void showToast(Node node) {
        showToastNode(node);
    }

    private void showToastNode(Node node) {
        toastLayer.getChildren().add(node);
        node.setOpacity(0.0d);
        FadeTransition fadeIn = new FadeTransition(Motion.SHORT4, node);
        fadeIn.setFromValue(0.0d);
        fadeIn.setToValue(1.0d);
        fadeIn.play();

        PauseTransition hold = new PauseTransition(Duration.seconds(2.2d));
        hold.setOnFinished(event -> {
            FadeTransition fadeOut = new FadeTransition(Motion.SHORT4, node);
            fadeOut.setFromValue(1.0d);
            fadeOut.setToValue(0.0d);
            fadeOut.setOnFinished(done -> toastLayer.getChildren().remove(node));
            fadeOut.play();
        });
        hold.play();
    }

    // ------------------------------------------------------------------ 窗口拖动 / 缩放

    /** 让指定节点区域可以拖动窗口，双击最大化/还原。 */
    public void capableDraggingWindow(Node node) {
        node.addEventHandler(MouseEvent.MOUSE_PRESSED, event -> {
            if (event.getButton() != MouseButton.PRIMARY) {
                return;
            }
            dragging = true;
            dragOffsetX = event.getScreenX() - stage.getX();
            dragOffsetY = event.getScreenY() - stage.getY();
        });
        node.addEventHandler(MouseEvent.MOUSE_DRAGGED, event -> {
            if (!dragging || maximized) {
                return;
            }
            stage.setX(event.getScreenX() - dragOffsetX);
            stage.setY(event.getScreenY() - dragOffsetY);
        });
        node.addEventHandler(MouseEvent.MOUSE_RELEASED, event -> dragging = false);
        node.addEventHandler(MouseEvent.MOUSE_CLICKED, event -> {
            if (event.getButton() == MouseButton.PRIMARY && event.getClickCount() == 2) {
                toggleMaximize();
            }
        });
    }

    /** 最大化 / 还原。 */
    public void toggleMaximize() {
        if (maximized) {
            maximized = false;
            sceneRoot.setPadding(new Insets(SHADOW_SIZE));
            setCornersRounded(true);
            shadowHolder.setEffect(new DropShadow(18.0d, 0.0d, 4.0d, Color.rgb(15, 18, 30, 0.32d)));
            if (restoreBounds != null) {
                stage.setX(restoreBounds.getMinX());
                stage.setY(restoreBounds.getMinY());
                stage.setWidth(restoreBounds.getWidth());
                stage.setHeight(restoreBounds.getHeight());
            }
        } else {
            restoreBounds = new Rectangle2D(stage.getX(), stage.getY(), stage.getWidth(), stage.getHeight());
            maximized = true;
            Rectangle2D bounds = currentScreenBounds();
            sceneRoot.setPadding(Insets.EMPTY);
            setCornersRounded(false);
            shadowHolder.setEffect(null);
            stage.setX(bounds.getMinX());
            stage.setY(bounds.getMinY());
            stage.setWidth(bounds.getWidth());
            stage.setHeight(bounds.getHeight());
        }
    }

    private Rectangle2D currentScreenBounds() {
        Screen screen = Screen.getScreensForRectangle(stage.getX(), stage.getY(),
                        Math.max(stage.getWidth(), 1.0d), Math.max(stage.getHeight(), 1.0d))
                .stream().findFirst().orElse(Screen.getPrimary());
        return screen.getVisualBounds();
    }

    private void setCornersRounded(boolean rounded) {
        double arc = rounded ? CORNER_RADIUS * 2.0d : 0.0d;
        frameClip.setArcWidth(arc);
        frameClip.setArcHeight(arc);
    }

    private void installResizeHandlers() {
        sceneRoot.addEventHandler(MouseEvent.MOUSE_MOVED, event -> {
            if (maximized) {
                sceneRoot.setCursor(Cursor.DEFAULT);
                return;
            }
            resizeEdge = edgeAt(event.getSceneX(), event.getSceneY());
            sceneRoot.setCursor(resizeEdge.cursor);
        });

        sceneRoot.addEventHandler(MouseEvent.MOUSE_PRESSED, event -> {
            if (event.getButton() != MouseButton.PRIMARY || resizeEdge == ResizeEdge.NONE) {
                return;
            }
            resizeStartX = event.getScreenX();
            resizeStartY = event.getScreenY();
            resizeStartWidth = stage.getWidth();
            resizeStartHeight = stage.getHeight();
            resizeStartStageX = stage.getX();
            resizeStartStageY = stage.getY();
        });

        sceneRoot.addEventHandler(MouseEvent.MOUSE_DRAGGED, event -> {
            if (resizeEdge == ResizeEdge.NONE || maximized) {
                return;
            }
            if (!(resizeEdge.left || resizeEdge.right || resizeEdge.top || resizeEdge.bottom)) {
                return;
            }
            double dx = event.getScreenX() - resizeStartX;
            double dy = event.getScreenY() - resizeStartY;

            double newWidth = resizeStartWidth;
            double newHeight = resizeStartHeight;
            double newX = resizeStartStageX;
            double newY = resizeStartStageY;

            if (resizeEdge.left) {
                newWidth = Math.max(MIN_WIDTH, resizeStartWidth - dx);
                newX = resizeStartStageX + (resizeStartWidth - newWidth);
            } else if (resizeEdge.right) {
                newWidth = Math.max(MIN_WIDTH, resizeStartWidth + dx);
            }
            if (resizeEdge.top) {
                newHeight = Math.max(MIN_HEIGHT, resizeStartHeight - dy);
                newY = resizeStartStageY + (resizeStartHeight - newHeight);
            } else if (resizeEdge.bottom) {
                newHeight = Math.max(MIN_HEIGHT, resizeStartHeight + dy);
            }

            stage.setX(newX);
            stage.setY(newY);
            stage.setWidth(newWidth);
            stage.setHeight(newHeight);
        });

        sceneRoot.addEventHandler(MouseEvent.MOUSE_RELEASED, event -> resizeEdge = ResizeEdge.NONE);
    }

    private ResizeEdge edgeAt(double x, double y) {
        double width = stage.getScene() == null ? stage.getWidth() : stage.getScene().getWidth();
        double height = stage.getScene() == null ? stage.getHeight() : stage.getScene().getHeight();
        boolean left = x <= RESIZE_BORDER + SHADOW_SIZE;
        boolean right = x >= width - RESIZE_BORDER - SHADOW_SIZE;
        boolean top = y <= RESIZE_BORDER + SHADOW_SIZE;
        boolean bottom = y >= height - RESIZE_BORDER - SHADOW_SIZE;

        if (top && left) {
            return ResizeEdge.TOP_LEFT;
        }
        if (top && right) {
            return ResizeEdge.TOP_RIGHT;
        }
        if (bottom && left) {
            return ResizeEdge.BOTTOM_LEFT;
        }
        if (bottom && right) {
            return ResizeEdge.BOTTOM_RIGHT;
        }
        if (left) {
            return ResizeEdge.LEFT;
        }
        if (right) {
            return ResizeEdge.RIGHT;
        }
        if (top) {
            return ResizeEdge.TOP;
        }
        if (bottom) {
            return ResizeEdge.BOTTOM;
        }
        return ResizeEdge.NONE;
    }

    // ------------------------------------------------------------------ 其他

    public Stage getStage() {
        return stage;
    }

    /**
     * 显示窗口并播放开窗动画，参数与 HMCL 的 {@code Decorator.playOpenAnimation} 对齐：
     * 600ms、不透明度 0→1、整体缩放 0.8→1，缓动 {@code Motion.EASE}。
     *
     * <p>先把起始关键值直接写到节点上（等价于 HMCL 的 {@code jumpTo(ZERO)}），
     * 避免首帧以 1.0 不透明度渲染造成的闪烁。
     */
    public void show() {
        stage.show();
        stage.centerOnScreen();

        sceneRoot.setOpacity(0.0d);
        sceneRoot.setScaleX(0.8d);
        sceneRoot.setScaleY(0.8d);

        FadeTransition fadeIn = new FadeTransition(Motion.LONG4, sceneRoot);
        fadeIn.setFromValue(0.0d);
        fadeIn.setToValue(1.0d);
        fadeIn.setInterpolator(Motion.EASE);

        ScaleTransition scaleIn = new ScaleTransition(Motion.LONG4, sceneRoot);
        scaleIn.setFromX(0.8d);
        scaleIn.setFromY(0.8d);
        scaleIn.setToX(1.0d);
        scaleIn.setToY(1.0d);
        scaleIn.setInterpolator(Motion.EASE);

        ParallelTransition open = new ParallelTransition(fadeIn, scaleIn);
        open.setOnFinished(event -> {
            sceneRoot.setScaleX(1.0d);
            sceneRoot.setScaleY(1.0d);
        });
        open.play();

        Bounds bounds = sceneRoot.getLayoutBounds();
        frameClip.setWidth(Math.max(0.0d, bounds.getWidth() - 2 * SHADOW_SIZE));
        frameClip.setHeight(Math.max(0.0d, bounds.getHeight() - 2 * SHADOW_SIZE));
    }

    /** 关闭窗口。 */
    public void closeWindow() {
        stage.close();
    }

    /** 最小化窗口。 */
    public void minimizeWindow() {
        stage.setIconified(true);
    }

    /** 窗口内容区（供外部分层使用）。 */
    public StackPane getContentContainer() {
        return contentContainer;
    }

    private enum ResizeEdge {
        NONE(Cursor.DEFAULT, false, false, false, false),
        LEFT(Cursor.W_RESIZE, true, false, false, false),
        RIGHT(Cursor.E_RESIZE, false, true, false, false),
        TOP(Cursor.N_RESIZE, false, false, true, false),
        BOTTOM(Cursor.S_RESIZE, false, false, false, true),
        TOP_LEFT(Cursor.NW_RESIZE, true, false, true, false),
        TOP_RIGHT(Cursor.NE_RESIZE, false, true, true, false),
        BOTTOM_LEFT(Cursor.SW_RESIZE, true, false, false, true),
        BOTTOM_RIGHT(Cursor.SE_RESIZE, false, true, false, true);

        final boolean left;
        final boolean right;
        final boolean top;
        final boolean bottom;
        final Cursor cursor;

        ResizeEdge(Cursor cursor, boolean left, boolean right, boolean top, boolean bottom) {
            this.cursor = cursor;
            this.left = left;
            this.right = right;
            this.top = top;
            this.bottom = bottom;
        }
    }

    /** 避免 ui 包与 decorator 包的循环依赖而设的间接入口。 */
    private static final class ControllersAccess {
        private ControllersAccess() {
        }

        static void openAbout() {
            org.xycraft.launcher.ui.Controllers.navigate(org.xycraft.launcher.ui.Controllers.getAboutPage());
        }
    }
}
