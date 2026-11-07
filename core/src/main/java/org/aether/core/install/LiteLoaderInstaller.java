package org.aether.core.install;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.aether.core.download.NetworkPolicy;
import org.aether.core.fs.GameDirectory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * LiteLoader 安装器（老式 tweak 类加载器）。
 *
 * <p>它和 Fabric / Quilt 那种"meta API 给完整 profile"的加载器不一样：
 * LiteLoader 官方只发布**一个 jar** + 一段描述（tweakClass 与它依赖的库），
 * 版本 JSON 得我们自己拼。所以这里做三件事：
 * <ol>
 *   <li>读官方 {@code versions.json}（{@code dl.liteloader.com}），按 MC 版本取 artefact；</li>
 *   <li>下载 jar 到标准库路径，并用元数据里的 **md5** 校验（官方只给 md5，我们不自造 sha1）；</li>
 *   <li>写 {@code versions/liteloader-<mc>/liteloader-<mc>.json}：继承原版、
 *       {@code mainClass = launchwrapper.Launch}、{@code --tweakClass <tweakClass>}。</li>
 * </ol>
 *
 * <p>已知边界：LiteLoader 已停更，官方清单只覆盖 1.5.2～1.12.2；1.13+ 没有任何版本，
 * 这里会直接返回空列表而不是硬造一个。
 */
public final class LiteLoaderInstaller {

    private static final Logger LOG = LoggerFactory.getLogger(LiteLoaderInstaller.class);

    /** 官方版本清单（唯一权威来源）。 */
    public static final String META_URL = "https://dl.liteloader.com/versions/versions.json";

    /** 原版 version JSON 不存在时给用户的提示（比抛一个 NoSuchFile 友好）。 */
    static final String NEED_VANILLA = "LiteLoader 依赖原版：请先把 Minecraft %s 装好再装 LiteLoader";

    private static final Gson GSON = new Gson();

    /** 清单里的一条可用版本。 */
    public record Option(
            String mcVersion,
            String version,
            String build,
            String tweakClass,
            List<String> libraries,
            String jarUrl,
            String fileName,
            String md5) {
    }

    private final HttpClient client;
    private final Path gameRoot;

    public LiteLoaderInstaller(GameDirectory game) {
        this(game.root());
    }

    LiteLoaderInstaller(Path gameRoot) {
        this.gameRoot = gameRoot;
        this.client = NetworkPolicy.newClientBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** 该加载器 id 是否归本安装器管。 */
    public static boolean handles(String loaderId) {
        return loaderId != null && "liteloader".equalsIgnoreCase(loaderId.trim());
    }

    // ------------------------------------------------------------------
    //  清单
    // ------------------------------------------------------------------

    /** 列出某个 MC 版本可用的 LiteLoader 版本；没有则返回空列表。 */
    public List<Option> listOptions(String minecraftVersion) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(META_URL))
                .timeout(Duration.ofSeconds(30))
                .header("User-Agent", "AetherLauncher")
                .GET()
                .build();
        HttpResponse<String> response = client.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException("LiteLoader 清单返回 HTTP " + response.statusCode());
        }
        return parseOptions(response.body(), minecraftVersion);
    }

    /** 纯解析（离线可测）：从清单 JSON 里挑出某个 MC 版本的所有可用 artefact。 */
    static List<Option> parseOptions(String json, String minecraftVersion) {
        List<Option> options = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return options;
        }
        JsonObject root;
        try {
            root = JsonParser.parseString(json).getAsJsonObject();
        } catch (RuntimeException e) {
            LOG.warn("LiteLoader 清单不是合法 JSON：{}", e.toString());
            return options;
        }
        if (!root.has("versions") || !root.get("versions").isJsonObject()) {
            return options;
        }
        JsonObject versions = root.getAsJsonObject("versions");
        if (!versions.has(minecraftVersion) || !versions.get(minecraftVersion).isJsonObject()) {
            return options;
        }
        JsonObject entry = versions.getAsJsonObject(minecraftVersion);
        String repoUrl = entry.has("repo") && entry.getAsJsonObject("repo").has("url")
                ? entry.getAsJsonObject("repo").get("url").getAsString() : "http://dl.liteloader.com/repo/";
        // 稳定版在 artefacts，部分老版本只有 snapshots —— 两处都要看
        for (String section : List.of("artefacts", "snapshots")) {
            if (!entry.has(section) || !entry.getAsJsonObject(section).isJsonObject()) {
                continue;
            }
            JsonObject parent = entry.getAsJsonObject(section).getAsJsonObject("com.mumfrey:liteloader");
            if (parent == null) {
                continue;
            }
            // 有两种写法：{ "latest": {...} } 或 { "<md5>": {...}, "latest": {...} }
            if (parent.has("latest") && parent.get("latest").isJsonObject()) {
                Option option = toOption(minecraftVersion, repoUrl, parent.getAsJsonObject("latest"));
                if (option != null) {
                    options.add(option);
                }
                continue;
            }
            for (String key : parent.keySet()) {
                if (!parent.get(key).isJsonObject()) {
                    continue;
                }
                Option option = toOption(minecraftVersion, repoUrl, parent.getAsJsonObject(key));
                if (option != null) {
                    options.add(option);
                }
            }
        }
        // 同一 version 只保留一条，按 build 去重
        List<Option> unique = new ArrayList<>();
        for (Option option : options) {
            boolean seen = unique.stream().anyMatch(existing ->
                    existing.version().equals(option.version())
                            && String.valueOf(existing.build()).equals(String.valueOf(option.build())));
            if (!seen) {
                unique.add(option);
            }
        }
        return unique;
    }

    private static Option toOption(String mcVersion, String repoUrl, JsonObject artefact) {
        String version = artefact.has("version") ? artefact.get("version").getAsString() : "";
        String file = artefact.has("file") ? artefact.get("file").getAsString() : "";
        if (version.isBlank() || file.isBlank()) {
            return null;
        }
        List<String> libraries = new ArrayList<>();
        if (artefact.has("libraries") && artefact.get("libraries").isJsonArray()) {
            for (var item : artefact.getAsJsonArray("libraries")) {
                if (item.isJsonObject() && item.getAsJsonObject().has("name")) {
                    libraries.add(item.getAsJsonObject().get("name").getAsString());
                }
            }
        }
        String tweakClass = artefact.has("tweakClass")
                ? artefact.get("tweakClass").getAsString()
                : "com.mumfrey.liteloader.launch.LiteLoaderTweaker";
        String md5 = artefact.has("md5") ? artefact.get("md5").getAsString() : "";
        String build = artefact.has("build") ? artefact.get("build").getAsString() : "";
        return new Option(mcVersion, version, build, tweakClass, List.copyOf(libraries),
                mavenJarUrl(repoUrl, version, file), file, md5);
    }

    /** 拼 maven 风格 jar 地址：{@code <repo>com/mumfrey/liteloader/<version>/<file>}。 */
    static String mavenJarUrl(String repoUrl, String version, String fileName) {
        String base = repoUrl.endsWith("/") ? repoUrl : repoUrl + "/";
        return base + "com/mumfrey/liteloader/" + version + "/" + fileName;
    }

    /**
     * 同一 artefact 的候选下载地址（按优先级）。
     *
     * <p>为什么要多个：实测 {@code dl.liteloader.com/repo} 上的
     * {@code liteloader-1.10.2.jar} 与官方清单给的 md5 **不一致**（清单 md5
     * {@code 8a7c21f3…}，实下载 {@code d9c3f8d0…}），说明镜像被重建过或清单过期。
     * 这里挨个试，只有 md5 对得上的才被接受——绝不接受"校验对不上但先装上再说"。
     */
    static List<String> candidateUrls(String repoUrl, String version, String fileName) {
        java.util.LinkedHashSet<String> urls = new java.util.LinkedHashSet<>();
        urls.add(mavenJarUrl(repoUrl, version, fileName));
        urls.add(mavenJarUrl("http://dl.liteloader.com/repo/", version, fileName));
        urls.add(mavenJarUrl("https://repo.mumfrey.com/repository/releases/", version, fileName));
        urls.add(mavenJarUrl("http://repo.mumfrey.com/repository/releases/", version, fileName));
        return List.copyOf(urls);
    }

    // ------------------------------------------------------------------
    //  安装
    // ------------------------------------------------------------------

    /** 安装结果：版本 id + 写出的文件 + 警告。 */
    public record Outcome(String versionId, Path versionJson, Path jar, long bytes, List<String> warnings) {
    }

    /**
     * 安装某个 LiteLoader 版本。
     *
     * <p>前置：原版 {@code versions/<mc>/<mc>.json} 必须已存在——LiteLoader 靠继承原版拿 classpath。
     */
    public Outcome install(String mcVersion, Option option, java.util.function.Consumer<String> log)
            throws IOException, InterruptedException {
        Path vanillaJson = gameRoot.resolve("versions").resolve(mcVersion).resolve(mcVersion + ".json");
        if (!Files.isRegularFile(vanillaJson)) {
            throw new IOException(String.format(NEED_VANILLA, mcVersion));
        }

        List<String> warnings = new ArrayList<>();
        Path jarDir = gameRoot.resolve("libraries").resolve("com").resolve("mumfrey")
                .resolve("liteloader").resolve(option.version());
        Files.createDirectories(jarDir);
        Path jar = jarDir.resolve(option.fileName());
        // 逐个候选地址试：只有 md5 对得上的才落盘（官方镜像与清单可能不同步）
        long bytes = 0;
        String acceptedUrl = "";
        List<String> mismatches = new ArrayList<>();
        for (String url : candidateUrls(option.jarUrl().substring(0, option.jarUrl().lastIndexOf('/') + 1),
                option.version(), option.fileName())) {
            log.accept("下载 LiteLoader " + option.version() + "：" + url);
            Path attempt = jar.resolveSibling(option.fileName() + ".part");
            try {
                long downloaded = download(url, attempt);
                if (option.md5().isBlank()) {
                    Files.move(attempt, jar, StandardCopyOption.REPLACE_EXISTING);
                    warnings.add("官方清单没给 md5，这个 jar 没有校验值可对");
                    bytes = downloaded;
                    acceptedUrl = url;
                    break;
                }
                String actual = md5(attempt);
                if (actual.equalsIgnoreCase(option.md5())) {
                    Files.move(attempt, jar, StandardCopyOption.REPLACE_EXISTING);
                    log.accept("md5 校验通过：" + actual);
                    bytes = downloaded;
                    acceptedUrl = url;
                    break;
                }
                mismatches.add(url + " → md5 " + actual);
                Files.deleteIfExists(attempt);
            } catch (IOException e) {
                mismatches.add(url + " → " + e.getMessage());
                Files.deleteIfExists(attempt);
            }
        }
        if (acceptedUrl.isEmpty()) {
            throw new IOException("LiteLoader jar 没有可校验的下载源（期望 md5 " + option.md5()
                    + "）：" + String.join("；", mismatches));
        }
        log.accept("来源：" + acceptedUrl);

        String versionId = "liteloader-" + mcVersion;
        Path versionDir = gameRoot.resolve("versions").resolve(versionId);
        Files.createDirectories(versionDir);
        Path versionJson = versionDir.resolve(versionId + ".json");
        String json = buildVersionJson(mcVersion, versionId, option);
        Files.writeString(versionJson, json, StandardCharsets.UTF_8);
        log.accept("已写出版本 JSON：" + versionJson);
        return new Outcome(versionId, versionJson, jar, bytes, warnings);
    }

    /**
     * 生成版本 JSON（纯函数，离线可测）。
     *
     * <p>结构是 LiteLoader 官方推荐的"继承原版 + launchwrapper + tweakClass"：
     * LiteLoader 是 tweak 类加载器，不是独立主类，靠 {@code --tweakClass} 挂进原版启动链。
     */
    static String buildVersionJson(String mcVersion, String versionId, Option option) {
        JsonObject json = new JsonObject();
        json.addProperty("id", versionId);
        json.addProperty("inheritsFrom", mcVersion);
        json.addProperty("type", "release");
        json.addProperty("mainClass", "net.minecraft.launchwrapper.Launch");
        json.addProperty("minecraftArguments",
                "--username ${auth_player_name} --version ${version_name} "
                        + "--gameDir ${game_directory} --assetsDir ${assets_root} "
                        + "--assetIndex ${assets_index_name} --uuid ${auth_uuid} "
                        + "--accessToken ${auth_access_token} --userType ${user_type} "
                        + "--tweakClass " + option.tweakClass());
        var libraries = new com.google.gson.JsonArray();
        for (String name : option.libraries()) {
            JsonObject library = new JsonObject();
            library.addProperty("name", name);
            libraries.add(library);
        }
        JsonObject self = new JsonObject();
        self.addProperty("name", "com.mumfrey:liteloader:" + option.version());
        libraries.add(self);
        json.add("libraries", libraries);
        return GSON.toJson(json);
    }

    private long download(String url, Path target) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(5))
                .header("User-Agent", "AetherLauncher")
                .GET()
                .build();
        HttpResponse<Path> response = client.send(request,
                HttpResponse.BodyHandlers.ofFile(Files.createTempFile("liteloader-", ".jar")));
        if (response.statusCode() != 200) {
            throw new IOException("下载 LiteLoader 失败：HTTP " + response.statusCode() + " " + url);
        }
        Path downloaded = response.body();
        Files.move(downloaded, target, StandardCopyOption.REPLACE_EXISTING);
        return Files.size(target);
    }

    static String md5(Path file) throws IOException {
        try (var in = Files.newInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) {
                hex.append(String.format(Locale.ROOT, "%02x", b));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException("MD5 不可用", e);
        }
    }
}
