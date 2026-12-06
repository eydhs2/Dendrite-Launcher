package org.dendrite.core.download;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * 全 Core 共享的**长生命周期** HttpClient。
 *
 * <p>为什么必须共享：{@code HttpClient} 自带连接池（HTTP/2 复用连接、TLS 会话缓存），
 * 每次 {@code new} 一个就意味着每次请求都要重新 DNS + TCP + TLS。实测同一个 Core 进程里：
 * 冷连接请求 16.4s、同一客户端复用后 613ms，差 20 倍以上。历史上
 * {@code InstallServiceImpl} 每次列版本都 {@code newVanillaInstaller()}，于是"每次进下载页
 * 都重新识别十几秒"——共享客户端是这条链上最直接的修复。
 *
 * <p>设计取舍：
 * <ul>
 *   <li>**连接超时 4s**：镜像站 302 到 CDN 后常常是黑洞，等满 15s 再回退官方毫无意义；
 *       4s 覆盖绝大多数正常握手（实测官方冷连接 1.3s 量级）。</li>
 *   <li>**请求超时按调用方给**：清单类 20s、发行版 API 30s，不把读超时焊死在一处。</li>
 *   <li>**代理在创建时定型**：沿用 {@link NetworkPolicy}；改代理需要重启 Core（设置页已提示）。</li>
 *   <li>{@link #installForTest(HttpClient)} 是给单测的注入 seam，生产代码只用 {@link #client()}。</li>
 * </ul>
 */
public final class SharedHttp {

    private static final Logger LOG = LoggerFactory.getLogger(SharedHttp.class);

    /** 统一的 User-Agent：部分镜像会按 UA 做访问策略，保持一致便于排查。 */
    public static final String USER_AGENT = "DendriteLauncher/1.0";

    /** 连接超时：镜像黑洞快速失败，正常网络足够。 */
    public static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(4);

    /**
     * Core 会用到的元数据主机。
     *
     * <p>启动时在后台并行解析一遍：本机实测 DNS 偶发 15~19s 才返回（同一进程内解析过的
     * 主机随后就是毫秒级），提前解析能把这段等待挪到用户点开页面之前。
     */
    private static final List<String> METADATA_HOSTS = List.of(
            "bmclapi2.bangbang93.com",
            "piston-meta.mojang.com",
            "launchermeta.mojang.com",
            "meta.fabricmc.net",
            "maven.fabricmc.net",
            "meta.quiltmc.org",
            "maven.quiltmc.org",
            "meta.legacyfabric.net",
            "maven.legacyfabric.net",
            "maven.minecraftforge.net",
            "files.minecraftforge.net",
            "maven.neoforged.net",
            "dl.liteloader.com",
            "api.github.com");

    private static final Object LOCK = new Object();
    private static volatile HttpClient shared;

    private SharedHttp() {
    }

    /**
     * 取共享客户端；首次调用时按当前 {@link NetworkPolicy} 构建并缓存。
     *
     * <p>线程安全由双重检查 + 同步块保证：多个请求同时首次进入也只会创建一个。
     */
    public static HttpClient client() {
        HttpClient existing = shared;
        if (existing != null) {
            return existing;
        }
        synchronized (LOCK) {
            if (shared == null) {
                shared = createClient();
            }
            return shared;
        }
    }

    /**
     * 按 Core 网络策略构建一个客户端。
     *
     * <p>公开是为了让诊断工具（以及 CoreMain 的启动日志）能明确地"先建一次"，
     * 生产路径请一律走 {@link #client()}。
     */
    public static HttpClient createClient() {
        HttpClient client = NetworkPolicy.newClientBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        LOG.info("共享 HttpClient 已创建：连接超时 {}ms，出站代理 {}",
                CONNECT_TIMEOUT.toMillis(), NetworkPolicy.describe());
        return client;
    }

    /** 测试注入：替换共享客户端（后续 {@link #client()} 直接返回它）。 */
    public static void installForTest(HttpClient client) {
        Objects.requireNonNull(client, "client");
        synchronized (LOCK) {
            shared = client;
        }
    }

    /** 测试复位：丢弃当前共享客户端，下次 {@link #client()} 重新构建。 */
    public static void resetForTest() {
        synchronized (LOCK) {
            shared = null;
        }
    }

    /**
     * 抓取一小段文本（版本清单 / 加载器清单 / profile JSON 这类元数据）。
     *
     * <p>只有 2xx 算成功；非 2xx 抛 {@link IOException}，让调用方的候选源回退
     * 或竞速逻辑把它当成"该来源失败"。
     *
     * @param url            目标地址
     * @param requestTimeout 单次请求读超时；{@code null} 时用 20s
     * @return 响应体（UTF-8）
     * @throws IOException 网络失败、非 2xx、或线程被中断
     */
    public static String getText(String url, Duration requestTimeout) throws IOException {
        return getText(url, requestTimeout, true);
    }

    private static String getText(String url, Duration requestTimeout, boolean allowDnsRetry) throws IOException {
        Objects.requireNonNull(url, "url");
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IOException("非法 URL：" + url, e);
        }
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header("User-Agent", USER_AGENT)
                .timeout(requestTimeout == null ? Duration.ofSeconds(20) : requestTimeout)
                .GET()
                .build();
        try {
            HttpResponse<String> response = client()
                    .send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = response.statusCode();
            if (status / 100 != 2) {
                throw new IOException("HTTP " + status + " @" + url);
            }
            return response.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("请求被中断 @" + url, e);
        } catch (IOException e) {
            // 只对"域名解析瞬时失败"重试一次：本机实测 DNS 偶发直接返回 UnresolvedAddressException，
            // 立刻重试通常就能成功。连接超时（镜像黑洞）**不重试**，否则等待时间翻倍。
            if (allowDnsRetry && isTransientDnsFailure(e)) {
                LOG.debug("域名解析瞬时失败，重试一次：{}（{}）", url, e.toString());
                try {
                    Thread.sleep(150);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IOException("请求被中断 @" + url, interrupted);
                }
                return getText(url, requestTimeout, false);
            }
            throw e;
        }
    }

    /**
     * 异常链里是否有"域名没解析出来"（而不是连接超时/HTTP 错误）。
     *
     * <p>包级可见以便离线单测。
     */
    static boolean isTransientDnsFailure(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof UnresolvedAddressException) {
                return true;
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return false;
    }

    /**
     * 后台并行解析所有元数据主机的 DNS（失败忽略）。
     *
     * <p>立刻返回，不等解析结果；由 CoreMain 在服务起来后调用。
     */
    public static void warmMetadataHosts() {
        for (String host : METADATA_HOSTS) {
            Thread.ofVirtual().name("dendrite-dns-warm-" + host, 0).start(() -> {
                long startedAt = System.nanoTime();
                try {
                    InetAddress[] addresses = InetAddress.getAllByName(host);
                    LOG.debug("DNS 预热 {} → {} 个地址（{}ms）", host, addresses.length,
                            (System.nanoTime() - startedAt) / 1_000_000L);
                } catch (IOException | RuntimeException e) {
                    LOG.debug("DNS 预热失败（忽略）：{}（{}）", host, e.toString());
                }
            });
        }
    }
}
