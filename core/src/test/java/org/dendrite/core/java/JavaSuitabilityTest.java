package org.dendrite.core.java;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Java 适配评分的离线测试。
 *
 * <p>这条规则直接影响「启动游戏会不会莫名其妙起不来」：Forge 系对"过新的 Java"很敏感，
 * 而用户机器上往往同时装了 8/17/21/25 好几个版本。评分必须把**最接近目标主版本**的那个
 * 排到前面，而不是一味挑最新。
 */
class JavaSuitabilityTest {

    private static JavaRuntimeInfo runtime(int major, boolean is64Bit, List<String> features) {
        return new JavaRuntimeInfo(
                java.nio.file.Path.of("C:/fake/java" + major, "bin", "java.exe"),
                java.nio.file.Path.of("C:/fake/java" + major),
                "TestVendor",
                major + ".0.0",
                major,
                org.dendrite.proto.v1.JavaArch.JAVA_ARCH_X86_64,
                is64Bit,
                org.dendrite.proto.v1.JavaDiscoverySource.JAVA_DISCOVERY_SOURCE_USER_SPECIFIED,
                features,
                0);
    }

    private static JavaRuntimeInfo jdk(int major) {
        return runtime(major, true, List.of());
    }

    @Test
    void requiredMajorFollowsMinecraftConventions() {
        // 1.20.1 起是 17；1.12.2 及更早是 8；1.21 起是 21
        assertEquals(17, JavaSuitability.requiredMajor("1.20.1"));
        assertEquals(17, JavaSuitability.requiredMajor("1.19.4"));
        assertEquals(8, JavaSuitability.requiredMajor("1.12.2"));
        assertEquals(8, JavaSuitability.requiredMajor("1.7.10"));
        assertTrue(JavaSuitability.requiredMajor("1.21.1") >= 21);
    }

    @Test
    void exactMajorWins() {
        int required = 17;
        int java17 = JavaSuitability.score(jdk(17), required);
        int java21 = JavaSuitability.score(jdk(21), required);
        int java25 = JavaSuitability.score(jdk(25), required);

        assertTrue(java17 > java21, "Java 17 必须优于 Java 21（17=" + java17 + " / 21=" + java21 + "）");
        assertTrue(java21 > java25, "Java 21 必须优于 Java 25（21=" + java21 + " / 25=" + java25 + "）");
        assertTrue(java17 >= 90, "正好匹配的运行时应当接近满分，实际 " + java17);
    }

    @Test
    void tooNewIsPenalizedBelowRequired() {
        // 明显过新（差 5+）应当被压到"能用但要谨慎"的档位
        assertTrue(JavaSuitability.score(jdk(25), 17) < JavaSuitability.score(jdk(21), 17));
        // 差得越多越差
        assertTrue(JavaSuitability.score(jdk(31), 17) <= JavaSuitability.score(jdk(25), 17));
    }

    @Test
    void tooOldIsUnusable() {
        assertTrue(JavaSuitability.score(jdk(8), 21) < 30,
                "Java 8 跑 1.21 应当接近不可用，实际 " + JavaSuitability.score(jdk(8), 21));
        assertEquals(0, JavaSuitability.score(null, 17), "空运行时给 0");
    }

    @Test
    void thirtyTwoBitAndOpenJ9ArePunished() {
        int x64 = JavaSuitability.score(runtime(17, true, List.of()), 17);
        int x86 = JavaSuitability.score(runtime(17, false, List.of()), 17);
        assertTrue(x86 < x64, "32 位 JVM 应当扣分");

        int openj9 = JavaSuitability.score(runtime(17, true, List.of("openj9")), 17);
        assertTrue(openj9 < x64, "OpenJ9 与部分 Mixin/Forge 组合不兼容，应当扣分");
    }
}
