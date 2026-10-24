package org.xycraft.launcher.util;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 打开外部资源（文件管理器目录、浏览器链接）的薄封装。
 *
 * <p>Windows 优先调用 {@code explorer.exe}，避免 {@link Desktop} 在无关联程序时的静默失败。
 */
public final class ShellOpen {

    private ShellOpen() {
    }

    /**
     * 在系统文件管理器中打开目录，目录不存在时先创建。
     *
     * @return 是否成功唤起
     */
    public static boolean openDirectory(Path directory) {
        if (directory == null) {
            return false;
        }
        Path absolute = directory.toAbsolutePath().normalize();
        try {
            Files.createDirectories(absolute);
        } catch (IOException e) {
            return false;
        }
        if (isWindows()) {
            try {
                new ProcessBuilder("explorer.exe", absolute.toString()).start();
                return true;
            } catch (IOException ignored) {
                // 精简系统可能缺少 explorer，继续尝试 Desktop。
            }
        }
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
            return false;
        }
        try {
            Desktop.getDesktop().open(absolute.toFile());
            return true;
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            return false;
        }
    }

    /**
     * 使用系统默认浏览器打开链接。
     *
     * @return 是否成功唤起
     */
    public static boolean openUrl(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            return false;
        }
        try {
            Desktop.getDesktop().browse(uri);
            return true;
        } catch (IOException | UnsupportedOperationException | SecurityException e) {
            return false;
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}
