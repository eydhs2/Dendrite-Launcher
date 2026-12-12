package org.dendrite.core.launch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Minecraft 版本 JSON 里的 {@code rules} 判定。
 *
 * <p>库依赖与启动参数都可能带 {@code rules}，用来表达"只在某个系统/架构上启用"。
 * 规则语义：从空结论（默认**不允许**）开始，按顺序应用
 * {@code allow}/{@code disallow}；某条规则命中则把结论改写为该规则的 action。
 * 这与官方启动器的行为一致。
 */
public final class OsRules {

    private static final String OS_NAME = normalizeOsName();
    private static final String OS_ARCH = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);

    /** 当前平台默认支持的 feature 集合（demo 模式不开）。 */
    private static final Set<String> FEATURES = Set.of();

    private OsRules() {
    }

    private static String normalizeOsName() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return "windows";
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return "osx";
        }
        return "linux";
    }

    public static String currentOsName() {
        return OS_NAME;
    }

    /**
     * 新版（2026）版本 JSON 把 x64 与 arm64 的 natives 都标成 {@code allow/windows}
     * （不带 arch 规则），所以 {@link #isAllowed(JsonObject)} 会在 x64 机器上同时放行
     * {@code natives-windows} 与 {@code natives-windows-arm64}。必须在 rules 之外再按
     * 库坐标里的 classifier 架构后缀过滤一次，否则会去下载本机用不到的 arm64 原生库
     * （该 artifact 在镜像/官方往往不存在，表现为「所有候选源均下载失败」）。
     *
     * @param libraryName 库坐标，可能带 classifier，如
     *                    {@code org.lwjgl:lwjgl:3.4.3:natives-windows-arm64}
     * @return true 表示该库与当前 JVM 架构兼容
     */
    public static boolean archCompatible(String libraryName) {
        if (libraryName == null || libraryName.isBlank()) {
            return true;
        }
        String lower = libraryName.toLowerCase(Locale.ROOT);
        boolean isArm64 = OS_ARCH.contains("aarch64") || OS_ARCH.contains("arm64");
        boolean is64Bit = isArm64 || OS_ARCH.contains("64");

        // 只处理 natives 族；普通库（无 classifier）始终兼容
        boolean natives = lower.contains(":natives-") || lower.contains("-natives-");
        if (!natives) {
            return true;
        }
        if (lower.contains("arm64")) {
            return isArm64;
        }
        // 32 位专用分类器（natives-windows-x86，注意排除 x86_64）
        if (lower.contains("-x86") && !lower.contains("x86_64")) {
            return !is64Bit;
        }
        // 无架构后缀的 natives（natives-windows / natives-linux / natives-macos）默认 64 位
        return is64Bit;
    }

    /**
     * 判断带 {@code rules} 的元素在当前平台是否启用。
     *
     * @param element 含可选 {@code rules} 字段的 JSON 对象
     * @return true 表示应当启用
     */
    public static boolean isAllowed(JsonObject element) {
        if (element == null || !element.has("rules")) {
            return true; // 无规则即始终启用
        }
        return isAllowed(element.getAsJsonArray("rules"));
    }

    /** 同 {@link #isAllowed(JsonObject)}，直接对规则数组求值。 */
    public static boolean isAllowed(JsonArray rules) {
        boolean allowed = false;
        for (JsonElement ruleElement : rules) {
            JsonObject rule = ruleElement.getAsJsonObject();
            if (!matches(rule)) {
                continue;
            }
            String action = rule.has("action") ? rule.get("action").getAsString() : "allow";
            allowed = "allow".equals(action);
        }
        return allowed;
    }

    /** 单条规则是否命中当前环境。 */
    private static boolean matches(JsonObject rule) {
        if (!rule.has("os") && !rule.has("features")) {
            return true; // 无条件的 allow/disallow
        }

        if (rule.has("os")) {
            JsonObject os = rule.getAsJsonObject("os");
            if (os.has("name") && !os.get("name").getAsString().equalsIgnoreCase(OS_NAME)) {
                return false;
            }
            if (os.has("arch")) {
                String expected = os.get("arch").getAsString().toLowerCase(Locale.ROOT);
                if (expected.equals("x86")) {
                    // 官方用 x86 表示 32 位
                    if (OS_ARCH.contains("64")) {
                        return false;
                    }
                } else if (!OS_ARCH.contains(expected)) {
                    return false;
                }
            }
            if (os.has("version")) {
                // 形如 "^10\\." 的正则，仅 Windows 有意义
                String pattern = os.get("version").getAsString();
                String osVersion = System.getProperty("os.version", "");
                try {
                    if (!osVersion.matches(pattern)) {
                        return false;
                    }
                } catch (RuntimeException e) {
                    // 正则写法异常时按命中处理，避免误删依赖
                }
            }
        }

        if (rule.has("features")) {
            for (Map.Entry<String, JsonElement> entry : rule.getAsJsonObject("features").entrySet()) {
                boolean required = entry.getValue().getAsBoolean();
                if (required != FEATURES.contains(entry.getKey())) {
                    return false;
                }
            }
        }
        return true;
    }
}
