package org.dendrite.core.instance;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 版本清单（{@code versions/<id>/<id>.json}）的定位与解析规则。
 *
 * <p>规则对齐 HMCL 的 {@code DefaultGameRepository.loadInstanceDirectory}（只参考行为，实现自研）：
 * <ol>
 *   <li>优先约定名 {@code <id>.json}；</li>
 *   <li>缺失时：目录里唯一的 json 直接用它；</li>
 *   <li>多个 json：按**文件名顺序**取第一个「可解析 + (mainClass 非空 / inheritsFrom 非空 / patches 非空)」的；</li>
 *   <li>识别全程**只读**：绝不重命名/移动磁盘文件，实际使用的清单路径如实返回。</li>
 * </ol>
 *
 * <p>为什么把规则收敛到这里：扫描器、实例详情（{@link InstanceDetails}）、启动命令构建
 * （{@code LaunchCommandBuilder}）都必须用同一套回退规则，否则会出现
 * 「列表里能看到、点启动说找不到版本配置」这种自相矛盾的体验。
 *
 * <p>性能注意：{@link #find} 只做文件系统探测（不解析 JSON），供扫描器的增量缓存先算签名；
 * 需要内容时才调用 {@link #read}。
 */
public final class VersionManifestLocator {

    private static final Logger LOG = LoggerFactory.getLogger(VersionManifestLocator.class);

    /** {@code inheritsFrom} 链最大深度：正常加载器版本最多 2～3 层，超过即视为损坏。 */
    static final int MAX_CHAIN_DEPTH = 16;

    private VersionManifestLocator() {
    }

    // ------------------------------------------------------------------
    //  ID 校验（对齐 HMCL GameInstanceID：一个安全的路径片段）
    // ------------------------------------------------------------------

    /** 目录名/版本 ID 是否可以作为 {@code versions/} 下的一个安全路径片段。 */
    public static boolean isValidId(String id) {
        if (id == null || id.isBlank() || id.equals(".") || id.equals("..")) {
            return false;
        }
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            // 分隔符与 NUL 会造成目录穿越；其余控制字符在很多文件系统上不可见、难排查。
            if (c == '/' || c == '\\' || c == '\0' || Character.isISOControl(c)) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    //  定位（文件系统，不解析内容）
    // ------------------------------------------------------------------

    /** 清单定位失败的原因；由上层映射成用户可读的「识别问题」。 */
    public enum LocateProblem {
        INVALID_ID,
        EMPTY_DIRECTORY,
        NO_MANIFEST,
        MALFORMED_MANIFEST,
        IO_ERROR
    }

    /** 定位失败：{@link #kind} 决定 UI 上的问题分类，{@link #message} 是中文说明。 */
    public static final class LocateException extends Exception {
        private final LocateProblem kind;
        private final String message;
        private final String detail;

        LocateException(LocateProblem kind, String message) {
            this(kind, message, "");
        }

        LocateException(LocateProblem kind, String message, String detail) {
            super(message);
            this.kind = kind;
            this.message = message;
            this.detail = detail == null ? "" : detail;
        }

        public LocateProblem kind() {
            return kind;
        }

        public String message() {
            return message;
        }

        public String detail() {
            return detail;
        }
    }

    /** 定位到的一个清单文件。 */
    public record Found(Path manifestPath, boolean conventional, Path directory) {
    }

    /**
     * 定位版本目录里的清单文件（不解析 JSON 内容）。
     *
     * @param versionsDir 游戏目录下的 {@code versions/}
     * @param dirId       版本目录名（= 版本 ID）
     * @throws LocateException 目录不存在 / 没有可用清单；消息已是中文
     */
    public static Found find(Path versionsDir, String dirId) throws LocateException {
        if (!isValidId(dirId)) {
            throw new LocateException(LocateProblem.INVALID_ID,
                    "版本目录名不是合法 ID：" + dirId);
        }
        Path dir = versionsDir.resolve(dirId);
        if (!Files.isDirectory(dir)) {
            throw new LocateException(LocateProblem.NO_MANIFEST,
                    "版本目录不存在：" + dir);
        }

        Path conventional = dir.resolve(dirId + ".json");
        if (Files.isRegularFile(conventional)) {
            return new Found(conventional, true, dir);
        }

        List<Path> jsons;
        List<Path> entries;
        try (Stream<Path> stream = Files.list(dir)) {
            entries = stream.toList();
        } catch (IOException e) {
            throw new LocateException(LocateProblem.IO_ERROR,
                    "无法读取版本目录：" + dir, e.toString());
        }
        jsons = entries.stream()
                .filter(Files::isRegularFile)
                .filter(VersionManifestLocator::hasJsonExtension)
                .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                .toList();

        if (jsons.isEmpty()) {
            boolean empty = entries.stream().noneMatch(Files::isRegularFile)
                    && entries.stream().noneMatch(Files::isDirectory);
            throw empty
                    ? new LocateException(LocateProblem.EMPTY_DIRECTORY, "空版本目录：" + dir)
                    : new LocateException(LocateProblem.NO_MANIFEST,
                            "目录里没有版本清单（缺少 " + dirId + ".json）：" + dir);
        }
        if (jsons.size() == 1) {
            return new Found(jsons.get(0), false, dir);
        }
        for (Path candidate : jsons) {
            if (looksLikeManifest(candidate)) {
                return new Found(candidate, false, dir);
            }
        }
        throw new LocateException(LocateProblem.NO_MANIFEST,
                "目录里有 " + jsons.size() + " 个 json，但没有一个像版本清单：" + dir);
    }

    private static boolean hasJsonExtension(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".json");
    }

    /**
     * 「是否像版本清单」：可解析且顶层是对象，并且 mainClass 非空 / inheritsFrom 非空 /
     * patches 非空，三者满足其一（与 HMCL 多 json 回退规则一致）。
     */
    static boolean looksLikeManifest(Path candidate) {
        try {
            JsonObject json = read(candidate);
            String mainClass = optString(json, "mainClass");
            String inheritsFrom = optString(json, "inheritsFrom");
            boolean patches = json.has("patches") && json.get("patches").isJsonArray()
                    && !json.getAsJsonArray("patches").isEmpty();
            return !mainClass.isBlank() || !inheritsFrom.isBlank() || patches;
        } catch (Exception ignored) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    //  解析
    // ------------------------------------------------------------------

    /** 清单解析失败：{@link #message} 已含路径，可直接进问题列表。 */
    public static final class ManifestException extends Exception {
        private final String detail;

        ManifestException(String message, String detail) {
            super(message);
            this.detail = detail == null ? "" : detail;
        }

        public String detail() {
            return detail;
        }
    }

    /** 读取并解析清单 JSON；顶层必须是对象。 */
    public static JsonObject read(Path manifestPath) throws ManifestException {
        String text;
        try {
            text = Files.readString(manifestPath, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ManifestException("读取版本清单失败：" + manifestPath, e.toString());
        }
        // 别的启动器/编辑器可能写入 UTF-8 BOM；Gson 不认 BOM，先剥掉再解析。
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        if (text.isBlank()) {
            throw new ManifestException("版本清单是空文件：" + manifestPath, "");
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(text);
        } catch (RuntimeException e) {
            throw new ManifestException("版本清单 JSON 无法解析：" + manifestPath, e.toString());
        }
        if (parsed == null || !parsed.isJsonObject()) {
            throw new ManifestException("版本清单顶层不是 JSON 对象：" + manifestPath, "");
        }
        return parsed.getAsJsonObject();
    }

    /**
     * 清单的**精简摘要**：只保留扫描/加载器识别/链合并需要的字段。
     *
     * <p>为什么不是直接缓存整个 {@link JsonObject}：1000 个版本目录时整份 JSON 会占几十 MB，
     * 而我们只用到少数几个字段；摘要让增量缓存常驻内存的成本可忽略。
     */
    public record Summary(
            String id,
            String mainClass,
            String inheritsFrom,
            String jar,
            List<String> libraries,
            List<String> patchIds,
            boolean optifineTweaker) {

        public Summary {
            id = id == null ? "" : id;
            mainClass = mainClass == null ? "" : mainClass;
            inheritsFrom = inheritsFrom == null ? "" : inheritsFrom;
            jar = jar == null ? "" : jar;
            libraries = libraries == null ? List.of() : List.copyOf(libraries);
            patchIds = patchIds == null ? List.of() : List.copyOf(patchIds);
        }
    }

    /** 从清单 JSON 提取摘要（不做任何语义判断，加载器识别在 {@link InstanceLoaderDetector}）。 */
    public static Summary summarize(JsonObject json) {
        List<String> libraries = new ArrayList<>();
        if (json.has("libraries") && json.get("libraries").isJsonArray()) {
            for (JsonElement element : json.getAsJsonArray("libraries")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                String name = optString(element.getAsJsonObject(), "name");
                if (!name.isBlank()) {
                    libraries.add(name);
                }
            }
        }
        List<String> patchIds = new ArrayList<>();
        if (json.has("patches") && json.get("patches").isJsonArray()) {
            JsonArray patches = json.getAsJsonArray("patches");
            for (JsonElement element : patches) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject patch = element.getAsJsonObject();
                String id = optString(patch, "id");
                if (id.isBlank()) {
                    id = optString(patch, "name");
                }
                if (!id.isBlank()) {
                    patchIds.add(id);
                }
            }
        }
        return new Summary(
                optString(json, "id"),
                optString(json, "mainClass"),
                optString(json, "inheritsFrom"),
                optString(json, "jar"),
                libraries,
                patchIds,
                containsOptifineTweaker(json));
    }

    private static boolean containsOptifineTweaker(JsonObject json) {
        if (json.has("minecraftArguments")
                && json.get("minecraftArguments").isJsonPrimitive()
                && json.get("minecraftArguments").getAsString()
                .toLowerCase(Locale.ROOT).contains("optifine")) {
            return true;
        }
        if (!json.has("arguments") || !json.get("arguments").isJsonObject()) {
            return false;
        }
        JsonObject arguments = json.getAsJsonObject("arguments");
        for (String key : List.of("game", "jvm")) {
            if (!arguments.has(key) || !arguments.get(key).isJsonArray()) {
                continue;
            }
            for (JsonElement element : arguments.getAsJsonArray(key)) {
                String text = element.isJsonPrimitive() ? element.getAsString() : element.toString();
                if (text.toLowerCase(Locale.ROOT).contains("optifine")) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String optString(JsonObject json, String key) {
        if (!json.has(key) || !json.get(key).isJsonPrimitive()
                || !json.get(key).getAsJsonPrimitive().isString()) {
            return "";
        }
        return json.get(key).getAsString().trim();
    }

    // ------------------------------------------------------------------
    //  inheritsFrom 链
    // ------------------------------------------------------------------

    /** 链上的一环：从子到父排列。 */
    public record ChainEntry(String versionId, Path manifestPath, boolean conventional, Summary summary) {
    }

    /** 链问题：缺失父版本 / 环 / 过深。 */
    public record ChainIssue(Kind kind, String fromVersionId, String detail) {
        public enum Kind {
            MISSING_PARENT,
            CYCLE
        }
    }

    /** 解析结果：叶子在前、根在后的链；{@link #complete} 为 false 表示链断了（缺失/成环/过深）。 */
    public record Chain(List<ChainEntry> entries, List<ChainIssue> issues, boolean complete) {
        public ChainEntry leaf() {
            return entries.get(0);
        }

        public ChainEntry root() {
            return entries.get(entries.size() - 1);
        }
    }

    /**
     * 沿 {@code inheritsFrom} 解析整条版本链。
     *
     * <p>找不到父版本**不抛异常**：版本仍然可用（多数情况下只是父版本被删/未装），
     * 由上层把它记录为非阻断的识别问题，游戏版本号退回叶子清单的 inheritsFrom 字段。
     */
    public static Chain chain(Path versionsDir, String leafId) throws LocateException {
        List<ChainEntry> entries = new ArrayList<>();
        List<ChainIssue> issues = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String current = leafId;
        boolean complete = true;
        while (true) {
            if (!seen.add(current)) {
                issues.add(new ChainIssue(ChainIssue.Kind.CYCLE, current,
                        "版本清单的 inheritsFrom 形成环：" + String.join(" → ", seen) + " → " + current));
                complete = false;
                break;
            }
            if (entries.size() >= MAX_CHAIN_DEPTH) {
                issues.add(new ChainIssue(ChainIssue.Kind.CYCLE, current,
                        "inheritsFrom 链超过 " + MAX_CHAIN_DEPTH + " 层，按损坏处理"));
                complete = false;
                break;
            }
            Found found;
            try {
                found = find(versionsDir, current);
            } catch (LocateException e) {
                if (entries.isEmpty()) {
                    throw e; // 叶子版本自己都定位不到：交给调用方记问题
                }
                issues.add(new ChainIssue(ChainIssue.Kind.MISSING_PARENT,
                        entries.get(entries.size() - 1).versionId(),
                        "inheritsFrom 指向的版本不存在：" + current + "（" + e.message() + "）"));
                complete = false;
                break;
            }
            Summary summary;
            try {
                summary = summarize(read(found.manifestPath()));
            } catch (ManifestException e) {
                throw new LocateException(LocateProblem.MALFORMED_MANIFEST, e.getMessage(), e.detail());
            } catch (RuntimeException e) {
                throw new LocateException(LocateProblem.IO_ERROR,
                        "版本清单内容异常：" + found.manifestPath(), e.toString());
            }
            entries.add(new ChainEntry(current, found.manifestPath(), found.conventional(), summary));
            if (summary.inheritsFrom().isEmpty()) {
                break;
            }
            current = summary.inheritsFrom();
        }
        return new Chain(List.copyOf(entries), List.copyOf(issues), complete);
    }

    // ------------------------------------------------------------------
    //  主 jar
    // ------------------------------------------------------------------

    /** 主 jar 的路径与是否存在。 */
    public record PrimaryJar(Path path, boolean exists) {
    }

    /**
     * 主 jar 解析：清单 {@code jar} 字段优先（它指向承载 client jar 的版本 ID），
     * 否则取「与实际清单同名的 sibling」（{@code my.json} → {@code my.jar}）。
     */
    public static PrimaryJar primaryJar(Path versionsDir, Path manifestPath, Summary summary) {
        Path candidate = primaryJarPath(versionsDir, manifestPath, summary);
        return new PrimaryJar(candidate, Files.isRegularFile(candidate));
    }

    /** 主 jar 路径（**不检查是否存在**，调用方可少做一次 stat）。 */
    public static Path primaryJarPath(Path versionsDir, Path manifestPath, Summary summary) {
        String jarField = summary.jar();
        if (!jarField.isBlank()) {
            String jarId = jarField.toLowerCase(Locale.ROOT).endsWith(".jar")
                    ? jarField.substring(0, jarField.length() - 4) : jarField;
            if (isValidId(jarId)) {
                return versionsDir.resolve(jarId).resolve(jarId + ".jar");
            }
            LOG.debug("清单 jar 字段不是合法版本 ID，忽略：{}", jarField);
        }
        return siblingJar(manifestPath);
    }

    /** 把清单路径换成同目录同名的 {@code .jar} 路径（不保证文件存在）。 */
    public static Path siblingJar(Path manifestPath) {
        String name = manifestPath.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return manifestPath.resolveSibling(base + ".jar");
    }

    /** 便捷方法：定位+解析一个版本目录的清单。 */
    public static Optional<JsonObject> readIfPresent(Path versionsDir, String versionId) {
        try {
            Found found = find(versionsDir, versionId);
            return Optional.of(read(found.manifestPath()));
        } catch (LocateException | ManifestException e) {
            LOG.debug("读取版本清单失败：{}（{}）", versionId, e.getMessage());
            return Optional.empty();
        }
    }
}
