package org.dendrite.core.download;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Eclipse Temurin（Adoptium）官方发布清单客户端：给「一键装 Java」提供可校验的下载源。
 *
 * <p>数据来源是一个公开 JSON API（{@code /v3/assets/latest/<major>/hotspot}），
 * 每条发布里带 <b>官方 SHA256</b> 与包大小。启动器只认这份清单里的地址与校验值：
 * <ul>
 *   <li>不自算哈希自证（先下载再算摘要等于没校验，见 HANDOFF §7 第 20 条同一类问题）；</li>
 *   <li>不编造「最新版」——拿不到清单就明确报错，而不是猜一个版本号。</li>
 * </ul>
 *
 * <p>为什么单独一个类而不是塞进 {@code MirrorRules}：镜像规则解决的是「同一个文件走哪个
 * 候选地址」，这里解决的是「去问谁要一份可信的清单」，两者的缓存策略与失败语义完全不同。
 *
 * <p>代理：{@link NetworkPolicy#newClientBuilder()} 统一出站策略，受限网络下配
 * {@code DENDRITE_HTTP_PROXY} 即可（与游戏资源、内容 API 共用同一条链路）。
 */
public final class AdoptiumClient {

    private static final Logger LOG = LoggerFactory.getLogger(AdoptiumClient.class);

    public static final String API_BASE = "https://api.adoptium.net/v3";

    /** 单次 HTTP 请求的整体预算（含 DNS 与响应体读取）。 */
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    /** 清单缓存时间：JDK 一年只发几次，5 分钟足够挡住连续的重复点击。 */
    private static final long CACHE_TTL_MS = 5 * 60 * 1000L;

    /** 界面默认提供的候选主版本：覆盖 1.16 及更早、1.17～1.20.4、1.20.5+ 与最新。 */
    public static final List<Integer> DEFAULT_MAJORS = List.of(8, 11, 17, 21, 25);

    /**
     * 一条可安装的官方发布。
     *
     * @param majorVersion  主版本
     * @param releaseName   官方发布名，例如 {@code jdk-21.0.13+9}
     * @param versionString 可读版本，例如 {@code 21.0.13+9-LTS}
     * @param imageType     {@code jdk} / {@code jre}
     * @param archiveType   {@code zip} / {@code tar.gz}（由包名后缀推导）
     * @param os            平台标识：windows / mac / linux
     * @param arch          x64 / aarch64 / x32
     * @param downloadUrl   包地址（官方 GitHub Releases，靠 302 到对象存储）
     * @param sizeBytes     包大小（-1 未知）
     * @param sha256        官方 SHA256（小写十六进制）；可能为空 —— 此时用 {@code checksumUrl} 现取
     * @param checksumUrl   官方 {@code .sha256.txt} 地址
     * @param packageName   包文件名（推导解压目录名用）
     */
    public record Release(
            int majorVersion,
            String releaseName,
            String versionString,
            String imageType,
            String archiveType,
            String os,
            String arch,
            String downloadUrl,
            long sizeBytes,
            String sha256,
            String checksumUrl,
            String packageName) {

        /** 解压后的目录名：去掉 .zip/.tar.gz、去掉非法字符。 */
        public String suggestedDirectory() {
            String base = packageName == null || packageName.isBlank() ? releaseName : packageName;
            if (base == null) {
                base = "jdk-" + majorVersion;
            }
            base = base.replaceAll("(?i)\\.(zip|tar\\.gz|tgz)$", "");
            base = base.replaceAll("[\\\\/:*?\"<>|]", "-").trim();
            return base.isBlank() ? "jdk-" + majorVersion : base;
        }
    }

    /** 一次清单查询的结果；某个主版本查不到时只在 notices 里说明，不影响其它条目。 */
    public record Catalog(List<Release> releases, List<String> notices, boolean fromCache, long elapsedMs) {
    }

    private record CacheEntry(List<Release> releases, long atMillis) {
        boolean fresh() {
            return System.currentTimeMillis() - atMillis < CACHE_TTL_MS;
        }
    }

    private final HttpClient http;
    private final String os;
    private final String arch;
    private final String vendor;
    private final Map<Integer, CacheEntry> cache = new ConcurrentHashMap<>();

    /** 生产构造：平台与出站策略都取真实值。 */
    public AdoptiumClient() {
        this(NetworkPolicy.newClientBuilder()
                        .version(HttpClient.Version.HTTP_1_1)
                        .followRedirects(HttpClient.Redirect.NORMAL)
                        .connectTimeout(Duration.ofSeconds(15))
                        .build(),
                platformOs(), platformArch(), "eclipse");
    }

    /** 测试构造：注入平台与 client，避免真的连网。 */
    public AdoptiumClient(HttpClient http, String os, String arch, String vendor) {
        this.http = http;
        this.os = os == null || os.isBlank() ? "windows" : os;
        this.arch = arch == null || arch.isBlank() ? "x64" : arch;
        this.vendor = vendor == null || vendor.isBlank() ? "eclipse" : vendor;
    }

    // ------------------------------------------------------------------
    //  平台
    // ------------------------------------------------------------------

    /** 系统属性 → Adoptium 的 os 参数。认不出来时按 windows 处理（本项目主要目标平台）。 */
    public static String platformOs() {
        String name = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (name.contains("mac") || name.contains("darwin")) {
            return "mac";
        }
        if (name.contains("linux")) {
            return "linux";
        }
        return "windows";
    }

    /** 系统属性 → Adoptium 的 architecture 参数。 */
    public static String platformArch() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        if (arch.contains("aarch64") || arch.contains("arm64")) {
            return "aarch64";
        }
        if (arch.equals("x86") || arch.equals("i386") || arch.equals("i686")) {
            return "x32";
        }
        return "x64";
    }

    public String os() {
        return os;
    }

    public String arch() {
        return arch;
    }

    // ------------------------------------------------------------------
    //  清单查询
    // ------------------------------------------------------------------

    /** 查单个主版本的最新发布（带缓存）。 */
    public List<Release> latest(int majorVersion, boolean forceRefresh)
            throws IOException, InterruptedException {
        CacheEntry cached = cache.get(majorVersion);
        if (!forceRefresh && cached != null && cached.fresh()) {
            return cached.releases();
        }

        URI uri = URI.create(API_BASE + "/assets/latest/" + majorVersion + "/hotspot"
                + "?architecture=" + arch
                + "&image_type=jdk"
                + "&os=" + os
                + "&vendor=" + vendor);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(REQUEST_TIMEOUT)
                .header("Accept", "application/json")
                .header("User-Agent", userAgent())
                .GET()
                .build();

        HttpResponse<String> response = send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("Adoptium 返回 HTTP " + response.statusCode() + "：" + uri);
        }
        List<Release> releases = parseAssets(response.body(), majorVersion);
        if (releases.isEmpty()) {
            throw new IOException("Adoptium 清单里没有 Java " + majorVersion + " 的 " + os + "/" + arch + " 包");
        }
        cache.put(majorVersion, new CacheEntry(releases, System.currentTimeMillis()));
        LOG.info("Adoptium 清单：Java {} → {}（{} 字节）",
                majorVersion, releases.get(0).releaseName(), releases.get(0).sizeBytes());
        return releases;
    }

    /**
     * 批量查多个主版本。
     *
     * <p>单个主版本失败不抛异常：网络抖一下就整页报错对用户毫无帮助，
     * 能拿到的先给出，失败原因进 {@code notices} 由界面显示。
     */
    public Catalog latestFor(List<Integer> majors, boolean forceRefresh) {
        long startedAt = System.nanoTime();
        List<Release> releases = new ArrayList<>();
        List<String> notices = new ArrayList<>();
        boolean allCached = true;

        for (int major : majors) {
            CacheEntry cached = cache.get(major);
            boolean wasCached = !forceRefresh && cached != null && cached.fresh();
            try {
                releases.addAll(latest(major, forceRefresh));
                allCached &= wasCached;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                notices.add("查询 Java " + major + " 时被中断");
                break;
            } catch (IOException | RuntimeException e) {
                allCached = false;
                LOG.warn("查询 Java {} 发布失败：{}", major, e.toString());
                notices.add("Java " + major + " 的清单暂时取不到：" + shortReason(e));
            }
        }

        if (releases.isEmpty() && notices.isEmpty()) {
            notices.add("没有拿到任何 Java 发布信息");
        }
        long elapsed = (System.nanoTime() - startedAt) / 1_000_000L;
        return new Catalog(List.copyOf(releases), List.copyOf(notices), allCached && !releases.isEmpty(), elapsed);
    }

    /**
     * 取官方 SHA256：清单里带了就直接用，没带就去读官方 {@code .sha256.txt}。
     *
     * @return 64 位小写十六进制；取不到返回空串（调用方必须据此拒绝安装）
     */
    public String resolveSha256(Release release) throws IOException, InterruptedException {
        if (release.sha256() != null && release.sha256().length() == 64) {
            return release.sha256().toLowerCase(Locale.ROOT);
        }
        if (release.checksumUrl() == null || release.checksumUrl().isBlank()) {
            return "";
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(release.checksumUrl()))
                .timeout(REQUEST_TIMEOUT)
                .header("User-Agent", userAgent())
                .GET()
                .build();
        HttpResponse<String> response = send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("读取官方 SHA256 失败：HTTP " + response.statusCode());
        }
        return parseChecksumFile(response.body());
    }

    /** 解析 {@code <64 位十六进制>  <文件名>} 形式的校验文件。 */
    public static String parseChecksumFile(String body) {
        if (body == null) {
            return "";
        }
        for (String line : body.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String token = trimmed.split("\\s+")[0].toLowerCase(Locale.ROOT);
            if (token.matches("[0-9a-f]{64}")) {
                return token;
            }
        }
        return "";
    }

    // ------------------------------------------------------------------
    //  JSON 解析
    // ------------------------------------------------------------------

    /**
     * 解析 {@code /v3/assets/latest/...} 的响应。
     *
     * <p>结构：数组，每项 {@code {binary:{package:{link,size,checksum,checksum_link,name}},
     * image_type, os, architecture}, version:{semver,major}, release_name, vendor}}。
     * 只用我们真正需要的字段，缺字段时逐项降级而不是整体失败。
     */
    public static List<Release> parseAssets(String json, int requestedMajor) {
        List<Release> result = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return result;
        }
        JsonElement root;
        try {
            root = JsonParser.parseString(json);
        } catch (RuntimeException e) {
            LOG.warn("Adoptium 响应不是合法 JSON：{}", e.toString());
            return result;
        }
        if (!root.isJsonArray()) {
            return result;
        }
        JsonArray assets = root.getAsJsonArray();
        for (JsonElement element : assets) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject asset = element.getAsJsonObject();
            JsonObject binary = objectOf(asset, "binary");
            if (binary == null) {
                continue;
            }
            // 只接受 jdk 包（jre 在 1.20.5+ 上跑不了现代加载器）
            String imageType = string(binary, "image_type", "jdk");
            if (!"jdk".equalsIgnoreCase(imageType)) {
                continue;
            }
            JsonObject pkg = objectOf(binary, "package");
            if (pkg == null) {
                continue;
            }
            String link = string(pkg, "link", "");
            String name = string(pkg, "name", "");
            if (link.isEmpty()) {
                continue;
            }
            String sha256 = string(pkg, "checksum", "");
            if (!sha256.matches("[0-9a-fA-F]{64}")) {
                sha256 = "";
            } else {
                sha256 = sha256.toLowerCase(Locale.ROOT);
            }
            JsonObject version = objectOf(asset, "version");
            int major = version == null ? requestedMajor : intOf(version, "major", requestedMajor);
            String semver = version == null ? "" : string(version, "openjdk_version", "");
            if (semver.isEmpty() && version != null) {
                semver = string(version, "semver", "");
            }
            result.add(new Release(
                    major,
                    string(asset, "release_name", name),
                    semver,
                    imageType.toLowerCase(Locale.ROOT),
                    archiveTypeOf(name, link),
                    string(binary, "os", ""),
                    string(binary, "architecture", ""),
                    link,
                    longOf(pkg, "size", -1L),
                    sha256,
                    string(pkg, "checksum_link", ""),
                    name));
        }
        return result;
    }

    /** 由包名/地址推导压缩格式；认不出时按 zip 处理（Windows 默认）。 */
    public static String archiveTypeOf(String name, String link) {
        String probe = (name == null ? "" : name).toLowerCase(Locale.ROOT);
        if (probe.isEmpty() && link != null) {
            probe = link.toLowerCase(Locale.ROOT);
        }
        if (probe.endsWith(".tar.gz") || probe.endsWith(".tgz")) {
            return "tar.gz";
        }
        if (probe.endsWith(".zip")) {
            return "zip";
        }
        return "zip";
    }

    private static JsonObject objectOf(JsonObject parent, String key) {
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonObject()) {
            return null;
        }
        return parent.getAsJsonObject(key);
    }

    private static String string(JsonObject parent, String key, String fallback) {
        if (parent == null || !parent.has(key) || parent.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            String value = parent.get(key).getAsString();
            return value == null || value.isBlank() ? fallback : value;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static long longOf(JsonObject parent, String key, long fallback) {
        if (parent == null || !parent.has(key) || parent.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return parent.get(key).getAsLong();
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static int intOf(JsonObject parent, String key, int fallback) {
        if (parent == null || !parent.has(key) || parent.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return parent.get(key).getAsInt();
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static String userAgent() {
        return "DendriteLauncher/" + System.getProperty("dendrite.version", "dev");
    }

    private static String shortReason(Throwable e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            message = e.getClass().getSimpleName();
        }
        return message.length() > 120 ? message.substring(0, 120) + "…" : message;
    }

    /**
     * 带整体预算的同步求值。
     *
     * <p>与 {@code ContentHttp} 同样的理由：{@code HttpRequest.timeout} 只覆盖响应头，
     * 不覆盖 DNS 解析与响应体读取，所以把整个 {@code send} 放进虚拟线程里用
     * {@code FutureTask} 卡住总预算（HANDOFF §7 第 19 条）。
     */
    private <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("请求被中断");
        }
        FutureTask<HttpResponse<T>> task = new FutureTask<>(() -> http.send(request, handler));
        Thread.ofVirtual().name("dendrite-adoptium-http").start(task);
        try {
            long budget = request.timeout().orElse(REQUEST_TIMEOUT).plusMillis(150).toNanos();
            return task.get(budget, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            HttpTimeoutException timeout = new HttpTimeoutException("网络请求超时：" + request.uri());
            timeout.initCause(e);
            throw timeout;
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            throw e;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HttpTimeoutException timeout) {
                throw timeout;
            }
            if (cause instanceof IOException io) {
                throw io;
            }
            if (cause instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IOException("请求失败", cause);
        }
    }

    /** 供 UI 展示：主版本 → 适用说明。不查网络，纯静态事实。 */
    public static String suits(int majorVersion) {
        Map<Integer, String> hints = new LinkedHashMap<>();
        hints.put(8, "1.16.5 及更早；Pre-Classic～Beta 考古版本必须用 8");
        hints.put(11, "极少数老工具链需要；一般不用装");
        hints.put(17, "1.17 ～ 1.20.4（Forge / Fabric 主流区间）");
        hints.put(21, "1.20.5 ～ 最新正式版；NeoForge 1.21.x 必须用 21");
        hints.put(25, "面向更新的 Java；只有明确要求的版本才需要");
        return hints.getOrDefault(majorVersion, "按官方发布为准");
    }
}
