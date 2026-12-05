package org.dendrite.core.install;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.dendrite.core.download.NetworkPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从 GitHub Releases 读「新式/社区加载器」的可用版本。
 *
 * <p>适用对象：Forbric、Morrow。它们没有 maven/meta API，只在 GitHub 发版，
 * 所以版本清单只能从 {@code /repos/<owner>/<repo>/releases} 拿。
 *
 * <p><b>只做清单，不做安装</b>：这些发行版是 installer 或 client jar，
 * 安装语义（要不要跑 installer、写什么版本 JSON）需要按各自契约确认过才敢自动化。
 * 先把"有哪些版本、对应哪个 MC、资产叫什么"如实列出来，比假装能一键装更有用。
 */
public final class GitHubReleaseCatalog {

    private static final Logger LOG = LoggerFactory.getLogger(GitHubReleaseCatalog.class);

    /** 支持的加载器 → GitHub 仓库。 */
    public static final String FORBRIC_REPO = "Ray-T-r/Minecraft-Forbric-mod-loader";
    public static final String MORROW_REPO = "MorrowMC/Morrow";

    /** 清单里的一条发行版。 */
    public record Release(
            String loaderId,
            String version,
            String tag,
            boolean prerelease,
            String publishedAt,
            /** 可能为空的 MC 版本：Morrow 的资产名里带（morrow-client-1.20.1-…），Forbric 不带。 */
            String minecraftVersion,
            /** 主资产名（installer / client jar），没有则为空。 */
            String assetName,
            String assetUrl) {
    }

    private final HttpClient client;

    public GitHubReleaseCatalog() {
        this.client = NetworkPolicy.newClientBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** 该加载器是否走 GitHub 清单。 */
    public static boolean handles(String loaderId) {
        return repoOf(loaderId) != null;
    }

    static String repoOf(String loaderId) {
        if (loaderId == null) {
            return null;
        }
        return switch (loaderId.trim().toLowerCase(Locale.ROOT)) {
            case "forbric" -> FORBRIC_REPO;
            case "morrow" -> MORROW_REPO;
            default -> null;
        };
    }

    /** 拉取某个加载器的发行版清单（按发布时间倒序，最多 30 条）。 */
    public List<Release> list(String loaderId, String minecraftVersion) {
        String repo = repoOf(loaderId);
        if (repo == null) {
            return List.of();
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(
                            URI.create("https://api.github.com/repos/" + repo + "/releases?per_page=30"))
                    .timeout(Duration.ofSeconds(30))
                    .header("User-Agent", "DendriteLauncher")
                    .header("Accept", "application/vnd.github+json")
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                LOG.warn("{} 的 GitHub 发行版列表返回 HTTP {}", repo, response.statusCode());
                return List.of();
            }
            return parse(loaderId.trim().toLowerCase(Locale.ROOT), response.body(), minecraftVersion);
        } catch (IOException | InterruptedException | RuntimeException e) {
            LOG.warn("读取 {} 的 GitHub 发行版失败：{}", repo, e.toString());
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return List.of();
        }
    }

    /** 纯解析（离线可测）。 */
    static List<Release> parse(String loaderId, String json, String minecraftVersion) {
        List<Release> releases = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return releases;
        }
        JsonArray array;
        try {
            array = JsonParser.parseString(json).getAsJsonArray();
        } catch (RuntimeException e) {
            return releases;
        }
        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject release = element.getAsJsonObject();
            String tag = release.has("tag_name") ? release.get("tag_name").getAsString() : "";
            String name = release.has("name") && !release.get("name").isJsonNull()
                    ? release.get("name").getAsString() : "";
            boolean prerelease = release.has("prerelease") && release.get("prerelease").getAsBoolean();
            String published = release.has("published_at") && !release.get("published_at").isJsonNull()
                    ? release.get("published_at").getAsString() : "";

            String assetName = "";
            String assetUrl = "";
            String assetMc = "";
            if (release.has("assets") && release.get("assets").isJsonArray()) {
                for (JsonElement assetElement : release.getAsJsonArray("assets")) {
                    if (!assetElement.isJsonObject()) {
                        continue;
                    }
                    JsonObject asset = assetElement.getAsJsonObject();
                    String fileName = asset.has("name") ? asset.get("name").getAsString() : "";
                    String url = asset.has("browser_download_url")
                            ? asset.get("browser_download_url").getAsString() : "";
                    if (!isPrimaryAsset(fileName)) {
                        continue;
                    }
                    assetName = fileName;
                    assetUrl = url;
                    assetMc = minecraftVersionOf(loaderId, fileName);
                    break;
                }
            }
            String mc = assetMc.isEmpty() ? "" : assetMc;
            // 目标 MC 版本过滤：Forbric 的资产名不带 MC 版本，无法按版本过滤 → 一律列出并标注"未知"
            if (minecraftVersion != null && !minecraftVersion.isBlank()
                    && !mc.isEmpty() && !mc.equals(minecraftVersion)) {
                continue;
            }
            String version = !tag.isEmpty() ? tag.replaceFirst("^[vV]", "") : name;
            releases.add(new Release(loaderId, version, tag, prerelease, published, mc,
                    assetName, assetUrl));
        }
        return releases;
    }

    /** 主资产：Forbric 是 kernel-installer，Morrow 是 client jar。 */
    static boolean isPrimaryAsset(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        return lower.endsWith(".jar")
                && (lower.contains("installer") || lower.contains("morrow-client"));
    }

    /**
     * 从资产名里抠 MC 版本——**只对命名规则确定的加载器做**。
     *
     * <p>Morrow 的资产名是 {@code morrow-client-<MC>-<loaderVer>.jar}，能可靠取到 MC 版本；
     * Forbric 的 {@code forbric-kernel-installer-0.3.1-beta2.jar} 里只有加载器自己的版本号，
     * 硬用"第一个数字"去当 MC 版本会得到 0.3.1 —— 所以返回空串表示"未知"。
     */
    static String minecraftVersionOf(String loaderId, String fileName) {
        if (!"morrow".equals(loaderId)) {
            return "";
        }
        Matcher matcher = Pattern.compile("morrow-client-(\\d+\\.\\d+(?:\\.\\d+)?)-").matcher(fileName);
        return matcher.find() ? matcher.group(1) : "";
    }
}
