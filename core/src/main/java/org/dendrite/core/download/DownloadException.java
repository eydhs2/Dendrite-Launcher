package org.dendrite.core.download;

/** 下载失败异常。区分是否可重试，便于上层决定 UI 提示。 */
public class DownloadException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final boolean retryable;

    public DownloadException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    public DownloadException(String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
    }

    public boolean isRetryable() {
        return retryable;
    }
}
