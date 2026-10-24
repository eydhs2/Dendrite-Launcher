/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/Controllers.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui;

import org.xycraft.launcher.core.LauncherContext;
import org.xycraft.launcher.ui.decorator.Decorator;
import org.xycraft.launcher.ui.decorator.RootPage;
import org.xycraft.launcher.ui.main.AboutPage;
import org.xycraft.launcher.ui.main.InstancesPage;
import org.xycraft.launcher.ui.main.SettingsPage;

/**
 * 全局控制器，对标 HMCL 的 {@code ui/Controllers}：
 * 页面单例、页面跳转、Toast 与共享上下文都从这里取，各页面之间不直接互相引用。
 */
public final class Controllers {

    private static Decorator decorator;
    private static LauncherContext context;

    private static RootPage rootPage;
    private static InstancesPage instancesPage;
    private static SettingsPage settingsPage;
    private static AboutPage aboutPage;

    private Controllers() {
    }

    /** 由 {@code XYCraftApplication} 在启动时注入运行上下文。 */
    public static void setContext(LauncherContext launcherContext) {
        context = launcherContext;
    }

    public static LauncherContext getContext() {
        if (context == null) {
            throw new IllegalStateException("启动上下文尚未初始化");
        }
        return context;
    }

    /** 由窗口装饰器在初始化时注册自身。 */
    public static void setDecorator(Decorator instance) {
        decorator = instance;
    }

    public static Decorator getDecorator() {
        if (decorator == null) {
            throw new IllegalStateException("窗口装饰器尚未初始化");
        }
        return decorator;
    }

    public static RootPage getRootPage() {
        if (rootPage == null) {
            rootPage = new RootPage();
        }
        return rootPage;
    }

    public static InstancesPage getInstancesPage() {
        if (instancesPage == null) {
            instancesPage = new InstancesPage();
        }
        return instancesPage;
    }

    public static SettingsPage getSettingsPage() {
        if (settingsPage == null) {
            settingsPage = new SettingsPage();
        }
        return settingsPage;
    }

    public static AboutPage getAboutPage() {
        if (aboutPage == null) {
            aboutPage = new AboutPage();
        }
        return aboutPage;
    }

    /** 跳转到指定页面（带过渡动画并刷新标题栏）。 */
    public static void navigate(DecoratorPage page) {
        getDecorator().navigate(page);
    }

    /** 顶部提示条。 */
    public static void toast(String message) {
        getDecorator().showToast(message);
    }
}
