# Dendrite Launcher 文档

面向**使用与二次开发**的操作型文档。设计理由、取舍分析、风险矩阵在
[`../PROJECT_REQUIREMENTS.md`](../PROJECT_REQUIREMENTS.md)（需求与架构基线），
这里只讲「现在是什么样、怎么跑、怎么改」。

> **文档的事实优先级**：代码 > 本文档 > 需求文档里的规划。
> 若发现本文档与实际行为不一致，以代码为准，并欢迎修正本文档。

## 文档索引

| 文档 | 回答什么问题 | 读者 |
| --- | --- | --- |
| **[FEATURES.md](FEATURES.md)** | 现在能做什么？哪些只是接口通了、UI 还没接？哪些明确没做？ | 所有人，先读这篇 |
| **[ARCHITECTURE.md](ARCHITECTURE.md)** | 两个进程怎么起、怎么握手、怎么鉴权、文件写到哪里？ | 要改 Core / 外壳的人 |
| **[PROTOCOL.md](PROTOCOL.md)** | 7 个服务 37 个 RPC 各自的状态与关键约定 | 要加功能的人 |
| **[DEVELOPMENT.md](DEVELOPMENT.md)** | 怎么构建、怎么测、怎么端到端冒烟、踩坑清单 | 贡献者 |
| **[RELEASE.md](RELEASE.md)** | 怎么出安装包、产物布局、发版检查清单 | 发版的人 |
| **[ROADMAP.md](ROADMAP.md)** | HMCL 功能面盘点、差距分析与里程碑（到 RC） | 想知道下一步做什么的人 |
| **[MCE-APPID-JUSTIFICATION.md](MCE-APPID-JUSTIFICATION.md)** | 提交 Minecraft Java Edition App ID 审核表用的 Justification（英文正文可直接粘贴） | 提交审核时看 |
| **[OPTIMIZATION-GOALS.md](OPTIMIZATION-GOALS.md)** | **下一阶段目标（对标 HMCL 并超越）**：实例识别重构 / 账户入侧栏 / 实例页与下载页布局 / 主页 / 个性化收敛 / 对标矩阵 / 角色与验收 | 排期前必读 |
| **[../DESIGN.md](../DESIGN.md)** | **设计系统唯一真相**：石墨仪器世界、色彩/字号/间距/圆角/动效、组件、页面骨架、Do's & Don'ts | 改 UI 前必读 |
| **[../PRODUCT.md](../PRODUCT.md)** | 产品上下文（给谁用、要完成什么、约束） | 设计与需求判断 |
| **[design/WORLD-BRIEF.md](design/WORLD-BRIEF.md)** | 世界说明（用户拍板的视觉方向 + 12 条 AI 味禁止项） | 视觉决策依据 |
| **[design/UI-DIAGNOSIS.md](design/UI-DIAGNOSIS.md)** | 重构前诊断（P0 根因：主题令牌断链） | 了解为什么重做 |
| **[design/REVIEW.md](design/REVIEW.md)** | 重构后评审（detect 43→0、critique 32/40、audit 18/20） | 验收与前后对比 |
| **[design/REFERENCES.md](design/REFERENCES.md)** | open-design 设计系统摘录 + 技能来源/许可证 | 设计参考 || **[HANDOFF.md](HANDOFF.md)** | 交接文档：现状/验证证据/剩余目标/踩坑清单（也充当换会话的 Prompt 底稿） | **新会话先读这篇** |

## 一句话现状

**主流程已经前后端打通，剩下的差距集中在少数功能与体验收口上。**

- Java 侧：7 个 gRPC 服务全部起得来，**51 个 RPC 全部可用**（含本轮新增的 3 个 Java 运行时时装 RPC）。
  另有 8 个加载器只登记未实现自动安装（调用时给出中文原因）。
- 账号：微软正版（官方第一方 client id + 旧版授权端点，免 Azure 注册）、离线、外置认证三条路径都可用。
- 诊断：崩溃决策树 41 个根节点 + **本地模组检查**（缺前置 / 重复 / 跨加载器 / 坏包）；
  **游戏意外退出会立刻弹排查面板**（结论 + 崩溃报告 / 日志 / Java / 内存 / 模组共 8 个可执行动作）。
- 运行时：**Java 一键下载安装**（官方 Adoptium 清单 + SHA256 + 解压自检），入口在 `设置 → Java`。
- 整合包：Modrinth `.mrpack`（本地/在线）与 **CurseForge zip**（本地）都能导入，四种加载器都能自动补齐。
- 安装与启动：原版 / Fabric / Quilt / **Forge** / **NeoForge** 均已实测安装并进入游戏；
  **考古版本**（Pre-Classic～Beta）可装可启动，官方从未公开的构建（如 Indev）标注 `[已失传]`。
- 内容源：**Modrinth + CurseForge 双源**（后者免 Key 镜像开箱即用，配 Key 走官方）；
  资源下载页按内容平台重做（左筛选 + 卡片网格 + 详情），**不含任何品牌元素**。
- Rust 侧：**42 个 Tauri 命令**已暴露给前端。
- 前端：一级页面 7 个 + 设置页 4 个页签，实例、账号、安装、启动、内容、崩溃诊断、关于都已接线；
  信息架构对齐 HMCL，视觉走 `ui/src/styles/DESIGN_TOKENS.md` 的令牌体系。
- 网络：受限网络可用 `DENDRITE_HTTP_PROXY`（或 `-Ddendrite.httpProxy` / 配置 `httpProxy`）走代理，
  官方 installer 子进程也会带上同样的代理参数。

仍明确未做：CurseForge 在线浏览、世界/数据包视图、皮肤库、按页面代码分割、
HMCL 配置键值迁移、OS 凭据库（见 [FEATURES.md](FEATURES.md) §9）。

## 快速开始（Windows，开发态）

```powershell
# 1) 编译 Core 并打成单文件 jar（Rust 外壳启动的就是它）
./gradlew.bat :core:fatJar

# 2) 构建前端产物
cd ui; pnpm install; pnpm build; cd ..

# 3) 启动整个应用（拉起 Core + 窗口）
cd ui/src-tauri; cargo run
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
./gradlew.bat :core:checkVersion     # 校验三端版本号一致（gradle/Cargo/tauri/package）
./gradlew.bat :core:fatJar           # 生成单文件 jar
./gradlew.bat :core:smokeClient      # 端到端冒烟
cd ui; pnpm build                    # 前端 tsc 严格模式 + vite 构建
cd ui/src-tauri; cargo build         # Rust 外壳编译
```

联网测试默认跳过，需要显式开启：

```powershell
$env:DENDRITE_SMOKE="true"; ./gradlew.bat :core:test --tests "*ModrinthClientTest*"
```
