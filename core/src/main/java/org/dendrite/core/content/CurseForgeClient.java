package org.dendrite.core.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
 * CurseForge 官方 API（v1）客户端。
 *
 * <p><b>为什么能不开箱即用</b>：官方 {@code api.curseforge.com} 强制要求 API Key
 * （无 Key 直接 403）。本项目因此采用「双后端」：
 * <ol>
 *   <li><b>官方源</b> —— 配置了 Key 才启用（{@code LauncherConfig#effectiveCurseforgeApiKey}）；</li>
 *   <li><b>镜像源</b> —— {@code mod.mcimirror.top/curseforge}，**无需 Key**，
 *       协议与响应结构同官方 v1，可以直接搜、列文件、下载。</li>
 * </ol>
 * 候选顺序随 Key 有无而变：有 Key 时官方优先（内容最新），无 Key 时只有镜像可用。
 * 任何一端失败都会自动换下一个，并把真正用上的源记进日志。
 *
 * <p><b>下载地址</b>：CurseForge 的文件 CDN（{@code edge.forgecdn.net}）是公开的、无需鉴权。
 * 少数作者设置了 {@code allowModDistribution=false}（禁止第三方分发），这类文件官方接口
 * 也不会给 {@code downloadUrl}；这里如实报告而不是拼一个必然 404 的地址。
 */
public final class CurseForgeClient {

    private static final Logger LOG = LoggerFactory.getLogger(CurseForgeClient.class);

    /** 官方端点。 */
    private static final String OFFICIAL_BASE = "https://api.curseforge.com/v1";
    /** 免 Key 镜像端点（响应结构与官方 v1 一致）。 */
    private static final String MIRROR_BASE = "https://mod.mcimirror.top/curseforge/v1";
    /** 文件 CDN 前缀（用于 downloadUrl 缺失时按 fileId 规则重建）。 */
    private static final String CDN_BASE = "https://edge.forgecdn.net/files";
    /** Minecraft 的 gameId（CurseForge 全站唯一，写死即可）。 */
    private static final int GAME_ID_MINECRAFT = 432;

    /** classId：CurseForge 的项目分类编号。 */
    private static final int CLASS_MOD = 6;
    private static final int CLASS_RESOURCEPACK = 12;
    private static final int CLASS_WORLD = 17;
    private static final int CLASS_MODPACK = 4471;
    private static final int CLASS_SHADER = 6552;

    /** 依赖关系类型：3 = required（必需）。 */
    private static final int RELATION_REQUIRED = 3;

    /** 一个搜索命中 / 项目详情。 */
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
            String projectUrl,
            String latestVersionId) {
    }

    /** 搜索页。 */
    public record SearchResult(List<Project> projects, int totalHits, int offset) {
    }

    /** 一个依赖声明（CurseForge 只给 modId + relationType）。 */
    public record Dependency(String projectId, boolean required) {
    }

    /** 一个可下载文件。 */
    public record File(
            String fileId,
            String fileName,
            String url,
            long size,
            String sha1,
            String displayName,
            List<String> gameVersions,
            List<Dependency> dependencies) {
    }

    private final HttpClient http;
    private final List<Endpoint> endpoints;
    private final Duration requestTimeout;

    /**
     * @param apiKey 官方 API Key；空串表示只用镜像
     */
    public CurseForgeClient(String apiKey) {
        this(apiKey, NetworkPolicy.newClientBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(10))
                .build(), ContentHttp.REQUEST_TIMEOUT, OFFICIAL_BASE, MIRROR_BASE);
    }

    /** 供离线测试注入客户端、请求预算与本地端点，不改变公开 API。 */
    CurseForgeClient(String apiKey, HttpClient http, Duration requestTimeout,
                     String officialBase, String mirrorBase) {
        this.http = http;
        this.requestTimeout = requestTimeout;
        String key = apiKey == null ? "" : apiKey.trim();
        List<Endpoint> list = new ArrayList<>(2);
        if (!key.isEmpty()) {
            // 有 Key：官方优先，镜像兜底
            list.add(new Endpoint(officialBase, key));
            list.add(new Endpoint(mirrorBase, ""));
        } else {
            // 无 Key：官方必然 403，不去浪费一次往返
            list.add(new Endpoint(mirrorBase, ""));
        }
        this.endpoints = List.copyOf(list);
    }

    /** 当前实际可用的后端描述，供日志与 UI 提示。 */
    public String backendDescription() {
        boolean hasKey = endpoints.stream().anyMatch(e -> !e.apiKey().isEmpty());
        return hasKey ? "官方 API（已配置 Key）+ 镜像兜底" : "免 Key 镜像";
    }

    /** 探测是否至少有一个后端可用。 */
    public boolean reachable() {
        try {
            search("sodium", "", LoaderKind.LOADER_KIND_UNSPECIFIED, "mod", 1, 0, Sort.POPULARITY);
            return true;
        } catch (RuntimeException e) {
            LOG.warn("CurseForge 不可达：{}", e.getMessage());
            return false;
        }
    }

    // ------------------------------------------------------------------
    //  搜索
    // ------------------------------------------------------------------

    /** 排序策略，映射到 CurseForge 的 sortField。 */
    public enum Sort {
        /** 相关度：CurseForge 没有真正的 relevance，用热度近似。 */
        RELEVANCE(2),
        POPULARITY(2),
        DOWNLOADS(6),
        UPDATED(3),
        NEWEST(3);

        private final int sortField;

        Sort(int sortField) {
            this.sortField = sortField;
        }

        int sortField() {
            return sortField;
        }
    }

    public SearchResult search(String query, String gameVersion, LoaderKind loader,
                               String projectType, int limit, int offset, Sort sort) {
        StringBuilder path = new StringBuilder("/mods/search?gameId=").append(GAME_ID_MINECRAFT);
        path.append("&classId=").append(classIdOf(projectType));
        path.append("&searchFilter=").append(encode(query == null ? "" : query));
        path.append("&pageSize=").append(Math.clamp(limit <= 0 ? 20 : limit, 1, 50));
        path.append("&index=").append(Math.max(0, offset));
        Sort effective = sort == null ? Sort.POPULARITY : sort;
        path.append("&sortField=").append(effective.sortField());
        path.append("&sortOrder=desc");
        if (gameVersion != null && !gameVersion.isBlank()) {
            path.append("&gameVersion=").append(encode(gameVersion));
        }
        int loaderType = modLoaderType(loader);
        if (loaderType > 0) {
            path.append("&modLoaderType=").append(loaderType);
        }

        JsonObject json = get(path.toString());
        List<Project> projects = new ArrayList<>();
        for (JsonObject item : array(json, "data")) {
            projects.add(parseProject(item));
        }

        JsonObject pagination = json.has("pagination") && json.get("pagination").isJsonObject()
                ? json.getAsJsonObject("pagination") : null;
        int total = pagination != null ? num(pagination, "totalCount") : projects.size();
        int actualOffset = pagination != null ? num(pagination, "index") : offset;
        return new SearchResult(List.copyOf(projects), total, actualOffset);
    }

    // ------------------------------------------------------------------
    //  文件列表
    // ------------------------------------------------------------------

    /**
     * 列出某项目匹配当前版本/加载器的文件（新→旧）。
     *
     * <p>注意：搜索结果的 {@code latestFiles} 是"该项目最新的文件"，**不按筛选条件过滤**，
     * 直接拿来装会装错版本。所以安装前必须走这个接口重新取。
     */
    public List<File> listFiles(String modId, String gameVersion, LoaderKind loader, int limit) {
        StringBuilder path = new StringBuilder("/mods/")
                .append(encode(modId)).append("/files?pageSize=")
                .append(Math.clamp(limit <= 0 ? 50 : limit, 1, 50));
        if (gameVersion != null && !gameVersion.isBlank()) {
            path.append("&gameVersion=").append(encode(gameVersion));
        }
        int loaderType = modLoaderType(loader);
        if (loaderType > 0) {
            path.append("&modLoaderType=").append(loaderType);
        }

        JsonObject json = get(path.toString());
        List<File> files = new ArrayList<>();
        for (JsonObject item : array(json, "data")) {
            files.add(parseFile(item));
        }
        if (limit > 0 && files.size() > limit) {
            files = files.subList(0, limit);
        }
        return List.copyOf(files);
    }

    /**
     * 按 projectID + fileID 取单个文件。
     *
     * <p>CurseForge 整合包的 {@code manifest.json} 只给这两个数字 ID，不给下载地址，
     * 所以这是导入流程里第一个网络请求。返回的 {@link File} 里 {@code url} 已处理过
     * "downloadUrl 为空但有数字 id"的情况（按官方 CDN 规则重建）；两条路都拿不到时
     * 返回空串，由调用方记 warning，而不是给一个必然 404 的地址。
     */
    public File file(String modId, String fileId) {
        JsonObject json = get("/mods/" + encode(modId) + "/files/" + encode(fileId));
        JsonObject data = json.has("data") && json.get("data").isJsonObject()
                ? json.getAsJsonObject("data") : json;
        return parseFile(data);
    }

    /** 项目详情（拿标题/图标/禁止分发标志等）。 */
    public Project project(String modId) {
        JsonObject json = get("/mods/" + encode(modId));
        JsonObject data = json.has("data") && json.get("data").isJsonObject()
                ? json.getAsJsonObject("data") : json;
        return parseProject(data);
    }

    /**
     * 该文件是否允许第三方下载。
     *
     * <p>CurseForge 允许作者关闭 {@code allowModDistribution}。这类文件必须引导用户
     * 去官网手动下载，而不是给一个 404 链接。
     */
    public boolean distributionAllowed(String modId) {
        JsonObject json = get("/mods/" + encode(modId));
        JsonObject data = json.has("data") && json.get("data").isJsonObject()
                ? json.getAsJsonObject("data") : json;
        return !data.has("allowModDistribution")
                || data.get("allowModDistribution").isJsonNull()
                || data.get("allowModDistribution").getAsBoolean();
    }

    // ------------------------------------------------------------------
    //  映射
    // ------------------------------------------------------------------

    /** 协议枚举 → CurseForge modLoaderType；0 表示不加加载器筛选。 */
    public static int modLoaderType(LoaderKind kind) {
        if (kind == null) {
            return 0;
        }
        return switch (kind) {
            case LOADER_KIND_FORGE -> 1;
            case LOADER_KIND_LITELOADER -> 3;
            case LOADER_KIND_FABRIC -> 4;
            case LOADER_KIND_QUILT -> 5;
            case LOADER_KIND_NEOFORGE -> 6;
            // 跨加载器（Forbric / Morrow）与原版在 CurseForge 上没有对应编号：
            // 不加筛选，否则会被筛成空结果。
            default -> 0;
        };
    }

    /** 项目类型 → classId。 */
    public static int classIdOf(String projectType) {
        if (projectType == null || projectType.isBlank()) {
            return CLASS_MOD;
        }
        return switch (projectType.trim().toLowerCase(Locale.ROOT)) {
            case "modpack" -> CLASS_MODPACK;
            case "resourcepack", "resource-pack" -> CLASS_RESOURCEPACK;
            case "world" -> CLASS_WORLD;
            case "shader", "shaders" -> CLASS_SHADER;
            default -> CLASS_MOD;
        };
    }

    /** CurseForge 的加载器名（用于读文件元数据）→ 协议枚举。 */
    public static LoaderKind fromLoaderName(String name) {
        if (name == null) {
            return LoaderKind.LOADER_KIND_UNSPECIFIED;
        }
        return switch (name.trim().toLowerCase(Locale.ROOT)) {
            case "forge" -> LoaderKind.LOADER_KIND_FORGE;
            case "fabric" -> LoaderKind.LOADER_KIND_FABRIC;
            case "quilt" -> LoaderKind.LOADER_KIND_QUILT;
            case "neoforge" -> LoaderKind.LOADER_KIND_NEOFORGE;
            case "liteloader" -> LoaderKind.LOADER_KIND_LITELOADER;
            default -> LoaderKind.LOADER_KIND_UNSPECIFIED;
        };
    }

    // ------------------------------------------------------------------
    //  解析
    // ------------------------------------------------------------------

    private Project parseProject(JsonObject json) {
        String modId = str(json, "id", "");
        return new Project(
                modId,
                str(json, "slug", ""),
                str(json, "name", ""),
                str(json, "summary", ""),
                nestedStr(json, "logo", "thumbnailUrl"),
                num(json, "downloadCount"),
                Math.max(num(json, "favoriteCount"), num(json, "thumbsUpCount")),
                categorySlugs(json),
                // 搜索/详情接口都不返回 license 标识，留空而不是编造
                "",
                nestedStr(json, "links", "websiteUrl"),
                firstLatestFileId(json));
    }

    private File parseFile(JsonObject json) {
        long fileId = num(json, "id");
        String fileName = str(json, "fileName", "");
        String downloadUrl = str(json, "downloadUrl", "");
        boolean numericId = json.has("id") && json.get("id").isJsonPrimitive()
                && json.get("id").getAsJsonPrimitive().isNumber();
        String effectiveUrl = downloadUrl.isBlank() && numericId
                ? cdnUrl(fileId, fileName)
                : downloadUrl;

        String sha1 = "";
        if (json.has("hashes") && json.get("hashes").isJsonArray()) {
            for (JsonElement element : json.getAsJsonArray("hashes")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject hash = element.getAsJsonObject();
                // algo 1 = SHA1, 2 = MD5
                if (num(hash, "algo") == 1) {
                    sha1 = str(hash, "value", "");
                    break;
                }
            }
        }

        List<Dependency> dependencies = new ArrayList<>();
        if (json.has("dependencies") && json.get("dependencies").isJsonArray()) {
            for (JsonElement element : json.getAsJsonArray("dependencies")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject dep = element.getAsJsonObject();
                if (dep.has("modId") && !dep.get("modId").isJsonNull()) {
                    dependencies.add(new Dependency(
                            Long.toString(num(dep, "modId")),
                            num(dep, "relationType") == RELATION_REQUIRED));
                }
            }
        }

        return new File(
                numericId ? Long.toString(fileId) : str(json, "id", ""),
                fileName,
                effectiveUrl,
                num(json, "fileLength"),
                sha1,
                str(json, "displayName", fileName),
                stringList(json, "gameVersions"),
                List.copyOf(dependencies));
    }

    /**
     * 按 CurseForge CDN 的公开规则重建下载地址：
     * {@code https://edge.forgecdn.net/files/<id/1000>/<id%1000>/<fileName>}。
     */
    static String cdnUrl(long fileId, String fileName) {
        if (fileId <= 0 || fileName == null || fileName.isBlank()) {
            return "";
        }
        return CDN_BASE + "/" + (fileId / 1000) + "/" + (fileId % 1000) + "/"
                + URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String firstLatestFileId(JsonObject json) {
        if (!json.has("latestFiles") || !json.get("latestFiles").isJsonArray()) {
            return "";
        }
        for (JsonElement element : json.getAsJsonArray("latestFiles")) {
            if (element.isJsonObject()) {
                long id = num(element.getAsJsonObject(), "id");
                if (id > 0) {
                    return Long.toString(id);
                }
            }
        }
        return "";
    }

    private static List<String> categorySlugs(JsonObject json) {
        if (!json.has("categories") || !json.get("categories").isJsonArray()) {
            return List.of();
        }
        List<String> slugs = new ArrayList<>();
        for (JsonElement element : json.getAsJsonArray("categories")) {
            if (element.isJsonObject()) {
                String slug = str(element.getAsJsonObject(), "slug", "");
                if (!slug.isBlank()) {
                    slugs.add(slug);
                }
            }
        }
        return List.copyOf(slugs);
    }

    // ------------------------------------------------------------------
    //  HTTP
    // ------------------------------------------------------------------

    private record Endpoint(String base, String apiKey) {
    }

    /** 依次尝试各后端；全部失败才抛异常。 */
    private JsonObject get(String path) {
        RuntimeException last = null;
        for (Endpoint endpoint : endpoints) {
            if (Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("请求被中断");
            }
            try {
                return getFrom(endpoint, path);
            } catch (RuntimeException e) {
                // 中断代表调用方取消，不能再尝试其他后端。
                if (Thread.currentThread().isInterrupted()) {
                    throw e;
                }
                last = e;
                LOG.debug("CurseForge 后端失败（{}）：{}", endpoint.base(), e.toString());
            }
        }
        throw new IllegalStateException("无法访问 CurseForge：" + path
                + "（" + (last == null ? "无可用后端" : last.getMessage()) + "）", last);
    }

    private JsonObject getFrom(Endpoint endpoint, String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(endpoint.base() + path))
                .header("User-Agent", LauncherBrand.NAME + "/" + LauncherBrand.VERSION)
                .header("Accept", "application/json")
                .timeout(requestTimeout)
                .GET();
        if (!endpoint.apiKey().isEmpty()) {
            builder.header("x-api-key", endpoint.apiKey());
        }

        try {
            HttpResponse<String> response = ContentHttp.send(
                    http, builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() / 100 != 2) {
                // 401/403 说明 Key 无效或无 Key：这种情况不该再重试同一个端点
                throw new IllegalStateException(
                        "HTTP " + response.statusCode() + " @" + endpoint.base());
            }
            JsonElement element = JsonParser.parseString(response.body());
            if (!element.isJsonObject()) {
                throw new IllegalStateException("响应不是 JSON 对象：" + endpoint.base());
            }
            return element.getAsJsonObject();
        } catch (IOException e) {
            throw new IllegalStateException("请求失败：" + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("请求被中断", e);
        }
    }

    // ------------------------------------------------------------------
    //  小工具
    // ------------------------------------------------------------------

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static List<JsonObject> array(JsonObject json, String field) {
        if (!json.has(field) || !json.get(field).isJsonArray()) {
            return List.of();
        }
        JsonArray array = json.getAsJsonArray(field);
        List<JsonObject> result = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            if (element.isJsonObject()) {
                result.add(element.getAsJsonObject());
            }
        }
        return result;
    }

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
            for (String key : List.of("id", "name", "string", "value")) {
                if (element.getAsJsonObject().has(key)) {
                    JsonElement inner = element.getAsJsonObject().get(key);
                    if (inner != null && inner.isJsonPrimitive()) {
                        return inner.getAsString();
                    }
                }
            }
        }
        return fallback;
    }

    private static String nestedStr(JsonObject json, String objectField, String innerField) {
        if (!json.has(objectField) || !json.get(objectField).isJsonObject()) {
            return "";
        }
        return str(json.getAsJsonObject(objectField), innerField, "");
    }

    private static int num(JsonObject json, String field) {
        try {
            if (!json.has(field) || json.get(field).isJsonNull()) {
                return 0;
            }
            return json.get(field).getAsInt();
        } catch (RuntimeException e) {
            return 0;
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
}