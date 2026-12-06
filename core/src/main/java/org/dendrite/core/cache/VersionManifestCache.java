package org.dendrite.core.cache;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 原版版本清单（{@code version_manifest_v2.json}）的磁盘缓存。
 *
 * <p>文件：{@code <configRoot>/cache/version-manifest.json}（与配置目录同源，便携模式
 * 跟着走）。内容同时保留**上游原始 JSON** 与**解析后的条目**：
 * <ul>
 *   <li>解析结果用于每次请求的即时返回（不再重复解析大 JSON）；</li>
 *   <li>原始 JSON 用于排障与"解析规则改了但不想重新联网"的场景（约 280KB，一次写盘代价可忽略）。</li>
 * </ul>
 *
 * <p>损坏处理：读取时 JSON 非法 / schema 不符 / 字段缺失 → 删除文件并返回 miss，
 * 由上层重新拉取并重建。缓存永远不是唯一数据源。
 */
public final class VersionManifestCache {

    private static final Logger LOG = LoggerFactory.getLogger(VersionManifestCache.class);

    /** 缓存文件名。 */
    public static final String FILE_NAME = "version-manifest.json";

    /** schema 版本：字段结构变化时自增，旧文件会被当成损坏丢弃。 */
    public static final int SCHEMA_VERSION = 1;

    /** 缓存里的一条版本记录（与协议/安装器解耦的纯数据）。 */
    public record CachedVersion(String id, String type, long releasedAtMs, String url) {
    }

    /**
     * 一次缓存快照。
     *
     * @param versions    完整清单（含快照与旧版，不做过滤；过滤在读取时按请求做）
     * @param source      上游来源标记："bmclapi" / "mojang"
     * @param rawManifest 上游原始 JSON（可能为空串）
     * @param cachedAtMs  写入时刻（epoch ms）
     */
    public record Snapshot(List<CachedVersion> versions, String source, String rawManifest,
                           long cachedAtMs) {
        public Snapshot {
            versions = versions == null ? List.of() : List.copyOf(versions);
            source = source == null ? "" : source;
            rawManifest = rawManifest == null ? "" : rawManifest;
        }
    }

    private final Path directory;

    public VersionManifestCache(Path cacheDirectory) {
        this.directory = cacheDirectory;
    }

    /** 缓存文件路径。 */
    public Path file() {
        return directory.resolve(FILE_NAME);
    }

    /**
     * 读取缓存。
     *
     * @return 快照；不存在或损坏时为空
     */
    public Optional<Snapshot> load() {
        Path file = file();
        String json = CacheFiles.readOrNull(file);
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(parse(json));
        } catch (RuntimeException e) {
            LOG.warn("版本清单缓存损坏，已丢弃并在下次请求时重建：{}（{}）", file, e.toString());
            CacheFiles.deleteQuietly(file);
            return Optional.empty();
        }
    }

    /**
     * 原子写入缓存（失败只记日志）。
     *
     * @param snapshot 快照
     * @return true = 写盘成功
     */
    public boolean save(Snapshot snapshot) {
        try {
            CacheFiles.writeAtomically(file(), toJson(snapshot));
            LOG.info("版本清单已缓存：{} 个版本，来源 {}，{}",
                    snapshot.versions().size(), snapshot.source(), file());
            return true;
        } catch (IOException e) {
            LOG.warn("写入版本清单缓存失败（不影响本次使用）：{}", e.toString());
            return false;
        }
    }

    /** 序列化为 JSON 文本（包内可见以便单测直接断言结构）。 */
    static String toJson(Snapshot snapshot) {
        JsonObject root = new JsonObject();
        root.addProperty("schema", SCHEMA_VERSION);
        root.addProperty("cached_at_ms", snapshot.cachedAtMs());
        root.addProperty("source", snapshot.source());
        root.addProperty("raw_manifest", snapshot.rawManifest());
        JsonArray versions = new JsonArray(snapshot.versions().size());
        for (CachedVersion version : snapshot.versions()) {
            JsonObject item = new JsonObject();
            item.addProperty("id", version.id());
            item.addProperty("type", version.type());
            item.addProperty("released_at_ms", version.releasedAtMs());
            item.addProperty("url", version.url());
            versions.add(item);
        }
        root.add("versions", versions);
        return root.toString();
    }

    /** 解析缓存 JSON；任何结构不符都抛异常（由 {@link #load()} 统一按损坏处理）。 */
    static Snapshot parse(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        if (!root.has("schema") || root.get("schema").getAsInt() != SCHEMA_VERSION) {
            throw new IllegalArgumentException("schema 不匹配");
        }
        if (!root.has("cached_at_ms") || !root.has("versions")
                || !root.get("versions").isJsonArray()) {
            throw new IllegalArgumentException("缺少 cached_at_ms 或 versions");
        }
        long cachedAtMs = root.get("cached_at_ms").getAsLong();
        if (cachedAtMs <= 0) {
            throw new IllegalArgumentException("cached_at_ms 非法");
        }
        String source = root.has("source") && !root.get("source").isJsonNull()
                ? root.get("source").getAsString() : "";
        String rawManifest = root.has("raw_manifest") && !root.get("raw_manifest").isJsonNull()
                ? root.get("raw_manifest").getAsString() : "";
        List<CachedVersion> versions = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("versions")) {
            JsonObject item = element.getAsJsonObject();
            String id = item.get("id").getAsString();
            if (id.isBlank()) {
                throw new IllegalArgumentException("版本 id 为空");
            }
            String type = item.has("type") ? item.get("type").getAsString() : "release";
            long releasedAtMs = item.has("released_at_ms") ? item.get("released_at_ms").getAsLong() : 0;
            String url = item.has("url") ? item.get("url").getAsString() : "";
            versions.add(new CachedVersion(id, type, releasedAtMs, url));
        }
        return new Snapshot(versions, source, rawManifest, cachedAtMs);
    }
}
