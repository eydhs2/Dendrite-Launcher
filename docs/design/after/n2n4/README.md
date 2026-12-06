# N2+N3+N4 · 实例页 / 下载页 / 主页改 HMCL 式布局（task-23）

> 执行：`instances-download-ui`｜前置：P0-B 实例扫描（task-21）、N1 侧栏账户（task-22）
> 本目录是该任务的截图证据与复现说明。截图跑在**生产构建的有状态副本**上
> （条款已同意 + 引导已完成 + 深/浅外观），见同目录 `tools/state-copy.mjs`。

## 1. 一句话结论

三个页面按 HMCL 的信息架构重排：**实例页 = 左「游戏目录」列 + 右虚拟化实例列表**；
**下载页 = 4 个页签 + 游戏页左版本列表/右就地安装配置**；**主页 = 64px 当前实例卡 +
实例切换 + 36 高的大号启动按钮（右键启动/快速启动）**。全部接上 task-21 的扫描契约
（图标来源 / 缺失 / 纯扫描条目 / 识别问题 / 转独立实例），并在 `?instances=1000`
下验证虚拟化只渲染 17 行。**ui-check 169 → 191 条全 PASS，impeccable detect 0 命中。**

## 2. 三页结构

### N2 实例页（`ui/src/pages/Instances.tsx`）

```
PageShell h1「实例管理」+ 新建实例 / 导入整合包 / 刷新
└ .inst-layout（占满内容区高度，两栏各自滚动）
  ├ 左 216px「游戏目录」列（.inst-dirs）
  │   目录行：文件夹图标 + 路径 + 「N 个版本 · 默认位置」+ 当前左侧 2px accent 条
  │   底部：新建 / 导入目录 · 扫描已有实例（只读重扫）
  └ 右实例区（.inst-main）
      工具栏：搜索 + 全部/运行中/版本缺失 + 「识别问题 N」徽标 + 「双击启动 · 右键更多」
      列表头：名称 / 操作
      虚拟化列表 .inst-list（行高 56，视口 + overscan 6）
        行：单选当前实例 ○ · 32px 图标（真实图或版本色块）
            · 名称 + 副标题（版本 · 加载器 · 最近游玩 + 缺失/扫描/当前 标签）
            · 行内动作：启动/停止 · 日志 · 检查模组 · 更多
        双击 = 启动；右键 = 上下文菜单（启动/日志/检查模组/编辑/转为独立实例/删除）
      底部读数：共 N 个实例 · 「列表虚拟化：1000 条也只渲染可视区域」
      空态：整块可点（→ 下载页），另有 安装第一个版本 / 扫描已有实例 / 导入整合包
      识别问题抽屉：统计「已扫描 N · 耗时 X ms · 缓存 M」+ 每条问题
                    （kind 本地化 / 阻断·非阻断 / message / 路径 / 「查看原因」detail / 复制诊断）
      详情抽屉：原 M2 单页长滚动（游戏与性能 / Java / 高级参数）+ 新增「识别诊断」
                分区（清单路径 / 主 jar / 图标来源 / 配置来源 / 最近变更 / mainClass / OptiFine / Classic）
```

### N3 下载页（`ui/src/pages/Download.tsx`）

```
PageShell h1「资源下载」+ 第一层页签：游戏 / 模组 / 整合包 / 材质包（光影后置）
游戏页（.download-page.is-game，占满高度）
├ 左 .download-game-versions：版本清单（缓存标记 + 刷新清单）
│   scope：正式版 / 含快照 / 考古版本 + 搜索 + 清单来源
│   版本表：版本（id + Java 标柱/说明第二行）· 分级 · 发布日期 · 操作（已安装→启动 / 未安装→安装）
│   保留考古视图图例、失传条目介绍、滚动
└ 右 .download-install（336px）
    安装配置卡：已选版本 · 新建/现有实例 · 实例名/内存 或 目标实例下拉 ·
               加载器 + 加载器版本（LoaderPicker）+ 全部文件
    动作 dock：将安装到什么 · 开始安装（唯一填充主按钮）
  模组/整合包/材质包页签：沿用 M4 内容浏览（筛选 + 卡片网格 + 详情弹窗）
```

### N4 主页（`ui/src/pages/Home.tsx`）

```
PageShell h1「主页」
└ .home-launch 卡（唯一 .ds-card）
    64px 图标（真实图 / 版本色块）+ 实例名 + 切换箭头（点开实例切换弹层）
    + 版本/加载器/内存/隔离/最近游玩副行 + 状态点 + 36 高「启动游戏」大号按钮
    + 右键「启动 / 快速启动」菜单 + 日志按钮
    读数条：版本 / 加载器 / Java 运行时 / 上次游玩 / 总时长
    （运行中）阶段步进；启动失败 / 崩溃提示条（.home-crash-banner）原样保留
最近实例 6 行（40 高）：点击切换、行内启动/日志/设置；行内「设置」1 次点击开实例抽屉
游戏控制台：启动后展开，保留
```

## 3. 复用组件（不新增风格扩张）

| 组件 | 来源 | 用途 |
| --- | --- | --- |
| `PageShell` / `SectionHeader` / `Card` | `ui/src/design` | 页面骨架、区块标题、唯一卡片 |
| `EmptyState` / `LoadingState` / `ErrorState` | `ui/src/design` | 下载页清单的加载/失败/空态（原样保留） |
| `InstanceMark`（新增，→ `design/index.ts`） | `ui/src/design/InstanceMark.tsx` | 实例图标位的唯一实现：`iconSource=version` → 版本色块 + 首字母，否则 `InstanceIcon`。实例页/主页/抽屉/切换菜单共用 |
| `instanceIsMissing` / `instanceIsScanOnly` | 同上 | 缺失 / 纯扫描条目的语义判定，跨页共用 |
| `Button` / `IconButton` / `Segmented` / `Select` / `TextField` / `Slider` / `Switch` | `ui/src/ui.tsx` | 控件 |
| `LoaderPicker` + `useLoaderAvailability` | `ui/src/LoaderPicker.tsx` | 加载器 + 加载器版本（下载页就地配置复用，含内存缓存垫首帧/重新检测） |
| `useInstallRunner` | `ui/src/pages/InstallDialog.tsx` | 进度对话框（原版/加载器/模组/整合包四条流共用） |
| `.inst-menu-item` / `.drawer-*` / `.version-table*` | 既有样式 | 菜单项、抽屉、版本表沿用既有类名，新增样式只做布局 |

## 4. 与 task-21 数据契约的对接

| `InstanceDto` 字段 | UI 行为 |
| --- | --- |
| `iconSource` | `userCustom`/`directory`/`loader`/缺省 → `InstanceIcon` 真实 PNG；`version` → 「版本色块 + 首字母」（按加载器着色），**不拿 grass 冒充**；`INSTANCES_CHECK` 逐条断言"版本色块只出现在 iconSource=version 的条目上、块里没有 img" |
| `availability="missing"` | 行显示「缺失」chip + 行底色 danger 6%；**不给启动按钮**（行内改为「移除配置」）；右键/抽屉只给「移除配置」；`INSTANCE_MISSING_CHECK` |
| `hasOverlay=false`（纯扫描） | 行显示「扫描」chip（tooltip 解释叠加层语义）；抽屉顶部 info 条 + 「转为独立实例」按钮（`createInstance(name, versionId, mem, { isolation: true })`）；无删除按钮（Core 拒绝删除扫描条目） |
| `hasOverlay=true` | 抽屉 info 条改为「用户配置（叠加层）」；显示删除实例 |
| `manifestPath` / `manifestIsConventional` | 抽屉「识别诊断」：清单路径 + 「回退清单（文件名不规范）」警告 chip |
| `hasPrimaryJar` | 抽屉：主 jar「存在 / 缺失」 |
| `sourceDir` / `minecraftDir` | 抽屉：来源目录 / 实例目录（等宽可选中） |
| `mainClass` / `hasOptifine` / `isClassic` / `lastModifiedMs` | 抽屉诊断行（主类、含 OptiFine、Classic 老布局、最近变更时间） |
| `versionId` | 下载页「已安装」判定同时按 `gameVersion` 与 `versionId` 匹配；`转为独立实例` 用 `versionId` |
| `listInstanceScanIssues()` | 工具栏「识别问题 N」徽标 + 抽屉；`kind` 本地化（10 种）、`message` 直接展示、`detail` 进「查看原因」、`blocking` 区分阻断（danger 左条 + 红 chip）/非阻断（黄 chip）；`stats` 显示「已扫描 N · 耗时 X ms · 缓存命中 M」 |
| 旧 Core 兼容 | 所有新字段可选；`iconSource` 缺省走原图标路径；`availability` 缺省回退 `versionInstalled` 语义 |

## 5. 断言：169 → 191（新增 22 条，全 PASS）

```
cd ui; npx tsc --noEmit; npx vite build; cd ..
node scripts/serve-dist.mjs ui/dist 4227
$env:SHOT_BASE="http://localhost:4227"; $env:SHOT_PORT="9533"; node scripts/ui-check.mjs
→ === UI 自检全部通过 ✔（断言 191 条） ===
```

新增/同步的断言（`scripts/ui-check.mjs`）：

| 类别 | 断言 |
| --- | --- |
| 实例页 | 行内操作与单选当前 · 右键操作菜单（含边界收敛 + Esc）· 游戏目录切换（列表真的换）· 双击启动（行内变「停止游戏」）|
| 实例页 · 识别问题 | 徽标数量 + 抽屉统计读数 + 5 条问题 + kind 本地化 + 阻断标记 + detail 可展开 |
| 实例页 · 缺失与独立实例 | 缺失标记 / 无启动按钮 / 右键只给移除配置 · 纯扫描条目说明 + 「转为独立实例」成功提示 |
| 实例页 · 空态 | 整块可点 → 下载页 + 三个出口 |
| 实例页 · 1000 条虚拟化 | 只渲染 17 行（虚拟高度 56280px），滚动后可视首行变化 |
| 下载页 | 4 个页签（无光影）· 游戏页两栏 + 点安装右侧就地显示版本 + 加载器 + 开始安装 + 不跳安装页 |
| 下载页 · 已安装行启动 | 已安装行有「启动」，点击后真的发起启动 |
| 主页 | 当前实例卡 64px + 版本/加载器/Java/最近游玩读数 + 切换入口 · 实例切换弹层（点一条即换）· 大号启动按钮 200×36 + 右键启动/快速启动 |
| 同步既有断言 | `INSTANCES_CHECK` 改为「真实 PNG 图标 + iconSource=version 版本色块」双轨（旧断言禁止一切版本色块，与 P0-B 契约冲突）；`CLICK_DEPTH` 的「下载→安装」改为就地配置（不再进安装页）；`TOKEN/SPACING` 放开大号主按钮 36 高（DESIGN.md 允许 32/36） |

> 说明：以上同步都是「新契约/新 IA 与旧断言冲突」的最小同步，不是放宽标准；
> 每条旧断言的去向在表中都有对应行。

## 6. 截图（19 张，1080×700 / 960×620）

| 文件 | 场景 |
| --- | --- |
| `dark-instances-1080x700.png` | 深色实例页：目录列 + 实例列表 + 识别问题徽标 + 缺失/扫描标签 |
| `dark-instances-scan-issues-1080x700.png` | 识别问题抽屉：统计 + 阻断/非阻断 + 查看原因 |
| `dark-instances-context-menu-1080x700.png` | 实例行右键菜单 |
| `dark-instances-empty-1080x700.png` | 空目录整块空态（3 个出口） |
| `light-instances-1080x700.png` | 浅色实例页 |
| `dark-instances-960x620.png` | 960×620 实例页（侧栏折叠 + 工具栏单行） |
| `dark-download-game-1080x700.png` | 游戏页：左版本列表 + 右就地安装配置 |
| `dark-download-archaeology-1080x700.png` | 考古视图（分级 + 失传） |
| `dark-download-mod-1080x700.png` / `modpack` / `resourcepack` | 另外 3 个页签（内容浏览） |
| `dark-download-cache-1080x700.png` | 清单缓存命中：「缓存 · N 分钟前」+ 刷新清单 |
| `light-download-game-1080x700.png` | 浅色游戏页 |
| `dark-download-960x620.png` | 960×620 下载页（loader 区单列、不横向溢出） |
| `dark-home-1080x700.png` | 主页：64px 当前实例卡 + 36 大启动按钮 + 最近实例行内操作 |
| `dark-home-switch-instance-1080x700.png` | 实例切换弹层 |
| `dark-home-launch-menu-1080x700.png` | 启动按钮右键「启动 / 快速启动」 |
| `light-home-1080x700.png` | 浅色主页 |
| `dark-home-960x620.png` | 960×620 主页 |

### 复现

```powershell
cd ui; npx vite build; cd ..

# 1) 有状态副本（%TEMP%\dendrite-n2n4-shots\{dark,light}）
node docs/design/after/n2n4/tools/state-copy.mjs

# 2) 两个静态服务
node scripts/serve-dist.mjs "$env:TEMP\dendrite-n2n4-shots\dark"  4230
node scripts/serve-dist.mjs "$env:TEMP\dendrite-n2n4-shots\light" 4231

# 3) 截图（自动起 headless 浏览器、只清本次 profile）
node docs/design/after/n2n4/tools/capture.mjs docs/design/after/n2n4
```

浏览器预览垫片（`ui/src/dev-browser.ts`）新增参数：
`?instances=1000`（虚拟化压测）/ `?instances=0`（空态）/ `?scanDrawer=1`（打开识别问题抽屉）/
`?instMenu=1`（首行右键）/ `?homeSwitch=1`（实例切换菜单）/ `?launchMenu=1`（启动右键菜单）。

## 7. 性能

| 项 | 数据 |
| --- | --- |
| 1000 条实例虚拟化 | DOM 只渲染 **17 行**（56px/行，虚拟高度 56280px）；`scrollTop=5000` 后可视首行立即变化（行本身无动画，只动 transform） |
| 扫描条目图标路径 | `iconSource=version` 的条目不再解码 PNG，直接画色块（最坏 1000 条不产生 1000 次图片解码） |
| 下载页清单 | 复用 preview.8 缓存层：内存缓存首帧 + Core 磁盘缓存 + force 刷新；1080 宽下版本表 22 行、右侧配置同屏 |
| 构建 | `vite build` 1.4s；`tsc --noEmit` 无错误；`impeccable detect --json ui/src` → `[]`（0 命中） |

## 8. 遗留（交给 N5 / N6 / root）

1. **Edge 清理逻辑的风险（重要）**：本任务执行期间我按早期错误指引用过
   `Get-Process msedge | Stop-Process -Force` 的全局清理（已停止）。`ui-check.mjs` /
   `capture.mjs` 的浏览器生命周期加固由 `edge-doctor` 统一处理，我没有在清理段做改动；
   请以 root 的 `scripts/clean-edge-sessions.ps1` 为准，并在收口时复查脚本里不再有全局杀进程。
2. **光影 / 世界页签后置**：本轮按用户确认只做 4 页签；`download.tabShader` 文案 key 仍在，
   恢复时只需把 tab 加回 `TABS`（内容浏览逻辑未删）。
3. **下载页版本列表不再显示 Java 列**：窄栏（右配置 336px）下把 Java 标柱并入版本行第二行
   （考古视图仍可见 `Java 8`）；若后续想要独立 Java 列需要重新分配列宽或在宽屏下显示。
4. **实例页「转为独立实例」后的列表合并语义依赖真实 Core**：mock 里 create 后是同版本两条目
   （扫描条目 + 新叠加层），真实 Core 按 task-21 契约「叠加层赢」会替换扫描条目；
   N6 真机复跑时请核对。
5. **主页实例切换弹层未做搜索/虚拟化**：当前实例数在个位数级别够用；若实例数上百，
   建议把弹层改成复用实例页的虚拟列表（本轮不做风格扩张）。
6. **最近实例列表里缺失条目的启动按钮已禁用**（title 解释原因），但仍可以点该行切换当前实例；
   若 N6 认为缺失条目不该出现在「最近实例」，可按 `availability` 过滤。
7. **`?instances=1000` 的 60fps 是结构级证据**（17 行 + 无逐行动画），没有采集真实
   Performance trace；需要数字级证据时可在 N6 用 CDP Performance 采样。
