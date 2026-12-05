package org.dendrite.core.launch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Properties;

/**
 * 启动器署名。
 *
 * <p>「署名」指写进游戏 JVM 的**身份标识**，让游戏进程、日志、崩溃报告都能看出
 * 是哪个启动器、哪个版本拉起的。这在排查玩家问题时非常关键：
 * 没有署名的崩溃日志无法区分是官方启动器、第三方启动器还是手动 java -jar 造成的。
 *
 * <p>版本号来自 Gradle 生成的 {@code build-info.properties}（唯一来源），
 * 不在 Java 里硬编码。
 */
public final class LauncherBrand {

    private static final Logger LOG = LoggerFactory.getLogger(LauncherBrand.class);

    /** 人类可读名称。 */
    public static final String NAME = "Dendrite Launcher";

    /** 机器标识（配置目录、环境变量前缀等都用它）。 */
    public static final String ID = "dendrite-launcher";

    /** 项目主页（写进 JVM 参数，便于从进程列表反查到项目）。 */
    public static final String URL = "https://github.com/dendrite-launcher/dendrite-launcher";

    /** 从构建信息读取的版本号；读不到时退化为 unknown（不阻断启动）。 */
    public static final String VERSION = loadVersion();

    /**
     * 署名指纹：由 名称+版本+机器标识 派生，稳定且可短展示。
     * 用途是让一份崩溃日志能唯一对应到一个构建，而不是加密用途。
     */
    public static final String SIGNATURE = computeSignature();

    private LauncherBrand() {
    }

    private static String loadVersion() {
        Properties properties = new Properties();
        try (InputStream in = LauncherBrand.class.getClassLoader()
                .getResourceAsStream("build-info.properties")) {
            if (in == null) {
                LOG.warn("未找到 build-info.properties，版本号退化为 unknown");
                return "unknown";
            }
            properties.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
            String version = properties.getProperty("version", "").trim();
            return version.isEmpty() ? "unknown" : version;
        } catch (IOException e) {
            LOG.warn("读取 build-info.properties 失败：{}", e.toString());
            return "unknown";
        }
    }

    private static String computeSignature() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(
                    (ID + "|" + NAME + "|" + VERSION).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 8);
        } catch (NoSuchAlgorithmException e) {
            return "unknown";
        }
    }

    /** 署名的一行摘要，用于日志与崩溃报告页脚。 */
    public static String describe() {
        return NAME + " " + VERSION + " [" + SIGNATURE + "]";
    }
}
