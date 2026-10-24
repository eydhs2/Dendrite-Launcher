package org.xycraft.launcher.ui.page;

import javafx.animation.FadeTransition;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import org.xycraft.launcher.core.LauncherContext;
import org.xycraft.launcher.core.LauncherEnv;
import org.xycraft.launcher.core.SystemInfo;
import org.xycraft.launcher.ui.LauncherShell;
import org.xycraft.launcher.util.ShellOpen;

import java.nio.file.Path;

/**
 * 首页：运行环境概览 + 内存建议 + 快速入口。
 */
public final class HomePage extends ScrollPane implements LauncherPage {

    private static final Duration FEEDBACK_HOLD = Duration.millis(2200);

    private final LauncherContext context;
    private final LauncherShell shell;
    private final VBox page = new VBox(16.0d);
    private final Label feedback = new Label();

    public HomePage(LauncherContext context, LauncherShell shell) {
        this.context = context;
        this.shell = shell;
        getStyleClass().add("page-scroll");
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);

        page.getStyleClass().add("page");
        page.getChildren().addAll(heroCard(), environmentCard(), memoryCard(), quickAccessCard());
        setContent(page);
    }

    @Override
    public Region view() {
        return this;
    }

    @Override
    public void refresh() {
        // 首页数据来自内存中的上下文，切换回来时无需重新探测硬件。
        setVvalue(0.0d);
    }

    private Node heroCard() {
        Label title = new Label("欢迎使用 " + LauncherEnv.APP_NAME);
        title.getStyleClass().add("hero-title");
        Label subtitle = new Label("面向开发者与玩家的 Minecraft 启动器 —— 版本隔离、加载器生态、崩溃诊断一体化。");
        subtitle.getStyleClass().add("hero-subtitle");
        subtitle.setWrapText(true);

        HBox chips = new HBox(8.0d,
                chip("版本 " + LauncherEnv.APP_VERSION),
                chip(context.systemInfo().osArch()),
                chip("数据目录 " + (LauncherEnv.isPortable() ? "便携" : "系统")));

        Button toSettings = new Button("调整内存与 Java");
        toSettings.getStyleClass().add("primary-button");
        toSettings.setOnAction(event -> shell.showSection("settings"));

        Button openHome = new Button("打开数据目录");
        openHome.getStyleClass().add("ghost-button");
        openHome.setOnAction(event -> openDirectory(LauncherEnv.home(), "已打开数据目录"));

        feedback.getStyleClass().add("status-text");
        feedback.setOpacity(0.0d);

        HBox actions = new HBox(10.0d, toSettings, openHome, feedback);
        actions.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(10.0d, title, subtitle, chips, actions);
        card.getStyleClass().addAll("card", "hero-card");
        return card;
    }

    private Node environmentCard() {
        SystemInfo info = context.systemInfo();
        VBox rows = new VBox(
                infoRow("操作系统", info.osDisplayName()),
                infoRow("处理器核心", info.cpuCount() + " 线程"),
                infoRow("物理内存", info.physicalMemoryDisplay()),
                infoRow("Java 运行时", info.javaVersion() + "（" + info.javaVendor() + "）"),
                infoRow("Java 路径", info.javaHome()),
                infoRow("数据目录", LauncherEnv.home().toString()));

        VBox card = new VBox(6.0d, cardHeader("运行环境", "启动器当前所在的系统与运行时事实"),
                rows);
        card.getStyleClass().add("card");
        return card;
    }

    private Node memoryCard() {
        VBox rows = new VBox(
                infoRow("推荐堆上限", context.recommendedMaxHeapMb() + " MiB"),
                infoRow("推荐堆初值", context.recommendedMinHeapMb() + " MiB"),
                infoRow("当前生效参数", context.memoryArgumentsPreview()));

        Label hint = new Label("自动分配策略：取物理内存的 50%，下限 512 MiB，上限 "
                + context.recommendedMaxHeapMb() + " MiB 并向下对齐到 256 MiB。");
        hint.getStyleClass().add("card-hint");
        hint.setWrapText(true);

        VBox card = new VBox(6.0d, cardHeader("内存规划", "根据物理内存推导的 JVM 堆建议"), rows, hint);
        card.getStyleClass().add("card");
        return card;
    }

    private Node quickAccessCard() {
        Button instances = new Button("实例目录");
        instances.getStyleClass().add("ghost-button");
        instances.setOnAction(event -> openDirectory(LauncherEnv.instancesDir(), "已打开实例目录"));

        Button logs = new Button("日志目录");
        logs.getStyleClass().add("ghost-button");
        logs.setOnAction(event -> openDirectory(LauncherEnv.logsDir(), "已打开日志目录"));

        Button assets = new Button("资源目录");
        assets.getStyleClass().add("ghost-button");
        assets.setOnAction(event -> openDirectory(LauncherEnv.assetsDir(), "已打开资源目录"));

        HBox actions = new HBox(10.0d, instances, logs, assets);
        actions.setAlignment(Pos.CENTER_LEFT);

        VBox card = new VBox(10.0d, cardHeader("快速入口", "常用本地目录"), actions);
        card.getStyleClass().add("card");
        return card;
    }

    private void openDirectory(Path directory, String successMessage) {
        boolean opened = ShellOpen.openDirectory(directory);
        showFeedback(opened ? successMessage : "无法打开目录：" + directory, opened);
    }

    private void showFeedback(String message, boolean success) {
        feedback.setText(message);
        feedback.getStyleClass().removeAll("status-ok", "status-error");
        feedback.getStyleClass().add(success ? "status-ok" : "status-error");
        feedback.setOpacity(1.0d);
        FadeTransition fade = new FadeTransition(FEEDBACK_HOLD, feedback);
        fade.setDelay(Duration.seconds(1.6d));
        fade.setFromValue(1.0d);
        fade.setToValue(0.0d);
        fade.play();
    }

    private static VBox cardHeader(String title, String subtitle) {
        Label titleLabel = new Label(title);
        titleLabel.getStyleClass().add("card-title");
        Label subtitleLabel = new Label(subtitle);
        subtitleLabel.getStyleClass().add("card-subtitle");
        VBox header = new VBox(1.0d, titleLabel, subtitleLabel);
        header.getStyleClass().add("card-header");
        return header;
    }

    private static Label chip(String text) {
        Label chip = new Label(text);
        chip.getStyleClass().add("chip");
        return chip;
    }

    private static HBox infoRow(String label, String value) {
        Label labelNode = new Label(label);
        labelNode.getStyleClass().add("info-label");
        labelNode.setMinWidth(112.0d);

        Label valueNode = new Label(value);
        valueNode.getStyleClass().add("info-value");
        valueNode.setWrapText(true);

        HBox row = new HBox(12.0d, labelNode, valueNode);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("info-row");
        HBox.setHgrow(valueNode, Priority.ALWAYS);
        valueNode.setMaxWidth(Double.MAX_VALUE);
        return row;
    }
}
