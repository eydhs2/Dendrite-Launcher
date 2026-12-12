---
name: Dendrite Launcher
description: 石墨仪器 × Fluent 2 —— 一间安静的石墨仪器舱，一支 Fluent 蓝的读数指针，等宽的数字，1px 的刻线，Mica/Acrylic 材质。
colors:
  canvas: "#141414"
  surface-1: "#1f1f1f"
  surface-2: "#292929"
  surface-3: "#333333"
  surface-hover: "#3d3d3d"
  border: "#3d3d3d"
  border-strong: "#525252"
  text-primary: "#ffffff"
  text-secondary: "#d6d6d6"
  text-muted: "#adadad"
  accent: "#479ef5"
  accent-hover: "#0f6cbd"
  accent-solid: "#115ea3"
  accent-text: "#62abf5"
  accent-soft: "color-mix(in oklab, #479ef5 14%, transparent)"
  on-accent: "#ffffff"
  scrim: "rgb(0 0 0 / 0.55)"
  success: "#6ccb5f"
  warning: "#fce100"
  danger: "#ff99a4"
  canvas-light: "#f5f5f5"
  surface-1-light: "#ffffff"
  surface-2-light: "#fafafa"
  surface-3-light: "#f0f0f0"
  border-light: "#d1d1d1"
  text-primary-light: "#242424"
  text-muted-light: "#616161"
  accent-light: "#0f6cbd"
  accent-text-light: "#115ea3"
  success-light: "#0e700e"
  warning-light: "#835c00"
  danger-light: "#d13438"
  brand-ink: "#12301f"
typography:
  page-title:
    fontFamily: '"Segoe UI Variable Text", "Segoe UI", "Inter", system-ui, sans-serif'
    fontSize: "24px"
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
  control: "4px"
  card: "8px"
  overlay: "8px"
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
    shadow: "none（默认平面）；有壁纸/Mica 时 e1 0 1px 2px rgb(0 0 0/.28)"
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
    shadow: "e3 0 16px 40px rgb(0 0 0/.45)（Acrylic 浮层）"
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

## 目录

- [Overview](#overview)
- [Colors](#colors)
  - [Primary](#primary)
  - [Semantic](#semantic)
  - [Neutral](#neutral)
  - [Brand](#brand)
  - [Named Rules](#named-rules)
- [Typography](#typography)
  - [Hierarchy](#hierarchy)
  - [Named Rules](#named-rules-1)
- [Layout](#layout)
- [Elevation & Depth（M1 · Fluent 材质与 elevation）](#elevation--depthm1--fluent-材质与-elevation)
  - [Named Rules](#named-rules-2)
- [Shapes](#shapes)
- [Components](#components)
  - [页面骨架组件（Phase 2 的唯一入口）](#页面骨架组件phase-2-的唯一入口)
  - [Buttons](#buttons)
  - [Inputs / Fields](#inputs--fields)
  - [Cards / Containers](#cards--containers)
  - [Chips / Badges](#chips--badges)
  - [Lists / Tables](#lists--tables)
  - [Segmented / Tabs / Switch / Slider](#segmented--tabs--switch--slider)
  - [Notices / Banners](#notices--banners)
  - [Dialogs / Drawers / Toasts](#dialogs--drawers--toasts)
  - [Progress / Empty / Error / Loading](#progress--empty--error--loading)
  - [Icons](#icons)
  - [Motion](#motion)
  - [品牌母题（M7）](#品牌母题m7)
- [品牌、i18n 与个性化（M4–M7 最终）](#品牌i18n-与个性化m4m7-最终)
  - [多语言（M4）](#多语言m4)
  - [个性化与外观资源包（M5）](#个性化与外观资源包m5)
  - [首次引导与条款（M6b）](#首次引导与条款m6b)
  - [彩蛋与许可（M7）](#彩蛋与许可m7)
- [Do's and Don'ts](#dos-and-donts)
  - [Do:](#do)
  - [Don't:](#dont)
  - [页面巡检清单（Phase 2 子智能体的 10 条硬约束）](#页面巡检清单phase-2-子智能体的-10-条硬约束)

## Overview

**Creative North Star: "石墨仪器 / Graphite Instrument"**

把启动器做成一间**安静的仪器舱**：石墨色的分层台面、一支 Fluent 蓝的读数指针、等宽的数字、1px 的刻线、只在有壁纸时浮起的 Mica/Acrylic 材质。没有一处在抢注意力，但每一处都对得齐。界面模式是 Impeccable 的 **Operate**：用户来这里完成任务（启动、安装、排障、改设置），不是来被取悦；扫读性、一致性、原生预期优先，品牌只活在细节里。

这个世界的审美来自**仪器面板与优秀桌面工具的克制**（Linear / Raycast 的深色工具栏与列表密度、Blender / Houdini 属性面板的「标签 + 值 + 分隔线」、Windows 11 的 Fluent 材质），不来自营销页。Minecraft 的身份只允许通过**颜色与几何**进入（石头的冷灰、草方块的绿只属于图标本体），并通过"版本—加载器—实例—账户"的信息结构表达；禁止把界面做成 HUD，禁止官方美术铺满。

设计意图可以用一句话验收：**用户不需要读完全屏文字，就能从表面层级、字号层级和那 3% 的 Fluent 蓝读出"现在是什么、下一步点哪"。**

**Key Characteristics（M1–M7 之后的世界值，M8 定稿）：**

- 一个画布 + 三级表面 + 1px 刻线的**分层**，而不是阴影堆叠；默认平面，**只有"窗口有壁纸/Mica"时首层卡片才浮起**（玻璃 92% + blur 20 + e1）。
- **只有一根强调色**（Fluent 蓝 `#479EF5`，brand[100]）：可操作 / 当前 / 有信号；全屏面积 ≤ 3%。文字形态单独用 brand[90] `#62ABF5`（保证在选中行底上 ≥4.5:1）。
- **elevation 语义化**：e0 中性容器（默认零阴影）/ e1 有壁纸时的首层卡片 / e2 抽屉与菜单 / e3 对话框；浮层用 Acrylic（blur 30 + saturate 1.4）。
- 字号只有 **8 级**（11/12/13/14/16/20/24/26；24 = 页面标题，26 = 设备码等大号读数），字重只有 **400/500/600**；层级靠尺寸 + 颜色 + 间距，不靠加粗。
- 数字一律**等宽**（版本号、大小、速度、ETA、退出码、内存）。
- 间距基数 **4**，只有 9 级；圆角只有 **2 档**（4 控件/徽标/chip、8 卡片/浮层），无药丸按钮、无 12px 以上圆角。
- 动效只动 opacity / transform（≤6px）/ background / border-color，时长 **150/200/250ms（exit 100ms）**，Fluent 曲线；页面切换是全站唯一整体动画；无入场 stagger、无无限循环（骨架/未知进度除外）。
- 图标统一 24 网格 / **1.5 描边** / currentColor；只有 14/16/20/24 四种尺寸。
- **品牌绿 ≠ 交互蓝**：草方块绿只属于图标本体（`#63B33E`），Fluent 蓝只属于交互信号，二者不并排出现。
- 中英双语（M4）、个性化覆盖轴 + `.dendrite-theme` 声明式外观包（M5）、3 步首次引导（M6b）、品牌母题/彩蛋/ARR 许可（M7）都是系统的一部分，不是附加页。

## Colors

**调色板性格：Windows 11 / Fluent 的中性灰阶 + 单一系统蓝信号。** 表面靠明度台阶区分，
唯一的彩度给信号蓝。所有值来自 `microsoft/fluentui` 的 tokens（M1 已核实，见 `docs/design/SOURCES.md`）。

> 本文件描述**当前实现**。方向性说明与阶段计划在 `docs/design/REFINED-MATRIX.md`；两者冲突时以本文（实现）为准并回填方案。

令牌唯一真相在 [`ui/src/styles/tokens.css`](ui/src/styles/tokens.css)，本节是它的语义说明；**值以 tokens.css 与本文 frontmatter 为准，其余文档不得另立一套**。

### Primary

- **Fluent Blue / Signal**（深色信号 `#479EF5` = brand[100]，填充 `#115EA3` = brand[70]，hover `#0F6CBD` = brand[80]，pressed `#0C3B5E` = brand[40]，on-accent `#FFFFFF`）：唯一强调色。代表"可操作 / 当前 / 有信号"：主按钮底、当前导航项、焦点环、进度条填充、选中条、链接。浅色下信号/填充均为 `#0F6CBD`，hover `#115EA3`。
- **Fluent Blue / Text**（深色 `#62ABF5` = brand[90]；浅色 `#115EA3` = brand[70]）：**文字形态**的强调色（链接、导航当前项文字、文本按钮）。深色单独用 brand[90] 而不是 brand[100]：#479EF5 落在选中行底 `#333333` 上只有 4.49:1，brand[90] 是 5.21:1；浅色对 `#F0F0F0` 是 5.84:1。
- **Soft Signal**（`color-mix(in oklab, #479EF5 14%, transparent)`）：accent 的极淡底，只用于选中行/徽标的底，不做大面积背景。

### Semantic

- **Success**（深 `#6CCB5F` / 浅 `#0E700E`）：运行中 / 完成 / 就绪。浅色文字档必须对自身 14% soft 底 ≥4.5:1（`#107C10` 只有 4.1–4.4，M8 抬到 `#0E700E` = 4.69–5.09）。
- **Warning**（深 `#FCE100` / 浅 `#835C00`）：需要注意但可继续（镜像失败回退、Java 版本偏低）。
- **Danger**（深 `#FF99A4` / 浅 `#D13438`）：失败 / 不可逆操作 / 崩溃结论。
- 语义色**只表达状态**，绝不做装饰性配色；一个界面里出现 4 种以上语义色时，必须检查是不是把状态当成了配色。

### Neutral

- **Canvas**（深 `#141414` = background3 / 浅 `#F5F5F5`）：页面底，最深（深色）/ 最深（浅色的灰底）。
- **Layer 1**（`#1F1F1F` / `#FFFFFF`）：卡片、面板、侧栏、标题栏。
- **Layer 2**（`#292929` / `#FAFAFA`）：卡内分区、输入框底、次级面板、对话框面。
- **Layer 3**（`#333333` / `#F0F0F0`）：按下/选中面、进度条槽、弱化底。
- **Layer Hover**（`#3D3D3D` / `#F0F0F0`）：行与卡片的悬停面（比 layer-3 再亮一档，悬停不抢选中）。
- **Border / Border Strong**（`#3D3D3D` / `#525252`；浅色 `#D1D1D1` / `#BDBDBD`）：1px 刻线。`border-soft` 是它 62% 的透明版，只用于卡片内部分隔线。
- **Text Primary**（`#FFFFFF` / `#242424`）：正文与标题。
- **Text Secondary**（`#D6D6D6` / `#424242`）：列表副行、说明性正文、图标默认色。
- **Text Muted**（`#ADADAD` / `#616161`）：单位、角标、时间戳、表单帮助文字等辅助信息（深色对 canvas 8.21:1、对 layer-1 7.34:1，全字号可用）。

### Brand

- **Grass Green**（`#63B33E`，顶面 `#77C94A`）与 **Slate Ink**（`#12301F`）：品牌标记本体（ψ 形树突 + 方块），只用于应用图标、标题栏 `brand-mark`、关于页大图、空态大图。**永远不做按钮、进度条、选中态或链接色**；品牌标记周围不加 accent 底色。

### Named Rules

**The One Signal Rule.** 全站只有一个强调色。它在任何一屏的着色面积 ≤ 3%（主操作、当前项、焦点环、进度、选中条）。第二根彩色出现即视为缺陷——需要区分时用尺寸、字重、语义色或表面层级，不新增 hue。

**The Brand-is-Object Rule.** 草方块绿是"物品的颜色"（图标），Fluent 蓝是"信号的颜色"（交互）。二者不并排、不互换；把品牌标记染成蓝色、或用草绿做按钮，都是错误。

**The Surface Ladder Rule.** 深色下表面必须**逐级变亮**：canvas `#141414` < layer-1 `#1F1F1F` < layer-2 `#292929` < layer-3 `#333333` < hover `#3D3D3D`。浅色下 canvas 最深（`#F5F5F5`）、layer-1 最亮（`#FFFFFF`）。卡片与页面同色、或卡片比页面更暗，都是 P0 级错误。

**The Measured Contrast Rule.** 正文 ≥ 4.5:1、大字 ≥ 3:1、边框对底 ≥ 1.2:1。M1 实测（Fluent 值）：正文 18.42:1、次文字 12.68:1、muted 8.21:1（对 canvas）/ 7.34:1（对 layer-1）、白字于 brand[70] 填充 6.66:1、border 对 layer-1 1.52:1、border-strong 2.11:1；浅色正文 14.24:1、浅色 muted 5.68:1。

## Typography

**Display / Body Font:** `"Segoe UI Variable Text", "Segoe UI", "Inter", system-ui, sans-serif`（Windows 优先，中文回落 `Microsoft YaHei UI`）
**Mono Font:** `"Cascadia Mono", "JetBrains Mono", Consolas, monospace`

**Character:** 单一无衬线家族承担全部阅读层级，靠**尺寸 + 颜色 + 间距**建立秩序；等宽字体只用于数字、路径、版本号、代码与日志。系统字体不是妥协：这是 Windows 桌面工具，原生字形 = 原生预期；因此不允许引入 Web 字体（首屏闪烁 + 体积），也不允许用像素字体排正文。

### Hierarchy

字号只有 7 个允许值，出现第 8 个即视为缺陷：

| 角色 | 字号 / 字重 / 行高 | 用途 | 令牌 |
| --- | --- | --- | --- |
| 页面标题 | 24 / 600 / 1.25 / -0.01em | 每页唯一一个 `h1`（PageShell）；布局层 `calc(24px * var(--ds-font-scale))`，不新增令牌档 | — |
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

**The Eight Steps Rule.** 字号集合是封闭的：`11 / 12 / 13 / 14 / 16 / 20 / 24 / 26`。
24 是页面标题（PageShell h1，布局层用 `calc(24px * var(--ds-font-scale))`，不新增令牌档）；
26 只保留给设备码/大号读数这类一次性读数。需要更大就用 26 + 布局；需要更小就合并到 11。
禁止 10、18、22、28、30、32。

## Layout

**窗口骨架（所有页面统一）：**

```text
┌ 标题栏 40（可拖拽，surface-1 + 底部 1px border）──────────────┐
├ 侧栏 216 ┬ 内容区（唯一滚动区）─────────────────────────────┤
│ 品牌标记 │ PageShell:                                        │
│ 账户分类 │   h1 24/600 + 副标题 12/muted（≤1 行）            │
│ 账户卡 56│   右侧操作区（主操作最多 1 个）                    │
│ ─────── │   ────────────────────────────────                │
│ 导航 36  │   内容 max-width 1120，页面外边距 24                │
│ 36 高行  │                                                    │
└─────────┴──────────────────────────────────────────────────┘
```

- 标题栏 `40`（`--ds-titlebar-height`）：左侧品牌标记（16/24/32 内联 SVG，不加 accent 底色）+ 应用名；右侧**只有** Core 状态胶囊 + 窗口控制（**N1 起移除账户胶囊**，账户唯一入口在侧栏）；标题栏右侧的**树突信号**是唯一的常驻品牌动效（Core 连接/进度变化时亮，静置不占帧）。拖拽区域 `-webkit-app-region: drag`，交互子元素 `no-drag`。
- 侧栏 `216`（`--ds-sidebar-width`）：**从上到下 = 账户分类（标题 11/muted + 账户卡）→ 分隔 → 一级导航 4 项**（主页 / 实例 / 下载 / 设置）。账户卡见 §Components「侧栏账户卡」；导航行 36 高、radius **4**；选中 = layer-3 底 + 左侧 **2px accent 条**（16px 高，不是整行变色）+ accent 文字。紧凑模式宽 64：账户卡只留 **40×40 头像**（名字走 `title` 悬停）、导航只留图标。
- 内容区：`PageShell` 提供 `h1 24/600` + `12/muted` 副标题（单行；muted 对 canvas 8.21:1）+ 右侧操作区 + 内容（`max-width: 1120px`，居中）；页面外边距 24；`h1` 与内容 24；区块之间 24（§4.6 由 32 收紧）。
- **滚动只发生在内容区**（`.ds-page` / `.page`），标题栏与侧栏固定；页面不得出现横向滚动。
- 最小窗口 960×620：内容区只收边距（页面边距降到 20），不改结构；主操作必须在首屏内可见（不埋在折叠线下）。

**间距刻度（基数 4，9 级，封闭集合）：** `4 / 8 / 12 / 16 / 20 / 24 / 32 / 40 / 56` → `--ds-space-1..9`。禁止 10/14/18/22/28。常用：页面外边距 24；区块间距 24；卡片内 16；卡片间 16；行内元素间 8；图标与文字 8；标签与控件 4（设置页长滚动的紧分组在 M8 统一到 8，保证整页间距有节奏）。

**控件尺寸（封闭集合）：** 控件高 `32`（md）/`36`（lg）；列表行 `40`；导航行 `36`；分段控件视觉高 28（容器 `--ds-control-sm` 只留给状态点/内部小元素）；进度条 `4`；1px 描边。

**页面重写契约（Phase 2 必读）：** 所有一级页面必须使用 `ui/src/design` 的 `PageShell`；禁止页面自己写 `padding`、`h1` 字号、内容最大宽。页面级样式只允许写"内容布局"（栅格、卡片排列、行结构），且只能引用 `--ds-*` 令牌。

| 页面 | 结构要点 |
| --- | --- |
| 主页（N4） | 顶部**当前实例卡**（64 图标 + 名称 + 版本/加载器/Java + 最近游玩，点击弹出实例切换菜单）+ 唯一大号启动按钮（约 200×36，右键出「启动 / 快速启动」）+ 最近游玩列表（行内 启动 / 日志 / 设置）+ 启动失败提示条 + 控制台入口；空态给"安装第一个版本" |
| 实例管理（N2） | 左**游戏目录列**（216，切线目录即时刷新列表；末尾「新建 / 导入游戏目录」「扫描已有实例」）+ 右实例列表；行 **56** 高（虚拟化固定步长）：32 图标 / 名称 / 副标题（版本 · 加载器 · 最近游玩）+ 行内动作（启动 / 日志 / 检查模组 / 更多）+ 单选当前；识别问题徽标 + 抽屉（路径与原因）；缺失条目打「缺失」并可移除配置；纯扫描条目可「转为独立实例」 |
| 资源下载（N3） | **第一层 4 页签：游戏 / 模组 / 整合包 / 材质包**（光影 / 世界后置）；游戏页签 = 左版本列表（版本号/类型/日期/已安装标记）+ 右**就地安装配置 336**（加载器 / 加载器版本 / 目标实例 / 开始安装，不跳页不弹窗）；已安装行给「启动」；保留考古视图、搜索筛选、缓存标识 / 分级加载 / 失败重试；模组·整合包·材质包页签为左侧筛选 + 卡片网格 + 详情 |
| 安装游戏 | 左：版本列表（可滚动，选中 2px accent 条）；右：配置卡（加载器 / 目标实例 / 内存）+ 底部主操作；进度态 = 4px 进度条 + 等宽百分比 + 剩余时间 + 当前文件 |
| 启动器设置（N5 后） | **单页长滚动 + 左侧 6 锚点**（外观 / 启动 / 下载与网络 / 账户 / Java / 关于，36 高行）；右：设置卡 / 行式设置项（标签 12/500 + 控件 + 帮助 12/muted，行间 1px `border-soft`）；**外观分区不再有缩放轴**（信息密度 / 字号 / 圆角三档已删除，布局固定标准档），保留强调色 / 主题 / 背景 / 材质 / 动效 / 品牌特效 / 彩蛋 + **主题包管理** + **字体选择**；旧 `?tab=` 深链映射到锚点 |
| 实例详情 | 右侧抽屉（单页长滚动，不再分页签）：游戏与性能 / Java 运行时 / 高级参数三段；保存区固定底部 |
| 首次引导 | 独立浮层（欢迎 → 条款滚动同意 → 环境自检），主界面 `inert`；条款必须滚到底才能同意 |
| 账户（N1） / 崩溃 / 退出排查 / 条款 / 关于 | 一律 PageShell；账户页头像列表行高 32、微软登录向导两种流程（本机回调 + PKCE / 设备码大字）；崩溃结论 = 「一个结论 + 置信度 + 判定路径（等宽 + 细连接线）+ 证据」；退出排查 = 4 项事实 + 结论 + 动作分组（一个首要动作） |

## Elevation & Depth（M1 · Fluent 材质与 elevation）

**默认平面，材质是场景性的。** 中性容器在静止状态是平面的：canvas → layer-1 → layer-2 → layer-3 逐级抬升，
配 1px `border` 刻线，`box-shadow: none`。**只有窗口启用了壁纸/Mica 时**，首层卡片才变成
「92% 半透明 + `blur(20px)` + e1 阴影」，让壁纸从卡片后面透出来；`elevation` 开关（性能模式）可一键关闭。

| 层 | 令牌 | 用途 |
| --- | --- | --- |
| e0 | `none` | 默认：卡片、面板、按钮、输入框、列表行、chip |
| e1 | `0 1px 2px rgb(0 0 0 / .28)`（浅色 .14） | 有壁纸时的首层卡片（`data-has-background=true`） |
| e2 | `0 4px 12px rgb(0 0 0 / .32)`（浅色 .16） | 抽屉 / 菜单 |
| e3 | `0 16px 40px rgb(0 0 0 / .45)`（浅色 .22） | 对话框 / 命令面板 / toast |

**材质三件套：**

- **窗口 Mica**：壁纸层 `blur(var(--ds-mica-blur))` + 遮暗 `--ds-bg-dim`（默认 20%；浅色另加 12% 白蒙版）。
- **首层卡片玻璃**：`color-mix(oklab, layer-1 92%, transparent)` + `blur(20px)`，只在有壁纸时生效。
- **浮层 Acrylic**：`blur(30px) saturate(1.4)` + `layer-2 88%` 半透明；遮罩 `rgb(0 0 0 / .55)`（浅色 .4）。
- 个性化设置提供 Mica 模糊 0–40px、遮暗 0–80%、Acrylic 开关、elevation 开关；**性能模式**全关且动效归零。

### Named Rules

**The Flat-By-Default Rule.** 没有壁纸时，中性容器一律平面；阴影只表示"浮在页面之上"（浮层）或"玻璃卡片压在壁纸上"（e1），不表示"重要/可点/漂亮"。

**The Material-by-Scene Rule.** 模糊、半透明、elevation 只在"有壁纸/浮层"这两个场景出现；不允许在空背景上做玻璃拟态，也不允许用模糊"冒充"浮层不透明底。

## Shapes

**形式语言：仪器面板的直角 + 两级极轻圆角。** 圆角只有 **2 档**（封闭集合）：
`4`（控件 / 输入 / chip / 徽标 / 分段）与 `8`（卡片 / 面板 / 对话框 / 抽屉 / 菜单）。
**禁止 12px 以上**；**禁止药丸（999px）用于按钮或标签**（开关轨道与状态点等"圆"形控件除外，它们不是按钮/标签）。
**N5 起圆角不再可缩放**：个性化里的「圆角档位」已随缩放轴一起退役（它会明显改变窗口布局、导致 960–1080 不稳），
布局固定标准档；`--ds-radius-scale` 只为旧外观包兼容而保留默认值 1。

- 分割线一律 **1px**（`border` / `border-soft`），不用 2px、不用色块分隔。
- 选中态用 **2px accent 左侧条**（列表行、导航行、版本行）；行底用 layer-3 做整行高亮，但**不做圆角卡片轮廓**（卡内再出现圆角填充块会被判"卡中卡"）。
- 提示条（banner）用**左侧 2px 语义色条 + surface-2 底 + radius 4**；禁止整块高饱和红/黄底。
- 进度条 4px 高、radius 2、槽 layer-3、填充 accent。
- 不做装饰性几何：没有大圆、斜切、贴纸、描边插画、渐变缩略图。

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
| `PageShell` | h1 24/600 + 副标题 12/muted（1 行）+ 操作区 + 内容 max 1120/居中；页面外边距 24 | 每页恰好一个 h1；主操作 ≤ 1 |
| `SectionHeader` | 16/600 + 可选 mono 计数 + 12/muted 说明 + 右侧动作 | 不用来当页面标题 |
| `Card` | surface-1 + 1px border + radius 8 + padding 16 + **默认零阴影**（有壁纸时玻璃 e1）；`padding="sm"`=12；`variant="inset"`=surface-2 卡内分组 | 不嵌套卡片 |
| `EmptyState` | **品牌母题树突线稿 96×32（`DendriteBranch mode="empty"`）** + 标题 14/500 + 说明 12/muted + **一个**主操作 | 必须给下一步动作；禁止"暂无数据" |
| `LoadingState` | surface-2→surface-3 脉冲骨架行（1.2s），可选阶段文案 | 不用 spinner（小尺寸 14px 例外） |
| `ErrorState` | 左 2px danger 条 + 标题（什么失败了）+ 说明（为什么/怎么恢复）+ 可选 `detail` 等宽块 + 重试 | 必须给恢复动作 |

### Buttons

- **Shape:** radius 4；高度 32（默认）/36（大号场景，少用）；文本/图标按钮 28 视觉高；水平内距 16（文本按钮 8）。
- **Primary:** accent-solid 底 + on-accent 字，14/500；hover 用 accent-hover；active 下沉 1px（`translateY(1px)`）。**同区最多一个**（页面操作区已有一个主操作时，其他动作降级为 secondary/text）。
- **Secondary:** 透明底 + 1px border-strong + text；hover surface-2。
- **Text / Ghost:** 无底无边框，accent-text（深色品牌蓝 brand[90]）字；hover surface-2。图标按钮 28×28、radius 4。
- **Danger:** danger 底 + canvas 字（深色 5.56:1 / 浅色 7.96:1）；只用于不可逆动作，且必须配确认对话框。
- **Disabled:** surface-3 底 + text-muted，opacity 1（不要靠透明度装禁用）。
- **Hover/press 只改 background/border/color + 1px 位移**；不做缩放、不做阴影抬升、不做涟漪。

### Inputs / Fields

- **Style:** 高 32、radius 4、surface-2 底、1px `border`、13 正文；placeholder 用 `text-secondary`（≥4.5:1，与 muted 抬色后的可读性一致）。
- **Focus:** `border-color: accent-solid` + `box-shadow: 0 0 0 2px accent-soft`（不要默认黑色 outline，也不要发光）。
- **Label / Help:** 标签 12/500/secondary；帮助 12/muted；错误文字 danger + 左侧 2px danger 条（用 ErrorState 或 `.setting-error` 语言）。
- 搜索框 = 输入框样式 + 前置 16px 搜索图标；不接受"只有一行占位符"的无面输入区。

### Cards / Containers

- **Corner Style:** 8；**Background:** surface-1；**Border:** 1px `border`；**Shadow:** e0（有壁纸时 e1）；**Padding:** 16（紧凑 12）。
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
- **实例列表（N2）例外**：行高 **56**（固定步长，虚拟化按此步长算，`.inst-list-slot` 绝对定位），
  行内 = 32 图标 + 名称 13/500 + 副标题 12/muted（版本 · 加载器 · 最近游玩）+ 尾部 4 个 28 图标按钮 + 单选当前；
  双击启动、右键菜单；缺失行整行淡 danger 底 + 「缺失」chip，不给启动。

### 侧栏账户卡（N1）

- 结构：侧栏最上方「账户」分类标题（11/500/muted，可被折叠模式隐藏）→ **账户卡**（`min-height 56`、padding 8、
  radius 4、占满侧栏宽）→ 1px `border-soft` 分隔 → 一级导航。
- 账户卡 = **40×40 2D 平面头像** + 名称 13/500 + 登录类型 11/muted；未登录时默认皮肤 + 「未登录」+「点击添加账户」。
- **2D 平面头像规范**：Minecraft 皮肤头部 8×8 + 帽子层 8×8 两层 `canvas`，`image-rendering: pixelated` 最近邻放大
  （**不做 3D 立体头**）；尺寸 40（侧栏卡 / 折叠态）与 32（账户列表行）；圆角 **8**（Fluent，不用正圆）。
- 阴影（用户指定"二维平面 + 轻微阴影"）：深色 `0 1px 2px rgb(0 0 0 / .35), 0 0 0 1px var(--ds-border)`；
  浅色 `0 1px 2px rgb(0 0 0 / .12)`。登录中叠 2px 环形进度；离线右下 8px 灰点。
- 交互：点击进账户页；**右键弹账户切换菜单**（头像 + 名字 + 当前打勾）；折叠态（960 宽）只留 40×40 头像，
  名字走 `title` 悬停；`aria-label` = 账户名 + 登录类型。
- **账户唯一入口**：标题栏不再有账户胶囊（断言 `TITLEBAR_NO_ACCOUNT_CHECK` 守着）。

### Segmented / Tabs / Switch / Slider

- 分段控件：容器 28 高、surface-2 底、radius 4、2px 内距、段间 4px；选中项 surface-1 + 1px border（**不是药丸、不是 accent 填充**）。
- 页签：36 高、底线 1px `border`、选中 2px accent 底边 + text；hover text。
- 开关：36×20 轨道（唯一允许圆的控件）、thumb 14；on = accent-solid 轨道 + 白/墨 thumb；不做阴影。
- 滑块：4px 轨道（radius 2）+ 12px thumb（accent 描边、surface-1 填充）；值用 mono 12。

### Notices / Banners

- 结构：`surface-2` 底 + 1px `border-soft` + **左侧 2px 语义色条** + radius 6 + padding 8×12；文字 13、语义色只出现在左侧条与图标上。
- 不整块红/黄/绿高饱和底；失败提示必须包含"原因 + 恢复动作"。

### Dialogs / Drawers / Toasts

- 对话框：宽 480 / 560、radius **8**、Acrylic（surface-2 88% + blur 30）、1px border、遮罩 `rgb(0 0 0 / .55)`、阴影 **e3**；标题 16/600、副标题 12/muted、正文 13、动作区右对齐（主操作 ≤1）。
- 抽屉：右侧 440、surface-1（Acrylic）、左侧 1px border、阴影 e2；进入 250ms（scale .98→1 + 淡入），**退出 100ms**（M6a presence）。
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

**最终值（M1 定义 / M6a 接线 / M8 定稿）：**

- 时长封闭：`--ds-dur-fast 150ms`（hover/press）/ `--ds-dur-base 200ms`（颜色、展开）/ `--ds-dur-slow 250ms`（浮层进入、页面切换）/ `--ds-dur-exit 100ms`（浮层退出）。
- 曲线（Fluent）：进入 `--ds-ease-enter: cubic-bezier(0.1, 0.9, 0.2, 1)`；退出 `--ds-ease-exit: cubic-bezier(0.8, 0, 0.78, 1)`；通用 `--ds-ease-standard: cubic-bezier(0.33, 0, 0.67, 1)`（页面层旧名 `--ds-ease`）。
- 只动 `opacity`、`transform`（≤6px 位移或 0.98–1 缩放）、`background-color`、`border-color`。
- **一级页面切换 = 全站唯一的整体动画**：内容区 200ms opacity + 6px 上移（`PageTransition`）。
- 浮层：进入 250ms（scale .98→1 + 淡入），**退出 100ms**（M6a presence，不是瞬时卸载）。
- 品牌「树突信号」：只在 Core 连接/进度变化时沿分支走一道光（Canvas，≤800ms），静置不占帧；进度 100% 闪一次 600ms（彩蛋开关可关）。
- **无逐项 stagger、无无限循环**（骨架脉冲 1.2s 与未知进度是仅有的功能例外）。
- `prefers-reduced-motion: reduce` 或用户「动效=关闭」→ `--ds-motion: 0`，所有时长归零（保留状态变化）；背景/彩蛋 Canvas 同样停帧。

### 品牌母题（M7）

- **「信号沿分支传递」**：静态 `<DendriteBranch mode="connection|loading|empty" />`（96×32 栅格，亮部只允许 accent，暗部 border-strong/text-muted）；
  动效版只有一套 `<DendriteSignal>`（Canvas，M6a）；一次性「枝杈生长」`<DendriteGrowth>`（2s，Logo 彩蛋用）。
- 应用点：标题栏常驻信号、关于页品牌三态展示、**空态插画（`mode="empty"`，96×32）**、安装进度 100% 闪光。
- 品牌标记仍只出现在窗口图标 / 标题栏 / 关于页 / 空态；不做图标 tile，不把标记染成 accent。

## 品牌、i18n 与个性化（M4–M7 最终）

### 多语言（M4）

- 自研轻量 i18n（`ui/src/i18n/**`，不引入 react-i18next/intl）：`I18nProvider` / `useT` / `t(key, params)`；
  `zh-CN` 与 `en-US` 各一份**类型完整**的消息字典（1343 key，漏 key 编译报错）。
- 默认跟随 `navigator.language`；设置 → 外观 → 语言（跟随系统 / 简体中文 / English），切换即时生效、落盘 `localStorage`，不重启。
- 不翻译：游戏/加载器/Mod 名称、路径、日志、协议名、代码。Core 错误走 `errorCode → 文案` 映射，未映射显示原文 + 复制诊断。
- 验收：EN 模式 9 个页面 + 引导 + 彩蛋面板**无 CJK 残留**（断言覆盖 textContent / aria-label / title / placeholder / alt）。

### 个性化与外观资源包（M5 → N5 收敛）

- 覆盖轴（全部落成 `--ds-*` 覆盖，不允许页面写死）：强调色（8 预设 + 自定义 + 跟随系统，只改色相、L/C 锚 Fluent）、
  背景（无 / 6 张 CSS/SVG 生成 / 本地图片 / 本地视频）、材质强度（Mica 0–40px、遮暗 0–80%、Acrylic、elevation）、
  动效（完整/精简/关闭）、品牌特效（树突信号/无）、彩蛋开关、**字体（系统字体枚举 + 安全字重 400/500/600）**。
- **N5 收敛：缩放轴退役**——信息密度 / 字号缩放 / 圆角缩放三档从设置里删除（对窗口缩放影响最大，导致 960–1080 布局不稳），
  布局固定标准档；`--ds-font-scale` / `--ds-density` / `--ds-radius-scale` 三条令牌保留默认值 1 只为防样式炸。
- 落盘 `dendrite.appearance.v5`（v4 自动迁移：丢弃三个缩放轴字段、其它保留，不报错；v1–v3 依次回退）。
- `*.dendrite-theme` 资源包：zip = `theme.json` + `assets/` + `preview.png`；**只接受声明式 `--ds-*` 白名单变量**，
  禁止 CSS/JS 执行；校验schemaVersion/总大小 ≤20MB/单图 ≤8192²/路径穿越/资源类型，失败给具体 code 与原因。
- **主题包管理（N5）**：设置 → 外观 = 已导入包列表（预览 / 名称 / 作者·版本 / 启用 / 删除）+「导入 .dendrite-theme…」+
  「导出当前外观…」；内置包 4 个：Graphite（默认）/ Fluent Light / High Contrast / Performance，不可删除。
  缩略图用**纯色拼装**（强调色左条 + 画布带），不做渐变。
- **旧包兼容**：M5 时期导出的包若含三个退役缩放轴变量，**仍可启用**（不判非法），但启用时会**丢弃不应用**并给一条
  非阻断说明（「已启用；包内 N 项缩放轴变量已退役并忽略」），不静默。
- 字体：系统字体枚举（Tauri 命令；失败降级为常见字体检测，不阻塞）+ 三档安全字重预览；字体值走白名单，不执行外部资源。
  已知边界：字体枚举当前只覆盖 Windows 注册表；字体文件不随外观包导出。
- 换背景/主题/外观包后对比度必须仍达标（断言覆盖：正文/次文字/muted/强调文字/描边）。

### 首次引导与条款（M6b）

- 3 步：欢迎（品牌标记 + 一句话 + 开始，品牌动画只播一次）→ 条款（正文滚动 + 右侧进度条 + 「已阅读 N%」+ 常驻「滑到底部才能同意」；未到底按钮 disabled 且写明原因；提供「一键滚到底」）→ 环境自检（Java / 默认游戏目录 / 内存建议，失败给「下载 Java」直达抽屉，可跳过）。
- 合规：条款**必须滚到底**才能同意；引导可按 Esc/关闭，但 first-run 的条款步不可跳过；`inert` + `aria-hidden` 锁定主界面。
- 完成落盘 `dendrite.onboarding.v1`（条款另存 `dendrite.terms.accepted`）；设置 → 关于提供「重新查看引导」（replay 可关、不改记录）。

### 彩蛋与许可（M7）

- 彩蛋（默认开，设置 → 外观「彩蛋与幽默效果」可关）：连点标题栏 Logo 5 次（2s 枝杈生长 + Dendrite 名字由来）、
  关于页长按版本号 3s（构建彩蛋面板）、进度 100% 分支闪一次、控制台首次出现 `dendrite` 的签名（仅 debug 构建）。
- 许可：**代码 AGPL-3.0**；**品牌资产 All Rights Reserved**（`BRAND.md` / `TRADEMARKS.md` / README / 关于页四处一致）；
  `LICENSE` 本体不改；fork 必须替换品牌资产与名称才能发布衍生版。

## Do's and Don'ts

### Do:

- **Do** 用 `PageShell` 开页面：`h1 24/600` + `13/muted` 副标题 + 操作区；每页只有一个 `h1`。
- **Do** 用表面层级表达分组：`canvas < surface-1 < surface-2 < surface-3`；卡片一律 `surface-1 + 1px border + radius 8 + padding 16 + 默认零阴影`（有壁纸时玻璃 e1）。
- **Do** 把强调色留给信号：主操作、当前导航、焦点环、进度、选中条；一屏着色面积 ≤ 3%。
- **Do** 数字等宽（`tabular-nums`）：版本号、大小、速度、ETA、内存、退出码、PID。
- **Do** 用 4 的倍数间距与两级圆角（4 控件、8 卡片/浮层）；列表行 40、控件高 32/36、导航行 36。
- **Do** 用 8 级字号（11/12/13/14/16/20/24/26）与 400/500/600 字重建立层级：先尺寸，再颜色，最后字重。
- **Do** 让空态与错误态给"下一步"：空态一个主操作；错误一个结论 + 恢复动作。
- **Do** 给浮层 Acrylic 底 + 遮罩 + e3 阴影；浮层里主操作 ≤ 1；模糊/elevation 只在「有壁纸/浮层」两个场景出现。
- **Do** 图标用 24 网格 1.5 描边、14/16/20/24 尺寸、currentColor；语义状态才用语义色。
- **Do** 每处动效 150/200/250ms（exit 100ms）、只动允许的属性，并尊重 `prefers-reduced-motion` 与「动效=关闭」。
- **Do** 文案走 i18n key（中英成对）；空态用品牌母题树突线稿给"下一步"。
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
- **Don't** 用渐变做缩略图/装饰（外观包预览用纯色拼装）；**Don't** 在没有壁纸时做玻璃拟态。
- **Don't** 在卡片里再放圆角填充块（卡中卡）；选中行用整行高亮 + 2px accent 条，不加圆角卡片轮廓。
- **Don't** 让一张长页从头到尾只有一种间距（分区 24/40、分组 16、紧分组 8/4 要有节奏）。
- **Don't** 图标线宽/尺寸混用；**Don't** 用色块或 emoji 占位图标。
- **Don't** 空态只写"暂无数据"；**Don't** 错误只写"出错了"。
- **Don't** 在正文里铺官方 Minecraft 美术、把界面做成 HUD、用像素字体排正文。
- **Don't** 在列表里每行放一个填充主按钮（同屏 3–7 个主按钮 = 没有主按钮）。

### 页面巡检清单（Phase 2 子智能体的 10 条硬约束）

1. 页面必须用 `PageShell`；全页恰好一个 `h1`（24/600），禁止页面自写标题字号与页面 padding。
2. 只写自己页面的 CSS 文件（`ui/src/styles/pages-*.css`）；基础层（tokens/base/layout/components）一行不改。
3. 颜色只允许 `var(--ds-*)`；**不得出现** `--md-*`、`--ui-*`、`--gap-*`、`--text-*`、`--shape-*`、裸 hex 颜色（品牌标记除外）。
4. 卡片 = `surface-1` + 1px `border` + radius 8 + padding 16 + 默认 `box-shadow: none`（有壁纸时玻璃 e1）；禁止嵌套卡片与"描边 + 阴影"。
5. 间距只用 `--ds-space-1..9` 或 4 的倍数；控件高 32/36、列表行 40、导航行 36；圆角只用 4/8，无药丸按钮。
6. 字号只用 11/12/13/14/16/20/24/26，字重只用 400/500/600；数字容器必须 `tabular-nums`（`.tabular` / `.num`）。
7. 动效时长只用 150/200/250/100ms（`--ds-dur-fast/base/slow/exit`），只动 opacity/transform(≤6px)/background/border-color；无入场 stagger、无循环。
8. 强调色面积 ≤3%：每屏最多一个填充主按钮；其余动作用 secondary/text/ghost 降级；品牌绿只出现在标记里。
9. 图标只用 `ui/src/icons.tsx`，尺寸 14/16/20/24、1.5 描边、currentColor；需要新图标时在报告中列出，不改 `icons.tsx`（共享文件由 Phase 2C 负责）。
10. 空态必须给下一步动作（品牌母题树突线稿）；错误态必须给"结论 + 恢复动作"；加载态用 4 行以内的骨架、不用整屏 spinner；最小窗口 960×620 与 130% 字号下不得横向溢出。
