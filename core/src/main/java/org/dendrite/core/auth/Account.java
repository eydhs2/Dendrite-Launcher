package org.dendrite.core.auth;

import java.util.Locale;
import java.util.UUID;

/**
 * 一个已保存的账号。
 *
 * <p><b>令牌只存在于 Core 内部</b>，绝不通过 gRPC 回传（见 launcher.proto 文件头第 6 条）。
 * 对外只暴露 {@code tokenValid} 与过期时间。
 *
 * @param id            本地稳定 ID
 * @param username      游戏内显示名
 * @param uuid          游戏 UUID（带连字符的小写形式）
 * @param kind          账号类型
 * @param accessToken   访问令牌（敏感）
 * @param clientToken   客户端令牌（敏感，Yggdrasil 用）
 * @param serverId      外置认证服务器 ID（离线账号为空）
 * @param serverName    外置认证服务器显示名
 * @param serverApiRoot 外置认证服务器 API Root（启动时要用它注入）
 * @param skinModel     "default" / "slim"
 * @param expiresAtMs   令牌过期时间；0 表示无过期概念
 * @param refreshToken  微软 refresh token（敏感）。**每次续期都会换新值**，必须随账号落盘，
 *                      否则下次就得让用户重新走一遍浏览器登录
 * @param skinUrl       皮肤 PNG 地址（微软账号登录时由档案接口带回；离线/外置为空）
 * @param msClientId    微软登录时用的 Azure 应用 client id（敏感度低，但必须记住）
 *
 *                      <p>为什么存它：refresh token 是**绑定 client id** 的，
 *                      续期时用的 id 与登录时不一致会直接 invalid_grant。
 *                      为空表示老账号或旧方案（那时用的是官方启动器 id，已停用）。
 */
public record Account(
        String id,
        String username,
        String uuid,
        Kind kind,
        String accessToken,
        String clientToken,
        String serverId,
        String serverName,
        String serverApiRoot,
        String skinModel,
        long expiresAtMs,
        String refreshToken,
        String skinUrl,
        String msClientId) {

    /** 老配置文件里没有新字段时会是 null，统一收敛成空串，省掉全链路判空。 */
    public Account {
        accessToken = accessToken == null ? "" : accessToken;
        clientToken = clientToken == null ? "" : clientToken;
        serverId = serverId == null ? "" : serverId;
        serverName = serverName == null ? "" : serverName;
        serverApiRoot = serverApiRoot == null ? "" : serverApiRoot;
        skinModel = skinModel == null || skinModel.isBlank() ? "default" : skinModel;
        refreshToken = refreshToken == null ? "" : refreshToken;
        skinUrl = skinUrl == null ? "" : skinUrl;
        msClientId = msClientId == null ? "" : msClientId;
    }

    /** 账号类型。 */
    public enum Kind {
        /** 离线账号（无验证）。 */
        OFFLINE,
        /** 微软正版账号。 */
        MICROSOFT,
        /** 外置认证（authlib-injector / Yggdrasil）。 */
        EXTERNAL;

        public static Kind parse(String value) {
            if (value == null) {
                return OFFLINE;
            }
            return switch (value.trim().toLowerCase(Locale.ROOT)) {
                case "microsoft" -> MICROSOFT;
                case "external" -> EXTERNAL;
                default -> OFFLINE;
            };
        }
    }

    /**
     * 离线账号：UUID 由用户名按 Minecraft 官方规则派生
     * （{@code UUID.nameUUIDFromBytes("OfflinePlayer:" + name)}），
     * 保证与官方启动器 / HMCL 生成的 UUID 一致，存档可以互通。
     */
    public static Account offline(String username, String uuidOverride) {
        String name = username == null ? "" : username.trim();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("用户名不能为空");
        }
        String uuid = (uuidOverride != null && !uuidOverride.isBlank())
                ? normalizeUuid(uuidOverride)
                : offlineUuid(name);
        return new Account(
                "offline:" + uuid,
                name,
                uuid,
                Kind.OFFLINE,
                "",
                "",
                "",
                "",
                "",
                "default",
                0,
                "",
                "",
                "");
    }

    /**
     * 微软正版账号。ID 由 UUID 派生，因此同一个账号重复登录只会更新同一条记录。
     *
     * @param clientId 登录用的 Azure 应用 client id（续期时必须用同一个，见 record 注释）
     */
    public static Account microsoft(String username, String uuid,
                                    String accessToken, String refreshToken,
                                    String skinUrl, String skinModel, long expiresAtMs,
                                    String clientId) {
        String normalized = normalizeUuid(uuid);
        return new Account(
                "msa:" + normalized,
                username,
                normalized,
                Kind.MICROSOFT,
                accessToken,
                "",
                "",
                "",
                "",
                skinModel,
                expiresAtMs,
                refreshToken,
                skinUrl,
                clientId);
    }

    /** 兼容旧调用的重载（不带 client id）。 */
    public static Account microsoft(String username, String uuid,
                                    String accessToken, String refreshToken,
                                    String skinUrl, String skinModel, long expiresAtMs) {
        return microsoft(username, uuid, accessToken, refreshToken, skinUrl, skinModel, expiresAtMs, "");
    }

    /** 由用户名推导离线 UUID（与官方规则一致）。 */
    public static String offlineUuid(String username) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + username).getBytes(
                java.nio.charset.StandardCharsets.UTF_8)).toString();
    }

    /** 去掉连字符并转小写，再补回连字符，确保格式统一。 */
    public static String normalizeUuid(String raw) {
        String cleaned = raw.replace("-", "").trim().toLowerCase(Locale.ROOT);
        if (cleaned.length() != 32) {
            throw new IllegalArgumentException("非法的 UUID：" + raw);
        }
        return cleaned.substring(0, 8) + "-" + cleaned.substring(8, 12) + "-"
                + cleaned.substring(12, 16) + "-" + cleaned.substring(16, 20) + "-"
                + cleaned.substring(20);
    }

    /** 令牌是否仍然有效（离线账号恒为 true）。 */
    public boolean tokenValid() {
        if (kind == Kind.OFFLINE) {
            return true;
        }
        if (accessToken == null || accessToken.isBlank()) {
            return false;
        }
        return expiresAtMs <= 0 || System.currentTimeMillis() < expiresAtMs;
    }

    /** 是否是外置认证账号。 */
    public boolean isExternal() {
        return kind == Kind.EXTERNAL;
    }

    public Account withTokens(String newAccessToken, String newClientToken, long newExpiresAtMs) {
        return new Account(id, username, uuid, kind, newAccessToken, newClientToken,
                serverId, serverName, serverApiRoot, skinModel, newExpiresAtMs,
                refreshToken, skinUrl, msClientId);
    }

    /** 微软账号续期后的新状态（refresh token 会轮换，必须一起写回）。 */
    public Account withMicrosoftTokens(String newAccessToken, String newRefreshToken,
                                       String newSkinUrl, String newSkinModel, long newExpiresAtMs) {
        return new Account(id, username, uuid, kind, newAccessToken, "",
                serverId, serverName, serverApiRoot,
                newSkinModel == null || newSkinModel.isBlank() ? skinModel : newSkinModel,
                newExpiresAtMs,
                newRefreshToken == null || newRefreshToken.isBlank() ? refreshToken : newRefreshToken,
                newSkinUrl == null || newSkinUrl.isBlank() ? skinUrl : newSkinUrl,
                msClientId);
    }

    /** 记下这个账号是用哪个 Azure 应用登录的（续期要用同一个 id）。 */
    public Account withMicrosoftClientId(String clientId) {
        return new Account(id, username, uuid, kind, accessToken, clientToken,
                serverId, serverName, serverApiRoot, skinModel, expiresAtMs,
                refreshToken, skinUrl, clientId == null ? "" : clientId);
    }

    /** 是否是微软账号（可以静默续期）。 */
    public boolean isMicrosoft() {
        return kind == Kind.MICROSOFT;
    }
}
