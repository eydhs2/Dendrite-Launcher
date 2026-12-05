package org.dendrite.core.crash;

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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 数据驱动的崩溃诊断决策树。
 *
 * <p>规则存放在 {@code crash/crash-tree-v1.json}，**改规则无需改代码**，
 * 也让规则可以被独立评审、热更新、单独回归测试。
 *
 * <p>树形结构的价值：从 root 开始逐个尝试子节点，一旦命中就**剪枝**
 * （不再尝试兄弟节点），只在该子树里继续细化。这样避免"同时报 5 个原因"，
 * 也天然形成可解释的 {@code decision_path}。
 */
public final class DecisionTree {

    private static final Logger LOG = LoggerFactory.getLogger(DecisionTree.class);

    /** 节点命中后产出的结论模板。 */
    public record FindingSpec(
            String category,
            String severity,
            String title,
            String advice,
            double confidence,
            List<String> actions,
            String relatedModCapture) {
    }

    /** 决策树节点。 */
    public record Node(String id, Condition when, FindingSpec finding, List<Node> children) {
    }

    private final String engineVersion;
    private final List<Node> roots;

    private DecisionTree(String engineVersion, List<Node> roots) {
        this.engineVersion = engineVersion;
        this.roots = List.copyOf(roots);
    }

    public String engineVersion() {
        return engineVersion;
    }

    public List<Node> roots() {
        return roots;
    }

    /** 从 classpath 资源加载。 */
    public static DecisionTree loadFromResource(String resourcePath) {
        try (InputStream in = DecisionTree.class.getClassLoader().getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IllegalStateException("找不到决策树资源：" + resourcePath);
            }
            JsonObject root = JsonParser.parseReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            return fromJson(root);
        } catch (IOException e) {
            throw new IllegalStateException("读取决策树资源失败：" + resourcePath, e);
        }
    }

    /** 从已解析的 JSON 构建。 */
    public static DecisionTree fromJson(JsonObject root) {
        String version = root.has("engineVersion") ? root.get("engineVersion").getAsString() : "unknown";
        List<Node> nodes = new ArrayList<>();
        JsonArray roots = root.has("roots") ? root.getAsJsonArray("roots") : new JsonArray();
        for (JsonElement element : roots) {
            nodes.add(parseNode(element.getAsJsonObject()));
        }
        LOG.info("崩溃决策树已加载：engineVersion={}，根节点 {} 个", version, nodes.size());
        return new DecisionTree(version, nodes);
    }

    private static Node parseNode(JsonObject json) {
        String id = required(json, "id");
        Condition when = json.has("when")
                ? parseCondition(json.getAsJsonObject("when"))
                : new Condition.Always();

        FindingSpec finding = json.has("finding")
                ? parseFinding(json.getAsJsonObject("finding"))
                : null;

        List<Node> children = new ArrayList<>();
        if (json.has("children")) {
            for (JsonElement child : json.getAsJsonArray("children")) {
                children.add(parseNode(child.getAsJsonObject()));
            }
        }
        return new Node(id, when, finding, List.copyOf(children));
    }

    private static FindingSpec parseFinding(JsonObject json) {
        List<String> actions = new ArrayList<>();
        if (json.has("actions")) {
            for (JsonElement action : json.getAsJsonArray("actions")) {
                actions.add(action.getAsString());
            }
        }
        return new FindingSpec(
                json.has("category") ? json.get("category").getAsString() : "OTHER",
                json.has("severity") ? json.get("severity").getAsString() : "WARNING",
                json.has("title") ? json.get("title").getAsString() : "未知问题",
                json.has("advice") ? json.get("advice").getAsString() : "",
                json.has("confidence") ? json.get("confidence").getAsDouble() : 0.6,
                List.copyOf(actions),
                json.has("relatedModCapture") ? json.get("relatedModCapture").getAsString() : null);
    }

    private static String required(JsonObject json, String field) {
        if (!json.has(field)) {
            throw new IllegalStateException("决策树节点缺少字段：" + field);
        }
        return json.get(field).getAsString();
    }

    /** 解析条件表达式。支持正则、包含、与/或/非、退出码、模组名匹配。 */
    static Condition parseCondition(JsonObject json) {
        if (json.has("regex")) {
            return new Condition.Regex(json.get("regex").getAsString());
        }
        if (json.has("contains")) {
            return new Condition.Contains(json.get("contains").getAsString());
        }
        if (json.has("allOf")) {
            return new Condition.AllOf(parseList(json.getAsJsonArray("allOf")));
        }
        if (json.has("anyOf")) {
            return new Condition.AnyOf(parseList(json.getAsJsonArray("anyOf")));
        }
        if (json.has("not")) {
            return new Condition.Not(parseCondition(json.getAsJsonObject("not")));
        }
        if (json.has("exitCodeIn")) {
            Set<Integer> codes = new LinkedHashSet<>();
            for (JsonElement element : json.getAsJsonArray("exitCodeIn")) {
                codes.add(element.getAsInt());
            }
            return new Condition.ExitCodeIn(codes);
        }
        if (json.has("modNameMatches")) {
            return new Condition.ModNameMatches(json.get("modNameMatches").getAsString());
        }
        if (json.has("loaderIn")) {
            return new Condition.LoaderIn(parseStringSet(json.getAsJsonArray("loaderIn")));
        }
        if (json.has("loaderNotIn")) {
            return new Condition.LoaderNotIn(parseStringSet(json.getAsJsonArray("loaderNotIn")));
        }
        if (json.has("always")) {
            return new Condition.Always();
        }
        throw new IllegalStateException("无法识别的条件表达式：" + json);
    }

    private static java.util.Set<String> parseStringSet(JsonArray array) {
        java.util.LinkedHashSet<String> values = new java.util.LinkedHashSet<>();
        for (JsonElement element : array) {
            values.add(element.getAsString());
        }
        return values;
    }

    private static List<Condition> parseList(JsonArray array) {
        List<Condition> conditions = new ArrayList<>(array.size());
        for (JsonElement element : array) {
            conditions.add(parseCondition(element.getAsJsonObject()));
        }
        return conditions;
    }

    /**
     * 把建议文案里的 {@code {groupName}} 替换成捕获组的值。
     * 缺失的占位符保留原样，便于发现规则写漏。
     */
    static String render(String template, java.util.Map<String, String> captures) {
        if (template == null || template.isEmpty() || captures.isEmpty()) {
            return template;
        }
        String result = template;
        for (var entry : captures.entrySet()) {
            result = result.replace("{" + entry.getKey() + "}", entry.getValue());
        }
        return result;
    }
}

