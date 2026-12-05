package org.dendrite.core.auth;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.dendrite.core.launch.LauncherBrand;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import org.dendrite.core.download.NetworkPolicy;

/**
 * authlib-injector 的注入支持。
 *
 * <p>外置认证在**运行期**由 authlib-injector 这个 javaagent 接管：
 * 它把游戏内的 Mojang 认证请求重定向到第三方服务器。所以启动外置账号时
 * 必须带上：
 * <pre>
 * -javaagent:authlib-injector.jar=&lt;apiRoot&gt;
 * -Dauthlibinjector.yggdrasil.prefetched=&lt;meta 的 Base64&gt;
 * </pre>
 * 后者可以省掉游戏启动时的一次网络往返，也能在服务器临时不可达时仍进入游戏。
 */
public final class AuthlibInjector {

    private static final Logger LOG = LoggerFactory.getLogger(AuthlibInjector.class);

    /** 官方分发点（会返回 latest.json）。 */
    private static final String LATEST_URL = "https://authlib-injector.yushi.moe/artifact/latest.json";

    private final Path libsDir;
    private final HttpClient http;

    public AuthlibInjector(Path configDir) {
        this.libsDir = configDir.resolve("libs");
        this.http = NetworkPolicy.newClientBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /** 本地已存在的 authlib-injector jar（找不到返回 null）。 */
    public Path findInstalled() {
        if (!Files.isDirectory(libsDir)) {
            return null;
        }
        try (var stream = Files.list(libsDir)) {
            return stream
                    .filter(path -> {
                        String name = path.getFileName().toString();
                        return name.startsWith("authlib-injector") && name.endsWith(".jar");
                    })
                    .findFirst()
                    .orElse(null);
        } catch (IOException e) {
            LOG.warn("枚举 {} 失败：{}", libsDir, e.toString());
            return null;
        }
    }

    /**
     * 确保本地有 authlib-injector。
     *
     * @return jar 路径
     * @throws IOException 下载失败
     */
    public Path ensureInstalled() throws IOException {
        Path existing = findInstalled();
        if (existing != null) {
            return existing;
        }
        Files.createDirectories(libsDir);

        JsonObject latest = fetchJson(LATEST_URL).getAsJsonObject();
        String version = latest.has("version") ? latest.get("version").getAsString() : "latest";
        String downloadUrl = latest.has("download_url")
                ? latest.get("download_url").getAsString() : null;
        if (downloadUrl == null || downloadUrl.isBlank()) {
            throw new IOException("authlib-injector 分发信息缺少 download_url");
        }

        Path target = libsDir.resolve("authlib-injector-" + version + ".jar");
        Path tmp = libsDir.resolve(target.getFileName() + ".part");
        LOG.info("正在下载 authlib-injector {}：{}", version, downloadUrl);

        HttpRequest request = HttpRequest.newBuilder(URI.create(downloadUrl))
                .header("User-Agent", "DendriteLauncher/" + LauncherBrand.VERSION)
                .timeout(Duration.ofMinutes(3))
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response =
                    http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) {
                throw new IOException("下载 authlib-injector 失败：HTTP " + response.statusCode());
            }
            try (InputStream in = response.body()) {
                Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            LOG.info("authlib-injector 已就绪：{}", target);
            return target;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("下载 authlib-injector 被中断", e);
        }
    }

    private com.google.gson.JsonElement fetchJson(String url) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "DendriteLauncher/" + LauncherBrand.VERSION)
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IOException("获取 " + url + " 失败：HTTP " + response.statusCode());
            }
            return JsonParser.parseString(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("请求被中断", e);
        }
    }

    /**
     * 构造注入参数。
     *
     * @param jarPath    authlib-injector jar
     * @param apiRoot    外置认证服务器 API Root
     * @param prefetchedMeta 服务器 meta 的原始 JSON（可空；为空则只注入 apiRoot）
     */
    public static List<String> jvmArgs(Path jarPath, String apiRoot, String prefetchedMeta) {
        List<String> args = new ArrayList<>(2);
        args.add("-javaagent:" + jarPath.toAbsolutePath() + "="
                + YggdrasilClient.normalizeRoot(apiRoot));
        if (prefetchedMeta != null && !prefetchedMeta.isBlank()) {
            String base64 = Base64.getEncoder().encodeToString(
                    prefetchedMeta.getBytes(StandardCharsets.UTF_8));
            args.add("-Dauthlibinjector.yggdrasil.prefetched=" + base64);
        }
        return List.copyOf(args);
    }

    /**
     * 试图取回服务器 meta 原文，用于 prefetched 参数。
     * 失败时返回 null（不影响启动，只是多一次网络往返）。
     */
    public String tryFetchMetaRaw(String apiRoot) {
        try {
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create(YggdrasilClient.normalizeRoot(apiRoot)))
                    .header("User-Agent", "DendriteLauncher/" + LauncherBrand.VERSION)
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200 && response.body() != null
                    && !response.body().isBlank()) {
                return response.body();
            }
        } catch (IOException e) {
            LOG.debug("预取 Yggdrasil meta 失败（不影响启动）：{}", e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    }
}