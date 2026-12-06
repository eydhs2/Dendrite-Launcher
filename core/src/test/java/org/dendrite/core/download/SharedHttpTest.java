package org.dendrite.core.download;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.http.HttpClient;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link SharedHttp} 的单例语义与测试注入 seam。 */
class SharedHttpTest {

    @AfterEach
    void tearDown() {
        SharedHttp.resetForTest();
    }

    @Test
    void clientIsBuiltOnceAndReused() {
        SharedHttp.resetForTest();
        HttpClient first = SharedHttp.client();
        HttpClient second = SharedHttp.client();
        assertSame(first, second, "同一进程内必须复用同一个 HttpClient（连接池/会话缓存）");
    }

    @Test
    void installForTestReplacesSharedInstance() {
        HttpClient fake = HttpClient.newHttpClient();
        SharedHttp.installForTest(fake);
        assertSame(fake, SharedHttp.client());
    }

    @Test
    void onlyDnsResolutionFailuresAreTreatedAsRetryable() {
        assertTrue(SharedHttp.isTransientDnsFailure(
                new IOException("connect failed",
                        new java.nio.channels.UnresolvedAddressException())));
        assertFalse(SharedHttp.isTransientDnsFailure(new IOException("HTTP 503")));
        assertFalse(SharedHttp.isTransientDnsFailure(
                new java.net.http.HttpConnectTimeoutException("connect timed out")));
        assertFalse(SharedHttp.isTransientDnsFailure(null));
    }
}
