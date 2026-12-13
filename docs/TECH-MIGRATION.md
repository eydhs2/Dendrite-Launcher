# Dendrite Launcher 技术栈迁移方案

> **任务**：T1 / `task-29`（`tech-migration`）
> **决策输入**（用户，2026-12-13）：技术栈完全统一到 Java，与 HMCL 相同。理由：向下兼容旧设备、方便 Linux 发行、开发更容易。
> **本文性质**：纯研究 + 可执行方案，**不改任何代码**。文中所有数字都是 2026-12-13 在 `C:\Users\zyr\Desktop\Minecraft` 工作区实测（测量命令见附录 A）；HMCL 数据取自本地 clone `hmcl_reference/`（commit `2ab99eb`）与 GitHub Release，**只参考架构与打包做法，不复制代码/资源**。
> **现状基线版本**：`1.0.0-preview.14`（工作区 git `4eed6e0`，`docs/OPTIMIZATION-GOALS.md` §架构变更 为上位计划）。

---

## 0. 结论摘要（TL;DR）

| 决策点 | 结论 | 一句话理由 |
| --- | --- | --- |
| 目标架构 | **方案 A：JavaFX 单体 + 进程内直调 Core**（A1：直接调用现有 `grpc/*ServiceImpl`，不抽服务层；保留 proto 作为进程内数据模型） | UI 与 Core 同进程，去掉 Rust + Netty + JSON/proto 边界；Core 的 554 个测试一行不改；服务层解耦推迟为可选优化 |
| UI 技术 | **JavaFX 21.0.13.1 LTS + 纯代码布局（不用 FXML）** | HMCL 本身 `*.fxml` 文件数 = **0**（附录 A-6），全部程序化构建；我们的页面高度动态（流式进度/虚拟列表），FXML 只会增加间接层 |
| Java 版本下限 | **Java 17**（Core 从 21 降到 17） | 全仓库只有 **31 处** Java 19–21 专用 API（虚拟线程 21、`Math.clamp` 9、`Thread.threadId` 1），依赖字节码审计无阻塞；HMCL 自身 `minimumJavaVersion=17`；**JDK 21 没有 32 位 Windows 构建，JDK 17 有** |
| 打包 | **jpackage `app-image`（jlink 运行时，实测 44.9 MB）+ 沿用 NSIS 外壳**；首版不自带 JavaFX 的轻量版 | 自包含运行时彻底去掉「装 Java 21」「装 WebView2」两个前置条件；HMCL 用「jar + 原生 stub + 运行时下载 JavaFX」，我们首发不做（复杂度高），列为后续可选 |
| 成本 | **≈ 118 人日（100–140，±20%）**；3 人并行 **9–12 周**（2 人 13–16 周）；可用 Alpha ≈ 68 人日 | 折算约 20k 行 JavaFX 等价代码 + 测试迁移 + 打包，详见 §6 |
| 过渡 | **单仓库长分支 `feat/javafx` + 双版本发行**，React 版冻结在「只修阻断问题」 | 用户已在 `docs/OPTIMIZATION-GOALS.md` 拍板版本策略；详见 §7 |
| 验证 | **Core 554 测试 100% 保留**；UI 207 条断言 **≥200 条可机械移植**，其余转截图 golden / 手工验收 | 见 §8；ui-check 的 101 个 case 逐个映射（附录 C） |

**不建议做的事**（否则会显著推高成本）：① 恢复 2026-11-07 被删除的旧 JavaFX 目录（`git show faf40f1`，39 文件 5042 行，HMCL 派生、只覆盖 4 个页面，见 §1.6）；② 首版就抽 `AppService` 层解耦 4,950 行 gRPC 服务实现；③ 用 JCEF/JavaFX WebView 保留 React（见 §2.1 方案 C）；④ 降到 Java 11/8（141 个 record / 1 个 sealed / 10 行文本块 / 28 处 `Stream.toList` 会变成全仓库机械重构，收益为零——HMCL 自己也是 17）。

---

## 1. 现状盘点

### 1.1 进程拓扑与四层边界

```text
┌──────────────────────────── Tauri 外壳进程（Rust, 6,069 行）────────────────────────────┐
│  WebView2（React 19 + Vite）                lib.rs 5032 行 / 65 个 #[tauri::command]      │
│  ui/src/** ≈ 33.2k 行（含 CSS 8.6k / i18n 3.6k）  grpc_client.rs 805 行（tonic + 7 服务） │
│        invoke("cmd") ────────────────────────────►  core_process.rs 227 行（spawn/handshake）│
│        Channel<T>  ◄──────────────────────────────  tokio 后台任务逐帧转发                  │
└───────────────────────────────────────┬─────────────────────────────────────────────────┘
                                        │ gRPC/HTTP2 · 127.0.0.1:<临时端口> · dendrite-token
┌───────────────────────────────────────┴─────────────────────────────────────────────────┐
│  Java Core 进程（Java 21，无 UI）：94 文件 / 28,071 行 / 14 个包                           │
│  CoreMain → DataRoot(FileLock) → 决策树 → Netty；7 服务 / 52 RPC / 105 message / 24 enum   │
│  70 测试文件 / 10,956 行 / 554 个测试（其中 22 个联网用例默认 skipped）                     │
└──────────────────────────────────────────────────────────────────────────────────────────┘
```

这一拓扑的两条设计动机（见 `docs/ARCHITECTURE.md` §1）：① 玩家装错 Java / 整合包搞崩的是**游戏进程**，与启动器无关；② 外壳与 Core 分进程是为了 **UI 永远能起来并给出诊断**。第 ① 条与本次迁移无关（游戏仍然是子进程）；第 ② 条是迁移中唯一真正损失的属性，见 §5 风险 R5。

### 1.2 各层代码/依赖清单（实测）

| 层 | 文件数 | 行数 | 关键事实 |
| --- | --- | ---: | --- |
| UI · 页面 | 12 | 9,461 | `Instances 2290`、`Settings 1770`、`Download 1512`、`Home 789`、`Accounts 661`、`JavaSettings 531`、`InstallGame 511`、`About 445`、`ExitReport 336`、`Crash 276`、`InstallDialog 186`、`Terms 154` |
| UI · 设计系统组件 | 13 | 996 | `PageShell/SectionHeader/Card/EmptyState/LoadingState/ErrorState/OptionCard/LoaderCards/VersionMark/LoaderMark/InstanceMark/AccountCard` |
| UI · 样式 | 8 | 8,604 | `tokens 246 / base 174 / components 1743 / layout 654 / pages-home 1722 / pages-library 1385 / pages-settings 966 / pages-system 1714`；共 **2,660** 处 `var(--ds-*)` |
| UI · i18n | 6 | 3,572 | `zh-CN` / `en-US` 各 **1,457 个叶子 key**（1519 行/文件）、`{name}` 插值、显式复数 key、`Intl` 数字/日期 |
| UI · 主题/外观 | 9 | 1,740 | 外观轴 + OKLCH 强调色引擎 + 内置 4 主题包 + `.dendrite-theme` 清单白名单（`themes/manifest.ts` 496 行） |
| UI · 动效/引导/状态/资产 | 约 20 | 2,700 | `motion/*` 808（页面转场/品牌信号/彩蛋）、`onboarding/*` 704（3 步）、`state/*` 459、品牌 SVG + 12 个实例图标 PNG + Steve 皮肤 |
| UI · 壳与契约 | 5 | 3,238 | `App.tsx 474`（标题栏 40 + 侧栏 216/64 + 路由）、`api.ts 1242`（**64 个 invoke** 的 DTO 契约）、`ui.tsx 639`（25 个控件原语）、`theme.tsx 740`、`dev-browser.ts 2119`（浏览器 mock） |
| Rust 外壳 | 4 | 6,069 | `lib.rs 5032`（**65 个 `#[tauri::command]`** + 主题包/字体/窗口辅助）、`grpc_client.rs 805`、`core_process.rs 227` |
| 协议 | 1 | 1,685 | `proto/launcher.proto`：**7 服务 / 52 RPC（8 个 server-streaming）/ 105 message / 24 enum** |
| Core · 业务 | 94 | 28,071 | 14 包：`grpc 5281 / install 5260 / content 2908 / instance 2499 / download 2267 / auth 2007 / launch 1518 / java 1325 / fs 962 / crash 704 / legacy 493 / cache 424 / smoke 2237 / core 186` |
| Core · gRPC 服务实现 | 10 | 5,281 | `CoreServiceImpl 1001 / GameServiceImpl 818 / InstallServiceImpl 781 / ContentServiceImpl 757 / AuthServiceImpl 741 / InstanceServiceImpl 740 / CoreServer 146 / ProtoMapper 107 / TokenInterceptor 78` |
| Core · 测试 | 70 | 10,956 | **554 个测试**（68 套件，0 失败，22 skipped=联网）——迁移的「不可破坏资产」 |

**运行时依赖与体积**（`core/build.gradle` + Gradle 缓存实测）：gRPC/Netty 全家桶是 jar 体积主项——`grpc-netty-shaded 10.41 MB`、`protobuf-java 1.71 MB`、`grpc-core/api/stub 1.03 MB`、`gson 0.28`、`logback/slf4j 0.29`。这正是**进程内直调后可省掉的 10+ MB 入包体积**。

### 1.3 耦合点分析（迁移真正要动的地方）

| 耦合点 | 位置 | 迁移处理 | 难度 |
| --- | --- | --- | --- |
| **Rust 命令 → gRPC 方法**的 1:1 转发 | `ui/src-tauri/src/lib.rs`（65 命令）+ `grpc_client.rs` | 整个删除；JavaFX 直接调 Core 服务实现 | 低（删 6k 行） |
| **proto ↔ JS DTO** 的字段映射 | `lib.rs` 前 1200 行 + `api.ts` 前 1200 行 | proto 保留为进程内数据模型，JavaFX 侧写一层 `Mappers`（proto → UI record） | 中（≈1,500 行 Java，机械） |
| **Core 启动装配**（目录锁/配置/服务实例/关闭钩子） | `CoreMain.java`（186 行） | 抽出 `CoreRuntime`（≈150 行），`CoreMain` 与 JavaFX 共用；`CoreMain` 退化为 `--headless` 入口 | 低 |
| **流式 RPC → Tauri Channel** | 8 个 server-streaming（安装/启动/登录/Java 安装） | 写 `LocalStreamObserver extends ServerCallStreamObserver<T>` 适配器，把 `onNext` 桥到 JavaFX 回调/`StringProperty` | 低–中（适配器 ≈80 行；8 处 `instanceof ServerCallStreamObserver` 取消逻辑要能命中） |
| **运行时个性化**（外观轴写 CSS 变量） | `ui/src/theme.tsx` 740 行 + `themes/*` | 移植为 Java：`AppearanceStore`（JSON 落盘）+ `ThemeEngine`（OKLCH 算法 ≈180 行直译）+ 生成 data-URI stylesheet | 中 |
| **主题包 IO 与校验** | `lib.rs` §外观资源包（3052 行起，约 1,000 行 Rust）+ `themes/manifest.ts` 496 行 | Java `java.util.zip` + `ImageIO` 重写（≈500 行 + 测试） | 中 |
| **系统集成**（字体枚举/文件选择/打开目录/窗口控制/取系统强调色） | `lib.rs` 多段 + `@tauri-apps/api` | JavaFX 原生能力直接替代（`Font.getFamilies()`、`FileChooser`、`Desktop.browse`、`HostServices`、注册表） | 低 |
| **浏览器 mock**（截图/演示/开发态） | `dev-browser.ts` 2,119 行 | 移植为 Java `MockBackend`（接口同 `LauncherBackend`），供 JavaFX 截图与 UI 测试 | 中（≈1,200 行） |
| **版本号四端同源** | `:core:checkVersion`（Cargo/tauri.conf/package.json/gradle） | 迁移期保留；GA 后收敛为 `build-info.properties` 两端 | 低 |

### 1.4 资产分级（复用 / 移植 / 只参考 / 删除）

| 资产 | 结论 | 说明 |
| --- | --- | --- |
| Core 全部 Java 代码 + 554 测试 | **原样复用** | 迁移期唯一允许的改动是 Java 21→17 的 31 处 API 替换 |
| `proto/launcher.proto` + 生成的 Java 类 | **保留并复用为进程内数据模型** | 不启动 Netty ≠ 删除协议；proto 仍是 JavaFX↔Core 的类型契约，也让 React 版在过渡期继续可用 |
| `ui/src/styles/tokens.css`（唯一视觉真相，246 行） | **升级为跨端令牌源** | 生成 JavaFX CSS + Java 常量；React 版继续消费原文件 |
| `DESIGN.md` / `docs/design/HMCL-UI-TOKENS.md` 等设计文档 | **复用** | JavaFX 实现必须遵守；HMCL 数值对照表可直接指导 JavaFX CSS 取值 |
| `ui/src/i18n/*.ts`（1,457 key × 2） | **数据移植**（一次性脚本导出 → `Messages_*.properties`） | key 不改，只换载体；EN 无中文残留、key 齐平两条断言原样保留 |
| `ui/src/design/**` 与 `ui/src/ui.tsx` 的**组件规格** | **重写**（JavaFX 控件） | 组件 API 与视觉规格保留，代码不保留（React 组件树 ↔ JavaFX 场景图无机械映射） |
| `icons.tsx` 的 50+ 条 SVG path | **数据移植** | path 字符串抽成 Java 常量表 → `SVGPath` 节点；24 网格/1.5 描边约定不变 |
| `.dendrite-theme` 主题包格式 | **保留格式，双向兼容** | 过渡期两个版本读同一批包；JavaFX 侧受媒体格式限制（见 §4.4） |
| `ui/src/App.tsx` / `theme.tsx` / `motion/*` | **重写（参考语义）** | 交互/信息架构/动效参数复用，代码不保留 |
| `ui/src-tauri/**`（Rust） | **过渡期后删除** | 先归档到 tag/分支；GA+2 个版本后从 main 移除 |
| `scripts/ui-check.mjs`（5,716 行 / 101 case / 207 断言） | **退役，逐 case 移植** | 见 §8.2 与附录 C |
| `scripts/verify-*.ps1`（UIA 真机脚本 3 个） | **重写** | 依赖 UIA 元素树与 WebView2 鼠标事件，JavaFX 下不可复用（见 §8.3） |
| 2026-11-07 删除的旧 JavaFX 实现（`faf40f1` 的 `launcher/`，39 文件 5,042 行） | **只参考，不恢复** | 见 §1.6 |

### 1.5 发行与运行环境现状

| 项 | 现状（preview.14） |
| --- | --- |
| Windows 安装包 | NSIS `*-setup.exe` **23.93 MB**（当前用户安装，中文/英文，非管理员） |
| Windows 便携包 | `*-portable-x64.zip` **25.46 MB**（exe 9.56 MB + `core-all.jar` 23.46 MB + README） |
| **运行前置条件** | **微软 WebView2 运行时**（Win10 常缺）+ **Java 21**（`locate_java` 找 `jre/` → `JAVA_HOME` → `PATH`，见 `docs/RELEASE.md` §3 / `scripts/build-release.ps1` 生成的 README） |
| Linux / macOS | **无产物**（Tauri 只配了 `nsis` target） |
| CI | **无 `.github/`**；出包全靠本地 `scripts/build-release.ps1`（142 行） |
| 自动更新 | **无**（只做版本号一致性校验） |
| 自检体系 | Core 554 测试（Gradle）+ UI 207 断言（headless Edge/CDP）+ 3 个真机 UIA/鼠标脚本 + 2 个 Core 真机脚本 |

**两个前置条件正是「旧设备兼容」的主要痛点**：Win10 无 WebView2、老机器装的是 Java 8/11、32 位 Windows 装不了 Java 21。迁移到「自包含 JRE 17 + JavaFX」后这两个前置条件同时消失，这是方案 A 最硬的收益（§2.5/§2.6）。

### 1.6 历史事实：本仓库曾经就是 JavaFX 实现

`git show --stat faf40f1`（2026-11-07，`chore: 移除 JavaFX 版实现，切换到 Gradle 多模块 + Rust 外壳架构`）删除了 39 个文件、5,042 行：`Decorator 577`、`RootPage 128`、`Construct 组件 9 个`、`Motion/TransitionPane/ContainerAnimations`、`Themes 128`、`root.css 610 行`、`monet-blue.css 72 行`，页面只有 `MainPage/InstancesPage/SettingsPage/AboutPage` 4 个（今天的 React 版是 9 个路由 + 6 个设置锚点 + 引导/抽屉/主题包）。该实现是 HMCL UI 的移植（前一个提交 `269c032` 标题即「HMCL 核心 UI 剖析 + 移植清单 + 显式致谢」）。

**结论：可以从 git 历史取回当参考，但不建议恢复。** ① 页面覆盖只有今天的 ~30%，真正的迁移成本在页面/测试/主题包，壳与组件只是零头；② 它是 HMCL 派生代码，本仓库是 AGPL-3.0、HMCL 是 GPL-3.0-or-later，直接恢复会把许可/署名边界重新引入（见 §5 R13），而「重写参照现有 React 设计系统」是干净的；③ 它的视觉语言是迁移前的旧世界，与 `DESIGN.md`（Fluent 2 石墨仪器）不一致，恢复后仍要重做。

---

## 2. 目标架构对比与推荐

### 2.1 三个方案

| | **A · JavaFX + 进程内直调 Core**（推荐） | **B · JavaFX + 保留 gRPC**（Core 独立进程） | **C · 保留 React，换 Java Web 壳（JCEF）** |
| --- | --- | --- | --- |
| 进程拓扑 | 1 个 JVM（UI+Core）；游戏仍是子进程 | 2 个 JVM（UI + Core），UI 内嵌 gRPC 客户端 | 1 JVM + 内嵌 Chromium（JCEF）多进程 |
| Rust | 删除 | 删除 UI 侧 Rust，Core 拉起逻辑用 Java 重写 | 删除 |
| 改动范围 | 新增 `app` 模块；Core 仅抽 `CoreRuntime`；proto 保留 | 同 A + 保留 gRPC 客户端/服务 | 新增 CEF 集成层；React 不动 |
| UI 能力 | JavaFX（见 §2.4） | 同 A | 最强（完整 Chromium） |
| 打包 | 自包含 JRE 17 + JavaFX（≈66 MB 解包 / 45–55 MB 安装包） | 同 A | JCEF ≈ 150 MB+，且需 per-platform CEF 构建 |
| 风险 | 中（UI 重写是主要工作） | 低–中（Core 完全不动） | 高（体积、构建、旧设备、分发） |
| 新增工作量 vs A | — | **+3～5 人日**（Java gRPC 客户端 + 进程托管 + 流桥） | 估计 **+200 人日以上**且不解决旧设备问题 |

方案 A 内部还有两个子形态：

- **A1（推荐，首版）**：JavaFX 直接调用现有 `grpc/*ServiceImpl` 的公开方法（它们只是普通类方法，参数是 proto 对象 + `StreamObserver`），**不做服务层解耦**。`CoreServer`/Netty 保留为 `--headless` 调试/自动化入口。
- **A2（后续可选）**：把 7 个 ServiceImpl（合计 **4,950 行**）里的业务编排抽成 `app/*Service`，gRPC 实现退化为薄映射层。收益是「UI 不依赖 proto + 可单测应用服务」，**不是首版必需**；估计 10–15 人日，放在 GA 之后按需做。

### 2.2 五维对比（用户给出的理由逐条核对）

| 维度 | A | B | C | 结论 |
| --- | --- | --- | --- | --- |
| **向下兼容旧设备** | 自带 JRE 17 → 不要求装 Java；无 WebView2；**32 位 Windows 可行**（JDK 17 x32 + JavaFX 20 win-x86） | 同 A | 需要 WebView2/CEF 的系统依赖，且 CEF 新版对老 glibc/老 Windows 要求更高 | A=B ≫ C |
| **方便 Linux 发行** | JavaFX 只需 JRE 17 + JavaFX 原生库（glibc 面宽）；产出 tar.gz/deb 均可用；无 WebKitGTK 依赖 | 同 A | CEF 需打包 Chromium 整套，体积与依赖最重 | A=B ≫ C |
| **开发更容易** | 单一语言/单一构建（Gradle）；Core 直接调用（无序列化、无端口/令牌、断点可一路跟到下载器）；但 JavaFX UI 迭代比 Web 慢（无 HMR） | 同 A，但多一层协议调试成本 | 保留 React 生态（唯一的优势），但引入 CEF 集成/构建复杂度 | A > B ≫ C（UI 迭代劣势见 §2.7，可缓解） |
| **UI 能力** | 够用（§2.4：我们的设计语言是平的；材质 blur 是唯一真损失） | 同 A | 最强 | C > A=B |
| **可维护/风险** | 单进程：Core 崩溃=UI 崩（R5）；服务层与 UI 生命周期同一 JVM | 保留崩溃隔离；协议边界保留 | 三套运行时共存，长期维护成本最高 | B > A ≫ C |

**推荐 A（A1）**。核心理由：用户的三个目标（旧设备、Linux、开发效率）A 全部命中；B 只是在 A 之上多买一份「进程隔离」，代价是 3–5 人日和过渡期协议负担；C 只用 React 生态换回 Web 的全部前置依赖，与「兼容旧设备」直接冲突。

### 2.3 去 gRPC 的代价：为什么可以「零重构」直调

**现状事实**：`core/src/main/java/org/dendrite/core/grpc/` 下的服务实现**已经是普通 Java 类**，不是被 Netty 绑死的东西：

1. 7 个测试类**已经在进程内直接 new ServiceImpl 并调用**（`ContentServiceImplTest`、`InstanceServiceImplTest`、`DefaultJavaWiringTest`、`GameDirectoryWiringTest`、`InstanceOverlayMergeTest`、`InstanceDefaultsWiringTest`），说明「直接调」这条路本来就被测试验证过。
2. 服务实现对 gRPC 的依赖只有三类：`io.grpc.stub.StreamObserver`（84 处）、`ServerCallStreamObserver`（**仅 8 处 `instanceof` / 6 个文件，且全部是取消钩子**）、`Metadata`（仅 `TokenInterceptor`，进程内不需要）。`io.grpc.Context` / `StatusRuntimeException` 使用次数 = **0**。
3. 服务对「响应」的写法统一是 `observer.onNext(...)` / `onCompleted()` / `onError(...)`——写一个 `LocalStreamObserver<T> extends ServerCallStreamObserver<T>`（≈80 行：`setOnCancelHandler`/`isCancelled`/`setOnReadyHandler` 空实现 + 回调转发 + 事件合并）即可全部复用。这样 8 处 `instanceof` 也能命中，取消语义不丢。
4. 业务对象直接就是 proto generated Java 类（不可变、线程安全、有 builder），**进程内传递零序列化**；UI 层再映射成 JavaFX 用的 record 即可（映射层本来 Rust 侧也要写，只是从 Rust 换成 Java，行数相当）。

**需要支付的成本（已计入 §6 的 P0/P1）**：

| 成本项 | 估计 |
| --- | --- |
| `CoreRuntime` 抽取（从 `CoreMain` 拆装配/关闭顺序/预热；`CoreMain` 保留为 headless 模式） | 2 人日 |
| `LauncherBackend` 接口 + `LocalStreamObserver` + 错误映射（proto ErrorCode → UI 错误态） | 3 人日 |
| proto → UI record 映射器（7 个服务、约 60 个返回类型） | 4 人日（Rust 侧 6k 行里约一半是这件事，Java 侧更短） |
| 资源生命周期（`ResumableDownloader`/`SharedHttp`/`DataRoot` 的关闭顺序；JVM 退出钩子） | 1 人日 |
| **合计** | **≈10 人日**（其中 A 与 B 都要付的映射/接口部分约 7 人日；**A 相对 B 的净成本只有 3 人日**） |

**不做的代价（如果为了「省事」改回 gRPC）**：多一个 Java 进程托管模块、多一份 gRPC 客户端依赖（netty-shaded 10.41 MB）、启动多 ~0.4–0.8s、断点跨进程序列化、每次改 proto 要双向生成；而且**过渡期 JavaFX 与 React 两个 UI 会同时消费同一套服务**，进程内直调让 JavaFX 侧不被协议版本卡住。

**保留的东西**：proto 文件、7 个服务实现、`CoreServer`、`TokenInterceptor` 全部保留；`CoreMain` 增加 `--headless`（默认）与库模式。冒烟测试 `CoreSmokeClient` 继续跑真实 gRPC。这样「删 gRPC」在首版是**删启动路径，不是删代码**，回退成本接近 0。

### 2.4 JavaFX UI 能力评估：能不能撑住我们现在的 Fluent 观感

先把「我们现在的观感」量化（`ui/src/styles/**` 实测）：**2,660 处 `var(--ds-*)`、152 处 `border-radius`、29 处 `box-shadow`、62 处 `transition`、13 处 `animation`、6 个 `@keyframes`、51 处 `color-mix()`、24 处 `backdrop-filter`、60 处 `display:grid`**。逐项对着 JavaFX 21 的能力对表：

| 我们要的能力 | JavaFX 21 | 结论 / 替代做法 |
| --- | --- | --- |
| 圆角 4/8（卡片/控件/浮层） | `-fx-background-radius` / `-fx-border-radius` / `-fx-background-insets` 完整支持 | ✅ 1:1 |
| 1px 描边（inside） | `-fx-border-width/color`，绘制在节点边界内（与 CSS border-box 一致） | ✅ 1:1 |
| 零/轻阴影 e1–e3（`0 1px 2px rgb(0 0 0/.28)` 等） | `-fx-effect: dropshadow(gaussian, rgba(0,0,0,0.28), r, s, x, y)`；**每节点 1 个 effect**，多层阴影用父子节点叠加 | ✅（我们的 elevation 只有 3 档、且都是单层） |
| 颜色令牌（一套 `--ds-*`，含深/浅两套覆盖） | **looked-up colors**：`.root { -ds-canvas: #141414; }` + `-ds-canvas` 引用；运行时覆盖用 data-URI stylesheet（`Scene.getStylesheets()` 支持 `data:text/css`）生成 | ✅（长度变量不支持，见下一行） |
| 间距/字号/尺寸令牌（calc + var） | JavaFX CSS **没有长度变量/calc**；`Interpolator`/布局在代码里 | ✅ 方案：Gradle 生成器把 `tokens.css` 解析成 JavaFX CSS 字面值 + `Tokens.java` 常量（§4.1） |
| `color-mix(in oklab, …)` 51 处 | JavaFX CSS **不支持** `color-mix` | ✅ 方案：构建期在生成器里用 OKLab 数学预计算成静态 hex（同样的算法 `theme.tsx` 里已有，直译 Java ≈80 行） |
| 动效 150/200/250/100ms + Fluent 曲线 | `Timeline`/`FadeTransition`/`TranslateTransition`/`ParallelTransition`；曲线 `Interpolator.SPLINE(x1,y1,x2,y2)` **与 cubic-bezier 参数一致** | ✅ 1:1（动画写在代码里，不是 CSS） |
| CSS `transition` / `@keyframes` | **JavaFX CSS 不支持动画**（业界共识，见 [SO 讨论](https://stackoverflow.com/questions/31253313/can-css-be-used-for-animation-in-javafx)）；HMCL 的 `root.css` 1,782 行里 transition/keyframes 数量 = **0**，全部用 `Motion`/`Timeline` | ⚠️ 需改写为 Transition（我们 62 处 transition/13 处 animation，量不大） |
| `backdrop-filter`（Mica/Acrylic 24 处） | **场景图内无法对背景做 blur** | ⚠️ 真损失，见 §5 R1：窗口级可用 JNA + `DwmSetWindowAttribute` 调 Win11 Mica；**应用内浮层的 blur 退化为 88–92% 半透明纯色**（我们本来就有 `@supports not (backdrop-filter)` 的降级路径，视觉差可控） |
| 中文/英文混排字体 | 支持系统字体族；`-fx-font-family` 用家族名；缺字回退由 JavaFX 字体实现处理 | ✅ 需显式指定 `Microsoft YaHei UI` 栈；小字号渲染见 §5 R2 |
| `tabular-nums`（数字等宽） | **JavaFX 无 OpenType feature 控制**（`docs/design/HMCL-UI-TOKENS.md:122` 已记录） | ⚠️ 方案：数值单元格统一用 `--ds-font-mono`（Cascadia Mono/Consolas）字体族，视觉等价 |
| 深度自定义主题 CSS | HMCL 用 1,782 行 `root.css` 证明了深度（38 处 background-radius、56 处 font-size、11 处 dropshadow、5 个自定义 `-fx-skin`） | ✅ |
| 自定义控件 | `Control` + `Skin` / `-fx-skin`；HMCL `construct/` **62 个文件**（最大 `TwoLineListItem` 898 行）为参照 | ✅ |
| 自定义窗口（无边框 + 拖拽/缩放/贴边） | `StageStyle.UNDECORATED/TRANSPARENT` + 手写 hit-test；HMCL 的 `Decorator 1080 + MainWindowPane 349 + WindowBounds 252 + NativeWindowDecoration 193` 行可作**行为参考**（不抄代码） | ⚠️ 需实现，约 3–5 人日（§4.2 #33） |
| 虚拟列表（1,000 实例） | `ListView`/`TableView` 自带虚拟化，`setCellFactory` 自定义行 | ✅ |
| 2D 像素头像（8×8 皮肤 + 帽子层，最近邻） | `ImageView.setSmooth(false)` + 从 64×64 皮肤用 viewport 裁切；帽子层第二个 ImageView | ✅ 1:1 |
| 内联 SVG 图标（24 网格/1.5 描边） | `SVGPath` + `-fx-stroke/-fx-fill`；`icons.tsx` 的 path 数据可直接搬（§4.5） | ✅ |
| 富文本（关于/条款） | `TextFlow` / 多 Label 组合（我们的文案是段落+列表，无需 Markdown 渲染器） | ✅ |
| WebView 控件（如果以后要嵌网页） | JavaFX 21 的 WebView 内核较旧，缺 `color-mix`/`backdrop-filter` 等现代 CSS | ❌ 不依赖（方案 C 也因此不考虑 JavaFX WebView） |
| 视频壁纸（用户本地 mp4/webm） | JavaFX Media 支持 MP4/H.264/AAC 等，**不支持 WebM/VP9/Opus**（[OpenJFX 媒体格式调查](https://marc.info/?l=openjdk-openjfx-dev&m=165848551711536&q=raw)、[JavaFX Media 包文档](https://cr.openjdk.org/~almatvee/8091132/webrev.00/modules/media/src/main/java/javafx/scene/media/package.html.rhs.html)） | ⚠️ 限制为 mp4/h264，或在预览时提示转码（§4.4） |
| 主题包字体（woff2） | `Font.loadFont()` 只吃 **.ttf/.otf**，不吃 woff2 | ⚠️ 主题包字体的 woff2 需转换，或首版忽略该 capability（§4.4） |
| 主题包音效（.ogg） | JavaFX Media 无 Ogg Vorbis；需 `vorbisspi` 等 Java Sound SPI 依赖 | ⚠️ 首版禁用 sound capability，或在 P7 加 SPI（§4.4） |
| 可访问性 / UIA | JavaFX 有 accessibility 桥，但 Windows UIA 元素树与 WebView 差异大 | ⚠️ 现有 UIA 脚本需重写（§8.3 / 风险 R9） |

**结论**：我们的设计语言是「石墨仪器」——**平色 + 1px 刻线 + 4/8 圆角 + 8 级字号 + 3 档轻阴影**，这些 JavaFX 都能精确表达；真正的损失只有两项：**应用内 Acrylic 的模糊**（降级为半透明）和**网页级 HMR/Web 生态**（开发期体验）。用 HMCL 自身作存在性证明：一个 42,612 行 JavaFX UI（`hmcl_reference/HMCL/src/main/java/org/jackhuang/hmcl/ui`，205 文件）能达到被用户评价为「高端/舒适」的水准，且 **FXML 文件数 = 0**、主题系统 ≈3.7k 行纯 Java（`theme/` 目录 ThemePackManager 1456 + Themes 1075 + ThemeAppearance 336 + ThemePackManifest 304）。

### 2.5 旧设备兼容：Java 版本下限评估（21 → 17，不建议 11/8）

**Core 对 Java 21 的真实依赖（全仓库扫描，非抽样）**：

| Java 21 专属 API | 处数 | 位置 | 替换成本 |
| --- | ---: | --- | --- |
| `Thread.ofVirtual()`（20 处）/ `Executors.newVirtualThreadPerTaskExecutor()`（1 处） | 21 | `CoreServer:66,120`、`ResumableDownloader:112,271`、`MetaRace:103`、`SharedHttp:203`、`GameProcess:123,124,131`、`InstanceScanner:100`、`JavaDiscovery:411`、`AssetDownloader:448`、`ForgeInstaller:651,873`、`GitHubReleaseInstaller:646`、`CoreMain:180`、`AuthServiceImpl:418`、`CoreServiceImpl:854,1054`、`ContentHttp:29`、`AdoptiumClient:447`、`CoreSmokeClient:568` | 换成 `Executors.newCachedThreadPool(platformFactory)` 或普通 `new Thread(...)`；IO 阻塞型任务用缓存线程池语义等价（线程数受阻塞时长限制，但 Core 的最大并发由下载器 8 连接 / RPC 数约束）。≈3 人日含回归 |
| `Math.clamp` | 9 | `CurseForgeClient:178,217`、`ModrinthClient:137`、`ResumableDownloader:98,505`、`AssetDownloader:143`、`VanillaInstaller:682`、`JavaSuitability:129`、`GameProcess:346` | `Math.max(min, Math.min(max, v))`，机械 |
| `Thread.threadId()` | 1 | `CacheFiles:48` | `Thread.currentThread().getId()` |
| Java 21 其他 API（`List.getFirst/getLast`、`SequencedCollection`、`StringTemplate`、`Math.clamp` 之外的 21 新 API） | **0** | — | — |
| Java 17 及以下 API（records 141、sealed 1、text blocks 10 行、pattern instanceof 11、`Stream.toList` 28、`HexFormat` 12…） | — | — | Java 17 全部支持 |

**依赖侧字节码审计**（扫描 Gradle 缓存中 Core 运行时依赖的基础 class 版本）：gRPC 1.85 全家族 base = **Java 8**（major 52），protobuf-java 4.36 = Java 8，logback 1.5.18 base = **Java 11**（major 55；它带 `META-INF/versions/21` 的多版本类，Java 17 下按规范忽略），JUnit 5.11 = Java 8/9。**没有任何依赖要求 21。** 因此 `options.release = 17`（`build.gradle:7` `javaRelease = 21` 改一个数字）+ 上述 31 处替换即可；554 个测试就是回归门禁。

**为什么停在 17，不下探 11/8**：

| 降到 | 额外工作量 | 收益 |
| --- | --- | --- |
| 17 | ≈3–4 人日（31 处 + 全量回归） | JavaFX 21 LTS 要求 17；**JDK 17 有 32 位 Windows 构建**（[Adoptium 17 x32 可用](https://api.adoptium.net/v3/assets/latest/17/hotspot?os=windows&architecture=x32)，实测 17.0.17），JDK 21 x32 **不存在**；与 HMCL 完全对齐（`hmcl_reference/config/project.properties`: `minimumJavaVersion=17`） |
| 11 | 3–6 周（141 个 record → 类、text blocks、pattern instanceof、`Stream.toList`、`HexFormat`、`Files.readString` 等全部重写），且 JavaFX 21 不支持 11（要退 JavaFX 17 + 更老工具链） | 无（Java 11 设备并不比 17 多；老设备问题是「没 Java」而不是「Java 太低」，自包含运行时直接解决） |
| 8 | 不可能（records/sealed/var 全部崩，且 JavaFX 8 老到没有 Fluent 可实现的控件体系） | HMCL 的 8 只出现在 `HMCLBoot`（7 文件/353 行，引导器模块），主程序仍是 17 |

**结论：Java 版本下限 = 17**，作为决策建议 ①（§9）。注意即使最终决定保持 21（例如坚持虚拟线程），也只是放弃 32 位与更老设备、并让自包含运行时变成 JDK 21；对**其余**迁移工作量影响 ≈0（31 处替换不做即可）。

### 2.6 打包：jpackage vs 现有 NSIS vs HMCL 式（含实测体积）

**先纠正一个常见预设：HMCL 并不用 jpackage/jlink**。`hmcl_reference` 全仓库 `jpackage|jlink` 命中数 = **0**（附录 A-6）。HMCL 的做法是（`hmcl_reference/HMCL/build.gradle.kts`）：

1. `shadowJar` 打出唯一 jar（manifest 携带 `Add-Opens`、`Main-Class`）；
2. `makeExecutables` 把 jar **追加**到原生 stub 后面，得到自执行 `.exe`（Windows 用 HMCLauncher-rs，Linux 用 `HMCLauncher.sh`）；
3. `makeDeb`（buildSrc 自研 `CreateDeb`）生成 Debian 包；
4. 运行时若系统 Java 缺 JavaFX，`SelfDependencyPatcher` 从 Maven Central/腾讯云镜像下载 `javafx-base/graphics/controls`（SHA-1 校验，`openjfx-dependencies.json`）并重建 classpath；
5. Release 产物：**jar 11.12 MB / exe 11.55 MB / sh 11.12 MB / deb 10.50 MB**（HMCL v3.17.3，[GitHub Releases](https://github.com/HMCL-dev/HMCL/releases)）。

**对应的三种打包路线**：

| 路线 | 组成 | 体积（实测/估算） | 前置条件 | 适用 |
| --- | --- | --- | --- | --- |
| **① jpackage app-image + NSIS 外壳（推荐）** | jlink 最小运行时 + JavaFX 3 模块 + app jar | 运行时 **44.9 MB 实测**（`java.base+java.desktop+java.logging+jdk.unsupported`，strip-debug/zip-6）+ JavaFX win x64 **8.86 MB**（`javafx-base 0.72 + graphics 5.67 + controls 2.47`，Maven Central v21.0.6）+ 应用 ≈12–14 MB（Core 去掉 gRPC 依赖后 + UI）→ 解包 **≈66 MB**；安装包压缩后 **≈45–55 MB** | **无**（不要求 Java、不要求 WebView2） | 首发主推：Windows + Linux 旧设备 |
| ② HMCL 式「jar + stub + 运行时下载 JavaFX」 | 单 jar + 原生 stub；缺 FX 时下载 | **≈12–15 MB**（与 HMCL 11.1 MB 同量级；我们 Core 更大，去掉 gRPC 后 jar ≈13 MB） | 要求系统有 **Java 17**（缺 Java 时可下载，但工程量大） | 后续可选「轻量版」，用户已有 Java 时最省流量 |
| ③ jpackage 自带 JRE 但用 msi/exe 安装器 | 同 ①，但安装器用 WiX | 同 ① | Windows 需 WiX 工具链；安装器 UI 本地化弱于 NSIS | 不推荐（丢掉现有 NSIS 中文/中英文安装体验） |

**推荐 ①，并且沿用现有 NSIS 外壳而不是 jpackage 自带安装器**：现有 `scripts/build-release.ps1` 已实现 NSIS 当前用户安装、中英双语、便携 zip、SHA256、README；把「Tauri 产物」替换为「jpackage app-image 目录」即可复用整条发布体验，同时避免引入 WiX 与新的安装器语言支持问题。Linux 首发给 **tar.gz（解包即用）+ .deb**（deb 用 jpackage 的 `--type deb`，在 Linux 构建机上产出；Windows 侧只出 tar.gz，避免跨平台打包）。macOS 不在本轮（无 Apple 设备/签名），但 JavaFX 的 mac/mac-aarch64 classifier 已存在，后面补 dmg 是纯打包工作。

**与现状对比**：安装包 23.93 MB → ≈45–55 MB（+2 倍），换来「零 Java 前置 + 零 WebView2 前置 + Linux 可发行 + 32 位可行」。如果体积是硬约束，可后退到路线 ②（约 13–15 MB，但要求 Java 17）。这个取舍建议由 root 拍板（决策建议 ① 的附带项）。

### 2.7 开发效率：JavaFX 布局/调试/热重载

| 问题 | 结论 |
| --- | --- |
| **FXML 还是纯代码？** | **纯代码**。证据：HMCL `*.fxml` 数量 = 0（9 万行级 JavaFX 项目），全部程序化构建；我们的页面几乎全是动态列表/流式进度/条件块，FXML 的绑定与 `fx:id` 注入只增加间接层。Scene Builder 仅作为布局草稿可选。 |
| **编译/启动速度** | JavaFX 冷启动比 WebView 快（不用初始化 WebView2）；进程内直调后整个应用一个 JVM，开发时 `gradlew :app:run` 一轮 ≈3–6s（增量编译 + 启动），比现在 `vite dev + tauri dev`（首次编译 Rust 很慢、之后 HMR 快）在**首次**更快、**迭代**更慢。 |
| **热重载** | 无 HMR，但有三个补偿：① **CSS 热重载**——`WatchService` 监听 `app/src/main/resources/theme/*.css`，变更后 `Scene.getStylesheets().setAll(...)`，改颜色/间距/圆角**无需重启**（覆盖我们 80% 的视觉迭代）；② **页面预览器**（`UiGallery`）——每个页面/组件状态一个条目，`--page=gallery#card` 直达，MockBackend 供数据；③ 整页重启仅 1–2s（进程内、无 WebView、无 Core spawn），可接受。 |
| **调试** | IntelliJ IDEA 直接断点（能找到 Core 下载器/解析器里），这是相对现在「Rust↔gRPC↔Java」的最大调试收益；场景图检查用自研 debug overlay（`-Ddendrite.fx.debug=1` 打印节点树 + 高亮 bounds）或第三方 ScenicView（版本兼容性需实测，不作为必需）。 |
| **UI 测试** | TestFX + JUnit5 + Monocle（headless）直接跑在 Gradle 里，可与 Core 测试同一条 `:app:test` 命令；见 §8.2。 |
| **团队学习成本** | JavaFX 布局（`VBox/HBox/BorderPane/StackPane/FlowPane/TilePane`）+ CSS 子集 ≈ 1 周上手；真正需要经验的是自定义控件/Skin 与虚拟列表性能，集中在 UI Kit（P2）阶段由 1 人先打通再并行。 |

### 2.8 推荐结论

> **方案 A（A1：JavaFX 单体 + 进程内直调现有 Core 服务实现）**，配 **Java 17 下限**、**JavaFX 21.0.13.1 LTS + 纯代码布局**、**jpackage app-image + 现有 NSIS/Linux 包外壳**、**保留 proto/gRPC 代码作为 headless 调试入口**。
>
> **方案 B 的定位**：不作为目标，但把 `LauncherBackend` 接口留成可插拔（`InProcessBackend` + 可选 `GrpcBackend`），让「进程隔离」从架构决定降级为一个 3–5 人日的开关，同时让过渡期 React 版继续走 gRPC。
>
> **方案 C 否决**：JCEF 会让我们继续背 WebView/Chromium 的系统依赖与体积（与旧设备/Linux 发行目标冲突），且 JavaFX WebView 内核太旧、不支持我们大量使用的现代 CSS（`color-mix`/`backdrop-filter` 等），不是可行替代。

---

## 3. 迁移路径（分阶段，每阶段可运行）

### 3.1 总体原则

1. **每阶段结束都有一个能双击启动、能走通若干真实功能的产物**（不是「编译通过」）；
2. **Core 的 554 个测试每个阶段都必须全绿**（P0 降 17 后立刻跑）；
3. React 版在同一条 `main` 上继续可用（只修阻断问题），JavaFX 版在 `feat/javafx` 长分支；
4. 阶段顺序按「风险先行」：先把最不确定的三件事（进程内直调、JavaFX 观感/标题栏、Java 17 降级）放在 P0–P2，避免后面才发现方向错误；
5. 每个阶段有**可执行的验收命令/截图**（§8.7），不做口头验收。

### 3.2 阶段表（人日为估算，含自测；详见 §6）

| 阶段 | 主题 | 产出（可运行） | 验收（摘要） | 人日 | 依赖 | 可并行 |
| --- | --- | ---: | --- | ---: | --- | --- |
| **P0** | 工程骨架 + 进程内直调 + Java 17 | Gradle 新增 `app` 模块；`CoreRuntime` 抽取；`LauncherBackend`+`LocalStreamObserver`；`CoreMain --headless` 保留；`javaRelease=17`（31 处替换）；窗口能开，显示「系统信息 + Java 运行时列表」两个真实页面片段 | `:core:build` **554 全绿**（Java 17）；`:app:run` 能启动并调通 3 个真实 Core 接口；`CoreSmokeClient` 仍能走 gRPC | 6 | — | 2 人 |
| **P1** | 设计系统地基（令牌 + UI Kit + i18n） | `tokens.css → tokens.generated.css + Tokens.java` 生成器；JavaFX 基础 CSS（base/components/layout）；`PageShell/SectionHeader/Card/EmptyState/LoadingState/ErrorState/Button/TextField/Select/Switch/Segmented/Tabs/Dialog/Drawer/Snackbar/Progress/Skeleton/ListRow/Icon`；`Messages_zh_CN/en.properties`（1,457×2）；`UiGallery` | 1080×700 与 960×620 画廊截图；JavaFX CSS 解析 0 warning；令牌断言（颜色/圆角/间距/字号）全过；中英切换即时生效 | 10 | P0 | 2–3 人 |
| **P2** | 外壳/导航/标题栏/路由 | 无边框窗口（拖拽/缩放/最大化/贴边/DPI）；40px 标题栏（页面名 + Core 状态 + 窗口按钮）；216/64 侧栏（账户卡槽位 + 主页/实例/下载/设置）；路由 + 深链（`--page=settings&anchor=java`）+ 设置锚点跳转；页面转场动效 | 9 个路由逐个可达；960×620 折叠态正常；窗口拖拽/缩放/最大化正确；标题栏无账户胶囊；截图对比 React 版骨架 | 8 | P1 | 1–2 人 |
| **P3** | 账户 | 账户列表（离线/微软/外置认证）；微软登录向导（设备码大字 + 两种流程，真实 Core 调用）；2D 平面头像（8×8+帽子层，像素化）；侧栏账户卡 + 右键切换；登录失败/未配置文案 | 真实/模拟 MSA 流程走通；头像渲染与 React 版逐像素对照；账户增删改查与 Core 数据一致 | 7 | P2 | 可与 P4/P5 并行 |
| **P4** | 主页 + 实例 | 主页（当前实例卡 + 大启动按钮 + 右键菜单 + 最近游玩行内动作 + 启动失败提示条 + 控制台窗口）；实例页（游戏目录列 + 虚拟化列表 + 行内操作 + 单选当前 + 空态 + 识别问题抽屉 + 登录缺失标记 + 抽屉编辑 + 删除/克隆/转为独立实例 + 模组检查/导出整合包） | 真机：启动 26.4 进主菜单；1,000 条列表滚动 ≥55 FPS；扫描问题抽屉与真实目录一致；`verify-instance-scan` 等价的 JavaFX 断言通过 | 13 | P2 | 与 P3/P5 并行 |
| **P5** | 下载 + 安装 | 下载页 4 页签（游戏/模组/整合包/资源包）+ 版本列表 + 加载器卡片 + 就地安装 + 流式进度（4px 条 + 等宽百分比 + 剩余时间 + 当前文件）+ 缓存标识/刷新 + 分级加载 + 失败三动作 + 已安装行启动 | 真机：安装 26.4 原版 + Fabric 1.20.1 各一次；进度不冻界面；错误态可操作；版本数 103/929 对齐 | 13 | P2 | 与 P3/P4 并行 |
| **P6** | 设置 + Java + 系统页 | 设置单页 6 锚点（外观/启动/下载与网络/账户/Java/关于）；Java 管理（默认 Java 下拉 + 已安装折叠 + 自动选择 + 下载抽屉）；崩溃诊断页；退出排查面板；条款门；关于/许可；首次引导 3 步 | 设置 6 锚点深链正确；Java 下载/删除/切换真机通过；崩溃/退出面板数据与 Core 一致；引导可重放 | 12 | P2 | 与 P3/P4/P5 并行 |
| **P7** | 外观系统（主题包/字体/背景/动效/品牌） | `appearance.json` 存储 + 迁移；OKLCH 强调色引擎；内置 4 主题包；`.dendrite-theme` 导入/导出/校验（与 React 版同一批 fixture 互认）；系统字体选择；内置壁纸（原 CSS/SVG 渐变 → JavaFX 绘制）；自定义图片/视频背景；动效三档 + reduced-motion；品牌信号/彩蛋/Logo 母题 | 主题包双向兼容测试（同一 zip 两版本都能导入/导出）；深/浅 + 强调色组合截图；动效档位生效 | 8 | P1/P6 | 独立 |
| **P8** | 测试迁移 + 收口 | JavaFX 断言套件（101 case → ≥200 条，目标 ≥200/207）；截图 golden 对比；`MockBackend`（含 12 类页面状态）；3 个真机脚本重写；性能基线（启动/内存/滚动/流式事件）；评审 + 视觉打磨 | §8 全部门禁通过；断言等价率 ≥97% 且有例外清单；golden 100% 通过 | 13 | P0–P7 | 从 P0 起持续 |
| **P9** | 打包与发行 | `:app:jpackage`（app-image）+ NSIS 外壳 + portable zip + Linux tar.gz/deb；版本号两端同源；`build-release.ps1` 重写；升级/卸载验证；发布 `2.0.0-jfx.N`；文档改写 | 干净 Win10（无 Java/无 WebView2）与 Ubuntu 22.04 VM 安装、启动、卸载；体积/启动达标；`SHA256SUMS.txt` | 8 | P2 起可并行，P8 后收口 | 从 P2 起并行 |
| | **合计** | | | **98** | + 20% 缓冲 ≈ **118** | |

### 3.3 架构落位（P0/P1 完成后的目标形态）

```text
dendrite-launcher/
├─ build.gradle                 # javaRelease = 17（原 21）
├─ settings.gradle              # include 'core', 'app'（'ui' 保留到 GA 后删除）
├─ core/                        # 原样 + 抽出 CoreRuntime（新增 core/.../runtime/CoreRuntime.java）
│   ├─ CoreMain                  # 退化为 headless 入口（--headless 默认，保留握手/stdout）
│   └─ grpc/*ServiceImpl         # 保留；被 app 进程内直接调用（A1）
├─ app/                         # 新增：JavaFX UI
│   ├─ build.gradle             # javafx-base/graphics/controls 21.0.13.1 + :core + 测试依赖
│   └─ src/main/java/org/dendrite/app/
│       ├─ LauncherApp           # Application；解析 --page；装配 CoreRuntime
│       ├─ backend/             # LauncherBackend + InProcessBackend + LocalStreamObserver + MockBackend
│       ├─ model/               # proto → UI record 映射
│       ├─ ui/                  # kit/ 页面骨架；widget/ 自定义控件；shell/ 标题栏+侧栏
│       ├─ pages/               # home/instances/download/install/settings/accounts/crash/...
│       ├─ theme/               # Tokens.java + ThemeEngine + 主题包 + 字体/背景
│       ├─ i18n/                # I18n 可观察 Locale + t()
│       └─ motion/              # 动效
│   └─ src/main/resources/{theme,i18n,assets,icons}
├─ proto/                       # 保留（进程内模型 + headless/自动化）
├─ ui/ + ui/src-tauri/          # 过渡期保留（React 抢救版）；GA 后归档删除
├─ scripts/                     # ui-check 退役；build-release 重写；verify-* 重写
└─ docs/                        # 本文件 + ARCHITECTURE/PROTOCOL/RELEASE/DEVELOPMENT 改写
```

`LauncherBackend` 的接口按「页面需要什么」定义（不是按 proto 服务 1:1）：

```java
interface LauncherBackend {
    CoreStatus status();
    List<JavaRuntimeInfo> javaRuntimes();
    List<InstanceInfo> listInstances();                       // 含扫描问题摘要
    List<ScanProblem> listInstanceScanIssues();
    InstallHandle installGame(InstallGameSpec spec, Consumer<InstallProgress> sink); // 返回可取消句柄
    LaunchHandle launchGame(String instanceId, Consumer<LaunchEvent> sink);
    ...
}
```

`InProcessBackend` 内部：`LocalStreamObserver<T>` + `Platform.runLater` 合并（安装进度按 50–100ms 节流，避免刷爆 FX 线程）+ 所有调用在 `ExecutorService`（P0 用线程池；若 Java 17 不变为虚拟线程则语义一致）。这层大约 1,500 行，是**唯一需要「翻译」proto 的地方**。

### 3.4 并行泳道与时间线（3 人配置）

```text
周   1  2  3  4  5  6  7  8  9 10 11 12
P0  ██
P1   ████
P2      ████
P3         ████████  (账户)            ┐
P4         ███████████████ (主页+实例)  ├─ 三条 UI 泳道并行
P5         ███████████████ (下载+安装)  │
P6            ██████████████ (设置+系统)┘
P7                        ████████ (外观)
P8  ██████████████████████████████████ (测试基础设施 + 每阶段回归)
P9         █████████████████████████ (打包，P2 后即可并行)
```

- **A 泳道（1 人，UI 地基/外观）**：P1 → P2 → P7 → 视觉打磨；
- **B 泳道（1–2 人，页面）**：P0 backend → P4 → P5 → P6（也可切分给两人并行 P4/P5/P6，需 P2 先完成 UI Kit 稳定）；
- **C 泳道（1 人，测试/打包）**：P0 TestFX 骨架 → P8 → P9。
- 2 人配置（1 UI + 1 backend/test）时，UI 页面顺序做（P3→P4→P5→P6），日历约 **13–16 周**；3 人约 **9–12 周**。

### 3.5 里程碑版本号

| 里程碑 | 版本 | 内容 | 用户可用性 |
| --- | --- | --- | --- |
| M0 | `2.0.0-jfx.0`（内部） | P0–P2 | 开发者：能开窗、走路由、看设计系统画廊 |
| M1 Alpha | `2.0.0-jfx.1` | P0–P5 | 玩家：能装游戏、启动、管理实例、账户（无设置/主题包） |
| M2 Beta | `2.0.0-jfx.2` | P0–P7 | 功能齐（缺打磨/部分系统页） |
| M3 Parity | `2.0.0-jfx.3` | P8 | 断言等价、截图通过、真机矩阵通过 |
| GA | `2.0.0` | P9 | 双平台发行；React 版转入维护/归档 |

---

## 4. 资产处置

### 4.1 设计令牌 `tokens.css` → JavaFX CSS

**做法**：`ui/src/styles/tokens.css`（246 行，约 110 个 token，唯一视觉真相）保持不动，新增一个 **Gradle 生成器任务** `:app:generateTokens`（约 250 行 Java）：

```text
tokens.css ──(解析 --ds-* + 展开 var()/calc(默认 1)/color-mix(OKLab 预计算))──►
   ├─ app/build/generated/theme/tokens.css   # JavaFX：.root { -ds-canvas: #141414; ... }
   └─ app/build/generated/.../Tokens.java    # 常量：SPACE_1=4, RADIUS_CARD=8, DUR_FAST=150, ...
```

**映射规则表**：

| tokens.css 类别 | JavaFX 落地 | 备注 |
| --- | --- | --- |
| 颜色（深 `:root` / 浅 `:root[data-scheme=light]`） | looked-up colors：`-ds-canvas`、`-ds-text`…；深浅切换 = 换一份 stylesheet（先 `tokens-dark.css` 再 `tokens-light.css`）或 data-URI 生成 | 运行时个性化（强调色/主题包）就是生成一份覆盖 stylesheet 追加到 `Scene.getStylesheets()` |
| `--ds-space-*`（4…56） | `Tokens.SPACE_*` Java 常量 + 布局 `setPadding/setSpacing`；CSS 里直接用 `-fx-padding: 16` | JavaFX CSS 无长度变量 |
| `--ds-text-*`（11/12/13/14/15/16/20/26）+ 字重/行距 | `-fx-font-size`/`-fx-font-weight`；行距用 Label 的 `-fx-line-spacing` 或 `TextFlow` | 8 级阶梯不变 |
| `--ds-radius-sm/control/card/overlay`（4/4/8/8） | `-fx-background-radius`/`-fx-border-radius` | 1:1 |
| `--ds-elevation-0..3` | `-fx-effect: dropshadow(gaussian, rgba(…), blur, spread, x, y)`；e0 = 不设 effect | 我们的 3 档都是单层 |
| `--ds-dur-fast/base/slow/exit` + `--ds-ease-*` | `Timeline` 的 `Duration` + `Interpolator.SPLINE(x1,y1,x2,y2)`（与 cubic-bezier 同参） | 无 CSS transition |
| `--ds-motion`（reduced-motion 归零） | `MotionSettings` 读取系统动画开关（Windows `SystemParametersInfo(SPI_GETCLIENTAREAANIMATION)`，JNA）+ 应用设置 | 无 `prefers-reduced-motion` |
| `--ds-font-ui/mono` | `-fx-font-family`；UI 默认 `"Microsoft YaHei UI", "Segoe UI", ...`；数值单元格用 mono（替代 `tabular-nums`） | 见 R2 |
| `--ds-scrim`（.55） | `Region` 覆盖层 `background-color: rgba(0,0,0,0.55)` | 1:1 |
| `--ds-z-*` | 节点顺序/`StackPane` 层叠 | 无 z-index |
| `color-mix()` 51 处（多数在 components/pages） | 生成器预计算为静态 hex（同 OKLab 公式），运行时 accent 相关的少数由 `ThemeEngine` 重算 | 视觉等价 |

**不支持项清单**（写进 `DESIGN.md` 给后续 UI 任务）：`backdrop-filter`（应用内 blur 不支持，窗口级另做）、`@keyframes/transition`、`color-mix` 运行时、`min()/max()/clamp()`、`tabular-nums`、`color-mix` + `var()` 动态组合。

### 4.2 React 组件 → JavaFX 控件映射（≥15，实际列出 31 个）

| # | 现有组件（文件） | 规格要点 | JavaFX 实现 | 备注 |
| ---: | --- | --- | --- | --- |
| 1 | `PageShell`（design/PageShell.tsx） | h1 24/600 + 工具栏 + 内容 max 1120 + gutter 24 | `PageShell extends VBox`（`header` HBox + `ScrollPane(content)`），style class `.page-shell` | 页面统一骨架 |
| 2 | `SectionHeader` | 16/600 + 计数 + 动作 | `HBox` + `.section-header` | |
| 3 | `Card` | `layer-1` + 1px 描边 + radius 8 + padding 16 + e1 | `VBox` + `.card`（`-fx-background-color: -ds-layer-1; -fx-background-radius: 8; -fx-border-width: 1`） | 卡内禁止再套卡 |
| 4 | `Button`（6 variant） | filled/tonal/outlined/text/danger/success；高 32 | `Button` + `.btn-filled/.btn-tonal/...` | 图标按钮走 #8 |
| 5 | `IconButton` | 32×32，图标 16 | `Button` + `-fx-padding: 0` + `SVGPath` graphic | |
| 6 | `TextField` | 标签 12/500 + 控件 + 帮助 12/muted | `VBox(Label, TextField, Label)` 或自定义 `FormField` | |
| 7 | `Select` | 原生 select 换皮 | `ComboBox<T>` + `setCellFactory`/`setButtonCell` | HMCL 也是 ComboBox/Skin |
| 8 | `Switch` | 36×20 圆角开关 | `ToggleButton` + `.switch`（thumb 用 `-fx-shape` 或两节点动画） | |
| 9 | `Slider` | 内存/并发设置 | `Slider` + `.slider` CSS | |
| 10 | `Segmented` | 互斥分段（语言/主题） | `ToggleGroup` + `HBox(ToggleButton)` + `.segmented` | |
| 11 | `Tabs` | 下载页 4 页签 | `ToggleGroup` + `StackPane` 内容区（不用 `TabPane`，样式不可控） | HMCL `TabHeader` 同思路 |
| 12 | `Dialog`（DialogProvider） | radius 10、e3、遮罩 .55、主/次按钮 | `StackPane` 覆盖层（scrim + 对话框卡）+ `ScaleTransition/FadeTransition` | 保持单 Stage，避免多窗口焦点问题 |
| 13 | 抽屉（实例详情） | 右侧滑入 + e2 | `StackPane` + `TranslateTransition`（200ms） | |
| 14 | `Snackbar` | 底部提示 | 覆盖层 `HBox` + `PauseTransition` | |
| 15 | `ProgressBar` + 流式进度 | 4px 高 + 等宽百分比 + 剩余时间 | `ProgressBar` + `Label(.tabular)`；事件节流后 `Platform.runLater` | |
| 16 | `Skeleton` | 骨架脉冲 | `Region` + `FadeTransition`（indefinite） | |
| 17 | `EmptyState` | 48 图标 + 标题 + 说明 + 主操作 | `VBox` + `.empty-state` | |
| 18 | `ErrorState` | 左 2px danger 条 + 原因 + 动作 | `HBox(Region(width 2), VBox)` | |
| 19 | `LoadingState` | 骨架行 ×N | `VBox` of `Region` | |
| 20 | `ListRow` / 实例行 / 版本行 | 行高 48/52、前导图标 32、标题 15/500、副题 12、右侧动作 16–20 | `ListCell` 自定义（`ListView` 虚拟化）；表格式用 `TableView` 或 ListCell 三列布局 | 1,000 条性能点 |
| 21 | `InstanceMark` | 草方块/加载器色块/自定义图标 | `StackPane`：`ImageView`（`setSmooth(false)`）或 `Region` 色块 + 首字母 Label | 图标来源 Core 已给 |
| 22 | `VersionMark` / `LoaderMark` | 版本类型 chip、加载器 monogram/色 | `Label` + `.chip` 背景色（从 Core tone 映射） | |
| 23 | `AccountAvatar` / `PlayerHead` / `SteveAvatar` | 2D 平面头像 40/32、帽子层、离线点、登录环 | `StackPane`：两层 `ImageView`（皮肤 64×64 裁 8×8 viewport，最近邻）+ 状态点 `Circle` | 像素化 = `setSmooth(false)` |
| 24 | `Icon`（icons.tsx，50+ 图标，24 网格/1.5 描边/currentColor） | 14/16/20/24 | `SVGPath` 工厂 `Icons.of(name,size)`：path 数据表由脚本从 `icons.tsx` 导出；描边 = `-fx-stroke: -ds-text-secondary` | 尺寸阶梯断言保留 |
| 25 | 右键菜单（账户切换/实例菜单） | 弹出层 | `ContextMenu`/`MenuItem`（可用 `CustomMenuItem` 保持样式） | |
| 26 | `Tooltip` | 帮助文字 | `Tooltip`（`setShowDelay`） | |
| 27 | 文件/目录选择（Rust `pick_file/pick_folder`） | 原生对话框 | `FileChooser` / `DirectoryChooser` | 替代 Rust |
| 28 | 自定义标题栏 + 侧栏（App.tsx） | 40px 可拖拽 + 216/64 侧栏 + 窗口按钮 | `StageStyle.UNDECORATED` + `HBox` 标题栏（`setOnMousePressed/Dragged`）+ `ResizeHelper`（8 方向）+ 最大化/贴边处理；**行为参考** HMCL `Decorator/WindowBounds` | 3–5 人日，见 R3 |
| 29 | `motion/*`（页面转场/presence/品牌信号/彩蛋） | 150/200/250ms | `FadeTransition/TranslateTransition/ParallelTransition/SequentialTransition`；`DendriteSignal` 用 `AnimationTimer` + `Canvas`（330 行 TS → ≈400 行 Java） | |
| 30 | `onboarding/*` | 3 步引导 + 条款滚动解锁 | `StackPane` 步骤切换 + `ScrollPane` 触底检测（`vvalue` 监听） | |
| 31 | 深链/路由（`nav.ts`） | `?page=`/`anchor=` | 启动参数 `--page=settings --anchor=java` + 页面内 `Navigator` | 兼容旧书签 |

### 4.3 i18n：1,457 key × 2 → Java `ResourceBundle`

| 项 | 现状（`ui/src/i18n/`） | JavaFX 目标 |
| --- | --- | --- |
| 载体 | `zh-CN.ts` / `en-US.ts`（各 1,519 行，**1,457 叶子 key**） | `Messages_zh_CN.properties` / `Messages.properties`（UTF-8；JDK 9+ `PropertyResourceBundle` 默认 UTF-8） |
| 类型安全 | `types.ts` + `MessageKey` 联合类型（编译期 key 校验） | 生成 `MessageKeys.java` 常量 + 单测断言「两侧 key 集合相等」「EN 无 CJK 残留」（把 ui-check 的两条断言原样搬过来） |
| 插值 | `{name}`（`index.tsx` 的 `interpolate`，≈15 行） | 直译同名函数；不用 `MessageFormat`（`{}` 语法冲突） |
| 复数 | 显式 key（`…one` / `…many`），不做 ICU | 原样保留 |
| 数字/日期 | `Intl.NumberFormat` / `DateTimeFormat` | `NumberFormat` / `DateTimeFormatter`（Locale 驱动；等宽显示走 mono 字体） |
| 语言切换 | `I18nProvider` 状态 + 全站重渲染 | `ObjectProperty<Locale>` + `StringBinding`（`Bindings.createStringBinding(() -> t(key), i18n.localeProperty())`）；切换即时生效不重启 |
| 默认语言 | 跟随系统 + 用户偏好 | 同一逻辑；偏好存 `appearance.json`/`settings.json` |
| 迁移方式 | — | 一次性 Node 脚本从 TS 导出 properties（保留分组注释）；之后由 CI 校验 key 齐平 |

### 4.4 主题包 `.dendrite-theme`

现状：格式 = zip + `theme.json` 清单 + 资源（png/jpg/jpeg/webp/svg/woff2/ogg），上限 20 MB、单图 ≤8192、变量白名单（`themes/manifest.ts` 的 `THEME_VAR_WHITELIST`），Rust 侧做解压/路径穿越/CRC/图片尺寸校验（`ui/src-tauri/src/lib.rs` §外观资源包，3052 行起，≈1,600 行）。

JavaFX 侧移植：`java.util.zip`（CRC 自带）+ `ImageIO`（尺寸校验）+ 同一份白名单（Java 常量）+ 同一批测试 fixture（在 P7 用 React 版导出的包做互认测试）。**需要明确的格式能力变化**：

| capability/资源 | React 版 | JavaFX 版 | 处理 |
| --- | --- | --- | --- |
| 颜色/长度变量覆盖 | ✅ | ✅（生成/追加 stylesheet） | 保留 |
| `background-image` | ✅ png/jpg/webp/svg | ✅ png/jpg（`Image`）；**webp 需插件/ImageIO 扩展**；svg 需转 PNG 或 `SVGPath` 渲染 | 首版：png/jpg 保证，webp/svg 记入「兼容性提示」 |
| `font`（woff2） | ✅ | ❌ `Font.loadFont` 只吃 ttf/otf | 首版忽略该 capability + 明确提示；或要求包内提供 ttf（后续） |
| `sound`（ogg） | ✅ | ❌ JavaFX Media 无 Ogg | 首版禁用该 capability；后续加 `vorbisspi`（Java Sound SPI）依赖再开 |
| 自定义视频壁纸 | ✅（`<video>`，webm 也行） | ⚠️ 只支持 mp4/H.264/AAC | 选择文件时校验扩展名/编码并提示 |
| 内置 6 张壁纸（纯 CSS/SVG 生成） | ✅ | ✅ 用 JavaFX `LinearGradient/RadialGradient` + `Canvas` 画等效 | 需视觉对照调参（约 2 人日，在 P7） |

### 4.5 图标 / 品牌 / 皮肤

- **50+ 内联 SVG 图标**：path 数据从 `ui/src/icons.tsx`（264 行）导出成 Java `Map<String,String>`（一次性脚本或手搬），运行时 `SVGPath`；描边 1.5、24 网格、尺寸 14/16/20/24 的规格与断言不变。
- **品牌标记**（`assets/brand/*.svg`）：官方矢量 → JavaFX `SVGPath` 或预渲染 PNG@2x（启动画面/关于页）。
- **实例图标 12 个 PNG**（`assets/instance-icons/*.png`）：直接复用（`ImageView`）；`LICENSE.txt` 必须随包分发。原版草方块逻辑在 Core 的 iconSource 里，UI 只负责呈现。
- **Steve 皮肤/玩家头像**：皮肤 PNG 由 Core 下载/缓存；JavaFX 裁 8×8 头部 + 帽子层，`setSmooth(false)` 实现像素化。
- **许可文本**（`assets/licenses/AGPL-3.0.txt`）：随包分发 + 关于页展示。

### 4.6 动效 / 彩蛋 / 品牌母题

`motion/` 808 行（页面转场 47、presence 141、动效设置 167、进度信号 92、品牌信号 330）+ 彩蛋 210 行 + Logo 母题 176 行。全部按「参数不变、实现换 JavaFX」处理：时长 150/200/250/100ms、曲线 `Interpolator.SPLINE`、`AnimationTimer` 驱动 Canvas 类效果；`prefers-reduced-motion` → `MotionSettings`（P7）。

### 4.7 测试与开发态资产

| 资产 | 处理 |
| --- | --- |
| `dev-browser.ts` 2,119 行（12 类页面状态的 mock 数据 + 假延迟/错误注入） | 移植为 Java `MockBackend`（实现 `LauncherBackend`），供 `UiGallery`、截图测试、断网演示；数据可先用 JSON fixture 导出，减少手抄 |
| `ui-check.mjs` 5,716 行 / 101 case / 207 断言 | 逐 case 分类移植（附录 C），可机械移植 ≈150，需重写 ≈50，转截图/手工 ≈7 |
| `scripts/screenshot.mjs`、`serve-dist.mjs` | 退役（截图改 JavaFX snapshot） |
| `scripts/verify-download-cache.ps1` / `verify-instance-scan.ps1` / `verify-ms-login.ps1` / `check-keyboard-uia.ps1` | 前三个是「对 exe 做 UIA+鼠标」的真机脚本 → JavaFX 版替换为 TestFX E2E + 保留手动验收清单；InstanceScan 的 Java fixture 探针在 Core 侧，保留 |
| `docs/design/after/**` 截图基线 | 保留作为视觉对照；JavaFX 版新截图放 `docs/design/after/javafx/` |

### 4.8 资产处置总表

| 处置 | 内容 | 规模 |
| --- | --- | --- |
| **原样保留** | Core Java 代码/测试、proto、设计文档、实例图标/皮肤/许可 PNG、版本号机制 | Core 28k 行 + 测试 11k 行 |
| **数据移植** | tokens.css、i18n 1,457 key、icons path、主题包格式、mock 数据 | ≈110 token、2×1,457 key、50+ path、2,119 行 mock |
| **重写** | 12 个页面、31 类组件、壳/标题栏、theme.tsx 引擎、Rust 主题包 IO、系统集成 | ≈18k 行 TS/TSX + 8.6k CSS → ≈20k 行 Java |
| **退役/删除** | `ui/src-tauri/**`（6,069 行 Rust）、`ui/**`（GA 后）、`ui-check.mjs`、headless 截图脚本 | 归档到 tag/分支 |

---

## 5. 风险与难点

### 5.1 风险总表

| 编号 | 风险 | 概率 | 影响 | 缓解 | 验证 |
| --- | --- | --- | --- | --- | --- |
| **R1** | **材质（Mica/Acrylic）与 CSS blur 无法在 JavaFX 场景图内复现**，观感掉档 | 高 | 中 | 窗口级用 JNA `DwmSetWindowAttribute`（Win11 22H2+）启用系统 Mica；应用内浮层退化为 88–92% 半透明 + 描边（我们已有 `@supports not` 降级路径）；`DESIGN.md` 更新材质规范；把「性能模式/无 Acrylic」作为一等选项 | 深/浅 × 有无壁纸截图对照；视觉评审 |
| **R2** | **中文字体小字号渲染质量**（JavaFX 灰度/亚像素差异，12px 中文可能发糊） | 中 | 中 | P1 就做字号/字重/`-Dprism.lcdtext` 实测对比（OpenJFX 社区也在讨论 HiDPI 下 CJK 亚像素问题，见[邮件列表](https://mail.openjdk.org/archives/list/openjfx-dev@openjdk.org/message/2DRS7WT2XUTSUJ4MOUOEDZ7GJYQLVVAP/)）；必要时 12→13、列表标题 15/500；字体栈显式指定雅黑 | 1080×700/960×620 在 100%/125%/150% 缩放下截图对照 |
| **R3** | **无边框窗口**拖拽/缩放/最大化/贴边/多屏 DPI 行为回归 | 中 | 高（用户第一眼） | 参考 HMCL `Decorator/WindowBounds` 行为；用 `StageStyle.DECORATED` 作兜底方案（观感差但稳）；P2 专项测试 | 真机手工矩阵 + 自动化窗口属性断言 |
| **R4** | **无 HMR**，视觉迭代变慢，拖长 UI 阶段 | 高 | 中 | CSS 热重载 + `UiGallery` 预览器 + 1–2s 重启；UI Kit 先稳定再并行；把「调样式」集中到 P1/P7 | 迭代耗时记录；团队反馈 |
| **R5** | **单进程失去崩溃隔离**：Core 里 OOM/原生库崩溃会带崩 UI | 低 | 高 | ① 游戏始终是子进程（不变）；② 启动前自检（现有能力）阻止坏环境；③ `FatalErrorHandler` + JVM 崩溃日志落盘 + 下次启动提示；④ 保留 `LauncherBackend`，必要时切 `GrpcBackend`（3–5 人日） | 故障注入测试（内存不足/异常） |
| **R6** | **Java 17 降级**引入行为差异（虚拟线程 → 线程池的阻塞/取消/超时语义） | 中 | 中 | 逐处替换 + 回归 554 测试 + 下载/安装真机压测；线程池命名/上限显式配置 | 安装 26.4/Fabric 真机 + 下载缓存脚本 |
| **R7** | **主题包能力缩水**（woff2/ogg/webm/表格数字）引发用户投诉 | 中 | 中 | 首版在 UI 上明确标注不支持项；格式保持兼容（不破坏 React 版）；后续加 Java Sound SPI/格式转换 | 主题包 fixture 双向测试 |
| **R8** | **打包链路**（jpackage/NSIS/Linux）在新机器上踩坑；体积 2 倍 | 中 | 中 | P2 就搭最小打包流水线；体积写进发布说明；保留轻量版路线 ② | 干净 VM 安装/卸载 |
| **R9** | **可访问性/UIA 测试资产失效** | 中 | 低 | JavaFX `AccessibleRole`/`setAccessibleText` 补齐；UIA 脚本替换为 TestFX（不依赖 UIA 树）；键盘导航专门用例 | 键盘全流程测试 |
| **R10** | **UI 实现与 React 版视觉不一致**（像素级偏差累积） | 高 | 中 | `DESIGN.md` + 每页「React 截图 vs JavaFX 截图」并排评审；golden 基线；P8 专门打磨轮 | §8.2 golden |
| **R11** | **测试迁移低估**（207 断言里有依赖 WebView 特性的断言） | 中 | 中 | 附录 C 先分类再动手；P0 就搭 TestFX 骨架验证可行性；早发现早重写 | 每阶段断言通过数曲线 |
| **R12** | **团队 JavaFX 经验不足**，前两个阶段超期 | 中 | 高 | 1 周 spikes（标题栏/虚拟列表/主题 CSS/截图）；HMCL 作为行为参考；UI Kit 由 1 人先做，不并行铺页面 | P2 里程碑 go/no-go |
| **R13** | **许可边界**：本仓库 AGPL-3.0，HMCL GPL-3.0-or-later；恢复旧 `launcher/`（HMCL 派生）或抄 HMCL 代码会引入许可问题 | 低 | 高 | 坚持「只参考架构/数值/交互，不复制代码与资源」；旧 `launcher/` 只从 git 历史读 → 重写；新增文件头注明来源与许可；发布前做一次许可清单 | 许可清单评审 |
| **R14** | **过渡期双版本数据/行为分叉**：外观存 localStorage（React）vs JSON（JavaFX） | 中 | 低 | 外观用新 JSON；主题包同格式；Core 数据不变；两版本不同时运行（DataRoot 锁） | 数据兼容测试（§7.3） |
| **R15** | **32 位 Windows 需要 JavaFX 20 win-x86**（最后支持的 x86 版本），超出 JavaFX 21 LTS 组合 | 中 | 低 | 作为 P9 可选分支单独评估（JDK 17 x32 + FX 20.0.2 win-x86）；不进首版主路径 | 真机 32 位 VM |
| **R16** | **jpackage 应用镜像中的中文路径/`Program Files` 权限**问题 | 低 | 中 | 沿用当前用户安装目录（NSIS）；app-image 放 `%LOCALAPPDATA%`；路径含空格/中文专门测试 | VM 中文用户名测试 |

### 5.2 重点展开

**R1（材质）**：这是唯一「做不到」的项，必须在方案里提前认账。当前 `components.css` 用 `backdrop-filter` 24 处（窗口 Mica、首层卡片、Acrylic 浮层、抽屉/菜单）。JavaFX 的 `Scene` 没有「取背景再模糊」的能力，正确做法是：① **窗口级**：Win11 用 DWM 系统 backdrop（JNA 调 `DwmSetWindowAttribute`，`DWMWA_SYSTEMBACKDROP_TYPE=38` 与旧 `DWMWA_MICA_EFFECT=1029`），Win10 回退纯色；② **应用内**：不做 blur，用不透明度更高的纯色（`-ds-layer-2` 88%）+ 1px 描边，信息层级靠色阶而不是模糊。我们的设计本来就以「平色 + 刻线」为主（elevation 三档、无渐变），降级后的差异主要出现在「有壁纸时卡片浮起感」，可接受；如不可接受，唯一替代是自绘 `Snapshot + BoxBlur` 模拟（性能不可取，不做）。

**R2（字体）**：JavaFX 文本在 Windows 上默认使用平台字体光栅化；HiDPI 下 CJK 亚像素渲染存在已知争议（OpenJFX 社区 2026 年在讨论默认改灰度）。迁移 P1 必须做一张对照表：`12/13/14/15px × 400/500 × 100/125/150%` 的截图 vs Chromium；确定「是否全局 `-Dprism.lcdtext=false`（灰度）」。这属于 P1 的 spike，不能拖到 P8。

**R3（窗口）**：这是「观感第一眼」的东西，也是 JavaFX 相对 WebView 最容易做砸的地方。`decorations:false` 在 Tauri 里是免费的，在 JavaFX 要自己处理：拖动、8 方向 resize、双击最大化、最大化时拖拽还原、Win 贴边（Snap）、多屏 DPI、任务栏行为、`minWidth/minHeight`（960×620）。HMCL 花了 `Decorator 1080 + MainWindowPane 349 + WindowBounds 252 + NativeWindowDecoration 193` 行解决同类问题，可作为**行为参考**（不抄）。给 3–5 人日预算，并保留「用系统标题栏」的兜底开关。

**R5（崩溃隔离）**：`docs/ARCHITECTURE.md` 当初把「两进程」列为硬设计；迁移要显式承认这是**取舍**而不是疏忽。缓解四件套：游戏子进程（已有）、启动前自检（Core 已有 `LaunchCommandBuilder` 校验）、`FatalErrorHandler`（旧 JavaFX 版有同名类可参考行为）、崩溃日志与「上次异常退出」提示。如果未来真出问题，`LauncherBackend` 可以 3–5 人日切回 `GrpcBackend`。

**R12（学习曲线）**：3 人里至少 1 人先做 1 周 spike（无边框窗口/虚拟列表/主题 CSS 动态换肤/截图测试/TestFX），产出内部文档；UI Kit 阶段禁止多人同时改同一批控件（写作用域管理同现有团队任务模式）。

---

## 6. 成本估算

### 6.1 人日分解（与 §3.2 对应）

| 阶段 | 内容 | 人日 | 可并行 | 关键路径 |
| --- | --- | ---: | --- | --- |
| P0 | 工程骨架/进程内直调/Java 17 | 6 | 2 人 | ✅ |
| P1 | 令牌/UI Kit/i18n/画廊 | 10 | 2–3 人 | ✅ |
| P2 | 外壳/导航/标题栏/路由/转场 | 8 | 1–2 人 | ✅ |
| P3 | 账户 + 登录 + 头像 | 7 | 并行 | |
| P4 | 主页 + 实例（含扫描/抽屉/虚拟化） | 13 | 并行 | |
| P5 | 下载 + 安装（含流式/缓存/加载器卡片） | 13 | 并行 | |
| P6 | 设置 + Java + 崩溃/退出/条款/关于/引导 | 12 | 并行 | |
| P7 | 外观系统（主题包/字体/背景/动效/品牌） | 8 | 独立 | |
| P8 | 测试迁移 + 截图 golden + 收口 | 13 | 从 P0 起 | |
| P9 | 打包/发行/文档 | 8 | 从 P2 起 | |
| | **小计** | **98** | | |
| | 缓冲 20%（未知/返工/评审） | **≈20** | | |
| | **合计** | **≈118 人日**（区间 100–140） | | |

**范围外/可砍项**（如果要压成本）：

| 项 | 省 | 说明 |
| --- | ---: | --- |
| 首版不做画面 golden（只做断言 + 人工截图） | −4 | 质量下降，不推荐 |
| 首版不做主题包导入/导出（只保留内置 4 包） | −5 | 与 React 版功能不等价 |
| 首版不做引导/条款/彩蛋 | −4 | 可接受（首次使用体验下降） |
| 不做 Linux 首发（只 Windows） | −3 | 与用户目标冲突，不推荐 |
| 恢复旧 JavaFX `launcher/` 当骨架 | 表面 −8～10 | 实际不省：页面只覆盖 30%、风格旧、许可风险（§1.6） |

### 6.2 团队配置与日历

| 配置 | 人日/周 | 118 人日 ≈ | 说明 |
| --- | ---: | --- | --- |
| 1 人 | 5 | 24 周 | 仅适合作为 MVP 探索，不推荐 |
| **2 人**（1 UI/JavaFX + 1 backend/test/packaging） | 10 | **13–16 周** | 页面串行，风险集中在一人 |
| **3 人**（1 UI 地基 + 1–2 页面 + 1 测试/打包） | 15 | **9–12 周** | 推荐；泳道见 §3.4 |
| 4 人 | 20 | 7–9 周 | 边际收益低（UI Kit 阶段无法并行，后期多人改页面冲突） |

**最小可用 Alpha**（P0–P5，能装能启动能管账户）：≈ 57 人日 + 20% ≈ **68 人日**，2 人 ≈ 8–9 周，3 人 ≈ 6–7 周。

### 6.3 对照组：不迁移、继续 React 的成本

| 方案 | 成本 | 结果 |
| --- | ---: | --- |
| 继续 React 修 UI（R8 报告里的 P0/P1 全做 + 219 断言） | ≈15–25 人日 | 界面变好，但 **WebView2 + Java 21 + 无 Linux** 三个问题原样存在；用户已明确否决 |
| React → 换一套 Web 设计（不迁移） | ≈30 人日 | 同上 |
| **JavaFX 迁移（本方案）** | ≈118 人日 | 一次性付清旧设备/Linux/单技术栈三件事；之后 UI 迭代与 Core 同栈 |

从「技术栈统一」的决策出发，迁移成本是这次决策的必然代价；本方案的价值是把 118 人日拆成 10 个可验收、可回退、可并行的阶段，并把 15 个已知风险提前定价。

---

## 7. 过渡策略

### 7.1 分支与仓库策略

| 项 | 决定 | 理由 |
| --- | --- | --- |
| 仓库 | **单仓库**，不新建仓库 | Core/proto/docs/版本号共享；新仓库会立刻出现两份 Core |
| 分支 | **`feat/javafx` 长分支**（从 `main` 切出）；`main` 保持 React 抢救版可发布 | 用户计划：现有版继续出抢救版 |
| 合并 | 每周把 `main` 的 Core 修复 merge 进 `feat/javafx`（冲突集中在版本号与文档，可控）；反向只 cherry-pick Core 修复 | 避免两条 Core 分叉 |
| 冻结 | `main` 只接受：游戏启动/下载/登录阻断修复、安全、文档；**不再接受 React UI 新功能/重构** | 与 `docs/OPTIMIZATION-GOALS.md` 的版本策略一致 |
| 旧版留存 | `1.0.0-preview.*` 的 tag、`dist/` 产物、`ui/`+`ui/src-tauri/` 在 GA 后归档到 `archive/react-ui` 分支再删除 | 可回退、可查历史 |

### 7.2 双版本发行节奏

| 版本 | 周期 | 内容 |
| --- | --- | --- |
| `1.0.0-preview.N`（React） | 按需（阻断修复） | 保持现状发布通道；`scripts/build-release.ps1` 不动 |
| `2.0.0-jfx.0/1/2/3`（JavaFX） | 每 2–3 周一个内部/alpha 包 | 渠道：GitHub Release 预发布 + 便携 zip；不推送自动更新 |
| `2.0.0`（GA） | Parity 后 | 主版本；安装器/便携/（可选）Linux 包 |
| GA 后 4–8 周 | 双版本并行收尾 | React 版只发一次安全修复；之后归档 |

**Go/No-Go 门**：① P2 结束（壳/导航/标题栏跑通 + 视觉评审通过）——验证 JavaFX 观感；② P5 结束（真机能装能启动）——验证主链路；③ P8 结束（断言等价/截图）——验证质量。任一不过，按 §7.4 回滚。

### 7.3 数据兼容（过渡期必须成立）

| 数据 | 位置/格式 | 兼容策略 |
| --- | --- | --- |
| 启动器配置 `config.json`、实例 `instances.json`、账户 `accounts.json`、`jre/`、`cache/` | `%APPDATA%\DendriteLauncher`（Core 独占，`DataRoot` FileLock） | **两版本完全一致**（Core 未改）；不同时运行（锁会拒绝第二个实例） |
| 游戏目录 `.minecraft`（versions/libraries/assets/实例隔离） | 官方/HMCL 布局 | 不变 |
| 外观（原 React：`localStorage: dendrite.appearance.v5`） | JavaFX：`appearance.json`（配置目录） | JavaFX 首启展示「从旧版导入外观」：读不到 localStorage，需 React 版加一个「导出外观」按钮（可选小补丁，≈2 人日）或直接默认值；**不做**浏览器存储迁移的硬依赖 |
| 主题包 `.dendrite-theme` | 配置目录 `themes/`（Rust 导入） | 同格式；JavaFX 侧只放宽/收紧能力校验（§4.4），并保持「导出」格式不变 |
| 日志/崩溃报告/退出报告 | 配置目录 `logs/` 等 | 不变（Core 产生） |
| 深链 | `?page=settings&tab=java`（Web） | JavaFX 启动参数 `--page=settings --anchor=java`；桌面快捷方式/文档同步 |

### 7.4 回滚方案

1. **架构内回滚**：`LauncherBackend` 接口 + `GrpcBackend` 实现（复用现有 proto 与 Rust 侧逻辑迁到 Java gRPC 客户端）→ 3–5 人日即可回到「UI 与 Core 分进程」。
2. **版本回滚**：React 抢救版通道始终可发布（`main` + 现有 `build-release.ps1` + `dist/` 管道）。
3. **触发条件**（写进项目文档）：P2 视觉评审两次不通过；P5 真机主链路不稳定；P8 断言等价率 <90%；单进程崩溃在 beta 期出现 ≥2 次 P0 故障。
4. **回滚后的资产**：JavaFX 的 UI Kit/tokens 生成器/测试基础设施全部可保留（对 React 无影响），不浪费。

### 7.5 文档与 CI 切换

| 文档 | 动作 |
| --- | --- |
| `docs/ARCHITECTURE.md` | P0 改写：进程内直调拓扑、`CoreRuntime`、headless 模式；保留 gRPC 附录 |
| `docs/PROTOCOL.md` | 标注「gRPC 仅 headless/自动化使用」；进程内契约以 `LauncherBackend` 为准 |
| `docs/RELEASE.md` | P9 重写：jpackage app-image + NSIS + Linux；版本号两端；清理四端校验 |
| `docs/DEVELOPMENT.md` | P0 起更新：JDK 17、`gradlew :app:run`、CSS 热重载、UiGallery、截图测试 |
| `DESIGN.md` | P1 起追加「JavaFX 实现注意」：looked-up colors、无 CSS 动画、无 backdrop blur、无 tabular-nums、字号/字重实测 |
| `scripts/ui-check.mjs` | 过渡期保留（对 React 版继续有效）；P8 后标记 deprecated；GA 后删除 |
| CI | 现在没有 `.github/`；P9 建议至少加「Windows + Linux 构建/测试」两个 job（可选，不阻塞首版） |

---

## 8. 验证方式

### 8.1 Core：554 个测试 100% 保留

- **不变更任何测试代码**；P0 只改 `build.gradle` 的 `javaRelease=17` 与 31 处 API 替换，然后 `.\gradlew.bat :core:build` 必须 **554/554 通过（22 skipped 为联网用例）**——这是 P0 的硬门禁，也是「降 17」的唯一验收证据。
- 联网冒烟 `NetworkSmokeTest` / `CoreSmokeClient` 继续在 `--headless` 模式下跑真实 gRPC：证明保留的协议路径没坏。
- JavaFX 侧**不允许**修改 Core 的业务逻辑；如需为 UI 增加数据，走「新增只读方法 + 单测」而不是改语义。

### 8.2 UI：207 条断言 → JavaFX 测试

**分类与映射**（101 个 case 的完整清单见附录 C）：

| 断言类型 | 数量（估） | JavaFX 等价手段 | 移植难度 |
| --- | ---: | --- | --- |
| DOM 结构/层叠/可见性（如 `SHELL`、`DIALOG`、侧栏结构） | ≈35 | 遍历场景图：`lookup(".card")`、`node.getParent()`、`isVisible()`、`getBoundsInParent()` | 机械 |
| 令牌/样式取值（`TOKEN/CARD/RADIUS/CONTRAST/SPACING/FONT_STEPS/ICON/MOTION`） | ≈45 | `node.getBackground().getFills()`、`getBorder()`、`getPadding()`、`getFont().getSize()`、`getEffect()`、`textFill` 的 WCAG 计算——**比 DOM 更直接** | 机械（JavaFX 有实测值 API） |
| 文本/文案/密度（`COPY_DENSITY`、`ABOUT`、`ENCY`、EN 无 CJK） | ≈25 | Label 文本 + 资源包 key 集合断言 + 正则扫 CJK | 机械 |
| 交互路径（点击/展开/抽屉/右键/双击/键盘） | ≈45 | TestFX `clickOn("#id")`、`press/release`、`waitForFxEvents` | 中（需为控件补 `id`） |
| 数据/功能（版本列表、内容浏览、安装页、模组检查、导出整合包、登录流程） | ≈40 | 用 `MockBackend` 固定数据 + 场景图/单元格断言 | 中 |
| 视觉/像素（皮肤渲染、图标形状） | ≈15 | `Canvas/Node.snapshot` 逐像素与 golden 对比 | 中 |
| 浏览器专属（控制台无报错、静态资源 404、HMR 假错） | ≈2 | **删除**（无浏览器；换成「JavaFX CSS 解析 0 warning + 图片资源全部可加载」） | — |

**目标**：**≥200 / 207**（≥97%）机械或半机械移植；差异逐条记录在 `docs/design/javafx-test-map.md`；不允许「删掉断言但没有替代」。
**新增断言**（JavaFX 特有）：FX 线程阻塞检测（每个流式回调不阻塞 >16ms）、布局溢出（任何页面在 960×620 下子节点 `boundsInParent` 不越界）、CSS 解析零警告、图片/字体资源全部可加载。

**截图 golden**：
- 工具：`UiShot` 测试基类，`-Dprism.order=sw -Dglass.platform=Monocle -Dmonocle.platform=Headless`（软件渲染保证确定性）下 `Node.snapshot`；
- 矩阵：深/浅 × 中/英 × 1080×700/960×620 × 12 个页面/状态，基线放 `docs/design/after/javafx/`；
- 比较：逐像素 abs-diff，允许 ≤0.2% 像素差异 >8/255（字体抗锯齿），超出即失败并输出 diff 图；
- 用途：防视觉回归（React 版今天用的就是同一思路：先断言、再截图证据）。

**测试依赖**：TestFX 4.0.18（JUnit5 集成）+ Monocle；均兼容 JavaFX 21 / Java 17，无商业依赖。

### 8.3 真机脚本与手工验收

| 现有脚本 | 处理 |
| --- | --- |
| `check-keyboard-uia.ps1`（UIA + 真实鼠标，验证 WebView2 键盘焦点） | **删除**（问题本身是 WebView2 专属）；JavaFX 版改为 TestFX 键盘用例 + 手工清单 |
| `verify-download-cache.ps1`（UIA 点击下载页验证缓存/版本数） | 改为 TestFX E2E（MockBackend 假延迟 + 真机 Core 各一轮） |
| `verify-instance-scan.ps1`（Core fixture 探针 + 真实目录扫描） | **保留**（Core 侧，与 UI 无关）；UI 侧加「识别问题抽屉」TestFX 用例 |
| `verify-ms-login.ps1` | 改为手工验收清单（真实微软账号，涉及外部服务，自动化代价高） |

**手工验收清单**（GA 前）：装 26.4 → 启动进主菜单；装 Fabric 1.20.1 → 启动；断网启动 → 错误可操作；微软登录（真实账号）；1,000 实例目录滚动；960×620 / 1080×700 / 125% / 150% 缩放；深浅主题 + 主题包导入导出；中英切换；崩溃日志诊断；退出报告；卸载不留垃圾。

### 8.4 性能/体积验收阈值

| 指标 | 目标 | 测量方法 |
| --- | --- | --- |
| 冷启动到主页可交互 | **≤2.5s**（p50，Win11 x64 SSD，热缓存） | 启动打点（`Application.start` → 主页 `setOnShown`）写日志；20 次取 p50 |
| 内存（UI+Core 单进程） | **≤350 MB** 工作集 | 任务管理器/`psutil` 20 次采样 |
| 1,000 条实例列表滚动 | ≥55 FPS，无 >50ms 布局停顿 | `AnimationTimer` 帧统计 + 手工滚轮；Pulse 日志 |
| 流式进度刷新 | UI 更新 ≤20 次/秒（节流），FX 线程单帧 ≤16ms | 断言测试 + 事件计数 |
| 安装包体积 | ≤55 MB（自包含） / ≤16 MB（可选轻量版） | `dist/` 实测 |
| 解包体积 | ≤75 MB | jpackage app-image 目录大小 |
| 旧设备 | Win10 21H2 x64 无 Java/无 WebView2 可运行；Ubuntu 22.04 x64 tar.gz 可运行 | 干净 VM |

### 8.5 功能等价矩阵（页面 × 能力 × 验证手段）

| 页面 | 关键能力 | 验证 |
| --- | --- | --- |
| 主页 | 当前实例卡/大启动按钮/右键启动菜单/最近游玩行内动作/失败提示条/控制台 | 断言 + 真机启动 + 截图 |
| 实例 | 游戏目录切换/虚拟化列表/行内操作/单选当前/空态/识别问题/缺失标记/改为独立实例/双击启动/右键菜单/模组检查/导出整合包 | 断言 + 1,000 条性能 + 真机扫描 |
| 下载 | 4 页签/版本列表/加载器卡片/就地安装/已安装启动/缓存标识/分级加载/失败重试 | 断言 + 真机安装 + 缓存脚本等价 |
| 安装页 | 左版本右配置/进度/取消 | 断言 + 真机 |
| 设置 | 6 锚点/深链/各设置项/危险区 | 断言 |
| 账户 | 列表/离线/微软设备码/外置认证/头像/侧栏切换 | 断言 + 真机登录 |
| Java | 默认下拉/已安装折叠/自动选择/下载抽屉/删除 | 断言 + 真机下载 |
| 崩溃/退出/条款/关于/许可 | 数据与动作完整 | 断言 |
| 引导 | 3 步/条款滚动/自检/可重放/中英 | 断言 |
| 外观 | 深浅/强调色/主题包/字体/背景/动效/彩蛋 | 断言 + 截图矩阵 |

### 8.6 阶段验收命令（每阶段跑，写进任务脚本）

```powershell
# P0 起每个阶段
.\gradlew.bat :core:test                    # 554 全绿（Java 17）
.\gradlew.bat :app:test                     # JavaFX 断言 + golden
.\gradlew.bat :app:run --args="--page=gallery"   # 启动人类可看
# P9 起
pwsh -File scripts/build-release.ps1        # 重写后：jpackage + NSIS + zip + SHA256
# 过渡期（React 抢救版仍要能发）
node scripts/serve-dist.mjs ui/dist 4200 + SHOT_BASE=... node scripts/ui-check.mjs
```

---

## 9. 给 root 的 3 条关键决策建议

### 建议 ① · Java 版本下限：**降到 17，不要停在 21**

- **成本**：31 处 API 替换（虚拟线程 21 + `Math.clamp` 9 + `threadId` 1）+ 全量回归 ≈3–4 人日；依赖字节码审计无阻塞（gRPC=8、logback=11、protobuf=8）。
- **收益**：与 HMCL 完全对齐（`minimumJavaVersion=17`）；JavaFX 21 LTS 可用；**32 位 Windows 成为可能**（JDK 17 x32 存在，JDK 21 x32 不存在——实测 Adoptium 17.0.17 有 x32，21 无）；老 Java 生态工具链兼容面更宽。
- **反对意见处理**：唯一损失是虚拟线程——Core 的用法是「IO 等待不占平台线程」，换缓存线程池等价（并发上限由下载器 8 连接 + RPC 数决定），性能影响可忽略；如果未来坚持 21，也只是放弃 32 位，迁移其他部分不变。

### 建议 ② · gRPC：**保留代码与协议，但首版 UI 不开 Netty；不做服务层解耦**

- **做法**：`LauncherBackend` 接口 + `InProcessBackend`（直接调现有 `*ServiceImpl`，`LocalStreamObserver` 适配流式）+ `CoreMain --headless` 保留 gRPC 服务器用于自动化/调试；`GrpcBackend` 作为可插拔回退（3–5 人日，不阻塞首版）。
- **理由**：服务实现本来就是普通类方法（7 个测试类已在进程内直接调用；对 gRPC 的依赖仅 `StreamObserver` + 8 处 `instanceof` 取消钩子；`Context/StatusRuntimeException` 零使用）。首版抽 `AppService` 层（7 个实现合计 4,950 行）收益低、风险高，推迟到 GA 后按需。
- **边界**：这是「删启动路径，不删协议」；React 抢救版、Core 冒烟测试、外部自动化继续走 gRPC；不允许在两版之间引入协议字段不一致。

### 建议 ③ · 分支与节奏：**开 `feat/javafx` 长分支并行，`main` 冻结为抢救版**

- **做法**：单仓库分支（不新建仓库、**不恢复**被删除的旧 JavaFX `launcher/`——HMCL 派生且只覆盖 4 个页面）；每周 merge `main`；3 人三泳道（UI 地基/页面/测试打包）；里程碑 `2.0.0-jfx.0…3` → `2.0.0`。
- **节奏**：P0–P2（地基 + 外壳）约 5–7 周，全量 9–12 周（3 人；2 人 13–16 周，以团队实际速度校准）；**P2 与 P5 两个 go/no-go 门**（观感、真机主链路）；不过则按 §7.4 回滚（保留 React 通道）。
- **明确不做**：React UI 不再投入新功能/重构（只修阻断）；不在首版做 Linux 全量发行+32 位+主题包高级能力并行扩张（可作为 P9 之后增量）；不照抄 HMCL 代码/资源（只参考结构/数值/交互，遵守 AGPL 与 GPL 边界）。

---

## 附录 A · 测量方法与原始数据（2026-12-13）

| 编号 | 测量 | 方法 |
| --- | --- | --- |
| A-1 | Core 代码量/测试数 | `Get-ChildItem core/src/main/java -Recurse -Filter *.java` 行数；`core/build/test-results/test/*.xml` 汇总：**suites=68 tests=554 failures=0 skipped=22** |
| A-2 | Rust 命令数 | `Select-String ui/src-tauri/src/lib.rs -Pattern '#\[tauri::command\]'` → **65**；`api.ts` 中 invoke 命令名去重 → 64 |
| A-3 | proto 规模 | `launcher.proto`：`service` 7、`rpc` 52、`message` 105、`enum` 24、1,685 行 |
| A-4 | UI 行数/令牌引用 | 逐目录行数；`var(--ds-` 计数 2,660；`color-mix(` 51、`backdrop-filter` 24、`transition:` 62、`animation:` 13、`@keyframes` 6、`box-shadow` 29、`display:grid` 60 |
| A-5 | i18n key 数 | Node 正则统计 `zh-CN.ts`/`en-US.ts` 字符串值叶子 key：各 **1,457** |
| A-6 | HMCL 结构与打包 | `hmcl_reference/config/project.properties`（min=17）；`HMCL/build.gradle.kts`（shadowJar/makeExecutables/makeDeb/processResources）；构建/源码文件（`*.gradle.kts`/`*.java`/`*.yml`/`*.properties`/`*.sh`/`*.ps1`）中 `jpackage|jlink` 命中 **0**；`*.fxml` 命中 **0**；HMCL java 454 文件/85,321 行、ui 205/42,612；`root.css` 1,782 行（transition/keyframes 0）；`buildSrc/.../JavaFXPlatform.java`（FX classic 21.0.13.1 / modern 25.0.5.1 / win-x86 20.0.2）；`SelfDependencyPatcher.java` 运行时下载 OpenJFX |
| A-7 | 发行体积 | `dist/`：preview.14 setup **23.93 MB**、portable **25.46 MB**、`core-all.jar` 23.46 MB、exe 9.56 MB；HMCL v3.17.3 Release API：jar 11.12 / exe 11.55 / sh 11.12 / deb 10.50 MB |
| A-8 | JavaFX 体积 | Maven Central HEAD：`javafx-base/graphics/controls 21.0.6-win` = 0.72 + 5.67 + 2.47 = **8.86 MB**；`jlink --add-modules java.base,java.desktop,java.logging,jdk.unsupported --strip-debug --no-header-files --no-man-pages --compress=zip-6` = **44.9 MB** |
| A-9 | Java 21 API 扫描 | 正则扫描 `core/src/main/java` 全部 94 文件：`Thread.ofVirtual` 20 + `newVirtualThreadPerTaskExecutor` 1、`Math.clamp` 9、`Thread.threadId` 1；`getFirst/getLast/SequencedCollection/StringTemplate` 0；records 141、sealed 1、text blocks 10 行、pattern instanceof 11、`Stream.toList` 28 |
| A-10 | 依赖字节码 | 解压 Gradle 缓存 jar 读 class major：gRPC 家族 base=52(Java 8)、logback-classic base=55(11)、logback-core base=55(11) 且 `Multi-Release:true`（`META-INF/versions/21`）、protobuf=52；无 21 要求 |
| A-11 | 32 位 JDK | Adoptium API `latest/17/hotspot?os=windows&architecture=x32` → **17.0.17 可用**；同参数 21 → **none** |
| A-12 | 旧 JavaFX 实现 | `git show --stat faf40f1`（2026-11-07）：43 文件变更，删除 5,042 行（`launcher/` 39 文件），含 Decorator 577 / RootPage 128 / main 页面 4 个 / root.css 610 |

## 附录 B · 参考来源

**本仓库**（只引路径）：
- `core/src/main/java/org/dendrite/core/CoreMain.java`（启动装配，将抽成 `CoreRuntime`）
- `core/src/main/java/org/dendrite/core/grpc/**`（7 服务实现 + `CoreServer`/`TokenInterceptor`）
- `proto/launcher.proto`、`docs/PROTOCOL.md`、`docs/ARCHITECTURE.md`
- `ui/src/styles/tokens.css`、`DESIGN.md`、`docs/design/HMCL-UI-TOKENS.md`
- `ui/src-tauri/src/lib.rs`、`ui/src/api.ts`、`ui/src/theme.tsx`、`ui/src/themes/**`
- `scripts/ui-check.mjs`、`scripts/build-release.ps1`、`docs/RELEASE.md`、`docs/OPTIMIZATION-GOALS.md`

**HMCL（只参考，不复制；GPL-3.0-or-later）**：
- `hmcl_reference/settings.gradle.kts`（HMCL/HMCLCore/HMCLBoot 三层模块）
- `hmcl_reference/config/project.properties`（`minimumJavaVersion=17`）
- `hmcl_reference/HMCL/build.gradle.kts`（shadowJar、makeExecutables、makeDeb、add-opens）
- `hmcl_reference/HMCLCore/build.gradle.kts`、`hmcl_reference/HMCLBoot/build.gradle.kts`（Boot 编译为 Java 8）
- `hmcl_reference/buildSrc/src/main/java/org/jackhuang/hmcl/gradle/javafx/JavaFXPlatform.java`、`JavaFXUtils.java`
- `hmcl_reference/.github/workflows/release.yml`、`gradle.yml`（产物矩阵、Java 17/25/27）
- `hmcl_reference/HMCL/src/main/java/org/jackhuang/hmcl/util/SelfDependencyPatcher.java`（运行时获取 OpenJFX）
- `hmcl_reference/HMCL/src/main/java/org/jackhuang/hmcl/ui/decorator/{Decorator,MainWindowPane,WindowBounds,NativeWindowDecoration}.java`（窗口行为参考）
- `hmcl_reference/HMCL/src/main/resources/assets/css/root.css`（JavaFX CSS 深度参考）

**外部资料（仅作能力证据）**：
- JavaFX CSS 不支持动画：[StackOverflow 讨论](https://stackoverflow.com/questions/31253313/can-css-be-used-for-animation-in-javafx)
- JavaFX Media 支持格式：[OpenJFX 媒体增强调查](https://marc.info/?l=openjdk-openjfx-dev&m=165848551711536&q=raw)、[javafx.scene.media 包文档](https://cr.openjdk.org/~almatvee/8091132/webrev.00/modules/media/src/main/java/javafx/scene/media/package.html.rhs.html)
- JavaFX HiDPI/亚像素与 CJK 渲染讨论：[openjfx-dev 邮件列表](https://mail.openjdk.org/archives/list/openjfx-dev@openjdk.org/message/2DRS7WT2XUTSUJ4MOUOEDZ7GJYQLVVAP/)
- HMCL 发行产物与体积：[GitHub Releases](https://github.com/HMCL-dev/HMCL/releases)
- JavaFX 构件：[Maven Central org.openjfx](https://repo1.maven.org/maven2/org/openjfx/)
- JDK 17/21 32 位：[Adoptium API](https://api.adoptium.net/v3/assets/latest/17/hotspot?os=windows&architecture=x32)

## 附录 C · ui-check 101 个 case → JavaFX 迁移分类

**A. 骨架/导航/IA（8）**：`NAV_IA` `CLICK_DEPTH` `TITLEBAR_NO_ACCOUNT` `SHELL` `SETTINGS_DEEPLINK` `ABOUT_ENTRY` `ROOT_SCROLL` `NAVIGATION` 类 → 场景图结构断言 + 路由跳转 TestFX。
**B. 令牌/样式/视觉规格（13）**：`TOKEN` `CARD` `RADIUS` `CONTRAST` `SPACING` `FONT_STEPS` `TABULAR` `ICON` `MOTION` `REDUCED_MOTION` `PROGRESS_FLASH` `THEME_CONTRAST` `ABOUT_TOKEN` → 直接读 `Background/Border/Padding/Font/Effect` 实测值断言（比 DOM 更强）+ 截图 golden。
**C. 文案/密度/许可（6）**：`COPY_DENSITY` `ABOUT` `ABOUT_LICENSE` `ABOUT_BRAND_LICENSE` `ABOUT_BUILD_EASTER_EGG` `TERMS` → Label 文本断言 + 资源包 key 断言。
**D. 账户/登录/头像（14）**：`LANGUAGE_SWITCH` 之外：`AVATAR` `SKIN_RENDER` `ACCOUNT_CAPSULE` `SIDEBAR_ACCOUNT*`(5) `ACCOUNTS_MSA*`(5) `ACCOUNT_MENU` → TestFX 交互 + 场景图/像素断言 + 真机登录手工验收。
**E. 页面功能（56）**：设置/Java/下载/安装/实例/主页/崩溃/退出/引导/主题包等（`SETTINGS_*` `JAVA_TAB` `DOWNLOAD_*` `INSTALL_*` `INSTANCE_*` `HOME_*` `CRASH` `EXIT_REPORT` `ONBOARDING_*` `THEME_PACK_*` `APPEARANCE` `INPUT*` `DIALOG*` `PROXY_SETTINGS` `GAME_DIRS` `FONT*` `N5_*` 等）→ MockBackend 固定数据 + TestFX + 真机脚本。
**F. 环境/安全网（2）**：`CONSOLE_ERRORS`（控制台无报错）`NO_404`（静态资源）→ **等价替换**为「JavaFX CSS 解析 0 warning + 全部图片/字体资源可加载 + 无 FX 异常」。
**G. 浏览器/WebView 专属（2）**：`INPUT_WORKING`（WebView2 键盘焦点）`LANGUAGE_SWITCH` 的 `document.lang` 部分 → **删除/改写**（问题不复存在）。

> 说明：分类按 `*_CHECK` 名称与断言语义粗分（2026-12-13），总量 101 个 case / 207 条断言（`docs/FEATURES.md:793` 记录最新一轮 207/207 PASS）；P8 开始时按本表逐条建 issue 并核对实际条数。
