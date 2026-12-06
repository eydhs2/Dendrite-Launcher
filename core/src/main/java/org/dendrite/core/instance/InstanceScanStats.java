package org.dendrite.core.instance;

import org.dendrite.core.fs.GameDirectory;

/**
 * 一次扫描的统计信息（性能与来源可见性）。
 *
 * @param gameDirectory      被扫描的游戏目录
 * @param scannedDirectories {@code versions/} 下参与扫描的子目录数量（不含 Classic）
 * @param cacheHits          命中增量缓存、跳过重新解析的目录数量
 * @param failedDirectories  产生阻断性问题的目录数量
 * @param elapsedMs          扫描耗时（毫秒）
 * @param scannedAtMs        扫描完成时间（epoch 毫秒）
 * @param incremental        是否至少有一个目录走了增量缓存
 * @param classicInstances   识别出的 Classic 布局数量（0 或 1）
 */
public record InstanceScanStats(
        String gameDirectory,
        int scannedDirectories,
        int cacheHits,
        int failedDirectories,
        long elapsedMs,
        long scannedAtMs,
        boolean incremental,
        int classicInstances) {

    public static InstanceScanStats empty(GameDirectory game, long scannedAtMs) {
        return new InstanceScanStats(
                game == null || game.root() == null ? "" : game.root().toString(),
                0, 0, 0, 0, scannedAtMs, false, 0);
    }
}
