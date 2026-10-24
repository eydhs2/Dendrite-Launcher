package org.xycraft.launcher;

import javafx.application.Application;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xycraft.launcher.core.LauncherEnv;
import org.xycraft.launcher.core.RenderHints;

/**
 * 进程入口。
 *
 * <p>本类刻意不继承 {@link Application}：这样在类路径（非模块路径）模式下也能安全启动 JavaFX，
 * 同时允许在 JavaFX 工具包初始化之前完成日志目录、渲染参数、崩溃兜底与数据目录准备。
 */
public final class LauncherMain {

    private LauncherMain() {
    }

    public static void main(String[] args) {
        // 1) 准备运行环境（必须先于任何 LoggerFactory 调用，logback 依此定位日志目录）
        LauncherEnv.prepare();

        Logger logger = LoggerFactory.getLogger(LauncherMain.class);
        logger.info("========== {} {} 启动 ==========", LauncherEnv.APP_NAME, LauncherEnv.APP_VERSION);
        logger.info("数据目录: {}（便携模式: {}）", LauncherEnv.home(), LauncherEnv.isPortable());
        logger.info("运行环境: Java {} / {}", System.getProperty("java.version"), System.getProperty("java.home"));

        // 2) 渲染参数：必须在 JavaFX 工具包启动前写入系统属性（策略参考 HMCL Controllers.initialize）
        RenderHints.apply(logger);

        // 3) 安装进程级兜底：任何未捕获异常都不会让用户只看到「窗口消失」
        Thread.setDefaultUncaughtExceptionHandler(new FatalErrorHandler(logger));

        // 4) 交给 JavaFX
        Application.launch(XYCraftApplication.class, args);
    }
}
