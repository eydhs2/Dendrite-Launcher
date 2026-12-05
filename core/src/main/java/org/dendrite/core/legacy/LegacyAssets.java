package org.dendrite.core.legacy;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Optional;

/**
 * 远古版本的资源布局兼容层。
 *
 * <p>1.6 之前的资源索引带 {@code "virtual": true} 或 {@code "map_to_resources": true}：
 * 对象文件仍然按 hash 存进 {@code assets/objects/xx/<hash>}，但**游戏按原始文件名读取**，
 * 所以必须把对象再按索引里的 key 铺成一棵目录树：
 *
 * <ul>
 *   <li>{@code virtual} → {@code assets/virtual/<indexId>/<name>}，启动时把它当 {@code --assetsDir}；</li>
 *   <li>{@code map_to_resources} → 另外再复制一份到 {@code <gameDir>/resources/<name>}，
 *       部分构建（如 Classic 0.30）就是从 {@code resources/} 里捞声音与语言文件。</li>
 * </ul>
 *
 * <p>为什么必须做这一层：不做的话游戏能启动到主界面，但**没有声音、没有语言文件**，
 * 属于"看着能跑其实是残的"。这不是猜的：官方 {@code pre-1.6.json} 里
 * {@code map_to_resources} 为 true，索引里的 key 是 {@code icons/icon_16x16.png} 这类原始路径。
 *
 * <p>实现上的两条纪律：
 * <ol>
 *   <li>复制是幂等的：目标已存在就跳过，重复安装/重复启动不会反复搬运；</li>
 *   <li>索引里的 key 来自网络，必须过 {@link #safeResolve} 才能落到磁盘，防路径穿越。</li>
 * </ol>
 */
public final class LegacyAssets {

    private static final Logger LOG = LoggerFactory.getLogger(LegacyAssets.class);

    private LegacyAssets() {
    }

    /** 索引是否属于"按名字读取"的旧式布局。 */
    public static boolean isLegacyIndex(JsonObject index) {
        if (index == null) {
            return false;
        }
        return bool(index, "virtual") || bool(index, "map_to_resources");
    }

    /** 是否需要额外铺一份到 {@code <gameDir>/resources}。 */
    public static boolean mapsToResources(JsonObject index) {
        return index != null && bool(index, "map_to_resources");
    }

    private static boolean bool(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull()
                && object.get(key).isJsonPrimitive() && object.get(key).getAsBoolean();
    }

    /** {@code assets/virtual/<indexId>}。 */
    public static Path virtualRoot(Path assetsDir, String indexId) {
        return assetsDir.resolve("virtual").resolve(indexId);
    }

    /**
     * 把对象按索引 key 铺开。
     *
     * @param index          资源索引 JSON（含 objects）
     * @param objectsDir     {@code assets/objects}
     * @param virtualRoot    {@code assets/virtual/<indexId>}
     * @param resourcesDir   {@code <gameDir>/resources}（不需要时传 null）
     * @return 实际复制（或发现已存在）的对象数量
     */
    public static int materialize(JsonObject index, Path objectsDir, Path virtualRoot,
                                  Path resourcesDir) throws IOException {
        if (index == null || !index.has("objects") || !index.get("objects").isJsonObject()) {
            return 0;
        }
        boolean toResources = mapsToResources(index) && resourcesDir != null;
        JsonObject objects = index.getAsJsonObject("objects");
        int handled = 0;
        int copied = 0;
        for (Map.Entry<String, JsonElement> entry : objects.entrySet()) {
            if (!entry.getValue().isJsonObject()) {
                continue;
            }
            JsonObject object = entry.getValue().getAsJsonObject();
            String hash = string(object, "hash");
            if (hash.length() < 2) {
                continue;
            }
            Path source = objectsDir.resolve(hash.substring(0, 2)).resolve(hash);
            if (!Files.isRegularFile(source)) {
                // 对象没下载成功时不要伪造空文件：跳过并留待下次安装补齐
                continue;
            }
            handled++;
            copied += copyIfMissing(source, safeResolve(virtualRoot, entry.getKey()));
            if (toResources) {
                copied += copyIfMissing(source, safeResolve(resourcesDir, entry.getKey()));
            }
        }
        LOG.info("旧式资源布局已就绪：{} 个对象，新复制 {} 个（virtual={}{}）",
                handled, copied, virtualRoot,
                toResources ? "，map_to_resources=" + resourcesDir : "");
        return handled;
    }

    /**
     * 计算启动时应该传给 {@code --assetsDir} 的目录。
     *
     * @return 旧式布局返回 virtual 根目录；否则返回 {@code assets}
     */
    public static Path resolveLaunchAssetsDir(JsonObject index, String indexId, Path assetsDir) {
        if (!isLegacyIndex(index) || indexId == null || indexId.isBlank()) {
            return assetsDir;
        }
        Path virtual = virtualRoot(assetsDir, indexId);
        return Files.isDirectory(virtual) ? virtual : assetsDir;
    }

    /** 索引文件是否存在、是否需要旧式布局（启动期的安全网）。 */
    public static Optional<JsonObject> readIndex(Path indexFile) {
        if (indexFile == null || !Files.isRegularFile(indexFile)) {
            return Optional.empty();
        }
        try {
            String text = Files.readString(indexFile);
            JsonElement parsed = com.google.gson.JsonParser.parseString(text);
            return parsed.isJsonObject() ? Optional.of(parsed.getAsJsonObject()) : Optional.empty();
        } catch (IOException | RuntimeException e) {
            LOG.warn("读取资源索引失败，按现代布局处理：{}（{}）", indexFile, e.toString());
            return Optional.empty();
        }
    }

    /**
     * 索引 key → 磁盘路径，并挡住路径穿越。
     *
     * <p>key 形如 {@code minecraft/sounds/ambient/cave/cave1.ogg}；含 {@code ..} 或绝对路径
     * 时直接抛异常——这份数据来自网络，不能信。
     */
    static Path safeResolve(Path root, String key) throws IOException {
        if (key == null || key.isBlank()) {
            throw new IOException("资源索引存在空 key");
        }
        String normalizedKey = key.replace('\\', '/');
        if (normalizedKey.startsWith("/") || normalizedKey.contains("..")) {
            throw new IOException("资源索引 key 非法（疑似路径穿越）：" + key);
        }
        Path resolved = root.resolve(normalizedKey).normalize();
        if (!resolved.startsWith(root.normalize())) {
            throw new IOException("资源索引 key 逃出目标目录：" + key);
        }
        return resolved;
    }

    private static int copyIfMissing(Path source, Path target) throws IOException {
        if (Files.isRegularFile(target)) {
            return 0;
        }
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
        return 1;
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : "";
    }
}
