package org.xycraft.launcher;

import javafx.application.Application;
import javafx.scene.Scene;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xycraft.launcher.core.LauncherContext;
import org.xycraft.launcher.core.LauncherEnv;
import org.xycraft.launcher.ui.MainShell;

import java.net.URL;

/**
 * JavaFX 应用入口：组装共享上下文、主窗口外壳与主题样式表。
 */
public final class XYCraftApplication extends Application {

    private static final Logger LOG = LoggerFactory.getLogger(XYCraftApplication.class);

    private static final String STYLESHEET = "/assets/css/app.css";
    private static final double WINDOW_WIDTH = 1180.0d;
    private static final double WINDOW_HEIGHT = 762.0d;

    @Override
    public void start(Stage stage) {
        LauncherContext context = LauncherContext.bootstrap();
        MainShell shell = new MainShell(context);

        Scene scene = new Scene(shell, WINDOW_WIDTH, WINDOW_HEIGHT);
        scene.getStylesheets().add(stylesheetUrl());

        stage.setScene(scene);
        stage.setTitle(LauncherEnv.APP_NAME + " " + LauncherEnv.APP_VERSION);
        stage.setMinWidth(960.0d);
        stage.setMinHeight(620.0d);
        stage.show();

        LOG.info("主窗口已就绪，数据目录: {}，推荐堆上限: {} MiB",
                LauncherEnv.home(), context.recommendedMaxHeapMb());
    }

    private static String stylesheetUrl() {
        URL url = XYCraftApplication.class.getResource(STYLESHEET);
        if (url == null) {
            throw new IllegalStateException("缺少主题样式表资源: " + STYLESHEET);
        }
        return url.toExternalForm();
    }
}
