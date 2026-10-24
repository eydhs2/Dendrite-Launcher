package org.xycraft.launcher.core;

import java.lang.management.ManagementFactory;

/**
 * 与启动策略相关的硬件 / 运行时事实采集。
 *
 * <p>只做只读探测，不涉及任何 Java 版本安装或下载逻辑。
 */
public final class SystemInfo {

    private static final long BYTES_PER_MB = 1024L * 1024L;

    private final String osName;
    private final String osVersion;
    private final String osArch;
    private final int cpuCount;
    private final long physicalMemoryMb;
    private final String javaVersion;
    private final String javaVendor;
    private final String javaHome;

    private SystemInfo(String osName, String osVersion, String osArch, int cpuCount, long physicalMemoryMb,
                       String javaVersion, String javaVendor, String javaHome) {
        this.osName = osName;
        this.osVersion = osVersion;
        this.osArch = osArch;
        this.cpuCount = cpuCount;
        this.physicalMemoryMb = physicalMemoryMb;
        this.javaVersion = javaVersion;
        this.javaVendor = javaVendor;
        this.javaHome = javaHome;
    }

    /**
     * 采集当前机器的运行时事实。
     */
    public static SystemInfo detect() {
        long totalMemoryMb = 0L;
        java.lang.management.OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();
        if (bean instanceof com.sun.management.OperatingSystemMXBean extended) {
            long totalBytes = extended.getTotalMemorySize();
            if (totalBytes > 0L) {
                totalMemoryMb = totalBytes / BYTES_PER_MB;
            }
        }
        if (totalMemoryMb <= 0L) {
            totalMemoryMb = Runtime.getRuntime().maxMemory() / BYTES_PER_MB;
        }
        int processors = Runtime.getRuntime().availableProcessors();
        return new SystemInfo(
                System.getProperty("os.name", "未知"),
                System.getProperty("os.version", "未知"),
                System.getProperty("os.arch", "未知"),
                processors <= 0 ? 1 : processors,
                totalMemoryMb,
                System.getProperty("java.version", "未知"),
                System.getProperty("java.vendor", "未知"),
                System.getProperty("java.home", "未知"));
    }

    public String osName() {
        return osName;
    }

    public String osVersion() {
        return osVersion;
    }

    public String osArch() {
        return osArch;
    }

    /** 逻辑处理器数量。 */
    public int cpuCount() {
        return cpuCount;
    }

    /** 物理内存总量（MiB），无法探测时为 0。 */
    public long physicalMemoryMb() {
        return physicalMemoryMb;
    }

    public String javaVersion() {
        return javaVersion;
    }

    public String javaVendor() {
        return javaVendor;
    }

    public String javaHome() {
        return javaHome;
    }

    /** 形如 {@code Windows 11 (10.0) amd64} 的展示串。 */
    public String osDisplayName() {
        return "%s %s (%s)".formatted(osName, osVersion, osArch);
    }

    /** 形如 {@code 31.9 GiB} 的物理内存展示串。 */
    public String physicalMemoryDisplay() {
        if (physicalMemoryMb <= 0L) {
            return "未知";
        }
        double gib = physicalMemoryMb / 1024.0d;
        return "%.1f GiB".formatted(gib);
    }
}
