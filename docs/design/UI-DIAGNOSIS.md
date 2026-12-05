# Dendrite Launcher · UI 诊断：AI 味 / 怪异感的可验证来源

> ⚠️ DEGRADED: single-context (delegated read-only run)
> Method: A（设计/结构审查，本上下文串行执行）· B（impeccable 确定性检测器 + Edge headless 截图/计算样式探针）。
> 未写 `.impeccable/critique/` 快照：本任务为只读委托，交付物固定为本文档 + `docs/design/diagnosis/`。
> `Questions skipped: delegated run`
>
> 目标：在重构前回答「AI 味具体来自哪里、怪异感具体是什么」，每一条都必须能指到文件/选择器/截图。
> 模式判定：**Operate**（用户来完成任务：扫读性、一致性、原生预期优先，品牌只活在细节里）。
> 本文档不写实现，只给证据与一句话修复方向。

---

## 0. 结论先行

**「AI 味」不是配色土，也不是某个按钮难看。它由三件事叠加：**

1. **主题引擎是断的**：运行时生成的 M3 颜色角色里，`surface` 系列 7 个角色在深色下、5 个在浅色下根本没有值（CSS 变量字面量是 `undefined`）。于是全站没有「页面底色」这种东西，页面背景实际是 WebView 画布默认色，而卡片是另一个近黑色——**卡片比页面更暗**，层级倒置，整个界面糊成一块没有设计的灰板。弹窗、搜索框也因此透明。
2. **两代视觉体系叠在同一份样式里**：`styles.css` 5,933 行，文件尾部再用「内容平台式外观（2026-11 UI 重做）」整段覆盖前半段的同名规则（`.page`、`.page-header h1`、`.title-bar`、`.nav-rail`、`.ui-card`、`.quick-link` 各定义两次）；同时 `.panel` / `.card` / `.ui-card` 三套卡片原语、`--md-*` / `--ui-*` 两套令牌（引用数 455 : 294）并存。结果不是"统一风格"，而是"两种风格各出现一半"。
3. **把 Operate 工具界面当成内容平台/消费产品来做**：品牌问候 hero（"晚上好，Steve"）+ eyebrow（"启动中心"）+ 指标卡（4 / 1420 ms / Java 21）+ 等大图标卡网格 + 巨型渐变 CTA + 每行一个主色按钮。任务流被拆成一堆同样重的卡片，用户要自己重新建立"先干什么"。

**一句话：怪异感 = 没有页面底色 + 卡片比页面暗 + 两种视觉体系各留一半；AI 味 = 内容平台的装饰语法（问候/eyebrow/指标/等大卡片/发光主按钮）被套在桌面工具上。**

### P0 / P1 摘要

| 级别 | 条数 | 摘要 |
|---|---|---|
| **P0** | 4 | ① 页面 surface 令牌失效，底色=画布 `#121212`、卡片 `#030303`（1.10:1）层级倒置；② 所有 `.dialog` 无底色（`--md-surface-container-high: undefined`），微软登录向导/退出排查面板文字与页面互相穿透、不可读；③ 崩溃排查面板三层文字叠压 + 8 个动作挤在半透明面板里，是失败恢复主路径却最不可读；④ `.content-search` 等输入面透明：下载/安装页搜索框没有可见输入区域。 |
| **P1** | 8 | ① 页面标题四套规格（30/700、27/600、28/400、26/700）；② 三套卡片原语 + 同屏两种表面；③ 单页 10 种按钮变体、高度 26–88px、圆角 8/10/16/999/50%；④ 主次失衡（账户页 3 个同权重主按钮、下载/可安装 Java 行都是填充"安装"）；⑤ 语义色不可信（success=品牌色、warning=蓝 tertiary）；⑥ 图标单线宽 1.85 覆盖 16 种尺寸 + 10px 功能文字；⑦ 12px 小字主导 vs 大块空白两极分化、路径中文断行；⑧ 卡片边界 1.1–1.2:1，扫读只剩灰字。 |

---

## 1. 诊断范围、环境与复现

| 项 | 值 |
|---|---|
| 源码 | 工作区 HEAD；`ui/dist` 构建于 2026-12-05 16:57（晚于所有 `ui/src` 修改） |
| 运行尺寸 | **1080×700**（`ui/src-tauri/tauri.conf.json` `app.windows[0]` 默认值）；最小窗口 960×620 另测 |
| 默认外观 | `scheme=dark`、种子色 teal `#00696D`、无壁纸、`navStyle=labeled`、`density=comfortable`（`ui/src/theme.tsx` `DEFAULT_APPEARANCE`） |
| 数据 | 浏览器预览垫片 `ui/src/dev-browser.ts` 注入的自洽演示数据（与真实 Core 无关） |
| 检测器 | `.dsh/skills/impeccable/scripts/impeccable.cmd detect`（源码扫 1 次 + 渲染页扫 14 次） |
| 截图 | Edge headless + CDP（`Page.captureScreenshot`），1080×700 DPR1；所有页面/弹窗状态见 §11 |
| 只读约束 | 未修改 `ui/src/**`、`core/**`、`ui/src-tauri/**`；仅写 `docs/design/` |

复现要点：

```powershell
node scripts/serve-dist.mjs ui/dist 4175          # 生产构建静态托管
.dsh/skills/impeccable/scripts/impeccable.cmd detect --json ui/src
.dsh/skills/impeccable/scripts/impeccable.cmd detect --json --no-config --viewport 1080x700 "http://127.0.0.1:4176/?page=home"
```

渲染页检测使用 `ui/dist` 的**只读副本**（`.workbuddy-ai/diag/dist-stateful/`，仅在 `<head>` 注入一行
`localStorage.setItem("dendrite.terms.accepted", …)`），目的是越过首次启动条款门槛、扫到真实页面；
除该状态种子外不改任何 HTML/CSS/JS。设置页需要 `&tab=`，通过同目录 `tab-*.html` 跳转页进入。

**已知不适用/不采信的证据：**

- 浏览器预览垫片缺少 `list_loader_versions` 命令，安装页会显示红条 `模式: 命令 list_loader_versions 不可用`。
  这是 `dev-browser.ts:1472` 的 `default: return Promise.reject(...)` 造成的**预览专属**报错，不是产品缺陷，本报告不计入。
- 未启动真实 Tauri/WebView2（`gradle` 构建目录被其它进程占用），因此"画布默认色"是在 headless Edge 中实测的机制，
  WebView2 的渲染值可能略有差异；但 `theme.tsx:552 root.style.colorScheme = resolved` 会强制 dark/light，
  机制一致，结论不受影响。
- 检测器的 33 条 `low-contrast` 有 30 条是误报，**误报原因本身就是 P0-1**（页面没有背景色，检测器回退按白色底计算）。逐条分析见 §3.4。

`impeccable context` 结果：本项目无 `PRODUCT.md`/`DESIGN.md`（`NO_PRODUCT_MD`），按技能对"已存在代码上的 scoped 诊断"的规定，
直接以代码与渲染结果为上下文执行，未阻塞、未补写 `PRODUCT.md`。已按要求先读 `reference/critique.md`、`reference/critique-rubric.md`、`reference/craft-floor.md`。

---

## 2. Design Health Score

### 2.1 Nielsen 十项（Operate 模式，全部适用，满分 40）

| # | Heuristic | 分数 | 关键问题（得分依据） |
|---|---|---|---|
| 1 | Visibility of System Status | 3 | Core 状态常驻、安装有百分比/阶段、诊断有结论；但弹窗透明导致"哪里是浮层"本身不可见；toast 覆盖刚出现的结论正文 |
| 2 | Match System / Real World | 2 | 大量内部词直接上屏：`java/unsupported-class-version`、`crash-tree-v1`、`apiRoot / yggdrasil`、`UUID b50ad385…`、`DENDRI…` 环境变量名；中文主界面夹生 |
| 3 | User Control and Freedom | 3 | 关闭/取消/返回下载都在；但透明弹窗里关闭按钮没有可识别的承载面 |
| 4 | Consistency and Standards | 1 | 页面标题 4 套规格、卡片 3 套原语、圆角单页 7–9 种、按钮高度 26–88px、两套令牌两层规则 |
| 5 | Error Prevention | 2 | 代理/应用 ID 有格式校验、危险操作有确认；但"安装/下载"每行都是主色按钮，误点概率高 |
| 6 | Recognition Rather Than Recall | 2 | 侧栏有文字标签是优点；但首页/设置大量"图标 + 一句 12px 解释"的卡片，扫描路径靠猜；下载页每个版本行都要读一遍"安装" |
| 7 | Flexibility and Efficiency | 2 | 有深链接与页内快捷入口；未发现键盘快捷键/批量操作；安装页主操作在折叠线下，必须滚动 |
| 8 | Aesthetic and Minimalist Design | 1 | 卡片墙、等大快捷卡、重复信息（1.21.4 至少出现 4 次）、大块空卡片；视觉重量平均分配 |
| 9 | Error Recognition & Recovery | 2 | 崩溃诊断确实给结论/置信度/判定路径（好）；但结论卡与toast、页面三层文字互相遮挡，恢复动作有 8 个 |
| 10 | Help and Documentation | 2 | 关于页/条款/内联说明齐全；但以大段技术散文形式塞进设置卡，不是任务型帮助 |
| **合计** | | **20/40（50%）** | **Acceptable 下沿 / 接近 Poor**：能完成任务，但界面本身在持续制造摩擦 |

### 2.2 认知负荷（critique-rubric 8 项）

失败 4 项 → **高认知负荷（critical fix needed）**：

- ❌ **单一焦点**：首页同屏有实例列表、hero、4 张等大快捷卡、巨型启动按钮；没有唯一视觉落点。
- ❌ **视觉层级**：卡片、12–13px 文字、1px 描边、单一级灰面 → 没有"先看哪里"的答案（§4 P0-1）。
- ❌ **决策点选项数**：账户页 3 个同权重主按钮 + 两个卡片列表；安装页同屏 4 组决策（版本/加载器/目标/内存）。
- ❌ **渐进披露**：除设置→下载的"展开镜像映射明细"外，几乎全部信息平铺；条款页把完整法律文本铺在唯一屏里。
- ✅ 分组、一次一件事、工作记忆、可识别性：基本合格（侧栏分组、页签化设置、字段标签都在）。

### 2.3 设计专属性判定

**Category-interchangeable（可被任意"AI 深色仪表盘"替换）。** 把草方块图标和 Steve 头像拿掉，这套界面可以是任何
SaaS 控制台/资源管理器。Minecraft/启动器的领域特征（版本-加载器-实例-账户的关系、启动前检查、崩溃日志）
没有被翻译成视觉结构，只出现在文案和图标素材里。品牌在 Operate 模式里"只应活在细节"，但当前连细节也没有给出立场：
主色是 M3 默认种子色推导、按钮是通用 M3 语汇、形状是通用 16px 圆角卡片。

### 2.4 该保留的优点（重构时不要丢）

1. **颜色关系本身是克制的**：全站主要文字色只有 4 个值（`#dcdede` / `#b6c0c0` / `#86cccf` / `#001b1d`，另有 2 个容器内文字色），
   没有五颜六色的强调色滥用；主色只出现在关键动作与选中态。问题在「表面层级」，不在「花」。
2. **图标是同一个手绘 SVG 家族**（`ui/src/icons.tsx`，全部 `stroke=currentColor`），没有混入 emoji/图标字体；
   实例图标用真实草方块/加载器原始 PNG，像素不糊（`InstanceIcon` `object-fit: contain; pixelated`）。
3. **关键流程有真实反馈**：安装有阶段文案 + 百分比（18c/18d）、崩溃诊断输出结论/置信度/判定路径（19）、
   Core 连接状态常驻标题栏（所有截图）。这是 Operate 模式正确的方向，重构应保留。

---

## 3. 检测器结果（Assessment B：确定性证据）

### 3.1 运行清单

| # | 扫描对象 | 模式 | 命中 |
|---|---|---|---|
| 1 | `ui/src`（TSX/TS/CSS 递归，跟随 `main.tsx` import） | 源码正则 | 3 |
| 2–9 | `?page=home / instances / download / install / accounts / crash / terms / about` | URL 渲染 1080×700 | 25 |
| 10–14 | `tab-personalization / general / download / accounts / java`（跳转页） | URL 渲染 1080×700 | 15 |
| **合计** | **15 次扫描（14 个渲染状态 + 1 次源码）** | | **43 条** |

### 3.2 规则统计（最频繁 → 最少）

| 规则 | 名称 | 条数 | 严重度 | 真/误报 |
|---|---|---|---|---|
| `low-contrast` | 文本对比度不足 | **33（76.7%）** | 30 warning + 3 advisory | **30 误报**；3 条 advisory（占位符 4.2:1）为真 |
| `undersized-ui-text` | 功能性文字 < 11px | 4 | warning | **真**（Java 页 `.java-runtime-score-label` "适配" = 10px） |
| `nested-cards` | 卡中卡 | 3 | warning | **真**（账户行嵌在账户卡内 ×2；Java 候选行嵌在卡内 ×1） |
| `side-tab` | 圆角框单侧色条 | 2 | warning | **真**（`styles.css:2707` `.finding-card` 结论卡 `border-left:4px`；`styles.css:5252` `.exit-finding` 结论块 `border-left:3px`——两处都在崩溃诊断链路里，见 19/17c） |
| `bounce-easing` | 回弹曲线 | 1 | advisory | **真但未渲染**（`index.css:206` 更新气泡 `cubic-bezier(0.34,1.56,0.64,1)`，`.anim-bubble` 无任何 TSX 引用） |

> 检测器会对同规则同文件做合并（snippet 里出现 `(and 31 more)`），所以 33 条 low-contrast 背后实际不止 33 个元素；
> 条款页一行就合并了 31 个实例。

### 3.3 逐页命中矩阵

| 状态 | 命中 | 构成 |
|---|---|---|
| home | 3 | low-contrast ×3（全误报） |
| instances | 3 | low-contrast ×3（全误报） |
| download | 3 | low-contrast ×3（2 误报 + 1 占位符真） |
| install | 5 | low-contrast ×5（3 误报 + 2 占位符真） |
| settings · personalization | 2 | low-contrast ×2（误报） |
| settings · general | 2 | low-contrast ×2（误报） |
| settings · download | 2 | low-contrast ×2（误报） |
| settings · accounts | 2 | low-contrast ×2（误报） |
| settings · java | 7 | low-contrast ×2（误报）+ nested-cards ×1 + undersized-ui-text ×4（真） |
| accounts | 4 | low-contrast ×2（误报）+ nested-cards ×2（真） |
| crash | 2 | low-contrast ×2（误报） |
| terms | 3 | low-contrast ×3（误报，含"and 31 more"） |
| about | 2 | low-contrast ×2（误报） |
| `ui/src` 源码 | 3 | side-tab ×2（`styles.css:2707/5252`）+ bounce-easing ×1（`index.css:206`，advisory） |

**13 条真阳性 / 30 条误报（均为 low-contrast）。**

### 3.4 误报分析：为什么 30 条 low-contrast 反而是 P0 的证据

检测器原始片段（每页都重复出现）：

```
1.4:1 (need 3:1)   — text #dcdede on #ffffff
1.9:1 (need 4.5:1) — text #b6c0c0 on #ffffff
1.8:1 (need 4.5:1) — text #86cccf on #ffffff
```

`#dcdede / #b6c0c0 / #86cccf` 正是本主题实际写入的 `onSurface / onSurfaceVariant / primary`；
`#ffffff` 是检测器在"整条祖先链都没有背景色"时回退的假设底色。
**页面真的一点背景色都没有**（`html/body/.app` 计算值均为 `rgba(0,0,0,0)`，见 §4 R1），
所以检测器把暗色文字当成了白底文字。人工复核的真实对比度是 **10–15:1（达标）**，见附录 B。

反过来，真实存在的低对比问题只有两类，检测器也抓到了：
- 输入占位符 4.21:1（`#707171` on `#030303`，"搜索版本号…""例如：1.20.1 生存"）；
- 卡片/描边边界 1.10–1.24:1 —— 检测器的 `low-contrast` 只管文字，**所以这条它漏了**，由渲染像素采样补上（§4 R1、附录 B）。

---

## 4. 三个根因（带可复核证据）

### R1. 主题引擎断链：M3 颜色角色大面积 `undefined`，全站没有"页面底色"

**机理**：`ui/src/theme.tsx` 用 `tonalPalette()` 按固定 tone 阶梯生成颜色，再把角色写到 `--md-*`。

- `theme.tsx:120`：`const TONES = [0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 95, 99, 100]`
- 但 `deriveRoles()` 引用了 `neutral[4] / [6] / [12] / [17] / [22] / [24] / [87] / [92] / [94] / [96] / [98]`
  ——**这 11 个 tone 不在 TONES 里**，`tonalPalette()` 不会生成它们，取值为 `undefined`。
- `theme.tsx:526-529` 不判空，直接 `root.style.setProperty("--md-surface", undefined)`，
  CSS 自定义属性的值于是变成**字符串 `"undefined"`**（不是"未定义"，`var()` 的 fallback 不会生效）。

用原函数逐角色重放（`.workbuddy-ai/diag/derive-theme.mjs`）得到：

| scheme | 值为 `undefined` 的角色 |
|---|---|
| **dark**（默认） | `surface`、`surfaceDim`、`surfaceBright`、`surfaceContainerLowest`、`surfaceContainer`、`surfaceContainerHigh`、`surfaceContainerHighest`（7 个） |
| **light** | `surfaceDim`、`surfaceBright`、`surfaceContainerLow`、`surfaceContainer`、`surfaceContainerHigh`（5 个） |

渲染页实测（Edge headless CDP `getComputedStyle`）：

```
--md-surface                = "undefined"
--md-surface-container      = "undefined"
--md-surface-container-high = "undefined"
--ui-background             = "undefined"   (index.css:  var(--md-surface, #0f1113) —— 定义了就不会回落)
```

**后果 A：页面底色是 WebView 画布色，不是设计色。**
`styles.css:62 body { background: var(--md-surface) }`、`styles.css:104 .app { background: var(--md-surface) }`、
`styles.css:3334 body,.app { background: var(--ui-background) }` 三层全部无效 → 透明。
`theme.tsx:552` 又设置了 `root.style.colorScheme = resolved`，于是 Chromium 用**画布默认深色**填充裸画布。
1080×700 截图采样（`01-home.png`）与 CDP 探针：

| 区域 | 实测色 | 说明 |
|---|---|---|
| 页面内容区 | `#121212` | 画布默认深色，不是项目令牌 |
| 卡片 `.ui-card` | `#030303` | `--md-surface-container-low`（tone 10） |
| 标题栏 | `#040404` | `color-mix(surface-container-low 92%, transparent)` 叠在画布上 |
| 侧栏 | `#050505` | 同上 85% |
| 卡片 1px 描边 | ≈`#171e1e` | `color-mix(outline-variant 60%)` |

**卡片比页面更暗**，对比 **1.10:1**；描边 vs 卡片 ≈**1.22:1**（非文本 UI 边界建议 ≥3:1）。
这就是用户说的"说不上来的怪异"：它不是"太黑"，而是**黑色之间没有设计关系**——正常界面的卡片应该比页面亮，
这里是反的；而且全屏只有 1.1:1 的差，等于一层纸。

**后果 B：任何用 `--md-surface-container-high` 的组件都变成透明或近透明。**
至少包括：`.dialog`（`styles.css:1102`，见 P0-2）、`.content-search`（`styles.css:4850`，见 P0-4）、
`.terms-gate-panel`（`styles.css:4764`）、`styles.css:3082/3089/5233/5322/…` 等 10+ 处。
**仓库里已经有人踩过这个坑并写进了注释**：

```css
/* styles.css:4757-4771 —— .terms-gate-panel */
/* 实测：--md-surface* 在这个作用域未定义，背景会算成 rgba(0,0,0,0) 变全透明。
   卡片用的是 --ui-card，这里跟它对齐，并保留硬编码兜底。 */
background: var(--ui-card, #ffffff);
```

首次启动条款门槛因此被单独打了补丁（14 截图可读），但**同一个 bug 的其余受害组件（弹窗、搜索框）没打**。

### R2. 两代视觉体系叠加：同一文件里整段覆盖，三种卡片、两套令牌并存

`ui/src/styles.css` **5,933 行**，同一批选择器被定义两次，后一次是 2026-11 的"内容平台式外观"整段覆盖：

| 选择器 | 第一次 | 第二次（覆盖） | 差异 |
|---|---|---|---|
| `.page` | 434 行 `padding: 24px 28px` | 5695 行 `padding: 24px 32px` | 内边距 +4px |
| `.page-header h1` | 451 行 `var(--text-2xl)` = 28px | 5684 行 `30px` | 字号/字距变 |
| `.title-bar` | 162 行 `height:44px; background: 容器低` | 5701 行 `height:48px; background: 92% 透明` | 变高 + 半透明 |
| `.nav-rail` | 279 行 `background: 容器低` | 5706 行 `85% 透明` | 变半透明 |
| `.page-subtitle` | 457 行 `max-width:560px` | 5690 行 `max-width:680px` | 行宽变 |
| `.quick-link` / `.ui-card` | 1480 / 3339 行 | 3634 / 5667 行 | 形状与描边覆盖 |

**三种卡片原语同时存在**（截图里能直接看出不同内距/描边）：

- `.panel`（`styles.css:474`）：`--md-surface-container-low` + 16px 圆角，无内距；
- `.card`（`styles.css:479`）：同上 + 16px 内距 + flex 间距；
- `.ui-card`（`styles.css:3339`，`DESIGN_TOKENS.md` 规定"必用"）：`--ui-card` + 24px 内距 + 1px `--ui-border-soft`；
- 另有 `.content-card` / `.instance-card` / `.account-row` / `.finding-card` 各自定义表面与描边。

实测同一页（设置 · 通用）**同时出现两种卡片表面**：
`rgb(3,3,3)`（不透明）与 `color(srgb 0.8627 0.8706 0.8706 / 0.08)`（白 8% 透明）各 8–10 个元素。
一个界面里两种"卡片"语义，正是"AI 拼装感"的直接来源。

**两套令牌并存且语义互相打架**：

- `index.css :root` 定义 30 个 `--ui-*`，深色块再重定义 16 个；
- `styles.css` 中 `var(--md-*)` 引用 **455 次**，`var(--ui-*)` **294 次**；
- `--ui-success: var(--md-primary)` → **"成功"就是品牌主色**；`--ui-warning: var(--md-tertiary)` → teal 种子推导出的
  tertiary 是 **`#abbfdf`（蓝色）**，不是警示色；`--ui-disabled-text: var(--md-outline)` 同样被映射到普通描边色。
  于是"成功/警告/主色/选中"在视觉上无法区分，用户只能靠文字读状态。
- `--ui-background: var(--md-surface, #0f1113)` 的 fallback 因为 R1 永远不触发——两套令牌不是冗余保险，而是同一条断链的两端。

### R3. Operate 工具被做成内容平台：信息按"卡片语法"平铺，而不是按任务流

证据（截图与代码同源）：

1. **品牌问候 hero + eyebrow**：首页 `home-eyebrow` 写死"启动中心"，下面是"晚上好，Steve"+ 一句副标题
   （`Home.tsx`）。这是消费产品的问候模板，对"启动游戏"这个任务零信息量，却占了首屏最高权重（01-home）。
   检测器规则 `kicker-above-heading` 描述的正是这种"标题上方的小标签"形态（中文非大写所以没被自动命中，人工确认成立）。
2. **指标卡模板**：Java 页"运行时概览"= 4 / 1420 ms / Java 21 三个大数字 + 每格 11px 小标签（09/09c），
   命中 craft-floor "hero-metric template: big number, small label, supporting stats"。
3. **等大图标卡当页面结构**：首页 4 张 2×2 快捷卡（实例管理/资源下载/Java 运行时/崩溃诊断)，
   实例页 3 张等大实例卡 + 虚线新建卡——正是 craft-floor 明确"Refuse"的
   "Same-size cards of icon plus heading plus text as the page structure"。
4. **巨型渐变 CTA**：`.launch-btn` 用 `linear-gradient(135deg, primary, primary×tertiary)` +
   `box-shadow: 0 6px 22px primary 34%`，hover 提到 40%（`styles.css:1599-1613`），
   在深色近黑底上是一块发光薄荷绿长条——Operate 界面的主操作应该是明确、安静、可预期的，不是营销页的 CTA。
5. **页面骨架不统一**：首页没有 `.page-header`（用 hero 代替），其它页有；设置页在页面内再放一层"设置导航卡"；
   条款页是文档流（28px/400 标题），关于页用 26px/700 品牌卡；同一产品里"标题"有四种排版（见 P1-1）。
6. **主次不分**：账户页三个按钮（添加认证服务器/添加离线账户/微软正版登录）全部填色同权重；
   下载页 7 行版本每行一个填色"安装"；Java 页每行一个填色"安装"——屏幕上同时存在 4–7 个"主按钮"。

---

## 5. P0 清单（阻断可用/可信）

### P0-1 页面没有底色：深色下页面 = 画布 `#121212`，卡片 = `#030303`，层级倒置

- **位置**：`ui/src/theme.tsx:120`（TONES 缺 tone）→ `styles.css:62/104/3334`（`background: var(--md-surface)` / `var(--ui-background)`）
- **现象**：`html/body/.app` 计算背景全为 `rgba(0,0,0,0)`；页面露出 WebView 画布默认色 `#121212`，
  卡片 `#030303` 反而更暗；标题栏 `#040404`、侧栏 `#050505`，四层"黑"之间只有 1.0–1.1:1 的差。
- **证据**：附录 B 像素/对比度表；`01-home.png`、`02-instances.png`；检测器 30 条 `#ffffff` 误报（§3.4）。
- **为什么算问题**：Operate 模式的第一可读性来自"表面分层"（页面 < 卡片 < 浮层）。当前分层方向是反的且几乎为零，
  用户无法靠背景判断"哪些是一个组"，只能逐个读 12px 灰字——这就是全站"糊、平、怪"的直接来源。
- **修复方向（一句话）**：把运行时颜色角色的 tone 集合补全并加空值保护，使页面/卡片/浮层三级表面是设计值且逐级变亮。

### P0-2 所有弹窗无底色：底层页面文字穿透，微软登录向导与退出排查面板不可读

- **位置**：`.dialog` `styles.css:1096-1105`（`background: var(--md-surface-container-high)` = `undefined`）；
  `styles.css:1079-1088` 遮罩只有 `color-mix(scrim 52%, transparent)`；`ui/src/accounts` 向导 / `pages/ExitReport.tsx`
- **现象**：弹窗只剩 28px 圆角和一圈 `0 18px 60px` 阴影，面板本身透明。账户页弹窗与下方"账户列表"文字完全重叠；
  退出排查面板与首页标题、实例卡、搜索框文字互相穿透（见 15/15c/16/17/17b/17c）。
- **证据**：CDP 实测 `.dialog` → `background-color: rgba(0, 0, 0, 0)`；截图 `15-msa-wizard-open.png`（"本机自动回调（推荐）"卡片上
  压着底层 `Steve 离线 · UUID…` 文字）、`17-crash-exit-report.png`（"游戏意外退出"标题与底层"启动中心/晚上好，Steve"重叠）。
- **为什么算问题**：这两个弹窗分别承载"登录正版账号"和"游戏崩溃后怎么办"——都是高价值、高焦虑时刻；
  文字互相穿透等于转盘式不可读，用户第一反应是"启动器坏了"。
- **修复方向（一句话）**：浮层使用**不透明**的 surface-高角色并保证暗色下与页面有可辨差异，遮罩负责压暗而不是代替面板底。

### P0-3 崩溃排查面板：失败恢复主路径被三层文字 + 8 个动作压垮

- **位置**：`ui/src/pages/ExitReport.tsx`（`.dialog` + `.exit-facts` / `.exit-finding` / `.exit-actions`）；
  截图 17/17b/17c
- **现象**：在 1080×700 中，面板内同时出现：事实区（退出码/时长/版本/内存）、结论区（左 4px 红条）、
  8 个"排查动作"按钮、可折叠原始日志；**面板外**还有首页标题/实例列表，**面板上**还有一条 toast
  （"分析完成：主结论 …"）。三层文字在同一像素区叠加，截图里没有任何一段正文能连续读。
- **证据**：`17c-exit-report-closeup.png`；CDP 探针实测 `.dialog` 背景 `rgba(0,0,0,0)`、`position: fixed; z-index: 90`
  （向导态面板 620×288；排查面板在 1080×700 下被内容撑到接近全宽、只能靠阴影辨边）；
  `17-crash-exit-report.png` 中 toast 覆盖结论正文。
- **为什么算问题**：这是"游戏刚崩、用户最想被安抚"的界面，却变成信息量最大的界面；8 个动作没有主次，
  用户无法判断"先做哪一个"，失败恢复直接卡死。
- **修复方向（一句话）**：弹窗先给**一个**结论 + **一个**首要动作，其余动作收进次级列表；不透明面板，并禁止 toast 落在结论区。

### P0-4 输入面透明：下载/安装页的搜索框没有可见的输入区域

- **位置**：`.content-search` `styles.css:4842-4854`（`background: var(--md-surface-container-high)` = `undefined`，`border: 1px solid transparent`）；
  `pages/Download.tsx`、`pages/InstallGame.tsx`
- **现象**：搜索框只剩一个放大镜和占位符（"搜索版本号…"），既无底色也无边框，看起来像工具栏里的一行文字，不像可输入控件。
  深色与浅色下都如此（浅色 `surfaceContainerHigh` 同样 `undefined`）。
- **证据**：`03-download.png` / `03c-download-toolbar-closeup.png`（工具栏中段只有放大镜 + 灰色占位文字）；
  占位符本身对比度 4.21:1，低于 4.5:1（检测器 advisory 命中）。
- **为什么算问题**：Operate 桌面工具里"搜索版本"是资源下载/安装的主入口，输入区不可见会直接让人找不到入口；
  这也是"AI 味"的典型观感——控件只剩文字，没有可操作表面。
- **修复方向（一句话）**：给搜索框一个不透明的输入面（跟随主题的 surface 低角色）和可见的边界，占位符提到 4.5:1 以上。

---

## 6. P1 清单（明显掉价，重构必改）

### P1-1 「页面标题」有四套规格，同一产品没有唯一答案
- **位置**：`.page-header h1`（30px/700，`styles.css:5684`，覆盖了 451 行的 28px/700）、
  首页 `.home-greeting h1`（27px/600，实测）、条款 `.terms-doc h1`（28px/400）、关于页品牌 h2（26px/700）
- **证据**：`01-home` vs `02-instances/05-settings` vs `12-terms` vs `13-about`；CDP `h1` 实测 27/30/28、weight 600/700/400。
- **为什么算问题**：页面标题是 Operate 界面最强的方位锚点，四种规格等于四个产品；用户每切一页都要重新校准层级。
- **修复方向**：全站只保留一套页面标题角色（一个字号/字重/字距），首页、文档页、关于页都复用或显式声明为不同层级。

### P1-2 三套卡片原语 + 同屏两种表面
- **位置**：`.panel`（styles.css:474）、`.card`（479）、`.ui-card`（3339/5667）；`.content-card`/`.instance-card`/`.account-row`/`.finding-card` 各自造面
- **证据**：设置·通用页实测两种卡片底色并存（`rgb(3,3,3)` ×10 与白 8% ×8）；`06/09` 截图里同页既有实心黑卡也有半透明卡。
- **为什么算问题**：卡片是这套界面唯一的"分组语法"；三种内距（0/16/24）、两种表面让"同类信息不同样"，学习成本翻倍。
- **修复方向**：收敛为一种卡片原语 + 一个紧凑变体，表面色只来自一个 surface 角色。

### P1-3 控件尺寸与圆角不守阶梯：单页 10 种按钮变体
- **位置**：首页 CDP 实测按钮变体：`title-account`(h38,r999)、`core-pill`(h28,r999)、`window-btn`(h30,r8)、
  `nav-item`(h38,r10)、`icon-btn`(h34,r8)、`inst-row-star`(h26,r50%)、`btn-text`(h36,r999)、
  `quick-link` 卡片按钮（同 class 却 h88 / h72）、`launch-btn`(h76,r10)。
- **证据**：附录 B 按钮表；`.quick-link` 的两个实例高度不同（`01-home` 中 88px vs 72px）；控件高度合计 26–88px。
- **为什么算问题**：桌面工具的用户会"体感"控件高度是否一致；26–76px 无阶梯 + 6 种圆角会让每个按钮都像另一个组件库来的。
- **修复方向**：建立 2–3 档控件高度（如 32/40/48）+ 一档圆角，所有按钮/标签/胶囊从同一组 token 取值。

### P1-4 主次失衡：同屏 3–7 个"主按钮"
- **位置**：`10-accounts`（添加认证服务器 / 添加离线账户 / 微软正版登录 三个填色按钮）；
  `03-download`（每行版本一个填色"安装"）；`09-settings-java`（每行运行时一个填色"安装"）
- **证据**：截图 `10-accounts.png`、`03-download.png`、`09-settings-java.png`；这些按钮与"启动游戏"同色同重量。
- **为什么算问题**：主色填充在 Operate 模式里代表"现在最该点的那个"。每行都是主按钮 = 没有主按钮，误点与犹豫都会上升。
- **修复方向**：页面级只保留一个填充主操作；列表行内改用文字/描边动作，hover 才提级。

### P1-5 语义色不可信：success = 品牌色，warning = 蓝色
- **位置**：`ui/src/index.css:12-28`：`--ui-success: var(--md-primary)`（L25）、`--ui-warning: var(--md-tertiary)`（L23）、
  `--ui-accent: var(--md-primary)`；teal 种子推导下 `--md-tertiary: #abbfdf`（蓝）
- **证据**：附录 A 令牌表（`--ui-success` 与 `--ui-primary` 同为 `#86cccf`；`--ui-warning` = `#abbfdf`）。
- **为什么算问题**：状态色一旦同时承担品牌与语义，两种信息就用同一种视觉语言表达；用户无法快速扫出"哪行出了问题"。
- **修复方向**：状态色（成功/警告/错误/信息）与品牌主色分离，各自固定 hue，不跟随种子色漂移。

### P1-6 图标：单线宽 1.85 覆盖 10–54px 共 16 种尺寸；10px 功能文字
- **位置**：`ui/src/icons.tsx`（唯一 `strokeWidth={solid ? 0 : 1.85}`）；TSX 中 `size=` 统计：10/12/13/14/15/16/17/18/19/22/26/30/32/40/44/54；
  `.java-runtime-score-label` 10px（检测器 4 条 `undersized-ui-text`）
- **证据**：`09-settings-java.png`（"适配"小到像角标）；`09c-java-metrics-closeup.png`；图标尺寸统计见附录 B。
- **为什么算问题**：线宽固定时，小图标描边占比过大显糊、大图标过细显弱；16 种尺寸说明"图标尺寸"没有阶梯，只能就地拍脑袋。
- **修复方向**：定义 3 档图标尺寸并让描边随尺寸补偿；10px 功能文字提升到 11–12px。

### P1-7 密度两极分化：12px 小字主导 vs 大块空卡片
- **位置**：设置页字号分布 12px×49 / 13px×33（全站正文基准 13px，`--text-sm` 12px 被当作默认注释尺寸）；
  首页左栏卡片宽 260px、高 604px，只放 3 行实例；崩溃诊断页内容只占上 2/3、下方约 220px 空白；
  安装页版本列表占约 340px 高度、主操作与进度在折叠线下
- **证据**：metrics `fontSizes`；`01-home`、`11-crash`、`04-install`、`18c-install-progress-visible`；设置路径断行 `06c-settings-path-wrap-closeup.png`
  （`C:\Users\de mo\AppData \Roaming\De ndriteLaunc her` 被按字符硬断）。
- **为什么算问题**：桌面 1080×700 上 12px 是"注释"而不是正文；同时大块留白又浪费了本可以给正文的空间——
  一边挤一边空，正是"怪异"的体感来源之一。
- **修复方向**：正文提到 14px、注释 12px 并限定注释用途；先定每页信息密度目标，再让卡片高度服务内容而不是凑网格。

### P1-8 卡片/浮层边界不可见，toast 落在正文上
- **位置**：`--ui-shadow-card: none` + `--ui-border-soft`；`.snackbar` `styles.css:2983-3000`（`position:fixed; bottom:22px; z-index:120`）
- **证据**：附录 B 对比度（卡片 vs 页面 1.10:1；描边 vs 卡片 1.22:1，非文本建议 ≥3:1）；
  `19-crash-analysis-result.png` 中"分析完成…"toast 正好压在结论卡正文上。
- **为什么算问题**：如果卡片边界不可见，用户只能靠间距猜分组；toast 覆盖刚出现的结论，相当于把信息抢走。
- **修复方向**：给卡片一个 ≥3:1 的边界（或把页面/卡片差拉到可辨），toast 改为不遮挡正文的位置/机制。

---

## 7. P2 清单（打磨项）

1. **圆角越出阶梯**：CSS 19 处 `border-radius` 声明，实际出现 4/5/6/8/9/10/12/16/999/50%；单页 7–9 种；`--shape-*`（8/12/16/28）与 `--ui-radius-*`（16/10）两套并行，还混用 `var(--ui-space-1)` 当圆角。
2. **间距两套刻度**：`--gap-1..5`（4/8/12/16/24）与 `--ui-space-1..8`（4/8/12/16/24/32）并存；硬编码 padding 大量出现（`padding: 10px 12px` ×9、`8px 10px` ×4、`12px 14px` ×4…）。
3. **动效时长/曲线不统一**：41 处 `transition`；主 token 160ms/280ms，另有 120ms、0.24s、0.01ms；keyframes 时长 220/340/380/460/600/700/1200/1400/1600/2000ms；缓动 4 种 + `linear`（16 处，骨架屏），其中 2 处 bounce；且 `.anim-rise`/`.anim-rise-d1/d2`/`.anim-bubble`/`.launch-wiggle` **定义了但没有任何 TSX 引用**（`index.css:182-245`）——死动画代码。
4. **渐变 + 光晕堆叠**：`.launch-btn` = `linear-gradient(135deg, primary, primary×tertiary)` + `0 6px 22px primary 34%`（hover 40%）；`.core-dot` 用零偏移彩色 halo `0 0 0 3px primary 22%`；CSS 24 处 `box-shadow` 中 8 处是彩色/发光；14 处渐变（11 处是种子色预览块，属合理用途）。
5. **模板化装饰仍在**：首页 eyebrow "启动中心"、问候语、指标卡 4/1420ms/Java 21、4 张等大快捷卡（详见 R3）。
6. **重复信息**：`1.21.4` 在首页同屏出现 ≥4 次（实例列表、hero 名、hero chip、启动按钮副标题）；"当前实例 · 共 3 个"与左栏列表重复；每张实例卡既有"隔离/共享"chip 又可在详情里看到。
7. **列表裁半行**：下载/安装/版本列表底部固定露出半行（`03/04/18` 底部 "— / …" 残行），像是布局被切了一刀。
8. **条款文档与产品同骨架**：`terms-doc h2` 16px/400 + `§` 编号 + 左侧 3px 主色条（`styles.css:4586 / 4810`，
   与崩溃结论同一种 side-tab 手法，检测器未命中），
   与"设置卡"同一套视觉；文档需要的是阅读排版而不是卡片语言。
9. **加载/空态装饰化**：`.skeleton` 1.4s linear 无限 shimmer；切页 `page-enter` 220ms + rise-in 340ms 系列（若启用）每次导航都重放三段动画。
10. **弱焦点态**：`.content-search:focus-within` 只改 `border-color: primary 55%`，在透明底上几乎看不出；`--ui-focus-ring` 为主色 34% alpha。
11. **侧栏尾部权重**：关于/服务条款与主导航同字号同图标重量，却在功能上属于"说明"，占用了主功能区的视线终点。
12. **1px 描边 + 阴影规则并存于代码**：CSS 16 个规则块同时声明 border 与 box-shadow（如 `.dialog`、`.drawer`、`.switch-thumb`）；
    当前深色下卡片阴影为 `none` 所以渲染上未命中，但混合系统仍在，换主题/换尺寸就容易复发（候选 ② 的"排除"仅指当前渲染）。

---

## 8. 候选问题清单逐条核对（任务要求的 12 项）

| # | 候选 | 判定 | 证据 |
|---|---|---|---|
| 1 | 两套令牌（`--md-*`/`--ui-*`）互相覆盖导致同一角色多种取值 | **确认（且更严重）** | `--ui-*` 跟随 `--md-*`，但 `--md-surface` 等 7+5 个角色是字面量 `undefined`，`--ui-background` 因此也失效；`--ui-success=primary`、`--ui-warning=tertiary(蓝)` 语义错配；两套引用 455:294 |
| 2 | 卡片同时用描边和阴影 | **排除（当前深色渲染）** | 全部页面 metrics `borderPlusShadow = 0`；`--ui-shadow-card: none`。但 CSS 有 16 个规则块 border+shadow 并存（P2-12） |
| 3 | 页面之间骨架不一致 | **确认** | 标题 4 套规格（P1-1）；首页无 `.page-header`；设置页二级导航卡；条款为文档流 |
| 4 | 圆角与间距不守阶梯 | **确认** | 单页圆角 7–9 种；19 处 radius 声明；两套间距刻度 + 硬编码 padding（P2-1/2） |
| 5 | 主色/强调色滥用 | **确认** | 账户页 3 个填色主按钮、下载 7 行"安装"、Java 可安装行均为填充"安装"（P1-4）；主色同时承担成功/选中/强调（P1-5） |
| 6 | 图标线宽与尺寸不统一 | **部分确认** | 同一 SVG 家族（风格统一），但单一 stroke 1.85 服务 16 种尺寸；10px 功能文字（P1-6） |
| 7 | 渐变与发光效果堆叠 | **确认（集中）** | `.launch-btn` 渐变 + 34%/40% 光晕；`.core-dot` 零偏移彩色 halo；8 处彩色 shadow（P2-4） |
| 8 | 文字层级靠字重硬撑 | **部分确认** | 字号阶梯确实存在（12/13/14/16/22/27/30），但 12 与 13 只差 1px，强调主要靠 600 字重 + 主色；设置页 12px 数量 > 13px（P1-7） |
| 9 | 空白分配不均（一边挤一边空） | **确认** | 首页左栏 260×604 只放 3 行；崩溃页下方 1/3 空；安装主操作/进度在折叠线下；设置路径字符级断行（P1-7） |
| 10 | 动效时长不统一 | **确认** | token 160/280ms，另有 120ms、0.24s、220/340/380/460/600/700/1200/1400/1600/2000ms；4 种 easing；死动画类 4 个（P2-3） |
| 11 | 深色底上低对比文字 | **排除（文字对比达标）** | 文本对比 10–15:1；检测器 33 条 low-contrast 中 30 条是"无页面底"导致的白色回退误报；真实低对比 = 占位符 4.21:1 与卡片边界 1.1–1.2:1（P0-4/P1-8） |
| 12 | （新增）页面没有设计底色 / 主题引擎断链 | **确认，P0** | §4 R1：7+5 个 surface 角色为 `undefined`；页面露出画布 `#121212`；卡片 `#030303` 比页面暗（1.10:1） |

---

## 9. 逐页 / 逐状态判读

| 页面/状态 | 截图 | 一句话判断 |
|---|---|---|
| 主页 | `01-home` | 视觉重心在问候语和巨型 CTA 上；左栏 604px 卡片只放 3 行；4 张快捷卡把任务入口平铺成导航墙 |
| 实例管理 | `02-instances` | 3 张等大实例卡 + 1 张虚线新建卡；卡片内动作图标漂浮在右下；页面下半 250px 空白 |
| 资源下载 | `03-download` / `03c` | 工具栏四组内容挤一行；搜索框无可见输入面；版本列表每行都是卡片 + 填色安装按钮 |
| 安装游戏 | `04-install` / `18c` / `18d` | 两列结构合理、进度有百分比；但版本列表占约 340px、安装目标/开始安装/进度都在折叠线下，必须滚动才能操作主任务 |
| 设置 · 个性化 | `05` | 种子色 8 块做成 2×4 卡片，点击区与卡片语义混在一起；同屏两组分段控件样式相似（预设/自定义 与 浅色/深色/跟随） |
| 设置 · 通用 | `06` / `06c` | 卡片内大量空行（"核心进程"卡 205px 高仅 3 行）；配置目录路径按字符断行成 5 行 |
| 设置 · 下载 | `07` | 整卡是只读说明（"界面还不能改"），却放在"设置"语义下；"展开镜像映射明细（7 条）"是虚线胶囊按钮 |
| 设置 · 账户 | `08` | 输入框截断显示半截 GUID；保存按钮与输入同排；大段微软策略解释塞在卡片内 |
| 设置 · Java | `09` / `09c` | 指标卡模板（4 / 1420ms / Java 21）+"适配 10px"角标；可安装行均为填色"安装"；卡片高度与内容不匹配 |
| 账户 | `10` | 三个同权重主按钮；账户行是卡中卡；"设为主用"填色胶囊与两个图标按钮挤在同一行；下方约 270px 空白 |
| 崩溃诊断 | `11` | 单卡日志 + 4 个示例 chip；页面 2/3 是空的；"开始分析"是唯一动作，视觉上却与背景同层 |
| 条款 | `12` | 文档排版与产品界面同骨架；`§` 标题 + 3px 主色左条（side-tab 同款手法）；正文 13px 长行 |
| 关于 | `13` | 品牌卡 + 两列信息卡，是少数"信息骨架清楚"的页面；但 h2 26/700 又一套标题 |
| 首次启动条款门槛 | `14` | 唯一被打过 surface 补丁的浮层，可读；反证其余 `.dialog` 的透明不是设计选择 |
| 微软登录向导（打开） | `15` / `15c` | 透明面板：底层账户列表文字穿透到流程卡上，流程卡与"Steve/当前使用"叠字 |
| 微软登录向导（设备码） | `16` | 长 URL 代码块把弹窗内容撑变形，弹窗与页面文字互相叠压；"关闭"脱离面板视觉 |
| 游戏意外退出排查面板 | `17` / `17b` / `17c` | 三层文字 + 8 个动作 + 半透明面板：本报告最不可读的界面 |
| 安装进度态 | `18c` / `18d` | 进度条/百分比/阶段文案本身合格（应保留）；问题只在于它位于折叠线下、且版本列表同时占用大块空间 |
| 崩溃分析结果 | `19` | 结论卡信息完整（严重度/置信度/判定路径/证据）；toast 压住正文；左 4px 色条是检测器 side-tab 真阳性 |
| 最小窗口 960×620 | `20` | 首页快捷卡被启动按钮挤出视口且无滚动暗示；信息进一步拥挤 |
| 浅色主题 | `22` | 页面/卡片能用（`--ui-card` 有白色覆盖），但标题栏/侧栏/弹窗/搜索框仍透明；5 个 surface 角色无值 |

---

## 10. 修复方向（只写方向，不写实现）

1. **先修主题数据源，再谈视觉**：补全 tone 阶梯并为每个颜色角色加空值保护；用一次"表面三级"校验（页面/卡片/浮层各差 ≥1 个可辨台阶、≥3:1 边界）作为重构的验收入口。这是 P0-1/P0-2/P0-4 共同的前置。
2. **让浮层回到浮层**：不透明高表面 + 明确遮罩；模态内最多 1 个主操作，其余降级；toast 不得覆盖正文。先覆盖"登录、崩溃、安装进度"三条高焦虑路径。
3. **统一骨架与组件**：一套页面标题、一套卡片原语（含紧凑变体）、一套控件高度/圆角阶梯、一套间距刻度；把 `styles.css` 尾部的覆盖段与前段合并，删掉三套卡片与两套令牌中的一套。
4. **把内容平台的装饰语法撤出 Operate**：去掉问候语/eyebrow/指标卡/等大快捷卡/渐变发光 CTA；首页直接回答"选哪个实例、当前能不能启动、上次玩到哪"。
5. **把领域特征放进结构**：版本—加载器—实例—账户的关系用一套一致的信息模型呈现（例如实例卡固定槽位：版本/加载器/上次游玩/状态），让 Minecraft 的身份来自信息组织而不是草方块贴图。

---

## 11. 截图索引（`docs/design/diagnosis/`）

| 文件 | 内容 | 关联证据 |
|---|---|---|
| `01-home.png` | 主页（1080×700 默认窗口） | P0-1、P1-1、P1-2、P1-3、R3 |
| `02-instances.png` | 实例管理 | P0-1、P1-3、P1-4 |
| `03-download.png` | 资源下载（游戏页签） | P0-4、P1-4、P2-7 |
| `03c-download-toolbar-closeup.png` | 下载工具栏 1.5× 放大 | P0-4（搜索框无输入面） |
| `04-install.png` | 安装游戏（初始） | P1-7、P2-7 |
| `05-settings-personalization.png` | 设置 · 个性化 | P1-2、P2-1、P2-5 |
| `06-settings-general.png` | 设置 · 通用 | P1-2、P1-7、P2-1 |
| `06c-settings-path-wrap-closeup.png` | 配置目录路径断行放大 | P1-7（字符级断词） |
| `07-settings-download.png` | 设置 · 下载 | R3-4（只读说明占满设置卡）、P2-8 |
| `08-settings-accounts.png` | 设置 · 账户 | P1-3（输入截断/保存按钮） |
| `09-settings-java.png` | 设置 · Java | P1-4、P1-6、R3-2（指标卡模板） |
| `09c-java-metrics-closeup.png` | Java 指标卡 2× 放大 | P1-6、R3-2 |
| `10-accounts.png` | 账户 | P1-2（卡中卡）、P1-4（3 主按钮） |
| `11-crash.png` | 崩溃诊断 | P1-7（大量空白）、P2-5 |
| `12-terms.png` | 服务条款页 | P1-1、P2-8、side-tab 真阳性 |
| `13-about.png` | 关于 | P1-1 |
| `14-first-run-terms-gate.png` | 首次启动条款门槛 | R1 反证（唯一打过 surface 补丁的浮层） |
| `15-msa-wizard-open.png` | 微软登录向导弹窗（打开态） | **P0-2** |
| `15c-msa-wizard-closeup.png` | 向导弹窗 2× 放大 | **P0-2**（文字穿透） |
| `16-msa-wizard-device-code.png` | 微软登录向导（设备码运行态） | **P0-2**、P1-3 |
| `17-crash-exit-report.png` | 游戏意外退出排查面板 | **P0-2 + P0-3** |
| `17b-crash-exit-report-top.png` | 排查面板滚动到顶部 | P0-2、P0-3 |
| `17c-exit-report-closeup.png` | 排查面板文字区放大 | P0-3 |
| `18-install-progress.png` | 安装页选择版本后 | P1-7（主操作在折叠线下） |
| `18c-install-progress-visible.png` | 安装进度可见（50%） | 正面证据：进度反馈可用；P1-7 |
| `18d-install-progress-visible-late.png` | 安装进度 95% | 正面证据：进度反馈可用 |
| `19-crash-analysis-result.png` | 崩溃分析结果 + toast | P1-8（toast 压正文）、P2-8（side-tab） |
| `20-home-min-window-960x620.png` | 最小窗口首页 | P1-7（视口挤压） |
| `22-home-light-scheme.png` | 浅色主题首页 | R1/P0-1 的浅色分支（surface 角色缺失） |

---

## 12. Run Notes / 局限

- **Assessment A/B 均在单上下文串行完成**（委托子代理不能再派生代理）：A 读源码 + 人工看渲染图，B 先跑检测器、再截图；符合 critique 的 degraded 路径要求。
- **未持久化 critique 快照**（委托只读任务，产物为本文档；未运行 `critique-storage`）。
- **浏览器预览 vs 真实 Tauri**：截图来自 `ui/dist` 在 headless Edge 中的运行，数据由 `dev-browser.ts` 垫片提供；
  真实 Core 的数据形态、错误文案、加载时序可能不同。已发现并排除一条预览专属伪缺陷（`list_loader_versions 不可用`）。
- **未覆盖**：深色/浅色切换过程动画、壁纸模式（内置背景 + 遮暗/模糊/透明度组合）、紧凑侧栏（`navStyle=compact`）、
  下载页内容浏览（模组/整合包）的卡片网格、实例详情抽屉、退出报告"看游戏日志"展开态、多语言/超长字符串压力测试。
- **检测器为确定性工具但仍需人工复核**：本次 43 条命中里 30 条为同一误报模式（见 §3.4），不采信为产品缺陷；
  同时它漏掉了"表面/边界对比度"这类非文字问题，由像素采样补齐。
- **截图可复现**：见 `.workbuddy-ai/diag/shots.mjs`、`shots2.mjs`、`probe.mjs`、`probe2.mjs`、`css-stats.mjs`、`derive-theme.mjs`
  （均在 `.workbuddy-ai/diag/`，不进入产品代码）；原始检测 JSON 在 `.workbuddy-ai/diag/detect-*.json`。

---

## 附录 A：默认外观下的实际颜色角色（`deriveRoles("#00696D", scheme)` 重放）

| 角色 | dark（实际值） | light（实际值） |
|---|---|---|
| primary | `#86cccf` | `#005356` |
| onPrimary | `#001b1d` | `#ffffff` |
| primaryContainer | `#003638` | `#b7e9eb` |
| onPrimaryContainer | `#b7e9eb` | `#000507` |
| secondary | `#a8c4c5` | `#2e4e50` |
| tertiary | `#abbfdf` | `#32486b` |
| error | `#ffa098` | `#890815` |
| onSurface | `#dcdede` | `#030303` |
| onSurfaceVariant | `#b6c0c0` | `#273030` |
| outline | `#778383` | `#5b6666` |
| outlineVariant | `#273030` | `#b6c0c0` |
| surface | **`undefined`** | `#fbfcfc` |
| surfaceDim | **`undefined`** | **`undefined`** |
| surfaceBright | **`undefined`** | **`undefined`** |
| surfaceContainerLowest | **`undefined`** | `#ffffff` |
| surfaceContainerLow | `#030303` | **`undefined`** |
| surfaceContainer | **`undefined`** | **`undefined`** |
| surfaceContainerHigh | **`undefined`** | **`undefined`** |
| surfaceContainerHighest | **`undefined`** | `#dcdede` |
| inverseSurface | `#dcdede` | `#141617` |
| inverseOnSurface | `#141617` | `#edefef` |
| scrim | `#000000` | `#000000` |

> `TONES = [0,10,20,30,40,50,60,70,80,90,95,99,100]`；`deriveRoles` 还会取 4/6/12/17/22/24/87/92/94/96/98 → 缺失即 `undefined`（§4 R1）。

## 附录 B：关键度量（实测）

**表面色与对比度（1080×700，深色默认）**

| 项 | 实测 | 对比度 |
|---|---|---|
| 页面内容区 | `#121212`（画布默认深色，非令牌） | — |
| 卡片 `.ui-card` | `#030303` | vs 页面 **1.10:1** |
| 标题栏 | `#040404` | vs 页面 1.09:1 |
| 侧栏 | `#050505` | vs 页面 1.09:1 |
| 卡片 1px 描边 | ≈`#171e1e` | vs 卡片 **1.22:1**（非文本建议 ≥3:1） |
| 正文 `#dcdede` / 页面 | — | 13.87:1 ✅ |
| 次文字 `#b6c0c0` / 页面 | — | 10.07:1 ✅ |
| 次文字 `#b6c0c0` / 卡片 | — | 11.09:1 ✅ |
| 主色文字 `#86cccf` / 卡片 | — | 11.35:1 ✅ |
| 占位符 `#707171` / 输入面 `#030303` | — | **4.21:1**（低于 4.5:1） |

**排版**

| 页面 | h1 | 字号分布（元素数） |
|---|---|---|
| 首页 | 27px/600 | 12×16、13×16、14×2、16×2、22×1、27×1 |
| 实例/下载/安装/账户/崩溃/关于/设置 | 30px/700 | 12×49、13×33、14×6、30×1（设置·通用） |
| 条款 | 28px/400 | 13×49、16×8、12×6、14×1、28×1 |
| 关于品牌卡 | h2 26px/700 | — |

**组件/形状**

- 单页按钮变体（首页 CDP）：10 种；高度 26/28/30/34/36/38/72/76；圆角 8/10/16/999/50%。
- 单页圆角值：首页 7 种（0/8/10/12/16/50%/999px）；设置·通用 9 种（含 6px、9px）；关于 8 种（含 4px、6px）。
- 图标：16 种尺寸（10/12/13/14/15/16/17/18/19/22/26/30/32/40/44/54），统一 `strokeWidth=1.85`。
- CSS：`styles.css` 5,933 行 / `index.css` 268 行；59 个 HEX；3 处 `!important`；41 处 transition；24 处 box-shadow（8 处彩色）；14 处渐变（11 处为种子色预览）；`var(--md-*)` 455 次 vs `var(--ui-*)` 294 次。
- 同页两种卡片表面（设置·通用）：`rgb(3,3,3)` ×10 与 `color(srgb .8627 .8706 .8706 / .08)` ×8。

## 附录 C：原始产物位置

| 产物 | 路径 |
|---|---|
| 检测器源码扫描 | `.workbuddy-ai/diag/detect-src.json`（3 条） |
| 检测器渲染扫描 | `.workbuddy-ai/diag/url-*.json` + `detect-url-all.json`（40 条） |
| 合并结果 | `.workbuddy-ai/diag/detect-combined.json` |
| 计算样式/按钮/令牌探针 | `.workbuddy-ai/diag/probe-*.json`、`metrics/_all.json`、`metrics/_console.json` |
| 颜色角色重放 | `.workbuddy-ai/diag/theme-derived.json` |
| CSS 静态统计 | `.workbuddy-ai/diag/css-stats.json` |
| 截图与截图脚本 | `docs/design/diagnosis/`、`.workbuddy-ai/diag/shots.mjs` / `shots2.mjs` |

---

### 报告结语

这不是"审美不合"的诊断：**P0 全部可以在浏览器里用 computed style 与像素复现**，P1 全部能在 1080×700 截图中指出具体位置。
重构时最容易犯的错是先调色板和圆角；按证据顺序，应该**先修 `theme.tsx` 的 tone 数据源与空值保护（R1）**，
再**合并 `styles.css` 的两代体系（R2）**，最后才谈**把内容平台语法换成 Operate 语法（R3）**。
