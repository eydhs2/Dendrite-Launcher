package org.dendrite.core.install;

import org.dendrite.core.cache.CacheFiles;
import org.dendrite.core.cache.LoaderVersionCache;
import org.dendrite.proto.v1.LoaderKind;
import org.dendrite.proto.v1.LoaderVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 加载器版本清单的「磁盘缓存 + 网络拉取」门面（按 加载器 × MC 版本 分键）。
 *
 * <p>语义与 {@link VersionManifestService} 完全一致：新鲜缓存秒回、过期再拉、
 * force 强制联网、非 force 失败可回退旧缓存。缓存键含 MC 版本，切换版本时互不污染；
 * 缓存里也保存"该组合没有发行版"的合法空结果，避免反复空等网络。
 */
public final class LoaderVersionService {

    private static final Logger LOG = LoggerFactory.getLogger(LoaderVersionService.class);

    /** 缓存有效期（与原版清单一致）。 */
    public static final Duration TTL = Duration.ofHours(6);

    /** 网络拉取器（注入 seam：单测用假实现，生产用 {@link LoaderVersionResolver}）。 */
    @FunctionalInterface
    public interface RemoteFetcher {
        LoaderVersionResolver.Resolution fetch(LoaderKind kind, String minecraftVersion,
                                               boolean includeSnapshots) throws IOException;
    }

    /**
     * 一次查询结果。
     *
     * @param versions          版本列表
     * @param unsupportedReason 空 = 正常；非空 = 中文原因
     * @param fetchedFrom       命中缓存时为 {@code "cache"}，否则为网络来源标记
     * @param fromCache         是否来自磁盘缓存
     * @param cachedAtMs        缓存写入时刻
     * @param elapsedMs         本次查询耗时
     * @param notice            非致命说明；无则为空串
     */
    public record Result(List<LoaderVersion> versions, String unsupportedReason, String fetchedFrom,
                         boolean fromCache, long cachedAtMs, long elapsedMs, String notice) {
    }

    private final LoaderVersionCache cache;
    private final RemoteFetcher fetcher;
    private final Clock clock;
    private final Duration ttl;
    private final Object fetchLock = new Object();

    public LoaderVersionService(LoaderVersionCache cache, RemoteFetcher fetcher) {
        this(cache, fetcher, Clock.systemUTC(), TTL);
    }

    LoaderVersionService(LoaderVersionCache cache, RemoteFetcher fetcher,
                         Clock clock, Duration ttl) {
        this.cache = cache;
        this.fetcher = fetcher;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.ttl = ttl == null ? TTL : ttl;
    }

    /**
     * 查询某个「加载器 + MC」的可选版本。
     *
     * @throws IllegalArgumentException MC 版本为空
     * @throws IOException 无可用数据
     */
    public Result list(LoaderKind kind, String minecraftVersion, boolean includeSnapshots,
                       boolean forceRefresh) throws IOException {
        if (minecraftVersion == null || minecraftVersion.isBlank()) {
            throw new IllegalArgumentException("必须提供 minecraft_version");
        }
        String loaderId = LoaderCatalog.idOf(kind);
        String mc = minecraftVersion.trim();
        long startedAtNanos = System.nanoTime();
        Optional<LoaderVersionCache.Snapshot> cached = readCache(loaderId, mc);
        if (!forceRefresh && cached.isPresent() && isFresh(cached.get())) {
            return fromCache(cached.get(), startedAtNanos, "");
        }
        try {
            LoaderVersionCache.Snapshot fetched = fetchAndStore(loaderId, mc, kind,
                    includeSnapshots, forceRefresh);
            return new Result(toVersions(fetched.versions()), fetched.unsupportedReason(),
                    fetched.source(), false, fetched.cachedAtMs(), elapsedMs(startedAtNanos), "");
        } catch (IOException e) {
            if (!forceRefresh && cached.isPresent()) {
                LOG.warn("加载器版本刷新失败，回退到磁盘缓存：{}/{}（{}）", loaderId, mc, e.toString());
                return fromCache(cached.get(), startedAtNanos,
                        "刷新失败，已回退到上次缓存：" + shorten(e));
            }
            throw e;
        }
    }

    // ------------------------------------------------------------------

    private LoaderVersionCache.Snapshot fetchAndStore(String loaderId, String minecraftVersion,
                                                      LoaderKind kind,
                                                      boolean includeSnapshots,
                                                      boolean forceRefresh) throws IOException {
        synchronized (fetchLock) {
            Optional<LoaderVersionCache.Snapshot> cached = readCache(loaderId, minecraftVersion);
            if (!forceRefresh && cached.isPresent() && isFresh(cached.get())) {
                return cached.get();   // 等锁期间已被别的调用刷新
            }
            LoaderVersionResolver.Resolution resolution =
                    fetcher.fetch(kind, minecraftVersion, includeSnapshots);
            List<LoaderVersionCache.CachedLoaderVersion> versions =
                    new ArrayList<>(resolution.versions().size());
            for (LoaderVersion version : resolution.versions()) {
                versions.add(new LoaderVersionCache.CachedLoaderVersion(version.getVersion(),
                        version.getIsRecommended(), version.getIsLatest(), version.getNote()));
            }
            LoaderVersionCache.Snapshot snapshot = new LoaderVersionCache.Snapshot(
                    versions, resolution.unsupportedReason(), resolution.fetchedFrom(),
                    clock.millis());
            if (cache != null) {
                cache.save(loaderId, minecraftVersion, snapshot);
            }
            return snapshot;
        }
    }

    private Result fromCache(LoaderVersionCache.Snapshot snapshot, long startedAtNanos,
                             String notice) {
        return new Result(toVersions(snapshot.versions()), snapshot.unsupportedReason(), "cache",
                true, snapshot.cachedAtMs(), elapsedMs(startedAtNanos), notice);
    }

    private Optional<LoaderVersionCache.Snapshot> readCache(String loaderId, String mc) {
        return cache == null ? Optional.empty() : cache.load(loaderId, mc);
    }

    private boolean isFresh(LoaderVersionCache.Snapshot snapshot) {
        return CacheFiles.isFresh(snapshot.cachedAtMs(), clock.millis(), ttl);
    }

    private static List<LoaderVersion> toVersions(List<LoaderVersionCache.CachedLoaderVersion> versions) {
        List<LoaderVersion> result = new ArrayList<>(versions.size());
        for (LoaderVersionCache.CachedLoaderVersion version : versions) {
            result.add(LoaderVersion.newBuilder()
                    .setVersion(version.version())
                    .setIsRecommended(version.recommended())
                    .setIsLatest(version.latest())
                    .setNote(version.note())
                    .build());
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
