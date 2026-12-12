package org.dendrite.core.instance;

import org.dendrite.core.fs.GameDirectory;
import org.dendrite.proto.v1.LoaderKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 实例扫描器契约测试（对齐 P0-B §0.2 的 HMCL 识别契约）。
 *
 * <p>覆盖：常规/回退清单、多 json 选择、身份取目录名、六类坏目录、inherit 链（正常/缺失/环）、
 * 主 jar（sibling / jar 字段 / 缺 jar）、Classic 布局、嵌套版本、增量缓存与失效、只读性、
 * 加载器判定表、并行扫描。
 */
class InstanceScannerTest {

    @TempDir
    Path root;

    private GameDirectory game;
    private InstanceScanner scanner;

    @BeforeEach
    void setUp() throws IOException {
        game = GameDirectory.of(root.resolve("game"));
        Files.createDirectories(game.versionsDir());
        scanner = new InstanceScanner(game);
    }

    // ------------------------------------------------------------------
    //  清单定位契约
    // ------------------------------------------------------------------

    @Test
    void conventionalManifestIsScanned() throws IOException {
        Path dir = versionDir("1.20.1");
        writeJson(dir.resolve("1.20.1.json"),
                manifest("1.20.1", null, "net.minecraft.client.main.Main"));
        writeJar(dir.resolve("1.20.1.jar"));

        InstanceScanResult result = scanner.scan();

        assertEquals(1, result.entries().size());
        assertEquals(List.of(), result.issues(), "正常版本不应产生识别问题");
        InstanceScanEntry entry = result.entries().get(0);
        assertEquals("1.20.1", entry.id());
        assertEquals("1.20.1", entry.gameVersion());
        assertEquals(LoaderKind.LOADER_KIND_VANILLA, entry.loader());
        assertTrue(entry.manifestConventional());
        assertEquals("1.20.1.json", entry.manifestPath().getFileName().toString());
        assertTrue(entry.hasPrimaryJar());
        assertEquals(1, result.stats().scannedDirectories());
        assertEquals(0, result.stats().cacheHits());
        assertFalse(result.stats().incremental());
    }

    @Test
    void fallbackSingleJsonIsUsedWithoutRenamingDiskFiles() throws IOException {
        Path dir = versionDir("custom-profile");
        // 文件名与目录名不匹配：契约是「目录内唯一 json 直接用它」，且不改名磁盘文件。
        writeJson(dir.resolve("renamed-by-hand.json"),
                manifest("claimed-id", null, "net.minecraft.client.main.Main"));
        writeJar(dir.resolve("renamed-by-hand.jar"));

        InstanceScanResult result = scanner.scan();

        assertEquals(1, result.entries().size());
        InstanceScanEntry entry = result.entries().get(0);
        assertEquals("custom-profile", entry.id(), "身份必须取版本目录名");
        assertNull(result.byId("claimed-id").orElse(null), "不得用清单 id 当身份");
        assertFalse(entry.manifestConventional());
        assertEquals("renamed-by-hand.json", entry.manifestPath().getFileName().toString());
        assertTrue(entry.hasPrimaryJar(), "主 jar = manifest 同名 sibling");
        assertTrue(Files.isRegularFile(dir.resolve("renamed-by-hand.json")),
                "识别是只读的，不得重命名磁盘文件");
    }

    @Test
    void fallbackMultipleJsonPicksFirstManifestLikeByFileNameOrder() throws IOException {
        Path dir = versionDir("multi-json");
        writeJson(dir.resolve("a-data.json"), "{\"note\":\"this is not a version manifest\"}");
        writeJson(dir.resolve("b-manifest.json"),
                manifest("multi-json", null, "net.minecraft.client.main.Main"));
        writeJson(dir.resolve("c-also.json"),
                manifest("multi-json", null, "net.minecraft.client.main.Main"));
        writeJar(dir.resolve("b-manifest.jar"));

        InstanceScanResult result = scanner.scan();

        assertEquals(1, result.entries().size());
        assertEquals("b-manifest.json",
                result.entries().get(0).manifestPath().getFileName().toString());
        assertEquals(List.of(), result.issues(), "选到了可用清单就不该报问题");
    }

    @Test
    void fallbackMultipleJsonWithoutManifestLikeReportsNoManifest() throws IOException {
        Path dir = versionDir("no-usable-json");
        writeJson(dir.resolve("a.json"), "{}");
        writeJson(dir.resolve("b.json"), "{\"note\":\"not manifest\"}");

        InstanceScanResult result = scanner.scan();

        assertTrue(result.entries().isEmpty());
        assertEquals(1, result.issues().size());
        assertEquals(InstanceScanIssue.Kind.NO_MANIFEST, result.issues().get(0).kind());
        assertTrue(result.issues().get(0).blocking());
    }

    @Test
    void manifestIdDoesNotOverrideDirectoryIdentity() throws IOException {
        Path dir = versionDir("my-custom-profile");
        writeJson(dir.resolve("my-custom-profile.json"),
                manifest("manifest-claims-different-id", "1.20.1", null));

        InstanceScanEntry entry = scanner.scan().entries().get(0);

        assertEquals("my-custom-profile", entry.id());
        assertEquals("1.20.1", entry.gameVersion());
    }

    @Test
    void manifestUtf8BomIsStripped() throws IOException {
        Path dir = versionDir("bom-version");
        Files.writeString(dir.resolve("bom-version.json"),
                "\uFEFF" + manifest("bom-version", null, "net.minecraft.client.main.Main"),
                StandardCharsets.UTF_8);
        writeJar(dir.resolve("bom-version.jar"));

        assertTrue(scanner.scan().entries().stream().anyMatch(entry -> entry.id().equals("bom-version")),
                "带 BOM 的清单（Windows 工具常见）也要能识别");
    }

    // ------------------------------------------------------------------
    //  六类坏目录（契约：全部进识别问题列表且可查原因）
    // ------------------------------------------------------------------

    @Test
    void emptyDirectoryIsReported() throws IOException {
        versionDir("empty-dir");

        InstanceScanResult result = scanner.scan();

        assertTrue(result.entries().isEmpty());
        assertEquals(1, result.issues().size());
        InstanceScanIssue issue = result.issues().get(0);
        assertEquals(InstanceScanIssue.Kind.EMPTY_DIRECTORY, issue.kind());
        assertTrue(issue.blocking());
        assertTrue(issue.directory().toString().endsWith("empty-dir"));
        assertTrue(issue.message().contains("空版本目录"), issue.message());
    }

    @Test
    void malformedConventionalManifestIsReportedWithPath() throws IOException {
        Path dir = versionDir("bad-json");
        writeJson(dir.resolve("bad-json.json"), "{ this is not json ");

        InstanceScanResult result = scanner.scan();

        assertTrue(result.entries().isEmpty());
        assertEquals(1, result.issues().size());
        InstanceScanIssue issue = result.issues().get(0);
        assertEquals(InstanceScanIssue.Kind.MALFORMED_MANIFEST, issue.kind());
        assertTrue(issue.blocking());
        assertNotNull(issue.manifestPath(), "坏清单也要记录实际路径，便于用户修复");
        assertTrue(issue.message().contains("bad-json.json"), issue.message());
    }

    @Test
    void directoryWithOnlyNonJsonFilesReportsNoManifest() throws IOException {
        Path dir = versionDir("not-json");
        Files.writeString(dir.resolve("readme.txt"), "这不是版本清单", StandardCharsets.UTF_8);

        InstanceScanIssue issue = scanner.scan().issues().get(0);

        assertEquals(InstanceScanIssue.Kind.NO_MANIFEST, issue.kind());
        assertTrue(issue.blocking());
    }

    @Test
    void missingPrimaryJarIsNonBlockingProblem() throws IOException {
        Path dir = versionDir("missing-jar");
        writeJson(dir.resolve("missing-jar.json"),
                manifest("missing-jar", null, "net.minecraft.client.main.Main"));

        InstanceScanResult result = scanner.scan();

        assertEquals(1, result.entries().size(), "缺 jar 仍应列出（用户可以修）");
        assertFalse(result.entries().get(0).hasPrimaryJar());
        assertEquals(1, result.issues().size());
        assertEquals(InstanceScanIssue.Kind.MISSING_PRIMARY_JAR, result.issues().get(0).kind());
        assertFalse(result.issues().get(0).blocking());
    }

    @Test
    void childVersionWithoutJarDoesNotReportMissingJar() throws IOException {
        // Fabric/Quilt 这类 inheritsFrom 子版本本来就不带 jar，不该刷屏。
        versionDirWithJar("1.20.1");
        Path dir = versionDir("fabric-loader-0.15.7-1.20.1");
        writeJson(dir.resolve("fabric-loader-0.15.7-1.20.1.json"),
                manifest("fabric-loader-0.15.7-1.20.1", "1.20.1",
                        "net.fabricmc.loader.impl.launch.knot.KnotClient",
                        "net.fabricmc:fabric-loader:0.15.7"));

        InstanceScanResult result = scanner.scan();

        assertTrue(result.issues().stream()
                        .noneMatch(issue -> issue.kind() == InstanceScanIssue.Kind.MISSING_PRIMARY_JAR),
                "子版本不该报缺 jar：" + result.issues());
        InstanceScanEntry fabric = result.byId("fabric-loader-0.15.7-1.20.1").orElseThrow();
        assertEquals(LoaderKind.LOADER_KIND_FABRIC, fabric.loader());
        assertEquals("0.15.7", fabric.loaderVersion());
        assertEquals("1.20.1", fabric.gameVersion());
    }

    @Test
    void invalidVersionIdIsRejectedBeforeTouchingDisk() {
        // 目录名校验是契约的一部分（防目录穿越）；Windows 建不出含分隔符的目录，
        // 所以直接对校验函数做契约断言。
        assertTrue(VersionManifestLocator.isValidId("1.20.1"));
        assertTrue(VersionManifestLocator.isValidId("fabric-loader-0.15.7-1.20.1"));
        assertTrue(VersionManifestLocator.isValidId("我的整合包"));
        assertFalse(VersionManifestLocator.isValidId(""));
        assertFalse(VersionManifestLocator.isValidId("   "));
        assertFalse(VersionManifestLocator.isValidId("."));
        assertFalse(VersionManifestLocator.isValidId(".."));
        assertFalse(VersionManifestLocator.isValidId("a/b"));
        assertFalse(VersionManifestLocator.isValidId("a\\b"));
        assertFalse(VersionManifestLocator.isValidId("a\u0000b"));
    }

    // ------------------------------------------------------------------
    //  inheritsFrom 链
    // ------------------------------------------------------------------

    @Test
    void inheritsFromChainResolvesGameVersionAndLoader() throws IOException {
        versionDirWithJar("1.20.1");
        Path forge = versionDir("1.20.1-forge-47.2.0");
        writeJson(forge.resolve("1.20.1-forge-47.2.0.json"),
                manifest("1.20.1-forge-47.2.0", "1.20.1",
                        "cpw.mods.modlauncher.Launcher",
                        "net.minecraftforge:forge:1.20.1-47.2.0"));

        InstanceScanEntry entry = scanner.scan().byId("1.20.1-forge-47.2.0").orElseThrow();

        assertEquals(LoaderKind.LOADER_KIND_FORGE, entry.loader());
        assertEquals("47.2.0", entry.loaderVersion(), "Forge 版本号要剥掉 MC 前缀");
        assertEquals("1.20.1", entry.gameVersion());
    }

    @Test
    void missingParentIsReportedButEntryRemains() throws IOException {
        Path dir = versionDir("broken-chain");
        writeJson(dir.resolve("broken-chain.json"),
                manifest("broken-chain", "9.9.9", null));

        InstanceScanResult result = scanner.scan();

        InstanceScanEntry entry = result.byId("broken-chain").orElseThrow();
        assertEquals("9.9.9", entry.gameVersion(), "父版本缺失时游戏版本取 inheritsFrom");
        assertTrue(result.issues().stream().anyMatch(issue ->
                        issue.kind() == InstanceScanIssue.Kind.MISSING_PARENT
                                && !issue.blocking()),
                "断链应作为非阻断问题上报：" + result.issues());
    }

    @Test
    void inheritsFromCycleIsReported() throws IOException {
        Path a = versionDir("cycle-a");
        Path b = versionDir("cycle-b");
        writeJson(a.resolve("cycle-a.json"), manifest("cycle-a", "cycle-b", null));
        writeJson(b.resolve("cycle-b.json"), manifest("cycle-b", "cycle-a", null));

        InstanceScanResult result = scanner.scan();

        assertEquals(2, result.entries().size(), "环也要能列出（用户可删）");
        assertEquals(2, result.issues().stream()
                .filter(issue -> issue.kind() == InstanceScanIssue.Kind.PARENT_CYCLE).count());
    }

    @Test
    void nestedVersionsDirectoryIsReportedAndNotRecursed() throws IOException {
        Path dir = versionDirWithJar("nested");
        Path nested = dir.resolve("versions").resolve("1.20.1");
        Files.createDirectories(nested);
        writeJson(nested.resolve("1.20.1.json"),
                manifest("1.20.1", null, "net.minecraft.client.main.Main"));

        InstanceScanResult result = scanner.scan();

        assertEquals(1, result.entries().size());
        assertEquals("nested", result.entries().get(0).id());
        assertTrue(result.issues().stream().anyMatch(issue ->
                issue.kind() == InstanceScanIssue.Kind.NESTED_VERSION));
    }

    // ------------------------------------------------------------------
    //  Classic 布局
    // ------------------------------------------------------------------

    @Test
    void classicLayoutIsDetected() throws IOException {
        Path bin = game.root().resolve("bin");
        Files.createDirectories(bin);
        writeJar(bin.resolve("minecraft.jar"));

        InstanceScanResult result = scanner.scan();

        InstanceScanEntry classic = result.byId(InstanceScanner.CLASSIC_ID).orElseThrow();
        assertTrue(classic.classic());
        assertTrue(classic.hasPrimaryJar());
        assertEquals(1, result.stats().classicInstances());
    }

    @Test
    void classicIsNotDuplicatedWhenVersionsClassicExists() throws IOException {
        versionDirWithJar(InstanceScanner.CLASSIC_ID);
        Path bin = game.root().resolve("bin");
        Files.createDirectories(bin);
        writeJar(bin.resolve("minecraft.jar"));

        InstanceScanResult result = scanner.scan();

        assertEquals(1, result.entries().size(), "同名 versions/Classic 优先，不重复列出");
        assertFalse(result.entries().get(0).classic());
        assertEquals(0, result.stats().classicInstances());
    }

    // ------------------------------------------------------------------
    //  增量缓存
    // ------------------------------------------------------------------

    @Test
    void secondScanHitsIncrementalCache() throws IOException {
        for (int i = 0; i < 10; i++) {
            versionDirWithJar("cache-" + i);
        }

        InstanceScanResult first = scanner.scan();
        assertEquals(10, first.entries().size());
        assertEquals(0, first.stats().cacheHits());

        InstanceScanResult second = scanner.scan();
        assertEquals(10, second.entries().size());
        assertEquals(10, second.stats().cacheHits(), "mtime/size 未变必须全部命中缓存");
        assertTrue(second.stats().incremental());
        assertEquals(first.entries(), second.entries());
    }

    @Test
    void cacheInvalidatesWhenManifestChanges() throws IOException {
        Path dir = versionDirWithJar("changing");
        InstanceScanResult first = scanner.scan();
        assertEquals(LoaderKind.LOADER_KIND_VANILLA, first.entries().get(0).loader());

        writeJson(dir.resolve("changing.json"),
                manifest("changing", null, "net.fabricmc.loader.impl.launch.knot.KnotClient",
                        "net.fabricmc:fabric-loader:0.16.0"));
        InstanceScanResult second = scanner.scan();

        assertEquals(LoaderKind.LOADER_KIND_FABRIC, second.entries().get(0).loader(),
                "清单变了必须重新解析");
        assertEquals(0, second.stats().cacheHits(), "被修改的目录不应命中缓存");
    }

    @Test
    void addingIconDoesNotInvalidateConventionalManifestCache() throws IOException {
        Path dir = versionDirWithJar("icon-change");
        scanner.scan();

        // 图标是「展示素材」，与清单解析无关：不该导致重新解析 JSON。
        Files.write(dir.resolve("icon.png"), new byte[]{1, 2, 3});
        InstanceScanResult second = scanner.scan();

        assertEquals(1, second.stats().cacheHits(), "只是多了图标文件，缓存应该仍然命中");
    }

    @Test
    void scanDoesNotWriteToDisk() throws IOException {
        versionDirWithJar("1.20.1");
        Path broken = versionDir("bad");
        writeJson(broken.resolve("bad.json"), "{oops");

        List<String> before;
        try (Stream<Path> stream = Files.walk(game.versionsDir())) {
            before = stream.map(Path::toString).sorted().toList();
        }
        scanner.scan();
        scanner.scan();
        List<String> after;
        try (Stream<Path> stream = Files.walk(game.versionsDir())) {
            after = stream.map(Path::toString).sorted().toList();
        }
        assertEquals(before, after, "扫描必须只读：不创建/删除/改名任何文件");
    }

    @Test
    void scanningMissingVersionsDirectoryIsEmpty() {
        InstanceScanner emptyScanner = new InstanceScanner(GameDirectory.of(root.resolve("empty-game")));

        InstanceScanResult result = emptyScanner.scan();

        assertTrue(result.entries().isEmpty());
        assertTrue(result.issues().isEmpty());
        assertEquals(0, result.stats().scannedDirectories());
    }

    // ------------------------------------------------------------------
    //  加载器判定表（libraries 优先）
    // ------------------------------------------------------------------

    @ParameterizedTest(name = "{0} → {1}")
    @MethodSource("loaderCases")
    void loaderIsDetectedFromLibraries(String caseId, LoaderKind expected, String json) throws IOException {
        versionDirWithJar("1.20.1");
        Path dir = versionDir("loader-case");
        writeJson(dir.resolve("loader-case.json"), json);

        InstanceScanEntry entry = scanner.scan().byId("loader-case").orElseThrow();

        assertEquals(expected, entry.loader(), "判定失败：" + caseId + " → " + entry.loader());
        assertEquals("1.20.1", entry.gameVersion(), caseId + " 的游戏版本应沿继承链取父版本");
    }

    static Stream<Arguments> loaderCases() {
        return Stream.of(
                Arguments.of("vanilla", LoaderKind.LOADER_KIND_VANILLA,
                        manifest("loader-case", "1.20.1", "net.minecraft.client.main.Main")),
                Arguments.of("fabric", LoaderKind.LOADER_KIND_FABRIC,
                        manifest("loader-case", "1.20.1",
                                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                                "net.fabricmc:fabric-loader:0.15.7")),
                Arguments.of("quilt", LoaderKind.LOADER_KIND_QUILT,
                        manifest("loader-case", "1.20.1",
                                "org.quiltmc.loader.impl.launch.knot.KnotClient",
                                "org.quiltmc:quilt-loader:0.23.1")),
                Arguments.of("forge", LoaderKind.LOADER_KIND_FORGE,
                        manifest("loader-case", "1.20.1",
                                "cpw.mods.modlauncher.Launcher",
                                "net.minecraftforge:forge:1.20.1-47.2.0")),
                Arguments.of("neoforge", LoaderKind.LOADER_KIND_NEOFORGE,
                        manifest("loader-case", "1.20.1",
                                "cpw.mods.modlauncher.Launcher",
                                "net.neoforged:neoforge:21.1.216")),
                Arguments.of("liteloader", LoaderKind.LOADER_KIND_LITELOADER,
                        manifest("loader-case", "1.20.1",
                                "com.mumfrey.liteloader.launch.LiteLoaderTweaker",
                                "com.mumfrey:liteloader:1.12.2-SNAPSHOT")),
                Arguments.of("optifine", LoaderKind.LOADER_KIND_OPTIFINE,
                        manifest("loader-case", "1.20.1",
                                "net.minecraft.launchwrapper.Launch",
                                "optifine:OptiFine:1.20.1_HD_U_I6")),
                Arguments.of("legacyfabric", LoaderKind.LOADER_KIND_LEGACY_FABRIC,
                        manifest("loader-case", "1.20.1",
                                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                                "net.legacyfabric:legacy-fabric-loader:0.14.0")),
                Arguments.of("cleanroom", LoaderKind.LOADER_KIND_CLEANROOM,
                        manifest("loader-case", "1.20.1", "com.cleanroommc.boot.Main",
                                "com.cleanroommc:cleanroom:0.2.4")),
                Arguments.of("forbric", LoaderKind.LOADER_KIND_FORBRIC,
                        manifest("loader-case", "1.20.1", null,
                                "net.fabricmc:fabric-loader:0.15.7",
                                "net.minecraftforge:forge:1.20.1-47.2.0"))
        );
    }

    @Test
    void optifineAsComponentKeepsPrimaryLoader() throws IOException {
        versionDirWithJar("1.20.1");
        Path dir = versionDir("forge-plus-optifine");
        writeJson(dir.resolve("forge-plus-optifine.json"),
                manifest("forge-plus-optifine", "1.20.1",
                        "net.minecraftforge.fml.launch.ModLauncherClient",
                        "net.minecraftforge:forge:1.20.1-47.2.0",
                        "optifine:OptiFine:1.20.1_HD_U_I6"));

        InstanceScanEntry entry = scanner.scan().byId("forge-plus-optifine").orElseThrow();

        assertEquals(LoaderKind.LOADER_KIND_FORGE, entry.loader(),
                "OptiFine 是组件，不该抢 Forge 的主加载器身份");
        assertTrue(entry.hasOptifine());
    }

    @Test
    void unknownLoaderKeepsVanillaAndMainClassForDiagnostics() throws IOException {
        versionDirWithJar("1.20.1");
        Path dir = versionDir("mystery");
        writeJson(dir.resolve("mystery.json"),
                manifest("mystery", "1.20.1", "com.example.UnknownLauncher"));

        InstanceScanEntry entry = scanner.scan().byId("mystery").orElseThrow();

        assertEquals(LoaderKind.LOADER_KIND_VANILLA, entry.loader());
        assertEquals("com.example.UnknownLauncher", entry.mainClass(),
                "识别不出加载器时保留原始 mainClass 供诊断");
    }

    // ------------------------------------------------------------------
    //  并行与规模
    // ------------------------------------------------------------------

    @Test
    void parallelScanReturnsEveryDirectoryDeterministically() throws IOException {
        int count = 80;
        for (int i = 0; i < count; i++) {
            versionDirWithJar(String.format(Locale.ROOT, "parallel-%03d", i));
        }

        InstanceScanResult result = scanner.scan();

        assertEquals(count, result.entries().size());
        Map<String, Long> distinct = result.entries().stream()
                .collect(Collectors.groupingBy(InstanceScanEntry::id, Collectors.counting()));
        assertEquals(count, distinct.size(), "同一游戏目录内按目录 ID 去重");
        List<String> ids = result.entries().stream().map(InstanceScanEntry::id).toList();
        List<String> sorted = ids.stream().sorted().toList();
        assertEquals(sorted, ids, "结果顺序要稳定（按 ID 排序）");
    }

    @Test
    void thousandDirectoriesScanWithinBudget() throws IOException {
        // 性能契约：1000 目录首屏 < 1.5s（CI 上给 10 倍余量防抖动），缓存重扫必须显著更快。
        versionDirWithJar("1.20.1");
        for (int i = 0; i < 1000; i++) {
            String id = String.format(Locale.ROOT, "perf-%04d", i);
            Path dir = versionDir(id);
            Files.writeString(dir.resolve(id + ".json"),
                    manifest(id, "1.20.1", null), StandardCharsets.UTF_8);
        }

        long beforeFirst = System.nanoTime();
        InstanceScanResult first = scanner.scan();
        long firstMs = (System.nanoTime() - beforeFirst) / 1_000_000L;

        long beforeSecond = System.nanoTime();
        InstanceScanResult second = scanner.scan();
        long cachedMs = (System.nanoTime() - beforeSecond) / 1_000_000L;

        assertEquals(1001, first.entries().size());
        assertEquals(1001, second.stats().cacheHits());
        assertTrue(firstMs < 10_000, "1000 目录首扫超预算：" + firstMs + "ms");
        // 缓存重扫预算 3s：实测正常 272–293ms，但 Windows Defender 实时扫描 1000 个目录的
        // stat 会把 IO 抖动到 1.6–1.8s（本机实测，甚至可能比首扫还慢），因此这里只守
        // 绝对上限（缓存完全失效才会破），"缓存命中不重解析"由 secondScanHitsIncrementalCache
        // 等功能断言保证；不再做 cached < first 的相对断言（AV 环境下不可靠）。
        assertTrue(cachedMs < 3_000, "缓存重扫超预算：" + cachedMs + "ms（Defender 实时扫描会造成 IO 抖动）");
        System.out.printf(Locale.ROOT, "[scanner-perf] first=%dms cached=%dms%n", firstMs, cachedMs);
    }

    // ------------------------------------------------------------------
    //  工具
    // ------------------------------------------------------------------

    private Path versionDir(String id) throws IOException {
        Path dir = game.versionsDir().resolve(id);
        Files.createDirectories(dir);
        return dir;
    }

    private Path versionDirWithJar(String id) throws IOException {
        Path dir = versionDir(id);
        writeJson(dir.resolve(id + ".json"),
                manifest(id, null, "net.minecraft.client.main.Main"));
        writeJar(dir.resolve(id + ".jar"));
        return dir;
    }

    private static void writeJson(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static void writeJar(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[0]);
    }

    /** 最小版本清单 JSON（fixture 内容全部可控，无需转义）。 */
    static String manifest(String id, String inheritsFrom, String mainClass, String... libraries) {
        StringBuilder json = new StringBuilder("{\"id\":\"").append(id).append('"');
        if (inheritsFrom != null && !inheritsFrom.isBlank()) {
            json.append(",\"inheritsFrom\":\"").append(inheritsFrom).append('"');
        }
        if (mainClass != null && !mainClass.isBlank()) {
            json.append(",\"mainClass\":\"").append(mainClass).append('"');
        }
        if (libraries.length > 0) {
            json.append(",\"libraries\":[");
            for (int i = 0; i < libraries.length; i++) {
                if (i > 0) {
                    json.append(',');
                }
                json.append("{\"name\":\"").append(libraries[i]).append("\"}");
            }
            json.append(']');
        }
        return json.append('}').toString();
    }

    @Test
    void probeFixtureMatchesScannerContract() throws IOException {
        // 复用真机验证脚本的同一套 fixture：保证「脚本通过」与「单测通过」说的是同一个契约。
        int code = InstanceScanProbe.run(new String[]{"--fixture", root.resolve("fixture").toString()},
                System.out);
        assertEquals(0, code, "InstanceScanProbe --fixture 契约断言失败");
    }
}
