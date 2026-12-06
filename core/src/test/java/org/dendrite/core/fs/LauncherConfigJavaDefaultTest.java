package org.dendrite.core.fs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「全局默认 Java」的持久化回归。
 *
 * <p>这个字段是 M3「设置 → Java → 默认 Java 下拉」的唯一事实来源，所以必须证明：
 * <ol>
 *   <li>没配置时是空串（= 自动选择），不是 null 泄漏出去；</li>
 *   <li>设置后能原样写进 {@code config.json} 并读回（"看着保存成功、重启就丢"是最常见的假成功）；</li>
 *   <li>清空后读回仍然是空串（恢复自动选择在重启后也成立）；</li>
 *   <li>旧版 config.json 没有该字段时按"未设置"处理，不能整个配置读取失败。</li>
 * </ol>
 */
class LauncherConfigJavaDefaultTest {

    private static final String JAVA = "C:\\Program Files\\Java\\jdk-21\\bin\\java.exe";

    @Test
    void unsetDefaultJavaIsEmptyString() {
        LauncherConfig config = LauncherConfig.defaults();
        assertEquals("", config.defaultJavaPath(), "未设置必须返回空串，调用方据此走自动选择");
    }

    @Test
    void setDefaultJavaPersistsAcrossReload(@TempDir Path configDir) throws Exception {
        LauncherConfig config = LauncherConfig.defaults();
        config.applyInstanceDefaults(new LauncherConfig.InstanceDefaults(
                6144, true, 1600, 900, List.of("-XX:+UseG1GC"), List.of()));
        config.setDefaultJavaPath("  " + JAVA + "  ");
        config.save(configDir);

        // 落盘的 JSON 里要有这个字段（而不是只存在于内存对象里）
        String json = Files.readString(configDir.resolve("config.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"defaultJavaPath\""), "config.json 必须真的写入 defaultJavaPath：" + json);
        assertFalse(json.contains("  " + JAVA), "首尾空白要裁掉再存");

        LauncherConfig reloaded = LauncherConfig.load(configDir);
        assertEquals(JAVA, reloaded.defaultJavaPath());
        // 同一份配置文件里的其它默认值不能被这件事带坏
        assertEquals(6144, reloaded.instanceDefaults().maxMemoryMb());
        assertTrue(reloaded.instanceDefaults().isolated());
    }

    @Test
    void clearDefaultJavaPersistsAsUnset(@TempDir Path configDir) throws Exception {
        LauncherConfig config = LauncherConfig.defaults();
        config.setDefaultJavaPath(JAVA);
        config.save(configDir);
        assertEquals(JAVA, LauncherConfig.load(configDir).defaultJavaPath());

        // 显式清空 → 落盘 → 读回仍是空（下次启动走自动选择）
        LauncherConfig reloaded = LauncherConfig.load(configDir);
        reloaded.clearDefaultJavaPath();
        reloaded.save(configDir);
        assertEquals("", LauncherConfig.load(configDir).defaultJavaPath());
    }

    @Test
    void blankValueMeansClear() {
        LauncherConfig config = LauncherConfig.defaults();
        config.setDefaultJavaPath(JAVA);
        assertEquals(JAVA, config.defaultJavaPath());
        config.setDefaultJavaPath("   ");
        assertEquals("", config.defaultJavaPath(), "空白等价于清除，避免把「只有空格的 Java 路径」存进配置");
    }

    @Test
    void legacyConfigWithoutFieldIsTreatedAsUnset(@TempDir Path configDir) throws Exception {
        // 旧版本写出的 config.json：没有 defaultJavaPath 字段
        Files.createDirectories(configDir);
        Files.writeString(configDir.resolve("config.json"),
                "{\"defaultMaxMemoryMb\": 4096, \"defaultIsolation\": \"shared\"}",
                StandardCharsets.UTF_8);

        LauncherConfig loaded = LauncherConfig.load(configDir);
        assertEquals("", loaded.defaultJavaPath(), "缺字段 = 未设置，而不是读取失败");
        assertEquals(4096, loaded.instanceDefaults().maxMemoryMb(), "其它字段照常读取");
    }
}
