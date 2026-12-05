package org.dendrite.core.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 令牌加密落盘的回归。
 *
 * <p>守的是四件事：
 * <ol>
 *   <li>落盘后文件里**不能出现明文令牌**（这是这个功能存在的唯一理由）；</li>
 *   <li>重新打开能原样读回（加密不能把用户挡在门外）；</li>
 *   <li>老格式（明文）能平滑升级，不需要用户重新登录；</li>
 *   <li>密钥丢失/文件被动过时降级为空令牌而不是抛异常——宁可让用户重登，也不能让整份账号列表读不出来。</li>
 * </ol>
 */
class TokenVaultTest {

    @Test
    void sealAndRevealRoundTrip(@TempDir Path dir) throws Exception {
        TokenVault vault = TokenVault.open(dir);
        String sealed = vault.seal("mc-access-token");
        assertTrue(sealed.startsWith("v1:"), "密文必须带版本前缀：" + sealed);
        assertFalse(sealed.contains("mc-access-token"), "密文里不该出现明文");
        assertEquals("mc-access-token", vault.reveal(sealed));
        // 空值不加密（离线账号没有令牌，没必要造一段无意义密文）
        assertEquals("", vault.seal(""));
        assertEquals("", vault.reveal(""));
    }

    @Test
    void samePlaintextSealsDifferentlyBecauseOfRandomIv(@TempDir Path dir) throws Exception {
        TokenVault vault = TokenVault.open(dir);
        assertNotEquals(vault.seal("same-token"), vault.seal("same-token"));
    }

    @Test
    void keyFileIsReusedAcrossInstances(@TempDir Path dir) throws Exception {
        String sealed = TokenVault.open(dir).seal("refresh-token");
        // 第二次打开必须能解开第一次写的密文（密钥持久化在配置文件 vault.key）
        assertEquals("refresh-token", TokenVault.open(dir).reveal(sealed));
        assertTrue(Files.isRegularFile(dir.resolve("vault.key")));
    }

    @Test
    void legacyPlaintextPassesThroughAndSealsOnNextWrite(@TempDir Path dir) throws Exception {
        // 老版本写的明文文件
        Path accounts = dir.resolve("accounts.json");
        Files.writeString(accounts, """
                {
                  "activeAccountId": "msa:069a79f4-44e9-4726-a5be-fca90e38aaf5",
                  "accounts": [
                    {
                      "id": "msa:069a79f4-44e9-4726-a5be-fca90e38aaf5",
                      "username": "Steve",
                      "uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5",
                      "kind": "MICROSOFT",
                      "accessToken": "old-plain-access",
                      "clientToken": "",
                      "refreshToken": "old-plain-refresh",
                      "expiresAtMs": 0
                    }
                  ]
                }
                """, StandardCharsets.UTF_8);

        AccountStore store = AccountStore.open(dir);
        Account loaded = store.activeAccount().orElseThrow();
        assertEquals("old-plain-access", loaded.accessToken(), "老明文必须能继续用");
        assertEquals("old-plain-refresh", loaded.refreshToken());

        // 任意一次保存都应把老明文升级成密文
        store.put(loaded);
        String after = Files.readString(accounts, StandardCharsets.UTF_8);
        assertFalse(after.contains("old-plain-access"), "保存后不应再有明文 access token：" + after);
        assertFalse(after.contains("old-plain-refresh"), "保存后不应再有明文 refresh token");
        assertTrue(after.contains("v1:"), "保存后应变成密文：" + after);
        // 升级后的文件也得能读回来
        assertEquals("old-plain-access",
                AccountStore.open(dir).activeAccount().orElseThrow().accessToken());
    }

    @Test
    void storeNeverWritesPlaintextTokens(@TempDir Path dir) throws Exception {
        AccountStore store = AccountStore.open(dir);
        Account microsoft = Account.microsoft("Steve", "069a79f4-44e9-4726-a5be-fca90e38aaf5",
                "mc-access-abc", "msa-refresh-xyz", "", "default",
                System.currentTimeMillis() + 3600_000L);
        store.put(microsoft);

        String onDisk = Files.readString(dir.resolve("accounts.json"), StandardCharsets.UTF_8);
        assertFalse(onDisk.contains("mc-access-abc"), "access token 竟然是明文：" + onDisk);
        assertFalse(onDisk.contains("msa-refresh-xyz"), "refresh token 竟然是明文：" + onDisk);

        // 内存与重新加载后都必须是可用的明文值
        assertEquals("mc-access-abc",
                AccountStore.open(dir).activeAccount().orElseThrow().accessToken());
        assertEquals("msa-refresh-xyz",
                AccountStore.open(dir).activeAccount().orElseThrow().refreshToken());
    }

    @Test
    void wrongKeyDegradesToEmptyTokenInsteadOfCrashing(@TempDir Path dir) throws Exception {
        AccountStore store = AccountStore.open(dir);
        String uuid = "069a79f4-44e9-4726-a5be-fca90e38aaf5";
        store.put(Account.microsoft("Steve", uuid, "mc-access-abc", "msa-refresh-xyz",
                "", "default", 0));

        // 模拟"换了机器 / 密钥丢了"：另造一把密钥覆盖本机密钥文件
        Path otherDir = dir.resolveSibling(dir.getFileName() + "-otherkey");
        TokenVault.open(otherDir);
        Files.copy(otherDir.resolve("vault.key"), dir.resolve("vault.key"),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);

        Account account = AccountStore.open(dir).activeAccount().orElseThrow();
        assertEquals("", account.accessToken(), "解不开的令牌应作废成空串");
        assertEquals("Steve", account.username(), "账号本身必须还在，不能让用户凭据错乱就消失");
    }
}
