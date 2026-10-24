package org.xycraft.launcher.core;

/**
 * 堆内存规划器：根据物理内存推导一组合乎 Minecraft 实际负载的堆大小。
 *
 * <p>策略：物理内存的 50% 作为预算，向上夹到至少 {@value #MIN_HEAP_MB} MiB，
 * 向下封顶 {@value #MAX_HEAP_CAP_MB} MiB，并按 {@value #STEP_MB} MiB 向下取整，
 * 避免出现 2149 MiB 这类无法对齐页大小的怪值。
 */
public final class JvmMemoryPlanner {

    /** 堆下限（MiB）。 */
    public static final int MIN_HEAP_MB = 512;
    /** 自动分配时的堆上限（MiB）。 */
    public static final int MAX_HEAP_CAP_MB = 12288;
    /** 堆大小对齐粒度（MiB）。 */
    public static final int STEP_MB = 256;

    private JvmMemoryPlanner() {
    }

    /**
     * 计算推荐的堆上限。
     *
     * @param physicalMemoryMb 物理内存总量（MiB），非正数时按下限处理
     * @return 对齐后的推荐堆上限（MiB）
     */
    public static int recommendedMaxHeapMb(long physicalMemoryMb) {
        if (physicalMemoryMb <= 0L) {
            return MIN_HEAP_MB;
        }
        long budget = physicalMemoryMb / 2L;
        if (budget <= MIN_HEAP_MB) {
            return MIN_HEAP_MB;
        }
        long capped = Math.min(budget, MAX_HEAP_CAP_MB);
        long stepped = (capped / STEP_MB) * STEP_MB;
        return (int) Math.max(stepped, MIN_HEAP_MB);
    }

    /**
     * 计算与堆上限配套的堆初始值：取上限的一半并对齐，且不低于 {@value #MIN_HEAP_MB} MiB。
     *
     * @param maxHeapMb 已确定的堆上限（MiB）
     * @return 对齐后的初始堆大小（MiB），永不超过堆上限
     */
    public static int recommendedMinHeapMb(int maxHeapMb) {
        if (maxHeapMb <= 0) {
            return MIN_HEAP_MB;
        }
        int half = maxHeapMb / 2;
        int stepped = (half / STEP_MB) * STEP_MB;
        int floor = Math.min(MIN_HEAP_MB, maxHeapMb);
        return Math.max(stepped, floor);
    }

    /**
     * 生成 {@code -Xms/-Xmx} 参数对。
     */
    public static String[] toJvmArguments(int minHeapMb, int maxHeapMb) {
        return new String[]{"-Xms" + minHeapMb + "M", "-Xmx" + maxHeapMb + "M"};
    }
}
