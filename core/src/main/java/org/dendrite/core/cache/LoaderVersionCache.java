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
 * 加载器版本清单的磁盘缓存，键 = 加载器 + Minecraft 版本。
 *
 * <p>文件：{@code <configRoot>/cache/loader-<loader>-<mc>.json}。不同组合互不影响；
 * 键里的两段都经过 {@link CacheFiles#safeName} 消毒，防止协议里的字符串拼出
 * {@code ../} 之类写到缓存目录外的路径。
 *
 * <p>与 {@link VersionManifestCache} 同样的纪律：损坏即丢弃重建、写盘原子、失败不致命。
 * "该 MC 版本没有此加载器"这种**合法空结果**也会缓存（带 unsupported_reason），
 * 避免用户每次切换都重新空等一次网络。
 */
public final class LoaderVersionCache {

    private static final Logger LOG = LoggerFactory.getLogger(LoaderVersionCache.class);

    /** schema 版本：字段结构变化时自增。 */
    public static final int SCHEMA_VERSION = 1;

    /** 缓存里的一条加载器版本。 */
    public record CachedLoaderVersion(String version, boolean recommended, boolean latest, String note) {
    }

    /**
     * 一次缓存快照。
     *
     * @param versions          版本列表（可为空，表示该组合确实没有发行版）
     * @param unsupportedReason 为空表示正常；非空是给用户看的中文原因
     * @param source            来源标记（"fabric"/"bmclapi"/"github" …）
     * @param cachedAtMs        写入时刻（epoch ms）
     */
    public record Snapshot(List<CachedLoaderVersion> versions, String unsupportedReason,
                           String source, long cachedAtMs) {
        public Snapshot {
            versions = versions == null ? List.of() : List.copyOf(versions);
            unsupportedReason = unsupportedReason == null ? "" : unsupportedReason;
            source = source == null ? "" : source;
        }
    }

    private final Path directory;

    public LoaderVersionCache(Path cacheDirectory) {
        this.directory = cacheDirectory;
    }

    /**
     * 某个「加载器 + MC」组合的缓存文件。
     *
     * @param loaderId         加载器短 id（fabric / forge / neoforge …）
     * @param minecraftVersion MC 版本号
     * @return 缓存文件路径（文件名已消毒，一定位于缓存目录内）
     */
    public Path fileFor(String loaderId, String minecraftVersion) {
        String loader = CacheFiles.safeName(loaderId, "unknown");
        String mc = CacheFiles.safeName(minecraftVersion, "unknown");
        return directory.resolve("loader-" + loader + "-" + mc + ".json");
    }

    /** 读取缓存；不存在或损坏时为空。 */
    public Optional<Snapshot> load(String loaderId, String minecraftVersion) {
        Path file = fileFor(loaderId, minecraftVersion);
        String json = CacheFiles.readOrNull(file);
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(parse(json));
        } catch (RuntimeException e) {
            LOG.warn("加载器版本缓存损坏，已丢弃并将在下次请求时重建：{}（{}）", file, e.toString());
            CacheFiles.deleteQuietly(file);
            return Optional.empty();
        }
    }

    /** 原子写入缓存（失败只记日志）。 */
    public boolean save(String loaderId, String minecraftVersion, Snapshot snapshot) {
        Path file = fileFor(loaderId, minecraftVersion);
        try {
            CacheFiles.writeAtomically(file, toJson(snapshot));
            LOG.info("加载器版本已缓存：{} / {} 共 {} 个版本，来源 {}，{}",
                    loaderId, minecraftVersion, snapshot.versions().size(),
                    snapshot.source(), file.getFileName());
            return true;
        } catch (IOException e) {
            LOG.warn("写入加载器版本缓存失败（不影响本次使用）：{}", e.toString());
            return false;
        }
    }

    static String toJson(Snapshot snapshot) {
        JsonObject root = new JsonObject();
        root.addProperty("schema", SCHEMA_VERSION);
        root.addProperty("cached_at_ms", snapshot.cachedAtMs());
        root.addProperty("source", snapshot.source());
        root.addProperty("unsupported_reason", snapshot.unsupportedReason());
        JsonArray versions = new JsonArray(snapshot.versions().size());
        for (CachedLoaderVersion version : snapshot.versions()) {
            JsonObject item = new JsonObject();
            item.addProperty("version", version.version());
            item.addProperty("recommended", version.recommended());
            item.addProperty("latest", version.latest());
            item.addProperty("note", version.note());
            versions.add(item);
        }
        root.add("versions", versions);
        return root.toString();
    }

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
        String reason = root.has("unsupported_reason") && !root.get("unsupported_reason").isJsonNull()
                ? root.get("unsupported_reason").getAsString() : "";
        List<CachedLoaderVersion> versions = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray("versions")) {
            JsonObject item = element.getAsJsonObject();
            String version = item.get("version").getAsString();
            if (version.isBlank()) {
                throw new IllegalArgumentException("加载器版本号为空");
            }
            boolean recommended = item.has("recommended") && item.get("recommended").getAsBoolean();
            boolean latest = item.has("latest") && item.get("latest").getAsBoolean();
            String note = item.has("note") ? item.get("note").getAsString() : "";
            versions.add(new CachedLoaderVersion(version, recommended, latest, note));
        }
        return new Snapshot(versions, reason, source, cachedAtMs);
    }
}
