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

/** 加载器版本缓存：按 加载器×MC 分键、键消毒、往返、损坏自愈。 */
class LoaderVersionCacheTest {

    @TempDir
    Path tempDir;

    private static LoaderVersionCache.Snapshot snapshot(long cachedAtMs) {
        return new LoaderVersionCache.Snapshot(List.of(
                new LoaderVersionCache.CachedLoaderVersion("0.16.10", true, true, ""),
                new LoaderVersionCache.CachedLoaderVersion("0.16.9-beta.1", false, false, "不稳定构建")),
                "", "meta.fabricmc.net", cachedAtMs);
    }

    @Test
    void keyContainsLoaderAndMinecraftVersion() {
        LoaderVersionCache cache = new LoaderVersionCache(tempDir);
        assertEquals("loader-fabric-1.20.1.json",
                cache.fileFor("fabric", "1.20.1").getFileName().toString());
        assertEquals("loader-neoforge-1.21.1.json",
                cache.fileFor("neoforge", "1.21.1").getFileName().toString());
    }

    @Test
    void unsafeKeyCannotEscapeCacheDirectory() {
        LoaderVersionCache cache = new LoaderVersionCache(tempDir.resolve("cache"));
        Path file = cache.fileFor("../../evil", "../1.20.1").normalize();
        assertTrue(file.startsWith(tempDir.resolve("cache").normalize()),
                "缓存文件必须留在缓存目录内：" + file);
    }

    @Test
    void roundTripKeepsFlagsNoteAndUnsupportedReason() {
        LoaderVersionCache cache = new LoaderVersionCache(tempDir);
        assertTrue(cache.save("fabric", "1.20.1", snapshot(9_000L)));

        var loaded = cache.load("fabric", "1.20.1").orElseThrow();
        assertEquals(2, loaded.versions().size());
        assertTrue(loaded.versions().get(0).recommended());
        assertTrue(loaded.versions().get(0).latest());
        assertEquals("不稳定构建", loaded.versions().get(1).note());
        assertEquals("meta.fabricmc.net", loaded.source());
        assertEquals(9_000L, loaded.cachedAtMs());
    }

    @Test
    void differentCombinationsDoNotInterfere() {
        LoaderVersionCache cache = new LoaderVersionCache(tempDir);
        cache.save("fabric", "1.20.1", snapshot(1_000L));
        cache.save("quilt", "1.20.1", snapshot(2_000L));
        assertEquals(1_000L, cache.load("fabric", "1.20.1").orElseThrow().cachedAtMs());
        assertEquals(2_000L, cache.load("quilt", "1.20.1").orElseThrow().cachedAtMs());
        assertTrue(cache.load("fabric", "1.21.1").isEmpty());
    }

    @Test
    void corruptFileIsDeletedAndBecomesMiss() throws IOException {
        LoaderVersionCache cache = new LoaderVersionCache(tempDir);
        Path file = cache.fileFor("fabric", "1.20.1");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "<html>proxy error</html>", StandardCharsets.UTF_8);
        assertTrue(cache.load("fabric", "1.20.1").isEmpty());
        assertFalse(Files.exists(file));
    }
}
