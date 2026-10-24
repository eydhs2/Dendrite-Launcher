package org.xycraft.launcher;

import org.slf4j.Logger;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 进程级未捕获异常兜底。
 *
 * <p>职责：完整记录堆栈到启动器日志与独立崩溃文件，并用最原始的 Swing 弹窗告知用户，
 * 保证「JavaFX 自己崩掉」时信息依然可见。游戏进程崩溃后的完整诊断界面由崩溃分析模块承担。
 */
final class FatalErrorHandler implements Thread.UncaughtExceptionHandler {

    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final Logger logger;

    FatalErrorHandler(Logger logger) {
        this.logger = logger;
    }

    @Override
    public void uncaughtException(Thread thread, Throwable error) {
        StringWriter buffer = new StringWriter();
        error.printStackTrace(new PrintWriter(buffer));
        String stackTrace = buffer.toString();

        logger.error("线程 [{}] 抛出未捕获异常: {}", thread.getName(), describe(error), error);
        writeCrashFile(stackTrace);
        showFallbackDialog(describe(error), stackTrace);
    }

    private static String describe(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank()
                ? error.getClass().getName()
                : error.getClass().getName() + ": " + message;
    }

    private void writeCrashFile(String stackTrace) {
        try {
            Path directory = org.xycraft.launcher.core.LauncherEnv.home().resolve("crash-reports");
            Files.createDirectories(directory);
            Path file = directory.resolve("launcher-fatal-" + LocalDateTime.now().format(FILE_STAMP) + ".log");
            Files.writeString(file, stackTrace, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            logger.info("崩溃堆栈已写入: {}", file);
        } catch (Exception writeFailure) {
            logger.warn("崩溃堆栈落盘失败", writeFailure);
        }
    }

    private void showFallbackDialog(String summary, String stackTrace) {
        try {
            if (java.awt.GraphicsEnvironment.isHeadless()) {
                System.err.println(stackTrace);
                return;
            }
            javax.swing.SwingUtilities.invokeLater(() -> {
                javax.swing.JTextArea area = new javax.swing.JTextArea(stackTrace, 24, 100);
                area.setEditable(false);
                area.setFont(new java.awt.Font("Consolas", java.awt.Font.PLAIN, 12));
                javax.swing.JScrollPane scrollPane = new javax.swing.JScrollPane(area);
                javax.swing.JPanel panel = new javax.swing.JPanel(new java.awt.BorderLayout(0, 8));
                panel.add(new javax.swing.JLabel("启动器遭遇未捕获异常：" + summary), java.awt.BorderLayout.NORTH);
                panel.add(scrollPane, java.awt.BorderLayout.CENTER);
                javax.swing.JOptionPane.showMessageDialog(null, panel,
                        org.xycraft.launcher.core.LauncherEnv.APP_NAME + " 崩溃", javax.swing.JOptionPane.ERROR_MESSAGE);
            });
        } catch (Throwable uiFailure) {
            System.err.println(stackTrace);
        }
    }
}
