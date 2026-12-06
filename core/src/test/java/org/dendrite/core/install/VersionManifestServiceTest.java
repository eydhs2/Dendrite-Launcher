package org.dendrite.core.install;

import org.dendrite.core.cache.VersionManifestCache;
import org.dendrite.core.support.MutableClock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link VersionManifestService} 的离线行为测试（不联网）。
 *
 * <p>这是"下载页每次重新识别"的修复核心，重点钉住：
 * **新鲜缓存零网络**、**过期/force 才联网**、**失败回退旧缓存**、**按请求过滤**、
 * **损坏缓存自动重建**。
 */
class VersionManifestServiceTest {

    private static final long NOW = 1_900_000_000_000L;
    private static final Duration TTL = Duration.ofHours(6);

    @TempDir
    Path tempDir;

    private MutableClock clock;
    private VersionManifestCache cache;
    private AtomicInteger fetchCalls;
    private AtomicReference<IOException> networkError;
    private AtomicReference<List<VanillaInstaller.ManifestVersion>> networkVersions;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(NOW);
        cache = new VersionManifestCache(tempDir);
        fetchCalls = new AtomicInteger();
        networkError = new AtomicReference<>();
        networkVersions = new AtomicReference<>(List.of(
                version("1.21.4", "release"),
                version("25w4a", "snapshot"),
                version("b1.7.3", "old_beta")));
    }

    private static VanillaInstaller.ManifestVersion version(String id, String type) {
        return new VanillaInstaller.ManifestVersion(id, type, 1_700_000_000_000L,
                "https://piston-meta.mojang.com/v1/packages/" + id + ".json");
    }

    private VersionManifestService service() {
        return new VersionManifestService(cache, () -> {
            fetchCalls.incrementAndGet();
            IOException failure = networkError.get();
            if (failure != null) {
                throw failure;
            }
            return new VanillaInstaller.GameVersionList(networkVersions.get(), "bmclapi",
                    "{\"raw\":true}");
        }, clock, TTL);
    }

    private void seedCache(long cachedAtMs, List<VanillaInstaller.ManifestVersion> versions) {
        VersionManifestCache.Snapshot snapshot = new VersionManifestCache.Snapshot(
                versions.stream().map(version -> new VersionManifestCache.CachedVersion(
                        version.id(), version.type(), version.releasedAtMs(), version.url())).toList(),
                "mojang", "{\"cached\":true}", cachedAtMs);
        assertTrue(cache.save(snapshot));
    }

    @Test
    void freshCacheReturnsImmediatelyWithoutNetwork() throws IOException {
        seedCache(NOW - Duration.ofHours(1).toMillis(), networkVersions.get());

        VersionManifestService.Result result = service().list(false, 0, false);

        assertEquals(0, fetchCalls.get(), "新鲜缓存命中时不允许联网");
        assertTrue(result.fromCache());
        assertEquals("cache", result.fetchedFrom());
        assertEquals(NOW - Duration.ofHours(1).toMillis(), result.cachedAtMs());
        assertEquals(1, result.versions().size(), "默认只要正式版");
        assertEquals("", result.notice());
    }

    @Test
    void forceRefreshBypassesFreshCacheAndStoresNewSnapshot() throws IOException {
        seedCache(NOW - Duration.ofHours(1).toMillis(), networkVersions.get());
        networkVersions.set(List.of(version("1.22", "release")));

        VersionManifestService.Result result = service().list(false, 0, true);

        assertEquals(1, fetchCalls.get(), "force 必须穿透缓存");
        assertFalse(result.fromCache());
        assertEquals("bmclapi", result.fetchedFrom());
        assertEquals("1.22", result.versions().get(0).id());
        assertEquals(NOW, result.cachedAtMs());
        assertEquals(NOW, cache.load().orElseThrow().cachedAtMs(), "新结果必须落盘");
    }

    @Test
    void expiredCacheTriggersNetworkFetch() throws IOException {
        seedCache(NOW - TTL.toMillis(), networkVersions.get());   // 恰好等于 TTL = 过期

        VersionManifestService.Result result = service().list(false, 0, false);

        assertEquals(1, fetchCalls.get());
        assertFalse(result.fromCache());
        assertEquals("bmclapi", result.fetchedFrom());
    }

    @Test
    void fetchFailureFallsBackToStaleCacheWithNotice() throws IOException {
        long staleAt = NOW - Duration.ofHours(7).toMillis();
        seedCache(staleAt, networkVersions.get());
        networkError.set(new IOException("连接超时"));

        VersionManifestService.Result result = service().list(false, 0, false);

        assertEquals(1, fetchCalls.get());
        assertTrue(result.fromCache(), "联网失败应回退旧缓存而不是把界面打空");
        assertEquals("cache", result.fetchedFrom());
        assertEquals(staleAt, result.cachedAtMs());
        assertFalse(result.notice().isBlank(), "回退必须给可解释的 notice");
    }

    @Test
    void forceRefreshFailurePropagatesInsteadOfHidingBehindCache() {
        seedCache(NOW - Duration.ofHours(1).toMillis(), networkVersions.get());
        networkError.set(new IOException("连接超时"));

        IOException failure = assertThrows(IOException.class,
                () -> service().list(false, 0, true));
        assertTrue(failure.getMessage().contains("连接超时"));
    }

    @Test
    void filtersSnapshotsAndLimitFromCachedFullManifest() throws IOException {
        seedCache(NOW - Duration.ofHours(1).toMillis(), networkVersions.get());
        VersionManifestService service = service();

        VersionManifestService.Result full = service.list(true, 0, false);
        assertEquals(3, full.versions().size());
        assertEquals("25w4a", full.versions().get(1).id());

        VersionManifestService.Result limited = service.list(true, 2, false);
        assertEquals(2, limited.versions().size());
        assertEquals("1.21.4", limited.versions().get(0).id());
    }

    @Test
    void corruptCacheIsRebuiltFromNetwork() throws IOException {
        Files.writeString(cache.file(), "{ broken", StandardCharsets.UTF_8);

        VersionManifestService.Result result = service().list(false, 0, false);

        assertEquals(1, fetchCalls.get());
        assertFalse(result.fromCache());
        assertTrue(cache.load().isPresent(), "损坏缓存应被重建");
    }

    @Test
    void prefetchDoesNothingWhenCacheIsFreshAndFillsItWhenStale() {
        seedCache(NOW - Duration.ofHours(1).toMillis(), networkVersions.get());
        VersionManifestService fresh = service();
        assertTrue(fresh.prefetchIfStale().isEmpty(), "缓存新鲜时预热不应联网");
        assertEquals(0, fetchCalls.get());

        clock.advance(Duration.ofHours(7));
        assertTrue(fresh.prefetchIfStale().isPresent());
        assertEquals(1, fetchCalls.get());
        assertNotEquals(NOW - Duration.ofHours(1).toMillis(),
                cache.load().orElseThrow().cachedAtMs(), "预热后缓存时间戳应更新");
    }
}
