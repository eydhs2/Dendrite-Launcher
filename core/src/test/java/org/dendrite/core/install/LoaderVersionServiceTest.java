package org.dendrite.core.install;

import org.dendrite.core.cache.LoaderVersionCache;
import org.dendrite.core.support.MutableClock;
import org.dendrite.proto.v1.LoaderKind;
import org.dendrite.proto.v1.LoaderVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link LoaderVersionService} 的离线行为（缓存命中/过期/force/失败回退/键隔离）。 */
class LoaderVersionServiceTest {

    private static final long NOW = 1_900_000_000_000L;
    private static final Duration TTL = Duration.ofHours(6);

    @TempDir
    Path tempDir;

    private MutableClock clock;
    private LoaderVersionCache cache;
    private AtomicInteger fetchCalls;
    private AtomicReference<IOException> networkError;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(NOW);
        cache = new LoaderVersionCache(tempDir);
        fetchCalls = new AtomicInteger();
        networkError = new AtomicReference<>();
    }

    private LoaderVersionService service() {
        return new LoaderVersionService(cache, (kind, minecraftVersion, includeSnapshots) -> {
            fetchCalls.incrementAndGet();
            IOException failure = networkError.get();
            if (failure != null) {
                throw failure;
            }
            return new LoaderVersionResolver.Resolution(List.of(
                    LoaderVersion.newBuilder().setVersion("0.16.10").setIsRecommended(true)
                            .setIsLatest(true).build(),
                    LoaderVersion.newBuilder().setVersion("0.16.9-beta.1").setNote("不稳定构建")
                            .build()), "", "meta.fabricmc.net");
        }, clock, TTL);
    }

    private void seed(String loaderId, String mc, long cachedAtMs) {
        assertTrue(cache.save(loaderId, mc, new LoaderVersionCache.Snapshot(List.of(
                new LoaderVersionCache.CachedLoaderVersion("0.15.1", false, false, "")),
                "", "bmclapi", cachedAtMs)));
    }

    @Test
    void cacheHitAvoidsNetwork() throws IOException {
        seed("fabric", "1.20.1", NOW - Duration.ofHours(1).toMillis());
        LoaderVersionService.Result result =
                service().list(LoaderKind.LOADER_KIND_FABRIC, "1.20.1", false, false);

        assertEquals(0, fetchCalls.get());
        assertTrue(result.fromCache());
        assertEquals("cache", result.fetchedFrom());
        assertEquals(1, result.versions().size());
    }

    @Test
    void forceRefreshAndExpiryBothHitNetwork() throws IOException {
        seed("fabric", "1.20.1", NOW - Duration.ofHours(1).toMillis());
        LoaderVersionService service = service();

        LoaderVersionService.Result forced =
                service.list(LoaderKind.LOADER_KIND_FABRIC, "1.20.1", false, true);
        assertEquals(1, fetchCalls.get());
        assertFalse(forced.fromCache());
        assertEquals("meta.fabricmc.net", forced.fetchedFrom());
        assertEquals(2, forced.versions().size());

        clock.advance(TTL);
        LoaderVersionService.Result expired =
                service.list(LoaderKind.LOADER_KIND_FABRIC, "1.20.1", false, false);
        assertEquals(2, fetchCalls.get());
        assertFalse(expired.fromCache());
    }

    @Test
    void fetchFailureFallsBackToStaleCache() throws IOException {
        seed("fabric", "1.20.1", NOW - Duration.ofHours(7).toMillis());
        networkError.set(new IOException("镜像不可达"));

        LoaderVersionService.Result result =
                service().list(LoaderKind.LOADER_KIND_FABRIC, "1.20.1", false, false);
        assertTrue(result.fromCache());
        assertFalse(result.notice().isBlank());
    }

    @Test
    void forceFailurePropagates() {
        seed("fabric", "1.20.1", NOW - Duration.ofHours(1).toMillis());
        networkError.set(new IOException("镜像不可达"));
        assertThrows(IOException.class, () -> service()
                .list(LoaderKind.LOADER_KIND_FABRIC, "1.20.1", false, true));
    }

    @Test
    void cacheKeysAreIsolatedByMinecraftVersion() throws IOException {
        LoaderVersionService service = service();
        service.list(LoaderKind.LOADER_KIND_FABRIC, "1.20.1", false, false);
        service.list(LoaderKind.LOADER_KIND_FABRIC, "1.21.1", false, false);
        assertEquals(2, fetchCalls.get());

        // 再查第一个组合：应直接命中缓存，不再联网
        LoaderVersionService.Result again =
                service.list(LoaderKind.LOADER_KIND_FABRIC, "1.20.1", false, false);
        assertEquals(2, fetchCalls.get());
        assertTrue(again.fromCache());
    }

    @Test
    void emptyMinecraftVersionIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> service().list(LoaderKind.LOADER_KIND_FABRIC, "  ", false, false));
    }
}
