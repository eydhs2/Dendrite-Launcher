# HMCL 功能广度对照与补齐路线图（T3 · Dendrite Launcher）

> **触发**（用户原话，2026-12-13）：「我发现 HMCL 的很多小功能（包括实例管理的功能，设置里的）特别全面，开发者、玩家都能顾及，而且正好解决页面'空荡荡'问题。」
>
> **本文回答三个问题**：
> 1. HMCL 到底多了哪些功能？在哪个文件的哪一段？（可指到源码）
> 2. 我们缺哪些？是"没做"还是"做了但界面上没有"？
> 3. 按价值/成本排，先补哪 10 条能最快让页面"不空"？

| 项 | 值 |
|---|---|
| HMCL 基线 | `hmcl_reference/`，commit `2ab99eb`（最新），UI 层 205 个 Java 源文件 / 49,914 行 |
| 我们基线 | `ui/src/**` 73 个 ts/tsx / 26,021 行；`core/src/main/java/**` 94 个 Java / 30,745 行；`docs/FEATURES.md` 845 行 |
| 前作 | `docs/design/HMCL-ANALYSIS.md` §7 F 的 15 组小功能清单；本文在其上**细化到子页级 + 设置项级**，并给成本/优先级 |
| 口径 | **只参考功能与信息架构，不复制代码/资源**（HMCL 为 GPL-3.0，我们 AGPL-3.0；行为与布局不受版权保护，代码/文案/图标不受此豁免） |
| 成本口径 | 低 ≤1 人日 / 中 2–4 人日 / 高 ≥5 人日 或需 NBT 读写等高风险能力（**量级估算，非承诺**） |
| 优先级口径 | **P0** = 直接解决"空荡荡"且玩家高频 / **P1** = 下一轮次要 / **P2** = 有价值可后置 / **不做** = 明确弃 |

---

## 0. 结论速览（TL;DR）

1. **HMCL 的"功能多"是结构乘法，不是每页堆按钮**：4 个一级页 × **每个实例 8 个内容子页** × 每个子页「工具栏 + 列表 + 上下文菜单 + 空态」× 4 个全局工具（任务中心 / 日志 / NBT / 联机）。我们比它**少一层**——实例只有一个抽屉，所以再怎么加卡片也"满"不起来。
2. **缺口 70% 在实例工作面，不在设置**。HMCL `ui/instances/**` = 28 文件 / 10,309 行，占它 UI 的 20.7%；我们 `ui/src/pages/Instances.tsx` = 1 文件 / 2,417 行，其中**实例设置只有抽屉 4 段（约 240 行）**，其余几乎全是列表 + 游戏目录 + 扫描 + 空态。设置侧 HMCL `ui/main/**`+`ui/game/**` = 17 文件 / 8,792 行，我们 `Settings.tsx`+`JavaSettings.tsx` = 2,436 行——比例 3.6:1，但设置页"看着空"的真正原因是**我们只有 1 层（启动器设置），HMCL 有 2 层（启动器设置 + 全局游戏设置预设）**。
3. **最高性价比 = 一个通用「实例内容读写」能力 + 实例详情子页骨架**。模组/资源包/截图/日志/备份/数据包 6 个小功能都是"列目录 + 读写文件"，共享同一个 Core 能力；做完一次，6 个子页同时解锁。反过来：NBT 读写（世界信息/数据包启停/服务器管理）、NBT 编辑器、多人联机应**明确暂缓**——它们是另外 3 个独立能力，性价比远低于前 6 个子页。

---

## 1. 为什么 HMCL 看起来"功能特别多"：结构乘法

### 1.1 规模对照（实测行数，含空行）

| 模块 | HMCL 文件数 | HMCL 行数 | 我们对应物 | 我们行数 |
|---|---:|---:|---|---:|
| 实例管理 `ui/instances/**` | 28 | **10,309** | `ui/src/pages/Instances.tsx` | 2,417 |
| 设置·启动器 `ui/main/**` | 14 | **5,214** | `ui/src/pages/Settings.tsx` + `JavaSettings.tsx` + `Accounts.tsx` | 3,121 |
| 设置·全局游戏设置 `ui/game/**` | 3 | **3,578** | 无（只有「新实例默认值」6 项） | 0 |
| 下载 `ui/download/**` | 12 | 2,529 | `ui/src/pages/Download.tsx` + `InstallGame.tsx` | 2,149 |
| 账户 `ui/account/**` | 10 | 2,461 | `ui/src/pages/Accounts.tsx` + `PlayerHead.tsx` | 846 |
| 导出整合包 `ui/export/**` | 4 | 1,026 | `core/.../content/ModpackExporter.java`（287）+ 前端对话框 | ~400 |
| NBT `ui/nbt/**` | 5 | 360 | 无 | 0 |
| 多游戏目录 `ui/directory/**` | 3 | 417 | `Instances.tsx` 左栏 + `Settings.tsx` `GameDirectoriesCard` | ~400 |
| 联机 `ui/terracotta/**` | 2 | 719 | 无 | 0 |
| **UI 合计** | **205** | **49,914** | `ui/src/**` | **26,021** |

> 证据：HMCL `ui/instances/GameInstancePage.java:129-135`（8 个子页的注册）、`:137-174`（两个功能密集的弹出菜单）；我们的 `ui/src/pages/Instances.tsx:1520-1760`（抽屉 4 段）与 `ui/src/nav.ts`（`PageId` 里**没有实例详情页**，只有 `instances` 列表页）。

### 1.2 结构对比图

```
HMCL:
  一级 4 项（账户卡常驻侧栏）── 主页 / 实例列表 / 下载 / 设置
       └─ 实例列表 ──(点行)──> 实例工作台（整页，左侧 8 项子导航）
                                 ├ 游戏设置   （40+ 项，3 组 + 高级 4 组）
                                 ├ 自动安装   （已装组件 + 本地安装包）
                                 ├ 模组管理   （启停/删除/搜索/更新检查/详情）
                                 ├ 资源包管理 （启停/删除/添加/兼容性警告）
                                 ├ 世界管理   （世界列表 → 世界信息/备份/数据包/导出）
                                 ├ 原理图管理 （schem/litematic/nbt + 元信息）
                                 ├ 截图管理   （网格/预览/删除/设为启动器背景）
                                 └ 服务器管理 （servers.dat 增删改/进入服务器）
       └─ 全局工具：任务中心 / 启动器日志导出 / NBT 编辑器 / 联机大厅

我们:
  一级 4 项（账户卡在侧栏，等价）── 主页 / 实例 / 下载 / 设置
       └─ 实例页 ──(点行)──> 右侧抽屉（4 段：游戏性能 / Java / 高级参数 / 扫描信息）
       └─ 全局工具：崩溃诊断页 / 意外退出面板 / 服务条款 / 关于
```

**结论**：HMCL 的"全面"是 8 个子页 × 每页 5–10 个动作的乘积；我们的实例工作面只有 1 个抽屉（约 12 个可改字段 + 4 个实例动作）。这是"页面空荡荡"的**结构性**原因，不是留白问题。

### 1.3 "空荡荡"的三个来源（逐条归因）

| # | 来源 | 证据 | 影响页面 |
|---|---|---|---|
| E1 | 实例只有抽屉，没有工作面 | 抽屉 4 段仅设置字段（`Instances.tsx:1552-1755`），无任何内容子页 | 实例页 / 主页（当前实例卡只给"去设置"） |
| E2 | 设置只有单层，缺"全局游戏设置"这一整页 | HMCL `LauncherSettingsPage.java:67-77` 共 8 个页签，其中第一个是「全局游戏设置」（`ui/game/GameSettingsPage.java` 2,640 行）；我们 `Settings.tsx:81-124` 只有 6 个锚点，且「启动」锚点里的"新实例默认值"只有 6 项 | 设置页 |
| E3 | 没有"工具型页面"承接小功能 | HMCL 有任务中心/日志/联机/NBT 四个全局工具页；我们没有对应物，所有小功能无处安放 | 主页（只剩余启动卡 + 最近实例）/ 所有页面底部空白 |

---

## 2. A. 实例管理：8 个子页逐项对照（重点）

### 2.0 总览

| # | 子页 | HMCL 源码 | 行数 | 我们 | 缺口级别 |
|---|---|---|---:|---|---|
| A1 | 游戏设置 | `ui/game/GameSettingsPage.java`（实例模式） | 2,640 | 抽屉 4 段（约 25 项中的 12 项） | **中** |
| A2 | 自动安装（组件） | `ui/instances/InstallerListPage.java` + `construct/InstallerItem.java` | 174 + — | 无（加载器只在抽屉只读显示） | 中 |
| A3 | 模组管理 | `ui/instances/ModListPage.java` + `ui/instances/AddonUpdatesPage.java` | 895 + 476 | 只有一次性 `ScanMods` 诊断报告 | **大** |
| A4 | 资源包管理 | `ui/instances/ResourcePackListPage.java` | 702 | 无（下载页能装进目录，不能管理） | **大** |
| A5 | 世界管理 | `WorldListPage` / `WorldManagePage` / `WorldInfoPage` / `WorldBackupsPage` / `WorldExportPage` / `DataPackListPage` | 406+250+673+255+65+417 | **完全没有**（proto 无任何存档相关字段） | **大** |
| A6 | 原理图管理 | `ui/instances/SchematicsPage.java` | 863 | 无 | 中 |
| A7 | 截图管理 | `ui/instances/ScreenshotsPage.java` | 459 | 无 | 中（低成本） |
| A8 | 服务器管理 | `ui/instances/ServersPage.java` | 973 | 无 | 中（高成本） |
| A9 | 实例工具栏（浏览目录 / 管理动作 / 清理） | `GameInstancePage.java:137-199, 305-398` | — | 部分：重装/克隆/导出/删除 | 中（低成本） |

### 2.1 A1 游戏设置（`GameSettingsPage.java`，是我们抽屉的超集）

HMCL 实例设置真实分组（按源码 `rootPane` 拼装顺序，`GameSettingsPage.java:150-179`）：

| 组 | 项（HMCL 文案） | 行号 | 我们抽屉 | 缺口 |
|---|---|---|---|---|
| 基本 | 游戏图标（选/删） | 181-186 | ✓ 有（`Instances.tsx:1500-1540`） | — |
| 基本 | 预设继承（父预设选择） | 188-196 | ✗ | 依赖「全局预设」（B1） |
| 基本 | 默认版本隔离策略（从不 / 总是 / 仅模组 + 说明） | 337-352 | △ 只有开/关默认值（`Settings.tsx:1004-1014`） | 缺"仅模组"档 |
| 基本 | 版本隔离（当前实例开关 + 副标题） | 353-357 | ✓ 有（`Instances.tsx:1643-1670`） | — |
| 游戏 | 游戏 Java：自动 / 指定版本 / 自定义路径（单选 + 文件选择器） | 199-238 | ✓ 有（Java 运行时段） | — |
| 游戏 | 游戏内存：自动分配 / 手动（滑杆 + 数字 + 设备内存状态条） | 386-429 | △ 只有 max/min 数字输入 | 缺"自动分配"与内存占用可视化 |
| 游戏 | 游戏窗口类型（窗口化 / 全屏 / 最大化） | 457 | ✗ | **缺** |
| 游戏 | 游戏窗口分辨率 | `settings.game.dimension` | ✓ 有（宽×高） | — |
| 游戏 | **快速游玩 QuickPlay**（无 / 单人世界 / 多人服务器 / Realms） | 511-575 | ✗ | **缺（高性价比）** |
| 游戏 | 高级选项：运行路径 / 游戏参数 / 环境变量 / 进程优先级 | 580-624 | △ 只有额外游戏参数 | 缺环境变量、进程优先级、独立运行路径 |
| 启动器 | 启动器可见性（保持 / 隐藏 / 隐藏并在结束后重开 / 结束后关闭） | 439-446 | ✗ | 缺（需进程/窗口策略） |
| 启动器 | 允许自动 Agent（影响游戏体验的注入） | 447-450 | ✗ | 缺（可只做开关+说明） |
| 启动器 | 不自动切换游戏语言 | 451-455 | ✗ | 缺（低价值） |
| 启动器 | 查看日志 / 输出调试日志 | 496-503 | △ 有运行控制台，无"落盘日志查看/调试开关" | **缺（日志导出）** |
| 启动器 | 不检查游戏完整性 | 505-509 | ✗ | 缺（开发者向） |
| 高级·JVM | 不使用 javaw / 不添加默认参数 / 不自动加优化参数 / 不检查 JVM 兼容性 / JVM 参数 / 最低内存 / Metaspace / 已弃用内存选项 | 631-703 | △ 额外 JVM 参数 + max/min 内存 | 缺 6 项（多为开发者向） |
| 高级·命令 | 游戏启动前命令 / 包装命令（如 optirun）/ 游戏结束后命令 | 710-748 | ✗ | **缺（开发者向高性价比）** |
| 高级·图形 | 图形 API（默认/OpenGL/Vulkan，仅 26.2+）/ OpenGL 渲染器 / Vulkan 渲染器（20+ 驱动名单）/ 高性能 GPU | 750-815 | ✗ | 缺（对我们跑 26.x 有实际价值） |
| 高级·本地库 | 使用自定义本地库 / 本地库路径 / 不替换本地库 / 系统 GLFW-SDL / 系统 OpenAL | 815-849 | ✗ | 缺（默认不需要） |
| 覆盖语义 | 「当前继承预设」↔「使用实例特定设置」按钮 + tooltip | 2,084-2,103（`IndependentSettingBinder`） | ✗ | **缺（结构性）** |

> 我们现状证据：`ui/src/pages/Instances.tsx:1552-1755` —— 段标题只有 4 个：游戏性能 / Java 运行时 / 高级参数 / 扫描信息。**能改的字段约 12 个，HMCL 是 40+ 项。**

### 2.2 A2 自动安装（`InstallerListPage.java`）：让"装了什么"可见

| 能力 | 证据 | 我们 |
|---|---|---|
| 已安装组件列表：原版 / Fabric / Forge / NeoForge / LiteLoader / OptiFine / Quilt / LegacyFabric / Cleanroom，每项显示版本 | `InstallerListPage.java:66-110`；`InstallerItem` 的 `InstalledState` | ✗（抽屉只显示 `loader + loaderVersion` 一行只读） |
| 组件动作：安装（换版本）/ 移除（改 `libraries` 与 patches） | 同上 `:104-115` | ✗ |
| 从本地文件安装/升级（拖 jar/exe 进页面） | `:36-49` | ✗ |
| 组件是否"清晰可编辑"（`isClear` / manifest `isModifiable`）判断 | `:93-99` | ✗ |

> 我们已有 `core/.../instance/InstanceLoaderDetector.java`（552 行，加载器识别）与 `core/.../download/LoaderCatalog`，**读侧数据已有一半**，缺的是"组件视图 + 移除/升级动作"。
> ⚠ 重要：我们 `core` 目前**没有**"移除组件/改 libraries"的能力（`proto/launcher.proto:905` InstallService 只有 install 类 RPC），这是中成本项，不是纯 UI。

### 2.3 A3 模组管理（`ModListPage.java` 895 行 + `AddonUpdatesPage.java` 476 行）

HMCL 模组页的完整能力（按源码 i18n key 清单逐项）：

| 能力 | 证据（`ModListPage.java`） |
|---|---|
| 列表：模组图标 / 名称 / 版本 / 加载器 / 文件名 / 大小 / 是否启用 | 类结构与 cell（`:87-150`） |
| 搜索（100ms 防抖）+ 全选 + 批量启用/禁用 + 批量删除（含确认） | `:150-230` |
| 启用/禁用（`.disabled` 后缀重命名，列表内即时反馈；失败提示"文件被占用"） | `mods.toggle.failed` / `:726` |
| 添加（文件选择器 + 拖拽，支持 `extension.mod`）；添加成功/失败 toast | `mods.add.title` / `mods.add.success` |
| 下载模组（直接进内容浏览，锁定当前实例为目标） | `mods.download` |
| **检查更新**（Modrinth + CurseForge 双源；release/beta/alpha 通道；更新日志；批量更新；"更新整合包内模组会损坏整合包"警告） | `mods.add` 工具栏 `:193-230`；`:431-466`；`AddonUpdatesPage.java` 全文 |
| 模组详情弹窗：名称 / 版本 / 作者 / 官方页面 / MC 百科搜索与页面 / 回退（`mods.restore`）/ 打开文件位置 | `:291-313`；`:585-700` |
| 加载器不匹配警告（`mods.warning.loader_mismatch`）、未识别模组显示文件名（`mods.unknown`） | i18n 清单 |
| 整合包实例的模组"回退到整合包原始版本" | `mods.restore` |

**我们**：只有 `ScanMods` 一次性诊断（`docs/FEATURES.md:92`：「缺前置 / 同模组多份 / 跨加载器 / 坏包」，报告可复制），入口是实例行内"检查模组"图标与退出面板。
**关键发现（决定成本）**：`ScanMods` 返回的 `ScannedMod` 已含 `fileName / modId / name / version / format / sizeBytes / dependencies`（`core/.../content/ModScanner.java:57-70`，proto `ModScanReport.mods`），**模组列表页的数据 90% 已经在了**；缺的是"启停/删除/添加"三个写动作和"更新检查"（可复用现有 `SearchMods` 双源）。

### 2.4 A4 资源包管理（`ResourcePackListPage.java` 702 行）

| 能力 | 证据 |
|---|---|
| 列表：`pack.png` 图标 / 名称（`pack.mcmeta` description）/ 格式版本 / 文件大小 / 是否启用 | 页面主体 |
| 启用/禁用、批量删除（确认）、添加、下载资源包、搜索、打开目录 | 工具栏 `:146-148`、`:381-384` |
| **兼容性警告**：适用于新版本 / 旧版本 / 元数据无效 / 缺 `pack.mcmeta` / 覆盖实例元数据（`resourcepack.warning.*` 5 种）+"不兼容资源包可能不正常，仍要启用？"确认 | i18n 清单 |
| 整合包内资源包更新警告（`resourcepack.update_in_modpack.warning`） | i18n 清单 |

**我们**：无。下载页可以把资源包装进 `resourcepacks/`（`ContentTarget.RESOURCEPACK`，`proto/launcher.proto` 枚举），装完就管不了。
**核对澄清**：HMCL 资源包页**没有**拖拽排序（源码全文无 `sort/order/comparator` 相关实现）；任务书里"资源包排序"一项在 HMCL 现版并不存在，我们不必做。

### 2.5 A5 世界管理（6 个文件，共 2,066 行）：缺口最大的一族

HMCL 的世界管理是"列表页 + 管理页 + 信息页 + 备份页 + 导出向导 + 数据包页"的页面族：

| 子功能 | HMCL 能力清单 | 证据 |
|---|---|---|
| 世界列表 | 世界图标 / 名称 / 游戏版本 / 上次游玩时间 / 使用中（`world.locked`，游戏运行时禁止操作）/ "显示全部"（默认隐藏未加载/损坏）/ 添加（zip）/ 下载世界 / 打开目录 | `WorldListPage.java:86, 220-228` |
| 世界操作 | 进入世界（QuickPlay `--quickPlaySingleplayer`）/ 生成进入世界的启动脚本 / 管理此世界 / 导出 / 复制 / 删除（占用检测） | `WorldListPage.java:247-380`；`WorldManageUIUtils.java` |
| **Chunkbase 地图** | 种子地图 / 要塞地图 / 下界要塞地图 / 末地城地图（读种子后带参数打开网页） | `world.chunkbase.*` |
| 世界信息 | 名称 / 游戏版本 / 图标（**64×64 PNG 校验**，可改）/ 随机种子 / 出生点 / 上次游玩 / 游戏时长（天/时/分）/ 允许作弊 / 生成建筑 / 难度 + 锁定难度 / 玩家信息（位置、上次死亡位置、床/重生锚、游戏模式、生命、饥饿、饱和度、经验等级）/ 三维度（主世界·下界·末地） | `WorldInfoPage.java`（673 行，含 `level.dat` 解析） |
| 世界备份 | 按时间戳创建备份 / 列表 / 删除 / 还原；"世界正在使用中，请关闭游戏后重试"；进度态"正在备份中……" | `WorldBackupsPage.java:50-120`；`WorldBackupTask.java`（75 行） |
| 世界导出 | 导出向导（选位置 → 打包） | `WorldExportPage.java` + `WorldExportPageSkin.java` |
| 数据包 | 列表 / 启用禁用（改 `level.dat`）/ 添加 / 删除 / "游戏运行中请用 `/reload`"提示 | `DataPackListPage.java`（417 行） |

**我们**：`grep` 全仓 `.saves` / `saves/` 无任何实现；`proto/launcher.proto` 的 `InstanceService`（`:608`）只有 CRUD 与扫描问题，**没有任何存档/备份字段**。
**成本拆解**（很重要）：这一族必须拆三段做——
- 低：备份/导出（zip 打包世界文件夹，不需要解析 NBT）+ 列表（文件夹名/大小/修改时间/`icon.png`）
- 中：进入世界（QuickPlay 启动参数，纯 Core 参数拼接）
- 高：世界信息（`level.dat` NBT 解析）、数据包启停（NBT 读+写）

### 2.6 A6 原理图管理（`SchematicsPage.java` 863 行）

| 能力 | 证据（i18n 清单） |
|---|---|
| 支持 3 种格式：Schem（Schematica/WE/MCEdit）、NBT 结构（原版/机械动力）、Litematic（Litematica） | `schematics.info.type.*` |
| 目录分组 + "%d 个子项"计数 + 新建文件夹（名称校验） | `schematics.sub_items` / `schematics.create_directory.*` |
| 元信息：名称 / 类型 / 作者 / 创建时间 / 修改时间 / 区域数量 / 总体积 / 总方块数 / 包围盒尺寸 / 数据版本 / 原理图版本 | `schematics.info.*` |
| 安装投影模组（一键跳到内容下载） | `schematics.install_mod` |

**我们**：无。**判断**：玩家群体窄（建筑/红石玩家），且"元信息"需要解析 3 种 NBT 容器 → P2 / 只做"文件列表 + 打开目录 + 安装投影模组入口"的低配版即可。

### 2.7 A7 截图管理（`ScreenshotsPage.java` 459 行）：低成本高观感

| 能力 | 证据 |
|---|---|
| 网格缩略图列表 + 全选 + 删除（确认）+ 清空全部（强确认） | `screenshots.clear.confirm` |
| 按日期筛选 | `:94`（`button.select_date`） |
| 复制图片到剪贴板 / 打开目录 | `:99, 350-355` |
| **设为启动器背景** | `:431-450`（`screenshots.set_as_bg`） |

**我们**：无。但"设为启动器背景"我们**已有接收端**：`ui/src/theme.tsx:206-234` 的 `BackgroundType = none | builtin | image | video` 已支持本地图片。所以这个子页是"纯读目录 + data URL 缩略图 + 复用现有背景设置"，成本最低。
**注意**：需要"读图片为 data URL"的通道；我们已有先例（`InstanceInfo.icon_data_url`，`proto/launcher.proto:InstanceInfo.icon_data_url`）。

### 2.8 A8 服务器管理（`ServersPage.java` 973 行）

| 能力 | 证据（i18n 清单） |
|---|---|
| 读 `servers.dat` 列出服务器（名字/地址/图标/是否当前实例）/ 显示全部（`server.manage.show_all`） | `ServersPage.java` 主体 |
| 添加 / 编辑 / 删除（写 `servers.dat`，外部修改检测：`server.manage.file.error.external`）/ 复制地址 / 复制到当前实例 | `server.manage.*` |
| **进入服务器**（QuickPlay `--quickPlayMultiplayer`）/ 生成启动脚本 | `instance.launch_and_connect_server` |
| 服务器资源包字段、地址合法性校验 | `server.resourcepack` / `server.address.malformed` |

**我们**：无。**判断**：写 `servers.dat` 是 NBT 写，风险与成本都高。低配版（只读解析 + 复制地址 + QuickPlay 进入）价值 80%、成本 40%，建议先做低配。

### 2.9 A9 实例工具栏（`GameInstancePage.java`）：最便宜的一大块

HMCL 实例页左下有两个入口（"浏览"与"管理"），里面塞了 20 个动作：

| 入口 | 动作清单 | 行号 |
|---|---|---|
| 浏览（`settings.game.exploration`） | 游戏目录 / config / mods / resourcepacks / saves / schematics / shaderpacks / screenshots / logs / crash-reports —— **10 个"打开目录"** | `:137-152` |
| 管理（`settings.game.management`） | 测试启动 / 生成启动脚本 / 重命名 / 复制实例（可选"复制世界"）/ 删除（区分"隔离实例会连世界一起删"与"可从回收站恢复"两种确认文案）/ 导出整合包 / 截图管理 / 服务器管理 / 更新游戏资源索引 / 删除所有资源文件 / 删除所有库文件 / 清理游戏文件夹（logs/crash-reports，带 tooltip） | `:154-174`；`:305-398` |
| 顶部工具栏 | 更新整合包（仅整合包实例可见）/ 测试启动 / 浏览 / 管理 | `:176-199` |

**我们已有**：重装游戏文件（`Instances.tsx:1378`）、克隆（`:1340-1370`）、导出整合包（`:1380-1420`）、删除（`:350-372`，区分"只移除配置"与"连版本目录一起删"——语义已对齐 HMCL）。
**我们缺的**全是低成本项：**打开子目录（10 个）/ 生成启动脚本 / 测试启动 / 清理日志 / 清理资源与库 / 更新资源索引 / 重命名**。
**关键**：`ui/src-tauri/src/lib.rs:449` 已有 `reveal_path` 命令（打开文件位置），`:819` 有 `pick_folder`、`:1488` 有 `pick_file`（带扩展名过滤）——**"浏览子目录"零后端即可上线**，这是整份报告里性价比最高的一条。

### 2.10 我们现在的实例页 = 列表 + 抽屉（证据）

| 部分 | 位置 | 内容 |
|---|---|---|
| 左栏游戏目录 | `Instances.tsx:714-780` | 目录列表 / 版本数 / 默认标记 / 新建·导入目录 / 扫描 / 识别问题入口 |
| 主列表 | `:543-1010` | 搜索、筛选（全部/运行中/缺失）、行内图标动作（设为当前/设置/停止/启动/日志/检查模组/更多）、缺失/纯扫描标签、双击启动 |
| 抽屉 4 段 | `:1520-1760` | ① 游戏性能：图标/名称/最大·最小内存/窗口宽高/版本隔离/游戏目录/游玩历史/启动账户 ② Java 运行时 ③ 高级参数：备注/额外 JVM/额外游戏参数 ④ 扫描信息：manifest/jar/图标来源/叠加层/修改时间/mainClass/OptiFine/Classic |
| 识别问题抽屉 | `:1180-1266` | 扫描问题分类（阻断/非阻断）、原因展开、复制诊断、重载 |
| 空态 | `:1091-1131` | 安装第一个版本 / 扫描已有实例 / 导入整合包（整块可点，已对齐 HMCL） |

**判断**：列表/目录/扫描/空态已经对标 HMCL（N2 任务成果），**差距 100% 在"点进去之后"**。

### 2.11 实例管理对照总表

| 维度 | HMCL | 我们 | 结论 |
|---|---|---|---|
| 入口 | 实例列表 → 实例工作台（整页 + 8 子页） | 实例列表 → 抽屉（4 段设置） | **缺一层** |
| 子页数 | 8 | 0 | 缺口核心 |
| 实例动作数 | ~20（含 10 个打开目录） | ~8 | 缺 12 |
| 实例设置项 | 40+ | ~12 | 缺 ~28 |
| 内容管理（模组/资源包/存档/截图/服务器/原理图/数据包） | 7 类 | 0 | 缺口核心 |
| 组件管理 | 可见/换版本/移除/本地安装 | 只读一行 | 中缺口 |
| 状态反馈 | 行内 spinner / toast / 工具栏切换 | 已对齐（snackbar + 抽屉） | — |

---

## 3. B. 设置全量对照

### 3.0 HMCL 设置架构：8 个页签（`LauncherSettingsPage.java:67-77`）

| # | 页签 | 源码 | 行数 | 语义 |
|---|---|---|---:|---|
| S1 | **全局游戏设置** | `ui/game/GameSettingsPage.java`（Preset 模式）+ `PresetManagementPane.java` | 2,640 + 303 | 游戏设置预设（多预设/默认预设/新建/重命名/删除），实例可继承 |
| S2 | Java 管理 | `JavaManagementPage.java` + `JavaDownloadDialog.java` + `JavaInstallPage.java` + `JavaRestorePage.java` | 342+485+164+179 | 扫描 / 添加（目录或压缩包）/ 下载（发行版·版本·包类型）/ 禁用 / 卸载 / 已禁用管理 |
| S3 | 通用 | `SettingsPage.java` | 389 | 启动器更新、语言、愚人节、调试（日志目录/导出） |
| S4 | 外观 | `PersonalizationPage.java` + `ThemePackManagementPage.java` | 1,341 + 671 | 主题包、主题、明暗、主题色、背景、透明、动画、字体 |
| S5 | 下载 | `DownloadSettingsPage.java` | 363 | 游戏内容源 / 下载源 / 缓存目录 / 线程数 / 代理 |
| S6 | 帮助 | `HelpPage.java` | 108 | 帮助文档入口 |
| S7 | 反馈 | `FeedbackPage.java` | 71 | QQ 群 / Discord / GitHub Issue |
| S8 | 关于 | `AboutPage.java` | 325 | 系统 / 设备 / 运行环境 / 依赖 / 法律 |

### 3.1 S1 全局游戏设置（HMCL 设置体系的地基）

- **结构**：基本设置（图标 / 预设 / 默认隔离 / 实例隔离）→ 游戏设置（Java / 内存 / 窗口 / 快速游玩 / 高级选项）→ 启动器设置（可见性 / Agent / 日志 / 调试 / 完整性 / JVM / 自定义命令 / 图形 / 本地库）。
- **与实例设置同一个页面类**（`GameSettingsPage(S.class)`，`assert settingType == Preset.class || Instance.class`，`:116-130`）：**同一套 UI，两种作用域**。
- **实例覆盖语义**：`IndependentSettingBinder.java`（635 行）+ `InheritableProperty`——每个字段可「继承预设」或「本实例覆盖」，行内按钮切换（`GameSettingsPage.java:2,084-2,103`）。
- **预设管理**：`PresetManagementPane.java`——新建 / 重命名 / 删除 / 设为默认 / 名称去重。
- **我们**：只有「新实例默认值」6 项（默认内存 / 隔离 / 默认窗口宽高 / 默认额外 JVM·游戏参数，`Settings.tsx:929-1066`），且只在创建实例时生效、不可命名、不可多套、不可继承。
- **判断**：这是"设置看起来单薄"的最大结构性原因，但也是**成本最高**的一项（proto + 存储 + 覆盖语义 + UI，≥5 人日）。**应排在内容子页之后**（玩家感知弱于模组/存档）。

### 3.2 S2 Java 管理

| 能力 | HMCL 证据 | 我们 |
|---|---|---|
| 扫描 / 刷新 | `JavaManagementPage.java:89-99` | ✓（`JavaSettings.tsx`） |
| 默认 Java 一步切换 / 自动选择 | 由游戏设置引用 | ✓（M3 重做） |
| **下载 Java**：发行版（`java.download.distribution`）× 版本 × 包类型（JDK/JRE） | `JavaDownloadDialog.java` | △ 只有 Adoptium/Temurin 固定 5 个主版本（8/11/17/21/25） |
| **添加**：选 Java 目录 / 选 `java` 可执行文件 / **安装本地压缩包（JavaInstallPage）** | `JavaManagementPage.java:101-153`；`JavaInstallPage.java` | ✗ |
| **禁用**（不卸载，进已禁用列表）/ 启用 / 已禁用管理页 | `:105-113, 291-331`；`JavaRestorePage.java` | ✗（只能删除） |
| 卸载（仅托管运行时 + 确认） | `:316-331` | ✓（只允许删 `jre/` 下） |

**判断**：缺「禁用」与「本地压缩包安装」两项最值得补（低/中成本，"我有 Java 但不想让它被自动选"是真实需求）。

### 3.3 S3 通用（`SettingsPage.java`）

| 项 | HMCL 语义 | 证据 | 我们 |
|---|---|---|---|
| 启动器更新 | 更新通道（稳定 / 开发）、更新按钮（有新版本才出现）、提前预览版本、不自动弹更新窗 | `:69-149` | ✗（产品决策：非官方启动器是否做自动更新/签名校验，待定） |
| 语言 | 多语言下拉，重启生效 | `:151-176` | ✓（中/英，立即生效） |
| 愚人节功能开关 | 关掉 HMCL 的愚人节彩蛋 | `:178-187` | ✗（不需要） |
| **调试** | **打开日志文件夹** + **导出启动器日志（最近 5 个日志打包成 zip，含 gz/xz 解压）** | `:189-231, 299-372` | ✗（**开发者向刚需，成本低**） |

### 3.4 S4 外观（`PersonalizationPage.java` 1,341 行）

| 组 | 项 | 行号 | 我们 |
|---|---|---|---|
| 主题包 | 管理主题包（导入 / 导出当前主题 / 应用 / 删除 / 元信息：名称·版本·作者·ID·主题数 / 内置标识） | `ThemePackManagementPage.java` | ✓ N5 已做（导入/导出/启用/删除/元信息） |
| 主题与配色 | 主题、主题模式（明/暗/跟随）、主题色（默认 / 跟随系统 / 自定义 / **跟随壁纸**）、色彩模式 | `:416-608` | △ 有取色方式/配色/强调色；缺"跟随壁纸取色" |
| 背景 | 内置 / 自定义（本地）/ **网络图片（带缓存开关）** / **纯色** / **跟随主题** / 跟随主题色 / **不透明度** / **备用背景**（内置·主题色·纯色）/ **背景加载方式** | `:645-969` | △ 内置 / 本地图片 / 视频 + 模糊 / 遮暗（`theme.tsx:206-234`）；**网络图片是主动退役**（外链不可控），不算缺口；缺纯色 / 跟随主题色 / 备用背景 / 加载策略 |
| 窗口 | 标题栏透明、窗口透明 | `:1,067-1,131` | ✗ |
| 动画 | 关闭动画总开关 | `:1,161` | ✓ 动效三档（完整/精简/关闭），语义已覆盖 |
| 字体 | 启动器字体、**日志字体**、**抗锯齿**（自动/开/关） | `:1,257-1,293` | △ 只有界面字体（N5） |

**判断**：外观已不空（我们 9 组控件），是"深度"缺口而非"广度"缺口 → P2。

### 3.5 S5 下载（`DownloadSettingsPage.java` 363 行）——**我们"下载与网络"锚点最空**

| 组 | 项 | 行号 | 我们 |
|---|---|---|---|
| 游戏内容 | 版本列表源（`settings.launcher.version_list_source`）/ 下载源（自动 / 尽量官方 / 尽量镜像）/ 附加内容默认源（Modrinth / CurseForge） | `:54-94` | △ 只有"下载源策略 + 镜像映射明细（只读）"（`Settings.tsx:1402-1448`）；无版本列表源、无内容默认源 |
| 下载 | **文件下载缓存目录**（默认 / 自定义 / 禁用 / **清理缓存**）/ **下载线程数**（自动 / 自定义） | `:98-176` | ✗（我们 Core 有 `core/.../cache` 模块可复用，但界面无入口） |
| 代理 | 系统代理 / 不使用 / HTTP / SOCKS + 主机·端口·身份验证（账号密码） | `:335+` | △ 只有地址串 + 实际生效来源回显（`Settings.tsx:1473-1580`） |

### 3.6 S6–S8 帮助 / 反馈 / 关于

| 项 | HMCL 证据 | 我们 |
|---|---|---|
| 帮助文档入口（外链，含"数据包/整合包制作指南"） | `HelpPage.java:41-42` | ✗ |
| 反馈渠道（QQ 群 / Discord / GitHub Issue，每项一句说明） | `FeedbackPage.java:36-67` | ✗ |
| 关于·系统（OS / 桌面环境） | `AboutPage.java:64-82` | ✓ 部分（`About.tsx` 有平台/线程/内存） |
| 关于·设备（设备型号 / CPU 型号·核数·性能核能效核·线程 / **GPU 型号·类型（集显/独显/虚拟）** / 系统内存 + **页面文件已分配/上限**） | `:83-199` | ✗（缺 GPU、缺页面文件） |
| 关于·运行环境（Java 版本、内存）/ 依赖（`deps.json` 图标列表）/ 法律（版权声明、用户协议、开源许可） | `:201-254` | △ 有版本/协议/许可证/第三方资产/条款 |

### 3.7 我们 6 锚点 ↔ HMCL 8 页签 映射

| 我们锚点 | 等价 HMCL | 我们的实际内容 | 厚度（卡片/行） |
|---|---|---|---|
| 外观 `look` | S4 外观 | 主题包区 + 取色/配色/语言/动效/侧栏/背景/字体/材质/品牌特效 + 危险区 | 厚（~9 组） |
| 启动 `launch` | S1 全局游戏设置 + S3 通用 | 核心进程 2 行 + 数据锁 + 游戏目录/配置目录 + **新实例默认值 6 项** + 游戏目录管理卡 + 外部启动器导入卡 + 退出报告开关 + 崩溃诊断入口 | 最厚（~14 行）但**缺一整层预设** |
| 下载与网络 `network` | S5 下载 | 下载源策略卡 + 下载引擎说明 + 出站代理卡 | **薄（2 卡）** |
| 账户 `account` | 无对应（HMCL 账户是独立页） | 当前账户概览卡 + 微软 AppID 配置卡 | **薄（2 卡）** |
| Java `java` | S2 Java 管理 | 完整（候选/自动/默认/下载抽屉/已安装/删除） | 厚 |
| 关于 `about` | S8 关于 + S6 帮助 + S7 反馈 | 版本/协议/许可证/第三方/完整关于/条款/引导 | **薄（1 卡）** |

> 证据：`ui/src/pages/Settings.tsx:81-124`（6 锚点定义）、`:299-321`（每个锚点渲染哪些块）、函数边界 `:333 / :929 / :1081 / :1217 / :1309 / :1381 / :1473 / :1594 / :1616 / :1649 / :1704`。

### 3.8 设置项级缺口（只列我们有/没有的结论）

**我们有且已对齐（8 项）**：默认版本隔离 / 实例隔离 / 语言 / 主题包管理 / 下载源策略 / 代理（基础）/ Java 扫描·下载·删除 / 实例新默认值（6 字段）。

**我们缺、且值得补（按价值/成本）**：

| 缺口 | HMCL 证据 | 成本 | 价值 |
|---|---|---|---|
| 全局游戏设置预设 + 实例继承/覆盖 | `GameSettingsPage.java` + `IndependentSettingBinder.java` | 高 | 高（结构性） |
| 版本列表源 / 附加内容默认源 | `DownloadSettingsPage.java:54-94` | 低 | 中高 |
| 下载缓存目录 + 清理 | `:98-166` | 低-中 | 中高（省磁盘、排障） |
| 下载线程数 | `:167-176` | 中 | 中 |
| 打开日志文件夹 / 导出启动器日志 zip | `SettingsPage.java:189-231` | 低 | 高（开发者向） |
| 关于·设备信息（GPU / 内存页面文件）/ 依赖清单 | `AboutPage.java:83-221` | 低 | 中（"关于"页立刻变厚） |
| 帮助文档入口 / 反馈渠道 | `HelpPage.java` / `FeedbackPage.java` | 低 | 中 |
| Java 禁用 / 已禁用管理 / 本地压缩包安装 | `JavaManagementPage.java:101-153,291-331` | 中 | 中 |
| 外观·纯色背景 / 跟随主题色 / 备用背景 / 加载策略 | `PersonalizationPage.java:869-969` | 低-中 | 低-中 |
| 外观·标题栏透明 / 窗口透明 / 日志字体 / 抗锯齿 | `:1,067-1,293` | 中 | 低 |
| 启动器更新 / 更新通道 | `SettingsPage.java:69-149` | 高 | 待产品决策 |
| 愚人节开关 | `:178-187` | 低 | 低（不做） |

### 3.9 "空荡荡"量化

- 我们 6 个锚点里 **3 个偏薄**：`network`（2 卡）/ `account`（2 卡）/ `about`（1 卡）。
- 最薄的是 `about`：HMCL 关于页 6 个分组 ≈ 12 行信息，我们 1 个"许可信息"卡。
- `account` 锚点薄是**结构差异**（HMCL 把账户做成一级页面）；我们的账户页本身已有账户列表 + 微软向导 + 认证服务器（`Accounts.tsx` 685 行），所以 **account 锚点不需要靠"塞设置"变厚，而应该做成"账户页的入口 + 默认账户/令牌状态/便携账户说明"**（避免与账户页重复）。
- `network` 锚点是最值得靠**真功能**（缓存/清理/源/并发）变厚的，而不是靠文案。

---

## 4. C. 玩家向小功能矩阵

> 列说明：**成本** 低/中/高；**优先级** P0/P1/P2；**值得做** 是 / 有条件 / 否。

| # | 功能 | HMCL 证据 | 我们现状 | 缺口 | 玩家/开发者 | 成本 | 优先级 | 值得做 |
|---|---|---|---|---|---|---|---|---|
| C1 | 崩溃分析（结论 + 置信度 + 判定路径 + 证据摘录） | `HMCLCore/.../CrashReportAnalyzer.java`（244 行）；`ui/GameCrashWindow.java`（462 行） | **有且更完整**：`pages/Crash.tsx` + `pages/ExitReport.tsx`（8 个可执行动作） | 无 | 两者 | — | 已对齐 | 保持 |
| C2 | 游戏日志查看（`logs/latest.log` 落盘）+ 导出日志 | `ui/LogWindow.java`（432 行，日志窗口）；`SettingsPage.java:189-372`（启动器日志导出） | △ 只有运行中控制台与日志路径 reveal；**不能查看落盘的 latest.log，不能导出** | 中 | 两者 | 低 | **P0** | 是 |
| C3 | 快速游玩 QuickPlay（直接进世界 / 进服务器 / Realms） | `GameSettingsPage.java:511-575`；`WorldListPage.java:220`；`ServersPage.java` | ✗ | 中 | 玩家 | **低**（`--quickPlaySingleplayer/--quickPlayMultiplayer` 参数） | **P0** | 是 |
| C4 | 世界备份 / 导出 | `WorldBackupsPage.java`；`WorldExportPage.java` | ✗ | 大 | 玩家 | 中 | **P0** | 是 |
| C5 | 模组启停 / 删除 / 添加 | `ModListPage.java` | ✗ | 大 | 玩家 | 中 | **P0** | 是 |
| C6 | 资源包启停 / 删除 / 兼容性警告 | `ResourcePackListPage.java` | ✗ | 大 | 玩家 | 中 | **P0** | 是 |
| C7 | 截图管理 + 设为启动器背景 | `ScreenshotsPage.java:431-450` | ✗（但背景接收端已支持 image） | 中 | 玩家 | **低** | **P0** | 是 |
| C8 | 生成启动脚本（bat / sh / ps1 / command） | `Instances.java:297-343` | ✗ | 中 | 开发者 | **低** | P1 | 是 |
| C9 | 打开实例子目录（10 个） | `GameInstancePage.java:137-152` | ✗（`reveal_path` 已有，未接） | 中 | 两者 | **极低** | **P0** | 是 |
| C10 | 清理游戏文件夹（logs/crash-reports） | `GameInstancePage.java:343-348` | ✗ | 小 | 两者 | **低** | P1 | 是 |
| C11 | 拖拽安装（.mrpack / .zip / .json / NBT 拖进窗口） | `RootPage.java:166-185` | ✗（全仓无 onDrop） | 中 | 玩家 | 低-中 | P2 | 是 |
| C12 | 任务中心（后台任务 / 标题栏状态 / 待确认动作） | `TaskManagerPage.java`；`TaskExecutorDialogPane`；`MainWindowPane.java:179-205` | ✗（只有进度对话框 + snackbar） | 中 | 两者 | 中 | P2 | 有条件 |
| C13 | 公告 / 更新气泡 | `MainPage.java:118-199` | ✗ | 小 | 玩家 | 低（无服务端可先静态） | P2 | 有条件（需公告源） |
| C14 | 皮肤（3D 预览 / 本地 / 皮肤站 / 披风 / 上传） | `OfflineAccountSkinPane.java`；`TexturesLoader.java` | ✗（账户页只显示 UUID 文本） | 中 | 玩家 | 中-高 | P2 | 有条件（账户向，非实例向） |
| C15 | 账户多开 + 右键快速切换 | `RootPage.java:54-57`；`AccountListPopupMenu.java` | ✓ N1 已做（侧栏账户卡 + 右键切换） | 无 | 玩家 | — | 已对齐 | 保持 |
| C16 | 多人联机（Terracotta） | `ui/terracotta/**`（719 行） | ✗ | 大 | 玩家 | 高（第三方核心 + 合规 + 网络） | P2 | **否**（暂不做） |
| C17 | NBT 编辑器 | `ui/nbt/**`（360 行 / 5 文件） | ✗ | 中 | 开发者 | 高（树编辑 + 保存） | P2 | **否**（暂缓） |
| C18 | 下载页 光影 / 世界 页签 | `ui/download/DownloadPage.java`（modpack/mods/resourcepack/shader/world） | △ 4 页签（game/mod/modpack/resourcepack）；光影只能靠搜索 projectType；世界无 | 中 | 玩家 | 低（光影标签）/ 中（世界内容源） | P1 | 是 |
| C19 | 整合包导出向导（信息 / 文件选择 / 类型 / 可选文件 / 远程匹配） | `ui/export/**`（1,026 行） | △ 已有导出 `.mrpack`（`Instances.tsx:1380-1420`） | 小（无文件勾选/可选文件） | 两者 | 中 | P2 | 有条件 |

---

## 5. D. 开发者向小功能矩阵

| # | 功能 | HMCL 证据 | 我们现状 | 缺口 | 成本 | 优先级 | 值得做 |
|---|---|---|---|---|---|---|---|
| D1 | 额外 JVM 参数 / 游戏参数 | `GameSettingsPage.java:591-624, 655` | ✓（抽屉"高级参数"） | 无 | — | 已对齐 | 是 |
| D2 | 环境变量（键值对，传给游戏进程） | `:601-609` | ✗ | 小 | 低 | P2 | 是 |
| D3 | 进程优先级（5 档 + 说明） | `:610-624` | ✗ | 小 | 低-中（需 JNA/进程 API） | P2 | 有条件 |
| D4 | 自定义命令（前置 / 包装 / 后置） | `:710-748` | ✗ | 中 | 低-中（Core 已构造命令，插入点清晰） | P1 | 是 |
| D5 | 图形 API / 渲染器 / 高性能 GPU | `:750-815` | ✗ | 中 | 中 | P2 | 有条件（26.2+ 才有 Vulkan 后端，对我们跑 26.x 有实际意义） |
| D6 | JVM 细分开关（javaw / 默认参数 / 优化参数 / 兼容性检查 / Metaspace / 最低内存） | `:631-703` | △ 只有额外 JVM 参数 + max/min 内存 | 中 | 中 | P2 | 部分 |
| D7 | 查看日志 / 输出调试日志（落盘 + 开关） | `GameSettingsPage.java:496-503`；`ui/LogWindow.java` | △ 控制台有；无落盘查看/开关 | 中 | 低 | **P0** | 是 |
| D8 | 启动器日志导出（最近 5 个 zip） | `SettingsPage.java:189-372` | ✗ | 中 | 低 | **P0** | 是 |
| D9 | 版本隔离（实例级 + 默认策略） | `GameSettingsPage.java:337-357` | ✓ | 无 | — | 已对齐 | 是 |
| D10 | 依赖覆写 / 实例继承全局 | `IndependentSettingBinder.java` | ✗ | 中 | 高 | P1 | 是（依赖 B1） |
| D11 | 资源索引更新 / 删资源 / 删库 / 清理垃圾 | `GameInstancePage.java:305-348` | △ 只有"重装游戏文件" | 中 | 低-中 | P2 | 是 |
| D12 | 不检查游戏完整性 / 不检查 JVM 兼容性（排查用） | `:505-509, 651-653` | ✗ | 小 | 低 | P2 | 有条件 |
| D13 | natives 自定义 / 系统 GLFW·SDL / 系统 OpenAL | `:815-849` | ✗ | 小 | 低 | P2 | 否（默认不需要） |

---

## 6. 功能矩阵总表（合并视图，按缺口 × 优先级排序）

> 只列**有缺口**的项（已对齐的 8 项见 §3.8/§4/§5 标注）。顺序：P0 → P1 → P2。

| 功能 | HMCL | 我们 | 缺口 | 玩家/开发者 | 成本 | 优先级 | 值得做 |
|---|---|---|---|---|---|---|---|
| 实例详情子页骨架（8 子页的容器） | `GameInstancePage.java:129-135` | 无（`nav.ts` 无详情页，只有抽屉） | **结构性** | 两者 | 中 | **P0** | 是 |
| 打开实例子目录（10 个） | `GameInstancePage.java:137-152` | 无（`lib.rs:449 reveal_path` 已有未接） | 中 | 两者 | **极低** | **P0** | 是 |
| 模组管理 | `ModListPage.java`（895 行） | 仅 `ScanMods` 报告 | 大 | 玩家 | 中（数据已有 90%） | **P0** | 是 |
| 资源包管理 | `ResourcePackListPage.java`（702 行） | 无 | 大 | 玩家 | 中 | **P0** | 是 |
| 存档/世界列表 + 进入世界 + 备份/导出 | `WorldListPage` / `WorldBackupsPage` / `WorldExportPage` | 无 | **大** | 玩家 | 中高（可拆两段） | **P0** | 是 |
| 截图管理 + 设为启动器背景 | `ScreenshotsPage.java` | 无（背景接收端已有） | 中 | 玩家 | **低** | **P0** | 是 |
| 游戏日志查看 + 导出（落盘） | `SettingsPage.java:189-372` | 仅控制台/路径 reveal | 中 | 两者 | 低 | **P0** | 是 |
| 快速游玩 QuickPlay | `GameSettingsPage.java:511-575` | 无 | 中 | 玩家 | **低** | **P0** | 是 |
| 自动安装（组件可见/移除/本地安装） | `InstallerListPage.java` | 无 | 中 | 两者 | 中 | P1 | 是 |
| 世界信息（种子/难度/玩家/三维度） | `WorldInfoPage.java`（673 行） | 无 | 中 | 玩家 | 高（NBT 读） | P1 | 有条件 |
| 数据包管理 | `DataPackListPage.java` | 无 | 中 | 玩家 | 高（NBT 读写） | P2 | 有条件 |
| 服务器管理 | `ServersPage.java`（973 行） | 无 | 中 | 玩家 | 高（NBT 写） | P2 | 有条件（先做只读低配） |
| 原理图管理 | `SchematicsPage.java`（863 行） | 无 | 中 | 部分玩家 | 中高 | P2 | 有条件 |
| 实例管理动作（测试启动/启动脚本/重命名/复制/清理/更新整合包/资源·库清理/更新资源索引） | `GameInstancePage.java:154-199,305-398` | 部分（重装/克隆/导出/删除） | 中 | 两者 | 低-中 | P1 | 是 |
| 游戏设置·窗口类型/环境变量/进程优先级/独立运行路径 | `GameSettingsPage.java:457,580-624` | 部分（宽高/额外游戏参数） | 中 | 两者 | 低-中 | P1 | 是 |
| 游戏设置·启动器可见性 / 自动 Agent / 不检查完整性 | `:439-509` | 无 | 中 | 两者 | 中 | P2 | 部分 |
| 游戏设置·自定义命令（前/包/后） | `:710-748` | 无 | 中 | 开发者 | 低-中 | P1 | 是 |
| 游戏设置·图形 API / Vulkan / GPU | `:750-815` | 无 | 中 | 两者 | 中 | P2 | 有条件 |
| 全局游戏设置预设（多预设 + 默认） | `GameSettingsPage.java`（Preset）+ `PresetManagementPane` | 无（只有 6 项新实例默认值） | 大 | 两者 | 高 | P1 | 是 |
| 实例继承/覆盖（跟随全局 ↔ 实例特定） | `IndependentSettingBinder.java` | 无 | 中 | 两者 | 高 | P1 | 是（依赖预设） |
| 下载·版本列表源 / 附加内容默认源 | `DownloadSettingsPage.java:54-94` | 仅下载源策略 | 中 | 两者 | 低 | P1 | 是 |
| 下载·缓存目录 + 清理 | `:98-166`（Core 有 `cache` 模块） | 无 | 中 | 两者 | 低-中 | P1 | 是 |
| 下载·线程数 | `:167-176` | 无 | 中 | 两者 | 中 | P2 | 是 |
| 关于·设备信息（GPU/内存页面文件）/ 依赖清单 | `AboutPage.java:83-221` | 部分（仅系统信息） | 中 | 两者 | 低 | P1 | 是 |
| 帮助文档 / 反馈渠道 | `HelpPage.java` / `FeedbackPage.java` | 无 | 小 | 玩家 | 低 | P2 | 是 |
| Java·禁用 / 已禁用管理 / 本地压缩包安装 | `JavaManagementPage.java:101-153,291-331` | 部分（下载/删除） | 中 | 两者 | 中 | P1 | 是 |
| 外观·纯色背景 / 跟随主题色 / 备用背景 / 加载策略 | `PersonalizationPage.java:869-969` | 部分（内置/本地/视频） | 中 | 玩家 | 低-中 | P2 | 部分 |
| 外观·标题栏透明 / 窗口透明 / 日志字体 / 抗锯齿 | `:1,067-1,293` | 部分（界面字体/动效） | 中 | 玩家 | 中 | P2 | 部分 |
| 下载页 光影/世界 页签 | `download/DownloadPage.java` | 4 页签，缺 2 个 | 中 | 玩家 | 低-中 | P1 | 是 |
| 拖拽安装 | `RootPage.java:166-185` | 无 | 中 | 玩家 | 低-中 | P2 | 是 |
| 任务中心 | `TaskManagerPage.java` | 无（有进度对话框） | 中 | 两者 | 中 | P2 | 有条件 |
| 整合包导出向导（文件勾选/可选文件） | `ui/export/**` | 部分（.mrpack 直出） | 小 | 两者 | 中 | P2 | 部分 |
| 皮肤（3D/本地/皮肤站/披风） | `OfflineAccountSkinPane.java` | 无 | 中 | 玩家 | 中-高 | P2 | 有条件 |
| 启动器更新 / 更新通道 | `SettingsPage.java:69-149` | 无 | 中 | 玩家 | 高 | P2 | 待决策 |
| 多人联机 / NBT 编辑器 / 愚人节 / natives 自定义 | terracotta / nbt / misc | 无 | — | — | 高 | — | **否** |

---

## 7. 把功能放到哪：信息架构填充建议（"不空"的关键）

> 原则：**不新建一级导航**。用"实例详情"这一层把 8 个子页装进去；用"设置锚点内加组"把设置变厚；用"工具栏/菜单"把低成本入口批量挂出去。

### 7.1 实例详情（新增一层页面，替代抽屉）

```
实例页（列表）──点行──> 实例详情（整页；左侧子导航，右侧内容）
  ├ 概览        当前实例卡 + 最近操作 + 快速动作（启动/测试启动/打开目录/日志）
  ├ 游戏设置    = 现有抽屉 4 段（合并去重）+ 新增：窗口类型、快速游玩、环境变量、命令、
  │              启动器可见性、日志/调试开关、图形 API（P2）、本地库（P2）
  ├ 组件        已安装组件 + 版本 + 更换/移除（P1）+ 本地安装包
  ├ 模组        列表/启停/删除/添加/搜索/详情 + 文件更新检查（P0）
  ├ 资源包      列表/启停/删除/添加/兼容性警告（P0）
  ├ 存档        世界列表（进入世界/备份/导出/复制/删除）+ 世界信息（P1）
  ├ 截图        网格/预览/删除/设为启动器背景（P0）
  ├ 日志        游戏日志查看（tail/搜索/导出）+ crash-reports 列表（P0）
  └ 高级        组件信息（manifest/mainClass/jar/OptiFine/Classic）+ 资源·库清理 + 完整性开关
```

**为什么这样放**：
- 子页数量（8）和命名直接对齐 HMCL，用户迁移成本最低；也天然让"实例页"从 1 屏变 5–8 屏。
- 所有子页共享**同一个 Core 能力**：列目录 / 读文件 / 写文件（重命名、删除、复制）/ 打包 zip / 读图片 data URL。见 §9 路线图 R1。
- 服务器/原理图/世界信息/数据包 都放在这一层里"暂缓实现"的位置，不占新增导航。

### 7.2 设置页（6 锚点不变，加组不加页）

| 锚点 | 现在 | 建议加什么 | 加完后的"厚度" |
|---|---|---|---|
| 外观 | 9 组 | 纯色/跟随主题色/备用背景/加载策略（P2）、日志字体/抗锯齿/窗口透明（P2） | 9 → 12 组 |
| 启动 | ~14 行 | **全局游戏设置预设区**（预设列表 + 默认预设 + 新建/重命名/删除）+ 启动器可见性/快速游玩默认值 | ~14 → ~25 行 |
| 下载与网络 | 2 卡 | **版本列表源 / 附加内容默认源 / 缓存目录 + 清理 / 下载线程数** + 代理补系统代理/认证 | 2 → 4 卡 |
| 账户 | 2 卡 | 默认账户选择 + 令牌状态 + 便携账户说明 + 皮肤入口（P2） | 2 → 3 卡 |
| Java | 厚 | 禁用 / 已禁用管理 / 本地压缩包安装 | 3 → 5 组 |
| 关于 | 1 卡 | **设备信息（CPU/GPU/内存页面文件）+ 运行环境 + 依赖清单 + 帮助文档 + 反馈渠道** | 1 → 4 卡 |

### 7.3 主页 / 下载页（低成本加内容）

| 页面 | 建议 | 依据 |
|---|---|---|
| 主页 | 当前实例卡加"打开目录/日志/进入最近世界"三个行内动作；空态下加"最近版本更新"静态块；公告/更新气泡（P2，待公告源） | HMCL `MainPage.java:118-199`（公告+气泡）+ `:201-302`（启动按钮组） |
| 下载页 | 加「光影」页签（低，内容源已支持 `ContentTarget.SHADER`）；「世界」页签（中，需要内容源支持 world 类型） | `ui/download/DownloadPage.java` 的 6 个内容类型；我们 `proto ContentTarget` 已有 shader |

---

## 8. 缺口 Top5

### 8.1 实例管理缺口 Top5

1. **没有"实例工作面"这一层**：点实例只有抽屉（`Instances.tsx:1520-1760`），没有子页容器。这是"空荡荡"的第一原因，也是后面 4 条的前置。
   - HMCL：`GameInstancePage.java:129-135`（8 子页）
2. **模组管理整页缺失**：只有一次性诊断，没有列表/启停/删除/添加/更新检查。
   - HMCL：`ModListPage.java` + `AddonUpdatesPage.java`（1,371 行）
   - 我们：`core/.../content/ModScanner.java:57-70`（列表数据已有）+ `docs/FEATURES.md:92`（诊断已有）
3. **存档/世界管理整族缺失**（列表/进入世界/备份/导出/世界信息/数据包）。
   - HMCL：`WorldListPage` + `WorldBackupsPage` + `WorldInfoPage` + `WorldExportPage` + `DataPackListPage`（2,066 行）
   - 我们：`proto` 无任何存档字段（`InstanceService` 只有 CRUD）
4. **截图/日志两个"低成本高观感"子页缺失**：这两个是**最便宜的"页面变满"手段**（一个读目录渲染缩略图，一个读文本文件 + 导出 zip），且我们两侧的接收端/能力都已存在（背景 image 模式、`reveal_path`、CrashService 按路径读日志）。
   - HMCL：`ScreenshotsPage.java:431-450`；`SettingsPage.java:189-372`
   - 我们：`theme.tsx:206-234`；`lib.rs:449`；`proto/launcher.proto` CrashRequest `log_path`
5. **实例级工具入口缺失**：打开 10 个子目录、生成启动脚本、测试启动、清理日志/资源/库、更新资源索引。全部是低成本"看起来很多功能"的入口，且 `reveal_path` 已存在 → **零后端可上线**。
   - HMCL：`GameInstancePage.java:137-199, 305-398`

### 8.2 设置缺口 Top5

1. **缺"全局游戏设置预设"这一整页**（多预设 + 默认预设 + 实例继承/覆盖）。这是设置"单薄"的结构性原因；也是实例继承语义的地基。
   - HMCL：`ui/game/GameSettingsPage.java` 2,640 行 + `PresetManagementPane.java`（303 行）+ `IndependentSettingBinder.java`（635 行）
   - 我们：`Settings.tsx:929-1066`（6 项新实例默认值）
2. **"下载与网络"锚点太空**（只有下载源策略 + 代理 2 卡；HMCL 同页 3 组 8 项）。
   - HMCL：`DownloadSettingsPage.java:54-176`（源/缓存/线程）
   - 我们：`Settings.tsx:1381-1580`；i18n 里搜不到"版本列表源/缓存/线程数"（`ui/src/i18n/zh-CN.ts` 无命中）
3. **日志与调试入口缺失**（打开日志文件夹、导出最近 5 个日志 zip、输出调试日志）。开发者向刚需，成本极低。
   - HMCL：`SettingsPage.java:189-231, 299-372`；`GameSettingsPage.java:496-503`
   - 我们：无（i18n 无"导出日志/日志文件夹"）
4. **"关于"锚点太空**（1 卡；HMCL 关于页 6 组：系统/设备/运行环境/依赖/法律）。
   - HMCL：`AboutPage.java:53-254`
   - 我们：`Settings.tsx:1649-1703`；`About.tsx`（有系统信息）
5. **Java 管理不完整**（缺禁用/已禁用管理/本地压缩包安装；只有单一发行版下载）。
   - HMCL：`JavaManagementPage.java:101-153, 291-331`；`JavaDownloadDialog.java`（发行版×版本×包类型）；`JavaInstallPage.java`
   - 我们：`JavaSettings.tsx`（自动/默认/下载/删除）

> 说明：`account` 锚点虽薄（2 卡），但**不算缺口**——HMCL 把账户做成一级页，我们的账户能力在 `Accounts.tsx`（685 行，含微软双流程 + 认证服务器）已完整；账户锚点应保持"入口 + 概览"，不塞重复设置。

---

## 9. 补齐路线图 10 条（按价值/成本排序）

> 排序逻辑：先做"解锁后续所有子页"的地基（R1），再做"数据已有一半"的模组（R2），然后按"成本从低到高"填 6 个子页，最后才做高成本的设置结构（R10）。每条都给出对"空荡荡"的直接影响。

### R1 · 实例详情页骨架 + 浏览子目录 + 日志子页（最高性价比）

- **目标页面**：实例页（`Instances.tsx`）点行 → 新「实例详情」页；子导航先上 3 个：**游戏设置（复用现有抽屉 4 段）/ 日志 / 高级**
- **依赖**：
  - 前端：`nav.ts` 新增 `PageId`（如 `instance`）+ 路由参数 `instanceId`；`design/PageShell` 复用
  - 后端：**新增 1 个通用能力**（建议 `InstanceFiles`/`InstanceContent` 服务）：`ListDir` / `ReadText(tail/maxBytes)` / 后续 `Delete/Rename/Copy/Zip`
  - 零成本项：**10 个"打开目录"直接接 `lib.rs:449 reveal_path`**
- **解决空荡荡**：实例页从"1 屏列表 + 抽屉"变成"列表 + 整页工作台（3 子页）"；同时把「浏览/管理」20 个入口一次性挂出来，页面密度立刻接近 HMCL。
- **价值/成本**：★★★★★ / 中（拆两批：纯前端 0 后端 → 日志需 1 个读文件 RPC）

### R2 · 模组管理子页（列表 / 启停 / 删除 / 添加 / 更新检查）

- **目标页面**：实例详情 → 模组
- **依赖**：`ScanMods`（已有，`ModScanner.ScannedMod`）+ 新增 3 个写动作（`SetModEnabled` = `.disabled` 重命名 / `DeleteMod` / `AddModFile`）+ 前端复用 `pick_file`（`lib.rs:1488`，支持扩展名过滤）+ 更新检查复用现有 `SearchMods` 双源
- **解决空荡荡**：世界最大、内容最长的子页（HMCL 895+476 行）；玩家最高频。
- **价值/成本**：★★★★★ / 中（读侧已有 90%）

### R3 · 截图管理子页（网格 / 预览 / 删除 / 设为启动器背景）

- **目标页面**：实例详情 → 截图
- **依赖**：目录枚举 + 读图 data URL（沿用 `InstanceInfo.icon_data_url` 先例）+ 删除文件；"设为背景"写现有 `theme.tsx` 的 `customImagePath`（需前端把 data URL/路径落到外观配置）
- **解决空荡荡**：视觉上最"满"的子页（缩略图网格），成本最低。
- **价值/成本**：★★★★ / 低

### R4 · 设置·下载与网络补全（版本列表源 / 内容默认源 / 缓存目录 + 清理 / 线程数）

- **目标页面**：设置 → 下载与网络
- **依赖**：`core/.../fs/LauncherConfig` 增字段（proto `LauncherSettings` 新 tag）+ `core/.../cache` 模块暴露"统计/清理" + 下载器暴露并发配置
- **解决空荡荡**：该锚点 2 卡 → 4 卡；且是"真功能"不是文案。
- **价值/成本**：★★★★ / 低-中

### R5 · 设置·关于/帮助/反馈补全（设备信息 / 依赖 / 帮助 / 反馈）

- **目标页面**：设置 → 关于（或 About 页）
- **依赖**：`GetSystemInfo`（已有）扩展 GPU / 内存页面文件；静态帮助与反馈链接（`open_external_url` 已有，`lib.rs:1405`）
- **解决空荡荡**：最薄的锚点（1 卡）→ 4 卡；零风险。
- **价值/成本**：★★★ / 低

### R6 · 日志与诊断工作台（游戏 latest.log 查看 / crash-reports / 导出日志 zip）

- **目标页面**：实例详情 → 日志；设置 → 启动（启动器日志导出）
- **依赖**：Core 新增 `ReadLogTail` / `ListCrashReports` / `ExportLogsZip`（CrashService 已能按路径读日志，扩一个"列目录 + tail + 打包"）；前端日志查看器（虚拟滚动 + 关键字高亮/过滤）
- **解决空荡荡**：所有"游戏起不来"场景有落点；也是 R2（模组问题）与 R1 的证据链。
- **价值/成本**：★★★★ / 低-中

### R7 · 资源包（含光影）管理子页

- **目标页面**：实例详情 → 资源包
- **依赖**：目录枚举 + 读 zip 内 `pack.mcmeta`（Java `ZipFile` 足够）+ 启停（同 `.disabled` 机制，与 R2 共用）+ 兼容性判定（pack_format vs 版本）
- **解决空荡荡**：与模组并列的第二大内容子页。
- **价值/成本**：★★★ / 中

### R8 · 存档/世界子页（列表 → 进入世界 → 备份/导出）

- **目标页面**：实例详情 → 存档
- **依赖**：目录枚举（文件夹名/大小/mtime/`icon.png`）+ **QuickPlay 启动参数**（`--quickPlaySingleplayer <world>`）+ zip 打包（备份/导出）+ 世界占用检测（同实例运行态）
- **分为两批**：8a 列表 + 进入世界 + 备份/导出（不做 NBT，中成本）；8b 世界信息（NBT 只读，高）+ 数据包（NBT 读写，推迟）
- **解决空荡荡**：玩家第二高频；且是"备份"这种"安全感功能"（HMCL 的口碑点之一）。
- **价值/成本**：★★★★★ / 中高（8a 中 / 8b 高）

### R9 · 组件（自动安装）子页 + 本地安装包 + 实例工具动作打包

- **目标页面**：实例详情 → 组件；实例行"更多"菜单
- **依赖**：`InstanceLoaderDetector`（已有）+ manifest `libraries`/patches 读 + **移除组件**能力（新，Core 写 `libraries` 与 patches）/ 本地 jar·exe 安装（复用 installer 路径）+ 生成启动脚本（`LaunchCommandBuilder` 已有 → 输出 bat/sh/ps1）/ 测试启动（临时目录）
- **解决空荡荡**：让"我装了什么/我能不能改"可见，开发者向补齐。
- **价值/成本**：★★★ / 中

### R10 · 全局游戏设置预设 + 实例继承/覆盖（结构性，放最后）

- **目标页面**：设置 → 启动（新增"全局游戏设置"区）；实例详情 → 游戏设置（每字段"跟随全局/独立"）
- **依赖**：proto 新增 `GameSettingsPreset` + `InstanceSettingsOverride`；Core 存储 + 合并解析（会改动 `LaunchCommandBuilder` 读取来源，**需回归全部启动测试**）；前端：预设管理 + 字段级 inherit/override 控件
- **解决空荡荡**：设置页最厚的一块，也是 HMCL 设置体系的核心；但玩家感知弱于内容子页，故放最后。
- **价值/成本**：★★★★★ / 高（≥5 人日，含回归）

### 路线图一览

| 序 | 项 | 目标页面 | 依赖 | 空荡荡效果 | 成本 |
|---|---|---|---|---|---|
| R1 | 实例详情骨架 + 浏览目录 + 日志 | 实例详情页 | 新 1 个文件类 RPC；`reveal_path` 已有 | 1 屏 → 3 子页工作台 | 中 |
| R2 | 模组管理 | 实例详情·模组 | `ScanMods` + 3 个写动作 | +1 大子页（内容最长） | 中 |
| R3 | 截图管理 | 实例详情·截图 | 目录+读图 data URL | +1 子页（缩略图网格） | 低 |
| R4 | 下载与网络补全 | 设置·下载与网络 | proto 设置字段 + cache 清理 | 2 卡 → 4 卡 | 低-中 |
| R5 | 关于/帮助/反馈 | 设置·关于 | `GetSystemInfo` 扩展 + 外链 | 1 卡 → 4 卡 | 低 |
| R6 | 日志工作台 | 实例详情·日志 / 设置·启动 | `ReadLogTail`/`ExportLogsZip` | +1 子页 + 设置加组 | 低-中 |
| R7 | 资源包管理 | 实例详情·资源包 | 目录 + `pack.mcmeta` | +1 大子页 | 中 |
| R8 | 存档/世界 | 实例详情·存档 | QuickPlay + zip + 目录 | +1 大子页（可分两批） | 中高 |
| R9 | 组件 + 实例工具动作 | 实例详情·组件 / 更多菜单 | 组件读 + 移除写 + 脚本生成 | +1 子页 + 菜单 10 项 | 中 |
| R10 | 全局游戏设置预设 + 继承 | 设置·启动 / 实例·游戏设置 | proto 新模型 + 合并解析 + 回归 | 设置最厚一块；实例设置"可继承" | 高 |

---

## 10. 明确不做 / 暂缓（避免被"功能多"带偏）

| 项 | HMCL 位置 | 结论 | 理由 |
|---|---|---|---|
| 多人联机 Terracotta | `ui/terracotta/**`（719 行） | **不做** | 第三方核心 + 地区限制 + 合规与网络成本；与"启动器功能完整"无关 |
| NBT 编辑器 | `ui/nbt/**`（360 行 / 5 文件） | **暂缓** | 需要完整 NBT 模型 + 树编辑 + 写回；目标用户极小；世界信息/数据包/服务器三处都需要它，但可以先用"只读最小解析"绕过 |
| 数据包管理 | `DataPackListPage.java` | **暂缓到世界子页之后** | 启用/禁用要改 `level.dat`（NBT 写） |
| 服务器管理 | `ServersPage.java` | **先做只读低配** | 读 `servers.dat` + 复制地址 + QuickPlay；写回推迟 |
| 原理图管理 | `SchematicsPage.java` | **低配版**（文件列表 + 打开目录 + 装投影模组入口） | 元信息要解析 3 种 NBT 容器，收益窄 |
| 愚人节开关 / natives 自定义 / 系统 GLFW·SDL | `PersonalizationPage`/`GameSettingsPage` | **不做** | 对我们是负资产（用户困惑、支持成本） |
| 启动器自动更新（含签名校验） | `SettingsPage.java:69-149` + `upgrade/**` | **待 root 决策** | 非官方启动器 + AGPL + 签名/分发链路；不是"功能缺失"问题 |
| 皮肤 3D 预览/皮肤站 | `OfflineAccountSkinPane.java` | **有条件** | 属于账户向，不属于"实例管理填充"；先做「2D 头像 + 本地皮肤文件」即可 |
| 任务中心 | `TaskManagerPage.java` | **可后置** | 我们现有流式进度对话框 + 运行态已覆盖主流程；任务中心是"锦上添花" |

---

## 11. 给 root 的 3 条关键结论

1. **"空荡荡"的根因是少了一层信息架构，不是缺小功能**。HMCL = 4 个一级页 × **实例工作台 8 子页** × 每页动作 5–10 个；我们 = 4 个一级页 × 实例抽屉。所以正确解法是**先补「实例详情页 + 子页骨架」**（R1），再往 8 个槽位里填功能；直接往现有页面加卡片会继续"散"。落地门槛：新增 1 个通用 `InstanceFiles` 能力（列目录/读文本/删改/打包），一次投资解锁 6 个子页（模组/资源包/截图/日志/存档/数据包）。
2. **优先级顺序：内容子页 ≫ 设置结构 ≫ 外观深度**。按 HMCL 的代码分布，功能广度 70% 在 `ui/instances/**`（28 文件 / 10,309 行），设置只有 `ui/main/**`+`ui/game/**`（8,792 行，其中 40% 是 `ui/game/**` 这一层"全局游戏设置预设"）。我们的**前三批**应是：R1 骨架 + R2 模组 + R3/R6 截图/日志（全部低成本，页面立刻不空）；**R10 全局设置预设放最后**（成本 ≥5 人日且要回归启动链路）。
3. **有 3 个"已经是半成品"的便宜机会，建议立刻做**：① 模组列表——`ScanMods` 已返回 name/version/format/sizeBytes/deps（`core/.../ModScanner.java:57-70`），只缺 3 个写动作；② 打开子目录/日志——`reveal_path`（`ui/src-tauri/src/lib.rs:449`）与 CrashService 按路径读日志都已存在，**零后端**；③ 设置·关于/下载网络——`GetSystemInfo` 已有、`LauncherConfig` 加字段即可，能把最薄的 2 个锚点（about 1 卡 / network 2 卡）直接翻倍。相反，**NBT 读写三件事（世界信息/数据包/服务器写回）与联机、NBT 编辑器不要现在碰**。

---

## 附录 A：证据索引（HMCL ↔ 我们）

| 主题 | HMCL 源码 | 我们 |
|---|---|---|
| 实例页 8 子页注册 | `HMCL/src/main/java/org/jackhuang/hmcl/ui/instances/GameInstancePage.java:129-135` | `ui/src/pages/Instances.tsx:1520-1760`（抽屉 4 段）；`ui/src/nav.ts`（无详情页） |
| 浏览/管理两个弹出菜单（20 个动作） | 同文件 `:137-199`；`:305-398` | `Instances.tsx:420-500`（更多菜单 6 项） |
| 游戏设置 40+ 项 | `ui/game/GameSettingsPage.java`（2,640 行） | `Instances.tsx:1552-1755` |
| 实例继承/覆盖 | `ui/game/IndependentSettingBinder.java`（635 行） | 无 |
| 全局预设管理 | `ui/game/PresetManagementPane.java`（303 行） | `Settings.tsx:929-1066`（新实例默认值 6 项） |
| 组件（自动安装） | `ui/instances/InstallerListPage.java`（174 行） | 无 |
| 模组管理 | `ui/instances/ModListPage.java`（895 行） | `core/.../content/ModScanner.java:57-70`；`pages/Instances.tsx:311-341`（诊断弹窗） |
| 更新检查 | `ui/instances/AddonUpdatesPage.java`（476 行） | 无 |
| 资源包管理 | `ui/instances/ResourcePackListPage.java`（702 行） | 无（仅 `ContentTarget.RESOURCEPACK` 安装） |
| 世界/备份/信息/导出/数据包 | `WorldListPage` 406 / `WorldManagePage` 250 / `WorldInfoPage` 673 / `WorldBackupsPage` 255 / `WorldExportPage` 65 / `DataPackListPage` 417 | 无（`proto/launcher.proto` 无存档字段） |
| 原理图 | `ui/instances/SchematicsPage.java`（863 行） | 无 |
| 截图 | `ui/instances/ScreenshotsPage.java`（459 行） | 无（`theme.tsx:206-234` 背景 image 已支持） |
| 服务器 | `ui/instances/ServersPage.java`（973 行） | 无 |
| 设置 8 页签 | `ui/main/LauncherSettingsPage.java:67-77` | `ui/src/pages/Settings.tsx:81-124`（6 锚点） |
| 设置·更新/语言/调试 | `ui/main/SettingsPage.java`（389 行） | `Settings.tsx:1309-1380`（进程/目录/退出报告） |
| 设置·外观 | `ui/main/PersonalizationPage.java`（1,341 行）+ `ThemePackManagementPage.java`（671 行） | `Settings.tsx:333-898`；`ui/src/theme.tsx`；`ui/src/themes/**` |
| 设置·下载 | `ui/main/DownloadSettingsPage.java`（363 行） | `Settings.tsx:1381-1450` + `:1473-1580` |
| 设置·Java | `ui/main/JavaManagementPage.java` 342 + `JavaDownloadDialog` 485 + `JavaInstallPage` 164 + `JavaRestorePage` 179 | `ui/src/pages/JavaSettings.tsx`（569 行） |
| 设置·关于 | `ui/main/AboutPage.java`（325 行） | `ui/src/pages/About.tsx`（471 行）+ `Settings.tsx:1649-1703` |
| 帮助/反馈 | `ui/main/HelpPage.java` 108 / `FeedbackPage.java` 71 | 无 |
| 主页（公告/更新气泡/启动按钮组） | `ui/main/MainPage.java:118-199, 201-302` | `ui/src/pages/Home.tsx:294-460, 633-740` |
| 拖拽安装（整合包/json/NBT） | `ui/main/RootPage.java:166-185` | 无（全仓无 onDrop） |
| 整合包导出向导 | `ui/export/**`（1,026 行） | `Instances.tsx:1380-1420` + `core/.../content/ModpackExporter.java` |
| 多游戏目录 | `ui/directory/GameDirectoryPage.java`（302 行） | `Instances.tsx:714-780` + `Settings.tsx:1081-1216` |
| NBT | `ui/nbt/**`（360 行） | 无 |
| 联机 | `ui/terracotta/**`（719 行） | 无 |
| 后端服务面 | HMCL 直接进程内调用（无 RPC） | `proto/launcher.proto:187/608/905/1154/1344/1488/1689`（7 个 service）；Rust 命令 `ui/src-tauri/src/lib.rs`（`reveal_path:449`、`pick_folder:819`、`pick_file:1488`、`open_external_url:1405`） |

## 附录 B：口径、假设与合规

- **只参考功能与信息架构**：本文所有 HMCL 引用都是"它有什么、在哪一行"，不涉及复制其代码、文案、图标、CSS 资源。HMCL 为 `GPL-3.0-or-later WITH AdditionRef-HMCL`，我们为 AGPL-3.0；行为/信息架构的借鉴不受版权保护，但**落地实现必须自己写**。
- **行数统计**：PowerShell 逐文件 `(Get-Content).Count`，包含空行，排除仅注释差异；用于量级对比，不作为精确交付指标。
- **成本估算**：基于"是否需要 Core 新能力"三类划分——① 纯前端/复用现有 Rust 命令 = 低；② 新增读目录/读文件/写文件类 RPC + 前端页 = 中；③ 涉及 NBT 解析/写、启动链路改动、安装器改写 = 高。
- **未核实项**（如实标注）：
  - HMCL 资源包页**没有**拖拽排序（源码无 sort/order 实现）——任务书假设的"资源包排序"在当前版本不存在。
  - HMCL `GameSettingsPage` 的"启动器设置"组内部项数按 i18n key 清点，可能与其运行时的条件显示（按 OS/版本隐藏）有 +2/-2 出入。
  - 我们 `JavaSettings.tsx` 是否支持"多发行版下载"：现有实现只读 Adoptium 清单（8/11/17/21/25），未见其它发行版入口。
  - 我们下载并发/线程数：`docs/FEATURES.md` 只写"多连接 + 断点续传"，未见可配置项。
