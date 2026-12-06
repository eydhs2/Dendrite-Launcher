package org.dendrite.core.cache;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 缓存文件底层：原子写、TTL 边界、文件名消毒。 */
class CacheFilesTest {

    @TempDir
    Path tempDir;

    @Test
    void atomicWriteReplacesContentAndLeavesNoTempFiles() throws IOException {
        Path target = tempDir.resolve("nested/cache.json");
        CacheFiles.writeAtomically(target, "{\"v\":1}");
        CacheFiles.writeAtomically(target, "{\"v\":2}");

        assertEquals("{\"v\":2}", Files.readString(target, StandardCharsets.UTF_8));
        try (var files = Files.list(tempDir.resolve("nested"))) {
            List<String> names = files.map(path -> path.getFileName().toString()).toList();
            assertEquals(List.of("cache.json"), names, "写入后不应残留 .tmp 文件");
        }
    }

    @Test
    void readOrNullIsQuietForMissingFiles() {
        assertNull(CacheFiles.readOrNull(tempDir.resolve("missing.json")));
        assertNull(CacheFiles.readOrNull(null));
    }

    @Test
    void ttlBoundaryIsExclusive() {
        Duration ttl = Duration.ofHours(6);
        long now = 1_000_000_000L;
        assertTrue(CacheFiles.isFresh(now - ttl.toMillis() + 1, now, ttl), "TTL 内应新鲜");
        assertFalse(CacheFiles.isFresh(now - ttl.toMillis(), now, ttl), "恰好等于 TTL 即过期");
        assertFalse(CacheFiles.isFresh(now + 60_000, now, ttl), "时间戳在未来按过期处理");
        assertFalse(CacheFiles.isFresh(now, now, Duration.ZERO), "TTL=0 视为不可用（每次都重新拉）");
    }

    @Test
    void safeNameStripsTraversalAndSeparators() {
        String sanitized = CacheFiles.safeName("../../evil/../name", "fallback");
        assertFalse(sanitized.contains("/"), "不能残留路径分隔符：" + sanitized);
        assertFalse(sanitized.contains("\\"), "不能残留反斜杠：" + sanitized);
        assertFalse(sanitized.contains(".."), "不能残留 ..：" + sanitized);
        assertFalse(sanitized.startsWith("."), "不能以 . 开头：" + sanitized);
        assertEquals("fallback", CacheFiles.safeName("", "fallback"));
        assertEquals("fallback", CacheFiles.safeName(null, "fallback"));
        assertEquals(64, CacheFiles.safeName("a".repeat(200), "fallback").length());
    }
}
