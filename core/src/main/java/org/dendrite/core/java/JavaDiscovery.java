package org.dendrite.core.java;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.dendrite.proto.v1.JavaDiscoverySource;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Java 运行时探测。
 *
 * <p>Java 运行时探测，覆盖这些来源（顺序即优先级）：
 * <ol>
 *   <li>{@code JAVA_HOME}</li>
 *   <li>{@code PATH} 中的 java</li>
 *   <li>Windows 注册表（JavaSoft / Adoptium / Microsoft / Azul …）</li>
 *   <li>各发行商常见安装目录</li>
 *   <li>其它启动器自带的运行时（官方启动器的 {@code .minecraft/runtime}、JetBrains JBR）</li>
 *   <li>本启动器自带的 jlink 运行时</li>
 *   <li>用户手动追加的路径</li>
 * </ol>
 *
 * <p>探测用虚拟线程并行执行，单次 {@code java -version} 带超时，避免某个损坏的
 * 运行时把整个扫描拖死（对应 UX 需求：扫描 ≤ 2s）。
 */
public final class JavaDiscovery {

    private static final Logger LOG = LoggerFactory.getLogger(JavaDiscovery.class);

    private static final long PROBE_TIMEOUT_MS = 8000;
    private static final long CACHE_TTL_MS = 10 * 60 * 1000L;
    private static final int MAX_WALK_DEPTH = 4;
    private static final int MAX_CANDIDATES = 256;

    private final Path bundledRuntimeRoot;
    private volatile Cache cache;

    public JavaDiscovery(Path bundledRuntimeRoot) {
        this.bundledRuntimeRoot = bundledRuntimeRoot;
    }

    /** 扫描选项。 */
    public record ScanOptions(
            boolean forceRescan,
            boolean includeRegistryScan,
            List<String> extraSearchPaths,
            long timeoutMs) {

        public static ScanOptions defaults() {
            return new ScanOptions(false, true, List.of(), 15000);
        }
    }

    private record Cache(List<JavaRuntimeInfo> runtimes, long atMillis) {
        boolean fresh() {
            return System.currentTimeMillis() - atMillis < CACHE_TTL_MS;
        }
    }

    /**
     * 扫描本机所有 Java 运行时。
     *
     * @return 按探测顺序去重后的运行时列表（调用方负责排序与评分）
     */
    public List<JavaRuntimeInfo> scan(ScanOptions options) {
        Cache cached = cache;
        if (!options.forceRescan() && cached != null && cached.fresh()) {
            LOG.debug("Java 扫描命中缓存（{} 个）", cached.runtimes().size());
            return cached.runtimes();
        }

        long startedAt = System.nanoTime();
        List<Candidate> candidates = collectCandidates(options);
        LOG.info("Java 扫描：收集到 {} 个候选可执行文件", candidates.size());

        List<JavaRuntimeInfo> runtimes = probeAll(candidates, options.timeoutMs());
        runtimes.sort(Comparator.comparingInt(JavaRuntimeInfo::majorVersion).reversed()
                .thenComparing(info -> info.executable().toString()));

        cache = new Cache(runtimes, System.currentTimeMillis());
        LOG.info("Java 扫描完成：{} 个可用运行时，耗时 {} ms（候选 {}）",
                runtimes.size(), (System.nanoTime() - startedAt) / 1_000_000L, candidates.size());
        return runtimes;
    }

    /**
     * 丢掉扫描缓存。
     *
     * <p>安装/删除运行时之后必须调用：缓存 TTL 是 10 分钟，不失效的话
     * 用户刚装好 Java 回到列表却看不到，会以为装失败了。
     */
    public void invalidateCache() {
        cache = null;
    }

    /** 候选可执行文件及其来源。 */
    private record Candidate(Path executable, JavaDiscoverySource source) {
    }

    // ------------------------------------------------------------------
    //  候选收集
    // ------------------------------------------------------------------

    private List<Candidate> collectCandidates(ScanOptions options) {
        LinkedHashSet<Candidate> candidates = new LinkedHashSet<>();
        Set<Path> seen = new LinkedHashSet<>();

        // 1) JAVA_HOME
        addJavaHome(System.getenv("JAVA_HOME"), JavaDiscoverySource.JAVA_DISCOVERY_SOURCE_JAVA_HOME,
                candidates, seen);

        // 2) PATH
        String path = System.getenv("PATH");
        if (path != null) {
            for (String entry : path.split(java.io.File.pathSeparator)) {
                if (entry.isBlank()) {
                    continue;
                }
                try {
                    Path dir = Path.of(entry);
                    addIfJavaExecutable(dir, JavaDiscoverySource.JAVA_DISCOVERY_SOURCE_PATH, candidates, seen);
                } catch (RuntimeException e) {
                    LOG.debug("PATH 条目非法，已跳过：{}", entry);
                }
            }
        }

        // 3) Windows 注册表
        if (options.includeRegistryScan() && isWindows()) {
            for (Path home : registryJavaHomes()) {
                addJavaHome(home.toString(), JavaDiscoverySource.JAVA_DISCOVERY_SOURCE_WINDOWS_REGISTRY,
                        candidates, seen);
            }
        }

        // 4) 常见安装目录
        for (Path root : commonInstallRoots()) {
            collectFromTree(root, JavaDiscoverySource.JAVA_DISCOVERY_SOURCE_COMMON_DIRECTORY, candidates, seen);
        }

        // 5) 其它启动器自带运行时
        for (Path root : otherLauncherRuntimeRoots()) {
            collectFromTree(root, JavaDiscoverySource.JAVA_DISCOVERY_SOURCE_OTHER_LAUNCHER, candidates, seen);
        }

        // 6) 本启动器自带运行时
        if (bundledRuntimeRoot != null) {
            collectFromTree(bundledRuntimeRoot, JavaDiscoverySource.JAVA_DISCOVERY_SOURCE_LAUNCHER_BUNDLED,
                    candidates, seen);
        }

        // 7) 用户追加
        for (String extra : options.extraSearchPaths()) {
            if (extra == null || extra.isBlank()) {
                continue;
            }
            try {
                Path p = Path.of(extra.trim());
                // 既支持传 java 可执行文件，也支持传 JAVA_HOME
                Path asJava = isJavaExecutableName(p) ? p : p.resolve(binName());
                if (Files.isExecutable(asJava)) {
                    if (seen.add(normalize(asJava)) && candidates.size() < MAX_CANDIDATES) {
                        candidates.add(new Candidate(asJava,
                                JavaDiscoverySource.JAVA_DISCOVERY_SOURCE_USER_SPECIFIED));
                    }
                } else {
                    collectFromTree(p, JavaDiscoverySource.JAVA_DISCOVERY_SOURCE_USER_SPECIFIED,
                            candidates, seen);
                }
            } catch (RuntimeException e) {
                LOG.debug("追加路径非法，已跳过：{}", extra);
            }
        }

        return new ArrayList<>(candidates);
    }

    private void addJavaHome(String home, JavaDiscoverySource source,
                             Set<Candidate> candidates, Set<Path> seen) {
        if (home == null || home.isBlank()) {
            return;
        }
        try {
            Path dir = Path.of(home.trim());
            addIfJavaExecutable(dir.resolve("bin"), source, candidates, seen);
            addIfJavaExecutable(dir, source, candidates, seen);
        } catch (RuntimeException e) {
            LOG.debug("JAVA_HOME 非法，已跳过：{}", home);
        }
    }

    private void addIfJavaExecutable(Path dir, JavaDiscoverySource source,
                                     Set<Candidate> candidates, Set<Path> seen) {
        if (candidates.size() >= MAX_CANDIDATES) {
            return;
        }
        Path executable = dir.resolve(binName());
        if (!Files.isRegularFile(executable)) {
            return;
        }
        Path normalized = normalize(executable);
        if (seen.add(normalized)) {
            candidates.add(new Candidate(executable, source));
        }
    }

    /** 在目录树中浅层搜索 {@code bin/java}，深度受限以免全盘扫描。 */
    private void collectFromTree(Path root, JavaDiscoverySource source,
                                 Set<Candidate> candidates, Set<Path> seen) {
        if (root == null || !Files.isDirectory(root) || candidates.size() >= MAX_CANDIDATES) {
            return;
        }
        AtomicInteger visited = new AtomicInteger();
        try (var stream = Files.walk(root, MAX_WALK_DEPTH)) {
            stream.filter(Files::isDirectory)
                    .limit(4096)
                    .forEach(dir -> {
                        if (candidates.size() >= MAX_CANDIDATES) {
                            return;
                        }
                        visited.incrementAndGet();
                        Path executable = dir.resolve(binName());
                        if (Files.isRegularFile(executable)) {
                            Path normalized = normalize(executable);
                            if (seen.add(normalized)) {
                                candidates.add(new Candidate(executable, source));
                            }
                        }
                    });
        } catch (IOException | RuntimeException e) {
            LOG.debug("遍历目录失败，已跳过：{}", root);
        }
    }

    // ------------------------------------------------------------------
    //  平台相关位置
    // ------------------------------------------------------------------

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }

    private static String binName() {
        return isWindows() ? "java.exe" : "java";
    }

    private static boolean isJavaExecutableName(Path path) {
        String name = path.getFileName() == null ? "" : path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.equals("java") || name.equals("java.exe");
    }

    private static Path normalize(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }

    private static List<Path> commonInstallRoots() {
        List<Path> roots = new ArrayList<>();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            for (String pf : new String[]{
                    System.getenv("ProgramFiles"),
                    System.getenv("ProgramFiles(x86)"),
                    System.getenv("ProgramW6432")}) {
                if (pf == null || pf.isBlank()) {
                    continue;
                }
                for (String vendor : new String[]{
                        "Java", "Eclipse Adoptium", "Eclipse Foundation", "Microsoft", "Zulu",
                        "BellSoft", "Amazon Corretto", "IBM", "Semeru", "GraalVM",
                        "AdoptOpenJDK", "JetBrains"}) {
                    roots.add(Path.of(pf, vendor));
                }
            }
            String localAppData = System.getenv("LOCALAPPDATA");
            if (localAppData != null && !localAppData.isBlank()) {
                roots.add(Path.of(localAppData, "Programs", "Eclipse Adoptium"));
                roots.add(Path.of(localAppData, "Programs", "Microsoft"));
                roots.add(Path.of(localAppData, "Programs", "Zulu"));
                roots.add(Path.of(localAppData, "Programs", "Amazon Corretto"));
                roots.add(Path.of(localAppData, "JetBrains", "Toolbox", "apps"));
            }
        } else if (os.contains("mac")) {
            roots.add(Path.of("/Library/Java/JavaVirtualMachines"));
            roots.add(Path.of(System.getProperty("user.home", "."), "Library", "Java",
                    "JavaVirtualMachines"));
            roots.add(Path.of("/opt/homebrew/opt/openjdk"));
            roots.add(Path.of("/usr/local/opt/openjdk"));
        } else {
            roots.add(Path.of("/usr/lib/jvm"));
            roots.add(Path.of("/usr/java"));
            roots.add(Path.of("/opt/java"));
        }
        return roots;
    }

    /** 其它启动器可能自带的运行时（官方启动器 / 第三方启动器）。 */
    private static List<Path> otherLauncherRuntimeRoots() {
        List<Path> roots = new ArrayList<>();
        String home = System.getProperty("user.home", ".");
        // 官方启动器
        Path minecraft = Path.of(home, "AppData", "Roaming", ".minecraft", "runtime");
        roots.add(minecraft);
        roots.add(Path.of(home, ".minecraft", "runtime"));
        // 第三方启动器常见的 Java 存放目录
        roots.add(Path.of(home, ".hmcl", "java"));
        return roots;
    }

    /**
     * 用 {@code reg query} 读取注册表中的 JavaHome。
     *
     * <p>Java 没有跨平台的注册表 API（JNI 除外），这里调用系统自带的 {@code reg}，
     * 一条命令递归取全部 {@code JavaHome} 值，比逐个枚举子键更快也更稳。
     */
    private List<Path> registryJavaHomes() {
        List<Path> homes = new ArrayList<>();
        String[] queries = {
                "HKLM\\SOFTWARE\\JavaSoft",
                "HKLM\\SOFTWARE\\WOW6432Node\\JavaSoft",
                "HKLM\\SOFTWARE\\Eclipse Adoptium",
                "HKLM\\SOFTWARE\\Eclipse Foundation",
                "HKLM\\SOFTWARE\\Microsoft\\JDK",
                "HKLM\\SOFTWARE\\Azul Systems\\Zulu",
                "HKLM\\SOFTWARE\\Amazon Corretto",
                "HKLM\\SOFTWARE\\BellSoft",
                "HKCU\\SOFTWARE\\JavaSoft",
        };
        for (String key : queries) {
            try {
                String output = runCommand(List.of("reg", "query", key, "/s", "/v", "JavaHome"));
                if (output == null) {
                    continue;
                }
                for (String line : output.split("\\R")) {
                    if (!line.contains("JavaHome")) {
                        continue;
                    }
                    // 形如：    JavaHome    REG_SZ    C:\Program Files\Java\jdk-21
                    String[] cells = line.trim().split("\\s{2,}");
                    if (cells.length < 3) {
                        continue;
                    }
                    String value = cells[cells.length - 1].trim();
                    if (value.startsWith("C:\\") || value.startsWith("D:\\")) {
                        homes.add(Path.of(value));
                    }
                }
            } catch (RuntimeException e) {
                LOG.debug("注册表查询失败（可忽略）：{}", key);
            }
        }
        LOG.debug("注册表发现 {} 个 JavaHome", homes.size());
        return homes;
    }

    private static String runCommand(List<String> command) {
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            String output;
            try (InputStream in = process.getInputStream()) {
                output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!process.waitFor(8, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            return process.exitValue() == 0 ? output : null;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return null;
        }
    }

    // ------------------------------------------------------------------
    //  并行探测
    // ------------------------------------------------------------------

    private List<JavaRuntimeInfo> probeAll(List<Candidate> candidates, long timeoutMs) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        List<JavaRuntimeInfo> result = new ArrayList<>(candidates.size());
        try (ExecutorService pool = Executors.newThreadPerTaskExecutor(
                Thread.ofVirtual().name("dendrite-java-probe-", 0).factory())) {

            List<Future<JavaRuntimeInfo>> futures = new ArrayList<>(candidates.size());
            for (Candidate candidate : candidates) {
                futures.add(pool.submit(() -> probe(candidate)));
            }
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(2000, timeoutMs));
            for (Future<JavaRuntimeInfo> future : futures) {
                long remaining = deadline - System.nanoTime();
                try {
                    JavaRuntimeInfo info = remaining > 0
                            ? future.get(remaining, TimeUnit.NANOSECONDS)
                            : future.get();
                    if (info != null) {
                        result.add(info);
                    }
                } catch (java.util.concurrent.TimeoutException e) {
                    future.cancel(true);
                    LOG.warn("Java 探测超时，已跳过");
                } catch (Exception e) {
                    LOG.debug("Java 探测失败：{}", e.toString());
                }
            }
        }
        return result;
    }

    private JavaRuntimeInfo probe(Candidate candidate) {
        long startedAt = System.nanoTime();
        Process process = null;
        try {
            process = new ProcessBuilder(candidate.executable().toString(), "-version")
                    .redirectErrorStream(true)
                    .start();
            String output;
            try (InputStream in = process.getInputStream()) {
                output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!process.waitFor(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                return null;
            }
            if (process.exitValue() != 0) {
                return null;
            }

            JavaRuntimeInfo.ParsedVersion parsed = JavaRuntimeInfo.parseVersionOutput(output);
            if (parsed == null) {
                LOG.warn("无法解析 java -version 输出：{}", candidate.executable());
                return null;
            }

            Path executable = normalize(candidate.executable());
            Path home = executable.getParent() != null ? executable.getParent().getParent() : null;

            return new JavaRuntimeInfo(
                    executable,
                    home,
                    parsed.vendor(),
                    parsed.versionString(),
                    parsed.majorVersion(),
                    parsed.arch(),
                    parsed.is64Bit(),
                    candidate.source(),
                    parsed.features(),
                    (System.nanoTime() - startedAt) / 1_000_000L);
        } catch (IOException e) {
            LOG.debug("无法执行 {}：{}", candidate.executable(), e.toString());
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }
}
