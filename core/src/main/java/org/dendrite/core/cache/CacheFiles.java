package org.dendrite.core.cache;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;

/**
 * 磁盘缓存的底层文件操作：**原子写**、安全读、TTL 判定、文件名消毒。
 *
 * <p>为什么必须原子写：缓存文件读写在 Core 进程内存里不是问题，但用户可能同时开两次
 * 启动器（虽然配置目录有单写者锁，锁失效/被绕过的情况仍会出现），或者 Core 在写盘
 * 途中被任务管理器结束。直接覆盖写会留下半截 JSON —— 下次启动解析失败，只能当没缓存。
 * "同目录写临时文件 → fsync → ATOMIC_MOVE 覆盖"保证读到的永远是完整文件。
 *
 * <p>所有失败都不应影响功能：写缓存失败只记日志，调用方继续返回内存里的结果。
 */
public final class CacheFiles {

    private CacheFiles() {
    }

    /**
     * 原子写入 UTF-8 文本：同目录临时文件 + force + move。
     *
     * <p>Windows 上 {@code ATOMIC_MOVE} 对已存在目标的行为因文件系统而异，因此
     * "目标已存在/不支持原子移动"时回退到普通覆盖移动；无论哪条路径，目标要么是
     * 旧内容、要么是新内容，不会出现半截文件。
     *
     * @param target  目标文件
     * @param content 完整内容
     * @throws IOException 写盘失败（调用方应吞掉并继续）
     */
    public static void writeAtomically(Path target, String content) throws IOException {
        Path absolute = target.toAbsolutePath();
        Path directory = absolute.getParent();
        if (directory != null) {
            Files.createDirectories(directory);
        }
        String tempName = absolute.getFileName() + ".tmp-"
                + ProcessHandle.current().pid() + "-" + Thread.currentThread().threadId();
        Path temp = directory == null ? Path.of(tempName) : directory.resolve(tempName);
        try {
            byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            try (FileChannel channel = FileChannel.open(temp,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    channel.write(buffer);
                }
                channel.force(true);
            }
            try {
                Files.move(temp, absolute,
                        StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException | FileAlreadyExistsException e) {
                Files.move(temp, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            deleteQuietly(temp);
        }
    }

    /**
     * 读取文本；文件不存在或读失败返回 {@code null}（缓存缺失，不是错误）。
     *
     * @param file 目标文件
     * @return 文件内容；不可读时 {@code null}
     */
    public static String readOrNull(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            return null;
        }
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    /** 删除文件，失败不抛（损坏缓存的清理由调用方决定，删除失败也不影响重建）。 */
    public static void deleteQuietly(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // 忽略：删不掉就下次覆盖写
        }
    }

    /**
     * 缓存是否仍在 TTL 内。
     *
     * <p>边界语义：年龄 **等于** TTL 即过期（{@code age < ttl} 才新鲜）；
     * 时间戳在未来（时钟回拨）按过期处理，宁可多拉一次也不要把"永久缓存"留在盘上。
     *
     * @param cachedAtMs 写入缓存的时刻（epoch ms）
     * @param nowMs      当前时刻（epoch ms）
     * @param ttl        有效期
     * @return true = 新鲜，可直接用
     */
    public static boolean isFresh(long cachedAtMs, long nowMs, Duration ttl) {
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            return false;
        }
        long age = nowMs - cachedAtMs;
        return age >= 0 && age < ttl.toMillis();
    }

    /**
     * 把外部字符串消毒成安全的文件名片段。
     *
     * <p>缓存键里可能混入用户/协议给的字符串（加载器 id、MC 版本号），直接拼路径会有
     * 路径穿越风险（{@code ../../evil}）。这里只允许字母数字与 {@code . _ + -}，其余
     * 一律换成下划线，并压掉 {@code ..} 与超长名。
     *
     * @param raw      原始片段
     * @param fallback 为空时的占位名
     * @return 可安全拼进文件名的片段
     */
    public static String safeName(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String name = raw.trim().replaceAll("[^A-Za-z0-9._+-]", "_").replace("..", "_");
        if (name.isEmpty()) {
            return fallback;
        }
        if (name.startsWith(".")) {
            name = "_" + name;
        }
        return name.length() <= 64 ? name : name.substring(0, 64);
    }
}
