package org.dendrite.core.launch;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 署名（brand）与启动标记（mark）的测试。
 *
 * <p>这两样东西的价值在于**可追溯**：从一份崩溃日志或一条进程列表，
 * 能判断出是哪个启动器的哪个版本、哪一次启动拉起的游戏。
 */
class LauncherBrandTest {

    @Test
    void brandComesFromBuildInfo() {
        assertEquals("Dendrite Launcher", LauncherBrand.NAME);
        assertEquals("dendrite-launcher", LauncherBrand.ID);
        assertFalse(LauncherBrand.VERSION.isBlank());
        assertFalse(LauncherBrand.SIGNATURE.isBlank());
        assertEquals(16, LauncherBrand.SIGNATURE.length(), "签名取 SHA-256 前 8 字节 = 16 个十六进制字符");
    }

    @Test
    void brandVersionIsInjectedNotUnknown() {
        // build-info.properties 由 Gradle 的 generateBuildInfo 生成；
        // 如果退化成 unknown 说明构建接线断了
        assertFalse("unknown".equals(LauncherBrand.VERSION),
                "版本号应来自 build-info.properties，而不是退化值");
        assertTrue(LauncherBrand.describe().contains(LauncherBrand.VERSION));
    }

    @Test
    void markCarriesBrandAndSession() {
        LaunchMark mark = LaunchMark.create("1.20.1-Fabric", "1.20.1");
        List<String> properties = mark.jvmProperties();

        assertTrue(properties.contains("-D" + LaunchMark.PROP_BRAND + "=Dendrite Launcher"),
                "应带署名：" + properties);
        assertTrue(properties.contains("-D" + LaunchMark.PROP_VERSION + "=" + LauncherBrand.VERSION));
        assertTrue(properties.contains("-D" + LaunchMark.PROP_SIGNATURE + "=" + LauncherBrand.SIGNATURE));
        assertTrue(properties.contains("-D" + LaunchMark.PROP_SESSION + "=" + mark.sessionId()));
        assertTrue(properties.contains("-D" + LaunchMark.PROP_INSTANCE + "=1.20.1-Fabric"),
                "应带实例标记：" + properties);

        // 全部都是合法的 JVM 参数形式
        properties.forEach(property -> assertTrue(property.startsWith("-Ddendrite.launcher."),
                "标记参数应以 -Ddendrite.launcher. 开头：" + property));
    }

    @Test
    void eachLaunchGetsUniqueSession() {
        LaunchMark first = LaunchMark.create("inst", "1.20.1");
        LaunchMark second = LaunchMark.create("inst", "1.20.1");

        assertFalse(first.sessionId().equals(second.sessionId()),
                "每次启动必须有唯一 sessionId，否则无法区分两次运行");
        assertFalse(first.jvmProperties().equals(second.jvmProperties()));
    }

    @Test
    void markExposesEnvVarsForInheritance() {
        LaunchMark mark = LaunchMark.create("inst", "1.20.1");
        assertEquals(mark.sessionId(), mark.envVars().get(LaunchMark.ENV_SESSION));
        assertEquals("Dendrite Launcher", mark.envVars().get(LaunchMark.ENV_BRAND));
    }

    @Test
    void blankSessionRejected() {
        assertThrows(IllegalArgumentException.class, () -> new LaunchMark("", "i", "v"));
    }

    @Test
    void matchesDetectsOwnProcess() {
        LaunchMark mark = LaunchMark.create("inst", "1.20.1");
        // 当前测试 JVM 显然不是我们拉起的游戏进程
        assertFalse(mark.matches(ProcessHandle.current()));
    }

    @Test
    void sessionOfScansArguments() {
        // 当前进程没有我们的标记，应返回 empty
        assertTrue(LaunchMark.sessionOf(ProcessHandle.current()).isEmpty());
    }

    @Test
    void findLaunchedByUsDoesNotThrow() {
        // 只验证不抛异常且类型正确（环境里可能确实没有正在玩的游戏）
        assertTrue(LaunchMark.findLaunchedByUs().size() >= 0);
    }

    @Test
    void shortFormIsReadable() {
        LaunchMark mark = new LaunchMark("0123456789abcdef0123", "inst", "1.20.1");
        assertEquals("1.20.1@01234567", mark.shortForm());
    }
}
