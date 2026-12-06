package org.dendrite.core.install;

import org.dendrite.core.cache.CacheFiles;
import org.dendrite.core.cache.VersionManifestCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 原版版本清单的「磁盘缓存 + 网络拉取」门面。
 *
 * <p>行为（对应产品要求）：
 * <ul>
 *   <li>**有新鲜缓存（TTL 6h）→ 立即返回**，标记 {@code fromCache=true}、带写入时刻，
 *       不做任何网络请求——这是"每次进下载页都重新识别十几秒"的直接解药；</li>
 *   <li>**无缓存 / 已过期 → 竞速拉取一次并落盘**（竞速逻辑在
 *       {@link VanillaInstaller#fetchCompleteManifest} 里）；</li>
 *   <li>**forceRefresh=true → 跳过缓存强制联网**（前端「刷新」按钮）；此时网络失败会
 *       如实抛错，不用旧数据掩盖问题；</li>
 *   <li>非 force 且网络失败但有旧缓存 → 回退旧缓存并附 {@code notice}
 *       （离线/断网时仍能看版本表，只是标注"刷新失败"）。</li>
 * </ul>
 *
 * <p>并发：同一进程里多个调用同时发现缓存过期时，只允许一个真正联网，其余等它写盘后
 * 直接用缓存（启动预热与用户首次打开下载页常常同时发生）。
 */
public final class VersionManifestService {

    private static final Logger LOG = LoggerFactory.getLogger(VersionManifestService.class);

    /** 缓存有效期：版本清单几小时才变一次，6h 足够新。 */
    public static final Duration TTL = Duration.ofHours(6);

    /** 网络拉取器（注入 seam：单测用假实现，生产用 {@link VanillaInstaller}）。 */
    @FunctionalInterface
    public interface RemoteFetcher {
        VanillaInstaller.GameVersionList fetchComplete() throws IOException;
    }

    /**
     * 一次查询结果。
     *
     * @param versions    已按请求过滤（是否含快照 / 条数上限）的版本
     * @param fetchedFrom 数据来源：命中缓存时为 {@code "cache"}，否则为 {@code "bmclapi"}/{@code "mojang"}
     * @param fromCache   是否来自磁盘缓存
     * @param cachedAtMs  缓存写入时刻（网络拉取时为本次写入时刻）
     * @param elapsedMs   本次查询耗时
     * @param notice      非致命说明（例如刷新失败已回退缓存）；无则为空串
     */
    public record Result(List<VanillaInstaller.ManifestVersion> versions, String fetchedFrom,
                         boolean fromCache, long cachedAtMs, long elapsedMs, String notice) {
    }

    private final VersionManifestCache cache;
    private final RemoteFetcher fetcher;
    private final Clock clock;
    private final Duration ttl;
    private final Object fetchLock = new Object();

    public VersionManifestService(VersionManifestCache cache, RemoteFetcher fetcher) {
        this(cache, fetcher, Clock.systemUTC(), TTL);
    }

    VersionManifestService(VersionManifestCache cache, RemoteFetcher fetcher,
                           Clock clock, Duration ttl) {
        this.cache = cache;
        this.fetcher = fetcher;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.ttl = ttl == null ? TTL : ttl;
    }

    /**
     * 查询版本清单。
     *
     * @param includeSnapshots 是否包含快照与旧版
     * @param limit            条数上限（0 = 不限制）
     * @param forceRefresh     是否忽略缓存强制联网
     * @throws IOException 无可用数据（无缓存且网络失败，或 force 刷新失败）
     */
    public Result list(boolean includeSnapshots, int limit, boolean forceRefresh) throws IOException {
        long startedAtNanos = System.nanoTime();
        Optional<VersionManifestCache.Snapshot> cached = readCache();
        if (!forceRefresh && cached.isPresent() && isFresh(cached.get())) {
            return fromCache(cached.get(), includeSnapshots, limit, startedAtNanos, "");
        }

        try {
            VersionManifestCache.Snapshot fetched = fetchAndStore(forceRefresh);
            return new Result(
                    VanillaInstaller.filterVersions(toManifest(fetched.versions()),
                            includeSnapshots, limit),
                    fetched.source(),
                    false,
                    fetched.cachedAtMs(),
                    elapsedMs(startedAtNanos),
                    "");
        } catch (IOException e) {
            if (!forceRefresh && cached.isPresent()) {
                LOG.warn("版本清单刷新失败，回退到磁盘缓存：{}", e.toString());
                String notice = "刷新失败，已回退到上次缓存：" + shorten(e);
                return fromCache(cached.get(), includeSnapshots, limit, startedAtNanos, notice);
            }
            throw e;
        }
    }

    /**
     * 启动预热：缓存新鲜时什么都不做；否则在后台拉一次并落盘。
     *
     * <p>为什么要预热：Core 启动后用户通常还要在主页停留几秒才点下载页，
     * 这段时间正好够把清单（以及 DNS/TLS 连接）准备好，用户点进去直接是缓存命中。
     *
     * @return 本次真的联网并拿到结果时返回该结果；无需预热或失败时为空
     */
    public Optional<Result> prefetchIfStale() {
        Optional<VersionManifestCache.Snapshot> cached = readCache();
        if (cached.isPresent() && isFresh(cached.get())) {
            return Optional.empty();
        }
        try {
            long startedAtNanos = System.nanoTime();
            VersionManifestCache.Snapshot fetched = fetchAndStore(false);
            LOG.info("版本清单预热完成：{} 个版本，来源 {}，耗时 {}ms",
                    fetched.versions().size(), fetched.source(), elapsedMs(startedAtNanos));
            return Optional.of(new Result(toManifest(fetched.versions()), fetched.source(), false,
                    fetched.cachedAtMs(), elapsedMs(startedAtNanos), ""));
        } catch (IOException | RuntimeException e) {
            LOG.debug("版本清单预热失败（不影响功能，用户请求时会重试）：{}", e.toString());
            return Optional.empty();
        }
    }

    // ------------------------------------------------------------------

    private VersionManifestCache.Snapshot fetchAndStore(boolean forceRefresh) throws IOException {
        synchronized (fetchLock) {
            Optional<VersionManifestCache.Snapshot> cached = readCache();
            if (!forceRefresh && cached.isPresent() && isFresh(cached.get())) {
                return cached.get();   // 等锁期间别的调用已经把缓存刷新好了
            }
            VanillaInstaller.GameVersionList fetched = fetcher.fetchComplete();
            List<VersionManifestCache.CachedVersion> versions = new ArrayList<>(fetched.versions().size());
            for (VanillaInstaller.ManifestVersion version : fetched.versions()) {
                versions.add(new VersionManifestCache.CachedVersion(version.id(), version.type(),
                        version.releasedAtMs(), version.url()));
            }
            VersionManifestCache.Snapshot snapshot = new VersionManifestCache.Snapshot(
                    versions, fetched.fetchedFrom(), fetched.rawJson(), clock.millis());
            if (cache != null) {
                cache.save(snapshot);   // 写盘失败不影响本次返回
            }
            return snapshot;
        }
    }

    private Result fromCache(VersionManifestCache.Snapshot snapshot, boolean includeSnapshots,
                             int limit, long startedAtNanos, String notice) {
        return new Result(
                VanillaInstaller.filterVersions(toManifest(snapshot.versions()),
                        includeSnapshots, limit),
                "cache",
                true,
                snapshot.cachedAtMs(),
                elapsedMs(startedAtNanos),
                notice);
    }

    private Optional<VersionManifestCache.Snapshot> readCache() {
        return cache == null ? Optional.empty() : cache.load();
    }

    private boolean isFresh(VersionManifestCache.Snapshot snapshot) {
        return CacheFiles.isFresh(snapshot.cachedAtMs(), clock.millis(), ttl);
    }

    private static List<VanillaInstaller.ManifestVersion> toManifest(
            List<VersionManifestCache.CachedVersion> versions) {
        List<VanillaInstaller.ManifestVersion> result = new ArrayList<>(versions.size());
        for (VersionManifestCache.CachedVersion version : versions) {
            result.add(new VanillaInstaller.ManifestVersion(version.id(), version.type(),
                    version.releasedAtMs(), version.url()));
        }
        return result;
    }

    private static String shorten(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isBlank()) {
            message = error.getClass().getSimpleName();
        }
        return message.length() <= 120 ? message : message.substring(0, 120) + "…";
    }

    private static long elapsedMs(long startedAtNanos) {
        return (System.nanoTime() - startedAtNanos) / 1_000_000L;
    }
}
