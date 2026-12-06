package org.dendrite.core.instance;

import org.dendrite.core.fs.GameDirectory;
import org.dendrite.proto.v1.LoaderKind;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * 只读实例扫描的诊断/验证 CLI（供 {@code scripts/verify-instance-scan.ps1} 与人工排查使用）。
 *
 * <p>为什么放在 main 而不是 test：真机验证要扫描用户真实的 {@code .minecraft}（只读），
 * 用构建产物里的 fat jar 直接跑，比在 JVM 测试里读用户目录更可控、更安全。
 *
 * <p>用法：
 * <pre>
 *   java -cp core-all.jar org.dendrite.core.instance.InstanceScanProbe --scan &lt;gameDir&gt;
 *   java -cp core-all.jar org.dendrite.core.instance.InstanceScanProbe --fixture &lt;workDir&gt;
 *   java -cp core-all.jar org.dendrite.core.instance.InstanceScanProbe --benchmark &lt;count&gt; &lt;workDir&gt;
 * </pre>
 * 全部模式都**只读**用户目录；fixture / benchmark 只在调用方给的临时目录里写文件。
 */
public final class InstanceScanProbe {

    private static int failures;

    private InstanceScanProbe() {
    }

    public static void main(String[] args) {
        int code;
        try {
            code = run(args, System.out);
        } catch (IOException | RuntimeException e) {
            System.out.println("PROBE_RESULT FAIL " + e);
            code = 1;
        }
        if (code != 0) {
            System.exit(code);
        }
    }

    static int run(String[] args, PrintStream out) throws IOException {
        if (args.length < 2) {
            out.println("用法：--scan <gameDir> | --fixture <workDir> | --benchmark <count> <workDir>");
            return 2;
        }
        return switch (args[0]) {
            case "--scan" -> scan(Path.of(args[1]), out, contains(args, "--summary"),
                    contains(args, "--twice"));
            case "--fixture" -> fixture(Path.of(args[1]), out);
            case "--benchmark" -> {
                if (args.length < 3) {
                    out.println("用法：--benchmark <count> <workDir>");
                    yield 2;
                }
                yield benchmark(Integer.parseInt(args[1]), Path.of(args[2]), out);
            }
            default -> {
                out.println("未知模式：" + args[0]);
                yield 2;
            }
        };
    }

    // ------------------------------------------------------------------
    //  --scan：只读扫描任意游戏目录
    // ------------------------------------------------------------------

    private static int scan(Path gameRoot, PrintStream out, boolean summary, boolean twice) {
        GameDirectory game = GameDirectory.of(gameRoot);
        InstanceScanner scanner = new InstanceScanner(game);
        InstanceScanResult result = scanner.scan();
        printReport(result, out, summary);
        if (twice) {
            InstanceScanResult cached = scanner.scan();
            out.printf(Locale.ROOT, "SCAN_CACHED elapsedMs=%d cacheHits=%d dirs=%d entries=%d%n",
                    cached.stats().elapsedMs(), cached.stats().cacheHits(),
                    cached.stats().scannedDirectories(), cached.entries().size());
        }
        out.println("SCAN_RESULT OK");
        return 0;
    }

    private static void printReport(InstanceScanResult result, PrintStream out, boolean summary) {
        InstanceScanStats stats = result.stats();
        out.printf(Locale.ROOT,
                "SCAN gameDir=%s dirs=%d entries=%d issues=%d blocking=%d cacheHits=%d "
                        + "incremental=%s classic=%d elapsedMs=%d%n",
                stats.gameDirectory(), stats.scannedDirectories(), result.entries().size(),
                result.issues().size(), result.blockingIssues().size(), stats.cacheHits(),
                stats.incremental(), stats.classicInstances(), stats.elapsedMs());
        Map<String, Long> loaders = result.entries().stream().collect(Collectors.groupingBy(
                entry -> loaderName(entry.loader()), TreeMap::new, Collectors.counting()));
        out.println("LOADERS " + loaders.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .collect(Collectors.joining(" ")));
        if (!summary) {
            for (InstanceScanEntry entry : result.entries()) {
                out.printf(Locale.ROOT,
                        "ENTRY id=%s game=%s loader=%s loaderVersion=%s manifest=%s conventional=%s "
                                + "jar=%s hasJar=%s optifine=%s classic=%s lastModified=%d%n",
                        entry.id(), entry.gameVersion(), loaderName(entry.loader()),
                        entry.loaderVersion(),
                        entry.manifestPath() == null ? "" : entry.manifestPath().getFileName(),
                        entry.manifestConventional(),
                        entry.primaryJar() == null ? "" : entry.primaryJar().getFileName(),
                        entry.hasPrimaryJar(), entry.hasOptifine(), entry.classic(),
                        entry.lastModifiedMs());
            }
        }
        for (InstanceScanIssue issue : result.issues()) {
            out.printf(Locale.ROOT, "ISSUE kind=%s blocking=%s dirId=%s dir=%s message=%s detail=%s%n",
                    issue.kind(), issue.blocking(), issue.directoryId(), issue.directory(),
                    issue.message(), issue.detail());
        }
    }

    private static String loaderName(LoaderKind loader) {
        if (loader == null) {
            return "vanilla";
        }
        return switch (loader) {
            case LOADER_KIND_FABRIC -> "fabric";
            case LOADER_KIND_QUILT -> "quilt";
            case LOADER_KIND_FORGE -> "forge";
            case LOADER_KIND_NEOFORGE -> "neoforge";
            case LOADER_KIND_LITELOADER -> "liteloader";
            case LOADER_KIND_OPTIFINE -> "optifine";
            case LOADER_KIND_LEGACY_FABRIC -> "legacyfabric";
            case LOADER_KIND_CLEANROOM -> "cleanroom";
            case LOADER_KIND_FORBRIC -> "forbric";
            case LOADER_KIND_MORROW -> "morrow";
            default -> "vanilla";
        };
    }

    // ------------------------------------------------------------------
    //  --fixture：构造 6 类坏目录 + 各类加载器，按契约断言
    // ------------------------------------------------------------------

    private static int fixture(Path workDir, PrintStream out) throws IOException {
        Path game = workDir.resolve("game");
        Path versions = game.resolve("versions");
        Files.createDirectories(versions);

        // 1) 原版（根版本，带自己的 jar）
        vanilla(versions, "1.20.1");
        vanilla(versions, "1.21.1");
        // 2) Fabric：inheritsFrom + 库坐标 + KnotClient；按契约不要求自带 jar
        writeJson(versions.resolve("fabric-loader-0.15.7-1.20.1")
                .resolve("fabric-loader-0.15.7-1.20.1.json"), manifest(
                "fabric-loader-0.15.7-1.20.1", "1.20.1",
                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                "net.fabricmc:fabric-loader:0.15.7"));
        // 3) 回退清单：目录里只有一个名字不匹配的 json（身份必须取目录名，磁盘不改名）
        Path fallback = versions.resolve("fallback-profile");
        writeJson(fallback.resolve("custom-name.json"),
                manifest("manifest-claims-different-id", null, "net.minecraft.client.main.Main"));
        writeBytes(fallback.resolve("custom-name.jar"));
        // 4) 多 json：按文件名序取第一个「可解析 + 有 mainClass」
        Path multi = versions.resolve("multi-json");
        writeJson(multi.resolve("a-invalid.json"), "{ 这不是 json ");
        writeJson(multi.resolve("zz-valid.json"),
                manifest("multi-json", null, "net.minecraft.client.main.Main"));
        writeBytes(multi.resolve("zz-valid.jar"));
        // 5) 六类坏目录里的三种（空目录 / 坏 JSON / 无清单）
        Files.createDirectories(versions.resolve("empty-dir"));
        writeJson(versions.resolve("bad-json").resolve("bad-json.json"), "{ bad json");
        Path notJson = versions.resolve("not-json");
        Files.createDirectories(notJson);
        Files.writeString(notJson.resolve("readme.txt"), "这不是版本清单", StandardCharsets.UTF_8);
        // 6) 根版本缺主 jar（非阻断问题）
        Path missingJar = versions.resolve("missing-jar");
        writeJson(missingJar.resolve("missing-jar.json"),
                manifest("missing-jar", null, "net.minecraft.client.main.Main"));
        // 7) 自定义名 + inheritsFrom 正常链
        writeJson(versions.resolve("my-custom-profile").resolve("my-custom-profile.json"),
                manifest("my-custom-profile", "1.20.1", null));
        // 8) 断链（父版本不存在）：仍可列出，游戏版本取 inheritsFrom
        writeJson(versions.resolve("broken-chain").resolve("broken-chain.json"),
                manifest("broken-chain", "9.9.9", null));
        // 9) 环
        writeJson(versions.resolve("cycle-a").resolve("cycle-a.json"),
                manifest("cycle-a", "cycle-b", null));
        writeJson(versions.resolve("cycle-b").resolve("cycle-b.json"),
                manifest("cycle-b", "cycle-a", null));
        // 10) NeoForge（libraries 判定；版本号 21.1.216 ↔ MC 1.21.1）
        writeJson(versions.resolve("neoforge-21.1.216").resolve("neoforge-21.1.216.json"),
                manifest("neoforge-21.1.216", "1.21.1",
                        "cpw.mods.modlauncher.Launcher", "net.neoforged:neoforge:21.1.216"));
        // 11) Forbric（Fabric + Forge 库同时存在 → 跨加载器）
        writeJson(versions.resolve("1.20.1-forbric").resolve("1.20.1-forbric.json"),
                manifest("1.20.1-forbric", "1.20.1", null,
                        "net.fabricmc:fabric-loader:0.15.7",
                        "net.minecraftforge:forge:1.20.1-47.2.0"));
        // 12) 纯 OptiFine（作为加载器）
        writeJson(versions.resolve("optifine-profile").resolve("optifine-profile.json"),
                manifest("optifine-profile", "1.20.1",
                        "net.minecraft.launchwrapper.Launch",
                        "optifine:OptiFine:1.20.1_HD_U_I6"));
        // 13) 嵌套版本目录：不递归，但要报问题
        Path nested = versions.resolve("nested");
        writeJson(nested.resolve("nested.json"),
                manifest("nested", null, "net.minecraft.client.main.Main"));
        writeBytes(nested.resolve("nested.jar"));
        Files.createDirectories(nested.resolve("versions").resolve("1.20.1"));
        writeJson(nested.resolve("versions").resolve("1.20.1").resolve("1.20.1.json"),
                manifest("1.20.1", null, "net.minecraft.client.main.Main"));
        // 14) Classic 老布局：bin/minecraft.jar
        Path bin = game.resolve("bin");
        Files.createDirectories(bin);
        writeBytes(bin.resolve("minecraft.jar"));

        InstanceScanner scanner = new InstanceScanner(GameDirectory.of(game));
        InstanceScanResult result = scanner.scan();
        printReport(result, out, false);

        failures = 0;
        check(result.entries().size() == 15, "entries=15（含 Classic）实际=" + result.entries().size());
        check(result.issues().size() == 8, "issues=8 实际=" + result.issues().size());
        check(result.blockingIssues().size() == 3,
                "blocking=3 实际=" + result.blockingIssues().size());
        check(result.stats().scannedDirectories() == 17,
                "scannedDirectories=17 实际=" + result.stats().scannedDirectories());
        check(result.stats().classicInstances() == 1, "classic=1");

        entry(result, "1.20.1").ifPresent(entry -> {
            check(entry.loader() == LoaderKind.LOADER_KIND_VANILLA, "1.20.1 应为 vanilla");
            check(entry.gameVersion().equals("1.20.1"), "1.20.1 gameVersion");
            check(entry.manifestConventional(), "1.20.1 清单应为约定名");
            check(entry.hasPrimaryJar(), "1.20.1 应识别到主 jar");
        });
        entry(result, "fabric-loader-0.15.7-1.20.1").ifPresent(entry -> {
            check(entry.loader() == LoaderKind.LOADER_KIND_FABRIC, "fabric 判定");
            check(entry.loaderVersion().equals("0.15.7"), "fabric loaderVersion=" + entry.loaderVersion());
            check(entry.gameVersion().equals("1.20.1"), "fabric gameVersion");
        });
        entry(result, "fallback-profile").ifPresent(entry -> {
            check(!entry.manifestConventional(), "回退清单应标记 conventional=false");
            check(entry.manifestPath().getFileName().toString().equals("custom-name.json"),
                    "回退清单路径 = " + entry.manifestPath().getFileName());
        });
        /// 身份必须来自目录名，而不是清单里声称的 id。
        check(result.byId("manifest-claims-different-id").isEmpty(),
                "不得用清单 id 当条目身份");
        entry(result, "multi-json").ifPresent(entry ->
                check(entry.manifestPath().getFileName().toString().equals("zz-valid.json"),
                        "多 json 应选第一个可用清单，实际=" + entry.manifestPath().getFileName()));
        entry(result, "missing-jar").ifPresent(entry ->
                check(!entry.hasPrimaryJar(), "missing-jar 应报缺 jar"));
        entry(result, "my-custom-profile").ifPresent(entry ->
                check(entry.gameVersion().equals("1.20.1"),
                        "inheritsFrom 推出 gameVersion，实际=" + entry.gameVersion()));
        entry(result, "broken-chain").ifPresent(entry -> {
            check(entry.gameVersion().equals("9.9.9"),
                    "断链时 gameVersion 取 inheritsFrom，实际=" + entry.gameVersion());
            check(entry.loader() == LoaderKind.LOADER_KIND_VANILLA, "断链仍可列出");
        });
        entry(result, "neoforge-21.1.216").ifPresent(entry ->
                check(entry.loader() == LoaderKind.LOADER_KIND_NEOFORGE, "neoforge 判定"));
        entry(result, "1.20.1-forbric").ifPresent(entry ->
                check(entry.loader() == LoaderKind.LOADER_KIND_FORBRIC, "forbric 判定"));
        entry(result, "optifine-profile").ifPresent(entry -> {
            check(entry.loader() == LoaderKind.LOADER_KIND_OPTIFINE, "纯 OptiFine 判定");
            check(entry.hasOptifine(), "hasOptifine");
        });
        entry(result, InstanceScanner.CLASSIC_ID).ifPresent(entry ->
                check(entry.classic() && entry.hasPrimaryJar(), "Classic 布局"));
        check(hasIssue(result, InstanceScanIssue.Kind.EMPTY_DIRECTORY, "empty-dir"),
                "空目录应进问题列表");
        check(hasIssue(result, InstanceScanIssue.Kind.MALFORMED_MANIFEST, "bad-json"),
                "坏 JSON 应进问题列表");
        check(hasIssue(result, InstanceScanIssue.Kind.NO_MANIFEST, "not-json"),
                "无清单应进问题列表");
        check(hasIssue(result, InstanceScanIssue.Kind.MISSING_PRIMARY_JAR, "missing-jar"),
                "缺 jar 应进问题列表");
        check(hasIssue(result, InstanceScanIssue.Kind.MISSING_PARENT, "broken-chain"),
                "断链应进问题列表");
        check(hasIssue(result, InstanceScanIssue.Kind.PARENT_CYCLE, "cycle-a"), "环应进问题列表");
        check(hasIssue(result, InstanceScanIssue.Kind.NESTED_VERSION, "nested"),
                "嵌套 versions 应进问题列表");

        InstanceScanResult cached = scanner.scan();
        check(cached.stats().cacheHits() == 17,
                "第二次扫描应全部命中缓存，实际=" + cached.stats().cacheHits());
        check(cached.entries().size() == 15, "缓存命中后条目数不变");
        out.printf(Locale.ROOT, "FIXTURE_COUNTS entries=%d issues=%d blocking=%d dirs=%d classic=%d%n",
                result.entries().size(), result.issues().size(),
                result.blockingIssues().size(), result.stats().scannedDirectories(),
                result.stats().classicInstances());
        out.printf(Locale.ROOT, "FIXTURE_CACHE hits=%d dirs=%d elapsedMs=%d%n",
                cached.stats().cacheHits(), cached.stats().scannedDirectories(),
                cached.stats().elapsedMs());
        out.printf(Locale.ROOT, "FIXTURE_RESULT %s (failures=%d)%n",
                failures == 0 ? "PASS" : "FAIL", failures);
        return failures == 0 ? 0 : 1;
    }

    // ------------------------------------------------------------------
    //  --benchmark：N 个版本目录的首屏/缓存耗时
    // ------------------------------------------------------------------

    private static int benchmark(int count, Path workDir, PrintStream out) throws IOException {
        Path game = workDir.resolve("game");
        Path versions = game.resolve("versions");
        Files.createDirectories(versions);
        vanilla(versions, "1.20.1");
        for (int i = 0; i < count; i++) {
            String id = String.format(Locale.ROOT, "bench-%04d", i);
            Path dir = versions.resolve(id);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve(id + ".json"),
                    manifest(id, "1.20.1", null), StandardCharsets.UTF_8);
        }
        InstanceScanner scanner = new InstanceScanner(GameDirectory.of(game));
        long beforeFirst = System.nanoTime();
        InstanceScanResult first = scanner.scan();
        long firstMs = (System.nanoTime() - beforeFirst) / 1_000_000L;

        long beforeSecond = System.nanoTime();
        InstanceScanResult second = scanner.scan();
        long cachedMs = (System.nanoTime() - beforeSecond) / 1_000_000L;

        out.printf(Locale.ROOT,
                "BENCH dirs=%d entries=%d issues=%d firstMs=%d cachedMs=%d cacheHits=%d "
                        + "firstScanReportedMs=%d%n",
                count + 1, first.entries().size(), first.issues().size(), firstMs, cachedMs,
                second.stats().cacheHits(), first.stats().elapsedMs());
        boolean ok = first.entries().size() == count + 1 && second.stats().cacheHits() == count + 1;
        out.printf(Locale.ROOT, "BENCH_RESULT %s%n", ok ? "PASS" : "FAIL");
        return ok ? 0 : 1;
    }

    private static boolean contains(String[] args, String value) {
        for (String arg : args) {
            if (value.equals(arg)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    //  fixture 工具
    // ------------------------------------------------------------------

    private static void vanilla(Path versions, String id) throws IOException {
        Path dir = versions.resolve(id);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(id + ".json"), manifest(id, null,
                "net.minecraft.client.main.Main"), StandardCharsets.UTF_8);
        writeBytes(dir.resolve(id + ".jar"));
    }

    private static void writeJson(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static void writeBytes(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[0]);
    }

    /** 生成最小版本清单 JSON（字符串拼接足够：fixture 内容全部可控、无特殊字符）。 */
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

    private static Optional<InstanceScanEntry> entry(InstanceScanResult result, String id) {
        Optional<InstanceScanEntry> found = result.byId(id);
        check(found.isPresent(), "缺少条目：" + id);
        return found;
    }

    private static boolean hasIssue(InstanceScanResult result, InstanceScanIssue.Kind kind,
                                    String dirId) {
        return result.issues().stream()
                .anyMatch(issue -> issue.kind() == kind && issue.directoryId().equals(dirId));
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            failures++;
            System.out.println("CHECK FAIL " + message);
        } else {
            System.out.println("CHECK PASS " + message);
        }
    }

    /** 把 fixture 的扫描问题列表按稳定格式输出（供脚本/报告引用）。 */
    static List<String> issueLines(InstanceScanResult result) {
        return result.issues().stream()
                .map(issue -> issue.kind() + " " + issue.directoryId() + " " + issue.message())
                .toList();
    }
}
