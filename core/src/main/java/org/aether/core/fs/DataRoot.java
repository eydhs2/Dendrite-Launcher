package org.aether.core.fs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * **启动器配置目录**（不是游戏目录）。
 *
 * <p>职责划分与 HMCL 一致：
 * <ul>
 *   <li>本类 = 启动器自己的东西：{@code config.json}、账号、日志、单写者锁；</li>
 *   <li>{@link GameDirectory} = 标准 Minecraft 的 {@code .minecraft}，用户可改位置。</li>
 * </ul>
 *
 * <p>对应 PROJECT_REQUIREMENTS.md 的风险 R7：两个启动器实例同时写配置文件会互相覆盖，
 * 这里用 OS 级文件锁（{@link FileLock}）保证同一时间只有一个 Core 持有配置目录——
 * 进程崩溃时锁由操作系统自动释放，不会像 PID 文件那样留下"僵尸锁"。
 *
 * <p>配置目录解析优先级：
 * <ol>
 *   <li>{@code -Daether.home=<path>} 或环境变量 {@code AETHER_HOME}；</li>
 *   <li>程序目录存在 {@code portable.txt} → 便携模式 {@code <dir>/aether-data}；</li>
 *   <li>Windows → {@code %APPDATA%\AetherLauncher}；macOS → {@code ~/Library/Application Support/AetherLauncher}；其它 → {@code ~/.aether}。</li>
 * </ol>
 */
public final class DataRoot implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(DataRoot.class);

    private static final String LOCK_FILE_NAME = ".aether.lock";

    private final Path root;
    private final FileChannel lockChannel;
    private final FileLock lock;

    private DataRoot(Path root, FileChannel lockChannel, FileLock lock) {
        this.root = root;
        this.lockChannel = lockChannel;
        this.lock = lock;
    }

    /** 解析数据根目录（不创建、不加锁）。 */
    public static Path resolve() {
        String override = System.getProperty("aether.home");
        if (override == null || override.isBlank()) {
            override = System.getenv("AETHER_HOME");
        }
        if (override != null && !override.isBlank()) {
            return Path.of(override.trim()).toAbsolutePath().normalize();
        }

        // 便携模式：可执行文件同目录放 portable.txt
        if (isPortable()) {
            Path exeDir = executableDirectory();
            return (exeDir != null ? exeDir : Path.of("."))
                    .resolve("aether-data").toAbsolutePath().normalize();
        }

        String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
        String home = System.getProperty("user.home", ".");
        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            Path base = appData != null && !appData.isBlank()
                    ? Path.of(appData)
                    : Path.of(home, "AppData", "Roaming");
            return base.resolve("AetherLauncher").toAbsolutePath().normalize();
        }
        if (os.contains("mac")) {
            return Path.of(home, "Library", "Application Support", "AetherLauncher")
                    .toAbsolutePath().normalize();
        }
        return Path.of(home, ".aether").toAbsolutePath().normalize();
    }

    private static Path executableDirectory() {
        try {
            String command = ProcessHandle.current().info().command().orElse(null);
            if (command == null) {
                return null;
            }
            Path exe = Path.of(command).toAbsolutePath();
            return exe.getParent();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * 打开并加锁数据根目录。
     *
     * @param root 数据根目录
     * @return 已持锁的实例
     * @throws IOException 目录创建失败，或锁已被其它实例持有
     */
    public static DataRoot open(Path root) throws IOException {
        Files.createDirectories(root);
        Path lockPath = root.resolve(LOCK_FILE_NAME);
        FileChannel channel = FileChannel.open(lockPath,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        FileLock fileLock;
        try {
            fileLock = channel.tryLock();
        } catch (OverlappingFileLockException e) {
            // 同一 JVM 内重复加锁
            closeQuietly(channel);
            throw new IOException("数据目录已被本进程内的另一个实例锁定：" + root);
        }
        if (fileLock == null) {
            closeQuietly(channel);
            throw new IOException("数据目录已被另一个 Aether 进程占用：" + root);
        }
        // 写入诊断信息（锁本身由操作系统保证，这个内容仅供排障）
        String info = "pid=" + ProcessHandle.current().pid()
                + "\nsince=" + java.time.Instant.now()
                + "\nroot=" + root + "\n";
        channel.truncate(0);
        channel.write(java.nio.ByteBuffer.wrap(info.getBytes(StandardCharsets.UTF_8)));
        channel.force(true);
        LOG.info("已锁定数据目录：{}", root);
        return new DataRoot(root, channel, fileLock);
    }

    private static void closeQuietly(FileChannel channel) {
        try {
            channel.close();
        } catch (IOException ignored) {
            // 忽略
        }
    }

    /** 便携模式探测：可执行文件同目录存在 {@code portable.txt}。 */
    public static boolean isPortable() {
        Path exeDir = executableDirectory();
        return exeDir != null && Files.exists(exeDir.resolve("portable.txt"));
    }

    /** 启动器配置文件的路径（{@code <配置目录>/config.json}）。 */
    public Path configFile() {
        return root.resolve("config.json");
    }

    public Path root() {
        return root;
    }

    /** 在数据根下解析路径并确保父目录存在。 */
    public Path resolve(String first, String... more) {
        Path path = root.resolve(first);
        for (String segment : more) {
            path = path.resolve(segment);
        }
        return path;
    }

    public Path ensureDirectory(String first, String... more) throws IOException {
        Path path = resolve(first, more);
        Files.createDirectories(path);
        return path;
    }

    @Override
    public void close() {
        try {
            if (lock != null && lock.isValid()) {
                lock.release();
            }
        } catch (IOException e) {
            LOG.debug("释放数据目录锁失败", e);
        }
        closeQuietly(lockChannel);
    }
}
