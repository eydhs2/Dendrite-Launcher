package org.dendrite.core.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * CurseForge 整合包（zip + {@code manifest.json}）的索引解析。
 *
 * <p>格式（CurseForge 的 {@code manifestType = "minecraftModpack"}）：
 * <pre>
 * {
 *   "manifestType": "minecraftModpack",
 *   "manifestVersion": 1,
 *   "name": "All the Mods 9",
 *   "version": "1.0.2",
 *   "author": "ATMTeam",
 *   "minecraft": {
 *     "version": "1.20.1",
 *     "modLoaders": [ { "id": "forge-47.2.0", "primary": true } ]
 *   },
 *   "files": [ { "projectID": 238222, "fileID": 4801234, "required": true } ],
 *   "overrides": "overrides"
 * }
 * </pre>
 *
 * <p>与 Modrinth 的 `.mrpack` 是**两套格式**，差别不只是字段名：
 * <ul>
 *   <li>它**不给下载地址**，只给 {@code projectID + fileID}，必须回查 CurseForge 接口；</li>
 *   <li>它不写文件落盘路径，约定全部模组放 {@code mods/}；</li>
 *   <li>加载器版本用 {@code <loader>-<版本>} 这种 id 表达，Forge 还可能带 MC 版本前缀。</li>
 * </ul>
 *
 * <p>所以这里只做"解析"，下载地址的解析交给 {@link CurseForgeClient}——
 * 一个类负责一种格式，别把网络请求塞进纯解析里，否则没法离线测。
 */
public final class CurseForgeModpackIndex {

    /** manifest.json 里的一个文件引用。 */
    public record FileRef(long projectId, long fileId, boolean required) {
    }

    /** 解析结果。 */
    public record Parsed(
            String name,
            String version,
            String author,
            String minecraftVersion,
            /** 加载器协议名（fabric/quilt/forge/neoforge）；没有可用加载器时为 null。 */
            String loaderId,
            String loaderVersion,
            /** 作者预置内容目录（默认 overrides，可能是别的名字或空串）。 */
            String overridesDir,
            List<FileRef> files) {
    }

    private CurseForgeModpackIndex() {
    }

    /**
     * 解析 manifest.json 文本。
     *
     * @throws IllegalArgumentException 不是 CurseForge 整合包或缺关键字段
     */
    public static Parsed parse(JsonObject manifest) {
        String type = stringOf(manifest, "manifestType");
        if (!type.isBlank() && !"minecraftModpack".equalsIgnoreCase(type)) {
            throw new IllegalArgumentException("不是 CurseForge 整合包（manifestType=" + type + "）");
        }
        if (!manifest.has("minecraft") || !manifest.get("minecraft").isJsonObject()) {
            throw new IllegalArgumentException("manifest.json 缺少 minecraft 段");
        }
        JsonObject minecraft = manifest.getAsJsonObject("minecraft");
        String minecraftVersion = stringOf(minecraft, "version");
        if (minecraftVersion.isBlank()) {
            throw new IllegalArgumentException("manifest.json 没有声明 Minecraft 版本");
        }

        String loaderId = null;
        String loaderVersion = "";
        List<String> declaredLoaders = new ArrayList<>();
        if (minecraft.has("modLoaders") && minecraft.get("modLoaders").isJsonArray()) {
            JsonArray loaders = minecraft.getAsJsonArray("modLoaders");
            String primaryId = "";
            String firstId = "";
            for (JsonElement element : loaders) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject loader = element.getAsJsonObject();
                String id = stringOf(loader, "id");
                if (id.isBlank()) {
                    continue;
                }
                if (firstId.isBlank()) {
                    firstId = id;
                }
                declaredLoaders.add(id);
                if (loader.has("primary") && loader.get("primary").isJsonPrimitive()
                        && loader.get("primary").getAsBoolean()) {
                    primaryId = id;
                }
            }
            String chosen = primaryId.isBlank() ? firstId : primaryId;
            String[] parsedLoader = splitLoaderId(chosen, minecraftVersion);
            if (parsedLoader != null) {
                loaderId = parsedLoader[0];
                loaderVersion = parsedLoader[1];
            }
        }

        List<FileRef> files = new ArrayList<>();
        if (manifest.has("files") && manifest.get("files").isJsonArray()) {
            for (JsonElement element : manifest.getAsJsonArray("files")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject file = element.getAsJsonObject();
                long projectId = longOf(file, "projectID");
                long fileId = longOf(file, "fileID");
                if (projectId <= 0 || fileId <= 0) {
                    continue;
                }
                boolean required = !file.has("required")
                        || !file.get("required").isJsonPrimitive()
                        || file.get("required").getAsBoolean();
                files.add(new FileRef(projectId, fileId, required));
            }
        }

        String overrides = stringOf(manifest, "overrides");
        return new Parsed(
                stringOf(manifest, "name"),
                stringOf(manifest, "version"),
                stringOf(manifest, "author"),
                minecraftVersion,
                loaderId,
                loaderVersion,
                overrides.isBlank() ? "overrides" : overrides,
                List.copyOf(files));
    }

    /**
     * 把 CurseForge 的加载器 id 拆成「协议名 + 版本」。
     *
     * <p>实测见过的形态：{@code forge-47.2.0}、{@code forge-1.20.1-47.2.0}、
     * {@code neoforge-21.1.80}、{@code fabric-0.15.7}、{@code quilt-0.20.0}。
     * Forge 那条带 MC 前缀时要去掉前缀，否则拿 {@code 1.20.1-47.2.0} 当版本号会装不上。
     */
    static String[] splitLoaderId(String raw, String minecraftVersion) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String id = raw.trim();
        String lower = id.toLowerCase(Locale.ROOT);
        String prefix;
        String mapped;
        if (lower.startsWith("forge-")) {
            prefix = "forge-";
            mapped = "forge";
        } else if (lower.startsWith("neoforge-")) {
            prefix = "neoforge-";
            mapped = "neoforge";
        } else if (lower.startsWith("fabric-")) {
            prefix = "fabric-";
            mapped = "fabric";
        } else if (lower.startsWith("quilt-")) {
            prefix = "quilt-";
            mapped = "quilt";
        } else {
            return null;
        }
        String rest = id.substring(prefix.length()).trim();
        if (rest.isEmpty()) {
            return null;
        }
        // Forge 的 "1.20.1-47.2.0"：去掉开头与 manifest 里一致的 MC 版本
        if (!minecraftVersion.isBlank() && rest.startsWith(minecraftVersion + "-")) {
            rest = rest.substring(minecraftVersion.length() + 1);
        }
        return rest.isEmpty() ? null : new String[]{mapped, rest};
    }

    /** 这个文件引用应该落到哪个相对路径：CurseForge 整合包里的模组一律进 mods/。 */
    public static String targetPath(String fileName) {
        String name = fileName == null || fileName.isBlank() ? "unknown.jar" : fileName.trim();
        // 只保留文件名本身，防止服务端返回带目录（../）的恶意值
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        return "mods/" + name;
    }

    private static String stringOf(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull()
                && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    private static long longOf(JsonObject object, String key) {
        if (!object.has(key) || object.get(key).isJsonNull()
                || !object.get(key).isJsonPrimitive()) {
            return -1;
        }
        try {
            return object.get(key).getAsLong();
        } catch (RuntimeException e) {
            return -1;
        }
    }
}
