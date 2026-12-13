package org.dendrite.core.install;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 资源对象下载器的本地确定性测试（不依赖外网）。
 *
 * <p>覆盖的是这次"安装成功但一启动就崩"事故里真正需要守住的行为：
 * <ul>
 *   <li>几千个小对象必须**全部**下下来，失败要如实上报而不是静默成功；</li>
 *   <li>坏镜像连续失败后要整体降级，不能每个文件都先白等一次超时；</li>
 *   <li>本地已有且 SHA1 一致的对象不重复下载（重装/修复只补缺口）。</li>
 * </ul>
 */
class AssetDownloaderTest {

    private HttpServer server;
    private ExecutorService serverExecutor;

    private final Map<String, byte[]> bodies = new ConcurrentHashMap<>();
    private final Map<String, byte[]> servedBytes = new ConcurrentHashMap<>();
    private final AtomicInteger goodRequests = new AtomicInteger();
    private final AtomicInteger badRequests = new AtomicInteger();
    /** 坏源与好源用不同端口（=不同来源），才能验证"坏源熔断降级"。 */
    private String goodBase;
    private String badBase;
    private HttpServer badServer;
    private ExecutorService badExecutor;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
        if (badServer != null) {
            badServer.stop(0);
        }
        if (serverExecutor != null) {
            serverExecutor.shutdownNow();
        }
        if (badExecutor != null) {
            badExecutor.shutdownNow();
        }
    }

    /** 启动本地源：好源返回登记字节，坏源永远 503。 */
    private void startServers() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            goodRequests.incrementAndGet();
            String path = exchange.getRequestURI().getPath();
            String hash = path.substring(path.lastIndexOf('/') + 1);
            byte[] body = servedBytes.get(hash);
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        serverExecutor = Executors.newFixedThreadPool(8);
        server.setExecutor(serverExecutor);
        server.start();
        goodBase = "http://127.0.0.1:" + server.getAddress().getPort();

        badServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        badServer.createContext("/", exchange -> {
            badRequests.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        badExecutor = Executors.newFixedThreadPool(4);
        badServer.setExecutor(badExecutor);
        badServer.start();
        badBase = "http://127.0.0.1:" + badServer.getAddress().getPort();
    }

    /** 生成 n 个对象并登记到"服务器上应有的字节"。 */
    private JsonObject index(int count) {
        JsonObject objects = new JsonObject();
        for (int i = 0; i < count; i++) {
            String logicalPath = "minecraft/test/object-" + i + ".bin";
            byte[] payload = ("payload-" + i + "-" + "x".repeat(32 + i)).getBytes(StandardCharsets.UTF_8);
            String hash = sha1(payload);
            bodies.put(logicalPath, payload);
            servedBytes.put(hash, payload);
            JsonObject entry = new JsonObject();
            entry.addProperty("hash", hash);
            entry.addProperty("size", payload.length);
            objects.add(logicalPath, entry);
        }
        JsonObject index = new JsonObject();
        index.add("objects", objects);
        return index;
    }

    private static String sha1(byte[] data) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-1").digest(data)).toLowerCase(Locale.ROOT);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpClient httpClient() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    }

    private AssetDownloader downloader(int workers, boolean withBadSource) {
        return new AssetDownloader(workers, httpClient(), hash -> withBadSource
                ? List.of(badBase + "/" + hash, goodBase + "/" + hash)
                : List.of(goodBase + "/" + hash));
    }

    private static List<String> hashes(JsonObject index) {
        List<String> hashes = new ArrayList<>();
        for (var entry : index.getAsJsonObject("objects").entrySet()) {
            hashes.add(entry.getValue().getAsJsonObject().get("hash").getAsString());
        }
        return hashes;
    }

    @Test
    void downloadsEveryObjectAndWaitsForChecksums(@TempDir Path tmp) throws Exception {
        startServers();
        JsonObject index = index(20);
        List<String> hashes = hashes(index);
        AtomicInteger lastDone = new AtomicInteger();
        AtomicReference<String> lastMessage = new AtomicReference<>("");

        AssetDownloader.Result result = downloader(4, false).download(index, tmp,
                (done, total, message) -> {
                    lastDone.set(done);
                    lastMessage.set(message);
                }, () -> false);

        assertEquals(20, result.total());
        assertEquals(20, result.downloaded());
        assertEquals(0, result.missing(), "所有对象都应下载成功：" + result.missingSamples());
        assertEquals(20, lastDone.get(), "最后一个进度帧必须是总数");
        assertTrue(lastMessage.get().contains("20/20"), "进度消息应包含完成数：" + lastMessage.get());
        for (int i = 0; i < hashes.size(); i++) {
            String hash = hashes.get(i);
            Path file = tmp.resolve(hash.substring(0, 2)).resolve(hash);
            assertTrue(Files.isRegularFile(file), "落盘文件缺失：" + file);
            assertEquals(sha1(Files.readAllBytes(file)), hash, "落盘内容必须与哈希一致");
        }
        assertFalse(Files.walk(tmp).anyMatch(p -> p.getFileName().toString().endsWith(".part")),
                "不应残留 .part 临时文件");
        assertEquals(20, goodRequests.get(), "每个对象只应请求一次（不再先 probe 再分块）");
    }

    @Test
    void skipsObjectsAlreadyOnDiskWithoutTouchingNetwork(@TempDir Path tmp) throws Exception {
        startServers();
        JsonObject index = index(6);
        AssetDownloader downloader = downloader(4, false);
        assertEquals(6, downloader.download(index, tmp, null, () -> false).downloaded());
        int requestsAfterFirstRun = goodRequests.get();

        AssetDownloader.Result second = downloader.download(index, tmp, null, () -> false);

        assertEquals(0, second.downloaded(), "第二次不应重新下载");
        assertEquals(6, second.reused(), "第二次应全部命中本地文件");
        assertEquals(0, second.missing());
        assertEquals(requestsAfterFirstRun, goodRequests.get(), "第二次不应产生任何请求");
    }

    @Test
    void demotesDeadMirrorInsteadOfPayingTimeoutPerFile(@TempDir Path tmp) throws Exception {
        startServers();
        JsonObject index = index(12);

        AssetDownloader.Result result = downloader(4, true).download(index, tmp,
                null, () -> false);

        assertEquals(0, result.missing(), "坏源应回退到好源：" + result.missingSamples());
        // 4 个 worker 的首批任务各尝试一次坏源；连败 2 次后整体降级，其余 8 个对象不应再碰坏源。
        assertTrue(badRequests.get() <= 6,
                "坏源连败后必须整体降级，实际仍请求了 " + badRequests.get() + " 次");
    }

    @Test
    void reportsMissingObjectsInsteadOfPretendingSuccess(@TempDir Path tmp) throws Exception {
        startServers();
        JsonObject index = index(4);
        // 让其中一个对象在所有源上都 404（服务器端删除字节）
        String missingLogicalPath = "minecraft/test/object-2.bin";
        String missingHash = index.getAsJsonObject("objects")
                .getAsJsonObject(missingLogicalPath).get("hash").getAsString();
        servedBytes.remove(missingHash);

        AssetDownloader.Result result = downloader(2, true).download(index, tmp, null,
                () -> false);

        assertEquals(1, result.missing(), "缺失对象必须如实上报");
        assertEquals(3, result.available());
        assertFalse(result.missingSamples().isEmpty(), "应给出缺失样例，便于错误信息展示");
        assertTrue(result.missingSamples().get(0).startsWith(missingHash.substring(0, 8)));
    }

    @Test
    void rejectsContentWithWrongChecksum(@TempDir Path tmp) throws Exception {
        startServers();
        JsonObject index = index(1);
        String hash = hashes(index).get(0);
        servedBytes.put(hash, "tampered-bytes".getBytes(StandardCharsets.UTF_8));

        AssetDownloader.Result result = downloader(1, false).download(index, tmp, null,
                () -> false);

        assertEquals(1, result.missing(), "SHA1 不符必须判为失败");
        assertFalse(Files.exists(tmp.resolve(hash.substring(0, 2)).resolve(hash)),
                "校验失败的文件不能落盘");
    }

    @Test
    void honoursCancellation(@TempDir Path tmp) throws Exception {
        startServers();
        JsonObject index = index(8);
        assertThrows(InstallCancelledException.class,
                () -> downloader(2, false).download(index, tmp, null, () -> true));
    }

    @Test
    void assetUrlsRespectMirrorMode() {
        String hash = "0123456789abcdef0123456789abcdef01234567";
        List<String> preferMirror = AssetDownloader.assetObjectUrls(
                hash, org.dendrite.core.download.MirrorRules.Mode.PREFER_MIRROR);
        List<String> requireOfficial = AssetDownloader.assetObjectUrls(
                hash, org.dendrite.core.download.MirrorRules.Mode.OFFICIAL_ONLY);
        List<String> preferOfficial = AssetDownloader.assetObjectUrls(
                hash, org.dendrite.core.download.MirrorRules.Mode.PREFER_OFFICIAL);

        assertTrue(preferMirror.get(0).startsWith("https://bmclapi2.bangbang93.com/assets/"));
        assertTrue(preferMirror.get(1).startsWith("https://resources.download.minecraft.net/"));
        assertEquals(1, requireOfficial.size(), "只用官方源时不应带镜像候选");
        assertTrue(requireOfficial.get(0).startsWith("https://resources.download.minecraft.net/"));
        assertTrue(preferOfficial.get(0).startsWith("https://resources.download.minecraft.net/"));
    }
}
