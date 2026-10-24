package org.xycraft.launcher.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内存规划策略的边界校验。
 */
class JvmMemoryPlannerTest {

    @Test
    @DisplayName("推荐堆上限取物理内存的一半并对齐到 256 MiB")
    void recommendsHalfOfPhysicalMemoryAlignedToStep() {
        assertEquals(2048, JvmMemoryPlanner.recommendedMaxHeapMb(4096));
        assertEquals(8192, JvmMemoryPlanner.recommendedMaxHeapMb(16384));
        assertEquals(3840, JvmMemoryPlanner.recommendedMaxHeapMb(8000));
    }

    @Test
    @DisplayName("物理内存极小时不会低于堆下限")
    void neverRecommendsBelowMinimum() {
        assertEquals(JvmMemoryPlanner.MIN_HEAP_MB, JvmMemoryPlanner.recommendedMaxHeapMb(1024));
        assertEquals(JvmMemoryPlanner.MIN_HEAP_MB, JvmMemoryPlanner.recommendedMaxHeapMb(512));
        assertEquals(JvmMemoryPlanner.MIN_HEAP_MB, JvmMemoryPlanner.recommendedMaxHeapMb(0));
        assertEquals(JvmMemoryPlanner.MIN_HEAP_MB, JvmMemoryPlanner.recommendedMaxHeapMb(-8));
    }

    @Test
    @DisplayName("物理内存很大时封顶，避免触发老年代停顿")
    void capsRecommendationForLargeMachines() {
        assertEquals(JvmMemoryPlanner.MAX_HEAP_CAP_MB, JvmMemoryPlanner.recommendedMaxHeapMb(65536));
        assertEquals(JvmMemoryPlanner.MAX_HEAP_CAP_MB, JvmMemoryPlanner.recommendedMaxHeapMb(256 * 1024));
    }

    @Test
    @DisplayName("堆初值不超过堆上限且不低于下限")
    void initialHeapRespectsBounds() {
        assertEquals(1024, JvmMemoryPlanner.recommendedMinHeapMb(2048));
        assertEquals(4096, JvmMemoryPlanner.recommendedMinHeapMb(8192));
        assertEquals(JvmMemoryPlanner.MIN_HEAP_MB, JvmMemoryPlanner.recommendedMinHeapMb(JvmMemoryPlanner.MIN_HEAP_MB));
        assertTrue(JvmMemoryPlanner.recommendedMinHeapMb(768) <= 768);
    }

    @Test
    @DisplayName("生成的 JVM 参数格式固定")
    void formatsJvmArguments() {
        String[] arguments = JvmMemoryPlanner.toJvmArguments(1024, 4096);
        assertEquals("-Xms1024M", arguments[0]);
        assertEquals("-Xmx4096M", arguments[1]);
    }
}
