# gRPC 协议速查

唯一协议源：`proto/launcher.proto`（包 `dendrite.launcher.v1`，`java_package = org.dendrite.proto.v1`）。
Java 侧用 `protobuf-gradle-plugin` 生成，Rust 侧用 `tonic-prost-build` + `protoc-bin-vendored`
（自带 protoc 与 WKT include）。**两侧必须同时重新生成**，否则字段号对不上会出现"字段莫名变空"。

本轮（`1.0.0-preview.1`）新增 `ListJavaCandidates`、`InstallJavaRuntime`（server-streaming）、
`RemoveJavaRuntime` 三个 RPC 与配套的 `JavaCandidate` / `JavaInstallProgress` / `JavaInstallStage`；
`LaunchLogResponse` 的信封**没有加字段**——崩溃报告路径与内联分析本来就在 `GameExited` / `CrashHint` 里，
本轮只是让 Rust 侧把它们如实透传给前端（之前被丢掉了）。

历史：M3 收尾 + M4 的 `ExportModpack`、`GetLauncherSettings`、`UpdateLauncherSettings`、
`GetInstanceDefaults`、`UpdateInstanceDefaults`、`ListGameDirectories`、`AddGameDirectory`、
`RemoveGameDirectory`、`SetActiveGameDirectory` 九个 unary RPC。

- 服务 7 个，RPC 51 个，其中 8 个是 server-streaming。
- 传输：HTTP/2 over loopback 明文（不走 TLS：本机进程间通信，只需防其它本机进程误连，用令牌解决）。
- 每个 RPC 都必须带 metadata `dendrite-token`，否则 `UNAUTHENTICATED`。

状态图例：**✓ 已实现** · **△ 部分** · **◻ 仅接口（返回 UNIMPLEMENTED）** · **✗ 未 override**

## 目录

- [CoreService（17/17 已实现）](#coreservice1717-已实现)
  - [Java 一键安装（`JavaCandidate` / `JavaInstallProgress`）](#java-一键安装javacandidate--javainstallprogress)
  - [设置读写（`LauncherSettings`）](#设置读写launchersettings)
  - [新实例默认值 + 全局默认 Java（`InstanceDefaults` / `UpdateInstanceDefaultsRequest`）](#新实例默认值--全局默认-javainstancedefaults--updateinstancedefaultsrequest)
  - [外部启动器探测（`ExternalLauncherReport`）](#外部启动器探测externallauncherreport)
  - [多游戏目录（`GameDirectoryList`）](#多游戏目录gamedirectorylist)
- [InstanceService（6/6 已实现）](#instanceservice66-已实现)
- [InstallService（6/6 已实现）](#installservice66-已实现)
- [GameService（5/5 已实现）](#gameservice55-已实现)
- [CrashService（1/1 已实现）](#crashservice11-已实现)
- [AuthService（11/11 已实现，含微软正版登录）](#authservice1111-已实现含微软正版登录)
- [ContentService（5/5 已实现，双内容源）](#contentservice55-已实现双内容源)
- [三套流信封](#三套流信封)
  - [`InstallProgress`（安装类：`InstallLoader` / `InstallGame` / `InstallModpack` / `InstallMod`）](#installprogress安装类installloader--installgame--installmodpack--installmod)
  - [`LaunchLogResponse`（`LaunchGame` / `AttachConsole`）](#launchlogresponselaunchgame--attachconsole)
  - [`AuthEvent`（`StartMicrosoftLogin`）](#autheventstartmicrosoftlogin)
- [流式调用的三条约定](#流式调用的三条约定)
- [错误码](#错误码)
- [新增一个 RPC 的正确顺序](#新增一个-rpc-的正确顺序)

## CoreService（17/17 已实现）

| RPC | 类型 | 状态 | 说明 |
| --- | --- | --- | --- |
| `Health` | unary | ✓ | 就绪探测（Rust 轮询到 `ready=true` 才撤骨架屏） |
| `GetSystemInfo` | unary | ✓ | 系统信息（内存规划、界面展示） |
| `GetJavaEnv` | unary | ✓ | Java 运行时探测 + 适配评分 |
| `ListJavaCandidates` | unary | ✓ | **可一键安装的官方 Java 清单**（Adoptium API；8/11/17/21/25），带官方 SHA256、包大小、已装状态与是否由启动器管理 |
| `InstallJavaRuntime` | server-streaming | ✓ | 下载 → SHA256 → 解压 → 自检，进度走 `JavaInstallProgress`；`task_id` 可被 `CancelTask` 取消 |
| `RemoveJavaRuntime` | unary | ✓ | 只删配置目录 `jre/` 下的运行时；系统安装的 Java 返回 `removed=false` + 中文原因 |
| `CancelTask` | unary | ✓ | 取消任意长任务 |
| `GetLauncherSettings` | unary | ✓ | 目录信息 + **出站代理及其生效来源**（`system-property` / `env:…` / `config` / `none`）+ 下载源摘要 |
| `UpdateLauncherSettings` | unary | ✓ | 改出站代理：先校验后落盘，非法值一律 `INVALID_ARGUMENT` 且不写文件 |
| `GetInstanceDefaults` | unary | ✓ | 新实例默认值（隔离策略 / 内存 / 窗口 / 额外参数）+ **全局默认 Java**（`java_path`，空 = 自动选择），越界值已收敛 |
| `UpdateInstanceDefaults` | unary | ✓ | 覆盖新实例默认值与全局默认 Java（**全量提交**，返回生效值）；入参是 `UpdateInstanceDefaultsRequest`，用 `clear_java_path` 显式恢复自动选择 |
| `ListGameDirectories` | unary | ✓ | 已知游戏目录（登记过的 + 生效的 + 平台默认），带存在性与版本数 |
| `AddGameDirectory` | unary | ✓ | 登记目录（幂等；必须是已存在的绝对目录） |
| `RemoveGameDirectory` | unary | ✓ | 从清单移除；**生效目录拒绝**（`FAILED_PRECONDITION`） |
| `SetActiveGameDirectory` | unary | ✓ | 切换生效目录：只改配置、返回 `restart_required=true`；有游戏在跑时拒绝 |
| `DetectExternalLaunchers` | unary | ✓ | 探测本机 HMCL / Prism / 官方启动器，**只读目录结构**（不解析配置、不碰账号令牌） |
| `Shutdown` | unary | ✓ | 优雅退出 |

### Java 一键安装（`JavaCandidate` / `JavaInstallProgress`）

| 字段 / 阶段 | 含义 |
| --- | --- |
| `JavaCandidate.download_url` + `checksum_sha256` | 官方包地址与官方 SHA256；**校验值取不到时 Core 拒绝安装**（不存在"跳过校验"的开关） |
| `JavaCandidate.suits` | 适合哪些 MC 版本（人话，界面直出） |
| `JavaCandidate.installed` / `managed` | 本机是否已有同主版本；`managed=true` 表示装在启动器 `jre/` 下，可删 |
| `JavaInstallStage` | `RESOLVING → DOWNLOADING → VERIFYING → EXTRACTING → PROBING → COMPLETED`（失败/取消各有终态） |
| `JavaInstallProgress.transfer` | 复用 `FileTransferProgress`（字节、速度、ETA），与安装流同一套语义 |
| `installed_home` / `installed_executable` / `installed_version` | 完成帧回填真实落盘位置与自检版本 |

### 设置读写（`LauncherSettings`）

设置页要能回答"我填的代理到底生效了吗"，所以响应里**分开给两组值**：

| 字段 | 含义 |
| --- | --- |
| `http_proxy` | `config.json` 里存的值（空 = 没配过） |
| `http_proxy_effective` | Core 此刻真正在用的端点（空 = 直连） |
| `http_proxy_source` | `system-property` / `env:DENDRITE_HTTP_PROXY` / `env:HTTPS_PROXY` / … / `config` / `none` |
| `http_proxy_explicit_direct` | 该来源显式写了 `none`/`direct`（区别于"根本没配置"） |
| `download_sources` | 下载源策略摘要（按用途逐条），**从 `MirrorRules` 真实规则表 + CurseForge Key 状态推导**，当前只读 |
| `curseforge_official` | 是否已配置 CurseForge 官方 Key（决定"官方优先"还是"只走免 Key 镜像"） |
| `download_source_details` | 原始 host → 镜像映射逐条（界面**默认折叠**；摘要只给条数与镜像域名，避免几十条 URL 撑爆设置页） |
| `microsoft_client_id` | 微软登录用的 Azure 应用 client id（配置值，可能为空） |
| `microsoft_client_configured` | 是否已有可用 id（配置或 `DENDRITE_MS_CLIENT_ID`） |
| `microsoft_client_source` | `config` / `env:DENDRITE_MS_CLIENT_ID` / `none` |

`UpdateLauncherSettingsRequest` 现在是**整笔提交**：`http_proxy` 与 `microsoft_client_id` 一起传，
Core 一起校验、一起落盘（只改一项时另一项要传原值，否则会被当成清空）。

`UpdateLauncherSettings` 的契约：空串 = 清除配置；`none`/`direct`/`off`/`no` = 显式直连；
其余按 `host:port` / `http://host:port` / `socks5://host:port` 校验，**不合法就整笔拒绝**
（`INVALID_ARGUMENT` + 中文原因），绝不落盘一个必然连不通的地址。
带 `user:pass@` 的地址也会被拒——代理认证没做，存下来只会得到一串 407。

> 生效范围：保存后**新建**的连接立即生效；已建好的 `HttpClient` 仍持有旧策略，
> 重启启动器后全部生效。这句必须在界面上如实说明，不能含糊成"已生效"。

### 新实例默认值 + 全局默认 Java（`InstanceDefaults` / `UpdateInstanceDefaultsRequest`）

读用 `InstanceDefaults`，写用 `UpdateInstanceDefaultsRequest`（字段 1~6 与旧消息同号同类型，
因此旧客户端在线上仍可工作），**全量提交语义**：

| 字段 | 含义与收敛规则 |
| --- | --- |
| `max_memory_mb` | 256～65536；0/负数或越界由 Core 收敛后返回 |
| `isolation` | `isolated`（推荐）/ `shared`；其它非空值 → `INVALID_ARGUMENT` |
| `window_width` / `window_height` | 320～7680，越界收敛 |
| `extra_jvm_args` / `extra_game_args` | 每项一条；写入前去掉空行与首尾空白，上限 200 条 |
| `java_path` | **全局默认 Java**（java 可执行文件绝对路径）；空串 = 未设置（启动时自动选择） |
| `clear_java_path`（仅请求） | true = 清空全局默认 Java、恢复自动选择；**优先于 `java_path`** |

默认 Java 的三种提交意图（这就是它不能只靠「空串 = 清除」表达的原因）：
1. `java_path` 非空 → 设为该路径；
2. `clear_java_path = true` → 清空，恢复自动选择；
3. 两者都为空/假 → **保持现状**——旧客户端不认识新字段，它做全量提交时不能把用户已选的默认 Java 误清掉。

启动时的 Java 解析优先级（Core `JavaPathResolver`，日志写明来源）：

```text
LaunchRequest.java_path（本次临时覆盖）
  > 实例 InstanceInfo.java_path
    > 全局默认 InstanceDefaults.java_path
      > 自动选择（JavaSuitability 按目标游戏版本评分）
```

实例级 Java 的清空：`UpdateInstanceRequest.clear_java_path = true` 会清空实例 pin（恢复跟随全局默认）；
不传该位时 `instance.java_path` 的空串仍表示「不修改」（历史语义，保护旧客户端）。

契约要点（都是为了消灭"界面与后端各说各话"）：
1. **返回的是生效值**，界面必须用它刷新自己（提交 99999 会拿回 7680）；
2. 默认值只在 `CreateInstance` 那一刻抄进实例，之后改默认值**不会**回头改已有实例；
3. `CreateInstanceRequest.isolation` 传 `UNSPECIFIED` 或 `max_memory_mb` 传 0 时，
   才由默认值接管；显式传值永远优先。窗口尺寸与额外参数在请求里没有对应字段，一律取默认值。

### 外部启动器探测（`ExternalLauncherReport`）

| 字段 | 含义 |
| --- | --- |
| `kind` | `hmcl` / `prism` / `official` |
| `root` | 该启动器的数据根（绝对路径） |
| `exists` | 数据根是否存在 |
| `game_directories` | 由它管理的游戏目录（可一键加入我们的清单） |
| `instance_count` | 发现的实例目录数（只数目录，不解析配置） |
| `note` | 讲清楚「读了什么、没读什么」 |

**边界（刻意的）**：只按公开目录约定找 `instances/<名>/.minecraft`（HMCL）与
`instances/<名>/minecraft`（Prism），**不解析任何启动器的配置文件或账号令牌**。
理由：这些内部格式随版本反复变，猜错会把一半错的东西导进来；导入动作只做一件事——
把目录加进我们自己的清单。

### 多游戏目录（`GameDirectoryList`）

一个启动器可以认识多个 `.minecraft`，同一时刻只有一个生效。

| 字段 | 含义 |
| --- | --- |
| `path` | 规范化后的绝对路径（去空白、转绝对、去尾分隔符） |
| `is_active` | Core 此刻真正在用的目录（切换后、重启前会指向"重启后生效的那个"） |
| `is_platform_default` | `%APPDATA%\.minecraft` 这类平台默认位置 |
| `exists` | 目录是否还在（移动硬盘拔了/手动删了会是 false） |
| `version_count` | 只数 `versions/<id>/<id>.json` 存在的目录——半截目录不算版本 |

契约要点：
1. `SetActiveGameDirectory` **只改配置**，返回 `restart_required=true`。外壳（Rust）随后重启 Core
   再取一次清单，所以 UI 侧一次点击就完成切换；
2. 生效目录不允许 `RemoveGameDirectory`（`FAILED_PRECONDITION`）——那是"删掉正在用的目录"；
3. 切换时会把**原生效目录登记进清单**，用户随时能切回去；
4. **有游戏在跑时拒绝切换**：重启 Core 会带走游戏监督，必须先让玩家退出；
5. `InstanceInfo.version_installed`（字段 24）在切换目录后会变 `false`——
   界面据此打「版本缺失」，而不是让用户点启动才看到报错。

能力标签（`Health.capabilities`）：`crash-engine`、`java-discovery`、`downloader`、`bmclapi`。
各 RPC 细项见上表（`Health` 返回版本、协议版本、配置目录、游戏目录、是否默认目录与能力标签）。

## InstanceService（6/6 已实现）

| RPC | 类型 | 状态 | 说明 |
| --- | --- | --- | --- |
| `ListInstances` | unary | ✓ | 含默认实例 ID；首次运行按已安装版本自动补齐 |
| `GetInstance` | unary | ✓ | 单个实例详情（模组数、运行态等为派生值） |
| `CreateInstance` | unary | ✓ | 可指定「创建时立即下载游戏文件」 |
| `UpdateInstance` | unary | ✓ | 内存/窗口/Java/隔离模式/图标/备注/额外参数 |
| `DeleteInstance` | unary | ✓ | 可选是否删游戏文件；运行中拒绝删除 |
| `CloneInstance` | unary | ✓ | 复制版本目录并派生新版本 ID |

## InstallService（6/6 已实现）

| RPC | 类型 | 状态 | 说明 |
| --- | --- | --- | --- |
| `ListLoaders` | unary | ✓ | 11 个加载器的分类、依赖要求、**是否可自动安装**及原因 |
| `ListGameVersions` | unary | ✓ | 官方清单 + 考古分级：`era` / `era_label` / `lost` / `notes` / `java_major` |
| `ListLoaderVersions` | unary | ✓ | 按 MC 版本列出可选加载器版本，标注推荐项 |
| `InstallLoader` | stream | ✓ | 原版 / Fabric / Quilt / Forge / NeoForge 均已实测到 IN_GAME（Forge 47.4.28 / 1.20.1；NeoForge 21.1.265 / 1.21.1）；其它仅目录登记加载器返回带原因的错误 |
| `InstallGame` | stream | ✓ | 原版 client + libraries + natives；**考古版本**额外按旧式索引重建 virtual / resources 资源树，失传条目直接拒绝 |
| `InstallModpack` | stream | ✓ | 导入整合包：本地/在线 Modrinth `.mrpack` 与本地 CurseForge zip；自动补齐原版、Fabric、Quilt，**Forge / NeoForge 走 `ForgeInstaller`**；在线浏览仍只接 Modrinth |

**安装限制（不新增协议字段）**：Forge / NeoForge 运行官方 installer，要求先安装对应原版，
准备 `launcher_profiles.json` 与够新的 Java。NeoForge 官方清单失败可回退 BMCL
`/neoforge/list/<mc>`，默认过滤预发布；安装器 jar 与 SHA1 旁文件候选均遵循 `mirrors.resolve`。
必须先取得 `installer.jar.sha1` 的有效 **40 位十六进制**期望值，再校验下载内容；
所有 jar 候选共用该期望值，不能镜像回退时换 hash、跳过校验或用下载字节自算 hash 自证。
下载成功后按实际 URL 标来源，未知源不冒充官方。

**M1 已闭环（2026-11 轮次）**：官方 maven 的 `neoforge-21.1.265-installer.jar.sha1` 在配置
本地代理（`DENDRITE_HTTP_PROXY`）后可正常取得，值为 `25ce1d35d619ccfd3080076fa5758c18e11a9778`；
安装器退出码 0，`neoforge-21.1.265` 版本目录与 JSON 落盘，随后启动 **达到 IN_GAME**（安装 10112 帧 + 启动 1680 帧 / 失败 0）。
installer 子进程会带上 `-Dhttp(s).proxyHost/-Dhttp(s).proxyPort`（必须在 `-jar` 之前），
否则它自己的 `HttpURLConnection` 会在同一网络里再次超时。

`InstallGame` 的考古版本行为（不新增 RPC，只用 `GameVersionEntry` 的分级字段表达）：
`pre-1.6` 等旧式索引（`virtual` / `map_to_resources`）在资源对象下载后按原始文件名重建
`assets/virtual/<indexId>`（必要时再复制到 `<gameDir>/resources`），启动时把该目录当 `--assetsDir`；
`lost=true` 的失传条目没有任何官方元数据，`InstallGame` 会立刻给出可读错误而不是下载失败。

`ListGameVersions` 的 `GameVersionEntry` 新增（向后兼容的可选字段）：
`era`（`pre_classic`/`classic`/`indev`/`infdev`/`alpha`/`beta`）、`era_label`、`lost`、`notes`、
`java_major`。失传条目只在 `include_snapshots=true` 时追加，`url` 为空，`type="lost"`。
另据 `core/src/main/java/org/dendrite/core/content/ModpackImporter.java`：
forge / neoforge 交给 `ForgeInstaller`（跑官方 installer），Fabric / Quilt 仍走 `MetaLoaderInstaller`；
**四类加载器都能在整合包导入时自动补齐**（`.mrpack` 与 CurseForge zip 共用同一份 `PackSpec`）。
仍未做：整合包没写加载器版本时的猜测、CurseForge 在线浏览/一键导入。

## GameService（5/5 已实现）

| RPC | 类型 | 状态 | 说明 |
| --- | --- | --- | --- |
| `LaunchGame` | stream | ✓ | 状态 + 日志 + 退出 + 崩溃提示，直到游戏退出或客户端取消 |
| `AttachConsole` | stream | ✓ | 重连控制台：补历史行 + 续传实时日志 |
| `StopGame` | unary | ✓ | 优雅停止，超时可强杀 |
| `GetRunState` | unary | ✓ | 单实例运行态 |
| `ListRunningGames` | unary | ✓ | 所有在跑的实例 |

> **重要语义**：`LaunchGame` 流被客户端取消**不会**杀死游戏（相当于只是关掉控制台）。
> 要真正结束游戏必须调 `StopGame`。

**Launch 行为（本轮无 proto 变化）**：
- 继承版本参数按父→子合并；classpath 使用实际 primary jar，缺下载元数据的
  `client-extra` 等库按 `MavenCoords` 推导落盘路径。
- Forge / NeoForge 官方 `${version_name}.jar` 可能是 loader 子 ID，而非实际原版 primary jar。
  BootstrapLauncher `>=0.1.17` 的 `ignoreList` 追加实际 primary jar 文件名；旧版先按文件名匹配库，
  再转完整路径，防止父目录名误排。Forge 已实测的 `ResolutionException` 是本体模块冲突，非 Java 21 归因。
- 自动选择 Java 读取继承合并后的 `javaVersion`，不按 loader 目录名猜要求，跳过 too-old；
  无满足要求的运行时就返回明确错误，不用评分把旧 Java 放行。
- 子进程 exit 后先共享 **3 秒**预算等待 stdout/stderr 到 EOF，再用 **5 秒**预算排空 dispatcher，
  然后发退出通知。队满仍丢旧日志，不阻塞游戏；读取/分发超时明确告警，不能保证超时后尾部完整。
- exit 与 crash_hint 是独立帧；调用方收到 exit 后仍须消费后续诊断与流结束。
  主动 `StopGame` 后的非零退出不等同“未进入游戏就崩溃”，应结合 IN_GAME 与 stop 事实判断。
  冒烟以 8 分钟 watchdog / 9 分钟 deadline 有界等待，并保存全量脱敏日志（见 DEVELOPMENT §4）。

## CrashService（1/1 已实现）

| RPC | 类型 | 状态 | 说明 |
| --- | --- | --- | --- |
| `AnalyzeCrash` | unary | ✓ | 决策树诊断；返回多条 Finding（含证据行号与决策路径） |

## AuthService（11/11 已实现，含微软正版登录）

| RPC | 类型 | 状态 | 说明 |
| --- | --- | --- | --- |
| `StartMicrosoftLogin` | stream | ✓ | **内置已批准 AppID + 标准 OAuth 2.0**：默认 `AUTH_FLOW_BROWSER_LOOPBACK`（Core 自己起回环端口收 code，**本机自动回调 + PKCE**）；`AUTH_FLOW_DEVICE_CODE` 走设备码（大字短码 + Core 轮询）。client id 默认用 **Mojang AppID allow list 已批准的内置 AppID**，用户无需配置；`AUTH_FLOW_BROWSER_REDIRECT`（旧的粘贴回调）回 `UNIMPLEMENTED`，见 §AuthEvent |
| `CompleteMicrosoftLogin` | unary | △ | 旧「粘贴回调地址」入口已停用：Core 直接回 `UNIMPLEMENTED` 并说明"授权后会停在警告页，请用账户页的本机回调/设备码"（历史字段保留） |
| `ListAccounts` | unary | ✓ | 含账号类型、外置认证所属服务器 |
| `AddOfflineAccount` | unary | ✓ | 离线 UUID 由用户名稳定派生 |
| `RemoveAccount` | unary | ✓ | |
| `RefreshAccount` | unary | ✓ | |
| `SetActiveAccount` | unary | ✓ | 设为主用账号 |
| `AddExternalServer` | unary | ✓ | 外置认证服务器（authlib-injector API 根） |
| `ListExternalServers` | unary | ✓ | |
| `RemoveExternalServer` | unary | ✓ | |
| `AddExternalAccount` | unary | ✓ | 在某外置服务器下建账号 |

## ContentService（5/5 已实现，双内容源）

| RPC | 类型 | 状态 | 说明 |
| --- | --- | --- | --- |
| `SearchMods` | unary | ✓ | 按 `source` 分派：Modrinth / CurseForge（后者免 Key 镜像开箱即用，配 Key 走官方） |
| `ListModVersions` | unary | ✓ | 带文件 URL/大小/SHA1 与依赖声明 |
| `ScanMods` | unary | ✓ | 本地 mods 目录检查：缺前置 / 重复 / 跨加载器 / 坏包（只读本地，不联网） |
| `InstallMod` | stream | ✓ | 依赖解析 + 下载 + SHA1 校验；`target` 决定装进 mods/ resourcepacks/ shaderpacks/ |
| `ExportModpack` | unary | ✓ | 实例 → Modrinth `.mrpack`：`files[]` 恒空、内容走 `overrides/`、日志与存档默认排除；回传路径/文件数/字节数/warnings |

> `source` 传 `CONTENT_SOURCE_UNSPECIFIED` 时默认走 Modrinth（无需任何配置即可用）。
> 两个源的协议差异由 `ContentProvider` 适配层抹平，`InstallMod` 的行为完全一致。

## 三套流信封

### `InstallProgress`（安装类：`InstallLoader` / `InstallGame` / `InstallModpack` / `InstallMod`）

```protobuf
message InstallProgress {
  string task_id = 1;
  int64  sequence = 2;        // 流内严格单调递增（跨分支统一编号）
  int64  timestamp_ms = 3;
  InstallStage stage = 4;     // resolving / resolving_dependencies / downloading /
                              // verifying / extracting_natives / running_installer /
                              // patching / finalizing / completed / failed / cancelled
  double stage_progress = 5;
  double overall_progress = 6; // UI 主进度条用这个
  string message = 7;          // 中文状态摘要

  oneof payload {
    FileTransferProgress transfer = 10;  // 字节级进度
    InstallLogLine       log      = 11;
    InstallSummary       summary  = 12;  // 终态汇总
    ErrorDetail          error    = 13;  // 终止性错误，出现后流随即关闭
  }
}
```

### `LaunchLogResponse`（`LaunchGame` / `AttachConsole`）

状态帧 / 日志帧 / 退出帧 / 崩溃提示帧。**退出与崩溃提示是两个独立帧，不是同一个 oneof 分支** ——
合并会导致其中一帧被静默丢弃。

`GameExited` 现在把「崩溃」和「启动失败」分开（字段 6～8）：

| 字段 | 含义 |
| --- | --- |
| `crashed` | 游戏侧代码跑起来之后（进过 `MIXIN_LOADING` 及之后）非 0 退出 |
| `reached_gameplay` | 曾经进入游戏侧代码（用于解释判定依据） |
| `launch_failed` | 启动阶段就失败（`reached_gameplay=false` 且退出码非 0）：Java 版本、参数、库缺失这类环境问题 |
| `failure_phase` | 停住的最远阶段名，例如 `jvmLaunching`（界面直接展示"卡在哪一步"） |
| `crash_report_path` / `last_log_path` | Core 找到的崩溃报告与它自己写的尾部日志副本（找不到就给空串，不编造） |

为什么必须分开：旧实现只看 `exitCode != 0`，于是"Java 太旧导致启动失败"也会被当成崩溃，
每次启动失败弹一次崩溃排查面板。现在启动失败只在主页给一条可关闭的提示。

### `AuthEvent`（`StartMicrosoftLogin`）

微软登录在 2026-12 换成**内置已获批 AppID** 后是**一条完整的长连接流**（可能持续几分钟），
用户不需要自建 Azure 应用、也不复制任何东西：

```text
browser{url, redirect_uri, callback_port}   或   device_code{user_code, verification_uri, interval_seconds}
   ↓（等待用户在浏览器完成）
progress{stage="exchanging", message}
   ↓
account{AuthAccount}   ← 成功即写入账号并设为当前
   |  error{message}    ← 终止帧
```

- `flow = AUTH_FLOW_BROWSER_LOOPBACK`（默认）：Core 自己起回环端口收 `code`，客户端**不需要**
  再调任何东西；`flow = AUTH_FLOW_DEVICE_CODE`：Core 自己轮询令牌端点。
- `AUTH_FLOW_BROWSER_REDIRECT` + `CompleteMicrosoftLogin` 仍保留在协议里，但 Core 直接回
  `UNIMPLEMENTED` 并说明"该流程已被微软停用"——旧方案授权后会停在警告页。
- client id 默认是**内置已批准 AppID**（GUID，直接走 v2.0 端点）；可选用
  `StartMicrosoftLoginRequest.client_id` 临时覆盖，或用环境变量 `DENDRITE_MS_CLIENT_ID`
  （自定义 Azure 应用必须自行通过 Mojang AppID 审核）。16 位十六进制的旧 Live 形态
  只保留识别，会在启动登录时被明确拒绝并提示清空覆盖值。
- 令牌**从不回传前端**；`AuthAccount.avatar_url` 携带皮肤地址供头像组件使用。

## 流式调用的三条约定

1. **`sequence` 严格单调递增**，前端可据此合并/排序/丢弃过期帧。
2. **背压时宁可丢日志**，绝不阻塞游戏进程或下载线程。
3. **`error` 是终止性的**：发出后立即 `onCompleted()`，不再有任何帧。

## 错误码

`ErrorCode` 分段：通用 0~8、Java 环境 20~29、下载 30~39、认证 40~49、游戏进程 50~59。
每条错误带 `ErrorDetail{ code, message, retryable, taskId }`，`message` 一律中文，
并且**说清"下一步该做什么"**，而不是只报一个枚举。

典型用法：`INSTANCE_NOT_FOUND` 标记为不可重试（重试没意义）；
`DOWNLOAD_FAILED` 标记为可重试（换镜像可能就好了）。

完整错误码表见 `PROJECT_REQUIREMENTS.md` 附录 D。

## 新增一个 RPC 的正确顺序

1. 改 `proto/launcher.proto`（**只加字段、不改已有字段号**）。
2. `./gradlew.bat :core:build` —— Java 侧重新生成并编译。
3. `cargo build`（`ui/src-tauri`）—— Rust 侧 tonic 重新生成。
4. Java 侧加 `ServiceImpl` override；Rust 侧加 `grpc_client.rs` 方法 + `lib.rs` 的
   `#[tauri::command]` + `generate_handler!` 注册。
5. 前端 `ui/src/api.ts` 加类型与 `invoke` 封装。
6. 若有联网行为，补一个 `@EnabledIfEnvironmentVariable(DENDRITE_SMOKE=true)` 的用例。
7. 更新本文的状态表与 `docs/FEATURES.md`。
