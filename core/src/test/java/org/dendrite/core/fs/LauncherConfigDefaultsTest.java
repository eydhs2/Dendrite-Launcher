package org.dendrite.core.fs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「新实例默认值」的离线回归。
 *
 * <p>守的是四件事：
 * <ol>
 *   <li>没配置时给出可用的缺省值，而不是 0 MB 内存 / 0×0 窗口；</li>
 *   <li>越界值收敛到合法区间（手写 config.json 写错也不该让实例起不来）；</li>
 *   <li>存进配置后能原样读回（设置页"看着保存成功但没存"是最常见的假成功）；</li>
 *   <li>额外参数要去掉空行与首尾空白，否则启动命令里会出现空参数。</li>
 * </ol>
 */
class LauncherConfigDefaultsTest {

    @Test
    void unsetDefaultsAreUsable() {
        LauncherConfig.InstanceDefaults defaults = LauncherConfig.defaults().instanceDefaults();
        assertEquals(LauncherConfig.FALLBACK_MAX_MEMORY_MB, defaults.maxMemoryMb());
        assertTrue(defaults.isolated(), "默认独立目录：多实例互不干扰");
        assertEquals(LauncherConfig.FALLBACK_WINDOW_WIDTH, defaults.windowWidth());
        assertEquals(LauncherConfig.FALLBACK_WINDOW_HEIGHT, defaults.windowHeight());
        assertTrue(defaults.extraJvmArgs().isEmpty());
        assertTrue(defaults.extraGameArgs().isEmpty());
    }

    @Test
    void outOfRangeValuesAreClamped() {
        LauncherConfig config = LauncherConfig.defaults();
        config.applyInstanceDefaults(new LauncherConfig.InstanceDefaults(
                10, true, 10, 99999, List.of(), List.of()));
        LauncherConfig.InstanceDefaults defaults = config.instanceDefaults();
        assertEquals(LauncherConfig.MIN_MEMORY_MB, defaults.maxMemoryMb(), "10 MB 必须被抬到下限");
        assertEquals(LauncherConfig.MIN_WINDOW_SIDE, defaults.windowWidth());
        assertEquals(LauncherConfig.MAX_WINDOW_SIDE, defaults.windowHeight(), "超大窗口要收到上限");
    }

    @Test
    void sharedIsolationSurvivesRoundTrip() throws Exception {
        LauncherConfig config = LauncherConfig.defaults();
        config.applyInstanceDefaults(new LauncherConfig.InstanceDefaults(
                8192, false, 1280, 720, List.of(), List.of()));
        assertFalse(config.instanceDefaults().isolated());
        assertEquals(8192, config.instanceDefaults().maxMemoryMb());
        assertEquals(1280, config.instanceDefaults().windowWidth());
    }

    @Test
    void defaultsPersistToDiskAndReload(@TempDir Path configDir) throws Exception {
        LauncherConfig config = LauncherConfig.defaults();
        config.applyInstanceDefaults(new LauncherConfig.InstanceDefaults(
                6144, false, 1600, 900,
                List.of("-XX:+UseG1GC", "  -Xss1M  ", "   "),
                List.of("--width", "1920")));
        config.save(configDir);

        LauncherConfig reloaded = LauncherConfig.load(configDir);
        LauncherConfig.InstanceDefaults defaults = reloaded.instanceDefaults();
        assertEquals(6144, defaults.maxMemoryMb());
        assertFalse(defaults.isolated());
        assertEquals(1600, defaults.windowWidth());
        assertEquals(900, defaults.windowHeight());
        // 空行被丢掉、首尾空白被裁掉，顺序保持
        assertEquals(List.of("-XX:+UseG1GC", "-Xss1M"), defaults.extraJvmArgs());
        assertEquals(List.of("--width", "1920"), defaults.extraGameArgs());
    }

    @Test
    void tooManyArgumentsIsRejected() {
        LauncherConfig config = LauncherConfig.defaults();
        List<String> tooMany = java.util.Collections.nCopies(201, "-Dx=1");
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> config.applyInstanceDefaults(new LauncherConfig.InstanceDefaults(
                        2048, true, 854, 480, tooMany, List.of())));
        assertTrue(failure.getMessage().contains("上限"), failure.getMessage());
    }
}
