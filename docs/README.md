# Dendrite Launcher 文档

面向**使用与二次开发**的操作型文档。设计理由、取舍分析、风险矩阵在
[`../PROJECT_REQUIREMENTS.md`](../PROJECT_REQUIREMENTS.md)（需求与架构基线），
这里只讲「现在是什么样、怎么跑、怎么改」。

> **文档的事实优先级**：代码 > 本文档 > 需求文档里的规划。
> 若发现本文档与实际行为不一致，以代码为准，并欢迎修正本文档。

## 目录

- [文档索引](#文档索引)
  - [入门](#入门)
  - [架构与协议](#架构与协议)
  - [开发与发布](#开发与发布)
  - [设计与品牌](#设计与品牌)
  - [规划](#规划)
- [最近变更](#最近变更)
- [一句话现状](#一句话现状)
- [快速开始（Windows，开发态）](#快速开始windows开发态)
- [目录约定（最容易被问到的两件事）](#目录约定最容易被问到的两件事)
- [常用验证命令](#常用验证命令)

## 文档索引

### 入门

| 文档 | 内容 | 什么时候读 |
| --- | --- | --- |
| [`../README.md`](../README.md) | 项目首页：这是什么、主要特性、快速开始、许可 | 第一次接触本项目 |
| [`../PRODUCT.md`](../PRODUCT.md) | 产品上下文：用户、目的、定位、约束、品牌承诺 | 判断「这个功能该不该做」之前 |
| [`FEATURES.md`](FEATURES.md) | 功能现状：能做什么 / 哪些只是接口通了、UI 还没接 / 哪些明确没做 | 想确认某个功能到底有没有，先读这篇 |

### 架构与协议

| 文档 | 内容 | 什么时候读 |
| --- | --- | --- |
| [`ARCHITECTURE.md`](ARCHITECTURE.md) | 两个进程怎么起、怎么握手、怎么鉴权、文件写到哪里 | 要改 Core / 外壳，或排查「为什么连不上」 |
| [`PROTOCOL.md`](PROTOCOL.md) | 7 个服务 / 51 个 RPC 各自的状态、流信封与关键约定 | 要加功能、改 proto |
| [`../PROJECT_REQUIREMENTS.md`](../PROJECT_REQUIREMENTS.md) | 需求与架构基线；**附录 B** 是双目录模型（配置目录 vs 游戏目录）的完整规范 | 判断目录/落盘位置是否合规 |

### 开发与发布

| 文档 | 内容 | 什么时候读 |
| --- | --- | --- |
| [`DEVELOPMENT.md`](DEVELOPMENT.md) | 怎么构建、怎么测、UI 断言自检、端到端冒烟、排错清单 | 第一次改代码，或构建/测试失败时 |
| [`RELEASE.md`](RELEASE.md) | 怎么出安装包与便携版、产物布局、发版检查清单 | 要发版、改打包脚本 |
| [`HANDOFF.md`](HANDOFF.md) | 交接文档：现状 / 验证证据 / 剩余目标 / 踩坑清单（也充当换会话的 Prompt 底稿） | **新会话先读这篇** |
| [`GITHUB_REPO.md`](GITHUB_REPO.md) | 仓库描述、Topics、README 首屏文案、首次上传检查清单 | 仓库对外设置或改仓库文案 |
| [`MCE-APPID-JUSTIFICATION.md`](MCE-APPID-JUSTIFICATION.md) | 提交 Minecraft Java Edition App ID 审核表用的 Justification（英文正文可直接粘贴） | 提交审核时看 |

### 设计与品牌

| 文档 | 内容 | 什么时候读 |
| --- | --- | --- |
| [`../DESIGN.md`](../DESIGN.md) | **设计系统唯一真相**：石墨仪器世界、色彩/字号/间距/圆角/动效、组件、页面骨架、Do's & Don'ts | 改 UI 前必读 |
| [`../BRAND.md`](../BRAND.md) | 品牌资产许可：哪些资产是 All Rights Reserved、fork 必须替换什么 | 发布衍生版、使用名称/图标前 |
| [`../TRADEMARKS.md`](../TRADEMARKS.md) | 名称与 Logo 的使用政策：允许的引用与禁止的冒用 | 涉及对外命名 / 品牌引用 |
| [`design/WORLD-BRIEF.md`](design/WORLD-BRIEF.md) | 世界说明（用户拍板的视觉方向 + 12 条 AI 味禁止项） | 视觉决策依据 |
| [`design/UI-DIAGNOSIS.md`](design/UI-DIAGNOSIS.md) | 重构前诊断（P0 根因：主题令牌断链） | 了解为什么重做 |
| [`design/REVIEW.md`](design/REVIEW.md) | 重构后评审（detect 43→0、critique 32/40、audit 18/20） | 验收与前后对比 |
| [`design/REFERENCES.md`](design/REFERENCES.md) | open-design 设计系统摘录 + 技能来源/许可证 | 设计参考 |
| [`design/after/`](design/after/) | 各轮 UI 证据：截图、复现工具、实施报告（`n0` 实例扫描、`n1` 侧栏账户、`n2n4` 实例/下载/主页、`n5` 主题包…） | 核对 UI 现状、复现截图 |

### 规划

| 文档 | 内容 | 什么时候读 |
| --- | --- | --- |
| [`ROADMAP.md`](ROADMAP.md) | HMCL 功能面盘点、差距分析与里程碑（到 RC） | 想知道下一步做什么 |
| [`OPTIMIZATION-GOALS.md`](OPTIMIZATION-GOALS.md) | **下一阶段目标（对标 HMCL 并超越）**：实例识别 / 账户入侧栏 / 实例页与下载页布局 / 主页 / 个性化收敛 / 对标矩阵 / 角色与验收 | 排期前必读 |
| [`../PROJECT_REQUIREMENTS.md`](../PROJECT_REQUIREMENTS.md) | 需求基线：功能矩阵、崩溃诊断设计、非功能需求、阶段计划与验收 | 评审需求边界与验收标准 |

## 最近变更

按时间倒序；每条都能在对应文档里找到证据。

- **`1.0.0-preview.9`：N6 收口。** 本轮四件事全部落地：**实例扫描识别**（扫描优先 + 清单叠加，
  只读/并行/增量缓存）、**侧栏账户卡**（40×40 2D 平面头像 + 右键切换 + 折叠态只留头像）、
  **实例页 / 下载页 / 主页改 HMCL 式布局**（游戏目录列 + 虚拟化列表、下载 4 页签 + 就地安装、
  主页当前实例卡 + 大号启动按钮）、**个性化收敛**（去掉缩放轴、主题包管理、系统字体选择）。
  收口把断言从 201 提到 **203 条全 PASS**、`impeccable detect` 源码 **0**，并统一了 7 处事实不一致
  （LiteLoader 安装边界以代码为准、微软登录改自建 Azure + 标准 OAuth、崩溃决策树 41 个根节点、
  版本/体积快照、多语言现状、README 历史清单）。见 [`design/REVIEW-N6.md`](design/REVIEW-N6.md)。
- **`1.0.0-preview.8`：下载页版本清单修复。** 共享长生命周期 HttpClient、IPv4 优先、
  镜像与官方并行竞速、磁盘缓存（TTL 6h）+ 启动预热；正式版 103 条与上游一致，
  Forge 1.20.1 的版本数从 2 修复到 138。同时移除设置里两块内部「能力」展示框。
  全文见 `dist/RELEASE-NOTES-1.0.0-preview.8.md`（`dist/` 不入库，Releases 正文同源）。
- **实例扫描识别（扫描优先 + 清单叠加）。** 直接从 `<gameDir>/versions/` 识别已有版本，
  只读、并行、增量缓存；1001 个目录首扫 334–380 ms，第二次全缓存 272–293 ms。
  Core 测试合计 **531**。见 [`design/after/n0/INSTANCE-SCAN-REPORT.md`](design/after/n0/INSTANCE-SCAN-REPORT.md)。
- **侧栏账户 + 实例页 / 下载页 / 主页改 HMCL 式布局。** 账户卡进侧栏第一项；
  实例页改为「游戏目录列 + 虚拟化列表」；下载页 4 页签 + 就地安装；主页 64px 当前实例卡 + 大号启动按钮。
  `ui-check` **169 → 191** 条全 PASS。见 [`design/after/n1/README.md`](design/after/n1/README.md) 与
  [`design/after/n2n4/README.md`](design/after/n2n4/README.md)。
- **`Project: Refined Matrix` M1–M8 收口（preview.7）。** Fluent 2 令牌、信息架构 4 项、
  中英双语 1343 key、`.dendrite-theme` 外观包、3 步首次引导、品牌母题；
  `ui-check` 153/153、critique 38/40、audit 19/20。见 [`HANDOFF.md`](HANDOFF.md) §0 与
  [`design/REVIEW-M8.md`](design/REVIEW-M8.md)。

## 一句话现状

**主流程已经前后端打通，剩下的差距集中在少数功能与体验收口上。**

- Java 侧：7 个 gRPC 服务全部起得来，**51 个 RPC 全部可用**（含 3 个 Java 运行时时装 RPC）。
  加载器登记 11 个，其中 9 个可自动安装；OptiFine 按 mod 使用、Morrow 只列版本（见 FEATURES §2.2）。
- 账号：微软正版（自建 Azure 应用 + 标准 OAuth）、离线、外置认证三条路径都可用。
- 诊断：崩溃决策树 41 个根节点 + **本地模组检查**（缺前置 / 重复 / 跨加载器 / 坏包）；
  **游戏意外退出会立刻弹排查面板**（结论 + 崩溃报告 / 日志 / Java / 内存 / 模组共 8 个可执行动作）。
- 运行时：**Java 一键下载安装**（官方 Adoptium 清单 + SHA256 + 解压自检），入口在 `设置 → Java`。
- 整合包：Modrinth `.mrpack`（本地/在线）与 **CurseForge zip**（本地）都能导入，四种加载器都能自动补齐。
- 安装与启动：原版 / Fabric / Quilt / **Forge** / **NeoForge** 均已实测安装并进入游戏；
  **考古版本**（Pre-Classic～Beta）可装可启动，官方从未公开的构建（如 Indev）标注 `[已失传]`。
- 内容源：**Modrinth + CurseForge 双源**（后者免 Key 镜像开箱即用，配 Key 走官方）；
  资源下载页按内容平台重做（左筛选 + 卡片网格 + 详情），**不含任何品牌元素**。
- **实例识别**：扫描优先 + 清单叠加——直接读 `<gameDir>/versions/` 识别已有版本（只读/并行/增量缓存，
  1.0.0-preview.9 起；识别问题目录可在实例页「识别问题」抽屉查看原因）。
- Rust 侧：**65 个 Tauri 命令**已暴露给前端。
- 前端：侧栏 = **账户卡 + 一级导航 4 项**（主页 / 实例 / 下载 / 设置）+ 设置单页 6 锚点；
  实例页为「游戏目录列 + 虚拟化实例列表」，下载页 4 页签 + 就地安装，主页为「当前实例卡 + 大号启动按钮」；
  安装 / 崩溃诊断 / 关于 / 服务条款 / 账户作为子页面深链可达。视觉走 `ui/src/styles/tokens.css` 的
  `--ds-*` 令牌体系（设计规格唯一真相是根 [`DESIGN.md`](../DESIGN.md)）。
- 网络：受限网络可用 `DENDRITE_HTTP_PROXY`（或 `-Ddendrite.httpProxy` / 配置 `httpProxy`）走代理，
  官方 installer 子进程也会带上同样的代理参数。

仍明确未做：CurseForge 在线浏览、世界/数据包视图、皮肤库、HMCL 配置键值迁移、
OS 凭据库、下载 provider 顺序自定义（见 [FEATURES.md](FEATURES.md) §9）。

## 快速开始（Windows，开发态）

```powershell
# 1) 编译 Core 并打成单文件 jar（Rust 外壳启动的就是它）
./gradlew.bat :core:fatJar

# 2) 构建前端产物
pnpm --dir ui install
pnpm --dir ui build

# 3) 启动整个应用（拉起 Core + 窗口）
cargo run --manifest-path ui/src-tauri/Cargo.toml
```

首次运行会在 `%APPDATA%\DendriteLauncher` 建配置目录，并把默认游戏目录
指向 `%APPDATA%\.minecraft`（已存在则直接复用，**不会**清空任何东西）。

只想验证后端、不要窗口：

```powershell
./gradlew.bat :core:smokeClient      # 端到端冒烟（真实网络，含一次真实游戏启动）
```

出安装包（含 Core jar 与便携版 + 校验和）：

```powershell
pwsh -File scripts/build-release.ps1
```

产物落在 `dist/`，细节见 [RELEASE.md](RELEASE.md)。

## 目录约定（最容易被问到的两件事）

| 你想找的东西 | 位置 | 能否改 |
| --- | --- | --- |
| 启动器配置、账号、日志、锁 | `%APPDATA%\DendriteLauncher` | 环境变量 `DENDRITE_HOME` |
| 游戏文件（`.minecraft`） | 默认 `%APPDATA%\.minecraft` | 环境变量 `DENDRITE_GAME_DIR`，或配置里的 `gameDirectory` |

便携模式：在可执行文件同目录放一个 `portable.txt`，配置目录变为 `<程序目录>/dendrite-data`。

细节见 [ARCHITECTURE.md § 4](ARCHITECTURE.md#4-双目录模型)。

## 常用验证命令

```powershell
./gradlew.bat :core:build            # 编译 + 全部单元测试
./gradlew.bat :core:checkVersion     # 校验四端版本号一致（gradle/Cargo/tauri/package）
./gradlew.bat :core:fatJar           # 生成单文件 jar
./gradlew.bat :core:smokeClient      # 端到端冒烟
pnpm --dir ui build                  # 前端 tsc 严格模式 + vite 构建
cargo build --manifest-path ui/src-tauri/Cargo.toml   # Rust 外壳编译
```

联网测试默认跳过，需要显式开启：

```powershell
$env:DENDRITE_SMOKE="true"; ./gradlew.bat :core:test --tests "*ModrinthClientTest*"
```
