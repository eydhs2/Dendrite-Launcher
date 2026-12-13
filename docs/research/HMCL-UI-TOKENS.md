# HMCL UI 令牌与尺寸对照表（可直接映射到 Dendrite `--ds-*`）

> **用途**：这是 `HMCL-UI-UX-ANALYSIS.md` 的配套数据表。把 HMCL 的**真实数值**（颜色 / 字号 / 间距 / 圆角 / 边框 / 阴影 / 动效 / 控件尺寸）与我们当前的 `--ds-*` 令牌并列，给出「可直接改的值」。
>
> **口径**：
> - HMCL 源码 = `hmcl_reference/`，commit `2ab99eb`（GPL-3.0，只提炼数值，不复制代码/资源）。
> - HMCL 颜色不是硬编码在 CSS 里：浅色默认表在 `HMCL/src/main/resources/assets/css/blue.css`；深色由 MonetFX 0.4.0 在运行时按 `ResolvedTheme` 生成（`theme/ResolvedTheme.java:23` = seed `#5C6BC0` / `FIDELITY` / `Brightness.DEFAULT` / `Contrast.DEFAULT`，`SPEC_2025`，注入见 `setting/StyleSheets.java:124-152`）。
> - **复算验证**：本报告用 Maven Central 的 `org.glavo:MonetFX:0.4.0` + JavaFX 21 按上述参数复算，**浅色输出与仓库 `blue.css` 的角色 token 及派生透明色逐值一致**，证明复算方法有效；因此下表的「HMCL 深色」是 HMCL 实际运行时值，不是猜测。
> - 我们当前实现 = `ui/src/styles/tokens.css` 等，行号按当前工作区。
>
> 数值单位：JavaFX CSS 的 px 与浏览器 px 等价；`-fx-padding: 10 16` 即 4 边（上/右/下/左）。

---

## 1. 色彩

### 1.1 HMCL 深色（运行时实际值，默认主题）

| 角色 (CSS 变量) | HEX | 典型用途（CSS/Java 证据） | 对 Dendrite 的建议 |
|---|---|---|---|
| `-monet-surface` | **#121318** | 页面底（`MainWindowPane` 背景绑定 `ColorRole.SURFACE_CONTAINER`；`root.css:L1835-1841` 的 `content-background` 用 50% 透明 surface 让壁纸透出） | `--ds-canvas: #12141A`（同相位的蓝紫中性色） |
| `-monet-surface-container-lowest` | #0D0E13 | 表格单元格分隔色（`-fx-table-cell-border-color`，`root.css:L1744-1747`） | 暂不需要 |
| `-monet-surface-container-low` | **#1B1B21** | `.card` 背景（80% 不透明度 = `#1B1B21CC`，`root.css:L1088-1094`）；`.table-view` 底色（`root.css:L1721-1724`） | `--ds-layer-1: #1B1D24` |
| `-monet-surface-container` | **#1F1F25** | 弹层 / `options-sublist`（`root.css:L632-635`、`L1161-1175`） | `--ds-layer-2: #23252D` |
| `-monet-surface-container-high` | #29292F | 对话框底（`.jfx-dialog-layout`，`root.css:L536-541`） | 浮层底：`--ds-layer-2` + Acrylic（保留现状） |
| `-monet-surface-container-highest` | **#34343A** | 输入框/下拉/表头（`root.css:L967-978`、`L1592-1598`、`L1740-1742`） | `--ds-layer-3: #2B2E37`（输入底可到 `#34343A`） |
| `-monet-surface-variant` | #454651 | 代码块/标签底（`root.css:L609-614`、`L2120-2125`） | 可作为 `--ds-layer-3` 上界参考 |
| `-monet-on-surface` | **#E3E1E9** | 正文/标题（`root.css:L14-16, 302-310`） | `--ds-text: #F2F1F7`（不是纯白） |
| `-monet-on-surface-variant` | **#C6C5D3** | 副标题/辅助文字（`root.css:L28-30, 312-320`） | `--ds-text-secondary: #D3D1DC`，`muted: #B4B2BF` |
| `-monet-outline` | #8F909D | 边框按钮/聚焦 | `--ds-border-strong: #4E5361`（Fluent 更克制，见 1.3） |
| `-monet-outline-variant` | **#454651** | 列表分隔线（`.md-list-cell`，`root.css:L1116-1119`） | `--ds-border: #3A3E4A` |
| `-monet-primary` | **#BAC3FF** | 链接、图标强调、选中文字（`root.css:L32-34, 813, 950-951`） | 相当于 `--ds-accent-text`（我们保留 Fluent 蓝 #62ABF5） |
| `-monet-on-primary` | #15267B | 主色上的文字 | — |
| `-monet-primary-container` | **#5C6BC0** | **标题栏底色**、主页大启动按钮（`root.css:L438-479, L692-694`；`MainWindowPane.java` titleBar 用 `jfx-tool-bar background`） | HMCL 用强调色做**面**；我们建议选中行/导航用 `--ds-accent-soft`（14%）而不动标题栏 |
| `-monet-on-primary-container` | #F8F6FF | 标题栏文字 / 启动按钮文字（对 #5C6BC0 = 4.54:1） | — |
| `-monet-secondary-container` | **#3F4566** | 选中行底（`root.css:L187-198`；`AdvancedListItemSkin.java:L25` 再乘 0.5 透明度） | 选中行：`--ds-layer-3` + 左侧 2px accent（保留） |
| `-monet-on-secondary-container` | #AEB3DA | 选中行文字/图标 | 选中文字 = `--ds-accent-text` |
| `-monet-tertiary` | #F6BD58 | 「有更新」等提示色（`root.css:L117-119, 2081-2083`） | 可给 `--ds-warning` 参考，但不要大面积 |
| `-monet-error` | #FFB4AB | 错误文字/图标 | `--ds-danger`（保留 Fluent #FF99A4） |
| `-monet-error-container` | #93000A | 错误提示条底（`.hint.error`，`root.css:L61-68`） | `--ds-danger-soft`（保留） |
| `-monet-inverse-surface` | #E3E1E9 | Tooltip / Snackbar 底（`root.css:L647-659, L2006-2013`） | 保持现状 |
| `-monet-surface-tint` | #BAC3FF | 滚动条 thumb（`root.css:L18-22`） | 可用 `--ds-border-strong` |

### 1.2 HMCL 浅色（`blue.css`，即 MonetFX 浅色输出）

| 角色 | HEX | 角色 | HEX |
|---|---|---|---|
| surface | #FBF8FF | on-surface | #1B1B21 |
| surface-container-lowest | #FFFFFF | on-surface-variant | #454651 |
| surface-container-low | #F5F2FA | outline | #767683 |
| surface-container | #EFEDF5 | outline-variant | #C6C5D3 |
| surface-container-high | #E9E7EF | primary | #4352A5 |
| surface-container-highest | #E3E1E9 | on-primary | #FFFFFF |
| surface-variant | #E2E1EF | primary-container | #5C6BC0 |
| background | #FBF8FF | on-primary-container | #F8F6FF |
| secondary-container | #D0D5FD | on-secondary-container | #565B7D |
| error | #BA1A1A | error-container | #FFDAD6 |
| inverse-surface | #303036 | inverse-on-surface | #F2EFF7 |

> 浅色的 `primary-container` 与深色**相同**（#5C6BC0）：FIDELITY 风格下，标题栏在两种明暗下都是同一块靛蓝。这是 HMCL「有品牌色的面」的来源。

### 1.3 「为什么不脏」— 三条可复用的色彩规则（HMCL 实测对比度）

| 规则 | HMCL 数值 | 我们当前 | 差异 |
|---|---|---|---|
| 面是同一色相的低饱和阶梯 | 深色 6 级：#0D0E13 → #34343A（带蓝紫相）；浅色 #FBF8FF → #E3E1E9（带紫相，lowest 为纯白） | 中性灰 #141414 → #333333（无相位） | HMCL 的灰「有颜色」，我们「死灰」 |
| 正文不是纯白 | on-surface **#E3E1E9** 对 surface = **14.32:1**；on-surface-variant **#C6C5D3** 对 container = **9.62:1**；primary #BAC3FF 对 surface = **10.90:1** | `--ds-text #FFFFFF` 对 canvas = **18.42:1**、对 layer-1 = **16.48:1**；secondary 11.34:1；muted 7.34:1 | 我们白得刺眼、辅助文字偏暗 |
| 强调色按「面」使用 | 标题栏 40px 全宽 primary-container（#5C6BC0）；选中行 secondary-container×0.5；启动按钮 200×55 primary-container | 强调色面积预算 ≤3%（`tokens.css:L92-99`），几乎只剩主按钮/选中条 | HMCL 有「大面积同色面」提供色温，我们没有 |
| 语义色只做状态 | error/error-container、tertiary、secondary-container；不参与装饰（`root.css` 全量引用） | 我们已做到（world 规则） | 一致，保持 |

**建议的深色目标值**（相对现有 Fluent 令牌只改数值，不改结构）：

| 令牌 | 现在 | 建议 | 计算对比度（对 canvas #12141A） |
|---|---|---|---|
| `--ds-canvas` | #141414 | **#12141A** | — |
| `--ds-layer-1` | #1F1F1F | **#1B1D24** | 1.09:1（surface 分离，靠阴影/边线辅助） |
| `--ds-layer-2` | #292929 | **#23252D** | — |
| `--ds-layer-3` | #333333 | **#2B2E37** | — |
| `--ds-layer-hover` | #3D3D3D | **#353944** | — |
| `--ds-border` | #3D3D3D | **#3A3E4A** | 1.73:1（分界线可辨，不刺） |
| `--ds-border-strong` | #525252 | **#4E5361** | 2.40:1 |
| `--ds-text` | #FFFFFF | **#F2F1F7** | 16.39:1 |
| `--ds-text-secondary` | #D6D6D6 | **#D3D1DC** | 11.16:1（layer-1 上） |
| `--ds-text-muted` | #ADADAD | **#B4B2BF** | 8.06:1（layer-1）/ 6.50:1（layer-3） |

> 全部满足既有断言（正文 ≥4.5、大字 ≥3、边框 ≥1.2）；主要文字对比从现在的 18:1 降到 15–16:1，muted 反而提亮到 8:1（更易读而不是更暗）。

### 1.4 HMCL 颜色在组件上的分配（照此可以复制「层次感」而不是照抄颜色）

| 层 | HMCL 用法 | 证据 |
|---|---|---|
| 窗口底 | `surface` / 半透明 `content-background` 让壁纸透出 | `root.css:L1835-1841`；`MainWindowPane` 背景绑定 `ColorRole.SURFACE_CONTAINER` |
| 标题栏 | `primary-container`（opaque）或 `surface-transparent-50`（透明标题栏主题） | `root.css:L692-699` |
| 卡片 | `surface-container-low` @80% + 阴影 depth-1，**无边框** | `root.css:L1088-1094` |
| 输入 | `surface-container-highest` + 无描边（focus 才显示 primary 下划线） | `root.css:L967-978` |
| 弹层 | `surface-container` / `surface-container-high` + depth-2/3 | `root.css:L632-635, L536-541, L1064-1078` |
| 选中行 | `secondary-container`（50% 透明度叠加） | `AdvancedListItemSkin.java:L25`；`root.css:L187-198` |
| 分隔 | `outline-variant` 1px，只出现在列表行底部 | `root.css:L1116-1119` |

---

## 2. 字号 / 字重 / 行高

HMCL 基础字号 = **12px**（`FontManager.DEFAULT_FONT_SIZE = 12.0f`，`HMCL/src/main/java/org/jackhuang/hmcl/setting/FontManager.java:L37`；与 JavaFX Modena 默认 12px 一致）。CSS 中的显式阶梯：

| 用途 | HMCL 字号 | 证据 | 我们对应 | 我们当前值 |
|---|---|---|---|---|
| 页面标题（标题栏内） | **14** | `.jfx-decorator-title`，`root.css:L1826-1828`；`MainWindowPane` 标题 Label | `--ds-text-20`/h1 | **24**（layout.css:L631-640） |
| 对话框大标题 | 20 | `.jfx-layout-heading`，`root.css:L543-548` | dialog-title | 16 |
| 对话框正文 | 12（继承 base；对话框内按钮 14） | `root.css:L550-557, L886-899` | dialog-body | 13 |
| **列表标题（两行项）** | **15** | `.two-line-list-item > .title`，`root.css:L302-306` | 列表标题 | **13**（pages-home.css:L561-570 等） |
| 列表副标题 | 12 | `.two-line-list-item > .subtitle`，`root.css:L312-316` | 列表副标题 | 12 |
| 侧栏/高级列表项标题 | 13 | `.advanced-list-item … > .title`，`root.css:L175-179` | 侧栏导航 | 13 |
| 侧栏/高级列表项副标题 | **10** | `root.css:L181-185` | 侧栏副标题 | 11 |
| 分类标题 | 12（全大写） | `.class-title`，`root.css:L232-244`；`RootPage.java:L139-151` | 无分类标题 | — |
| Tab 标签（JFX TabPane） | 16，padding 10 17 | `root.css:L512-522` | 页内 tab | 13/36 高 |
| Tag / 徽标 | 11，圆角 999，padding 0 5 | `root.css:L322-330` | chip | 11 |
| 设置行标题 | 13（large-title 15） | `.line-component` + `.title-label`；`LineComponent.java:L33-39`；`root.css:L2033-2035` | setting-label | 12 |
| 设置行副标题 | 12 | `root.css:L2025-2027` | setting-desc | 12 |
| 主页启动按钮主/副 | 16 / 12 | `MainPage.java:L218-221` | 启动按钮 14 | 14 |
| 空态文字 | **20**（居中） | `.notice-pane > .label`，`root.css:L225-230` | empty-title | 14 |
| 等宽/数值 | 无独立等宽字体，也无 `tabular-nums`（JavaFX 无此能力）；日期/版本用普通字体 | — | `.tabular` / mono | 13（我们已做等宽，属超出 HMCL 的正确改进） |

**层级关系**：HMCL 用 3 个字号就区分了列表的「主/次/标」（15 / 12 / 11），正文 12–13。我们在列表里是 13 / 12 / 11（主次 1.08 倍），在页面里又用 24 / 16 / 13（主次 1.84 倍），于是「页面很重、行内很平」。

**建议阶梯（7 档）**：`11 / 12 / 13 / 14 / 15 / 16 / 20`
- 页面标题 20/600（进入标题栏后 14 也可以）
- 区块标题 16/600；卡片标题 14/600；**列表标题 15/500**；正文 13/400；辅助 12/400；微标 11/500
- 删除 24/26 在页面内的使用；11 只用于短标签/状态/等宽读数（当前 11px 用了 76 处，见分析报告 C2）

---

## 3. 间距 / 尺寸 / 密度

### 3.1 页面与容器

| 项 | HMCL 值 | 证据 | 我们当前 | 我们证据 |
|---|---|---|---|---|
| 页面内容 padding | **20**（主页）/ **16**（安装页）/ **10**（列表页内容 margin、设置页） | `MainPage.java:L116`；`AbstractInstallersPage.java:L124`；`ListPaneBase.java`（`StackPane.setMargin(content, new Insets(10))`）；`SettingsPage.java:L74-76` | **24** | `tokens.css:L162`（`--ds-page-gutter: --ds-space-6`） |
| 页面区块间距 | **10–16**（设置 VBox spacing 10；FlowPane 16；card-list 10） | `SettingsPage.java:L74`；`AbstractInstallersPage.java:L156`；`root.css:L1111-1114` | **24** | `tokens.css:L164`（`--ds-section-gap`）、`layout.css:L672-677` |
| 卡片内距 | **8** | `root.css:L1088-1094`（`.card` padding 8）；`L1111-1114`（card-list padding 10） | **16** | `tokens.css:L166`（`--ds-card-pad`） |
| 卡片间距 | 16（卡片网格）；同一分组内用 0 间距 + 1px 分隔线 | `AbstractInstallersPage.java:L156`；`root.css:L1165-1171` | 16（卡片）/ 24（区块） | `tokens.css:L165` |
| 主内容最大宽 | 无（内容铺满窗口） | `DecoratorAnimatedPage.java` 内容区直接替换页面 | **1120px 居中** | `tokens.css:L167`、`layout.css:L605-613` |
| 侧栏宽 | **200** | `DecoratorAnimatedPage.java:L28`（`FXUtils.setLimitWidth(left, 200)`） | **216** | `tokens.css:L169` |
| 标题栏高 | **40** | `root.css:L679-685`（`.jfx-tool-bar` 40） | 40 | 一致 |
| 最小窗口 | **800 × 490**（内容宽 ≥800，高 450+40） | `Decorator.java:L85-88` | 960 × 620 | `ui/src-tauri/tauri.conf.json` |

### 3.2 行与控件

| 项 | HMCL 值 | 证据 | 我们当前 | 我们证据 |
|---|---|---|---|---|
| 列表行高（版本/实例） | **≈51–55**（title 15 + subtitle 12 + padding 8–10） | `VersionsPage.java:L176`（padding 10 16）；`GameListCell.java:L63`（padding 8 8 8 0） | 主页 40 / 实例页 56 / 版本表 40 | `pages-home.css:L281-298`、`L1407-1416`；`pages-library.css:L168-174` |
| 行内 padding | `10 16`（版本行）/ `8 8 8 0`（实例行） | 同上 | `8 12` / `0 12` | 同上 |
| 设置行高 | **48**（`MIN_HEIGHT`） | `LineComponent.java:L33` | **40** | `tokens.css:L177` |
| 侧栏/高级列表项 | padding `10 16`（≈39–44 高） | `root.css:L170-173` | 高 36 | `tokens.css:L178` |
| 行前图标 | **32**（实例/版本/账户） | `GameListCell.java`（`new ImageContainer(32)`）；`AdvancedListItem.java:L34`（`LEFT_GRAPHIC_SIZE = 32`） | 主页 20 / 实例页 32 | `Home.tsx`、`Instances.tsx:L950` |
| 导航/工具图标 | **20**（侧栏、工具栏）；动作按钮默认 24（`createIcon()` 自然尺寸），少数 14 | `AdvancedListItem.java:L36`；`ListPaneBase.java`（toolbar 20）；`AdvancedListItem.java`（right action 14） | 14/16/20/24 四档混用 | `ui/src/icons.tsx:L75` |
| 按钮高度 | 安装主按钮 **40**；工具栏按钮 37；圆形小按钮 30；窗口按钮 40 | `AbstractInstallersPage.java:L169-171`；`root.css:L766-777, L1367-1379, L706-714` | 28/32/36 三档（组件）+ 页面内散落 24/28/40 | `tokens.css:L173-175` |
| 输入框 | padding 8；下拉 padding 4 | `root.css:L967-978, L1592-1598` | 32 高 | `tokens.css:L174` |
| 启动按钮 | **200 × 55**（容器 230 × 57，右侧箭头 27 × 55） | `root.css:L431-468` | 首页主按钮 200 min-width、36 高（`is-large`） | `pages-home.css:L1994-2001` |
| 安装卡片 | **180 × 126**（高 = 0.7 × 宽），网格间距 16 | `root.css:L398-423`；`InstallerItem.java:L255-260`；`AbstractInstallersPage.java:L156` | 无卡片式选项（加载器为 40 高纵向行） | `pages-library.css:L839-930` |

### 3.3 间距节奏总结

- HMCL 实际使用的数字：**4 / 5 / 6 / 8 / 10 / 12 / 16 / 20 / 24**，高频是 **10 / 16**（行内距、卡片、分组），页面级 10–20。**不是 8 的倍数网格**，是 Material 的 4 基数 + 10/16 节奏。
- 我们：4 / 8 / 12 / 16 / 20 / 24 / 32 / 40 / 56，高频是 **12 / 16 / 24**，页面级 24。整体比 HMCL 大 1.5–2.4 倍。
- **结论**：不需要改间距基数（4 仍然正确），只需要把「页面级」从 24 收到 16、卡片内距 16→12、区块 24→16、行高 40→48；把「一致性」从「每页各写各的」改成「行/卡片/分组三套固定值」。

---

## 4. 圆角 / 边框 / 阴影

| 元素 | HMCL | 证据 | 我们 | 建议 |
|---|---|---|---|---|
| 卡片 | **radius 4**，无边框，`surface-container-low` @80% + depth-1 阴影 | `root.css:L1088-1094` | radius 8 + 1px 边框 + 零阴影 | 保持 Fluent 8 圆角，但**去掉 1px 边框**、改用 `--ds-elevation-1`（或 layer 差 + 0.5px 分隔）；卡片内距 16→12 |
| 对话框 | radius 4，padding `24 24 16 24` | `root.css:L536-541` | radius 8，480 宽，Acrylic | 维持 Fluent（8），不改 |
| 弹层/菜单 | radius 4 | `root.css:L632-635` | radius 8 + Acrylic | 维持 |
| 输入/按钮 | radius 4–5 | `root.css:L901-907`（5）、`L967-978` | radius 4 | 一致 |
| 表格/TreeView | radius 6 | `root.css:L1726-1733, L1776-1782` | 无表格容器 | — |
| Tag | radius **999**，padding `0 5`，字号 11 | `root.css:L322-330` | chip radius 4（`--ds-radius-sm`） | 保持我们的方形 chip（品牌语言），不要改药丸 |
| 圆形按钮 | 50% | `root.css:L1367-1379` | 无 | — |
| 阴影 | 5 级 depth：d1 `gaussian 10 / 26% / offset(-1,2)`；d2 `15 / 16% / (0,4)`；d3 `20 / 19% / (0,6)`；d4 `25 / 25% / (0,8)`；d5 `30 / 30% / (0,10)` | `root.css:L1060-1082` | e1 `0 1px 2px 28%`；e2 `0 4px 12px 32%`；e3 `0 16px 40px 45%` | 数值已接近；关键差异是**用在哪**：HMCL 卡片 d1，我们卡片 0 |
| 边框密度 | `root.css` 中 border 声明 40 条 / 2226 行（1.8%） | 统计 | 我们 8 个 CSS 共 416 条 / 9733 行（4.3%） | 目标：border 声明减半，只保留「列表分隔 + 控件框」 |

---

## 5. 动效

| 类别 | HMCL | 证据 | 我们 | 建议 |
|---|---|---|---|---|
| 时长令牌 | 50 / 100 / 150 / 200 / 250 / 300 / ... / 1000ms（M3 全套） | `ui/animation/Motion.java`（SHORT1–4 / MEDIUM1–4 / LONG1–4） | 100 / 150 / 200 / 250 | 一致范围，无需改 |
| 页面切换 | **200ms**，`Motion.EASE = cubic-bezier(0.25, 0.1, 0.25, 1)`；方向性平移（NEXT/PREVIOUS 左右 ±容器宽）+ FADE | `TransitionPane.java`（`DEFAULT_DURATION = Motion.SHORT4`、`DEFAULT_INTERPOLATOR = Motion.EASE`）；`ContainerAnimations.java:L69-120` | 已有 PageTransition，需核对时长 | 200ms / ease；位移 ≤16px（HMCL 是全宽滑动，我们不要抄） |
| 选中态 | 200ms `LINEAR` 淡入（selectionBackground） | `AdvancedListItemSkin.java:L88-97` | 150–200ms | 一致 |
| Tab 指示线 | 240ms `EASE_BOTH` | `TabHeader.java`（`Duration.seconds(0.24)`） | 页签 2px 下划线 CSS transition 150ms | 150ms 足够 |
| 窗口 | 打开 600ms（opacity 0→1、scale 0.8→1）；关闭 200ms；最小化 200ms（translateY 200、scale 0.4） | `Decorator.java:L970-1048` | 无窗口动画 | 不要抄 0.8 缩放（游戏启动器不需要），最多 fade 150ms |
| hover | 100–150ms 颜色/透明度 | `root.css` 的 rippler/背景过渡 | 150ms | 一致 |
| 全站 reduce motion | HMCL 有「动画」设置项 | `AnimationUtils`；`PersonalizationPage` | 已有 `--ds-motion` + `prefers-reduced-motion` | 保持 |

---

## 6. 组件规格速查（HMCL → 可直接实现的规格）

### 6.1 两行列表行（HMCL 全站复用的核心行）

```
图标 32（真实物品图标，or 加载器 logo，or 用户图）
标题 15 / 常规字重 / on-surface
副标题 12 / on-surface-variant
Tag 11 / secondary-container 底 / 999 圆角（可选，标题后）
右侧动作组：图标按钮 20–24，间距 8，外边距 16
行 padding 10 16（版本类）/ 8 8 8 0（实例类）
行间 1px outline-variant 分隔（.md-list-cell）
hover：ripple + 底色（无整行描边）
选中：整行 secondary-container（50%）+ 标题加粗（实例管理页）
证据：root.css:L302-320, L1116-1119；GameListCell.java；VersionsPage.java:L144-178
```

### 6.2 高级列表项（侧栏导航项）

```
padding 10 16；图标 20（margin 0 6）；标题 13；副标题 10
选中：整行 secondary-container（50%）+ 标题加粗 + 图标换 on-secondary-container
右侧动作：14px 图标
证据：root.css:L170-198；AdvancedListItem.java:L32-38；AdvancedListItemSkin.java:L25
```

### 6.3 可选卡片（安装器 CARD 形态）

```
尺寸 180 × 126（高 = 宽 × 0.7）
底色 surface-container-low @80%；radius 4；阴影 depth-1；无边框
内容：32 图标居中 → 名称（默认 12/13）→ 状态文字（"已安装 x" / "未安装" / "与 Forge 不兼容"）
网格 FlowPane 间距 16；卡片数 ≤8 时不出滚动条
点击卡片 = 选择，进入版本页；页面底部只有一个「安装」100×40 主按钮
证据：root.css:L398-423；InstallerItem.java:L255-330；AbstractInstallersPage.java:L114-179
```

### 6.4 设置行

```
行高 48；padding 10 16
标题 13（large 15）；副标题 12 / on-surface-variant（可选，用于解释后果）
右侧控件：与文字间距 12
行间 1px outline-variant；分组外框 radius 4 + depth-1
分组标题：12 / 全大写 / 上方留 8
证据：LineComponent.java:L33-39；root.css:L1165-1214, L2021-2027；ComponentList.createComponentListTitle
```

### 6.5 对话框

```
radius 4；padding 24 24 16 24
标题 20 / BOLD；正文宽 400 / 12–14px
按钮区右对齐，上间距 10；主按钮填 primary，次按钮 text/on-surface-variant
遮罩：JFXDialog 默认 scrim（黑色半透明）
证据：root.css:L536-578
```

### 6.6 空态 / 加载 / 失败

```
空态：居中 Label 20px（可换行），无插画；失败提示本身可点击重试（SpinnerPane.onFailedAction）
加载：JFXSpinner r=9 / 3px 描边；内容 / 加载 / 失败是同一区域的三态切换（不是三块同时出现）
证据：root.css:L225-230, L1565-1584；ListPaneBase.java；SpinnerPane.java
```

---

## 7. HMCL → Dendrite 令牌映射表（建议直接照此改）

> 只改数值/用法，不动我们的 Fluent 结构与命名；`保持` = 当前值已合理。

| Dendrite 令牌/规格 | 当前值 | 目标值 | HMCL 依据 |
|---|---|---|---|
| `--ds-canvas` | #141414 | **#12141A** | dark surface #121318（同色相更深） |
| `--ds-layer-1` | #1F1F1F | **#1B1D24** | container-low #1B1B21 |
| `--ds-layer-2` | #292929 | **#23252D** | container #1F1F25 |
| `--ds-layer-3` | #333333 | **#2B2E37** | highest #34343A 的下一档 |
| `--ds-layer-hover` | #3D3D3D | **#353944** | — |
| `--ds-border` | #3D3D3D | **#3A3E4A** | outline-variant #454651 |
| `--ds-border-strong` | #525252 | **#4E5361** | outline #8F909D 的 Fluent 化 |
| `--ds-text` | #FFFFFF | **#F2F1F7** | on-surface #E3E1E9 |
| `--ds-text-secondary` | #D6D6D6 | **#D3D1DC** | on-surface-variant #C6C5D3 |
| `--ds-text-muted` | #ADADAD | **#B4B2BF** | （HMCL 无更暗辅助层） |
| `--ds-accent` 家族 | Fluent 蓝 | 保持 | HMCL 用 Monet 靛蓝，我们保留 Fluent 蓝（品牌） |
| `--ds-radius-card` | 8 | 保持 8（Fluent）；卡片内距降 | HMCL 4（不照抄） |
| `--ds-radius-control` | 4 | 保持 | HMCL 4/5 |
| `--ds-card-pad` | 16 | **12** | `.card` 8 |
| `--ds-card-gap` | 16 | **12** | FlowPane 16（同档略收） |
| `--ds-page-gutter` | 24 | **16** | 页面 10–20 |
| `--ds-page-head-gap` | 24 | **12** | 无页面标题 |
| `--ds-section-gap` | 24 | **16** | 10–16 |
| `--ds-row-height` | 40 | **48** | 48–55 |
| `--ds-setting-row-height` | 40 | **48** | 48 |
| `--ds-nav-row-height` | 36 | **40** | ≈39–44 |
| `--ds-sidebar-width` | 216 | **200** | 200 |
| 列表标题字号 | 13 | **15**（新增 `--ds-text-15`） | 两行项 15 |
| 页面 h1 | 24 | **20**（或移入标题栏 14） | 标题栏 14 / 对话框 20 |
| 列表图标 | 20（主页） | **32**（实例/版本）；主页卡片 40/64 | `LEFT_GRAPHIC_SIZE=32` |
| 行内动作图标 | 14/16 | **16–20** | 默认 24 / 小动作 14 |
| 卡片边框 | 1px | **无边框**（有壁纸时叠加 e1；无壁纸时用 layer 差 + 0.5px 分隔） | `.card` 无 border |
| 区块/工具栏下边框 | 1px | **只保留列表分隔与输入框** | 边框总量减半 |

---

## 8. 不要照抄的 HMCL 数值（先说清楚，避免落地走偏）

1. **radius 4 全套**：HMCL 是 JavaFX/Material 2019 语汇（4px 卡片、999px Tag、50% 圆按钮）。我们的世界是 Fluent 2，卡片 8 / 控件 4 是正确语言；只借「卡片无边框 + 小内距 + 小阴影」。
2. **标题栏整条 primary-container（#5C6BC0）**：大面积靛蓝在 JavaFX 里成立，在我们的 Fluent/Acrylic 世界会破坏「石墨仪器」的中性；建议用选中行 accent-soft + 2px 左条表达强调，而不是染整条标题栏。
3. **Material 50+ 色角色**：HMCL 有 `ColorRole.ALL` 全套（primary/on-primary/primary-container/…/inverse-*）。我们只保留 14 个语义色，不要扩成色板。
4. **10px 副标题**：中文在 10px 下会糊（HMCL 是拉丁字体场景）；我们最低 11，且只给短标签。
5. **8px 卡片内距 + 4px 圆角 + 80% 半透明**：中文两行列表在 8px 内距下会顶到边缘；我们取 12。
6. **窗口开启动画 scale 0.8 / 600ms**：游戏启动器每天开十次，太慢；我们保持 150–200ms fade。
7. **两级各 200px 固定侧栏**：HMCL 在 1080 窗口下内容只剩 680；我们的 216 单栏 + 页内页签更适合 960–1080。要学的是「二级入口常驻可见」，不是「两个 200 栏」。
8. **全宽滑动页面转场**：HMCL 的 NEXT/PREVIOUS 是全宽滑动；我们内容宽、页面多，滑动会晕；用 8–16px 位移 + fade。

---

*数据来源：`hmcl_reference/HMCL/src/main/resources/assets/css/{blue,brightness-dark,font,root}.css`、`hmcl_reference/HMCL/src/main/java/org/jackhuang/hmcl/ui/**`、MonetFX 0.4.0 复算结果、`ui/src/styles/**`、`ui/src-tauri/tauri.conf.json`。*
