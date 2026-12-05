package org.dendrite.core.java;

import org.dendrite.core.download.AdoptiumClient;
import org.dendrite.core.download.DownloadException;
import org.dendrite.core.download.DownloadListener;
import org.dendrite.core.download.DownloadProgress;
import org.dendrite.core.download.DownloadSpec;
import org.dendrite.core.download.ResumableDownloader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 把一份官方 JDK 安装包落到本启动器的配置目录里。
 *
 * <p>决定与边界：
 * <ul>
 *   <li><b>装到自己的目录</b>（{@code <config>/jre/<release>/}），不碰系统 Java，也不需要管理员权限；</li>
 *   <li><b>必须校验官方 SHA256</b>：摘要来自 Adoptium 清单或官方 {@code .sha256.txt}，
 *       拿不到就明确失败——不允许"先下载再自算哈希"这种自己给自己作证的流程；</li>
 *   <li><b>解压防穿越</b>：zip 条目名来自网络，{@code ../../} 一律拒绝；</li>
 *   <li>装完跑一次 {@code java -version} 自检：能解压不等于能用（缺 DLL、被杀软删文件都见过）。</li>
 * </ul>
 *
 * <p>进度通过 {@link Step} 回调抛出，由 gRPC 层转成流帧；
 * 取消走 {@link BooleanSupplier}（与 CoreService 的 CancelTask 同一套旗标）。
 */
public final class JavaRuntimeInstaller {

    private static final Logger LOG = LoggerFactory.getLogger(JavaRuntimeInstaller.class);

    /** 单步进度事件。{@code transfer} 只在下载阶段有值。 */
    public record Step(Stage stage, double progress, String message, DownloadProgress transfer) {
    }

    /** 安装阶段（与 proto 的 JavaInstallStage 一一对应）。 */
    public enum Stage {
        RESOLVING,
        DOWNLOADING,
        VERIFYING,
        EXTRACTING,
        PROBING,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    /** 装好之后的落地信息。 */
    public record Installed(Path home, Path executable, String versionString) {
    }

    /**
     * 装完自检的接缝。
     *
     * <p>生产实现真的去跑 {@code java -version}；测试注入一个假的，
     * 这样"下载 → 校验 → 解压 → 挪位"这条主链可以在离线环境里端到端跑完
     * （不用为了测它去下一个 200 MB 的 JDK）。
     */
    public interface Prober {
        Installed probe(Path home, AdoptiumClient.Release release) throws IOException;
    }

    /** 安装被取消。 */
    public static final class CancelledException extends RuntimeException {
        public CancelledException(String message) {
            super(message);
        }
    }

    private final Path jreRoot;
    private final Prober prober;

    /**
     * @param jreRoot 本启动器管理运行时的根目录（{@code <config>/jre}）；
     *                它同时是 JavaDiscovery 的「启动器自带」扫描根，装完立刻能被发现
     */
    public JavaRuntimeInstaller(Path jreRoot) {
        this(jreRoot, null);
    }

    /** @param prober 装完自检实现；{@code null} 表示真的执行 {@code java -version} */
    public JavaRuntimeInstaller(Path jreRoot, Prober prober) {
        this.jreRoot = jreRoot.toAbsolutePath().normalize();
        this.prober = prober == null ? this::probeRuntime : prober;
    }

    public Path jreRoot() {
        return jreRoot;
    }

    /**
     * 下载并安装一个运行时（同步阻塞，调用方跑在虚拟线程里）。
     *
     * @param release      官方清单条目
     * @param expectedSha256 官方 SHA256（64 位）；为空直接拒绝
     * @param listener     进度回调
     * @param cancelled    取消旗标
     */
    public Installed install(AdoptiumClient.Release release, String expectedSha256,
                             Consumer<Step> listener, BooleanSupplier cancelled) throws IOException {
        if (expectedSha256 == null || !expectedSha256.matches("(?i)[0-9a-f]{64}")) {
            throw new IOException("缺少官方 SHA256，已拒绝安装（不允许跳过校验）");
        }
        String sha256 = expectedSha256.toLowerCase(Locale.ROOT);

        listener.accept(new Step(Stage.RESOLVING, 0.02,
                "准备安装 " + release.releaseName() + "（" + release.os() + "/" + release.arch() + "）", null));
        checkCancelled(cancelled);

        Files.createDirectories(jreRoot);
        Path cacheDir = jreRoot.resolve(".cache");
        Files.createDirectories(cacheDir);

        String archiveName = release.packageName() == null || release.packageName().isBlank()
                ? release.releaseName() + "." + release.archiveType()
                : release.packageName();
        Path archive = cacheDir.resolve(sanitize(archiveName));

        // 1) 下载（断点续传 + 多连接；SHA1 传 null 表示这里不校验，随后算 SHA256）
        //    先单独发一帧"开始下载"：进度帧是 200ms 一次的回调，小文件可能一帧都没有，
        //    少了这一帧 UI 会从"准备安装"直接跳到"校验"，看着像卡住。
        listener.accept(new Step(Stage.DOWNLOADING, 0.05,
                String.format(Locale.ROOT, "开始下载 Java %d（%s）", release.majorVersion(), humanBytes(release.sizeBytes())),
                null));
        DownloadListener downloadListener = progress -> listener.accept(new Step(
                Stage.DOWNLOADING,
                0.05 + 0.75 * Math.max(0.0, Math.min(1.0, progress.ratio() < 0 ? 0.4 : progress.ratio())),
                String.format(Locale.ROOT, "正在下载 Java %d · %s", release.majorVersion(),
                        humanBytes(progress.bytesDownloaded())),
                progress));

        DownloadException lastFailure = null;
        int attempts = 3;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try (ResumableDownloader downloader = new ResumableDownloader(6, 3)) {
                downloader.download(
                        new DownloadSpec("java-" + release.majorVersion(), List.of(release.downloadUrl()),
                                archive, null, release.sizeBytes()),
                        downloadListener);
                lastFailure = null;
                break;
            } catch (DownloadException e) {
                lastFailure = e;
                LOG.warn("下载 Java 安装包第 {}/{} 次失败：{}", attempt, attempts, e.getMessage());
                if (attempt < attempts) {
                    sleepQuietly(800L * attempt, cancelled);
                    checkCancelled(cancelled);
                    // 断点续传：.part 已存在，下一轮从断点继续，不会重下整包
                    listener.accept(new Step(Stage.DOWNLOADING, 0.05,
                            "网络中断，正在重试（第 " + (attempt + 1) + "/" + attempts + " 次，已下载的部分会复用）", null));
                }
            }
        }
        if (lastFailure != null) {
            throw new IOException("下载 Java 安装包失败（已重试 " + attempts + " 次）："
                    + lastFailure.getMessage()
                    + "。若所在网络访问 github.com 受限，请在设置里配置出站代理后重试", lastFailure);
        }
        checkCancelled(cancelled);

        // 2) 校验官方 SHA256
        listener.accept(new Step(Stage.VERIFYING, 0.83, "校验官方 SHA256…", null));
        String actual = sha256Of(archive);
        if (!sha256.equals(actual)) {
            deleteQuietly(archive);
            throw new IOException("SHA256 校验失败：期望 " + sha256 + "，实际 " + actual);
        }
        checkCancelled(cancelled);

        // 3) 解压到临时目录，再整体挪到最终位置（中途失败不会留下半个运行时）
        listener.accept(new Step(Stage.EXTRACTING, 0.88, "解压运行时…", null));
        Path staging = jreRoot.resolve(".tmp").resolve(sanitize(release.suggestedDirectory()) + "-" + System.nanoTime());
        Files.createDirectories(staging);
        Path finalHome = jreRoot.resolve(sanitize(release.suggestedDirectory()));
        try {
            if ("tar.gz".equals(release.archiveType())) {
                extractWithTar(archive, staging);
            } else {
                extractZip(archive, staging);
            }
            checkCancelled(cancelled);

            Path extractedRoot = flattenIfSingleDirectory(staging);
            Path executable = locateExecutable(extractedRoot);
            if (executable == null) {
                throw new IOException("安装包里找不到 bin/java（" + archiveName + "），可能不是完整 JDK 包");
            }

            Files.createDirectories(finalHome.getParent());
            if (Files.isDirectory(finalHome)) {
                // 同版本重装：先确认旧的确实坏了再删，否则直接复用
                if (locateExecutable(finalHome) != null) {
                    listener.accept(new Step(Stage.PROBING, 0.96, "该版本已存在，直接检查可用性…", null));
                    Installed existing = prober.probe(finalHome, release);
                    listener.accept(new Step(Stage.COMPLETED, 1.0, "已就绪：Java " + existing.versionString(), null));
                    return existing;
                }
                deleteRecursively(finalHome);
            }
            moveDirectory(extractedRoot, finalHome);
        } finally {
            // 收尾三件事：解压临时目录、空的 .tmp 壳、下载缓存（含 .part 与 .part.json）
            deleteQuietly(staging);
            pruneEmptyDirectory(jreRoot.resolve(".tmp"));
            deleteQuietly(archive);
            deleteCacheArtifacts(cacheDir, archive);
        }
        checkCancelled(cancelled);

        // 4) 自检
        listener.accept(new Step(Stage.PROBING, 0.97, "验证运行时可用性…", null));
        Installed installed = prober.probe(finalHome, release);
        listener.accept(new Step(Stage.COMPLETED, 1.0,
                "安装完成：Java " + installed.versionString() + " → " + installed.home(), null));
        LOG.info("Java 安装完成：{}（{}）", installed.versionString(), installed.home());
        return installed;
    }

    /** 删除由本启动器安装的运行时；只允许删 {@code jreRoot} 下的目录。 */
    public boolean remove(Path target) throws IOException {
        Path normalized = target.toAbsolutePath().normalize();
        if (!normalized.startsWith(jreRoot) || normalized.equals(jreRoot)) {
            return false;
        }
        if (!Files.exists(normalized)) {
            return true;
        }
        deleteRecursively(normalized);
        return true;
    }

    // ------------------------------------------------------------------
    //  解压
    // ------------------------------------------------------------------

    /**
     * 解压 zip。
     *
     * <p>条目名来自网络：{@code ../} 必须挡掉，否则一个恶意包就能写到配置目录之外
     * （与整合包 safeResolve 同一类风险，HANDOFF §7 第 7 条）。
     */
    static void extractZip(Path archive, Path destination) throws IOException {
        Path root = destination.toAbsolutePath().normalize();
        int files = 0;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                Path target = root.resolve(entry.getName()).normalize();
                if (!target.startsWith(root)) {
                    throw new IOException("安装包含非法路径条目：" + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                    continue;
                }
                Files.createDirectories(target.getParent());
                try (OutputStream out = Files.newOutputStream(target)) {
                    zip.transferTo(out);
                }
                files++;
            }
        }
        if (files == 0) {
            throw new IOException("安装包里没有文件：" + archive.getFileName());
        }
        LOG.debug("解压完成：{} 个文件 → {}", files, root);
    }

    /** 非 zip 包（macOS / Linux 的 tar.gz）：交给系统自带的 tar，参数逐项传入不走 shell。 */
    static void extractWithTar(Path archive, Path destination) throws IOException {
        Files.createDirectories(destination);
        ProcessBuilder builder = new ProcessBuilder(
                "tar", "-xzf", archive.toAbsolutePath().toString(), "-C", destination.toAbsolutePath().toString());
        builder.redirectErrorStream(true);
        try {
            Process process = builder.start();
            String output;
            try (InputStream in = process.getInputStream()) {
                output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!process.waitFor(180, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException("解压超时：" + archive.getFileName());
            }
            if (process.exitValue() != 0) {
                throw new IOException("解压失败（tar 退出码 " + process.exitValue() + "）：" + output.trim());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("解压被中断", e);
        }
    }

    /** 官方包只有一层顶层目录：进去，避免 {@code jre/<name>/<name>/bin/java}。 */
    static Path flattenIfSingleDirectory(Path root) throws IOException {
        List<Path> children = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
            stream.forEach(children::add);
        }
        if (children.size() == 1 && Files.isDirectory(children.get(0))) {
            return children.get(0);
        }
        return root;
    }

    /** 找 {@code bin/java*}；找不到返回 null。 */
    static Path locateExecutable(Path home) {
        if (home == null || !Files.isDirectory(home)) {
            return null;
        }
        for (String name : new String[]{"java.exe", "javaw.exe", "java"}) {
            Path candidate = home.resolve("bin").resolve(name);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    //  自检与工具
    // ------------------------------------------------------------------

    private Installed probeRuntime(Path home, AdoptiumClient.Release release) throws IOException {
        Path executable = locateExecutable(home);
        if (executable == null) {
            throw new IOException("安装目录里没有 java 可执行文件：" + home);
        }
        Process process = null;
        try {
            process = new ProcessBuilder(executable.toString(), "-version").redirectErrorStream(true).start();
            String output;
            try (InputStream in = process.getInputStream()) {
                output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!process.waitFor(20, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new IOException("java -version 超时（运行时可能损坏）：" + executable);
            }
            if (process.exitValue() != 0) {
                throw new IOException("java -version 退出码 " + process.exitValue()
                        + "（运行时可能损坏）：" + firstLine(output));
            }
            JavaRuntimeInfo.ParsedVersion parsed = JavaRuntimeInfo.parseVersionOutput(output);
            String version = parsed != null ? parsed.versionString() : release.versionString();
            if (parsed != null && parsed.majorVersion() != release.majorVersion()) {
                throw new IOException("装出来的 Java 主版本是 " + parsed.majorVersion()
                        + "，与预期的 " + release.majorVersion() + " 不符");
            }
            return new Installed(home, executable, version == null || version.isBlank() ? release.releaseName() : version);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("验证运行时被中断", e);
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    /** 流式计算 SHA256（小写十六进制）。 */
    public static String sha256Of(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[1 << 16];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("JVM 不支持 SHA-256", e);
        }
    }

    static void checkCancelled(BooleanSupplier cancelled) {
        if (cancelled != null && cancelled.getAsBoolean()) {
            throw new CancelledException("安装已取消");
        }
    }

    /** 有界退避：等待期间也能被取消打断，不额外占用线程。 */
    private static void sleepQuietly(long millis, BooleanSupplier cancelled) {
        long deadline = System.nanoTime() + millis * 1_000_000L;
        while (System.nanoTime() < deadline) {
            if (cancelled != null && cancelled.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static String sanitize(String name) {
        String cleaned = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|]", "-").trim();
        return cleaned.isEmpty() ? "java-runtime" : cleaned;
    }

    private static String humanBytes(long bytes) {
        if (bytes <= 0) {
            return "0 B";
        }
        String[] units = {"B", "KB", "MB", "GB"};
        double value = bytes;
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) {
            value /= 1024;
            unit++;
        }
        return String.format(Locale.ROOT, unit == 0 ? "%.0f %s" : "%.1f %s", value, units[unit]);
    }

    private static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        int index = text.indexOf('\n');
        return (index < 0 ? text : text.substring(0, index)).trim();
    }

    static void moveDirectory(Path source, Path destination) throws IOException {
        try {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // 跨卷或目标存在时退化为逐项拷贝
            copyRecursively(source, destination);
            deleteRecursively(source);
        }
    }

    private static void copyRecursively(Path source, Path destination) throws IOException {
        try (var stream = Files.walk(source)) {
            for (Path path : stream.toList()) {
                Path target = destination.resolve(source.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    static void deleteRecursively(Path root) throws IOException {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (var stream = Files.walk(root)) {
            List<Path> paths = stream.sorted(Comparator.reverseOrder()).toList();
            for (Path path : paths) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            if (path != null && Files.exists(path)) {
                deleteRecursively(path);
            }
        } catch (IOException e) {
            LOG.debug("清理临时文件失败（忽略）：{}", path);
        }
    }

    /** 只删空目录：`.tmp` 是共享的壳，别人还在用时不能被顺手带走。 */
    private static void pruneEmptyDirectory(Path directory) {
        try {
            if (directory != null && Files.isDirectory(directory)) {
                try (var stream = Files.list(directory)) {
                    if (stream.findAny().isEmpty()) {
                        Files.deleteIfExists(directory);
                    }
                }
            }
        } catch (IOException e) {
            LOG.debug("清理空目录失败（忽略）：{}", directory);
        }
    }

    /**
     * 清理这次下载留下的缓存痕迹。
     *
     * <p>下载器的进度线程会在落盘后仍然周期性写一次 {@code .part.json}，
     * 所以"删掉 zip"并不等于"缓存干净"；这里按文件名前缀统一收掉。
     */
    private static void deleteCacheArtifacts(Path cacheDir, Path archive) {
        if (cacheDir == null || archive == null) {
            return;
        }
        String prefix = archive.getFileName().toString();
        try (var stream = Files.list(cacheDir)) {
            for (Path path : stream.toList()) {
                String name = path.getFileName().toString();
                if (name.equals(prefix) || name.startsWith(prefix + ".")) {
                    deleteQuietly(path);
                }
            }
        } catch (IOException e) {
            LOG.debug("清理下载缓存失败（忽略）：{}", cacheDir);
        }
    }
}
