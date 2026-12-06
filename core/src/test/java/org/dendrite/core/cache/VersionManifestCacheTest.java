package org.dendrite.core.cache;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 版本清单磁盘缓存：往返、覆盖、损坏自愈。 */
class VersionManifestCacheTest {

    @TempDir
    Path tempDir;

    private static VersionManifestCache.Snapshot snapshot(long cachedAtMs) {
        return new VersionManifestCache.Snapshot(List.of(
                new VersionManifestCache.CachedVersion("1.21.4", "release", 1_733_220_812_000L,
                        "https://piston-meta.mojang.com/v1/packages/bb/1.21.4.json"),
                new VersionManifestCache.CachedVersion("25w4a", "snapshot", 1_737_550_000_000L, "")),
                "bmclapi", "{\"versions\":[]}", cachedAtMs);
    }

    @Test
    void roundTripKeepsVersionsSourceRawAndTimestamp() {
        VersionManifestCache cache = new VersionManifestCache(tempDir);
        assertTrue(cache.save(snapshot(5_000L)));

        var loaded = cache.load().orElseThrow();
        assertEquals(2, loaded.versions().size());
        assertEquals("1.21.4", loaded.versions().get(0).id());
        assertEquals("snapshot", loaded.versions().get(1).type());
        assertEquals("bmclapi", loaded.source());
        assertEquals("{\"versions\":[]}", loaded.rawManifest());
        assertEquals(5_000L, loaded.cachedAtMs());
    }

    @Test
    void saveOverwritesPreviousFile() {
        VersionManifestCache cache = new VersionManifestCache(tempDir);
        cache.save(snapshot(1_000L));
        cache.save(snapshot(2_000L));
        assertEquals(2_000L, cache.load().orElseThrow().cachedAtMs());
    }

    @Test
    void corruptJsonIsDiscardedAndFileDeleted() throws IOException {
        VersionManifestCache cache = new VersionManifestCache(tempDir);
        Files.writeString(cache.file(), "{ not-json", StandardCharsets.UTF_8);

        assertTrue(cache.load().isEmpty(), "损坏缓存必须按 miss 处理");
        assertFalse(Files.exists(cache.file()), "损坏缓存应被删除以便重建");
    }

    @Test
    void schemaMismatchIsTreatedAsCorrupt() throws IOException {
        VersionManifestCache cache = new VersionManifestCache(tempDir);
        Files.writeString(cache.file(),
                "{\"schema\":99,\"cached_at_ms\":123,\"versions\":[]}", StandardCharsets.UTF_8);
        assertTrue(cache.load().isEmpty());
        assertFalse(Files.exists(cache.file()));
    }

    @Test
    void missingFileIsJustAMiss() {
        VersionManifestCache cache = new VersionManifestCache(tempDir.resolve("empty"));
        assertTrue(cache.load().isEmpty());
    }
}
