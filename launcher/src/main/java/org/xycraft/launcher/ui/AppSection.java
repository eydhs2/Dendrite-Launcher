package org.xycraft.launcher.ui;

import org.xycraft.launcher.core.LauncherContext;
import org.xycraft.launcher.ui.page.HomePage;
import org.xycraft.launcher.ui.page.LauncherPage;
import org.xycraft.launcher.ui.page.SettingsPage;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import javafx.scene.Node;

/**
 * 侧边栏导航项定义。
 *
 * <p>后续模块（实例、下载、账号、崩溃分析）只需在 {@link #defaults()} 中追加条目，
 * 界面外壳无需改动。
 *
 * @param id            稳定标识，用于导航与持久化
 * @param title         侧边栏与内容区标题
 * @param subtitle      内容区副标题
 * @param icon          图标工厂
 * @param pageFactory   页面构造器（延迟创建，切换时才实例化）
 */
public record AppSection(String id,
                         String title,
                         String subtitle,
                         Supplier<Node> icon,
                         BiFunction<LauncherContext, LauncherShell, LauncherPage> pageFactory) {

    /** 当前已实现的导航项，按展示顺序返回。 */
    public static List<AppSection> defaults() {
        return List.of(
                new AppSection("home", "首页", "运行环境概览与快速入口", Icons::home, HomePage::new),
                new AppSection("settings", "设置", "内存分配、Java 环境与数据目录", Icons::settings, SettingsPage::new)
        );
    }
}
