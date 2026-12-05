package org.dendrite.core.crash;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 特殊加载器（Forbric / Morrow）的决策树规则测试。
 *
 * <p>这两个加载器的失败语义与普通加载器不同：
 * <ul>
 *   <li>Forbric 放宽 mixin 的 required 约束，因此同样的 mixin 报错含义不同；</li>
 *   <li>Forbric 把 NeoForge 版 Sodium 缺 Fabric API 列为已知 bug；</li>
 *   <li>Morrow 依赖 Java 21 的 Panama FFM，且会隔离单个 mod 的 Rust panic。</li>
 * </ul>
 * 所以规则必须能按加载器分流。
 */
class LoaderSpecificCrashRulesTest {

    private static final DecisionTree TREE = DecisionTree.loadFromResource("crash/crash-tree-v1.json");
    private static final CrashAnalyzer ANALYZER = new CrashAnalyzer(TREE);

    private static CrashAnalyzer.Analysis analyze(String log, String loader) {
        return ANALYZER.analyze(new CrashAnalyzer.CrashInput(
                log, 1, "1.20.1", loader, "21", List.of(), CrashAnalyzer.DEFAULT_MAX_LOG_BYTES));
    }

    private static String primary(String log, String loader) {
        return analyze(log, loader).primaryRuleId();
    }

    // ------------------------------------------------------------------
    //  加载器名规范化
    // ------------------------------------------------------------------

    @Test
    void normalizesProtoEnumNames() {
        assertEquals("forbric", CrashAnalyzer.normalizeLoader("LOADER_KIND_FORBRIC"));
        assertEquals("morrow", CrashAnalyzer.normalizeLoader("morrow"));
        assertEquals("fabric", CrashAnalyzer.normalizeLoader("Loader_Kind_Fabric".toUpperCase()));
        assertEquals("", CrashAnalyzer.normalizeLoader(null));
        assertEquals("", CrashAnalyzer.normalizeLoader("  "));
    }

    // ------------------------------------------------------------------
    //  Forbric
    // ------------------------------------------------------------------

    @Test
    void forbricSodiumWithoutFabricApi() {
        String log = """
                [main/ERROR] Forbric kernel loading mods (fabric/forge/neoforge, single mods dir)
                [main/ERROR] Caught exception from sodium (sodium)
                java.lang.NoSuchMethodError: net.caffeinemc.mods.sodium.api.SodiumApi
                \tat net.caffeinemc.mods.sodium.client.SodiumClientMod.onInitialize(SodiumClientMod.java:41)
                Caused by: java.lang.ClassNotFoundException: net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents
                """;
        assertEquals("forbric-sodium-without-fabric-api", primary(log, "forbric"));
    }

    @Test
    void forbricCrashAnalysisHint() {
        String log = """
                [main/ERROR] Game crashed.
                Forbric wrote suspect mods to .forbric-kernel/crash-analysis.txt
                """;
        assertEquals("forbric-crash-analysis-available", primary(log, "forbric"));
    }

    @Test
    void forbricMixinFailureIsNotTheGenericRule() {
        // 注意：样本里不能出现 sodium —— 那会先命中更具体的 Sodium 规则（0.95）
        String log = """
                org.spongepowered.asm.mixin.throwables.MixinApplyError: Mixin apply failed
                Critical injection failure: Redirector in examplemod.mixins.json:entity failed injection check
                """;
        // Forbric 下应命中它自己的规则
        assertEquals("forbric-mixin-require", primary(log, "forbric"),
                "实际 findings=" + analyze(log, "forbric").findings().stream()
                        .map(CrashAnalyzer.Finding::ruleId).toList());

        // 同样的日志在 Fabric 下应命中通用 mixin 规则
        String generic = primary(log, "fabric");
        assertTrue(generic.startsWith("mixin-"),
                "普通加载器下应走通用 mixin 规则，实际=" + generic);
        assertFalse("forbric-mixin-require".equals(generic));
    }

    // ------------------------------------------------------------------
    //  Morrow
    // ------------------------------------------------------------------

    @Test
    void morrowRequiresJava21() {
        String log = """
                [main/ERROR] Morrow agent failed to initialize
                java.lang.UnsupportedClassVersionError: dev/morrow/runtime/Bridge
                has been compiled by a more recent version of the Java Runtime (class file version 65.0)
                Caused by: java.lang.NoClassDefFoundError: java/lang/foreign/MemorySegment
                """;
        assertEquals("morrow-java-too-old", primary(log, "morrow"));
    }

    @Test
    void morrowPanicIsQuarantined() {
        String log = """
                [main/WARN] loading .mor package example-mod-windows-x86_64.mor
                thread 'mod-worker' panicked at src/lib.rs:42:9:
                attempt to divide by zero
                [main/WARN] Morrow quarantined mod due to panic
                """;
        String rule = primary(log, "morrow");
        assertEquals("morrow-mod-panic", rule);
    }

    @Test
    void morrowNativeAccessWarning() {
        String log = """
                [main/WARN] Morrow native bridge starting
                WARNING: A restricted method in java.lang.foreign.Linker has been called
                Consider passing --enable-native-access=ALL-UNNAMED
                """;
        assertEquals("morrow-native-access", primary(log, "morrow"),
                "实际 findings=" + analyze(log, "morrow").findings().stream()
                        .map(CrashAnalyzer.Finding::ruleId).toList());
    }

    // ------------------------------------------------------------------
    //  条件系统
    // ------------------------------------------------------------------

    @Test
    void loaderConditions() {
        Condition.Context forbric = new Condition.Context("log", 1, List.of(), "forbric");
        Condition.Context empty = new Condition.Context("log", 1, List.of());

        assertTrue(new Condition.LoaderIn(Set.of("forbric", "morrow")).test(forbric).matched());
        assertFalse(new Condition.LoaderIn(Set.of("fabric")).test(forbric).matched());
        assertFalse(new Condition.LoaderIn(Set.of("fabric")).test(empty).matched(),
                "未知加载器不应命中任何 LoaderIn");

        assertFalse(new Condition.LoaderNotIn(Set.of("forbric")).test(forbric).matched());
        assertTrue(new Condition.LoaderNotIn(Set.of("forbric")).test(empty).matched(),
                "没有加载器信息时应视为「不在任何集合内」");
        assertTrue(new Condition.LoaderIn(Set.of()).test(empty).matched(),
                "空集合表示不限定加载器");
    }

    @Test
    void newRulesAreRegistered() {
        Set<String> ids = TREE.roots().stream()
                .map(DecisionTree.Node::id)
                .collect(java.util.stream.Collectors.toSet());

        for (String rule : new String[]{
                "forbric-sodium-without-fabric-api",
                "forbric-crash-analysis-available",
                "forbric-mixin-require",
                "forbric-cross-loader-bridge",
                "morrow-java-too-old",
                "morrow-native-access",
                "morrow-mod-panic",
                "morrow-wrong-platform-package"}) {
            assertTrue(ids.contains(rule), "决策树应包含规则：" + rule);
        }
    }

    @Test
    void loaderSpecificRulesDoNotFireOnOtherLoaders() {
        String log = "java.lang.OutOfMemoryError: Java heap space";
        // 与加载器无关的问题，在任何加载器下都应是同一个结论
        assertEquals("out-of-memory", primary(log, "forbric"));
        assertEquals("out-of-memory", primary(log, "morrow"));
        assertEquals("out-of-memory", primary(log, "fabric"));
    }
}


