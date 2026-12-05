package org.dendrite.core.content;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** 内容 API 的整体 HTTP 等待预算，包含同步 send 内部的 DNS 与响应体读取。 */
final class ContentHttp {
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(30);

    private ContentHttp() {
    }

    static <T> HttpResponse<T> send(HttpClient http, HttpRequest request,
                                    HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("请求被中断");
        }
        // 整个 send 都在虚拟线程中执行；不使用可能在提交时同步解析 DNS 的 sendAsync。
        FutureTask<HttpResponse<T>> task = new FutureTask<>(() -> http.send(request, handler));
        Thread.ofVirtual().name("content-http").start(task);
        try {
            // 留 100ms 给 HttpClient 自身的超时处理，但不等待被取消的任务退出。
            long budget = request.timeout().orElse(REQUEST_TIMEOUT).plusMillis(100).toNanos();
            return task.get(budget, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            throw timeout(request, e);
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            throw e;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HttpTimeoutException) {
                throw timeout(request, cause);
            }
            if (cause instanceof IOException io) {
                throw io;
            }
            if (cause instanceof InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IOException("请求失败", cause);
        }
    }

    private static HttpTimeoutException timeout(HttpRequest request, Throwable cause) {
        HttpTimeoutException exception = new HttpTimeoutException("网络请求超时：" + request.uri());
        exception.initCause(cause);
        return exception;
    }
}
