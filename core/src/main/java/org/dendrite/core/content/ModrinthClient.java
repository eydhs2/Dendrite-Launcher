package org.dendrite.core.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.NetworkPolicy;
import org.dendrite.core.launch.LauncherBrand;
import org.dendrite.proto.v1.LoaderKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Modrinth REST API 客户端。
 *
 * <p>走 {@link MirrorRules} 的候选链路：默认官方优先，国内镜像 {@code mod.mcimirror.top}
 * 作为备选（该镜像被标记为 {@code fallbackOnly}，因为内容可能滞后于官方）。
 *
 * <p>只实现本项目需要的最小集合：搜索、版本列表、项目详情。
 * CurseForge 需要 API Key 与 EULA 同意，v1 不内置（见需求文档 F4.3）。
 */
public final class ModrinthClient {

    private static final Logger LOG = LoggerFactory.getLogger(ModrinthClient.class);

    private static final String BASE = "https://api.modrinth.com/v2";

    /** 搜索结果里的一个项目。 */
    public record Project(
            String projectId,
            String slug,
            String title,
            String description,
            String iconUrl,
            long downloads,
            long follows,
            List<String> categories,
            String license,
            String projectType,
            String latestVersionId) {
    }

    /** 搜索页。 */
    public record SearchResult(List<Project> projects, int totalHits, int offset) {
    }

    /** 一个可下载的文件。 */
    public record File(String fileName, String url, long size, String sha1, boolean primary) {
    }

    /** 一条依赖声明。 */
    public record Dependency(String projectId, String versionId, boolean required, String type) {
    }

    /** 某个项目的一个版本。 */
    public record Version(
            String versionId,
            String name,
            String versionNumber,
            List<String> gameVersions,
            List<String> loaders,
            long publishedAtMs,
            long downloads,
            List<File> files,
            List<Dependency> dependencies) {
    }

    private final HttpClient http;
    private final MirrorRules mirrors;
    private final Duration requestTimeout;
    private final String base;

    public ModrinthClient(MirrorRules mirrors) {
        this(mirrors, NetworkPolicy.newClientBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build(), ContentHttp.REQUEST_TIMEOUT, BASE);
    }

    /** 供离线测试注入客户端、请求预算与本地端点，不改变公开 API。 */
    ModrinthClient(MirrorRules mirrors, HttpClient http, Duration requestTimeout, String base) {
        this.mirrors = mirrors;
        this.http = http;
        this.requestTimeout = requestTimeout;
        this.base = base;
    }

    /** 服务可用性探测（UI 可以据此提示"模组搜索不可用"）。 */
    public boolean reachable() {
        try {
            get("/tag/loader");
            return true;
        } catch (RuntimeException e) {
            LOG.warn("Modrinth 不可达：{}", e.getMessage());
            return false;
        }
    }

    /**
     * 搜索项目。
     *
     * @param query        关键词
     * @param gameVersion  MC 版本（空则不限）
     * @param loader       加载器（UNSPECIFIED 则不限）
     * @param projectType  "mod" / "modpack" / "resourcepack" / "shader"
     * @param limit        每页数量
     * @param offset       偏移
     */
    public SearchResult search(String query, String gameVersion, LoaderKind loader,
                               String projectType, int limit, int offset) {
        return search(query, gameVersion, loader, projectType, limit, offset, null);
    }

    /**
     * 同上，并指定排序。
     *
     * @param index Modrinth 的 {@code index} 参数：relevance / downloads / follows /
     *              newest / updated；null 表示默认（relevance）
     */
    public SearchResult search(String query, String gameVersion, LoaderKind loader,
                               String projectType, int limit, int offset, String index) {
        StringBuilder query1 = new StringBuilder();
        query1.append("/search?query=").append(encode(query == null ? "" : query));
        query1.append("&limit=").append(Math.clamp(limit <= 0 ? 20 : limit, 1, 100));
        query1.append("&offset=").append(Math.max(0, offset));
        if (index != null && !index.isBlank()) {
            query1.append("&index=").append(encode(index));
        }

        List<String> facets = new ArrayList<>();
        if (projectType != null && !projectType.isBlank()) {
            facets.add("[\"project_type:" + projectType + "\"]");
        }
        if (gameVersion != null && !gameVersion.isBlank()) {
            facets.add("[\"versions:" + gameVersion + "\"]");
        }
        String loaderName = modrinthLoader(loader);
        if (loaderName != null) {
            facets.add("[\"categories:" + loaderName + "\"]");
        }
        if (!facets.isEmpty()) {
            query1.append("&facets=").append(encode("[" + String.join(",", facets) + "]"));
        }

        JsonObject json = get(query1.toString());
        List<Project> projects = new ArrayList<>();
        if (json.has("hits")) {
            for (JsonElement element : json.getAsJsonArray("hits")) {
                if (element.isJsonObject()) {
                    projects.add(parseProject(element.getAsJsonObject()));
                }
            }
        }
        int total = json.has("total_hits") ? json.get("total_hits").getAsInt() : projects.size();
        int actualOffset = json.has("offset") ? json.get("offset").getAsInt() : offset;
        return new SearchResult(List.copyOf(projects), total, actualOffset);
    }

    /** 列出某项目的版本。 */
    public List<Version> listVersions(String projectId, String gameVersion, LoaderKind loader,
                                      int limit) {
        StringBuilder path = new StringBuilder("/project/")
                .append(encode(projectId)).append("/version");
        List<String> params = new ArrayList<>();
        if (gameVersion != null && !gameVersion.isBlank()) {
            params.add("game_versions=" + encode("[\"" + gameVersion + "\"]"));
        }
        String loaderName = modrinthLoader(loader);
        if (loaderName != null) {
            params.add("loaders=" + encode("[\"" + loaderName + "\"]"));
        }
        if (!params.isEmpty()) {
            path.append('?').append(String.join("&", params));
        }

        JsonElement element = getRaw(path.toString());
        List<Version> versions = new ArrayList<>();
        if (element.isJsonArray()) {
            for (JsonElement item : element.getAsJsonArray()) {
                if (item.isJsonObject()) {
                    versions.add(parseVersion(item.getAsJsonObject()));
                }
            }
        }
        if (limit > 0 && versions.size() > limit) {
            versions = versions.subList(0, limit);
        }
        return List.copyOf(versions);
    }

    /** 项目详情（用于拿标题/图标等）。 */
    public Project project(String projectIdOrSlug) {
        return parseProject(get("/project/" + encode(projectIdOrSlug)));
    }

    // ------------------------------------------------------------------

    /**
     * 把协议枚举映射成 Modrinth 的 loader 名；不限时返回 null。
     *
     * <p>注意 Forbric / Morrow 在 Modrinth 上通常没有对应分类，
     * 这里返回 null 表示"不按加载器过滤"，避免筛选后空结果误导用户。
     */
    public static String modrinthLoader(LoaderKind kind) {
        if (kind == null) {
            return null;
        }
        return switch (kind) {
            case LOADER_KIND_FABRIC -> "fabric";
            case LOADER_KIND_FORGE -> "forge";
            case LOADER_KIND_NEOFORGE -> "neoforge";
            case LOADER_KIND_QUILT -> "quilt";
            case LOADER_KIND_LITELOADER -> "liteloader";
            case LOADER_KIND_LEGACY_FABRIC -> "legacy-fabric";
            default -> null;
        };
    }

    private Project parseProject(JsonObject json) {
        // /search 的命中项有 latest_version，/project/{id} 只有一个 versions 数组（新→旧）
        String latestVersion = str(json, "latest_version", "");
        if (latestVersion.isBlank()) {
            List<String> versions = stringList(json, "versions");
            latestVersion = versions.isEmpty() ? "" : versions.get(0);
        }
        return new Project(
                str(json, "project_id", str(json, "id", "")),
                str(json, "slug", ""),
                str(json, "title", ""),
                str(json, "description", ""),
                str(json, "icon_url", ""),
                num(json, "downloads"),
                num(json, "follows"),
                stringList(json, "categories"),
                // 搜索结果里 license 是字符串，项目详情里是 {id,name,url} 对象
                str(json, "license", ""),
                str(json, "project_type", ""),
                latestVersion);
    }

    private Version parseVersion(JsonObject json) {
        List<File> files = new ArrayList<>();
        if (json.has("files") && json.get("files").isJsonArray()) {
            for (JsonElement element : json.getAsJsonArray("files")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject file = element.getAsJsonObject();
                String sha1 = "";
                if (file.has("hashes") && file.getAsJsonObject("hashes").has("sha1")) {
                    sha1 = str(file.getAsJsonObject("hashes"), "sha1", "");
                }
                files.add(new File(
                        str(file, "filename", ""),
                        str(file, "url", ""),
                        num(file, "size"),
                        sha1,
                        file.has("primary") && file.get("primary").getAsBoolean()));
            }
        }

        List<Dependency> dependencies = new ArrayList<>();
        if (json.has("dependencies") && json.get("dependencies").isJsonArray()) {
            for (JsonElement element : json.getAsJsonArray("dependencies")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject dep = element.getAsJsonObject();
                String type = str(dep, "dependency_type", "optional");
                dependencies.add(new Dependency(
                        str(dep, "project_id", ""),
                        str(dep, "version_id", ""),
                        "required".equals(type),
                        type));
            }
        }

        long publishedMs = 0;
        String published = str(json, "date_published", "");
        if (!published.isBlank()) {
            try {
                publishedMs = java.time.Instant.parse(published).toEpochMilli();
            } catch (RuntimeException e) {
                LOG.debug("无法解析发布时间：{}", published);
            }
        }

        return new Version(
                str(json, "id", ""),
                str(json, "name", ""),
                str(json, "version_number", ""),
                stringList(json, "game_versions"),
                stringList(json, "loaders"),
                publishedMs,
                num(json, "downloads"),
                List.copyOf(files),
                List.copyOf(dependencies));
    }

    // ------------------------------------------------------------------

    private JsonObject get(String path) {
        JsonElement element = getRaw(path);
        if (!element.isJsonObject()) {
            throw new IllegalStateException("Modrinth 返回了非对象响应：" + path);
        }
        return element.getAsJsonObject();
    }

    /** 依次尝试候选源（官方 → 国内镜像）。 */
    private JsonElement getRaw(String path) {
        String official = base + path;
        List<String> candidates = mirrors.resolve(official, MirrorRules.Mode.PREFER_OFFICIAL);
        IOException last = null;
        for (String url : candidates) {
            if (Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("请求被中断");
            }
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                        .header("User-Agent", "DendriteLauncher/" + LauncherBrand.VERSION
                                + " (minecraft launcher)")
                        .header("Accept", "application/json")
                        .timeout(requestTimeout)
                        .GET()
                        .build();
                HttpResponse<String> response =
                        ContentHttp.send(http, request, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200) {
                    return JsonParser.parseString(response.body());
                }
                last = new IOException("HTTP " + response.statusCode() + " @" + url);
            } catch (IOException e) {
                last = e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("请求被中断", e);
            }
        }
        throw new IllegalStateException("无法访问 Modrinth：" + path
                + "（" + (last == null ? "无可用源" : last.getMessage()) + "）", last);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /**
     * 宽容地取一个标量字段。
     *
     * <p>Modrinth 的同一个语义字段在不同端点形状不同（例如 {@code license} 在搜索命中里是
     * 字符串，在项目详情里是 {@code {id,name,url}} 对象）。这里统一兼容：对象取其
     * {@code id}，其次 {@code name}/{@code string}；其它类型回退默认值。
     */
    private static String str(JsonObject json, String field, String fallback) {
        if (!json.has(field)) {
            return fallback;
        }
        JsonElement element = json.get(field);
        if (element == null || element.isJsonNull()) {
            return fallback;
        }
        if (element.isJsonPrimitive()) {
            return element.getAsString();
        }
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            for (String key : List.of("id", "name", "string", "value")) {
                if (object.has(key)) {
                    JsonElement inner = object.get(key);
                    if (inner != null && inner.isJsonPrimitive()) {
                        return inner.getAsString();
                    }
                }
            }
        }
        return fallback;
    }

    private static long num(JsonObject json, String field) {
        try {
            return json.has(field) && !json.get(field).isJsonNull()
                    ? json.get(field).getAsLong() : 0L;
        } catch (RuntimeException e) {
            return 0L;
        }
    }

    private static List<String> stringList(JsonObject json, String field) {
        if (!json.has(field) || !json.get(field).isJsonArray()) {
            return List.of();
        }
        JsonArray array = json.getAsJsonArray(field);
        List<String> values = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            if (element.isJsonPrimitive()) {
                values.add(element.getAsString());
            }
        }
        return List.copyOf(values);
    }

    /** Modrinth 的 loader 名（小写）→ 协议枚举；用于展示时的反查。 */
    public static LoaderKind fromModrinthLoader(String name) {
        if (name == null) {
            return LoaderKind.LOADER_KIND_UNSPECIFIED;
        }
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "fabric" -> LoaderKind.LOADER_KIND_FABRIC;
            case "forge" -> LoaderKind.LOADER_KIND_FORGE;
            case "neoforge" -> LoaderKind.LOADER_KIND_NEOFORGE;
            case "quilt" -> LoaderKind.LOADER_KIND_QUILT;
            case "liteloader" -> LoaderKind.LOADER_KIND_LITELOADER;
            case "legacy-fabric" -> LoaderKind.LOADER_KIND_LEGACY_FABRIC;
            default -> LoaderKind.LOADER_KIND_UNSPECIFIED;
        };
    }
}