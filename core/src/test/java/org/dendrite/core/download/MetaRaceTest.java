package org.dendrite.core.download;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link MetaRace} 的离线测试：不需要网络，用假的 fetcher 模拟"镜像慢/坏、官方快"。
 *
 * <p>守的核心不变量：
 * <ol>
 *   <li>**先成功者胜**，不等慢源超时；</li>
 *   <li>**败者被取消**（中断），否则线程/连接会泄漏；</li>
 *   <li>"HTTP 200 但内容非法"按失败处理，能让好源顶上；</li>
 *   <li>全失败的异常里能看到每个源的失败原因（suppressed）。</li>
 * </ol>
 */
class MetaRaceTest {

    @Test
    void fastSourceWinsWithoutWaitingForHangingMirror() throws Exception {
        long startedAt = System.nanoTime();
        MetaRace.Outcome<String> outcome = MetaRace.first(List.of("mirror", "official"), url -> {
            if ("mirror".equals(url)) {
                Thread.sleep(5_000);
                return "mirror";
            }
            return "official";
        }, Duration.ofSeconds(6));
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;

        assertEquals("official", outcome.value());
        assertEquals("official", outcome.sourceUrl());
        assertTrue(elapsedMs < 2_000, "必须在快源返回后立即结束，实际 " + elapsedMs + "ms");
        assertTrue(outcome.elapsedMs() >= 0);
    }

    @Test
    void losingSourceIsCancelledByInterrupt() throws Exception {
        AtomicBoolean slowInterrupted = new AtomicBoolean(false);
        MetaRace.Outcome<String> outcome = MetaRace.first(List.of("slow", "fast"), url -> {
            if ("slow".equals(url)) {
                try {
                    Thread.sleep(5_000);
                } catch (InterruptedException e) {
                    slowInterrupted.set(true);
                    throw e;
                }
                return "slow";
            }
            Thread.sleep(50);
            return "fast";
        }, Duration.ofSeconds(6));

        assertEquals("fast", outcome.value());
        long deadline = System.nanoTime() + Duration.ofSeconds(2).toNanos();
        while (!slowInterrupted.get() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertTrue(slowInterrupted.get(), "败者必须收到中断（cancel(true)）");
    }

    @Test
    void invalidPayloadCountsAsFailureAndGoodSourceWins() throws Exception {
        MetaRace.Outcome<String> outcome = MetaRace.first(List.of("bad", "good"), url -> {
            if ("bad".equals(url)) {
                // 模拟"HTTP 200 但返回错误页/空数组"：解析器抛异常 → 该源算失败
                throw new IOException("不是合法的版本数组");
            }
            return "good";
        });
        assertEquals("good", outcome.value());
    }

    @Test
    void allSourcesFailAndSuppressedCausesAreKept() {
        IOException failure = assertThrows(IOException.class, () -> MetaRace.first(
                List.of("a", "b"), url -> {
                    throw new IOException("boom-" + url);
                }));
        assertEquals(2, failure.getSuppressed().length, "两个源的失败都应挂在 suppressed 上");
    }

    @Test
    void overallTimeoutStopsHangingSources() {
        long startedAt = System.nanoTime();
        IOException failure = assertThrows(IOException.class, () -> MetaRace.first(
                List.of("a", "b"), url -> {
                    Thread.sleep(5_000);
                    return "never";
                }, Duration.ofMillis(300)));
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;

        assertTrue(elapsedMs < 3_000, "整体超时必须生效，实际 " + elapsedMs + "ms");
        assertFalse(failure.getMessage().isBlank());
    }

    @Test
    void emptyCandidateListIsRejectedImmediately() {
        assertThrows(IOException.class, () -> MetaRace.first(List.of(), url -> "unused"));
        assertThrows(IOException.class, () -> MetaRace.first(null, url -> "unused"));
    }

    @Test
    void singleCandidateIsFetchedDirectly() throws Exception {
        MetaRace.Outcome<String> outcome = MetaRace.first(List.of("only"), url -> "value-" + url);
        assertEquals("value-only", outcome.value());
        assertEquals("only", outcome.sourceUrl());
    }
}
