package org.dendrite.core.auth;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.dendrite.core.download.NetworkPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 微软账号登录的令牌链（自研实现，未复制任何第三方源码）。
 *
 * <h2>默认走「内置 AppID + 微软身份平台 v2.0 标准 OAuth」</h2>
 *
 * Dendrite Launcher 自己的 Azure AD 公共客户端已通过 **Mojang AppID allow list 审核**
 * （见 docs/FEATURES.md §5.0 的获批记录），所以默认登录**不需要用户自建 Azure 应用、
 * 也不需要手动粘贴任何东西**：
 * <ul>
 *   <li>client id：内置的已批准 AppID（GUID，见 {@link ClientIdVault}，源码不写明文）；</li>
 *   <li>端点：{@code login.microsoftonline.com/consumers/oauth2/v2.0} 的
 *       {@code /authorize} · {@code /token} · {@code /devicecode}；</li>
 *   <li>scope：{@code XboxLive.signin offline_access}；</li>
 *   <li>流程：授权码 + PKCE（本机回环回调，默认）或设备码（无浏览器/回调被拦时兜底）。</li>
 * </ul>
 *
 * <p>v2.0 令牌给 Xbox Live 时必须带 {@code d=} 前缀（{@link Method#prefixedTicket()}）。
 * 授权码/refresh token 都绑定 client id：账号里存了 {@code msClientId}，续期时用当初登录的
 * 那个（内置或用户自定义的）。
 *
 * <h2>旧版 Live 流程只保留"形态兼容"，不再作为产品路径</h2>
 *
 * 历史实现曾借官方启动器的第一方 client id 走 {@code login.live.com} 旧版授权页，
 * 让用户把带 code 的回调地址复制回来。微软随后拦停了这条路（授权完成会停在
 * "你绝不要分享此 URL"的警告页），所以：
 * <ul>
 *   <li>{@link Method#legacy(String)} / {@link #authorizeUrl} / {@link #loginWithCode} 仅为
 *       识别 16 位十六进制 client id（{@code DENDRITE_MS_CLIENT_ID} 的老值）与协议回归保留；</li>
 *   <li>{@link #methodFor} 按形态判定：GUID → 现代 v2.0，16 位 hex → legacy。
 *       **GUID 永远不会被送进 legacy Live 流程**；</li>
 *   <li>Core 的登录入口对 legacy 形态直接给出可操作提示（清空覆盖值用内置 AppID）。</li>
 * </ul>
 *
 * <p><b>出处（协议事实，非代码）</b>：Microsoft identity platform v2.0 设备码/授权码文档、
 * {@code CCBlueX/mc-authlib}（MPL-2.0）的 AuthMethod 表、dreta.dev 的
 * 《How Minecraft launchers work》。本类是独立实现：错误映射、URL 解析、刷新轮换、
 * 可读中文诊断都是我们自己写的。
 */
public final class MicrosoftAuthClient {

    private static final Logger LOG = LoggerFactory.getLogger(MicrosoftAuthClient.class);

    /**
     * 内置客户端默认的回调地址（Azure 公共客户端允许 {@code http://localhost} 任意端口）。
     *
     * <p>设备码/续期这类不需要真实回调的场合也用它占位；本机回环授权时会换成
     * {@code http://localhost:<随机端口>/dendrite/callback}。
     */
    public static final String DEFAULT_REDIRECT_URI = "http://localhost";

    /** 旧版 Live 流程的 scope / 回调（仅形态兼容，见类注释）。 */
    private static final String LEGACY_SCOPE = "service::user.auth.xboxlive.com::MBI_SSL";
    private static final String LEGACY_REDIRECT_URI = "https://login.live.com/oauth20_desktop.srf";

    /** 内置（或环境变量覆盖后的）公共客户端 ID。Core 在用户没配自定义 ID 时用它。 */
    public static String defaultClientId() {
        return ClientIdVault.officialClientId();
    }

    /** 默认登录方式（等价于 {@link #methodFor}{@code (defaultClientId(), DEFAULT_REDIRECT_URI)}）。 */
    public static Method defaultMethod() {
        return methodFor(defaultClientId(), DEFAULT_REDIRECT_URI);
    }

    /**
     * 按 client id 形态选登录方式：**GUID 必须走现代 v2.0**，16 位十六进制才落到 legacy。
     *
     * <p>这个判定只做一次、只写在这里，避免调用方各自猜。非法形态按现代处理——
     * 让微软端点回一个可翻译的 {@code invalid_client}，好过在本地抛一个没法解释的错误。
     */
    public static Method methodFor(String clientId, String redirectUri) {
        if (ClientIdVault.looksLikeLiveClientId(clientId)) {
            return Method.legacy(clientId);
        }
        return Method.modern(clientId, redirectUri);
    }

    /** 形态校验：GUID（现代）或 16 位十六进制（旧 Live）都算。 */
    public static boolean looksLikeClientId(String value) {
        return ClientIdVault.looksLikeClientId(value);
    }

    /** 是否是 GUID 形态（→ 必须走现代 v2.0，绝不去 legacy Live 端点）。 */
    public static boolean looksLikeModernClientId(String value) {
        return ClientIdVault.looksLikeGuid(value);
    }

    private static final String AUTHORIZE_URL = "https://login.live.com/oauth20_authorize.srf";
    private static final String TOKEN_URL = "https://login.live.com/oauth20_token.srf";
    private static final String XBL_URL = "https://user.auth.xboxlive.com/user/authenticate";
    private static final String XSTS_URL = "https://xsts.auth.xboxlive.com/xsts/authorize";
    private static final String MC_LOGIN_URL =
            "https://api.minecraftservices.com/authentication/login_with_xbox";
    private static final String MC_PROFILE_URL = "https://api.minecraftservices.com/minecraft/profile";

    private static final String USER_AGENT = "DendriteLauncher";

    /**
     * 一种登录方式。
     *
     * @param clientId         公共客户端 ID
     * @param redirectUri      回调地址
     * @param scope            授权 scope
     * @param prefixedTicket   XBL 的 RpsTicket 是否需要 {@code d=} 前缀
     *                         （v2.0 端点要，旧 login.live.com 端点不要）
     * @param modern           true = 微软身份平台 v2.0（GUID 形态客户端）；
     *                         false = 已停用的 Xbox Live 旧版 Live 流程
     * @param displayName      中文说明，便于界面展示
     */
    public record Method(String clientId, String redirectUri, String scope, boolean prefixedTicket,
                         boolean modern, String displayName) {

        /** v2.0 端点（内置已批准 AppID / 自定义 Azure 公共客户端 + PKCE）。 */
        public static Method modern(String clientId, String redirectUri) {
            return new Method(clientId, redirectUri, MODERN_SCOPE, true,
                    true, "标准 OAuth 2.0（微软身份平台 v2.0）");
        }

        /**
         * 已停用的 Xbox Live 旧版 Live 流程。
         *
         * <p>只为识别 16 位十六进制 client id（老环境变量值）与协议回归保留；
         * Core 登录入口不会真的发起它。
         */
        public static Method legacy(String clientId) {
            return new Method(clientId, LEGACY_REDIRECT_URI, LEGACY_SCOPE, false,
                    false, "Xbox Live 旧版 OAuth（已停用，仅兼容 16 位 ID 形态）");
        }
    }

    /**
     * 标准的微软身份平台 v2.0 端点。
     *
     * <p>内置 AppID 已通过 Mojang allow list 审核，直接打这三个端点即可；
     * 旧的 {@code login.live.com} 流程见类注释（仅形态兼容）。
     */
    public static final String MODERN_AUTHORIZE_URL =
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/authorize";
    public static final String MODERN_TOKEN_URL =
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/token";
    public static final String MODERN_DEVICECODE_URL =
            "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode";

    /** 拉 Minecraft 需要的 scope：XboxLive.signin 拿 Xbox 身份，offline_access 拿 refresh token。 */
    public static final String MODERN_SCOPE = "XboxLive.signin offline_access";

    /**
     * 内置登录方式：AppID 来自 {@link ClientIdVault}，按形态自动选端点。
     *
     * <p>内置值是 Mojang allow list 批准的 GUID，所以正常环境永远是现代 v2.0；
     * 用户设了 {@code DENDRITE_MS_CLIENT_ID} 时这里也会跟着变（自定义/调试），
     * 形态判定规则与 {@link #methodFor} 完全一致。
     */
    public static final Method DEFAULT =
            methodFor(ClientIdVault.officialClientId(), DEFAULT_REDIRECT_URI);

    /**
     * 一次登录/续期的结果。
     *
     * @param username   游戏内名字
     * @param uuid       游戏 UUID（带连字符小写）
     * @param accessToken Minecraft 访问令牌（启动游戏用）
     * @param refreshToken 微软 refresh token（**每次续期都会换新**，必须落盘）
     * @param skinUrl    皮肤 PNG 地址（可能为空）
     * @param skinModel  "default" / "slim"
     * @param expiresAtMs 访问令牌过期时间
     */
    public record Result(String username, String uuid, String accessToken, String refreshToken,
                         String skinUrl, String skinModel, long expiresAtMs) {
    }

    /** 登录/续期过程中的可读失败。 */
    public static class AuthException extends IOException {

        private static final long serialVersionUID = 1L;

        /** 稳定错误码，便于界面区分「要重新登录」与「网络问题」。 */
        private final String code;

        public AuthException(String code, String message) {
            super(message);
            this.code = code;
        }

        public AuthException(String code, String message, Throwable cause) {
            super(message, cause);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    private final HttpClient http;
    private final Duration requestTimeout;

    public MicrosoftAuthClient() {
        this(NetworkPolicy.newClientBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build(), Duration.ofSeconds(30));
    }

    /** 供离线测试注入客户端。 */
    MicrosoftAuthClient(HttpClient http, Duration requestTimeout) {
        this.http = http;
        this.requestTimeout = requestTimeout;
    }

    // ------------------------------------------------------------------
    //  1. 授权页
    // ------------------------------------------------------------------

    /**
     * 构造要在系统浏览器里打开的授权页地址。
     *
     * <p>这是**旧版 Live** 的地址构造，仅用于 16 位十六进制 client id 的形态兼容与
     * 协议回归；产品路径请用 {@link #authorizeUrlModern}（v2.0，GUID）。
     *
     * <p>{@code prompt=select_account} 让用户每次都能选账号（共用电脑时不至于登错人）；
     * {@code display=touch} 是旧版端点在移动/桌面都能正常渲染的取值。
     */
    public String authorizeUrl(Method method, String state) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("client_id", method.clientId());
        query.put("redirect_uri", method.redirectUri());
        query.put("response_type", "code");
        query.put("display", "touch");
        query.put("scope", method.scope());
        query.put("prompt", "select_account");
        if (state != null && !state.isBlank()) {
            query.put("state", state);
        }
        StringBuilder url = new StringBuilder(AUTHORIZE_URL).append('?');
        boolean first = true;
        for (Map.Entry<String, String> entry : query.entrySet()) {
            if (!first) {
                url.append('&');
            }
            first = false;
            url.append(entry.getKey()).append('=').append(encode(entry.getValue()));
        }
        return url.toString();
    }

    /**
     * 从用户粘贴的内容里取出授权码。
     *
     * <p>用户可能粘贴整段地址（{@code ...oauth20_desktop.srf?code=M.C5...&state=...}）、
     * 也可能只粘贴 code 本身。这里都接受；并且**优先识别错误回调**
     * （{@code error=access_denied} 之类），否则会把 `access_denied` 当成 code 去换令牌，
     * 得到一个莫名其妙的 invalid_grant。
     */
    public static String extractCode(String pasted) throws AuthException {
        if (pasted == null || pasted.isBlank()) {
            throw new AuthException("empty_input", "没有收到授权码：请把浏览器地址栏里的完整网址复制回来。");
        }
        String text = pasted.trim();
        Map<String, String> params = parseQueryLike(text);

        String error = params.get("error");
        if (error != null && !error.isBlank()) {
            String description = params.getOrDefault("error_description", "");
            throw new AuthException("oauth_" + error,
                    "微软返回了授权错误：" + error
                            + (description.isBlank() ? "" : "（" + decode(description) + "）")
                            + "。请重新登录并确认已同意授权。");
        }
        String code = params.get("code");
        if (code != null && !code.isBlank()) {
            return code.trim();
        }
        // 没有 query 形态：可能是「code=xxx」以外的东西，或用户直接粘贴了令牌串。
        // 微软的授权码以 M. 或 M.C 开头且不含空格；长成这样才接受，否则给出可操作的提示。
        if (text.matches("[A-Za-z0-9._~+/=-]{20,}") && !text.contains(" ")) {
            return text;
        }
        throw new AuthException("no_code",
                "没能在粘贴的内容里找到 code 参数。登录成功后浏览器地址栏应该是 "
                        + "https://login.live.com/oauth20_desktop.srf?code=M.C5... 这样的一整行。");
    }

    /** 从 `a=1&b=2` 或完整 URL 里解析参数（值做 URL 解码）；解析失败返回空表。 */
    public static Map<String, String> parseQueryLike(String text) {
        Map<String, String> params = new LinkedHashMap<>();
        int question = text.indexOf('?');
        String query = question >= 0 ? text.substring(question + 1) : text;
        int hash = query.indexOf('#');
        if (hash >= 0) {
            query = query.substring(0, hash);
        }
        if (!query.contains("=")) {
            return params;
        }
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            params.put(decode(pair.substring(0, eq).trim()), decode(pair.substring(eq + 1).trim()));
        }
        return params;
    }

    // ------------------------------------------------------------------
    //  2. 令牌链
    // ------------------------------------------------------------------

    /** 用授权码换取账号信息。 */
    public Result loginWithCode(Method method, String code) throws AuthException {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", method.clientId());
        form.put("redirect_uri", method.redirectUri());
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        return exchangeAndResolve(method, form, "授权码已过期或已被使用，请重新登录");
    }

    /**
     * 用 refresh token 静默续期（按 {@link Method#modern()} 自动选端点）。
     *
     * <p>**返回的 refresh token 会变，调用方必须落盘。**
     */
    public Result refresh(Method method, String refreshToken) throws AuthException {
        if (method.modern()) {
            return refreshModern(method, refreshToken);
        }
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new AuthException("no_refresh_token", "该账号没有保存刷新令牌，需要重新登录一次。");
        }
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", method.clientId());
        form.put("redirect_uri", method.redirectUri());
        form.put("scope", method.scope());
        form.put("grant_type", "refresh_token");
        form.put("refresh_token", refreshToken);
        return exchangeAndResolve(method, form, "登录已失效（刷新令牌被撤销或过期），请重新登录");
    }

    /** 续期时是否该走 v2.0 端点（取决于当初登录用的是哪种 client）。 */
    public Result refreshModern(Method method, String refreshToken) throws AuthException {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new AuthException("no_refresh_token", "该账号没有保存刷新令牌，需要重新登录一次。");
        }
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", method.clientId());
        // v2.0 的 refresh_token 授权不要求 redirect_uri，但带上无副作用
        form.put("scope", method.scope());
        form.put("grant_type", "refresh_token");
        form.put("refresh_token", refreshToken);
        JsonObject token = postForm(MODERN_TOKEN_URL, form, "登录已失效（刷新令牌被撤销或过期），请重新登录");
        return resolveFromTokenResponse(method, token);
    }

    // ------------------------------------------------------------------
    //  2.1 标准 OAuth 2.0：授权码 + PKCE（本机回环回调）
    // ------------------------------------------------------------------

    /**
     * 构造 v2.0 授权页地址（授权码 + PKCE）。
     *
     * @param state         防 CSRF 的随机串，回调时要原样比对
     * @param codeChallenge {@code BASE64URL(SHA256(verifier))}
     */
    public String authorizeUrlModern(Method method, String redirectUri, String state, String codeChallenge) {
        Map<String, String> query = new LinkedHashMap<>();
        query.put("client_id", method.clientId());
        query.put("response_type", "code");
        query.put("redirect_uri", redirectUri);
        query.put("response_mode", "query");
        query.put("scope", method.scope());
        query.put("code_challenge", codeChallenge);
        query.put("code_challenge_method", "S256");
        // 每次都让用户选账号：共用电脑时不至于稀里糊涂登进别人的号
        query.put("prompt", "select_account");
        if (state != null && !state.isBlank()) {
            query.put("state", state);
        }
        return buildUrl(MODERN_AUTHORIZE_URL, query);
    }

    /** 生成一个 PKCE code_verifier（43 字符 base64url，符合 RFC 7636 的长度要求）。 */
    public static String newCodeVerifier() {
        byte[] bytes = new byte[32];
        new java.security.SecureRandom().nextBytes(bytes);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** 由 verifier 算出 code_challenge：BASE64URL(SHA256(verifier))，去掉填充。 */
    public static String codeChallengeOf(String verifier) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支持 SHA-256", e);
        }
    }

    /** 用授权码 + PKCE 换令牌，然后走 XBL/XSTS/Minecraft 链路。 */
    public Result loginWithCodeModern(Method method, String redirectUri, String code, String codeVerifier)
            throws AuthException {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", method.clientId());
        form.put("grant_type", "authorization_code");
        form.put("code", code);
        form.put("redirect_uri", redirectUri);
        form.put("code_verifier", codeVerifier);
        form.put("scope", method.scope());
        JsonObject token = postForm(MODERN_TOKEN_URL, form, "授权码已过期或已被使用，请重新登录");
        return resolveFromTokenResponse(method, token);
    }

    // ------------------------------------------------------------------
    //  2.2 标准 OAuth 2.0：设备码
    // ------------------------------------------------------------------

    /** 设备码提示（给用户看的那一段）。 */
    public record DeviceCode(String deviceCode, String userCode, String verificationUri,
                             String message, long expiresIn, long intervalSeconds) {
    }

    /** 申请设备码。 */
    public DeviceCode requestDeviceCode(Method method) throws AuthException {
        if (!method.modern()) {
            // 旧版 Live 流程没有设备码端点，也不该拿 16 位 hex 去打 v2.0
            throw new AuthException("legacy_client_id",
                    "这个客户端 ID 是 16 位十六进制的旧式 Live 形态，微软已停用对应流程。"
                            + "请清空自定义客户端 ID（或环境变量 DENDRITE_MS_CLIENT_ID），"
                            + "改用内置的官方 AppID。");
        }
        Map<String, String> form = deviceCodeForm(method);
        JsonObject json = postForm(MODERN_DEVICECODE_URL, form, "无法获取设备码，请稍后重试");
        String deviceCode = required(json, "device_code", "设备码");
        String userCode = required(json, "user_code", "用户码");
        String uri = optional(json, "verification_uri");
        if (uri == null || uri.isBlank()) {
            uri = "https://microsoft.com/link";
        }
        long expiresIn = json.has("expires_in") && !json.get("expires_in").isJsonNull()
                ? json.get("expires_in").getAsLong() : 900L;
        long interval = json.has("interval") && !json.get("interval").isJsonNull()
                ? json.get("interval").getAsLong() : 5L;
        return new DeviceCode(deviceCode, userCode, uri,
                optional(json, "message") == null ? "" : optional(json, "message"),
                expiresIn, Math.max(1, interval));
    }

    /**
     * 设备码请求的 form 参数（独立出来是为了能离线断言"URL 与参数"而不必读 HTTP body）。
     *
     * <p>设备码端点只认 {@code client_id + scope}；不需要 redirect_uri / code_challenge。
     */
    static Map<String, String> deviceCodeForm(Method method) {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", method.clientId());
        form.put("scope", method.scope());
        return form;
    }

    /** 设备码轮询的中间态（还没完成），不是错误。 */
    public static final class PendingException extends AuthException {
        private static final long serialVersionUID = 1L;

        public PendingException(String message) {
            super("authorization_pending", message);
        }
    }

    /**
     * 轮询一次设备码令牌端点。
     *
     * @throws PendingException 用户还没完成授权（调用方应继续等）
     * @throws AuthException    用户拒绝、超时、或其它硬错误
     */
    public Result pollDeviceCodeOnce(Method method, String deviceCode) throws AuthException {
        if (!method.modern()) {
            throw new AuthException("legacy_client_id", "旧式客户端 ID 不支持设备码登录，请改用内置官方 AppID。");
        }
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", method.clientId());
        form.put("grant_type", "urn:ietf:params:oauth:grant-type:device_code");
        form.put("device_code", deviceCode);
        HttpResponse<String> response = sendFormRaw(MODERN_TOKEN_URL, form);
        JsonObject json = parseOrEmpty(response.body());
        if (response.statusCode() / 100 == 2 && json != null) {
            return resolveFromTokenResponse(method, json);
        }
        String error = json == null ? null : optional(json, "error");
        if ("authorization_pending".equalsIgnoreCase(error)) {
            throw new PendingException("等待你在浏览器中完成授权…");
        }
        if ("slow_down".equalsIgnoreCase(error)) {
            throw new PendingException("微软要求降低轮询频率，继续等待…");
        }
        if ("authorization_declined".equalsIgnoreCase(error)) {
            throw new AuthException("declined", "你在授权页面拒绝了本次登录。");
        }
        if ("expired_token".equalsIgnoreCase(error) || "code_expired".equalsIgnoreCase(error)) {
            throw new AuthException("expired", "设备码已过期，请重新获取。");
        }
        throw translateOauthError(json, "设备码登录失败", response.statusCode());
    }

    /** 从一次性响应的 token 字段里取出结果，并走 Xbox 链路。 */
    private Result resolveFromTokenResponse(Method method, JsonObject token) throws AuthException {
        String msAccessToken = required(token, "access_token", "微软访问令牌");
        String refreshToken = optional(token, "refresh_token");
        if (refreshToken == null || refreshToken.isBlank()) {
            // offline_access 没生效时通常会这样；不拦死，但要说清后果
            LOG.warn("微软没有返回 refresh_token：本次可用，但下次启动需要重新登录");
        }
        long expiresIn = token.has("expires_in") && !token.get("expires_in").isJsonNull()
                ? token.get("expires_in").getAsLong() : 3600L;
        MinecraftProfile profile = resolveMinecraftAccount(method, msAccessToken);
        LOG.info("微软登录成功：{}（{}），令牌 {} 秒后过期", profile.name(), profile.uuid(), expiresIn);
        return new Result(profile.name(), profile.uuid(), profile.accessToken(), refreshToken,
                profile.skinUrl(), profile.skinModel(), System.currentTimeMillis() + expiresIn * 1000L);
    }

    private HttpResponse<String> sendFormRaw(String url, Map<String, String> form) throws AuthException {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> entry : form.entrySet()) {
            if (body.length() > 0) {
                body.append('&');
            }
            body.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", USER_AGENT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .timeout(requestTimeout)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AuthException("network", "连接 " + hostOf(url) + " 失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AuthException("interrupted", "登录被中断", e);
        }
    }

    /**
     * 把 v2.0 的 OAuth 错误体翻成中文。
     *
     * <p>这一步是"能自助排障"的关键：{@code AADSTS700016} 这类码直接告诉用户
     * 「应用 ID 不对或没建在个人账号下」，比丢一个 HTTP 400 有用得多。
     * 默认走内置已批准 AppID，正常情况下不会出现这些；出现时通常意味着用户填了自定义 ID。
     */
    private AuthException translateOauthError(JsonObject json, String fallback, int status) {
        String error = json == null ? null : optional(json, "error");
        String description = json == null ? null : optional(json, "error_description");
        String code = "";
        if (description != null) {
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("(AADSTS\\d+)").matcher(description);
            if (matcher.find()) {
                code = matcher.group(1);
            }
        }
        String hint = switch (code) {
            case "AADSTS70002" -> "微软拒绝了该应用的公共客户端 / 设备码流程（AADSTS70002）。"
                    + "这是 Azure 应用注册侧的配置问题：到 portal.azure.com 打开该应用"
                    + "「身份验证 → 高级设置」勾选「允许公共客户端流」，"
                    + "或在应用清单里把 allowPublicClient / isFallbackPublicClient 设为 true。"
                    + "这一步只能由应用所有者完成，不是网络或账号问题。";
            case "AADSTS700016" -> "该应用 ID 在「个人 Microsoft 账户」目录下不存在。"
                    + "默认应在使用内置官方 AppID；如果你填了自定义客户端 ID，请检查它是否正确、"
                    + "以及「支持的账户类型」是否选了「仅个人 Microsoft 账户」。";
            case "AADSTS7000218" -> "这个应用没有启用公共客户端流。默认应在使用内置官方 AppID；"
                    + "如果填了自定义客户端 ID，请在应用身份验证页勾选「允许公共客户端流」。";
            case "AADSTS65001" -> "用户尚未同意该应用需要的权限，请重新登录并在授权页点同意。";
            case "AADSTS900971" -> "微软要求再确认一次账号（no reply address 或需要重新登录）。";
            case "AADSTS50020" -> "这个账号不被该应用接受（应用类型配错了），"
                    + "或是工作/学校账号而应用只支持个人账号。";
            case "AADSTS50059" -> "租户信息缺失：应用类型必须允许个人 Microsoft 账户。";
            case "AADSTS70000" -> "授权码或刷新令牌无效，请重新登录。";
            default -> "";
        };
        if (!hint.isEmpty()) {
            return new AuthException(code, hint + (code.isEmpty() ? "" : "（" + code + "）"));
        }
        if ("invalid_client".equalsIgnoreCase(error)) {
            return new AuthException("invalid_client",
                    "client id 不被微软接受（invalid_client）。默认应使用内置官方 AppID；"
                            + "如果你填了自定义客户端 ID，请确认它是 Azure AD 的公共客户端 GUID。");
        }
        if ("unauthorized_client".equalsIgnoreCase(error)) {
            return new AuthException("unauthorized_client",
                    "该客户端没有这个授权能力（unauthorized_client）。默认应使用内置官方 AppID；"
                            + "如果填了自定义客户端 ID，常见原因是应用没允许公共客户端流，"
                            + "或 scope 没有包含 XboxLive.signin。");
        }
        if ("invalid_grant".equalsIgnoreCase(error) || "AADSTS70000".equals(code)) {
            return new AuthException("invalid_grant", "授权已失效，请重新登录。");
        }
        String suffix = description == null || description.isBlank() ? "" : "：" + decode(description);
        return new AuthException("oauth_" + (error == null ? status : error), fallback + suffix);
    }

    private static String buildUrl(String base, Map<String, String> query) {
        StringBuilder url = new StringBuilder(base).append('?');
        boolean first = true;
        for (Map.Entry<String, String> entry : query.entrySet()) {
            if (!first) {
                url.append('&');
            }
            first = false;
            url.append(entry.getKey()).append('=').append(encode(entry.getValue()));
        }
        return url.toString();
    }

    private Result exchangeAndResolve(Method method, Map<String, String> form, String invalidGrantMessage)
            throws AuthException {
        JsonObject token = postForm(TOKEN_URL, form, invalidGrantMessage);
        String msAccessToken = required(token, "access_token", "微软访问令牌");
        // refresh_token 每次都会刷新；拿不到就沿用不了静默续期，属于硬错误。
        String refreshToken = optional(token, "refresh_token");
        long expiresIn = token.has("expires_in") && !token.get("expires_in").isJsonNull()
                ? token.get("expires_in").getAsLong() : 3600L;

        MinecraftProfile profile = resolveMinecraftAccount(method, msAccessToken);
        LOG.info("微软登录成功：{}（{}），令牌 {} 秒后过期", profile.name(), profile.uuid(), expiresIn);
        return new Result(profile.name(), profile.uuid(), profile.accessToken(), refreshToken,
                profile.skinUrl(), profile.skinModel(), System.currentTimeMillis() + expiresIn * 1000L);
    }

    /** XBL → XSTS → login_with_xbox → profile。 */
    private MinecraftProfile resolveMinecraftAccount(Method method, String msAccessToken)
            throws AuthException {

        // ---- Xbox Live 用户认证 ----
        String rpsTicket = method.prefixedTicket() ? "d=" + msAccessToken : msAccessToken;
        JsonObject xblBody = new JsonObject();
        JsonObject xblProps = new JsonObject();
        xblProps.addProperty("AuthMethod", "RPS");
        xblProps.addProperty("SiteName", "user.auth.xboxlive.com");
        xblProps.addProperty("RpsTicket", rpsTicket);
        xblBody.add("Properties", xblProps);
        xblBody.addProperty("RelyingParty", "http://auth.xboxlive.com");
        xblBody.addProperty("TokenType", "JWT");

        JsonObject xbl = postJson(XBL_URL, xblBody, "Xbox Live 认证失败");
        String xblToken = required(xbl, "Token", "Xbox Live 令牌");
        String userHash = userHashOf(xbl)
                .orElseThrow(() -> new AuthException("xbl_no_uhs",
                        "Xbox Live 没有返回用户哈希（uhs），无法继续登录。"));

        // ---- XSTS 授权 ----
        JsonObject xstsBody = new JsonObject();
        JsonObject xstsProps = new JsonObject();
        xstsProps.addProperty("SandboxId", "RETAIL");
        JsonArray tokens = new JsonArray();
        tokens.add(xblToken);
        xstsProps.add("UserTokens", tokens);
        xstsBody.add("Properties", xstsProps);
        xstsBody.addProperty("RelyingParty", "rp://api.minecraftservices.com/");
        xstsBody.addProperty("TokenType", "JWT");

        JsonObject xsts = postJsonAllowXstsError(XSTS_URL, xstsBody);
        String xstsToken = required(xsts, "Token", "XSTS 令牌");
        String xstsHash = userHashOf(xsts).orElse(userHash);

        // ---- Minecraft 服务登录 ----
        JsonObject loginBody = new JsonObject();
        loginBody.addProperty("identityToken", "XBL3.0 x=" + xstsHash + ";" + xstsToken);
        JsonObject login = postJson(MC_LOGIN_URL, loginBody,
                "Minecraft 服务登录失败（该微软账号可能没有 Minecraft: Java 版）");
        String mcAccessToken = required(login, "access_token", "Minecraft 访问令牌");

        // ---- 档案（名字 / UUID / 皮肤）----
        JsonObject profile = getJson(MC_PROFILE_URL, mcAccessToken);
        String name = optional(profile, "name");
        String id = optional(profile, "id");
        if (name == null || name.isBlank() || id == null || id.isBlank()) {
            throw new AuthException("no_profile",
                    "该微软账号没有可用的 Minecraft 档案（未购买 Java 版，或档案未初始化）。");
        }
        String uuid = normalizeUuid(id);
        String skinUrl = "";
        String skinModel = "default";
        if (profile.has("skins") && profile.get("skins").isJsonArray()) {
            for (JsonElement element : profile.getAsJsonArray("skins")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject skin = element.getAsJsonObject();
                // 只取当前生效（state=ACTIVE）的皮肤；没有 state 字段时按第一个处理
                String state = optional(skin, "state");
                if (state != null && !"ACTIVE".equalsIgnoreCase(state)) {
                    continue;
                }
                String url = optional(skin, "url");
                if (url != null && !url.isBlank()) {
                    skinUrl = url;
                    String variant = optional(skin, "variant");
                    skinModel = variant == null || variant.isBlank()
                            ? "default" : variant.toLowerCase(Locale.ROOT);
                    break;
                }
            }
        }
        return new MinecraftProfile(name, uuid, mcAccessToken, skinUrl, skinModel);
    }

    private record MinecraftProfile(String name, String uuid, String accessToken,
                                    String skinUrl, String skinModel) {
    }

    // ------------------------------------------------------------------
    //  HTTP
    // ------------------------------------------------------------------

    private JsonObject postForm(String url, Map<String, String> form, String invalidGrantMessage)
            throws AuthException {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> entry : form.entrySet()) {
            if (body.length() > 0) {
                body.append('&');
            }
            body.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", USER_AGENT)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .timeout(requestTimeout)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        return send(request, url, invalidGrantMessage);
    }

    private JsonObject postJson(String url, JsonObject body, String fallbackMessage)
            throws AuthException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", USER_AGENT)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .timeout(requestTimeout)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        return send(request, url, fallbackMessage);
    }

    /**
     * XSTS 的失败响应带 {@code XErr} 数字，必须单独翻译，否则用户只会看到「401」。
     */
    private JsonObject postJsonAllowXstsError(String url, JsonObject body) throws AuthException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", USER_AGENT)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .timeout(requestTimeout)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AuthException("network", "连接 Xbox Live 授权服务失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AuthException("interrupted", "登录被中断", e);
        }
        JsonObject json = parseOrEmpty(response.body());
        if (response.statusCode() / 100 == 2 && json != null) {
            return json;
        }
        if (json != null && json.has("XErr")) {
            throw new AuthException("xsts_" + json.get("XErr").getAsLong(),
                    describeXstsError(json.get("XErr").getAsLong()));
        }
        throw new AuthException("xsts_http_" + response.statusCode(),
                "Xbox Live 授权失败（HTTP " + response.statusCode() + "）。");
    }

    private JsonObject getJson(String url, String bearer) throws AuthException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + bearer)
                .timeout(requestTimeout)
                .GET()
                .build();
        return send(request, url, "读取 Minecraft 档案失败");
    }

    private JsonObject send(HttpRequest request, String url, String fallbackMessage)
            throws AuthException {
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AuthException("network", "连接 " + hostOf(url) + " 失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AuthException("interrupted", "登录被中断", e);
        }
        JsonObject json = parseOrEmpty(response.body());
        if (response.statusCode() / 100 == 2) {
            if (json == null) {
                throw new AuthException("bad_response",
                        hostOf(url) + " 返回了无法解析的响应。");
            }
            return json;
        }
        // Minecraft 服务对「未被 allow list 批准的应用」直接回 403 + 一段纯文本，
        // 既不是 JSON 也没有 OAuth error 字段。内置 AppID 已获批准，正常不会走到这里；
        // 走到这里通常意味着用户填了自定义 Azure 应用——缺的是 Mojang 对
        // `XboxLive.signin` 的 allow list 授权，必须单独翻译成可操作提示。
        if (looksLikeUnapprovedApp(response.statusCode(), response.body())) {
            throw new AuthException("app_registration_denied",
                    "微软拒绝了这个应用 ID：Minecraft 服务不承认它（403 Invalid app registration）。"
                            + "内置官方 AppID 已获 Mojang 批准；如果你填了自定义客户端 ID，"
                            + "它还需要单独通过 Mojang 的 AppID allow list 审核（aka.ms/MCAppID），"
                            + "审核通过后 XboxLive.signin 才会生效。清空自定义值即可回到内置 AppID。");
        }
        // OAuth 错误体：{"error":"invalid_grant","error_description":"..."}
        String oauthError = json == null ? null : optional(json, "error");
        if (oauthError != null && "invalid_grant".equalsIgnoreCase(oauthError)) {
            throw new AuthException("invalid_grant", fallbackMessage);
        }
        if (oauthError != null && "invalid_client".equalsIgnoreCase(oauthError)) {
            throw new AuthException("invalid_client",
                    "该应用 ID 不被微软接受（invalid_client）。清空自定义客户端 ID 即可回到内置官方 AppID。");
        }
        if (oauthError != null && "unauthorized_client".equalsIgnoreCase(oauthError)) {
            throw new AuthException("unauthorized_client",
                    "该应用 ID 没有这里用到的授权能力（unauthorized_client）。");
        }
        String description = json == null ? "" : optional(json, "error_description");
        throw new AuthException("http_" + response.statusCode(),
                fallbackMessage + "（HTTP " + response.statusCode()
                        + (description == null || description.isBlank() ? "" : "，" + decode(description)) + "）");
    }

    /**
     * 响应是不是「应用未被批准访问 Minecraft 服务」。
     *
     * <p>识别两类证据：HTTP 403，或响应体里出现 Minecraft 服务那把钥匙
     * （{@code Invalid app registration} / {@code aka.ms/AppRegInfo}）。
     * 只有前者没有后者时不敢一律当"未批准"——403 也可能是令牌过期。
     */
    static boolean looksLikeUnapprovedApp(int status, String body) {
        if (body == null) {
            return false;
        }
        String lower = body.toLowerCase(java.util.Locale.ROOT);
        boolean marker = lower.contains("invalid app registration")
                || lower.contains("appreginfo")
                || lower.contains("app registration");
        return marker && (status == 403 || status == 401);
    }

    /** XSTS 常见错误码的中文解释。 */
    static String describeXstsError(long xerr) {
        if (xerr == 2148916233L) {
            return "该微软账号没有 Xbox 档案。请先在 xbox.com 创建免费 Xbox 档案后再登录。";
        }
        if (xerr == 2148916235L) {
            return "该账号所在地区/国家不支持 Xbox Live，无法登录。";
        }
        if (xerr == 2148916236L || xerr == 2148916237L) {
            return "需要先在 xbox.com 完成一次 Xbox 档案验证，再回来登录。";
        }
        if (xerr == 2148916238L) {
            return "这是未成年人账号（未满 18 岁），必须由家长加入 Microsoft Family 后才能登录。";
        }
        return "Xbox Live 授权失败（XErr " + xerr + "）。该账号可能没有 Xbox 档案或地区受限。";
    }

    private static Optional<String> userHashOf(JsonObject json) {
        if (json == null || !json.has("DisplayClaims") || !json.get("DisplayClaims").isJsonObject()) {
            return Optional.empty();
        }
        JsonObject claims = json.getAsJsonObject("DisplayClaims");
        if (!claims.has("xui") || !claims.get("xui").isJsonArray()) {
            return Optional.empty();
        }
        JsonArray xui = claims.getAsJsonArray("xui");
        if (xui.isEmpty() || !xui.get(0).isJsonObject()) {
            return Optional.empty();
        }
        String uhs = optional(xui.get(0).getAsJsonObject(), "uhs");
        return uhs == null || uhs.isBlank() ? Optional.empty() : Optional.of(uhs);
    }

    private static JsonObject parseOrEmpty(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            JsonElement parsed = JsonParser.parseString(text);
            return parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
        } catch (JsonParseException e) {
            return null;
        }
    }

    private static String required(JsonObject json, String key, String label) throws AuthException {
        String value = optional(json, key);
        if (value == null || value.isBlank()) {
            throw new AuthException("missing_" + key, label + "缺失，登录未能完成。");
        }
        return value;
    }

    private static String optional(JsonObject json, String key) {
        if (json == null || !json.has(key) || json.get(key).isJsonNull()) {
            return null;
        }
        JsonElement element = json.get(key);
        return element.isJsonPrimitive() ? element.getAsString() : element.toString();
    }

    /** 微软的 UUID 是不带连字符的小写 32 位十六进制。 */
    static String normalizeUuid(String raw) {
        String hex = raw.replace("-", "").trim().toLowerCase(Locale.ROOT);
        if (hex.length() != 32) {
            return raw.trim().toLowerCase(Locale.ROOT);
        }
        return hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16)
                + "-" + hex.substring(16, 20) + "-" + hex.substring(20);
    }

    private static String hostOf(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? url : host;
        } catch (RuntimeException e) {
            return url;
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (RuntimeException e) {
            return value;
        }
    }
}
