package org.dendrite.core.auth;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Yggdrasil 客户端测试：用本地 HTTP 服务器模拟 authlib-injector 兼容服务端，
 * 不依赖外网，断言请求体与错误翻译。
 */
class YggdrasilClientTest {

    private HttpServer server;
    private ExecutorService executor;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    /** 启动一个假的 Yggdrasil 服务端。 */
    private String startServer(AtomicReference<String> capturedAuthBody) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        server.createContext("/api/yggdrasil", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String method = exchange.getRequestMethod();

            String response;
            int status = 200;
            if (path.equals("/api/yggdrasil") && "GET".equals(method)) {
                response = """
                        {"serverName":"测试皮肤站","implementationName":"authlib-injector",
                         "links":{"register":"https://skin.example.com/register"}}
                        """;
            } else if (path.equals("/api/yggdrasil/authserver/authenticate")) {
                capturedAuthBody.set(body);
                if (body.contains("\"password\":\"wrong\"")) {
                    status = 403;
                    response = """
                            {"error":"ForbiddenOperationException",
                             "errorMessage":"Invalid credentials. Invalid username or password."}
                            """;
                } else if (body.contains("\"password\":\"noprofile\"")) {
                    response = "{\"accessToken\":\"tok\",\"clientToken\":\"ct\"}";
                } else {
                    response = """
                            {"accessToken":"token-abc","clientToken":"ct-123",
                             "selectedProfile":{"id":"069a79f444e94726a5bae090b29a4f4d","name":"Notch"},
                             "availableProfiles":[{"id":"069a79f444e94726a5bae090b29a4f4d","name":"Notch"}]}
                            """;
                }
            } else if (path.equals("/api/yggdrasil/authserver/refresh")) {
                response = """
                        {"accessToken":"refreshed-token","clientToken":"ct-123"}
                        """;
            } else if (path.equals("/api/yggdrasil/authserver/validate")) {
                status = 204;
                response = "";
            } else {
                status = 404;
                response = "{}";
            }

            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                exchange.getResponseBody().write(bytes);
            }
            exchange.close();
        });

        executor = Executors.newFixedThreadPool(4);
        server.setExecutor(executor);
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/api/yggdrasil";
    }

    @Test
    void fetchServerMeta() throws IOException {
        String root = startServer(new AtomicReference<>());
        YggdrasilClient client = new YggdrasilClient();

        YggdrasilClient.ServerMeta meta = client.fetchMeta(root);
        assertEquals("测试皮肤站", meta.name());
        assertEquals("authlib-injector", meta.implementation());
        assertEquals("https://skin.example.com/register", meta.registerUrl());
    }

    @Test
    void authenticateSendsAgentAndReturnsProfile() throws IOException {
        AtomicReference<String> body = new AtomicReference<>();
        String root = startServer(body);
        YggdrasilClient client = new YggdrasilClient();

        YggdrasilClient.Session session = client.authenticate(root, "Notch", "secret", null);

        assertEquals("token-abc", session.accessToken());
        assertEquals("ct-123", session.clientToken());
        assertEquals("069a79f4-44e9-4726-a5ba-e090b29a4f4d", session.uuid(),
                "服务器返回的 UUID 应被规范化");
        assertEquals("Notch", session.name());

        // 必须符合 Yggdrasil 规范：agent.name=Minecraft, agent.version=1
        String sent = body.get();
        assertTrue(sent.contains("\"name\":\"Minecraft\""), "请求体应包含 agent：" + sent);
        assertTrue(sent.contains("\"version\":1"));
        assertTrue(sent.contains("\"username\":\"Notch\""));
        assertTrue(sent.contains("clientToken"), "客户端应自动生成 clientToken");
    }

    @Test
    void wrongPasswordMapsToChineseMessage() throws IOException {
        String root = startServer(new AtomicReference<>());
        YggdrasilClient client = new YggdrasilClient();

        YggdrasilClient.AuthException error = assertThrows(YggdrasilClient.AuthException.class,
                () -> client.authenticate(root, "Notch", "wrong", null));
        assertTrue(error.getMessage().contains("用户名或密码错误"),
                "403 ForbiddenOperationException 应翻译成中文提示，实际=" + error.getMessage());
    }

    @Test
    void missingProfileFallsBackToOfflineUuid() throws IOException {
        String root = startServer(new AtomicReference<>());
        YggdrasilClient client = new YggdrasilClient();

        YggdrasilClient.Session session = client.authenticate(root, "Steve", "noprofile", null);
        assertEquals(Account.offlineUuid("Steve"), session.uuid(),
                "服务器未给 UUID 时应回退到离线规则，保证能进游戏");
    }

    @Test
    void refreshAndValidate() throws IOException {
        String root = startServer(new AtomicReference<>());
        YggdrasilClient client = new YggdrasilClient();

        YggdrasilClient.Session session = client.refresh(root, "old-token", "ct-123");
        assertEquals("refreshed-token", session.accessToken());

        assertTrue(client.validate(root, "token-abc", "ct-123"), "204 应判定为有效");
    }

    @Test
    void unreachableServerProducesNetworkError() {
        YggdrasilClient client = new YggdrasilClient();
        // 用一个必然拒绝连接的端口
        YggdrasilClient.AuthException error = assertThrows(YggdrasilClient.AuthException.class,
                () -> client.authenticate("http://127.0.0.1:1/api/yggdrasil", "u", "p", null));
        assertTrue(error.code().equals("network_error") || error.getMessage().contains("无法连接"),
                "网络不可达应给出明确提示，实际=" + error.getMessage());
    }

    @Test
    void emptyCredentialsRejectedBeforeNetwork() {
        YggdrasilClient client = new YggdrasilClient();
        assertThrows(YggdrasilClient.AuthException.class,
                () -> client.authenticate("http://127.0.0.1:1/api/yggdrasil", "", "p", null));
        assertThrows(YggdrasilClient.AuthException.class,
                () -> client.authenticate("http://127.0.0.1:1/api/yggdrasil", "u", "", null));
    }

    @Test
    void authlibInjectorArgsShape() {
        java.util.List<String> args = AuthlibInjector.jvmArgs(
                java.nio.file.Path.of("/libs/authlib-injector-1.2.5.jar"),
                "https://littleskin.cn/api/yggdrasil/",
                "{\"serverName\":\"LittleSkin\"}");

        assertEquals(2, args.size());
        assertTrue(args.get(0).startsWith("-javaagent:"), args.get(0));
        assertTrue(args.get(0).endsWith("=https://littleskin.cn/api/yggdrasil"),
                "apiRoot 应去掉尾斜杠：" + args.get(0));
        assertTrue(args.get(1).startsWith("-Dauthlibinjector.yggdrasil.prefetched="));
        // prefetched 必须是 JSON 的 Base64
        String base64 = args.get(1).substring("-Dauthlibinjector.yggdrasil.prefetched=".length());
        String decoded = new String(java.util.Base64.getDecoder().decode(base64),
                StandardCharsets.UTF_8);
        assertTrue(decoded.contains("LittleSkin"));
        assertFalse(decoded.isBlank());
    }

    @Test
    void authlibInjectorArgsWithoutMeta() {
        java.util.List<String> args = AuthlibInjector.jvmArgs(
                java.nio.file.Path.of("x.jar"), "https://a.example.com", null);
        assertEquals(1, args.size(), "没有 meta 时只注入 javaagent");
    }
}
