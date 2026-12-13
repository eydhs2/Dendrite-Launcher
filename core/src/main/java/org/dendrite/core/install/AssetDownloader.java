package org.dendrite.core.install;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.SharedHttp;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * 游戏资源对象（{@code assets/objects}）下载器。
 *
 * <p>为什么单独一个类：资源对象是「五千多个几十 KB 的小文件」，与
 * {@link org.dendrite.core.download.ResumableDownloader} 擅长的「少量大文件分块续传」
 * 是完全不同的负载。实测把它塞进「一次性提交 5404 个任务」的模型会：
 * <ol>
 *   <li>瞬间发起五千多个并发连接（探活 + 分块各一次请求），把镜像/CDN 打到连接超时；</li>
 *   <li>每个文件先探活再分块，小文件付两次网络往返；</li>
 *   <li>失败只计数不报错，安装照样"成功"——用户装完一启动游戏就崩。</li>
 * </ol>
 *
 * <p>这里的策略：
 * <ul>
 *   <li><b>有界并发</b>：固定 {@code workers} 个工作线程从队列里取下一个对象，
 *       并发数包含所有网络 IO（不再有"每文件内部再并发"的叠乘）；</li>
 *   <li><b>单请求</b>：直接 GET 整个对象并流式算 SHA1，一次往返；</li>
 *   <li><b>镜像熔断</b>：某个 host 连续失败 2 次就整体降级为备用源，避免每个文件
 *       先白等一次连接超时（这是实测的主要耗时来源）；</li>
 *   <li><b>第二遍重试</b>：第一遍失败的对象在降级后的候选顺序下再试一次；</li>
 *   <li><b>如实报告</b>：还有失败就返回缺失清单，由安装器决定失败——绝不再"静默成功"。</li>
 * </ul>
 */
public final class AssetDownloader {

    private static final Logger LOG = LoggerFactory.getLogger(AssetDownloader.class);

    private static final int BUFFER_SIZE = 64 * 1024;
    private static final int MAX_REPORTED_FAILURES = 12;
    /**
     * 单对象超时。资源对象都很小（平均几十 KB，最大几 MB），45s 足够；
     * 用 {@code BodyHandlers.ofFile} 时该超时覆盖**整个响应体**，不会像
     * {@code ofInputStream} 那样在"响应头已到、响应体卡死"时无限挂起。
     */
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(45);
    /** 某个源连续失败多少次后，本次下载全程降级为备用源。 */
    private static final int DEMOTE_AFTER_FAILURES = 2;
    /**
     * 响应体"无数据"超时：HTTP 头已经回来了、但响应体 20s 一个字节都不来就主动断开换源。
     *
     * <p>为什么需要它：JDK HttpClient 的 {@code HttpRequest.timeout} 只覆盖到"收到响应头"，
     * 实测存在"响应头到了、响应体永远不来"的连接——旧下载器因此会把一个 worker 挂死
     * （现场看到 0 字节的 .part 卡了十几分钟，整个安装停在那里）。
     */
    private static final long BODY_IDLE_TIMEOUT_MS = 20_000L;
    /** 进度上报节流：文件数步长与时间间隔二者先到者触发。 */
    private static final int PROGRESS_FILE_STEP = 8;
    private static final long PROGRESS_INTERVAL_MS = 400;

    /** 一个资源对象（hash 即相对路径与校验和）。 */
    public record Entry(String hash, long size) {
    }

    /** 下载结果；{@code missing} 非空时调用方必须让安装失败。 */
    public record Result(int total, int downloaded, int reused, int missing, long bytes,
                         List<String> missingSamples, long elapsedMs) {

        /** 实际可用的对象数（下载成功 + 本地已有）。 */
        public int available() {
            return downloaded + reused;
        }
    }

    /** 进度回调（在工作线程上调用，实现必须线程安全且不可阻塞）。 */
    @FunctionalInterface
    public interface ProgressListener {
        void onProgress(int done, int total, String message);
    }

    private final int workers;
    private final HttpClient http;
    private final Function<String, List<String>> candidatesByHash;
    private final Map<String, AtomicInteger> hostFailures = new ConcurrentHashMap<>();
    /** 本次下载中已被判定为不可用、全程排到最后的源（不会被一次成功“洗白”）。 */
    private final java.util.Set<String> degradedHosts = ConcurrentHashMap.newKeySet();

    /** 生产构造：按镜像策略生成候选地址（镜像 / 官方）。 */
    public AssetDownloader(int workers, MirrorRules.Mode mode) {
        // 不用 SharedHttp 的共享客户端：它默认协商 HTTP/2，数千个小对象并发时
        // 单条 h2 连接上的流会被镜像/CDN 卡住（实测有的响应头到了、响应体永远不来）。
        // 实测 HTTP/1.1 多连接最稳，与原 ResumableDownloader 的取舍一致。
        this(workers, newHttpClient(), hash -> assetObjectUrls(hash, mode));
    }

    /** 资源下载专用客户端：HTTP/1.1 + 短连接超时 + 跟随重定向 + 走同一套代理策略。 */
    private static HttpClient newHttpClient() {
        return org.dendrite.core.download.NetworkPolicy.newClientBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    /**
     * 测试 / 诊断用构造：注入 HttpClient 与候选地址生成函数。
     *
     * @param workers           工作线程数（1~32）
     * @param http              HTTP 客户端
     * @param candidatesByHash  hash → 按优先级排好的候选 URL
     */
    public AssetDownloader(int workers, HttpClient http,
                           Function<String, List<String>> candidatesByHash) {
        this.workers = Math.clamp(workers, 1, 32);
        this.http = http;
        this.candidatesByHash = candidatesByHash;
    }

    /** 按镜像策略给出资源对象的候选地址顺序。 */
    public static List<String> assetObjectUrls(String hash, MirrorRules.Mode mode) {
        List<String> mirrorFirst = MirrorRules.assetObjectUrls(MirrorRules.BMCLAPI_ROOT, hash);
        if (mode == MirrorRules.Mode.PREFER_MIRROR) {
            return mirrorFirst;
        }
        // OFFICIAL_ONLY / PREFER_OFFICIAL：官方在前
        List<String> officialFirst = new ArrayList<>(mirrorFirst);
        java.util.Collections.reverse(officialFirst);
        if (mode == MirrorRules.Mode.OFFICIAL_ONLY) {
            return List.of(officialFirst.get(0));
        }
        return officialFirst;
    }

    /**
     * 解析版本 JSON 的资源索引对象表。
     *
     * @return 待下载对象列表（顺序保持索引内的顺序，便于进度稳定）
     */
    public static List<Entry> entries(JsonObject assetIndexJson) {
        List<Entry> entries = new ArrayList<>();
        if (assetIndexJson == null || !assetIndexJson.has("objects")) {
            return entries;
        }
        JsonObject objects = assetIndexJson.getAsJsonObject("objects");
        for (Map.Entry<String, JsonElement> entry : objects.entrySet()) {
            JsonObject object = entry.getValue().getAsJsonObject();
            if (!object.has("hash") || object.get("hash").isJsonNull()) {
                continue;
            }
            String hash = object.get("hash").getAsString();
            if (hash.length() < 2) {
                continue;
            }
            long size = object.has("size") && !object.get("size").isJsonNull()
                    ? object.get("size").getAsLong() : -1;
            entries.add(new Entry(hash, size));
        }
        return entries;
    }

    /**
     * 下载全部资源对象。
     *
     * @param assetIndexJson 资源索引 JSON（{@code indexes/<id>.json}）
     * @param objectsDir     {@code assets/objects}
     * @param listener       进度回调
     * @param cancelled      取消检查
     * @return 下载结果；{@code missing > 0} 表示仍有对象缺失
     * @throws InstallCancelledException 用户取消
     */
    public Result download(JsonObject assetIndexJson, Path objectsDir,
                           ProgressListener listener, BooleanSupplier cancelled) {
        long startedAt = System.nanoTime();
        List<Entry> entries = entries(assetIndexJson);
        int total = entries.size();
        if (total == 0) {
            return new Result(0, 0, 0, 0, 0, List.of(), 0);
        }

        AtomicInteger nextIndex = new AtomicInteger();
        AtomicInteger done = new AtomicInteger();
        AtomicInteger downloaded = new AtomicInteger();
        AtomicInteger reused = new AtomicInteger();
        AtomicLong bytes = new AtomicLong();
        ConcurrentLinkedQueue<String> failed = new ConcurrentLinkedQueue<>();
        AtomicBoolean cancelledFlag = new AtomicBoolean();
        AtomicLong lastProgressAt = new AtomicLong(System.nanoTime());

        LOG.info("资源对象下载开始：{} 个对象，并发 {}（单对象单请求，镜像策略见候选顺序）",
                total, workers);

        ExecutorService pool = Executors.newFixedThreadPool(workers, runnable -> {
            Thread thread = new Thread(runnable, "dendrite-assets-worker");
            thread.setDaemon(true);
            return thread;
        });
        try {
            List<java.util.concurrent.Future<?>> futures = new ArrayList<>(workers);
            for (int i = 0; i < workers; i++) {
                futures.add(pool.submit(() -> {
                    while (true) {
                        if (cancelled != null && cancelled.getAsBoolean()) {
                            cancelledFlag.set(true);
                            return null;
                        }
                        int index = nextIndex.getAndIncrement();
                        if (index >= total) {
                            return null;
                        }
                        Entry entry = entries.get(index);
                        try {
                            if (fetch(entry, objectsDir)) {
                                downloaded.incrementAndGet();
                                if (entry.size() > 0) {
                                    bytes.addAndGet(entry.size());
                                }
                            } else {
                                reused.incrementAndGet();
                            }
                        } catch (IOException e) {
                            failed.add(entry.hash());
                            LOG.debug("资源对象下载失败：{}（{}）", shortHash(entry.hash()), e.toString());
                        }
                        int current = done.incrementAndGet();
                        maybeReportProgress(listener, current, total, entry, lastProgressAt);
                    }
                }));
            }
            for (var future : futures) {
                try {
                    future.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InstallCancelledException("资源下载被中断");
                } catch (java.util.concurrent.ExecutionException e) {
                    LOG.warn("资源下载工作线程异常（不影响其它对象）：{}", e.getCause() == null
                            ? e.toString() : e.getCause().toString());
                }
            }
        } finally {
            pool.shutdownNow();
            try {
                pool.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        if (cancelledFlag.get()) {
            throw new InstallCancelledException("资源下载已取消");
        }

        // ---- 第二遍：对失败对象再试一次（此时镜像已熔断，候选顺序多半已翻到官方）----
        if (!failed.isEmpty()) {
            List<String> retry = new ArrayList<>(failed);
            failed.clear();
            LOG.info("资源对象第二遍重试：{} 个", retry.size());
            Map<String, Entry> byHash = new java.util.HashMap<>();
            for (Entry entry : entries) {
                byHash.put(entry.hash(), entry);
            }
            for (String hash : retry) {
                if (cancelled != null && cancelled.getAsBoolean()) {
                    throw new InstallCancelledException("资源下载已取消");
                }
                Entry entry = byHash.get(hash);
                if (entry == null) {
                    continue;
                }
                try {
                    if (fetch(entry, objectsDir)) {
                        downloaded.incrementAndGet();
                        if (entry.size() > 0) {
                            bytes.addAndGet(entry.size());
                        }
                    } else {
                        reused.incrementAndGet();
                    }
                    int current = done.incrementAndGet();
                    maybeReportProgress(listener, current, total, entry, lastProgressAt);
                } catch (IOException e) {
                    failed.add(hash);
                }
            }
        }

        int missing = failed.size();
        List<String> samples = new ArrayList<>();
        for (String hash : failed) {
            if (samples.size() >= MAX_REPORTED_FAILURES) {
                break;
            }
            samples.add(shortHash(hash) + "…");
        }
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;
        LOG.info("资源对象下载结束：共 {}，下载 {}，本地已有 {}，失败 {}，耗时 {}ms",
                total, downloaded.get(), reused.get(), missing, elapsedMs);
        if (missing > 0) {
            LOG.warn("有 {} 个资源对象下载失败（例如 {}）", missing, samples);
        }
        if (listener != null) {
            listener.onProgress(total, total, "游戏资源就绪：" + (total - missing) + "/" + total);
        }
        return new Result(total, downloaded.get(), reused.get(), missing, bytes.get(),
                List.copyOf(samples), elapsedMs);
    }

    private void maybeReportProgress(ProgressListener listener, int done, int total,
                                     Entry entry, AtomicLong lastProgressAt) {
        if (listener == null) {
            return;
        }
        long now = System.nanoTime();
        boolean byCount = done % PROGRESS_FILE_STEP == 0;
        boolean byTime = (now - lastProgressAt.get()) / 1_000_000L >= PROGRESS_INTERVAL_MS;
        if (!byCount && !byTime && done < total) {
            return;
        }
        lastProgressAt.set(now);
        int percent = (int) Math.round(done * 100.0 / Math.max(1, total));
        listener.onProgress(done, total,
                "正在下载游戏资源 " + done + "/" + total + "（" + percent + "%）");
    }

    // ------------------------------------------------------------------
    //  单个对象
    // ------------------------------------------------------------------

    /**
     * 获取一个对象。
     *
     * @return true = 本次真正下载；false = 本地已有且校验通过
     * @throws IOException 所有候选源都失败
     */
    private boolean fetch(Entry entry, Path objectsDir) throws IOException {
        Path destination = objectsDir.resolve(entry.hash().substring(0, 2)).resolve(entry.hash());
        if (satisfied(destination, entry)) {
            return false;
        }
        List<String> candidates = candidatesByHash.apply(entry.hash());
        if (candidates == null || candidates.isEmpty()) {
            throw new IOException("没有可用的下载地址：" + entry.hash());
        }
        List<String> ordered = orderByHealth(candidates);
        IOException last = null;
        for (String url : ordered) {
            String host = hostOf(url);
            try {
                fetchOne(url, destination, entry);
                return true;
            } catch (IOException e) {
                if (host != null) {
                    int count = hostFailures.computeIfAbsent(host, key -> new AtomicInteger())
                            .incrementAndGet();
                    if (count >= DEMOTE_AFTER_FAILURES && degradedHosts.add(host)) {
                        LOG.warn("资源源 {} 连续失败 {} 次，本次安装全程降级为备用源", host, count);
                    }
                }
                last = e;
            }
        }
        throw last == null ? new IOException("没有可用的下载地址：" + entry.hash()) : last;
    }

    /** 已存在的对象：大小一致且 SHA1 命中才算可用。 */
    static boolean satisfied(Path file, Entry entry) {
        if (!Files.isRegularFile(file)) {
            return false;
        }
        try {
            long size = Files.size(file);
            if (entry.size() > 0 && size != entry.size()) {
                return false;
            }
            return sha1Of(file).equals(entry.hash());
        } catch (IOException e) {
            return false;
        }
    }

    private void fetchOne(String url, Path destination, Entry entry) throws IOException {
        Path part = destination.resolveSibling(destination.getFileName() + ".part");
        try {
            Files.createDirectories(destination.getParent());
        } catch (IOException e) {
            throw new IOException("无法创建资源目录：" + destination.getParent(), e);
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", SharedHttp.USER_AGENT)
                .timeout(REQUEST_TIMEOUT)
                .GET()
                .build();
        HttpResponse<InputStream> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            deleteQuietly(part);
            throw new IOException("下载被中断 @" + url, e);
        } catch (IOException | RuntimeException e) {
            deleteQuietly(part);
            throw new IOException("请求失败 @" + url + "：" + e.getMessage(), e);
        }
        int status = response.statusCode();
        if (status < 200 || status >= 300) {
            closeQuietly(response.body());
            deleteQuietly(part);
            throw new IOException("HTTP " + status + " @" + url);
        }

        MessageDigest digest = sha1Digest();
        long written = 0;
        InputStream in = response.body();
        java.util.concurrent.atomic.AtomicLong lastActivity =
                new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());
        java.util.concurrent.atomic.AtomicBoolean finished =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        // 看门狗：响应体长时间没有新字节就关闭连接，让阻塞中的 read 抛错走换源/重试
        Thread watchdog = Thread.ofVirtual().name("dendrite-assets-idle").start(() -> {
            while (!finished.get()) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                }
                if (System.currentTimeMillis() - lastActivity.get() > BODY_IDLE_TIMEOUT_MS) {
                    closeQuietly(in);
                    return;
                }
            }
        });
        try (InputStream body = in;
             OutputStream out = Files.newOutputStream(part,
                     StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                     StandardOpenOption.WRITE)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = body.read(buffer)) > 0) {
                lastActivity.set(System.currentTimeMillis());
                digest.update(buffer, 0, read);
                out.write(buffer, 0, read);
                written += read;
            }
        } catch (IOException e) {
            deleteQuietly(part);
            throw new IOException("读取响应体失败 @" + url + "：" + e.getMessage(), e);
        } finally {
            finished.set(true);
            watchdog.interrupt();
        }

        if (entry.size() > 0 && written != entry.size()) {
            deleteQuietly(part);
            throw new IOException("大小不符 @" + url + "：期望 " + entry.size() + "，实际 " + written);
        }
        String actual = HexFormat.of().formatHex(digest.digest()).toLowerCase(Locale.ROOT);
        if (!entry.hash().equals(actual)) {
            deleteQuietly(part);
            throw new IOException("SHA1 校验失败 @" + url + "：期望 " + entry.hash() + "，实际 " + actual);
        }
        moveIntoPlace(part, destination);
    }

    // ------------------------------------------------------------------
    //  镜像健康
    // ------------------------------------------------------------------

    private List<String> orderByHealth(List<String> candidates) {
        if (hostFailures.isEmpty() && degradedHosts.isEmpty()) {
            return candidates;
        }
        List<String> healthy = new ArrayList<>(candidates.size());
        List<String> degraded = new ArrayList<>(0);
        for (String url : candidates) {
            String host = hostOf(url);
            AtomicInteger counter = host == null ? null : hostFailures.get(host);
            if (host != null && (degradedHosts.contains(host)
                    || (counter != null && counter.get() >= DEMOTE_AFTER_FAILURES))) {
                degraded.add(url);
            } else {
                healthy.add(url);
            }
        }
        if (degraded.isEmpty()) {
            return candidates;
        }
        healthy.addAll(degraded);
        return healthy;
    }

    private static String hostOf(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host == null) {
                return null;
            }
            // 带上端口：同一台机器上不同端口的源在诊断/测试里是不同来源
            return uri.getPort() > 0 ? host + ":" + uri.getPort() : host;
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    //  工具
    // ------------------------------------------------------------------

    /** 流式计算文件 SHA1（小写十六进制）。 */
    public static String sha1Of(Path file) throws IOException {
        MessageDigest digest = sha1Digest();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = in.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest()).toLowerCase(Locale.ROOT);
    }

    private static MessageDigest sha1Digest() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支持 SHA-1", e);
        }
    }

    private static void moveIntoPlace(Path part, Path destination) throws IOException {
        try {
            Files.move(part, destination, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(part, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            LOG.debug("删除失败：{}", path);
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in == null) {
            return;
        }
        try {
            in.close();
        } catch (IOException ignored) {
            // 关闭失败没有可做的补救
        }
    }

    private static String shortHash(String hash) {
        return hash.length() <= 8 ? hash : hash.substring(0, 8);
    }
}
