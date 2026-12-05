package org.dendrite.core.auth;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 账号与离线 UUID 规则的测试。
 *
 * <p>离线 UUID 必须与官方启动器 / HMCL 完全一致，否则同一个玩家在不同的启动器下
 * 会得到不同 UUID，存档与服务器白名单都会失效——这是最容易出错也最容易被忽略的点。
 */
class AccountTest {

    @Test
    void offlineUuidFollowsOfficialRule() {
        // 官方规则：UUID.nameUUIDFromBytes("OfflinePlayer:" + name)（MD5, 版本 3）
        String expected = UUID.nameUUIDFromBytes(
                "OfflinePlayer:Notch".getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        assertEquals(expected, Account.offlineUuid("Notch"));

        // 稳定性：同样输入永远同样输出
        assertEquals(Account.offlineUuid("Notch"), Account.offlineUuid("Notch"));
        // 不同用户名不同 UUID
        assertNotEquals(Account.offlineUuid("Notch"), Account.offlineUuid("Herobrine"));
        // 形如标准 UUID
        assertTrue(Account.offlineUuid("Notch")
                .matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"));
    }

    @Test
    void offlineAccountIsAlwaysValid() {
        Account account = Account.offline("Steve", null);
        assertEquals(Account.Kind.OFFLINE, account.kind());
        assertTrue(account.tokenValid(), "离线账号没有令牌过期概念");
        assertFalse(account.isExternal());
        assertEquals(account.uuid(), Account.offlineUuid("Steve"));
    }

    @Test
    void offlineAccountAcceptsUuidOverride() {
        String custom = "069A79F444E94726A5BAE090B29A4F4D";
        Account account = Account.offline("Notch", custom);
        assertEquals("069a79f4-44e9-4726-a5ba-e090b29a4f4d", account.uuid(),
                "自定义 UUID 应被规范化为带连字符的小写形式");
    }

    @Test
    void rejectsBlankUsername() {
        assertThrows(IllegalArgumentException.class, () -> Account.offline("  ", null));
    }

    @Test
    void normalizeUuidRejectsWrongLength() {
        assertThrows(IllegalArgumentException.class, () -> Account.normalizeUuid("abc"));
    }

    @Test
    void tokenValidityRespectsExpiry() {
        Account expired = new Account("id", "u", Account.offlineUuid("u"), Account.Kind.EXTERNAL,
                "token", "ct", "srv", "srv-name", "https://example.com/api/yggdrasil",
                "default", System.currentTimeMillis() - 1000, "", "", "");
        assertFalse(expired.tokenValid(), "过期令牌应判定为无效");

        Account noToken = new Account("id", "u", Account.offlineUuid("u"), Account.Kind.EXTERNAL,
                "", "ct", "srv", "srv-name", "https://example.com/api/yggdrasil", "default", 0,
                "", "", "");
        assertFalse(noToken.tokenValid(), "没有 accessToken 应判定为无效");
    }

    @Test
    void accountKindParsing() {
        assertEquals(Account.Kind.OFFLINE, Account.Kind.parse(null));
        assertEquals(Account.Kind.OFFLINE, Account.Kind.parse("offline"));
        assertEquals(Account.Kind.MICROSOFT, Account.Kind.parse("MICROSOFT"));
        assertEquals(Account.Kind.EXTERNAL, Account.Kind.parse("External"));
        assertEquals(Account.Kind.OFFLINE, Account.Kind.parse("garbage"));
    }

    // ------------------------------------------------------------------

    @Test
    void storePersistsAccountsAndActiveSelection(@TempDir Path configDir) {
        AccountStore store = AccountStore.open(configDir);
        Account a = Account.offline("Steve", null);
        Account b = Account.offline("Alex", null);
        store.put(a);
        store.put(b);

        assertEquals(2, store.accounts().size());
        assertEquals(a.id(), store.activeAccountId(), "第一个账号自动成为当前账号");

        store.setActive(b.id());
        assertEquals(b.id(), store.activeAccount().orElseThrow().id());

        // 重新打开：必须从磁盘恢复
        AccountStore reloaded = AccountStore.open(configDir);
        assertEquals(2, reloaded.accounts().size());
        assertEquals(b.id(), reloaded.activeAccountId());
        assertEquals("Alex", reloaded.activeAccount().orElseThrow().username());

        // 删除当前账号后自动切换到剩下的
        reloaded.remove(b.id());
        assertEquals(a.id(), reloaded.activeAccountId());
        assertEquals(1, reloaded.accounts().size());
    }

    @Test
    void storeLastWriteWinsForSameAccountId(@TempDir Path configDir) {
        AccountStore store = AccountStore.open(configDir);
        Account base = Account.offline("Steve", null);
        store.put(base);
        store.put(base.withTokens("new-token", "ct", 0));

        assertEquals(1, store.accounts().size(), "同一账号重复登录应覆盖而不是新增");
        assertEquals("new-token", store.accounts().get(0).accessToken());
    }

    @Test
    void storeHandlesCorruptFile(@TempDir Path configDir) throws Exception {
        Files.writeString(configDir.resolve("accounts.json"), "{ broken json");
        AccountStore store = AccountStore.open(configDir);
        assertTrue(store.accounts().isEmpty(), "损坏的账号文件应降级为空而不是抛异常");
        // 仍可正常写入
        store.put(Account.offline("Steve", null));
        assertEquals(1, AccountStore.open(configDir).accounts().size());
    }

    @Test
    void storeManagesExternalServers(@TempDir Path configDir) {
        AccountStore store = AccountStore.open(configDir);
        String apiRoot = "https://littleskin.cn/api/yggdrasil";
        String serverId = YggdrasilClient.serverId(apiRoot);

        store.putServer(new AccountStore.ExternalServer(
                serverId, "LittleSkin", apiRoot, "https://littleskin.cn/auth/register",
                "authlib-injector", true, System.currentTimeMillis()));

        assertEquals(1, store.servers().size());
        assertTrue(store.server(serverId).isPresent());

        AccountStore reloaded = AccountStore.open(configDir);
        assertEquals("LittleSkin", reloaded.servers().get(0).name());

        assertTrue(reloaded.removeServer(serverId));
        assertTrue(AccountStore.open(configDir).servers().isEmpty());
    }

    @Test
    void serverIdIsStableAndCaseInsensitive() {
        String a = YggdrasilClient.serverId("https://littleskin.cn/api/yggdrasil");
        String b = YggdrasilClient.serverId("https://LittleSkin.cn/api/yggdrasil/");
        assertEquals(a, b, "同一服务器（忽略大小写与尾斜杠）应得到相同 ID");
        assertNotEquals(a, YggdrasilClient.serverId("https://other.example.com/api/yggdrasil"));
    }

    @Test
    void normalizeRootRejectsInvalidScheme() {
        assertEquals("https://a.example.com/api/yggdrasil",
                YggdrasilClient.normalizeRoot("https://a.example.com/api/yggdrasil/"));
        assertThrows(YggdrasilClient.AuthException.class,
                () -> YggdrasilClient.normalizeRoot("ftp://nope"));
        assertThrows(YggdrasilClient.AuthException.class,
                () -> YggdrasilClient.normalizeRoot(""));
    }
}
