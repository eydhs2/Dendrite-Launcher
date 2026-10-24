package org.xycraft.launcher.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

/**
 * 启动器全局运行环境：应用元数据与数据目录解析。
 *
 * <p>目录解析优先级：
 * <ol>
 *     <li>系统属性 {@code -Dxycraft.home=...}（测试与高级用户覆盖）；</li>
 *     <li>便携模式：工作目录/程序目录存在 {@code portable.txt} 时使用 {@code <dir>/xycraft-data}；</li>
 *     <li>Windows：{@code %APPDATA%/XYCraftLauncher}；macOS：{@code ~/Library/Application Support/XYCraftLauncher}；
 *         其余平台：{@code ~/.xycraft}。</li>
 * </ol>
 */
public final class LauncherEnv {

    public static final String APP_NAME = "XYCraft Launcher";
    public static final String APP_VERSION = "0.1.0-alpha";
    public static final String APP_ID = "xycraft-launcher";

    /** 覆盖数据根目录的系统属性名。 */
    public static final String HOME_PROPERTY = "xycraft.home";
    /** 供日志框架（logback）读取的日志目录系统属性名。 */
    public static final String LOGS_PROPERTY = "xycraft.logs";

    private static final String PORTABLE_MARKER = "portable.txt";

    private static final boolean PORTABLE;
    private static final Path HOME;

    static {
        PORTABLE = detectPortable();
        HOME = resolveHome();
    }

    private LauncherEnv() {
    }

    /** 数据根目录。 */
    public static Path home() {
        return HOME;
    }

    /** 是否处于便携模式。 */
    public static boolean isPortable() {
        return PORTABLE;
    }

    public static Path logsDir() {
        return HOME.resolve("logs");
    }

    public static Path instancesDir() {
        return HOME.resolve("instances");
    }

    public static Path assetsDir() {
        return HOME.resolve("assets");
    }

    public static Path librariesDir() {
        return HOME.resolve("libraries");
    }

    public static Path versionsDir() {
        return HOME.resolve("versions");
    }

    public static Path cacheDir() {
        return HOME.resolve("cache");
    }

    /** 离线急救包目录（模块 4 在首次启动时初始化其内部结构）。 */
    public static Path rescuePackDir() {
        return HOME.resolve(".rescue_pack");
    }

    public static Path settingsFile() {
        return HOME.resolve("settings.json");
    }

    public static Path accountsFile() {
        return HOME.resolve("accounts.json");
    }

    /**
     * 初始化运行期系统属性（日志目录等）并确保各级数据目录存在。
     */
    public static void prepare() {
        System.setProperty(LOGS_PROPERTY, logsDir().toString());
        ensureDirectories();
    }

    /**
     * 创建数据目录骨架，缺失时自动补齐。
     *
     * @throws IllegalStateException 目录无法创建时抛出
     */
    public static void ensureDirectories() {
        Path[] directories = {
                HOME, logsDir(), instancesDir(), assetsDir(), librariesDir(),
                versionsDir(), cacheDir(), rescuePackDir()
        };
        for (Path directory : directories) {
            try {
                Files.createDirectories(directory);
            } catch (IOException e) {
                throw new IllegalStateException("无法创建启动器数据目录: " + directory, e);
            }
        }
    }

    private static boolean detectPortable() {
        Path workingDirectory = Paths.get("").toAbsolutePath().normalize();
        if (Files.isRegularFile(workingDirectory.resolve(PORTABLE_MARKER))) {
            return true;
        }
        Path programDirectory = programDirectory();
        return programDirectory != null && Files.isRegularFile(programDirectory.resolve(PORTABLE_MARKER));
    }

    private static Path programDirectory() {
        try {
            var source = LauncherEnv.class.getProtectionDomain().getCodeSource();
            if (source == null || source.getLocation() == null) {
                return null;
            }
            Path location = Paths.get(source.getLocation().toURI());
            if (Files.isDirectory(location)) {
                return location.toAbsolutePath().normalize();
            }
            Path parent = location.getParent();
            return parent == null ? null : parent.toAbsolutePath().normalize();
        } catch (RuntimeException | java.net.URISyntaxException e) {
            return null;
        }
    }

    private static Path resolveHome() {
        String override = System.getProperty(HOME_PROPERTY);
        if (override != null && !override.isBlank()) {
            return Paths.get(override).toAbsolutePath().normalize();
        }
        if (PORTABLE) {
            Path programDirectory = programDirectory();
            Path base = programDirectory != null ? programDirectory : Paths.get("").toAbsolutePath();
            return base.resolve("xycraft-data").normalize();
        }
        String osName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (osName.contains("win")) {
            String appData = System.getenv("APPDATA");
            if (appData != null && !appData.isBlank()) {
                return Paths.get(appData, "XYCraftLauncher").toAbsolutePath().normalize();
            }
        }
        if (osName.contains("mac")) {
            return Paths.get(System.getProperty("user.home"), "Library", "Application Support", "XYCraftLauncher")
                    .toAbsolutePath().normalize();
        }
        return Paths.get(System.getProperty("user.home"), ".xycraft").toAbsolutePath().normalize();
    }
}
