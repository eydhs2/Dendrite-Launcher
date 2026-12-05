package org.dendrite.core.download;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 出站网络的统一策略：**代理**。
 *
 * <p>为什么需要它：部分网络下 {@code maven.neoforged.net}、{@code files.minecraftforge.net}
 * 这类站点会 DNS/连接超时，而同一个文件走本地代理（如 {@code 127.0.0.1:7897}）是通的。
 * 没有代理支持时，Core 的每一次元数据请求、每一个分块下载都只能直连，装上代理也白装。
 *
 * <p>取值优先级（高 → 低）：
 * <ol>
 *   <li>系统属性 {@code -Ddendrite.httpProxy=...}（最显式，便于排障时临时覆盖）；</li>
 *   <li>环境变量 {@code DENDRITE_HTTP_PROXY}；</li>
 *   <li>通用的 {@code HTTPS_PROXY} / {@code HTTP_PROXY}（含小写形式）；</li>
 *   <li>{@code config.json} 的 {@code httpProxy}（由 {@link #configure(String)} 注入）。</li>
 * </ol>
 *
 * <p>支持 {@code host:port}、{@code http://host:port}、{@code socks5://host:port} 三种写法；
 * 空串、{@code none}、{@code direct} 表示显式"不走代理"，用于把环境变量里的代理关掉。
 *
 * <p>回环地址永远直连：代理再怎么说也不要让 {@code 127.0.0.1} 的请求出圈。
 *
 * <p>已知限制：不支持代理认证（user:pass@host）。遇到这种写法会明确告警并忽略代理，
 * 而不是静默地发出一个必然 407 的请求。
 */
public final class NetworkPolicy {

    private static final Logger LOG = LoggerFactory.getLogger(NetworkPolicy.class);

    /** 系统属性名（也是唯一会被写入诊断输出的一处）。 */
    public static final String PROPERTY = "dendrite.httpProxy";

    /** 环境变量优先级从高到低。 */
    private static final List<String> ENV_KEYS =
            List.of("DENDRITE_HTTP_PROXY", "HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy");

    /**
     * 改名前的环境变量名（启动器从 Aether Launcher 改名 Dendrite Launcher）。
     *
     * <p>只做兼容读取：新名优先，新名没配时才看旧名，并记一条"来源是旧变量"。
     * 不能直接删掉旧名——用户的快捷方式、CI 脚本、文档里都还写着旧名，
     * 一改名就全部连不上代理，是最典型的"改个名字把功能改坏"。
     */
    private static final String LEGACY_ENV_KEY = "AETHER_HTTP_PROXY";

    /** 显式表示"直连"的取值；空白串**不在此列**（空白只表示该来源没配置）。 */
    private static final List<String> DIRECT_TOKENS = List.of("none", "off", "direct", "no");

    /** 由 CoreMain 从 config.json 注入，优先级最低；设置页改完后会立即重新注入。 */
    private static volatile String configuredSpec;

    private NetworkPolicy() {
    }

    /** 一个已解析的代理端点。 */
    public record Entry(String host, int port, boolean socks) {

        public String label() {
            return (socks ? "socks5://" : "http://") + host + ":" + port;
        }
    }

    /**
     * 生效策略 + 它是从哪来的。
     *
     * <p>设置页要回答用户"我填的代理到底生效了吗"，只给一个最终端点不够——
     * 环境变量常常在背后把人填的值悄悄盖掉。所以这里把来源一起带出去。
     *
     * @param entry         生效的端点；{@code null} 表示直连
     * @param source        {@code system-property} / {@code env:DENDRITE_HTTP_PROXY} /
     *                      {@code env:HTTPS_PROXY} … / {@code config} / {@code none}（没配置）
     * @param explicitDirect 该来源显式写了 {@code none/direct/off/no}
     */
    public record Resolution(Entry entry, String source, boolean explicitDirect) {

        /** 直连且没有任何来源配置过。 */
        public boolean unconfigured() {
            return entry == null && !explicitDirect;
        }
    }

    // ------------------------------------------------------------------
    //  配置与解析
    // ------------------------------------------------------------------

    /** 从配置文件注入代理（优先级最低，环境变量与系统属性仍然覆盖它）。 */
    public static void configure(String spec) {
        configuredSpec = spec;
        current().ifPresentOrElse(
                entry -> LOG.info("出站代理：{}", entry.label()),
                () -> LOG.info("出站代理：直连"));
    }

    /** 供测试复位静态注入值。 */
    static void resetForTest() {
        configuredSpec = null;
    }

    /** 当前生效的代理；空表示直连。 */
    public static Optional<Entry> current() {
        Resolution resolution = resolution();
        return resolution.entry() == null ? Optional.empty() : Optional.of(resolution.entry());
    }

    /** 生效策略连同来源。永远非 null：什么都没配时返回 {@code (null, "none", false)}。 */
    public static Resolution resolution() {
        String property = System.getProperty(PROPERTY);
        if (configured(property)) {
            return decide(property, "system-property");
        }
        for (String key : ENV_KEYS) {
            String value = System.getenv(key);
            if (configured(value)) {
                return decide(value, "env:" + key);
            }
        }
        // 改名兼容：新名都没配时，才回退到旧变量名
        if (!configured(System.getenv(ENV_KEYS.get(0)))) {
            String legacy = System.getenv(LEGACY_ENV_KEY);
            if (configured(legacy)) {
                LOG.warn("检测到旧环境变量 {}（启动器已改名），本次沿用；建议改成 {}",
                        LEGACY_ENV_KEY, ENV_KEYS.get(0));
                return decide(legacy, "env:" + LEGACY_ENV_KEY);
            }
        }
        if (configured(configuredSpec)) {
            return decide(configuredSpec, "config");
        }
        return new Resolution(null, "none", false);
    }

    private static boolean configured(String spec) {
        return spec != null && !spec.isBlank();
    }

    private static Resolution decide(String spec, String source) {
        Optional<Entry> entry = firstValid(spec);
        if (entry.isPresent()) {
            return new Resolution(entry.get(), source, false);
        }
        boolean explicitDirect = DIRECT_TOKENS.contains(spec.trim().toLowerCase(Locale.ROOT));
        return new Resolution(null, source, explicitDirect);
    }

    /**
     * 校验用户输入的代理串；返回 {@code null} 表示可用，否则返回一句可读的中文原因。
     *
     * <p>空串合法（= 清除配置），{@code none/direct/off/no} 也合法（= 显式直连）。
     * 校验不通过时**不会**写入配置：宁可让用户改一行，也不要把一个必然失败的地址存下来。
     */
    public static String validate(String spec) {
        if (spec == null || spec.isBlank()) {
            return null;
        }
        String value = spec.trim();
        if (DIRECT_TOKENS.contains(value.toLowerCase(Locale.ROOT))) {
            return null;
        }
        if (value.contains("@")) {
            return "不支持带用户名密码的代理（user:pass@host），请改用不带认证的本地代理";
        }
        if (parse(value) == null) {
            return "无法识别的代理地址，请用 host:port、http://host:port 或 socks5://host:port";
        }
        return null;
    }

    /**
     * 按顺序取第一个可解析的值；显式直连（none/direct/off/no）会终止查找并返回直连。
     *
     * <p>三种"没有配置"的形态语义不同：{@code null}（来源不存在）与空白串（来源存在但为空）
     * 都继续找下一个来源，只有显式的 none/direct 才表示"明确不要代理"。
     */
    static Optional<Entry> firstValid(String... candidates) {
        if (candidates == null) {
            return Optional.empty();
        }
        for (String candidate : candidates) {
            if (candidate == null) {
                continue;
            }
            String value = candidate.trim().toLowerCase(Locale.ROOT);
            if (value.isEmpty()) {
                continue;
            }
            if (DIRECT_TOKENS.contains(value)) {
                return Optional.empty();
            }
            Entry entry = parse(candidate);
            if (entry != null) {
                return Optional.of(entry);
            }
        }
        return Optional.empty();
    }

    /**
     * 解析一个代理串；无法识别时返回 {@code null}（调用方继续尝试下一个来源）。
     *
     * <p>{@code host:port} 是最常见的写法，缺省协议按 HTTP 处理。
     */
    static Entry parse(String spec) {
        if (spec == null) {
            return null;
        }
        String value = spec.trim();
        if (value.isEmpty()) {
            return null;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (DIRECT_TOKENS.contains(lower)) {
            return null;
        }

        boolean socks = false;
        String rest = value;
        int schemeEnd = value.indexOf("://");
        if (schemeEnd > 0) {
            String scheme = lower.substring(0, schemeEnd);
            rest = value.substring(schemeEnd + 3);
            switch (scheme) {
                case "http", "https" -> socks = false;
                case "socks", "socks4", "socks5", "socks5h" -> socks = true;
                default -> {
                    LOG.warn("无法识别的代理协议「{}」：{}", scheme, spec);
                    return null;
                }
            }
        }
        // 去掉可能的路径与查询串（有些工具会把 / 带上）
        int slash = rest.indexOf('/');
        if (slash >= 0) {
            rest = rest.substring(0, slash);
        }
        if (rest.contains("@")) {
            LOG.warn("不支持带认证信息的代理（user:pass@host），已忽略该代理：{}", hostOnly(rest));
            return null;
        }

        int colon = rest.lastIndexOf(':');
        if (colon <= 0 || colon == rest.length() - 1) {
            LOG.warn("代理地址缺少端口，格式应为 host:port：{}", spec);
            return null;
        }
        String host = rest.substring(0, colon).trim();
        String portText = rest.substring(colon + 1).trim();
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        if (host.isEmpty()) {
            LOG.warn("代理地址缺少主机名：{}", spec);
            return null;
        }
        int port;
        try {
            port = Integer.parseInt(portText);
        } catch (NumberFormatException e) {
            LOG.warn("代理端口不是数字：{}", spec);
            return null;
        }
        if (port <= 0 || port > 65535) {
            LOG.warn("代理端口超出范围：{}", spec);
            return null;
        }
        return new Entry(host, port, socks);
    }

    private static String hostOnly(String authority) {
        int at = authority.indexOf('@');
        return at < 0 ? authority : authority.substring(at + 1);
    }

    // ------------------------------------------------------------------
    //  HttpClient / 子进程
    // ------------------------------------------------------------------

    /**
     * 新建一个已套用代理策略的客户端 builder。
     *
     * <p>各调用方仍自行设置 followRedirects / connectTimeout / HTTP 版本，
     * 这里只负责"要不要走代理"，避免把别处的调优参数也焊死在一处。
     */
    public static HttpClient.Builder newClientBuilder() {
        HttpClient.Builder builder = HttpClient.newBuilder();
        current().ifPresent(entry -> builder.proxy(selectorFor(entry)));
        return builder;
    }

    /** 回环地址直连、其余走代理的选择器。 */
    static ProxySelector selectorFor(Entry entry) {
        Proxy proxy = new Proxy(entry.socks() ? Proxy.Type.SOCKS : Proxy.Type.HTTP,
                InetSocketAddress.createUnresolved(entry.host(), entry.port()));
        return new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                return List.of(isLoopback(uri) ? Proxy.NO_PROXY : proxy);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
                // 失败由 HttpClient 自己抛出并进入候选源回退，这里不要吞掉也不要重复告警。
            }
        };
    }

    static boolean isLoopback(URI uri) {
        if (uri == null) {
            return false;
        }
        String host = uri.getHost();
        if (host == null) {
            return false;
        }
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.equals("localhost") || lower.equals("127.0.0.1") || lower.equals("::1")
                || lower.endsWith(".localhost");
    }

    /**
     * 传给子 JVM（Forge / NeoForge 官方 installer）的代理参数。
     *
     * <p>官方 installer 用的是 {@code HttpURLConnection}，只认 {@code -Dhttp(s).proxyHost}；
     * 少了这几个参数，它会在同一个网络里重演我们刚解决过的连接超时。
     */
    public static List<String> jvmProxyArgs() {
        return current().map(NetworkPolicy::jvmProxyArgs).orElse(List.of());
    }

    /** 纯函数版本，便于离线测试与将来在别处复用。 */
    static List<String> jvmProxyArgs(Entry proxy) {
        if (proxy == null) {
            return List.of();
        }
        if (proxy.socks()) {
            return List.of(
                    "-DsocksProxyHost=" + proxy.host(),
                    "-DsocksProxyPort=" + proxy.port());
        }
        return List.of(
                "-Dhttp.proxyHost=" + proxy.host(),
                "-Dhttp.proxyPort=" + proxy.port(),
                "-Dhttps.proxyHost=" + proxy.host(),
                "-Dhttps.proxyPort=" + proxy.port());
    }

    /** 一行诊断文本（写日志 / 以后给健康检查用）。 */
    public static String describe() {
        return current().map(Entry::label).orElse("直连");
    }
}
