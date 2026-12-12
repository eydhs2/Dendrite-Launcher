# 功能现状

> 核对基准：`1.0.0-preview.9`（`gradle.properties` / `Cargo.toml` / `tauri.conf.json` / `package.json` 四处一致）。
> 历史里程碑：**M1**（Forge 47.4.28 / 1.20.1 与 NeoForge 21.1.265 / 1.21.1 均实测 IN_GAME）、
> **M1.5 考古兼容层**、**M2 微软正版登录**、**M3 整合包补齐 + 本地内容管理**、
> **M4 设置面补齐**（代理 / 令牌加密 / 新实例默认值 / 多游戏目录 / 导入其它启动器）。
> **preview.1 那轮**：完成 **M4 收尾（Java 一键下载安装 + Java 并入设置）**、
> **游戏意外退出排查面板**、**资源下载页按内容平台重做（不含任何品牌元素）**，
> 并重新出包。上一轮 beta.3 的发行版**不能**作为本轮证据。
> **本轮（preview.9）**：**实例扫描识别**（扫描优先 + 清单叠加）、**侧栏账户**、
> **实例页 / 下载页 / 主页改 HMCL 式布局**、**个性化收敛**（去缩放轴 + 主题包管理 + 字体），
> 以及 N6 收口（断言 ≥200、detect 0、版本 preview.9）。
> 状态标记：
> **✓ 已实现**（代码有，且被真实网络/真实进程验证过）·
> **△ 部分**（能用但有明确边界，见备注）·
> **◻ 仅接口**（RPC/命令存在，但返回 `UNIMPLEMENTED` 或只是占位）·
> **✗ 未做**

## 目录

- [0. 先看这张表：后端能力 vs 界面接线](#0-先看这张表后端能力-vs-界面接线)
- [1. 环境与运行时](#1-环境与运行时)
  - [1.1 Java 环境探测 ✓](#11-java-环境探测-)
  - [1.1.1 Java 一键下载安装 ✓（本轮）](#111-java-一键下载安装-本轮)
  - [1.2 系统信息 ✓](#12-系统信息-)
  - [1.3 数据目录 ✓](#13-数据目录-)
- [2. 安装](#2-安装)
  - [2.1 原版安装 ✓](#21-原版安装-)
  - [2.2 加载器安装](#22-加载器安装)
  - [2.3 整合包导入 ✓（Modrinth `.mrpack`）](#23-整合包导入-modrinth-mrpack)
  - [2.3.1 整合包导出 ✓（实例 → Modrinth `.mrpack`）](#231-整合包导出-实例--modrinth-mrpack)
  - [2.4 材质包 / 光影安装 ✓](#24-材质包--光影安装-)
  - [2.5 考古版本（Pre-Classic / Classic / Indev / Infdev / Alpha / Beta）✓](#25-考古版本pre-classic--classic--indev--infdev--alpha--beta)
  - [2.6 出站代理 ✓（含设置页入口）](#26-出站代理-含设置页入口)
- [3. 启动与运行](#3-启动与运行)
  - [3.1 游戏意外退出 → 排查面板 ✓（本轮）](#31-游戏意外退出--排查面板-本轮)
- [4. 崩溃诊断](#4-崩溃诊断)
  - [4.1 崩溃诊断的可执行化（2026-11）](#41-崩溃诊断的可执行化2026-11)
- [5. 账号](#5-账号)
- [5.0 微软正版登录 ✓（2026-12 已获 Mojang AppID 批准：内置客户端，无需自建应用）](#50-微软正版登录-2026-12-已获-mojang-appid-批准内置客户端无需自建应用)
  - [5.0.1 AppID 准入：自建应用为什么不够，我们如何获批](#501-appid-准入自建应用为什么不够我们如何获批)
  - [5.1 令牌加密落盘 ✓（`auth/TokenVault`）](#51-令牌加密落盘-authtokenvault)
- [6. 实例管理](#6-实例管理)
  - [6.1 新实例默认值（全局预设的轻量版）✓](#61-新实例默认值全局预设的轻量版)
  - [6.2 多游戏目录管理 ✓（对标 `GameDirectoryManager`）](#62-多游戏目录管理-对标-gamedirectorymanager)
  - [6.3 从其它启动器导入 ✓（只读目录结构）](#63-从其它启动器导入-只读目录结构)
  - [6.4 加载器自动安装边界（LiteLoader / OptiFine / Forbric / Morrow）](#64-加载器自动安装边界liteloader--optifine--forbric--morrow)
  - [6.5 Forbric / Morrow 与「升级决策树」](#65-forbric--morrow-与升级决策树)
  - [6.6 分发边界：不内置、不缓存、不代发游戏主体](#66-分发边界不内置不缓存不代发游戏主体)
  - [6.7 服务条款页（`?page=terms`）✓](#67-服务条款页pageterms)
- [7. 内容生态（Modrinth + CurseForge）](#7-内容生态modrinth--curseforge)
  - [7.1 两个源的关系](#71-两个源的关系)
  - [7.2 实现要点](#72-实现要点)
  - [7.3 实测](#73-实测)
- [8. 界面与外观（Refined Matrix M1–M8 定稿）](#8-界面与外观refined-matrix-m1m8-定稿)
  - [8.1 信息架构](#81-信息架构)
  - [8.2 视觉体系（石墨仪器 × Fluent 2）](#82-视觉体系石墨仪器--fluent-2)
  - [8.3 个性化与外观资源包](#83-个性化与外观资源包)
  - [8.4 首次引导与条款](#84-首次引导与条款)
  - [8.5 证据（M8 全量）](#85-证据m8-全量)
- [9. 明确未做或验收未闭环的事](#9-明确未做或验收未闭环的事)
- [10. 已知限制与偏差](#10-已知限制与偏差)

## 0. 先看这张表：后端能力 vs 界面接线

UI/UX 已按 HMCL 的信息架构重构（主页启动中心 / 实例管理 / 资源下载 / 账户 / 启动器设置 / 工具页），
此前"后端打通但界面点不到"的主流程已全部接线。
**本轮变化**：Java 不再是侧栏一级页面，改为 `设置 → Java`；资源下载页改成
「左侧筛选 + 右侧内容卡片」的内容平台式浏览（只借布局与信息密度，不含任何品牌元素）。

| 能力 | Core（Java） | Rust 命令 | 界面 |
| --- | --- | --- | --- |
| Java 环境探测 | ✓ | ✓ `get_java_env` | ✓ 设置 → Java（原「Java 管理」页已并入） |
| **Java 一键下载安装** | ✓ `ListJavaCandidates` / `InstallJavaRuntime` / `RemoveJavaRuntime`（Adoptium 官方包 + SHA256 + 解压自检，见 §1.1） | ✓ `list_java_candidates` / `install_java_runtime`（Channel）/ `remove_java_runtime` | ✓ 设置 → Java「下载 Java」卡（进度条 + 取消 + 删除自装运行时） |
| 崩溃诊断 | ✓ | ✓ `analyze_crash` | ✓ 崩溃诊断页（主页控制台一键带入日志） |
| **游戏意外退出排查面板** | ✓ exit / crash_hint 帧带崩溃报告与日志路径 + 内联分析 | ✓ `launch_game` 事件透传 `crashReportPath` / `lastLogPath` / `analysis`；`reveal_path` 打开文件位置 | ✓ 任意页面弹出（结论 + 8 个可执行动作，见 §3.1） |
| 系统信息 | ✓ | ✓ `get_system_info` | ✓ 关于页（平台 / 线程 / 内存）；Core 未连接时显示「—」 |
| 主题/外观 | — | ✓ `get_accent_color` | ✓ 启动器设置 · 个性化（预设/自定义/系统强调色、壁纸、密度等） |
| 浏览版本清单 | ✓ `ListGameVersions` | ✓ `list_game_versions` | ✓ 资源下载 · 游戏（BMCLAPI 优先，来源标注） |
| 安装原版 | ✓ `InstallGame`（流式） | ✓ `install_game`（Channel） | ✓ 下载页安装 + 实例详情补装，进度对话框可取消 |
| 安装 Fabric / Quilt | ✓ `InstallLoader`（流式，同一套元数据流程） | ✓ `install_loader`（Channel） | ✓ 新建实例向导内直接装 |
| 安装 Forge / NeoForge | ✓ 两条路径都已实测到 IN_GAME（Forge 47.4.28 / 1.20.1；NeoForge 21.1.265 / 1.21.1） | ✓ `install_loader`（Channel） | ✓ 新建实例向导内安装 |
| 安装其它加载器 | ✓ Legacy Fabric / LiteLoader / Cleanroom / Forbric 已真装；Morrow 与 OptiFine 如实标注不可自动装（原因见 §2.2） | ✓ `list_loaders` / `install_loader` | ✓ 加载器选择器会灰掉不可用的并写明原因 |
| 启动游戏 | ✓ `LaunchGame`（流式） | ✓ `launch_game`（Channel） | ✓ 主页启动中心（阶段步进 + 实时控制台） |
| 停止游戏 / 运行态 | ✓ | ✓ `stop_game` / `list_running_games` / `get_run_state` | ✓ 主页运行中状态条 + 停止按钮 |
| 控制台重连 | ✓ `AttachConsole` | ✓ `attach_console` | ✓ 主页控制台（断线自动重连） |
| 实例 CRUD | ✓ | ✓ 列表/创建/详情/更新/克隆/删除 | ✓ 实例管理页 + 详情抽屉（内存/窗口/隔离/Java/额外参数） |
| 账号管理 | ✓ | ✓ 离线/外置 | ✓ 账户页（增删/切换/刷新令牌 + 认证服务器登记） |
| 微软正版登录 | ✓ **内置已获批 AppID + 标准 OAuth 2.0**（本机回调 + PKCE / 设备码；见 §5.0；用户无需自建 Azure 应用） | ✓ `start_microsoft_login` / `complete_microsoft_login` | ✓ 账户页「微软正版登录」向导（本机自动回调 / 设备码大字，开箱即用；自定义客户端 ID 收在折叠高级项） |
| 模组搜索 | ✓ | ✓ `search_mods` | ✓ 资源下载 · 模组（双源 + 版本/加载器/分类筛选 + 左侧筛选栏 + 分页加载） |
| 模组安装 | ✓（含依赖解析，双源） | ✓ `install_mod`（Channel） | ✓ 版本列表对话框内一键安装 |
| 本地模组检查 | ✓ `ModScanner`：缺前置 / 同模组多份 / 跨加载器 / 坏包 | ✓ `scan_mods` | ✓ 实例卡片「检查模组」→ 报告（可复制为纯文本）；意外退出面板里也能就地跑 |
| 整合包导入 | ✓ `InstallModpack`：Modrinth `.mrpack`（本地 + 在线）+ **CurseForge zip**（本地） | ✓ `install_modpack`（Channel） | ✓ 下载页一键导入 + 实例页导入本地文件（选 `.zip` 也能认） |
| 整合包导出 | ✓ `ModpackExporter` → Modrinth `.mrpack`（`files[]` 恒空、日志不进包、存档默认不含，见 §2.3.1） | ✓ `export_modpack`（含原生另存为） | ✓ 实例详情抽屉「导出整合包」对话框 |
| 材质/光影安装 | ✓ `InstallMod` + `ContentTarget` | ✓ `install_mod`（target） | ✓ 下载页直接装进 resourcepacks/ 或 shaderpacks/ |
| 考古版本（Pre-Classic～Beta） | ✓ 分级识别 + 旧式资源布局 + Java 8 强制（见 §2.5） | ✓ `list_game_versions` 透传 `era` / `lost` / `javaMajor` | ✓ 下载页「考古版本」视图：分级徽标、`[已失传]` 条目与介绍 |
| 出站代理 | ✓ 所有 HttpClient + installer 子进程（`DENDRITE_HTTP_PROXY` / `-Ddendrite.httpProxy` / 配置 `httpProxy`） | ✓ `get_launcher_settings` / `update_launcher_settings` | ✓ 设置页「下载」标签「出站代理」卡（校验 + 生效来源回显） |

一句话：**三块面向玩家的主流程（装游戏、开游戏、装模组）已在界面上完全可操作**；
浏览器预览（`pnpm dev` 直开）内置演示数据垫片，可全流程走通做视觉回归。

---

## 1. 环境与运行时

### 1.1 Java 环境探测 ✓

| 项 | 现状 |
| --- | --- |
| 探测来源 | `JAVA_HOME`、`PATH`、Windows 注册表、常见安装目录、启动器内置 JRE、其它启动器目录、用户手动指定 |
| 探测方式 | 起一个短生命周期探针进程读真实 `java.version`/`os.arch`，而不是只看目录名 |
| 输出 | 每个运行时的路径、vendor、版本串、主版本、架构、来源、**适配评分**、是否推荐、特性、耗时 |
| 选择逻辑 | 探测按目标 MC 版本评分；启动自动选择读继承合并后的 `javaVersion`，不从 loader 目录名猜要求，并跳过 too-old（例如 1.20.1 → 17） |
| 实测 | 开发机上探测到 **7 个** Java 运行时 |
| 缓存 | 支持 `force_rescan` 强制重扫；**安装/删除运行时后 Core 会主动失效缓存**（否则新装的 10 分钟内找不着） |

### 1.1.1 Java 一键下载安装 ✓（本轮）

在设置 → Java 里可以直接装官方运行时，不再要求用户自己去 Oracle/Adoptium 网站下载。

- **清单来源**：Eclipse Temurin（Adoptium）公开 API `/v3/assets/latest/<major>/hotspot`，默认列 **8 / 11 / 17 / 21 / 25** 五个 LTS/常用主版本
- **可信性**：下载地址与 **SHA256 都来自官方**（清单里的 `checksum`，缺失时再读官方 `.sha256.txt`）；取不到校验值就**拒绝安装**，绝不"先下载再自算哈希自证"
- **落盘位置**：配置目录 `jre/<release>/`（与 `portable.txt` 一起可整体搬走）；同时是 `JavaDiscovery` 的「启动器自带」扫描根，装完立刻可见
- **安装流程**：下载（多连接 + 断点续传，网络失败自动重试 3 次）→ **SHA256 校验** → 解压到 `.tmp`（zip-slip 防护，`../` 条目直接拒绝）→ 拍平顶层目录整体挪位 → 跑一次 `java -version` 自检（主版本必须与请求一致）
- **删除**：只允许删 `jre/` 下的目录；系统安装的 Java 一律拒绝（会破坏其它软件）
- **实测（清单）**：真实 API 返回 5 条发布（Java 8/11/17/21/25，均带 64 位官方 SHA256，耗时约 3.5–4.2 s）
- **实测（真下载，2026-11-02 补验）**：配 `DENDRITE_HTTP_PROXY` 后完整安装 **Java 17 = jdk-17.0.21+9（182.3 MiB）**：下载 179 秒 → SHA256 校验通过 → 解压 → `java -version` 自检 **17.0.21** → `JavaDiscovery` 扫到该运行时；阶段序列 RESOLVING → DOWNLOADING… → VERIFYING → EXTRACTING → PROBING → COMPLETED。**此前"GitHub 资产域不可达"是本机网络问题，配代理即通**
- **测试**：`AdoptiumClientTest` 9 项（真实响应结构的解析、缺 checksum 降级、非法 checksum 拒绝、归档类型推导、适用文案）；`JavaRuntimeInstallerTest` 9 项（真包下载 + SHA256 + 解压 + 拍平 + 复用 + zip-slip 拒绝 + 删除边界 + 取消）；`JavaDownloadSmokeTest`（联网 2 项：清单 + 真下载，后者需 `DENDRITE_SMOKE_JAVA_DOWNLOAD=true`）

### 1.2 系统信息 ✓

OS 名称/版本/家族、CPU 逻辑核心数与型号、总内存与可用内存、区域语言、游戏目录路径、
配置目录路径、游戏目录是否为默认值。

### 1.3 数据目录 ✓

| 项 | 现状 |
| --- | --- |
| 配置目录 | `%APPDATA%\DendriteLauncher`（便携模式 → `<程序目录>/dendrite-data`，探测 `portable.txt`） |
| 单写者保护 | OS 级 `FileLock` + `.dendrite.lock`；第二个实例启动会**明确报错退出**而不是抢锁 |
| 游戏目录 | 默认 `%APPDATA%\.minecraft`，可被 `DENDRITE_GAME_DIR` 或配置 `gameDirectory` 覆盖 |
| 目录骨架 | 首次启动自动建 `versions/ libraries/ assets/ mods/ config/ saves/ logs/` 等 |

---

## 2. 安装

### 2.1 原版安装 ✓

`InstallGame`：抓版本清单 → 下载 client jar + 全部 libraries（含 natives 解压）→ 落 `versions/<id>/<id>.json`。

- 镜像链路：BMCLAPI 优先、官方回退，按规则表前缀替换（含 assets 对象地址的特殊构造）
- 校验：全部走 SHA1
- 冒烟实测：**168 帧 / 64 个文件 / 通过**

### 2.2 加载器安装

| 加载器 | 自动安装 | 说明 |
| --- | --- | --- |
| 原版 Vanilla | ✓ | 见 2.1 |
| **Fabric** | ✓ | 全链路：元数据 → 版本 JSON 合成（`inheritsFrom`）→ 库文件下载 |
| **Quilt** | ✓ | 与 Fabric 同构（同一套元数据安装器）：meta 版本列表 → profile → 拉库 → 落版本 JSON |
| Legacy Fabric | ◻ | 同上（仅老版本可用） |
| **Forge** | ✓（安装与启动已验） | 官方 installer 以 `--installClient` 无头运行；47.4.28 / 1.20.1 最新强制 SHA1 完整重装通过，修复后启动 IN_GAME |
| **NeoForge** | ✓（安装与启动已验） | 同一 installer 路径；1.21.1 → 21.1.265 实测安装（10112 帧）并启动 IN_GAME（1680 帧 / 失败 0）；官方 `.sha1` 需网络可达（受限网络配 `DENDRITE_HTTP_PROXY`） |
| **LiteLoader** | ✓ | 官方清单 + jar md5 校验；覆盖 1.5.2～1.12.2（已停止维护）。部分 SNAPSHOT 镜像字节与清单 md5 不符会被拒绝，见 §6.4 |
| OptiFine | ◻ | 需要官方安装器交互，且分发条款受限 |
| Cleanroom | ◻ | 仅 1.12.2，生态小 |
| **Forbric** | ◻ | 跨加载器（伪装成 Fabric 版本 `26.2-forbric`，统一 `mods/`，靠 `forbric-mods.txt` 去重） |
| **Morrow** | ◻ | 需 JDK 21+，`.mor` 包按 OS/arch 分发，Rust SDK + Panama FFI + Agent |

**重要**：`LoaderCatalog` 已收录加载器分类、描述、依赖要求和安装实现标记。
Forge / NeoForge 的 `install_implemented=true` 表示已有实现，**不表示所有网络与启动验收通过**；
仅目录登记的加载器在安装时返回带原因的错误，不是笼统的 `UNIMPLEMENTED`。

安装器新增 NeoForge 官方清单失败后的 BMCL `/neoforge/list/1.21.1` 回退、预发布过滤、
`mirrors.resolve` 下载候选、`installer.jar.sha1` **40hex 强制校验**与真实来源标注。
对照 HMCL `NeoForgeRemoteVersion.java:148–168`，该回退已真实获取 260 项，
本次 NeoForge 验收锁 21.1.265（该次清单推荐，非永久最新值）。
当前官方 SHA1 连接超时，BMCL `.sha1` / `.sha256` 404；镜像 jar 能下载但未通过有效期望 SHA1 校验，
不能用下载字节自行算 hash 当作期望值，安装保持阻塞。

冒烟实测：Fabric Loader **0.20.1** 与 Quilt Loader 均安装通过；Forge 47.4.28 历史安装
退出码 0、JSON 正确、404s，本轮修复后启动 IN_GAME。此前扩展冒烟通过至 NeoForge 清单失败；
最新基础全量冒烟通过，强制 SHA1 完整重装 Forge 输出13532帧/日志13076帧并校验JSON；
最新快速Forge启动1457帧/失败0/IN_GAME，NeoForge仍受校验和阻塞，扩展验收未完成。

### 2.3 整合包导入 ✓（Modrinth `.mrpack`）

一次导入会连着做完四件事：**备环境 → 建实例 → 拉文件 → 铺 overrides**。

| 项 | 现状 |
| --- | --- |
| 来源 | 本地 `.mrpack` 文件，或在线 Modrinth 整合包（先下载 `.mrpack` 再导入，导入完删临时文件） |
| 索引 | `modrinth.index.json`（formatVersion 1）：MC 版本、加载器、`files[]`（path/hashes/downloads/fileSize/env） |
| 环境补齐 | 原版缺失自动安装；Fabric / Quilt 复用元数据安装器补齐；**Forge / NeoForge 也已在导入时自动跑 `ForgeInstaller`**（按 MC 版本挑 Java） |
| 落盘 | `files[].path` 原样落到实例目录（`mods/`、`config/`、`resourcepacks/` …） |
| 覆盖层 | `overrides/` 与 `client-overrides/` 按原样铺开 |
| 隔离 | 永远建**独立实例**（`versions/<加载器版本>/`），不与现有实例混装 |
| 容错 | 单个文件下载失败不中断整体导入，如实列进 warnings |
| 安全 | 每个路径都过 `safeResolve`，`../` 与绝对路径一律拒绝 |

**两种格式同一套流程**：`.mrpack` 与 **CurseForge zip**（`manifest.json`）先各自解析成
`ModpackImporter.PackSpec`（文件名 / MC 版本 / 加载器 / 加载器版本 / 文件清单 / overrides 目录名），
之后的补环境、建实例、拉文件、铺 overrides 完全共用。CurseForge 的文件清单只有
`projectID` + `fileID`，靠 `CurseForgeClient.file(...)` 回查真实文件名与 CDN 地址。

**明确的边界**：

- `env.client == "unsupported"` 的文件（服务端专用）**不装**；
- CurseForge 整合包**只支持本地 zip**，在线浏览/一键导入仍未接（免 Key 镜像只覆盖搜索与文件回查）；
- 整合包里没写加载器版本时不做猜测（宁可报错让人补，也不装错版本）。

冒烟实测：自造的最小 `.mrpack` 导入通过，包含一条**路径穿越尝试**
（`overrides/../../../dendrite-evil.txt`）被正确挡在实例目录之外。

### 2.3.1 整合包导出 ✓（实例 → Modrinth `.mrpack`）

`content/ModpackExporter`，入口是实例详情抽屉的「导出整合包」→ 原生另存为 → `ExportModpack` RPC。

- **产物**：标准 `.mrpack`：`modrinth.index.json` + `overrides/**`，Modrinth App / Prism 可直接导入
- **`files[]`**：**恒为空数组**。本地 jar 没有可信下载地址，编一个只会导出"别人装不上"的包；所有内容走 `overrides/`
- **打包范围**：`mods/` `config/` `resourcepacks/` `shaderpacks/` `defaultconfigs/` `scripts/` + `options.txt` `servers.dat` `optionsof.txt` `iris.properties`
- **永不打包**：`logs/`、`crash-reports/`、`.hmcl` 之类的启动器私有目录
- **存档**：**默认不含**，勾「包含存档」才打 `saves/`
- **加载器判定**：从版本 JSON 的 `libraries` 反推：`net.fabricmc:fabric-loader` → `fabric-loader`，`net.minecraftforge:forge:1.20.1-47.2.0` → `forge` + `47.2.0`（去掉 MC 前缀），NeoForge / Quilt 同理；原版则只声明 `minecraft` 并给一条说明性 warning
- **大小上限**：单文件 `64 MiB`，超了跳过并记 warning（不做静默截断）
- **路径安全**：遍历时逐项 `normalize` 校验，绝不把实例目录之外的东西读进包

实测（`DENDRITE_SMOKE_EXPORT=true` 端到端）：装 `c0.30_01c` → 建隔离实例 → 往 `mods/` `config/`
`logs/` `saves/` 分别放文件 → 导出 **2 个文件 / 271735 字节**，解包内容正好是
`[modrinth.index.json, overrides/mods/payload.jar, overrides/config/smoke.json]`；
`files[]` 为空、`dependencies.minecraft=c0.30_01c`、载荷 sha1 与源 jar 一致，
`logs/` 与 `saves/` 都没进包。

### 2.4 材质包 / 光影安装 ✓

`InstallMod` 增加了 `ContentTarget`（MOD / RESOURCEPACK / SHADER），决定落盘目录：

| 目标 | 目录 | 依赖解析 |
| --- | --- | --- |
| MOD | `mods/` | 会解析必需依赖 |
| RESOURCEPACK | `resourcepacks/` | 不解析（资源包没有依赖概念） |
| SHADER | `shaderpacks/` | 不解析 |

**一个容易踩的坑**：资源包与光影在 Modrinth/CurseForge 上**没有加载器分类**，
如果沿用实例的加载器去过滤，搜索结果会直接变成空。所以 `target != MOD` 时
一律不按加载器过滤。

### 2.5 考古版本（Pre-Classic / Classic / Indev / Infdev / Alpha / Beta）✓

一条把 2009～2011 的远古版本真正跑起来的兼容层，代码在
`core/src/main/java/org/dendrite/core/legacy/`（`LegacyEra` / `LegacyCatalog` / `LegacyAssets`）。

| 分级 | id 前缀 | 官方清单 | 我们 |
| --- | --- | --- | --- |
| 先经典版 Pre-Classic | `rd-*` | ✓ 收录 5 个（RubyDung 主类） | ✓ 可装可启动 |
| 经典版 Classic | `c0.*` / `c1.*` | ✓ 收录 4 个 | ✓ 可装可启动（含 `map_to_resources` 资源布局） |
| Indev | `in-*` | ✗ 从未收录 | **已失传**：只展示介绍，拒绝安装 |
| Infdev | `inf-*` | ✓ 收录 1 个 | ✓ 可装可启动 |
| Alpha | `a1.*` | ✓ 收录 28 个 | ✓ 可装可启动 |
| Beta | `b1.*` | ✓ 收录 26 个 | ✓ 可装可启动 |

**兼容层做三件事**（缺一件游戏就会"能起但是残的"）：

1. **Java 版本**：这些版本的官方 JSON 都声明 `javaVersion = 8`，旧式 LWJGL 2 + launchwrapper
   只在 Java 8 上可靠，因此启动时**要求恰好 Java 8**，不跟随"越高越好"；
   找不到 Java 8 时给出可操作的中文提示，而不是硬用 Java 21 撞一个难懂的 native 错误。
2. **旧式资源布局**：`pre-1.6` 索引带 `map_to_resources: true`，对象按 hash 存放但游戏按
   **原始文件名**读取。安装完成后把对象铺成 `assets/virtual/pre-1.6/<原始路径>`，
   并再复制一份到 `<gameDir>/resources/`；启动时把该目录当 `--assetsDir`。
   启动期还会再校验一次（手工拷贝游戏目录或安装中断后能自愈）。
3. **启动识别**：远古版本的输出与现在完全不同（`Using tweak class name …` /
   `Launching wrapped minecraft` / `Found likely Minecraft candidate` /
   `Loading current icons for window from:`），阶段推断按真实日志行补了这几条；
   这些版本**没有主菜单**，窗口建好即视为进入游戏。

**失传条目**：数据放 `core/src/main/resources/legacy/lost-versions-v1.json`，
文案里的 `{published}` / `{earliest}` / `{latest}` 用当前清单的真实统计替换，
所以官方哪天补了条目，文案自动跟着变。失传条目在 UI 里带 `[已失传]` 徽标与整行介绍，
安装按钮不渲染；即使有人直接调 `InstallGame`，也会立刻得到可读错误。

**实测（2026-11 轮次，独立临时目录）**：`c0.30_01c` 安装 749 个资源对象并铺开
`assets/virtual/pre-1.6` 与 `resources/`（各 749 个文件），启动时自动选中
`jre1.8.0_503`，游戏窗口标题 `Minecraft` 且进程响应，阶段帧记录到 IN_GAME。

### 2.6 出站代理 ✓（含设置页入口）

受限网络下 `maven.neoforged.net`、`files.minecraftforge.net` 这类站点会连接超时，
而同一个文件走本地代理（如 `127.0.0.1:7897`）是通的。代理统一收在
`core/src/main/java/org/dendrite/core/download/NetworkPolicy.java`，作用面有两块：
Core 自己的 `HttpClient`，以及官方 installer 子 JVM 的 `-Dhttp(s).proxyHost`。

| 项 | 现状 |
| --- | --- |
| 取值优先级 | `-Ddendrite.httpProxy` > `DENDRITE_HTTP_PROXY` > `HTTPS_PROXY`/`HTTP_PROXY`（含小写）> `config.json` 的 `httpProxy` |
| 写法 | `host:port`、`http://host:port`、`socks5://host:port`；`none`/`direct`/`off`/`no` = 显式直连 |
| 回环 | `127.0.0.1` / `localhost` / `::1` / `*.localhost` **永远直连**，不让本地服务出圈 |
| 认证 | 不支持 `user:pass@host`：明确告警并忽略，而不是发出必然 407 的请求 |
| 设置页 | 「设置 → 下载 → 出站代理」：填地址 → 保存（Core 侧校验，非法值整笔拒绝且不落盘）→ 显示**实际生效**端点与**来源** |
| 生效范围 | 保存后**新建**的连接立即生效；已建好的连接沿用旧策略，重启启动器全部生效（界面如实这么写） |

**为什么设置页要显示"来源"**：环境变量优先级更高，用户填了配置却发现没生效是常见困惑，
只显示配置值会让人在排障时被误导。所以 `GetLauncherSettings` 同时返回配置值、
生效值、来源标签与"是否显式直连"。

**实测**：冒烟客户端在每种冒烟模式下都会跑一遍设置读写——非法值 `127.0.0.1` 被拒并回
「无法识别的代理地址，请用 host:port、http://host:port 或 socks5://host:port」；
合法值 `socks5://127.0.0.1:1080` 回传一致且 `config.json` 落盘可查；清空后文件里不再有该值。
NeoForge 的 installer SHA1 与整包装载正是靠代理才跑通的（见 §2.2）。

---

## 3. 启动与运行

`LaunchGame`（流式）→ 状态帧 + 日志帧 + 退出帧 + 崩溃提示帧。

| 能力 | 现状 |
| --- | --- |
| 启动命令构造 | ✓ 版本 JSON 继承合并（父→子参数顺序）、`os` 规则、natives 路径、classpath 实际 primary jar 首位；无下载元数据的 `client-extra` 等库由 `MavenCoords` 回退 |
| 变量替换 | ✓ `${...}` 占位符；未知占位符保留原样并告警，便于事后定位 |
| JVM 参数 | 内存上下限、用户自定义额外参数、编码、启动器署名 |
| 署名（branding） | ✓ `-Dminecraft.launcher.brand/version/brand.url` + `-Ddendrite.launcher.brand/version/signature/session/instance` |
| 每次启动的标记 | ✓ 每次启动生成唯一 session；同时写 JVM 参数与环境变量 `DENDRITE_LAUNCH_ID` 两处（防包装脚本改写） |
| 进程管理 | ✓ PID 跟踪、优雅停止（先 SIGTERM 等待，超时可强杀）、运行态查询、多开列表 |
| 日志流 | ✓ 队满丢旧行，**不可阻塞游戏**；退出先共享 3 秒等 stdout/stderr，再 5 秒有界排空 dispatcher，超时明确告警；真实尾栈/阻塞消费者回归已补 |
| 控制台重连 | ✓ `AttachConsole`：补发历史行 + 续传实时日志 |
| 退出自动诊断 | ✓ 异常退出自动诊断；exit 与 crash_hint 是两个独立帧，不能合并 oneof |
| Forge / NeoForge 参数修复 | ✓ BootstrapLauncher `>=0.1.17` 的 ignoreList 追加实际 primary jar 文件名；旧版先按文件名匹配库再转完整路径 |
| 冒烟实测 | 原版启动通过；Forge 47.4.28 / 1.20.1 修复后 IN_GAME；NeoForge 21.1.265 安装 10112 帧 + 启动 1680 帧 IN_GAME；考古版本 `c0.30_01c` 安装 + 启动 IN_GAME |

**语义边界（容易误解，特此写明）**：`LaunchGame` 流的终点是「游戏进程退出」或「客户端取消」；
客户端取消**不会杀游戏**（只是关掉控制台）。要停游戏得调 `StopGame`。

### 3.1 游戏意外退出 → 排查面板 ✓（本轮）

闪退时用户手上只有"游戏关了"这一条信息，而真正的排查入口（崩溃报告、日志、Java、内存、模组冲突）
散落在四个页面。所以退出那一刻就把入口一次给全：

| 项 | 现状 |
| --- | --- |
| 判定"意外" | 非 0 退出码 / Core 判定 `crashed` / 存在崩溃报告路径；**主动点「停止游戏」不弹**，避免正常停止被当成崩溃 |
| 弹出位置 | 全局挂一次（`pages/ExitReport.tsx` 挂在 Shell 里），任何页面都会弹；同一会话只弹一次 |
| 事实区 | 退出码、运行时长、游戏版本+加载器、实例内存上限 |
| 结论区 | 直接吃 `crash_hint` 帧里内联的分析结果（主结论标题 / 建议 / 规则 ID / 置信度 / 建议动作），无需再发一次 `AnalyzeCrash`；没有分析时明确写"未识别出已知崩溃模式"，不假装有结论 |
| 排查动作（8 个，全部可执行） | 崩溃诊断（带日志预填跳转）、看游戏日志（回主页展开控制台）、打开日志文件位置、打开崩溃报告位置（`reveal_path`）、检查 Java（跳 `设置 → Java`）、检查模组冲突（就地跑 `scan_mods` 并展示 FATAL 条目）、调大内存（跳实例设置）、复制排查摘要（纯文本，方便贴社区） |
| 打扰控制 | 「以后不再自动弹出」勾选框 + 设置 → 通用里的开关；关掉只关提醒，崩溃横幅与诊断页照旧 |
| 自检 | `scripts/ui-check.mjs`「排查面板」断言：弹窗出现、≥4 项事实、结论含主结论文案、≥8 个动作且六个关键动作齐全、点「检查模组冲突」就地展开结果、「知道了」可关闭 |

加载器冒烟现已保存全量脱敏日志到 `<home>/smoke-<label>-game.log`（label 小写），
用 8 分钟 watchdog + 9 分钟 gRPC deadline；IN_GAME 后主动 stop 并继续消费
exit / 独立 crash_hint / EOF。主动 stop 后非零退出不应被当作早期崩溃。
快速已安装版本入口与 NeoForge 专项入口见 `docs/DEVELOPMENT.md §4.1`；
所有复用模式限制为 TEMP 独立子目录并校验符号链接/junction 逃逸。

---

## 4. 崩溃诊断

数据驱动的决策树引擎（`crash-tree-v1.json`，**改规则不用改代码**）。

| 项 | 现状 |
| --- | --- |
| 规则规模 | **41 个根节点**，13 个分类 |
| 分类 | 模组冲突、模组缺依赖、模组重复、Mixin、Java 版本、Java 架构、内存、显卡、安装残缺、文件损坏、native 库、资源包、其它 |
| 输出 | 主规则 ID、是否崩溃、诊断是否完整、多条结论（严重度/标题/建议/置信度/**决策路径**/可执行动作/相关模组/证据行号与摘录）、关键词、崩溃报告摘录、耗时、引擎版本 |
| 证据导向 | 每条结论都带原文行号与摘录，不给"拍脑袋建议" |
| 加载器专项 | 针对 Forbric（Sodium 无 Fabric API 崩溃、mixin 放宽判定、跨加载器桥接）与 Morrow（JDK 21 要求、`IllegalCallerException` 归属、模组 panic 隔离、平台包放错）各有多条专用规则 |
| Forge 本体模块冲突 | `forge-primary-jar-module-conflict`：实测 `ResolutionException` 的 minecraft / `_1._20._1` 重复导出栈正例命中，generic 模块冲突反例不命中，不误归因 Java |
| 防误判 | 通用 Mixin 规则对 Forbric 加了 `loaderNotIn` 守卫，避免抢走更精确的诊断 |
| 隐私 | 建议文本**绝不泄漏**堆栈原文（有回归测试守着） |
| 冒烟实测 | Java 版本过低 / 模组缺前置 / 内存不足 / 未知崩溃 4 类全部命中正确规则 |

### 4.1 崩溃诊断的可执行化（2026-11）

原来诊断只给结论 + 一串短码动作（`CHANGE_JAVA` 之类），用户看到"换 Java"还得自己回导航找。
现在：

- **动作可点击**：诊断结论里的动作是按钮，点了直接跳到能改的地方
  （`CHANGE_JAVA/INSTALL_JAVA` → Java 管理；`REMOVE_MOD/INCREASE_MEMORY` → 实例管理；
  `REINSTALL/UPDATE_LOADER` → 资源下载）。中文动作名（引擎与演示数据用中文）与短码都做了映射。
- **每个动作带说明**：hover 有"点了会发生什么"，不再是裸短码。
- **判定路径与证据保留**：`decisionPath`（规则链）与日志摘录仍在卡片里，结论可追溯。
- **页面文案说清边界**：结论来自日志规则而非猜测，但只给「最可能」的原因，最终判断在用户手上。

自检断言（崩溃诊断页）：分析后必须渲染结论、动作按钮必须带说明、判定路径与日志证据必须存在，
且点击可跳转的动作必须真的换页。

---

## 5. 账号

### 5.0 微软正版登录 ✓（2026-12 已获 Mojang AppID 批准：内置客户端，无需自建应用）

**先说结论：Dendrite 自己的 Azure AD 公共客户端已通过 Mojang 的 AppID allow list 审核
（AppID：`a89cf484-f724-4770-ac6d-139105d22451`，一次通过）。**
所以用户不再需要注册 Azure 应用、也不用手动粘贴任何东西——内置 AppID 直接走标准 OAuth 2.0，
账户页打开就能点「开始登录」。

历史背景（两道旧墙，现在都已拆掉）：旧方案「借官方启动器 client id + 手动粘贴回调地址」被微软拦停
（授权后会停在「你已进入一个通常不会显示的页面 / Microsoft 绝不会要求你复制或分享此 URL」）；
换成自建 Azure 应用后，又必须单独通过 Mojang 的 AppID 审核才能调用 Minecraft 服务（见 §5.0.1）。

现在只走**内置已批准 AppID 的标准流程**，用户全程不需要复制任何东西：

| 流程 | 说明 |
| --- | --- |
| 本机自动回调（默认） | Core 在 `127.0.0.1` 随机端口起回调服务（`/dendrite/callback`），授权页带 PKCE（S256）+ `state`；浏览器登录完成后自动回到启动器，默认 5 分钟超时 |
| 设备码 | 向 `login.microsoftonline.com/consumers/oauth2/v2.0/devicecode` 申请短码，用户去 `microsoft.com/link` 输一次，Core 轮询结果；本机回调被拦（杀软/防火墙/公司网络）时用这条 |

| 项 | 现状 |
| --- | --- |
| 端点 | v2.0：`/oauth2/v2.0/authorize` · `/token` · `/devicecode`；scope `XboxLive.signin offline_access` |
| client id | **内置**（即上面获批的 AppID，公共客户端 ID，不是机密；源码里异或存储，运行期可提取）。设置 → 账户 或环境变量 `DENDRITE_MS_CLIENT_ID` 可覆盖为自定义 Azure 应用（可选，仅进阶/调试；自定义应用需自行通过 AppID 审核） |
| 形态判定 | GUID（Azure AD 应用）→ 现代 v2.0；16 位十六进制（旧 Live 客户端 ID 的覆盖值）只保留形态识别，Core 会明确提示"该流程已停用，清空覆盖值用内置 AppID" |
| 令牌链 | MS access token → XBL（v2.0 令牌需要 `d=` 前缀）→ XSTS RETAIL → `login_with_xbox` → `profile`（名字 / UUID / 皮肤） |
| 续期 | refresh token **绑定 client id**，所以账号里存了 `msClientId`，续期时用当初登录的那个 id；旧方案登录的老账号会明确提示"请重新登录" |
| 错误可读 | AADSTS700016（应用不在个人账户目录）/ 7000218（没开公共客户端流）/ 65001（未同意）/ 50020（账号类型不符）等都有中文解释；XSTS 2148916233·6235·6238 照旧翻译 |
| 安全边界 | 令牌只在 Core 内；回调只监听回环地址、校验 `state`、用完即关；`CompleteMicrosoftLogin` 保留但直接回"该流程已停用" |

### 5.0.1 AppID 准入：自建应用为什么不够，我们如何获批

这是本项目最容易被低估的一道墙，写清楚以免下次又白折腾。好消息是**我们已经走完了**：

| 事实 | 证据 |
| --- | --- |
| 自建 Azure 应用即使**配置全对**（公共客户端流 ✓ / 重定向 ✓ / 多租户+个人账户 ✓），调用 `login_with_xbox` 仍会被 Minecraft 服务拒成 `403 Invalid app registration` | Microsoft Q&A [5768276](https://learn.microsoft.com/en-us/answers/questions/5768276/how-to-get-xboxlive-signin-permission-for-azure-ap)（2026-02，提问者的配置清单与本项目完全一致） |
| 官方回答：需要**注册 Xbox 开发者计划**（[developer.microsoft.com/games/publish](https://developer.microsoft.com/games/publish)），独立开发者通常走 **ID@Xbox**；加入后才能用 `XboxLive.signin` | 同上被采纳的回答 |
| ID@Xbox 的支持邮箱明确表示**不管第三方启动器**这类请求，且申请要提交一个"可用于提交的游戏" | Microsoft Q&A [5971906](https://learn.microsoft.com/en-us/answers/questions/5971906/xboxlive-signin-minecraft-services-access-for-an-i)（2026-08） |
| 正确的门是 **Mojang 的 AppID allow list 审核**（不是 ID@Xbox）：提交应用 ID + 用途说明，通过后该客户端即可调用 Minecraft Services 的登录/档案接口 | [aka.ms/mce-reviewappid](https://aka.ms/mce-reviewappid)（审核入口）；获批记录见下 |
| 旧方案（借官方启动器 client id + 手动粘授权码）也会被拦：授权后停在「你已进入一个通常不会显示的页面 / 决不要分享此 URL」 | 本项目 2026-11 实测 |
| 旧方案里"用官方 client id 打 Azure v2 设备码端点"返回 400（它不是 Azure AD 应用） | 本项目实测（旧 `MicrosoftAuthClientTest` 已随方案退役删除） |

**获批记录**：2026-12 提交，Mojang Enforcement **一次通过**，批准 AppID
`a89cf484-f724-4770-ac6d-139105d22451` 进入 Minecraft Services 的 AppID allow list。
提交正文与字段填法存档在 [`docs/MCE-APPID-JUSTIFICATION.md`](MCE-APPID-JUSTIFICATION.md)。

**获批后的落地检查（Azure 应用注册侧，只需做一次）**：Mojang 批准的是"这个 AppID 可以访问
Minecraft 服务"，而 **OAuth 设备码 / 公共客户端能力是 Azure 应用自己的配置**，两者独立：

1. portal.azure.com → 该应用 →「身份验证」→ 高级设置 → **允许公共客户端流 = 是**
   （等价于清单里 `allowPublicClient: true` / `isFallbackPublicClient: true`）；
2. 平台注册为「移动和桌面应用程序」，重定向 URI 含 `http://localhost`
   （本机回环回调按运行时端口匹配，这是 Azure 对公共客户端的标准允许形式）；
3. 支持的账户类型选「仅个人 Microsoft 账户」（否则工作/学校账号会走进另一个错误分支）；
4. 2026-12-12 用内置 AppID 对 `/consumers/oauth2/v2.0/devicecode` 做真实 HTTP 冒烟时，
   端点返回 **`401 invalid_client` / `AADSTS70002`（客户端未标记为 mobile/公共客户端）**——
   说明第 1、2 步还没在门户里生效。这不是网络问题，也不是 AppID 未被批准；补齐配置后重跑
   `DENDRITE_SMOKE=true` 的 `MicrosoftAuthClientTest.realDeviceCodeEndpointAcceptsBuiltInAppId` 即可验收。
5. 换 AppID 时同步更新本文件、`ClientIdVault` 的掩码字节与 `MCE-APPID-JUSTIFICATION.md` 的获批记录。

### 5.1 令牌加密落盘 ✓（`auth/TokenVault`）

`accounts.json` 里的三个敏感字段（`accessToken` / `clientToken` / `refreshToken`）
用 **AES-256-GCM** 加密后落盘，磁盘上是 `v1:<base64(iv‖ciphertext‖tag)>`。
用户名、UUID、皮肤地址不加密——它们不是凭据，藏起来只会让排障变难。

| 项 | 做法 |
| --- | --- |
| 密钥 | 配置目录下 `vault.key`（32 字节随机值，首次启动生成；POSIX 上设 600） |
| 算法 | AES/GCM/NoPadding，96 位随机 IV，128 位认证标签；同一明文每次密文都不同 |
| 兼容 | 没有 `v1:` 前缀的值按明文读，**下次保存自动升级**成密文（老用户不用重新登录） |
| 失败降级 | 密钥不可用时退化为明文并告警——安全加固绝不能变成"账号登不上" |
| 解不开 | 换了机器/密钥丢了/文件被动过 → 该令牌作废成空串并告警，**账号本身保留**，用户重新登录即可 |

**它防什么、不防什么**（别当成更强的承诺）：
- 防：备份/同步盘把 `accounts.json` 带走、贴日志/截图时泄露、别的程序随手读文件；
- **不防**以当前用户身份运行的恶意程序——它同样能读 `vault.key`。
  真正的解法是 OS 凭据库（DPAPI / macOS Keychain / libsecret），仍列在 ROADMAP M4。

**备份提醒**：配置目录要整份拷贝（含 `vault.key`）。只拷 `accounts.json` 会让令牌全部失效，
表现为"账号还在但要重新登录"——这是加密的必然代价，文档与界面都必须这么说。

| 类型 | 状态 | 说明 |
| --- | --- | --- |
| 离线账号 | ✓ | 用户名 + 稳定 UUID（离线 UUID 由用户名派生，保证同名同 UUID） |
| 外置认证（authlib-injector） | ✓ | 可添加认证服务器、在该服务器下建账号；启动时注入 `-javaagent` 与 API 根地址 |
| 微软账号 | ✓ | 内置已获批 AppID + 标准 OAuth 2.0（本机回调 + PKCE / 设备码，见 §5.0）；`StartMicrosoftLogin` 发起授权、`CompleteMicrosoftLogin` 完成令牌链 |
| 账号持久化 | ✓ | 存于配置目录，支持列表/设为主用/移除/刷新 |
| 令牌安全 | ✓ | `accessToken` / `clientToken` / `refreshToken` 全部 AES-256-GCM 加密落盘（`vault.key` 本机密钥）；OS 凭据库（DPAPI 等）仍列 ROADMAP |

**外置认证**这块是不少国内服的刚需，已可用；**微软登录已实现并拿到 Mojang AppID allow list 批准**
（内置 AppID，见 §5.0；准入经过与获批记录见 §5.0.1），用户不需要自建 Azure 应用。

---

## 6. 实例管理

| RPC | 状态 | 说明 |
| --- | --- | --- |
| `ListInstances` | ✓ | 首次运行会按已安装版本自动补齐实例，做到「有版本就能玩」 |
| `GetInstance` | ✓ | 含模组数、运行态等派生信息 |
| `CreateInstance` | ✓ | 绑定版本目录名；可选择是否立即下载游戏文件；**未指定的字段由「新实例默认值」接管** |
| `UpdateInstance` | ✓ | 内存、窗口尺寸、Java、隔离模式、图标、备注、额外参数 |
| `DeleteInstance` | ✓ | 可选择只从列表移除 / 同时删游戏文件；运行中会拒绝 |
| `CloneInstance` | ✓ | 复制版本目录并派生新版本 ID |

**隔离模式**：`ISOLATED`（每个版本独立 `versions/<id>/mods|config|saves`，默认）与
`SHARED`（共用根目录）。与 HMCL 的语义一致，所以已有的 `.minecraft` 可以直接指过来复用
（已在装有 **75 个版本目录**的真实 `.minecraft` 上验证，含 OptiFine / NeoForge / 整合包）。

**详情以上游为唯一事实来源**：游戏版本与加载器不从实例配置读，而是从版本 JSON 推断，
避免出现「实例说自己是 Fabric，实际装的是 Forge」这种自相矛盾。

### 6.1 新实例默认值（全局预设的轻量版）✓

设置页「通用 → 新实例默认值」可设：默认内存、默认隔离策略、默认窗口尺寸、
默认额外 JVM / 游戏参数（`GetInstanceDefaults` / `UpdateInstanceDefaults`）。

| 行为 | 说明 |
| --- | --- |
| 生效时机 | **只在创建实例那一刻**抄进实例；之后改默认值不会回头改已有实例（改已有实例去实例详情） |
| 越界收敛 | 内存 256～65536、窗口边 320～7680；提交 99999 会拿回 7680，界面用返回的**生效值**回填 |
| 优先级 | `CreateInstance` 里显式传的隔离策略与内存永远压过默认值；窗口尺寸与额外参数没有请求字段，一律取默认 |
| 缺省 | 没配过时 = 2048 MB / 独立 / 854×480 / 无额外参数（与历史行为一致） |
| 创建对话框 | 打开时用当前默认值预填，用户不动就等于接受默认 |

**与 HMCL 的差距（别夸大）**：HMCL 的 `GameSettingsPresets` 支持**多套命名预设**并在
创建/编辑实例时选择；我们目前只有**一套全局默认值**。多套命名预设仍列在 ROADMAP M4。

### 6.2 多游戏目录管理 ✓（对标 `GameDirectoryManager`）

设置页「通用 → 游戏目录」可登记多份 `.minecraft`（官方的、整合包专用的、移动硬盘上的），
清单里显示每个目录的真实版本数、是否生效、是否平台默认、目录是否还在。

| 行为 | 说明 |
| --- | --- |
| 生效唯一 | 同一时刻只有一个目录生效；清单里 `isActive` 恰好一条 |
| 切换 | 改配置 → **自动重启 Core** → 取新清单；用户只点一次「切换」 |
| 为什么必须重启 | `GameDirectory` 在 Core 启动时注入给安装器/启动器/内容服务，热替换会造出"实例用一个目录、安装器用另一个"的半新半旧状态 |
| 游戏在跑时 | 拒绝切换（`FAILED_PRECONDITION`）：重启会带走游戏进程监督 |
| 原目录 | 切换时自动登记进清单，随时能切回去 |
| 版本缺失 | 切到别的目录后，旧实例的 `versionInstalled` 变 `false`，卡片上打「版本缺失」 |
| 移除 | 当前生效目录不允许移除；其它目录可移除（只影响清单，不动磁盘） |

**实测（冒烟，真实 Core）**：清单 2 条且生效标记唯一、平台默认已列出；登记新目录后
版本数按真实目录统计（1 个）；移除生效目录被拒绝并给出中文原因；切换后
`restart_required=true` 且 `config.json` 落盘可查。

**仍未做**：按目录分组的实例视图（现在实例列表是全局一份，切目录后旧实例显示「版本缺失」）；
目录级默认 JVM / 内存覆盖也还没有。

### 6.3 从其它启动器导入 ✓（只读目录结构）

设置页「通用 → 游戏目录 → 从其它启动器导入」会扫描本机的 HMCL / Prism·MultiMC / 官方启动器，
把它们的**游戏目录**列出来，点一下「加入清单」就变成我们清单里的一个目录。

| 项 | 现状 |
| --- | --- |
| 识别方式 | 公开目录约定：HMCL `instances/<名>/.minecraft`、Prism `instances/<名>/minecraft`、官方 `%APPDATA%\.minecraft` |
| 能导入什么 | **只有游戏目录**（加入多游戏目录清单，切过去即可复用其中的版本与存档） |
| 不导入什么 | 它们的账号、令牌、实例元数据、代理与下载设置——**完全不读** |
| 为什么这么保守 | 这些内部 JSON 在版本之间反复变，猜错会把一半错的东西导进来；HMCL 的令牌还可能带自己的加密。宁可少导，不能导错 |
| 找不到时 | 明确显示「没找到其它启动器的数据目录」，而不是假装成功 |

**与 HMCL `LegacyConfigMigrator` 的差距**：HMCL 能迁移旧版配置**键值**（主题、下载源、JVM 设置等），
我们只导入目录；账号迁移需要先解密它们的存储，属于另一件事，仍未做。

**实测**：`ExternalLauncherDetectorTest` 6 项（真实临时目录：HMCL/Prism 布局、缺 `.minecraft` 的实例不算、
空 `.minecraft` 不算、根不存在、候选根必须是绝对路径）；生产 UI 断言清单里出现 HMCL 条目与「加入清单」按钮、
且明确写着「不会读取或导入它们的账号与令牌」。

### 6.4 加载器自动安装边界（LiteLoader / OptiFine / Forbric / Morrow）

四种"计划收录"的加载器在目录里都有条目（`Loaders` RPC 返回 11 个），界面上也都能看到，
但**能否一键装**取决于上游有没有可信的元数据与校验值：

| 加载器 | 现状 | 依据 |
| --- | --- | --- |
| Fabric / Quilt | ✓ 一键装 | 官方 meta 给完整 profile + 库 SHA1 |
| Forge / NeoForge | ✓ 一键装 | 官方 installer + `.sha1` 旁文件 |
| **LiteLoader** | ✓ 一键装（`LoaderCatalog.implemented=true`） | 2026-11 复核（**以代码为准**）：`dl.liteloader.com/versions/…` 的 1.10.2 / 1.12 / 1.12.2 / 1.7.10 jar **md5 与官方清单一致**；`repo.mumfrey.com` 两个路径 404。`dl.liteloader.com/repo/` 的同名 jar 是另一份文件（1.10.2 实测 md5 `d9c3f8d0…` vs 清单 `8a7c21f3…`），已排到候选末尾，**校验不符一律拒绝**。只有 SNAPSHOT 版本（如 1.8.9）镜像字节不符、会被拒绝，换 1.12.2 这类 RELEASE 版本即可 |
| **OptiFine** | ✗ 不再是加载器，**改为按 mod 使用** | 决策变更（2026-11）：Forge 实例把 OptiFine 的 jar 放进 `mods/`；Fabric 需要额外装 OptiFabric。启动器不代下、不代装（官方禁止第三方直链） |
| Forbric / Morrow | △ **已接版本清单**（GitHub Releases），安装契约未接 | Forbric 发 `forbric-kernel-installer-<ver>.jar`（资产名不带 MC 版本）；Morrow 发 `morrow-client-<MC>-<ver>.jar`（可精确按 MC 过滤）。两者都是 installer/client jar，自动安装要按各自契约验证后才敢开 |

LiteLoader 安装器（`install/LiteLoaderInstaller`）**已启用**（`implemented=true`），带 7 项离线测试：
读官方 `versions.json` → 解析 artefact（含 `artefacts` 与 `snapshots` 两种写法）→
多候选下载 + **md5 门槛**（对不上就换下一个源，全对不上就报错中止，绝不"先装上再说"）→
生成继承原版的版本 JSON（launchwrapper + `--tweakClass`）。
候选顺序把 `dl.liteloader.com/versions/…` 放在前面（与清单一致），`dl.liteloader.com/repo/…`
排在末尾；遇到 SNAPSHOT 版本字节不符时如实报错，不降级安装。

### 6.5 Forbric / Morrow 与「升级决策树」

这两个加载器不是"换个 number 就升级"的普通加载器，**升级前必须先判据**，否则会把实例搞坏。
清单来自 GitHub Releases（`GitHubReleaseCatalog`），列表里会标注预发布与资产名。

**Forbric**（`Ray-T-r/Minecraft-Forbric-mod-loader`）
- 发行版：`forbric-kernel-installer-<ver>.jar`（另有 `.zip` 与 `.bat`/`.command` 包装脚本），
  标签形如 `v0.3.1-beta2`。**资产名不带 MC 版本**，所以清单不按 MC 过滤，note 里如实写"资产未标注 MC 版本"。
- 特殊性：一个实例里同时跑 Fabric / Forge / NeoForge 三种 mod，版本目录会被刻意标成 Fabric，
  三种 mod 放**同一个** `mods/`，同一 mod 的多加载器版本由 `forbric-mods.txt` 记录最终选择。
- 升级决策树（→ 表示"则"）：
  1. 目标 MC 版本变了 → **不要原地升级**，新建实例重装（跨 MC 的 loader 二进制与 tweak 注入点都会变）。
  2. MC 不变、只升 Forbric → 先看它 release 说明里的依赖表（Forge/NeoForge/Fabric 各自的最低版本），
     任一项当前实例不满足 → 先升对应加载器，再升 Forbric。
  3. 升级前把 `mods/forbric-mods.txt` 备份；升级后若出现"同一 mod 双版本"警告，说明记录失效，需要重选。
  4. 已知坑：NeoForge 版 Sodium 缺 Fabric API 会启动即崩——升完先看崩溃诊断，不要直接回退 MC。

**Morrow**（`MorrowMC/Morrow`）
- 发行版：`morrow-client-<MC>-<ver>.jar` / `morrow-server-...`，**MC 版本写死在资产名里**，
  所以清单能按 MC 版本精确过滤（当前实测只有 1.20.1）。
- 特殊性：Rust 原生加载器，mod 用 Rust 写、编译成原生代码，经 Panama FFI + Java Agent + Mixin 接入；
  **要求 JDK 21+**（Panama FFM 是 Java 21 正式特性），mod 以 `.mor` 包分发。
- 升级决策树：
  1. 资产名里的 MC 与实例 MC 不一致 → 直接拒绝（不是"可能不兼容"，是一定不兼容）。
  2. MC 相同 → 比较 Morrow 版本；**跨大版本（1.x→2.x）先看 release 里有没有 breaking change**。
  3. 实例 Java < 21 → 先换 Java 再升 Morrow，否则错在 FFM 初始化，报错信息很难懂。
  4. 升级不覆盖 `mods/*.mor`；但**原生 mod 与 Morrow 本体是 ABI 绑定的**，升级后若 mod 加载失败，
     先按 release 说明升对应 mod，再考虑回退。

**为什么两者都还没接一键安装**：它们的发行版是 installer / client jar，安装语义（是否要跑 installer、
写什么版本 JSON、mods 目录约定）必须按各自契约验证过才敢自动化。现在只做"如实列出版本与资产"，
并在 note 里写明"安装契约尚未接入"——比假装能一键装更诚实。

#### 加载器版本"数量不足 / 误报 0 个"（2026-11 修复）

两个独立成因，都已修：

1. **Core 侧按稳定版过度过滤**：`ListLoaderVersions` 把请求里的 `include_snapshots`
   （界面默认 `false`）透传给加载器清单。但 Forge / NeoForge 的元数据**没有 stable 字段**、
   Quilt 只能靠版本号猜，于是它们几乎所有版本都被判成"不稳定"而过滤掉 → 表现为"一个都没有"。
   现在加载器版本**一律返回全集**（只在 `note` 里标注"不稳定构建"，把选择权交给用户）。
2. **前端把空结果也缓存了**：TTL 缓存会把 `[]` 存 5 分钟，一次瞬时失败/清单未就绪就让界面
   长时间显示"没有版本"。现在**空数组不缓存**，并且加载器选择器加了「重新检测」（绕过缓存重探）。

### 6.6 分发边界：不内置、不缓存、不代发游戏主体

**决策（2026-11）**：安装包与便携版**只含启动器自身**，绝不夹带 Minecraft 的任何游戏主体文件。

| 内容 | 是否随包分发 | 说明 |
| --- | --- | --- |
| `dendrite-launcher.exe` / `core-all.jar` | ✓ | 启动器与 Core，AGPL-3.0，我们自己的代码 |
| Minecraft client jar / libraries / assets | ✗ | 一律运行时从 Mojang 官方（或镜像）下载，并逐文件校验 SHA1 |
| 加载器本体（Fabric/Quilt/Forge/NeoForge/LiteLoader…） | ✗ | 同样运行时从各自官方源下载 |
| JRE | ✗ | 默认用系统已有 Java；只有用户自己往 `jre/` 放才"跟着走"（那是**用户行为**，不是我们分发） |
| 模组 / 整合包内容 | ✗ | 只做下载与安装，不打包进发行物 |

实测核对：`Dendrite-Launcher-1.0.0-beta.3-portable-x64.zip` 解包后只有
`dendrite-launcher.exe`、`core-all.jar`、`README.txt` 三个文件，**没有任何 `.jar`/`assets`/`libraries`**。

**为什么**：把游戏本体打进发行物，和"二次分发 Minecraft 客户端"没有实际区别，既违反 Mojang 的
使用条款，也不是启动器该干的事。**离线急救包**（ROADMAP 阶段四）因此也限定为：
只打包"启动器 + 用户自己的配置备份"，不含任何游戏文件。

### 6.7 服务条款页（`?page=terms`）✓

启动器内独立一页「Dendrite Launcher 服务条款」：左侧导航「关于」下方新增入口，关于页也有一条跳转。

九节内容，每节先给一句"结论"，再列要点：

| 节 | 结论（摘） |
| --- | --- |
| 一、是什么 | 只是本地工具；**不分发、不缓存任何游戏本体文件**，也不打包加载器/模组/整合包 |
| 二、与 Mojang/Microsoft 的关系 | 第三方**非官方**软件，无隶属/授权/背书；商标归各自所有者 |
| 三、EULA | **不代为同意** Minecraft EULA；需自备正版账号；离线模式连他人服务器的合规性自负 |
| 四、第三方内容 | 模组/整合包/加载器/光影的版权与责任归作者；**崩溃、存档损坏、封号风险由使用者与内容作者承担** |
| 五、账号与令牌 | 只存本机并加密；我们没有后端接收凭据；`vault.key` 丢失需重新登录 |
| 六、隐私 | **不收集遥测、不上报、无统计 SDK**；诊断全本地运行 |
| 七、无担保 | 按「现状」提供，不担保兼容性；在适用法律允许范围内不承担间接损失 |
| 八、底线（不可突破） | 禁止：盗版/破解/绕过校验、商业转售与捆绑、去除版权声明后再发布、攻击或采集他人服务器与账号、违反模组许可证再打包 |
| 九、许可证与变更 | AGPL-3.0（与条款并存，冲突以许可证为准）；实质变更记入发行说明 |

"我已阅读并同意" 只把时间戳写进 `localStorage`（`dendrite.terms.accepted`），不上传；页面顶部显示已同意时间。

**它不是法律意见**，也不替代游戏 EULA——文案里写明了这一点。

---

## 7. 内容生态（Modrinth + CurseForge）

| RPC | 状态 | 说明 |
| --- | --- | --- |
| `SearchMods` | ✓ | 关键词 + MC 版本 + 加载器 + 项目类型（mod/modpack/resourcepack/shader）筛选，分页，5 种排序；**双源** |
| `ListModVersions` | ✓ | 按 MC 版本 + 加载器过滤，带文件 URL/大小/**SHA1** 与依赖声明 |
| `InstallMod` | ✓ 流式 | 依赖解析（必需依赖自动补齐，深度限 1 层防环）+ 下载 + SHA1 校验 + 落 `mods/` |

### 7.1 两个源的关系

| 项 | Modrinth | CurseForge |
| --- | --- | --- |
| 需要 Key | 否 | **官方需要**；默认走免 Key 镜像 |
| 默认后端 | 官方 API（镜像备选） | 免 Key 镜像 `mod.mcimirror.top/curseforge` |
| 配 Key 后 | — | 官方优先，失败回退镜像 |
| 下载域名 | `cdn.modrinth.com` | `edge.forgecdn.net`（公开，无需鉴权） |
| 版本粒度 | 一个版本可含多个文件 | **一个文件就是一个版本** |
| 依赖信息 | projectId + versionId + required | 只有 modId + relationType |
| 允许拒绝分发 | 否 | **是**（作者可关 `allowModDistribution`） |

配置 Key 的方式（二选一，环境变量优先）：

```powershell
# 方式一：环境变量
$env:DENDRITE_CURSEFORGE_KEY = "你的 key"

# 方式二：配置目录 config.json
#   %APPDATA%\DendriteLauncher\config.json
{ "curseforgeApiKey": "你的 key" }
```

`Health` 的 capabilities 会返回 `curseforge-official` 或 `curseforge-mirror-only`，
界面可据此提示"内容可能略滞后官方"。

### 7.2 实现要点

- **统一适配层**：`ContentProvider` 接口抹平两个源的协议差异
  （"一个版本多个文件" vs "一个文件就是下载单元"）。
  **安装流水线只有一份** —— 下载、SHA1 校验、落盘、进度帧、背压、取消、路径穿越防护都没有分叉。
- **启动器内统一进度信封**：装加载器、装原版、装模组（无论哪个源）在前端是同一个进度组件。
- **预览模式**（`dry_run`）：只解析不写盘，回传"这次会装什么"的清单。
- **落盘到实例自己的 `mods/`**，与 HMCL/官方启动器产物可互换。
- **路径穿越防护**：远端文件名统一清洗，`../` 无法逃出 `mods/`。
- **Forbric / Morrow 不按加载器过滤**：它们在两个源上都没有对应分类，
  强行加筛选会得到空结果、让人误以为"没有模组"。
- **CurseForge 文件列表必须重查**：搜索结果的 `latestFiles` **不按** MC 版本/加载器过滤，
  直接拿去装会装错版本 —— 安装前一律走 `/mods/{id}/files`。
- **尊重作者选择**：关掉第三方分发的项目，明确提示"请到官网手动下载"，
  并且在开始下载**之前**就失败，不会下到一半才报错。
- **整体 HTTP 等待预算**：两内容 API 共用 `ContentHttp`，虚拟线程 `FutureTask` 包住同步
  `HttpClient.send`，涵盖 DNS 与响应体等待；每次请求默认 30 秒 + 100ms 收尾预算。
  超时/中断取消任务，中断不继续切后端；不是整个多后端 API 调用总计 30 秒。已有离线超时回归。

### 7.3 实测

| 场景 | 结果 |
| --- | --- |
| Modrinth：搜索 "sodium" | 命中 39 项 → 装入 `versions/fabric-loader-0.20.1-1.20.1/mods/` → SHA1 一致 |
| CurseForge：搜索 "sodium" | 命中 49 项（镜像端点）→ 取 1.20.1/Fabric 文件 → 从 forgecdn 下载 |
| **跨源一致性** | 两个源发布的 Sodium `0.5.13` for 1.20.1 SHA1 **完全相同**（`bcdbf37d…`） |

**本轮最新真实联网结果**：CurseForge **9 项全部 PASS**，搜索命中50项，文件过滤、可达性、
第三方分发和跨 Modrinth SHA1 校验均通过。此前搜索/可达性超时在网络恢复后复验通过；
Gradle已把DENDRITE_SMOKE纳入测试输入，切换开关不会复用离线SKIPPED结果。

**限制**：未做「检测更新 / 禁用模组 / 拖拽导入 / 冲突预检」。
Modrinth `.mrpack` 已支持本地与在线导入（见 §2.3），CurseForge zip 尚未做。

---

## 8. 界面与外观（Refined Matrix M1–M8 定稿）

### 8.1 信息架构

侧栏 = **账户分类（账户卡）+ 一级导航 4 项**（主页 / 实例 / 下载 / 设置）；账户卡是全站唯一账户入口
（N1 起，标题栏账户胶囊已移除），点击进账户页、右键快速切换账户。崩溃诊断 / 关于 / 服务条款作为子页面深链可达。
二级页签全部取消（设置原 5 页签 → 单页 + 6 锚点；实例详情 3 页签 → 单页抽屉）。

| 页面 | 内容 |
| --- | --- |
| 主页 · 启动中心（N4） | **当前实例卡**（64px 图标 + 名称 + 版本/加载器/Java/最近游玩，点击弹实例切换菜单）+ **唯一大号启动按钮**（右键「启动 / 快速启动」）+ 最近游玩列表（行内 启动/日志/设置）+ 启动失败提示条 + 可展开实时游戏控制台（级别过滤、自动滚动、断线重连）；空态引导安装第一个版本 |
| 实例管理（N2） | **左「游戏目录」列**（切换目录即时换列表；末尾「新建 / 导入游戏目录」「扫描已有实例」）+ **右实例列表**（行 56 高、固定步长虚拟化；图标 32 / 名称 / 版本 · 加载器 · 最近游玩 / 行内启动·日志·检查模组·更多 / 单选当前）+ **识别问题徽标 + 抽屉**（目录路径与原因）+ 缺失条目「缺失」标记与移除配置 + 纯扫描条目「转为独立实例」+ 右侧详情抽屉（单页长滚动：游戏与性能 / Java 运行时 / 高级参数；底部固定保存区）+ 新建向导 + 导入整合包；双击启动、右键菜单；1000 条只渲染视口 |
| 资源下载（N3） | **第一层 4 页签：游戏 / 模组 / 整合包 / 材质包**（光影 / 世界后置）；游戏页签 = 左版本列表（版本号/类型/日期/已安装标记）+ 右**就地安装配置**（加载器 / 加载器版本 / 目标实例 / 开始安装；不跳页不弹窗）；已安装行给「启动」；考古视图保留（正式版 / 含快照 / 考古版本切换、分级徽标与 `[已失传]` 行）；保留缓存标识 / 分级加载 / 失败重试；模组·整合包·材质包页签 = 左筛选 + 卡片网格 + 详情 |
| 安装游戏 | 独立页（`?page=install`）：左版本列表 + 右配置卡（加载器/加载器版本/目标/内存）+ 进度态（4px 条 + 等宽百分比 + 剩余时间 + 当前文件） |
| 设置（N5 后） | 单页长滚动 + 左侧 6 锚点（外观 / 启动 / 下载与网络 / 账户 / Java / 关于）；旧 `?tab=` 深链映射到锚点；行式设置项（标签 12/500 + 控件 + 帮助 12/muted，行间 1px 分隔线）；**外观分区已去缩放轴**（信息密度/字号/圆角三档删除），新增主题包管理区 + 字体选择 |
| 关于 / 服务条款 / 崩溃诊断 / 账户 | 子页面（深链可达、导航高亮归属父级）；账户页 = 2D 平面头像列表 + 微软登录向导（内置已获批 AppID；本机回调 + PKCE / 设备码；自定义 ID 收在折叠高级项）；关于页含品牌卡、版本与运行环境、数据边界、技术构成、AGPL 全文、HMCL 素材致谢、**品牌资产 ARR 声明 + BRAND.md 下载** |

**点击深度**：`docs/design/IA-AUDIT.md` 审计 + `ui-check` 程序化抽查（侧栏账户卡进账户页 1 / 主页行内日志 1 /
Java 下载 2 / 实例抽屉 2 / 版本安装 2 / 重新查看引导 2）；任何一级页面到可操作界面 ≤2 次点击（最后执行动作不计）。

### 8.2 视觉体系（石墨仪器 × Fluent 2）

- **令牌**：单一来源 `ui/src/styles/tokens.css`：深/浅两套 `--ds-*`；旧 `--md-*` / `--ui-*` 引用 0（断言守护）
- **色彩**：深色 canvas `#141414` / layer-1 `#1F1F1F` / layer-2 `#292929` / layer-3 `#333333` / hover `#3D3D3D`；浅色 `#F5F5F5` / `#FFFFFF` / `#FAFAFA` / `#F0F0F0`。唯一强调色 Fluent 蓝（brand[100] `#479EF5`，文字档 brand[90] `#62ABF5`），面积 ≤3%
- **材质**：窗口 Mica（壁纸 blur + 遮暗，默认 20%）；有壁纸时首层卡片玻璃（92% + blur 20 + e1）；浮层 Acrylic（blur 30 + saturate 1.4 + e2/e3）；性能模式一键全关
- **字号**：8 级封闭集合 11/12/13/14/16/20/24/26（24 = 页面标题，26 = 设备码大号读数）；字重只有 400/500/600
- **圆角**：只有 4（控件/输入/chip/徽标/分段）与 8（卡片/浮层）；无药丸按钮
- **图标**：24 网格 / 1.5 描边 / currentColor / 14·16·20·24 四尺寸；品牌标记例外
- **动效**：150 / 200 / 250ms（exit 100ms）+ Fluent 曲线；页面切换 200ms + 6px；浮层 250/100ms；reduced-motion 与「动效=关闭」全部归零
- **头像 / 实例图标**：账户头像 = **2D 平面**（皮肤头部 8×8 + 帽子层 8×8，`image-rendering: pixelated` 最近邻放大；40/32 两种尺寸、圆角 8、轻微阴影）；实例图标优先级 = 用户自定义 > 版本目录 `icon.*` > 加载器图形 > **版本色块 + 首字母**（没有真图时如实画色块，不拿草方块冒充）
- **i18n**：自研轻量 i18n（1343 key，中英类型完整），即时切换、默认跟随系统、EN 无 CJK 残留（9 页 + 引导 + 彩蛋断言）
- **品牌**：树突母题三态（连接/加载/空态）、标题栏「树突信号」Canvas、空态线稿插画、4 个彩蛋（可关）；代码 AGPL-3.0 + 品牌资产 ARR

### 8.3 个性化与外观资源包

- **强调色**：8 个预设（Fluent 蓝 / 下界 Wither / 紫水晶 / 品红 / 熔岩橙 / 红石红 / 潮蓝 / 深板岩）+ 任意自定义 HEX + 跟随系统；只改色相，L/C 锚定 Fluent 蓝并保证对比度
- **明暗**：深色 / 浅色 / 跟随系统
- **背景**：无 / 6 张 CSS/SVG 生成背景（径向、网格、噪点、像素点阵、等高线、树突线稿，单张 <2 KB，无外链）/ 本地图片 / 本地视频（循环静音）
- **材质强度**：Mica 模糊 0–40px、背景遮暗 0–80%、Acrylic 开关、elevation 开关、性能模式（全关 + 动效归零）
- **界面**：动效（完整/精简/关闭）、品牌特效（树突信号/无）、彩蛋开关、**字体（系统字体枚举 + 400/500/600 安全字重预览）**；
  **缩放轴（密度 / 字号 / 圆角）已退役**（N5：对窗口缩放影响最大，布局固定标准档；旧 localStorage v4 → v5 迁移丢弃三字段）
- **外观包管理（N5）**：设置 → 外观列出已导入包（预览 / 名称 / 作者·版本 / 启用 / 删除）+「导入 .dendrite-theme…」+「导出当前外观…」；
  `*.dendrite-theme`（zip：theme.json + assets + preview.png）**只接受声明式 `--ds-*` 变量**，不执行 CSS/JS；
  校验 schemaVersion/大小 ≤20MB/单图 ≤8192²/路径穿越/资源类型，失败给具体原因；内置 4 包：Graphite（默认）/ Fluent Light / High Contrast / Performance（不可删除）；
  **旧包兼容**：包内若含退役缩放轴变量仍可启用，但会被丢弃并给一条非阻断说明（不是静默、也不是判非法）

### 8.4 首次引导与条款

- 3 步：欢迎（品牌标记 + 一句话 + 开始，品牌动画只播一次）→ 条款（滚动进度「已阅读 N%」+ 右侧进度条 + 常驻「滑到底部才能同意」；未到底按钮 disabled 且写明原因；「一键滚到底」）→ 环境自检（Java / 默认游戏目录 / 内存建议；失败给「下载 Java」直达并自动打开下载抽屉；可跳过）。
- 合规：条款必须滚到底才能同意；引导期间主界面 `inert`；完成落盘（`dendrite.onboarding.v1` + `dendrite.terms.accepted`）；设置 → 关于「重新查看引导」以 replay 模式打开、可关、不改记录。

### 8.5 证据（N6 收口全量）

- `ui-check` **207/207 PASS**（在 N1/N2N4/N5 基础上新增 4 条微软登录前置断言：内置已批准 AppID 无自建步骤 / 自定义 ID 折叠高级项 / 无需配置即可开始 / 设备码流程保持可用）；`impeccable detect` 源码 0 + 渲染状态 0；
  critique 39/40、audit 20/20（P0/P1=0）。详见 [`design/REVIEW-N6.md`](design/REVIEW-N6.md)。
- 主 chunk **492.02 kB**（gzip 166.20，仍在 500 kB 警告线内）：9 个页面 + 引导 `React.lazy`，浏览器预览垫片只在非 Tauri 环境动态 import。
- 截图：`docs/design/after/final-n6/`（1080×700 深/浅 × 中/英 × 主页/实例页/下载页/设置外观/账户/引导 + 960×620 折叠态 + 关键交互态）；
  复现工具在同目录 `tools/`（`state-copy.mjs` + `capture.mjs`）。

---

## 9. 明确未做或验收未闭环的事

| 项 | 原因 |
| --- | --- |
| 微软 OAuth 的真实账号 E2E | **代码与内置 AppID 已就绪**（AppID 已获 Mojang allow list 批准，见 §5.0）；本项目没有测试账号，故未做真人登录验证。设备码端点冒烟目前卡在 Azure 应用注册侧的「允许公共客户端流」配置（AADSTS70002），补齐后重跑见 §5.0.1 的落地检查 |
| NeoForge 安装/启动验收闭环（M1 剩余） | **已闭环**：installer SHA1 在配代理后可取（`25ce1d35d619ccfd3080076fa5758c18e11a9778`），安装 10112 帧 + 启动 IN_GAME |
| ~~Forge / NeoForge `.mrpack` 自动补齐~~ | **已完成**：`ModpackIndex` 识别 forge/neoforge，`ModpackImporter` 调用 `ForgeInstaller` 跑官方 installer（见 §2.3） |
| ~~CurseForge 整合包导入~~ | **本地 zip 已支持**：读 `manifest.json`，按 projectID+fileID 回查文件；在线浏览仍只接 Modrinth |
| ~~整合包导出 / 本地模组检查~~ | **已完成**（见 §2.3.1）；导出的 `files[]` 恒空，装包的人需自备同版本模组来源 |
| ~~Java 运行时自动下载~~ | **已完成**（见 §1.1.1）：官方 Adoptium 清单 + SHA256 + 解压自检；**真实 200 MB 下载受本机网络限制未验**（GitHub 资产域不可达），链路本身有离线端到端用例 |
| 世界 / 数据包视图、皮肤库、独立游戏设置页 | 尚未开始（原 M5 剩余；Refined Matrix 的 M5 改成了个性化 + 外观资源包，见 §8.3） |
| 光影 / 世界页签（下载页） | 本轮按用户确认只做 4 页签；`download.tabShader` 文案 key 与内容浏览逻辑保留，恢复时只需把 tab 加回 `TABS` |
| 实例页「转为独立实例」后的列表合并语义 | **已按真实 Core 对齐**：Core `InstanceServiceImpl.merge` 用 versionId 让叠加层认领扫描条目，同版本只出现一次；浏览器预览垫片已同步该合并规则 + 断言守护 |
| ~~按页面代码分割~~ | **已完成（M8）**：9 个页面 + 引导 `React.lazy`，浏览器预览垫片动态 import；preview.9 主 chunk **492.02 kB**（gzip 166.20），仍在 500 kB 警告线内 |
| N5 · 字体枚举只覆盖 Windows 注册表 | 非 Windows 平台走「常见字体检测」降级（不阻塞）；跨平台时在 `list_system_fonts` 里按平台补实现，前端接口已平台无关 |
| N5 · 字体包不随外观包导出 | `.dendrite-theme` 本轮只导声明式 `--ds-*` 变量（含材质强度），不带字体文件；跨机器导入不自动带字体 |
| N5 · 主题包「编辑元信息」未做 | 用户确认的清单是「预览 / 名称 / 作者 / 启用 / 删除」；重命名/改作者/换预览图需要 Rust 侧重写 theme.json + 目录，成本高，留待下期决策 |
| N5 · 导入包真实 `preview.png` 只在 Tauri 内显示 | 浏览器预览没有文件系统，缩略图回退为纯色拼贴画（合成色板） |
| N2N4 · 主页实例切换弹层无搜索/虚拟化 | 实例数量在个位数~几十时够用；上百实例时建议复用实例页虚拟列表（本轮不做风格扩张） |
| N2N4 · 1000 条列表 60fps 为结构级证据 | 断言验证「只渲染视口 + 无逐行动画」，未采集真实 Performance trace；需要数字级证据时用 CDP Performance 采样 |
| 下载 provider 顺序自定义、HMCL 配置键值迁移、OS 凭据库 | 尚未做（设置面剩余） |
| 自动更新 | 需求里明确划为非目标（只做离线急救包 + 安装程序） |
| 急救包 | 尚未开始 |
| 模组更新检测、禁用/排序 | 尚未开始 |

---

## 10. 已知限制与偏差

1. ~~**Forge / NeoForge 独立安装已实现，但 `.mrpack` 自动加载器补齐尚未接入**~~ → **已接线**：
   `ModpackIndex` 把 forge/neoforge 识别为 `loaderId`，`ModpackImporter` 走 `ForgeInstaller`。
   仍未做的是"导入时不带加载器版本"的猜测（宁可报错让人补，也不装错版本）。
2. **前端打包体积**：~~主包 489 kB（preview.1）~~ → **M8 已完成代码分割**：主 chunk
   **492.02 kB**（gzip 166.20，N6 收口后；M8 时为 469.90），无 Vite `>500 kB` 警告；
   Settings/dev-browser/Instances 等按需 chunk 正常切出。
   生产 UI 自检 **207/207 PASS**（含 4 条微软登录前置断言），`detect` 源码 0 + 渲染状态 0。
   当前版本 `1.0.0-preview.9`（四端一致）；出包由 root 执行 `scripts/build-release.ps1`。
3. ~~**令牌以明文存储**在本地配置文件里（仅本机可读），未做加密。~~
   → **已加密**（AES-256-GCM + 本机 `vault.key`，见 §5.1）。边界照旧：不防同用户恶意程序，
   真正的 OS 凭据库仍待做。
4. **单实例约束**：同一配置目录同时只允许一个 Core，多开会明确失败 —— 这是刻意设计（避免并发写坏数据）。
5. **镜像默认策略**：游戏资源优先走 BMCLAPI（国内速度），模组平台镜像仅作备选（内容可能滞后官方）。
6. **CurseForge 默认走免 Key 镜像**：内容可能略滞后官方；配 API Key 可切到官方源。
7. **CurseForge 依赖只有 modId**：接口不返回依赖的目标版本，所以解析时按"同 MC 版本 + 同加载器
   的最新文件"来选，可能装到比作者测试时更新的版本（Modrinth 有精确 versionId，不受影响）。
