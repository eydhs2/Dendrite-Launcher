---
name: Dendrite Launcher
description: 石墨仪器 —— 一间安静的仪器舱，一根青绿的读数指针，等宽的数字，1px 的刻线。
colors:
  canvas: "#0b0d0f"
  surface-1: "#121518"
  surface-2: "#171b1f"
  surface-3: "#1e2328"
  border: "#242a30"
  border-strong: "#2e353c"
  text-primary: "#e7ebef"
  text-secondary: "#a2abb4"
  text-muted: "#78828c"
  accent: "#4fdcc0"
  accent-hover: "#63f2d2"
  accent-solid: "#4fdcc0"
  on-accent: "#05221a"
  success: "#58c98a"
  warning: "#d9a441"
  danger: "#e0605c"
  brand-grass: "#63b33e"
  brand-grass-top: "#77c94a"
  brand-ink: "#12301f"
typography:
  page-title:
    fontFamily: '"Segoe UI Variable Text", "Segoe UI", "Inter", system-ui, sans-serif'
    fontSize: "26px"
    fontWeight: 600
    lineHeight: 1.25
    letterSpacing: "-0.01em"
  section-title:
    fontFamily: '"Segoe UI Variable Text", "Segoe UI", "Inter", system-ui, sans-serif'
    fontSize: "16px"
    fontWeight: 600
    lineHeight: 1.25
  card-title:
    fontFamily: '"Segoe UI Variable Text", "Segoe UI", "Inter", system-ui, sans-serif'
    fontSize: "13px"
    fontWeight: 600
    lineHeight: 1.3
  body:
    fontFamily: '"Segoe UI Variable Text", "Segoe UI", "Inter", system-ui, sans-serif'
    fontSize: "13px"
    fontWeight: 400
    lineHeight: 1.5
  label:
    fontFamily: '"Segoe UI Variable Text", "Segoe UI", "Inter", system-ui, sans-serif'
    fontSize: "12px"
    fontWeight: 500
    lineHeight: 1.4
  micro:
    fontFamily: '"Segoe UI Variable Text", "Segoe UI", "Inter", system-ui, sans-serif'
    fontSize: "11px"
    fontWeight: 400
    lineHeight: 1.4
  numeric:
    fontFamily: '"Cascadia Mono", "JetBrains Mono", Consolas, monospace'
    fontSize: "12px"
    fontWeight: 400
    lineHeight: 1.4
    fontFeature: "tnum"
rounded:
  sm: "4px"
  control: "6px"
  card: "8px"
  overlay: "10px"
spacing:
  space-1: "4px"
  space-2: "8px"
  space-3: "12px"
  space-4: "16px"
  space-5: "20px"
  space-6: "24px"
  space-7: "32px"
  space-8: "40px"
  space-9: "56px"
components:
  card:
    backgroundColor: "{colors.surface-1}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.card}"
    padding: "16px"
  button-primary:
    backgroundColor: "{colors.accent-solid}"
    textColor: "{colors.on-accent}"
    rounded: "{rounded.control}"
    height: "32px"
    padding: "0 16px"
    typography: "{typography.card-title}"
  button-primary-hover:
    backgroundColor: "{colors.accent-hover}"
  button-secondary:
    backgroundColor: "{colors.surface-1}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.control}"
    height: "32px"
    padding: "0 16px"
  input:
    backgroundColor: "{colors.surface-2}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.control}"
    height: "32px"
    padding: "0 12px"
  list-row:
    backgroundColor: "{colors.surface-1}"
    textColor: "{colors.text-primary}"
    height: "40px"
    padding: "8px 12px"
  dialog:
    backgroundColor: "{colors.surface-2}"
    textColor: "{colors.text-primary}"
    rounded: "{rounded.overlay}"
    padding: "20px"
    width: "480px"
  badge:
    backgroundColor: "{colors.surface-2}"
    textColor: "{colors.text-secondary}"
    rounded: "{rounded.sm}"
    typography: "{typography.micro}"
  progress:
    backgroundColor: "{colors.surface-3}"
    textColor: "{colors.accent}"
    height: "4px"
---

# Design System: Dendrite Launcher

## Overview

**Creative North Star: "石墨仪器 / Graphite Instrument"**

把启动器做成一间**安静的仪器舱**：石墨色的分层台面、一根青绿色的读数指针、等宽的数字、1px 的刻线。没有一处在抢注意力，但每一处都对得齐。界面模式是 Impeccable 的 **Operate**：用户来这里完成任务（启动、安装、排障、改设置），不是来被取悦；扫读性、一致性、原生预期优先，品牌只活在细节里。

这个世界的审美来自**仪器面板与优秀桌面工具的克制**（Linear / Raycast 的深色工具栏与列表密度、Blender / Houdini 属性面板的"标签 + 值 + 分隔线"、仪器刻度），不来自营销页。Minecraft 的身份只允许通过**颜色与几何**进入（石头的冷灰、草方块的青绿、钻石的青），并通过"版本—加载器—实例—账户"的信息结构表达；禁止把界面做成 HUD，禁止官方美术铺满。

设计意图可以用一句话验收：**用户不需要读完全屏文字，就能从表面层級、字号层级和那 3% 的青绿读出"现在是什么、下一步点哪"。**

**Key Characteristics:**

- 一个画布 + 三级表面 + 1px 刻线的**分层**，而不是阴影堆叠。
- **只有一根强调色**（钻石青）：可操作 / 当前 / 有信号；全屏面积 ≤ 3%。
- **零阴影**：卡片、面板、按钮、列表一律平面；只有浮层（对话框/抽屉/菜单/提示）允许一层 12/32 扩散的软阴影。
- 字号只有 **7 级**（11/12/13/14/16/20/26），字重只有 **400/500/600**；层级靠尺寸 + 颜色 + 间距，不靠加粗。
- 数字一律**等宽**（版本号、大小、速度、ETA、退出码、内存）。
- 间距基数 **4**，只有 9 级；圆角只有 **4 级**（4/6/8/10），无药丸按钮、无 12px 以上圆角。
- 动效只动 opacity / transform（≤4px）/ background / border-color，时长 **120/160/180ms**；无入场动画、无逐项 stagger、无无限循环（骨架脉冲除外）。
- 图标统一 24 网格 / **1.5 描边** / currentColor；只有 14/16/20/24 四种尺寸。
- **品牌绿 ≠ 交互青**：草方块绿只属于图标本体，钻石青只属于交互信号，二者不并排出现。

## Colors

**调色板性格：一种"冷的石墨"——近黑带一点蓝灰，所有表面靠明度台阶区分；唯一的彩度给信号青。**

令牌唯一真相在 [`ui/src/styles/tokens.css`](ui/src/styles/tokens.css)，本节是它的语义说明；**值以 tokens.css 与本文 frontmatter 为准，其余文档不得另立一套**。

### Primary

- **树突青 / Signal Teal**（深色 `#4FDCC0`，hover `#63F2D2`，on-accent `#05221A`）：唯一强调色。它代表"可操作 / 当前 / 有信号"：主按钮底、当前导航项、焦点环、进度条填充、选中条、链接。浅色主题下它压暗为 `#0E8F6C`（指示条/进度条）与 `#0B7A5C`（文字/填充面，白字 5.3:1）。
- **Soft Signal**（`color-mix(in oklab, accent 12%, transparent)`）：accent 的极淡底，只用于选中行/徽标的底，不做大面积背景。

### Semantic

- **Success Moss**（`#58C98A`）：运行中 / 完成 / 就绪。
- **Warning Amber**（`#D9A441`）：需要注意但可继续（镜像失败回退、Java 版本偏低）。
- **Danger Clay**（`#E0605C`）：失败 / 不可逆操作 / 崩溃结论。浅色主题下三者按同色相压暗（OKLab 向墨色混 45%），对白底 6.2–8.5:1。
- 语义色**只表达状态**，绝不做装饰性配色；一个界面里出现 4 种以上语义色时，必须检查是不是把状态当成了配色。

### Neutral

- **Canvas**（深 `#0B0D0F` / 浅 `#F6F7F9`）：页面底，最暗（深色）/ 最浅（浅色）的一层。
- **Surface 1**（`#121518` / `#FFFFFF`）：卡片、面板、侧栏、标题栏。
- **Surface 2**（`#171B1F` / `#FBFCFD`）：悬停面、次级面板、输入框底、对话框面、提示条底。
- **Surface 3**（`#1E2328` / `#F1F3F6`）：按下/选中面、进度条槽、弱化底。
- **Border / Border Strong**（`#242A30` / `#2E353C`；浅色 `#E2E6EB` / `#CDD3DA`）：1px 刻线。`border-soft` 是它 62% 的透明版，只用于卡片内部分隔线。
- **Text Primary**（`#E7EBEF`）：正文与标题。
- **Text Secondary**（`#A2ABB4`）：列表副行、说明性正文、图标默认色。
- **Text Muted**（`#78828C`）：单位、角标、时间戳、表单帮助文字等辅助信息（深色对 canvas 4.98:1、对 surface-1 4.69:1，已满足 ≥4.5:1，不再限制字号）。

### Brand

- **Grass Green**（`#63B33E`，顶面 `#77C94A`）与 **Slate Ink**（`#12301F`）：品牌标记本体（ψ 形树突 + 方块），只用于应用图标、标题栏 `brand-mark`、关于页大图、空态大图。**永远不做按钮、进度条、选中态或链接色**；品牌标记周围不加 accent 底色。

### Named Rules

**The One Signal Rule.** 全站只有一个强调色。它在任何一屏的着色面积 ≤ 3%（主操作、当前项、焦点环、进度、选中条）。第二根彩色出现即视为缺陷——需要区分时用尺寸、字重、语义色或表面层级，不新增 hue。

**The Brand-is-Object Rule.** 草方块绿是"物品的颜色"（图标），钻石青是"信号的颜色"（交互）。二者不并排、不互换；把品牌标记染成青绿、或用草绿做按钮，都是错误。

**The Surface Ladder Rule.** 深色下表面必须**逐级变亮**：canvas `#0B0D0F` < surface-1 `#121518` < surface-2 `#171B1F` < surface-3 `#1E2328`。浅色相反：canvas 最暗，surface-1 最亮。卡片与页面同色、或卡片比页面更暗，都是 P0 级错误。

**The Measured Contrast Rule.** 正文 ≥ 4.5:1、大字 ≥ 3:1、边框对底 ≥ 1.2:1（世界色值下实测：正文 16.25:1、次文字 8.36:1、muted 4.98:1（对 canvas）/ 4.69:1（对卡片）、border 对卡片 1.26:1、border-strong 1.48:1）。**已知偏差**：WORLD-BRIEF 的 `#242A30` 刻线对 `surface-1` 实测 1.26:1，低于其"≥1.6:1"的期望——实现取固定世界色值，若需要更明显的边界用 `border-strong`。muted 已抬到 `#78828C` 满足 4.5:1，任何字号都可承载辅助信息；但 `surface-2` / `surface-3` 上的 muted 实测 4.43 / 4.05，**不承载正文**。

## Typography

**Display / Body Font:** `"Segoe UI Variable Text", "Segoe UI", "Inter", system-ui, sans-serif`（Windows 优先，中文回落 `Microsoft YaHei UI`）
**Mono Font:** `"Cascadia Mono", "JetBrains Mono", Consolas, monospace`

**Character:** 单一无衬线家族承担全部阅读层级，靠**尺寸 + 颜色 + 间距**建立秩序；等宽字体只用于数字、路径、版本号、代码与日志。系统字体不是妥协：这是 Windows 桌面工具，原生字形 = 原生预期；因此不允许引入 Web 字体（首屏闪烁 + 体积），也不允许用像素字体排正文。

### Hierarchy

字号只有 7 个允许值，出现第 8 个即视为缺陷：

| 角色 | 字号 / 字重 / 行高 | 用途 | 令牌 |
| --- | --- | --- | --- |
| 页面标题 | 26 / 600 / 1.25 / -0.01em | 每页唯一一个 `h1`（PageShell） | `--ds-text-26` |
| 页内大标题 | 20 / 600 / 1.25 | 少用：空态大图旁、关于页品牌区 | `--ds-text-20` |
| 区块标题 | 16 / 600 / 1.25 | 页面区块 `h2`（SectionHeader）、对话框标题 | `--ds-text-16` |
| 按钮文字 | 14 / 500 / 1 | 按钮标签（主/次/文本按钮统一） | `--ds-text-14` |
| 卡片标题 | 13 / 600 / 1.3 | 卡片标题、列表主行 | `--ds-text-13` |
| 正文默认 | 13 / 400 / 1.5 | 正文、列表主行、表单值 | `--ds-text-13` |
| 辅助说明 | 12 / 400 / 1.5 | 表单帮助、列表副行、"单位"说明 | `--ds-text-12` |
| 极次要标注 | 11 / 400 / 1.4 | 角标、chip/badge、mono 计数 | `--ds-text-11` |

- **数字一律等宽**：`font-variant-numeric: tabular-nums`（类 `.tabular` / `.num`）。版本号、文件大小、速度、ETA、内存、退出码、PID 全部适用；否则数字跳动会像界面在抖。
- 等宽文本（路径、日志、UUID）用 mono 栈 + `.selectable`（可选中复制）+ `overflow-wrap: anywhere`（长路径允许断词，不要整块溢出）。
- 行宽：正文 ≤ 72ch；说明性段落 ≤ 52ch；条款文档按阅读排版（行高放宽），但仍在 PageShell 内。

### Named Rules

**The No-Bold-Scaffolding Rule.** 只用 400 / 500 / 600。**700 是禁止的**。层级不允许靠加粗硬撑：先改字号，再改颜色（primary > secondary > muted），最后才用 500/600；一个区块里同时出现 3 个 600 的字号，说明层级没设计。

**The Seven Steps Rule.** 字号集合是封闭的：`11 / 12 / 13 / 14 / 16 / 20 / 26`。需要更大就用 26 + 布局；需要更小就合并到 11。禁止 10、18、22、24、28、30、32。

## Layout

**窗口骨架（所有页面统一）：**

```
┌ 标题栏 40（可拖拽，surface-1 + 底部 1px border）──────────────┐
├ 侧栏 216 ┬ 内容区（唯一滚动区）─────────────────────────────┤
│ 品牌标记 │ PageShell:                                        │
│ 导航 36  │   h1 26/600 + 副标题 12/muted（≤1 行）            │
│ 36 高行  │   右侧操作区（主操作最多 1 个）                    │
│         │   ────────────────────────────────                │
│         │   内容 max-width 1120，页面外边距 24                │
└─────────┴──────────────────────────────────────────────────┘
```

- 标题栏 `40`（`--ds-titlebar-height`）：左侧品牌标记（18–26px 内联 SVG，不加 accent 底色）+ 应用名；中间账户胶囊；右侧 Core 状态胶囊 + 窗口控制。拖拽区域 `-webkit-app-region: drag`，交互子元素 `no-drag`。
- 侧栏 `216`（`--ds-sidebar-width`）：分组之间 1px 分隔线 + 12px 间距；分组小标题 11/500/muted（**不大写**）；导航行 36 高、radius 6；选中 = surface-2 底 + 左侧 **2px accent 条**（16px 高，不是整行变色）+ accent 文字。紧凑模式宽 64、只留图标。
- 内容区：`PageShell` 提供 `h1 26/600` + `12/muted` 副标题（单行；muted 对 canvas 4.98:1）+ 右侧操作区 + 内容（`max-width: 1120px`，居中）；页面外边距 24；`h1` 与内容 24；区块之间 32。
- **滚动只发生在内容区**（`.ds-page` / `.page`），标题栏与侧栏固定；页面不得出现横向滚动。
- 最小窗口 960×620：内容区只收边距（页面边距降到 20），不改结构；主操作必须在首屏内可见（不埋在折叠线下）。

**间距刻度（基数 4，9 级，封闭集合）：** `4 / 8 / 12 / 16 / 20 / 24 / 32 / 40 / 56` → `--ds-space-1..9`。禁止 10/14/18/22/28。常用：页面外边距 24；区块间距 32；卡片内 16；卡片间 16；行内元素间 8；图标与文字 8；标签与控件 4。

**控件尺寸（封闭集合）：** 控件高 `28`（sm）/`32`（md）/`36`（lg）；列表行 `40`；导航行 `36`；进度条 `4`；1px 描边。

**页面重写契约（Phase 2 必读）：** 所有一级页面必须使用 `ui/src/design` 的 `PageShell`；禁止页面自己写 `padding`、`h1` 字号、内容最大宽。页面级样式只允许写"内容布局"（栅格、卡片排列、行结构），且只能引用 `--ds-*` 令牌。

| 页面 | 结构要点 |
| --- | --- |
| 主页 | 启动区（当前实例 / 版本 / 加载器 / Java 摘要 + 唯一主操作"启动游戏"）+ 最近实例列表 + 启动失败提示条 + 控制台入口；空态引导"安装第一个版本" |
| 实例管理 | 列表/网格（行 40 或卡片网格）；搜索 + 筛选在 PageShell toolbar；每实例固定槽位：图标 / 名称 / 版本 / 加载器 / 上次游玩 / 状态点；行内动作 28 幽灵按钮 |
| 资源下载 | 视图切换（正式版 / 快照 / 考古）+ 搜索 + 版本表（行 40，等宽版本号/日期/大小）+ 内容浏览（筛选栏 + 卡片网格 + 详情对话框） |
| 安装游戏 | 左：版本列表（可滚动，选中 2px accent 条）；右：配置卡（加载器 / 目标实例 / 内存）+ 底部主操作；进度态 = 4px 进度条 + 等宽百分比 + 剩余时间 + 当前文件 |
| 启动器设置 | 左：分组导航（3 组 5 页签，36 高行）；右：两列设置卡 / 行式设置项（标签 12/500 + 控件 + 帮助 12/muted，行间 1px `border-soft`） |
| 账户 / 崩溃 / 退出排查 / 条款 / 关于 | 一律 PageShell；崩溃结论 = 「一个结论 + 置信度 + 判定路径（等宽 + 细连接线）+ 证据」；退出排查 = 4 项事实 + 结论 + 动作分组（一个首要动作） |

## Elevation & Depth

**平面优先。** 这个系统用**色调分层**表达深度，不用阴影：canvas → surface-1 → surface-2 → surface-3 逐级抬升，配 1px `border` 刻线。卡片、面板、按钮、输入框、列表行、标签**一律零阴影**（`box-shadow: none`）；不允许"描边 + 阴影"同时出现在同一个中性容器上。

只有**浮层**允许一层软阴影：`0 12px 32px rgb(0 0 0 / 0.45)`（浅色 `0 12px 32px rgb(20 24 28 / 0.18)`），用于对话框、抽屉、菜单、toast；遮罩用 `rgb(0 0 0 / 0.55)`（浅色 0.4）。浮层本身必须不透明（`surface-2`），禁止靠半透明面板 + 模糊"冒充"浮层。

### Named Rules

**The Flat-By-Default Rule.** 中性容器在静止状态是平面的；阴影只表示"浮在页面之上"这一种空间关系，不表示"重要/可点/漂亮"。

**The No-Glass Rule.** 不做毛玻璃、不做半透明面板、不做渐变发光；面板色是实色，视觉重点靠 accent 的稀有性，不靠光晕。

## Shapes

**形式语言：仪器面板的直角 + 极轻的圆角。** 只有 4 级圆角（封闭集合）：`4`（小徽标）/`6`（控件、chip、输入、选中行）/`8`（卡片、面板）/`10`（对话框、浮层）。**禁止 12px 以上**；**禁止药丸（999px）用于按钮或标签**（开关轨道与头像等"圆"形控件除外，它们不是按钮/标签）。

- 分割线一律 **1px**（`border` / `border-soft`），不用 2px、不用色块分隔。
- 选中态用 **2px accent 左侧条**（列表行、导航行、版本行），不是整行染色；tip：这是世界规定的"仪器指针"语言，条高短于行高（列表行 20px / 导航行 16px）。
- 提示条（banner）用**左侧 2px 语义色条 + surface-2 底 + radius 6**；禁止整块高饱和红/黄底。
- 进度条 4px 高、radius 2、槽 surface-3、填充 accent。
- 不做装饰性几何：没有大圆、斜切、贴纸、描边插画。

**The One-Line Rule.** 分割只用 1px 刻线。需要更强分隔时加间距或换表面，不加粗线条、不加阴影、不加渐变。

## Components

组件实现分两层：**基础组件**（`ui/src/styles/components.css` + `ui/src/ui.tsx` 的 Button/IconButton/Chip/Badge/TextField/Select/Switch/Slider/Segmented/Tabs/Dialog/ProgressBar/Skeleton/EmptyState）与**页面骨架组件**（`ui/src/design/**`）。页面重构只组合它们，不允许重新定义外观。

### 页面骨架组件（Phase 2 的唯一入口）

从 `ui/src/design` 导入；API 与用法如下（Props 见源码）：

```tsx
import { PageShell, SectionHeader, Card, EmptyState, LoadingState, ErrorState } from "../design";

<PageShell
  title="实例管理"
  subtitle="每个实例是一份独立的版本 + 加载器 + 模组组合。"
  actions={<button className="btn btn-filled">新建实例</button>}
  toolbar={<input className="ui-input" placeholder="搜索实例" />}
>
  <SectionHeader title="全部实例" count="3" actions={<button className="btn btn-text">排序</button>} />
  <div className="ds-grid">{instances.map(i => <Card title={i.name} … />)}</div>
</PageShell>
```

| 组件 | 规格 | 必须 |
| --- | --- | --- |
| `PageShell` | h1 26/600 + 副标题 12/muted（1 行）+ 操作区 + 内容 max 1120/居中；页面外边距 24 | 每页恰好一个 h1；主操作 ≤ 1 |
| `SectionHeader` | 16/600 + 可选 mono 计数 + 12/muted 说明 + 右侧动作 | 不用来当页面标题 |
| `Card` | surface-1 + 1px border + radius 8 + padding 16 + 零阴影；`padding="sm"`=12；`variant="inset"`=surface-2 卡内分组 | 不嵌套卡片 |
| `EmptyState` | 品牌标记 48 + 标题 14/500 + 说明 12/muted + **一个**主操作 | 必须给下一步动作；禁止"暂无数据" |
| `LoadingState` | surface-2→surface-3 脉冲骨架行（1.2s），可选阶段文案 | 不用 spinner（小尺寸 14px 例外） |
| `ErrorState` | 左 2px danger 条 + 标题（什么失败了）+ 说明（为什么/怎么恢复）+ 可选 `detail` 等宽块 + 重试 | 必须给恢复动作 |

### Buttons

- **Shape:** radius 6；高度 32（默认）/28（文本/紧凑）/36（大号场景，少用）；水平内距 16（文本按钮 8）。
- **Primary:** accent-solid 底 + on-accent 字，14/500；hover 用 accent-hover；active 下沉 1px（`translateY(1px)`）。**同区最多一个**（页面操作区已有一个主操作时，其他动作降级为 secondary/text）。
- **Secondary:** 透明底 + 1px border-strong + text；hover surface-2。
- **Text / Ghost:** 无底无边框，accent-text 字；hover surface-2。图标按钮 28×28、radius 6。
- **Danger:** danger 底 + canvas 字（深色 5.56:1 / 浅色 7.96:1）；只用于不可逆动作，且必须配确认对话框。
- **Disabled:** surface-3 底 + text-muted，opacity 1（不要靠透明度装禁用）。
- **Hover/press 只改 background/border/color + 1px 位移**；不做缩放、不做阴影抬升、不做涟漪。

### Inputs / Fields

- **Style:** 高 32、radius 6、surface-2 底、1px `border`、13 正文；placeholder 用 `text-secondary`（≥4.5:1，与 muted 抬色后的可读性一致）。
- **Focus:** `border-color: accent-solid` + `box-shadow: 0 0 0 2px accent-soft`（不要默认黑色 outline，也不要发光）。
- **Label / Help:** 标签 12/500/secondary；帮助 12/muted；错误文字 danger + 左侧 2px danger 条（用 ErrorState 或 `.setting-error` 语言）。
- 搜索框 = 输入框样式 + 前置 16px 搜索图标；不接受"只有一行占位符"的无面输入区。

### Cards / Containers

- **Corner Style:** 8；**Background:** surface-1；**Border:** 1px `border`；**Shadow:** none；**Padding:** 16（紧凑 12）。
- 卡片标题 13/600；标题图标（若有）16px、text-secondary，**不做"圆角方块 icon tile"**。
- 卡片之间 16；卡片内的分组用 1px `border-soft` 分隔线，不嵌套第二张卡。
- 可点击卡片：hover 只把底换成 surface-2 + border-strong，不做位移/阴影。

### Chips / Badges

- Chip：20 高、radius 4、1px border、surface-2 底、11/500、`text-secondary`；语义变体 `chip-primary/success/warning/error` 用对应 soft 底 + 语义文字。
- Badge（版本号/状态码）：mono 11、18 高、radius 4、surface-2 底、1px border；数字等宽。
- 状态点：6px 圆点 + 12 文字、语义色；用于"运行中 / 已停止 / 安装中"。

### Lists / Tables

- 列表行 40 高：`hover surface-2`、`选中 = surface-2 + 左侧 2px accent 条（20 高）`；行间 1px `border-soft`（表格内不必再画 row border）。
- 行结构固定：`图标 16/20 · 主行 13 · 副行 12/muted · 尾部动作（28 幽灵按钮/徽标）`。
- 表格列：版本号/日期/大小/速度等**等宽右对齐或两端对齐**；表头 11/500/muted，不放大写。
- 版本表必须自己滚（`overflow-y: auto`），不把整页撑高。

### Segmented / Tabs / Switch / Slider

- 分段控件：容器 28 高、surface-2 底、radius 6、2px 内距；选中项 surface-1 + 1px border（**不是药丸、不是 accent 填充**）。
- 页签：36 高、底线 1px `border`、选中 2px accent 底边 + text；hover text。
- 开关：36×20 轨道（唯一允许圆的控件）、thumb 14；on = accent-solid 轨道 + 白/墨 thumb；不做阴影。
- 滑块：4px 轨道（radius 2）+ 12px thumb（accent 描边、surface-1 填充）；值用 mono 12。

### Notices / Banners

- 结构：`surface-2` 底 + 1px `border-soft` + **左侧 2px 语义色条** + radius 6 + padding 8×12；文字 13、语义色只出现在左侧条与图标上。
- 不整块红/黄/绿高饱和底；失败提示必须包含"原因 + 恢复动作"。

### Dialogs / Drawers / Toasts

- 对话框：宽 480 / 560、radius 10、surface-2、1px border、遮罩 `rgb(0 0 0 / .55)`、阴影 `0 12px 32px rgb(0 0 0 / .45)`；标题 16/600、副标题 12/muted、正文 13、动作区右对齐（主操作 ≤1）。
- 抽屉：右侧 440、surface-1、左侧 1px border；进入动画只做 opacity + ≤4px 位移，180ms。
- Toast：右下角、surface-2、1px border、radius 8、阴影浮层；**不得覆盖正文/结论**；错误用 danger 图标 + danger 边框，不整块红。
- 焦点：打开时焦点进入面板；Esc 关闭（可关闭的对话框）；`role="dialog"` + `aria-label`。

### Progress / Empty / Error / Loading

- 进度条：4px 高、radius 2、槽 surface-3、填充 accent；**同区必须给等宽百分比 + 剩余时间 + 当前文件**（不要只给一个转圈）。未知进度才允许 1.2s 低频 indeterminate。
- 空态：见 `EmptyState`；垂直居中于内容区；必须有下一步动作。
- 错误态：见 `ErrorState`；一个结论 + 恢复动作；日志/原始错误折叠在 `detail`（等宽、可滚动、可选中）。
- 骨架屏：surface-2→surface-3 脉冲，1.2s，低频；禁止 shimmer 渐变与全屏 spinner。

### Icons

- 24 网格、**1.5 描边**、`stroke-linecap/linejoin: round`、`fill: currentColor` 或 `none`、颜色继承（默认 `text-secondary`，hover `text`，语义状态用语义色）。
- UI 只用 **14 / 16 / 20 / 24** 四种尺寸；同一行图标尺寸一致；禁止 emoji、禁止色块/圆角方块占位图标。
- 品牌标记例外：允许块状像素几何，但只出现在窗口图标/标题栏/关于页/空态大图。

### Motion

- 时长封闭：`120`（hover/press）/`160`（展开/折叠、颜色）/`180`（对话框、抽屉、页面切换）。
- 曲线统一 `cubic-bezier(.2,.7,.3,1)`（快出慢入）。
- 只动 `opacity`、`transform`（≤4px 位移或 0.99 缩放）、`background-color`、`border-color`。
- **无入场动画、无逐项 stagger、无无限循环**（骨架脉冲与未知进度是仅有的功能例外）。
- `prefers-reduced-motion: reduce` → 所有时长归零（保留状态变化）；用户关闭"启用动效"同样归零。

## Do's and Don'ts

### Do:

- **Do** 用 `PageShell` 开页面：`h1 26/600` + `13/muted` 副标题 + 操作区；每页只有一个 `h1`。
- **Do** 用表面层级表达分组：`canvas < surface-1 < surface-2 < surface-3`；卡片一律 `surface-1 + 1px border + radius 8 + padding 16 + 零阴影`。
- **Do** 把强调色留给信号：主操作、当前导航、焦点环、进度、选中条；一屏着色面积 ≤ 3%。
- **Do** 数字等宽（`tabular-nums`）：版本号、大小、速度、ETA、内存、退出码、PID。
- **Do** 用 4 的倍数间距与 4 级圆角（4/6/8/10）；列表行 40、控件高 28/32/36、导航行 36。
- **Do** 用 7 级字号与 400/500/600 字重建立层级：先尺寸，再颜色，最后字重。
- **Do** 让空态与错误态给"下一步"：空态一个主操作；错误一个结论 + 恢复动作。
- **Do** 给浮层不透明底 + 遮罩 + 一层软阴影；浮层里主操作 ≤ 1。
- **Do** 图标用 24 网格 1.5 描边、14/16/20/24 尺寸、currentColor；语义状态才用语义色。
- **Do** 每处动效 120/160/180ms、只动允许的属性，并尊重 `prefers-reduced-motion`。
- **Do** 写产品自己的措辞：按钮说动作（"安装 Java"），错误说原因与恢复（"镜像不可达 → 换源或重试"）。
- **Do** 覆盖浏览器自绘表面：选中文本、光标、滚动条、焦点环都用调色板里的颜色。

### Don't:

- **Don't** 紫→蓝渐变、玻璃拟态、霓虹发光、彩色阴影。
- **Don't** 卡片套卡片；**Don't** 卡片同时有描边和阴影；**Don't** 用阴影表达"重要"。
- **Don't** 大圆角（≥12px）与药丸按钮/标签；**Don't** 用 999px 做按钮或 chip。
- **Don't** 每个标题上方放圆角方块图标（icon tile）；**Don't** 用装饰性插画堆叠。
- **Don't** 让同一角色有两种颜色（两套令牌、两个主按钮色、两套卡片面）。
- **Don't** 靠 700 字重撑层级；**Don't** 超过 7 级字号。
- **Don't** 用 10/14/18/22/28 这类非 4 倍数间距。
- **Don't** 让页面各写各的标题/内边距/工具栏（骨架只允许 `PageShell` 一套）。
- **Don't** 无意义入场动画、逐项 stagger、无限循环；**Don't** 做无意义的位移/放大 hover。
- **Don't** 图标线宽/尺寸混用；**Don't** 用色块或 emoji 占位图标。
- **Don't** 空态只写"暂无数据"；**Don't** 错误只写"出错了"。
- **Don't** 在正文里铺官方 Minecraft 美术、把界面做成 HUD、用像素字体排正文。
- **Don't** 在列表里每行放一个填充主按钮（同屏 3–7 个主按钮 = 没有主按钮）。

### 页面巡检清单（Phase 2 子智能体的 10 条硬约束）

1. 页面必须用 `PageShell`；全页恰好一个 `h1`（26/600），禁止页面自写标题字号与页面 padding。
2. 只写自己页面的 CSS 文件（`ui/src/styles/pages-*.css`）；基础层（tokens/base/layout/components）一行不改。
3. 颜色只允许 `var(--ds-*)`；**不得出现** `--md-*`、`--ui-*`、`--gap-*`、`--text-*`、`--shape-*`、裸 hex 颜色（品牌标记除外）。
4. 卡片 = `surface-1` + 1px `border` + radius 8 + padding 16 + `box-shadow: none`；禁止嵌套卡片与"描边 + 阴影"。
5. 间距只用 `--ds-space-1..9` 或 4 的倍数；控件高 28/32/36、列表行 40、导航行 36；圆角只用 4/6/8/10，无药丸按钮。
6. 字号只用 11/12/13/14/16/20/26，字重只用 400/500/600；数字容器必须 `tabular-nums`（`.tabular` / `.num`）。
7. 动效时长只用 120/160/180ms（`--ds-dur-fast/base/slow`），只动 opacity/transform(≤4px)/background/border-color；无入场、无 stagger、无循环。
8. 强调色面积 ≤3%：每屏最多一个填充主按钮；其余动作用 secondary/text/ghost 降级；品牌绿只出现在标记里。
9. 图标只用 `ui/src/icons.tsx`，尺寸 14/16/20/24、1.5 描边、currentColor；需要新图标时在报告中列出，不改 `icons.tsx`（共享文件由 Phase 2C 负责）。
10. 空态必须给下一步动作；错误态必须给"结论 + 恢复动作"；加载态用 4 行以内的骨架、不用整屏 spinner；最小窗口 960×620 与 130% 字号下不得横向溢出。
