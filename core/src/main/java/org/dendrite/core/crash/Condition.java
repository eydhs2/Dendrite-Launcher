package org.dendrite.core.crash;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 决策树节点的触发条件。
 *
 * <p>这是一个**可组合的纯函数**集合：{@link #test} 只读取上下文、不产生副作用，
 * 命中时返回捕获组，供建议文案做 {@code {name}} 模板替换。
 *
 * <p>为什么用树而不是平铺规则：平铺式规则把所有正则都跑一遍、命中就全部返回，
 * 容易同时报出 5 个互相矛盾的原因。这里改为树形结构，命中即剪枝（见
 * {@link DecisionTree}），并携带置信度与决策路径。
 */
public sealed interface Condition {

    /** 求值上下文。 */
    record Context(String log, int exitCode, List<String> modNames, String loader) {

        public Context {
            log = log == null ? "" : log;
            modNames = modNames == null ? List.of() : List.copyOf(modNames);
            loader = loader == null ? "" : loader.toLowerCase(Locale.ROOT);
        }

        /** 兼容旧用法：不带加载器信息。 */
        public Context(String log, int exitCode, List<String> modNames) {
            this(log, exitCode, modNames, "");
        }

        String logLower() {
            return log.toLowerCase(Locale.ROOT);
        }
    }

    /** 求值结果：是否命中 + 捕获组。 */
    record Match(boolean matched, Map<String, String> captures) {

        public static Match no() {
            return new Match(false, Map.of());
        }

        public static Match yes(Map<String, String> captures) {
            return new Match(true, Map.copyOf(captures));
        }
    }

    Match test(Context context);

    // ------------------------------------------------------------------

    /** 恒真：用于根节点的兜底分支。 */
    record Always() implements Condition {
        @Override
        public Match test(Context context) {
            return Match.yes(Map.of());
        }
    }

    /** 大小写不敏感的包含判断。 */
    record Contains(String needle) implements Condition {
        @Override
        public Match test(Context context) {
            if (needle == null || needle.isEmpty()) {
                return Match.no();
            }
            return context.logLower().contains(needle.toLowerCase(Locale.ROOT))
                    ? Match.yes(Map.of())
                    : Match.no();
        }
    }

    /** 正则匹配。支持命名捕获组 {@code (?<name>...)}。 */
    record Regex(String expression) implements Condition {

        private static final Pattern NAMED = Pattern.compile("\\(\\?<([a-zA-Z][a-zA-Z0-9]*)>");

        /**
         * 刻意**不启用 {@link Pattern#DOTALL}**。
         *
         * <p>曾踩过的坑：开启 DOTALL 后 {@code (?<dest>.*)} 会贪婪匹配到日志末尾，
         * 把整段堆栈都塞进捕获组，导致建议文案里出现几十行 "at net.fabricmc..."。
         * 关闭 DOTALL 后 {@code .} 不跨行，单行规则自然停在行尾；
         * 确实需要跨行匹配的规则显式写 {@code [\s\S]{0,300}}。
         */
        @Override
        public Match test(Context context) {
            Pattern pattern;
            try {
                pattern = Pattern.compile(expression,
                        Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
            } catch (PatternSyntaxException e) {
                // 规则写错不应让整个分析崩掉
                return Match.no();
            }
            Matcher matcher = pattern.matcher(context.log());
            if (!matcher.find()) {
                return Match.no();
            }
            Map<String, String> captures = new LinkedHashMap<>();
            for (int i = 1; i <= matcher.groupCount(); i++) {
                String value = matcher.group(i);
                if (value != null) {
                    captures.put("g" + i, value);
                }
            }
            Matcher named = NAMED.matcher(expression);
            while (named.find()) {
                String name = named.group(1);
                try {
                    String value = matcher.group(name);
                    if (value != null) {
                        captures.put(name, value);
                    }
                } catch (IllegalArgumentException ignored) {
                    // 该命名组不在本次匹配路径上
                }
            }
            return Match.yes(captures);
        }
    }

    /** 全部命中（捕获组合并，后者覆盖前者）。 */
    record AllOf(List<Condition> conditions) implements Condition {
        @Override
        public Match test(Context context) {
            Map<String, String> merged = new LinkedHashMap<>();
            for (Condition condition : conditions) {
                Match match = condition.test(context);
                if (!match.matched()) {
                    return Match.no();
                }
                merged.putAll(match.captures());
            }
            return Match.yes(merged);
        }
    }

    /** 任一命中（返回首个命中的捕获组）。 */
    record AnyOf(List<Condition> conditions) implements Condition {
        @Override
        public Match test(Context context) {
            for (Condition condition : conditions) {
                Match match = condition.test(context);
                if (match.matched()) {
                    return match;
                }
            }
            return Match.no();
        }
    }

    /** 取反。捕获组不透传。 */
    record Not(Condition condition) implements Condition {
        @Override
        public Match test(Context context) {
            return condition.test(context).matched() ? Match.no() : Match.yes(Map.of());
        }
    }

    /** 退出码白名单。 */
    record ExitCodeIn(Set<Integer> codes) implements Condition {
        @Override
        public Match test(Context context) {
            return codes.contains(context.exitCode()) ? Match.yes(Map.of()) : Match.no();
        }
    }

    /** 已安装模组名中是否存在匹配项。 */
    record ModNameMatches(String expression) implements Condition {
        @Override
        public Match test(Context context) {
            Pattern pattern;
            try {
                pattern = Pattern.compile(expression, Pattern.CASE_INSENSITIVE);
            } catch (PatternSyntaxException e) {
                return Match.no();
            }
            for (String mod : context.modNames()) {
                if (mod != null && pattern.matcher(mod).find()) {
                    return Match.yes(Map.of("mod", mod));
                }
            }
            return Match.no();
        }
    }

    /**
     * 按加载器分流。
     *
     * <p>有些加载器有**独有的**失败模式：Forbric 会放宽 mixin 的 required 约束、
     * Morrow 依赖 Java 21 的 Panama FFI。同一段日志在不同加载器下含义完全不同，
     * 因此规则必须能按加载器限定。
     *
     * <p>匹配值是不带 {@code LOADER_KIND_} 前缀的小写名（如 {@code forbric}）。
     */
    record LoaderIn(Set<String> loaders) implements Condition {
        @Override
        public Match test(Context context) {
            if (loaders == null || loaders.isEmpty()) {
                return Match.yes(Map.of());
            }
            String current = context.loader();
            if (current.isEmpty()) {
                return Match.no();
            }
            for (String candidate : loaders) {
                if (candidate != null && candidate.equalsIgnoreCase(current)) {
                    return Match.yes(Map.of("loader", current));
                }
            }
            return Match.no();
        }
    }

    /** 加载器不在集合内（例如"非 Forbric 才按普通 mixin 失败处理"）。 */
    record LoaderNotIn(Set<String> loaders) implements Condition {
        @Override
        public Match test(Context context) {
            if (loaders == null || loaders.isEmpty() || context.loader().isEmpty()) {
                return Match.yes(Map.of());
            }
            for (String candidate : loaders) {
                if (candidate != null && candidate.equalsIgnoreCase(context.loader())) {
                    return Match.no();
                }
            }
            return Match.yes(Map.of());
        }
    }
}

