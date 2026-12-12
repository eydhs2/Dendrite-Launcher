# 架构

## 目录

- [1. 进程拓扑](#1-进程拓扑)
- [2. 启动握手](#2-启动握手)
- [3. 鉴权与生命周期](#3-鉴权与生命周期)
- [4. 双目录模型](#4-双目录模型)
- [5. 流式协议的三条约定](#5-流式协议的三条约定)
- [6. 线程与执行模型](#6-线程与执行模型)
- [7. 版本号唯一来源](#7-版本号唯一来源)
- [8. 崩溃诊断引擎](#8-崩溃诊断引擎)
- [9. 跨语言边界上的三个"坑"](#9-跨语言边界上的三个坑)

## 1. 进程拓扑

```text
┌──────────────────────────────────────────────────────────────┐
│  Tauri 外壳进程（Rust）                                       │
│  ┌────────────────────────┐   ┌───────────────────────────┐  │
│  │ WebView（React + M3）   │   │ core_process.rs           │  │
│  │  ui/src/**             │   │  · 定位 core-all.jar       │  │
│  │                        │   │  · spawn java -jar         │  │
│  │  invoke("cmd")  ───────┼──→│  · 解析 stdout 握手行      │  │
│  │  Channel<T>     ←──────┼───│  · kill_on_drop 兜底       │  │
│  └────────────────────────┘   └────────────┬──────────────┘  │
│                                  grpc_client.rs             │
│                                   tonic + dendrite-token      │
└───────────────────────────────────┬──────────────────────────┘
                                    │ gRPC / HTTP2 · 127.0.0.1:<临时端口>
┌───────────────────────────────────┴──────────────────────────┐
│  Java Core 进程（Java 21，无 UI）                             │
│  CoreMain → DataRoot(FileLock) → 决策树 → Netty gRPC 服务      │
│  7 个服务 · 35 RPC · 每 RPC 一个虚拟线程                       │
└──────────────────────────────────────────────────────────────┘
```

**为什么是两个进程而不是一个**：玩家装错 Java、整合包把 JVM 搞崩、模组触发 native 崩溃 ——
这些都会连带把 UI 一起干掉。Core 独立成进程后，界面永远能起来并给出诊断。
代价是跨语言通信，用 gRPC 换来了强类型契约与流式能力。

## 2. 启动握手

1. Rust 侧 `Command::new(java).arg("-Dfile.encoding=UTF-8").arg("-jar").arg(jar)`
   设置 `DENDRITE_PARENT_PID=<外壳 pid>`、`DENDRITE_CORE_PORT=0`。
   **端口给 0 让系统分配**，所以永远不会撞端口。
2. Core 加锁配置目录 → 加载决策树 → 起 Netty（`127.0.0.1`，绝不 `0.0.0.0`）
   → 往 **stdout** 打一行：
   ```text
   DENDRITE_CORE_READY {"port":60959,"pid":21452,"protocol":"v1","token":"fc80..."}
   ```
3. Rust 读这一行拿到端口与令牌，之后所有 RPC 都带上它。
4. 超时 60 秒未握手 → 视为启动失败。

**stdout 只允许出现这一行**：`logback.xml` 把日志全部定向到 **stderr**，
Rust 侧才能放心逐行解析。这一条曾经被踩过 —— 日志混进 stdout 会直接把握手解析搞坏。

**令牌来源**：未设置 `DENDRITE_CORE_TOKEN` 时 Core 自动生成并通过握手行回传（这是默认路径，
也是被冒烟测试覆盖的路径）。

## 3. 鉴权与生命周期

| 机制 | 位置 | 说明 |
| --- | --- | --- |
| 令牌校验 | `grpc/TokenInterceptor.java` | 每个 RPC 必须带 `dendrite-token` metadata；**常量时间比较**避免时序侧信道 |
| 仅回环 | `grpc/CoreServer.java` | 只绑 `127.0.0.1`，局域网不可达 |
| 单写者 | `fs/DataRoot.java` | `.dendrite.lock` 上的 OS 级 `FileLock`；第二个实例启动即失败并给出原因 |
| 外壳侧兜底 | `core_process.rs` | `kill_on_drop(true)` + `Drop` 里 `start_kill()` |
| Core 侧兜底 | `CoreServer.startParentWatchdog()` | 每 2 秒查 `DENDRITE_PARENT_PID` 是否存活，父进程消失则自杀 |

后两条是刻意的**双保险**：`kill_on_drop` 覆盖正常退出与 panic，
看门狗覆盖「外壳被任务管理器强杀、Job Object 未生效」这种边角情况。
验证方式：冒烟客户端里直接杀外壳，观察 Core 是否跟着退。

## 4. 双目录模型

刻意把**配置**和**游戏文件**分开，与 HMCL 的「启动器目录 / 游戏文件夹」一致。
这样用户可以把自己已有的 `.minecraft`（官方启动器、HMCL、整合包带的）直接指过来复用。

| 用途 | 默认位置 | 覆盖方式 |
| --- | --- | --- |
| 启动器配置、账号、日志、锁 | `%APPDATA%\DendriteLauncher` | `DENDRITE_HOME` 或 `-Ddendrite.home=` |
| 便携模式配置 | `<程序目录>/dendrite-data` | 程序目录放 `portable.txt` |
| 游戏目录（`.minecraft`） | `%APPDATA%\.minecraft` | `DENDRITE_GAME_DIR`，或配置 `gameDirectory` |

**优先级**：环境变量 > 配置文件 > 平台默认。实际生效的来源会写进日志，便于排查
「为什么它去读了另一份 `.minecraft`」。

`.minecraft` 内部布局与官方/HMCL 完全一致：`versions/`、`libraries/`、`assets/`，
外加实例隔离下的 `versions/<id>/mods|config|saves`。**不自造目录结构**是本项目的硬约束 ——
它是「已有游戏目录可无损复用」的前提。

## 5. 流式协议的三条约定

长任务（安装、启动）都走 server-streaming，统一信封：

1. **严格单调递增的 `sequence`**，跨 payload 分支共用一个计数器。前端可以据此
   合并/排序/丢弃过期帧，不必信任到达顺序。
2. **`oneof payload`** 区分 `transfer`（字节进度）/ `log`（日志行）/ `summary`（终态汇总）/
   `error`（终止性错误）。出现 `error` 后流随即关闭。
3. **背压时宁可丢日志，不可阻塞游戏**。游戏进程的 stdout 一旦被堵住就会卡住游戏本身，
   这是不可接受的；丢几行日志无所谓。

**一个具体的坑**：退出事件与崩溃提示曾是同一个 `oneof` 分支，导致"先 setExited 再
setCrashHint"时后者静默吃掉前者，前端根本看不到退出。修法是**分成两帧发**。
现在有两处代码注释专门守着这件事。

Rust → 前端这一层用 `tauri::ipc::Channel<T>`：命令拿到 tonic 流后在后台任务里逐帧转发，
前端 `channel.onmessage` 收到与 Core 同构的事件（`launch_game`、`install_mod` 都是这个模式）。

## 6. 线程与执行模型

- **Core**：`Executors.newThreadPerTaskExecutor(virtual factory)`。
  每个 RPC 一个虚拟线程，下载/子进程等待这类阻塞操作不会耗尽平台线程。
- **Rust**：Tauri async runtime。gRPC 调用是 `async`，长流在 `spawn` 出去的后台任务里消费。
  没有引入 `futures::StreamExt`，用 `Streaming::message().await` 手写循环，少一个依赖。
- **下载**：`ResumableDownloader(并行连接数, 重试次数)` 内部按块并行 + 断点续传。

## 7. 版本号唯一来源

```text
gradle.properties  dendrite.version=1.0.0-preview.9
        │
        ├─→ generateBuildInfo ─→ build-info.properties ─→ LauncherBrand.VERSION（运行期）
        └─→ :core:checkVersion ── 校验 Cargo.toml / tauri.conf.json / package.json 是否一致
```

四端不一致时 `checkVersion` 直接失败。不要让版本号散落在代码里 —— 它同时出现在
JVM 启动参数（`-Dminecraft.launcher.version`）、日志、安装包元数据里，对不上会很难查。

## 8. 崩溃诊断引擎

纯算法模块，与 gRPC 无关，因此可独立测试：

```text
崩溃日志文本 ──→ Condition 匹配（正则/包含/loader 守卫/anyOf…）
                    │
                    ├─→ 命中的规则按 confidence 排序
                    └─→ 决策路径（decisionPath）记录"为什么得出这个结论"
                              │
                              └─→ Finding{ 标题, 建议, 证据行号+摘录, 相关模组 }
```

规则放在 `core/src/main/resources/crash/crash-tree-v1.json`（**41 个根节点** / 13 分类；实测以测试日志
`DecisionTree - 崩溃决策树已加载：engineVersion=1.0.0，根节点 41 个` 为准，2026-12 复核），
**改规则不用改代码**。加载失败会直接暴露规则错误而不是静默降级。

两条硬性要求：

- **不给拍脑袋建议**：每条结论必须附带原文证据行。
- **建议文本不得泄漏堆栈原文**（曾经因为正则 `DOTALL` 把整段堆栈吞进 `advice`，已加回归测试）。

## 9. 跨语言边界上的三个"坑"

留在这里是为了不再踩第二次：

1. **jar 定位按文件名排序会拿到旧 jar**。改名后目录里同时存在 `org.xycraft` 与
   `org.dendrite` 两代产物，按名排序会选中旧的那个（少两个服务，症状是某些 RPC 莫名
   `UNIMPLEMENTED`）。现在**按修改时间倒序**取最新。
2. **追加日志/输出不能污染 stdout**。见 §2。
3. **`-D` 参数必须在 `-jar` 之前**。否则会被当作应用参数传给 `main(String[])` 而静默失效。
