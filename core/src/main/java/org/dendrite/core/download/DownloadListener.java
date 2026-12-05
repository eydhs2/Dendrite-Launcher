package org.dendrite.core.download;

/** 下载进度回调。实现必须是非阻塞的（会在上报线程被调用）。 */
@FunctionalInterface
public interface DownloadListener {

    void onProgress(DownloadProgress progress);

    /** 空实现，便于测试与不关心进度的场景。 */
    DownloadListener NOOP = progress -> { };
}
