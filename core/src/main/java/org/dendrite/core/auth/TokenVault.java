package org.dendrite.core.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

/**
 * 账号令牌的静态加密（AES-256-GCM + 本机密钥文件）。
 *
 * <p>加密的东西只有三样：{@code accessToken} / {@code clientToken} / {@code refreshToken}。
 * 用户名、UUID、皮肤地址不加密——它们不是凭据，藏起来只会让排障变难。
 *
 * <p><b>它防什么、不防什么（别当成更强的承诺）</b>：
 * <ul>
 *   <li>防：备份/同步盘把 {@code accounts.json} 带走、截图/贴日志时泄露、别的程序随手读文件；</li>
 *   <li>不防：以**当前用户身份**运行的恶意程序——它同样能读 {@code vault.key}
 *       （真正的解法是 OS 凭据库 DPAPI / Keychain，见 ROADMAP M4）。</li>
 * </ul>
 *
 * <p>密钥文件 {@code vault.key} 与账号文件同目录。POSIX 上写 600；
 * Windows 上依赖用户目录的 ACL（同用户可读），这一点在文档里写明，不假装是强隔离。
 *
 * <p>兼容老数据：没有 {@code v1:} 前缀的值按**明文**处理并原样返回，
 * 下次落盘时自动转成密文。解密失败（换了机器/密钥丢了/文件被动过）返回空串并告警，
 * 让用户重新登录，绝不抛异常把整个账号列表带崩。
 */
public final class TokenVault {

    private static final Logger LOG = LoggerFactory.getLogger(TokenVault.class);

    /** 密文前缀；同时充当版本号，将来换算法时改成 v2 即可平滑迁移。 */
    static final String PREFIX = "v1:";

    private static final String KEY_FILE = "vault.key";
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    private TokenVault(SecretKey key) {
        this.key = key;
    }

    /**
     * 打开（必要时创建）本机密钥。
     *
     * @throws IOException 密钥文件既读不出来也写不下去
     */
    public static TokenVault open(Path configDir) throws IOException {
        Path keyFile = configDir.resolve(KEY_FILE);
        if (Files.isRegularFile(keyFile)) {
            byte[] raw = Base64.getDecoder().decode(Files.readString(keyFile, StandardCharsets.UTF_8).trim());
            if (raw.length != KEY_BYTES) {
                throw new IOException("密钥文件长度异常（期望 " + KEY_BYTES + " 字节，实际 " + raw.length + "）");
            }
            return new TokenVault(new SecretKeySpec(raw, "AES"));
        }

        byte[] raw = new byte[KEY_BYTES];
        new SecureRandom().nextBytes(raw);
        Files.createDirectories(configDir);
        Path tmp = keyFile.resolveSibling(KEY_FILE + ".tmp");
        Files.writeString(tmp, Base64.getEncoder().encodeToString(raw), StandardCharsets.UTF_8);
        restrictToOwner(tmp);
        Files.move(tmp, keyFile, StandardCopyOption.REPLACE_EXISTING);
        restrictToOwner(keyFile);
        LOG.info("已生成账号令牌加密密钥：{}", keyFile);
        return new TokenVault(new SecretKeySpec(raw, "AES"));
    }

    /** 打不开密钥时返回空（调用方退化为明文存储），不让启动/登录因此失败。 */
    public static Optional<TokenVault> tryOpen(Path configDir) {
        try {
            return Optional.of(open(configDir));
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("无法初始化令牌加密（将退化为明文存储）：{}", e.toString());
            return Optional.empty();
        }
    }

    /** POSIX 上把密钥文件限制为仅属主可读写；Windows 不支持时安静跳过。 */
    private static void restrictToOwner(Path file) {
        try {
            Files.setPosixFilePermissions(file,
                    java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Windows 走不上 POSIX 权限；依赖用户目录 ACL
        }
    }

    // ------------------------------------------------------------------
    //  加解密
    // ------------------------------------------------------------------

    /** 值本身是否已加密。 */
    public static boolean isSealed(String stored) {
        return stored != null && stored.startsWith(PREFIX);
    }

    /** 加密；空串原样返回（离线账号没有令牌，不值得生成一段密文）。 */
    public String seal(String plaintext) {
        if (plaintext == null || plaintext.isEmpty()) {
            return "";
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ciphertext.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ciphertext, 0, combined, iv.length, ciphertext.length);
            return PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch (java.security.GeneralSecurityException e) {
            // 加密不可用（理论上不会发生在 AES-GCM 上）：宁可退明文，也不能把令牌丢了
            LOG.warn("加密账号令牌失败，本次将按明文保存：{}", e.toString());
            return plaintext;
        }
    }

    /**
     * 解密。
     *
     * <p>非密文（老格式）原样返回；解密失败返回空串——调用方看到空令牌就知道要让用户重新登录。
     */
    public String reveal(String stored) {
        if (stored == null || stored.isEmpty()) {
            return "";
        }
        if (!isSealed(stored)) {
            return stored;
        }
        try {
            byte[] combined = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (combined.length <= IV_BYTES) {
                LOG.warn("密文长度不足，无法解密该令牌");
                return "";
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key,
                    new GCMParameterSpec(TAG_BITS, combined, 0, IV_BYTES));
            byte[] plain = cipher.doFinal(combined, IV_BYTES, combined.length - IV_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException | java.security.GeneralSecurityException e) {
            LOG.warn("账号令牌解密失败（密钥不匹配或文件被改动），该令牌已作废：{}", e.toString());
            return "";
        }
    }
}
