package org.dendrite.core.instance;

import com.google.gson.JsonObject;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.proto.v1.LoaderKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

/**
 * 只读的实例扫描器：「扫描优先，清单叠加」里的**扫描那一半**。
 *
 * <p>契约对齐 HMCL（{@code DefaultGameRepository.refreshRepository}，只参考行为）：
 * <ol>
 *   <li>{@code <gameDir>/versions/} 下每个子目录 = 一个候选；{@code bin/minecraft.jar}
 *       存在时额外识别 Classic 老布局；</li>
 *   <li>清单查找走 {@link VersionManifestLocator} 的回退规则（不重命名磁盘文件）；</li>
 *   <li>并行扫描（Java 21 虚拟线程），单目录失败不阻塞整批；失败进「识别问题」列表；</li>
 *   <li>增量缓存：目录/清单的 mtime + size 未变时不重新解析（1000 目录重扫不重解析）；</li>
 *   <li>识别全程只读：不创建、不删除、不改名、不写任何磁盘文件。</li>
 * </ol>
 *
 * <p>性能设计（1000 目录首屏 &lt; 1.5s 的关键）：
 * <ul>
 *   <li>缓存命中判定只用 {@link Files#readAttributes} 的**一次**系统调用同时拿到
 *       mtime + size + isRegularFile（避免 mtime/size 两次 stat）；</li>
 *   <li>缓存命中在**当前线程顺序判定**，只有未命中的目录才丢给虚拟线程并行解析——
 *       避免「1000 个全部命中的目录也创建 1000 个并发任务」的调度开销；</li>
 *   <li>解析结果里带上清单 mtime，构建条目时不再重复 stat。</li>
 * </ul>
 *
 * <p>线程安全：{@link #scan()} 可被多个 gRPC 线程并发调用；缓存是并发 Map，
 * 同一目录可能被并行解析两次，但结果一致（幂等），无需加锁。
 */
public final class InstanceScanner {

    private static final Logger LOG = LoggerFactory.getLogger(InstanceScanner.class);

    /** Classic 布局在列表里的稳定 ID（HMCL 同样使用这个名字）。 */
    public static final String CLASSIC_ID = "Classic";

    private static final String CLASSIC_JAR = "minecraft.jar";

    private final GameDirectory game;
    private final ConcurrentHashMap<Path, Cached> cache = new ConcurrentHashMap<>();

    public InstanceScanner(GameDirectory game) {
        if (game == null) {
            throw new IllegalArgumentException("扫描器需要游戏目录");
        }
        this.game = game;
    }

    public GameDirectory game() {
        return game;
    }

    // ------------------------------------------------------------------
    //  对外入口
    // ------------------------------------------------------------------

    /** 扫描当前游戏目录；返回可玩条目（含 Classic）、识别问题与统计。 */
    public InstanceScanResult scan() {
        long startedNs = System.nanoTime();
        long scannedAtMs = System.currentTimeMillis();
        Path versionsDir = game.versionsDir();
        List<Path> dirs = listVersionDirectories(versionsDir);

        List<Outcome> outcomes = new ArrayList<>(dirs.size());
        List<Path> misses = new ArrayList<>();
        int cacheHits = 0;
        for (Path dir : dirs) {
            Outcome cached = tryCached(dir);
            if (cached != null) {
                outcomes.add(cached);
                cacheHits++;
            } else {
                misses.add(dir);
            }
        }
        if (!misses.isEmpty()) {
            try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                List<Future<Outcome>> futures = new ArrayList<>(misses.size());
                for (Path dir : misses) {
                    futures.add(executor.submit(() -> probeDirectory(versionsDir, dir)));
                }
                for (Future<Outcome> future : futures) {
                    try {
                        outcomes.add(future.get());
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        LOG.warn("实例扫描被中断，返回已完成的部分结果");
                        break;
                    } catch (ExecutionException e) {
                        LOG.warn("实例扫描出现未预期异常：{}",
                                e.getCause() == null ? e.toString() : e.getCause().toString());
                    }
                }
            }
        }
        outcomes.sort(Comparator.comparing(outcome -> outcome.dir().toString()));

        Map<String, Probe> probed = new HashMap<>();
        int failedDirectories = 0;
        for (Outcome outcome : outcomes) {
            if (outcome.probe().ok()) {
                probed.put(outcome.id(), outcome.probe());
            } else {
                failedDirectories++;
            }
        }

        List<InstanceScanEntry> entries = new ArrayList<>(outcomes.size() + 1);
        List<InstanceScanIssue> issues = new ArrayList<>();
        for (Outcome outcome : outcomes) {
            Probe probe = outcome.probe();
            if (!probe.ok()) {
                issues.add(InstanceScanIssue.blocking(outcome.dir(), outcome.id(),
                        probe.manifestPath(), probe.failureKind(), probe.failureMessage(),
                        probe.failureDetail()));
                continue;
            }
            InstanceScanEntry entry = buildEntry(versionsDir, outcome, probed, issues);
            if (entry != null) {
                entries.add(entry);
            }
        }

        int classicInstances = 0;
        Path classicJar = game.root().resolve("bin").resolve(CLASSIC_JAR);
        BasicFileAttributes classicAttrs = attributes(classicJar);
        if (classicAttrs != null && classicAttrs.isRegularFile()
                && entries.stream().noneMatch(entry -> entry.id().equals(CLASSIC_ID))) {
            entries.add(new InstanceScanEntry(
                    CLASSIC_ID, "", LoaderKind.LOADER_KIND_VANILLA, "", "",
                    classicJar.getParent(), null, false,
                    classicJar, true, false, true, classicAttrs.lastModifiedTime().toMillis()));
            classicInstances = 1;
        }

        entries.sort(Comparator.comparing(InstanceScanEntry::id));
        issues.sort(Comparator.comparing((InstanceScanIssue issue) ->
                        issue.directory() == null ? "" : issue.directory().toString())
                .thenComparing(issue -> issue.kind().ordinal()));

        return new InstanceScanResult(entries, issues,
                new InstanceScanStats(game.root().toString(), dirs.size(),
                        cacheHits, failedDirectories, elapsedMs(startedNs),
                        scannedAtMs, cacheHits > 0, classicInstances));
    }

    /** 扫描并查找单个版本 ID（叠加层/启动路径用）。 */
    public Optional<InstanceScanEntry> find(String id) {
        return scan().byId(id);
    }

    /** 清空增量缓存（切换游戏目录/测试用）。 */
    public void clearCache() {
        cache.clear();
    }

    /** 当前缓存条目数（诊断/测试用）。 */
    public int cacheSize() {
        return cache.size();
    }

    // ------------------------------------------------------------------
    //  缓存
    // ------------------------------------------------------------------

    private record Signature(Path manifestPath, long manifestMtimeMs, long manifestSize,
                             long dirMtimeMs) {
        /** 常规清单的签名：只关心清单本身（图标/存档变化不该导致重新解析）。 */
        static Signature conventional(Path manifest, long mtime, long size) {
            return new Signature(manifest, mtime, size, -1L);
        }
    }

    private record Probe(Path manifestPath,
                         boolean conventional,
                         VersionManifestLocator.Summary summary,
                         InstanceScanIssue.Kind failureKind,
                         String failureMessage,
                         String failureDetail,
                         boolean nestedVersion,
                         long manifestMtimeMs) {

        boolean ok() {
            return failureKind == null;
        }

        static Probe failure(InstanceScanIssue.Kind kind, String message, String detail,
                             boolean nestedVersion) {
            return new Probe(null, false, null, kind, message, detail, nestedVersion, 0L);
        }

        Probe withNested(boolean nested) {
            return new Probe(manifestPath, conventional, summary, failureKind, failureMessage,
                    failureDetail, nested, manifestMtimeMs);
        }
    }

    private record Cached(Signature signature, Probe probe) {
    }

    private record Outcome(Path dir, String id, long dirMtimeMs, boolean cacheHit, Probe probe) {
    }

    /**
     * 仅用文件系统元数据判断缓存是否仍然有效（不解析 JSON）。
     *
     * @return 命中的结果；null = 需要重新探测
     */
    private Outcome tryCached(Path dir) {
        String id = dir.getFileName().toString();
        Cached cached = cache.get(dir);
        if (cached == null) {
            return null;
        }
        BasicFileAttributes dirAttrs = attributes(dir);
        if (dirAttrs == null || !dirAttrs.isDirectory()) {
            cache.remove(dir);
            return null;
        }
        long dirMtime = dirAttrs.lastModifiedTime().toMillis();
        Path conventional = dir.resolve(id + ".json");
        Signature conventionalSignature = signature(conventional, false, 0L);
        if (conventionalSignature != null) {
            if (cached.signature().equals(conventionalSignature)) {
                return new Outcome(dir, id, dirMtime, true, cached.probe());
            }
            return null;
        }
        Probe previous = cached.probe();
        if (previous.manifestPath() != null) {
            Signature signature = signature(previous.manifestPath(), true, dirMtime);
            if (signature != null && cached.signature().equals(signature)) {
                return new Outcome(dir, id, dirMtime, true, previous);
            }
            return null;
        }
        // 没有清单的坏目录：目录内容没变就不用再列一遍（1000 个坏目录也扛得住）。
        if (cached.signature().dirMtimeMs() == dirMtime) {
            return new Outcome(dir, id, dirMtime, true, previous);
        }
        return null;
    }

    private static Signature signature(Path manifest, boolean includeDirMtime, long dirMtime) {
        BasicFileAttributes attrs = attributes(manifest);
        if (attrs == null || !attrs.isRegularFile()) {
            return null;
        }
        return new Signature(manifest, attrs.lastModifiedTime().toMillis(), attrs.size(),
                includeDirMtime ? dirMtime : -1L);
    }

    // ------------------------------------------------------------------
    //  单目录扫描（缓存未命中）
    // ------------------------------------------------------------------

    private Outcome probeDirectory(Path versionsDir, Path dir) {
        String id = dir.getFileName().toString();
        long dirMtime = mtime(dir);
        boolean nested = Files.isDirectory(dir.resolve("versions"));
        if (!VersionManifestLocator.isValidId(id)) {
            return new Outcome(dir, id, dirMtime, false, Probe.failure(
                    InstanceScanIssue.Kind.INVALID_ID,
                    "版本目录名不是合法 ID：" + id, "", nested));
        }

        Path conventional = dir.resolve(id + ".json");
        Signature conventionalSignature = signature(conventional, false, 0L);
        if (conventionalSignature != null) {
            Probe probe = parse(conventional, true, nested,
                    conventionalSignature.manifestMtimeMs());
            cache.put(dir, new Cached(conventionalSignature, probe));
            return new Outcome(dir, id, dirMtime, false, probe);
        }

        try {
            VersionManifestLocator.Found found = VersionManifestLocator.find(versionsDir, id);
            Signature signature = signature(found.manifestPath(), true, dirMtime);
            if (signature == null) {
                throw new VersionManifestLocator.LocateException(
                        VersionManifestLocator.LocateProblem.IO_ERROR,
                        "版本清单不可读：" + found.manifestPath());
            }
            Probe probe = parse(found.manifestPath(), found.conventional(), nested,
                    signature.manifestMtimeMs());
            cache.put(dir, new Cached(signature, probe));
            return new Outcome(dir, id, dirMtime, false, probe);
        } catch (VersionManifestLocator.LocateException e) {
            Probe probe = Probe.failure(mapLocateProblem(e.kind()), e.message(), e.detail(), nested);
            cache.put(dir, new Cached(new Signature(null, 0, 0, dirMtime), probe));
            return new Outcome(dir, id, dirMtime, false, probe);
        }
    }

    private static InstanceScanIssue.Kind mapLocateProblem(VersionManifestLocator.LocateProblem problem) {
        return switch (problem) {
            case INVALID_ID -> InstanceScanIssue.Kind.INVALID_ID;
            case EMPTY_DIRECTORY -> InstanceScanIssue.Kind.EMPTY_DIRECTORY;
            case NO_MANIFEST -> InstanceScanIssue.Kind.NO_MANIFEST;
            case MALFORMED_MANIFEST -> InstanceScanIssue.Kind.MALFORMED_MANIFEST;
            case IO_ERROR -> InstanceScanIssue.Kind.IO_ERROR;
        };
    }

    private static Probe parse(Path manifestPath, boolean conventional, boolean nested,
                               long manifestMtimeMs) {
        try {
            JsonObject json = VersionManifestLocator.read(manifestPath);
            return new Probe(manifestPath, conventional,
                    VersionManifestLocator.summarize(json), null, "", "", nested,
                    manifestMtimeMs);
        } catch (VersionManifestLocator.ManifestException e) {
            return new Probe(manifestPath, conventional, null,
                    InstanceScanIssue.Kind.MALFORMED_MANIFEST, e.getMessage(), e.detail(), nested,
                    manifestMtimeMs);
        }
    }

    // ------------------------------------------------------------------
    //  条目构建（链解析 + 加载器/主 jar/问题）
    // ------------------------------------------------------------------

    private InstanceScanEntry buildEntry(Path versionsDir, Outcome outcome,
                                         Map<String, Probe> probed,
                                         List<InstanceScanIssue> issues) {
        String id = outcome.id();
        Probe leafProbe = outcome.probe();
        List<VersionManifestLocator.ChainEntry> chainEntries = new ArrayList<>();
        List<VersionManifestLocator.ChainIssue> chainIssues = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<String> chainPath = new ArrayList<>();
        boolean complete = true;

        String currentId = id;
        Probe current = leafProbe;
        while (true) {
            seen.add(currentId);
            chainPath.add(currentId);
            chainEntries.add(new VersionManifestLocator.ChainEntry(
                    currentId, current.manifestPath(), current.conventional(), current.summary()));
            String parent = current.summary().inheritsFrom();
            if (parent.isEmpty()) {
                break;
            }
            if (!VersionManifestLocator.isValidId(parent)) {
                chainIssues.add(new VersionManifestLocator.ChainIssue(
                        VersionManifestLocator.ChainIssue.Kind.MISSING_PARENT, currentId,
                        "inheritsFrom 不是合法的版本 ID：" + parent));
                complete = false;
                break;
            }
            if (!seen.add(parent)) {
                chainIssues.add(new VersionManifestLocator.ChainIssue(
                        VersionManifestLocator.ChainIssue.Kind.CYCLE, currentId,
                        "版本清单的 inheritsFrom 形成环：" + String.join(" → ", chainPath)
                                + " → " + parent));
                complete = false;
                break;
            }
            Probe parentProbe = probed.get(parent);
            if (parentProbe == null) {
                chainIssues.add(new VersionManifestLocator.ChainIssue(
                        VersionManifestLocator.ChainIssue.Kind.MISSING_PARENT, currentId,
                        "inheritsFrom 指向的版本不存在：" + parent));
                complete = false;
                break;
            }
            if (chainEntries.size() >= VersionManifestLocator.MAX_CHAIN_DEPTH) {
                chainIssues.add(new VersionManifestLocator.ChainIssue(
                        VersionManifestLocator.ChainIssue.Kind.CYCLE, currentId,
                        "inheritsFrom 链超过 " + VersionManifestLocator.MAX_CHAIN_DEPTH + " 层，按损坏处理"));
                complete = false;
                break;
            }
            currentId = parent;
            current = parentProbe;
        }

        VersionManifestLocator.Chain chain =
                new VersionManifestLocator.Chain(List.copyOf(chainEntries), chainIssues, complete);
        InstanceLoaderDetector.Detection detection = InstanceLoaderDetector.detect(id, chain);
        VersionManifestLocator.ChainEntry leaf = chain.leaf();
        Path primaryJar = VersionManifestLocator.primaryJarPath(
                versionsDir, leaf.manifestPath(), leaf.summary());
        BasicFileAttributes jarAttributes = attributes(primaryJar);
        boolean hasPrimaryJar = jarAttributes != null && jarAttributes.isRegularFile();

        long lastModifiedMs = Math.max(outcome.dirMtimeMs(), leafProbe.manifestMtimeMs());
        if (hasPrimaryJar) {
            lastModifiedMs = Math.max(lastModifiedMs, jarAttributes.lastModifiedTime().toMillis());
        }

        for (VersionManifestLocator.ChainIssue issue : chainIssues) {
            boolean cycle = issue.kind() == VersionManifestLocator.ChainIssue.Kind.CYCLE;
            issues.add(InstanceScanIssue.warning(outcome.dir(), id, leaf.manifestPath(),
                    cycle ? InstanceScanIssue.Kind.PARENT_CYCLE : InstanceScanIssue.Kind.MISSING_PARENT,
                    issue.detail(), ""));
        }
        // 缺主 jar：只有「本应自带 jar 的根版本」或「jar 字段指向了不存在的文件」才算问题；
        // Fabric/Quilt 这类 inheritsFrom 子版本本来就不带 jar，不该刷屏。
        boolean expectsOwnJar = leaf.summary().inheritsFrom().isEmpty()
                || !leaf.summary().jar().isEmpty();
        if (!hasPrimaryJar && expectsOwnJar) {
            issues.add(InstanceScanIssue.warning(outcome.dir(), id, leaf.manifestPath(),
                    InstanceScanIssue.Kind.MISSING_PRIMARY_JAR,
                    "缺少主 jar：" + primaryJar, ""));
        }
        if (leafProbe.nestedVersion()) {
            issues.add(InstanceScanIssue.warning(outcome.dir(), id, leaf.manifestPath(),
                    InstanceScanIssue.Kind.NESTED_VERSION,
                    "版本目录里嵌套了 versions/ 子目录，扫描不会递归进去：" + outcome.dir(),
                    ""));
        }

        return new InstanceScanEntry(
                id,
                detection.gameVersion(),
                detection.loader(),
                detection.loaderVersion(),
                detection.mainClass(),
                outcome.dir(),
                leaf.manifestPath(),
                leaf.conventional(),
                primaryJar,
                hasPrimaryJar,
                detection.hasOptifine(),
                false,
                lastModifiedMs);
    }

    // ------------------------------------------------------------------
    //  工具
    // ------------------------------------------------------------------

    private static List<Path> listVersionDirectories(Path versionsDir) {
        if (!Files.isDirectory(versionsDir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(versionsDir)) {
            return stream.filter(Files::isDirectory)
                    .sorted(Comparator.comparing(path -> path.getFileName().toString()))
                    .toList();
        } catch (IOException e) {
            LOG.warn("列出 versions/ 失败：{}（{}）", versionsDir, e.toString());
            return List.of();
        }
    }

    /** 一次系统调用同时拿到 mtime/size/isRegularFile（Windows 上每次 stat 都不便宜）。 */
    private static BasicFileAttributes attributes(Path path) {
        if (path == null) {
            return null;
        }
        try {
            return Files.readAttributes(path, BasicFileAttributes.class);
        } catch (IOException e) {
            return null;
        }
    }

    private static long mtime(Path path) {
        BasicFileAttributes attrs = attributes(path);
        return attrs == null ? 0 : attrs.lastModifiedTime().toMillis();
    }

    private static long elapsedMs(long startedNs) {
        return Math.max(0, (System.nanoTime() - startedNs) / 1_000_000L);
    }
}
