# P0-B 实例扫描识别 · 实施与验证报告

> 任务：task-21（`instance-scanner`）｜状态：代码完成、验证全绿（Core 531 tests / Rust / TS）
> 契约基准：`docs/OPTIMIZATION-GOALS.md` P0-B §0.2（HMCL 识别契约）/§0.3（目标设计）/§0.4（验收）
> 参考源码：`hmcl_reference/`（GPL-3.0）——**只参考行为与信息架构，未复制任何代码/资源**。

## 1. 一句话结论

实例来源从「清单驱动（必须先创建实例才可见）」改为「**扫描优先 + 清单叠加**」：
`<gameDir>/versions/` 里每个目录直接成为可玩条目（HMCL 契约：manifest 回退 / 主 jar / 并行 /
问题列表 / 图标与加载器推断），用户的显示名/图标/隔离/Java/内存/参数作为叠加层按 `versionId` 合并；
叠加层指向的版本不在磁盘上时标记「缺失」。识别全程**只读**，不重命名任何磁盘文件。

## 2. proto diff（全部新 tag，旧字段不破坏）

### 2.1 服务

```proto
service InstanceService {
  // …既有 6 个 RPC…
  /// 列出「识别问题」：坏 JSON / 半装版本 / 非法目录 / 缺主 jar 等（只读，不修复磁盘）。
  rpc ListInstanceScanIssues(google.protobuf.Empty) returns (InstanceScanIssueList);
}
```

### 2.2 `InstanceInfo` 新增字段（25–36，旧客户端忽略即可）

| tag | 字段 | 语义 |
| --- | --- | --- |
| 25 | `InstanceAvailability availability` | `AVAILABLE`=磁盘上找到；`MISSING`=叠加层引用的版本已不在当前游戏目录 |
| 26 | `string version_id` | 绑定的版本目录名（`versions/<id>`）= 旧模型里的版本 ID |
| 27 | `string source_dir` | 版本目录绝对路径（扫描条目的「来源目录」） |
| 28 | `string manifest_path` | **实际**使用的清单路径（可能不是 `<id>.json`；识别只读，不重命名磁盘） |
| 29 | `bool manifest_is_conventional` | 清单是否就是约定名 `<id>.json` |
| 30 | `bool has_primary_jar` | 主 jar 是否存在（manifest 同名 sibling；清单 `jar` 字段优先） |
| 31 | `InstanceIconSource icon_source` | 图标真实来源：`USER_CUSTOM` / `DIRECTORY` / `LOADER` / `VERSION`（VERSION = UI 画版本色块，不伪造图片） |
| 32 | `bool has_overlay` | 是否存在叠加层配置；false = 纯扫描条目（改设置时 Core 自动建叠加层） |
| 33 | `string main_class` | 清单 mainClass（加载器识别不出时的诊断信息） |
| 34 | `int64 last_modified_ms` | 版本目录/清单/主 jar 的最近修改时间（排序依据） |
| 35 | `bool is_classic` | 是否为 `bin/minecraft.jar` Classic 老布局条目 |
| 36 | `bool has_optifine` | 是否含 OptiFine 组件（主加载器仍可能是 Forge/Fabric） |

### 2.3 新枚举 / 消息

- `enum InstanceAvailability { UNSPECIFIED / AVAILABLE / MISSING }`
- `enum InstanceIconSource { UNSPECIFIED / USER_CUSTOM / DIRECTORY / LOADER / VERSION }`
- `enum InstanceScanProblemKind { INVALID_ID(1) / EMPTY_DIRECTORY(2) / NO_MANIFEST(3) /
  MALFORMED_MANIFEST(4) / MISSING_PRIMARY_JAR(5) / MISSING_PARENT(6) / PARENT_CYCLE(7) /
  NESTED_VERSION(8) / IO_ERROR(9) }`
- `message InstanceScanProblem { directory_path/directory_id/manifest_path/kind/message/detail/blocking }`
- `message InstanceScanStats { game_directory/scanned_directories/cache_hits/failed_directories/elapsed_ms/scanned_at_ms/incremental/classic_instances }`
- `message InstanceScanIssueList { repeated problems; stats }`
- `InstanceList` 新增 `repeated InstanceScanProblem scan_problems = 3;` + `InstanceScanStats scan_stats = 4;`
  （不想多调一次 RPC 的调用方可直接从列表拿到问题与统计）

## 3. 扫描器设计（`core/src/main/java/org/dendrite/core/instance/`）

| 文件 | 职责 |
| --- | --- |
| `VersionManifestLocator` | 清单定位/解析的唯一实现：`<id>.json` → 目录内唯一 json → 多 json 按文件名序取第一个「可解析 + (mainClass / inheritsFrom / patches 非空)」；UTF-8 BOM 容错；`inheritsFrom` 链解析（缺失父版本/环/超过 16 层有界）；主 jar（`jar` 字段优先，否则 manifest 同名 sibling）；ID 安全校验（防目录穿越） |
| `InstanceLoaderDetector` | 加载器三重判定：libraries 坐标 → 版本 ID 命名约定 → mainClass → patches；版本链推断游戏版本 |
| `InstanceScanner` | 只读扫描主流程：并行、增量缓存、问题收集、Classic 布局 |
| `InstanceScanEntry/Issue/Stats/Result` | 纯领域记录（不含 proto 依赖泄漏） |
| `InstanceScanProbe` | 诊断/验证 CLI：`--scan <gameDir>`、`--fixture <dir>`、`--benchmark <N> <dir>`（供脚本与真机排查） |

### 3.1 识别契约（对齐 HMCL）

1. **扫描范围**：`<gameDir>/versions/` 每个子目录 = 一个候选；`bin/minecraft.jar` 存在时额外识别
   Classic 老布局（ID 固定 `Classic`，已有 `versions/Classic` 时去重不重复列）。
2. **清单回退**：约定名缺失 → 目录内唯一 json → 多 json 按文件名序取第一个「可解析且像版本清单」的；
   **不重命名磁盘文件**，实际路径写入 `manifest_path` / `manifest_is_conventional=false`。
3. **身份 = 目录名**：清单里声称的 `id` 不得覆盖目录名（避免 HMCL/PCL 导入后身份漂移）。
4. **主 jar**：清单 `jar` 字段优先（指向承载 client jar 的版本 ID），否则 manifest 同名 sibling。
   仅「根版本（无 inheritsFrom）或 jar 字段指向缺失文件」才报缺 jar —— Fabric/Quilt 子版本本就不带 jar，不刷屏。
5. **并行 + 容错**：Java 21 虚拟线程并行解析；单目录失败只进问题列表，不阻塞整批。
6. **识别问题（可查具体原因）**：非法 ID / 空目录 / 无清单 / 坏 JSON / 缺主 jar / 缺失父版本 /
   inheritsFrom 环 / 嵌套 versions / IO 错误。`blocking=true` 表示该目录不会进列表，`false` 表示仍可玩但有缺陷。
7. **去重**：同一游戏目录内按目录 ID；Classic 与 `versions/Classic` 互斥。
8. **只读**：不创建/删除/改名/写任何文件（单测 `scanDoesNotWriteToDisk` 锁定）。

### 3.2 并行、缓存与性能

- **并行**：缓存未命中的目录才丢给 `Executors.newVirtualThreadPerTaskExecutor()`；命中目录在当前线程
  顺序校验 —— 避免「1000 个全命中目录也创建 1000 个任务」的调度开销。
- **增量缓存**：缓存键 = 目录 + 实际清单路径 + 清单 `mtime+size`（回退目录额外含目录 `mtime`），
  用一次 `Files.readAttributes` 同时拿 mtime/size/isRegularFile（Windows 上每次 stat 都不便宜）。
  常规清单**忽略目录 mtime**：加 `icon.png` 不会导致重新解析 JSON（有单测锁定）。
- **失效**：清单内容/大小变化、回退目录内容变化、清单删除/重建 → 自动重新探测；坏目录也缓存失败结果。
- **实测（本机 Windows / JDK 21，`--benchmark`）**：
  | 场景 | 结果 |
  | --- | --- |
  | 1001 个版本目录首扫 | **334–380 ms**（P0-B 预算 1500 ms） |
  | 第二次扫描（全部命中缓存） | **272–293 ms**，cacheHits=1001，0 次 JSON 重新解析 |
  | 真实 `%APPDATA%\.minecraft`（79 目录）首扫 | **268 ms** |
  | 同上第二次扫描 | **60 ms**（cacheHits=79/79） |

## 4. 与 `InstanceStore` 叠加层合并（`InstanceServiceImpl`）

| 场景 | 行为 |
| --- | --- |
| 磁盘有、无叠加层 | 直接作为条目返回，`instance_id = 版本目录名`（这样旧启动路径把 instance_id 当版本 ID 也继续可用），`has_overlay=false`，`isolation=SHARED`（不擅自隔离用户已有 mods/saves） |
| 磁盘有、有叠加层 | 按 `versionId` 关联，**叠加层赢**：显示名/图标/隔离/Java/内存/参数用叠加层；`has_overlay=true`；不重复出现 |
| 叠加层有、磁盘没有 | 条目标 `availability=MISSING`、`versionInstalled=false`，游戏版本字段仍保留（旧行为），提供删除配置（`DeleteInstance` 只删配置，不动磁盘） |
| 纯扫描条目改任一设置 | `UpdateInstance` **懒创建叠加层**（默认 SHARED），返回稳定的新实例 ID |
| 「转为独立实例」 | 走既有 `CreateInstance(version_id, isolation=ISOLATED)`：生成叠加层 + 独立数据目录骨架；Rust 命令 `create_instance` 新增可选 `isolation` / `iconPath` 参数供前端使用 |
| 删除纯扫描条目 | 明确拒绝（`deleted=false` + 原因文案），**绝不动磁盘**；只有叠加层可删配置 |
| 列表排序 | 失效条目排最后，其余按显示名（UI 再按「最近游玩」重排）；`default_instance_id` 无叠加层时为空 |
| 启动纯扫描条目 | `instance_id = 版本目录名` → `GameServiceImpl` 解析不到叠加层时按**共享模式**启动（工作目录 = `.minecraft` 根）——否则会切到空的 `versions/<id>` 导致用户已有 mods/saves「消失」 |

**移除自动 seed**：`CoreMain` 启动时与 `ListInstances` 里原先的 `seedFromVersions` 调用已删除，
叠加层只存用户真正改过的配置（否则「扫描优先」会把每个版本都自动写成叠加层，语义退化）。

## 5. 图标与加载器判定

### 5.1 图标优先级（不伪造）

1. 用户自定义（叠加层 `icon_path`，可安全解码）→ `USER_CUSTOM`
2. 版本目录 `icon.png/jpg/jpeg/bmp/gif` → `DIRECTORY`
3. 加载器官方图形（Fabric/Forge/NeoForge/Quilt/OptiFine/LegacyFabric/Cleanroom/LiteLoader 资源）→ `LOADER`
4. 都没有 → `VERSION`：**如实告知 UI「这是兜底占位」**，UI 应按计划画「版本类型色块 + 首字母」，
   不要把它当成真实图标（旧 `icon_data_url` 仍返回 grass 兼容旧前端）。

类路径默认图形按 key 缓存解码结果（扫描优先后 1000 条目不再重复解码同一张 grass.png）。

### 5.2 加载器三重判定表

| 证据源（优先级从高到低） | 覆盖 |
| --- | --- |
| `libraries` 坐标 | Fabric（`net.fabricmc:fabric-loader`）、Quilt（`org.quiltmc:quilt-loader`）、Forge（`net.minecraftforge:forge`）、NeoForge（`net.neoforged:neoforge` / 1.20.1 时代的 `net.neoforged:forge`）、LiteLoader、OptiFine、LegacyFabric、Cleanroom、Forbric（Fabric + Forge/NeoForge 同存）、Morrow |
| 版本目录名约定 | `fabric-loader-<lv>-<gv>`、`quilt-loader-…`、`neoforge-<lv>`（含 21.1.x→1.21.1 映射）、`…-forge-…`、`liteloader`、`optifine`、`legacyfabric`、`cleanroom`、`forbric`、`morrow` |
| `mainClass` | Quilt/Fabric `KnotClient`、`LiteLoaderTweaker`、`cleanroom`、`morrow` 等独有主类 |
| `patches[].id` | HMCL 兼容格式把加载器登记成 patch 组件时兜底 |

- OptiFine 作为**组件**：与 Forge/Fabric 同存时主加载器仍是 Forge/Fabric，`has_optifine=true`；
  纯 OptiFine 安装 → `LOADER_KIND_OPTIFINE`。
- 识别不出 → `VANILLA` + 保留原始 `main_class`（UI 可显示「原版（未知加载器）」并给诊断信息）；
  加载器版本号识别不出时留空（UI 只显示加载器名）。
- 游戏版本：`inheritsFrom` 链根版本的清单 `id` → 断链时取叶子 `inheritsFrom` → 从目录名提取 → 目录名兜底。

## 6. 验证结果

### 6.1 契约 fixture（`InstanceScanProbe --fixture`，被单测复用）

17 个版本目录 → **15 条目 / 8 问题（3 阻断）/ Classic 1**，第二次扫描 **cacheHits 17/17**。
覆盖：正常、回退清单、多 json、坏 JSON、空目录、无清单、缺 jar、文件名不匹配、身份覆盖、
`inheritsFrom` 链、缺失父版本、环、嵌套 versions、Classic，以及 10 种加载器判定。

识别问题示例（真实输出）：

```
MALFORMED_MANIFEST blocking=true  bad-json     版本清单 JSON 无法解析：…\bad-json\bad-json.json
EMPTY_DIRECTORY   blocking=true  empty-dir    空版本目录：…\versions\empty-dir
NO_MANIFEST       blocking=true  not-json     目录里没有版本清单（缺少 not-json.json）：…\versions\not-json
MISSING_PRIMARY_JAR blocking=false missing-jar 缺少主 jar：…\versions\missing-jar\missing-jar.jar
MISSING_PARENT    blocking=false broken-chain inheritsFrom 指向的版本不存在：9.9.9
PARENT_CYCLE      blocking=false cycle-a      版本清单的 inheritsFrom 形成环：cycle-a → cycle-b → cycle-a
NESTED_VERSION    blocking=false nested       版本目录里嵌套了 versions/ 子目录，扫描不会递归进去：…\nested
```

### 6.2 真实游戏目录（只读扫描 `%APPDATA%\.minecraft`）

| 指标 | 值 |
| --- | --- |
| 扫描目录数 / 条目数 | 79 / **79**（全部可列出，无需创建实例） |
| 加载器分布 | vanilla=61、fabric=11、forge=4、neoforge=2、optifine=1 |
| 识别问题 | 35 条，全部 `MISSING_PRIMARY_JAR` 非阻断（这些版本目录只有 json、没有 `<id>.jar`，属半装/未下载完整） |
| 阻断问题 | 0 |
| 首扫 / 二次扫描 | **268 ms / 60 ms** |
| 磁盘写入 | 无（脚本与扫描器都是只读） |

> 该目录同时存有 `.hmcl/`、`PCL/` 标记，说明是 HMCL/PCL 装过的真实目录；扫描识别正确。
> `C:\Users\zyr\Desktop\MC` 没有 `versions/` 目录，脚本按「跳过」处理。

### 6.3 自动化验证入口

```powershell
./scripts/verify-instance-scan.ps1                       # 构建 + fixture + 1000 目录性能 + 真实目录
./scripts/verify-instance-scan.ps1 -SkipBuild            # 复用已构建 fat jar
./scripts/verify-instance-scan.ps1 -ScanPath "D:\MC"     # 额外只读扫描指定目录
```

脚本输出写入 `docs/design/after/n0/verify-instance-scan.latest.txt`；fixture 契约与单测共用同一份断言。

### 6.4 单测（新增 59 个用例，Core 合计 531，0 失败）

| 测试类 | 用例 | 覆盖 |
| --- | --- | --- |
| `InstanceScannerTest` | 38（含 10 个参数化加载器用例） | 清单契约、六类坏目录、链（正常/缺失/环）、主 jar、Classic、嵌套、增量缓存/失效、只读、并行、1000 目录预算、加载器判定表、OptiFine 组件 |
| `InstanceOverlayMergeTest` | 14 | 扫描条目直接可见、不再自动 seed、叠加层合并/冲突、缺失标记、懒创建叠加层、转为独立实例、扫描问题 RPC、图标来源、只读删除 |
| `ManifestFallbackLaunchTest` | 7 | 启动路径共用回退清单规则（含父版本回退、jar 字段优先、javaVersion 读取、缺失清单报错文案） |

## 7. 给 N2 / N3 的前端数据契约

### 7.1 `InstanceDto`（`ui/src/api.ts` 的 `Instance`）新增字段

| 字段 | 类型 | 渲染建议 |
| --- | --- | --- |
| `versionId` | `string` | 版本目录名；启动/内容操作仍可用 `instanceId`（纯扫描条目两者相同） |
| `availability` | `"available" \| "missing" \| "unknown"` | `missing` → 行内「缺失」徽标 + 「移除配置」入口；不要提供启动按钮 |
| `iconSource` | `"userCustom" \| "directory" \| "loader" \| "version"` | **只有前三者显示 `iconDataUrl` 图片**；`version` 请画「版本类型色块 + 首字母」（用 `gameVersion` 或 `name` 首字符），不要把 grass 当真实图标 |
| `hasOverlay` | `boolean` | false = 「磁盘版本」，可在行内显示「扫描」/「未配置」轻提示；操作菜单给「转为独立实例」 |
| `manifestPath` / `manifestIsConventional` | `string` / `boolean` | 详情抽屉「诊断」区展示；`false` 时可提示「清单使用回退识别（未改名片）」（可选） |
| `hasPrimaryJar` | `boolean` | false 时详情里提示「主 jar 缺失，可能无法启动」（非阻断） |
| `sourceDir` | `string` | 详情里的「版本目录」路径行 |
| `mainClass` | `string` | 加载器为 vanilla 且 `mainClass` 非空时，可作为「未知加载器」诊断信息 |
| `lastModifiedMs` | `number` | 「最近变更」排序兜底（union 里扫描条目没有 `lastPlayedAtMs`） |
| `isClassic` | `boolean` | 显示「Classic 老布局」徽标；无清单/无版本号，名称固定 `Classic` |
| `hasOptifine` | `boolean` | 加载器徽标旁加 OptiFine 小标（组件语义） |

### 7.2 列表/详情行为契约

- **同一版本只出现一次**：叠加层赢；纯扫描条目 `instance_id === versionId`。
- **纯扫描条目可编辑**：直接调用既有 `updateInstance(id, patch)` 即可，Core 自动建叠加层；
  改完 `instanceId` 会变成新的稳定 ID（刷新列表即可）。
- **「转为独立实例」**：
  `createInstance(name, versionId, maxMemoryMb, { isolation: true })` → 新实例（隔离目录已由 Core 建好）。
- **识别问题面板**：`listInstanceScanIssues()` → `{ problems, stats }`；
  `problems[].kind` 用于本地化（见 §2.3 kind 列表），`message`（中文，含路径/文件名）可直接兜底展示，
  `detail` 放「查看原因 / 复制诊断」，`blocking` 区分「列表里看不到」与「能玩但有缺陷」。
  `stats` 可显示「已扫描 N 个目录 · 耗时 X ms · 缓存命中 M」。
- **不做的事**：UI 不要尝试改 `instances.json`/磁盘来「修复」问题（识别只读；修复动作必须用户确认后走既有安装/删除流程）。

### 7.3 Rust/TS 同步已完成

- `ui/src-tauri/src/lib.rs`：`InstanceDto` 新字段 + `title` 映射 `availability`/`iconSource`；
  新命令 `list_instance_scan_issues`（`InstanceScanProblemDto` / `InstanceScanStatsDto`）；
  `create_instance` 增加可选 `isolation` / `iconPath` 参数（旧调用不受影响）。
- `ui/src/api.ts`：`Instance` 新字段（可选，旧 Core 兼容）、`InstanceScanProblem/Stats/Issues` 类型、
  `listInstanceScanIssues()`、`createInstance(..., options?)`。
- **注意**：`ui/src/dev-browser.ts`（浏览器预览 mock）本轮未改（另一个 agent 正在并行修改该文件）。
  N2 若在预览里调用 `list_instance_scan_issues`，需要在 mock 里补一条命令；
  同时 `fakeInstances` 建议补 `versionId/hasOverlay/availability/iconSource`，否则预览数据看起来像旧模型。

## 8. 遗留与风险

1. **真实目录里 35 个「缺主 jar」**：`%APPDATA%\.minecraft` 里大量版本目录只有 json、没有 `<id>.jar`。
   按契约如实进「识别问题」（非阻断）。是否需要「按 manifest `downloads.client` 一键补齐」属于后续安装修复能力，不在本任务。
2. **新增 `ListInstanceScanIssues` RPC 后，`CoreSmokeClient`/协议冒烟未加新断言**；
   冒烟测试当前不覆盖实例列表（既有行为），建议 N6 收口时补一条。
3. **`InstanceDetails` 与扫描器共用检测器**：`ContentServiceImpl`（模组搜索）仍要求实例在叠加层里
   （`instanceStore.resolve` 为空会报 `INSTANCE_NOT_FOUND`）。纯扫描条目的「搜索/安装模组」入口
   需要先「转为独立实例」——与用户确认的叠加层语义一致；若 N2 希望纯扫描条目也能装模组，需要 Core 后续放开（不在本任务）。
4. **Classic 布局**只按 `bin/minecraft.jar` 识别（P0-B 契约原文）；HMCL 还会检查 `bin/lwjgl.jar` 等三件套，
   本实现未做（避免把不完整 Classic 目录误判为可玩）。
5. **性能余量**：本机 1001 目录首扫 334–380 ms、缓存重扫 272–293 ms，均在 1.5 s 预算内；
   缓存重扫的剩余成本是 Windows 文件元数据 stat（解析已完全跳过，`cacheHits=dirs`）。
6. `list_instances` Rust 命令仍返回 `Vec<InstanceDto>`（不破坏既有页面调用）；扫描问题/统计走新命令。
   如后续想省一次往返，可以把 `InstanceList.scan_problems/scan_stats` 一并透出为新的 `list_instances_v2`。
