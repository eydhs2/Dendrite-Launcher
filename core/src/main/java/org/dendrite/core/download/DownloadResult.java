package org.dendrite.core.download;

import java.nio.file.Path;

/**
 * 下载结果。
 *
 * @param destination  最终文件路径
 * @param bytes        实际写出的字节数
 * @param sha1         实际计算出的 SHA1（小写）
 * @param sourceUrl    最终成功的来源地址（可用于统计镜像可用率）
 * @param chunkCount   使用的并行分块数（1 表示单连接）
 * @param resumedFrom  续传起始偏移，0 表示全新下载
 * @param elapsedMs    总耗时
 * @param fromCache    true 表示目标文件已存在且校验通过，未实际下载
 */
public record DownloadResult(
        Path destination,
        long bytes,
        String sha1,
        String sourceUrl,
        int chunkCount,
        long resumedFrom,
        long elapsedMs,
        boolean fromCache) {
}
