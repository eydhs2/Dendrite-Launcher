package org.dendrite.core.download;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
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
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 支持多线程分块、断点续传与 SHA1 校验的 HTTP 下载器。
 *
 * <p>设计要点：
 * <ul>
 *   <li><b>分块并行</b>：通过 {@code Range: bytes=a-b} 把文件切成若干块，用虚拟线程并行拉取，
 *       共享一个 {@link FileChannel} 做定位写入（定位写是线程安全的）。</li>
 *   <li><b>断点续传</b>：进度记录在 {@code <文件>.part.json}，重启后从各块已完成偏移继续。
 *       元数据与 URL / 总大小 / 块大小任一不匹配则整体重来，避免错拼。</li>
 *   <li><b>失败重试</b>：单块失败按 {@code maxRetries} 次退避重试，且**从该块已完成处续传**，
 *       不浪费已下载字节。</li>
 *   <li><b>完整性</b>：全部块完成后流式计算 SHA1；不匹配则删除 .part 并整体重试。</li>
 * </ul>
 *
 * <p>已知限制（后续可改进，已记入 PROJECT_REQUIREMENTS.md 风险表）：
 * 单请求超时采用 {@code chunkTimeout}，因此当网络极慢且块较大时可能误判超时。
 * 当前通过把块上限压到 16MiB 控制该风险。
 */
public final class ResumableDownloader implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ResumableDownloader.class);

    private static final String USER_AGENT = "DendriteLauncher/0.1";
    private static final long MIN_CHUNK_SIZE = 1L << 20;   // 1 MiB
    private static final long MAX_CHUNK_SIZE = 16L << 20;  // 16 MiB
    private static final int BUFFER_SIZE = 64 * 1024;
    private static final long PROGRESS_INTERVAL_MS = 200;
    private static final long META_FLUSH_INTERVAL_MS = 3000;

    private final HttpClient http;
    private final ExecutorService chunkExecutor;
    private final Semaphore connectionPermits;
    private final Gson gson = new GsonBuilder().create();
    private final int maxConnections;
    private final int maxRetries;
    private final Duration chunkTimeout;

    /**
     * 每个 host 的连续失败次数，用于**镜像熔断**。
     *
     * <p>实测动机：BMCLAPI 的 {@code /maven/} 端点在部分网络下会反复连接超时。
     * 若不熔断，每个文件都要先白等一次超时再回退官方源——一个 8 文件的安装
     * 会因此从几秒变成几分钟。连续失败达到阈值的 host 会被降级到候选末尾，
     * 一旦成功立即恢复。
     */
    private final java.util.concurrent.ConcurrentHashMap<String, AtomicInteger> hostFailures =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final int UNHEALTHY_THRESHOLD = 2;

    public ResumableDownloader() {
        this(8, 3);
    }

    /**
     * @param maxConnections 单文件并行连接数上限（1~32）
     * @param maxRetries     单块失败重试次数
     */
    public ResumableDownloader(int maxConnections, int maxRetries) {
        this.maxConnections = Math.clamp(maxConnections, 1, 32);
        this.maxRetries = Math.max(0, maxRetries);
        // 分块数与并发连接数是两件事：块可以切很多，但同时发起的最多 maxConnections 个。
        this.connectionPermits = new Semaphore(this.maxConnections);
        this.chunkTimeout = Duration.ofMinutes(5);
        this.http = NetworkPolicy.newClientBuilder()
                .version(HttpClient.Version.HTTP_1_1) // 镜像站对 HTTP/1.1 支持最稳
                .followRedirects(HttpClient.Redirect.NORMAL)
                // 连接超时不宜过长：坏镜像会让每个文件白等一次（4s = 与元数据层一致）。
                // 另有按 host 的连续失败熔断，坏镜像最多白等两次就会被降级到候选末尾。
                .connectTimeout(Duration.ofSeconds(4))
                .build();
        // Java 21 虚拟线程：阻塞式读流不占用平台线程
        this.chunkExecutor = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("dendrite-dl-", 0).factory());
    }

    /**
     * 依次尝试候选地址，返回首个成功结果。
     *
     * @throws DownloadException 所有候选都失败时抛出
     */
    public DownloadResult download(DownloadSpec spec, DownloadListener listener) {
        long startedAt = System.nanoTime();

        // 目标文件已存在且 SHA1 命中 → 直接复用（最常见的"重复安装"场景）
        if (spec.sha1() != null && Files.isRegularFile(spec.destination())) {
            String actual = sha1Of(spec.destination());
            if (spec.sha1().equals(actual)) {
                return new DownloadResult(spec.destination(), Files.exists(spec.destination())
                        ? sizeOf(spec.destination()) : 0, actual,
                        "", 0, 0, elapsedMs(startedAt), true);
            }
        }

        List<String> failures = new ArrayList<>();
        List<String> ordered = orderByHealth(spec.candidateUrls());
        for (String url : ordered) {
            String host = hostOf(url);
            try {
                DownloadResult result = attempt(URI.create(url), spec, listener, startedAt);
                if (host != null) {
                    hostFailures.remove(host);   // 恢复健康，下次重新优先
                }
                if (!failures.isEmpty()) {
                    LOG.info("下载 {} 在第 {} 个候选源成功（前序失败：{}）",
                            spec.id(), ordered.indexOf(url) + 1, failures);
                }
                return result;
            } catch (IOException | RuntimeException e) {
                if (host != null) {
                    int count = hostFailures
                            .computeIfAbsent(host, k -> new AtomicInteger())
                            .incrementAndGet();
                    if (count == UNHEALTHY_THRESHOLD) {
                        LOG.warn("镜像 {} 连续失败 {} 次，本轮已降级为备用源", host, count);
                    }
                }
                failures.add(url + " -> " + e.getMessage());
                LOG.warn("候选源失败 {} : {}", url, e.toString());
            }
        }
        throw new DownloadException("所有候选源均下载失败：" + spec.id() + " " + failures, true);
    }

    /** 把健康的 host 排在前面（保持原有相对顺序）。 */
    private List<String> orderByHealth(List<String> candidates) {
        if (hostFailures.isEmpty()) {
            return candidates;
        }
        List<String> healthy = new ArrayList<>(candidates.size());
        List<String> degraded = new ArrayList<>(0);
        for (String url : candidates) {
            String host = hostOf(url);
            AtomicInteger counter = host == null ? null : hostFailures.get(host);
            if (counter != null && counter.get() >= UNHEALTHY_THRESHOLD) {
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
            return URI.create(url).getHost();
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------
    //  单次尝试：预检 → 规划分块 → 并行下载 → 校验 → 落盘
    // ------------------------------------------------------------------

    private DownloadResult attempt(URI uri, DownloadSpec spec, DownloadListener listener, long startedAt)
            throws IOException {

        Path dest = spec.destination().toAbsolutePath();
        Path parent = dest.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path part = dest.resolveSibling(dest.getFileName() + ".part");
        Path metaPath = dest.resolveSibling(dest.getFileName() + ".part.json");

        Probe probe = probe(uri);
        long total = probe.totalSize() >= 0 ? probe.totalSize() : spec.sizeBytes();

        List<Chunk> chunks = planChunks(uri, total, probe.supportsRanges(), part, metaPath);
        long alreadyDone = chunks.stream().mapToLong(c -> c.done.get()).sum();

        AtomicLong counter = new AtomicLong(alreadyDone);
        AtomicInteger active = new AtomicInteger();
        AtomicBoolean finished = new AtomicBoolean(false);

        Thread reporter = startReporter(spec, listener, counter, active, total, chunks.size(),
                finished, chunks, uri, metaPath);

        try (FileChannel ch = FileChannel.open(part,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {

            if (total > 0) {
                // 预分配：避免多线程写时反复扩文件，同时让 .part 体积即最终体积
                ch.truncate(total);
            }

            List<Callable<Void>> tasks = new ArrayList<>(chunks.size());
            for (Chunk chunk : chunks) {
                tasks.add(() -> {
                    downloadChunk(ch, uri, chunk, counter, active, total);
                    return null;
                });
            }

            List<Future<Void>> futures = new ArrayList<>(tasks.size());
            for (Callable<Void> task : tasks) {
                futures.add(chunkExecutor.submit(task));
            }
            for (Future<Void> future : futures) {
                awaitChunk(future);
            }
        } finally {
            finished.set(true);
            reporter.interrupt();
        }

        // 校验
        String actualSha1 = sha1Of(part);
        if (spec.sha1() != null && !spec.sha1().equals(actualSha1)) {
            deleteQuietly(part);
            deleteQuietly(metaPath);
            throw new DownloadException(
                    "SHA1 校验失败：" + spec.id() + " 期望 " + spec.sha1() + " 实际 " + actualSha1, true);
        }

        // 原子落盘
        moveIntoPlace(part, dest);
        deleteQuietly(metaPath);

        long bytes = sizeOf(dest);
        return new DownloadResult(dest, bytes, actualSha1, uri.toString(),
                chunks.size(), alreadyDone, elapsedMs(startedAt), false);
    }

    private Thread startReporter(DownloadSpec spec, DownloadListener listener, AtomicLong counter,
                                 AtomicInteger active, long total, int chunkCount,
                                 AtomicBoolean finished, List<Chunk> chunks, URI uri, Path metaPath) {
        return Thread.ofVirtual().name("dendrite-dl-reporter").start(() -> {
            long lastBytes = counter.get();
            long lastAt = System.nanoTime();
            long lastFlush = System.nanoTime();
            while (!finished.get()) {
                try {
                    Thread.sleep(PROGRESS_INTERVAL_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                long now = System.nanoTime();
                long bytes = counter.get();
                long dtMs = Math.max(1, (now - lastAt) / 1_000_000L);
                long bps = (bytes - lastBytes) * 1000L / dtMs;
                long remaining = total > 0 ? total - bytes : -1;
                long eta = (bps > 0 && remaining > 0) ? remaining / bps : -1;

                try {
                    listener.onProgress(new DownloadProgress(spec.id(), bytes, total, bps, eta,
                            chunkCount, active.get()));
                } catch (RuntimeException e) {
                    LOG.debug("进度回调异常，已忽略", e);
                }

                lastBytes = bytes;
                lastAt = now;

                // 周期性持久化续传元数据（进程被强杀时最多丢一次刷盘窗口）
                if ((now - lastFlush) / 1_000_000L >= META_FLUSH_INTERVAL_MS) {
                    persistResume(metaPath, uri, total, chunks);
                    lastFlush = now;
                }
            }
        });
    }

    private static void awaitChunk(Future<Void> future) throws IOException {
        try {
            future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("下载被中断", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException io) {
                throw io;
            }
            throw new IOException(cause == null ? e : cause);
        }
    }

    // ------------------------------------------------------------------
    //  分块下载
    // ------------------------------------------------------------------

    private void downloadChunk(FileChannel ch, URI uri, Chunk chunk,
                               AtomicLong counter, AtomicInteger active, long total) throws IOException {
        int attemptNo = 0;
        while (true) {
            long pos = chunk.start + chunk.done.get();
            long endInclusive = chunk.end;
            if (pos > endInclusive) {
                return; // 该块已完成
            }
            try {
                fetchRange(ch, uri, chunk, pos, endInclusive, counter, active, total);
                return;
            } catch (IOException e) {
                attemptNo++;
                if (attemptNo > maxRetries) {
                    throw new IOException("分块下载失败（块起 " + chunk.start + "，已重试 "
                            + maxRetries + " 次）：" + e.getMessage(), e);
                }
                LOG.debug("分块重试 {}/{}（块起 {}，从 {} 继续）：{}",
                        attemptNo, maxRetries, chunk.start, pos, e.toString());
                try {
                    Thread.sleep(Math.min(2000L, 250L * attemptNo));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IOException("下载被中断", ie);
                }
            }
        }
    }

    private void fetchRange(FileChannel ch, URI uri, Chunk chunk, long from, long toInclusive,
                            AtomicLong counter, AtomicInteger active, long total) throws IOException {
        HttpRequest.Builder rb = HttpRequest.newBuilder(uri)
                .header("User-Agent", USER_AGENT)
                .timeout(chunkTimeout)
                .GET();
        if (from > 0 || toInclusive < Long.MAX_VALUE - 1) {
            rb.header("Range", "bytes=" + from + "-" + toInclusive);
        }

        active.incrementAndGet();
        try {
            // 真正的并发上限在这里生效：块任务可以很多，但同时活的连接不超过 maxConnections。
            acquireConnectionPermit();
            try {
                HttpResponse<InputStream> response =
                        http.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
                int code = response.statusCode();

                try (InputStream in = response.body()) {
                    if (code == 200) {
                        // 服务端忽略了 Range：只有要求全量（from==0）时才能安全使用，
                        // 否则已写入的前缀会被错误覆盖。
                        if (from != 0) {
                            throw new IOException("服务端忽略了 Range 请求（HTTP 200），无法续传");
                        }
                    } else if (code != 206) {
                        throw new IOException("HTTP " + code + " @" + uri);
                    }

                    long written = from;
                    byte[] buffer = new byte[BUFFER_SIZE];
                    int n;
                    while ((n = in.read(buffer)) > 0) {
                        long room = toInclusive - written + 1;
                        if (room <= 0) {
                            break;
                        }
                        int take = (int) Math.min(n, room);
                        ByteBuffer bb = ByteBuffer.wrap(buffer, 0, take);
                        long offset = written;
                        while (bb.hasRemaining()) {
                            offset += ch.write(bb, offset);
                        }
                        written += take;
                        chunk.done.addAndGet(take);
                        counter.addAndGet(take);
                    }

                    boolean reachedEnd = written > toInclusive;
                    boolean sizeUnknown = total <= 0;
                    if (!reachedEnd && !(sizeUnknown && written > from)) {
                        throw new IOException("连接提前关闭，仍缺 " + (toInclusive - written + 1) + " 字节");
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("下载被中断", e);
            } finally {
                connectionPermits.release();
            }
        } finally {
            active.decrementAndGet();
        }
    }

    private void acquireConnectionPermit() throws IOException {
        try {
            connectionPermits.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("等待下载连接许可时被中断", e);
        }
    }

    // ------------------------------------------------------------------
    //  预检与分块规划
    // ------------------------------------------------------------------

    private record Probe(boolean supportsRanges, long totalSize) {
    }

    private Probe probe(URI uri) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header("User-Agent", USER_AGENT)
                .header("Range", "bytes=0-0")
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();
        try {
            // 预检同样要占连接许可：否则「批量下载 N 个文件」时会瞬间发出 N 个预检请求，
            // 把镜像/CDN 打到连接超时（实测 60+ 并发预检即出现 msal4j 等库"所有候选源都失败"）。
            // 真正下载分块时还会再取一次许可，两次之间会释放，不会自锁。
            HttpResponse<InputStream> response;
            acquireConnectionPermit();
            try {
                response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
                try (InputStream in = response.body()) {
                    in.transferTo(OutputStream.nullOutputStream());
                }
            } finally {
                connectionPermits.release();
            }
            int code = response.statusCode();
            if (code == 206) {
                String contentRange = response.headers().firstValue("Content-Range").orElse("");
                return new Probe(true, parseTotalFromContentRange(contentRange));
            }
            if (code == 200) {
                long len = response.headers().firstValueAsLong("Content-Length").orElse(-1L);
                return new Probe(false, len);
            }
            throw new IOException("预检请求失败 HTTP " + code + " @" + uri);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("预检被中断", e);
        }
    }

    /** 解析 {@code bytes 0-0/12345} 中的总大小；无法解析返回 -1。 */
    private static long parseTotalFromContentRange(String contentRange) {
        if (contentRange == null) {
            return -1;
        }
        int slash = contentRange.lastIndexOf('/');
        if (slash < 0 || slash == contentRange.length() - 1) {
            return -1;
        }
        try {
            return Long.parseLong(contentRange.substring(slash + 1).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * 计算分块大小。包内可见，便于测试复现与 UI 预估并发连接数。
     *
     * @param total          文件总大小
     * @param maxConnections 期望并发连接数
     * @return 每块字节数
     */
    static long chunkSizeFor(long total, int maxConnections) {
        if (total <= 0 || maxConnections <= 1) {
            return Math.max(total, MIN_CHUNK_SIZE);
        }
        int desired = (int) Math.ceil((double) total / MIN_CHUNK_SIZE);
        int effective = Math.max(1, Math.min(maxConnections, desired));
        return Math.clamp(total / effective, MIN_CHUNK_SIZE, MAX_CHUNK_SIZE);
    }

    /** 分块游标。{@code done} 为块内已完成字节数，供续传使用。 */    private static final class Chunk {
        final long start;
        final long end; // 含
        final AtomicLong done;

        Chunk(long start, long end, long done) {
            this.start = start;
            this.end = end;
            this.done = new AtomicLong(done);
        }
    }

    private List<Chunk> planChunks(URI uri, long total, boolean supportsRanges, Path part, Path metaPath) {
        if (!supportsRanges || total <= 0 || maxConnections == 1) {
            // 单连接：不支持 Range 时无法续传，已存在的 .part 内容不可信，从头来。
            return List.of(new Chunk(0, total > 0 ? total - 1 : Long.MAX_VALUE - 1, 0));
        }

        long chunkSize = chunkSizeFor(total, maxConnections);

        int count = (int) ((total + chunkSize - 1) / chunkSize);
        long[] dones = loadResume(metaPath, part, uri, total, chunkSize, count);

        List<Chunk> chunks = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long start = (long) i * chunkSize;
            long end = Math.min(start + chunkSize - 1, total - 1);
            long done = dones == null ? 0 : dones[i];
            if (done > end - start + 1) {
                done = 0; // 元数据不可信，保守重来
            }
            chunks.add(new Chunk(start, end, done));
        }
        return chunks;
    }

    // ------------------------------------------------------------------
    //  断点续传元数据
    // ------------------------------------------------------------------

    private record ResumeMeta(String url, long totalSize, long chunkSize, long[] dones) {
    }

    private long[] loadResume(Path metaPath, Path part, URI uri, long total, long chunkSize, int count) {
        if (!Files.isRegularFile(metaPath) || !Files.isRegularFile(part)) {
            return null;
        }
        try {
            ResumeMeta meta = gson.fromJson(Files.readString(metaPath), ResumeMeta.class);
            if (meta == null
                    || !uri.toString().equals(meta.url())
                    || meta.totalSize() != total
                    || meta.chunkSize() != chunkSize
                    || meta.dones() == null
                    || meta.dones().length != count) {
                LOG.info("续传元数据与当前下载不匹配，将从头下载：{}", metaPath);
                return null;
            }
            return meta.dones();
        } catch (IOException | JsonSyntaxException e) {
            LOG.warn("续传元数据损坏，将从头下载：{}", metaPath, e);
            return null;
        }
    }

    private void persistResume(Path metaPath, URI uri, long total, List<Chunk> chunks) {
        try {
            long chunkSize = chunks.size() > 1 ? chunks.get(1).start - chunks.get(0).start : total;
            long[] dones = new long[chunks.size()];
            for (int i = 0; i < chunks.size(); i++) {
                dones[i] = chunks.get(i).done.get();
            }
            String json = gson.toJson(new ResumeMeta(uri.toString(), total, chunkSize, dones));
            Path tmp = metaPath.resolveSibling(metaPath.getFileName() + ".tmp");
            Files.writeString(tmp, json);
            Files.move(tmp, metaPath, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            LOG.debug("写入续传元数据失败（不影响本次下载）：{}", metaPath, e);
        }
    }

    // ------------------------------------------------------------------
    //  工具
    // ------------------------------------------------------------------

    /** 流式计算文件 SHA1（小写十六进制）。 */
    public static String sha1Of(Path file) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    digest.update(buffer, 0, n);
                }
            }
            return HexFormat.of().formatHex(digest.digest()).toLowerCase(Locale.ROOT);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支持 SHA-1", e);
        } catch (IOException e) {
            throw new DownloadException("计算 SHA1 失败：" + file, false, e);
        }
    }

    private static void moveIntoPlace(Path part, Path dest) throws IOException {
        try {
            Files.move(part, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            // 某些文件系统不支持原子移动（如部分网络盘），退化为普通移动
            Files.move(part, dest, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            LOG.debug("删除失败：{}", path, e);
        }
    }

    private static long sizeOf(Path path) {
        try {
            return Files.size(path);
        } catch (IOException e) {
            return -1;
        }
    }

    private static long elapsedMs(long startedAtNanos) {
        return (System.nanoTime() - startedAtNanos) / 1_000_000L;
    }

    @Override
    public void close() {
        chunkExecutor.shutdownNow();
        try {
            chunkExecutor.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
