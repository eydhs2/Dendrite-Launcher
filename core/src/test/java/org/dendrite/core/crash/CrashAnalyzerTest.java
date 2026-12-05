package org.dendrite.core.crash;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 崩溃诊断引擎的单元测试。
 *
 * <p>这些测试只依赖 {@link CrashAnalyzer} 与规则 JSON，**不碰 gRPC、不碰 UI、不碰网络**——
 * 这正是"把诊断剥离为独立算法模块"的直接收益。
 */
class CrashAnalyzerTest {

    private static final DecisionTree TREE = DecisionTree.loadFromResource("crash/crash-tree-v1.json");
    private static final CrashAnalyzer ANALYZER = new CrashAnalyzer(TREE);

    // ------------------------------------------------------------------
    //  真实崩溃样本
    // ------------------------------------------------------------------

    private static final String JAVA_TOO_OLD = """
            java.lang.UnsupportedClassVersionError: net/fabricmc/loader/impl/launch/knot/KnotClient \
            has been compiled by a more recent version of the Java Runtime (class file version 61.0), \
            this version of the Java Runtime only recognizes class file versions up to 52.0
            \tat java.lang.ClassLoader.defineClass1(Native Method)
            \tat java.lang.ClassLoader.defineClass(ClassLoader.java:756)
            """;

    private static final String MOD_MISSING_DEP = """
            net.fabricmc.loader.impl.discovery.ModResolutionException: Could not find required mod: \
            sodium requires fabric-api
            \tat net.fabricmc.loader.impl.discovery.ModDiscoverer.lookupProvides(ModDiscoverer.java:312)
            \tat net.fabricmc.loader.impl.discovery.ModDiscoverer.discoverMods(ModDiscoverer.java:158)
            \tat net.fabricmc.loader.impl.FabricLoaderImpl.load(FabricLoaderImpl.java:184)
            """;

    private static final String OUT_OF_MEMORY = """
            java.lang.OutOfMemoryError: Java heap space
            \tat java.util.Arrays.copyOf(Arrays.java:3332)
            \tat net.minecraft.client.renderer.chunk.RenderChunk.rebuildChunk(RenderChunk.java:120)
            There is insufficient memory for the Java Runtime Environment to continue.
            """;

    private static final String JVM_32BIT = """
            Error occurred during initialization of VM
            Could not reserve enough space for 4194304KB object heap
            """;

    private static final String GPU_DRIVER = """
            java.lang.IllegalStateException: Pixel format not accelerated
            \tat org.lwjgl.opengl.WindowsContext.create(WindowsContext.java:112)
            """;

    private static final String DEBUG_CRASH = """
            ---- Minecraft Crash Report ----
            Description: Manually triggered debug crash
            \tat net.minecraft.client.Minecraft.runTick(Minecraft.java:900)
            """;

    private static final String MIXIN_FAILED = """
            org.spongepowered.asm.mixin.throwables.MixinApplyError: Mixin apply for mod iris failed
            \tat org.spongepowered.asm.mixin.transformer.MixinTransformer.apply(MixinTransformer.java:112)
            """;

    private static final String UNKNOWN_CRASH = """
            #@!@# Game crashed! Crash report saved to: #@!@# C:/games/inst/crash-reports/crash.txt
            Process exited with code 1
            """;

    // ------------------------------------------------------------------

    @Test
    void identifiesRealForgePrimaryJarModuleConflict() {
        String log = """
                Exception in thread "main" java.lang.module.ResolutionException: Modules minecraft and _1._20._1 export package net.minecraft.obfuscate to module forge
                \tat java.base/java.lang.module.Resolver.resolveFail(Resolver.java:900)
                \tat MC-BOOTSTRAP/cpw.mods.modlauncher@10.0.9/cpw.mods.modlauncher.ModuleLayerHandler.buildLayer(ModuleLayerHandler.java:75)
                """;
        var result = ANALYZER.analyze(CrashAnalyzer.CrashInput.of(log, 1));
        assertEquals("forge-primary-jar-module-conflict", result.primaryRuleId());
        assertTrue(result.findings().get(0).advice().contains("ignoreList"));
        assertFalse(result.findings().get(0).advice().contains("Resolver.java"));
        assertEquals("unknown", ANALYZER.analyze(CrashAnalyzer.CrashInput.of(
                "java.lang.module.ResolutionException: Modules alpha and beta export package example to module application", 1)).primaryRuleId(),
                "其它模块错误不能抢占加载器原版 jar 诊断");
    }

    private static CrashAnalyzer.Finding primary(String log, int exitCode) {
        CrashAnalyzer.Analysis analysis = ANALYZER.analyze(
                CrashAnalyzer.CrashInput.of(log, exitCode));
        assertFalse(analysis.findings().isEmpty(), "任何输入都应至少产出一条结论");
        return analysis.findings().get(0);
    }

    @Test
    void detectsJavaTooOld() {
        CrashAnalyzer.Finding finding = primary(JAVA_TOO_OLD, 1);
        assertEquals("java-too-old", finding.ruleId());
        assertEquals("JAVA_VERSION", finding.category());
        assertEquals("FATAL", finding.severity());
        assertTrue(finding.advice().contains("61"), "建议里应引用实际需要的 class 版本：" + finding.advice());
        assertTrue(finding.advice().contains("52"), "建议里应引用当前支持的 class 版本：" + finding.advice());
        assertTrue(finding.confidence() >= 0.9);
        assertEquals(List.of("java-class-version-mismatch", "java-too-old"), finding.decisionPath());
        assertTrue(finding.actions().contains("INSTALL_JAVA"));
    }

    @Test
    void detectsJavaTooNew() {
        CrashAnalyzer.Finding finding = primary(
                "java.lang.RuntimeException: because module java.base does not export sun.misc", 1);
        assertEquals("java-too-new", finding.ruleId());
    }

    @Test
    void detectsMissingModDependencyAndExtractsModName() {
        CrashAnalyzer.Finding finding = primary(MOD_MISSING_DEP, 1);
        assertEquals("mod-missing-dependency", finding.ruleId());
        assertEquals("MOD_MISSING_DEPENDENCY", finding.category());
        assertTrue(finding.title().contains("fabric-api"), "标题应点明缺失的前置：" + finding.title());
        assertEquals(List.of("sodium"), finding.relatedMods(), "应识别出是哪个模组提出了依赖");
    }

    @Test
    void detectsOutOfMemory() {
        CrashAnalyzer.Finding finding = primary(OUT_OF_MEMORY, 1);
        assertEquals("out-of-memory", finding.ruleId());
        assertEquals("MEMORY", finding.category());
        assertTrue(finding.actions().contains("INCREASE_MEMORY"));
    }

    @Test
    void detects32BitJvmHeapLimit() {
        CrashAnalyzer.Finding finding = primary(JVM_32BIT, 1);
        assertEquals("jvm-32bit-heap", finding.ruleId());
        assertEquals("JAVA_ARCH", finding.category());
    }

    @Test
    void detectsGraphicsDriverIssue() {
        CrashAnalyzer.Finding finding = primary(GPU_DRIVER, 1);
        assertEquals("graphics-driver", finding.ruleId());
        assertEquals("GRAPHICS", finding.category());
    }

    @Test
    void detectsMixinFailureViaChildNode() {
        CrashAnalyzer.Finding finding = primary(MIXIN_FAILED, 1);
        assertEquals("mixin-apply-mod-failed", finding.ruleId());
        assertEquals(List.of("mixin-failure", "mixin-apply-mod-failed"), finding.decisionPath());
        assertTrue(finding.title().contains("iris"));
    }

    @Test
    void debugCrashIsInformationalNotFatal() {
        CrashAnalyzer.Finding finding = primary(DEBUG_CRASH, 0);
        assertEquals("debug-crash", finding.ruleId());
        assertEquals("INFO", finding.severity());
    }

    @Test
    void fallsBackToUnknownFinding() {
        CrashAnalyzer.Finding finding = primary(UNKNOWN_CRASH, 1);
        assertEquals("unknown", finding.ruleId());
        assertTrue(finding.confidence() <= 0.3, "兜底结论置信度必须低");
        assertFalse(finding.advice().isBlank(), "兜底也要给出可操作建议");
    }

    // ------------------------------------------------------------------
    //  回归测试：DOTALL 贪婪匹配曾把整段堆栈塞进建议文案
    // ------------------------------------------------------------------

    @Test
    void adviceNeverLeaksStackTrace() {
        String[] samples = {JAVA_TOO_OLD, MOD_MISSING_DEP, OUT_OF_MEMORY, MIXIN_FAILED, GPU_DRIVER};
        for (String sample : samples) {
            CrashAnalyzer.Analysis analysis = ANALYZER.analyze(CrashAnalyzer.CrashInput.of(sample, 1));
            for (CrashAnalyzer.Finding finding : analysis.findings()) {
                assertFalse(finding.title().contains("\n"),
                        "标题不得含换行：" + finding.ruleId() + " -> " + finding.title());
                assertFalse(finding.advice().contains("\n\tat "),
                        "建议文案不得混入堆栈：" + finding.ruleId());
                assertFalse(finding.advice().contains("java.lang."),
                        "建议文案不应包含原始异常类名（说明捕获组越界了）：" + finding.ruleId()
                                + " -> " + finding.advice());
                assertTrue(finding.advice().length() < 500,
                        "建议应是一段话而不是整篇日志：" + finding.ruleId()
                                + " 长度=" + finding.advice().length());
            }
        }
    }

    // ------------------------------------------------------------------
    //  条件系统
    // ------------------------------------------------------------------

    @Test
    void conditionCombinators() {
        Condition.Context context = new Condition.Context("hello world error 42", 1, List.of("sodium"));

        assertTrue(new Condition.Contains("HELLO").test(context).matched(), "包含判断应大小写不敏感");
        assertFalse(new Condition.Contains("absent").test(context).matched());

        Condition.Match regex = new Condition.Regex("error (\\d+)").test(context);
        assertTrue(regex.matched());
        assertEquals("42", regex.captures().get("g1"));

        Condition.Match named = new Condition.Regex("error (?<code>\\d+)").test(context);
        assertEquals("42", named.captures().get("code"));

        assertTrue(new Condition.AllOf(List.of(
                new Condition.Contains("hello"),
                new Condition.Contains("world"))).test(context).matched());
        assertFalse(new Condition.AllOf(List.of(
                new Condition.Contains("hello"),
                new Condition.Contains("nope"))).test(context).matched());

        assertTrue(new Condition.AnyOf(List.of(
                new Condition.Contains("nope"),
                new Condition.Contains("world"))).test(context).matched());

        assertTrue(new Condition.Not(new Condition.Contains("nope")).test(context).matched());

        assertTrue(new Condition.ExitCodeIn(java.util.Set.of(1, 2)).test(context).matched());
        assertFalse(new Condition.ExitCodeIn(java.util.Set.of(0)).test(context).matched());

        assertTrue(new Condition.ModNameMatches("sod").test(context).matched());
        assertEquals("sodium", new Condition.ModNameMatches("sod").test(context).captures().get("mod"));
    }

    @Test
    void regexCapturesStayOnOneLine() {
        // 单个 . 不得跨行（DOTALL 已关闭）
        String multiLine = "prefix alpha\nbeta suffix";
        Condition.Match match = new Condition.Regex("alpha(.*)").test(
                new Condition.Context(multiLine, 0, List.of()));
        assertTrue(match.matched());
        assertEquals("", match.captures().get("g1").trim(),
                "捕获组不应越过行边界，实际='" + match.captures().get("g1") + "'");
    }

    @Test
    void adviceTemplating() {
        assertEquals("缺少 fabric-api", DecisionTree.render("缺少 {dest}", Map.of("dest", "fabric-api")));
        // 缺失的占位符保留原样，便于发现规则写漏
        assertEquals("缺少 {missing}", DecisionTree.render("缺少 {missing}", Map.of("dest", "x")));
    }

    // ------------------------------------------------------------------
    //  辅助信息提取
    // ------------------------------------------------------------------

    @Test
    void extractsKeywordsFromStackTrace() {
        List<String> keywords = CrashAnalyzer.extractKeywords(MOD_MISSING_DEP);
        assertFalse(keywords.contains("net"), "通用包名段必须被过滤");
        assertFalse(keywords.contains("fabricmc"), "加载器自身包名应被过滤");
        assertTrue(keywords.stream().noneMatch(k -> k.equalsIgnoreCase("java")));
    }

    @Test
    void extractsCrashReportDescription() {
        assertEquals("Description: Manually triggered debug crash",
                CrashAnalyzer.extractCrashReportExcerpt(DEBUG_CRASH));
    }

    @Test
    void truncatesOversizedLogButKeepsTail() {
        // 构造一个超长日志：头部是垃圾，尾部才是真正的崩溃原因
        String filler = "noise\n".repeat(2000);
        String log = filler + "java.lang.OutOfMemoryError: Java heap space";
        CrashAnalyzer.Analysis analysis = ANALYZER.analyze(new CrashAnalyzer.CrashInput(
                log, 1, "1.20.1", "fabric", "21", List.of(), 2048));

        assertFalse(analysis.complete(), "超限时应标记 analysis_complete=false");
        assertEquals("out-of-memory", analysis.primaryRuleId(), "截断必须保留尾部，否则会漏掉真正原因");
    }

    @Test
    void findingsSortedBySeverityThenConfidence() {
        // 同一份日志里同时触发 OOM（FATAL）与调试崩溃（INFO）
        String log = DEBUG_CRASH + "\njava.lang.OutOfMemoryError: Java heap space";
        CrashAnalyzer.Analysis analysis = ANALYZER.analyze(CrashAnalyzer.CrashInput.of(log, 1));
        assertEquals("out-of-memory", analysis.primaryRuleId(), "FATAL 必须排在 INFO 之前");
    }

    @Test
    void engineReportsVersionAndTiming() {
        CrashAnalyzer.Analysis analysis = ANALYZER.analyze(CrashAnalyzer.CrashInput.of(JAVA_TOO_OLD, 1));
        assertEquals("1.0.0", analysis.engineVersion());
        assertTrue(analysis.elapsedMs() >= 0);
        assertTrue(analysis.crashed());
    }
}
