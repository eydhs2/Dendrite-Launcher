# Dendrite Launcher

> 仓库：https://github.com/eydhs2/Dendrite-Launcher（GitHub 仓库改名完成后生效；改名之前旧地址 .../Aether-Launcher 仍然可用）
> 非官方项目，与 Mojang Studios / Microsoft 无关联

跨语言架构的 Minecraft 启动器：**Rust (Tauri) 前端 + Java 21 无头核心**，两者通过 **gRPC** 通信。

| 层 | 技术 | 职责 |
| --- | --- | --- |
| UI 外壳 | Rust + Tauri 2 + WebView2/WKWebView | 原生无边框窗口（自绘标题栏）、Core 进程托管、IPC |
| 前端 | React 19 + TypeScript + Vite | **Material Design 3** 界面：OKLCH 色彩引擎、SVG 图标、可自定义主题 |
| 通信 | gRPC over HTTP/2（`tonic` ↔ `grpc-java`） | 7 个服务、37 个 RPC；**全部可用** |
| 核心 | Java 21（无 JavaFX/AWT/Swing） | 下载、加载器安装、游戏启动、崩溃诊断、账号、Modrinth + CurseForge 内容 |
| 许可 | 代码 AGPL-3.0；品牌资产 All Rights Reserved（见 [BRAND.md](BRAND.md)） | |

> **当前版本：`1.0.0-beta.3`（构建测试版，未正式发布）**
> 安装包与便携版在 `dist/`，发行说明见 `dist/RELEASE-NOTES-1.0.0-beta.3.md`；上一版产物归档在 `dist/previous/`。
> 出包方式见 [`docs/RELEASE.md`](docs/RELEASE.md)。

> **文档索引**
> - 功能现状（能做什么 / 哪些还没接线）：[`docs/FEATURES.md`](docs/FEATURES.md)
> - 架构与进程模型：[`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)
> - gRPC 协议与 RPC 状态表：[`docs/PROTOCOL.md`](docs/PROTOCOL.md)
> - 构建 / 测试 / 冒烟 / 排错：[`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md)
> - 发版与打包：[`docs/RELEASE.md`](docs/RELEASE.md)
> - 路线图（到 RC 的里程碑）：[`docs/ROADMAP.md`](docs/ROADMAP.md)
> - 交接文档（新会话先读这篇）：[`docs/HANDOFF.md`](docs/HANDOFF.md)
> - 新会话启动 Prompt：[`docs/PROMPT-NEXT-SESSION.md`](docs/PROMPT-NEXT-SESSION.md)
> - 需求与架构基线：[`PROJECT_REQUIREMENTS.md`](PROJECT_REQUIREMENTS.md)
> - 唯一协议源：[`proto/launcher.proto`](proto/launcher.proto)

## 版本号规范

严格 **SemVer 2.0.0**：`MAJOR.MINOR.PATCH[-PRERELEASE][+BUILD]`，
预发布后缀允许 `alpha` / `alpha.N` / `beta` / `beta.N` / `rc` / `rc.N` / `preview` / `preview.N`。

唯一来源是 `gradle.properties` 的 `dendrite.version`；Core 运行时通过 Gradle 生成的
`build-info.properties` 读取，不再硬编码。其余三处（`Cargo.toml`、`tauri.conf.json`、
`package.json`）由任务强制校验同源，不一致直接构建失败：

```bash
./gradlew :core:checkVersion
```

## 启动署名与标记

每次启动游戏都会往 JVM 参数里写入两组信息（见 `LauncherBrand` 与 `LaunchMark`）：

```
# 署名：Minecraft 官方约定的品牌参数，游戏会写进日志与崩溃报告
-Dminecraft.launcher.brand=Dendrite Launcher
-Dminecraft.launcher.version=1.0.0-beta.3
-Dminecraft.launcher.brand.url=…

# 标记：自有命名空间，含每次启动唯一的 sessionId
-Ddendrite.launcher.brand / .version / .signature
-Ddendrite.launcher.session=<uuid>    # 反查进程 / 已运行检测 / 孤儿清理
-Ddendrite.launcher.instance=<实例 ID>
```

同时以环境变量 `DENDRITE_LAUNCH_ID` 注入一份，即使启动参数被包装脚本改写也能继承。

## 账号与外置认证

| 类型 | 状态 | 说明 |
| --- | --- | --- |
| 离线账号 | ✅ | UUID 由 `OfflinePlayer:<name>` 派生，与官方启动器/HMCL 完全一致 |
| 外置认证 | ✅ | authlib-injector / Yggdrasil：登记服务器 → 用户名密码登录 → 启动时自动注入 `-javaagent` |
| 微软正版 | ✅ | 官方第一方 client id + `login.live.com` 旧版授权码（免 Azure 注册 / Xbox 白名单）；首登粘贴回调网址 |

外置认证的使用流程：

```
AddExternalServer(api_root)  → 探测 meta，记录服务器名与注册页
AddExternalAccount(username, password) → POST /authserver/authenticate 换取令牌
LaunchGame → 自动带上 -javaagent:authlib-injector.jar=<api_root>
            与 -Dauthlibinjector.yggdrasil.prefetched=<meta base64>
```

令牌**永不通过 gRPC 回传**，只在 Core 内部用于拼接启动参数。

---

## 为什么是这套架构

1. **UI 与重 IO 解耦**：大文件下载、Forge 安装器的 CPU 抖动不再卡住渲染线程。
2. **启动器不再被 JVM 绑死**：Tauri 外壳是原生二进制。即使机器上没装 Java，UI 也能起来并给出修复指引——这是"急救包"的前提。
3. **诊断算法可独立演进**：崩溃引擎是纯函数模块，不依赖 gRPC / UI，可用 fixture 做纯单元测试。

---

## 目录结构

```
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
├── ui/                          # Tauri 外壳 + React 前端（阶段 3）
└── .reference/                  # 本地参考资料（不入版本库）
```

---

## 构建与运行

```bash
./gradlew :core:build          # 编译 + 全部单元测试
./gradlew :core:run            # 启动 Core（会打印 stdout 握手行）
./gradlew :core:smokeClient    # 端到端冒烟：拉子进程 + 真实 gRPC 调用
./gradlew printToolchain       # 打印 JDK / Gradle 版本
```

### 环境要求

| 项 | 版本 |
| --- | --- |
| JDK | 21（`gradle.properties` 已锁定路径） |
| Gradle | 8.14.2（Wrapper） |
| Rust | 1.9x + MSVC（仅 `ui/` 需要） |
| Node | 24 + pnpm 11（仅 `ui/` 需要） |

`protoc` **无需预装**：Java 侧由 `protobuf-gradle-plugin` 自动下载，Rust 侧由 `protoc-bin-vendored` 内嵌。

### 网络冒烟测试

下载器的真实网络测试默认关闭（避免 CI 依赖外网）：

```bash
# PowerShell
$env:DENDRITE_SMOKE="true"; ./gradlew.bat :core:test --tests "*NetworkSmokeTest*"
# Bash
DENDRITE_SMOKE=true ./gradlew :core:test --tests "*NetworkSmokeTest*"
```

---

## Core 的运行契约

Rust 侧拉起 Core 后，从 **stdout** 读取一行握手信息：

```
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

## 目录规范：配置与游戏文件分离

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
详见 [PROJECT_REQUIREMENTS.md 附录 B](PROJECT_REQUIREMENTS.md)。

---

## 进度

- [x] **阶段一**：需求基线、`launcher.proto`（7 服务 / 35 RPC）、双端代码生成验证
- [x] **阶段二 · 下载器**：多线程分块、断点续传、SHA1 校验、BMCLAPI 镜像与官方回退
- [x] **阶段二 · 核心接口**：gRPC 骨架（握手 / 鉴权 / 数据锁）、`GetJavaEnv`、`AnalyzeCrash`
- [x] **阶段二 · 安装器**：`InstallService` 流式安装（Fabric 全链路 + 原版 client/libraries/natives）+ 镜像熔断
- [x] **阶段二 · 启动链路**：`GameService`（命令构造 / 进程管理 / 日志背压 / 退出自动崩溃诊断 / 控制台重连）
- [x] **阶段三**：Tauri 外壳（Core 进程托管 + gRPC 客户端）与 Material Design 3 界面（可自定义主题）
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
- [x] **微软正版登录**：官方第一方 client id + `login.live.com` 旧版授权端点（不用注册 Azure 应用、不走 Xbox 白名单）；首登粘贴回调网址，之后靠 refresh token 静默续期；**令牌加密落盘**（AES-256-GCM + 本机密钥，老明文自动升级）
- [x] **Java 运行时一键安装**：官方 Eclipse Temurin（Adoptium）清单 + **官方 SHA256 校验** + 解压自检，装进配置目录 `jre/`（可随便携版一起带走）；系统装的 Java 不会被删
- [x] **Java 并入设置**：原「Java 管理」一级页面改为 `设置 → Java`（概览 / 下载 Java / 已装运行时三张卡），侧栏少一个入口
- [x] **游戏意外退出排查面板**：异常退出即弹出（主动停止不弹），给出 Core 的诊断结论 + 退出码/时长/版本，并提供 8 个可执行动作（崩溃诊断 / 看日志 / 打开日志位置 / 打开崩溃报告 / 检查 Java / 检查模组冲突 / 调大内存 / 复制排查摘要）
- [x] **资源下载页内容平台化**：左侧筛选（内容源 / 游戏版本 / 加载器 / 分类 / 排序 / 安装目标）+ 右侧卡片网格 + 加载更多 + 详情弹窗；**只借布局与信息密度，不含任何品牌元素**
- [ ] 阶段二 · 剩余：LiteLoader/OptiFine/Forbric/Morrow 自动安装器、CurseForge 整合包在线浏览与一键导入
- [ ] 阶段五 · 设置面剩余：下载 provider 顺序自定义、HMCL 配置键值迁移、OS 凭据库
- [ ] 阶段四 · UI 剩余：世界/数据包视图、独立游戏设置页、皮肤库、按页面代码分割
- [ ] 阶段四：离线急救包（只打包启动器 + 用户配置备份，**不含任何游戏文件**——见 `docs/FEATURES.md §6.6`）

## 许可

以 **GNU Affero General Public License v3.0** 发布，全文见 [LICENSE](LICENSE)。

**代码 AGPL-3.0；品牌资产 All Rights Reserved（见 [BRAND.md](BRAND.md)）。** 名称 "Dendrite Launcher"、Logo/图标族、视觉母题「信号沿分支传递」、彩蛋文案与 `docs/design/` 中的品牌定义不在 AGPL-3.0 的授权范围内：fork 者发布衍生版时必须替换品牌资产与名称，代码本身仍可继续按 AGPL-3.0 使用与分发（两者不冲突：AGPL 管代码，ARR 管品牌）。名称与标识的使用政策见 [TRADEMARKS.md](TRADEMARKS.md)。
