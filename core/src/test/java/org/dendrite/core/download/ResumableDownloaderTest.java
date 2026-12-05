package org.dendrite.core.download;

import com.google.gson.GsonBuilder;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 下载器的本地确定性测试（不依赖外网）。
 *
 * <p>用 JDK 自带的 {@link HttpServer} 提供带 {@code Range} 支持的端点，
 * 覆盖：多线程分块、SHA1 校验、断点续传、校验失败、缓存命中。
 */
class ResumableDownloaderTest {

    private HttpServer server;
    private ExecutorService serverExecutor;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
        if (serverExecutor != null) {
            serverExecutor.shutdownNow();
        }
    }

    /** 启动一个支持 Range 的测试服务器。 */
    private String startServer(byte[] payload, AtomicInteger requestCount) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/file.bin", exchange -> {
            requestCount.incrementAndGet();
            byte[] body = payload;
            long total = body.length;
            String range = exchange.getRequestHeaders().getFirst("Range");

            try {
                if (range != null && range.startsWith("bytes=")) {
                    String spec = range.substring("bytes=".length());
                    int dash = spec.indexOf('-');
                    long start = Long.parseLong(spec.substring(0, dash));
                    long end = spec.length() > dash + 1 ? Long.parseLong(spec.substring(dash + 1)) : total - 1;
                    end = Math.min(end, total - 1);
                    if (start > end) {
                        exchange.sendResponseHeaders(416, -1);
                        return;
                    }
                    int len = (int) (end - start + 1);
                    exchange.getResponseHeaders().add("Content-Range",
                            "bytes " + start + "-" + end + "/" + total);
                    exchange.getResponseHeaders().add("Accept-Ranges", "bytes");
                    exchange.sendResponseHeaders(206, len);
                    exchange.getResponseBody().write(body, (int) start, len);
                } else {
                    exchange.getResponseHeaders().add("Accept-Ranges", "bytes");
                    exchange.sendResponseHeaders(200, total);
                    exchange.getResponseBody().write(body);
                }
            } finally {
                exchange.close();
            }
        });
        // 必须给并发线程池：默认单线程会让多块请求串行（甚至阻塞）
        serverExecutor = Executors.newFixedThreadPool(16);
        server.setExecutor(serverExecutor);
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/file.bin";
    }

    private static byte[] randomPayload(int size) {
        byte[] data = new byte[size];
        new Random(42).nextBytes(data);
        return data;
    }

    private static String sha1(byte[] data) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        return HexFormat.of().formatHex(digest.digest(data));
    }

    @Test
    void downloadsInParallelChunksAndVerifiesSha1(@TempDir Path tmp) throws Exception {
        byte[] payload = randomPayload(5 * 1024 * 1024 + 123);
        AtomicInteger requests = new AtomicInteger();
        String url = startServer(payload, requests);

        Path dest = tmp.resolve("client.jar");
        DownloadSpec spec = new DownloadSpec("client.jar", java.util.List.of(url), dest, sha1(payload), payload.length);

        try (ResumableDownloader downloader = new ResumableDownloader(4, 2)) {
            DownloadResult result = downloader.download(spec, DownloadListener.NOOP);

            assertArrayEquals(payload, Files.readAllBytes(dest), "落盘内容必须与服务端一致");
            assertEquals(sha1(payload), result.sha1());
            assertEquals(payload.length, result.bytes());
            assertTrue(result.chunkCount() > 1, "5MB 文件应被切成多块，实际=" + result.chunkCount());
            assertEquals(0, result.resumedFrom(), "全新下载不应有续传偏移");
            // 至少 1 次预检 + 每块 1 次
            assertTrue(requests.get() >= result.chunkCount() + 1,
                    "请求数应覆盖预检与各分块，实际=" + requests.get());
        }
    }

    @Test
    void resumesFromExistingPartialFile(@TempDir Path tmp) throws Exception {
        byte[] payload = randomPayload(4 * 1024 * 1024);
        AtomicInteger requests = new AtomicInteger();
        String url = startServer(payload, requests);

        Path dest = tmp.resolve("assets.bin");
        Path part = tmp.resolve("assets.bin.part");
        Path meta = tmp.resolve("assets.bin.part.json");

        long chunkSize = ResumableDownloader.chunkSizeFor(payload.length, 4);
        int count = (int) ((payload.length + chunkSize - 1) / chunkSize);
        assertTrue(count >= 2, "测试前提：文件必须能切成多块，实际块数=" + count);

        // 伪造「第 0 块已完成、其余为 0」的中间态
        byte[] partial = new byte[payload.length];
        System.arraycopy(payload, 0, partial, 0, (int) chunkSize);
        Files.write(part, partial);

        long[] dones = new long[count];
        dones[0] = chunkSize;
        Files.writeString(meta, new GsonBuilder().create()
                .toJson(new Meta(url, payload.length, chunkSize, dones)));

        DownloadSpec spec = new DownloadSpec("assets.bin", java.util.List.of(url), dest, sha1(payload), payload.length);

        try (ResumableDownloader downloader = new ResumableDownloader(4, 2)) {
            DownloadResult result = downloader.download(spec, DownloadListener.NOOP);

            assertEquals(chunkSize, result.resumedFrom(), "应从第 0 块末尾继续，而不是从头下载");
            assertArrayEquals(payload, Files.readAllBytes(dest), "续传拼接结果必须正确");
            assertEquals(sha1(payload), result.sha1());
            // 未下载过的块数才是真正的请求数，证明第 0 块没有被重下
            assertTrue(requests.get() <= count - 1 + 2,
                    "续传应跳过已完成的第 0 块，实际请求数=" + requests.get() + "，块数=" + count);
        }

        assertTrue(Files.notExists(meta), "完成后应清理续传元数据");
        assertTrue(Files.notExists(part), "完成后应把 .part 改名落盘");
    }

    @Test
    void failsWhenSha1Mismatches(@TempDir Path tmp) throws Exception {
        byte[] payload = randomPayload(2 * 1024 * 1024);
        AtomicInteger requests = new AtomicInteger();
        String url = startServer(payload, requests);

        Path dest = tmp.resolve("broken.jar");
        String wrongSha1 = "0".repeat(40);
        DownloadSpec spec = new DownloadSpec("broken.jar", java.util.List.of(url), dest, wrongSha1, payload.length);

        try (ResumableDownloader downloader = new ResumableDownloader(2, 1)) {
            DownloadException e = assertThrows(DownloadException.class,
                    () -> downloader.download(spec, DownloadListener.NOOP));
            assertTrue(e.isRetryable());
            assertTrue(e.getMessage().contains("SHA1"), "错误信息应指明校验失败：" + e.getMessage());
        }
        assertTrue(Files.notExists(dest), "校验失败不得把脏文件落盘");
        assertTrue(Files.notExists(tmp.resolve("broken.jar.part")), "校验失败应清理 .part");
    }

    @Test
    void reusesExistingVerifiedFile(@TempDir Path tmp) throws Exception {
        byte[] payload = randomPayload(1024 * 1024);
        AtomicInteger requests = new AtomicInteger();
        String url = startServer(payload, requests);

        Path dest = tmp.resolve("cached.jar");
        Files.write(dest, payload); // 预先放一份已经正确的文件

        DownloadSpec spec = new DownloadSpec("cached.jar", java.util.List.of(url), dest, sha1(payload), payload.length);

        try (ResumableDownloader downloader = new ResumableDownloader(4, 1)) {
            DownloadResult result = downloader.download(spec, DownloadListener.NOOP);
            assertTrue(result.fromCache(), "已存在且校验通过的文件应直接命中缓存");
        }
        assertEquals(0, requests.get(), "缓存命中时不应发任何网络请求");
    }

    /** 与下载器内部 ResumeMeta 字段名一致，用于伪造续传元数据。 */
    @SuppressWarnings("unused")
    private record Meta(String url, long totalSize, long chunkSize, long[] dones) {
    }
}
