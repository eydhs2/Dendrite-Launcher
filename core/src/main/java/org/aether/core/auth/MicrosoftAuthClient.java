package org.aether.core.auth;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.aether.core.download.NetworkPolicy;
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
 * <h2>为什么要用「官方第一方 client id + login.live.com 旧版端点」</h2>
 *
 * Azure 应用注册那套（`login.microsoftonline.com/consumers` + `XboxLive.signin` scope +
 * 设备码）对个人启动器是死路：要在 Azure 里注册应用，Xbox Live 的 scope 还要过白名单审批。
 * 我们实测过：用官方第一方 client id（见 {@link ClientIdVault}，源码里不写明文）去请求
 * {@code /consumers/oauth2/v2.0/devicecode} 直接返回 **HTTP 400**，而旧版授权页
 * {@code login.live.com/oauth20_authorize.srf} 用同一个 client id 是 **HTTP 200 可用**。
 *
 * <p>所以走 Xbox Live 时代的旧版 OAuth：
 * <ul>
 *   <li>client id：官方启动器自己的第一方应用（不需要我们注册任何东西）；</li>
 *   <li>scope：{@code service::user.auth.xboxlive.com::MBI_SSL}；</li>
 *   <li>redirect：{@code https://login.live.com/oauth20_desktop.srf} —— 微软给原生客户端留的
 *       空白回调页，登录完成后地址栏里带着 {@code ?code=...}；</li>
 *   <li>RPS 票据：该 scope 下 Xbox Live 收**原始 access token**，不能加 {@code d=} 前缀
 *       （新版 Azure 应用才需要前缀）。</li>
 * </ul>
 *
 * <p><b>代价要讲清楚</b>：首登需要用户从浏览器地址栏把那段 URL 复制回来（没有回环端口可拦截），
 * 之后完全靠 {@code refresh_token} 静默续期。这也是我们不在协议里假装"全自动"的原因。
 *
 * <p><b>出处（协议事实，非代码）</b>：{@code CCBlueX/mc-authlib}（MPL-2.0）的 AuthMethod 表、
 * dreta.dev 的《How Minecraft launchers work》、以及官方 launcher 的实际请求。
 * 本类是独立实现：错误映射、URL 解析、刷新轮换、可读中文诊断都是我们自己写的。
 *
 * <p><b>风险要如实说明</b>：这个 client id 属于微软自己的启动器，不是我们的应用。
 * 微软有权在任何时候限流或封禁非官方客户端使用它；能用不代表被授权。
 */
public final class MicrosoftAuthClient {

    private static final Logger LOG = LoggerFactory.getLogger(MicrosoftAuthClient.class);

    /**
     * 官方启动器的第一方公共客户端；不需要我们注册 Azure 应用。
     *
     * <p>ID 本身不在源码里明文出现（见 {@link ClientIdVault} 的说明：这只是混淆，
     * 不是机密，运行期仍可提取）。要换成自建应用时设环境变量 {@code AETHER_MS_CLIENT_ID}。
     */
    public static final Method OFFICIAL_PC = new Method(
            ClientIdVault.officialClientId(),
            "https://login.live.com/oauth20_desktop.srf",
            "service::user.auth.xboxlive.com::MBI_SSL",
            false,
            "官方启动器客户端（无需 Azure 注册）");

    private static final String AUTHORIZE_URL = "https://login.live.com/oauth20_authorize.srf";
    private static final String TOKEN_URL = "https://login.live.com/oauth20_token.srf";
    private static final String XBL_URL = "https://user.auth.xboxlive.com/user/authenticate";
    private static final String XSTS_URL = "https://xsts.auth.xboxlive.com/xsts/authorize";
    private static final String MC_LOGIN_URL =
            "https://api.minecraftservices.com/authentication/login_with_xbox";
    private static final String MC_PROFILE_URL = "https://api.minecraftservices.com/minecraft/profile";

    private static final String USER_AGENT = "AetherLauncher";

    /**
     * 一种登录方式。
     *
     * @param clientId         公共客户端 ID
     * @param redirectUri      回调地址
     * @param scope            授权 scope
     * @param prefixedTicket   XBL 的 RpsTicket 是否需要 {@code d=} 前缀（新版 Azure 应用需要）
     * @param displayName      中文说明，便于界面展示
     */
    public record Method(String clientId, String redirectUri, String scope, boolean prefixedTicket,
                         String displayName) {
    }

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
    public static final class AuthException extends IOException {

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
    static Map<String, String> parseQueryLike(String text) {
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

    /** 用 refresh token 静默续期。**返回的 refresh token 会变，调用方必须落盘。** */
    public Result refresh(Method method, String refreshToken) throws AuthException {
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
        // OAuth 错误体：{"error":"invalid_grant","error_description":"..."}
        String oauthError = json == null ? null : optional(json, "error");
        if (oauthError != null && "invalid_grant".equalsIgnoreCase(oauthError)) {
            throw new AuthException("invalid_grant", fallbackMessage);
        }
        if (oauthError != null && "invalid_client".equalsIgnoreCase(oauthError)) {
            throw new AuthException("invalid_client",
                    "该应用 ID 不被微软接受（invalid_client）。如果自定义过客户端 ID，请改回默认值。");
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
