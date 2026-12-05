package org.dendrite.core.auth;

/**
 * 公共客户端 ID 的取值与隐藏。
 *
 * <h2>这不是加密，只是"不把 ID 明文摆在仓库里"</h2>
 *
 * 目的很有限：避免明文 ID 出现在源码/文档正文里被随手 grep、被仓库爬虫或关键词扫描直接命中。
 * 它在运行期仍可从内存、进程参数或网络流量里拿到——**任何在客户端里出现的值都不具备机密性**。
 * 所以：
 * <ul>
 *   <li>不要把它当成安全边界（真正的边界是"用户自己注册应用"）；</li>
 *   <li>不要因为"藏起来了"就以为不需要说明来源与风险（见 docs/FEATURES.md §5.0）；</li>
 *   <li>不要在日志或界面里打印解码后的值。</li>
 * </ul>
 *
 * <h2>实现方式</h2>
 *
 * 存一份与固定掩码逐字节异或过的字节数组，加载时还原。选异或而不是 base64：
 * base64 太容易被 `strings | base64 -d` 一步还原，而异或至少要把还原逻辑读一遍。
 *
 * <p>仍然可以覆盖：环境变量 {@code DENDRITE_MS_CLIENT_ID}（自备旧式 Live 应用 ID 的人用），
 * 便于将来换成自建应用而不动代码。
 */
final class ClientIdVault {

    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(ClientIdVault.class);

    private static final String ENV_OVERRIDE = "DENDRITE_MS_CLIENT_ID";

    /** 与 {@link #MASKED_XOR_KEY} 逐字节异或后的 ID。 */
    private static final byte[] MASKED_OFFICIAL_PC = {
            (byte) 0x2D, (byte) 0x2D, (byte) 0x2D, (byte) 0x2D, (byte) 0x2D, (byte) 0x2D, (byte) 0x2D, (byte) 0x2D,
            (byte) 0x29, (byte) 0x2D, (byte) 0x2F, (byte) 0x5F, (byte) 0x28, (byte) 0x2E, (byte) 0x2F, (byte) 0x25,
    };

    /** 掩码本身也是普通常量：它的作用只是让字节数组看起来不像 ID。 */
    private static final int MASKED_XOR_KEY = 0x1D;

    private ClientIdVault() {
    }

    /** 内置的官方第一方公共客户端 ID。 */
    static String officialClientId() {
        String override = System.getenv(ENV_OVERRIDE);
        if (override != null && !override.isBlank()) {
            String trimmed = override.trim();
            if (looksLikeClientId(trimmed)) {
                return trimmed;
            }
            // 写了但不合法：退回内置值，并且说清楚为什么不生效（不把值本身打出来）
            LOG.warn("{} 的取值不是 16 位十六进制客户端 ID，已忽略并使用内置值", ENV_OVERRIDE);
        }
        return unmask(MASKED_OFFICIAL_PC);
    }

    /**
     * 形如 16 位十六进制（Xbox Live 时代的公共客户端 ID 形态）。
     * 只做形态校验，不校验它是否真的注册过——那是微软那边的事。
     */
    static boolean looksLikeClientId(String value) {
        return value != null && value.matches("[0-9A-Fa-f]{16}");
    }

    static String unmask(byte[] masked) {
        StringBuilder builder = new StringBuilder(masked.length);
        for (byte value : masked) {
            builder.append((char) (value ^ MASKED_XOR_KEY));
        }
        return builder.toString();
    }
}
