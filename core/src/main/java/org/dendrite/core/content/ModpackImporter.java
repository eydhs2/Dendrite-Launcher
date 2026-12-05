package org.dendrite.core.content;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.dendrite.core.download.DownloadSpec;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.ResumableDownloader;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.install.InstallCancelledException;
import org.dendrite.core.install.ForgeInstaller;
import org.dendrite.core.install.MetaLoaderInstaller;
import org.dendrite.core.install.VanillaInstaller;
import org.dendrite.core.instance.Instance;
import org.dendrite.core.instance.InstanceStore;
import org.dendrite.proto.v1.DownloadSource;
import org.dendrite.proto.v1.FileTransferProgress;
import org.dendrite.proto.v1.InstallProgress;
import org.dendrite.proto.v1.InstallStage;
import org.dendrite.proto.v1.InstallSummary;
import org.dendrite.proto.v1.LoaderKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 整合包导入：**Modrinth `.mrpack`** 与 **CurseForge zip**（zip + `manifest.json`）。
 *
 * <p>一个整合包的完整导入其实是四件事串起来：
 * <ol>
 *   <li><b>读索引</b>：两种格式统一成一份内部 {@code PackSpec}——
 *       `.mrpack` 读 {@code modrinth.index.json}（自带下载地址与落盘路径），
 *       CurseForge zip 读 {@code manifest.json}（只有 projectID+fileID，要回查接口）；</li>
 *   <li><b>备好运行环境</b>：原版没装就装原版；加载器按类型分流——
 *       Fabric/Quilt 走 {@link MetaLoaderInstaller}（自己拼版本 JSON），
 *       Forge/NeoForge 走 {@link ForgeInstaller}（跑官方 installer），不另写一遍流水线；</li>
 *   <li><b>拉文件</b>：按 {@code files[].path} 原样落到**实例数据目录**下，
 *       并挡住 {@code ../} 路径穿越；</li>
 *   <li><b>铺 overrides</b>：整合包自带的 {@code overrides/} 与 {@code client-overrides/}
 *       是作者预置的 config、资源包、按键设置，直接覆盖到实例目录。</li>
 * </ol>
 *
 * <p>设计取舍：**不把 mods 装进共享目录**。整合包天然是"一整个实例"，
 * 所以永远按 {@link GameDirectory.Isolation#ISOLATED} 落到 {@code versions/<id>/}，
 * 与其它实例互不污染。
 */
public final class ModpackImporter {

    private static final Logger LOG = LoggerFactory.getLogger(ModpackImporter.class);

    /** 索引文件名（Modrinth 规范固定）。 */
    private static final String INDEX_NAME = "modrinth.index.json";
    /** CurseForge 整合包的清单名。 */
    private static final String CURSEFORGE_MANIFEST = "manifest.json";
    /** 作者预置内容目录。 */
    private static final List<String> OVERRIDE_DIRS = List.of("overrides/", "client-overrides/");

    private final GameDirectory game;
    private final MirrorRules mirrors;
    private final ResumableDownloader downloader;
    private final InstanceStore instanceStore;
    private final VanillaInstaller vanillaInstaller;
    private final MetaLoaderInstaller metaInstaller;
    /** 可为 null：为空时 Forge/NeoForge 补齐改用当前 JVM 的 Java（够跑 installer）。 */
    private final org.dendrite.core.java.JavaDiscovery javaDiscovery;
    /** CurseForge 整合包要按 projectID+fileID 回查文件；离线测试可注入替身。 */
    private final CurseForgeClient curseForge;

    public ModpackImporter(GameDirectory game, MirrorRules mirrors, ResumableDownloader downloader,
                           InstanceStore instanceStore) {
        this(game, mirrors, downloader, instanceStore, null);
    }

    public ModpackImporter(GameDirectory game, MirrorRules mirrors, ResumableDownloader downloader,
                           InstanceStore instanceStore,
                           org.dendrite.core.java.JavaDiscovery javaDiscovery) {
        this.game = game;
        this.mirrors = mirrors;
        this.downloader = downloader;
        this.instanceStore = instanceStore;
        this.vanillaInstaller = new VanillaInstaller(mirrors, downloader, game);
        this.metaInstaller = new MetaLoaderInstaller(mirrors, downloader, game);
        this.javaDiscovery = javaDiscovery;
        // 免 Key 镜像即可查文件；有 Key 的用户走 ContentServiceImpl 的实例，这里保持默认
        this.curseForge = new CurseForgeClient("");
    }

    /** 导入结果。 */
    public record Outcome(
            String instanceId,
            String instanceName,
            String versionId,
            String minecraftVersion,
            LoaderKind loader,
            String loaderVersion,
            int fileCount,
            int overriddenCount,
            long downloadedBytes,
            List<String> warnings) {
    }

    /** 导入参数。 */
    public record ImportParams(
            Path modpackFile,
            String instanceName,
            boolean installAssets,
            boolean overwrite,
            MirrorRules.Mode mirrorMode,
            int maxConcurrency) {

        public ImportParams {
            if (modpackFile == null) {
                throw new IllegalArgumentException("必须提供整合包文件");
            }
            if (mirrorMode == null) {
                mirrorMode = MirrorRules.Mode.PREFER_MIRROR;
            }
            if (maxConcurrency <= 0) {
                maxConcurrency = 8;
            }
        }
    }

    /**
     * 执行导入。
     *
     * @param emit      进度回调（调用方补 task_id / sequence）
     * @param cancelled 取消检查
     */
    public Outcome importPack(ImportParams params, Consumer<InstallProgress> emit,
                              BooleanSupplier cancelled) throws IOException {

        Path modpack = params.modpackFile();
        if (!Files.isRegularFile(modpack)) {
            throw new IOException("整合包文件不存在：" + modpack);
        }

        List<String> warnings = new ArrayList<>();
        long startedAt = System.nanoTime();

        emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.01, "正在读取整合包索引…"));

        PackSpec index = readSpec(modpack, warnings, emit);

        emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.03,
                "整合包：" + index.name() + "（MC " + index.minecraftVersion() + "，"
                        + index.files().size() + " 个文件）"));

        if (!index.unsupportedLoaders().isEmpty()) {
            warnings.add("该整合包声明的加载器本启动器还不能自动安装："
                    + String.join("、", index.unsupportedLoaders())
                    + "。模组与配置已就位，但需要自行补齐加载器后才能启动。");
        }

        checkCancelled(cancelled);

        // ---- 阶段 2：备好原版 ----
        String minecraftVersion = index.minecraftVersion();
        Path vanillaJson = game.versionDir(minecraftVersion).resolve(minecraftVersion + ".json");
        if (!Files.isRegularFile(vanillaJson)) {
            emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.05,
                    "该整合包需要 Minecraft " + minecraftVersion + "，正在安装原版…"));
            vanillaInstaller.install(
                    new VanillaInstaller.InstallParams(minecraftVersion, params.installAssets(), true,
                            params.mirrorMode(), params.maxConcurrency()),
                    progress -> emit.accept(rebased(progress, 0.05, 0.35)),
                    cancelled);
        } else {
            emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.10,
                    "Minecraft " + minecraftVersion + " 已安装，跳过原版下载"));
        }

        checkCancelled(cancelled);

        // ---- 阶段 3：备好加载器 ----
        String versionId = minecraftVersion;
        LoaderKind loader = LoaderKind.LOADER_KIND_VANILLA;
        String loaderVersion = "";

        if ("forge".equals(index.loaderId()) || "neoforge".equals(index.loaderId())) {
            // Forge / NeoForge 走官方 installer：不需要我们再拼一遍 processors 流水线
            ForgeInstaller.Flavor forgeFlavor = "forge".equals(index.loaderId())
                    ? ForgeInstaller.Flavor.FORGE : ForgeInstaller.Flavor.NEOFORGE;
            loader = forgeFlavor.kind();
            emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.30,
                    "该整合包需要 " + forgeFlavor.displayName() + " "
                            + index.loaderVersion() + "，正在运行官方安装器…"));
            String javaPath = pickJava(minecraftVersion);
            if (javaPath == null) {
                throw new IOException("没有找到可用的 Java，无法运行 "
                        + forgeFlavor.displayName() + " 安装器；请先在「Java 管理」里准备 Java");
            }
            ForgeInstaller forgeInstaller = new ForgeInstaller(mirrors, downloader, game);
            ForgeInstaller.InstallOutcome outcome = forgeInstaller.install(
                    forgeFlavor,
                    new ForgeInstaller.InstallParams(minecraftVersion,
                            index.loaderVersion(), javaPath,
                            MirrorRules.Mode.PREFER_OFFICIAL, 0),
                    progress -> emit.accept(rebased(progress, 0.30, 0.62)),
                    cancelled);
            versionId = outcome.versionId();
            loaderVersion = outcome.loaderVersion();
            warnings.addAll(outcome.warnings());
        } else if (index.loaderId() != null) {
            loader = "quilt".equals(index.loaderId())
                    ? LoaderKind.LOADER_KIND_QUILT
                    : LoaderKind.LOADER_KIND_FABRIC;
            MetaLoaderInstaller.Flavor flavor = MetaLoaderInstaller.Flavor.of(loader);
            if (flavor != null) {
                emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.36,
                        "该整合包需要 " + flavor.displayName() + " "
                                + index.loaderVersion() + "，正在安装加载器…"));
                MetaLoaderInstaller.InstallOutcome outcome = metaInstaller.install(
                        flavor,
                        new MetaLoaderInstaller.InstallParams(minecraftVersion,
                                index.loaderVersion(), params.mirrorMode(), params.maxConcurrency()),
                        progress -> emit.accept(rebased(progress, 0.36, 0.62)),
                        cancelled);
                versionId = outcome.versionId();
                loaderVersion = outcome.loaderVersion();
                warnings.addAll(outcome.warnings());
            }
        } else if (index.unsupportedLoaders().isEmpty()) {
            emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.36,
                    "整合包未声明加载器，按原版处理"));
        }

        checkCancelled(cancelled);

        // ---- 阶段 4：建实例 ----
        String instanceName = params.instanceName() == null || params.instanceName().isBlank()
                ? (index.name().isBlank() ? "整合包 " + minecraftVersion : index.name())
                : params.instanceName().trim();
        instanceName = uniqueInstanceName(instanceName, params.overwrite());

        Instance instance = instanceStore.put(
                Instance.create(instanceName, versionId, GameDirectory.Isolation.ISOLATED));
        LOG.info("整合包实例已创建：{} ({})", instanceName, instance.id());

        Path dataDir = game.instanceDataDir(versionId, GameDirectory.Isolation.ISOLATED);
        Files.createDirectories(dataDir);

        // ---- 阶段 5：下载整合包文件 ----
        long downloadedBytes = 0;
        int downloaded = 0;
        int skipped = 0;
        List<ModpackIndex.Entry> toDownload = new ArrayList<>();
        for (ModpackIndex.Entry entry : index.files()) {
            if (!entry.clientSupported()) {
                skipped++;
                continue;
            }
            if (entry.url() == null || entry.url().isBlank()) {
                warnings.add("缺少下载地址，已跳过：" + entry.path());
                skipped++;
                continue;
            }
            Path destination = safeResolve(dataDir, entry.path());
            if (destination == null) {
                warnings.add("路径非法，已跳过：" + entry.path());
                skipped++;
                continue;
            }
            toDownload.add(entry);
        }

        int total = toDownload.size();
        emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING_DEPENDENCIES, 0.63,
                "需要下载 " + total + " 个文件" + (skipped > 0 ? "（跳过 " + skipped + " 个）" : "")));

        for (int i = 0; i < total; i++) {
            checkCancelled(cancelled);
            ModpackIndex.Entry entry = toDownload.get(i);
            Path destination = safeResolve(dataDir, entry.path());
            if (destination == null) {
                continue;
            }
            Files.createDirectories(destination.getParent());

            double overall = 0.63 + 0.32 * ((double) i / Math.max(1, total));
            String fileName = destination.getFileName().toString();
            emit.accept(stage(InstallStage.INSTALL_STAGE_DOWNLOADING, overall,
                    "正在下载 " + fileName + "（" + (i + 1) + "/" + total + "）"));

            int index2 = i + 1;
            try {
                var result = downloader.download(
                        new DownloadSpec(
                                fileName,
                                mirrors.resolve(entry.url(), MirrorRules.Mode.PREFER_OFFICIAL),
                                destination,
                                entry.sha1() == null || entry.sha1().length() != 40
                                        ? null : entry.sha1().toLowerCase(Locale.ROOT),
                                entry.size()),
                        progress -> emit.accept(InstallProgress.newBuilder()
                                .setStage(InstallStage.INSTALL_STAGE_DOWNLOADING)
                                .setStageProgress(progress.ratio() < 0 ? 0 : progress.ratio())
                                .setOverallProgress(overall)
                                .setMessage("正在下载 " + fileName)
                                .setTransfer(FileTransferProgress.newBuilder()
                                        .setCurrentFile(fileName)
                                        .setBytesReceived(progress.bytesDownloaded())
                                        .setBytesTotal(progress.bytesTotal())
                                        .setFilesCompleted(index2 - 1)
                                        .setFilesTotal(total)
                                        .setBytesPerSecond(progress.bytesPerSecond())
                                        .setEtaSeconds(progress.etaSeconds())
                                        .setSource(DownloadSource.DOWNLOAD_SOURCE_MODRINTH)
                                        .setActiveConnections(progress.activeConnections())
                                        .setCurrentFileUrl(entry.url())
                                        .build())
                                .build()));
                downloadedBytes += result.bytes();
                downloaded++;
            } catch (RuntimeException e) {
                // 单个文件失败不终止整个导入：整合包常有几 MB 的边缘 mod，
                // 失败后如实列进 warnings，让用户自己决定是否补装。
                LOG.warn("整合包文件下载失败 {}：{}", entry.path(), e.toString());
                warnings.add("下载失败：" + entry.path() + "（" + e.getMessage() + "）");
            }
        }

        checkCancelled(cancelled);

        // ---- 阶段 6：铺 overrides ----
        emit.accept(stage(InstallStage.INSTALL_STAGE_PATCHING, 0.97, "正在铺开整合包预置配置…"));
        int overridden = extractOverrides(modpack, dataDir, index.overrideDirs(), warnings);

        emit.accept(stage(InstallStage.INSTALL_STAGE_FINALIZING, 0.99, "正在完成导入…"));

        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;
        emit.accept(InstallProgress.newBuilder()
                .setStage(InstallStage.INSTALL_STAGE_COMPLETED)
                .setStageProgress(1.0)
                .setOverallProgress(1.0)
                .setMessage("整合包「" + instanceName + "」导入完成："
                        + downloaded + " 个文件 + " + overridden + " 项预置配置")
                .setSummary(InstallSummary.newBuilder()
                        .setSuccess(true)
                        .setInstanceId(instance.id())
                        .setInstalledVersionId(versionId)
                        .setLoader(loader)
                        .setLoaderVersion(loaderVersion)
                        .setTotalDownloadedBytes(downloadedBytes)
                        .setElapsedMs(elapsedMs)
                        .addAllWarnings(warnings)
                        .build())
                .build());

        return new Outcome(instance.id(), instanceName, versionId, minecraftVersion, loader,
                loaderVersion, downloaded, overridden, downloadedBytes, warnings);
    }

    // ------------------------------------------------------------------

    /** 解压 overrides 与 client-overrides 到实例目录，返回写出的条目数。 */
    private int extractOverrides(Path modpack, Path dataDir, List<String> overrideDirs,
                                 List<String> warnings) throws IOException {
        int count = 0;
        try (ZipFile zip = new ZipFile(modpack.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName().replace('\\', '/');
                String prefix = OVERRIDE_DIRS.stream().filter(name::startsWith).findFirst()
                        .orElse(null);
                if (prefix == null) {
                    continue;
                }
                String relative = name.substring(prefix.length());
                if (relative.isBlank()) {
                    continue;
                }
                Path destination = safeResolve(dataDir, relative);
                if (destination == null) {
                    warnings.add("overrides 中有非法路径，已跳过：" + name);
                    continue;
                }
                Files.createDirectories(destination.getParent());
                try (InputStream in = zip.getInputStream(entry)) {
                    Files.copy(in, destination, StandardCopyOption.REPLACE_EXISTING);
                }
                count++;
            }
        }
        LOG.info("整合包 overrides 已铺开 {} 个文件", count);
        return count;
    }

    // ------------------------------------------------------------------
    //  两种整合包格式 → 统一规格
    // ------------------------------------------------------------------

    /**
     * 两种整合包统一后的导入规格。
     *
     * <p>Modrinth 与 CurseForge 的差异（下载地址从哪来、文件落到哪、overrides 目录叫什么）
     * 全部在 {@link #readSpec} 里抹平，后面的阶段完全共享同一套代码。
     */
    private record PackSpec(
            String name,
            String minecraftVersion,
            String loaderId,
            String loaderVersion,
            List<String> unsupportedLoaders,
            List<ModpackIndex.Entry> files,
            List<String> overrideDirs) {
    }

    /** 识别格式并解析成 {@link PackSpec}。 */
    private PackSpec readSpec(Path modpack, List<String> warnings,
                              Consumer<InstallProgress> emit) throws IOException {
        try (ZipFile zip = new ZipFile(modpack.toFile())) {
            ZipEntry modrinth = zip.getEntry(INDEX_NAME);
            if (modrinth != null) {
                ModpackIndex.Parsed parsed = ModpackIndex.parse(readJson(zip, modrinth));
                LOG.info("整合包格式：Modrinth .mrpack");
                return new PackSpec(parsed.name(), parsed.minecraftVersion(), parsed.loaderId(),
                        parsed.loaderVersion(), parsed.unsupportedLoaders(), parsed.files(),
                        OVERRIDE_DIRS);
            }
            ZipEntry curseForgeManifest = zip.getEntry(CURSEFORGE_MANIFEST);
            if (curseForgeManifest != null) {
                LOG.info("整合包格式：CurseForge zip");
                return readCurseForge(readJson(zip, curseForgeManifest), warnings, emit);
            }
            throw new IOException("不是可识别的整合包：既没有 " + INDEX_NAME + "（Modrinth），"
                    + "也没有 " + CURSEFORGE_MANIFEST + "（CurseForge）");
        } catch (RuntimeException e) {
            throw new IOException("整合包索引解析失败：" + e.getMessage(), e);
        }
    }

    private static JsonObject readJson(ZipFile zip, ZipEntry entry) throws IOException {
        try (InputStream in = zip.getInputStream(entry)) {
            return JsonParser.parseString(
                    new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    /**
     * CurseForge zip：manifest 只给 projectID + fileID，逐个回查 CurseForge 拿文件名/地址/SHA1。
     *
     * <p>单文件解析失败**不终止导入**：整合包常有几百个文件，个别文件被作者删除或
     * 禁止第三方分发很正常。必需文件失败记 warning，可选文件失败只提一句，
     * 最终汇总里都能看到。
     */
    private PackSpec readCurseForge(JsonObject manifest, List<String> warnings,
                                    Consumer<InstallProgress> emit) throws IOException {
        CurseForgeModpackIndex.Parsed parsed = CurseForgeModpackIndex.parse(manifest);
        List<String> unsupported = new ArrayList<>();
        if (parsed.loaderId() == null) {
            warnings.add("该整合包没有声明可识别的加载器（forge/fabric/quilt/neoforge）："
                    + "模组仍会装进 mods/，但需要自行补齐加载器后才能启动。");
        }

        List<ModpackIndex.Entry> entries = new ArrayList<>();
        int total = parsed.files().size();
        int done = 0;
        for (CurseForgeModpackIndex.FileRef ref : parsed.files()) {
            done++;
            emit.accept(stage(InstallStage.INSTALL_STAGE_RESOLVING, 0.02,
                    "正在解析 CurseForge 文件 " + done + "/" + total + "…"));
            try {
                CurseForgeClient.File file = curseForge.file(
                        String.valueOf(ref.projectId()), String.valueOf(ref.fileId()));
                if (file.url() == null || file.url().isBlank()) {
                    throw new IOException("没有可用下载地址");
                }
                entries.add(new ModpackIndex.Entry(
                        CurseForgeModpackIndex.targetPath(file.fileName()),
                        file.url(), file.sha1(), file.size(), true));
            } catch (RuntimeException | IOException e) {
                String what = ref.projectId() + "/" + ref.fileId();
                if (ref.required()) {
                    warnings.add("必需文件解析失败：" + what + "（" + e.getMessage() + "）");
                } else {
                    warnings.add("可选文件解析失败，已跳过：" + what);
                }
            }
        }
        LOG.info("CurseForge 整合包：{} 个文件引用解析出 {} 个可下载文件", total, entries.size());
        return new PackSpec(
                parsed.name(),
                parsed.minecraftVersion(),
                parsed.loaderId(),
                parsed.loaderVersion(),
                List.copyOf(unsupported),
                List.copyOf(entries),
                List.of(parsed.overridesDir() + "/"));
    }

    /**
     * 安全拼接：结果必须落在 {@code root} 之内，否则返回 null。
     *
     * <p>整合包是外部输入，`files[].path` 里出现 `../../` 就能写到游戏目录之外，
     * 所以每个路径都过这一关。
     */
    static Path safeResolve(Path root, String relative) {
        if (relative == null || relative.isBlank()) {
            return null;
        }
        String normalized = relative.replace('\\', '/');
        if (normalized.startsWith("/") || normalized.contains("..")) {
            return null;
        }
        Path resolved = root.resolve(normalized).normalize();
        return resolved.startsWith(root.normalize()) ? resolved : null;
    }

    /** 重命名成不重复的实例名（重名时追加序号）。 */
    private String uniqueInstanceName(String preferred, boolean overwrite) {
        List<Instance> existing = instanceStore.instances();
        boolean taken = existing.stream().anyMatch(it -> it.name().equalsIgnoreCase(preferred));
        if (!taken || overwrite) {
            return preferred;
        }
        for (int suffix = 2; suffix < 100; suffix++) {
            String candidate = preferred + " (" + suffix + ")";
            boolean used = existing.stream().anyMatch(it -> it.name().equalsIgnoreCase(candidate));
            if (!used) {
                return candidate;
            }
        }
        return preferred + " (" + System.currentTimeMillis() % 1000 + ")";
    }

    /** 把子安装器的 0~1 进度映射到整条导入进度的一个区间。 */
    private static InstallProgress rebased(InstallProgress progress, double from, double to) {
        double span = to - from;
        return progress.toBuilder()
                .setOverallProgress(from + span * progress.getStageProgress())
                .build();
    }

    private static InstallProgress stage(InstallStage stage, double overall, String message) {
        return InstallProgress.newBuilder()
                .setStage(stage)
                .setStageProgress(overall)
                .setOverallProgress(overall)
                .setMessage(message)
                .build();
    }

    /**
     * 为官方 installer 挑一个 Java：优先用扫描到的运行时，扫描不到就退回**当前 JVM**。
     *
     * <p>能退回当前 JVM 的理由：Core 自己就跑在 Java 21 上，而 Forge/NeoForge 的 installer
     * 只需要一个够新的 Java；这比"扫描不到就整包导入失败"好得多。
     */
    private String pickJava(String minecraftVersion) {
        if (javaDiscovery != null) {
            try {
                var runtimes = javaDiscovery.scan(
                        org.dendrite.core.java.JavaDiscovery.ScanOptions.defaults());
                int required = org.dendrite.core.java.JavaSuitability.requiredMajor(minecraftVersion);
                org.dendrite.core.java.JavaRuntimeInfo best = null;
                int bestScore = -1;
                for (var runtime : runtimes) {
                    int score = org.dendrite.core.java.JavaSuitability.score(runtime, required);
                    if (score > bestScore) {
                        bestScore = score;
                        best = runtime;
                    }
                }
                if (best != null) {
                    return best.executable().toString();
                }
            } catch (RuntimeException e) {
                LOG.warn("扫描 Java 失败，改用当前 JVM：{}", e.toString());
            }
        }
        String home = System.getProperty("java.home");
        if (home == null || home.isBlank()) {
            return null;
        }
        boolean windows = System.getProperty("os.name", "")
                .toLowerCase(java.util.Locale.ROOT).contains("win");
        return java.nio.file.Path.of(home, "bin", windows ? "java.exe" : "java").toString();
    }

    private static void checkCancelled(BooleanSupplier cancelled) {
        if (cancelled.getAsBoolean()) {
            throw new InstallCancelledException();
        }
    }
}