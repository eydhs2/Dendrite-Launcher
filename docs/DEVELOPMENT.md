# 开发指南

## 目录

- [1. 环境要求](#1-环境要求)
- [2. 构建](#2-构建)
- [3. 测试](#3-测试)
- [3.5 界面自检（断言式，不需要人眼看截图）](#35-界面自检断言式不需要人眼看截图)
- [4. 端到端冒烟](#4-端到端冒烟)
  - [4.1 快速启动冒烟（quicksmoke）与 NeoForge 专项](#41-快速启动冒烟quicksmoke与-neoforge-专项)
  - [4.2 考古版本专项（Pre-Classic～Beta 兼容层）](#42-考古版本专项pre-classicbeta-兼容层)
  - [4.3 整合包导出专项（`ExportModpack` 端到端）](#43-整合包导出专项exportmodpack-端到端)
- [5. 环境变量一览](#5-环境变量一览)
- [6. 改代码的规矩](#6-改代码的规矩)
  - [6.1 协议变更](#61-协议变更)
  - [6.2 目录结构](#62-目录结构)
  - [6.3 崩溃规则](#63-崩溃规则)
  - [6.4 前端](#64-前端)
- [7. 排错清单](#7-排错清单)
- [8. 提交前自检](#8-提交前自检)

## 1. 环境要求

| 组件 | 版本 | 备注 |
| --- | --- | --- |
| JDK | **21**（本项目锁定 `C:/Program Files/Java/jdk-21.0.10`） | `gradle.properties` 里写死了 `org.gradle.java.home`，禁用自动下载，避免 JDK 8/25 混用 |
| Gradle | 8.14.2（用仓库自带 wrapper） | 可离线运行 |
| Rust | 1.96 + MSVC 工具链 | 需 VS Build Tools + Windows SDK |
| Node / pnpm | 24 / 11 | 前端构建 |
| protoc | 由 `protoc-bin-vendored` 提供 | 不需要手动装 |

## 2. 构建

```powershell
# Java Core（含全部单元测试）
./gradlew.bat :core:build

# 单文件可执行 jar → core/build/libs/core-1.0.0-preview.9-all.jar（约 23.4 MB）
./gradlew.bat :core:fatJar

# 四处版本号一致性（gradle.properties / Cargo.toml / tauri.conf.json / package.json）
./gradlew.bat :core:checkVersion
```

以下命令均在仓库根目录 `C:/Users/zyr/Desktop/Minecraft` 执行，不要连续 `cd` 导致路径漂移。

```powershell
pnpm --dir ui install
pnpm --dir ui build   # tsc --noEmit 严格模式 + vite build → ui/dist
```

```powershell
cargo build --manifest-path ui/src-tauri/Cargo.toml   # 开发构建
cargo run --manifest-path ui/src-tauri/Cargo.toml     # 拉起窗口 + Core 子进程
```

本轮（`1.0.0-preview.9`）`pnpm build` 通过（主包 491.71 kB / gzip 166.03 kB，仍在 500 kB 警告线内；
9 个页面 + 引导已按路由 `React.lazy` 代码分割），`cargo build` 通过。
未删除缓存。`dist/` 下产物由 `scripts/build-release.ps1` 生成（不入库）。

出安装包 / 便携版（含 Core jar 内嵌、校验和、发行说明位置）见 [RELEASE.md](RELEASE.md)；
一条命令：`pwsh -File scripts/build-release.ps1`。

**Rust 外壳如何找到 Core**：默认在 `core/build/libs/` 里找 `*-all.jar`，
**按修改时间倒序取最新的**。也可以用 `DENDRITE_CORE_JAR` 显式指定。
（按文件名排序会拿到改名前的旧 jar，症状是某些 RPC 莫名 `UNIMPLEMENTED` —— 别问我怎么知道的。）

## 3. 测试

写盘测试先设置独立临时配置/游戏目录；父目录使用系统 `$env:TEMP`，不碰真实 `.minecraft`。

```powershell
$testRoot = Join-Path $env:TEMP ("dendrite-tests-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $testRoot | Out-Null
$env:DENDRITE_HOME = Join-Path $testRoot "home"
$env:DENDRITE_GAME_DIR = Join-Path $testRoot "minecraft"
Remove-Item Env:DENDRITE_SMOKE -ErrorAction SilentlyContinue   # 防止离线运行意外开启联网
./gradlew.bat :core:build :core:checkVersion                  # 构建、离线测试、版本校验
./gradlew.bat :core:test --tests "org.dendrite.core.crash.*"    # 单个包
./gradlew.bat :core:test --tests "*GameProcessTest*" --tests "*LaunchCommandBuilderTest*"
./gradlew.bat :core:test --tests "*ContentHttpTimeoutTest*"
```

环境变量仅用于当前测试终端，结束后恢复先前值或关闭终端，不要污染日常启动。
`GameDirectoryTest` 配置分支已显式注入空环境，不应被 shell 的 `DENDRITE_GAME_DIR` 覆盖。
Windows 子 JVM 的中文输出回归同时设置 `file.encoding` / `stdout.encoding` /
`stderr.encoding` 为 UTF-8，避免误判真实尾栈。

离线套件的总数与通过状态**以最近 `:core:build` 统计为准**，不要沿用历史固定数字；JUnit XML 位于 `core/build/test-results/test/`。测试分层：

| 包 | 覆盖内容 |
| --- | --- |
| `crash` | 决策树匹配、防误判守卫、建议文本不泄漏堆栈 |
| `crash.LoaderSpecificCrashRulesTest` | Forbric / Morrow 的专项规则（含"不能抢走更精确诊断"的反例） |
| `download` | 镜像规则、断点续传、分块 |
| `launch` | 命令构造、父→子参数顺序、实际 primary jar ignoreList、新旧 BootstrapLauncher、`client-extra` 回退、真实尾栈与阻塞消费者有界退出 |
| `fs` / `instance` | 目录解析、隔离模式、实例持久化 |
| `install` | 加载器目录完整性、NeoForge 清单解析/回退与预发布过滤、installer SHA1 40hex 校验及来源标注 |
| `content.ContentHttpTimeoutTest` | 两内容 API 的 DNS/send/响应体整体预算、超时取消、中断不切后端、JSON 解析回归；总数以实际 XML 为准 |
| `auth` | 离线 UUID 稳定性、外置认证 |
| `grpc.ContentServiceImplTest` | 参数清洗、哈希校验、排序映射、错误分支、流信封编号 |

**联网测试默认跳过**（`@EnabledIfEnvironmentVariable(DENDRITE_SMOKE=true)`）：

```powershell
# 先设置上面的临时目录；改环境开关后用 --rerun-tasks，避免复用跳过联网的旧测试结果
$env:DENDRITE_SMOKE="true"
./gradlew.bat :core:test --tests "*ModrinthClientTest*" --rerun-tasks
./gradlew.bat :core:test --tests "*CurseForgeClientTest*" --rerun-tasks
./gradlew.bat :core:test --tests "*NetworkSmokeTest*" --rerun-tasks
Remove-Item Env:DENDRITE_SMOKE -ErrorAction SilentlyContinue
```

**联网测试的价值**：JSON 解析错误不影响编译，离线用例也发现不了。
`/project/{id}` 的 `license` 是对象而 `/search` 里是字符串 —— 这种字段形状差异只有打真实
API 才能暴露，已经被抓到过一次。

本轮最新 CF 真实联网 **9 项全 PASS**；此前搜索与可达性超时在网络恢复后复验通过。
`:core:test` 已把 `DENDRITE_SMOKE` 作为输入，切换开关会重跑测试，不会以离线 SKIPPED 冒充联网通过。
两个内容 API 共用 `ContentHttp`，以虚拟线程 `FutureTask` 覆盖同步 `send` 内的 DNS 与响应体等待；
每次请求默认 30 秒 + 100ms 预算，超时/中断取消任务，中断不继续尝试其它后端。
这不是整个多后端调用总共只等待 30 秒；新增离线超时回归已见通过 XML，不固定整套测试总数。

## 3.5 界面自检（断言式，不需要人眼看截图）

**对生产构建跑**，以下均从仓库根目录执行。

```powershell
pnpm --dir ui build
node scripts/serve-dist.mjs ui/dist 4174   # 单独终端，保持服务运行
```

```powershell
# 另一个终端，仓库根目录
$env:SHOT_BASE="http://localhost:4174"
node scripts/ui-check.mjs   # 布局 / 头像 / 图标 / 关于页断言
```

它用 headless 浏览器 + CDP 在页面里跑 `Runtime.evaluate`，断言的是**可验证的事实**而不是感觉：

| 断言 | 说明 |
| --- | --- |
| 无横向溢出 | 每页都查 `scrollWidth <= innerWidth` |
| 伪 3D 头像 | 直接读画布像素，验证正/顶/侧三面亮度真的不同（否则就是画歪了或没画满） |
| 实例图标 | 图标存在、尺寸正常、不同加载器底色有区分 |
| 账户入口唯一 | 标题栏 / 侧栏 / 主页卡三处计数，总数必须为 1 |
| 选项布局 | 设置页必须是 2 组导航 / 3 标签 / 两列网格，且不再有重复的「关于」标签 |
| 关于入口唯一 | 侧栏「关于」只有 1 个，点击真的进入关于页并高亮 |
| 关于页内容 | 必须有版本号（与 `ui/package.json` 一致）、AGPL 许可、HMCL 素材版权声明与两份下载链接，8 张说明卡一张不少，且无历史品牌残留 |
| 卡片令牌 | 关于页全部卡片读真实计算样式：白底 / 16px 圆角 / 24px 内距 / 无边框，两列网格 |
| 许可全文 | 点击后按需加载出 AGPL-3.0 正文（>20000 字符），且卡内限高滚动 |
| 许可副本 | `ui/src/assets/licenses/AGPL-3.0.txt` 与仓库根 `LICENSE` 逐字一致（浏览器检查之前的静态断言） |
| 考古视图 | 下载页切到「考古版本」后必须有分级徽标、`[已失传]` 行与介绍，**失传行不得出现安装按钮**，缺失日期不得渲染成 1970 |
| 模组检查 | 实例卡片点「检查模组」必须弹出报告，且至少列出致命级发现与文件名证据（浏览器演示数据固定 2 条） |
| 导出整合包 | 实例抽屉点「导出整合包」→ 表单必须有名称/版本号/「包含存档」开关与 `overrides` 说明 → 点「另存为…」后必须出现结果提示（含 `.mrpack` 路径）与逐条警告说明 |
| 出站代理 | 设置页「下载」标签的出站代理卡：必须回显已配置代理、显示「实际生效」与「来源」；填非法值点保存要出现中文报错且不静默吞掉；填合法值保存后「实际生效」随之更新；同页「下载源策略」列表至少 2 条（来自 Core 真实规则表） |
| 新实例默认值 | 设置页「通用」标签：必须回显默认值并显示「当前生效」；填越界窗口（10 / 99999）保存后界面要显示 Core 收敛后的 `320×7680`；保存要有成功提示 |
| 游戏目录 | 设置页「通用」里游戏目录清单至少 2 条、生效标记唯一、含版本数与「平台默认」标注、写明切换要重启 Core；点另一条的「切换」后生效标记必须转移且原目录仍在清单里；「从其它启动器导入」必须列出 HMCL 条目与「加入清单」按钮，并写明不导入账号与令牌 |
| 版本列表滚动 | `.version-table` 的 `overflow-y` 必须是 `auto`/`scroll`，且 `scrollHeight > clientHeight`、设 `scrollTop` 后真的滚起来（曾经的 bug：`overflow:hidden` 把行裁掉、页面也滚不到） |
| 130% 字号不溢出 | 把 `--md-font-scale` 调到 1.3 后，文档与页面内容区都不得横向溢出（守"缩放错位"） |
| 控制台 | 全程零报错（含未捕获异常） |

本轮生产 UI 自检全部 PASS（含关于页 4 项断言与许可副本一致性）。vite dev 的 HMR 在连续改动
多个模块后可能让 Context 出现两份，报出 "useStore 必须在 StoreProvider 内使用" 这类**开发期假错**，
因此不要用 dev 自检替代生产结果。

需要人看留档时用截图脚本（同样零依赖）：

```powershell
node scripts/screenshot.mjs "$env:TEMP\shots" home instances settings
```

> 为什么不直接用浏览器 `--screenshot`：Edge 155 起该参数失效（跑完不落文件），
> 所以两个脚本都改成走 CDP 的 `Page.captureScreenshot`。

## 4. 端到端冒烟

默认模式自动新建系统临时目录，并将子 Core 的配置和游戏目录分别指向 `<home>` 与
`<home>/minecraft`，不碰真实 `%APPDATA%/.minecraft`。复用目录则必须满足 §4.1 的安全校验。

```powershell
# 专用终端；清除上一轮遗留的模式开关，确保本次确实是默认全量基础流程
Remove-Item Env:DENDRITE_SMOKE_DIR, Env:DENDRITE_SMOKE_LOADER_ONLY, Env:DENDRITE_SMOKE_VERSION_ID,
    Env:DENDRITE_SMOKE_NEOFORGE_ONLY, Env:DENDRITE_SMOKE_NEOFORGE_VERSION,
    Env:DENDRITE_SMOKE_LAUNCH_FORGE -ErrorAction SilentlyContinue
./gradlew.bat :core:smokeClient
```

真实执行、真实网络；步骤编号以 `CoreSmokeClient` 输出为准：

| 步骤 | 内容 |
| --- | --- |
| 前置 | 拉起 Core、解析握手、错误令牌拒绝、选中离线 Player |
| 1–2 | `Health` / Java 探测 |
| 3–6 | 崩溃诊断 4 类真实样本（Java 过低 / 缺前置 / 内存不足 / 未知） |
| 7–9 | Fabric 清单、Fabric 安装、原版 1.20.1 安装 |
| 10 | 原版启动、日志流、独立 watchdog 与退出回收 |
| 11–12 | Modrinth / CurseForge 搜索、安装与 SHA1 校验 |
| 13–14 | Quilt 安装、最小 `.mrpack` 导入与路径穿越防护 |
| 15 | 固定 Forge 47.4.28 官方 installer 安装 |
| 16 / 16b / 16c（扩展开关） | Forge 启动 IN_GAME；原版 1.21.1 安装；NeoForge 21.1.x 安装与启动 |
| 17 | `Shutdown` 后子 Core 退出 |

整合包**导出**不在默认序列里，用独立专项（§4.3，`DENDRITE_SMOKE_EXPORT=true`）跑，
它只要 ~1 MiB 素材、20 秒完成，适合每次改 `content/` 后随手复验。

另有一段**每种模式都会跑**的离线用例 `runLauncherSettingsCase`：读设置 →
非法代理必须被拒并给出正确格式 → 合法代理要落 `config.json` → 清空后文件里不该再有它 →
新实例默认值填越界值（10 MB / 10 / 99999）必须被收敛成 256 MB / 320×7680 且真的写进
`config.json`，最后恢复原值；多游戏目录要验：清单生效标记唯一、登记新目录后版本数真实、
移除生效目录被拒（`FAILED_PRECONDITION`）、切换后 `restart_required=true` 且配置落盘，最后切回原目录。
设置"看起来保存成功但没写盘"是最容易蒙混过关的一类 bug，所以它直接读文件核对。

完整 M1 扩展模式：

```powershell
# 与上面的默认模式一样，先清掉 loader-only / neoforge-only 等遗留开关
$env:DENDRITE_SMOKE_LAUNCH_FORGE="true"
$env:DENDRITE_SMOKE_NEOFORGE_VERSION="21.1.265"   # 本次验收锁定，须存在于兼容清单中
./gradlew.bat :core:smokeClient
Remove-Item Env:DENDRITE_SMOKE_LAUNCH_FORGE, Env:DENDRITE_SMOKE_NEOFORGE_VERSION -ErrorAction SilentlyContinue
```

**本轮状态**：Forge 47.4.28 / 1.20.1 修复后已实测 IN_GAME；此前扩展各步通过至 NeoForge 清单失败。
清单 BMCL 回退已修且真实取到260项；最新基础全量冒烟通过，Forge强制SHA1完整重装13532帧，
最新快速启动1457帧/失败0/IN_GAME/GetRunState=false；扩展回归仍因NeoForge阻塞。
NeoForge 当前因官方 SHA1 超时、BMCL `.sha1` / `.sha256` 404，**尚未安装、尚未启动**。
镜像 jar 能下载不等于有效期望哈希可用，不能用自算 hash 代替期望值。
**M1 已闭环**（配代理后官方 SHA1 可达，NeoForge 21.1.265 安装 10112 帧 + 启动 IN_GAME），
M1.5 / M2 / M3 已完成，M4 只做了代理设置入口。

### 4.1 快速启动冒烟（quicksmoke）与 NeoForge 专项

`DENDRITE_SMOKE_DIR` 必须指向**系统 TEMP 下已存在的独立子目录**，不能用 TEMP 根目录或真实游戏目录。
所有复用模式在启动 Core/写入之前检查真实路径及目录内符号链接/Windows junction 不逃逸。
不要为了复用把真实 `.minecraft` 链接进去；普通模式未设目录时自动新建 temp。

快速入口仅启动已经安装的版本，不查询清单、不运行 installer；先替换下例目录占位符：

```powershell
Remove-Item Env:DENDRITE_SMOKE_NEOFORGE_ONLY, Env:DENDRITE_SMOKE_LAUNCH_FORGE,
    Env:DENDRITE_SMOKE_NEOFORGE_VERSION -ErrorAction SilentlyContinue
$env:DENDRITE_SMOKE_DIR = Join-Path $env:TEMP "<既有冒烟目录名>"   # 内含 minecraft/versions/
$env:DENDRITE_SMOKE_LOADER_ONLY="true"
$env:DENDRITE_SMOKE_VERSION_ID="1.20.1-forge-47.4.28"
./gradlew.bat :core:smokeClient
Remove-Item Env:DENDRITE_SMOKE_LOADER_ONLY, Env:DENDRITE_SMOKE_VERSION_ID,
    Env:DENDRITE_SMOKE_DIR -ErrorAction SilentlyContinue
```

NeoForge 专项是**安装/启动**模式，不是仅启动；必须显式设置安全临时目录。
可复用已有安全目录，或如下先新建独立 TEMP 子目录（仅示例命令，不代表本轮已通过）：

```powershell
Remove-Item Env:DENDRITE_SMOKE_LOADER_ONLY, Env:DENDRITE_SMOKE_VERSION_ID,
    Env:DENDRITE_SMOKE_LAUNCH_FORGE -ErrorAction SilentlyContinue
$neoRoot = Join-Path $env:TEMP ("dendrite-neoforge-smoke-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $neoRoot | Out-Null
$env:DENDRITE_SMOKE_DIR=$neoRoot
$env:DENDRITE_SMOKE_NEOFORGE_ONLY="true"
$env:DENDRITE_SMOKE_NEOFORGE_VERSION="21.1.265"
./gradlew.bat :core:smokeClient
Remove-Item Env:DENDRITE_SMOKE_NEOFORGE_ONLY, Env:DENDRITE_SMOKE_NEOFORGE_VERSION,
    Env:DENDRITE_SMOKE_DIR -ErrorAction SilentlyContinue
```

loader-only 与 neoforge-only 互斥。启动全量脱敏日志存为 `<home>/smoke-<label>-game.log`
（UTF-8、label 小写，如 `smoke-forge-game.log`）。加载器启动用独立 **8 分钟 watchdog** 与
**9 分钟 gRPC deadline**，达到 IN_GAME 后主动 stop，继续消费 exit / 独立 crash_hint / EOF；
deadline/cancellation 不能冒充正常 EOF，主动 stop 后非零退出不能判成早期 crash。
必须同时回收游戏与启动流；Forge quicksmoke 通过不能替代最新完整 Forge 安装回归。
官方 installer 的下载器**没有重试**，`ForgeInstaller` 会对网络类失败最多重跑 3 次
（已下载的库复用），确定性错误不重试；扩展冒烟里 Forge 第 1 次失败、第 2 次成功即为此机制。

### 4.2 考古版本专项（Pre-Classic～Beta 兼容层）

同样是"安装 + 启动"模式，必须显式给安全临时目录；默认版本 `c0.30_01c`（Classic），
可用 `DENDRITE_SMOKE_ARCHAEOLOGY_VERSION` 换其它实测过的远古 id（如 `b1.7.3`、`a1.2.6`、`rd-132211`）：

```powershell
Remove-Item Env:DENDRITE_SMOKE_LOADER_ONLY, Env:DENDRITE_SMOKE_VERSION_ID,
    Env:DENDRITE_SMOKE_NEOFORGE_ONLY -ErrorAction SilentlyContinue
$archRoot = Join-Path $env:TEMP ("dendrite-arch-" + [guid]::NewGuid().ToString('N').Substring(0,8))
New-Item -ItemType Directory -Path $archRoot | Out-Null
$env:DENDRITE_HTTP_PROXY="http://127.0.0.1:7897"    # 可选：受限网络下走本地代理
$env:DENDRITE_SMOKE_DIR=$archRoot
$env:DENDRITE_SMOKE_ARCHAEOLOGY="true"
$env:DENDRITE_SMOKE_ARCHAEOLOGY_VERSION="c0.30_01c"
./gradlew.bat :core:smokeClient
Remove-Item Env:DENDRITE_SMOKE_ARCHAEOLOGY, Env:DENDRITE_SMOKE_ARCHAEOLOGY_VERSION,
    Env:DENDRITE_SMOKE_DIR, Env:DENDRITE_HTTP_PROXY -ErrorAction SilentlyContinue
```

它会连做四件事，任一不满足都算失败：
1. `indev-era`（失传条目）必须被**拒绝安装**并给出可读原因；
2. 安装时资源索引是旧式布局（`virtual` / `map_to_resources`），
   `assets/virtual/<indexId>`（必要时还有 `<gameDir>/resources`）必须真的铺出文件；
3. 版本 JSON 的 `mainClass` 是旧式入口（launchwrapper / RubyDung），且声明 Java 8；
4. 启动时自动选中 Java 8，日志出现 `Loading current icons for window`（窗口已建好）后判定 IN_GAME。

> 注意：远古版本的 natives 解压到 `versions/<id>/<id>-natives`。如果上一轮冒烟被强杀，
> 残留游戏进程会**锁住 lwjgl64.dll**，导致下一次安装出现 `解压 natives 失败` 警告。
> 处置：先按命令行核对并结束该 PID，再用干净临时目录重跑，不要把这警告当成产品缺陷。

### 4.3 整合包导出专项（`ExportModpack` 端到端）

同样是"安装 + 校验"模式，必须显式给安全临时目录。用最小的考古版本当素材（~1 MiB，
比原版 1.20.1 的 200 MB 快得多），只验打包链路，不启动游戏：

```powershell
Remove-Item Env:DENDRITE_SMOKE_LOADER_ONLY, Env:DENDRITE_SMOKE_VERSION_ID,
    Env:DENDRITE_SMOKE_NEOFORGE_ONLY, Env:DENDRITE_SMOKE_ARCHAEOLOGY -ErrorAction SilentlyContinue
$exportRoot = Join-Path $env:TEMP ("dendrite-export-" + [guid]::NewGuid().ToString('N').Substring(0,8))
New-Item -ItemType Directory -Path $exportRoot | Out-Null
$env:DENDRITE_HTTP_PROXY="http://127.0.0.1:7897"    # 可选：受限网络下走本地代理
$env:DENDRITE_SMOKE_DIR=$exportRoot
$env:DENDRITE_SMOKE_EXPORT="true"
./gradlew.bat :core:smokeClient
Remove-Item Env:DENDRITE_SMOKE_EXPORT, Env:DENDRITE_SMOKE_DIR, Env:DENDRITE_HTTP_PROXY -ErrorAction SilentlyContinue
```

它断言的是"导出没有骗人"，逐条：
1. 装上 `c0.30_01c` 并建隔离实例（不启动游戏）；
2. 往实例的 `mods/` 放一个**真实 jar**（版本 jar 复制过去，只为验证逐字节复制，不声称它是模组）、
   `config/` 放一个配置、`logs/` 与 `saves/` 各放一个"绝不该进包"的文件；
3. 调 `ExportModpack`（`include_saves=false`），回报字节数必须等于真实文件大小；
4. 解包核对：条目正好是 `modrinth.index.json` + `overrides/mods/payload.jar` +
   `overrides/config/smoke.json`；`logs/`、`saves/` 一个都不许有；
5. 索引必须是 `formatVersion=1`、`dependencies.minecraft` 等于实例版本、
   **`files[]` 为空**（本地 jar 没有可信下载地址，编一个只会导出"别人装不上"的包）；
6. 归档内 jar 的 sha1 必须与源文件一致。

本轮实测输出：安装 8 个文件 / 1 MiB / 17 s，导出 **2 文件 / 271735 字节**，
载荷 sha1 `54622801f5ef1bcc1549a842c5b04cb5d5583005` 与源 jar 相同，警告只有一条
「这个实例没有加载器（原版），导出包里只声明 Minecraft 版本」。

## 5. 环境变量一览

| 变量 | 作用 | 默认 |
| --- | --- | --- |
| `DENDRITE_HOME` | 配置目录 | `%APPDATA%\DendriteLauncher` |
| `DENDRITE_GAME_DIR` | 游戏目录覆盖 | `%APPDATA%\.minecraft` |
| `DENDRITE_CORE_TOKEN` | 访问令牌 | 未设则自动生成并随握手行回传 |
| `DENDRITE_CORE_PORT` | 期望端口 | `0`（系统分配） |
| `DENDRITE_CORE_JAR` | 显式指定 Core jar | 自动按修改时间挑 `*-all.jar` |
| `DENDRITE_PARENT_PID` | 父进程 PID，启用看门狗 | 未设则看门狗不启用 |
| `DENDRITE_LAUNCH_ID` | 本次启动的唯一标记（写入游戏进程环境） | 每次启动自动生成 |
| `DENDRITE_LAUNCH_BRAND` | 启动器标识（写入游戏进程环境） | 品牌名 |
| `DENDRITE_SMOKE` | 开启联网测试 | 未设 = 跳过 |
| `DENDRITE_SMOKE_LAUNCH_FORGE` | 完整扩展：Forge 启动 + 原版 1.21.1 + NeoForge 安装/启动 | 未设 = 不跑扩展 |
| `DENDRITE_SMOKE_DIR` | 复用已存在的 TEMP 安全独立子目录（含链接逃逸校验） | 未设 = 新建 temp；专项入口必须显式设 |
| `DENDRITE_SMOKE_LOADER_ONLY` / `DENDRITE_SMOKE_VERSION_ID` | 已安装版本快速启动，不查询/安装 | `true` 时必须设目录与版本 ID |
| `DENDRITE_SMOKE_NEOFORGE_ONLY` | 专项准备原版 1.21.1 并安装/启动 NeoForge | 未设 = 关闭；与 loader-only 互斥 |
| `DENDRITE_SMOKE_NEOFORGE_VERSION` | 锁定兼容清单中的 NeoForge 版本 | 未设用该次清单推荐；本次验收显式锁 21.1.265 |
| `DENDRITE_SMOKE_ARCHAEOLOGY` | 考古版本专项：安装 + 启动一个 2009～2011 的远古版本 | 未设 = 关闭；与另外三个专项互斥 |
| `DENDRITE_SMOKE_ARCHAEOLOGY_VERSION` | 指定考古版本 id | `c0.30_01c` |
| `DENDRITE_SMOKE_EXPORT` | 整合包导出专项：装最小版本 → 建实例 → `ExportModpack` → 解包校对 | 未设 = 关闭；须配 `DENDRITE_SMOKE_DIR` |
| `DENDRITE_SMOKE_JAVA_DOWNLOAD` | Java 下载专项：真下一个 JDK 并安装（需 `DENDRITE_SMOKE=true`） | 未设 = 只验清单与官方 SHA256 |
| `DENDRITE_SMOKE_JAVA_MAJOR` | 上面真下载的目标主版本 | `17` |
| `DENDRITE_HTTP_PROXY` | 出站 HTTP/SOCKS 代理（如 `http://127.0.0.1:7897`），同时作用于 Core 的 HttpClient 与 installer 子进程 | 未设 = 直连；回环地址永远直连 |
| `-Ddendrite.httpProxy` | 同上，但优先级最高（临时排障用） | 未设 |
| `DENDRITE_CURSEFORGE_KEY` | CurseForge 官方 API Key（覆盖配置文件） | 未设 = 只用免 Key 镜像 |

代理的取值顺序：`-Ddendrite.httpProxy` > `DENDRITE_HTTP_PROXY` > `HTTPS_PROXY`/`HTTP_PROXY`
（含小写）> `config.json` 的 `httpProxy`。写 `none` / `direct` 表示显式直连；支持
`host:port`、`http://host:port`、`socks5://host:port`；**不支持**带认证的
`user:pass@host`（会告警并忽略，而不是发出必然 407 的请求）。

## 6. 改代码的规矩

### 6.1 协议变更

只加字段、不改已有字段号。改完必须两侧同时重新生成：

```powershell
./gradlew.bat :core:build            # Java 侧
cargo build --manifest-path ui/src-tauri/Cargo.toml   # Rust 侧（tonic 重新生成）
```

详细步骤见 [PROTOCOL.md](PROTOCOL.md#新增一个-rpc-的正确顺序)。

### 6.2 目录结构

**不得自造 `.minecraft` 内部结构**。这是「用户已有游戏目录可无损复用」的前提。
新增落盘位置前先确认官方启动器/HMCL 是怎么放的。

**测试与冒烟同样不许碰真实游戏目录。** 尤其 `GameDirectory.resolve(configDir, null)`：
传入 `null` 配置时它会忽略 `configDir`、回落到平台默认 `%APPDATA%\.minecraft`。
写涉及游戏目录的单测时必须用

```java
LauncherConfig config = LauncherConfig.defaults();
config.setGameDirectory(tmp.toString());
GameDirectory game = GameDirectory.resolve(tmp.resolve("cfg"), config);
assertTrue(game.root().startsWith(tmp.toAbsolutePath().normalize()));   // 守卫：逃出去就立刻失败
```

`ModpackExporterTest` 第一版就是漏了这层，把 `versions/fabric-loader-0.15.7-1.20.1/`
和一整套假文件写进了开发机真实的 `.minecraft`（已清理，真实实例未受影响）。

### 6.3 崩溃规则

改 `core/src/main/resources/crash/crash-tree-v1.json`，不改 Java。
加规则时注意：

- 每条规则必须能被某段**真实日志**触发，并且配一个反例（不该被它命中的日志）。
- 更精确的规则要加守卫（如 `loaderNotIn`），否则会抢走本该由专用规则给出的结论。
- 建议文本里**不允许**出现堆栈原文。

### 6.4 前端

- 颜色只用 `--md-*` 角色变量，不硬编码色值；换种子色时全部角色自动重算。
- 图标用 `ui/src/icons.tsx` 的内联 SVG，`currentColor` 跟随主题。
  **不用 emoji、不用图标字体**。
- 动效用纯 CSS。JS 动画库在这个环境里出现过首帧 `opacity: 0` 卡住的问题，已全部移除。

## 7. 排错清单

| 症状 | 原因与处置 |
| --- | --- |
| 界面起来了但所有功能报错 | Core 没起来。看外壳 stderr 里转发的 Core 日志；常见原因：JDK 版本不对、jar 不存在 |
| 某些 RPC 莫名 `UNIMPLEMENTED` | 极可能是加载了旧 jar。核对 jar 修改时间与实际路径，重新 `fatJar` 或设 `DENDRITE_CORE_JAR`，不要直接删除缓存 |
| 启动第二个实例直接失败 | 设计如此：`.dendrite.lock` 保证单写者。关掉另一个实例 |
| Core 启动但没握手 | stdout 被污染了。检查是否有代码往 `System.out` 打印（日志必须走 `logback.xml` → stderr） |
| 游戏目录不对 | 看 Core 日志里「游戏目录来自…」那一行，确认是环境变量、配置文件还是平台默认生效 |
| `pnpm install` 报代理错误 | 全局 pnpm 配置里的 `proxy`/`httpsProxy` 指向了未启动的代理 |
| 安装版报「找不到 Core jar」 | 确认 `<安装目录>/resources/core-all.jar` 存在；先用 `gradlew :core:stageCoreJar` 暂存再打包 |
| 单测跑完真实 `.minecraft` 里多了奇怪目录 | 测试用了 `GameDirectory.resolve(root, null)`，它会回落到平台默认目录。改用 `LauncherConfig.setGameDirectory(tmp)` + 断言 root 在临时目录内（见 §6.2） |
| 大文件被改成了一行 | PowerShell 里 `$a[0] + $a[1..n]` 会 join 字符串与数组（空格分隔），一次手滑就把整个源文件折成一行。用 `edit` 精确替换，或 `[System.IO.File]::ReadAllLines/WriteAllLines` 逐行处理 |
| 对话框的「关闭 / 取消 / 知道了」点了没反应 | 旧实现只在动作带 `onClick` 时才关窗，已修：任何动作点完都关闭，需要留住时让 `onClick` 返回 `false` |
| `cargo build` 报 `unknown field 'requireLiteralLeadingDot'` | 本地 `tauri-build` 比 `@tauri-apps/cli` 旧。该字段属较新版本，当前 Rust 侧不认识，已从 `tauri.conf.json` 移除；改用 `assetProtocol.enable + scope` 即可（绝对路径不需要它） |
| 配置了 `assetProtocol.enable` 却报 `Please add the protocol-asset feature` | `Cargo.toml` 的 `tauri` 依赖必须带 `features = ["protocol-asset"]`，否则本地图片/图标显示不出来 |
| CurseForge 搜索报 403 / 无结果 | 官方接口要 API Key。不配 Key 时应自动走免 Key 镜像；若镜像也不可用，配 `DENDRITE_CURSEFORGE_KEY` |
| esbuild 安装脚本被拦 | 需要 `ui/pnpm-workspace.yaml` 里的 `allowBuilds: esbuild: true` |
| 前端打包体积 | 本轮约 492 kB（gzip 166 kB），`pnpm build` 与生产 UI 自检已通过，仍在 500 kB 警告线以内 |
| Forge `ResolutionException`：minecraft 与 `_1._20._1` 重复导出包 | 检查 ignoreList 是否排除了实际原版 primary jar；根因已证实，不归咎 Java 21，见 HANDOFF §4/§7 |
| 子进程退出但尾部异常缺失 | 检查 stdout/stderr EOF 与 dispatcher 排空；共享 3 秒 + 5 秒有界预算，超时明确警告，回归见 `GameProcessTest` |
| 内容 API 长时间挂在 DNS/send/响应体 | 两 API 共用 `ContentHttp` 的每次请求整体 30 秒 + 100ms 预算；超时/中断取消，中断不再尝试后端 |
| NeoForge 镜像 jar 可下载但安装仍失败 | 先获取有效独立 installer SHA1；当前官方超时、BMCL 旁文件 404，不跳过校验，不用自算 hash 假充期望值 |
| `cargo build` 有增量 lock 拒绝访问警告 | 本轮构建通过且未删除缓存；先核对占用与最终构建结果，不把警告误写成失败或直接清缓存 |

## 8. 提交前自检

```powershell
# 仓库根目录；先按 §3 设置临时测试目录
./gradlew.bat :core:build :core:checkVersion
pnpm --dir ui build
cargo build --manifest-path ui/src-tauri/Cargo.toml
```

四项都过再提交。改动了安装/启动/内容相关逻辑时，额外跑一次 `:core:smokeClient`。
文档里提到的状态如果变了，同步更新 `docs/FEATURES.md` 与 `docs/PROTOCOL.md` 的状态表 ——
**过期的文档比没有文档更有害**。
