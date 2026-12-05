package org.dendrite.core.content;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.dendrite.core.download.MirrorRules;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 只用本地 HTTP 服务与注入的阻塞客户端，不访问外网，也不读写用户目录。 */
@Timeout(5)
class ContentHttpTimeoutTest {
    private static final Duration BUDGET = Duration.ofMillis(150);
    private static final Duration ASSERTION_LIMIT = Duration.ofSeconds(1);
    private static final String TEST_BASE = "https://api.modrinth.com/v2";

    enum Platform { CURSEFORGE, MODRINTH }

    private static Runnable request(Platform platform, HttpClient http, Duration budget, String base) {
        return switch (platform) {
            case CURSEFORGE -> {
                CurseForgeClient client = new CurseForgeClient("test-key", http, budget, base, base);
                yield () -> client.project("test");
            }
            case MODRINTH -> {
                ModrinthClient client = new ModrinthClient(MirrorRules.bmclApi(), http, budget, base);
                yield () -> client.project("test");
            }
        };
    }

    static Stream<Arguments> stalledResponses() {
        return Arrays.stream(Platform.values()).flatMap(platform -> Stream.of(
                Arguments.of(platform, false), Arguments.of(platform, true)));
    }

    @ParameterizedTest
    @MethodSource("stalledResponses")
    void localServerStallHasBoundedWait(Platform platform, boolean sendHeaders) throws Exception {
        CountDownLatch received = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (LocalServer server = new LocalServer(exchange -> {
            if (sendHeaders) {
                // 先发响应头及部分 JSON，验证预算也覆盖响应体卡住的情形。
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write('{');
                exchange.getResponseBody().flush();
            }
            received.countDown();
            try {
                release.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        })) {
            try {
                Runnable call = request(platform, HttpClient.newHttpClient(), BUDGET, server.base());
                IllegalStateException failure = assertTimeout(ASSERTION_LIMIT,
                        () -> assertThrows(IllegalStateException.class, call::run));
                assertTrue(failure.getMessage().contains("网络请求超时"), failure.getMessage());
                assertEquals(0, received.getCount(), "请求应到达本地服务");
            } finally {
                release.countDown();
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Platform.class)
    void synchronousSendIgnoringTimeoutAndInterruptStillHasBoundedWait(Platform platform)
            throws Exception {
        BlockingHttpClient http = new BlockingHttpClient(2);
        try {
            Runnable call = request(platform, http, BUDGET, TEST_BASE);
            IllegalStateException failure = assertTimeout(ASSERTION_LIMIT,
                    () -> assertThrows(IllegalStateException.class, call::run));
            assertTrue(failure.getMessage().contains("网络请求超时"), failure.getMessage());
            Throwable timeout = platform == Platform.CURSEFORGE
                    ? failure.getCause().getCause() : failure.getCause();
            assertInstanceOf(HttpTimeoutException.class, timeout);
            assertInstanceOf(TimeoutException.class, timeout.getCause(), "必须由外层 Future 预算终止等待");
            assertTrue(http.cancelled.await(1, TimeUnit.SECONDS), "超时必须取消两个后端的任务");
            assertEquals(2, http.calls.get(), "非中断失败仍应切换候选后端");
            assertEquals(BUDGET, http.requestTimeout);
            assertFalse(http.usedPlatformThread.get(), "完整同步 send 必须在虚拟线程运行");
            assertEquals(2, http.exited.getCount(), "返回时不能等待不响应中断的任务退出");
        } finally {
            http.release.countDown();
            assertTrue(http.exited.await(1, TimeUnit.SECONDS), "测试任务应在释放后退出");
        }
    }

    @ParameterizedTest
    @EnumSource(Platform.class)
    void interruptCancelsSendAndDoesNotTryNextBackend(Platform platform) throws Exception {
        BlockingHttpClient http = new BlockingHttpClient(1);
        Runnable call = request(platform, http, Duration.ofSeconds(3), TEST_BASE);
        FutureTask<Boolean> result = new FutureTask<>(() -> {
            IllegalStateException failure = assertThrows(IllegalStateException.class, call::run);
            assertTrue(failure.getMessage().contains("中断"), failure.getMessage());
            assertInstanceOf(InterruptedException.class, failure.getCause());
            return Thread.currentThread().isInterrupted();
        });
        Thread caller = Thread.ofVirtual().start(result);
        try {
            assertTrue(http.entered.await(1, TimeUnit.SECONDS));
            caller.interrupt();
            assertTrue(result.get(1, TimeUnit.SECONDS), "必须保留调用方中断状态");
            assertTrue(http.cancelled.await(1, TimeUnit.SECONDS), "中断必须取消 send 任务");
            assertEquals(1, http.calls.get(), "中断后不能尝试第二后端");
        } finally {
            caller.interrupt();
            http.release.countDown();
            assertTrue(http.exited.await(1, TimeUnit.SECONDS));
        }
    }

    @ParameterizedTest
    @EnumSource(Platform.class)
    void alreadyInterruptedCallerDoesNotStartHttpTask(Platform platform) throws Exception {
        BlockingHttpClient http = new BlockingHttpClient(0);
        Runnable call = request(platform, http, BUDGET, TEST_BASE);
        FutureTask<Boolean> result = new FutureTask<>(() -> {
            Thread.currentThread().interrupt();
            IllegalStateException failure = assertThrows(IllegalStateException.class, call::run);
            assertTrue(failure.getMessage().contains("中断"), failure.getMessage());
            return Thread.currentThread().isInterrupted();
        });
        Thread caller = Thread.ofVirtual().start(result);
        try {
            assertTrue(result.get(1, TimeUnit.SECONDS));
            assertEquals(0, http.calls.get(), "已中断时连第一个后端也不能调用");
        } finally {
            caller.interrupt();
            http.release.countDown();
        }
    }

    @Test
    void curseForgeParsesLocalJsonWithoutChangingResults() throws Exception {
        try (LocalServer server = new LocalServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = path.endsWith("/search") ? """
                    {"data":[{"id":123,"slug":"test","name":"测试模组","summary":"简介"}],
                     "pagination":{"totalCount":9,"index":4}}
                    """ : path.endsWith("/files") ? """
                    {"data":[{"id":4321001,"fileName":"test.jar","fileLength":42,
                     "hashes":[{"algo":1,"value":"abc"}],"gameVersions":["1.20.1"],
                     "dependencies":[{"modId":456,"relationType":3}]}]}
                    """ : """
                    {"data":{"id":123,"slug":"test","name":"测试模组","allowModDistribution":false}}
                    """;
            respond(exchange, body);
        })) {
            CurseForgeClient client = new CurseForgeClient("", HttpClient.newHttpClient(),
                    ASSERTION_LIMIT, server.base(), server.base());
            var search = client.search("测试", "", null, "mod", 5, 4, null);
            assertEquals(9, search.totalHits());
            assertEquals(4, search.offset());
            assertEquals("测试模组", search.projects().getFirst().title());
            assertEquals("123", client.project("123").projectId());
            assertFalse(client.distributionAllowed("123"));
            var file = client.listFiles("123", "", null, 1).getFirst();
            assertEquals("4321001", file.fileId());
            assertEquals("abc", file.sha1());
            assertEquals(42, file.size());
            assertEquals(CurseForgeClient.cdnUrl(4321001, "test.jar"), file.url());
            assertTrue(file.dependencies().getFirst().required());
        }
    }

    @Test
    void modrinthParsesLocalObjectAndArrayWithoutChangingResults() throws Exception {
        try (LocalServer server = new LocalServer(exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = path.endsWith("/search") ? """
                    {"hits":[{"project_id":"test","title":"测试模组","latest_version":"v1"}],
                     "total_hits":9,"offset":4}
                    """ : path.endsWith("/version") ? """
                    [{"id":"v1","version_number":"1.0","game_versions":["1.20.1"],"loaders":["fabric"],
                      "files":[{"filename":"test.jar","url":"local","size":42,
                                "hashes":{"sha1":"abc"},"primary":true}],
                      "dependencies":[{"project_id":"dep","dependency_type":"required"}]}]
                    """ : """
                    {"id":"test","title":"测试模组","license":{"id":"MIT"},"versions":["v1"]}
                    """;
            respond(exchange, body);
        })) {
            ModrinthClient client = new ModrinthClient(MirrorRules.bmclApi(), HttpClient.newHttpClient(),
                    ASSERTION_LIMIT, server.base());
            var search = client.search("测试", "", null, "mod", 5, 4);
            assertEquals(9, search.totalHits());
            assertEquals(4, search.offset());
            assertEquals("测试模组", search.projects().getFirst().title());
            assertEquals("v1", search.projects().getFirst().latestVersionId());
            var project = client.project("test");
            assertEquals("MIT", project.license());
            assertEquals("v1", project.latestVersionId());
            var version = client.listVersions("test", "", null, 1).getFirst();
            assertEquals("v1", version.versionId());
            assertEquals("abc", version.files().getFirst().sha1());
            assertEquals(42, version.files().getFirst().size());
            assertTrue(version.files().getFirst().primary());
            assertTrue(version.dependencies().getFirst().required());
        }
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static final class LocalServer implements AutoCloseable {
        private final HttpServer server;

        LocalServer(HttpHandler handler) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(task -> Thread.ofVirtual().start(task));
            server.createContext("/", exchange -> {
                try (exchange) {
                    handler.handle(exchange);
                }
            });
            server.start();
        }

        String base() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    /** 模拟同步 DNS 等不响应请求超时、甚至不退出的 send；测试结束显式释放。 */
    private static final class BlockingHttpClient extends HttpClient {
        private final HttpClient delegate = HttpClient.newHttpClient();
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final CountDownLatch cancelled;
        private final CountDownLatch exited;
        private final AtomicInteger calls = new AtomicInteger();
        private final AtomicBoolean usedPlatformThread = new AtomicBoolean();
        private volatile Duration requestTimeout;

        BlockingHttpClient(int expectedCalls) {
            cancelled = new CountDownLatch(expectedCalls);
            exited = new CountDownLatch(expectedCalls);
        }

        @Override
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
                throws IOException {
            calls.incrementAndGet();
            requestTimeout = request.timeout().orElseThrow();
            if (!Thread.currentThread().isVirtual()) {
                usedPlatformThread.set(true);
            }
            entered.countDown();
            try {
                while (true) {
                    try {
                        release.await();
                        break;
                    } catch (InterruptedException e) {
                        cancelled.countDown();
                    }
                }
                throw new IOException("测试阻塞已释放");
            } finally {
                exited.countDown();
            }
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                HttpRequest request, HttpResponse.BodyHandler<T> handler) {
            throw new AssertionError("不能改用 sendAsync");
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                HttpResponse.BodyHandler<T> handler, HttpResponse.PushPromiseHandler<T> pushHandler) {
            throw new AssertionError("不能改用 sendAsync");
        }

        @Override public Optional<CookieHandler> cookieHandler() { return delegate.cookieHandler(); }
        @Override public Optional<Duration> connectTimeout() { return delegate.connectTimeout(); }
        @Override public Redirect followRedirects() { return delegate.followRedirects(); }
        @Override public Optional<ProxySelector> proxy() { return delegate.proxy(); }
        @Override public SSLContext sslContext() { return delegate.sslContext(); }
        @Override public SSLParameters sslParameters() { return delegate.sslParameters(); }
        @Override public Optional<Authenticator> authenticator() { return delegate.authenticator(); }
        @Override public Version version() { return delegate.version(); }
        @Override public Optional<Executor> executor() { return delegate.executor(); }
    }
}
