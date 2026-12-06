# Dendrite Launcher — 项目需求与架构规格书

| 项目 | 内容 |
| --- | --- |
| 文档版本 | v1.0（阶段 1 交付物） |
| 状态 | 生效中 — 作为后续阶段 2/3/4 的唯一需求基线 |
| 架构代号 | `Rust(Tauri) UI + Java 21 Headless Core over gRPC` |
| 对标产品 | [HMCL (Hello Minecraft! Launcher)](https://github.com/HMCL-dev/HMCL) |
| 协议 | AGPL-3.0 |
| 替代关系 | 本文件**废止**此前的 JavaFX 单体架构（`launcher/` 模块冻结为 legacy） |

---

## 目录

- [0. 阅读指引](#0-阅读指引)
- [1. 为什么是这个架构（决策记录）](#1-为什么是这个架构决策记录)
  - [为什么是 gRPC，而不是别的](#为什么是-grpc而不是别的)
- [2. 架构总览](#2-架构总览)
- [3. 架构可行性推演（核心章节）](#3-架构可行性推演核心章节)
  - [3.1 风险矩阵](#31-风险矩阵)
  - [3.2 已实测的环境结论](#32-已实测的环境结论)
  - [3.3 尚存的开放性技术风险](#33-尚存的开放性技术风险)
- [4. 技术栈锁定](#4-技术栈锁定)
- [5. HMCL 级功能矩阵（硬性指标）](#5-hmcl-级功能矩阵硬性指标)
  - [5.1 环境与实例管理](#51-环境与实例管理)
  - [5.2 加载器矩阵（自动下载与安装）](#52-加载器矩阵自动下载与安装)
  - [5.3 下载与镜像](#53-下载与镜像)
  - [5.4 Modrinth / CurseForge 模组生态](#54-modrinth--curseforge-模组生态)
  - [5.5 账号系统](#55-账号系统)
  - [5.6 崩溃诊断（特色能力）](#56-崩溃诊断特色能力)
  - [5.7 启动与运行时](#57-启动与运行时)
- [6. 崩溃诊断引擎设计（独立算法模块）](#6-崩溃诊断引擎设计独立算法模块)
- [7. 仓库结构（目标态）](#7-仓库结构目标态)
- [8. gRPC 协议设计原则](#8-grpc-协议设计原则)
- [9. 非功能需求](#9-非功能需求)
  - [9.1 性能预算](#91-性能预算)
  - [9.2 安全要求（**P0，不可妥协**）](#92-安全要求p0不可妥协)
  - [9.3 可观测性](#93-可观测性)
- [10. 阶段计划与验收](#10-阶段计划与验收)
- [11. 待确认项（阻塞后续阶段，不阻塞本阶段）](#11-待确认项阻塞后续阶段不阻塞本阶段)
- [12. 非目标（明确不做）](#12-非目标明确不做)
- [附录 A：Proto 服务总览](#附录-aproto-服务总览)
- [附录 B：目录规范（与 HMCL 对齐的双目录模型）](#附录-b目录规范与-hmcl-对齐的双目录模型)
  - [B.1 启动器配置目录（`config_root`）](#b1-启动器配置目录config_root)
  - [B.2 游戏目录（`data_root`，即 `.minecraft`）](#b2-游戏目录data_root即-minecraft)
  - [B.3 为什么这样分](#b3-为什么这样分)
- [附录 C：版本号与启动署名规范](#附录-c版本号与启动署名规范)
  - [C.1 版本号](#c1-版本号)
  - [C.2 启动署名与标记](#c2-启动署名与标记)
- [附录 D：错误码速查](#附录-d错误码速查)
- [附录 E：双端构建配置（已在阶段 1 实测通过）](#附录-e双端构建配置已在阶段-1-实测通过)
  - [E.1 Java 侧 —— `core/build.gradle`](#e1-java-侧--corebuildgradle)
  - [E.2 Rust 侧 —— `ui/src-tauri/`](#e2-rust-侧--uisrc-tauri)
  - [E.3 阶段 1 验证记录（全部为真实执行结果）](#e3-阶段-1-验证记录全部为真实执行结果)
- [附录 F：阶段 2 进度（下载器已完成）](#附录-f阶段-2-进度下载器已完成)
  - [F.1 已交付](#f1-已交付)
  - [F.2 真实网络冒烟实测结果](#f2-真实网络冒烟实测结果)
  - [F.3 离线测试覆盖](#f3-离线测试覆盖)
  - [F.4 阶段 2 已完成（gRPC 骨架 + GetJavaEnv + AnalyzeCrash）](#f4-阶段-2-已完成grpc-骨架--getjavaenv--analyzecrash)
  - [F.5 阶段 2 已完成（InstallService 流式安装）](#f5-阶段-2-已完成installservice-流式安装)
  - [F.6 阶段 2 已完成（InstallGame + GameService 启动链路）](#f6-阶段-2-已完成installgame--gameservice-启动链路)
  - [F.7 本阶段修掉的三个真实缺陷（均由端到端测试发现）](#f7-本阶段修掉的三个真实缺陷均由端到端测试发现)
  - [F.8 阶段 3 已完成（Tauri 外壳 + Material Design 3 界面）](#f8-阶段-3-已完成tauri-外壳--material-design-3-界面)
  - [F.9 内容生态已完成（`ContentService`：Modrinth 搜索与模组安装）](#f9-内容生态已完成contentservicemodrinth-搜索与模组安装)
  - [F.10 CurseForge 内容源与首个发行版（0.4.0-alpha.1）](#f10-curseforge-内容源与首个发行版040-alpha1)
  - [F.11 UI/UX 打磨（伪 3D 头像 / 实例图标 / 选项布局）](#f11-uiux-打磨伪-3d-头像--实例图标--选项布局)
  - [F.12 Quilt 安装器 + 整合包导入 + 材质/光影安装](#f12-quilt-安装器--整合包导入--材质光影安装)
  - [F.13 尚未完成](#f13-尚未完成)

## 0. 阅读指引

> **本文件是「为什么这么做」的设计基线**（决策记录、取舍、风险矩阵、验收标准）。
> 「现在实际是什么样、怎么跑、怎么改」请查 [`docs/`](docs/README.md)：
> 功能现状 → `docs/FEATURES.md` · 架构 → `docs/ARCHITECTURE.md` ·
> 协议 → `docs/PROTOCOL.md` · 开发 → `docs/DEVELOPMENT.md`。
> 两者冲突时以**代码**为准，其次是 `docs/`。

| 你是 | 请先读 |
| --- | --- |
| 架构评审者 | §3 可行性推演 → §8 协议原则 |
| Java 后端开发 | §5 功能矩阵 → §7 崩溃引擎 → §10 阶段计划 |
| Rust / 前端开发 | §2 进程模型 → §8 协议原则 → §9.2 安全 |
| 打包 / 发布 | §9 非功能需求 → 阶段 4 |

**一句话概括**：UI 用 Rust + Web 做，跑在用户的桌面上；所有"脏活"——探 Java、下文件、装加载器、拼启动参数、盯崩溃——全部交给一个无头的 Java 21 进程；两者之间只用 gRPC 说话。

---

## 1. 为什么是这个架构（决策记录）

抛弃 JavaFX 单体的**真正动机**不是"想用新技术"，而是解决三个旧架构的硬伤：

1. **UI 卡顿与后端相互污染**：JavaFX 单进程里，一次大文件下载或 Forge 安装器的 CPU 抖动会直接卡住渲染线程，HMCL 至今仍有此类投诉。拆进程后，UI 的 60fps 与后端的重 IO 彻底解耦。
2. **启动器不该被 JVM 绑死**：JavaFX 需要 JRE 才能启动 UI，用户"启动器都打不开"是最高频的劝退点。现在 Tauri 外壳自身是原生二进制，即使 Java 完全没装/K 挂了，UI 仍能起来并给出**修复指引**——这直接催生了阶段 4 的"急救包"。
3. **崩溃诊断等算法要能单独演进**：需求明确要求"剥离 UI 层，作为独立算法模块"。独立进程 + 独立模块让算法可以用 fixture 做纯单元测试，也能脱离启动器被别的工具复用。

### 为什么是 gRPC，而不是别的

| 方案 | 流式 | 类型安全 | 故障隔离 | 结论 |
| --- | --- | --- | --- | --- |
| 同进程 JNI / JNA | — | 弱 | ✗ JVM 崩则 UI 崩 | ✗ |
| stdio + JSON-RPC | 伪流式（管道阻塞） | ✗ 手写 | ✓ | 仅适合极简场景 |
| **独立进程 + gRPC** | ✓ 原生 server-streaming + HTTP/2 流控 | ✓ proto 双端生成 | ✓ | **采用** |
| 本地 HTTP + SSE | ✓ | 中 | ✓ | 次于 gRPC（无双向、无强类型） |

代价我们也认了：多一次本地 IPC、多一套进程生命周期管理、多一层 proto 代码生成。**§3 的 6 条硬约束就是为这些代价准备的。**

---

## 2. 架构总览

```text
┌──────────────────────────────────────────────────────────────┐
│  Tauri Shell (Rust)  ── 无边框 · 毛玻璃 · 交通灯 · 原生窗口    │
│  ┌────────────────────────────────────────────────────────┐  │
│  │  WebView2 / WKWebView  ←  React + TS + Tailwind         │  │
│  │  启动 / 实例 / 下载 / 设置 / 崩溃报告 五大视图           │  │
│  └────────────────────────────────────────────────────────┘  │
│  tauri::command  →  #[tauri::command] async fn …            │
│  共享 Channel<tonic::transport::Channel>（可廉价 clone）      │
└───────────────────────────┬──────────────────────────────────┘
                            │ gRPC over HTTP/2
                            │ 127.0.0.1:<ephemeral> + token 拦截器
                            │ 未加密（loopback）+ 共享密钥鉴权
┌───────────────────────────┴──────────────────────────────────┐
│  Java 21 Headless Core（`java -jar core.jar --stdio-handshake`）│
│  ┌──────────────┬──────────────┬──────────────┬────────────┐ │
│  │ install      │ launch       │ crash-engine │ auth       │ │
│  │ 版本/加载器   │ 参数构造/进程 │ 决策树诊断    │ MS OAuth   │ │
│  ├──────────────┴──────────────┴──────────────┴────────────┤ │
│  │ infra: 镜像下载(多线程+SHA1+断点续传) · 数据目录锁 · 日志  │ │
│  └──────────────────────────────────────────────────────────┘ │
└──────────────────────────────────────────────────────────────┘
                            │ ProcessBuilder
                            ▼
                  Minecraft JVM（游戏本体）
```

**关键边界**：Java Core **不持有任何 UI 概念**（无 JavaFX、无 AWT、无 Swing），只有 gRPC + 领域模型。这样它才能：被 jlink 裁剪到 ~45MB、被 GraalVM native-image 纳管（未来）、被急救包以 `--rescue` 模式复用。

---

## 3. 架构可行性推演（核心章节）

结论先行：**架构可行，但"可行"的前提是下面 6 条硬约束在阶段 2/3 落地。** 不落实这 6 条，这套架构会在真实用户机器上以"进程残留、启动卡 3 秒、控制台刷屏卡死"的形式崩掉。

### 3.1 风险矩阵

| # | 风险 | 严重度 | 影响 | 对策（必须实现） |
| --- | --- | --- | --- | --- |
| R1 | JVM 冷启动空窗 | 中 | Tauri 100ms 就绪，Core 需 800–1500ms，出现"点了没反应" | 启动即拉起 Core + 骨架屏；`-XX:TieredStopAtLevel=1 -Xshare:auto`；端口与就绪状态经 stdout 握手回传 |
| R2 | **孤儿进程** | **高** | UI 被强杀后 Java 残留、占端口、玩家以为游戏在跑 | 三层保险：① Rust 用 Job Object（Win）/ process group（*nix）托管子进程；② Java 侧 watch 父 PID；③ 心跳超时自杀 |
| R3 | **本地端口被越权调用** | **高** | 任意本机进程可调 `LaunchGame` 传任意 JVM 参数 → 代码执行 | ① 只绑 `127.0.0.1`；② 每次启动生成 256bit 随机 token 经 env 传给 Core，所有 RPC 校验 metadata，不匹配即 `UNAUTHENTICATED`；③ 后续可升级 AF_UNIX/命名管道 |
| R4 | **日志流背压死锁** | **高** | UI 渲染慢 → gRPC 流阻塞 → Core 的读线程阻塞 → 游戏 stdout 管道写满 → **游戏卡死** | Core 侧读游戏输出用**独立线程 + 有界环形缓冲**，消费不上即丢弃中间行并置 `truncated=true`，**绝不阻塞游戏进程** |
| R5 | 取消语义缺失 | 中 | 用户取消安装，后台仍在下 300MB | 客户端可发 `CancelTask(task_id)`；同时监听 `ServerCallStreamObserver.isCancelled()`，取消即释放下载连接与临时文件 |
| R6 | proto 双端漂移 | 中 | Java 与 Rust 生成代码不一致，线上字段错乱 | 单一 `proto/launcher.proto` 源 + CI 校验两端都能生成；破坏性变更只能开 `v2` 包名 |
| R7 | **数据目录并发写** | **高** | 双开启动器同时写 `versions/*.json` → 版本库损坏 | Core 启动即对数据目录取 `.dendrite.lock`（PID + 时间戳），失败则回 `ERROR_CODE_INSTANCE_LOCKED` 并让 UI 提示"已在运行" |
| R8 | 内存开销 | 中 | grpc-java + Netty 常驻约 150–250MB，抢占游戏内存 | `-Xmx256m -XX:MaxMetaspaceSize=128m` + `grpc-netty-shaded`；工作队列用虚拟线程，不用大线程池 |
| R9 | jlink 裁剪踩坑 | 中 | 裁掉 `jdk.unsupported` 后 Netty 的 `sun.misc.Unsafe` 失效，Core 起不来 | jlink 模块白名单固定为 `java.base,java.logging,java.management,java.naming,jdk.unsupported,jdk.crypto.ec`；**打包后跑一次真实冒烟** |
| R10 | 打包体积 | 低 | 用户下载意愿下降 | jlink 定制 JRE ≈45MB + Core ≈8MB + Tauri ≈12MB ≈ **65MB**（HMCL 完整版约 30MB，可接受） |
| R11 | **加载器安装复杂度** | **高** | Forge/NeoForge 安装是真正的工程深水区，通信层只是搬运工 | 见 §5.2：优先实现"直接写 version JSON"路径，Forge 新版本用官方 installer jar 的 headless 模式；每款加载器独立 fixture 测试 |
| R12 | OAuth token 安全 | 中 | token 泄漏可接管玩家账号 | token **只存 Core 侧**，Proto 只回传 `is_valid`/过期时间；落盘用 OS 凭据库（Windows DPAPI / macOS Keychain） |
| R13 | macOS 风格在 Windows 开发 | 中 | 毛玻璃在 Windows 与 macOS 实现差异大 | Windows 用 `Mica/Acrylic`（`window-vibrancy` crate），macOS 用 `NSVisualEffectView`；**交通灯只在 macOS 显示原生的，Windows 绘制等效圆点但保留右侧关闭**（保证可用性优先） |
| R14 | 首次构建耗时 | 低 | 新贡献者劝退 | 已核实：Maven 阿里云镜像 <1s、crates.io 可用；`gradle.properties` 已锁 JDK 21 |

### 3.2 已实测的环境结论

| 项 | 实测结果 |
| --- | --- |
| JDK | `21.0.10` LTS ✅ |
| Gradle | `8.14.2` Wrapper，离线可运行 ✅ |
| Rust | `1.96.0` + MSVC（VS18 / 14.51 / SDK 10.0.28000）→ **实测 `cargo build` 通过** ✅ |
| Node / pnpm | `24.13.0` / `11.7.0` ✅ |
| 网络 | Maven Central / 阿里云 / Modrinth / crates.io 均可达 ✅ |
| `protoc` | 系统未安装 → **Rust 侧用 `protoc-bin-vendored` 内嵌，Java 侧由 Gradle 插件自动下载** ✅ 已规避 |

### 3.3 尚存的开放性技术风险

1. **Forge 1.13+ 的 headless 安装**：官方 installer 支持 `--installClient`，但它会写自己格式的 JSON。需要在阶段 2 实测 3 个版本（1.12.2 / 1.16.5 / 1.21.x）后确定策略。
2. **gRPC 流在 WebView 侧的最终送达**：Rust → 前端采用 Tauri v2 `ipc::Channel` 而非 `emit`，实测在 10k 行/分钟量级的日志下是否丢帧，需在阶段 3 压测。
3. **GraalVM native-image**：Core 无 JavaFX 后可尝试 native 化，启动降至 ~50ms、内存降至 ~40MB。**本项目列为 v1.0 之后的优化项，不作为阶段交付要求。**

---

## 4. 技术栈锁定

| 层 | 选型 | 版本（已核实） | 说明 |
| --- | --- | --- | --- |
| UI 运行时 | Tauri | `2.12.5` | 无边框 + 毛玻璃 |
| 前端 | React 19 + TypeScript + Vite + Tailwind | 最新稳定 | 见 §11 待确认项 |
| Rust ↔ gRPC | `tonic` | `0.14.6` | 需配合 `tonic-prost`（0.14 起 prost 解耦） |
| proto 编译(Rust) | `tonic-prost-build` + `prost` | `0.14.6` / `0.14.4` | build.rs 生成 |
| protoc 内嵌 | `protoc-bin-vendored` | `3.3.0` | 免装 protoc |
| Core | Java | `21.0.10` LTS | 虚拟线程作为并发主力 |
| gRPC 服务端 | `grpc-java` | `1.85.1` | `grpc-netty-shaded` 省依赖 |
| 序列化 | `protobuf-java` | `4.36.2` | 与 Rust prost 使用同一 proto |
| proto 编译(Java) | `protobuf-gradle-plugin` | `0.10.0` | 自动下载 protoc + protoc-gen-grpc-java |
| 构建 | Gradle | `8.14.2` | 多模块 |
| JSON | Gson | `2.11.x` | 沿用已验证选型 |
| 日志 | SLF4J + Logback | `2.0.17` / `1.5.18` | 沿用 |

---

## 5. HMCL 级功能矩阵（硬性指标）

> 判定标准：**"对标 HMCL"意味着日常重度玩家的主流程不能有任何一处需要开 HMCL 才能完成。** 每项给出可验证的验收标准。

### 5.1 环境与实例管理

| # | 功能 | 验收标准 | 阶段 |
| --- | --- | --- | --- |
| F1.1 | 多实例隔离 | 每个实例独立 `mods/ config/ saves/ resourcepacks/ shaderpacks/ logs/`；删除实例只删本目录 | 2 |
| F1.2 | 实例克隆 / 导出 | 克隆生成独立副本；导出为 zip 且可再导入 | 3 |
| F1.3 | 版本隔离粒度 | 支持"版本隔离/全局共享"两种模式 | 2 |
| F1.4 | 内存智能规划 | 依据物理内存 + 已用内存给推荐值，越界时中文提示 | 2 |
| F1.5 | Java 智能探测 | 扫描 `JAVA_HOME`、`PATH`、注册表 `JDK/JRE`、常见安装路径、官方/第三方启动器自带运行时；对每个运行时给出适配评分 | 2 |
| F1.6 | 自动补全 Java | 无合适 Java 时引导下载 Adoptium/MS OpenJDK 对应版本 | 3 |
| F1.7 | 崩溃自动拦截 | 游戏非 0 退出时自动抓 `crash-reports/` 与 stdout，触发诊断 | 2 |

### 5.2 加载器矩阵（自动下载与安装）

加载器清单集中维护在 `core/src/main/java/org/dendrite/core/install/LoaderCatalog.java`，
并通过 `InstallService.ListLoaders` 暴露给 UI（含安装方式分类与已知限制）。
UI 只列「已支持 / 待支持」，不让用户点了才收到 UNIMPLEMENTED。

| 加载器 | 分类 | 来源 | 验收标准 | 状态 |
| --- | --- | --- | --- | --- |
| Vanilla | 元数据 API | 官方 manifest / BMCLAPI | 完整下载 client + libraries + assets | ✅ 已实现 |
| Fabric | 元数据 API | `meta.fabricmc.net` | 列版本 → 装好可启动 | ✅ 已实现 |
| Quilt | 元数据 API | `meta.quiltmc.org` | 同上 | ✅ 已接入 |
| Forge | 官方安装器 | `maven.minecraftforge.net` | 1.12.2 / 1.16.5 / 1.20.1 / 1.21.x 可装可启动 | ⬜ 待实现 |
| NeoForge | 元数据 API | `maven.neoforged.net` | 需处理 installer processors | ⬜ 待实现 |
| Legacy Fabric | 元数据 API | `meta.legacyfabric.net` | 1.8.9 等老版本 | ⬜ 待接入 |
| LiteLoader | 官方安装器 | 官方 | 已停止维护，仅 ≤1.12.2 | ⬜ 待实现 |
| OptiFine | 官方安装器 | 官方 | **版权原因不直链**，引导用户手动放置 jar | ⬜ 待实现 |
| Cleanroom | 元数据 API | 上游 maven | 仅 1.12.2 | ⬜ 待接入 |
| **Forbric** | 跨加载器 | [Ray-T-r/Minecraft-Forbric-mod-loader](https://github.com/Ray-T-r/Minecraft-Forbric-mod-loader) | 运行官方 install jar 生成 `MC版本-forbric` 版本目录 | ⬜ 待实现 |
| **Morrow** | 原生加载器 | [MorrowMC/Morrow](https://github.com/MorrowMC/Morrow) | 官方 agent jar + `.mor` 包放入 mods | ⬜ 待实现 |

#### 两个特殊加载器（已收录 + 决策树已适配）

**Forbric** —— 一个实例里同时运行 Fabric / Forge / NeoForge 三种 mod。
它是加载器本身（不是 mod），官方安装器会生成 `26.2-forbric` 这样的版本目录，
并**刻意把自己标记为 Fabric 版本**，以便启动器的自动装 mod 功能正常工作。

| 特性 | 对本项目的影响 |
| --- | --- |
| 三种 mod 同放一个 `mods/` | 模组扫描不能按加载器分目录 |
| 重复 mod 只运行其中一个 | 选择结果写在 `mods/` 旁的 `forbric-mods.txt` |
| 放宽 mixin 的 `required` 约束 | **同样出现 mixin 报错时含义不同**：说明该 mod 自己设了 require |
| 崩溃后写 `.forbric-kernel/crash-analysis.txt` | 决策树提示用户先看这份嫌疑清单 |
| 已知 bug：NeoForge 版 Sodium 缺 Fabric API 会启动即崩 | 单独的 FATAL 规则，建议装 Fabric API 或换 Fabric 版 Sodium |

**Morrow** —— Rust 原生加载器，mod 用 Rust 编写、编译为原生代码，
经 **Panama FFI + Java Agent + Mixin** 接入游戏，以 `.mor` 包分发。

| 特性 | 对本项目的影响 |
| --- | --- |
| 依赖 Java 21 的 `java.lang.foreign` | Java 版本要求比一般加载器更高 |
| 需要 `--enable-native-access=ALL-UNNAMED` | 缺失时报受限方法告警甚至失败 |
| `.mor` 包按 OS/架构分发 | 装错平台的包会加载失败 |
| 单个 mod 的 Rust panic 被隔离 | 游戏仍可运行，但该 mod 功能失效 |

#### 决策树新增的加载器分流能力

原决策树无法区分「同一个报错在不同加载器下的不同含义」，因此新增两种条件：

```json
{ "loaderIn": ["forbric", "morrow"] }     // 仅在指定加载器下评估
{ "loaderNotIn": ["forbric"] }            // 排除某加载器
```

并据此新增 8 条规则（`forbric-*` / `morrow-*`），同时给通用 `mixin-failure`
加上了 `loaderNotIn: ["forbric"]` 守卫，避免与 Forbric 专属规则重复报错。

**三条工程红线**：
1. 安装必须**可中断、可续传、可校验**（SHA1），失败不留半成品。
2. 安装过程以流式进度回传，UI 必须能看到"第 12/48 个文件 · 3.2MB/s · 剩余 40s"。
3. 加载器安装后必须**实际启动一次**做冒烟，不允许"装完打不开"。

### 5.3 下载与镜像

| # | 功能 | 验收标准 | 阶段 |
| --- | --- | --- | --- |
| F3.1 | BMCLAPI 内置 | `https://bmclapi2.bangbang93.com/` 作为默认镜像，可一键切回官方 | 2 |
| F3.2 | 多源回退 | 主源失败自动降级到备源，并记录原因 | 2 |
| F3.3 | 多线程并发 | 并发下载默认 8 连接（可配 1–32）；同文件分块下载 | 2 |
| F3.4 | 断点续传 | 断网/重启后从字节偏移继续，`.part` 文件保留 | 2 |
| F3.5 | SHA1 校验 | 官方 manifest 有 SHA1 的必须校验，不匹配则重下（最多 3 次） | 2 |
| F3.6 | 完整性修复 | "检查游戏完整性"扫描缺失/损坏文件并补齐 | 3 |
| F3.7 | 速度与限速 | 显示实时速度，支持限速（避免抢带宽） | 3 |

### 5.4 Modrinth / CurseForge 模组生态

| # | 功能 | 验收标准 | 阶段 |
| --- | --- | --- | --- |
| F4.1 | Modrinth 搜索 | 按关键词/版本/加载器/分类检索，带图标与下载量 | 3 |
| F4.2 | 一键安装 | 下载到正确实例的 `mods/`，自动解析并安装依赖 | 3 |
| F4.3 | CurseForge 协议接口 | **提供协议层接口与抽象**（`ContentSource` 枚举 + `SearchMods`），因 CF 需 API Key 与 EULA，v1 允许内置 Modrinth 优先、CF 走用户自配 key | 3 |
| F4.4 | 更新检测 | 列出实例内可更新模组并批量升级 | 4 |
| F4.5 | 整合包导入 | 支持 `.mrpack` 与 CurseForge `.zip` 导入并自动补全依赖 | 4 |

### 5.5 账号系统

| # | 功能 | 验收标准 | 阶段 |
| --- | --- | --- | --- |
| F5.1 | 微软正版 OAuth | 两种流：**系统浏览器 + 回环重定向**（默认，"无缝弹出"）与 **设备码**（无浏览器环境兜底） | 2 |
| F5.2 | Token 自动续期 | Access Token 过期前自动 refresh，静默续期不打扰用户 | 3 |
| F5.3 | 离线登录 | 任意用户名，生成稳定 UUID（离线 UUID 规则与 HMCL 一致，保证存档通用） | 2 |
| F5.4 | 多账号管理 | 多账号切换，显示皮肤头像 | 3 |
| F5.5 | 凭据安全 | token 永不通过 gRPC 回传 UI（✅ 已实现）；落盘加密（DPAPI / Keychain）待补 | 3 |
| F5.6 | **外置登录** | ✅ 已实现：登记 authlib-injector 服务器 → Yggdrasil 用户名密码登录 → 启动时自动注入 `-javaagent` 与 `prefetched` meta | 2 |

> **外置认证实现**（`core/src/main/java/org/dendrite/core/auth/`）
>
> | 组件 | 职责 |
> | --- | --- |
> | `YggdrasilClient` | `GET <apiRoot>` 取 meta；`/authserver/authenticate`、`/refresh`、`/validate`；Yggdrasil 错误码翻译为中文 |
> | `AuthlibInjector` | 下载并缓存 authlib-injector jar；构造 `-javaagent` 与 `-Dauthlibinjector.yggdrasil.prefetched` |
> | `AccountStore` | `accounts.json` + `auth-servers.json` 原子写入；文件损坏时降级为空而非崩溃 |
> | `Account` | 离线 UUID 用官方规则派生（`OfflinePlayer:<name>`），与 HMCL / 官方启动器存档互通 |
>
> 启动外置账号时 `GameServiceImpl` 会自动追加 `-javaagent`，并用该账号真实的
> `accessToken` / `uuid` 构造游戏参数——否则游戏会去连 Mojang 官方认证而失败。

### 5.6 崩溃诊断（特色能力）

这是**唯一"超越 HMCL"的明确着力点**，需求要求"动态决策树 + 中文建议 + 独立算法模块"。

| # | 要求 | 说明 |
| --- | --- | --- |
| F6.1 | 决策树而非平铺规则 | HMCL 是 40+ 条正则**平铺**匹配、命中即全部返回；我们改为**有序决策树**：先按上下文分流（加载器/Java 版本/退出码），再在分支内做条件判定，命中即剪枝，避免"同时报 5 个原因" |
| F6.2 | 可解释 | 返回 `decision_path`（如 `root → loader:fabric → java:too_old`），UI 可展示"为什么这么判断" |
| F6.3 | 置信度 | 每条结论带 `confidence`，支持"高置信度给结论 / 低置信度给排查方向"两档呈现 |
| F6.4 | 中文可执行建议 | 不是"检测到 OutOfMemoryError"，而是"内存不足。建议把最大内存从 2048MB 调到 4096MB。**[一键应用]**" |
| F6.5 | 建议可执行 | 附 `SuggestedAction` 枚举，UI 渲染成按钮（换 Java / 加内存 / 禁用某 mod / 重装） |
| F6.6 | 规则数据化 | 规则以 JSON 资源存放，**改规则不用改代码**，可热更新 |
| F6.7 | 纯函数 | `analyze(input) → result`，无 IO、无 UI、无单例，配 fixture 做单元测试 |
| F6.8 | 覆盖率 | 阶段 2 至少 30 条规则，覆盖：Java 版本过低/过高、32 位 JVM、内存不足、显卡驱动、mod 冲突/缺失依赖/重复、Mixin 失败、安装不完整、资源包分辨率过高、文件被篡改 |

### 5.7 启动与运行时

| # | 功能 | 验收标准 |
| --- | --- | --- |
| F7.1 | 启动参数构造 | 正确拼装 `-cp`/`--module-path`、natives 目录、`-Djava.library.path`、Forge 的 `--launchTarget`、Fabric 的 `-Dfabric.skipMcProvider` 等各加载器特有参数 |
| F7.2 | 日志实时回传 | stdout/stderr 分行、着色、脱敏（过滤 accessToken） |
| F7.3 | 进程管理 | 单实例单运行、可强制结束、退出码解析 |
| F7.4 | 控制台重连 | 关掉控制台视图后游戏继续跑，重开可重新 attach 历史日志 |
| F7.5 | 记住上次实例 | 启动即恢复选中实例与账号 |

---

## 6. 崩溃诊断引擎设计（独立算法模块）

```text
core/src/main/java/org/dendrite/core/crash/
├── CrashAnalyzer.java         # 入口：analyze(CrashInput) → CrashAnalysis（纯函数）
├── model/                     # CrashInput / CrashAnalysis / Finding / Evidence / DecisionPath
├── tree/
│   ├── DecisionNode.java      # id, when(条件), conclusions(结论), children
│   ├── Condition.java         # AllOf / AnyOf / Not / RegexMatch / ExitCodeIn / ModPresent / JavaVersionLt …
│   └── DecisionTree.java      # 加载 + 编译 + 遍历（命中即剪枝）
└── resources/crash-rules/
    └── tree-v1.json           # 数据化规则，可热更新
```

**执行模型**：

```text
输入(日志文本 + 退出码 + 实例元数据)
   │
   ├─ 预处理：分行、截断保护(默认上限 8MB)、提取 crash-report 段、抽取堆栈关键词(去黑名单包名)
   │
   ├─ 树遍历：从 root 开始，对每个节点的条件求值
   │      ├─ 命中 → 记录 Finding(含 confidence 与 decision_path)，进入该节点子树继续细查
   │      └─ 未命中 → 尝试兄弟节点；全部未命中则返回父节点兜底结论
   │
   └─ 后处理：按 (severity, confidence) 排序 → 选 primary → 汇总 keywords 与 related_mods
```

**示例规则（数据化）**：

```json
{
  "id": "java-version-too-old",
  "when": { "allOf": [
    { "regex": "UnsupportedClassVersionError.*version (\\d+)\\.0", "capture": "expected" },
    { "javaMajorLt": "$expected" }
  ]},
  "finding": {
    "category": "JAVA_VERSION",
    "severity": "FATAL",
    "title": "Java 版本过低",
    "advice": "这个整合包需要 Java {expected} 或更高版本，当前只有 Java {current}。请到「设置 → Java 环境」切换到更高版本，或让启动器自动下载。",
    "confidence": 0.98,
    "actions": ["INSTALL_JAVA", "CHANGE_JAVA"]
  }
}
```

**测试策略**：`fixtures/` 下放真实崩溃日志（脱敏），断言 primary_rule_id 与 severity。**回归测试是这套算法的生命线。**

---

## 7. 仓库结构（目标态）

```text
dendrite-launcher/
├── PROJECT_REQUIREMENTS.md      # 本文件
├── proto/launcher.proto         # 唯一协议源（双端生成）
├── core/                        # Java 21 无头核心（阶段 2 新建）
│   └── src/main/java/org/dendrite/core/{grpc,install,launch,crash,auth,download,fs}
├── ui/                          # Tauri + React（阶段 3 新建）
│   └── src-tauri/src/{main.rs,grpc/,commands/}
│   └── src/                     # React
├── bootstrap/                   # 急救包（阶段 4）
├── installer/                   # NSIS / Inno Setup 脚本（阶段 4）
└── .reference/                  # 本地参考资料：上游实现对照、旧版代码，不入版本库
```

---

## 8. gRPC 协议设计原则

以下原则在 `proto/launcher.proto` 中逐条落实：

1. **单一源**：只有 `proto/launcher.proto`。Java 用 protobuf-gradle-plugin，Rust 用 `tonic-prost-build`，禁止手改生成物。
2. **包名带版本**：`dendrite.launcher.v1`。破坏性变更开 `v2`，两版可并存一个周期。
3. **流式优先**：凡是耗时 >300ms 且过程有意义（安装、启动、登录、搜索）一律 server-streaming，绝不让 UI 干等。
4. **事件信封 + oneof**：所有流统一用 `{ task_id, sequence, timestamp, oneof payload }` 信封，便于 client 统一分发、丢弃、续接。
5. **`sequence` 单调递增**：允许 UI 在有界缓冲里**主动丢帧**（日志刷屏不卡界面），丢帧时靠 sequence 缺口识别。
6. **两种错误通道**：unary 用 gRPC status + `google.rpc.Status.details`；stream 用**终止性的 `error` oneof 分支**（因为流可能已经发出部分成功数据）。
7. **可取消**：每个长任务都有 `task_id`（客户端生成，兼作幂等键），`CoreService.CancelTask` 显式取消；同时尊重 HTTP/2 流取消。
8. **不传敏感数据**：token、密码、原始凭据永不进入 proto；只传 `is_valid` / 过期时间。
9. **不传巨量文本**：崩溃日志优先传 `log_path` 让 Core 自己读，避免跨进程拷贝 MB 级字符串。
10. **并发约束写在注释里**：同一实例不允许并发启动、不允许并发安装；违反返回明确错误码而非静默排队。

---

## 9. 非功能需求

### 9.1 性能预算

| 指标 | 预算 |
| --- | --- |
| UI 可交互（Tauri 窗口出现） | ≤ 400ms |
| Core 就绪（可接第一个 RPC） | ≤ 1500ms（目标 800ms） |
| `GetJavaEnv`（全盘扫描，含注册表） | ≤ 2s（缓存命中 ≤ 50ms） |
| `AnalyzeCrash`（8MB 日志） | ≤ 300ms |
| 日志流 UI 渲染 | 帧合并 16ms，≥2000 行/秒不卡顿 |
| Core 常驻内存 | ≤ 256MB |

### 9.2 安全要求（**P0，不可妥协**）

1. Core 只监听 `127.0.0.1`，**永不** `0.0.0.0`。
2. 每次启动生成 256bit token，Rust 经环境变量传给 Core；所有 RPC 由 **server interceptor** 校验 metadata，失败返回 `UNAUTHENTICATED`。
3. Core 拒绝执行 UI 传入的任意可执行文件路径（`java_path` 必须命中已探测白名单或用户显式添加）。
4. 日志脱敏：`accessToken`、`refresh_token`、`--uuid` 等字段输出前过滤。
5. 下载必须校验 SHA1/官方签名，防止镜像投毒。

### 9.3 可观测性

Core 自身日志写 `logs/core-<date>.log`（滚动 10 份 ×10MB）；每条 gRPC 调用记录耗时与 task_id；崩溃诊断命中的 `rule_id` 计入本地统计（用于后续优化规则，默认不上报）。

---

## 10. 阶段计划与验收

| 阶段 | 内容 | 验收标准（可执行验证） |
| --- | --- | --- |
| **1（本次）** | 需求文档 + `launcher.proto` + 依赖方案 | ✅ `protoc` 实际编译通过，产出 descriptor set |
| 2 | Java Core：`CoreService.GetJavaEnv`、`CrashService.AnalyzeCrash`、`InstallService` 骨架 | ✅ `gradlew :core:build` 零报错；最小测试客户端连通并打印真实 Java 列表与一次真实崩溃分析结果 |
| 3 | Tauri 外壳 + 前端：无边框毛玻璃、按钮触发 `GetJavaEnv` 并渲染 | ✅ 界面截图显示真实探测到的 JDK 路径/版本；弱网下不卡 UI |
| 4 | 急救包 + 安装程序 | ✅ 断网环境可启动并修复；NSIS 安装包可安装/卸载干净 |

---

## 11. 待确认项（阻塞后续阶段，不阻塞本阶段）

1. **前端框架**：React 还是 Vue？（阶段 3 前需定）
2. **legacy `launcher/`（JavaFX）处置**：立即删除 / 冻结保留 / 保留至阶段 4 完成？
3. **macOS 视觉与 Windows 可用性的取舍**：Windows 上是否也绘制左侧"红黄绿"三点（纯装饰）？

---

## 12. 非目标（明确不做）

- 不做游戏内 mod 热重载。
- 不做自建 mod 仓库 / 镜像站。
- 不做 Java 启动器以外的 Bedrock 版管理。
- v1 不承诺 CurseForge 全量 API（受 key 与 EULA 约束）。
- 不做自动更新服务端（阶段 4 仅做本地离线急救包 + 安装程序）。

---

## 附录 A：Proto 服务总览

| Service | RPC | 类型 | 用途 |
| --- | --- | --- | --- |
| `CoreService` | `Health` | unary | 就绪探测 |
| | `GetSystemInfo` | unary | 系统信息（OS/内存/CPU） |
| | **`GetJavaEnv`** | unary | **探测 Java 环境** |
| | `CancelTask` | unary | 取消长任务 |
| | `Shutdown` | unary | 优雅退出 |
| `InstanceService` | `ListInstances` / `GetInstance` / `CreateInstance` / `UpdateInstance` / `DeleteInstance` | unary | 实例 CRUD |
| `InstallService` | `ListLoaderVersions` | unary | 列出可选加载器版本 |
| | **`InstallLoader`** | **stream** | **安装加载器（进度流）** |
| | `InstallGame` | stream | 安装原版 |
| | `InstallModpack` | stream | 导入整合包 |
| `GameService` | **`LaunchGame`** | **stream** | **启动游戏（状态+日志流）** |
| | `AttachConsole` | stream | 重连控制台 |
| | `StopGame` | unary | 停止 |
| | `GetRunState` | unary | 查询运行态 |
| `CrashService` | **`AnalyzeCrash`** | **unary** | **决策树诊断** |
| `AuthService` | `StartMicrosoftLogin` | stream | OAuth 事件流 |
| | `ListAccounts` / `AddOfflineAccount` / `RemoveAccount` / `RefreshAccount` | unary | 账号管理 |
| `ContentService` | **`SearchMods`** | **unary** | **双源搜索：Modrinth + CurseForge** |
| | **`ListModVersions`** | **unary** | **某项目的可用版本（含 SHA1）** |
| | **`InstallMod`** | **stream** | **安装模组 + 依赖解析（复用进度流）** |

## 附录 B：目录规范（与 HMCL 对齐的双目录模型）

启动器刻意把**配置**与**游戏文件**分成两个根，与 HMCL 的「启动器目录 / 游戏文件夹」一致。
这样用户可以把自己已有的 `.minecraft`（官方启动器、HMCL、整合包带的）直接指过来复用。

### B.1 启动器配置目录（`config_root`）

存放启动器自身状态，与 Minecraft 无关：

| 平台 | 默认位置 |
| --- | --- |
| Windows | `%APPDATA%\DendriteLauncher` |
| macOS | `~/Library/Application Support/DendriteLauncher` |
| Linux | `~/.dendrite` |
| 便携模式（程序目录有 `portable.txt`） | `<程序目录>\dendrite-data` |

优先级：`-Ddendrite.home` / `DENDRITE_HOME` → `portable.txt` → 平台默认。

```text
<config_root>/
├── .dendrite.lock      # 单写者锁（OS 级 FileLock，进程崩溃自动释放）
├── config.json        # 启动器配置（含 gameDirectory 自定义路径）
├── accounts.json      # 账号（token 经 OS 凭据库加密）
├── jre/               # 启动器自带的 Java 运行时（可选）
└── logs/              # 启动器自身日志
```

### B.2 游戏目录（`data_root`，即 `.minecraft`）

标准 Minecraft 布局，**可改变位置**：

| 平台 | 默认位置 |
| --- | --- |
| Windows | `%APPDATA%\.minecraft` |
| macOS | `~/Library/Application Support/minecraft` |
| Linux | `~/.minecraft` |
| 便携模式 | `<程序目录>\.minecraft` |

优先级：环境变量 `DENDRITE_GAME_DIR` → `config.json` 的 `gameDirectory` → 平台默认。

```text
<game>/
├── versions/<id>/
│   ├── <id>.json            # 版本元数据
│   ├── <id>.jar             # 游戏本体（类路径第一位）
│   └── <id>-natives/        # 解压出的本地库
├── libraries/               # Maven 布局的依赖库
├── assets/
│   ├── indexes/<id>.json
│   └── objects/<前两位>/<hash>
├── crash-reports/           # 崩溃诊断的输入
└── logs/
```

**版本隔离**（对标 HMCL 的「版本隔离」开关）：

| 模式 | `mods/ config/ saves/ resourcepacks/ shaderpacks/` 位置 |
| --- | --- |
| `ISOLATED`（默认） | `<game>/versions/<id>/` 内，多实例互不干扰 |
| `SHARED` | `<game>/` 根，所有版本共用 |

`${game_directory}` 启动参数在隔离模式下指向 `<game>/versions/<id>`，与 HMCL 行为一致。

### B.3 为什么这样分

1. **复用现有安装**：玩家已有 `.minecraft` 时不需要重新下载几十 GB。
2. **备份边界清晰**：删配置目录不影响存档；删游戏目录不影响账号与设置。
3. **便携模式语义完整**：整个程序目录可拷走，配置与游戏文件一起跟随。

## 附录 C：版本号与启动署名规范

### C.1 版本号

严格 **SemVer 2.0.0**：`MAJOR.MINOR.PATCH[-PRERELEASE][+BUILD]`，
预发布后缀允许 `alpha` / `alpha.N` / `beta` / `beta.N` / `rc` / `rc.N`。

- **唯一来源**：`gradle.properties` 的 `dendrite.version`；
- **运行时读取**：Gradle 的 `generateBuildInfo` 生成 `build-info.properties` 打进 Core 资源，
  `LauncherBrand.VERSION` 读取它——**Java 代码里不再硬编码版本号**；
- **一致性强制**：`gradlew :core:checkVersion` 校验 `Cargo.toml` / `tauri.conf.json` /
  `package.json` 与基准一致，不一致立即失败（防四处漂移）。

### C.2 启动署名与标记

每次拉起游戏都会写入两组参数（`LauncherBrand` + `LaunchMark`）：

| 类别 | 参数 | 作用 |
| --- | --- | --- |
| 署名 | `-Dminecraft.launcher.brand` / `.version` / `.brand.url` | Minecraft 官方约定，游戏写进日志与崩溃报告 |
| 署名 | `-Ddendrite.launcher.brand` / `.version` / `.signature` | 自有命名空间；签名 = 名称+版本+ID 的 SHA-256 前 16 位 |
| 标记 | `-Ddendrite.launcher.session=<uuid>` | 每次启动唯一；用于进程反查、已运行检测、孤儿清理 |
| 标记 | `-Ddendrite.launcher.instance=<实例ID>` | 归因到具体实例 |
| 环境变量 | `DENDRITE_LAUNCH_ID` / `DENDRITE_LAUNCH_BRAND` | 即使 JVM 参数被包装脚本改写也能继承 |

> **为什么值得做**：没有署名的崩溃日志无法区分是哪个启动器、哪个版本造成的；
> 没有标记则无法从一堆 `java.exe` 里认出"这是我们拉起的那个游戏进程"，
> 也就做不了可靠的已运行检测与孤儿进程清理。

---

## 附录 D：错误码速查

| 码 | 含义 | UI 建议 |
| --- | --- | --- |
| `JAVA_NOT_FOUND` | 无可用 Java | 引导下载 |
| `JAVA_UNSUPPORTED` | Java 版本不匹配 | 切换/下载 |
| `VERSION_NOT_FOUND` | 版本不存在 | 检查版本列表 |
| `LOADER_UNSUPPORTED` | 该 MC 版本无此加载器 | 换版本 |
| `LOADER_INSTALL_FAILED` | 安装失败 | 重试 + 展示日志 |
| `INSTANCE_LOCKED` | 目录被占用 | "已在运行" |
| `DOWNLOAD_FAILED` | 下载失败 | 换镜像重试 |
| `CHECKSUM_MISMATCH` | 校验失败 | 自动重下 |
| `AUTH_FAILED` / `AUTH_EXPIRED` | 登录失效 | 重新登录 |
| `GAME_ALREADY_RUNNING` | 实例已在运行 | 切到该实例 |
| `TASK_CANCELLED` | 用户取消 | 清进度条 |

---

## 附录 E：双端构建配置（已在阶段 1 实测通过）

### E.1 Java 侧 —— `core/build.gradle`

```gradle
plugins {
    id 'java'
    id 'com.google.protobuf' version '0.10.0'
}

def grpcVersion = '1.85.1'
def protobufVersion = '4.36.2'

// proto 不在模块内，而是共享根目录的 proto/（Rust 侧读同一份）
sourceSets.main.proto.srcDir rootProject.file('proto')

protobuf {
    // 插件会自动下载对应平台的可执行文件，无需系统装 protoc
    protoc { artifact = "com.google.protobuf:protoc:${protobufVersion}" }
    plugins {
        grpc { artifact = "io.grpc:protoc-gen-grpc-java:${grpcVersion}" }
    }
    generateProtoTasks {
        all().configureEach { plugins { grpc {} } }
    }
}

dependencies {
    implementation platform("io.grpc:grpc-bom:${grpcVersion}")
    implementation 'io.grpc:grpc-netty-shaded'   // shaded：免去 netty 依赖地狱
    implementation 'io.grpc:grpc-protobuf'
    implementation 'io.grpc:grpc-stub'
    implementation 'io.grpc:grpc-services'       // 反射/健康检查，仅调试期需要
    implementation "com.google.protobuf:protobuf-java:${protobufVersion}"
    implementation "com.google.protobuf:protobuf-java-util:${protobufVersion}"
}
```

**踩坑记录（已实测澄清）**：

| 说法 | 实测结论 |
| --- | --- |
| 需要 `javax.annotation:javax.annotation-api:1.3.2` | **不需要**。protobuf-java 4.36.2 生成 `@com.google.protobuf.Generated`，grpc-java 1.85.1 生成 `@io.grpc.stub.annotations.GrpcGenerated`，均属各自 jar 内。该依赖只在老版本（protobuf 3.x + 旧 grpc）才需要 |
| `generateProtoTasks { all()*.plugins { grpc {} } }` 星号语法 | 可用但已过时，用 `all().configureEach { ... }` |
| 需要 `--add-opens` | 常规使用不需要（虚拟线程 + shaded netty 均正常） |

**Core 启动骨架**（含 R2/R3/R8 的对策落地）：

```java
// 1) 端口 0 → 系统分配临时端口，天然规避"多开/端口被占"（对策 R2）
var builder = NettyServerBuilder
        .forAddress(new InetSocketAddress("127.0.0.1", 0))
        // 2) Java 21 虚拟线程：每个流一个虚拟线程，阻塞读日志不占用平台线程（对策 R8）
        .executor(Executors.newVirtualThreadPerTaskExecutor())
        .addService(new CoreServiceImpl())
        .addService(new CrashServiceImpl())
        // 3) 令牌拦截器：任何本机进程没有 token 一律拒绝（对策 R3）
        .intercept(new TokenInterceptor(System.getenv("DENDRITE_CORE_TOKEN")));

Server server = builder.build().start();

// 4) stdout 握手：把真实端口告诉 Rust（Rust 解析这一行后才建 Channel）
System.out.println("DENDRITE_CORE_READY {\"port\":" + server.getPort()
        + ",\"pid\":" + ProcessHandle.current().pid() + "}");
System.out.flush();
```

**jlink 裁剪所需模块（对策 R9，缺一不可）**：

```text
java.base, java.logging, java.management, java.naming,
jdk.unsupported,   // Netty 的 sun.misc.Unsafe
jdk.crypto.ec,     // HTTPS（OAuth / 下载）
jdk.zipfs          // 读取 jar 包（版本 JSON / mod 元数据）—— 极易被漏掉
```

### E.2 Rust 侧 —— `ui/src-tauri/`

```toml
# Cargo.toml
[dependencies]
tonic = "0.14"
tonic-prost = "0.14"      # 0.13 起 prost 编解码器从 tonic 拆出，必须单独引入
prost = "0.14"

[build-dependencies]
tonic-prost-build = "0.14"
protoc-bin-vendored = "3"  # 内嵌 protoc 36.2 + 完整 WKT include，CI/贡献者零安装
```

```rust
// build.rs —— 已实测：不依赖系统 protoc，也不需要手动准备 empty.proto
fn main() -> Result<(), Box<dyn std::error::Error>> {
    let protoc = protoc_bin_vendored::protoc_bin_path()?;
    let wkt_include = protoc_bin_vendored::include_path()?;
    unsafe { std::env::set_var("PROTOC", protoc); }   // build.rs 单线程，安全

    tonic_prost_build::configure()
        .build_client(true)
        .build_server(true)
        .compile_protos(
            &["../../proto/launcher.proto"],
            &["../../proto", wkt_include.to_str().unwrap()],
        )?;

    println!("cargo:rerun-if-changed=../../proto/launcher.proto");
    Ok(())
}
```

```rust
// src/lib.rs / main.rs
pub mod proto { tonic::include_proto!("dendrite.launcher.v1"); }
```

**关键差异提醒（跨语言命名不一致，写代码时必踩）**：

| proto | Java 生成 | Rust 生成 |
| --- | --- | --- |
| `INSTALL_STAGE_DOWNLOADING` | `InstallStage.INSTALL_STAGE_DOWNLOADING` | `InstallStage::Downloading` |
| `LaunchLogResponse.payload` (oneof) | `getPayloadCase()` / `PayloadCase.LOG` | `launch_log_response::Payload::Log(..)` |
| 字段 `current_file` | `getCurrentFile()` | `current_file` |

> prost 会**剥离与枚举同名的前缀**（`InstallStage` + `DOWNLOADING` → `Downloading`）。这是同一份 proto 在两端的自然差异，不是错误。

**流式日志送到前端**：用 Tauri v2 的 `tauri::ipc::Channel<T>`（而非 `emit`）把 `LaunchLogResponse` 逐条推给 WebView，前端按 `sequence` 做 16ms 帧合并渲染。

### E.3 阶段 1 验证记录（全部为真实执行结果）

| 验证项 | 方法 | 结果 |
| --- | --- | --- |
| proto 语法/语义 | 真实 `protoc 36.2 --descriptor_set_out` | ✅ exit 0，descriptor 24,289 B |
| Java 消息类生成 | `protoc --java_out` | ✅ 151 个 `.java` |
| Java gRPC 桩生成 | `protoc-gen-grpc-java 1.85.1` | ✅ 7 个 `*Grpc.java` |
| 流式语义正确性 | 检索生成代码 | ✅ 7 个 server-streaming（`asyncServerStreamingCall`）、23 个 unary，与设计一致 |
| Rust 代码生成 | `tonic-prost-build` + `protoc-bin-vendored` | ✅ 客户端类型 `CoreServiceClient<Channel>` 编译通过 |
| Rust 运行时 | `cargo run` | ✅ 打印 `tonic codegen OK`，中文与 oneof 正常 |
| 双端 protobuf 版本一致性 | 版本核对 | ✅ 两端均为 protobuf 36.2（Java `4.36.2` / Rust 内嵌 `36.2`） |
| Rust 工具链 | `cargo build`（MSVC） | ✅ VS18 / MSVC 14.51 / SDK 10.0.28000 |

---

## 附录 F：阶段 2 进度（下载器已完成）

### F.1 已交付

| 组件 | 位置 | 说明 |
| --- | --- | --- |
| Gradle 结构重构 | `settings.gradle` / `core/build.gradle` | legacy `launcher/` 已移出构建但保留目录；`core` 接入 proto 代码生成 |
| 镜像规则引擎 | `core/.../download/MirrorRules.java` | 前缀替换 + 首个匹配优先 + `fallbackOnly` 语义 |
| 多线程下载器 | `core/.../download/ResumableDownloader.java` | Range 分块 + 虚拟线程 + 信号量限并发 + 断点续传 + SHA1 校验 |
| 单元测试 | `core/src/test/java/.../download/` | 12 个离线测试，含续传正确性 |
| 网络冒烟 | `NetworkSmokeTest` | 需 `DENDRITE_SMOKE=true`，见下 |

### F.2 真实网络冒烟实测结果

```text
[1] 版本清单: https://bmclapi2.bangbang93.com/mc/game/version_manifest_v2.json
[2] 最新正式版: 26.3
[4] client.jar size=39.56 MiB sha1=e877b6a07acd633fb3bb475002175cec036e7b87
[6] bytes=41483720  sha1=e877b6a07acd633fb3bb475002175cec036e7b87  chunkCount=8  elapsedMs=34322
[7] 峰值速度 32.94 MiB/s, 分块数 8
[8] 缓存命中验证通过
[9] 冒烟测试全部通过 ✔
```

**值得记录的真实行为**：本次 BMCLAPI 对该 `objects` 文件不可用，下载器自动回退到
`piston-data.mojang.com` 并成功 —— 这正是需求 F3.2「多源回退」在真实条件下的有效验证，
而 `DownloadResult.sourceUrl` 让这次回退可被观测与统计。

### F.3 离线测试覆盖

| 测试 | 断言要点 |
| --- | --- |
| `downloadsInParallelChunksAndVerifiesSha1` | 5MiB 文件切多块下载，内容与 SHA1 均正确 |
| `resumesFromExistingPartialFile` | 伪造「第 0 块已完成」中间态，断言 `resumedFrom == chunkSize` 且不重下已完成块 |
| `failsWhenSha1Mismatches` | 校验失败抛异常，且**不落盘**、清理 `.part` |
| `reusesExistingVerifiedFile` | 已存在且校验通过时 0 网络请求 |
| `MirrorRulesTest`（8 项） | 镜像优先/官方优先/前缀后缀补全/`fallbackOnly` 永不优先/资源对象两级路径 |

### F.4 阶段 2 已完成（gRPC 骨架 + GetJavaEnv + AnalyzeCrash）

| 组件 | 位置 | 说明 |
| --- | --- | --- |
| 数据目录与单写者锁 | `core/.../fs/DataRoot.java` | OS 级 `FileLock`（进程崩溃自动释放，不留僵尸锁）；三种目录解析策略 |
| gRPC 服务骨架 | `core/.../grpc/CoreServer.java` | 临时端口 + stdout 握手 + 虚拟线程执行器 + **父进程看门狗** |
| 令牌鉴权 | `core/.../grpc/TokenInterceptor.java` | 常量时间比较，失败 `UNAUTHENTICATED`（对策 R3） |
| Java 探测 | `core/.../java/JavaDiscovery.java` | JAVA_HOME / PATH / 注册表 / 常见目录 / 其它启动器 / 自带 JRE，虚拟线程并行探测 + 超时 |
| 适配评分 | `core/.../java/JavaSuitability.java` | MC 版本 → 必需 Java 主版本；32 位 / OpenJ9 / 过新均扣分 |
| 崩溃决策树引擎 | `core/.../crash/{Condition,DecisionTree,CrashAnalyzer}.java` | 可组合条件、命中即剪枝、可解释 `decision_path`、置信度 |
| 规则库 | `core/src/main/resources/crash/crash-tree-v1.json` | **32 个问题族、40+ 条判定**，数据驱动，改规则不改代码 |
| 端到端冒烟客户端 | `core/.../smoke/CoreSmokeClient.java` | 真实拉起子进程 → 读握手 → 真实 gRPC 调用 |

**实测冒烟输出（`./gradlew :core:smokeClient`，全部 PASS）**：

```text
[PASS] 无有效令牌的调用被拒绝（UNAUTHENTICATED）
[1] Health: ready=true version=0.2.0-alpha protocol=v1 dataLock=true
[2] GetJavaEnv: 扫描到 7 个 Java 运行时，耗时 3744 ms
      Java 25 Oracle     评分=60  C:\Program Files\Java\jdk-25.0.2\bin\java.exe
    ★ Java 21 Oracle     评分=75  C:\Program Files\Java\jdk-21.0.10\bin\java.exe
      Java 21 Microsoft  评分=75  ...\.minecraft\runtime\java-runtime-delta\bin\java.exe
      Java 8  Oracle     评分=10  C:\Program Files\Java\jre1.8.0_503\bin\java.exe
[3] primary=java-too-old          路径: java-class-version-mismatch → java-too-old
[4] primary=mod-missing-dependency 标题: 缺少前置模组：fabric-api
[5] primary=out-of-memory
[6] primary=unknown（兜底）
[7] Shutdown 后子进程退出: true
=== 阶段 2 冒烟测试全部通过 ✔ ===
```

值得注意的是探测结果里同时出现了 **JetBrains JBR** 与**官方启动器自带运行时**
（`.minecraft/runtime/java-runtime-delta`），说明"其它启动器来源"这条路径真实有效。

### F.5 阶段 2 已完成（InstallService 流式安装）

| 组件 | 位置 | 说明 |
| --- | --- | --- |
| Maven 坐标解析 | `core/.../install/MavenCoords.java` | `group:artifact:version[:classifier][@ext]` → 落盘路径 |
| Fabric 安装器 | `core/.../install/FabricInstaller.java` | 版本枚举 → profile 解析 → 库下载（带 SHA1）→ 写 version JSON |
| 流式服务实现 | `core/.../grpc/InstallServiceImpl.java` | 信封补全 + 背压合并 + 取消处理 + 终止性 error 分支 |

实测冒烟（`./gradlew :core:smokeClient`）：

```text
[7] ListLoaderVersions：可用稳定版本 1 个，推荐=0.19.5
[8] InstallLoader：
    [RESOLVING_DEPENDENCIES] 需要下载 8 个库文件
    [PATCHING] 正在写入版本配置 fabric-loader-0.19.5-1.20.1…
    共收到 283 帧（其中传输进度 268 帧），sequence 单调递增=true
    版本配置: fabric-loader-0.19.5-1.20.1.json (存在)
    库文件: 8 个，汇总下载量 4.27 MiB
    [PASS] Fabric Loader 0.19.5 安装完成
```

**实测发现并修复的问题（重要）**：首次跑安装时整轮耗时约 5 分钟。原因是 BMCLAPI 的
`/maven/` 端点在当前网络下反复连接超时，而每个文件都先试镜像、白等 15s 再回退官方源。

对策：给下载器加**镜像熔断**——按 host 统计连续失败次数，达到 2 次即降级到候选末尾，
成功一次立刻恢复；同时把连接超时从 15s 收到 8s。修复后同一轮安装降到秒级。

这条经验说明：多源回退（F3.2）**必须配健康度降级**，否则"容错"本身会变成性能灾难。

### F.6 阶段 2 已完成（InstallGame + GameService 启动链路）

| 组件 | 位置 | 说明 |
| --- | --- | --- |
| OS 规则判定 | `core/.../launch/OsRules.java` | `rules` 的 allow/disallow 语义，安装与启动共用 |
| 原版安装器 | `core/.../install/VanillaInstaller.java` | client jar + libraries（规则过滤）+ natives 解压 + assets 对象并发下载 |
| 启动命令构造 | `core/.../launch/LaunchCommandBuilder.java` | `inheritsFrom` 合并、类路径、`${...}` 占位符、规则化 JVM/游戏参数 |
| 进程与日志泵 | `core/.../launch/GameProcess.java` | **R4 背压红线**：有界队列 + 丢最旧帧 + 丢帧计数，绝不阻塞游戏 stdout |
| 游戏服务 | `core/.../grpc/GameServiceImpl.java` | 单实例单运行、取消≠杀进程、退出自动崩溃诊断、控制台重连 |

**实测冒烟（`./gradlew :core:smokeClient`，11 步全 PASS）**：

```text
[9] InstallGame：共 67 帧，client.jar=22.0 MiB，库文件=72 个
[10] LaunchGame：
     [PREPARING] → [JVM_LAUNCHING] → [GAME_WINDOW_OPENED] → [IN_GAME] 游戏已进入主界面
     共 1522 帧（日志 1518 / 状态 4），sequence 单调=true
     StopGame: stopped=true exitCode=1
     GetRunState: running=false
```

**Minecraft 真的启动到了主界面**——这不是桩数据，是真实进程 + 真实日志流 + 真实停止。

### F.7 本阶段修掉的三个真实缺陷（均由端到端测试发现）

1. **`fetchJson(url)` 被传入已解析的 JSON 文本** → 把整份版本清单当 URL 去 `URI.create`，
   报 `Illegal character in scheme name`。修复方式：拆出 `parseJson(text)` 与 `fetchJson(url)`，
   让"已取回的文本"和"待抓取的地址"在类型层面就区分开。
2. **类路径漏了版本本体 jar** → `ClassNotFoundException: net.minecraft.client.main.Main`。
   游戏主类住在 `versions/<id>/<id>.jar` 里，必须排在类路径**首位**。已加回归测试断言。
3. **oneof 覆盖导致退出事件丢失** → `exited` 与 `crash_hint` 是同一个 oneof 的两个分支，
   写在同一帧里后写的会清掉前者，客户端**永远收不到游戏退出**。
   修复方式：拆成两帧发送（这是 proto 用 oneof 时最容易踩的坑）。

### F.8 阶段 3 已完成（Tauri 外壳 + Material Design 3 界面）

**Rust 外壳**

| 组件 | 位置 | 说明 |
| --- | --- | --- |
| Core 进程托管 | `ui/src-tauri/src/core_process.rs` | 拉起 `java -jar`、解析 stdout 握手、`kill_on_drop` 兜底清理 |
| gRPC 客户端 | `ui/src-tauri/src/grpc_client.rs` | tonic 客户端；令牌集中在 `with_token` 一处注入 |
| 命令层 | `ui/src-tauri/src/lib.rs` | `bootstrap_core` / `get_java_env` / `analyze_crash` / `get_system_info` / `list_fabric_versions` / `shutdown_core` |

**前端（Material Design 3）**

| 模块 | 文件 | 说明 |
| --- | --- | --- |
| 色彩引擎 | `ui/src/theme.tsx` | **OKLCH 色彩空间**由种子色推导完整 M3 色调板（tone 0~100）+ 色域二分裁剪 |
| 图标系统 | `ui/src/icons.tsx` | 30 个内联 SVG 图标，`currentColor` 跟随主题；**无 emoji、无图标字体依赖** |
| 交互基元 | `ui/src/ui.tsx` | 涟漪反馈、M3 按钮五态、开关、滑杆、分段按钮、页签、对话框、抽屉、Snackbar、骨架屏、空态，以及统一的「左说明 / 右控件」行式设置项 |
| 页面 | `ui/src/pages/` | 主页启动中心 / 实例管理 / 资源下载 / 账户 / 启动器设置 / Java 管理 / 崩溃诊断（系统信息页已并入设置·通用） |
| 玩家头像 | `ui/src/PlayerHead.tsx` | 伪 3D 等距头像（正面 + 顶面 + 右侧三块面，固定视角、无旋转），纯 2D canvas 绘制 |
| 实例图标 | `ui/src/InstanceIcon.tsx` | 自定义图片优先，否则按加载器品牌色 + 版本号生成辨识色块 |
| 样式 | `ui/src/styles.css` | 全部基于 CSS 变量，换主题色无需改样式 |

**设计要点**

1. **高度可自定义**：种子色（10 个预设 + 任意自定义 / 跟随系统强调色）、浅色/深色/跟随系统、信息密度、
   圆角缩放、字号缩放、动效开关 —— 全部即时生效并持久化到 localStorage。
   这是对标 HMCL「主题/色板可切换」能力的直接落地。
2. **颜色不硬编码**：所有组件只用 `--md-*` 角色变量。改一个种子色，primary/container/
   outline/surface 等 30+ 角色全部重新推导，且保证对比度。
3. **去掉了 emoji 与透明背景**：图标改为 SVG；`transparent: false` +
   `backgroundColor` 明确底色，避免透明窗口在部分合成器下的黑边与性能问题。

**实测**：`pnpm build`（tsc 严格模式）与 `cargo build` 均通过；实机启动后界面渲染正常，
统计卡显示 Core 真实探测到的 **7 个 Java 运行时**。

### F.9 内容生态已完成（`ContentService`：Modrinth 搜索与模组安装）

**Java 侧**

| 组件 | 位置 | 说明 |
| --- | --- | --- |
| REST 客户端 | `core/src/main/java/org/dendrite/core/content/ModrinthClient.java` | Modrinth v2：`/search`、`/project/{id}/version`、`/project/{id}`；走 `MirrorRules` 候选链路（官方优先，`mod.mcimirror.top` 仅备选） |
| gRPC 实现 | `core/src/main/java/org/dendrite/core/grpc/ContentServiceImpl.java` | `SearchMods` / `ListModVersions` / `InstallMod`（流式，复用 `InstallProgress` 信封） |

**为什么复用 `InstallProgress` 而不是新开一套进度协议**：UI 的进度条、速度/ETA、
取消逻辑只写一遍；安装加载器、装原版、装模组三种任务在前端是同一个组件。

**关键设计点**

1. **依赖解析**：`InstallMod` 默认 `resolve_dependencies=true`，对每条
   `required` 依赖反查兼容版本并取其主文件；深度限制为 1 层，避免 A→B→A 的环。
   找不到兼容版本的依赖不静默失败，而是发一条中文提示帧说明「已跳过」。
2. **预览模式**（`dry_run`）：只解析、不写盘，最后一帧回传将要安装的文件清单。
   UI 可以先用它确认「这次会装什么」，再决定是否真的装。
3. **落盘位置**：`game.modsDir(versionId, isolation)`，即与实例隔离模式一致的
   `versions/<id>/mods`（隔离）或根 `mods`（共享）。**不使用自定义目录**，
   保证和 HMCL / 官方启动器装出来的产物可以直接互换。
4. **哈希校验**：Modrinth 的 `sha1` 直接喂给 `ResumableDownloader`，落盘后校验，
   不匹配即报 `ERROR_CODE_CHECKSUM_MISMATCH`；长度不是 40 位时降级为「不校验」而不是抛异常。
5. **路径穿越防护**：文件名统一过 `sanitize()`，`../`、`\`、`/` 全部中和，
   防止远端文件名把文件写到 `mods/` 之外。
6. **跨加载器不误筛**：Forbric / Morrow 在 Modrinth 上没有对应分类，
   `modrinthLoader()` 对它们返回 `null` = **不按加载器过滤**，
   否则搜索会被 facets 筛成空结果，用户会误以为「没有模组」。
7. **CurseForge 明确降级**：需要 API Key 与 EULA 同意，v1 不内置。
   搜索返回中文 `notice` 说明原因，安装直接返回 `ERROR_CODE_UNIMPLEMENTED`，
   不做「假装能用然后报错」。

**Rust 侧**

| 命令 | 说明 |
| --- | --- |
| `search_mods` | 参数全可选；`sort` 支持 `relevance/downloads/follows/updated/newest` |
| `list_mod_versions` | 按 MC 版本 + 加载器过滤 |
| `install_mod` | `ipc::Channel<InstallEvent>` 流式回传，与 `launch_game` 同款桥接 |

`loader_from_name()` / `loader_name()` 双向映射已补齐 Forbric、Morrow。

**端到端实测（真实网络，临时游戏目录）**

```text
[11] ContentService：Modrinth 搜索 + 安装模组到实例
    搜索命中 39 个项目，返回 10 个
    选中：Sodium (sodium)，下载量 253905607
    版本：mc1.20.1-0.5.13-fabric（1 个文件，0 条依赖）
    实例已建立：smoke-content (738474cce1f7)
    共 80 帧，sequence 单调递增=true
    mods 目录：…/versions/fabric-loader-0.20.1-1.20.1/mods（1 个文件，汇总 0.93 MiB）
    SHA1 校验：期望 bcdbf37d… / 实际 bcdbf37d…
    [PASS] 模组搜索与安装全链路通过
```

**测试**：离线 `ContentServiceImplTest`（10 项：清洗/哈希/排序/映射/错误分支/流信封）；
联网 `ModrinthClientTest`（6 项，`DENDRITE_SMOKE=true` 时执行）。
离线套件合计 **124 项全绿**；联网套件另有 7 项（含 `NetworkSmokeTest`）在 `DENDRITE_SMOKE=true` 下全绿。

**联网测试抓到的真实缺陷**：`/project/{id}` 端点的 `license` 是
`{id,name,url}` 对象，而 `/search` 命中项里是字符串。原解析直接 `getAsString()`
抛 `UnsupportedOperationException`——离线用例永远发现不了。已把字段读取改成
宽容解析（标量直取，对象取 `id`/`name`），并补 `versions[] → latest_version` 的回落。

### F.10 CurseForge 内容源与首个发行版（0.4.0-alpha.1）

**为什么不是"直接接官方 API"**

官方 `api.curseforge.com` 强制要求 API Key，无 Key 直接 403。这让"开箱即用"与
"内容最新"变成两个目标，本项目用**双后端**同时满足：

| 场景 | 后端 | 行为 |
| --- | --- | --- |
| 未配 Key（默认） | `mod.mcimirror.top/curseforge` | 免 Key 镜像，协议与响应结构同官方 v1 |
| 配了 Key | `api.curseforge.com` 优先，镜像兜底 | 内容最新且自动容错 |

Key 来源：环境变量 `DENDRITE_CURSEFORGE_KEY` > 配置 `curseforgeApiKey`。
`Health.capabilities` 会返回 `curseforge-official` 或 `curseforge-mirror-only`。

**接入中必须处理的三件事**

1. **文件列表要重查**：搜索结果的 `latestFiles` 是"该项目最新文件"，**不按 MC 版本/加载器过滤**。
   拿它去装会装错版本，所以安装前一律走 `/mods/{id}/files`。
2. **下载地址可能缺失**：作者可关闭 `allowModDistribution`，官方接口就不再返回 `downloadUrl`。
   这类项目**在开始下载之前**就失败并提示"请到官网手动下载"，
   而不是拼一个必然 404 的地址或下到一半才报错。
3. **CDN 地址规则**：`downloadUrl` 缺失时按
   `edge.forgecdn.net/files/<id/1000>/<id%1000>/<fileName>` 重建，
   并正确转义 `+`（`%2B`）—— 这是 Sodium 这类文件名里的高频字符。

**统一适配层**

新增 `ContentProvider` 接口，把两个源的协议差异挡在适配层内：

| 差异 | Modrinth | CurseForge |
| --- | --- | --- |
| 版本粒度 | 一个版本可含多个文件 | **一个文件就是一个版本** |
| 依赖信息 | projectId + versionId + required | 只有 modId + relationType |
| 拒绝分发 | 不支持 | **支持** |

**安装流水线仍然只有一份** —— 下载、SHA1 校验、落盘、进度帧、背压、取消、
路径穿越防护全部复用。这是这层抽象唯一的价值所在。

**跨源一致性验证**

同一版本 `0.5.13` for 1.20.1 的 Sodium，两个源给出的 SHA1 完全相同
（`bcdbf37d9494e405cba210d7a80ed58e756297b5`），说明镜像/CDN 给的是同一份字节。
这条已固化为联网用例 `CurseForgeClientTest#sameFileAsModrinth`。

**发行版工程（对应原阶段 4 的"安装程序"部分）**

| 项 | 实现 |
| --- | --- |
| Core jar 内嵌 | `:core:stageCoreJar` → `ui/src-tauri/resources/core-all.jar` → Tauri `bundle.resources` |
| 查找顺序 | 发布期优先：`DENDRITE_CORE_JAR` → 同级 `core-all.jar` → `resources/core-all.jar` → 同级 `core/*-all.jar` → 开发目录 |
| Java 查找 | 内置 JRE（`jre/` 或 `runtime/`）→ `JAVA_HOME` → `PATH` |
| 出包脚本 | `scripts/build-release.ps1`：版本校验 → 测试 → Core 打包 → NSIS → 便携版 → SHA256 |
| 产物 | `Dendrite-Launcher-<ver>-x64-setup.exe`（22.6 MB）、`…-portable-x64.zip`（23.9 MB）、`SHA256SUMS.txt` |

jar 名叫固定的 `core-all.jar`（不带版本号），这样 `tauri.conf.json` 不必跟着版本改，
版本同步点依旧是可校验的四处。

**实测**

- 安装包静默安装 → 布局 `dendrite-launcher.exe` + `resources/core-all.jar` →
  启动后 Core 被正确拉起（7 个服务，握手成功）
- 便携版解压 → 布局 `dendrite-launcher.exe` + `core-all.jar` → 同样正常
- 端到端冒烟新增第 12 步：CurseForge 搜索 → 取文件 → 从 forgecdn 下载 → SHA1 与接口上报值一致

**顺带修掉的两个真实缺陷**

1. `-Dfile.encoding=UTF-8` 写在 `-jar` 之后，会被当作 `main(String[])` 参数静默失效。
2. 冒烟客户端的启动看门狗形同虚设：`Streaming.next()`/迭代器的 `hasNext()` 是**阻塞**的，
   游戏进主界面后不再密集产出帧，循环卡在 `hasNext()` 里，靠"循环条件判断 deadline"
   永远等不到 —— 实际表现是冒烟挂住十几分钟并留下一个仍在运行的游戏进程。
   改为**独立看门狗线程主动 `StopGame`**，让游戏退出产生退出帧，流自然结束。

### F.11 UI/UX 打磨（伪 3D 头像 / 实例图标 / 选项布局）

**头像：从 WebGL 换成固定视角的伪 3D**

原来的做法是 skinview3d 起 WebGL 渲染真 3D 并让头部持续摆头。三个问题：
列表里成片出现的头像持续运动会干扰阅读；每个头像一个 WebGL 上下文，成本高且易泄漏；
`skinview3d` 连同 three.js 把前端包体推到 798 kB。

改成**纯 2D canvas 的等距投影**：一个 8×8×8 立方体画三块面。

| 面 | 纹理区域 | 变换（A、B 为两个轴向量） | 明暗 |
| --- | --- | --- | --- |
| 正面 | 皮肤 (8,8) | A=(u,0) B=(0,u) | 原色 |
| 顶面 | 皮肤 (8,0) | A=(u,0) B=(d/8,−d/8) | 压暗 10% |
| 右侧 | 皮肤 (0,8) | A=(d/8,−d/8) B=(0,u) | 压暗 28% |

其中 `u = S/12`、`d = S/3`，于是 `8u + d = S` 正好铺满正方形画布。关掉 `imageSmoothing`、
按设备像素比放大，任意尺寸都是硬边像素风。**包体 798 kB → 368 kB（gzip 115 kB）**，
同时消掉了 WebGL 生命周期风险。

刻意**不留动画**：固定视角本身已有体积感，列表里的持续旋转会分散注意力。

**实例图标：每个实例一张自己的**

此前所有实例共用一个"加载器通用图标"，一屏同加载器实例长得完全一样。现在：

1. 用户设了自定义图片 → 显示那张图（详情抽屉可选、可重置，走 `iconPath` 字段）；
2. 没设 → 按**加载器品牌色 + 版本号**生成色块（`1.20.1` → `1.20`，右上角标加载器缩写）；
3. 同加载器的多个实例再叠一层由实例 ID 派生的稳定色相偏移（±22°），保证互不相同。

后端为此把 `InstanceInfo.icon_path` 透传到 `InstanceDto.iconPath`，并在 `update_instance`
接受 `iconPath` —— 空串表示"清除图标"，不能按"空值即忽略"过滤掉。

**选项布局：从"一堆卡片"到"两列网格 + 行式设置项"**

- 左侧二级导航按「外观 / 应用」分组，每个标签带一行说明 —— 「个性化/通用」这种词本身看不出差别；
- 右侧两列卡片网格，同类选项收进同一张卡，横跨整行用 `.span-2` 显式声明；
- 卡片内统一「左说明 / 右控件」：新增 `SettingRow` 基元，把分段按钮、下拉框这类整宽控件
  也纳入同一套基线（此前只有开关和滑杆是行式的，其它控件各行其是）。

**「关于」页清理**

原「关于」页留着一句对齐 HMCL 信息架构的声明，并指向仓库里**已不存在**的 `NOTICE` 文件。
已重写为项目自身的版本、架构、许可与数据说明。

**「系统信息」页移除**

CPU / 内存 / OS 单开一页不值得：这些信息放在「设置 → 通用」里、与 Core 状态和目录相邻更有用。
`GetSystemInfo` RPC 保留（协议不动），只是不再占一级导航位。

**为验证 UI 新增的两个脚本（零第三方依赖）**

| 脚本 | 作用 |
| --- | --- |
| `scripts/ui-check.mjs` | 断言式自检：各页无横向溢出、伪 3D 头像画布三面亮度确实不同、实例图标尺寸与区分度、设置页两列网格、关于页无历史版权残留、控制台零报错 |
| `scripts/screenshot.mjs` | 批量截图留档。两者都走 CDP —— Edge 155 起已不支持 `--screenshot` 参数（跑完不落文件） |

**顺带修掉的构建阻塞**：`tauri.conf.json` 里的 `assetProtocol.requireLiteralLeadingDot`
是较新字段，本地 `tauri-build 2.7.4` 不认识，直接让 `cargo build` 失败。已移除该字段
（绝对路径用不到它），并给 `tauri` 依赖补上 `protocol-asset` 特性 —— 否则本地图标与壁纸
根本加载不出来。

### F.12 Quilt 安装器 + 整合包导入 + 材质/光影安装

**把加载器安装器泛化，而不是复制一份**

Quilt 的安装流程与 Fabric 几乎完全一样（拉 meta 版本列表 → 拉 profile → 下载库 → 落版本
JSON），所以新增的 `MetaLoaderInstaller` 是**一个类同时服务两家**，靠 `Flavor` 描述差异：

| | Fabric | Quilt |
| --- | --- | --- |
| Meta 根 | `meta.fabricmc.net/v2` | `meta.quiltmc.org/v3` |
| 稳定标记 | 条目自带 `loader.stable` | **没有该字段**，只能按版本号里有无 beta/rc/pre 判断 |
| 库校验和 | `launcherMeta.libraries` 带 SHA1 | 不带，改读 maven 的 `.sha1` 旁文件 |
| 列表有序性 | 有序 | **不保证有序**（实测 `0.20.0-beta.9` 排在 `0.20.0-beta.7` 前面） |

三处差异各自对应一段必须写的代码，最容易被忽略的是**排序**：Quilt 的列表不保证有序，
"最新版本"直接取第一项就会选错。这里写了一个专门的版本比较，
并额外处理了"缺段"语义（`0.20.0` 比 `0.20.0-beta.9` 新，但比 `0.20.0.1` 旧）——
后者是测试先发现的（我第一版按字典序补空串，结果正式版被判成比预发布版旧）。

**整合包导入（Modrinth `.mrpack`）**

一次导入做四件事：备环境（原版 + 加载器，复用现有安装器）→ 建独立实例 →
按 `files[].path` 下载 → 铺 `overrides/`。设计要点：

- **实例隔离是强制的**：整合包天然是"一整个实例"，永远落到 `versions/<加载器版本>/`，
  不与现有实例混装。
- **路径穿越防护**：整合包是外部输入，`files[].path` 里的 `../` 能写到游戏目录之外。
  每个路径都过 `safeResolve()`，越界与绝对路径一律拒绝。冒烟用例里专门塞了一条
  `overrides/../../../dendrite-evil.txt` 验证它真的被挡住。
- **单文件失败不毁整体**：整合包常有边缘 mod，某个文件下载失败时记入 warnings 继续，
  最后如实汇报。
- **在线整合包也能一键装**：`remote` 分支按项目/版本找到 `.mrpack` 下载到临时目录，
  导入完删掉，用户侧就是"点一下就装好"。
- **CurseForge 整合包明确拒绝**：zip + `manifest.json` 是另一套格式，硬塞进同一个解析器
  只会得到一个静默错误的实例。

**材质包 / 光影安装**

`InstallModRequest` 增加 `ContentTarget`（MOD / RESOURCEPACK / SHADER）决定落盘目录。
埋着一个坑：资源包与光影在内容平台上**没有加载器分类**，如果沿用实例的加载器去筛选，
搜索结果会直接变成空。所以 `target != MOD` 时不按加载器过滤，也不解析依赖。

**验证**

- 离线测试从 129 增至 **146 项**（新增整合包索引解析、路径安全、加载器版本排序）。
- 端到端冒烟新增两步，全部 PASS：
  - **[13] Quilt Loader 0.30.1**：11 个库、6.6 MB，版本 JSON 含 `org.quiltmc.loader`
  - **[14] 整合包导入**：实例创建成功、模组按索引落盘且 SHA1 一致、overrides 铺开、
    **路径穿越被拦下**

### F.13 尚未完成

- Forge / NeoForge / LiteLoader / OptiFine / Cleanroom / **Forbric** / **Morrow**
  的自动安装器（`LoaderCatalog` 已收录并给出能力描述，`install_implemented=false`）
- `AuthService` 微软 OAuth（`StartMicrosoftLogin` 仍返回 `UNIMPLEMENTED`）
- CurseForge 整合包（zip + `manifest.json`）导入
- 阶段 4 剩余的离线急救包（安装程序已完成）
