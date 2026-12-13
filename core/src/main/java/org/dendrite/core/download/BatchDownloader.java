package org.dendrite.core.download;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/**
 * 多文件并发下载器：把「装一次游戏要下几十上百个文件」从串行排队变成并行。
 *
 * <p>为什么单独一层而不是改 {@link ResumableDownloader}：
 * <ul>
 *   <li>{@code ResumableDownloader} 负责**单个文件**的健壮性（分块、续传、镜像回退、SHA1），
 *       这部分已经很复杂，动它风险大；</li>
 *   <li>安装慢的真正原因往往是"文件之间串行"——每个文件只有几十 KB 到几 MB，
 *       单文件分成 8 块都没意义，但几十个文件一起下就快得多。</li>
 * </ul>
 *
 * <p>连接数怎么控：{@code ResumableDownloader} 内部有一个全局连接信号量，
 * 所以即便这里并发跑 6 个文件，真实并发连接数仍受它约束，
 * 不会出现"6 文件 × 8 分块 = 48 条连接"把路由打爆的情况。
 *
 * <p>取消：{@code cancelled} 变 true 后不再派发新文件，已在跑的文件下完当前分块即退出，
 * 最后抛 {@link CancellationException} 由调用方翻译。
 */
public final class BatchDownloader {

    private static final Logger LOG = LoggerFactory.getLogger(BatchDownloader.class);

    /** 单个待下载文件。 */
    public record Item(String id, List<String> urls, Path destination, String sha1, long sizeBytes,
                       boolean optional) {
        public Item {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("id 不能为空");
            }
            urls = urls == null ? List.of() : List.copyOf(urls);
            if (destination == null) {
                throw new IllegalArgumentException("destination 不能为空");
            }
        }

        public static Item of(String id, List<String> urls, Path destination, String sha1, long sizeBytes) {
            return new Item(id, urls, destination, sha1, sizeBytes, false);
        }
    }

    /** 聚合进度回调（可能被多个下载线程同时调用，实现必须线程安全且非阻塞）。 */
    public interface Listener {

        /**
         * @param id            当前有进展的文件
         * @param progress      该文件的进度快照
         * @param filesDone     已完成文件数（不含当前）
         * @param filesTotal    总文件数
         * @param bytesCompleted 已完成文件的累计字节
         */
        void onProgress(String id, DownloadProgress progress, int filesDone, int filesTotal,
                        long bytesCompleted);

        /** 可选文件失败（致命失败会直接抛异常，不会走这里）。 */
        default void onSkipped(String id, String reason) {
        }

        Listener NOOP = (id, progress, done, total, bytes) -> {
        };
    }

    /** 汇总结果。 */
    public record Result(long bytes, int completed, int skipped) {
    }

    private final ResumableDownloader downloader;
    private final int fileConcurrency;

    public BatchDownloader(ResumableDownloader downloader, int fileConcurrency) {
        this.downloader = downloader;
        this.fileConcurrency = Math.max(1, Math.min(16, fileConcurrency));
    }

    /**
     * 并发下载全部文件。
     *
     * @param items  待下载列表（顺序即派发顺序，大的排前面能更早利用满带宽）
     * @param listener 聚合进度
     * @param cancelled 取消旗标
     * @throws CancellationException 用户取消
     */
    public Result downloadAll(List<Item> items, Listener listener, BooleanSupplier cancelled)
            throws InterruptedException {
        if (items == null || items.isEmpty()) {
            return new Result(0, 0, 0);
        }
        Listener sink = listener == null ? Listener.NOOP : listener;

        // 大文件先下：把最慢的活先开起来，否则最后收尾会卡在一个几十 MB 的 jar 上
        List<Item> ordered = new ArrayList<>(items);
        ordered.sort((a, b) -> Long.compare(b.sizeBytes(), a.sizeBytes()));

        int total = ordered.size();
        AtomicInteger done = new AtomicInteger();
        AtomicInteger skipped = new AtomicInteger();
        AtomicLong bytesDone = new AtomicLong();
        ConcurrentLinkedQueue<String> failures = new ConcurrentLinkedQueue<>();

        // 关键：**真正限制同时进行的文件数**。
        // 历史实现把所有任务一次性 submit 到 thread-per-task 执行器，虽然日志写着
        // "并发 6"，实际是几十个文件同时 probe——实测会把镜像/CDN 打到连接超时，
        // 进而让某些库文件"所有候选源都失败"、整次安装失败。
        int threads = Math.min(fileConcurrency, total);
        LOG.info("批量下载：{} 个文件，并发 {}（单文件内部仍分块 + 续传）", total, threads);

        ExecutorService pool = Executors.newFixedThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable, "dendrite-batch-dl");
            thread.setDaemon(true);
            return thread;
        });
        java.util.concurrent.atomic.AtomicReference<RuntimeException> failure =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicInteger nextIndex = new java.util.concurrent.atomic.AtomicInteger();
        try {
            List<Future<?>> futures = new ArrayList<>(threads);
            for (int worker = 0; worker < threads; worker++) {
                futures.add(pool.submit(() -> {
                    while (true) {
                        if (cancelled != null && cancelled.getAsBoolean()) {
                            throw new CancellationException("批量下载已取消");
                        }
                        int index = nextIndex.getAndIncrement();
                        if (index >= total) {
                            return;
                        }
                        Item item = ordered.get(index);
                        try {
                            long bytes = downloader.download(
                                            new DownloadSpec(item.id(), item.urls(), item.destination(),
                                                    item.sha1(), item.sizeBytes()),
                                            progress -> sink.onProgress(item.id(), progress,
                                                    done.get(), total, bytesDone.get()))
                                    .bytes();
                            bytesDone.addAndGet(bytes);
                            done.incrementAndGet();
                        } catch (RuntimeException e) {
                            if (cancelled != null && cancelled.getAsBoolean()) {
                                throw new CancellationException("批量下载已取消");
                            }
                            if (item.optional()) {
                                skipped.incrementAndGet();
                                done.incrementAndGet();
                                failures.add(item.id() + "：" + shortReason(e));
                                sink.onSkipped(item.id(), shortReason(e));
                                LOG.warn("可选文件下载失败（已跳过）：{} — {}", item.id(), e.toString());
                                continue;
                            }
                            // 不立刻中断其它文件：让已下完的字节落盘，下次安装能续传
                            failure.compareAndSet(null, e);
                        }
                    }
                }));
            }

            for (Future<?> future : futures) {
                try {
                    future.get();
                } catch (InterruptedException e) {
                    pool.shutdownNow();
                    Thread.currentThread().interrupt();
                    throw e;
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof CancellationException cancelledEx) {
                        throw cancelledEx;
                    }
                    if (failure.get() == null) {
                        failure.set(cause instanceof RuntimeException runtime
                                ? runtime : new RuntimeException(cause == null ? "下载失败" : cause.toString()));
                    }
                }
            }
            if (failure.get() != null) {
                throw failure.get();
            }
            if (!failures.isEmpty()) {
                LOG.info("批量下载完成：{} 个文件成功，{} 个可选文件跳过", done.get() - skipped.get(), skipped.get());
            }
            return new Result(bytesDone.get(), done.get(), skipped.get());
        } finally {
            pool.shutdownNow();
        }
    }

    private static String shortReason(Throwable e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            message = e.getClass().getSimpleName();
        }
        return message.length() > 160 ? message.substring(0, 160) + "…" : message;
    }
}
