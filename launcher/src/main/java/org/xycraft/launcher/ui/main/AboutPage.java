/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/main/AboutPage.java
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
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import org.xycraft.launcher.core.LauncherContext;
import org.xycraft.launcher.core.LauncherEnv;
import org.xycraft.launcher.ui.Controllers;
import org.xycraft.launcher.ui.DecoratorPage;
import org.xycraft.launcher.ui.construct.ComponentList;
import org.xycraft.launcher.ui.construct.HintPane;
import org.xycraft.launcher.ui.construct.LineComponent;
import org.xycraft.launcher.util.ShellOpen;

/**
 * 关于页：版本、协议与运行环境，对标 HMCL 的 {@code main/AboutPage}。
 */
public final class AboutPage extends StackPane implements DecoratorPage {

    private static final String LICENSE_URL = "https://www.gnu.org/licenses/agpl-3.0.txt";
    private static final String HMCL_URL = "https://github.com/HMCL-dev/HMCL";

    public AboutPage() {
        setPadding(new Insets(20));

        VBox content = new VBox(14.0d,
                identityCard(),
                attributionCard(),
                environmentCard(),
                licenseHint(),
                links());
        content.setFillWidth(true);

        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("page-scroll");

        getChildren().setAll(scroll);
    }

    @Override
    public Region root() {
        return this;
    }

    @Override
    public String title() {
        return "关于";
    }

    private Node identityCard() {
        Label mark = new Label("XY");
        mark.getStyleClass().add("instance-icon-label");
        StackPane logo = new StackPane(mark);
        logo.getStyleClass().add("instance-icon");
        logo.setMinSize(52, 52);
        logo.setPrefSize(52, 52);
        logo.setMaxSize(52, 52);

        Label name = new Label(LauncherEnv.APP_NAME);
        name.getStyleClass().add("title-label");
        name.setStyle("-fx-font-size: 16px; -fx-font-weight: bold;");
        Label version = new Label("版本 " + LauncherEnv.APP_VERSION + " · 面向开发者与玩家的双用启动器");
        version.getStyleClass().add("subtitle-label");

        VBox texts = new VBox(2.0d, name, version);
        texts.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(texts, Priority.ALWAYS);

        HBox row = new HBox(14.0d, logo, texts);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("card");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        return new VBox(10.0d, row, spacer);
    }

    /**
     * 开源致谢卡片：显式声明 UI 设计参考并移植自 HMCL，并给出可验证的溯源入口。
     */
    private Node attributionCard() {
        ComponentList list = new ComponentList("开源致谢 / UI 设计来源");

        LineComponent source = new LineComponent("Hello Minecraft! Launcher (HMCL)",
                "Copyright © 2020-2026 huangyuhui and contributors · GNU GPL v3");
        Button openHmcl = new Button("项目主页");
        openHmcl.getStyleClass().add("flat-button");
        openHmcl.setOnAction(event -> openExternal(HMCL_URL));
        source.setTrailing(openHmcl);

        LineComponent scope = new LineComponent("本项目移植范围",
                "自绘窗口装饰、侧边导航、设置行组件、页面过渡动画、monet 主题色板与 root.css 组件样式");
        LineComponent declare = new LineComponent("许可证兼容性",
                "本项目以 AGPL v3 发布；AGPLv3 §13 允许与 GPLv3 代码组合，派生部分继续受 GPLv3 约束");

        return list.addAll(source, scope, declare);
    }

    private Node environmentCard() {
        LauncherContext context = Controllers.getContext();
        ComponentList list = new ComponentList("运行环境");
        list.add(new LineComponent("操作系统", context.systemInfo().osDisplayName()));
        list.add(new LineComponent("处理器", context.systemInfo().cpuCount() + " 线程"));
        list.add(new LineComponent("物理内存", context.systemInfo().physicalMemoryDisplay()));
        list.add(new LineComponent("Java 运行时",
                context.systemInfo().javaVersion() + "（" + context.systemInfo().javaVendor() + "）"));
        list.add(new LineComponent("Java 路径", context.systemInfo().javaHome()));
        list.add(new LineComponent("数据目录", LauncherEnv.home().toString()));
        return list;
    }

    private Node licenseHint() {
        return new HintPane(HintPane.Type.INFO,
                "XYCraft Launcher 以 GNU Affero 通用公共许可证 v3.0 发布。界面布局、组件结构与主题色板"
                        + "在设计阶段参考并移植自 HMCL（GPL v3），移植清单与许可证说明见程序目录下的 NOTICE 文件。");
    }

    private void openExternal(String url) {
        if (!ShellOpen.openUrl(url)) {
            Controllers.toast("无法打开浏览器：" + url);
        }
    }

    private Node links() {
        Button license = new Button("查看 AGPL v3 全文");
        license.setOnAction(event -> {
            if (!ShellOpen.openUrl(LICENSE_URL)) {
                Controllers.toast("无法打开浏览器，许可证文件已随程序发布（LICENSE）");
            }
        });

        Button notice = new Button("本地 NOTICE（移植清单）");
        notice.getStyleClass().add("flat-button");
        notice.setOnAction(event -> {
            java.nio.file.Path noticeFile = java.nio.file.Paths.get("NOTICE").toAbsolutePath();
            if (java.nio.file.Files.isRegularFile(noticeFile)) {
                if (!ShellOpen.openDirectory(noticeFile.getParent())) {
                    Controllers.toast("无法打开目录：" + noticeFile.getParent());
                }
            } else {
                Controllers.toast("NOTICE 位于源码仓库根目录，发行包中随 LICENSE 一并分发");
            }
        });

        Button hmcl = new Button("HMCL 项目主页");
        hmcl.getStyleClass().add("flat-button");
        hmcl.setOnAction(event -> openExternal(HMCL_URL));

        HBox row = new HBox(10.0d, license, notice, hmcl);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(2));
        return row;
    }
}
