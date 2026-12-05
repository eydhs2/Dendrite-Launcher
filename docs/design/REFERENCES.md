# 设计参考与来源（REFERENCES）

> 读者：Phase 2 页面重构的子智能体，以及后续维护设计系统的工程师。
> 目的：说明 Graphite Instrument 这个世界**借了什么、为什么不借什么**，并保留上游来源与许可证，
> 因为参考仓 `.tools/design-refs/` 不进版本库（gitignore），结论必须留在入库文档里。

---

## 1. 本地参考仓：open-design（只读，未入库）

| 项 | 值 |
| --- | --- |
| 仓库 | [`nexu-io/open-design`](https://github.com/nexu-io/open-design)（本地 clone：`.tools/design-refs/open-design/`，**gitignored**） |
| 版本 | `open-design@0.27.4`（`package.json`） |
| 提交 | `de4359c6ee6b4f36f9585b7d6c146e26ccb7f2bf`（2026-12-03） |
| 许可证 | Apache-2.0（仓库根 `LICENSE`） |
| 使用方式 | 只读参考：`design-systems/<id>/` 下的 `tokens.css`、`DESIGN.md`、`design-tokens.json`、`components.html`、`preview/*.html` |
| 本体是否入库 | **否**。本文只摘录结论；未复制其代码、HTML、图片或品牌资产。 |

### 三个被参考的 design-system fixture

三者都是 open-design 的 **bundled curated fixture**（`manifest.json` → `source.type: "bundled"`，
`origin: "OpenDesign curated bundled fixture"`），随 open-design 以 Apache-2.0 分发：

| fixture | 本地路径 | 性质 | 我们借用的是 |
| --- | --- | --- | --- |
| `linear-app` | `design-systems/linear-app/` | Linear 品牌的设计语言整理（深色原生的项目管理工具） | 单一彩色强调 + 中性表面阶梯、用明度而非阴影做层级、6/8 圆角分工、三档字重 |
| `raycast` | `design-systems/raycast/` | Raycast（macOS 命令面板/启动器）的设计语言整理 | 冷调近黑画布、极细边界线、"交互色与品牌色分离"的思路、焦点环独立于装饰 |
| `trading-terminal` | `design-systems/trading-terminal/` | 交易终端类高密度深色面板的设计语言整理 | 高密度数据行、数字等宽、90–160ms 动效、表格行 40 级别密度 |

> **商标声明**：Linear / Raycast 及其品牌名、标识归各自所有者。本项目只借鉴其**版式与令牌结构的一般性经验**，
> 不复制 logo、图形、文案或独特组件外观；Dendrite 的视觉世界由用户拍板的 WORLD-BRIEF 定义。

---

## 2. 采纳清单（以及"改成了什么"）

所有采纳都经过 WORLD-BRIEF 的硬约束过滤；**与 WORLD-BRIEF 冲突的一律不采纳**。

### 2.1 表面与深度（来自 linear-app + raycast）

- **深色原生 + 冷调近黑画布**：linear `--bg #08090a`、raycast `--bg #07080a` → 我们的
  `--ds-canvas #0B0D0F`（WORLD-BRIEF 定值，比两者略亮、更中性）。
- **表面用明度台阶而不是阴影**（linear `--bg/#08090a → --surface/#191a1b`；raycast `--bg → --surface`）：
  → 我们的 `canvas #0B0D0F → surface-1 #121518 → surface-2 #171B1F → surface-3 #1E2328`，
  并规定**卡片零阴影**（这是 WORLD-BRIEF 的硬约束，与参考一致）。
- **1px 边界承担容器识别**（linear `border rgba(255,255,255,.08)`；raycast `.06`）：
  → 我们的 `--ds-border #242A30` 实色 + `--ds-border-soft` 62% 透明版；
  比参考更"实"，因为我们要在浅色主题下也成立（参考只有深色）。
- **浮层才允许阴影**（linear 深色下几乎不用阴影、raycast 用 ring 模拟深度）：
  → 我们的规则：中性容器零阴影；只有对话框/抽屉/toast 允许一层
  `0 12px 32px rgb(0 0 0 / .45)`。

### 2.2 强调色纪律（来自 linear-app + raycast）

- **一个系统只允许一根彩色**：linear 全灰 + 单一 indigo（`#5e6ad2`），raycast 灰 + 红色点缀 +
  蓝色专管交互。→ 我们的 **One Signal Rule**：全站唯一强调色钻石青 `#4FDCC0`，着色面积 ≤3%；
  草方块绿只属于品牌标记（"物品不是信号"）。
- **交互色与品牌色分离**：raycast 用蓝做 focus、红做品牌/危险；我们进一步收敛——
  只有一个信号 hue，但把"品牌绿 vs 交互青"作为**世界级分离规则**写进 DESIGN.md。
- **焦点环属于系统**（raycast 有独立 `--focus-ring`）：→ 我们 `--ds-focus-color`（深色=accent，
  浅色=压暗 accent）+ 2px outline + 2px offset；不依赖浏览器默认描边。

### 2.3 排版与数字（来自 linear-app + trading-terminal）

- **三档字重体系**（linear 400 / 510 / 590）：→ 我们 400 / 500 / 600（Segoe UI 无 510 变量字重，
  且 WORLD-BRIEF 禁止 700）；"510 的微妙强调"翻译成"500 用于标签/列表主行，600 只给标题"。
- **数字等宽**（trading-terminal 全表 tabular）：→ 我们 `.tabular` / `.num`，版本号/大小/速度/ETA/
  退出码/内存一律 `font-variant-numeric: tabular-nums`。
- **高密度列表行**（trading-terminal、linear 的列表密度）：→ 我们列表行 **40px**、
  导航行 36、控件高 28/32/36；这是 WORLD-BRIEF 的定值，参考只是佐证"桌面工具可以且应该更密"。
- **正文 13px 不是 16px**：三个参考都面向桌面高密度阅读（linear 16 但桌面应用密度高、
  trading-terminal 14、raycast 14/16）。→ 我们的正文 13（WORLD-BRIEF 定值），
  因为 1080×700 的目标窗口比这些产品的主窗口更小；辅助文字 12/11。

### 2.4 形状与动效（来自 raycast + trading-terminal）

- **克制的圆角阶梯**：linear 6（控件）/8（卡片）/12（面板）、trading-terminal 4/8/12。
  → 我们只取 4/6/8/10（WORLD-BRIEF 封闭集合，**禁止 ≥12**）。
- **短动效**：trading-terminal `90/160ms`、linear 150/200ms。→ 我们 120/160/180ms，
  曲线统一 `cubic-bezier(.2,.7,.3,1)`；参考的"做多段入场动画"**不采纳**（WORLD-BRIEF 禁止入场动画）。

### 2.5 文档方法（来自 open-design 自身）

- **"tokens.css 是规范、DESIGN.md 是语义说明"的分层**：我们照做——
  `ui/src/styles/tokens.css`（机器可读、唯一真相）+ `/DESIGN.md`（语义、规则、组件契约）。
- **fixture 的组件清单 + manifest 思路**：我们用它组织 DESIGN.md 的 Components 节
  （每个组件：形状 / 颜色 / 状态 / 用法），但不复制其 HTML/CSS。
- **`tailwind-v4.css` 的 `@theme` 映射**：**不采纳**——正是"一层别名套一层别名"造成了本项目
  旧 UI 的 `--md-*` / `--ui-*` 双令牌问题；新系统只有一套 CSS 变量，且不再使用 Tailwind。

---

## 3. 明确不采纳清单（及理由）

| 参考里的东西 | 出处 | 为什么不用 |
| --- | --- | --- |
| 紫/靛蓝品牌色作强调色 | linear-app | 品牌色属于 Dendrite（草方块绿是"物品"），交互信号由 WORLD-BRIEF 指定为钻石青 |
| 半透明白色边框（`rgba(255,255,255,.06)`） | linear-app / raycast | 浅色主题下会消失；改用实色 `#242A30` + 透明变体 `border-soft` |
| 12/16px 卡片圆角、86px 药丸 CTA | raycast / linear-app | WORLD-BRIEF 禁止 ≥12px 圆角与药丸按钮（12 条禁止项之一） |
| macOS 双层 ring 阴影、inset 高光模拟玻璃键 | raycast | 世界是"平面仪器"，不做玻璃/立体拟物；且 WORLD-BRIEF 规定卡片零阴影 |
| 大幅留白 + 大标题（marketing 尺度） | linear-app | 这是桌面工具（Operate），1080×700 下需要信息密度；参考的是其**密度**不是营销排版 |
| 渐变文字、彩色光晕、背景渐变 | linear-app / raycast tokens | WORLD-BRIEF 禁止清单第 1 条（渐变/发光/玻璃） |
| 入场动画、逐项 stagger、暖色 hero | trading-terminal / linear-app | WORLD-BRIEF 禁止（无入场动画、无 stagger、无无限循环） |
| 交易语义（红=跌、绿=涨）大面积使用 | trading-terminal | 我们的语义色只表示状态（成功/警告/错误），不表示行情；且不做大面积着色 |
| 图标库 / Web 字体 | linear-app / raycast | 项目自带 SVG 图标家族；字体只用系统栈（Windows 原生预期 + 零加载闪烁） |

---

## 4. 参考没有覆盖、由 WORLD-BRIEF 决定的部分

- 调色板的**全部具体色值**（石墨表面、钻石青、语义色、浅色映射）。
- 字号 7 级（11/12/13/14/16/20/26）与间距 9 级（4…56）的封闭集合。
- 圆角 4 级（4/6/8/10）、控件高度 28/32/36、列表行 40、导航行 36。
- 页面骨架（标题栏 40 + 侧栏 216 + PageShell + max 1120）。
- 组件语言（主/次/幽灵按钮、卡片、输入、分段、状态点、进度、提示条、对话框、空态、骨架屏）。
- 12 条禁止项与"品牌绿 vs 交互青"的分离规则。
- 动效 120/160/180ms 与 `prefers-reduced-motion` 归零。

实现位置：`ui/src/styles/tokens.css`（令牌）+ `/DESIGN.md`（规范与契约）+
`ui/src/design/**`（页面骨架组件）。**三者冲突时以 tokens.css 的值为准、以 DESIGN.md 的规则为准**，
并在此之前的最高权威是 `docs/design/WORLD-BRIEF.md`（用户拍板）。
