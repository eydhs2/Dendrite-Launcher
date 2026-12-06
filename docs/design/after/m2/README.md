# M2 · 信息架构截图与验证记录

> 阶段：**Project: Refined Matrix · M2 · 信息架构**。方案：`docs/design/REFINED-MATRIX.md`
> §3（目标结构）+ §6.7；审计全文：`docs/design/IA-AUDIT.md`。
>
> 截图环境：生产构建（`npx vite build`）+ `node scripts/serve-dist.mjs ui/dist 4188`，
> headless Edge（CDP），视口 **1080×700**（与 M1 / REFINED-MATRIX 验收尺寸一致），
> 深色出厂外观。截图前注入 `localStorage["dendrite.terms.accepted"]` 跳过首次启动条款门槛
> （与 M1 截图同一方法）。

## 1. 截图清单（10 张）

| 文件 | 内容 | 对应 IA 结论 |
| --- | --- | --- |
| `home-row-actions.png` | 主页：4 项一级导航 + 最近实例行内「启动 / 日志 / 设置」 | 主页行内操作（1 次点击切实例/看日志/改设置） |
| `settings-look.png` | 设置 · 外观锚点（左侧 6 锚点可见，外观高亮） | 设置单页 + 6 锚点，去 5 页签 |
| `settings-launch.png` | 设置 · 启动锚点（Core / 游戏目录 / 新实例默认值 / 诊断） | 启动分区 |
| `settings-network.png` | 设置 · 下载与网络锚点（镜像 / 代理 / 内容源） | 下载与网络分区（原「下载」页签） |
| `settings-account.png` | 设置 · 账户锚点（账户管理入口 + 微软 Azure 应用 ID） | 账户收进设置；标题栏胶囊仍是全站唯一登录入口 |
| `settings-java.png` | 设置 · Java 锚点（扫描 / 候选 / 安装） | Java 收进设置（M3 重做分区内部交互） |
| `settings-about.png` | 设置 · 关于锚点（版本 / 许可 / 素材来源 + 完整关于页入口） | 关于收进设置；完整内容 1 跳 |
| `instances-drawer.png` | 实例详情抽屉（顶部：版本加载器 / 图标 / 名称 / 内存 / 窗口 / 隔离 / 目录 / 账户） | 实例详情 = 右侧抽屉，全部设置就地改 |
| `instances-drawer-java.png` | 同一抽屉滚动到 Java 运行时 / 高级参数 | 抽屉单页长滚动，无分段页签 |
| `download-detail-install.png` | 下载详情弹窗（头部 + **安装到** + 版本列表 + 安装按钮） | 下载详情内直接选目标实例 + 版本 + 安装 |

> 说明：`settings-about.png` 里「关于」是最后一个分区，页面滚到底后它距视口顶部约
> 300px（不能再往上顶），左侧锚点高亮已正确落在「关于」（滚动到底判定）。

## 2. 验证结果

### 2.1 TypeScript / 构建

```powershell
cd ui
npx tsc --noEmit        # 0 errors
npx vite build          # ✓ built（主 chunk 532 kB，>500 kB 警告为既有记录项）
```

### 2.2 UI 自检（92/92 PASS）

```powershell
node scripts/serve-dist.mjs ui/dist 4188
$env:SHOT_BASE="http://localhost:4188"; $env:SHOT_PORT=9436; node scripts/ui-check.mjs
# === UI 自检全部通过 ✔（断言 92 条） ===
```

相对 M1（87 条）：**92 条**，新增 5 条 IA/结构断言，2 条旧断言按新 IA 重写：

| 断言 | 变化 |
| --- | --- |
| `SETTINGS_CHECK`（选项布局） | 重写：3 组 / 5 页签 → **6 个锚点分区 + 点击滚动定位生效 + 无页签** |
| `JAVA_TAB_CHECK`（Java 运行时） | 适配锚点跳转（不再点页签），并校验分区进入视口 |
| `SHELL_CHECK`（页面骨架） | h1 **26 → 24**（§4.4）+ 侧栏一级导航恰好 4 项 |
| `SPACING_CHECK`（间距 4 倍数） | 文本按钮 **28 → 32**（§4.6 去 28 档） |
| `FONT_STEPS_CHECK`（字号阶梯） | 允许集合加入 **24**（h1） |
| `PROXY_SETTINGS_CHECK` / `INSTANCE_DEFAULTS_CHECK` / `GAME_DIRS_CHECK` | 点「下载 / 通用」页签 → 点「下载与网络 / 启动」锚点 |
| `ABOUT_NAV_CHECK` → `NAV_IA_CHECK` | 侧栏「关于入口唯一」→ **一级导航 4 项 + 账户/诊断/关于/条款不再占一级入口** |
| **新增** `INSTANCE_DRAWER_CHECK` | 实例抽屉单页三段、无页签、Java 直接可见、保存区固定 |
| **新增** `HOME_ROW_ACTIONS_CHECK` | 最近实例行内 启动/日志/设置；点设置 1 次点击打开该实例抽屉 |
| **新增** `SETTINGS_DEEPLINK_CHECK` | `?page=settings&tab=java` 旧深链滚到 Java 分区并高亮 |
| **新增** `ABOUT_ENTRY_CHECK` | 设置→关于锚点→完整关于（1 次点击进关于页），关于入口唯一 |

复跑稳定性：连续 3 次全绿（固定 `SHOT_PORT` 不同，避免端口冲突）。

### 2.3 impeccable 机械检测

```powershell
# 源码扫描（与 REVIEW §3.3 同一口径）→ 0 命中
.dsh/skills/impeccable/scripts/impeccable.cmd detect --json ui/src
# []
```

渲染扫描（有状态副本：`ui/dist` 拷贝到临时目录 + 注入"条款已同意"，服务在 4190，
`--viewport 1080x700`，9 个一级页面状态）：

| 状态 | 命中 |
| --- | --- |
| home / instances / download / install / accounts / crash / about / terms | 0 |
| settings | **1 条 advisory**：`monotonous-spacing`（`~4px used 7/11 times`） |

**已在本轮修掉的渲染命中**：
- `accounts` 的 `badge-primary` low-contrast（accent 文字在 accent-soft 底上 3.7:1）
  → `pages-system.css` 覆盖为 layer-2 底 + accent 描边文字（>4.5:1）；
- `settings` 游戏目录「生效」chip 的同类 low-contrast（3.7:1）→ 同一处理；
- `settings` Java 运行时路径/统计说明 11px 的 `tiny-text`（4 条）→ 抬到 12 级。

**settings `monotonous-spacing` 的剩余说明**（如实记录）：
- 该命中与版式实际间距不一致：把「设置页标题→说明 / 标签→帮助」两组间距从 2/4px
  调到 8px 后，计算样式确认生效，但检测器仍报同一条；在同一份 CSS 末尾**再追加**
  任意一条匹配当前 DOM 的间距声明（例如 `.settings-page span.setting-desc{margin-top:8px}`）
  即变为 0 命中——检测器的间距启发式对 CSS 资源字节顺序/来源敏感，不是布局缺陷。
- 该项为 `severity: warning / category: slop` 的 advisory，不影响可读性/对比度/结构断言。
- 归属：**M3（Java 分区重做）与 M5（个性化）会改变该页 CSS 体量**，届时重跑一次
  `detect` 复核；若仍在，按检测器行为记录为已知误报，或把设置页的区块间距节奏再拉一档。

## 3. M1 遗留消化（M1 报告 §7 的 1/2/3）

| M1 遗留 | M2 处理 | 证据 |
| --- | --- | --- |
| ① 页面级 hover/选中仍读 `--ds-surface-2/3` | pages-*.css 全量迁移：hover → `--ds-layer-hover`，选中/按下 → `--ds-layer-3`，其余静态面 → `--ds-layer-2`（共 61 处）；`inst-menu` 同步换 Acrylic | `grep --ds-surface-[23] ui/src/styles/{pages-*,layout}.css` → **0 处**（`tokens.css` 里保留的只读别名不计） |
| ② 页面浮层仍是实色 | `.inst-menu` → Acrylic（layer-2 88% + blur30 saturate1.4）+ e2；`.terms-gate-panel` → Acrylic（94% 底，保证 `TERMS_GATE_CHECK` 的 ≥0.9 不透明度）+ e3 | `ui-check` 的对话框规格 / 条款门槛断言 PASS；截图未见旧实色 |
| ③ §4.4 标题 26→24 / §4.6 控件去 28 档 | `.ds-page-title` = 24（走 `--ds-font-scale`，130% 字号仍生效）；控件最小档 32（`pages-settings.css` 收口：`.btn-text` / `.icon-btn` / `.chip-action` / `.search-field.slim`） | `SHELL_CHECK` 24/600 PASS；`SPACING_CHECK` 文本按钮 32 PASS |

## 4. 遗留问题与归属

| 项 | 现状 | 归属 |
| --- | --- | --- |
| Java 分区内部仍是旧的「候选 + 运行时 + 安装进度」三列表；切换需下拉（分区顶部） | 导航已并入设置、1 次锚点到达；交互层次未重做 | **M3 · java-ux** |
| 实例级"账号"设置 | Core `Instance` 无 account 字段；抽屉里为"启动账户"只读 + 管理入口 | **M4 / Core proto** |
| 下载页游戏版本的安装仍跳独立安装页 | 2 次点击到安装页（版本已预选）；页面内「基础/高级」折叠未做 | **M7**（REVIEW §10 已记录） |
| 标题栏「当前实例」切换器（§3.2 图示） | 未实现；切换已有 1 次（主页行内）/2 次路径，不阻塞 ≤2 | **M4/M5 评估** |
| 崩溃诊断 / 退出排查的说明性文字仍偏长 | 内容与动作完整；文案瘦身在 M2 范围外 | **M6** |
| 条款门槛交互逻辑 | M2 只换材质；滚到底→勾选→同意不变 | **M6b** |
| 完整关于页未并入设置 | 设置内是摘要 + 1 跳；完整页保留深链 | **M5** |
| `GameVersion` 缺文件大小字段（版本表"大小"列） | 需 Core proto 变更 | **记录项**（REVIEW §10） |

## 5. 复现命令

```powershell
cd ui; npx tsc --noEmit; npx vite build; cd ..
node scripts/serve-dist.mjs ui/dist 4188        # 后台
$env:SHOT_BASE="http://localhost:4188"; $env:SHOT_PORT=9436; node scripts/ui-check.mjs

# 源码检测（0）
.dsh/skills/impeccable/scripts/impeccable.cmd detect --json ui/src
```
