package org.xycraft.launcher;

import javafx.application.Application;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xycraft.launcher.core.LauncherContext;
import org.xycraft.launcher.core.LauncherEnv;
import org.xycraft.launcher.ui.Controllers;
import org.xycraft.launcher.ui.decorator.Decorator;

/**
 * JavaFX 应用入口：组装共享上下文、自绘窗口装饰器与根页面。
 *
 * <p>窗口结构完全对标 HMCL：{@code Decorator}（自绘边框 + 标题栏 + 导航 + Toast）
 * 承载 {@code RootPage}（侧边栏 + 启动页）。
 */
public final class XYCraftApplication extends Application {

    private static final Logger LOG = LoggerFactory.getLogger(XYCraftApplication.class);

    private static final double WINDOW_WIDTH = 1180.0d;
    private static final double WINDOW_HEIGHT = 762.0d;

    @Override
    public void start(Stage stage) {
        LauncherContext context = LauncherContext.bootstrap();
        Controllers.setContext(context);

        Decorator decorator = new Decorator(stage, WINDOW_WIDTH, WINDOW_HEIGHT);
        Controllers.setDecorator(decorator);

        stage.setTitle(LauncherEnv.APP_NAME + " " + LauncherEnv.APP_VERSION);
        decorator.setHome(Controllers.getRootPage());
        decorator.show();

        LOG.info("主窗口已就绪，数据目录: {}，推荐堆上限: {} MiB",
                LauncherEnv.home(), context.recommendedMaxHeapMb());
    }
}
