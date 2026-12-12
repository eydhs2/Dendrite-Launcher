# Minecraft: Java Edition — App ID 审核表 · Justification（可直接粘贴）

> 用途：提交 https://aka.ms/mce-reviewappid 时，把下面「英文正文」整段贴进 Justification 字段。
> 产品名已从 Aether Launcher 改为 **Dendrite Launcher**，旧名不再使用。
>
> **状态：已获批（2026-12，一次通过）**——批准的 AppID 已内置进启动器
> （`core/.../auth/ClientIdVault.java` 异或存储），用户不再需要自建 Azure 应用。
> 获批记录见文末「获批记录与后续落地检查」。
>
> 提交前确认四件事：
> 1. 已注册 Azure 应用（公共客户端 / 重定向 `http://localhost` / 勾选「允许公共客户端流」）；
> 2. 已记下 Application (client) ID；
> 3. 申请的 scope 只要 `XboxLive.signin offline_access`；
> 4. 联系方式填注册应用用的邮箱。

---

## 英文正文（正式版，约 330 词）

Application overview

Dendrite Launcher is a non-commercial, open-source desktop launcher for Minecraft: Java Edition. It is built as a two-process application: a Rust/Tauri shell for the window and IPC, and a headless Java 21 core that performs installation, launching and crash analysis, connected over a loopback-only gRPC channel. The launcher lets a user sign in with their own Microsoft account, install and repair the game version they already own, manage instances, mods and modpacks, and launch the game. It is functionally comparable to other third-party launchers and to the official launcher: the user must already own Minecraft: Java Edition and signs in with their own credentials. Dendrite Launcher never provides, resells, or shares accounts.

Why API access is required

To authenticate a legitimate owner without ever asking for a Microsoft password, the launcher uses the standard Microsoft OAuth 2.0 authorization-code flow with PKCE and a local loopback redirect (http://localhost:<ephemeral-port>/callback). No token passes through any server we operate; there is no backend service at all.

After the user consents, we need two things only:

1. XboxLive.signin (plus offline_access for refresh tokens), to obtain an Xbox Live / XSTS token for that user;
2. Minecraft Services — POST /authentication/login_with_xbox to exchange the XSTS token for a Minecraft access token, and GET /minecraft/profile to read that player's own username, UUID and skin.

These are the minimum scopes and endpoints required to launch the game. We do not call any other Minecraft or Xbox API, do not read other players' data, and do not offer account-sharing or "login as a service".

Why it should be reviewed

- Non-commercial and open source (AGPL-3.0). No ads, no paid tiers, no data monetisation.
- No redistribution of game content. Client jars, libraries and assets are downloaded from Mojang's official manifest (with mirror fallback) and verified by SHA-1 at runtime. The installer never bundles or re-hosts game files.
- Tokens stay on the user's machine. Access and refresh tokens are stored locally, encrypted with AES-256-GCM using a key generated on that device. They are never uploaded, logged, or shared, and the user can delete them at any time.
- Respects the EULA and ownership checks. We do not bypass authentication or entitlement verification; an account without Java Edition entitlement cannot launch.
- Auditable client identity. The application uses a single stable redirect URI (http://localhost) and the public-client flow only. We can provide read-only repository access, a screen-recorded demo, or any additional information needed to verify the above.

---

## 精简版（如表单有字数上限，约 130 词）

Dendrite Launcher is a non-commercial, open-source launcher for Minecraft: Java Edition. It lets users sign in with their own Microsoft account and launch the copy of the game they already own. Authentication uses the standard OAuth 2.0 authorization-code flow with PKCE and a local loopback redirect (http://localhost), so no token passes through any server we run. We request only XboxLive.signin and offline_access, then call POST /authentication/login_with_xbox and GET /minecraft/profile — the minimum needed to obtain a Minecraft access token and read the player's own profile and skin. We do not redistribute game files (everything is downloaded from Mojang's manifest and SHA-1 verified), do not share or resell accounts, do not bypass ownership checks, and store tokens locally with AES-256-GCM encryption. Source code is available for review.

---

## 各字段怎么填

| 字段 | 建议值 |
| --- | --- |
| Application name | `Dendrite Launcher` |
| Application (client) ID | 你 Azure 应用的 GUID |
| Redirect URI | `http://localhost`（说明：端口运行时随机分配，这是 Azure 对公共客户端的标准允许形式） |
| Requested scopes | `XboxLive.signin offline_access` |
| Platform(s) | Windows 10/11 x64（主目标；代码亦支持 macOS / Linux） |
| Contact email | 注册 Azure 应用所用邮箱 |
| Additional information | 可写：仓库为私有，可按需提供只读访问；可提供演示录屏 |

## 写作边界（审核人最在意的三点）

1. **别写"替代官方启动器""比官方更好"**——写清"用户登自己的号、玩自己买的游戏"。
2. **数据用途必须写死**：只用于本地启动，不落服务器、不分析、不共享。
3. **不承诺做不到的事**：不要写"我们不会收集任何数据"然后实现里带遥测；本项目确实没有任何遥测。

---

## 获批记录与后续落地检查

| 项 | 记录 |
| --- | --- |
| 提交渠道 | [aka.ms/mce-reviewappid](https://aka.ms/mce-reviewappid)（Mojang Enforcement 的 AppID 审核表） |
| 提交内容 | 本文件的英文正文 + 下方「各字段怎么填」 |
| 审批结果 | **通过**（2026-12，一次通过，无补件往返；本记录写于 2026-12-12，批准早于该日） |
| 批准的 AppID | `a89cf484-f724-4770-ac6d-139105d22451` |
| 批准含义 | 该 Azure AD 公共客户端进入 Minecraft Services 的 AppID allow list，可调用 `login_with_xbox` 与 `minecraft/profile`（仅限正版账号登录与读取本人档案） |
| 邮件要点（团队转述） | ① 申请的应用 ID 已加入 allow list；② 仅限已声明的用途（用户用自己的微软账号登录、读取本人档案并启动游戏），不得转售/共享账号或绕过所有权校验；③ 后续如需更换 AppID 需重新提交审核 |
| 落地位置 | `core/src/main/java/org/dendrite/core/auth/ClientIdVault.java`（GUID 异或存储；注释说明"这是公开客户端 ID，不是机密"）；文档记录见 `docs/FEATURES.md` §5.0 |

### 获批 ≠ Azure 应用已配好公共客户端

Mojang 批准的是"这个 AppID 能访问 Minecraft 服务"；**OAuth 设备码 / 公共客户端能力
属于 Azure 应用注册自己的配置**，两件事相互独立。2026-12-12 的真实 HTTP 冒烟
（`POST https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode`，
`client_id=a89cf484-f724-4770-ac6d-139105d22451`，`scope=XboxLive.signin offline_access`）
返回：

```text
HTTP 401 invalid_client
AADSTS70002: The provided client is not supported for this feature.
The client application must be marked as 'mobile.'
```

这不是网络问题，也不是"AppID 未被批准"——AppID 确实存在（换成 `/common` 会回
`AADSTS9002346: Application 'a89cf484-…' (Dendrite Launcher) is configured for use by
Microsoft Account users only`，证明应用与类型都对）。它说明 Azure 门户里这两项还没生效：

1. **身份验证 → 高级设置 → 允许公共客户端流 = 是**（清单 `allowPublicClient: true`，
   或部分租户需要 `isFallbackPublicClient: true`）；
2. 平台注册为「移动和桌面应用程序」，重定向 URI 含 `http://localhost`
   （设备码流程还常用 `https://login.microsoftonline.com/common/oauth2/nativeclient`）。

改完门户后重跑冒烟即可验收，命令见 `docs/FEATURES.md` §5.0.1 第 4 步
（`DENDRITE_SMOKE=true` 的 `MicrosoftAuthClientTest.realDeviceCodeEndpointAcceptsBuiltInAppId`；
**device_code 是凭据，任何日志/报告都不要打印**）。

> 换 AppID 的清单：更新本文件的获批记录 → 重算 `ClientIdVault.MASKED_APP_ID` 掩码字节
> → 更新 `docs/FEATURES.md` §5.0 的 AppID → 跑 `:core:build` + `DENDRITE_SMOKE` 冒烟
> → 真实账号登录一次（用户自己的号）。
