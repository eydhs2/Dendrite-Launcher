package org.dendrite.core.auth;

/**
 * 公共客户端 ID 的取值与隐藏。
 *
 * <h2>内置的是我们自己的、Mojang allow list 批准的 AppID——它不是机密</h2>
 *
 * 这个 ID 属于 Dendrite Launcher 在 Azure AD（Microsoft Entra ID）里注册的公共客户端，
 * 已通过 Mojang 的 AppID 审核、进入 Minecraft Services 的 allow list。公开客户端 ID
 * 按 OAuth 2.0 的定义就是公开信息（会出现在浏览器地址栏、设备码请求体与网络日志里），
 * **不具备机密性**，也不需要用户自备 Azure 应用。
 *
 * <p>那为什么还要异或藏一下？目的很有限：避免明文 GUID 出现在源码正文里被随手 grep、
 * 被仓库爬虫或关键词扫描直接命中/冒用。运行期仍可从内存、进程参数或网络流量里拿到，
 * 所以：
 * <ul>
 *   <li>不要把它当成安全边界（真正的凭据是 refresh token，由 {@link TokenVault} 加密落盘）；</li>
 *   <li>不要在日志或界面里打印解码后的值（文档里按"已批准 AppID"说明即可）；</li>
 *   <li>换 ID 时应同时更新 docs/FEATURES.md §5.0 的获批记录。</li>
 * </ul>
 *
 * <h2>支持两种形态</h2>
 *
 * <ul>
 *   <li><b>GUID</b>（8-4-4-4-12，Azure AD 应用）：走微软身份平台 v2.0 的标准 OAuth
 *       （授权码 + PKCE / 设备码），内置 AppID 就是这个形态；</li>
 *   <li><b>16 位十六进制</b>（Xbox Live 时代的第一方 client id）：仅为兼容
 *       {@code DENDRITE_MS_CLIENT_ID} 的老配置而保留形态识别。微软已拦停
 *       "旧版授权页 + 手动粘贴回调"的流程，登录前会明确提示改用 GUID。</li>
 * </ul>
 *
 * <p>实现方式：存一份与固定掩码逐字节异或过的字节数组，加载时还原。选异或而不是 base64：
 * base64 太容易被 `strings | base64 -d` 一步还原，而异或至少要把还原逻辑读一遍。
 *
 * <p>仍然可以覆盖：环境变量 {@code DENDRITE_MS_CLIENT_ID}（自定义 Azure 应用 / 调试用），
 * 形态只做本地校验，是否真的获批由微软在登录时判定。
 */
final class ClientIdVault {

    private static final org.slf4j.Logger LOG =
            org.slf4j.LoggerFactory.getLogger(ClientIdVault.class);

    private static final String ENV_OVERRIDE = "DENDRITE_MS_CLIENT_ID";

    /**
     * 与 {@link #MASKED_XOR_KEY} 逐字节异或后的 AppID。
     *
     * <p>明文是 Mojang allow list 批准的公开客户端 ID（GUID），不是机密；
     * 掩码只避免仓库正文里被直接 grep 到，见类注释。
     */
    private static final byte[] MASKED_APP_ID = {
            (byte) 0x7C, (byte) 0x25, (byte) 0x24, (byte) 0x7E, (byte) 0x7B, (byte) 0x29,
            (byte) 0x25, (byte) 0x29, (byte) 0x30, (byte) 0x7B, (byte) 0x2A, (byte) 0x2F,
            (byte) 0x29, (byte) 0x30, (byte) 0x29, (byte) 0x2A, (byte) 0x2A, (byte) 0x2D,
            (byte) 0x30, (byte) 0x7C, (byte) 0x7E, (byte) 0x2B, (byte) 0x79, (byte) 0x30,
            (byte) 0x2C, (byte) 0x2E, (byte) 0x24, (byte) 0x2C, (byte) 0x2D, (byte) 0x28,
            (byte) 0x79, (byte) 0x2F, (byte) 0x2F, (byte) 0x29, (byte) 0x28, (byte) 0x2C,
    };

    /** 掩码本身也是普通常量：它的作用只是让字节数组看起来不像 ID。 */
    private static final int MASKED_XOR_KEY = 0x1D;

    /** Azure AD 应用 ID：8-4-4-4-12 的 GUID（大小写不限）。 */
    private static final java.util.regex.Pattern GUID = java.util.regex.Pattern.compile(
            "[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}");

    /** Xbox Live 时代的第一方 client id：16 位十六进制。 */
    private static final java.util.regex.Pattern LIVE_LEGACY =
            java.util.regex.Pattern.compile("[0-9A-Fa-f]{16}");

    private ClientIdVault() {
    }

    /** 内置的、已获 Mojang AppID allow list 批准的公共客户端 ID。 */
    static String officialClientId() {
        String override = System.getenv(ENV_OVERRIDE);
        if (override != null && !override.isBlank()) {
            String trimmed = override.trim();
            if (looksLikeClientId(trimmed)) {
                return trimmed;
            }
            // 写了但不合法：退回内置值，并且说清楚为什么不生效（不把值本身打出来）
            LOG.warn("{} 的取值不是 GUID 或 16 位十六进制客户端 ID，已忽略并使用内置 AppID",
                    ENV_OVERRIDE);
        }
        return unmask(MASKED_APP_ID);
    }

    /**
     * 是否"看起来像"一个微软公共客户端 ID：GUID（Azure AD）或 16 位十六进制（旧 Live）。
     *
     * <p>只做形态校验，不校验它是否真的注册过/获批——那是微软那边的事。
     */
    static boolean looksLikeClientId(String value) {
        return looksLikeGuid(value) || looksLikeLiveClientId(value);
    }

    /** 是否是 Azure AD 应用的 GUID 形态（→ 必须走微软身份平台 v2.0）。 */
    static boolean looksLikeGuid(String value) {
        return value != null && GUID.matcher(value).matches();
    }

    /** 是否是旧式 Xbox Live 第一方 client id 形态（16 位十六进制）。 */
    static boolean looksLikeLiveClientId(String value) {
        return value != null && LIVE_LEGACY.matcher(value).matches();
    }

    static String unmask(byte[] masked) {
        StringBuilder builder = new StringBuilder(masked.length);
        for (byte value : masked) {
            builder.append((char) (value ^ MASKED_XOR_KEY));
        }
        return builder.toString();
    }
}
