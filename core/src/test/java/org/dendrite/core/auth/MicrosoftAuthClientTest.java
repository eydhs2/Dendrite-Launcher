package org.dendrite.core.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 微软登录的离线回归。
 *
 * <p>守四件与网络无关但最容易错的事：
 * <ol>
 *   <li>授权页地址必须带齐参数（client_id / redirect_uri / response_type / scope）；</li>
 *   <li>用户粘回来的可能是整段地址、也可能只是 code，甚至可能是「取消授权」的回调——
 *       最后这种必须单独识别，否则会拿 <code>access_denied</code> 去换令牌换出一个莫名其妙的 invalid_grant；</li>
 *   <li>XSTS 的错误码要翻译成人话（没 Xbox 档案 / 地区受限 / 未成年账号）；</li>
 *   <li>refresh token 会轮换，账号状态更新时不能把它丢掉。</li>
 * </ol>
 */
class MicrosoftAuthClientTest {

    @Test
    void authorizeUrlCarriesRequiredParameters() {
        String url = new MicrosoftAuthClient().authorizeUrl(MicrosoftAuthClient.OFFICIAL_PC, "state-123");
        assertTrue(url.startsWith("https://login.live.com/oauth20_authorize.srf?"), url);
        Map<String, String> params = MicrosoftAuthClient.parseQueryLike(url);
        // 不把 ID 明文写进测试：只校验形态与「URL 里的值与方法里的一致」
        assertEquals(MicrosoftAuthClient.OFFICIAL_PC.clientId(), params.get("client_id"));
        assertEquals("https://login.live.com/oauth20_desktop.srf", params.get("redirect_uri"));
        assertEquals("code", params.get("response_type"));
        assertEquals("service::user.auth.xboxlive.com::MBI_SSL", params.get("scope"));
        assertEquals("select_account", params.get("prompt"));
        assertEquals("state-123", params.get("state"));
    }

    @Test
    void officialMethodDoesNotPrefixTheRpsTicket() {
        // MBI_SSL 这个老 scope 下 Xbox Live 收原始地址；加 d= 前缀是新版 Azure 应用才需要的
        assertFalse(MicrosoftAuthClient.OFFICIAL_PC.prefixedTicket());
        // 内置 ID 不落明文：校验形态即可（谁都能在运行时读到，所以这里不做"保密"断言）
        assertTrue(MicrosoftAuthClient.OFFICIAL_PC.clientId().matches("[0-9A-Fa-f]{16}"),
                MicrosoftAuthClient.OFFICIAL_PC.clientId());
    }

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
        // Minecraft 服务对未获批应用的真实响应（纯文本，不是 JSON）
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
        // 自建应用的标准 OAuth：v2.0 端点 + S256 challenge + XboxLive.signin scope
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

    /**
     * 真实端点：旧版授权页接受官方第一方 client id（HTTP 200）。
     *
     * <p>这条与下面那条一起构成"为什么不用设备码"的证据链。
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
    void realAuthorizePageAcceptsOfficialClientId() throws Exception {
        String url = new MicrosoftAuthClient().authorizeUrl(MicrosoftAuthClient.OFFICIAL_PC, "smoke");
        var client = org.dendrite.core.download.NetworkPolicy.newClientBuilder()
                .followRedirects(java.net.http.HttpClient.Redirect.NORMAL)
                .connectTimeout(java.time.Duration.ofSeconds(20))
                .build();
        var request = java.net.http.HttpRequest.newBuilder(java.net.URI.create(url))
                .timeout(java.time.Duration.ofSeconds(40))
                .GET().build();
        var response = client.send(request,
                java.net.http.HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(200, response.statusCode(), "官方授权页应可打开");
        assertTrue(response.body().toLowerCase().contains("microsoft")
                        || response.body().toLowerCase().contains("login"),
                "返回内容不像微软登录页");
        System.out.println("[联网] 旧版授权页 HTTP 200，长度 " + response.body().length() + " 字符");
    }

    /**
     * 真实端点：同一个 client id 走 Azure v2 设备码会被拒（HTTP 400）。
     *
     * <p>这正是我们不用"设备码 + 自建 Azure 应用"那条路的原因：官方第一方 client id
     * 不是 Azure AD 应用；自建应用则要注册 + Xbox 白名单审批。这条断言把这个事实钉住，
     * 免得以后又有人以为"换个端点就能免注册"。
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
    void realDeviceCodeEndpointRejectsOfficialClientId() throws Exception {
        var client = org.dendrite.core.download.NetworkPolicy.newClientBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(20))
                .build();
        var request = java.net.http.HttpRequest
                .newBuilder(java.net.URI.create(
                        "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .timeout(java.time.Duration.ofSeconds(40))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(
                        "client_id=" + MicrosoftAuthClient.OFFICIAL_PC.clientId()
                                + "&scope=XboxLive.signin%20offline_access"))
                .build();
        var response = client.send(request,
                java.net.http.HttpResponse.BodyHandlers.ofString(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(400, response.statusCode(),
                "官方 client id 不应能在 Azure v2 设备码端点上工作");
        System.out.println("[联网] Azure v2 设备码拒绝了官方 client id（400），"
                + "确认必须走 login.live.com 旧版端点");
    }

    /** 真实端点：用无效授权码请求，必须得到 invalid_grant 与中文可读提示（不需要账号）。 */
    @Test
    @EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
    void realTokenEndpointRejectsInvalidCodeWithReadableMessage() {
        MicrosoftAuthClient.AuthException failure = assertThrows(
                MicrosoftAuthClient.AuthException.class,
                () -> new MicrosoftAuthClient().loginWithCode(
                        MicrosoftAuthClient.OFFICIAL_PC, "M.C_definitely-not-a-valid-code"));
        assertEquals("invalid_grant", failure.code());
        assertTrue(failure.getMessage().contains("重新登录"), failure.getMessage());
        System.out.println("[联网] 无效授权码被正确拒绝：" + failure.getMessage());
    }
}
