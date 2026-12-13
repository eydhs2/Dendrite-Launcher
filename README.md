# Dendrite Launcher

> [!IMPORTANT]
> **本项目正在进行架构迁移：Tauri + React → JavaFX（纯 Java，与 HMCL 同技术栈）。**
> 迁移完成后将迁至新仓库 **`Dendrite-Launcher-For-Java`**，当前仓库归档。
> 迁移计划与进度见 [`docs/TECH-MIGRATION.md`](docs/TECH-MIGRATION.md)。
> [!CAUTION]
> **⚠️ 当前版本存在致命 BUG，请不要使用任何已发布的发行版本。**
>
> 已知问题：**版本识别不正确（原版列表可能显示 0 个）**、**下载进度条不刷新**、
> 微软登录在部分网络下回调体验异常。启动器目前正在抢救中，修复完成前仅供开发调试。
>
> 修复进度会同步在本仓库的 commit 与 `docs/OPTIMIZATION-GOALS.md`（抢救计划）。

**非官方的 Minecraft Java 版启动器**：Rust + Tauri 2 外壳负责界面与进程托管，Java 21 无头 Core 通过 gRPC 负责下载、安装、启动与崩溃诊断。装游戏、开游戏、管实例、装模组、查崩溃，一个程序完成；数据全部留在本机，无遥测。

[![版本](https://img.shields.io/badge/version-1.0.0--preview.9-479EF5)](https://github.com/eydhs2/Dendrite-Launcher/releases)
[![代码许可](https://img.shields.io/badge/code-AGPL--3.0-2EA043)](LICENSE)
[![品牌资产](https://img.shields.io/badge/brand%20assets-ARR-8B949E)](BRAND.md)
[![平台](https://img.shields.io/badge/platform-Windows%2010%2F11%20x64-0078D6)](docs/RELEASE.md)
[![Core 测试](https://img.shields.io/badge/core%20tests-531%20passing-2EA043)](docs/DEVELOPMENT.md)
[![UI 自检](https://img.shields.io/badge/ui%20self--check-203%20passing-2EA043)](docs/DEVELOPMENT.md)

> 本项目与 Mojang Studios、Microsoft 无任何隶属、授权或背书关系。
> 不提供、不分发任何 Minecraft 游戏本体文件——所有游戏内容都在运行时从官方渠道下载并校验。

[功能](#主要特性) · [截图](#截图) · [快速开始](#快速开始) · [文档](#文档导航) · [许可](#许可与免责)

## 截图

| 主页 · 启动中心 | 实例管理 |
| --- | --- |
| ![主页：当前实例卡、大号启动按钮与最近实例](docs/screenshots/home.png) | ![实例管理：左侧游戏目录、右侧实例列表与识别问题](docs/screenshots/instances.png) |
| **资源下载 · 游戏** | **侧栏账户** |
| ![资源下载：左侧版本清单、右侧就地安装配置](docs/screenshots/download.png) | ![侧栏账户卡：头像、账户名与登录类型](docs/screenshots/sidebar-account.png) |

> 深色外观，1080×700，取自当前布局轮次的实际生产构建。完整截图与复现命令见
> 截图目录：
> [`docs/screenshots/`](docs/screenshots/)。

## 这是什么

- **一个第三方启动器**，不是官方客户端。它只管理「装什么、用什么 Java 开、开成什么样」，
  游戏本体、加载器、模组一律在运行时从各自官方源下载并校验。
- **两个进程**：Tauri 外壳与 Java Core 通过 gRPC 通信。即使机器上没装 Java，
  UI 也能起来并给出修复指引——这是「急救包」与「崩溃诊断」的前提。
- **面向 Windows 的桌面工具**：主目标平台 Windows 10/11 x64（代码层面同时支持 macOS / Linux，
  构建与验证以 Windows 为主）；运行在 WebView2 里，默认 1080×700、最小 960×620。
- **数据边界清晰**：配置与游戏目录分离，已有 `.minecraft` 可直接复用；无遥测、无账号服务端，
  网络只用于下载与你主动发起的登录。
- **当前状态**：`1.0.0-preview.9` 预览版，主流程已打通；未完成项与已知限制如实列在
  [`docs/FEATURES.md`](docs/FEATURES.md)。

## 主要特性

### 实例与启动

- **扫描已有版本**：直接读当前游戏目录的 `<游戏目录>/versions/`，HMCL / 官方 / PCL 布局的版本目录都能识别（只读，不重命名任何文件）；别的启动器的实例目录可用「多游戏目录」登记后切换过去。
- **清单叠加**：显示名 / 图标 / 隔离 / Java / 内存 / 参数是叠加在版本之上的用户配置；磁盘上的版本不在了会标「缺失」。
- **多游戏目录**：登记多份 `.minecraft` 并一键切换（切换会自动重启 Core）。
- **隔离实例**：`ISOLATED`（每个版本独立 `mods/ config/ saves/`）与 `SHARED`（共用根目录）两种模式，与 HMCL 语义一致。
- **Java**：自动探测与适配评分；全局默认 + 实例级覆盖；也可一键安装 Adoptium 官方运行时（官方 SHA256 校验）。
- **性能参数**：内存上下限、窗口尺寸、额外 JVM 与游戏参数，越界值由 Core 收敛。

### 下载与安装

- **版本清单**：镜像与官方源并行竞速 + 磁盘缓存 + 启动预热，数量与上游对齐。
- **加载器**：原版 / Fabric / Quilt / Legacy Fabric / Forge / NeoForge / LiteLoader / Cleanroom / Forbric 可自动安装；OptiFine 按 mod 使用，Morrow 只列版本（官方无 installer）。
- **整合包**：Modrinth `.mrpack` 本地与在线导入、实例导出为 `.mrpack`；CurseForge zip 本地导入。
- **内容浏览**：Modrinth + CurseForge 双源，模组 / 整合包 / 材质包 / 光影，带依赖解析、SHA1 校验与路径穿越防护。
- **考古版本**：Pre-Classic ～ Beta 可装可启动（旧式资源布局 + 强制 Java 8）；官方从未公开的构建标注「已失传」。

### 账户

- **离线账户**：UUID 由用户名稳定派生，与官方启动器 / HMCL 一致。
- **微软正版登录**：标准 OAuth 2.0（本机回调 + PKCE，或设备码）。内置 AppID 已获
  Mojang AppID allow list 批准，**无需自建 Azure 应用、无需配置**；准入经过见
  [`docs/FEATURES.md` §5.0.1](docs/FEATURES.md)。
- **外置认证**：authlib-injector / Yggdrasil，登记服务器后用户名密码登录，启动时自动注入 `-javaagent`。
- **令牌加密**：`accounts.json` 的三个令牌字段用 AES-256-GCM + 本机密钥加密落盘。

### 界面

- **Fluent 2 设计系统**：「石墨仪器」世界值，深 / 浅两套 `--ds-*` 令牌，单一强调色。
- **主题包**：`.dendrite-theme` 声明式外观包，支持导入 / 导出 / 内置 4 套；只接受白名单变量，不执行 CSS/JS。
- **个性化**：强调色、背景、材质强度、密度、字号、圆角、动效、品牌特效，全部即时生效并落盘。
- **中英双语**：自研轻量 i18n，即时切换，EN 无 CJK 残留。
- **首次引导**：3 步（欢迎 → 条款滚到底同意 → 环境自检），可随时在设置 → 关于重新查看。

### 工程与可靠性

- **无遥测**：数据全在本机，诊断全部本地运行；没有后端接收凭据。
- **失败路径是一等公民**：启动失败 / 崩溃 / 主动停止分开判定；游戏意外退出即弹排查面板（结论 + 8 个可执行动作）。
- **数据驱动崩溃诊断**：41 个根节点 / 13 个分类的决策树 JSON，改规则不改代码，每条结论都带日志证据行号。
- **离线可用**：版本清单与加载器清单有磁盘缓存，断网时仍能打开已装实例。
- **可复现**：四端版本号同源校验（`:core:checkVersion`）+ 断言式 UI 自检（不靠人眼看截图）。

## 快速开始

### 安装（普通玩家）

1. 到 [Releases](https://github.com/eydhs2/Dendrite-Launcher/releases) 下载当前预览版的两种产物之一：
   - **安装版**：`Dendrite-Launcher-<版本>-x64-setup.exe`（NSIS，当前用户安装，无需管理员）；
   - **便携版**：`Dendrite-Launcher-<版本>-portable-x64.zip`（解压即用，可选自带 `jre/`）。
2. 校验下载：同页面的 `SHA256SUMS.txt` 是这两个产物的 SHA-256。
3. 首次启动会创建配置目录，并把默认游戏目录指向 `%APPDATA%\.minecraft`（已存在则直接复用，**不会**清空任何东西）。

| 想找的东西 | 位置 | 覆盖方式 |
| --- | --- | --- |
| 启动器配置、账号、日志、锁 | `%APPDATA%\DendriteLauncher` | 环境变量 `DENDRITE_HOME` |
| 游戏文件（`.minecraft`） | 默认 `%APPDATA%\.minecraft` | `DENDRITE_GAME_DIR`，或配置里的 `gameDirectory` |

便携模式：在可执行文件同目录放一个 `portable.txt`，配置目录变为 `<程序目录>/dendrite-data`。

### 从源码构建

环境要求：

| 组件 | 版本 | 备注 |
| --- | --- | --- |
| JDK | 21（本项目锁定 `C:/Program Files/Java/jdk-21.0.10`） | `gradle.properties` 写死了 `org.gradle.java.home`，禁用自动下载 |
| Gradle | 8.14.2（仓库自带 wrapper） | 可离线运行 |
| Rust | 1.9x + MSVC 工具链 | 需 VS Build Tools + Windows SDK（仅 `ui/` 需要） |
| Node / pnpm | 24 / 11 | 仅 `ui/` 需要 |

`protoc` **无需预装**：Java 侧由 `protobuf-gradle-plugin` 自动下载，Rust 侧由 `protoc-bin-vendored` 内嵌。

```bash
./gradlew :core:build          # 编译 Core + 全部单元测试
./gradlew :core:fatJar         # 单文件可执行 jar（Rust 外壳启动的就是它）
./gradlew :core:checkVersion   # 校验四端版本号一致

pnpm --dir ui install
pnpm --dir ui build            # tsc 严格模式 + vite build → ui/dist

# 开发态运行（先构建 frontendDist，再拉起 Core 子进程 + 窗口）
cargo run --manifest-path ui/src-tauri/Cargo.toml

# 出安装包 / 便携版：先把 Core jar 放进 Tauri resources，再打包
./gradlew :core:stageCoreJar
pnpm --dir ui tauri build
```

一条命令出安装包 + 便携版 + 校验和（含测试与版本校验）：

```powershell
pwsh -File scripts/build-release.ps1
```

构建、测试、UI 自检、端到端冒烟与排错的完整说明见 [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md)；
发版细节见 [`docs/RELEASE.md`](docs/RELEASE.md)。

## 文档导航

完整索引（按角色与阶段分组）在 [`docs/README.md`](docs/README.md)。

| 文档 | 内容 |
| --- | --- |
| [`docs/README.md`](docs/README.md) | 文档总索引：从哪篇开始读 |
| [`docs/FEATURES.md`](docs/FEATURES.md) | 功能现状：现在能做什么、哪些没做、已知限制 |
| [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) | 进程拓扑、启动握手、鉴权、双目录模型 |
| [`docs/PROTOCOL.md`](docs/PROTOCOL.md) | 7 个服务 / 51 个 RPC 的状态与流式约定 |
| [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md) | 构建、测试、UI 自检、端到端冒烟、排错 |
| [`docs/RELEASE.md`](docs/RELEASE.md) | 出包、产物布局、发版检查清单 |
| [`docs/HANDOFF.md`](docs/HANDOFF.md) | 交接文档：现状、验证证据、剩余目标、踩坑清单（新会话先读） |
| [`docs/ROADMAP.md`](docs/ROADMAP.md) | HMCL 功能面盘点与里程碑（到 RC） |
| [`docs/OPTIMIZATION-GOALS.md`](docs/OPTIMIZATION-GOALS.md) | 下一阶段目标（对标 HMCL 并超越） |
| [`DESIGN.md`](DESIGN.md) | 设计系统唯一真相：令牌、组件、页面骨架、Do's & Don'ts |
| [`PRODUCT.md`](PRODUCT.md) | 产品上下文：给谁用、要完成什么、约束 |
| [`PROJECT_REQUIREMENTS.md`](PROJECT_REQUIREMENTS.md) | 需求与架构基线：决策记录、风险矩阵、验收标准 |
| [`proto/launcher.proto`](proto/launcher.proto) | 唯一协议源，双端代码生成 |

## 许可与免责

- **代码**：以 **GNU Affero General Public License v3.0** 发布，全文见 [`LICENSE`](LICENSE)。
- **品牌资产**：名称 "Dendrite Launcher"、Logo / 图标族、视觉母题「信号沿分支传递」、彩蛋文案与
  `BRAND.md` 中的品牌定义 **All Rights Reserved**。代码与品牌不冲突——AGPL 管代码，ARR 管品牌；
  fork 发布衍生版时必须替换品牌资产与名称。详见 [`BRAND.md`](BRAND.md) 与 [`TRADEMARKS.md`](TRADEMARKS.md)。
- **非官方**：本项目与 Mojang Studios / Microsoft 无隶属或授权关系；不代为同意 Minecraft EULA，
  使用正版账号与合规联机的责任在用户。
- **不分发游戏本体**：安装包与便携版只含启动器自身文件；客户端、库、资源、加载器、模组均在运行时下载并校验。
- **无担保**：按「现状」提供。完整的免责与服务条款在启动器内「服务条款」页（`?page=terms`）与 [`LICENSE`](LICENSE) 中。

---

## 技术细节

以下内容偏开发与实现，按需展开。

<details>
<summary><strong>架构与分层</strong></summary>

| 层 | 技术 | 职责 |
| --- | --- | --- |
| UI 外壳 | Rust + Tauri 2 + WebView2 / WKWebView | 原生无边框窗口（自绘标题栏）、Core 进程托管、IPC |
| 前端 | React 19 + TypeScript + Vite | **Fluent 2 设计系统**（石墨仪器世界值、`--ds-*` 令牌、SVG 图标、可换主题） |
| 通信 | gRPC over HTTP/2（`tonic` ↔ `grpc-java`） | 7 个服务、51 个 RPC（其中 8 个 server-streaming） |
| 核心 | Java 21（无 JavaFX / AWT / Swing） | 下载、加载器安装、游戏启动、崩溃诊断、账号、Modrinth + CurseForge 内容 |
| 许可 | 代码 AGPL-3.0；品牌资产 All Rights Reserved（见 [`BRAND.md`](BRAND.md)） | |

**为什么是这套架构：**

1. **UI 与重 IO 解耦**：大文件下载、Forge 安装器的 CPU 抖动不再卡住渲染线程。
2. **启动器不再被 JVM 绑死**：Tauri 外壳是原生二进制。即使机器上没装 Java，UI 也能起来并给出修复指引——这是「急救包」的前提。
3. **诊断算法可独立演进**：崩溃引擎是纯函数模块，不依赖 gRPC / UI，可用 fixture 做纯单元测试。

</details>

<details>
<summary><strong>目录结构</strong></summary>

```text
dendrite-launcher/
├── PROJECT_REQUIREMENTS.md      # 需求与架构基线（含风险矩阵、验收标准）
├── docs/                        # 操作型文档（功能现状 / 架构 / 协议 / 开发）
├── proto/launcher.proto         # 唯一协议源，双端代码生成
├── core/                        # Java 21 无头核心
│   ├── build.gradle
│   └── src/
│       ├── main/java/org/dendrite/core/
│       │   ├── CoreMain.java            # 进程入口：加锁 → 加载规则 → 启动 gRPC → 握手
│       │   ├── fs/DataRoot.java         # 数据目录解析 + OS 级单写者锁
│       │   ├── grpc/                    # 服务端骨架、令牌鉴权、服务实现
│       │   ├── download/                # 多线程分块下载 + 断点续传 + SHA1 + BMCLAPI 镜像
│       │   ├── java/                    # Java 运行时探测与适配评分
│       │   ├── crash/                   # 崩溃诊断决策树引擎（纯算法）
│       │   ├── install/                 # 原版 / 加载器安装与加载器目录
│       │   ├── launch/                  # 启动命令构造、进程管理、署名与标记
│       │   ├── auth/                    # 离线 / 外置认证（authlib-injector）
│       │   ├── instance/                # 实例存储与详情推断
│       │   ├── content/                 # Modrinth 模组生态客户端
│       │   └── smoke/                   # 端到端冒烟客户端
│       ├── main/resources/
│       │   ├── crash/crash-tree-v1.json # 数据化规则（改规则不改代码）
│       │   └── logback.xml
│       └── test/java/                   # 单元测试
├── ui/                          # Tauri 外壳 + React 前端
└── .reference/                  # 本地参考资料（不入版本库）
```

</details>

<details>
<summary><strong>Core 的运行契约</strong></summary>

Rust 侧拉起 Core 后，从 **stdout** 读取一行握手信息：

```text
DENDRITE_CORE_READY {"port":52341,"pid":8123,"protocol":"v1","token":"ca4c8e22…"}
```

- 端口为 `0`（系统分配），天然规避端口冲突与多开问题。
- 所有日志走 **stderr**，stdout 只有握手行与协议数据。
- 之后每个 RPC 必须带 `dendrite-token` metadata，否则 `UNAUTHENTICATED`——本机其它进程无法越权调用。

环境变量：

| 变量 | 作用 |
| --- | --- |
| `DENDRITE_CORE_TOKEN` | 访问令牌；未设置时自动生成并写入握手行 |
| `DENDRITE_CORE_PORT` | 期望端口，默认 `0` |
| `DENDRITE_HOME` | 数据根目录 |
| `DENDRITE_PARENT_PID` | 父进程 PID，Core 会看门狗监控，父进程消失即自杀 |

</details>

<details>
<summary><strong>配置目录与游戏目录</strong></summary>

与 HMCL 一致，启动器把两个根分开，玩家已有的 `.minecraft` 可以直接复用。

**启动器配置目录**（`config_root`）

| 平台 | 默认 |
| --- | --- |
| Windows | `%APPDATA%\DendriteLauncher` |
| macOS | `~/Library/Application Support/DendriteLauncher` |
| Linux | `~/.dendrite` |
| 便携 | `<程序目录>\dendrite-data` |

内容：`.dendrite.lock`、`config.json`、`accounts.json`、`jre/`、`logs/`
优先级：`DENDRITE_HOME` → `portable.txt` → 平台默认

**游戏目录**（`data_root`，即 `.minecraft`，**可改变**）

| 平台 | 默认 |
| --- | --- |
| Windows | `%APPDATA%\.minecraft` |
| macOS | `~/Library/Application Support/minecraft` |
| Linux | `~/.minecraft` |

内容：`versions/ libraries/ assets/ mods/ config/ saves/ crash-reports/ logs/`
优先级：`DENDRITE_GAME_DIR` → `config.json` 的 `gameDirectory` → 平台默认

版本隔离默认开启：`mods/config/saves/resourcepacks/shaderpacks` 位于
`versions/<id>/` 内，多实例互不干扰（与 HMCL 的版本隔离行为一致）。
详见 [`PROJECT_REQUIREMENTS.md` 附录 B](PROJECT_REQUIREMENTS.md)。

</details>

<details>
<summary><strong>版本号规范</strong></summary>

严格 **SemVer 2.0.0**：`MAJOR.MINOR.PATCH[-PRERELEASE][+BUILD]`，
预发布后缀允许 `alpha` / `alpha.N` / `beta` / `beta.N` / `rc` / `rc.N` / `preview` / `preview.N`。

唯一来源是 `gradle.properties` 的 `dendrite.version`；Core 运行时通过 Gradle 生成的
`build-info.properties` 读取，不再硬编码。其余三处（`Cargo.toml`、`tauri.conf.json`、
`package.json`）由任务强制校验同源，不一致直接构建失败：

```bash
./gradlew :core:checkVersion
```

</details>

<details>
<summary><strong>启动署名与标记</strong></summary>

每次启动游戏都会往 JVM 参数里写入两组信息（见 `LauncherBrand` 与 `LaunchMark`）：

```text
# 署名：Minecraft 官方约定的品牌参数，游戏会写进日志与崩溃报告
-Dminecraft.launcher.brand=Dendrite Launcher
-Dminecraft.launcher.version=1.0.0-preview.9
-Dminecraft.launcher.brand.url=…

# 标记：自有命名空间，含每次启动唯一的 sessionId
-Ddendrite.launcher.brand / .version / .signature
-Ddendrite.launcher.session=<uuid>    # 反查进程 / 已运行检测 / 孤儿清理
-Ddendrite.launcher.instance=<实例 ID>
```

同时以环境变量 `DENDRITE_LAUNCH_ID` 注入一份，即使启动参数被包装脚本改写也能继承。

</details>

<details>
<summary><strong>账号与外置认证</strong></summary>

| 类型 | 状态 | 说明 |
| --- | --- | --- |
| 离线账号 | 可用 | UUID 由 `OfflinePlayer:<name>` 派生，与官方启动器 / HMCL 完全一致 |
| 外置认证 | 可用 | authlib-injector / Yggdrasil：登记服务器 → 用户名密码登录 → 启动时自动注入 `-javaagent` |
| 微软正版 | 可用（官方已批准 AppID，无需自建应用） | 标准 OAuth 2.0：本机回调 + PKCE，或设备码；内置 Mojang AppID allow list 已批准的客户端，用户无需自行配置（环境变量 `DENDRITE_MS_CLIENT_ID` 可覆盖为自定义应用） |

外置认证的使用流程：

```text
AddExternalServer(api_root)  → 探测 meta，记录服务器名与注册页
AddExternalAccount(username, password) → POST /authserver/authenticate 换取令牌
LaunchGame → 自动带上 -javaagent:authlib-injector.jar=<api_root>
            与 -Dauthlibinjector.yggdrasil.prefetched=<meta base64>
```

令牌**永不通过 gRPC 回传**，只在 Core 内部用于拼接启动参数。

微软登录的 AppID 准入经过（自建应用的 403 墙 → Mojang AppID allow list 获批记录）与已知风险，
见 [`docs/FEATURES.md` §5.0](docs/FEATURES.md) 与 §5.0.1；相关踩坑记录见
[`docs/HANDOFF.md`](docs/HANDOFF.md)。

</details>

<details>
<summary><strong>构建、测试与冒烟命令</strong></summary>

```bash
./gradlew :core:build          # 编译 + 全部单元测试
./gradlew :core:run            # 启动 Core（会打印 stdout 握手行）
./gradlew :core:smokeClient    # 端到端冒烟：拉子进程 + 真实 gRPC 调用
./gradlew printToolchain       # 打印 JDK / Gradle 版本
```

下载器的真实网络测试默认关闭（避免 CI 依赖外网）：

```bash
# PowerShell
$env:DENDRITE_SMOKE="true"; ./gradlew.bat :core:test --tests "*NetworkSmokeTest*"
# Bash
DENDRITE_SMOKE=true ./gradlew :core:test --tests "*NetworkSmokeTest*"
```

</details>

<details>
<summary><strong>开发进度（历史清单）</strong></summary>

> 本清单是阶段一至阶段三的会话内记录，保留作为项目脉络；当前状态以
> [`docs/FEATURES.md`](docs/FEATURES.md) 与 [`docs/ROADMAP.md`](docs/ROADMAP.md) 为准。

- [x] **阶段一**：需求基线、`launcher.proto`（7 服务 / 35 RPC）、双端代码生成验证
- [x] **阶段二 · 下载器**：多线程分块、断点续传、SHA1 校验、BMCLAPI 镜像与官方回退
- [x] **阶段二 · 核心接口**：gRPC 骨架（握手 / 鉴权 / 数据锁）、`GetJavaEnv`、`AnalyzeCrash`
- [x] **阶段二 · 安装器**：`InstallService` 流式安装（Fabric 全链路 + 原版 client/libraries/natives）+ 镜像熔断
- [x] **阶段二 · 启动链路**：`GameService`（命令构造 / 进程管理 / 日志背压 / 退出自动崩溃诊断 / 控制台重连）
- [x] **阶段三**：Tauri 外壳（Core 进程托管 + gRPC 客户端）与界面（可自定义主题）
- [x] **阶段三 · UI/UX 重构**：对齐 HMCL 信息架构（主页启动中心 / 实例管理 / 资源下载 / 账户 / 启动器设置），安装与启动流式进度接入 UI，实例详情编辑 / 克隆 / 删除、Java 选择器、控制台与阶段步进、崩溃诊断联动
- [x] **阶段三 · 高度自定义**：主题色三来源（预设 / 自定义 / 系统强调色）、壁纸四形态（内置 / 本地 / 网络 + 遮暗 + 模糊）、面板透明度、字体与字号缩放、圆角 / 密度 / 动效 / 导航样式
- [x] **服务条款页**：启动器内独立「Dendrite Launcher 服务条款」（非官方声明 / EULA 边界 / 第三方内容责任 / 无担保 / 不可突破的底线 / AGPL），同意记录只存本地
- [x] **阶段三 · 关于页**：一级「关于」页（版本与运行环境 / 数据目录 / 数据与隐私 / 技术构成 / AGPL-3.0 全文 / 素材来源与致谢 / 免责声明），设置页的「关于」标签收敛到该页，`GetSystemInfo` 重新用于展示平台信息
- [x] **阶段二 · 内容生态**：`ContentService`（搜索 / 版本列表 / 模组安装 + 依赖解析 + SHA1 校验）
- [x] **阶段二 · 双内容源**：Modrinth + **CurseForge**（免 Key 镜像开箱即用，配 Key 走官方；下载走公开 CDN）
- [x] **阶段二 · 加载器矩阵**：Fabric + **Quilt**（`MetaLoaderInstaller` 一套代码服务两家）+ **Forge / NeoForge**（跑官方 installer 无头模式；Forge 47.4.28 与 NeoForge 21.1.265 均已实测安装并进入游戏）
- [x] **考古版本兼容层**：Pre-Classic / Classic / Indev / Infdev / Alpha / Beta 分级识别、旧式资源布局（`virtual` / `map_to_resources`）、强制 Java 8、启动阶段识别；官方从未公开的构建（如 Indev）在版本列表标注 **[已失传]** 并给出介绍
- [x] **出站代理**：`DENDRITE_HTTP_PROXY`（或 `-Ddendrite.httpProxy` / 配置 `httpProxy`）统一作用于 Core 的 HttpClient 与官方 installer 子进程，回环地址直连；设置页「下载 → 出站代理」可直接编辑并回显实际生效来源
- [x] **新实例默认值**：设置页「通用」可设默认内存 / 隔离策略 / 窗口尺寸 / 额外参数，越界值由 Core 收敛，只在创建实例时生效
- [x] **多游戏目录管理**：设置页「通用」登记多份 `.minecraft` 并切换（切换自动重启 Core；有游戏在跑时拒绝；旧实例标「版本缺失」）
- [x] **从其它启动器导入**：扫描本机 HMCL / Prism·MultiMC / 官方启动器的游戏目录，一键加入清单（只读目录结构，不导入账号与令牌）
- [x] **下载源策略可视化**：设置页「下载」按 Core 真实镜像规则表列出实际生效的源与回退顺序（只读）
- [x] **阶段二 · 整合包导入**：Modrinth `.mrpack`（本地 + 在线一键导入；含路径穿越防护）+ **CurseForge zip**（本地，按 projectID+fileID 回查文件）
- [x] **阶段二 · 整合包导出**：实例 → 标准 `.mrpack`（`modrinth.index.json` + `overrides/`，`files[]` 恒空不伪造下载地址；日志与存档默认不进包）
- [x] **阶段二 · 本地模组检查**：读 `fabric.mod.json` / `mods.toml` 报「缺前置 / 同模组多份 / 跨加载器 / 坏包」，报告可复制成纯文本
- [x] **阶段二 · 材质/光影**：`InstallMod` + `ContentTarget`，装进 `resourcepacks/` 或 `shaderpacks/`
- [x] **发行工程**：Core jar 内嵌安装包、内置 JRE 优先查找、`scripts/build-release.ps1` 一条命令出包（NSIS + 便携版 + 校验和）
- [x] **首个发行版 `0.4.0-alpha.1`**：安装包与便携版实测可装可跑（已归档到 `dist/previous/`）
- [x] **微软正版登录**：内置已获 Mojang AppID allow list 批准的客户端 + 标准 OAuth 2.0（本机回调 + PKCE / 设备码，无需自建 Azure 应用）；令牌加密落盘（AES-256-GCM + 本机密钥，老明文自动升级）
- [x] **Java 运行时一键安装**：官方 Eclipse Temurin（Adoptium）清单 + **官方 SHA256 校验** + 解压自检，装进配置目录 `jre/`（可随便携版一起带走）；系统装的 Java 不会被删
- [x] **Java 并入设置**：原「Java 管理」一级页面改为 `设置 → Java`（概览 / 下载 Java / 已装运行时三张卡），侧栏少一个入口
- [x] **游戏意外退出排查面板**：异常退出即弹出（主动停止不弹），给出 Core 的诊断结论 + 退出码/时长/版本，并提供 8 个可执行动作（崩溃诊断 / 看日志 / 打开日志位置 / 打开崩溃报告 / 检查 Java / 检查模组冲突 / 调大内存 / 复制排查摘要）
- [x] **资源下载页内容平台化**：左侧筛选（内容源 / 游戏版本 / 加载器 / 分类 / 排序 / 安装目标）+ 右侧卡片网格 + 加载更多 + 详情弹窗；**只借布局与信息密度，不含任何品牌元素**
- [x] **加载器收尾**：LiteLoader（官方 jar + md5 校验）与 Forbric（GitHub Releases installer 无头运行）自动安装器均已接通（`LoaderCatalog.implemented=true`，见 `docs/FEATURES.md` §6.4）
- [x] **按页面代码分割**：9 个页面 + 引导改路由级 `React.lazy`（M8 落地；preview.9 主 chunk 492.02 kB，仍在 500 kB 警告线内）
- [ ] 阶段二 · 剩余：OptiFine 按 mod 使用（官方禁止第三方直链，不做自动安装）、Morrow 只列版本（官方无 installer）、CurseForge 整合包在线浏览与一键导入
- [ ] 阶段五 · 设置面剩余：下载 provider 顺序自定义、HMCL 配置键值迁移、OS 凭据库
- [ ] 阶段四 · UI 剩余：世界/数据包视图、独立游戏设置页、皮肤库
- [ ] 阶段四：离线急救包（只打包启动器 + 用户配置备份，**不含任何游戏文件**——见 `docs/FEATURES.md` §6.6）

</details>
