package org.dendrite.core.legacy;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * 考古版本目录：分级识别 + 失传条目。
 *
 * <p>两类数据来源严格区分，不允许混为一谈：
 * <ul>
 *   <li><b>可安装</b>：官方版本清单里真实存在 {@code old_alpha} / {@code old_beta} 条目，
 *       带官方 {@code <id>.json}、客户端下载地址与 SHA1。这类版本走正常安装链路，
 *       兼容层只补它缺的那几块（虚拟资源目录、Java 8、旧式启动参数）。</li>
 *   <li><b>已失传</b>：官方从未公开元数据（例如全部 Indev 构建）。这里只保存
 *       **介绍与失传原因**，条目只用于展示，安装入口必须禁用——绝不允许伪造
 *       版本 JSON 或去非官方站点抓来路不明的 jar 冒充官方资源。</li>
 * </ul>
 *
 * <p>失传条目的说明文本放在 {@code resources/legacy/lost-versions-v1.json}，
 * 其中 {@code {published}} / {@code {earliest}} / {@code {latest}} 用当前清单的真实统计替换，
 * 这样官方清单哪天补了条目，文案会自动跟着变，不会留下写死的旧数字。
 */
public final class LegacyCatalog {

    private static final Logger LOG = LoggerFactory.getLogger(LegacyCatalog.class);
    private static final String RESOURCE = "legacy/lost-versions-v1.json";

    /** 某一分级在官方清单中的真实统计。 */
    public record EraStats(int publishedCount, String earliestId, String latestId) {

        public static final EraStats UNKNOWN = new EraStats(-1, "", "");
    }

    /** 一条失传条目（只有介绍，没有可下载资源）。 */
    public record LostVersion(String id, String name, LegacyEra era, String notes) {
    }

    private LegacyCatalog() {
    }

    /** 按 id 判断考古分级。 */
    public static Optional<LegacyEra> classify(String versionId) {
        return LegacyEra.classify(versionId);
    }

    /** 是否属于考古版本（需要兼容层）。 */
    public static boolean isLegacy(String versionId) {
        return LegacyEra.classify(versionId).isPresent();
    }

    /**
     * 是否是**失传条目**（只能看介绍，不能安装）。
     *
     * <p>这些 id 不在官方清单里，所以安装链路必须在这里挡掉，
     * 而不是让它走到"版本清单中不存在"这种看不出原因的报错。
     */
    public static boolean isLostVersion(String versionId) {
        if (versionId == null || versionId.isBlank()) {
            return false;
        }
        String id = versionId.trim();
        for (LostVersion entry : lostVersions()) {
            if (entry.id().equalsIgnoreCase(id)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 安装期用的短说明：**不带统计数字**。
     *
     * <p>安装请求不查版本清单，拿不到"官方收录了几个"，所以这里不能用带占位符的 notes
     * （否则会出现「（未知 个已收录构建）」这种话）。列表展示仍走 {@link #lostVersions}。
     */
    public static String lostSummary(String versionId) {
        String id = versionId == null ? "" : versionId.trim();
        for (LostVersion entry : lostVersions()) {
            if (entry.id().equalsIgnoreCase(id)) {
                return "「" + entry.era().label() + "」阶段的这一批构建从未进入官方版本清单，"
                        + "版本 JSON 与客户端文件都没有公开，因此无法安装。";
            }
        }
        return "";
    }

    /** 从官方清单条目里统计每个分级已收录多少构建、最早与最晚是哪一个。 */
    public static Map<LegacyEra, EraStats> statsOf(List<String> publishedIds) {
        Map<LegacyEra, int[]> counts = new java.util.EnumMap<>(LegacyEra.class);
        Map<LegacyEra, String[]> bounds = new java.util.EnumMap<>(LegacyEra.class);
        for (String id : publishedIds) {
            Optional<LegacyEra> era = LegacyEra.classify(id);
            if (era.isEmpty()) {
                continue;
            }
            counts.computeIfAbsent(era.get(), key -> new int[1])[0]++;
            // 清单本身是"新 → 旧"，因此第一次见到的是最晚的，最后见到的是最早的
            String[] bound = bounds.computeIfAbsent(era.get(), key -> new String[]{null, null});
            if (bound[0] == null) {
                bound[0] = id;
            }
            bound[1] = id;
        }
        Map<LegacyEra, EraStats> stats = new java.util.EnumMap<>(LegacyEra.class);
        for (LegacyEra era : LegacyEra.chronological()) {
            int[] count = counts.get(era);
            String[] bound = bounds.get(era);
            stats.put(era, count == null ? new EraStats(0, "", "")
                    : new EraStats(count[0], bound[1], bound[0]));
        }
        return stats;
    }

    /**
     * 读取失传条目并用真实统计渲染文案。
     *
     * @param stats 分级统计；传 {@code era -> EraStats.UNKNOWN} 时文案写「未知」，不编造数字
     */
    public static List<LostVersion> lostVersions(Function<LegacyEra, EraStats> stats) {
        List<LostVersion> entries = load();
        List<LostVersion> rendered = new ArrayList<>(entries.size());
        for (LostVersion entry : entries) {
            EraStats stat = stats == null ? EraStats.UNKNOWN : stats.apply(entry.era());
            if (stat == null) {
                stat = EraStats.UNKNOWN;
            }
            rendered.add(new LostVersion(entry.id(), entry.name(), entry.era(),
                    render(entry.notes(), stat)));
        }
        return List.copyOf(rendered);
    }

    /** 便捷：不提供统计（文案里对应的数字写「未知」）。 */
    public static List<LostVersion> lostVersions() {
        return lostVersions(era -> EraStats.UNKNOWN);
    }

    static String render(String template, EraStats stats) {
        String published = stats.publishedCount() < 0 ? "未知" : String.valueOf(stats.publishedCount());
        String earliest = stats.earliestId() == null || stats.earliestId().isBlank()
                ? "未知" : stats.earliestId();
        String latest = stats.latestId() == null || stats.latestId().isBlank()
                ? "未知" : stats.latestId();
        return template
                .replace("{published}", published)
                .replace("{earliest}", earliest)
                .replace("{latest}", latest);
    }

    /** 解析资源文件；坏数据要明确报错，而不是静默返回空列表。 */
    static List<LostVersion> parse(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        if (!root.has("entries") || !root.get("entries").isJsonArray()) {
            throw new IllegalStateException("失传条目资源必须包含 entries 数组");
        }
        JsonArray array = root.getAsJsonArray("entries");
        List<LostVersion> entries = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                throw new IllegalStateException("失传条目元素必须是对象");
            }
            JsonObject entry = element.getAsJsonObject();
            String id = str(entry, "id");
            String name = str(entry, "name");
            String notes = str(entry, "notes");
            LegacyEra era = LegacyEra.fromKey(str(entry, "era"));
            if (id.isBlank() || name.isBlank() || era == null) {
                throw new IllegalStateException("失传条目缺少 id / name / 合法 era：" + entry);
            }
            entries.add(new LostVersion(id, name, era, notes));
        }
        return List.copyOf(entries);
    }

    private static String str(JsonObject object, String key) {
        return object.has(key) && !object.get(key).isJsonNull() ? object.get(key).getAsString() : "";
    }

    private static volatile List<LostVersion> cache;

    private static List<LostVersion> load() {
        List<LostVersion> cached = cache;
        if (cached != null) {
            return cached;
        }
        try (InputStream in = LegacyCatalog.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("缺少失传条目资源：" + RESOURCE);
            }
            List<LostVersion> entries = parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            cache = entries;
            LOG.info("考古失传条目已加载：{} 条", entries.size());
            return entries;
        } catch (IOException e) {
            throw new IllegalStateException("读取失传条目资源失败：" + RESOURCE, e);
        }
    }

    /** 供测试读取原始文本（不经过缓存）。 */
    static String rawResource() throws IOException {
        try (InputStream in = LegacyCatalog.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IOException("缺少资源：" + RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** 供测试复位缓存。 */
    static void resetCacheForTest() {
        cache = null;
    }
}
