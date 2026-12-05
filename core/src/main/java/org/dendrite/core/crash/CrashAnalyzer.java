package org.dendrite.core.crash;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 崩溃诊断引擎 —— 纯算法模块，**不依赖 gRPC / 任何 UI**。
 *
 * <p>对外只有一个入口 {@link #analyze(CrashInput)}，无副作用、无单例状态，
 * 可以用 fixture 日志做纯单元测试。这满足了需求中"剥离 UI 层，作为独立算法模块"。
 */
public final class CrashAnalyzer {

    private static final Logger LOG = LoggerFactory.getLogger(CrashAnalyzer.class);

    /** 默认日志读取上限 8MB，超出则截断（并标记 analysis_complete=false）。 */
    public static final int DEFAULT_MAX_LOG_BYTES = 8 * 1024 * 1024;

    private static final Pattern CRASH_REPORT_HEADER =
            Pattern.compile("---- Minecraft Crash Report ----", Pattern.MULTILINE);
    private static final Pattern DESCRIPTION =
            Pattern.compile("Description:\\s*(.+)", Pattern.MULTILINE);
    private static final Pattern STACK_LINE =
            Pattern.compile("^\\s*at\\s+([\\w.$]+)\\(([^)]*)\\)", Pattern.MULTILINE);

    /**
     * 堆栈里出现频率极高但与"哪个 mod 出问题"无关的包名段，
     * 提取关键词时必须过滤掉，否则会给出满屏噪音。
     */
    private static final Set<String> KEYWORD_BLACKLIST = Set.of(
            "net", "minecraft", "java", "lang", "util", "io", "nio", "sun", "reflect",
            "jdk", "internal", "mods", "mod", "impl", "org", "com", "cn", "cc", "jp",
            "core", "config", "lib", "mc", "client", "server", "world", "entity", "item",
            "block", "gui", "render", "renderer", "texture", "model", "chunk", "level",
            "main", "api", "fabricmc", "loader", "mixin", "forge", "fml", "cpw",
            "modlauncher", "launchwrapper", "objectweb", "asm", "event", "setup",
            "light", "sound", "data", "network", "registry", "command", "resource",
            "storage", "math", "physics", "player", "inventory", "recipe", "biome",
            "blocks", "items", "entities", "clientbound", "serverbound", "proxy");

    private final DecisionTree tree;

    public CrashAnalyzer(DecisionTree tree) {
        this.tree = tree;
    }

    /** 分析输入。 */
    public record CrashInput(
            String logText,
            int exitCode,
            String minecraftVersion,
            String loader,
            String javaVersion,
            List<String> modNames,
            int maxLogBytes) {

        public CrashInput {
            modNames = modNames == null ? List.of() : List.copyOf(modNames);
            if (maxLogBytes <= 0) {
                maxLogBytes = DEFAULT_MAX_LOG_BYTES;
            }
        }

        public static CrashInput of(String logText, int exitCode) {
            return new CrashInput(logText, exitCode, "", "", "", List.of(), DEFAULT_MAX_LOG_BYTES);
        }
    }

    /** 命中证据。 */
    public record Evidence(int lineNumber, String excerpt, String pattern) {
    }

    /** 一条诊断结论。 */
    public record Finding(
            String ruleId,
            String category,
            String severity,
            String title,
            String advice,
            double confidence,
            List<Evidence> evidence,
            List<String> actions,
            List<String> relatedMods,
            List<String> decisionPath) {
    }

    /** 分析结果。 */
    public record Analysis(
            String primaryRuleId,
            List<Finding> findings,
            boolean crashed,
            boolean complete,
            List<String> keywords,
            String crashReportExcerpt,
            List<String> relatedMods,
            long elapsedMs,
            String engineVersion) {
    }

    /**
     * 执行诊断。
     *
     * @param input 崩溃上下文
     * @return 按 (severity, confidence) 降序排好的结论
     */
    public Analysis analyze(CrashInput input) {
        long startedAt = System.nanoTime();

        String rawLog = input.logText() == null ? "" : input.logText();
        boolean complete = true;
        String log = rawLog;
        if (rawLog.length() > input.maxLogBytes()) {
            // 保留尾部：崩溃原因几乎总在最后
            log = rawLog.substring(rawLog.length() - input.maxLogBytes());
            complete = false;
            LOG.info("日志超限（{} > {}），已保留尾部", rawLog.length(), input.maxLogBytes());
        }

        Condition.Context context = new Condition.Context(log, input.exitCode(), input.modNames(),
                normalizeLoader(input.loader()));
        List<Finding> findings = new ArrayList<>();

        // 逐"问题族"遍历；族内命中即剪枝，族间相互独立
        for (DecisionTree.Node root : tree.roots()) {
            visit(root, context, Map.of(), List.of(), findings, input);
        }

        if (findings.isEmpty()) {
            findings.add(unknownFinding(log));
        }

        findings.sort(Comparator
                .comparingInt((Finding f) -> severityRank(f.severity())).reversed()
                .thenComparing(Comparator.comparingDouble(Finding::confidence).reversed()));

        Set<String> related = new LinkedHashSet<>();
        findings.forEach(f -> related.addAll(f.relatedMods()));

        String primary = findings.isEmpty() ? "unknown" : findings.get(0).ruleId();

        return new Analysis(
                primary,
                List.copyOf(findings),
                input.exitCode() != 0 || !findings.isEmpty() && !"unknown".equals(primary),
                complete,
                extractKeywords(log),
                extractCrashReportExcerpt(log),
                List.copyOf(related),
                (System.nanoTime() - startedAt) / 1_000_000L,
                tree.engineVersion());
    }

    // ------------------------------------------------------------------
    //  树遍历（命中即剪枝）
    // ------------------------------------------------------------------

    private boolean visit(DecisionTree.Node node, Condition.Context context,
                          Map<String, String> inherited, List<String> parentPath,
                          List<Finding> out, CrashInput input) {

        Condition.Match match = node.when().test(context);
        if (!match.matched()) {
            return false;
        }

        List<String> path = new ArrayList<>(parentPath);
        path.add(node.id());

        Map<String, String> captures = new LinkedHashMap<>(inherited);
        captures.putAll(match.captures());

        if (node.finding() != null) {
            out.add(buildFinding(node, captures, path, context, input));
        }

        // 子节点按顺序尝试，**第一个命中即剪枝**，不再考察兄弟节点。
        for (DecisionTree.Node child : node.children()) {
            if (visit(child, context, captures, path, out, input)) {
                break;
            }
        }
        return true;
    }

    private Finding buildFinding(DecisionTree.Node node, Map<String, String> captures,
                                 List<String> path, Condition.Context context, CrashInput input) {
        DecisionTree.FindingSpec spec = node.finding();

        List<String> relatedMods = new ArrayList<>(2);
        if (spec.relatedModCapture() != null) {
            String value = captures.get(spec.relatedModCapture());
            if (value != null && !value.isBlank()) {
                relatedMods.add(value.trim());
            }
        }

        return new Finding(
                node.id(),
                spec.category(),
                spec.severity(),
                DecisionTree.render(spec.title(), captures),
                DecisionTree.render(spec.advice(), captures),
                spec.confidence(),
                List.of(evidenceOf(node, context)),
                spec.actions(),
                List.copyOf(relatedMods),
                List.copyOf(path));
    }

    /** 从日志里定位命中行，供 UI 展示"为什么这么判断"。 */
    private Evidence evidenceOf(DecisionTree.Node node, Condition.Context context) {
        if (node.when() instanceof Condition.Regex regex) {
            try {
                // 与 Condition.Regex 保持一致：不启用 DOTALL（见该类注释）
                Pattern pattern = Pattern.compile(regex.expression(),
                        Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
                Matcher matcher = pattern.matcher(context.log());
                if (matcher.find()) {
                    int start = matcher.start();
                    int lineNumber = 1;
                    for (int i = 0; i < start; i++) {
                        if (context.log().charAt(i) == '\n') {
                            lineNumber++;
                        }
                    }
                    return new Evidence(lineNumber, excerptAt(context.log(), start), regex.expression());
                }
            } catch (RuntimeException e) {
                LOG.debug("定位证据失败（不影响结论）：{}", node.id());
            }
        }
        return new Evidence(0, "", "");
    }

    private static String excerptAt(String log, int position) {
        int lineStart = log.lastIndexOf('\n', Math.max(0, position - 1)) + 1;
        int lineEnd = log.indexOf('\n', position);
        if (lineEnd < 0) {
            lineEnd = log.length();
        }
        String line = log.substring(lineStart, Math.min(lineEnd, lineStart + 400)).trim();
        return line;
    }

    private static Finding unknownFinding(String log) {
        boolean hasException = log.contains("Exception") || log.contains("Error");
        String advice = hasException
                ? "启动器没有识别出这个崩溃的具体原因。请把日志或 crash-report 发到社区求助；"
                  + "也可以先尝试「检查游戏完整性」和「禁用最近安装的模组」。"
                : "没有在日志里发现明显错误。如果游戏确实异常退出，请检查是否被系统或安全软件强制结束。";
        return new Finding("unknown", "OTHER", "WARNING", "未能定位明确原因", advice, 0.2,
                List.of(), List.of("OPEN_FOLDER", "VIEW_GUIDE"), List.of(), List.of("fallback:unknown"));
    }

    private static int severityRank(String severity) {
        return switch (severity == null ? "" : severity.toUpperCase(Locale.ROOT)) {
            case "FATAL" -> 4;
            case "ERROR" -> 3;
            case "WARNING" -> 2;
            case "INFO" -> 1;
            default -> 0;
        };
    }

    // ------------------------------------------------------------------
    //  附加信息提取
    // ------------------------------------------------------------------

    /**
     * 把 {@code LOADER_KIND_FORBRIC} 这类 proto 枚举名规范成 {@code forbric}。
     *
     * <p>决策树规则里只写短名，避免规则文件跟协议枚举名耦合。
     */
    static String normalizeLoader(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String value = raw.trim();
        if (value.startsWith("LOADER_KIND_")) {
            value = value.substring("LOADER_KIND_".length());
        }
        return value.toLowerCase(Locale.ROOT);
    }

    /**
     * 从堆栈中提取"可能是 mod 名"的关键词。
     *
     * <p>做法：解析 {@code at package.Class.method(...)}，把包名逐段切出来，
     * 过滤掉 Minecraft / Java 自身的通用段，剩下的才是可疑的第三方标识。
     */
    static List<String> extractKeywords(String log) {
        Set<String> keywords = new LinkedHashSet<>();
        Matcher matcher = STACK_LINE.matcher(log);
        while (matcher.find() && keywords.size() < 40) {
            String method = matcher.group(1);
            String[] segments = method.split("\\.");
            // 去掉类名与方法名，只看包路径
            for (int i = 0; i < segments.length - 2; i++) {
                String segment = segments[i].toLowerCase(Locale.ROOT);
                if (segment.length() < 3 || KEYWORD_BLACKLIST.contains(segment)) {
                    continue;
                }
                if (segment.matches("\\d+")) {
                    continue;
                }
                // 还原成原始大小写更易读
                keywords.add(segments[i]);
            }
        }
        return List.copyOf(keywords);
    }

    /** 抽取 crash-report 的 "Description:" 段作为摘要。 */
    static String extractCrashReportExcerpt(String log) {
        int header = -1;
        Matcher headerMatcher = CRASH_REPORT_HEADER.matcher(log);
        while (headerMatcher.find()) {
            header = headerMatcher.start(); // 取最后一次出现（真正的游戏崩溃报告）
        }
        int from = header >= 0 ? header : 0;
        Matcher description = DESCRIPTION.matcher(log);
        description.region(from, log.length());
        if (description.find()) {
            return "Description: " + description.group(1).trim();
        }
        if (header >= 0) {
            int end = Math.min(log.length(), header + 600);
            return log.substring(header, end).lines().limit(8)
                    .reduce((a, b) -> a + "\n" + b).orElse("");
        }
        return "";
    }

    /** 便于测试：把字节上限换算成字符数上限（用于非 ASCII 日志的近似估算）。 */
    static int bytesToChars(int maxBytes) {
        return Math.max(1, maxBytes / 4);
    }
}

