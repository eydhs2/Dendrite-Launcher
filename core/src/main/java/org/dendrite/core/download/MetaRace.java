package org.dendrite.core.download;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * 元数据请求的「镜像 / 官方并行竞速」。
 *
 * <p>为什么不能顺序回退：当前网络下 BMCLAPI 的 302 目标（CDN）在 Java 客户端里是黑洞，
 * 连接超时要白等满一次（4s，旧代码 10~15s）才轮到官方源。版本清单/加载器清单本身很小，
 * 顺序等待纯属浪费用户时间。把候选源**同时**发出去、先成功者胜、其余立即取消，
 * 最坏情况从"镜像超时 + 官方耗时"变成"max(镜像超时, 官方耗时)"，典型 1~2s。
 *
 * <p>关键语义：
 * <ul>
 *   <li>"成功"由调用方给的 {@link SourceFetcher} 定义——它可以把"HTTP 200 但内容不是
 *       合法 JSON/空数组"也判为失败，从而让另一个源顶上；</li>
 *   <li>胜者确定后，其余候选的 Future 会被 {@code cancel(true)}，阻塞在
 *       {@code HttpClient.send} 上的虚拟线程收到中断后立即放弃请求；</li>
 *   <li>全部失败时抛 {@link IOException}，并把每个源的失败挂到 suppressed 里便于排查；</li>
 *   <li>整体有超时上限（默认 25s），防止某个源在 DNS 层卡死把请求拖成无限。</li>
 * </ul>
 */
public final class MetaRace {

    private static final Logger LOG = LoggerFactory.getLogger(MetaRace.class);

    /** 竞速整体上限：单个源最坏 4s 连接 + 20s 读，留一点余量。 */
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(25);

    /** 单个候选源的抓取器；抛任何异常都视为该源失败。 */
    @FunctionalInterface
    public interface SourceFetcher<T> {
        T fetch(String url) throws Exception;
    }

    /**
     * 竞速结果。
     *
     * @param value     胜者返回的内容
     * @param sourceUrl 胜者对应的候选地址（用于记录"这次数据从哪来"）
     * @param elapsedMs 竞速耗时
     */
    public record Outcome<T>(T value, String sourceUrl, long elapsedMs) {
    }

    private MetaRace() {
    }

    /** 并发抓取候选源，返回第一个成功的结果。 */
    public static <T> Outcome<T> first(List<String> urls, SourceFetcher<T> fetcher) throws IOException {
        return first(urls, fetcher, DEFAULT_TIMEOUT);
    }

    /**
     * 并发抓取候选源，返回第一个成功的结果。
     *
     * @param urls    候选地址（按期望优先级排列；会去重、去空）
     * @param fetcher 抓取 + 校验逻辑
     * @param timeout 整体超时
     * @throws IOException 全部失败或整体超时（suppressed 里带每个源的失败原因）
     */
    public static <T> Outcome<T> first(List<String> urls, SourceFetcher<T> fetcher,
                                       Duration timeout) throws IOException {
        Objects.requireNonNull(fetcher, "fetcher");
        List<String> candidates = urls == null ? List.of() : urls.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(url -> !url.isEmpty())
                .distinct()
                .toList();
        if (candidates.isEmpty()) {
            throw new IOException("没有可用的元数据源");
        }
        Duration effectiveTimeout = timeout == null || timeout.isNegative() || timeout.isZero()
                ? DEFAULT_TIMEOUT : timeout;

        long startedAt = System.nanoTime();
        if (candidates.size() == 1) {
            String url = candidates.get(0);
            try {
                T value = fetcher.fetch(url);
                return new Outcome<>(requireValue(value, url), url, elapsedMs(startedAt));
            } catch (Exception e) {
                throw failure("元数据源失败：" + url, List.of(e));
            }
        }

        ExecutorService pool = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("dendrite-meta-race-", 0).factory());
        ExecutorCompletionService<Attempt<T>> completion = new ExecutorCompletionService<>(pool);
        List<Future<Attempt<T>>> futures = new ArrayList<>(candidates.size());
        try {
            for (String url : candidates) {
                futures.add(completion.submit(() -> attempt(url, fetcher)));
            }
            List<Throwable> failures = new ArrayList<>(candidates.size());
            long deadline = startedAt + effectiveTimeout.toNanos();
            for (int index = 0; index < candidates.size(); index++) {
                long remainingNanos = deadline - System.nanoTime();
                if (remainingNanos <= 0) {
                    failures.add(new HttpTimeoutException(
                            "元数据竞速整体超时（" + effectiveTimeout.toMillis() + "ms）"));
                    break;
                }
                Future<Attempt<T>> finished;
                try {
                    finished = completion.poll(remainingNanos, TimeUnit.NANOSECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("元数据竞速被中断", e);
                }
                if (finished == null) {
                    failures.add(new HttpTimeoutException(
                            "元数据竞速整体超时（" + effectiveTimeout.toMillis() + "ms）"));
                    break;
                }
                Attempt<T> attempt = get(finished);
                if (attempt.error() == null) {
                    cancelOthers(futures, finished);
                    long elapsedMs = elapsedMs(startedAt);
                    LOG.info("元数据竞速：{} 胜出（耗时 {}ms，其余 {} 个候选已取消）",
                            attempt.url(), elapsedMs, candidates.size() - 1);
                    return new Outcome<>(attempt.value(), attempt.url(), elapsedMs);
                }
                failures.add(attempt.error());
            }
            throw failure("全部元数据源均失败（" + candidates.size() + " 个候选）", failures);
        } finally {
            for (Future<Attempt<T>> future : futures) {
                if (!future.isDone()) {
                    future.cancel(true);
                }
            }
            pool.shutdownNow();
        }
    }

    private static <T> Attempt<T> attempt(String url, SourceFetcher<T> fetcher) {
        try {
            return new Attempt<>(url, requireValue(fetcher.fetch(url), url), null);
        } catch (Throwable error) {
            if (error instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return new Attempt<>(url, null, error);
        }
    }

    private static <T> T requireValue(T value, String url) throws IOException {
        if (value == null) {
            throw new IOException("元数据源返回空内容 @" + url);
        }
        return value;
    }

    private static <T> Attempt<T> get(Future<Attempt<T>> future) throws IOException {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("元数据竞速被中断", e);
        } catch (ExecutionException e) {
            throw new IOException("元数据竞速任务异常", e.getCause());
        }
    }

    private static <T> void cancelOthers(List<Future<Attempt<T>>> futures,
                                         Future<Attempt<T>> winner) {
        for (Future<Attempt<T>> future : futures) {
            if (future != winner && !future.isDone()) {
                future.cancel(true);
            }
        }
    }

    private static IOException failure(String message, List<Throwable> causes) {
        IOException failure = new IOException(message);
        for (Throwable cause : causes) {
            failure.addSuppressed(cause);
        }
        return failure;
    }

    private static long elapsedMs(long startedAtNanos) {
        return (System.nanoTime() - startedAtNanos) / 1_000_000L;
    }

    private record Attempt<T>(String url, T value, Throwable error) {
    }
}
