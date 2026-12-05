package org.dendrite.core.download;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 代理策略的纯离线回归。
 *
 * <p>为什么不打真实网络：这里要守的是**解析与选择规则**（写法容错、优先级、回环绕过、
 * 传给子 JVM 的参数形态），这些都跟网络无关；真实连通性由冒烟负责。
 */
class NetworkPolicyTest {

    @AfterEach
    void tearDown() {
        NetworkPolicy.resetForTest();
        System.clearProperty(NetworkPolicy.PROPERTY);
    }

    @Test
    void parsesHostPortWithoutSchemeAsHttp() {
        NetworkPolicy.Entry entry = NetworkPolicy.parse("127.0.0.1:7897");
        assertEquals("127.0.0.1", entry.host());
        assertEquals(7897, entry.port());
        assertFalse(entry.socks());
        assertEquals("http://127.0.0.1:7897", entry.label());
    }

    @Test
    void parsesSchemeAndTrailingSlash() {
        NetworkPolicy.Entry entry = NetworkPolicy.parse("  HTTP://127.0.0.1:7897/  ");
        assertEquals("127.0.0.1", entry.host());
        assertEquals(7897, entry.port());
        assertFalse(entry.socks());
    }

    @Test
    void parsesSocksScheme() {
        NetworkPolicy.Entry entry = NetworkPolicy.parse("socks5://127.0.0.1:1080");
        assertTrue(entry.socks());
        assertEquals(1080, entry.port());
        assertEquals("socks5://127.0.0.1:1080", entry.label());
    }

    @Test
    void rejectsInvalidSpecsWithoutThrowing() {
        assertNull(NetworkPolicy.parse(null));
        assertNull(NetworkPolicy.parse("   "));
        assertNull(NetworkPolicy.parse("none"));
        assertNull(NetworkPolicy.parse("direct"));
        // 不支持代理认证：明确忽略，而不是发出必然 407 的请求
        assertNull(NetworkPolicy.parse("http://user:pass@127.0.0.1:8080"));
        assertNull(NetworkPolicy.parse("127.0.0.1"));
        assertNull(NetworkPolicy.parse("127.0.0.1:abc"));
        assertNull(NetworkPolicy.parse("127.0.0.1:0"));
        assertNull(NetworkPolicy.parse("127.0.0.1:70000"));
        assertNull(NetworkPolicy.parse("ftp://127.0.0.1:21"));
    }

    @Test
    void firstValidSkipsMissingSourcesButHonoursExplicitDirect() {
        assertEquals(7897, NetworkPolicy.firstValid(null, "  ", "127.0.0.1:7897").orElseThrow().port());
        // 第一个有效值胜出，后续不再覆盖
        assertEquals(7897, NetworkPolicy.firstValid("127.0.0.1:7897", "127.0.0.1:1080")
                .orElseThrow().port());
        // 显式直连终止查找
        assertTrue(NetworkPolicy.firstValid("none", "127.0.0.1:7897").isEmpty());
        // 无效写法不终止查找
        assertEquals(7897, NetworkPolicy.firstValid("bad-spec", "127.0.0.1:7897").orElseThrow().port());
    }

    @Test
    void systemPropertyOverridesConfigFileValue() {
        NetworkPolicy.configure("127.0.0.1:7897");
        System.setProperty(NetworkPolicy.PROPERTY, "socks5://10.0.0.1:1080");
        NetworkPolicy.Entry entry = NetworkPolicy.current().orElseThrow();
        assertEquals("10.0.0.1", entry.host());
        assertTrue(entry.socks());
    }

    @Test
    void configValueAppliesWhenNoEnvironmentOrPropertyIsSet() {
        NetworkPolicy.configure("  http://127.0.0.1:7897  ");
        // 环境变量优先级高于配置文件，因此只在环境里确实没有代理时才断言配置文件生效
        boolean envOverrides = System.getenv("DENDRITE_HTTP_PROXY") != null
                || System.getenv("HTTPS_PROXY") != null
                || System.getenv("https_proxy") != null
                || System.getenv("HTTP_PROXY") != null
                || System.getenv("http_proxy") != null;
        if (!envOverrides) {
            assertEquals(7897, NetworkPolicy.current().orElseThrow().port());
        }
    }

    @Test
    void loopbackNeverGoesThroughProxy() {
        NetworkPolicy.Entry entry = new NetworkPolicy.Entry("127.0.0.1", 7897, false);
        var selector = NetworkPolicy.selectorFor(entry);
        assertEquals(Proxy.NO_PROXY, selector.select(URI.create("http://127.0.0.1:52341/x")).get(0));
        assertEquals(Proxy.NO_PROXY, selector.select(URI.create("http://localhost:8080/")).get(0));
        Proxy external = selector.select(URI.create("https://maven.neoforged.net/x")).get(0);
        assertEquals(Proxy.Type.HTTP, external.type());
        assertEquals(InetSocketAddress.createUnresolved("127.0.0.1", 7897), external.address());
    }

    @Test
    void proxyParametersGoBeforeJarForChildJvm() {
        List<String> args = NetworkPolicy.jvmProxyArgs(new NetworkPolicy.Entry("127.0.0.1", 7897, false));
        assertEquals(List.of(
                "-Dhttp.proxyHost=127.0.0.1", "-Dhttp.proxyPort=7897",
                "-Dhttps.proxyHost=127.0.0.1", "-Dhttps.proxyPort=7897"), args);
        assertEquals(List.of("-DsocksProxyHost=127.0.0.1", "-DsocksProxyPort=1080"),
                NetworkPolicy.jvmProxyArgs(new NetworkPolicy.Entry("127.0.0.1", 1080, true)));
        assertTrue(NetworkPolicy.jvmProxyArgs((NetworkPolicy.Entry) null).isEmpty());
    }

    @Test
    void clientBuilderCarriesProxyWhenConfigured() {
        // 不联网：只验证 builder 能构造出来（有/无代理两条路径都不抛异常）
        assertTrue(NetworkPolicy.newClientBuilder() != null);
        NetworkPolicy.configure("127.0.0.1:7897");
        assertTrue(NetworkPolicy.newClientBuilder() != null);
    }

    // ------------------------------------------------------------------
    //  设置页需要的能力：校验用户输入 + 报告"代理是从哪来的"
    // ------------------------------------------------------------------

    @Test
    void validateAcceptsUsableSpecsAndExplainsRejections() {
        // 空值 = 清除配置，合法
        assertNull(NetworkPolicy.validate(null));
        assertNull(NetworkPolicy.validate("   "));
        // 显式直连也合法
        assertNull(NetworkPolicy.validate("none"));
        assertNull(NetworkPolicy.validate("DIRECT"));
        // 三种常规写法
        assertNull(NetworkPolicy.validate("127.0.0.1:7897"));
        assertNull(NetworkPolicy.validate("http://127.0.0.1:7897"));
        assertNull(NetworkPolicy.validate("socks5://127.0.0.1:1080"));

        // 拒绝时必须有可读中文原因，而不是只返回 false
        String missingPort = NetworkPolicy.validate("127.0.0.1");
        assertTrue(missingPort != null && missingPort.contains("host:port"), missingPort);
        String badPort = NetworkPolicy.validate("127.0.0.1:99999");
        assertTrue(badPort != null && badPort.contains("host:port"), badPort);
        String authenticated = NetworkPolicy.validate("http://user:pass@127.0.0.1:8080");
        assertTrue(authenticated != null && authenticated.contains("认证"), authenticated);
    }

    @Test
    void resolutionReportsWhereTheEffectiveProxyCameFrom() {
        // 什么来源都没配（或者环境里配了，那就该报 env：断言与实际一致即可）
        NetworkPolicy.resetForTest();
        NetworkPolicy.Resolution fromEnvOrNone = NetworkPolicy.resolution();
        assertTrue(fromEnvOrNone.source().startsWith("env:") || "none".equals(fromEnvOrNone.source()),
                fromEnvOrNone.source());

        // 配置文件注入：只有在环境没有代理时才能轮到它，此时来源必须写清楚是 config
        NetworkPolicy.configure("127.0.0.1:7897");
        NetworkPolicy.Resolution configured = NetworkPolicy.resolution();
        if (!fromEnvOrNone.source().startsWith("env:")) {
            assertEquals("config", configured.source());
            assertEquals("http://127.0.0.1:7897", configured.entry().label());
            assertFalse(configured.explicitDirect());
        }

        // 系统属性最优先，来源必须是 system-property
        System.setProperty(NetworkPolicy.PROPERTY, "socks5://10.0.0.1:1080");
        NetworkPolicy.Resolution fromProperty = NetworkPolicy.resolution();
        assertEquals("system-property", fromProperty.source());
        assertTrue(fromProperty.entry().socks());
    }

    @Test
    void explicitDirectIsDistinguishedFromNothingConfigured() {
        NetworkPolicy.resetForTest();
        boolean envSet = System.getenv("DENDRITE_HTTP_PROXY") != null
                || System.getenv("HTTPS_PROXY") != null
                || System.getenv("https_proxy") != null
                || System.getenv("HTTP_PROXY") != null
                || System.getenv("http_proxy") != null;
        if (envSet) {
            // 环境里有代理时，配置文件层的直连标记不参与竞争（优先级更低），跳过
            return;
        }
        NetworkPolicy.configure("direct");
        NetworkPolicy.Resolution direct = NetworkPolicy.resolution();
        assertNull(direct.entry());
        assertEquals("config", direct.source());
        assertTrue(direct.explicitDirect(), "显式直连必须能与「没配过」区分开");
        assertFalse(direct.unconfigured());

        NetworkPolicy.configure(null);
        NetworkPolicy.Resolution nothing = NetworkPolicy.resolution();
        assertTrue(nothing.unconfigured());
        assertFalse(nothing.explicitDirect());
        assertEquals("none", nothing.source());
    }
}
