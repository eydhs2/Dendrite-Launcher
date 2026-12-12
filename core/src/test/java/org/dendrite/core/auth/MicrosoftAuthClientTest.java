package org.dendrite.core.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import javax.net.ssl.SSLSession;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 微软登录的离线回归。
 *
 * <p>守六件与网络无关但最容易错的事：
 * <ol>
 *   <li>内置客户端是 <b>GUID 形态的现代应用</b>，且默认 method 必须走微软身份平台 v2.0
 *       ——GUID 绝不能被送进已停用的 {@code login.live.com} legacy 流程；</li>
 *   <li>client id 形态判定同时接受 GUID 与 16 位十六进制（旧 {@code DENDRITE_MS_CLIENT_ID}
 *       覆盖值），且 16 位 hex 才落到 legacy；</li>
 *   <li>设备码请求的 URL 与 form 参数正确（v2.0 端点 + client_id + XboxLive.signin
 *       offline_access，不需要 redirect_uri）——用 mock HttpClient 断言，不打真网；</li>
 *   <li>用户粘回来的可能是整段地址、也可能只是 code，甚至可能是「取消授权」的回调——
 *       最后这种必须单独识别，否则会拿 <code>access_denied</code> 去换令牌换出一个莫名其妙的
 *       invalid_grant；</li>
 *   <li>XSTS 的错误码要翻译成人话（没 Xbox 档案 / 地区受限 / 未成年账号）；</li>
 *   <li>refresh token 会轮换，账号状态更新时不能把它丢掉。</li>
 * </ol>
 */
class MicrosoftAuthClientTest {

    // ------------------------------------------------------------------
    //  1. 内置 AppID 与默认 method
    // ------------------------------------------------------------------

    @Test
    void builtInClientIsAModernGuidAndDefaultMethodIsV2() {
        String clientId = MicrosoftAuthClient.defaultClientId();
        assertTrue(MicrosoftAuthClient.looksLikeModernClientId(clientId),
                "内置 AppID 必须是 Azure AD 的 GUID 形态：" + clientId);
        assertTrue(MicrosoftAuthClient.looksLikeClientId(clientId));

        MicrosoftAuthClient.Method method = MicrosoftAuthClient.defaultMethod();
        assertTrue(method.modern(), "默认 method 必须是现代 v2.0（GUID 不能走 legacy Live 流程）");
        assertEquals(clientId, method.clientId());
        assertEquals(MicrosoftAuthClient.DEFAULT_REDIRECT_URI, method.redirectUri());
        assertEquals("XboxLive.signin offline_access", method.scope());
        assertTrue(method.prefixedTicket(), "v2.0 令牌给 XBL 时必须带 d= 前缀");
        assertEquals(MicrosoftAuthClient.DEFAULT.modern(), method.modern());
        assertEquals(MicrosoftAuthClient.DEFAULT.clientId(), method.clientId());
    }

    @Test
    void deviceCodeFormOnlyCarriesClientIdAndScope() {
        MicrosoftAuthClient.Method method = MicrosoftAuthClient.defaultMethod();
        Map<String, String> form = MicrosoftAuthClient.deviceCodeForm(method);
        assertEquals(2, form.size(), "设备码参数只应有 client_id 与 scope：" + form);
        assertEquals(method.clientId(), form.get("client_id"));
        assertEquals("XboxLive.signin offline_access", form.get("scope"));
        assertFalse(form.containsKey("redirect_uri"), "设备码不需要 redirect_uri");
    }

    @Test
    void deviceCodeRequestPostsToV2EndpointWithDefaultAppId() throws Exception {
        // mock HTTP：只校验请求行/URL 与解析结果，不打真网、不打印 device_code
        AtomicReference<HttpRequest> captured = new AtomicReference<>();
        String body = "{\"device_code\":\"test-device-code\",\"user_code\":\"ABCD-EFGH\","
                + "\"verification_uri\":\"https://microsoft.com/devicelogin\","
                + "\"expires_in\":900,\"interval\":5,"
                + "\"message\":\"To sign in, use a web browser...\"}";
        MicrosoftAuthClient client = new MicrosoftAuthClient(
                stubClient(new FakeResponse(200, body), captured), Duration.ofSeconds(5));

        MicrosoftAuthClient.DeviceCode device = client.requestDeviceCode(MicrosoftAuthClient.defaultMethod());

        assertNotNull(captured.get(), "设备码请求没有发出");
        assertEquals("POST", captured.get().method());
        assertEquals(MicrosoftAuthClient.MODERN_DEVICECODE_URL, captured.get().uri().toString(),
                "设备码必须打 v2.0 /devicecode 端点");
        assertFalse(captured.get().uri().toString().contains("login.live.com"),
                "GUID 形态的 client id 不得走旧版 Live 端点");
        assertEquals("ABCD-EFGH", device.userCode());
        assertEquals("https://microsoft.com/devicelogin", device.verificationUri());
        assertEquals(900, device.expiresIn());
        assertEquals(5, device.intervalSeconds());
        assertEquals(MicrosoftAuthClient.defaultClientId(), MicrosoftAuthClient.deviceCodeForm(
                MicrosoftAuthClient.defaultMethod()).get("client_id"));
    }

    @Test
    void legacyMethodCannotUseTheDeviceCodeFlow() {
        MicrosoftAuthClient.Method legacy = MicrosoftAuthClient.Method.legacy("0123456789abcdef");
        assertFalse(legacy.modern());
        MicrosoftAuthClient.AuthException failure = assertThrows(
                MicrosoftAuthClient.AuthException.class,
                () -> new MicrosoftAuthClient().requestDeviceCode(legacy));
        assertEquals("legacy_client_id", failure.code());
        assertTrue(failure.getMessage().contains("内置"), failure.getMessage());
    }

    // ------------------------------------------------------------------
    //  2. client id 形态校验与 method 选择
    // ------------------------------------------------------------------

    @Test
    void clientIdShapeValidationAcceptsGuidAndLegacyHex() {
        assertTrue(MicrosoftAuthClient.looksLikeClientId("00000000-1111-2222-3333-444444444444"));
        assertTrue(MicrosoftAuthClient.looksLikeClientId("A89CF484-F724-4770-AC6D-139105D22451"));
        assertTrue(MicrosoftAuthClient.looksLikeClientId("0123456789abcdef"));
        assertTrue(MicrosoftAuthClient.looksLikeClientId("0123456789ABCDEF"));

        assertTrue(MicrosoftAuthClient.looksLikeModernClientId("00000000-1111-2222-3333-444444444444"));
        assertFalse(MicrosoftAuthClient.looksLikeModernClientId("0123456789abcdef"),
                "16 位 hex 是旧 Live 形态，不是现代 GUID");

        for (String bad : new String[]{
                null, "", "   ", "00000000111122223333444444444444",
                "00000000-1111-2222-3333-44444444444",  // 少一位
                "00000000-1111-2222-3333-4444444444444", // 多一位
                "0123456789abcde",                       // 15 位 hex
                "0123456789abcdef0",                     // 17 位 hex
                "abcdefgh-ijkl-mnop-qrst-uvwxyz012345",
        }) {
            assertFalse(MicrosoftAuthClient.looksLikeClientId(bad),
                    "不应被当成合法 client id：" + bad);
        }
    }

    @Test
    void methodSelectionFollowsClientIdShape() {
        // GUID → 现代 v2.0（无论大小写）
        for (String guid : new String[]{
                "00000000-1111-2222-3333-444444444444",
                "A89CF484-F724-4770-AC6D-139105D22451",
        }) {
            MicrosoftAuthClient.Method method = MicrosoftAuthClient.methodFor(
                    guid, "http://localhost:51234/dendrite/callback");
            assertTrue(method.modern(), "GUID 必须走现代 v2.0：" + guid);
            assertEquals(guid, method.clientId());
            assertEquals("http://localhost:51234/dendrite/callback", method.redirectUri(),
                    "现代 method 必须保留调用方给的本机回调地址");
            assertEquals("XboxLive.signin offline_access", method.scope());
        }

        // 16 位 hex → legacy 形态（仅为兼容老覆盖值；Core 会提示改用内置 AppID）
        MicrosoftAuthClient.Method legacy = MicrosoftAuthClient.methodFor(
                "0123456789abcdef", "http://localhost:51234/dendrite/callback");
        assertFalse(legacy.modern());
        assertEquals("https://login.live.com/oauth20_desktop.srf", legacy.redirectUri());
        assertEquals("service::user.auth.xboxlive.com::MBI_SSL", legacy.scope());
        assertFalse(legacy.prefixedTicket());
    }

    @Test
    void modernAuthorizeUrlNeverPointsAtLegacyLive() {
        MicrosoftAuthClient.Method method = MicrosoftAuthClient.defaultMethod();
        String url = new MicrosoftAuthClient().authorizeUrlModern(
                method, "http://localhost:51234/dendrite/callback", "st-1",
                MicrosoftAuthClient.codeChallengeOf(MicrosoftAuthClient.newCodeVerifier()));
        assertTrue(url.startsWith(MicrosoftAuthClient.MODERN_AUTHORIZE_URL + "?"), url);
        assertFalse(url.contains("login.live.com"), "GUID 形态不得打旧版 Live 授权页");
        Map<String, String> params = MicrosoftAuthClient.parseQueryLike(url);
        assertEquals(MicrosoftAuthClient.defaultClientId(), params.get("client_id"));
        assertEquals("XboxLive.signin offline_access", params.get("scope"));
    }

    // ------------------------------------------------------------------
    //  3. 旧版回调解析（保留：文档/排障仍可能贴旧地址）
    // ------------------------------------------------------------------

    @Test
    void extractsCodeFromDesktopRedirectUrl() throws Exception {
        String pasted = "https://login.live.com/oauth20_desktop.srf?code=M.C531_BAY.2.U.abcd-1234&lc=1033";
        assertEquals("M.C531_BAY.2.U.abcd-1234", MicrosoftAuthClient.extractCode(pasted));
    }

    @Test
    void extractsCodeFromQueryOnlyAndFromBareCode() throws Exception {
        assertEquals("M.C123", MicrosoftAuthClient.extractCode("code=M.C123&state=x"));
        assertEquals("M.C1234567890abcdefghij", MicrosoftAuthClient.extractCode("  M.C1234567890abcdefghij  "));
        // 前面混进别的文字也能救回来（用户常常连浏览器标题一起复制）
        assertTrue(MicrosoftAuthClient.extractCode("登录成功 https://login.live.com/oauth20_desktop.srf?code=M.Cxyz")
                .startsWith("M.Cxyz"));
    }

    @Test
    void recognisesCancelledAuthorisation() {
        MicrosoftAuthClient.AuthException cancelled = assertThrows(
                MicrosoftAuthClient.AuthException.class,
                () -> MicrosoftAuthClient.extractCode(
                        "https://login.live.com/oauth20_desktop.srf?error=access_denied"
                                + "&error_description=The+user+has+denied+access"));
        assertEquals("oauth_access_denied", cancelled.code());
        assertTrue(cancelled.getMessage().contains("access_denied"));
        assertTrue(cancelled.getMessage().contains("重新登录"));
    }

    @Test
    void rejectsEmptyOrUnusableInput() {
        assertEquals("empty_input", assertThrows(MicrosoftAuthClient.AuthException.class,
                () -> MicrosoftAuthClient.extractCode("   ")).code());
        assertEquals("no_code", assertThrows(MicrosoftAuthClient.AuthException.class,
                () -> MicrosoftAuthClient.extractCode("这是一段说明文字，没有 code")).code());
        assertEquals("no_code", assertThrows(MicrosoftAuthClient.AuthException.class,
                () -> MicrosoftAuthClient.extractCode("https://login.live.com/oauth20_desktop.srf")).code());
    }

    @Test
    void unapprovedAppRegistrationIsRecognised() {
        // Minecraft 服务对「未获 allow list 批准的应用」的真实响应（纯文本，不是 JSON）
        String body = "{\"error\":\"Invalid app registration, see https://aka.ms/AppRegInfo\"}";
        assertTrue(MicrosoftAuthClient.looksLikeUnapprovedApp(403, body));
        assertTrue(MicrosoftAuthClient.looksLikeUnapprovedApp(401, "Invalid app registration"));
        // 只是令牌过期 / 一般 403，不能误判成"应用未获批"
        assertFalse(MicrosoftAuthClient.looksLikeUnapprovedApp(403, "{\"error\":\"invalid_grant\"}"));
        assertFalse(MicrosoftAuthClient.looksLikeUnapprovedApp(200, "Invalid app registration"));
        assertFalse(MicrosoftAuthClient.looksLikeUnapprovedApp(403, null));
    }

    @Test
    void modernFlowUsesPkceAndItsOwnEndpoints() {
        // 自定义 Azure 应用也是同一套标准 OAuth：v2.0 端点 + S256 challenge + XboxLive.signin scope
        MicrosoftAuthClient.Method method =
                MicrosoftAuthClient.Method.modern("00000000-1111-2222-3333-444444444444",
                        "http://localhost:51234/dendrite/callback");
        String verifier = MicrosoftAuthClient.newCodeVerifier();
        assertTrue(verifier.length() >= 43 && verifier.length() <= 128, "verifier 长度不合规：" + verifier.length());
        String challenge = MicrosoftAuthClient.codeChallengeOf(verifier);
        assertEquals(43, challenge.length(), "S256 challenge 应是 43 字符 base64url");
        assertFalse(challenge.contains("="), "challenge 必须去掉 base64 填充");

        String url = new MicrosoftAuthClient().authorizeUrlModern(
                method, method.redirectUri(), "st-1", challenge);
        assertTrue(url.startsWith(MicrosoftAuthClient.MODERN_AUTHORIZE_URL + "?"), url);
        Map<String, String> params = MicrosoftAuthClient.parseQueryLike(url);
        assertEquals(method.clientId(), params.get("client_id"));
        assertEquals("http://localhost:51234/dendrite/callback", params.get("redirect_uri"));
        assertEquals(challenge, params.get("code_challenge"));
        assertEquals("S256", params.get("code_challenge_method"));
        assertEquals("XboxLive.signin offline_access", params.get("scope"));
        assertTrue(method.prefixedTicket(), "v2.0 令牌给 XBL 时必须带 d= 前缀");
    }

    @Test
    void normalisesMicrosoftUuid() {
        assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5",
                MicrosoftAuthClient.normalizeUuid("069a79f444e94726a5befca90e38aaf5"));
        assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5",
                MicrosoftAuthClient.normalizeUuid("069A79F4-44E9-4726-A5BE-FCA90E38AAF5"));
    }

    @Test
    void xstsErrorsAreExplainedInChinese() {
        assertTrue(MicrosoftAuthClient.describeXstsError(2148916233L).contains("Xbox 档案"));
        assertTrue(MicrosoftAuthClient.describeXstsError(2148916235L).contains("地区"));
        assertTrue(MicrosoftAuthClient.describeXstsError(2148916238L).contains("未成年"));
        assertTrue(MicrosoftAuthClient.describeXstsError(12345L).contains("12345"));
    }

    @Test
    void microsoftAccountKeepsRotatedRefreshToken() {
        Account account = Account.microsoft("Steve", "069a79f444e94726a5befca90e38aaf5",
                "mc-token-1", "msa-refresh-1", "https://textures/x.png", "slim",
                System.currentTimeMillis() + 60_000);
        assertEquals("msa:069a79f4-44e9-4726-a5be-fca90e38aaf5", account.id());
        assertTrue(account.isMicrosoft());
        assertTrue(account.tokenValid());
        assertEquals("https://textures/x.png", account.skinUrl());

        // 续期：refresh token 必须被替换（微软每次都会换新），皮肤与模型也要带上
        Account refreshed = account.withMicrosoftTokens("mc-token-2", "msa-refresh-2",
                "https://textures/new.png", "slim", System.currentTimeMillis() + 120_000);
        assertEquals("mc-token-2", refreshed.accessToken());
        assertEquals("msa-refresh-2", refreshed.refreshToken());
        assertNotEquals(account.refreshToken(), refreshed.refreshToken());
        assertEquals("https://textures/new.png", refreshed.skinUrl());

        // 没有新 refresh token 时不能把旧的抹掉
        Account withoutNew = account.withMicrosoftTokens("mc-token-3", "", "", "", 0);
        assertEquals("msa-refresh-1", withoutNew.refreshToken());
        assertEquals("https://textures/x.png", withoutNew.skinUrl());
    }

    // ------------------------------------------------------------------
    //  4. 真实端点冒烟（DENDRITE_SMOKE=true 才跑；不会完成登录，也不需要账号）
    // ------------------------------------------------------------------

    /**
     * 真实端点：用内置 AppID 申请设备码，必须拿到 device_code / user_code / verification_uri。
     *
     * <p>这条正是"Mojang allow list 已批准"在微软侧的直接证据：未获批/不存在的
     * client id 会回 4xx（invalid_client）。**device_code 是凭据，绝不打印**。
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
    void realDeviceCodeEndpointAcceptsBuiltInAppId() throws Exception {
        String form = "client_id=" + java.net.URLEncoder.encode(
                MicrosoftAuthClient.defaultClientId(), java.nio.charset.StandardCharsets.UTF_8)
                + "&scope=" + java.net.URLEncoder.encode(
                "XboxLive.signin offline_access", java.nio.charset.StandardCharsets.UTF_8);
        var client = org.dendrite.core.download.NetworkPolicy.newClientBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(20))
                .build();
        var request = HttpRequest.newBuilder(URI.create(MicrosoftAuthClient.MODERN_DEVICECODE_URL))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .timeout(java.time.Duration.ofSeconds(40))
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        var response = client.send(request,
                HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(200, response.statusCode(),
                "内置 AppID 应能申请设备码；HTTP " + response.statusCode()
                        + "。若返回 AADSTS70002，说明 Azure 应用注册还没开启「允许公共客户端流」"
                        + "（AppID 已存在，只是公共客户端/设备码能力没配）；"
                        + "若返回 invalid_client/AADSTS700016，说明 AppID 本身不对。");

        com.google.gson.JsonObject json = com.google.gson.JsonParser
                .parseString(response.body()).getAsJsonObject();
        assertFalse(json.get("device_code").getAsString().isBlank(), "缺少 device_code");
        assertFalse(json.get("user_code").getAsString().isBlank(), "缺少 user_code");
        assertFalse(json.get("verification_uri").getAsString().isBlank(), "缺少 verification_uri");
        long expiresIn = json.get("expires_in").getAsLong();
        assertTrue(expiresIn > 0, "缺少有效的 expires_in");
        System.out.println("[联网] 内置 AppID 设备码端点 HTTP 200：verification_uri="
                + json.get("verification_uri").getAsString() + "，expires_in=" + expiresIn + "s"
                + "（device_code 不打印）");
    }

    /** 真实端点：用无效授权码请求，必须得到 invalid_grant 与中文可读提示（不需要账号）。 */
    @Test
    @EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
    void realTokenEndpointRejectsInvalidCodeWithReadableMessage() {
        MicrosoftAuthClient.AuthException failure = assertThrows(
                MicrosoftAuthClient.AuthException.class,
                () -> new MicrosoftAuthClient().loginWithCodeModern(
                        MicrosoftAuthClient.defaultMethod(),
                        MicrosoftAuthClient.DEFAULT_REDIRECT_URI,
                        "M.C_definitely-not-a-valid-code",
                        MicrosoftAuthClient.newCodeVerifier()));
        assertEquals("invalid_grant", failure.code());
        assertTrue(failure.getMessage().contains("重新登录"), failure.getMessage());
        System.out.println("[联网] 无效授权码被正确拒绝：" + failure.getMessage());
    }

    // ------------------------------------------------------------------
    //  mock HTTP
    // ------------------------------------------------------------------

    /** 固定返回一条 JSON 的假响应。 */
    private record FakeResponse(int status, String body) implements HttpResponse<String> {
        @Override
        public int statusCode() {
            return status;
        }

        @Override
        public HttpRequest request() {
            return null;
        }

        @Override
        public Optional<HttpResponse<String>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public HttpHeaders headers() {
            return HttpHeaders.of(Map.of(), (a, b) -> true);
        }

        @Override
        public String body() {
            return body;
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override
        public URI uri() {
            return URI.create(MicrosoftAuthClient.MODERN_DEVICECODE_URL);
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }

    /** 记录收到请求、返回固定响应的 HttpClient（只实现同步 send）。 */
    private static HttpClient stubClient(HttpResponse<String> response,
                                         AtomicReference<HttpRequest> captured) {
        HttpClient delegate = HttpClient.newHttpClient();
        return new HttpClient() {
            @Override
            public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
                captured.set(request);
                @SuppressWarnings("unchecked")
                HttpResponse<T> typed = (HttpResponse<T>) response;
                return typed;
            }

            @Override
            public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                    HttpRequest request, HttpResponse.BodyHandler<T> handler) {
                throw new AssertionError("登录流程只应使用同步 send");
            }

            @Override
            public <T> CompletableFuture<HttpResponse<T>> sendAsync(
                    HttpRequest request, HttpResponse.BodyHandler<T> handler,
                    HttpResponse.PushPromiseHandler<T> pushHandler) {
                throw new AssertionError("登录流程只应使用同步 send");
            }

            @Override public Optional<java.net.CookieHandler> cookieHandler() { return delegate.cookieHandler(); }
            @Override public Optional<Duration> connectTimeout() { return delegate.connectTimeout(); }
            @Override public Redirect followRedirects() { return delegate.followRedirects(); }
            @Override public Optional<java.net.ProxySelector> proxy() { return delegate.proxy(); }
            @Override public javax.net.ssl.SSLContext sslContext() { return delegate.sslContext(); }
            @Override public javax.net.ssl.SSLParameters sslParameters() { return delegate.sslParameters(); }
            @Override public Optional<java.net.Authenticator> authenticator() { return delegate.authenticator(); }
            @Override public Version version() { return delegate.version(); }
            @Override public Optional<java.util.concurrent.Executor> executor() { return delegate.executor(); }
        };
    }
}
