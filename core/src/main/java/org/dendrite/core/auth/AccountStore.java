package org.dendrite.core.auth;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 账号与「外置认证服务器」的持久化。
 *
 * <p>两个文件都放在**启动器配置目录**（不是游戏目录）：
 * <ul>
 *   <li>{@code accounts.json} —— 账号列表与当前选中账号</li>
 *   <li>{@code auth-servers.json} —— 外置认证服务器注册表</li>
 * </ul>
 *
 * <p>写入采用「临时文件 + 原子移动」，避免进程被强杀时留下半个 JSON。
 *
 * <p><b>令牌加密</b>：{@code accessToken} / {@code clientToken} / {@code refreshToken}
 * 三个字段经 {@link TokenVault}（AES-256-GCM + 本机 {@code vault.key}）加密后落盘，
 * 磁盘上是 {@code v1:<base64>}，不再是明文。老格式（明文）仍能读，下次保存自动升级。
 * 密钥不可用时退化为明文并告警——安全加固绝不能变成"账号登不上"。
 */
public final class AccountStore {

    private static final Logger LOG = LoggerFactory.getLogger(AccountStore.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String ACCOUNTS_FILE = "accounts.json";
    private static final String SERVERS_FILE = "auth-servers.json";

    /** 需要加密落盘的字段名。 */
    private static final List<String> SECRET_FIELDS =
            List.of("accessToken", "clientToken", "refreshToken");

    /** accounts.json 的结构。 */
    private static final class AccountsDocument {
        List<Account> accounts = new ArrayList<>();
        String activeAccountId;
    }

    /** auth-servers.json 的结构。 */
    private static final class ServersDocument {
        List<ExternalServer> servers = new ArrayList<>();
    }

    /**
     * 外置认证服务器记录。
     *
     * @param serverId      由 apiRoot 派生的稳定 ID
     * @param name          显示名
     * @param apiRoot       authlib-injector API Root
     * @param registerUrl   注册页（可空）
     * @param implementation 服务器实现名
     * @param reachable     上次探测是否连通
     * @param lastCheckedMs 上次探测时间
     */
    public record ExternalServer(
            String serverId,
            String name,
            String apiRoot,
            String registerUrl,
            String implementation,
            boolean reachable,
            long lastCheckedMs) {
    }

    private final Path configDir;
    private final List<Account> accounts;
    private String activeAccountId;
    private final List<ExternalServer> servers;
    /** 令牌加密器；为空表示退化明文（密钥不可用），功能照旧。 */
    private final TokenVault vault;

    private AccountStore(Path configDir, List<Account> accounts, String activeAccountId,
                         List<ExternalServer> servers, TokenVault vault) {
        this.configDir = configDir;
        this.accounts = accounts;
        this.activeAccountId = activeAccountId;
        this.servers = servers;
        this.vault = vault;
    }

    /** 打开（或初始化）账号存储。 */
    public static AccountStore open(Path configDir) {
        TokenVault vault = TokenVault.tryOpen(configDir).orElse(null);
        AccountsDocument accountsDoc = readAccounts(configDir.resolve(ACCOUNTS_FILE), vault);
        ServersDocument serversDoc = read(configDir.resolve(SERVERS_FILE), ServersDocument.class);

        List<Account> accounts = accountsDoc == null || accountsDoc.accounts == null
                ? new ArrayList<>() : new ArrayList<>(accountsDoc.accounts);
        List<ExternalServer> servers = serversDoc == null || serversDoc.servers == null
                ? new ArrayList<>() : new ArrayList<>(serversDoc.servers);
        String active = accountsDoc == null ? null : accountsDoc.activeAccountId;

        if (active == null && !accounts.isEmpty()) {
            active = accounts.get(0).id();
        }
        return new AccountStore(configDir, accounts, active, servers, vault);
    }

    /**
     * 读 accounts.json：先把密文字段还原成明文，再交给 Gson 解析。
     *
     * <p>解密在解析之前做，是为了让 {@link Account} 保持"拿着可用令牌"的语义——
     * 加密只存在于磁盘边界，不污染上层逻辑。
     */
    private static AccountsDocument readAccounts(Path file, TokenVault vault) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            com.google.gson.JsonObject root =
                    com.google.gson.JsonParser.parseString(text).getAsJsonObject();
            if (vault != null) {
                rewriteTokenFields(root, field -> vault.reveal(field));
            }
            return GSON.fromJson(root, AccountsDocument.class);
        } catch (IOException | IllegalStateException
                 | com.google.gson.JsonParseException e) {
            LOG.warn("读取 {} 失败，将按空数据处理：{}", file.getFileName(), e.toString());
            return null;
        }
    }

    /** 逐字段改写 accounts[] 里的令牌字段（加密或解密共用）。 */
    private static void rewriteTokenFields(com.google.gson.JsonObject root,
                                           java.util.function.UnaryOperator<String> transform) {
        if (!root.has("accounts") || !root.get("accounts").isJsonArray()) {
            return;
        }
        for (com.google.gson.JsonElement element : root.getAsJsonArray("accounts")) {
            if (!element.isJsonObject()) {
                continue;
            }
            com.google.gson.JsonObject account = element.getAsJsonObject();
            for (String field : SECRET_FIELDS) {
                if (account.has(field) && account.get(field).isJsonPrimitive()) {
                    account.addProperty(field, transform.apply(account.get(field).getAsString()));
                }
            }
        }
    }

    private static <T> T read(Path file, Class<T> type) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), type);
        } catch (IOException | JsonSyntaxException e) {
            LOG.warn("读取 {} 失败，将按空数据处理：{}", file.getFileName(), e.toString());
            return null;
        }
    }

    // ------------------------------------------------------------------
    //  账号
    // ------------------------------------------------------------------

    public synchronized List<Account> accounts() {
        return List.copyOf(accounts);
    }

    public synchronized Optional<Account> activeAccount() {
        return accounts.stream().filter(a -> a.id().equals(activeAccountId)).findFirst();
    }

    public synchronized String activeAccountId() {
        return activeAccountId;
    }

    /** 新增或按 id 覆盖（同一账号重复登录时更新令牌）。 */
    public synchronized void put(Account account) {
        accounts.removeIf(existing -> existing.id().equals(account.id()));
        accounts.add(account);
        if (activeAccountId == null) {
            activeAccountId = account.id();
        }
        persist();
    }

    public synchronized boolean remove(String accountId) {
        boolean removed = accounts.removeIf(a -> a.id().equals(accountId));
        if (removed) {
            if (accountId.equals(activeAccountId)) {
                activeAccountId = accounts.isEmpty() ? null : accounts.get(0).id();
            }
            persist();
        }
        return removed;
    }

    public synchronized void setActive(String accountId) {
        boolean exists = accounts.stream().anyMatch(a -> a.id().equals(accountId));
        if (!exists) {
            throw new IllegalArgumentException("账号不存在：" + accountId);
        }
        activeAccountId = accountId;
        persist();
    }

    public synchronized Optional<Account> byId(String accountId) {
        return accounts.stream().filter(a -> a.id().equals(accountId)).findFirst();
    }

    // ------------------------------------------------------------------
    //  外置认证服务器
    // ------------------------------------------------------------------

    public synchronized List<ExternalServer> servers() {
        return List.copyOf(servers);
    }

    public synchronized Optional<ExternalServer> server(String serverId) {
        return servers.stream().filter(s -> s.serverId().equals(serverId)).findFirst();
    }

    public synchronized void putServer(ExternalServer server) {
        servers.removeIf(existing -> existing.serverId().equals(server.serverId()));
        servers.add(server);
        persistServers();
    }

    public synchronized boolean removeServer(String serverId) {
        boolean removed = servers.removeIf(s -> s.serverId().equals(serverId));
        if (removed) {
            persistServers();
        }
        return removed;
    }

    // ------------------------------------------------------------------
    //  持久化
    // ------------------------------------------------------------------

    private void persist() {
        AccountsDocument document = new AccountsDocument();
        document.accounts = new ArrayList<>(accounts);
        document.activeAccountId = activeAccountId;
        // 敏感字段在磁盘边界加密；内存里始终是可用的明文，上层不必关心
        com.google.gson.JsonObject json = GSON.toJsonTree(document).getAsJsonObject();
        if (vault != null) {
            rewriteTokenFields(json, vault::seal);
        }
        write(configDir.resolve(ACCOUNTS_FILE), json);
    }

    private void persistServers() {
        ServersDocument document = new ServersDocument();
        document.servers = new ArrayList<>(servers);
        write(configDir.resolve(SERVERS_FILE), document);
    }

    private void write(Path file, Object value) {
        try {
            Files.createDirectories(configDir);
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, GSON.toJson(value), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // 落盘失败不应让 RPC 崩掉，但必须让用户知道
            throw new IllegalStateException("写入账号数据失败：" + file + "（" + e.getMessage() + "）", e);
        }
    }
}
