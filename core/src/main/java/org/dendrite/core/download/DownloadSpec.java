package org.dendrite.core.download;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * 单个文件的下载描述。
 *
 * @param id           标识（日志与进度用，通常是文件名或资源 hash）
 * @param candidateUrls 已按优先级排好序的候选地址（见 {@link MirrorRules#resolve}）
 * @param destination  最终落盘路径
 * @param sha1         期望的 SHA1（小写十六进制）；null 表示不校验
 * @param sizeBytes    期望字节数；-1 表示未知
 */
public record DownloadSpec(
        String id,
        List<String> candidateUrls,
        Path destination,
        String sha1,
        long sizeBytes) {

    public DownloadSpec {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(destination, "destination");
        candidateUrls = List.copyOf(candidateUrls);
        if (candidateUrls.isEmpty()) {
            throw new IllegalArgumentException("candidateUrls 不能为空");
        }
        if (sha1 != null) {
            sha1 = sha1.trim().toLowerCase(java.util.Locale.ROOT);
            if (sha1.length() != 40) {
                throw new IllegalArgumentException("SHA1 长度必须为 40：" + sha1);
            }
        }
    }

    /** 便捷构造：单 URL、无校验。 */
    public static DownloadSpec of(String id, String url, Path destination) {
        return new DownloadSpec(id, List.of(url), destination, null, -1);
    }
}
