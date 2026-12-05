package org.dendrite.core.content;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 本地模组检查：读每个 jar 的元数据，回答"这个实例为什么起不来"。
 *
 * <p>为什么值得单独做：玩家九成的"游戏闪退/卡在加载"是**模组层**的问题——
 * 缺前置、同一个模组装了两份、把 Fabric 模组丢进 Forge 实例。这些都能从 jar 元数据里直接
 * 读出来，比事后看崩溃栈省事得多。
 *
 * <p>元数据读取（三种主流格式，全部只读不执行 jar）：
 * <ul>
 *   <li>Fabric / Quilt：{@code fabric.mod.json}（{@code id} / {@code name} / {@code version} /
 *       {@code depends}）</li>
 *   <li>Forge 1.13+：{@code META-INF/mods.toml}（{@code modId} / {@code displayName} /
 *       {@code version} / {@code [[dependencies.x]] modId + mandatory}）</li>
 *   <li>NeoForge：{@code META-INF/neoforge.mods.toml}（同 toml 结构）</li>
 * </ul>
 *
 * <p>这里**刻意不解析版本范围**：不同加载器的范围语法（Maven / SemVer / 自定义）互不兼容，
 * 半吊子实现只会给出误报。所以只在"依赖的 modId 完全不存在"时报告缺前置，
 * 并把声明的范围原样展示给用户判断。
 */
public final class ModScanner {

    private static final Logger LOG = LoggerFactory.getLogger(ModScanner.class);

    /** 元数据里的加载器类型。 */
    public enum LoaderFormat {
        FABRIC,
        QUILT,
        FORGE,
        NEOFORGE,
        UNKNOWN
    }

    /** 一个 jar 解析出的模组信息。 */
    public record ScannedMod(
            String fileName,
            String modId,
            String name,
            String version,
            LoaderFormat format,
            long sizeBytes,
            /** modId → 声明的版本范围（可能为空串）。 */
            Map<String, String> dependencies,
            /** 必需依赖的 modId（Forge 看 mandatory，Fabric 看 depends 全算必需）。 */
            Set<String> requiredDependencies,
            /** 该 jar 是否可读（坏包 / 不是模组时为 false，原因在 issue 里）。 */
            boolean recognised) {
    }

    /** 检查发现。 */
    public record Issue(Severity severity, Kind kind, String title, String detail,
                        List<String> files) {

        public enum Severity {
            /** 一定会导致启动失败。 */
            FATAL,
            /** 很可能有问题，需要用户判断。 */
            WARNING,
            /** 只是提示。 */
            INFO
        }

        public enum Kind {
            MISSING_DEPENDENCY,
            DUPLICATE_MOD,
            LOADER_MISMATCH,
            UNREADABLE_JAR,
            NO_MODS
        }
    }

    /** 检查结果。 */
    public record Report(
            int jarCount,
            int recognisedMods,
            List<ScannedMod> mods,
            List<Issue> issues,
            long elapsedMs) {

        public boolean hasFatal() {
            return issues.stream().anyMatch(issue -> issue.severity() == Issue.Severity.FATAL);
        }
    }

    private ModScanner() {
    }

    /**
     * 扫描一个 mods 目录。
     *
     * @param modsDir   实例的 {@code mods/} 目录（不存在视为 0 个模组）
     * @param expected  该实例声明的加载器（{@code fabric}/{@code quilt}/{@code forge}/{@code neoforge}）；
     *                  传空表示不检查加载器是否匹配
     */
    public static Report scan(Path modsDir, String expected) {
        long startedAt = System.nanoTime();
        List<ScannedMod> mods = new ArrayList<>();
        List<Issue> issues = new ArrayList<>();

        List<Path> jars = listJars(modsDir);
        if (jars.isEmpty()) {
            issues.add(new Issue(Issue.Severity.INFO, Issue.Kind.NO_MODS,
                    "mods 目录里没有模组",
                    modsDir == null ? "实例没有配置 mods 目录"
                            : "目录不存在或没有 .jar：" + modsDir,
                    List.of()));
            return new Report(0, 0, List.of(), List.copyOf(issues), elapsedMs(startedAt));
        }

        for (Path jar : jars) {
            ScannedMod mod = read(jar, issues);
            if (mod != null) {
                mods.add(mod);
            }
        }

        int recognised = (int) mods.stream().filter(ScannedMod::recognised).count();
        checkMissingDependencies(mods, issues);
        checkDuplicates(mods, issues);
        checkLoaderMismatch(mods, expected, issues);

        // 严重的排前面，方便界面直接按顺序展示
        issues.sort(Comparator.comparingInt(issue -> switch (issue.severity()) {
            case FATAL -> 0;
            case WARNING -> 1;
            case INFO -> 2;
        }));
        LOG.info("模组检查完成：{} 个 jar，{} 个可识别，{} 条发现", jars.size(), recognised,
                issues.size());
        return new Report(jars.size(), recognised, List.copyOf(mods), List.copyOf(issues),
                elapsedMs(startedAt));
    }

    // ------------------------------------------------------------------
    //  读元数据
    // ------------------------------------------------------------------

    private static List<Path> listJars(Path modsDir) {
        if (modsDir == null || !Files.isDirectory(modsDir)) {
            return List.of();
        }
        try (var stream = Files.list(modsDir)) {
            return stream.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().toLowerCase(Locale.ROOT)
                            .endsWith(".jar"))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            LOG.warn("读取 mods 目录失败：{}（{}）", modsDir, e.toString());
            return List.of();
        }
    }

    private static ScannedMod read(Path jar, List<Issue> issues) {
        long size;
        try {
            size = Files.size(jar);
        } catch (IOException e) {
            size = 0;
        }
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry fabricEntry = zip.getEntry("fabric.mod.json");
            if (fabricEntry != null) {
                String json = readEntry(zip, fabricEntry);
                ScannedMod mod = parseFabricJson(json, jar, size,
                        json.contains("\"quilt_loader\"") ? LoaderFormat.QUILT : LoaderFormat.FABRIC);
                if (mod != null) {
                    return mod;
                }
            }
            ZipEntry neoEntry = zip.getEntry("META-INF/neoforge.mods.toml");
            if (neoEntry != null) {
                ScannedMod mod = parseToml(readEntry(zip, neoEntry), jar, size,
                        LoaderFormat.NEOFORGE);
                if (mod != null) {
                    return mod;
                }
            }
            ZipEntry forgeEntry = zip.getEntry("META-INF/mods.toml");
            if (forgeEntry != null) {
                ScannedMod mod = parseToml(readEntry(zip, forgeEntry), jar, size, LoaderFormat.FORGE);
                if (mod != null) {
                    return mod;
                }
            }
            issues.add(new Issue(Issue.Severity.WARNING, Issue.Kind.UNREADABLE_JAR,
                    "不是可识别的模组",
                    "jar 里没有 fabric.mod.json / mods.toml / neoforge.mods.toml，"
                            + "可能是核心库、材质包，或者根本不是模组。",
                    List.of(jar.getFileName().toString())));
            return new ScannedMod(jar.getFileName().toString(), "", jar.getFileName().toString(),
                    "", LoaderFormat.UNKNOWN, size, Map.of(), Set.of(), false);
        } catch (IOException | RuntimeException e) {
            issues.add(new Issue(Issue.Severity.WARNING, Issue.Kind.UNREADABLE_JAR,
                    "jar 无法打开",
                    "读取失败：" + e.getClass().getSimpleName()
                            + "。文件可能下载不完整或已损坏。",
                    List.of(jar.getFileName().toString())));
            return new ScannedMod(jar.getFileName().toString(), "", jar.getFileName().toString(),
                    "", LoaderFormat.UNKNOWN, size, Map.of(), Set.of(), false);
        }
    }

    private static String readEntry(ZipFile zip, ZipEntry entry) throws IOException {
        try (InputStream in = zip.getInputStream(entry)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** 解析 {@code fabric.mod.json}。 */
    static ScannedMod parseFabricJson(String json, Path jar, long size, LoaderFormat format) {
        try {
            var root = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            String id = stringOf(root, "id");
            if (id.isBlank()) {
                return null;
            }
            String name = stringOf(root, "name");
            String version = stringOf(root, "version");
            Map<String, String> dependencies = new LinkedHashMap<>();
            Set<String> required = new LinkedHashSet<>();
            if (root.has("depends") && root.get("depends").isJsonObject()) {
                for (var entry : root.getAsJsonObject("depends").entrySet()) {
                    String range = entry.getValue().isJsonPrimitive()
                            ? entry.getValue().getAsString() : "";
                    dependencies.put(entry.getKey(), range);
                    // fabric.mod.json 的 depends 默认全部是必需；"minecraft"/"java" 不是模组，跳过
                    if (!isPlatformDependency(entry.getKey())) {
                        required.add(entry.getKey());
                    }
                }
            }
            return new ScannedMod(jar.getFileName().toString(), id,
                    name.isBlank() ? id : name, version, format, size,
                    Map.copyOf(dependencies), Set.copyOf(required), true);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * 解析 Forge / NeoForge 的 {@code mods.toml}。
     *
     * <p>只做**够用的** TOML 解析：顶层 {@code modId} / {@code displayName} / {@code version}
     * 与 {@code [[dependencies.<modid>]]} 段里的 {@code modId} / {@code mandatory}。
     * 完整 TOML 语法（内联表、多行数组、转义）这里不需要，也不该为了它引一个解析库。
     */
    static ScannedMod parseToml(String toml, Path jar, long size, LoaderFormat format) {
        String modId = "";
        String displayName = "";
        String version = "";
        Map<String, String> dependencies = new LinkedHashMap<>();
        Set<String> required = new LinkedHashSet<>();

        boolean inDependencies = false;
        String currentDepId = "";
        boolean currentMandatory = true;

        for (String rawLine : toml.split("\\R")) {
            String line = stripComment(rawLine).trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("[") ) {
                boolean isDependencySection = line.replace(" ", "")
                        .toLowerCase(Locale.ROOT).startsWith("[[dependencies");
                if (isDependencySection && !currentDepId.isEmpty()) {
                    recordDependency(dependencies, required, currentDepId, currentMandatory);
                }
                inDependencies = isDependencySection;
                currentDepId = "";
                currentMandatory = true;
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = line.substring(0, eq).trim();
            String value = unquote(line.substring(eq + 1).trim());
            if (inDependencies) {
                if ("modId".equalsIgnoreCase(key)) {
                    currentDepId = value;
                } else if ("mandatory".equalsIgnoreCase(key)) {
                    currentMandatory = Boolean.parseBoolean(value);
                }
                continue;
            }
            switch (key.toLowerCase(Locale.ROOT)) {
                case "modid" -> modId = value;
                case "displayname" -> displayName = value;
                case "version" -> version = value;
                default -> {
                    // 其它键与检查无关
                }
            }
        }
        if (!inDependencies && !currentDepId.isEmpty()) {
            recordDependency(dependencies, required, currentDepId, currentMandatory);
        }
        if (modId.isBlank()) {
            return null;
        }
        return new ScannedMod(jar.getFileName().toString(), modId,
                displayName.isBlank() ? modId : displayName, version, format, size,
                Map.copyOf(dependencies), Set.copyOf(required), true);
    }

    private static void recordDependency(Map<String, String> dependencies, Set<String> required,
                                         String modId, boolean mandatory) {
        if (modId.isBlank() || isPlatformDependency(modId)) {
            return;
        }
        dependencies.putIfAbsent(modId, "");
        if (mandatory) {
            required.add(modId);
        }
    }

    private static boolean isPlatformDependency(String modId) {
        String lower = modId == null ? "" : modId.toLowerCase(Locale.ROOT);
        return lower.equals("minecraft") || lower.equals("java") || lower.equals("forge")
                || lower.equals("neoforge") || lower.equals("fabricloader")
                || lower.equals("fabric-loader") || lower.equals("quilt_loader")
                || lower.equals("quilt-loader") || lower.equals("melanxlib");
    }

    private static String stripComment(String line) {
        int hash = line.indexOf('#');
        return hash < 0 ? line : line.substring(0, hash);
    }

    private static String unquote(String value) {
        String trimmed = value.trim();
        if (trimmed.length() >= 2 && (trimmed.startsWith("\"") && trimmed.endsWith("\"")
                || trimmed.startsWith("'") && trimmed.endsWith("'"))) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String stringOf(com.google.gson.JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive()
                ? object.get(key).getAsString() : "";
    }

    // ------------------------------------------------------------------
    //  三类检查
    // ------------------------------------------------------------------

    private static void checkMissingDependencies(List<ScannedMod> mods, List<Issue> issues) {
        Set<String> present = new LinkedHashSet<>();
        for (ScannedMod mod : mods) {
            if (mod.recognised()) {
                present.add(mod.modId());
            }
        }
        for (ScannedMod mod : mods) {
            List<String> missing = mod.requiredDependencies().stream()
                    .filter(dependency -> !present.contains(dependency))
                    .sorted()
                    .toList();
            if (missing.isEmpty()) {
                continue;
            }
            issues.add(new Issue(Issue.Severity.FATAL, Issue.Kind.MISSING_DEPENDENCY,
                    "缺前置模组：" + String.join("、", missing),
                    "「" + mod.name() + "」（" + mod.fileName() + "）声明需要这些模组，"
                            + "但 mods 目录里没有。装上前置再启动，否则加载器会直接拒绝加载。",
                    List.of(mod.fileName())));
        }
    }

    private static void checkDuplicates(List<ScannedMod> mods, List<Issue> issues) {
        Map<String, List<ScannedMod>> byId = new HashMap<>();
        for (ScannedMod mod : mods) {
            if (mod.recognised()) {
                byId.computeIfAbsent(mod.modId(), key -> new ArrayList<>()).add(mod);
            }
        }
        byId.entrySet().stream()
                .filter(entry -> entry.getValue().size() > 1)
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    List<ScannedMod> same = entry.getValue();
                    List<String> files = same.stream().map(ScannedMod::fileName).toList();
                    Set<String> versions = new LinkedHashSet<>();
                    same.forEach(mod -> versions.add(mod.version().isBlank() ? "未知" : mod.version()));
                    issues.add(new Issue(Issue.Severity.WARNING, Issue.Kind.DUPLICATE_MOD,
                            "同一个模组装了多份：" + entry.getKey(),
                            "版本：" + String.join(" / ", versions)
                                    + "。多数加载器会因此崩溃或只加载其中一份（哪个不确定），"
                                    + "建议只留一个。",
                            files));
                });
    }

    private static void checkLoaderMismatch(List<ScannedMod> mods, String expected,
                                            List<Issue> issues) {
        if (expected == null || expected.isBlank()) {
            return;
        }
        String normalized = expected.trim().toLowerCase(Locale.ROOT);
        boolean wantsFabricFamily = normalized.equals("fabric") || normalized.equals("quilt");
        boolean wantsForgeFamily = normalized.equals("forge") || normalized.equals("neoforge");
        if (!wantsFabricFamily && !wantsForgeFamily) {
            return;
        }
        List<String> mismatched = new ArrayList<>();
        for (ScannedMod mod : mods) {
            if (!mod.recognised()) {
                continue;
            }
            boolean fabricFamily = mod.format() == LoaderFormat.FABRIC
                    || mod.format() == LoaderFormat.QUILT;
            boolean forgeFamily = mod.format() == LoaderFormat.FORGE
                    || mod.format() == LoaderFormat.NEOFORGE;
            if ((wantsFabricFamily && forgeFamily) || (wantsForgeFamily && fabricFamily)) {
                mismatched.add(mod.fileName() + "（" + formatLabel(mod.format()) + "）");
            }
        }
        if (mismatched.isEmpty()) {
            return;
        }
        mismatched.sort(String::compareTo);
        issues.add(new Issue(Issue.Severity.FATAL, Issue.Kind.LOADER_MISMATCH,
                mismatched.size() + " 个模组的加载器类型和实例不一致",
                "实例是 " + expected + "，但这些 jar 是另一种加载器的格式："
                        + String.join("、", mismatched)
                        + "。跨加载器（Fabric 模组放进 Forge 实例这类）一定加载失败，请删除或换对应版本。",
                mismatched.stream().map(entry -> entry.substring(0, entry.indexOf('（'))).toList()));
    }

    static String formatLabel(LoaderFormat format) {
        return switch (format) {
            case FABRIC -> "Fabric";
            case QUILT -> "Quilt";
            case FORGE -> "Forge";
            case NEOFORGE -> "NeoForge";
            case UNKNOWN -> "未知";
        };
    }

    private static long elapsedMs(long startedAtNanos) {
        return (System.nanoTime() - startedAtNanos) / 1_000_000L;
    }
}
