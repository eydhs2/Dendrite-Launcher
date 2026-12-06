# 路线图：向 HMCL 对齐并发布 RC

> 依据：`.reference/HMCL`（HMCL 上游完整克隆，986 个 Java 文件，含 HMCL / HMCLCore /
> HMCLBoot / HMCLMultiMCBootstrap / HMCLTransformerDiscoveryService 五个模块）。
> 本文的每一条「HMCL 有」都是从源码里查出来的，不是凭印象写的。

## 目录

- [0. 现状一句话](#0-现状一句话)
- [1. HMCL 功能面盘点（源码实证）](#1-hmcl-功能面盘点源码实证)
  - [1.1 UI 包结构 → 对应到我们的页面](#11-ui-包结构--对应到我们的页面)
  - [1.2 设置项盘点（`org/jackhuang/hmcl/setting/*`）](#12-设置项盘点orgjackhuanghmclsetting)
  - [1.3 核心能力盘点（`HMCLCore/org/jackhuang/hmcl/*`）](#13-核心能力盘点hmclcoreorgjackhuanghmcl)
- [2. 里程碑计划](#2-里程碑计划)
  - [M1 · Forge / NeoForge 安装与启动（P0，**已闭环**：两条路径均实测 IN_GAME）](#m1--forge--neoforge-安装与启动p0已闭环两条路径均实测-in_game)
  - [M1.5 · 考古版本兼容层（Pre-Classic / Classic / Indev / Infdev / Alpha / Beta）—— 本轮新增并完成](#m15--考古版本兼容层pre-classic--classic--indev--infdev--alpha--beta-本轮新增并完成)
  - [M2 · 微软正版登录（P0，**已实现**）](#m2--微软正版登录p0已实现)
  - [M3 · 整合包补齐 + 本地内容管理（P1，**已完成**；只剩 CurseForge 在线浏览）](#m3--整合包补齐--本地内容管理p1已完成只剩-curseforge-在线浏览)
  - [M4 · 设置面补齐（P1，**已完成**；两项非阻塞遗留见末尾）](#m4--设置面补齐p1已完成两项非阻塞遗留见末尾)
  - [M5 · UI/UX 二次重构 + RC（P2，进行中）](#m5--uiux-二次重构--rcp2进行中)
- [3. 已完成的、别再回退的约定](#3-已完成的别再回退的约定)
- [4. 验证基线（每次里程碑都要过）](#4-验证基线每次里程碑都要过)

## 0. 现状一句话

安装、启动、崩溃诊断、实例、账号（离线/外置/微软正版）、双源内容、整合包（`.mrpack` 导入 +
CurseForge zip 导入 + `.mrpack` 导出）、本地模组检查、材质/光影、**Java 一键下载安装**、
**游戏意外退出排查面板**与发行工程已有主流程。
**M1 已闭环**：Forge 47.4.28 / 1.20.1 与 **NeoForge 21.1.265 / 1.21.1**
都实测安装成功并启动到 IN_GAME（NeoForge 的 installer SHA1 在配置本地代理后可从官方 maven 取得）。
**M1.5 考古兼容层**（Pre-Classic～Beta）、**M2 微软正版登录**（免 Azure 注册）、
**M3 整合包补齐 + 本地内容管理**（仅剩 CurseForge 在线浏览）、**M4 设置面补齐**（含 Java 运行时时装）
均已完成；**M5 进行中**：资源下载页已按内容平台重做（严禁品牌元素）、Java 已并入设置。
版本已提到 `1.0.0-preview.4`（改名 Dendrite Launcher）并跑完出包脚本。

| 差距 | 影响 | 状态 |
| --- | --- | --- |
| Forge / NeoForge 安装与启动验收 | 两条路径都已实测 IN_GAME；installer SHA1 需可访问官方 maven（受限网络配 `DENDRITE_HTTP_PROXY`） | **已完成** |
| 考古版本（Pre-Classic/Classic/Indev/Infdev/Alpha/Beta） | 官方清单里的远古版本可装可启动；Indev 与部分构建官方从未公开 → 标注[已失传] | **已完成** |
| 出站代理 | 所有 HttpClient 与 installer 子进程统一走代理；设置页已可编辑并回显生效来源 | **已完成（能力 + 入口）** |
| 微软登录 | **已重做**：旧「借官方启动器 client id + 手动粘授权码」被微软拦停，改为自建 Azure 应用的标准 OAuth（PKCE 本机回调 / 设备码双通道）；真实账号 E2E 待用户提供 client id 后验证 | 已完成（代码）/ △ 待真人验证 |
| Java 运行时自动下载 | **已完成**：官方 Adoptium 清单 + SHA256 校验 + 解压自检；配代理后实测装完 Java 17（182.3 MiB / 179 秒，含自检与扫描闭环） | **已完成** |
| CurseForge 整合包（zip + manifest.json） | **本地 zip 已支持**（按 projectID+fileID 回查文件）；在线浏览仍只接 Modrinth | 部分完成 |
| 整合包导出（实例 → `.mrpack`） | 端到端冒烟通过（2 文件 / 271735 字节，sha1 与 zip 内容逐项校对）；`files[]` 恒空，不伪造下载地址 | **已完成** |
| 本地模组检查 | `ModScanner` 报缺前置/重复/跨加载器/坏包，实例卡片一键出报告（意外退出面板里也能就地跑） | **已完成** |
| 游戏意外退出排查 | 退出即弹面板：结论 + 崩溃报告/日志/Java/内存/模组 8 个可执行动作 | **已完成** |
| UI/UX 二次重构 + RC 打包 | 内容浏览与 Java 页已重做；世界/数据包视图、皮肤库、代码分割仍未做 | 进行中（P2） |

---

## 1. HMCL 功能面盘点（源码实证）

### 1.1 UI 包结构 → 对应到我们的页面

| HMCL 包 | 承载的功能 | 我们对应 |
| --- | --- | --- |
| `ui/main` | 主框架、标题栏、导航、页面容器 | `App.tsx`（标题栏 + 侧栏 + 页面容器） |
| `ui/instances` | 实例列表、实例设置、世界/数据包/资源包管理 | `pages/Instances.tsx`（缺世界/数据包视图） |
| `ui/download` | 版本 / 模组 / 整合包 / 世界 / 资源包 / 光影的下载与安装（多 provider） | `pages/Download.tsx`（缺世界下载、缺 provider 选择） |
| `ui/account` | 账号列表、离线账号、皮肤预览、外置认证服务器 | `pages/Accounts.tsx`（缺皮肤预览与皮肤库） |
| `ui/game` | 游戏启动、日志窗口、游戏设置 | `Home.tsx` + `state/launch.tsx`（缺独立游戏设置页） |
| `ui/game/launch` | 启动参数、Java 选择、崩溃分析 | `LaunchCommandBuilder` + `pages/Crash.tsx` |
| `ui/skin` | **JavaFX 3D 皮肤渲染**（SkinCanvas / SkinCube / SkinMultipleCubes） | `PlayerHead.tsx`（2D 伪 3D，含内层 + 配饰层） |
| `ui/nbt` | NBT 编辑器（存档/物品数据） | ✗ 未做 |
| `ui/export` | 整合包导出 | ✓ 实例详情抽屉「导出整合包」（`ExportModpack` → `.mrpack`） |
| `ui/terracotta` | 陶瓦联机（HMCL 的联机功能） | ✗ 非目标（需要服务端） |
| `ui/wizard` | 安装/下载向导骨架 | `pages/InstallDialog.tsx` |
| `ui/decorator` | 装饰器（无边框窗口、动画） | `App.tsx` 自绘标题栏 |
| `ui/construct` | 自绘控件体系（列表、标签、提示） | `ui.tsx` |

### 1.2 设置项盘点（`org/jackhuang/hmcl/setting/*`）

HMCL 的设置项比我们细。按类归并后，我们缺的用 ✗ 标出：

| 分类 | HMCL 设置项 | 我们 |
| --- | --- | --- |
| 外观 | `ThemeColorType`（主题色）· `BackgroundType`（壁纸）· `FontManager`（字体）· `LauncherVisibility` | ✓ 已有（色板/壁纸/字体/密度/圆角/动效） |
| 外观 | `GameWindowType` · `GameInstanceIconType`（实例图标来源策略） | △ 实例图标已支持自定义，但没有"全局策略" |
| 游戏 | `GameSettings` / `GameSettingsPresets` / `DefaultIsolationType` | △ 实例级齐了 + **全局默认值（内存/隔离/窗口/参数）已有**；仍缺**多套命名预设** |
| 目录 | `GameDirectories` / `GameDirectoryManager` / `EnumCommonDirectory` | △ 多目录清单 + 切换已做；缺按目录分组的实例视图 |
| 下载 | `DownloadProviders` / `DownloadSource` / `ProxyManager` / `ProxyType` | △ 有镜像策略与 CF Key、**代理设置与下载源列表已接**；仍缺 provider 顺序自定义 ✗ |
| 账号 | `Accounts` / `AuthlibInjectorServers` / `AccountMetadataStore` / `AccountPrivateData` | ✓ 主体已有，缺元数据与皮肤库 |
| 安全 | `ProtectedPayload`（敏感数据保护） | ✓ 令牌加密落盘（AES-256-GCM + 本机密钥）；仍缺 OS 凭据库 |
| 状态 | `LauncherState` / `UserState`（窗口尺寸、上次页面等） | △ 主题持久化有，窗口状态没有 |
| 迁移 | `LegacyConfigMigrator` / `LegacyGameSettingsMigrator` | △ 只导入游戏目录（不迁移账号/主题/下载源键值） |

### 1.3 核心能力盘点（`HMCLCore/org/jackhuang/hmcl/*`）

| 域 | HMCL 能力 | 我们 |
| --- | --- | --- |
| `addon` | 模组/资源包/光影/世界的枚举、**按加载器解析依赖与冲突** | △ 本地 mods 扫描已做（缺前置/重复/跨加载器/坏包）；**缺资源包/世界枚举与跨版本冲突图** |
| `auth` | 微软 OAuth（设备码 + 授权码）、离线、外置认证 | ✓ 微软（旧版授权码，免 Azure 注册）、离线、外置认证 |
| `download` | 官方/Fabric/Quilt/Forge/NeoForge/OptiFine/LiteLoader/CurseForge/Modrinth/Remote provider | △ 六条路径已通；**LiteLoader 安装器已实现但上游不可用**（镜像 md5 与清单不符，见 FEATURES §6.4），OptiFine 需手动 |
| `game` | 版本清单、库解析、启动参数、身份、崩溃报告 | ✓ 主体已有 |
| `launch` | 启动器（含 agent、natives 处理） | ✓ 已有 |
| `java` | Java 探测、版本库下载（Adoptium） | △ 探测有，**缺自动下载 JRE** |
| `modpack` | `.mrpack` / CurseForge zip / MultiMC / HMCL 自身格式的导入导出 | △ 读写 `.mrpack` + 读 CurseForge zip；**缺 MultiMC 与 HMCL 自身格式** |
| `schematic` | 原理图预览 | ✗ 非目标 |
| `task` | 任务调度、进度、取消 | ✓ 用 gRPC 流 + 每任务取消 |
| `util` | 皮肤、NBT、文件锁、版本比较 | △ 部分 |

---

## 2. 里程碑计划

### M1 · Forge / NeoForge 安装与启动（P0，**已闭环**：两条路径均实测 IN_GAME）

目标：Forge 1.20.1-47.x 与 NeoForge 21.1.x 不仅有安装接口，还要真实安装并启动至 IN_GAME。

**已落地的 installer 路径**：`install/ForgeInstaller.java` 下载官方 installer，
用 `javaw -jar … --installClient <gameDir>` 无头运行、输出转为 log 帧、按阶段推进进度。
自动补 `launcher_profiles.json`；原版环境须先准备好；使用满足目标 MC 要求的 Java。
`LoaderCatalog` 中 Forge / NeoForge 的 `install_implemented=true` 只说明已有实现，不代表验收全通过。
原生 processors 是后续可选方案，本轮没有改走该路径。

**整合包侧的接线（M3 已补齐）**：`ModpackIndex` 把 Forge / NeoForge 识别成 `loaderId` 而不是
`unsupportedLoaders`，`ModpackImporter` 对这两类加载器直接调 `ForgeInstaller`（并按 MC 版本挑 Java），
Fabric / Quilt 仍走 `MetaLoaderInstaller`。四种加载器现在都能在整合包导入时自动补齐，
详见 FEATURES §2.3。

**Forge 已证实修复并启动通过**：47.4.28 / 1.20.1 历史安装实测退出码 0、JSON 正确、404 秒；
本轮启动已实测 **IN_GAME**。完整尾栈为：

```text
Exception in thread "main" java.lang.module.ResolutionException: Modules minecraft and _1._20._1 export package net.minecraft.obfuscate to module forge
```

根因是官方 `ignoreList` 的 `${version_name}.jar` 指 Forge 子 ID，而实际 primary jar 是
原版 `1.20.1.jar`。修复与回归包括：
- BootstrapLauncher `>=0.1.17` 追加实际 primary jar 文件名；`<0.1.17` 先按文件名匹配库，
  再转完整路径，避免父目录名误匹配；继承参数保持父→子顺序。
- `client-extra` 等缺下载元数据的库按 `MavenCoords` 推导路径。
- 自动 Java 选择读取 merged `javaVersion`，不按 loader 目录名猜，跳过 too-old；
  `JavaSuitability` 已删除错误的 Java 21 崩溃注释，不能继续把本次模块冲突归因 Java。
- `GameProcess` 退出先共享 3 秒等待 stdout/stderr，再 5 秒有界排空 dispatcher；
  队满继续丢旧行、不阻塞游戏，超时明确告警；新增真实尾栈与阻塞消费者回归。
- 崩溃树新增 `forge-primary-jar-module-conflict`，共 41 roots；真实栈命中，generic 模块冲突反例不命中。

**NeoForge 已闭环（阻塞根因 = 网络可达性，不是协议/实现）**：官方 maven 的
`neoforge-21.1.265-installer.jar.sha1` 在配置本地代理后返回
`25ce1d35d619ccfd3080076fa5758c18e11a9778`（40 位十六进制，来自可信 HTTPS 端点，
不是自算值）。为此新增 `download/NetworkPolicy`：统一给所有 `HttpClient` 套代理，
并把 `-Dhttp(s).proxyHost/Port` 传给官方 installer 子进程（必须在 `-jar` 之前，
否则它自己的 `HttpURLConnection` 会重演超时）；回环地址永远直连。
installer 退出码 0、`versions/neoforge-21.1.265/` 与 JSON 落盘、`launcher_profiles.json` 就位，
随后启动实测 **达到 IN_GAME**（专项冒烟：安装 10112 帧 + 启动 1680 帧 / 失败 0）。
  **扩展全量冒烟也已通过**：Vanilla 1.20.1 / Forge 47.4.28 / NeoForge 21.1.265 三段都达到 IN_GAME，
  外加 Fabric / Quilt / 双源内容 / `.mrpack` 全部 PASS；其中 Forge 安装第 1 次网络失败由
  installer 的 3 次重试机制自动救回。

一个必须记住的坑：NeoForge 官方生成的 profile **不会**把 `net.neoforged:neoforge:<ver>`
写进 `libraries`，加载器本体由 FML 通过 `--fml.neoForgeVersion` 与 `-DlibraryDirectory`
按约定定位。旧冒烟断言"libraries 必须含该坐标"会误报失败，现已改为校验可验证契约
（继承原版、mainClass 非空、`--launchTarget`、`libraries/net/neoforged/neoforge/<ver>/neoforge-<ver>-client.jar` 存在）。

**冒烟与验收边界**：
- 全量脱敏游戏日志：`<home>/smoke-<label>-game.log`（label 小写）；8 分钟 watchdog + 9 分钟 gRPC deadline。
  达到 IN_GAME 后主动 stop，继续消费 exit / 独立 crash_hint / EOF；主动 stop 非零退出不作早期 crash。
- `DENDRITE_SMOKE_LOADER_ONLY=true` + 已安装 `DENDRITE_SMOKE_VERSION_ID` 可快速复核启动，
  `DENDRITE_SMOKE_NEOFORGE_ONLY=true` 可专项安装/启动；两者互斥，均必须显式设安全 `DENDRITE_SMOKE_DIR`。
  所有复用目录限定 TEMP 独立子目录并检查符号链接/junction 逃逸；普通冒烟默认新建 temp。
- 完整扩展模式（`DENDRITE_SMOKE_LAUNCH_FORGE=true`）额外安装原版 1.21.1 与 NeoForge 21.1.x。
  最新基础全量冒烟通过：Forge 47.4.28 强制 SHA1 重装 13532 帧/日志 13076 帧、JSON校验 PASS；
  最新快速启动 1457 帧/失败 0/IN_GAME/GetRunState=false。扩展回归仅剩 NeoForge 可信 SHA1 阻塞。
  CurseForge 最新真实联网 9 项全 PASS；离线 XML 201 项/失败 0/联网默认跳过 11 项。

**结论**：M1 闭环。Forge 侧的历史修复（`ignoreList` 的 primary jar、继承参数顺序、
Java 选择、退出日志排空、崩溃规则）保持不变，不需要重做已验部分。
若日后官方 maven 再次不可达，正确做法是配置代理或换可用来源，
而不是跳过 `installer.jar.sha1` 校验或用下载字节自算哈希自证。

### M1.5 · 考古版本兼容层（Pre-Classic / Classic / Indev / Infdev / Alpha / Beta）—— 本轮新增并完成

远古版本不是"菜单里少几个 id"，而是**元数据形态不同**，需要单独的兼容层：

- 分级识别：`legacy/LegacyEra` 按官方 id 前缀分成六个阶段（`rd-*` / `c0.*` / `in-*` /
  `inf-*` / `a1.*` / `b1.*`），`LegacyCatalog` 提供分级、统计与失传条目。
- Java 8 强制：这些版本的官方 JSON 都声明 `javaVersion=8`，旧式 LWJGL 2 + launchwrapper
  只在 Java 8 上可靠；启动时**要求恰好 8**，不跟随"越高越好"，找不到时给出可操作提示。
- 旧式资源布局：`pre-1.6` 索引带 `map_to_resources`，对象按 hash 存放但游戏按原始文件名读取；
  安装后铺成 `assets/virtual/<indexId>` 并复制到 `<gameDir>/resources`，启动时作为 `--assetsDir`，
  启动期再校验一次（手工拷贝目录/中断重装能自愈）。索引 key 过 `safeResolve` 防路径穿越。
- 阶段识别：远古版本的日志行完全不同（`Using tweak class name` / `Launching wrapped minecraft` /
  `Found likely Minecraft candidate` / `Loading current icons for window`），`GameProcess` 按真实日志补规则；
  这些版本没有主菜单，窗口建好即记为 IN_GAME。
- 失传条目：官方从未公开（如全部 Indev 构建）→ 在版本列表标注 **[已失传]** 并给出介绍，
  安装入口禁用；即使直接调 `InstallGame` 也会立刻得到可读错误，不会伪造版本 JSON。

实测：`c0.30_01c` 安装 749 个资源对象并铺开 virtual/resources 各 749 个文件，
自动选中 `jre1.8.0_503`，游戏窗口标题 `Minecraft` 且进程响应，启动流记录到 IN_GAME。

### M2 · 微软正版登录（P0，**已实现**）

- ~~设备码流（device code）优先~~ → 实测官方 client id 在 Azure v2 设备码端点返回 400，改走 `login.live.com` 旧版授权码（首登粘贴回调）；
- 之后补授权码流（本机起 loopback 回调），体验更好；
- 令牌按 OAuth 约定持久化 + 刷新；`AccountPrivateData` 那类敏感字段加密落盘；
- 皮肤：登录后拉 `sessionserver` 的皮肤 URL，喂给 `PlayerHead` 的 `skinUrl`，
  **伪 3D 的配饰层立刻就有真实数据可用**。

验收：真账号登录 → 获取皮肤 → 启动游戏显示正版皮肤与用户名；
`StartMicrosoftLogin` 事件流有明确阶段（打开浏览器/等待/成功/失败）。

### M3 · 整合包补齐 + 本地内容管理（P1，**已完成**；只剩 CurseForge 在线浏览）

- ~~CurseForge 整合包导入~~ → 本地 zip 已完成（`CurseForgeModpackIndex` + `PackSpec`）；在线浏览待做；
- ~~整合包导出~~ → **已完成**：`content/ModpackExporter` 把实例打成 `.mrpack`
  （`modrinth.index.json` + `overrides/`），`ExportModpack` RPC + Rust `export_modpack`（原生另存为）+
  实例抽屉「导出整合包」。三条硬规矩：`files[]` 恒空（不伪造下载地址）、日志/崩溃报告永不进包、
  存档默认不含；单文件 64 MiB 上限超了记 warning 而非静默截断。
  端到端冒烟：`c0.30_01c` → 2 文件 / 271735 字节，zip 内容 `[modrinth.index.json,
  overrides/mods/payload.jar, overrides/config/smoke.json]`，载荷 sha1 与源 jar 一致。
- ~~本地模组扫描~~ → **已完成**：`content/ModScanner` 读 `fabric.mod.json` /
  `META-INF/mods.toml` / `META-INF/neoforge.mods.toml`，报「缺前置 / 同模组多份 / 跨加载器 / 坏包」，
  实例卡片「检查模组」→ 报告（可复制纯文本，方便贴社区求助）。

### M4 · 设置面补齐（P1，**已完成**；两项非阻塞遗留见末尾）

- ~~代理设置（HTTP/SOCKS）~~ → **已完成**：`GetLauncherSettings` / `UpdateLauncherSettings`
  两个 RPC + 设置页「下载 → 出站代理」卡；校验在 Core 侧做（非法值整笔拒绝、不落盘），
  界面同时显示"实际生效"与"从哪来的"（启动参数 / 环境变量 / 本页配置）。
  **仍未做**：下载 provider 用户自定义顺序；
- ~~下载源策略可视化~~ → **已做（只读）**：`LauncherSettings.download_sources` + 设置页
  「下载 → 下载源策略」列表，内容从 `MirrorRules` 真实规则表与 CurseForge Key 状态推导，
  镜像规则改了列表会跟着变；**仍缺** HMCL 那种可选的 `DownloadProviders` 顺序；
- ~~敏感数据保护（令牌加密落盘）~~ → **已完成**：`auth/TokenVault` 用 AES-256-GCM +
  本机 `vault.key` 加密 `accounts.json` 的 `accessToken` / `clientToken` / `refreshToken`，
  老明文读进来后下次保存自动升级；密钥不可用时退化为明文而不是让登录失败。
  **仍未做**：接 OS 凭据库（DPAPI / Keychain / libsecret）；
- ~~全局默认隔离策略与默认游戏设置~~ → **已做（轻量版）**：`GetInstanceDefaults` /
  `UpdateInstanceDefaults` + 设置页「通用 → 新实例默认值」，可设默认内存 / 隔离策略 /
  窗口尺寸 / 额外 JVM 与游戏参数，越界值在 Core 收敛，**只在创建实例那一刻**生效。
  **仍缺**：HMCL 那种多套**命名预设**（创建/编辑实例时可选）；
- ~~多游戏目录管理（对标 `GameDirectoryManager`）~~ → **已完成（轻量版）**：
  `ListGameDirectories` / `AddGameDirectory` / `RemoveGameDirectory` / `SetActiveGameDirectory`
  四个 RPC + 设置页「通用 → 游戏目录」卡片；切换后由外壳自动重启 Core 生效，
  有游戏在跑时拒绝，旧实例会标「版本缺失」。
  **仍缺**：按目录分组的实例视图、目录级默认 JVM/内存覆盖；
- ~~首次启动可导入已有 HMCL 配置~~ → **部分完成**：`DetectExternalLaunchers` 能找出
  HMCL / Prism / 官方启动器的游戏目录并一键加入清单；**账号、主题、下载源等配置键值仍不迁移**
  （它们的内部格式随版本变，且令牌可能带各自加密）。
- ~~Java 运行时自动下载（对标 HMCL `java` 包的 Adoptium 下载）~~ → **已完成（2026-11 / preview.1）**：
  `ListJavaCandidates` / `InstallJavaRuntime` / `RemoveJavaRuntime` 三个 RPC +
  `download/AdoptiumClient` + `java/JavaRuntimeInstaller`；官方 SHA256 校验、zip-slip 防护、
  装完跑 `java -version` 自检；原「Java 管理」一级页面**并入 `设置 → Java`**。
  **实测**：配 `DENDRITE_HTTP_PROXY` 后完整安装 **Java 17（jdk-17.0.21+9 / 182.3 MiB / 179 秒）**，
  SHA256 校验、解压、自检 17.0.21、`JavaDiscovery` 扫到该运行时，全链路闭环。

### M5 · UI/UX 二次重构 + RC（P2，进行中）

本轮已完成：
- ~~资源下载页按内容平台重做~~：左侧筛选（内容源 / 游戏版本 / 加载器 / 分类 / 排序 / 安装目标）
  + 右侧卡片网格 + 「加载更多」+ 详情弹窗；**严禁品牌元素**（不借 logo / 品牌色 / slogan / 品牌图，
  自检里有专门断言守这条红线）；
- ~~设置 → Java 页签~~：概览 / 下载 Java / 已装运行时三张卡，安装进度可取消、自装运行时可删；
- ~~游戏意外退出排查面板~~：全局挂载，结论来自 Core 内联分析，8 个动作全部可执行。

仍要做：
- 按本文 §1.1 的包对照表补齐缺失视图（世界/数据包、游戏设置页、皮肤库）；
- 统一「设置项 / 列表项 / 卡片」三种密度的视觉语法，清掉历史遗留样式；
- 无障碍与键盘操作（焦点环、Tab 顺序、Esc 关闭对话框）；
- 性能：按页面做代码分割（现在主包 489 kB / gzip 177 kB）；
- 版本号定到 `1.0.0-rc.1`，出安装包 + 便携版 + 校验和 + 发行说明，交付到仓库。

---

## 3. 已完成的、别再回退的约定

这些是踩过坑定下来的，重构时不要推翻：

1. **stdout 只放握手行**，日志一律走 stderr（否则 Rust 解析被污染）。
2. **`-D` 参数必须在 `-jar` 之前**，否则被当成应用参数静默失效。
3. **jar 定位按修改时间倒序**，不按文件名（否则拿到改名前的旧 jar）。
4. **游戏进程优先用 `javaw.exe`**、Core 进程加 `CREATE_NO_WINDOW`
   —— 否则会弹黑色控制台窗口。
5. **头像不旋转**，固定等距视角；皮肤分内层 + 配饰外层两次绘制。
6. **账户入口只保留标题栏左上角一个**。
7. **资源包/光影不按加载器过滤**（平台上没有该分类，会筛成空）。
8. **整合包路径必须过 `safeResolve`**（外部输入，存在路径穿越风险）。
9. **视图自检用 `scripts/ui-check.mjs` 对生产构建跑**，dev HMR 会有假报错。

---

## 4. 验证基线（每次里程碑都要过）

以下在仓库根目录执行；**不要**把 `DENDRITE_HOME` / `DENDRITE_GAME_DIR` 指向测试临时目录之外
（会让 `ModpackExporterTest` 等用例按设计失败，见 HANDOFF §7 第 34 条），
并清理当前 shell 中不需要的联网/专项冒烟开关。**跑冒烟前先确认代理可用**（否则 Forge 段会 3×1200 秒超时）。

```powershell
./gradlew.bat :core:build :core:checkVersion   # 测试总数以最近 :core:build 统计为准
pnpm --dir ui build                           # tsc 严格模式 + 生产产物
cargo build --manifest-path ui/src-tauri/Cargo.toml

# 联网用例（受限网络先设 $env:DENDRITE_HTTP_PROXY="http://127.0.0.1:7897"）
$env:DENDRITE_SMOKE="true"
./gradlew.bat :core:test --tests "*CurseForgeClientTest*" --rerun-tasks
./gradlew.bat :core:test --tests "*JavaDownloadSmokeTest*" --rerun-tasks
$env:DENDRITE_SMOKE_JAVA_DOWNLOAD="true"        # 可选：连真 JDK 一起验（约 100–200 MiB）
Remove-Item Env:DENDRITE_SMOKE, Env:DENDRITE_SMOKE_JAVA_DOWNLOAD -ErrorAction SilentlyContinue

./gradlew.bat :core:smokeClient                # 基础全量冒烟；还须扩展/专项验收，见 DEVELOPMENT §4
node scripts/serve-dist.mjs ui/dist 4174       # 单独终端
$env:SHOT_BASE="http://localhost:4174"; node scripts/ui-check.mjs   # 另一个终端，检查生产构建
pwsh -File scripts/build-release.ps1           # 发布阶段：出包后还要实装验证
```

本轮（`1.0.0-preview.1`）实测：`:core:build` **358 项 / 失败 0 / 跳过 18**（联网用例默认跳过）；
`pnpm build` 通过（主包 489.11 kB / gzip 176.79 kB、CSS 99.24 kB）；生产 UI 自检 **31 项全 PASS**
（含新增「排查面板」「Java 运行时」「内容浏览」，零控制台报错）；`cargo build` 通过；
**基础全量冒烟配代理全 PASS**（21 分 05 秒，Forge 47.4.28 重装 35092 帧 / 518 秒）；
**Forge 启动快速复核 PASS**（862 帧 / IN_GAME / 43 秒）；
**真实 JDK 安装 PASS**（Java 17 / 182.3 MiB / 179 秒，含 SHA256、解压、自检、扫描闭环）。
已出包并完成安装版与便携版实装验证。
**未跑**：扩展模式（`DENDRITE_SMOKE_LAUNCH_FORGE`）、原版 1.21.1、NeoForge 专项、考古专项
（历史证据见 HANDOFF §2，本轮改动未触及这些链路）。
