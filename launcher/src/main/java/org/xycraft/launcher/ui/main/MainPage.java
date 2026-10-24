/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/main/MainPage.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.main;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import org.xycraft.launcher.core.LauncherContext;
import org.xycraft.launcher.core.LauncherEnv;
import org.xycraft.launcher.ui.Controllers;
import org.xycraft.launcher.ui.Svg;
import org.xycraft.launcher.ui.construct.ComponentList;
import org.xycraft.launcher.ui.construct.LineComponent;
import org.xycraft.launcher.ui.construct.TwoLineListItem;
import org.xycraft.launcher.util.ShellOpen;

/**
 * 启动页，对标 HMCL 的 {@code main/MainPage}：
 * 20px 内边距的内容区 + 右下角固定「启动游戏」按钮组。
 */
public final class MainPage extends StackPane {

    private final VBox cards = new VBox(14.0d);

    public MainPage() {
        setPadding(new Insets(20));

        cards.getStyleClass().add("main-page-cards");

        ScrollPane scroll = new ScrollPane(cards);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("page-scroll");

        HBox launchPane = createLaunchPane();
        StackPane.setAlignment(launchPane, Pos.BOTTOM_RIGHT);

        getChildren().setAll(scroll, launchPane);
        refresh();
    }

    /** 重新读取上下文并重建卡片。 */
    public void refresh() {
        LauncherContext context = Controllers.getContext();
        cards.getChildren().setAll(
                instanceCard(),
                environmentList(context),
                memoryList(context),
                quickAccessList());
    }

    // ------------------------------------------------------------------ 卡片

    private Node instanceCard() {
        Label icon = new Label("XY");
        icon.getStyleClass().add("instance-icon-label");
        StackPane iconHolder = new StackPane(icon);
        iconHolder.getStyleClass().add("instance-icon");
        iconHolder.setMinSize(46, 46);
        iconHolder.setPrefSize(46, 46);
        iconHolder.setMaxSize(46, 46);

        TwoLineListItem text = new TwoLineListItem();
        text.setTitle("未选择实例");
        text.setSubtitle("在「实例管理」中创建实例后即可在此启动游戏");
        text.titleProperty().addListener((observable, oldValue, newValue) -> {
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button manage = new Button("实例管理");
        manage.getStyleClass().add("flat-button");
        manage.setOnAction(event -> Controllers.navigate(Controllers.getInstancesPage()));

        HBox row = new HBox(14.0d, iconHolder, text, spacer, manage);
        row.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(text, Priority.ALWAYS);

        VBox card = new VBox(row);
        card.getStyleClass().add("card");
        return card;
    }

    private ComponentList environmentList(LauncherContext context) {
        ComponentList list = new ComponentList("运行环境");
        list.add(line("操作系统", context.systemInfo().osDisplayName()));
        list.add(line("处理器", context.systemInfo().cpuCount() + " 线程"));
        list.add(line("物理内存", context.systemInfo().physicalMemoryDisplay()));
        list.add(line("Java 运行时", context.systemInfo().javaVersion() + "（" + context.systemInfo().javaVendor() + "）"));
        list.add(line("数据目录", LauncherEnv.home().toString()));
        list.add(line("数据模式", LauncherEnv.isPortable() ? "便携模式（程序目录内）" : "标准模式（用户目录）"));
        return list;
    }

    private ComponentList memoryList(LauncherContext context) {
        ComponentList list = new ComponentList("内存规划");
        list.add(line("推荐堆上限", context.recommendedMaxHeapMb() + " MiB"));
        list.add(line("推荐堆初值", context.recommendedMinHeapMb() + " MiB"));
        list.add(line("当前生效参数", context.memoryArgumentsPreview()));

        LineComponent bar = new LineComponent("物理内存占用规划",
                "堆上限占物理内存的比例，超过 70% 时 Minecraft 容易出现长时间 GC");
        bar.setTrailing(memoryBar(context));
        list.add(bar);
        return list;
    }

    private Node memoryBar(LauncherContext context) {
        double physical = context.systemInfo().physicalMemoryMb();
        double allocated = context.effectiveMaxHeapMb();
        double ratio = physical <= 0 ? 0.0d : Math.min(1.0d, allocated / physical);
        ProgressBar bar = new ProgressBar(ratio);
        bar.getStyleClass().add("memory-bar");
        bar.setPrefWidth(180.0d);
        bar.setMaxWidth(180.0d);
        return bar;
    }

    private ComponentList quickAccessList() {
        ComponentList list = new ComponentList("快速入口");
        list.add(directoryLine("数据目录", LauncherEnv.home()));
        list.add(directoryLine("实例目录", LauncherEnv.instancesDir()));
        list.add(directoryLine("日志目录", LauncherEnv.logsDir()));
        LineComponent settings = new LineComponent("启动器设置", "内存分配、Java 环境与数据目录偏好");
        Button open = new Button("打开设置");
        open.getStyleClass().add("flat-button");
        open.setOnAction(event -> Controllers.navigate(Controllers.getSettingsPage()));
        settings.setTrailing(open);
        list.add(settings);
        return list;
    }

    private LineComponent directoryLine(String title, java.nio.file.Path path) {
        LineComponent line = new LineComponent(title, path.toString());
        Button open = new Button("打开");
        open.getStyleClass().add("flat-button");
        open.setOnAction(event -> {
            boolean opened = ShellOpen.openDirectory(path);
            if (!opened) {
                Controllers.toast("无法打开目录：" + path);
            }
        });
        line.setTrailing(open);
        return line;
    }

    private static LineComponent line(String title, String subtitle) {
        return new LineComponent(title, subtitle);
    }

    // ------------------------------------------------------------------ 启动按钮

    private HBox createLaunchPane() {
        Label main = new Label("启动游戏");
        main.getStyleClass().add("label");
        Label sub = new Label("未选择实例");
        sub.getStyleClass().add("sub-label");

        VBox graphic = new VBox(1.0d, main, sub);
        graphic.setAlignment(Pos.CENTER);
        main.setStyle("-fx-font-size: 16px;");
        sub.setStyle("-fx-font-size: 11px;");

        Button launchButton = new Button();
        launchButton.getStyleClass().add("launch-button");
        launchButton.setGraphic(graphic);
        launchButton.setDefaultButton(true);
        launchButton.setOnAction(event -> onLaunchWithoutInstance());

        Button menuButton = new Button();
        menuButton.getStyleClass().add("menu-button");
        menuButton.setGraphic(Svg.ARROW_DROP_UP.createIcon(26));
        menuButton.setOnAction(event -> Controllers.navigate(Controllers.getInstancesPage()));

        HBox pane = new HBox(launchButton, menuButton);
        pane.getStyleClass().add("launch-pane");
        pane.setAlignment(Pos.CENTER);
        return pane;
    }

    private void onLaunchWithoutInstance() {
        Controllers.toast("尚未创建游戏实例，请先在「实例管理」中新建实例");
        Controllers.navigate(Controllers.getInstancesPage());
    }
}
