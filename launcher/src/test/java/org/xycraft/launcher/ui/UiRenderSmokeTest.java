package org.xycraft.launcher.ui;

import javafx.application.Platform;
import javafx.scene.Scene;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.xycraft.launcher.core.LauncherContext;
import org.xycraft.launcher.ui.main.AboutPage;
import org.xycraft.launcher.ui.main.InstancesPage;
import org.xycraft.launcher.ui.main.MainPage;
import org.xycraft.launcher.ui.main.SettingsPage;
import org.xycraft.launcher.ui.theme.Themes;

import java.awt.GraphicsEnvironment;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * 界面渲染冒烟测试：在 JavaFX 线程上把各页面挂进 Scene 并完整走一遍 CSS 应用与布局。
 *
 * <p>目的不是断言像素，而是保证：主题样式表可加载、页面构建不抛异常、
 * 布局结果非零（防止后续模块改动把页面做成 0 尺寸）。
 * 无图形环境时自动跳过。
 */
class UiRenderSmokeTest {

    private static final double WIDTH = 1180.0d;
    private static final double HEIGHT = 762.0d;

    private static boolean toolkitStarted;

    @BeforeAll
    static void startToolkit() throws InterruptedException {
        assumeFalse(GraphicsEnvironment.isHeadless(), "无图形环境，跳过 UI 渲染测试");
        CountDownLatch latch = new CountDownLatch(1);
        Platform.startup(latch::countDown);
        toolkitStarted = latch.await(30, TimeUnit.SECONDS);
        assertTrue(toolkitStarted, "JavaFX 工具包启动超时");
    }

    @AfterAll
    static void stopToolkit() {
        if (toolkitStarted) {
            Platform.exit();
        }
    }

    @Test
    @DisplayName("首页 / 设置 / 实例管理 / 关于 均能完成 CSS 与布局")
    void pagesLayoutWithoutErrors() throws Exception {
        LauncherContext context = LauncherContext.bootstrap();
        Controllers.setContext(context);

        List<String> problems = new ArrayList<>();
        runOnFxThread(() -> {
            render("MainPage", new MainPage(), problems);
            render("SettingsPage", new SettingsPage(), problems);
            render("InstancesPage", new InstancesPage(), problems);
            render("AboutPage", new AboutPage(), problems);
        });

        assertTrue(problems.isEmpty(), () -> "页面布局异常: " + String.join("; ", problems));
    }

    private static void render(String name, javafx.scene.layout.Region root,
                               List<String> problems) {
        try {
            Scene scene = new Scene(root, WIDTH, HEIGHT);
            Themes.apply(scene);
            root.applyCss();
            root.layout();
            if (root.getWidth() <= 0 || root.getHeight() <= 0) {
                problems.add(name + " 布局尺寸为 0（" + root.getWidth() + "x" + root.getHeight() + "）");
            }
            assertNotNull(scene.getStylesheets().isEmpty() ? null : scene.getStylesheets());
            if (scene.getStylesheets().isEmpty()) {
                problems.add(name + " 未加载任何样式表");
            }
        } catch (RuntimeException e) {
            problems.add(name + " 构建/布局抛出 " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static void runOnFxThread(Runnable action) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Platform.runLater(() -> {
            try {
                action.run();
            } catch (Throwable t) {
                failure.set(t);
            } finally {
                latch.countDown();
            }
        });
        assertTrue(latch.await(30, TimeUnit.SECONDS), "JavaFX 线程任务超时");
        Throwable error = failure.get();
        if (error != null) {
            throw new IllegalStateException("JavaFX 线程任务失败", error);
        }
    }
}
