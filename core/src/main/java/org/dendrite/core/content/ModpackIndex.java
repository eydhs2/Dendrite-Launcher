package org.dendrite.core.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Modrinth 整合包索引（`.mrpack` 里的 `modrinth.index.json`）。
 *
 * <p>格式（官方规范 v1）：
 * <pre>
 * {
 *   "formatVersion": 1,
 *   "game": "minecraft",
 *   "versionId": "5.4.1",
 *   "name": "Fabulously Optimized",
 *   "summary": "…",
 *   "files": [
 *     { "path": "mods/x.jar", "hashes": { "sha1": "…", "sha512": "…" },
 *       "downloads": ["https://cdn.modrinth.com/…"], "fileSize": 43895,
 *       "env": { "client": "required|optional|unsupported", "server": "…" } }
 *   ],
 *   "dependencies": { "minecraft": "1.20.1", "fabric-loader": "0.14.23" }
 * }
 * </pre>
 *
 * <p>`dependencies` 的键决定要装什么加载器；`files[].path` 是**相对游戏目录**的路径
 * （`mods/`、`config/`、`resourcepacks/` …），所以导入时必须原样保留层级，
 * 并且要挡住 `../` 之类的路径穿越。
 */
public final class ModpackIndex {

    /** 一个要下载的文件。 */
    public record Entry(
            String path,
            String url,
            String sha1,
            long size,
            boolean clientSupported) {
    }

    /** 解析结果。 */
    public record Parsed(
            int formatVersion,
            String name,
            String summary,
            String versionId,
            String minecraftVersion,
            /** 加载器协议枚举名（fabric-loader → fabric）；未知返回 null。 */
            String loaderId,
            String loaderVersion,
            /** 声明了但本启动器还不能自动安装的加载器（用于给出明确提示）。 */
            List<String> unsupportedLoaders,
            List<Entry> files,
            Map<String, String> extraDependencies) {
    }

    /** 认识的、但还需要人工安装的加载器键（不阻断导入，只在汇总里提示）。 */
    private static final List<String> KNOWN_MANUAL_LOADERS = List.of(
            "liteloader", "optifine", "cleanroom", "forbric", "morrow", "legacyfabric");

    private ModpackIndex() {
    }

    /**
     * 解析索引 JSON。
     *
     * @throws IllegalArgumentException 格式不受支持（不是 modrinth 整合包）
     */
    public static Parsed parse(JsonObject json) {
        int formatVersion = json.has("formatVersion") ? json.get("formatVersion").getAsInt() : 0;
        if (formatVersion != 1) {
            throw new IllegalArgumentException(
                    "不支持的整合包格式版本：" + formatVersion + "（当前只支持 formatVersion=1）");
        }
        String game = json.has("game") ? json.get("game").getAsString() : "";
        if (!"minecraft".equalsIgnoreCase(game)) {
            throw new IllegalArgumentException("不是 Minecraft 整合包（game=" + game + "）");
        }

        Map<String, String> dependencies = new LinkedHashMap<>();
        if (json.has("dependencies") && json.get("dependencies").isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry
                    : json.getAsJsonObject("dependencies").entrySet()) {
                if (entry.getValue().isJsonPrimitive()) {
                    dependencies.put(entry.getKey().toLowerCase(Locale.ROOT),
                            entry.getValue().getAsString());
                }
            }
        }

        String minecraftVersion = dependencies.getOrDefault("minecraft", "");
        if (minecraftVersion.isBlank()) {
            throw new IllegalArgumentException("整合包没有声明 Minecraft 版本");
        }

        // 依赖键 → 协议加载器名；同一个整合包只应出现一种加载器。
        // Forge / NeoForge 现在也能自动补齐（走官方 installer），所以四种都直接识别；
        // 只有我们既不认识、也没法自动装的键才进 unsupported。
        String loaderId = null;
        String loaderVersion = "";
        List<String> unsupported = new ArrayList<>();
        for (Map.Entry<String, String> entry : dependencies.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            String mapped = switch (key) {
                case "fabric-loader" -> "fabric";
                case "quilt-loader" -> "quilt";
                case "forge" -> "forge";
                case "neoforge" -> "neoforge";
                default -> null;
            };
            if (mapped == null) {
                // 认识的其它加载器键（liteloader / optifine / cleanroom / forbric / morrow…）
                // 只登记不自动装，如实告知，不阻断导入。
                if (KNOWN_MANUAL_LOADERS.contains(key)) {
                    unsupported.add(key + " " + value);
                }
                continue;
            }
            if (loaderId == null) {
                loaderId = mapped;
                loaderVersion = value;
            }
        }

        List<Entry> files = new ArrayList<>();
        if (json.has("files") && json.get("files").isJsonArray()) {
            JsonArray array = json.getAsJsonArray("files");
            for (JsonElement element : array) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject file = element.getAsJsonObject();
                String path = file.has("path") ? file.get("path").getAsString() : "";
                if (path.isBlank()) {
                    continue;
                }
                String url = "";
                if (file.has("downloads") && file.get("downloads").isJsonArray()) {
                    JsonArray downloads = file.getAsJsonArray("downloads");
                    if (!downloads.isEmpty() && downloads.get(0).isJsonPrimitive()) {
                        url = downloads.get(0).getAsString();
                    }
                }
                String sha1 = "";
                if (file.has("hashes") && file.get("hashes").isJsonObject()) {
                    JsonObject hashes = file.getAsJsonObject("hashes");
                    if (hashes.has("sha1")) {
                        sha1 = hashes.get("sha1").getAsString();
                    }
                }
                long size = file.has("fileSize") ? file.get("fileSize").getAsLong() : -1;
                // env.client == "unsupported" 表示该文件只在服务端用，客户端不该装
                boolean clientSupported = true;
                if (file.has("env") && file.get("env").isJsonObject()) {
                    JsonObject env = file.getAsJsonObject("env");
                    if (env.has("client") && env.get("client").isJsonPrimitive()) {
                        clientSupported = !"unsupported".equalsIgnoreCase(
                                env.get("client").getAsString());
                    }
                }
                files.add(new Entry(path, url, sha1, size, clientSupported));
            }
        }

        return new Parsed(
                formatVersion,
                json.has("name") ? json.get("name").getAsString() : "",
                json.has("summary") ? json.get("summary").getAsString() : "",
                json.has("versionId") ? json.get("versionId").getAsString() : "",
                minecraftVersion,
                loaderId,
                loaderVersion,
                List.copyOf(unsupported),
                List.copyOf(files),
                Map.copyOf(dependencies));
    }
}
