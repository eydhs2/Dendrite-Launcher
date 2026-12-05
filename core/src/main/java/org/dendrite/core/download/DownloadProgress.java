package org.dendrite.core.download;

/**
 * 下载进度快照。每 ~200ms 回调一次，可直接映射为 gRPC 的
 * {@code FileTransferProgress}。
 *
 * @param id               下载标识
 * @param bytesDownloaded  已下载字节
 * @param bytesTotal       总字节（-1 未知）
 * @param bytesPerSecond   瞬时速度（滑动窗口）
 * @param etaSeconds       预计剩余秒数（-1 未知）
 * @param chunkCount       并行分块数
 * @param activeConnections 当前活跃连接数
 */
public record DownloadProgress(
        String id,
        long bytesDownloaded,
        long bytesTotal,
        long bytesPerSecond,
        long etaSeconds,
        int chunkCount,
        int activeConnections) {

    /** 进度比例 0.0~1.0；总量未知时返回 -1。 */
    public double ratio() {
        return bytesTotal <= 0 ? -1.0 : Math.min(1.0, (double) bytesDownloaded / bytesTotal);
    }
}
