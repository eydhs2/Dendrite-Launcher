package org.dendrite.core.download;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;

/**
 * 「IPv4 优先」的 JVM 级开关。
 *
 * <p>为什么需要它：Java 的 {@code InetAddress} 默认会同时查 A 与 AAAA。在只有 IPv4
 * 出口、或 IPv6 路由被黑洞的网络里，任何一次冷解析都可能先把 AAAA 的连接试到超时
 * （实测：同一条版本清单请求，开 {@code java.net.preferIPv4Stack=true} 后首次响应
 * 从 16.5s 降到 1.5s 量级）。
 *
 * <p>生效时机很关键：{@link java.net.InetAddress} 在类初始化时读取该属性，因此必须在
 * Core 启动的最早阶段（任何网络请求之前）设置。{@link #apply()} 由 {@code CoreMain}
 * 在 {@code main} 的第一行调用；后续再设置只会影响尚未初始化的解析路径。
 *
 * <p>可用环境变量 {@code DENDRITE_PREFER_IPV4=0} 关闭（保留 JVM 默认双栈行为），
 * 便于用户在确有 IPv6 出口的网络里恢复默认。
 */
public final class Ipv4Preference {

    private static final Logger LOG = LoggerFactory.getLogger(Ipv4Preference.class);

    /** 关闭开关的环境变量名。 */
    public static final String ENV = "DENDRITE_PREFER_IPV4";

    /** 对应的 JVM 系统属性名。 */
    public static final String PROPERTY = "java.net.preferIPv4Stack";

    private Ipv4Preference() {
    }

    /**
     * 环境变量取值是否表示"关闭"。
     *
     * <p>只有显式写了 0/false/off/no/disable 才算关闭；没设置、空白、无法识别的值
     * 一律按"开启"处理——默认行为才是我们想要的省心路径。
     *
     * @param raw 环境变量原值，可为 {@code null}
     * @return true = 用户显式关闭
     */
    public static boolean disabled(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "0", "false", "off", "no", "disable", "disabled" -> true;
            default -> false;
        };
    }

    /**
     * 是否应该由我们写入 {@code java.net.preferIPv4Stack=true}。
     *
     * <p>两条边界：
     * <ul>
     *   <li>用户用环境变量显式关闭 → 不动；</li>
     *   <li>JVM 启动参数里已经显式设置过 → 尊重它（命令行最显式，不覆盖）。</li>
     * </ul>
     *
     * @param envValue          {@code DENDRITE_PREFER_IPV4} 的取值
     * @param existingProperty  已经存在的 {@code java.net.preferIPv4Stack} 取值
     * @return true = 需要写入
     */
    public static boolean shouldApply(String envValue, String existingProperty) {
        if (disabled(envValue)) {
            return false;
        }
        return existingProperty == null || existingProperty.isBlank();
    }

    /**
     * 在当前进程里应用 IPv4 优先（幂等，可重复调用）。
     *
     * @return true = 本次真的写入了属性
     */
    public static boolean apply() {
        String env = System.getenv(ENV);
        String existing = System.getProperty(PROPERTY);
        if (disabled(env)) {
            LOG.info("IPv4 优先：已按 {}={} 关闭（沿用 JVM 默认双栈解析）", ENV, env);
            return false;
        }
        if (!shouldApply(env, existing)) {
            LOG.info("IPv4 优先：JVM 已显式设置 {}={}，保持不动", PROPERTY, existing);
            return false;
        }
        System.setProperty(PROPERTY, "true");
        LOG.info("IPv4 优先：已开启 {}=true（跳过 AAAA 解析/连接，避免首次请求被 IPv6 黑洞拖慢；"
                + "如需恢复双栈请设 {} = 0）", PROPERTY, ENV);
        return true;
    }
}
