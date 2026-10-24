/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/main/RootPage.java、ui/decorator/DecoratorAnimatedPage.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.decorator;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import org.xycraft.launcher.core.LauncherContext;
import org.xycraft.launcher.core.LauncherEnv;
import org.xycraft.launcher.ui.Controllers;
import org.xycraft.launcher.ui.DecoratorPage;
import org.xycraft.launcher.ui.FXUtils;
import org.xycraft.launcher.ui.Svg;
import org.xycraft.launcher.ui.construct.AdvancedListBox;
import org.xycraft.launcher.ui.construct.AdvancedListItem;
import org.xycraft.launcher.ui.main.MainPage;

/**
 * 根页面：左侧导航抽屉 + 右侧启动页，对标 HMCL 的 {@code main/RootPage}。
 *
 * <p>侧边栏结构与 HMCL 一致：{@code ClassTitle} 分组标题 + {@code AdvancedListItem} 条目；
 * 首条是「当前实例」卡片，其余为导航入口，点击后整页切换（侧边栏随主页面一起退场，
 * 新页面标题栏自动出现返回按钮）。
 */
public final class RootPage extends BorderPane implements DecoratorPage {

    private static final double SIDEBAR_WIDTH = 200.0d;

    private final MainPage mainPage = new MainPage();
    private final AdvancedListBox sidebar = new AdvancedListBox();
    private final AdvancedListItem currentInstanceItem = new AdvancedListItem();
    private final HBox titleNode = new HBox(8.0d);

    public RootPage() {
        getStyleClass().add("root-page");

        buildTitleNode();
        buildSidebar();

        sidebar.getStyleClass().add("gray-background");
        FXUtils.setLimitWidth(sidebar, SIDEBAR_WIDTH);

        setLeft(sidebar);
        setCenter(mainPage);
    }

    private void buildTitleNode() {
        titleNode.setAlignment(Pos.CENTER_LEFT);
        titleNode.setPadding(new Insets(0, 0, 0, 2));
        Label label = new Label(LauncherEnv.APP_NAME);
        label.getStyleClass().add("jfx-decorator-title");
        titleNode.getChildren().setAll(Svg.PLAY.createIcon(16), label);
    }

    private void buildSidebar() {
        currentInstanceItem.setLeftIcon(Svg.GRID);
        currentInstanceItem.setTitle("当前实例");
        currentInstanceItem.setSubtitle("未选择实例");
        currentInstanceItem.setActive(true);
        currentInstanceItem.setOnAction(event -> Controllers.navigate(this));

        AdvancedListItem instancesItem = navigationItem("实例管理", "本地实例与版本隔离",
                Svg.FORMAT_LIST_BULLETED, () -> Controllers.navigate(Controllers.getInstancesPage()));
        AdvancedListItem settingsItem = navigationItem("设置", "内存、Java 与数据目录",
                Svg.SETTINGS, () -> Controllers.navigate(Controllers.getSettingsPage()));
        AdvancedListItem aboutItem = navigationItem("关于", "版本、协议与运行环境",
                Svg.INFO, () -> Controllers.navigate(Controllers.getAboutPage()));

        sidebar.startCategory("实例")
                .add(currentInstanceItem)
                .add(instancesItem)
                .startCategory("启动器")
                .add(settingsItem)
                .add(aboutItem);
    }

    private static AdvancedListItem navigationItem(String title, String subtitle, Svg icon, Runnable action) {
        AdvancedListItem item = new AdvancedListItem();
        item.getStyleClass().add("navigation-drawer-item");
        item.setTitle(title);
        item.setSubtitle(subtitle);
        item.setLeftIcon(icon);
        item.setOnAction(event -> action.run());
        return item;
    }

    /**
     * 更新侧边栏中「当前实例」的展示信息（模块 1 选定实例后调用）。
     */
    public void setCurrentInstance(String name, String subtitle) {
        currentInstanceItem.setTitle(name == null || name.isBlank() ? "当前实例" : name);
        currentInstanceItem.setSubtitle(subtitle == null || subtitle.isBlank() ? "未选择实例" : subtitle);
    }

    @Override
    public Region root() {
        return this;
    }

    @Override
    public Node titleNode() {
        return titleNode;
    }

    @Override
    public void refresh() {
        LauncherContext context = Controllers.getContext();
        currentInstanceItem.setActive(true);
        currentInstanceItem.setSubtitle(context.systemInfo().osDisplayName());
        mainPage.refresh();
    }
}
