package org.dendrite.core.auth;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;

import org.dendrite.core.download.NetworkPolicy;

/**
 * 外置认证（Yggdrasil / authlib-injector 兼容）客户端。
 *
 * <p>支持第三方皮肤站（LittleSkin、Blessing Skin 等）常见的三组接口：
 * <ul>
 *   <li>{@code GET  <apiRoot>} —— 服务器 meta（名称、注册页、实现名）</li>
 *   <li>{@code POST <apiRoot>/authserver/authenticate} —— 用户名密码登录</li>
 *   <li>{@code POST <apiRoot>/authserver/refresh} —— 刷新令牌</li>
 *   <li>{@code POST <apiRoot>/authserver/validate} —— 校验令牌</li>
 * </ul>
 *
 * <p>启动游戏时由 authlib-injector 在 JVM 内接管认证；本类只负责**拿到令牌**。
 */
public final class YggdrasilClient {

    private static final Logger LOG = LoggerFactory.getLogger(YggdrasilClient.class);

    private final HttpClient http;

    public YggdrasilClient() {
        this.http = NetworkPolicy.newClientBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /** 服务器 meta。 */
    public record ServerMeta(String name, String registerUrl, String implementation) {
    }

    /** 一次成功认证的结果。 */
    public record Session(String accessToken, String clientToken, String uuid, String name) {
    }

    /** 认证失败（带中文可读信息）。 */
    public static final class AuthException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String code;

        public AuthException(String code, String message) {
            super(message);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /** 规范化 API Root：去掉尾部斜杠。 */
    public static String normalizeRoot(String apiRoot) {
        if (apiRoot == null || apiRoot.isBlank()) {
            throw new AuthException("invalid_api_root", "认证服务器地址不能为空");
        }
        String root = apiRoot.trim();
        while (root.endsWith("/")) {
            root = root.substring(0, root.length() - 1);
        }
        if (!root.startsWith("http://") && !root.startsWith("https://")) {
            throw new AuthException("invalid_api_root",
                    "认证服务器地址必须以 http:// 或 https:// 开头：" + apiRoot);
        }
        return root;
    }

    /** 服务器 ID：由 API Root 派生，保证同一服务器重复登记不会产生重复条目。 */
    public static String serverId(String apiRoot) {
        String normalized = normalizeRoot(apiRoot).toLowerCase(Locale.ROOT);
        return UUID.nameUUIDFromBytes(normalized.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private static String hostOf(String apiRoot) {
        try {
            String host = URI.create(normalizeRoot(apiRoot)).getHost();
            return host == null || host.isBlank() ? normalizeRoot(apiRoot) : host;
        } catch (RuntimeException e) {
            return normalizeRoot(apiRoot);
        }
    }

    /** 拉取服务器 meta；失败时抛出 {@link AuthException}，由调用方决定是否降级。 */
    public ServerMeta fetchMeta(String apiRoot) {
        JsonObject json = request("GET", normalizeRoot(apiRoot), null, 0);
        String name = json.has("serverName") && !json.get("serverName").isJsonNull()
                ? json.get("serverName").getAsString()
                : hostOf(apiRoot);
        String implementation = json.has("implementationName")
                && !json.get("implementationName").isJsonNull()
                ? json.get("implementationName").getAsString() : "";
        String registerUrl = "";
        if (json.has("links") && json.getAsJsonObject("links").has("register")) {
            JsonElement register = json.getAsJsonObject("links").get("register");
            if (!register.isJsonNull()) {
                registerUrl = register.getAsString();
            }
        }
        return new ServerMeta(name, registerUrl, implementation);
    }

    /**
     * 用户名密码登录。
     *
     * @param clientToken 复用已有 clientToken 可减少重复授权记录；为空时自动生成
     */
    public Session authenticate(String apiRoot, String username, String password, String clientToken) {
        if (username == null || username.isBlank()) {
            throw new AuthException("invalid_credentials", "用户名不能为空");
        }
        if (password == null || password.isEmpty()) {
            throw new AuthException("invalid_credentials", "密码不能为空");
        }
        String token = (clientToken == null || clientToken.isBlank())
                ? UUID.randomUUID().toString() : clientToken;

        JsonObject body = new JsonObject();
        JsonObject agent = new JsonObject();
        agent.addProperty("name", "Minecraft");
        agent.addProperty("version", 1);
        body.add("agent", agent);
        body.addProperty("username", username.trim());
        body.addProperty("password", password);
        body.addProperty("clientToken", token);
        body.addProperty("requestUser", false);

        JsonObject response = request("POST", normalizeRoot(apiRoot) + "/authserver/authenticate",
                body, 200);
        return toSession(response, token, username.trim());
    }

    /** 刷新令牌。 */
    public Session refresh(String apiRoot, String accessToken, String clientToken) {
        JsonObject body = new JsonObject();
        body.addProperty("accessToken", accessToken);
        body.addProperty("clientToken", clientToken);
        body.addProperty("requestUser", false);
        JsonObject response = request("POST", normalizeRoot(apiRoot) + "/authserver/refresh",
                body, 200);
        return toSession(response, clientToken, "");
    }

    /** 校验令牌是否仍然有效。 */
    public boolean validate(String apiRoot, String accessToken, String clientToken) {
        try {
            JsonObject body = new JsonObject();
            body.addProperty("accessToken", accessToken);
            body.addProperty("clientToken", clientToken);
            request("POST", normalizeRoot(apiRoot) + "/authserver/validate", body, 204);
            return true;
        } catch (AuthException e) {
            LOG.debug("令牌校验未通过：{}", e.getMessage());
            return false;
        }
    }

    private Session toSession(JsonObject response, String fallbackClientToken, String fallbackName) {
        String accessToken = optString(response, "accessToken");
        if (accessToken == null || accessToken.isBlank()) {
            throw new AuthException("no_access_token", "认证服务器未返回 accessToken");
        }
        String clientToken = optString(response, "clientToken");
        if (clientToken == null || clientToken.isBlank()) {
            clientToken = fallbackClientToken;
        }

        JsonObject profile = response.has("selectedProfile")
                && response.get("selectedProfile").isJsonObject()
                ? response.getAsJsonObject("selectedProfile") : null;
        if (profile == null && response.has("availableProfiles")
                && response.getAsJsonArray("availableProfiles").size() > 0) {
            JsonElement first = response.getAsJsonArray("availableProfiles").get(0);
            if (first.isJsonObject()) {
                profile = first.getAsJsonObject();
            }
        }
        String uuid = profile == null ? "" : optString(profile, "id");
        String name = profile == null ? fallbackName : optString(profile, "name");
        if (name == null || name.isBlank()) {
            name = fallbackName;
        }

        return new Session(accessToken, clientToken,
                uuid == null || uuid.isBlank() ? Account.offlineUuid(name) : Account.normalizeUuid(uuid),
                name == null ? "" : name);
    }

    private static String optString(JsonObject object, String field) {
        return object.has(field) && !object.get(field).isJsonNull()
                ? object.get(field).getAsString() : null;
    }

    private JsonObject request(String method, String url, JsonObject body, int expectedStatus) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "DendriteLauncher/" + org.dendrite.core.launch.LauncherBrand.VERSION)
                .header("Accept", "application/json")
                .timeout(Duration.ofSeconds(30));

        if ("POST".equals(method)) {
            String payload = body == null ? "{}" : body.toString();
            builder.header("Content-Type", "application/json; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
        } else {
            builder.GET();
        }

        HttpResponse<String> response;
        try {
            response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new AuthException("network_error",
                    "无法连接认证服务器（" + hostOf(url) + "）：" + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AuthException("interrupted", "认证请求被中断");
        }

        int status = response.statusCode();
        if (expectedStatus != 0 && status == expectedStatus) {
            return response.body() == null || response.body().isBlank()
                    ? new JsonObject()
                    : JsonParser.parseString(response.body()).getAsJsonObject();
        }
        if (status >= 200 && status < 300) {
            String text = response.body();
            return text == null || text.isBlank()
                    ? new JsonObject() : JsonParser.parseString(text).getAsJsonObject();
        }
        throw mapError(status, response.body());
    }

    /**
     * 把 Yggdrasil 错误响应翻译成中文。
     *
     * <p>Yggdrasil 的错误码是稳定契约（{@code error} 字段），
     * 但很多第三方站返回的是自己拼的文本，因此这里两者都兼容。
     */
    private AuthException mapError(int status, String body) {
        String code = "";
        String message = "";
        if (body != null && !body.isBlank()) {
            try {
                JsonObject json = JsonParser.parseString(body).getAsJsonObject();
                code = optString(json, "error");
                message = optString(json, "errorMessage");
                if (message == null) {
                    message = optString(json, "message");
                }
            } catch (RuntimeException ignored) {
                // 非 JSON 响应
            }
        }
        code = code == null ? "" : code;
        String friendly = switch (code.toLowerCase(Locale.ROOT)) {
            case "forbiddenoperationexception" -> "用户名或密码错误";
            case "invalidcredentials" -> "用户名或密码错误";
            case "invalidtoken" -> "登录令牌已失效，请重新登录";
            case "tokenexpired" -> "登录令牌已过期，请重新登录";
            case "unsupportedmediatype" -> "认证服务器拒绝了请求格式";
            default -> null;
        };
        if (friendly == null) {
            friendly = (message != null && !message.isBlank())
                    ? message
                    : ("认证失败（HTTP " + status + "）");
        }
        return new AuthException(code.isBlank() ? "http_" + status : code, friendly);
    }
}