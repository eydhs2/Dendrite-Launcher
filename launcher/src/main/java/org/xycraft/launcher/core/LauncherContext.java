package org.xycraft.launcher.core;

/**
 * 一次启动会话的共享上下文：设置 + 硬件事实 + 派生出的内存决策。
 *
 * <p>界面层只依赖本类，不直接持有全局静态状态，便于后续替换为多实例并发模型。
 */
public final class LauncherContext {

    private final LauncherSettings settings;
    private final SystemInfo systemInfo;
    private final int recommendedMaxHeapMb;

    public LauncherContext(LauncherSettings settings, SystemInfo systemInfo) {
        this.settings = settings;
        this.systemInfo = systemInfo;
        this.recommendedMaxHeapMb = JvmMemoryPlanner.recommendedMaxHeapMb(systemInfo.physicalMemoryMb());
    }

    /**
     * 引导一次会话：创建数据目录、读取设置、采集系统信息。
     */
    public static LauncherContext bootstrap() {
        LauncherEnv.ensureDirectories();
        return new LauncherContext(LauncherSettings.load(), SystemInfo.detect());
    }

    public LauncherSettings settings() {
        return settings;
    }

    public SystemInfo systemInfo() {
        return systemInfo;
    }

    /** 依据物理内存推导出的推荐堆上限（MiB）。 */
    public int recommendedMaxHeapMb() {
        return recommendedMaxHeapMb;
    }

    /** 依据物理内存推导出的推荐堆初值（MiB）。 */
    public int recommendedMinHeapMb() {
        return JvmMemoryPlanner.recommendedMinHeapMb(recommendedMaxHeapMb);
    }

    /**
     * 实际生效的堆上限：自动模式取推荐值，手动模式取用户配置。
     */
    public int effectiveMaxHeapMb() {
        return settings.isAutoMemory() ? recommendedMaxHeapMb : settings.getMaxMemoryMb();
    }

    /**
     * 实际生效的堆初值，保证不大于堆上限。
     */
    public int effectiveMinHeapMb() {
        if (settings.isAutoMemory()) {
            return JvmMemoryPlanner.recommendedMinHeapMb(effectiveMaxHeapMb());
        }
        return Math.min(settings.getMinMemoryMb(), effectiveMaxHeapMb());
    }

    /** 形如 {@code -Xms1024M -Xmx4096M} 的内存参数串，用于界面预览。 */
    public String memoryArgumentsPreview() {
        String[] args = JvmMemoryPlanner.toJvmArguments(effectiveMinHeapMb(), effectiveMaxHeapMb());
        return String.join(" ", args);
    }
}
