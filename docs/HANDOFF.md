# 交接文档（Handoff）

> 用途：把当前进度、验证状态、剩余目标与踩过的坑一次性交给下一个会话。
> **先读这一份，再读 `docs/ROADMAP.md`（里程碑）与 `docs/FEATURES.md`（功能现状）。**
> 文档日期：2026-12-06（**N6 收口：实例扫描 / 侧栏账户 / HMCL 式三页 / 个性化收敛**；上一轮的 Refined Matrix M1–M8 内容保留在 §0 末尾与 §1 作为历史）。
> 工作区：`C:/Users/zyr/Desktop/Minecraft`。

---

## 目录

- [0. 2026-12-06 · N6 收口（**先读这一节**）](#0-2026-12-06--n6-收口先读这一节)
- [1. 一句话状态](#1-一句话状态)
  - [1.1 UI 大重构（preview.4，本轮重点）](#11-ui-大重构preview4本轮重点)
  - [1.2 改名（preview.3）](#12-改名preview3)
  - [1.3 上一版仍在生效的改动](#13-上一版仍在生效的改动)
- [2. 常用验证命令（验证范围见下方结果）](#2-常用验证命令验证范围见下方结果)
- [3. 已实现能力与验证范围（不要重做已验部分）](#3-已实现能力与验证范围不要重做已验部分)
- [4. 剩余目标（= `docs/ROADMAP.md` 的里程碑）](#4-剩余目标-docsroadmapmd-的里程碑)
  - [M1 · Forge / NeoForge（**已完成**：两条路径均实测 IN_GAME）](#m1--forge--neoforge已完成两条路径均实测-in_game)
  - [M2 · 微软正版登录（**已实现**；真实账号 E2E 待用户验证，P0）](#m2--微软正版登录已实现真实账号-e2e-待用户验证p0)
  - [M3 · 整合包补齐 + 本地内容管理（P1，**三件都已完成**；只剩 CurseForge 在线浏览）](#m3--整合包补齐--本地内容管理p1三件都已完成只剩-curseforge-在线浏览)
  - [M4 · 设置面补齐（P1，**已完成**；只剩 HMCL 键值迁移与 provider 顺序两个非阻塞项）](#m4--设置面补齐p1已完成只剩-hmcl-键值迁移与-provider-顺序两个非阻塞项)
  - [M5 · UI/UX 二次重构 + RC（P2，**进行中**：内容浏览 + Java 页 + 退出面板已完成）](#m5--uiux-二次重构--rcp2进行中内容浏览--java-页--退出面板已完成)
- [5. 架构与目录（30 秒版）](#5-架构与目录30-秒版)
- [6. 环境变量一览](#6-环境变量一览)
- [7. 别再踩的坑（全部是真实踩过的）](#7-别再踩的坑全部是真实踩过的)
  - [7.1 Refined Matrix（M1–M8）新增的坑（2026-12-06）](#71-refined-matrixm1m8新增的坑2026-12-06)
  - [7.2 N6 收口（P0-B + N1–N5）新增的坑（2026-12-06）](#72-n6-收口p0-b--n1n5新增的坑2026-12-06)
- [8. 当前工作区状态（新会话先看这里）](#8-当前工作区状态新会话先看这里)
- [9. 建议的接手顺序](#9-建议的接手顺序)

## 0. 2026-12-06 · N6 收口（**先读这一节**）

**版本 `1.0.0-preview.9`**（四端一致：`gradle.properties` / `ui/package.json` / `Cargo.toml` / `tauri.conf.json`；`:core:checkVersion` 通过）。
本轮完成 **P0-B 实例扫描** + **N1 侧栏账户** + **N2/N3/N4 HMCL 式三页** + **N5 个性化收敛** + **N6 收口**；
独立评审在 [`docs/design/REVIEW-N6.md`](design/REVIEW-N6.md)，目标/验收矩阵在
[`docs/OPTIMIZATION-GOALS.md`](OPTIMIZATION-GOALS.md)（§0.2 / §P11 为完成状态）。

| 项 | 结果 |
| --- | --- |
| 实例识别（P0-B） | **扫描优先 + 清单叠加**：只读扫描 `<gameDir>/versions/`（并行/增量缓存，1001 目录首扫 334–380 ms）；叠加层按 versionId 认领扫描条目；识别问题目录进抽屉（路径 + 原因）；缺失条目可移除配置 |
| 侧栏账户（N1） | 侧栏从上到下 = 账户分类 + **账户卡**（40×40 2D 平面头像，8×8 + 帽子层最近邻放大；右键切换账户；折叠态只留头像）→ 分隔 → 主页/实例/下载/设置；**标题栏账户胶囊移除** |
| 三页布局（N2/N3/N4） | 实例页 = 游戏目录列 216 + 56 高虚拟化列表（行内启动/日志/检查模组/更多 + 单选当前）；下载页 = 游戏/模组/整合包/材质包 4 页签 + 游戏页就地安装（左版本列表 + 右 336 配置）；主页 = 64px 当前实例卡 + 大号启动按钮（右键启动/快速启动）+ 最近游玩行内动作 |
| 个性化（N5） | **去掉缩放轴**（密度/字号/圆角三档；localStorage v4 → v5 丢弃三字段）；主题包管理（预览/名称/作者·版本/启用/删除/导入/导出）；系统字体选择（安全字重 400/500/600，失败降级不阻塞）；旧包退役轴丢弃但给非阻断说明 |
| 断言 | `ui-check` **203/203 PASS**（新增：旧包退役缩放轴非静默说明、转为独立实例后的合并语义、侧栏账户/三页关键路径等） |
| detect | 源码 **0**；渲染 **32 状态 0**（深/浅 × 中/英 × 各页面 + 引导；替代 M8 的 26 状态口径） |
| critique / audit | **39/40 Excellent** / **20/20 Excellent**（P0/P1 = 0；960×620 折叠态与 130% 字号本轮已有断言） |
| 主 chunk | **492.02 kB**（gzip 166.20，无 `>500 kB` 警告）；路由级 `React.lazy` 保持 |
| 全量验证 | tsc ✅ / vite build ✅ / ui-check 203 ✅ / cargo build ✅（preview.9）/ core **531 tests** + checkVersion ✅ / 两个真机脚本 ✅ |
| 事实校正 | 7 项 docs 事实不一致全部修掉（LiteLoader 以代码为准可自动安装 / 微软登录改自建 Azure + 标准 OAuth / 崩溃决策树 41 根节点 / 版本与体积快照 / 多语言现状 / README 历史清单） |

**接手注意**：UI 的视觉真相仍以根 `DESIGN.md`（已补 N1/N2N4/N5 结构）与 `ui/src/styles/tokens.css` 为准；
`docs/design/after/final-n6/` 是本轮最终截图（1080×700 深/浅 × 中/英 × 6 类页面 + 960×620 折叠态 +
关键交互态），`docs/design/after/final-n6/tools/` 可一键复现（`state-copy.mjs` + `capture.mjs`）。

**上一轮里程碑（preview.7 · Refined Matrix M1–M8，仍有效）**：Fluent 2 令牌与材质、信息架构 4 项、
设置单页 6 锚点、抽屉化、中英 1343 key、3 步引导、品牌母题/彩蛋、代码分割；详见
[`docs/design/REVIEW-M8.md`](design/REVIEW-M8.md) 与 [`docs/design/REFINED-MATRIX.md`](design/REFINED-MATRIX.md)。

---

## 1. 一句话状态

**版本 `1.0.0-preview.4`**。本版做了两件大事：**改名**与**全站 UI 大重构**。

### 1.1 UI 大重构（preview.4，本轮重点）

用户原话是"AI 味太浓，还有说不上来的怪异"。用诊断工具查下来，**"怪异"不是审美问题，是主题引擎断了**：

| 根因 | 事实 | 修复 |
| --- | --- | --- |
| **主题令牌断链（P0）** | `theme.tsx` 的 `TONES` 只有 `[0,10,…,90,95,99,100]`，但 `deriveRoles()` 引用 4/6/12/17/22/24/87/92/94/96/98 → **深色下 7 个 surface 角色、浅色下 5 个取值为字面量 `undefined`**。后果：页面背景透明（露出 WebView 画布）、卡片 `#030303` 比页面更暗（层级倒置）、对话框与搜索框全透明 | 颜色角色**不再运行时推导**：`TONES`/`deriveRoles`/32 个 M3 角色整体退役，改为 `tokens.css` 静态世界值；运行时只写外观覆盖轴与 accent 家族，`setVar()` 拒写空值/`undefined`/`NaN` → 结构上不可能再发生 |
| **两代视觉体系叠加** | `styles.css` 5,933 行、尾部整段覆盖前半；`.panel`/`.card`/`.ui-card` 三套卡片原语；`--md-*`(408 处) + `--ui-*`(261 处) 两套令牌 | 收敛为**一套 `--ds-*`**（1,376 处引用，旧令牌 0 处）；`styles.css` → **21 行 `@import` 聚合 + 8 个文件**；拆分为机删掉 51 个死规则块、合并 28 组重复选择器、清掉全部死 `@keyframes` |
| **Operate 工具被做成内容平台** | 首页 eyebrow + "晚上好，Steve" + 4 张等大快捷卡 + 渐变发光 CTA；账户页 3 个同权重主按钮；下载表每行一个填充"安装" | 按 **石墨仪器（Graphite Instrument）** 重写：石墨四阶表面 + 1px 刻线 + 唯一钻石青信号（`#4FDCC0`，面积 ≤3%）+ 7 级字号 + 4 级圆角 + 零阴影 + 120/160/180ms 动效；六个骨架组件 `PageShell / SectionHeader / Card / EmptyState / LoadingState / ErrorState`，所有页面统一 |

**客观验收（重构前 → 后）**：impeccable `detect` 命中 **43 → 0**（结构性真阳性 13 → 0）；
`critique`（Nielsen 10 项）**20/40 → 32/40**；`audit` **→ 18/20 Excellent（P0/P1 = 0）**；
UI 自检断言 **39 → 85 条，全 PASS**；12 条"AI 味禁止项"逐条复核 **0 命中**。

设计系统的唯一真相：项目根 **`DESIGN.md`**（视觉规格）+ **`ui/src/styles/tokens.css`**（令牌实现）+
**`PRODUCT.md`**（产品上下文）+ `docs/design/`（诊断、参考、评审、前后截图）。

### 1.2 改名（preview.3）

**Aether Launcher → Dendrite Launcher（旧名作废）**，原因是有重名项目。改名覆盖了品牌、包名（`org.dendrite`）、
proto 包（`dendrite.launcher.v1`）、环境变量（`DENDRITE_*`，旧 `AETHER_*` 仍兼容读取）、
配置目录（`DendriteLauncher`）、Cargo crate（`dendrite-launcher`）、Tauri identifier
（`org.dendrite.launcher`）与发行包名。**旧配置目录不会自动迁移**（见 §7 第 44 条）。

### 1.3 上一版仍在生效的改动

1. **微软登录重做**：旧的「借官方启动器 client id + 手动粘贴回调地址」已被微软拦停在警告页，
   现在只走**自建 Azure 应用**的标准 OAuth（**本机自动回调 + PKCE**，或 **设备码**），
   用户不再复制任何东西；client id 在 设置 → 账户 填（或环境变量 `DENDRITE_MS_CLIENT_ID`），
   没配时账户页给注册指引而不是死按钮。**仍缺一次真实账号端到端验证（需要你的 client id）**。
   准入现实见 FEATURES §5.0.1：Minecraft 服务只承认 Xbox 开发者计划获批的应用。
2. **崩溃判定修正**：以前 `exitCode != 0` 就算崩溃，于是"Java 太旧导致启动失败"每次启动都弹崩溃面板。
   现在分开：**游戏侧代码跑起来之后**的非 0 退出才叫崩溃（弹面板）；
   启动阶段失败只在主页给「启动失败 + 卡在哪一步 + 看日志 / 检查 Java」；
   **主动点「停止游戏」也不再被当成崩溃**（`GameProcess.isStopRequested()`）。

其余：**安装游戏改成独立页面**（`?page=install`：版本 / 加载器 / **加载器版本** / 目标 / 进度）；
**加载器收尾**（Legacy Fabric / LiteLoader / Cleanroom / Forbric 都能真装，Morrow 如实标注不可自动安装）；
**下载引擎加多文件并发**（`download/BatchDownloader`，6 文件并发 + 单文件内部仍分块续传）；
**品牌图标**（ψ 形树突 × 方块，16 单位栅格，ICO 7 尺寸，`scripts/build-icons.mjs` 可复现）。

---
## 2. 常用验证命令（验证范围见下方结果）

```powershell
# 环境：JDK 21 at C:\Program Files\Java\jdk-21.0.10（gradle.properties 已锁死）
#       Rust 1.96 + MSVC、Node 24 / pnpm 11、Edge 155（用于 UI 自检）

# 写盘测试使用独立临时配置/游戏目录；不要指向用户真实 .minecraft
$testRoot = Join-Path $env:TEMP ("dendrite-tests-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $testRoot | Out-Null
$env:DENDRITE_HOME = Join-Path $testRoot "home"
$env:DENDRITE_GAME_DIR = Join-Path $testRoot "minecraft"
# 先清掉 DENDRITE_SMOKE 和专项冒烟遗留开关（见 DEVELOPMENT §3/§4）
./gradlew.bat :core:build :core:checkVersion   # 编译 + 离线测试 + 四端版本一致
./gradlew.bat :core:stageCoreJar               # fat jar → ui/src-tauri/resources/core-all.jar
./gradlew.bat :core:smokeClient                # 默认新建临时目录；完整基础冒烟
$env:DENDRITE_SMOKE_LAUNCH_FORGE="true"; ./gradlew.bat :core:smokeClient   # Forge 启动 + 原版 1.21.1 + NeoForge 安装/启动
Remove-Item Env:DENDRITE_SMOKE_LAUNCH_FORGE -ErrorAction SilentlyContinue
$env:DENDRITE_SMOKE="true"; ./gradlew.bat :core:test --tests "*CurseForgeClientTest*" --rerun-tasks
Remove-Item Env:DENDRITE_SMOKE -ErrorAction SilentlyContinue

# 受限网络（官方 maven / resources 需要代理）时先设：
$env:DENDRITE_HTTP_PROXY = "http://127.0.0.1:7897"

pnpm --dir ui build                            # tsc 严格模式 + vite → ui/dist
cargo build --manifest-path ui/src-tauri/Cargo.toml   # 外壳（release 加 --release）

# UI 断言式自检（**对生产构建跑**，见 §7 的第 9 条）
node scripts/serve-dist.mjs ui/dist 4174       # 一个终端
$env:SHOT_BASE="http://localhost:4174"; node scripts/ui-check.mjs   # 另一个终端

pwsh -File scripts/build-release.ps1           # 出安装包 + 便携版 + SHA256（含测试与版本校验）
```

**本轮实测（2026-11-08，preview.2 大改）**：

- **`:core:build :core:checkVersion`**：**399 项 / 失败 0 / 跳过 23**（联网用例默认跳过）；版本四端一致 `1.0.0-preview.2`
- **本轮新增单测**：加载器收尾带出 41 项：`LoaderCatalogTest`、`MetaLoaderInstallerTest`（Legacy Fabric 命名空间/库/原生库）、`GitHubReleaseInstaller` 相关、`LoaderInstallRoutingTest`、`LiteLoaderInstallerTest`、`LoaderInstallSmokeTest`（联网门控）
- **`pnpm --dir ui build`**：通过：主包 ~503 kB（gzip ~181 kB）+ AGPL 独立切块 + CSS ~107 kB
- **生产构建 UI 自检**：**全部 PASS（36 项）**：新增「微软登录向导」「安装页结构」「启动失败不弹崩溃面板」三条断言；令牌断言改为「深色 + 1px 描边 + 跟随 `--ui-card` / `--md-primary`」
- **`cargo build`**：通过（proto 改了 `GameExited` / `AuthEvent` / `LauncherSettings`，两侧重新生成）
- **启动链路快速复核**（loader-only，17 秒）：**PASS**：原版 1.20.1 达到 IN_GAME（1381 帧 / 失败 0），并新增断言 **「主动停止未被误判为崩溃（无 crash_hint）」**
- **联网加载器专项**：**未能完成**：跑 `DENDRITE_SMOKE=true --tests "*LoaderInstall*"` 时本机代理（127.0.0.1:7897）已关闭，5 项全部 `ConnectException`。**这不是代码问题**——离线用例（399 项）与上一次带代理的联网清单拉取都通过了；下次有代理时重跑即可
- **UI 大重构（preview.4）**：**P0 修好**：`--ds-*` 单一令牌、页面 `rgb(11,13,15)` 不透明、卡片比页面亮（方向正确）、对话框/输入框不透明；`detect` 命中 **43 → 0**；`critique` 20/40 → **32/40**；`audit` **18/20 Excellent（P0/P1=0）**
- **UI 自检断言**：**85 条全 PASS**（重构前 39 条、2 条失败；旧断言 37 条原样保留通过，2 条按新系统重写，净新增 46 条）
- **品牌图标**：`dendrite-mark.svg` 2.3 KB + `icon.ico` 7 尺寸（16/24/32/48/64/128/256）+ 1024 PNG；`node scripts/build-icons.mjs` 幂等（两次产物 SHA-256 一致），`cargo build` 编入 Windows 资源
- **三路并行重构**：主页+实例 / 下载+安装 / 设置+账户+崩溃+关于+外壳 三路并发完成；各自独立 `vite build --outDir dist-<x>` 与端口，无改动冲突
- **版本与出包**：`1.0.0-preview.2` 四处一致；`scripts/build-release.ps1` 全程通过（产物与 SHA256 见 §8）

历史（2026-11-01 / 11-02 轮次）实测仍可作为回归基线：Forge 47.4.28 与 NeoForge 21.1.265 安装 + IN_GAME、
考古版本 `c0.30_01c` 专项、整合包导出专项（2 文件 / 271735 字节）、真实 JDK 17 安装（182.3 MiB / 179 秒）。

---

## 3. 已实现能力与验证范围（不要重做已验部分）

| 模块 | 状态 | 验证方式 |
| --- | --- | --- |
| gRPC 骨架（7 服务 / 39 RPC） | ✓ | 冒烟 + 握手 + 令牌鉴权拒绝（个别加载器的自动安装仍按设计返回 `UNIMPLEMENTED` 并说明原因） |
| 出站代理（`download/NetworkPolicy`） | ✓ | `NetworkPolicyTest` 13 项离线 + **设置读写冒烟**（非法值被拒 / 合法值落盘 / 清空生效）+ 真实代理取 SHA1、装 NeoForge |
| **微软正版登录（M2）** | ✓（实现）/ △（真实账号 E2E 待验） | `MicrosoftAuthClientTest` 离线 9 项 + 联网 3 项（授权页 200、设备码 400、无效码→invalid_grant）；**未用真实账号登录过** |
| Java 环境探测（7 个运行时、适配评分） | ✓ | 冒烟 + 真机 |
| 原版安装（client/libraries/natives，镜像回退） | ✓ | 冒烟第 9 步 |
| Fabric / Quilt 安装（`MetaLoaderInstaller` 一套代码） | ✓ | 冒烟第 8/13 步 |
| **Forge / NeoForge（官方 installer 无头模式）** | ✓ | Forge 47.4.28 强制 SHA1 重装 13532 帧 + 启动 IN_GAME；**NeoForge 21.1.265 安装 10112 帧 + 启动 IN_GAME（1680 帧 / 失败 0）** |
| **考古版本（Pre-Classic / Classic / Infdev / Alpha / Beta）** | ✓ | `DENDRITE_SMOKE_ARCHAEOLOGY` 专项：`c0.30_01c` 安装 + 旧式资源布局 + Java 8 + 启动到 IN_GAME |
| **失传条目（Indev 等官方从未公开的构建）** | ✓ | 版本列表标 `[已失传]` + 介绍；`InstallGame` 直接拒绝且给出可读原因 |
| 启动链路（命令构造/进程/日志流/退出/崩溃诊断接入） | 已验 | 原版进主界面；Forge 修复后 IN_GAME；尾栈与阻塞消费者回归已补 |
| 崩溃诊断（41 个根节点 / 13 分类） | 已验 | 新增 `forge-primary-jar-module-conflict`，真实栈正例与通用模块冲突反例，不误归因 Java |
| 实例 CRUD（含克隆、隔离模式、图标） | ✓ | 单测 + UI |
| 账号：离线 + 外置认证（authlib-injector） | ✓ | 单测 + UI |
| 令牌加密落盘（`auth/TokenVault`） | ✓ | `TokenVaultTest` 6 项（真实文件：密文不含明文 / 重开可读 / 老明文升级 / 换密钥降级）+ `AccountTest` 13 项 |
| 新实例默认值（`GetInstanceDefaults` / `UpdateInstanceDefaults`） | ✓ | `LauncherConfigDefaultsTest` 5 项 + `InstanceDefaultsWiringTest` 5 项（含"请求显式值压过默认值"）+ 冒烟越界收敛校验 + 生产 UI 断言 |
| 下载源策略可视化（只读） | ✓ | 由 `MirrorRules` 真实规则表推导，生产 UI 断言列表非空（≥2 条） |
| 多游戏目录管理 | ✓ | `GameDirectoryWiringTest` 7 项（清单/版本数/幂等/生效目录拒绝移除/切换需重启/有游戏在跑拒绝/切目录后实例报版本缺失）+ 冒烟 RPC 级校验 + 生产 UI 断言 |
| **崩溃诊断可执行化** | ✓ | 动作变按钮并跳转到 Java 管理 / 实例管理 / 资源下载（中英文动作名都映射）；hover 有说明；判定路径与日志证据保留；自检「结论可执行」驱动示例样本 → 分析 → 点动作 → 验证换页 |
| **服务条款页** | ✓ | `pages/Terms.tsx`（九节：非官方 / EULA / 第三方责任 / 令牌 / 隐私 / 无担保 / 底线 / AGPL），侧栏与关于页均有入口；本地记录同意时间；自检 2 项（无横向溢出 + 条款内容齐全） |
| **加载器版本误报 0 个（已修）** | ✓ | Core 不再按稳定版过滤（Forge/NeoForge/Quilt 元数据无 stable 字段，会被全滤掉）；前端空数组不缓存 + 选择器「重新检测」；文档见 FEATURES §6.4 后的修复说明 |
| **Forbric / Morrow 版本清单（GitHub Releases）** | ✓ 清单 / ✗ 安装 | `GitHubReleaseCatalogTest` 6 项（真实 API 结构：Morrow 从资产名抠 MC 版本并精确过滤、Forbric 资产不含 MC 版本故不过滤、预发布标注、坏 JSON 返回空）；说明见 FEATURES §6.5 |
| **OptiFine 决策变更** | ✓ | 不再作为加载器安装，改为按 mod 使用（Forge 放 `mods/`、Fabric 需 OptiFabric）；`LoaderCatalogTest` 已改成断言新决策 |
| **LiteLoader 安装器** | ✓ | `LiteLoaderInstallerTest` 7 项（真实清单结构：artefacts/snapshots 两种写法、URL 拼接、版本 JSON 契约、缺原版时给可读错误）。**状态以代码为准（2026-12 复核）**：`LoaderCatalog.implemented=true`；`dl.liteloader.com/versions/…` 的 1.10.2/1.12/1.12.2/1.7.10 jar **md5 与官方清单一致**，`dl.liteloader.com/repo/…` 那份 `d9c3f8d0…` 是另一份文件、已排到候选末尾且校验不符即拒绝；SNAPSHOT 版本（如 1.8.9）字节不符会被拒 |
| 从其它启动器导入（只读目录结构） | ✓ | `ExternalLauncherDetectorTest` 6 项（HMCL/Prism 布局、残缺实例不算、根不存在）+ 生产 UI 断言（含"不导入账号与令牌"字样） |
| 内容源：Modrinth + CurseForge（免 Key 镜像） | ✓ | 联网用例 + 冒烟第 11/12 步，双源 SHA1 交叉一致 |
| 整合包：Modrinth `.mrpack`（本地 + 在线一键） | ✓ | 冒烟第 14 步（含路径穿越被挡） |
| 整合包：**CurseForge zip**（本地） | ✓（解析与文件回查已验） | `CurseForgeModpackIndexTest` 9 项 + 联网回查 PASS；**整包端到端安装未跑**（需要真实整合包文件） |
| 本地模组检查（`ModScanner`） | ✓ | `ModScannerTest` 8 项（真实 zip 造数据）+ 生产 UI 断言 |
| **整合包导出（`ExportModpack` → `.mrpack`）** | ✓ | `ModpackExporterTest` 6 项（真实 zip）+ `DENDRITE_SMOKE_EXPORT` 端到端（2 文件 / 271735 字节 / sha1 对上）+ 生产 UI 断言 |
| 材质包 / 光影安装（`ContentTarget`） | ✓ | 单测 + UI 接线 |
| 发行工程（NSIS + 便携版 + 校验和 + 实装验证） | ✓ | `dist/`，安装后静默安装实测可跑 |
| UI：伪 3D 头像（内层 + 配饰层）、实例图标、设置两列布局、账户入口唯一 | ✓ | `scripts/ui-check.mjs` 断言 |
| UI：独立「关于」页（版本/运行环境/目录/隐私/技术构成/AGPL 全文/素材来源/免责） | ✓ | `?page=about` 4 项断言 + 侧栏入口唯一 + 许可副本一致性 |
| **游戏意外退出排查面板**（本轮） | ✓ | Core 侧透传崩溃报告/日志路径 + 内联分析；Rust `to_launch_event` 新增 3 个字段；UI 8 个动作全部可执行（含 `reveal_path` 打开位置、就地 `scan_mods`）；自检「排查面板」断言全 PASS；dev 垫片 `?crash=1` 可复现 |
| **Java 一键下载安装 + 并入设置**（本轮） | ✓ | `AdoptiumClient` + `JavaRuntimeInstaller`（9 + 9 项离线单测）+ 3 个 RPC + Rust 命令 + 设置→Java 页签；联网清单、官方 SHA256 与**真实 182 MiB JDK 安装（Java 17.0.21，含自检与扫描闭环）**均已实测通过 |
| **微软登录重做**（本轮） | ✓ / △ | 自建 Azure 应用 + PKCE 本机回调 / 设备码双通道；`AuthEvent` 加了 `progress`；client id 走 设置 → 账户 或 `DENDRITE_MS_CLIENT_ID`；旧 `CompleteMicrosoftLogin` 直接回"已停用"。**真实账号 E2E 仍待验**（需要 client id） |
| **崩溃 / 启动失败分离**（本轮） | ✓ | `GameExited` 新增 `reached_gameplay` / `launch_failed` / `failure_phase`；`GameProcess.isStopRequested()` 让主动停止不算崩溃；冒烟新增断言「主动停止未被误判为崩溃」PASS |
| **加载器收尾**（本轮） | ✓ / △ | Legacy Fabric（meta.legacyfabric.net 同构实现）、LiteLoader（实测 dl.liteloader.com 的 md5 与官方清单一致）、Cleanroom / Forbric（GitHub Releases installer 无头运行 + sha256 校验）现在都能真装；**Morrow 如实标注不可自动安装**（官方无 installer、发行物只有 Linux natives） |
| **下载引擎多文件并发**（本轮） | ✓ | 新增 `download/BatchDownloader`：6 文件并发 + 单文件内部仍分块/续传/镜像回退，连接数由下载器的全局信号量兜住 |
| **资源下载页内容平台化**（本轮） | ✓ | 左筛选 + 卡片网格 + 详情弹窗 + 分页；自检「内容浏览」断言（两列布局、卡片均有图标/分类/数据、详情含版本与安装按钮、**无品牌元素**）PASS |

---

## 4. 剩余目标（= `docs/ROADMAP.md` 的里程碑）

已有持久目标 `goal-14c406e8-fde8-421f-87d8-252dc5940c5c`（24 轮上限，历史记录为 disarmed）。
**当前会话 goal 工具不可用，未查询最新状态、未 resume，不能声称恢复成功。**
后续仅在工具可用时先 `get_goal` 核对，再按需 `update_goal action=resume`。

### M1 · Forge / NeoForge（**已完成**：两条路径均实测 IN_GAME）

- **Forge 47.4.28 / 1.20.1 已修复并实测 IN_GAME**。历史安装实测：installer 退出码 0，
  `versions/1.20.1-forge-47.4.28/` JSON 正确，用时 404s。
- 原因已由完整尾栈证实，不是 Java 21 的推测：
  ```text
  Exception in thread "main" java.lang.module.ResolutionException: Modules minecraft and _1._20._1 export package net.minecraft.obfuscate to module forge
  ```
  官方 `-DignoreList` 的 `${version_name}.jar` 指 Forge 子版本 ID，但实际 classpath primary jar 是
  原版 `1.20.1.jar`，未排除时与补丁模块重复导出包。`LaunchCommandBuilder` 已按
  BootstrapLauncher `>=0.1.17` 追加实际 primary jar 文件名；`<0.1.17` 则先按文件名匹配库，
  再转完整路径，避免父目录关键字误排。继承参数保持父→子顺序；无下载元数据的
  `client-extra` 等库按 `MavenCoords` 回退。`GameService` 自动选 Java 读合并后的 `javaVersion`，
  不从 loader 目录名猜要求，跳过 too-old；`JavaSuitability` 已移除错误的 Java 21 崩溃注释。
- 日志退出竞态已修复：`GameProcess` 等 stdout/stderr **共享 3 秒**读取预算，再给 dispatcher
  **5 秒**有界排空；满队列仍丢旧行而不阻塞游戏。超时明确警告，已有真实尾栈与阻塞消费者回归。
  崩溃树新增 `forge-primary-jar-module-conflict`（41 roots），真实栈命中，generic 模块冲突不命中，
  不误归因 Java。
- 冒烟启动流保存全量脱敏日志至 `<home>/smoke-<label>-game.log`（label 小写），
  8 分钟独立 watchdog + 9 分钟 gRPC deadline；达到 IN_GAME 后主动 stop，继续消费
  `exit` / 独立 `crash_hint` / EOF。主动 stop 后的非零退出不能当成早期 crash。
- **NeoForge 清单回退已落地**：官方清单 DNS/连接超时；对照 HMCL
  `NeoForgeRemoteVersion.java:148–168` 的 BMCL `/neoforge/list/1.21.1`，真实取得 260 项。
  `ForgeInstaller` 增加该回退、预发布过滤、`mirrors.resolve` 下载候选、
  `installer.jar.sha1` 40 位十六进制强制校验，以及真实下载来源标注。
  本次验收锁定 **21.1.265**（该次清单的推荐版本；非永久最新值），支持环境变量显式指定。
- **NeoForge 已突破（本轮）**：阻塞根因是**网络可达性**——官方 maven 的 `.sha1` 在直连下超时，
  BMCL `.sha1` / `.sha256` 是 404。配置本地代理后 `neoforge-21.1.265-installer.jar.sha1`
  正常返回 `25ce1d35d619ccfd3080076fa5758c18e11a9778`。
  为此新增 `download/NetworkPolicy`（环境变量/系统属性/配置三级取值，回环直连），
  并给官方 installer 子进程传 `-Dhttp(s).proxyHost/Port`（必须放在 `-jar` 之前）。
  随后 installer 退出码 0、`neoforge-21.1.265` 落盘（安装 10112 帧），启动 1680 帧 / 失败 0 达 IN_GAME。
  **结论：不能再把 NeoForge 写成"缺有效 SHA1、安装阻塞"**；受限网络要的是配代理，不是跳过校验。
- **Forge 最新快速启动复核已通过**：`<临时 home>/smoke-forge-game.log` 保存 1457 帧
  （日志 1451 帧），失败项 0，达到 IN_GAME，退出/独立诊断/EOF 全部消费，GetRunState=false。
  **最新基础全量冒烟已通过**：包括原版 IN_GAME、双源内容、Quilt、`.mrpack` 与 Forge 47.4.28
  强制 SHA1 重装（13532 帧 / installer 日志 13076 帧 / JSON 校验 PASS），Shutdown 后 Core 退出。
  **扩展全量模式本轮已重跑并通过**（`DENDRITE_SMOKE_LAUNCH_FORGE=true`，见 §2 表格）；
  其中 Forge 安装第一次因网络抖动失败、由新加的 installer 重试机制自动救回。
- **`.mrpack` 的加载器补齐已接线（本轮）**：`ModpackIndex` 把 `forge` / `neoforge` 解析成 `loaderId`
  （不再是 unsupported），`ModpackImporter` 对这两类调 `ForgeInstaller` 跑官方 installer，
  Fabric / Quilt 仍走 `MetaLoaderInstaller`。为此 `ModpackImporter` 增加了可空 `JavaDiscovery`
  参数（拿不到扫描结果时退回当前 JVM 的 java）。
  **仍未做**：整合包没写加载器版本时的猜测、CurseForge 在线浏览（本地 zip 已支持）。

### M2 · 微软正版登录（**已实现**；真实账号 E2E 待用户验证，P0）

原先计划是「设备码 + 用户自备 Azure 应用 ID」。**实测证明这条路对个人启动器走不通**，
现改为「官方第一方 client id + login.live.com 旧版授权端点」（参考 `CCBlueX/mc-authlib` 的
AuthMethod 表与 dreta.dev 的说明，**只取协议事实，代码全自研**）：

| 事实（有实测证据） | 结论 |
| --- | --- |
| `login.microsoftonline.com/consumers/oauth2/v2.0/devicecode` + 官方第一方 client id → **HTTP 400** | 官方 client id 不是 Azure AD 应用，设备码走不通 |
| `login.live.com/oauth20_authorize.srf` + 同一 client id → **HTTP 200**（30684 字符登录页） | 旧版授权码可用 |
| scope `service::user.auth.xboxlive.com::MBI_SSL` 下 XBL 收**原始** access token | 不能加 `d=` 前缀（新版 Azure 应用才需要） |

落地实现：
1. `auth/MicrosoftAuthClient.java`：`Method` 参数化（client id / redirect / scope / 是否需要 `d=` 前缀）、
   授权页 URL 生成、**回调 URL 或裸 code 都能解析**、`access_denied` 单独识别、
   令牌链（`oauth20_token.srf` → XBL → XSTS RETAIL → `login_with_xbox` → `profile`）、
   `invalid_grant` / `invalid_client` / XSTS 2148916233·6235·6238 的中文映射。
2. proto：新增 `AUTH_FLOW_BROWSER_REDIRECT` 与 `CompleteMicrosoftLogin`（unary）。
   `StartMicrosoftLogin` 只回一帧 `browser{url,message}` 就结束——因为它没有回环端口可等。
3. `Account` 新增 `refreshToken` / `skinUrl`；`Account.microsoft(...)` 按 UUID 派生 ID，
   重复登录只更新同一条；`withMicrosoftTokens(...)` 保证**轮换后的 refresh token 不丢**。
4. `AuthServiceImpl`：`completeMicrosoftLogin`（保存账号并设为当前）、`refreshAccount` 的微软分支、
   `ensureMicrosoftTokenFresh`（启动前自动续期；续不出来退化离线身份并在控制台写明原因）。
5. Rust：`start_microsoft_login` / `complete_microsoft_login` / `open_external_url`
   （只接受 https、不经 shell，用 `rundll32 url.dll,FileProtocolHandler`）。
6. UI：账户页「微软正版登录」向导（获取登录页 → 系统浏览器 → 粘贴整段网址 → 完成），
   皮肤地址经 `AuthAccount.avatar_url` 喂给伪 3D 头像。

**还没验的**：真实微软账号的端到端登录（没有测试账号）。已验证的是端点可达性、
设备码被拒、无效授权码被拒并给出中文提示、逐字段单测（URL 参数/解析/轮换/错误映射）。

**风险与遗留**（别忘）：① 该 client id 属于微软自家启动器，微软有权限流/封禁，能用≠被授权，
长期发布应换自己的 Azure 应用（`Method` 已参数化，加一个常量即可）；
② 令牌现在**加密**存 `accounts.json`（`auth/TokenVault`，密钥在同目录 `vault.key`）——
   备份配置目录必须整份拷；只拷 `accounts.json` 会让令牌全部作废（账号还在，需重新登录）；
③ 加密只防"文件被带走"，不防以当前用户身份运行的恶意程序（它同样能读 `vault.key`），
   OS 凭据库（DPAPI / Keychain / libsecret）仍是 M4 待办。

### M3 · 整合包补齐 + 本地内容管理（P1，**三件都已完成**；只剩 CurseForge 在线浏览）
- ~~CurseForge 整合包~~ → **已完成本地 zip**：`CurseForgeModpackIndex` 解析 `manifest.json`，
  `ModpackImporter.PackSpec` 把两种格式抹平，文件按 projectID+fileID 回查 `CurseForgeClient.file(...)`，
  overrides 用 `manifest.overrides`。**仍未做**：CurseForge 在线浏览/一键导入。
- ~~整合包导出~~ → **已完成**：`content/ModpackExporter` 把实例打成 `.mrpack`
  （`modrinth.index.json` + `overrides/`），详情抽屉「导出整合包」→ 原生另存为 →
  `ExportModpack` RPC。三条硬规矩：`files[]` 恒空（本地 jar 没有可信下载址，编一个只会导出"别人装不上"的包）、
  日志与崩溃报告永不进包、存档默认不含。加载器版本从版本 JSON 的 `libraries` 反推
  （Forge 坐标去掉 `1.20.1-` 前缀）。
- ~~本地模组检查~~ → **已完成**：`content/ModScanner` 读 `fabric.mod.json` / `META-INF/mods.toml`
  / `META-INF/neoforge.mods.toml`，报「缺前置 / 同模组多份 / 跨加载器 / 坏包」，
  实例卡片「检查模组」出报告，可一键复制成纯文本去社区求助。

### M4 · 设置面补齐（P1，**已完成**；只剩 HMCL 键值迁移与 provider 顺序两个非阻塞项）

~~代理设置（HTTP/SOCKS）~~ → **已完成**：`GetLauncherSettings` / `UpdateLauncherSettings` +
设置页「下载 → 出站代理」卡；Core 侧校验（非法值整笔拒绝且不落盘），界面同时显示
实际生效端点与来源（启动参数 / 环境变量 / 本页配置）。
~~令牌加密落盘~~ → **已完成**：`auth/TokenVault`（AES-256-GCM + 本机 `vault.key`）加密
`accounts.json` 的三个令牌字段；老明文自动升级；密钥不可用退化明文、解不开时令牌作废
但账号保留。**边界**：不防同用户恶意程序，OS 凭据库仍待做。
~~全局默认隔离策略与游戏设置~~ → **已做（轻量版）**：`GetInstanceDefaults` /
`UpdateInstanceDefaults` + 设置页「通用 → 新实例默认值」（内存 / 隔离 / 窗口 / 额外参数），
只在创建实例那一刻生效；**仍缺多套命名预设**。
~~下载源策略~~ → **已做（只读可视化）**；仍缺 provider 顺序自定义。
~~从其它启动器导入~~ → **部分完成**：`DetectExternalLaunchers` 找出 HMCL / Prism / 官方的游戏目录并可一键加入清单；账号/主题/下载源键值不迁移。
~~多游戏目录管理~~ → **已完成（轻量版）**：`ListGameDirectories` / `AddGameDirectory` / `RemoveGameDirectory` / `SetActiveGameDirectory` 四个 RPC + 设置页「通用 → 游戏目录」；切换由外壳自动重启 Core 生效，有游戏在跑时拒绝，旧实例标「版本缺失」。仍缺按目录分组的实例视图。
~~Java 运行时（本轮补齐）~~ → **已完成**：新增 `ListJavaCandidates` / `InstallJavaRuntime` / `RemoveJavaRuntime`、
`download/AdoptiumClient`、`java/JavaRuntimeInstaller`（SHA256 + zip-slip 防护 + 自检）与
Rust `list_java_candidates` / `install_java_runtime` / `remove_java_runtime`；
原「Java 管理」一级页面**并入 `设置 → Java`**（设置导航变三组四页签）。
**本轮顺带新增**：Rust `reveal_path`（打开日志/崩溃报告位置，只接受已存在的绝对路径）。
仍要做：HMCL 的账号/设置键值迁移（当前只导入游戏目录）、下载 provider 顺序自定义。

### M5 · UI/UX 二次重构 + RC（P2，**进行中**：内容浏览 + Java 页 + 退出面板已完成）
本轮已完成：
- **资源下载页按内容平台重做**：左侧筛选（内容源 / 游戏版本 / 加载器 / 分类 / 排序 / 安装目标）
  + 右侧卡片网格 + 「加载更多」分页 + 详情弹窗；**严禁品牌元素**（不借 logo / 品牌色 / slogan / 品牌图，
  内容源只作事实标注），自检里有专门断言守这条红线；
- **设置 → Java 页签**：概览 / 下载 Java / 已装运行时三张卡；
- **游戏意外退出排查面板**：全局挂载、8 个可执行动作、偏好开关。

仍要做：世界/数据包管理、独立游戏设置页、皮肤库；按页面代码分割（当前主包 489 kB）；
无障碍与键盘操作收口；后续版本定 `1.0.0-rc.1` 并**实装验证**。

---

## 5. 架构与目录（30 秒版）

```text
Rust 外壳（Tauri 2）──gRPC(tonic)──> Java 21 Core（无 UI）
  拉起 Core 子进程                        7 个服务 / 51 RPC
  解析 stdout 握手行                      文件锁单写者 / 虚拟线程
```

- **`proto/launcher.proto`**：**唯一协议源**，改完必须两侧重新生成
- **`core/src/main/java/org/dendrite/core/`**：`grpc/`（7 个 ServiceImpl）、`download/`（含 `AdoptiumClient`）、`install/`、`launch/`、`crash/`、`auth/`、`instance/`、`content/`、`fs/`、`java/`（含 `JavaRuntimeInstaller`）、`smoke/`
- **`ui/src/`**：React + M3（迁移中）：`App.tsx`（标题栏/侧栏）、`pages/`（7 个一级页面 + 新建实例向导；`JavaSettings.tsx` 是设置页签、`ExitReport.tsx` 是全局排查面板）、`state/`、`ui.tsx`（基元）、`theme.tsx`（OKLCH 色板）、`nav.ts`（页面标识 + 跨页跳转）、`prefs.ts`（界面偏好）、`build-info.ts`（版本号取自 `package.json`）
- **`ui/src-tauri/src/`**：`lib.rs`（37 个命令）、`grpc_client.rs`、`core_process.rs`
- **`scripts/`**：`build-release.ps1`、`ui-check.mjs`、`screenshot.mjs`、`serve-dist.mjs`
- **`dist/`**：发行产物（已 gitignore）
- **`.reference/HMCL/`**：HMCL 上游**完整克隆**（986 个 Java 文件，仅参考，gitignore）
- **`docs/`**：`FEATURES.md`（功能现状）、`PROTOCOL.md`（RPC 状态）、`ARCHITECTURE.md`、`DEVELOPMENT.md`、`RELEASE.md`、`ROADMAP.md`、本文件

配置与游戏目录分离：配置 `%APPDATA%\DendriteLauncher`（便携模式 `portable.txt` → `.\dendrite-data`），
游戏目录默认 `%APPDATA%\.minecraft`，可用 `DENDRITE_GAME_DIR` 覆盖。

---

## 6. 环境变量一览

| 变量 | 作用 |
| --- | --- |
| `DENDRITE_HOME` | 配置目录覆盖 |
| `DENDRITE_GAME_DIR` | 游戏目录覆盖；写盘测试显式设临时目录，冒烟子 Core 自动指向隔离目录 |
| `DENDRITE_CORE_TOKEN` / `DENDRITE_CORE_PORT` / `DENDRITE_CORE_JAR` | Core 令牌 / 端口 / jar 路径 |
| `DENDRITE_PARENT_PID` | 父进程看门狗 |
| `DENDRITE_CURSEFORGE_KEY` | CurseForge 官方 API Key（不填走免 Key 镜像） |
| `DENDRITE_HTTP_PROXY` | 出站 HTTP/SOCKS 代理（如 `http://127.0.0.1:7897`）。同时作用于 Core 的 HttpClient 与官方 installer 子进程；回环地址永远直连。优先级：`-Ddendrite.httpProxy` > 本变量 > `HTTPS_PROXY`/`HTTP_PROXY` > 配置 `httpProxy` |
| `DENDRITE_SMOKE_ARCHAEOLOGY` / `DENDRITE_SMOKE_ARCHAEOLOGY_VERSION` | 考古版本专项：安装 + 启动远古版本（默认 `c0.30_01c`），必须显式设 `DENDRITE_SMOKE_DIR` |
| `DENDRITE_SMOKE` | 开启联网测试用例 |
| `DENDRITE_SMOKE_LAUNCH_FORGE` | 完整扩展模式：Forge 启动 + 原版 1.21.1 + NeoForge 21.1.x 安装/启动 |
| `DENDRITE_SMOKE_DIR` | 复用已存在的 TEMP 独立子目录；所有复用模式校验符号链接/junction 不逃逸，未设默认新建 temp |
| `DENDRITE_SMOKE_LOADER_ONLY` / `DENDRITE_SMOKE_VERSION_ID` | `true` + 已安装版本 ID，仅快速启动；必须显式设 `DENDRITE_SMOKE_DIR`，不查询/安装 |
| `DENDRITE_SMOKE_NEOFORGE_ONLY` | `true` 时专项补装原版 1.21.1 并安装/启动 NeoForge，必须显式设 `DENDRITE_SMOKE_DIR`；与 loader-only 互斥 |
| `DENDRITE_SMOKE_NEOFORGE_VERSION` | 显式锁定兼容清单中的 NeoForge 版本；本次验收锁 21.1.265，未设使用该次清单推荐项 |
| `DENDRITE_SMOKE_JAVA_DOWNLOAD` | `true` 时 `JavaDownloadSmokeTest` **真的下一个 JDK 并安装**（需 `DENDRITE_SMOKE=true`；约 100–200 MiB，受限网络先配 `DENDRITE_HTTP_PROXY`） |
| `DENDRITE_SMOKE_JAVA_MAJOR` | 上面真下载用例的目标主版本，默认 `17` |
| `SHOT_BASE` / `SHOT_PORT` | UI 自检的目标地址 / CDP 端口 |

---

## 7. 别再踩的坑（全部是真实踩过的）

1. **stdout 只能出现握手行**。Core 日志一律走 stderr（`logback.xml` 已配），否则 Rust 逐行解析会被污染。
2. **JVM 参数 `-D` 必须在 `-jar` 之前**，写在 jar 后面会被当成 `main(String[])` 参数静默失效。
3. **Core jar 定位按修改时间倒序**，不能按文件名（改名后 `build/libs` 里有旧 jar，会拿到少服务的版本）。
4. **Windows 上别用 `java.exe` 拉子进程**：控制台子系统程序从 GUI 进程启动会弹黑框。
   Core 侧用 Rust `CREATE_NO_WINDOW`；游戏与 installer 侧用 `javaw.exe`
   （`LaunchCommandBuilder.preferWindowlessJava`，已 public）。
5. **Forge installer 要求目标目录里有 `launcher_profiles.json`**，否则直接退出
   （报 "you need to run the launcher first"）。`ForgeInstaller.ensureLauncherProfiles` 会自动补。
6. **资源包/光影不按加载器过滤**：它们在内容平台上没有加载器分类，加 facet 会筛成空。
7. **整合包路径必须过 `ModpackImporter.safeResolve`**：外部输入，`../` 能写到游戏目录外。
8. **流信封**：`sequence` 严格递增；`error` 是终止性的；退出帧与崩溃提示帧**必须分两帧发**
   （曾经同 oneOf 导致退出帧被静默吃掉）。
9. **UI 自检对生产构建跑**：vite dev 的 HMR 在连续改多个模块后会让 Context 出现两份，
   报出 `useStore 必须在 StoreProvider 内使用` 的**假错**。
10. **头像不旋转**：固定等距视角；皮肤分内层（`(8,8)`）+ 配饰层（`(40,8)`）两次绘制，
    配饰立方体膨胀 ~0.55 皮肤像素。
11. **账户入口只保留标题栏左上角一个**（此前侧栏 + 主页重复）。
12. **冒烟里 `hasNext()` 是阻塞的**：启动看门狗必须用独立线程主动 `StopGame`，
    否则游戏进主界面后循环卡死（曾挂住十几分钟并漏下游戏进程）。
13. **`FileLock` 单写者**：同一配置目录只能有一个 Core，第二个会明确失败——这是设计。
14. **镜像/网络**：游戏资源 BMCLAPI 优先、官方回退；CurseForge 官方要 Key，默认走免 Key 镜像。
15. **pnpm**：若 `pnpm install` 报代理错误，是用户全局 pnpm config 里的 proxy 指向了没开的代理。
16. **Forge `ignoreList` 必须排除实际原版 jar**：`${version_name}.jar` 是子 ID，不能假定它就是
    classpath 本体。BootstrapLauncher `>=0.1.17` 用文件名，旧版先按文件名匹配再转完整路径；
    包导出冲突的真实尾栈已证实根因，不要再归咎 Java 21。
17. **进程 exit 不等于管道 EOF**：先共享 3 秒等 stdout/stderr，再 5 秒排空 dispatcher，
    否则最后的 `Exception` / `Caused by` 会丢。满队列继续丢旧行，超时必须明确警告，不能无限等消费者。
18. **测试会受环境变量污染，Windows 子 JVM 编码也必须显式设定**：`GameDirectoryTest` 已显式注入
    空环境测试配置分支，别把 shell 的 `DENDRITE_GAME_DIR` 当配置结果；联网/专项开关用完及时清掉。
    `GameProcessTest` 子 JVM 同时设 `-Dfile.encoding=UTF-8`、`-Dstdout.encoding=UTF-8`、
    `-Dstderr.encoding=UTF-8`，否则中文尾栈断言可能被系统编码破坏。
19. **HTTP 请求 timeout 不等于整体调用预算**：两个内容 API 共用 `ContentHttp`，用虚拟线程
    `FutureTask` 包住同步 `send`，覆盖 DNS 与响应体等待；默认 30 秒 + 100ms 收尾预算。
    超时/中断取消任务；中断不继续尝试后端。不要只包 `sendAsync` 的返回 Future 来假定 DNS 已有界，
    也不要把每次请求预算写成整个多后端调用总共只会等待 30 秒。
20. **NeoForge 的 SHA1 问题是网络可达性，不是校验逻辑**：受限网络下官方 maven 的 `.sha1` 会超时、
    BMCL 的 `.sha1`/`.sha256` 是 404。正确处置是配代理（`DENDRITE_HTTP_PROXY`）让官方端点可达，
    **不是**跳过校验、也不是用下载字节自算哈希自证。另外官方 installer 用 `HttpURLConnection`，
    必须把 `-Dhttp(s).proxyHost/Port` 传给子进程且放在 `-jar` 之前，否则它在同一网络里继续超时。
21. **不要并发运行会重编译同一个 Core 输出目录的验证**：一次 `--rerun-tasks` 编译时另一个
    Core 正在用散装 classes 启动，实测出现 MavenCoords ClassNotFoundException。先编译完再跑冒烟。
    联网开关DENDRITE_SMOKE必须列为Gradle Test输入，否则可把离线SKIPPED缓存误算联网通过。
22. **关于页的 AGPL 副本必须与仓库根 `LICENSE` 同步**：前端不能跨 Vite root 直接导入根
    `LICENSE`（dev 下会被 `/@fs` 拦成 403），所以正文复制在
    `ui/src/assets/licenses/AGPL-3.0.txt`；`scripts/ui-check.mjs` 会在跑浏览器检查前逐字比对两者，
    改许可务必同步副本。版权与素材来源声明不得当"历史残留"删掉。
23. **NeoForge 的 profile 不列 `net.neoforged:neoforge:<ver>`**：加载器本体由 FML 用
    `--fml.neoForgeVersion` + `-DlibraryDirectory` 按约定定位，实际产物在
    `libraries/net/neoforged/neoforge/<ver>/neoforge-<ver>-client.jar`。断言"libraries 必须含该坐标"
    会误报；已改为校验继承原版 / mainClass / `--launchTarget` / 补丁产物存在。
24. **考古版本的 natives 会被残留进程锁住**：上一轮冒烟被强杀时，仍在运行的远古版本游戏
    持有 `lwjgl64.dll`，下一次安装会报 `解压 natives 失败`。先按命令行核对 PID 并结束，
    再用干净临时目录重跑；不要把它当产品缺陷。
25. **远古版本的资源必须按文件名铺开**：`pre-1.6` 索引是 `map_to_resources`，对象按 hash 存放，
    游戏按原始文件名读。只下对象不铺树 = 能启动但没声音没语言。铺树路径必须过 `safeResolve`，
    索引 key 来自网络，含 `..` 的一律拒绝。
26. **远古版本不能用最新 Java**：官方 JSON 声明 `javaVersion=8`，旧式 LWJGL 2 + launchwrapper
    只在 Java 8 上可靠；启动选择器对考古版本要求**恰好 8**，不要"越高越好"。
27. **官方 installer 的下载器没有重试**：NeoForge / Forge 的 installer-tools 只要有一个库读超时
    就直接 `These libraries failed to download. Try again.` 并退出 1。`ForgeInstaller` 现在对
    **网络类失败**最多重跑 3 次（已下载的库会复用，几乎必然成功），确定性错误不重试。
    实测扩展冒烟里 Forge 第 1 次失败、第 2 次成功（13712 帧）。
28. **微软登录的两条"想当然"都被实测否定了**：① 用官方第一方 client id
    （微软自家启动器那个 `0000…5328`，源码里已改为混淆存放）去打 Azure v2 设备码端点会 **HTTP 400**（它不是 Azure AD 应用），
    所以只能走 `login.live.com` 旧版授权码；② 该 scope（`MBI_SSL`）下 Xbox Live 收**原始**
    access token，**不能**加 `d=` 前缀（那是新版自建 Azure 应用才需要的）。
    另外 refresh token **每次续期都会换新**，不落盘就等于下次强制重新登录；
    还有 `oauth20_desktop.srf` 回调页的地址栏里带 `code=`，用户粘回来时要先判 `error=`，
    否则会把 `access_denied` 当 code 去换令牌。
29. **配了代理后 BMCLAPI 可能反而更慢**：实测代理下 `bmclapi2.bangbang93.com` 频繁
    `connect timed out` / `handshake terminated`，候选回退到 `resources.download.minecraft.net`
    才能完成。下载器已有的 per-host 熔断与候选回退是这条路径能跑完的关键，别把回退拆掉。
30. **单测绝不能用 `GameDirectory.resolve(root, null)` 指路**：传 `null` 配置时它会忽略
    传入的目录、直接回落到平台默认的 `%APPDATA%\.minecraft`。`ModpackExporterTest` 第一版
    就是这样把 `versions/fabric-loader-0.15.7-1.20.1/` 和一整套假的
    `options.txt / mods / saves/world/level.dat` 写进了**开发机真实的游戏目录**（已清理，
    真实实例的 `1.20.1.jar` 未受影响）。正确写法是 `LauncherConfig.defaults()` +
    `setGameDirectory(tmp)` 再 `GameDirectory.resolve(tmp.resolve("cfg"), config)`，
    并额外断言 `game.root()` 落在临时目录内——环境里若残留 `DENDRITE_GAME_DIR`，
    这道守卫会让测试立刻失败而不是静默污染。
31. **令牌加密的代价要主动说清**：`accounts.json` 的令牌已用本机 `vault.key` 加密，
    所以"只备份 accounts.json"会得到一堆解不开的令牌（表现：账号在、但要重新登录）。
    密钥生成失败时**必须**退化为明文并告警，而不是拒绝登录——安全加固把用户挡在门外是最糟的失败模式。
32. **别用 `$lines[0] + $lines[2..n]` 拆行编辑文件**：PowerShell 的字符串 + 数组会把数组用空格 join，    一次手滑就把 2381 行的 `ui/src-tauri/src/lib.rs` 折成**一行**（首字符是 `//!`，于是全文变成注释，
    报错只说 `cannot find function run`）。恢复办法（已实操成功）：按语法边界重新插入换行
    （`//` `//!` `///` `#[` `pub ` `fn ` `use ` `mod ` `impl ` `const ` `struct ` `enum ` `type `），
    把被行注释吞掉的代码按"注释后第一处连续两个空格"拆回来，再修回被拆散的标题注释与文档代码块，
    最后 `cargo fmt` 归位。**正确做法**：改大文件用 `edit` 工具的精确替换，或用
    `[System.IO.File]::ReadAllLines/WriteAllLines` 逐行处理，不要做字符串与数组的拼接。
33. **浏览器预览垫片缺 `transformCallback` 会整页报错**：`@tauri-apps/api` 的 `Channel` 构造时
    会调 `window.__TAURI_INTERNALS__.transformCallback`，垫片只实现了 `invoke` 时，
    一旦点到走 Channel 的路径（启动游戏 / 安装 / Java 下载）就抛
    `TypeError: transformCallback is not a function`。**之前一直没暴露，是因为浏览器预览从没点过启动按钮**；
    本轮自检要演示"意外退出"才踩出来。已补上，新写垫片命令时别再漏。
34. **`DENDRITE_HOME` / `DENDRITE_GAME_DIR` 设成测试临时目录之外会让 5 个用例失败**：
    `ModpackExporterTest` 有"游戏目录必须落在 `@TempDir` 内"的守卫（HANDOFF §7 第 30 条那道保险）。
    跑 `:core:test` / `:core:build` 时**清掉这两个变量**即可；冒烟自己会建隔离目录。
    这不是产品缺陷，别去改测试绕过它。
35. **Adoptium 官方包在 GitHub 资产域，受限网络下必须配代理**：直连时 curl 60 秒只到 278 KB（API
    `api.adoptium.net` 却正常）。**配 `DENDRITE_HTTP_PROXY` 后实测 182.3 MiB / 179 秒装完 Java 17**
    （含 SHA256、解压、自检、扫描闭环），所以这是网络可达性问题，**不是产品缺陷**；
    正确处置是配代理或换网络，**不是**跳过 SHA256。
36. **下载缓存会残留 `.part.json`**：`ResumableDownloader` 的进度线程在落盘后仍会周期性写一次
    `.part.json`，所以"删掉 zip"不等于缓存干净。安装完必须按文件名前缀收掉
    `name` / `name.part` / `name.part.json`（`JavaRuntimeInstaller.deleteCacheArtifacts` 就是这么做的）。
37. **UI 自检里的"数量断言"要跟着功能一起改**：设置页导航改成三组四页签后，
    `SETTINGS_CHECK` 里的 2/3 必须同步成 3/4，否则红。加页签/加一级入口时先想清楚
    "这条断言在守什么"，别直接删断言。

38. **微软的「手动复制授权码」这条路被堵死了**：旧方案（官方启动器 client id + `login.live.com` 授权页）
    拿到授权页是 HTTP 200，但用户登录完会停在「你已进入一个通常不会显示的页面 / 绝不能分享此 URL」，
    拿不到 code。**不要**再试图加 UA、换参数或"重试"绕过，正确做法是自建 Azure 公共客户端应用，
    用标准 OAuth（PKCE + 本机回调，或设备码）。界面里任何"粘贴回调地址"的文案都是回归。
39. **refresh token 绑定 client id**：换 client id 后老账号的 refresh token 一律 `invalid_grant`。
    所以 `Account` 存了 `msClientId`，续期时优先用它；旧方案登录的账号（该字段为空）要引导重新登录，
    而不是反复重试同一个必然失败的请求。
40. **`exitCode != 0` 不等于崩溃**：Java 太旧 / 参数错 / 库缺失都会让 JVM 在 preparing 或 jvmLaunching 阶段退出；
    那不是"玩崩了"。判据必须是"游戏侧代码跑起来过（进过 MIXIN_LOADING）+ 非 0 退出"，
    并且**排除主动 StopGame**（`GameProcess.isStopRequested()`）——否则每次点"停止游戏"都会刷一条"游戏崩溃"。
41. **本机回调端口用 `http://localhost:<port>`，不要写 `127.0.0.1`**：Azure 应用里注册的重定向 URI
    是 `http://localhost`，回环 IP 字面量不匹配会直接 `AADSTS50011`（重定向 URI 不匹配）。
42. **`--force` 重跑联网测试前先确认代理活着**：本轮 `DENDRITE_SMOKE=true --tests "*LoaderInstall*"`
    因为代理（127.0.0.1:7897）中途被关，5 项全部 `ConnectException`。看到 `ConnectException` 先测端口，
    不要以为是代码回归。
43. **自建 Azure 应用要用 `XboxLive.signin`，必须先过 Xbox 开发者计划**（本轮查证）：
    配置全对（公共客户端流 / 重定向 / 个人账户）也照样被 Minecraft 服务拒成
    `403 Invalid app registration`。微软 Q&A 的官方口径是"注册 Xbox 开发者计划（ID@Xbox）后才能用"，
    而 ID@Xbox 明确说不处理第三方启动器这类请求。**所以这条路不是纯技术问题**：
    代码可以写完整，但能否登录取决于用户是否获批。界面必须写清（设置 → 账户 的指引现在 6 步，
    第 6 步就是申请计划），并把 403 那串英文翻成"你的应用还没被批准"
    （`MicrosoftAuthClient.looksLikeUnapprovedApp`）。获批前产品要引导用户走离线账户 / 外置认证，
    别让微软登录成为唯一路径。证据：
    [Q&A 5768276](https://learn.microsoft.com/en-us/answers/questions/5768276/how-to-get-xboxlive-signin-permission-for-azure-ap)、
    [Q&A 5971906](https://learn.microsoft.com/en-us/answers/questions/5971906/xboxlive-signin-minecraft-services-access-for-an-i)。
44. **改名会连带一串标识符，别只改界面上的字**：Aether Launcher → Dendrite Launcher 这一轮同时改了
    品牌文案、Java 包 `org.aether` → `org.dendrite`、proto 包 `aether.launcher.v1` → `dendrite.launcher.v1`、
    gRPC 服务名、环境变量 `AETHER_*` → `DENDRITE_*`、配置目录 `%APPDATA%\AetherLauncher` →
    `%APPDATA%\DendriteLauncher`、Cargo crate 与 lib 名、Tauri identifier、发行包名、GitHub 仓库名。
    两个必须注意的点：
    (a) **旧环境变量保留兼容读取**（`DataRoot` / `GameDirectory` / `NetworkPolicy` 都是"新名优先、旧名回退"），
        否则用户的快捷方式、CI、脚本会集体失效；
    (b) **旧配置目录不自动迁移**：实例列表、账号与加密令牌都在里面，自动搬一旦中途失败会留下两份半残数据。
        检测到旧目录时只 WARN 一次并给出"手动改名"的步骤（`DataRoot.warnIfLegacyDirectoryMissing`）。
    另外改名后必跑一遍 `:core:build` —— 硬编码哈希类测试（`GitHubReleaseInstallerTest` 里
    `sha256("aether")` 那条）会因为输入字符串变了而失败，要同步更新期望值，别误判成实现坏了。
45. **"AI 味"可以量化，而且长得像 bug**：本轮用 impeccable 的 62 条确定性规则 + 计算样式探针查出
    「怪异感」的真因是 `theme.tsx` 的 `TONES` 断链（7 个 surface 角色 = 字面量 `undefined`），
    表现是页面透明、卡片比页面更暗、对话框穿字。**先查令牌计算值，再谈审美**——
    没有这一步会在错的地基上调颜色，怎么调都怪。
46. **深色 UI 的边框对比度阈值是 1.2:1，不是 1.6:1**：`#242A30` 对 `#121518` 只有 1.26:1，
    要 1.6 就得把刻线提到近白色，石墨层次全毁。需要更明显的分隔时用 `surface` 差异 + 间距。
    同理 `text-muted` 必须 ≥4.5:1（原 `#6F7881` 只有 4.08–4.34，检测器固定报 27 条）；
    抬到 `#78828C`（4.98/4.69）后 `detect` 才清零。浅色端同步抬到 `#67707A`（4.69/5.03）。
47. **三路并行改 UI 的写作用域要按"文件+样式文件"切，不能按"页面组"切**：本轮把
    `styles.css` 先拆成 `pages-home/library/settings/system` 四份，三路各自只写自己那份，
    才做到零冲突。另外每路必须用**独立构建产物目录**（`vite build --outDir dist-<x>`）与独立
    `SHOT_PORT`，否则并发 `pnpm build` 会互相踩 `ui/dist`、并发 Edge 会抢 CDP。
48. **主题色只改强调色是有意为之**：石墨中性色/文字/边框锁定，theme 只重着色 accent 家族。
    否则用户换个种子色又会回到"两类青绿并存 + 对比度失控"的老坑。设置页文案必须说清。
49. **断言要跟着设计一起演进，但不许悄悄删**：本轮 39 → 85 条，两条旧令牌断言按新系统重写，
    每条旧断言的去向都写进 `docs/design/REVIEW.md §6`。新增断言要能"保护规格"
    （圆角集合、字号集合、动效时长集合、间距 4 倍数、图标尺寸集合），而不是"保护像素"。
50. **绝不要全局杀 `msedge`**。`Get-Process msedge | Stop-Process -Force` / `taskkill /f /im msedge.exe`
    会把**用户正在用的 Edge**一起杀掉——我们的 headless Edge 与用户 Edge 进程名完全相同。
    2026-12-06 实测事故：agent 在跑 ui-check 前执行了那句全局杀，19:34:19 瞬间杀掉用户 Edge
    整棵进程树（24 个 msedge 一起消失），8 秒后 `explorer.exe → pwahelper.exe` 又把 Edge PWA
    拉起来——用户看到的就是「标签页全部关闭、后台还有进程」，而 Windows 事件日志里
    **没有任何 msedge 崩溃记录**（外部 TerminateProcess 不产生 WER），所以这不是 Edge 的 bug。
    取证与时间线见 `docs/design/EDGE-STABILITY.md`。
    **正确做法**：启动时记录自己创建的浏览器 PID 与 `--user-data-dir`；结束时只
    `taskkill /PID <记录的PID> /T /F`（先发 `Browser.close` 让浏览器自己退）；`finally` 里删除
    本次临时 profile（`%TEMP%\dendrite-check-*`），否则每次 60–70 MB 永久累积
    （曾累计 218 个 / 33 GB 写满磁盘导致 ENOSPC）。手动清理用
    `pwsh -File scripts/clean-edge-sessions.ps1`（默认 DryRun，只列本项目产生的；`-Force` 才执行）；
    环境自检用 `pwsh -File scripts/check-dev-env.ps1`（C 盘 <5 GB 或 profile >2 GB 会告警）。
    **不要**用 `taskkill /IM`、`Stop-Process -Name msedge`、`Get-Process msedge | Stop-Process -Force`
    这类按名字全局匹配的命令，也不要为了"清端口"而杀浏览器。

### 7.1 Refined Matrix（M1–M8）新增的坑（2026-12-06）

1. **ui-check 的端口必须先确认空闲，并核对服务身份。** 旧阶段残留的 `serve-dist` 会占着端口；
   PowerShell `Start-Process` 端口冲突是**静默失败**，ui-check 会连到旧服务器，结果是一屏"假失败"
   （本轮踩过：149 条里 27 条失败，其实连的是 M2 临时快照）。做法：先
   `Get-NetTCPConnection -State Listen -LocalPort <port>`，或 probe 一次 `/index.html` 核对当前 bundle hash / 注入标记。
2. **`impeccable detect` 只扫源码不够。** 渐变缩略图、卡中卡、行宽、soft 底对比度这些只有渲染态才抓得到；
   必须用「有状态副本」（注入条款已同意 + 引导完成 + 外观 scheme）扫 26 个状态（深/浅 × 中/英 + 首次引导）。
   生成脚本与复现命令：`docs/design/after/final/tools/`。
3. **外观包缩略图不能用渐变。** `linear-gradient` 拼的迷你界面会被判 `ai-color-palette`；改用纯色 +
   `box-shadow: inset` 拼（accent 左条 + 画布带）。
4. **detect 的「~4px」把 2px 也算进去。** `monotonous-spacing` 在设置长页命中时，真正采样源包含
   `.segmented` / `.theme-pack-text` 的 2px gap；统一到 4 基数即清零。紧分组 4px 主要抬到 8（设置页 12 组），
   否则长页会被判"全页只有一种间距"。
5. **卡片里不要再放圆角填充行。** 账户页「当前账户」行 = `background + border-radius` 会被判 `nested-cards`；
   选中行用**整行高亮 + 2px accent 左条、圆角 0**。
6. **浅色 success 的 soft 底对比度。** `#107C10` 对自身 14% soft 底只有 4.1–4.4:1；浅色 `--ds-success`
   必须用 `#0E700E`（4.69–5.09:1）。同类语义色新增时都要按"文字 vs 自身 soft 底"复算。
7. **路由级 `React.lazy` 与 ui-check 时序。** 页面 chunk 首次加载 ~100ms；`Page.navigate` 后固定 sleep 1500
   仍稳。新增断言时不要把这个等待压到 800ms 以下（尤其首次引导 case 要等 lazy 的 `OnboardingGate` 挂载）。
8. **引导测试必须用全新 browser profile。** ui-check 每次生成临时 `user-data-dir`；复用 profile 会因
   `dendrite.onboarding.v1` / `dendrite.terms.accepted` 落盘而不出现 first-run，步骤断言全错位。
9. **Tauri 生产包不要首屏加载浏览器预览垫片。** `ui/src/dev-browser.ts` 约 54 kB（压缩后）演示数据；
   `main.tsx` 用 `"__TAURI_INTERNALS__" in window` 判断后再动态 `import`。ui-check 跑浏览器模式仍会加载它，
   所以页面 ready 等待要留余量。
10. **版本 bump 后必须重新 `vite build`。** 关于页版本号来自 `import pkg from "../package.json"`（构建期内联），
    只改 package.json 不重建 dist，ui-check 的版本断言会失败。
11. **改 accent 家族要改两处。** `tokens.css` 的 `--ds-accent-text` 只是默认值；`theme.tsx` 的 `ACCENT_SPEC`
    还会为自定义种子推导 accent 家族（L/C 锚点）。M8 把深色 text 档从 brand[100] 的 L/C 调到 brand[90]
    （0.7250 / 0.1309），否则用户换强调色后导航选中行又只有 4.49:1。

### 7.2 N6 收口（P0-B + N1–N5）新增的坑（2026-12-06）

1. **浏览器预览垫片必须镜像 Core 的合并语义。** Core `InstanceServiceImpl.merge` 用 `versionId` 让叠加层
   **认领**扫描条目（同版本只出现一次）；`ui/src/dev-browser.ts` 的 `create_instance` 一开始没去掉同版本
   纯扫描条目，「转为独立实例」后预览里同版本出现两条目，看起来像 UI bug。垫片里已同步合并规则，
   ui-check 的 `INSTANCE_CONVERT_CHECK` 断言「转换后同名条目恰好 1 条且 data-overlay=overlay」。
2. **退役的个性化轴要"兼容 + 丢弃 + 说明"，不能直接判非法。** N5 删掉缩放轴后，M5 时期导出的
   `.dendrite-theme` 仍可能带 `--ds-radius-scale/--ds-density/--ds-font-scale`。正确处理：
   白名单继续接受（否则用户自己导出的包变"非法"）→ `splitPackVars` 丢弃并返回 `ignoredRetiredVars`
   → 启用成功的 snackbar 带一条非阻断说明（断言 `N5_RETIRED_AXIS_NOTICE_CHECK`）。
   UI 侧 `--ds-font-scale` 等令牌保留默认 1，别删令牌（删了样式会炸）。
3. **`impeccable.cmd` 会把 URL 里的 `&` 交给 cmd.exe 拆开。** 扫渲染态时 `"http://…/?page=x&lang=zh-CN"`
   在 `.cmd` 包装层被截断（报 `'lang' 不是内部或外部命令`）。直接调用
   `%USERPROFILE%\.impeccable\bin\<版本>\impeccable.exe detect --json --viewport 1080x700 "<url>"`
   （或 PowerShell 数组参数绕过 cmd）。detect 的 URL 扫描每个状态会起独立无头浏览器，32 个状态约 5–10 分钟。
4. **渲染态扫描必须用"有状态副本"。** 直接扫 `ui/dist` 会停在首次引导层；用
   `docs/design/after/final-n6/tools/state-copy.mjs` 注入 `dendrite.terms.accepted` +
   `dendrite.onboarding.v1` + `dendrite.appearance.v5`（深/浅两份），再扫 32 个 URL。
5. **ui-check 新增一个 case 会 +2 条断言**（标签 + 每页「无控制台错误」）。断言总数以日志末尾
   `=== UI 自检全部通过 ✔（断言 N 条） ===` 为准，不要手数 CASES。
6. **截图状态副本的键是 v5。** N5 改了存储键（v4 会被读取并迁移、但截图要"迁移后"的稳定态），
   `dendrite.appearance.v5` 里**不允许**出现三个缩放轴字段；字体键是 `dendrite.language.v1`，
   语言用 `?lang=zh-CN|en-US` 深链覆盖，不需要第三份副本。
7. **转独立实例的入口语义。** 它走 `CreateInstance(versionId, isolation=true)`（要独立数据目录骨架），
   **不是**改 `hasOverlay` 字段；纯扫描条目第一次 `UpdateInstance` 时 Core 会懒建叠加层（默认 SHARED，
   避免用户已装 mods/saves"消失"）。这两条别搞混。
8. **文档事实校正以代码为准。** 本轮清单：LiteLoader `LoaderCatalog.implemented=true`（`dl.liteloader.com/versions`
   md5 与清单一致；SNAPSHOT 版本仍会被拒）· 微软登录是自建 Azure + 标准 OAuth（第一方 client id 老流程已停用）·
   崩溃决策树 **41** 个根节点（不是 40）· 版本快照统一 `1.0.0-preview.9`。改完用 grep 全库扫旧值。

---

## 8. 当前工作区状态（新会话先看这里）

- **git 已接入远端**：origin 当前仍指向旧仓库名 .../Aether-Launcher.git（**待用户在 GitHub 改名**）；
  产品名与文档已切到 Dendrite Launcher，改名后执行 
  git remote set-url origin https://github.com/eydhs2/Dendrite-Launcher.git。默认分支 **main**，
  本轮已推送并把工作区提交干净（工作树为空）。提交历史：
  `chore: 移除 JavaFX 版实现…` → `feat: gRPC Core + Tauri 外壳 + React 前端…` → `docs: 补齐…文档`，
  并打了 tag `v1.0.0-preview.1`。
  **不入库的东西**：`dist/`（发行产物只发 Releases）、`ui/shots/` 与 `ui/.screenshots/`（本地视觉回归截图）、
  `.workbuddy-ai/`（其它工具的工作目录）、`ui/src-tauri/resources/core-all.jar`（打包生成）。
  之后每轮收尾照旧：先本地验证全绿，再提交；**不要**把 `dist/` 或截图塞进仓库。
- **本轮（1.0.0-preview.1）改了**：
  - **proto**：`CoreService` 新增 `ListJavaCandidates` / `InstallJavaRuntime`（流式）/ `RemoveJavaRuntime`
    与 `JavaCandidate` / `ListJavaCandidatesResponse` / `InstallJavaRuntimeRequest` /
    `JavaInstallStage` / `JavaInstallProgress` / `RemoveJavaRuntime*`；`LaunchLogResponse` **没动**。
  - **Core**：新增 `download/AdoptiumClient`（清单 + 官方 SHA256，带 5 分钟缓存与整体超时预算）、
    `java/JavaRuntimeInstaller`（下载 3 次重试 + SHA256 + zip-slip 防护 + 拍平 + `java -version` 自检，
    测试可注入 `Prober`）；`JavaDiscovery.invalidateCache()`；`CoreServiceImpl` 实现三个新 RPC
    （虚拟线程 + `CancelTask` 旗标）。测试新增 `AdoptiumClientTest`(9) / `JavaRuntimeInstallerTest`(9) /
    `JavaDownloadSmokeTest`（联网，含可选真下载）。
  - **Rust**：`grpc_client` 三个新方法；`lib.rs` 新增 `list_java_candidates` / `install_java_runtime`
    （Channel 流）/ `remove_java_runtime` / `reveal_path`；`LaunchEventDto` 新增
    `crashReportPath` / `lastLogPath` / `analysis`（三处初始化同步）；崩溃分析 DTO 加 `Clone` 并抽出
    `to_analysis_dto` 供 `analyze_crash` 与 `launch_game` 共用。
  - **UI**：`nav.ts` 重写（`navigate()` / `onNavigate()` / `PageId` 去掉 `java`）；
    `App.tsx`（设置页签提到 Shell、挂 `ExitReportGate`）；新增 `pages/ExitReport.tsx`（排查面板）、
    `pages/JavaSettings.tsx`（设置→Java）、`crash-actions.ts`（动作映射，Crash 页与弹窗共用）、
    `prefs.ts`（界面偏好）；删 `pages/JavaManagement.tsx`；`Download.tsx` 整体重做（内容平台式浏览）；
    `Settings.tsx`（三组四页签 + 「游戏意外退出」开关）；`state/launch.tsx`（退出详情 + `stopRequested`
    + `markExitReportShown`）；`api.ts` / `dev-browser.ts` / `styles.css` / `DESIGN_TOKENS.md` 同步。
  - **自检**：`scripts/ui-check.mjs` 新增「内容浏览」「Java 运行时」「排查面板」三条断言，
    并更新设置页数量断言（2/3 → 3/4）。
  - **版本**：四端改 `1.0.0-preview.1`（`gradle.properties` 注释里补上 `preview` 后缀说明）。
- **历史轮次（M1 闭环 + 考古版本）的改动**（仍有效，别回退）：
  - Core 新增 `download/NetworkPolicy`、`legacy/{LegacyEra,LegacyCatalog,LegacyAssets}`、
    `resources/legacy/lost-versions-v1.json`；改 `VanillaInstaller`（旧式资源布局 + 失传拒绝）、
    `LaunchCommandBuilder`（旧式资源目录 + 启动期自愈）、`GameServiceImpl`（考古版本强制 Java 8）、
    `GameProcess`（远古版本阶段识别）、`JavaSuitability`（考古 id → Java 8）、
    `InstallServiceImpl`（`GameVersionEntry` 新字段 + 失传条目）、`CoreMain`（代理注入）、
    `LauncherConfig`（`httpProxy`）、`ForgeInstaller`（installer 子进程代理参数）；
  - `proto/launcher.proto` 给 `GameVersionEntry` **只加字段**（5～9），两侧重新生成；
  - Rust `lib.rs` 的 `GameVersionDto` 透传新字段；UI `Download.tsx` 增加「考古版本」视图、
    分级徽标与 `[已失传]` 行，`api.ts` / `styles.css` / `dev-browser.ts` 同步；
  - **M3 批**：`ModpackIndex` 识别 forge/neoforge；`ModpackImporter` 走 `ForgeInstaller`
    并新增可空 `JavaDiscovery`；新增 `content/ModScanner`（缺前置 / 重复 / 跨加载器 / 坏包）
    \+ proto `ScanMods`、Rust `scan_mods`、实例页「检查模组」报告（可复制纯文本）。
  - **CurseForge 整合包（本轮）**：新增 `content/CurseForgeModpackIndex`（`manifest.json` 解析、
    加载器 id 四种写法、`targetPath` 只取文件名）；`ModpackImporter` 增加 `PackSpec` 把两种格式
    抹平成同一份规格，`readCurseForge` 按 projectID+fileID 回查 `CurseForgeClient.file(...)`；
    overrides 目录改用 `manifest.overrides`；UI 不再拦 `.zip`。
    联网验证过免 Key 镜像能回查真实文件（文件名/CDN 地址/SHA1/大小都拿到）。
  - 测试新增 `NetworkPolicyTest`、`LegacyCatalogTest`、`LegacyAssetsTest`、`GamePhaseDetectTest`、
    `GameVersionEntriesTest`、`ForgeInstallerRetryTest`、`InstallerChecksumSmokeTest`（联网）、
    `MicrosoftAuthClientTest`（含 3 项联网）、`ModpackExporterTest`（真实 zip，6 项）；
    冒烟新增 `DENDRITE_SMOKE_ARCHAEOLOGY` 与 `DENDRITE_SMOKE_EXPORT` 两个专项。
  - **整合包导出（M3 收尾，本轮）**：新增 `content/ModpackExporter`（`indexJson` 只吐
    `formatVersion=1` + `game` + 空 `files[]`；`overrides/` 装 mods/config/resourcepacks/
    shaderpacks/defaultconfigs/scripts + `options.txt` 等白名单文件；`MAX_FILE_BYTES=64 MiB`
    单文件上限；日志/崩溃报告永不进包、存档默认不含）；proto `ExportModpack*`、
    `ContentServiceImpl.exportModpack`、Rust `export_modpack`（带原生另存为对话框与
    Windows 非法文件名清理）、`api.ts` `exportModpack`、实例详情抽屉「导出整合包」对话框。
  - **代理设置入口（M4 首项，本轮）**：`NetworkPolicy` 增加 `Resolution`（生效端点 + 来源 +
    是否显式直连）与 `validate(...)`；proto `GetLauncherSettings` / `UpdateLauncherSettings`
    与 `LauncherSettings` 消息；`CoreServiceImpl` 实现（先校验后 `LauncherConfig.save`，
    再 `NetworkPolicy.configure`）；Rust `get_launcher_settings` / `update_launcher_settings`；
    UI 设置页「下载 → 出站代理」卡（`proxy-editor` / `setting-error` 样式）。
    冒烟客户端新增 `runLauncherSettingsCase`（每种模式都跑，离线毫秒级）。
  - **令牌加密（M4，本轮）**：新增 `auth/TokenVault`（AES-256-GCM、96 位随机 IV、
    本机 `vault.key`、POSIX 600、解不开就作废令牌但不丢账号）；`AccountStore` 在磁盘边界
    加解密三个令牌字段，`Account` 本身仍是"拿着可用明文令牌"的语义，上层零改动；
    测试新增 `TokenVaultTest`（6 项，含老明文自动升级与换密钥降级）。
  - **新实例默认值（M4，本轮）**：`LauncherConfig` 增加 `defaultIsolation` / 窗口尺寸 /
    额外参数与 `instanceDefaults()` 收敛逻辑（内存 256～65536、窗口 320～7680）；
    proto `GetInstanceDefaults` / `UpdateInstanceDefaults` + `InstanceDefaults` 消息（全量提交、
    返回生效值）；`InstanceServiceImpl` 用默认值补齐 `CreateInstance` 未指定的字段；
    `CoreMain` 注入 `LauncherConfig`；Rust `get_instance_defaults` / `update_instance_defaults`；
    UI 设置页「通用 → 新实例默认值」卡 + 创建实例对话框用默认值预填。
  - **多游戏目录（M4，本轮）**：`LauncherConfig` 增加 `gameDirectories` 清单与
    `addGameDirectory` / `removeGameDirectory` / `normalizeGameDirectory`（幂等、去重、生效目录不可移除）；
    proto 四个 RPC + `GameDirectoryEntry` / `GameDirectoryList`（含 `exists` / `version_count` /
    `restart_required`）；`CoreServiceImpl` 实现清单与切换（**先改配置指针、再登记旧目录**，
    顺序反了会让用户切不回去——踩过）；`GameServiceImpl.hasRunningGames()` 供切换前校验；
    `InstanceInfo.version_installed`（字段 24）让切目录后的旧实例显示「版本缺失」；
    Rust 新增 `list/add/remove/set_active_game_directory`、`restart_core`、`pick_folder`，
    切换命令把「改配置 → 重启 Core → 取新清单」串成一次调用；UI 设置页「通用 → 游戏目录」卡。
  - **从其它启动器导入（M4 收尾，本轮）**：新增 `fs/ExternalLauncherDetector`（按公开目录约定
    找 HMCL `instances/<名>/.minecraft`、Prism `instances/<名>/minecraft`、官方 `.minecraft`，
    **不解析任何启动器的配置与令牌**）；proto `DetectExternalLaunchers` + `ExternalLauncherReport`
    / `ExternalLauncher`；Rust `detect_external_launchers`；UI 设置页「通用 → 游戏目录」下的
    「从其它启动器导入」区块（每个目录一个「加入清单」按钮，复用 `AddGameDirectory`）。
  - **下载源策略可视化（M4，本轮）**：`LauncherSettings` 新增 `download_sources` /
    `curseforge_official`，内容由 `MirrorRules` 的真实规则表与 CF Key 状态推导；
    设置页「下载 → 下载源策略」改成只读列表（界面写明"只读、镜像顺序由回退决定"）。
  - **同时修掉一个真实 UI 缺陷**：对话框动作按钮里没有 `onClick` 的那些
    （「关闭 / 取消 / 知道了」）点了**不会关窗**——旧实现只在有 `onClick` 时才 `close()`。
    现在一律关闭，并允许 `onClick` 返回 `false` 表示「校验没过，留在原地」。
  - **微软登录（M2）**：新增 `auth/MicrosoftAuthClient`；改 `Account`（+`refreshToken`/`skinUrl`/
    `microsoft(...)`/`withMicrosoftTokens(...)`）、`AccountStore` 随记录序列化、`AuthServiceImpl`
    （`startMicrosoftLogin` / `completeMicrosoftLogin` / `refreshAccount` 微软分支 /
    `ensureMicrosoftTokenFresh`）、`GameServiceImpl`（启动前自动续期）；proto 新增
    `AUTH_FLOW_BROWSER_REDIRECT` 与 `CompleteMicrosoftLogin`；Rust 新增
    `start_microsoft_login` / `complete_microsoft_login` / `open_external_url`，`AccountDto` 补 `skinUrl`；
    UI 账户页新增微软登录向导与 `msa-*` 样式，`api.ts` / `dev-browser.ts` 同步。
- **`dist/` 已 gitignore**。本轮已出包 `1.0.0-preview.4`（UI 大重构版）：
  `Dendrite-Launcher-1.0.0-preview.3-x64-setup.exe`（23.51 MB）+
  `Dendrite-Launcher-1.0.0-preview.3-portable-x64.zip`（25.00 MB），校验和见 `dist/SHA256SUMS.txt`。
  旧版（含改名前的 `Aether-Launcher-1.0.0-preview.2`）归档在 `dist/previous/`，
  目录名保留旧品牌是刻意的（历史产物不改名）。
- **版本号**：`1.0.0-preview.4`（四端一致，`:core:checkVersion` 校验）。
- **冒烟当前结论（本轮，配代理后完整跑通）**：**基础全量冒烟全部 PASS**（21 分 05 秒）——
  原版 1.20.1 / Fabric / Quilt / 双源内容 / `.mrpack` / **Forge 47.4.28 强制 SHA1 重装
  （35092 帧安装器日志 34166 帧、518 秒、退出码 0、JSON 校验 PASS）**，Shutdown 后 Core 退出；
  另有 **Forge 启动快速复核 PASS**（862 帧 / 失败 0 / IN_GAME / 43 秒，日志 `smoke-*` 全量脱敏）。
  未跑扩展模式（`DENDRITE_SMOKE_LAUNCH_FORGE`）与原版 1.21.1 / NeoForge 专项；
  它们的历史证据（NeoForge 21.1.265：安装 10112 帧 + 启动 1680 帧 IN_GAME）仍有效。
  **教训**：无代理时 Forge 段会 3×1200 秒超时白等近 3 小时——跑完整冒烟前先确认代理可用。
- **快速复核**：见 `docs/DEVELOPMENT.md §4.1`，复用 TEMP 安全目录中的已安装版本，
  不重新查清单或安装；游戏全量脱敏日志在该目录的 `smoke-<label>-game.log`。
  本轮可复用目录：`%TEMP%\dendrite-core-smoke18176613860675775780`（含 1.20.1 / Fabric / Quilt / Forge 版本）。
- 接手时只检查与当前测试有关的残留 `java.exe` / `javaw.exe`，核对命令行、PID 与所属目录后
  才决定是否停止；不要宽泛匹配并强杀用户游戏或其它任务。
  同理：**绝不要全局杀 `msedge`**（会杀掉用户浏览器，见 §7 第 50 条）。只按
  `--user-data-dir=%TEMP%\dendrite-*` 或自己记录的 PID 清理，工具是
  `scripts/clean-edge-sessions.ps1`（默认 DryRun）与 `scripts/check-dev-env.ps1`（磁盘/TEMP 自检）。

---

## 9. 建议的接手顺序

1. 先读本文与 `docs/ROADMAP.md`：**M1 / M1.5（考古）/ M2（微软登录）/ M3（整合包补齐 + 本地内容管理）/
   M4（设置面，含 Java 运行时安装）已完成**；M5 进行中（内容浏览 + Java 页 + 退出面板已重做）。
   下一步是 M5 剩余的视图（世界/数据包、游戏设置页、皮肤库）与代码分割，然后定 `1.0.0-rc.1`。
2. 检查测试相关残留进程与环境开关；跑 `./gradlew.bat :core:build :core:checkVersion`，
   记录最近统计，不沿用旧总数。**注意：不要设 `DENDRITE_HOME` / `DENDRITE_GAME_DIR` 指向测试临时目录之外**
   （会让 `ModpackExporterTest` 等 5 个用例按设计失败，见 §7 第 34 条）。
3. 网络受限时先设 `DENDRITE_HTTP_PROXY`（例如 `http://127.0.0.1:7897`），
   否则官方 maven / `resources.download.minecraft.net` / GitHub 资产域会超时；
   不要用"跳过校验"来绕过（理由见 §7 第 20 条、第 35 条）。
   **跑 `:core:smokeClient` 前务必先确认代理可用**——Forge 段每轮 3 次 × 1200 秒超时，
   网络不通会白等近 3 小时（2026-11-02 实测）。
4. 复验顺序建议：`JavaDownloadSmokeTest`（联网，清单 + 官方 SHA256）→ `InstallerChecksumSmokeTest`
   （联网，只验 SHA1 + installer 下载）→ NeoForge 专项 → 考古版本专项 → 基础全量冒烟 → 扩展冒烟
   （`DENDRITE_SMOKE_LAUNCH_FORGE`）。
5. 微软登录还需要一次**真实账号**的端到端验证（本项目没有测试账号）：登录 → 启动游戏显示正版皮肤
   → 断网/改系统时间验证 refresh 续期。验完再把 §3 表格里的 △ 改成 ✓。
6. 每个里程碑收尾都要跑：`:core:build` → `pnpm --dir ui build` → `cargo build` →
   （改 UI 时）生产 UI 自检 → 相关冒烟 → 文档同步；发布时重新出包并实装，本轮不提交。
7. 只改 UI 的轮次至少要跑 `pnpm --dir ui build` + `node scripts/serve-dist.mjs ui/dist 4174` +
   `SHOT_BASE=… node scripts/ui-check.mjs`，并核对 `dist/assets/index-*.js`
   体积没有异常增长（本轮 489.11 kB，AGPL 正文单独切块）。
