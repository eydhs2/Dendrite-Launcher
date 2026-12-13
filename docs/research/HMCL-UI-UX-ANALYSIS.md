# HMCL 为什么「高端 / 舒适 / 一眼看懂」，我们为什么「反人类」——UI/UX 源码数值级拆解

> **对象**：HMCL-dev/HMCL @ `hmcl_reference/`（commit `2ab99eb`，JavaFX + JFoenix，GPL-3.0）↔ Dendrite Launcher 当前实现（`ui/src/**`，preview 序列后 N6 状态）。
> **口径**：本报告只做**设计语言与数值**的对照，不复制 HMCL 的代码/资源/文案。每条结论附「HMCL 文件:行号」与「我们的文件:行号 / 截图」；配图证据在 `docs/design/after/n2n4/`、`after/n5/`、`after/final/`。
> **定位**：已有 `docs/design/HMCL-ANALYSIS.md` 覆盖「行为/信息架构/功能点」（§1–§14）；本报告补的是**视觉与交互的数值层**：为什么同样的行为，HMCL 看起来「一眼就知道、舒服」，而我们看起来「挤/散/灰/碎」。令牌级速查表见配套文件 `HMCL-UI-TOKENS.md`。
> **合规**：HMCL 的颜色不是仓库常量：浅色默认表在 `assets/css/blue.css`，深色由 MonetFX 运行时生成。本报告用 MonetFX 0.4.0 按 HMCL 默认 `ResolvedTheme` 复算，**浅色结果与 `blue.css` 逐 token 一致**，因此深色数值可视为 HMCL 实际运行时值（方法见附录 A）。

---

## 0. 五条最关键结论（先看这里）

1. **HMCL 的内容区几乎没有「页面级 chrome」**：没有 24px 页面大标题、没有页面副标题、没有卡片级说明句、没有 Hint 文案。标题在 40px 标题栏里（14px），导航在左侧，第一列数据从窗口顶部 ~100px 就开始（`root.css:L679-685, L1826-1828`；`MainWindowPane.java:L259-322`）。我们的主页第一行实例在 **y≈420 / 700（60% 处）**，实例页首行在 **y≈270**——用户「一眼」看到的是标题、说明、元数据，而不是可操作的东西。
2. **HMCL 用「15 / 12 / 11」三档把列表行讲清楚；我们用「13 / 12 / 11」把行内所有信息摊平。** HMCL 两行列表标题 15px、副标题 12px、Tag 11px（`root.css:L302-330`）；我们的列表标题 13px、副标题 12px（`pages-home.css:L561-570`），主次比只有 1.08，读者只能靠读字来区分主次。
3. **HMCL 的「卡片选项一眼看懂」= 统一尺寸（180×126）+ 语义图标（32px 真实 MC 物品/加载器 logo）+ 状态写在卡片里 + 全屏只有一个安装主按钮。** 这是安装器卡片组件（`InstallerItem.java:L255-330`、`root.css:L398-423`、`AbstractInstallersPage.java:L114-179`），不是「每行一张卡」。我们的加载器选择是 40px 纵列（`pages-library.css:L839-930`），实例图标一半是重复的「1」色块。
4. **HMCL 的「舒适」来自「同色相的低饱和表面 + 不刺眼的正文对比 + 小圆角浅卡 + 少边框」**：深色正文 #E3E1E9 对底 #121318 = **14.32:1**（不是纯白 18:1）；卡片 = `surface-container-low` 80% + 4px 圆角 + depth-1 阴影 + **无边框**（`root.css:L1088-1094`）。我们是纯白 (#FFF) / 中性灰 / 8px 圆角 / 1px 边框 / 零阴影（`tokens.css:L71-90`、`components.css:L16-30`）——更硬、更「网页」、更灰。
5. **HMCL 每屏只有一个主操作，而且永远在固定位置**：主页右下 200×55 启动（`root.css:L431-483`），安装页右下 100×40 安装（`AbstractInstallersPage.java:L167-175`），行内只有图标按钮。我们首页的启动按钮与「每行 play」重复，另有一排 4 个与侧栏完全重复的快捷入口；下载页 8 行数据每行都有「安装」按钮，再加配置卡与底部「开始安装」，主操作被稀释。

**一句话总结**：HMCL 的高级感不是「更好看的配色」，而是**「结构上少一层、字号上差一档、图标上大一号、颜色上多一相、主操作只有一个」**。这五件事我们**每一件都反着做**，所以用户会觉得「反人类」。

---

## 1. 方法与证据

| 项 | 内容 |
|---|---|
| HMCL 样式 | `hmcl_reference/HMCL/src/main/resources/assets/css/root.css`（2226 行）+ `blue.css`（浅色默认色板）/ `brightness-dark.css` / `font.css` |
| HMCL 颜色来源 | `theme/ResolvedTheme.java:L23`（默认 seed #5C6BC0、FIDELITY、Brightness.DEFAULT、Contrast.DEFAULT、SPEC_2025）→ `setting/StyleSheets.java:L124-152` 生成 `-monet-*` 变量注入 Scene；默认主题走 `blue.css` |
| HMCL 结构 | `ui/decorator/*`（窗口/标题栏/导航栈）、`ui/main/{RootPage,MainPage,LauncherSettingsPage,SettingsPage,PersonalizationPage}.java`、`ui/construct/*`（AdvancedListBox / AdvancedListItem / TwoLineListItem / LineComponent / ComponentList / TabHeader / Tag）、`ui/InstallerItem.java`、`ui/download/*` |
| 我们 | `ui/src/styles/{tokens,base,components,layout,pages-*}.css`（8 个文件 / 9733 行）、`ui/src/design/*`（PageShell/Card/SectionHeader/InstanceMark）、`ui/src/pages/*`、`ui/src/i18n/zh-CN.ts` |
| 截图 | `docs/design/after/n2n4/*`（当前主页/实例页/下载页，1080×700 + 960×620）、`docs/design/after/n5/dark-appearance-1080x700.png`（当前设置页） |
| 复算 | MonetFX 0.4.0 + JavaFX 21 按 HMCL 参数输出 light/dark 色板；light 与 `blue.css` 50 token 全等（验证通过） |

> 说明：HMCL 仓库里没有界面截图（只有壁纸与图标资源）；本报告对 HMCL 的视觉判断来自「CSS/Java 数值 + 资源文件」而非第三方截图，因此所有结论都能对应到源码行号与可复算的颜色值。我们的判断来自仓库内截图 + CSS/组件源码。

---

## 2. A. 视觉层：HMCL 的「高级感」具体由什么数值构成

### A1. 色彩：不是「更好看的蓝」，而是「同色相 + 面状强调 + 不刺眼文字」

**HMCL 深色（运行时实际值，复算自默认 seed）**

| 角色 | 值 | 用途 |
|---|---|---|
| surface | **#121318** | 窗口/页面底 |
| container-low | **#1B1B21** | 卡片（80% 透明 = `#1B1B21CC`） |
| container | **#1F1F25** | 弹层/子列表 |
| container-high / highest | #29292F / #34343A | 对话框 / 输入框、表头 |
| on-surface | **#E3E1E9** | 正文/标题 |
| on-surface-variant | **#C6C5D3** | 副标题/辅助 |
| outline / outline-variant | #8F909D / #454651 | 边框 / 列表分隔 |
| primary / primary-container | **#BAC3FF / #5C6BC0** | 强调文字 / 标题栏+主按钮「面」 |
| secondary-container | **#3F4566** | 选中行（再乘 50% 透明度） |

**HMCL 浅色（`blue.css` 原值）**：surface `#FBF8FF`、container-low `#F5F2FA`、container `#EFEDF5`、container-high `#E9E7EF`、container-highest `#E3E1E9`、on-surface `#1B1B21`、on-surface-variant `#454651`、primary `#4352A5`、primary-container `#5C6BC0`、secondary-container `#D0D5FD`。

**为什么它「不脏」——三条可量化规则**（对比度实测）：

| 规则 | HMCL | 我们 | 观感差异 |
|---|---|---|---|
| 面阶梯同一色相 | 深色 #0D0E13→#34343A 全部带蓝紫相位；浅色 #FFFFFF→#E3E1E9 带紫相 | `#141414 / #1F1F1F / #292929 / #333333` 纯中性灰（`tokens.css:L71-75`） | HMCL「有温度」，我们「死灰/机箱感」 |
| 正文非纯白 | #E3E1E9，对 surface **14.32:1**；副文字 #C6C5D3 对 container **9.62:1** | #FFFFFF 对 canvas **18.42:1**、对 layer-1 **16.48:1**；muted 7.34:1（`tokens.css:L88-90`） | 我们白得刺眼、辅助文字偏暗，层次被「白 vs 暗」吃掉 |
| 强调色做「面」 | 标题栏 40px 全宽 = primary-container #5C6BC0；启动按钮 200×55 同色；选中行 secondary-container | 强调面积预算 ≤3%（`tokens.css:L92-99`），只剩主按钮 + 2px 选中条 | 我们「没有色温、没有品牌存在感」 |

> 补充：HMCL 默认主题带一张 1600×900 的 MC 壁纸（`assets/img/wallpapers/2021-08-26.jpg`，桦木林湖面），面板半透明（`content-background` = `surface-transparent-50`，`root.css:L1835-1841`）。**背景不是装饰，是「高端感」的一半**；我们默认 `--ds-bg-image: none`（`tokens.css:L37`），一整屏纯黑。

**结论**：我们不是「配色不好看」，而是**「中性纯灰 + 纯白 + 强调色只做点」让界面失去了色温和面积层次**。不需要照抄靛蓝，但必须做三件事：给中性色加相位、正文降到 15:1 左右、让强调色以「面」的形式出现（选中行/导航/标题栏细节）。

### A2. 间距与密度：HMCL 的节奏是 10/16，我们是 16/24

| 项 | HMCL | 证据 | 我们 | 证据 |
|---|---|---|---|---|
| 页面内容 padding | 20（主页）/16（安装页）/10（列表页、设置页） | `MainPage.java:L116`；`AbstractInstallersPage.java:L124`；`ListPaneBase.java`；`SettingsPage.java:L74-76` | **24** | `tokens.css:L162`（`--ds-page-gutter`） |
| 区块/分组间距 | 10–16 | `SettingsPage.java:L74`（VBox 10）；`AbstractInstallersPage.java:L156`（FlowPane 16）；`root.css:L1111-1114`（card-list 10/10） | **24** | `tokens.css:L164`；`layout.css:L672-677` |
| 卡片内距 | 8 | `root.css:L1088-1094` | **16** | `tokens.css:L166` |
| 主内容最大宽 | 无上限（铺满内容区） | `DecoratorAnimatedPage.java` | 1120 居中 | `tokens.css:L167` |
| 行内 padding | 10 16（版本行）/ 8 8 8 0（实例行） | `VersionsPage.java:L176`；`GameListCell.java:L63` | 8 12 / 0 12 | `pages-home.css:L281-298`、`L1407-1416` |

**密度结果**（1080×700 截图实测）：

- HMCL 实例/版本列表页：首行数据 y≈**100–120**（40 标题栏 + 10 内容 margin + 40 工具栏），一屏可看 **9–11 行** 51–55px 的行。
- 我们实例页：h1+副标题（~60px）+ 两行工具栏（~100px，含 3 个筛选 chip、搜索、识别问题横幅、列头）→ **首行 y≈270**，一屏数据区约 380px。
- 我们主页：标题/副标题 → 164px hero 卡（内含 5 列读数）→ 快捷动作行 → 区块头 → **首行 y≈420**（60% 处），列表下方还留 ~200px 空白（只有 5 个实例时）。

> 这不是「信息密度低」的问题——我们的行高 40 其实比 HMCL 还矮；**问题是把纵向空间花在了「标题/说明/元数据/装饰」上，而不是「数据行」上**。HMCL 是「页面=数据」，我们是「页面=文档」。

### A3. 字体：HMCL 用 3 档讲 1 行；我们用 3 档讲 1 页

HMCL 基础字号 **12px**（`setting/FontManager.java:L37` `DEFAULT_FONT_SIZE = 12.0f`；JavaFX Modena 默认）。显式阶梯：

| 用途 | HMCL | 证据 | 我们 | 证据 |
|---|---|---|---|---|
| 标题栏页面名 | 14 | `root.css:L1826-1828` | h1 24 | `layout.css:L631-640` |
| 对话框标题 | 20 | `root.css:L543-548` | 16 | `components.css:L1110-1116` |
| **列表标题** | **15** | `root.css:L302-306` | **13** | `pages-home.css:L561-570` 等 |
| 列表副标题 | 12 | `root.css:L312-316` | 12 | 一致 |
| 侧栏/高级项标题 | 13 | `root.css:L175-179` | 13 | 一致 |
| 侧栏副标题 | 10 | `root.css:L181-185` | 11 | 接近 |
| 分类标题 | 12 全大写 | `root.css:L232-244`；`RootPage.java:L139-151` | 无 | — |
| 空态 | **20 居中** | `root.css:L225-230` | 14 | `components.css:L1330-1334` |
| 启动按钮 | 16 / 12 | `MainPage.java:L218-221` | 14 | `components.css:L227` |

**我们的字号使用分布（全部 CSS 统计）**：12px ×113、**11px ×76**、13px ×68、14px ×10、16px ×10、20px ×2、26px ×2、h1 24px ×1（`calc()`）。而 11px 的 76 处里 67 处集中在 `pages-home.css`(25) / `pages-system.css`(29) / `pages-library.css`(13)——也就是**列表元数据 + 读数标签**，视觉上形成「一片小灰字」。

**层级差**：列表主/次 = 13/12 = **1.08**（HMCL 15/12 = **1.25**）；页面主/节 = 24/16 = 1.5（HMCL 标题在标题栏 14 / 对话框 20，内容区没有「页面主标题」这一层）。**结论：我们把「层级」做在了页面上，HMCL 把层级做在了行内。** 用户扫的是行，我们的行是平的。

### A4. 圆角 / 边框 / 阴影：HMCL 的卡片「轻」是因为它根本没有边框

| 元素 | HMCL | 证据 | 我们 | 证据 |
|---|---|---|---|---|
| 卡片 | radius **4**、padding **8**、`surface-container-low`@80%、depth-1 阴影、**无 border** | `root.css:L1088-1094` | radius **8**、padding **16**、layer-1 实色、**1px border**、`box-shadow: none` | `components.css:L16-30` |
| 对话框 | radius 4、padding 24 24 16 | `root.css:L536-541` | radius 8、480 宽、Acrylic | `components.css:L1079-1093` |
| 列表行分隔 | 仅底部 1px outline-variant | `root.css:L1116-1119` | 底部 1px `border-soft`（几乎每行） | `components.css:L981-995` |
| 阴影体系 | 5 级 depth（d1 blur 10 / 26% / offset -1,2；d2 15/16%…） | `root.css:L1060-1082` | 3 级 Fluent elevation（e1 1px 2px 28%；e2 4px 12px 32%；e3 16px 40px 45%） | `tokens.css:L142-146` |
| border 声明密度 | **40 条 / 2226 行 = 1.8%** | `root.css` 统计 | **416 条 / 9733 行 = 4.3%** | `ui/src/styles/*.css` 统计 |

**视觉后果**：我们的卡片是「描出来的方框」（border 对 canvas 对比 **1.70:1**，`#3D3D3D` vs `#141414`），HMCL 的卡片是「浮起来的面」（surface 差仅 **1.08:1** + 26% 黑阴影 + 圆角 4）。**1px 描边 + 零阴影 + 8px 圆角 + 16px 内距 = 典型 Web 卡片**；用户说「不顺眼」，很大一部分来自**满屏的「网页表格框」而不是「工具面板」**。

> 我们不需要学 HMCL 的 4px 圆角（Fluent 8 是对的），但需要学「**卡片无边框 + 小内距 + 用面差/阴影分层**」。当前 8 个 CSS 文件有 416 条 border 声明：标题栏、侧栏、每张卡、每行、每个 chip、每个按钮、工具条——「处处是线」= 格栅感。

### A5. 卡片设计：HMCL 的「卡片」是组件，不是页面结构

**A5.1 安装器卡片（用户说的「卡片选项一眼望去就知道」）**

```
InstallerItem CARD（ui/InstallerItem.java:L255-330 + root.css:L398-423）
┌─────────────────────────────┐
│           [32px 图标]        │   ← 真实 MC 物品/加载器 logo（草方块/命令方块/工作台/鸡/Forge…）
│           Forge              │   ← 名称（install.installer.* 文案，12–13px）
│        未安装 / 已安装 47.2.0  │   ← 状态直接写在卡片里
│        [删除] [→ 安装]        │   ← 卡片内 2 个图标按钮
└─────────────────────────────┘
尺寸 180 × 126（高 = 宽 × 0.7）；radius 4；surface 底；depth-1；无边框
网格：FlowPane spacing 16；≤8 张时不出滚动条
点卡片 = 选择 → 进入版本页；页面底部只有一个「安装」按钮 100×40
```

证据：`InstallerItem.java:L255-330`（尺寸/图标/状态/按钮）、`root.css:L398-423`（180px、radius 4、阴影、list-item padding 8）、`AbstractInstallersPage.java:L114-179`（FlowPane(16,16)、底部单个安装按钮）。

**为什么「一眼就知道」**（6 个机制，缺一不可）：

1. **尺寸完全一致**：180×126，网格排列——人眼先获得「有 6 个选项」的整体感知，不需要读。
2. **图标语义化**：草方块=正式版、命令方块=快照、工作台=旧版、鸡=LiteLoader、OptiFine/Forge 各自 logo（`VersionsPage.java:L199-284` 的 `GameInstanceIconType` 映射）。「是什么」在文字之前就被识别。
3. **状态就在卡片里**：「未安装 / 已安装 1.20.1 / 与 Forge 不兼容」，不需要 hover 或点开。
4. **互斥关系系统表达**：选了 Forge 后，Fabric/Quilt/NeoForge 的状态文字变灰（`opacity: 0.6`）、写明「与 Forge 不兼容」、安装按钮隐藏（`root.css:L394-396`；`InstallerItem.java:L199-219` 的 `IncompatibleState`）。
5. **卡片只负责「选」，安装只有一个按钮**：选择与执行分离，不会出现「每张卡都有安装按钮」的噪音。
6. **卡片底色与页面同族**（surface-container-low@80%），不是白色高对比块——所以 6 张卡并排也不吵。

**A5.2 列表行结构（HMCL 全站复用的 TwoLineListItem）**

```
[32 图标] 标题 15 / 副标题 12 / Tag 11          [动作图标 20–24] [动作] [动作]
padding 10 16；行间 1px outline-variant；hover 半透明底；选中整行 secondary-container(50%)
```
证据：`root.css:L302-320, L1116-1127`；`GameListCell.java:L63-141`（实例行：radio + 32 icon + 两行 + 更新/设置/更多 3 个图标）；`VersionsPage.java:L144-284`（版本行：32 图标 + 版本号 15 + 日期 12 + Tag + 箭头）。

**A5.3 我们的卡片/行（对照）**

- 卡片：radius 8 + 1px 边框 + 16 内距 + 零阴影（`components.css:L16-30`），且**卡中卡 / 卡与 dock 两层**：下载页右栏「配置卡 + 底部 dock」（`Download.tsx:L672-798`），安装页右栏「目标卡 + 加载器卡 + 进度区」（`InstallGame.tsx:L344-392`）。
- 行：同一产品内 **3 套行规格**：主页最近实例 **40 高 / 20 图标**（`pages-home.css:L281-298, L364-369`）、实例页 **56 高 / 32 图标**（`pages-home.css:L1407-1416`，`Instances.tsx:L950`）、版本表 **40 高 / 无图标**（`pages-library.css:L168-174`）、设置行 **40 高**（`components.css:L748-758`）。HMCL 是「实例/版本/模组/主题包/设置 = 51–55 / 48」一套。**换页面像换了一个 App**，这是「不顺眼」的隐性来源。

### A6. 列表与行：HMCL 用同一套语言，我们每页重新发明

| 维度 | HMCL | 我们 |
|---|---|---|
| 行高 | 实例/版本 ≈51–55（15px 标题 + 12px 副题 + 8–10 padding） | 主页 40 / 实例页 56 / 版本表 40 / 设置 40 |
| 前导图标 | 32（实例/版本/账户）；主题包 40 | 主页 20 / 实例页 32 / 版本表无图标 |
| 行内动作 | 图标按钮 20–24，通常 3 个（更新/设置/更多） | 实例页 5 个 16px 图标（启动/日志/检查/编辑/更多）；主页 3 个 14–16px |
| hover / selected | hover 半透明底；selected = 整行 secondary-container + 标题加粗 + 图标变色 | hover layer-hover；selected = layer-3 + 左 2px 条（自身是合理的，但行语言不统一） |
| 分隔线 | 仅底部 1px（`outline-variant`），最后一行没有 | 每行底部 1px `border-soft`（与卡片边框叠出双线） |
| 行内可选信息 | Tag 11px（类型/风险/当前） | chip 11px（官方/已安装/缺失/扫描/当前）——语言接近，但 chip 有 5 种边框/底色组合 |

### A7. 空态 / 加载 / 错误：HMCL 用「一句 20px 的话」，我们用「图标 + 标题 + 说明 + 按钮」四件套

- HMCL：空态/失败 = 居中 Label **20px**，可换行，无插画（`root.css:L225-230`）；失败提示本身可点击重试（`ListPaneBase.java` 的 `onFailedAction` + `SpinnerPane`）；加载/内容/失败是同一个区域的三态切换（`SpinnerPane.java` 的 `updateContent()`），失败不会把页面变成空白（`root.css:L1565-1584` 小 spinner）。
- 我们：`empty-icon` 48 + `empty-title` 14/500 + `empty-desc` 12 + `empty-action` 按钮（`components.css:L1313-1348`）。四件套本身不错，但**在只有 5 个实例、数据本就少的页面上，空态/说明占的比例过高**，且标题 14 比正文 13 只大 1px，视觉上没有「空态存在感」。
- 交付建议：空态标题 16/600、说明 ≤1 行、一个动作；加载优先用「保留旧数据 + 行内骨架」，不要整块骨架替换。

### A8. 动效：HMCL 的动效是「状态提示」，不是「演出」

| 项 | HMCL | 证据 | 我们 | 建议 |
|---|---|---|---|---|
| 页面切换 | 200ms，`EASE(0.25,0.1,0.25,1)`，方向性滑动或 fade | `TransitionPane.java`（`DEFAULT_DURATION=Motion.SHORT4`、`DEFAULT_INTERPOLATOR=Motion.EASE`）；`ContainerAnimations.java:L69-130` | PageTransition 存在，需核对 | 200ms + 8–16px 位移，不要全宽滑动 |
| 选中 | 200ms LINEAR 淡入 | `AdvancedListItemSkin.java:L88-97` | 150ms | 150–200ms |
| Tab 指示 | 240ms EASE_BOTH | `TabHeader.java`（0.24s） | 150ms | 150ms 够 |
| 窗口 | 开 600ms（scale 0.8）/ 关 200ms | `Decorator.java:L970-1048` | 无 | 保持无窗口缩放，最多 150ms fade |
| 全站 | 时长令牌 50–1000ms（M3）+ 尊重系统 reduce | `ui/animation/Motion.java`；`AnimationUtils` | 100/150/200/250 + reduce | 已一致，不建议再改 |

**结论**：动效不是我们「不顺眼」的主因（我们动效其实克制），但**「任何超过 250ms 的动效 + 列表骨架 pulse + 标题栏信号 canvas」会叠加成「慢 + 花」**：标题栏那个 72×20 的 `DendriteSignal` canvas（`components.css:L1754-1771`，`App.tsx:L347-353`；`ui/src/motion/DendriteSignal.tsx` 空闲时只画一张静态树枝帧，不跑 rAF——技术上没问题）在截图里表现为一串**无法解读的青色折线**，且它与旁边的 `core-pill`（Core 状态）表达的是同一类信息：**这是「装饰被误读成状态 + 状态重复表达」**，属于该删的「高端感幻觉」。

### A9. 对话框：HMCL 更小更密，我们更大更「玻璃」

| 项 | HMCL | 我们 |
|---|---|---|
| 尺寸 | 正文宽 400、heading 20、padding 24 24 16（`root.css:L536-563`） | 宽 480、标题 16、Acrylic + e3 + 遮罩 .55（`components.css:L1079-1093`） |
| 按钮排布 | 右对齐、上间距 10、主按钮填 primary、次按钮文字色（`root.css:L559-578`） | 右对齐、gap 8、padding 12 20 20（同上） |

**评价**：我们的对话框规格本身是合理的 Fluent 对话框；**问题在「对话框数量与嵌套」**（安装配置抽屉、实例抽屉、登录向导、问题抽屉、详情弹窗同时存在 5 种浮层语言）。需要的是收敛成 2 种：`Dialog` 与 `Drawer`。

---

## 3. B. 交互 / 信息架构层：HMCL 为什么「不用找」

### B1. 第一屏给什么：HMCL 给「一个按钮」，我们给「一份报告」

- **HMCL 主页（`MainPage.java:L93-302`）**：内容区 padding 20；只有右下角 `230×57` 启动区（主按钮 200×55 + 切换箭头 27）+ 右上角更新气泡（230×55）+（开发版才有）公告。**没有标题、没有说明、没有指标卡、没有列表**——整屏留给壁纸和「开始游戏」。切换实例靠「在启动区上滚轮 / 右键菜单」（`MainPage.java:L204-208, L250-285`）。
- **我们主页（`Home.tsx:L119-220`）**：h1 24 + 副标题 12 + 164px hero 卡（64 图标 + 名称 + 6 项副信息 + 5 列读数条）+ 4 个快捷动作 + 区块标题/副标题 + 5 行列表。**目测同屏文本节点 60+，HMCL 约 20**；**首行数据在 60% 处，而 HMCL 一屏几乎全是「可操作内容」**。
- 更糟的是 hero 卡**信息重复**：副信息行已显示「版本 / 加载器 / 内存 / 模组 / 共享目录 / 上次游玩」，下面的读取条又显示「版本 / 加载器 / Java / 上次游玩 / 总时长」（`Home.tsx:L344-365` 与 `L451-505`）——**版本、加载器、上次游玩各出现两次**。用户看到的是「读数仪表盘」，不是「启动台」。

### B2. 一眼可见性：HMCL 的「二级导航常驻」，我们的「页签/锚点隐身」

- HMCL 每个大类页面自带 **200px 二级侧栏**，常驻分类标题 + 图标 + 文字：
  - 下载页：`下载·游戏`（游戏 / 整合包）+ `下载·内容`（模组 / 资源包 / 光影 / 世界）（`DownloadPage.java:L113-136`）
  - 设置页：`游戏` / `Java` / `Launcher`（常规 / 外观 / 下载）/ `帮助`（帮助 / 反馈 / 关于）（`LauncherSettingsPage.java:L62-96`）
  - 实例页：游戏目录列表 + `全局游戏设置` 底部项（`GameListPage.java:L60-88`）
- 我们的下载页：横向 4 个页签放在标题下（`Download.tsx:L95`，截图 `n2n4/dark-download-game-1080x700.png`）——功能可用，但**「分类里有几项、下一层还有什么」不常驻**；设置页有 200px 锚点侧栏（对齐 HMCL），下载页却没有。信息架构不统一：**同一产品里，设置是「侧栏」、下载是「页签」、主页/实例是「无二级」**。
- 关键不是「必须加侧栏」，而是**「每一层入口在同一位置、同一形态」**。HMCL 的选择是永久的双栏；我们可以选择「固定左侧 + 顶部二级页签」，但必须全站一致。

### B3. 为什么「卡片选项一眼望去就知道」：把选择变成「图 + 状态」

见 A5.1 的 6 机制。对我们最缺的三条：
1. **没有卡片化的选择**：加载器选择是 40px 纵向行（`pages-library.css:L839-930`），形态与列表行一样，没有「这是 6 个互斥选项」的整体感；HMCL 是 180×126 卡片网格。
2. **没有语义图标**：版本表没有图标（`pages-library.css:L144-182` 列定义）、加载器行只有文字、实例行有一半是重复的「1」色块（`n2n4/dark-instances-1080x700.png`，3 行同图）。
3. **状态靠 chip 叠**：我们的「正式版/已安装/当前/缺失/扫描」是 5 种 chip 变体；HMCL 是「tag 11px」+「卡片内状态句」两类。chip 过多后，颜色/边框反而变成噪音。

**补充：HMCL 的信息分组 / 主次 / 颜色编码规则（可直接借）**

| 机制 | HMCL | 我们 |
|---|---|---|
| 信息分组 | 分类标题（12 全大写）+ 200px 二级栏；组内 1px 分隔线，不用卡片再包一层（`root.css:L232-244`；`RootPage.java:L139-151`） | 卡片 + 卡标题 + 说明句；组与组之间靠 24px 空白和边框 |
| 主次关系 | 一屏只允许 **1 个 primary 填充面**（启动/安装），其余动作是 text/outline/图标（`root.css:L886-907`） | 首页 1 个主按钮 + 每行 4 个图标 + 4 个快捷文字按钮；下载页每行一个描边「安装」按钮 |
| 颜色编码 | primary=可点/选中/链接；secondary-container=选中行；error=错误；tertiary=有更新；同一语义只有一个色族（`root.css` 全量引用） | 蓝=主按钮；选中=layer-3+蓝条；状态=5 种 chip；语义色与装饰色边界模糊 |
| 状态编码 | Tag（类型/风险）+ 卡片内状态文字；**不整行染色**（`root.css:L322-335`；`InstallerItem.java:L303-330`） | 行内 chip + 整行 `color-mix(danger 6%)` + 顶部 banner，三重表达同一状态（`pages-home.css:L1447-1449`） |

### B4. 表单与设置项：HMCL 一行一个「标题 + 后果说明 + 控件」，我们一行一个「标题 + 解释句」

- HMCL 设置行（`LineComponent`）：高 48；标题 13；**副标题写给「改这个会怎样」**（如 `update.preview.subtitle`），不是写给「这是什么」；右侧控件与文字间距 12（`LineComponent.java:L33-39`；`root.css:L2021-2027`）。
- 我们设置行：高 40；`setting-label` 12/500；`setting-desc` 12 muted（`components.css:L786-797`）。**字号对、结构对，但上层多了「卡片标题 + 卡片说明句」**：截图里「主色调」卡还有一句「只影响强调色调（主按钮、焦点环、选中条与进度条）。」——这是**设计文档里的句子**，不是设置项需要的信息。HMCL 的设置页没有任何页面级/卡片级说明句（`SettingsPage.java` 全文只有控件与功能性副标题）。
- 我们的 i18n 里 **39 个 `*Hint` key、15 个 `*Desc`、9 个 `*Subtitle`，合计 63 条说明性文案**（`ui/src/i18n/zh-CN.ts` 统计），其中至少 10 条是「设计说明/实现细节」，例如：
  - `instances.virtualizedHint` =「列表虚拟化：1000 条也只渲染可视区域」（`zh-CN.ts:L538`，渲染在实例页底部 `Instances.tsx:L649`）
  - `instances.scanOnlyHint` =「扫描条目：改任一设置时 Core 会自动创建叠加层」（`zh-CN.ts:L493`）
  - `download.gameTabHint` =「左侧选版本，右侧就地选加载器与目标实例，不再跳页。」（`zh-CN.ts:L683`）
  - `download.versionColumnHint` =「版本 / 类型 / 日期 / 已安装」（`zh-CN.ts:L684`）
  - `download.installConfigHint` =「与版本列表同屏，选完直接装」（`zh-CN.ts:L691`；渲染在卡片副标题 `Download.tsx:L672`）
  - `instances.directorySwitchHint` =「切换后右侧实例列表随之更新」（`zh-CN.ts:L480`；`Instances.tsx:L779`）

**这是「反人类」感最直接的来源：用户被当成「读设计文档的人」，而不是「要启动游戏的人」。** HMCL 的 UI 里没有一句解释自己怎么设计的。

### B5. 状态反馈的位置与形态

- HMCL：状态在**行内**（spinner 30 / 状态图标 14 / Tag 11 / 标题栏任务按钮）；失败在**可点击的重试提示**里；进行中在**任务对话框/任务中心**里（`TaskListPane.java`、`TaskExecutorDialogPane.java`、`MainWindowPane.java:L179-205`）。
- 我们：状态在**页面顶部横幅**（`home-crash-banner`、`home-core-banner`）+ 行内 chip + 底部读数组 + 全局 snackbar。信息是对的，但**同一种状态有 3 个落点**（「Core 断开」既在标题栏 pill、又在主页 banner、又在列表空态）。HMCL 只有 1–2 个落点。

### B6. 窗口尺寸

| | HMCL | 我们 |
|---|---|---|
| 默认/最小 | 初始 = 最小 = **800×490** 内容（含 40 标题栏；`Decorator.java:L85-88`） | 1080×700 / min **960×620**（`ui/src-tauri/tauri.conf.json`） |
| 侧栏 | 200（25% at 800） | 216（20% at 1080；折叠 64） |
| 内容区最小宽度 | 600（800-200）也能用（列表行自适应） | 内容区在 960 下 = 960-64-40 = 856，下载页右栏固定 380 → 左栏 460，已经临界（见 C3 裁切证据） |

---

## 4. C. 我们 vs HMCL：差距表与根因

### C1. 差距表（维度 | HMCL | 我们 | 观感差异 | 改造方向）

| # | 维度 | HMCL | 我们 | 观感差异 | 改造方向 |
|---|---|---|---|---|---|
| 1 | 页面标题 | 无内容区标题；标题栏 14px（`root.css:L1826-1828`） | h1 24px + 副标题 12 + 24 间距（`layout.css:L631-652`） | 「文档页」vs「应用」 | 标题进 40px 标题栏（14）或降到 20/600；删副标题 |
| 2 | 说明文案 | 0 条页面/卡片级说明 | 18 处 `subtitle=`（页级 9 + 区块/卡片/设置行 9）+ 63 条 Hint/Desc/Subtitle | 读说明书 vs 用工具 | 删掉「解释设计」的句子，只保留「改这个会怎样」的功能性副标题 |
| 3 | 列表标题 | 15px | 13px | 行内主次平 | 新增 15 档给列表标题；11 只给标签 |
| 4 | 列表主/副比 | 15/12 = 1.25 | 13/12 = 1.08 | 主次不分 | 同上 |
| 5 | 字号分布 | 12 为主、13 次之、11 仅 Tag | 12×113、**11×76**、13×68 | 「小灰字一片」 | 11px 从 76 处降到 <30（只留状态/等宽读数） |
| 6 | 行高 | 51–55（实例/版本）、48（设置） | 40（主页/版本/设置）、56（实例） | 页面之间不一致 | 统一 48；实例/版本行 48–52 |
| 7 | 行图标 | 32（全站） | 20（主页）/32（实例）/无（版本） | 识别度不稳 | 列表主图标统一 32；动作 16–20 |
| 8 | 页面内距 | 10–20 | 24 | 松 | `--ds-page-gutter` 24→16 |
| 9 | 区块间距 | 10–16 | 24 | 松 | `--ds-section-gap` 24→16 |
| 10 | 卡片内距 | 8 | 16 | 卡「空」 | `--ds-card-pad` 16→12 |
| 11 | 卡片边框 | 无（靠面差 + 阴影） | 1px（对底 1.70:1） | 方框感/格栅感 | 无壁纸时去边框；用 layer 差 + 0.5px 分隔 |
| 12 | 卡片阴影 | depth-1（26% 黑，blur 10） | 0（`box-shadow:none`） | 卡「贴」在底上 | `--ds-elevation-1` 用于首层卡片 |
| 13 | 边框密度 | 1.8%（root.css，声明级统计） | 4.3%（9733 行 416 条，声明级统计） | 线条多、视觉噪音 | border 声明减半 |
| 14 | 强调色用法 | 标题栏整条 primary-container；选中行 secondary-container | 面积 ≤3%，只剩主按钮/2px 条 | 灰、无品牌 | 选中行用 `--ds-accent-soft`；导航选中加 8% 底 |
| 15 | 正文文字 | #E3E1E9（14.32:1） | #FFFFFF（16.5–18.4:1） | 刺眼、halation | `--ds-text` → #F2F1F7 |
| 16 | 辅助文字 | #C6C5D3（9.62:1） | #ADADAD（7.34:1） | 偏暗、费力 | `--ds-text-muted` → #B4B2BF（8:1） |
| 17 | 表面色相 | 全阶梯带蓝紫相（#121318…#34343A） | 中性纯灰（#141414…#333333） | 死灰 | 给中性色加相位（见 tokens 文档 §1.3） |
| 18 | 空态 | 20px 居中一句话 | 48 图标 + 14/12 + 按钮 | 结构重 | 标题 16/600、说明 1 行、一个动作 |
| 19 | 导航形态 | 两级常驻（200 + 200） | 单栏 216 + 页内页签/锚点 | 「下一层有什么」不常驻 | 全站统一「左侧一级 + 顶部二级」或「左侧一级 + 页内常驻子导航」 |
| 20 | 主操作 | 每页 1 个、固定角落（200×55 / 100×40） | 首页：hero 主按钮 + 每行 play（×5）+ 4 个快捷入口；下载页：行内「安装」（×行数）+ dock「开始安装」 | 不知道点哪个 | 每页唯一主按钮 + 行内只留图标 |

### C2. 我们「反人类 / 不顺眼」的 8 条根因（每条带证据）

**R1 · 我们把「设计系统的说明书」搬进了界面。**
18 处 `subtitle=` 属性（页级 9 处 + 区块/卡片/设置行 9 处）+ 63 条说明性 i18n（39 `*Hint` + 15 `*Desc` + 9 `*Subtitle`，其中 10+ 条是实现细节）让每一屏都要读字。HMCL 的内容区没有这类文字（`SettingsPage.java` / `GameListPage.java` / `VersionsPage.java` 全文只有控件、标签、状态）。**这是「一眼看不出重点」的第一原因：文字越多，重点越少。**

**R2 · 该大的小、该小的大：层级做反了。**
页面标题 24（太大，且 HMCL 根本没有），行内标题 13（太小，HMCL 15），微标签 11 用了 76 处。结果：页面看起来「很重」，行内信息「很平」。证据：`layout.css:L631-640`、`pages-home.css:L561-570`、字号统计。

**R3 · 用「容器 + 边框」造层级，而不是用「字号 + 明度 + 留白」。**
一个主页 = 标题区 + hero 卡 + 快捷动作 + 区块头 + 列表；一个下载页 = 标题 + 页签条 + 版本卡（内含工具栏/表头/行）+ 配置卡 + dock；一个安装页 = 右栏 2 张卡 + 进度区。**层级每多一层，就多一条 1px 线、多 16px 间距、多一个标题。** HMCL 的层级主要靠「15 vs 12 字号 + 同一行」完成。

**R4 · 纵向空间给了 chrome，没给数据。**
主页 60% 处才见第一行实例；实例页首行 y≈270；而 HMCL 首行 y≈100。我们一屏 700px 里，约 **170–350px** 是「标题/说明/工具栏/元数据」；HMCL 约 **90–130px**。

**R5 · 颜色「只敢用一个点」。**
中性纯灰 + 纯白 + 蓝占比 ≤3%，没有壁纸（`--ds-bg-image: none`）。HMCL 是「同色相全阶梯 + 标题栏/按钮大色面 + 壁纸」。**结果：我们的界面没有「空间感」，只有「表格感」。**

**R6 · 主操作不唯一。**
首页：hero 大按钮 + 行内 play（×5）+ 4 个快捷入口（`Home.tsx:L641-661`），其中「实例 / 下载 / Java 运行时」在侧栏已有入口，功能完全重复。下载页：8 行数据每行都有「安装」按钮 + 配置卡 6 个控件 + 底部「开始安装」。**用户需要判断「这次该点哪个」。**

**R7 · 图标语义不足。**
实例页 5 行里 3 行是同一个绿色「1」色块（`InstanceMark.tsx:L51-67`：无真实图标时用版本色块 + 首字母；`n2n4/dark-instances-1080x700.png`）。版本表**没有图标列**（`pages-library.css:L144-182`）。行内动作 16px / 线宽 1.5，在深色 32px 行里视觉密度偏高。HMCL：32px 真实物品图标（草方块/命令方块/工作台/加载器 logo，`VersionsPage.java:L199-284`）+ 20–24 动作图标。**「一眼知道」需要图标先说话。**

**R8 · 布局栅格用魔法数字，小窗就裁切。**
主页行网格 `20px 1fr 140px 100px 40px auto`（`pages-home.css:L284`）；下载页安装列 `grid-template-columns: 1fr 380px`（`pages-library.css:L956-963`）。在 960×620 下，下载页右栏的「游戏加载器 / 收起已收录清单 / 重新检测」按钮**被卡边裁切**（截图 `n2n4/dark-download-960x620.png` 右上配置卡）。HMCL 用 TwoLineListItem 的 leading/trailing 自适应（`TwoLineListItem.java:L577-594`），在 800×490 都不裁。**「无横向溢出」的自动化断言 PASS ≠ 内容没被裁。**

### C3. 截图证据索引

| 截图 | 位置 | 说明什么 |
|---|---|---|
| 主页 1080×700 | `docs/design/after/n2n4/dark-home-1080x700.png` | 60% 处才见首行；hero 卡信息与列表重复；快捷动作与侧栏重复；底部大片空白 |
| 实例页 1080×700 | `docs/design/after/n2n4/dark-instances-1080x700.png` | 目录卡中间大片空白；「1」色块重复；红 banner 是全屏唯一彩色；底部「列表虚拟化…」实现文案 |
| 下载页 1080×700 | `docs/design/after/n2n4/dark-download-game-1080x700.png` | 标题 24 + 页签 + 版本卡（标题/说明/筛选/搜索/来源 → 6 行 chrome 才到表头）+ 右栏配置卡 + 底部 dock 蓝 CTA；「BMCLAPI 镜像」「收起已收录清单」等内部术语 |
| 下载页 960×620 | `docs/design/after/n2n4/dark-download-960x620.png` | 右栏按钮被卡片边缘裁切（溢出证据） |
| 设置页 1080×700 | `docs/design/after/n5/dark-appearance-1080x700.png` | 一屏 3 张卡、每卡一句说明；8 个整宽色块给一个低频设置 |
| 安装页 1080×700 | `docs/design/after/final/zh-dark-06-install.png`（M8 时期；当前 `InstallGame.tsx` 已收敛为 2 卡 + 进度区） | 「加载器仍是 40px 纵列、无卡片化选项」这一结论仍成立；当时右栏 3 卡中 2 张近乎空态/提示 |
| HMCL 默认壁纸 | `hmcl_reference/HMCL/src/main/resources/assets/img/wallpapers/2021-08-26.jpg` | 「高端/舒适」的另一半：默认有背景、面板半透明 |

---

## 5. D. 可执行改造清单

> 排序原则：P0 = 影响「一眼看懂/主操作/可信」；P1 = 影响「观感/一致性」；P2 = 打磨。
> 每条格式：**改什么（文件/令牌）→ 改成什么（数值/结构）→ 为什么（HMCL 证据）**。

### P0（7 条：改完「一眼能看懂」）

**P0-1 页面标题进标题栏，删页面/区块副标题**
- 文件：`ui/src/design/PageShell.tsx`（去掉 `subtitle` 渲染）、`ui/src/App.tsx`（标题栏加页面名 slot）、`ui/src/styles/layout.css:L619-652`、`ui/src/pages/*`（18 处 `subtitle=` 逐处判断：页级/区块级删，设置行/表单的功能性说明保留）。
- 改成：标题栏 40px 内显示当前页名（14/600）；PageShell 只保留 h1 20/600（或完全移除）、`--ds-page-head-gap` 24→**12**；9 处 PageShell 副标题全部删除；区块级副标题（如 `home.clickARowToSwitch`、`download.installConfigHint`）删除；设置行的 `setting-desc`（写「改这个会怎样」）保留。
- HMCL 证据：内容区无页面标题，标题只在 40px 标题栏 14px（`root.css:L679-685, L1826-1828`；`MainWindowPane.java:L259-322`）。预计首屏内容起点上移 **60–90px**。

**P0-2 清理全部「设计说明/实现细节」文案**
- 文件：`ui/src/i18n/zh-CN.ts`、`en-US.ts` 与使用点。
- 改成：删除 `instances.virtualizedHint`(`:L538`)、`instances.scanOnlyHint`(`:L493`)、`instances.directorySwitchHint`(`:L480`)、`instances.anInstanceVersionLoaderMods`(`:L319`)、`instances.identifyIssuesSubtitle`(`:L509`)、`download.gameTabHint`(`:L683`)、`download.versionColumnHint`(`:L684`)、`download.installConfigHint`(`:L691`)、`download.gameVersionsComeFromOfficial`(`:L604`)、`settings.changesApplyInstantlyAndAre`(`:L823`) 等 10+ 条；把「清单来源：BMCLAPI」收进刷新按钮的 tooltip；表格列头只留「版本 / 类型 / 日期」。
- HMCL 证据：全站无「解释自己怎么设计」的文案（`VersionsPage.java`/`SettingsPage.java`/`GameListPage.java` 无此类字符串）。

**P0-3 列表行规格统一并升级**
- 文件：`ui/src/styles/tokens.css`（新增 `--ds-text-15: calc(15px * var(--ds-font-scale))`；`--ds-row-height: 40→48`）、`ui/src/styles/components.css`（`.list-row` 标题 15/500、图标 32、动作 16）、`pages-home.css`（`.home-inst-row`/`.instance-card` 行高 48/52、`.inst-name` 15）、`pages-library.css`（`.version-table-row` 48 + 加图标列）。
- 改成：行高 **48**（实例/版本 52）；标题 **15/500**；副标题 12；前导图标 **32**；行内动作图标 **16–20**（当前 14/16）；行 padding `10 16`。
- HMCL 证据：两行项 15/12（`root.css:L302-320`）、实例行 icon 32（`GameListCell.java:L88`）、版本行 padding 10 16（`VersionsPage.java:L176`）、行高 ≈51–55。

**P0-4 主页首屏重排（hero 96 −→ 首行上移 ~200px）**
- 文件：`ui/src/pages/Home.tsx`、`ui/src/styles/pages-home.css`。
- 改成：hero 卡压到 ~96px 单行：`64 图标 + 名称 16 + 一行 meta（版本 · 加载器 · Java · 内存 · 上次游玩）+ 状态 + 启动按钮`；**删除 5 列 `home-specs` 读数条**（信息已包含在 meta 行，重复）；删除 `QuickActions` 整行（4 个入口全部在侧栏/设置里）；「最近实例」上移；区块头只留标题 + 「全部实例」。
- HMCL 证据：主页只有启动区（`MainPage.java:L93-302`），内容区无标题/指标卡/列表；信息不重复。

**P0-5 下载页安装区收敛为「一个主操作」**
- 文件：`ui/src/pages/Download.tsx`、`ui/src/styles/pages-library.css`。
- 改成：右栏保留「1 张配置卡 + 底部 dock」（结构已对了一半），但**行内「安装」按钮全部去掉**——点整行 = 选中（选中行给左 2px accent），右栏 dock 是唯一主操作；已安装行只保留一个「启动」图标按钮；配置卡删除 `subtitle`（`download.installConfigHint`），把「目标实例 + 加载器」压成 2 行紧凑表单，dock 里版本 + 目标用 1 行 summary。
- HMCL 证据：安装页 FlowPane 卡片选择 + 右下**唯一**「安装」按钮 100×40（`AbstractInstallersPage.java:L167-175`）；行内只有图标动作（`VersionsPage.java:L155-170`）。

**P0-6 加载器选择改为「卡片网格 + 状态」**
- 文件：`ui/src/pages/Download.tsx` / `InstallGame.tsx`、`pages-library.css`（`.loader-picker/.loader-grid/.loader-option`）、`ui/src/design/`（如需 `OptionCard` 组件）。
- 改成：每个加载器一张 **180×126** 卡（或响应式 180×≈126 的 `OptionCard`）：32 图标 + 名称 14 + 状态文字 12（未安装/已安装 x/与此版本不兼容）+ 互斥禁用（opacity .6 + 原因）；网格 `repeat(auto-fill, minmax(180px,1fr))` gap 16；替代当前 40px 纵列。
- HMCL 证据：`InstallerItem CARD`（`root.css:L398-423`：180px、height=0.7×宽、radius 4、阴影；`InstallerItem.java:L255-330` 的状态/禁用逻辑；`AbstractInstallersPage.java:L156` FlowPane 16）。

**P0-7 修复 960×620 右栏裁切 + 用弹性栅格**
- 文件：`ui/src/styles/pages-library.css:L956-963`（`grid-template-columns: minmax(0,1fr) minmax(320px, 380px)`）、`pages-home.css:L284`（主页行网格改 `20px 1fr minmax(120px,auto) minmax(90px,auto) auto auto` 或直接用 `list-row` 的 flex 结构）；`Download.tsx` 中「游戏加载器/收起已收录清单/重新检测」行加 `flex-wrap` + `min-width:0`。
- 改成：960 下不裁切；配置卡内部控件全部 `flex-wrap`。
- HMCL 证据：TwoLineListItem 的 `leading/trailing` 自动分配 + 文本区 shrink（`TwoLineListItem.java:L577-709`），最小窗口 800×490 不裁（`Decorator.java:L85-88`）。截图证据：`n2n4/dark-download-960x620.png`。

### P1（8 条：改完「观感舒适、一致」）

**P1-1 中性色加相位 + 正文降亮 + 辅助提亮**
- 文件：`ui/src/styles/tokens.css`（深色 + 浅色两套）。
- 改成：`--ds-canvas #12141A`、`--ds-layer-1 #1B1D24`、`--ds-layer-2 #23252D`、`--ds-layer-3 #2B2E37`、`--ds-layer-hover #353944`、`--ds-border #3A3E4A`、`--ds-border-strong #4E5361`、`--ds-text #F2F1F7`、`--ds-text-secondary #D3D1DC`、`--ds-text-muted #B4B2BF`（对比度见 tokens 文档 §1.3，全部满足断言）。
- HMCL 证据：deep surface #121318 / container-low #1B1B21 / on-surface #E3E1E9（14.32:1）/ on-surface-variant #C6C5D3（9.62:1）。

**P1-2 卡片「去边框、小内距、带 e1」**
- 文件：`ui/src/styles/components.css:L16-38`。
- 改成：卡片 **border: 0**（无壁纸时改为 `box-shadow: 0 0 0 0.5px color-mix(border 55%, transparent)` 或 layer 差）；`--ds-card-pad 16→12`；`--ds-card-gap 16→12`；首层卡片始终 `--ds-elevation-1`（不再只在 Mica 时）。
- HMCL 证据：`.card` = radius 4 / padding 8 / 80% surface / depth-1 / 无 border（`root.css:L1088-1094`）。

**P1-3 间距节奏整体收紧**
- 文件：`tokens.css:L161-166`、`layout.css:L605-677`。
- 改成：`--ds-page-gutter 24→16`；`--ds-page-head-gap 24→12`；`--ds-section-gap 24→16`；`--ds-setting-row-height 40→48`；`--ds-nav-row-height 36→40`；`--ds-sidebar-width 216→200`；`.ds-page-body gap 24→16`；`.ds-page-toolbar padding-bottom 16→12`。
- HMCL 证据：页面 10–20、分组 10–16、设置行 48、侧栏 200（见 tokens 文档 §3）。

**P1-4 边框与分隔线收敛（目标：声明数减半）**
- 文件：`ui/src/styles/**`。
- 改成：删除 toolbar 底边、表格头底边、卡片内二级分隔线、banner 外框；只保留「列表行底边 + 输入框 + 浮层边界」；重复的 1px 线与卡片边框不要相邻出现。
- HMCL 证据：border 声明密度 1.8% vs 我们 4.3%；HMCL 仅在列表行/控件/浮层用线（`root.css:L1116-1119, L967-978`）。

**P1-5 字号阶梯收敛到 7 档**
- 文件：`tokens.css:L47-54`。
- 改成：只允许 **11 / 12 / 13 / 14 / 15 / 16 / 20**；列表标题 15；卡片标题 14；区块标题 16；页面 h1 20（若标题进标题栏则 14）；删除 24/26 在页面内的使用；11px 只给 Tag/状态/等宽读数。
- HMCL 证据：显式阶梯 10/11/12/13/14/15/16/20/22（`root.css` + Java 内联），列表 15/12/11。

**P1-6 图标语义与尺寸统一**
- 文件：`ui/src/design/InstanceMark.tsx`、`ui/src/icons.tsx`、`ui/src/pages/Instances.tsx`、`pages-home.css`、`pages-library.css`。
- 改成：列表主图标 32（实例/版本）；版本表新增图标列（正式版=草方块、快照=命令方块、旧版=工作台、加载器=logo，参考但不复制 HMCL 图标：用我们自己的像素方块/字母章）；**禁止重复的字母色块**——没有真实图标时用「加载器色相 + 版本号前缀」区分（如 `1.21.4` 取 `1.2`）；动作图标 16–20、线宽 1.5 保持不变。
- HMCL 证据：32px 真实物品图标映射（`VersionsPage.java:L199-284`；`GameInstanceIconType.java:L12-24`，`grass.png` 32×32/@2x 64×64）；动作 20–24。

**P1-7 强调色从「点」到「面」**
- 文件：`ui/src/styles/layout.css`（`.nav-item.active`、`.nav-account.active`）、`components.css`（`.list-row.active`）、`tokens.css`（`--ds-accent-soft` 14%）。
- 改成：导航选中 = `background: var(--ds-accent-soft)` + 左 2px accent + accent-text（现在只有 layer-3 + 左条）；列表当前行同样用 accent-soft（比 layer-3 更有指向性）；强调面积从 ≤3% 提到 ~5–6%。
- HMCL 证据：选中行 secondary-container 整行底（`root.css:L187-198`）；标题栏 primary-container 大色面（`root.css:L692-694`）。

**P1-8 布局栅格去魔法数字**
- 文件：`pages-home.css:L284`、`pages-library.css:L147, L956-963`。
- 改成：列表行用「固定左图标 + flex 文本 + 右侧 shrink-to-fit 动作组」，不写 `140px 100px 40px`；表格列用 `minmax()`；安装列 `minmax(320px, 380px)`。
- HMCL 证据：TwoLineListItem 基于 leading/trailing 的自适应布局（`TwoLineListItem.java:L577-709`）。

### P2（6 条：打磨）

**P2-1 动效统一到 200ms 上限**
- 文件：`base.css`、`components.css`、`layout.css`。
- 改成：页面切换 200ms `cubic-bezier(.25,.1,.25,1)` + 8–16px 位移；drawer 200ms；hover 150ms；列表 stagger 关闭；`prefers-reduced-motion` 保持。
- HMCL 证据：`TransitionPane.DEFAULT_DURATION = Motion.SHORT4`（200ms）、`Motion.EASE`。

**P2-2 空态/加载/错误三态统一**
- 文件：`components.css:L1284-1348`、各页空态调用。
- 改成：空态：标题 16/600 + 说明 ≤1 行 + **一个**动作；加载：保留旧内容 + 行内骨架；错误：给「重试 + 打开日志」两个动作；删除 48px 装饰图标。
- HMCL 证据：空态 20px 居中一句话（`root.css:L225-230`）；失败可点击重试（`ListPaneBase` / `SpinnerPane`）。

**P2-3 删除标题栏 `DendriteSignal` 装饰**
- 文件：`ui/src/App.tsx:L347-353`、`ui/src/styles/components.css:L1754-1771`。
- 改成：仅在「启动/安装进行中」时渲染（作为进度信号），空闲态返回 `null`；或整体移除。
- 理由：截图里它是一串无法解读的青色折线，属于「装饰被误读为状态」。HMCL 的标题栏只有图标按钮 + 状态 spinner，不画装饰。

**P2-4 数字与日期规范**
- 文件：`pages-library.css`、`pages-home.css`。
- 改成：版本/大小/日期/速度全部 `font-variant-numeric: tabular-nums`（已有）并统一日期格式 `YYYY-MM-DD`；移除表格中的「已安装/正式版」双 chip 叠加（保留一个状态字段）。
- HMCL 证据：两行项副标题统一日期文本（`VersionsPage.java:L222-226`），Tag 只表达一类语义（`root.css:L322-335`）。

**P2-5 焦点与键盘**
- 文件：`base.css`、`components.css`。
- 改成：所有可点行 `:focus-visible` 用 2px accent + offset 2；Enter 主操作、Space 选中；列表支持 Home/End。
- HMCL 证据：JFX 的 focus ring 与键盘导航（`root.css` 的 `:focused` 规则、`Decorator.setupInputRouting`）。

**P2-6 默认背景（Mica / 静态渐变）**
- 文件：`ui/src/theme.tsx`（默认背景开关）、`tokens.css:L37`。
- 改成：默认开启一个「石墨 + 极淡蓝紫」的静态渐变壁纸（或随主题色的 2% 渐变），`--ds-bg-image` 不再默认 none；面板保持实色 layer-1，只让内容区缝隙透出。
- HMCL 证据：默认壁纸 + 半透明面板（`assets/img/wallpapers/2021-08-26.jpg`；`root.css:L1835-1841`）。

---

## 6. 哪些 HMCL 做法不该照抄

1. **JavaFX/Material 2019 的全套 4px 圆角**：4px 卡片 + 999px Tag + 50% 圆按钮是 JavaFX 语汇。我们保留 Fluent 2 的 8/4/999（chip 保持方形 4）。只借「卡片无边框 + 小内距 + 小阴影」。
2. **整条标题栏染成 primary-container（#5C6BC0）**：在 HMCL 的壁纸世界里成立，在我们的石墨仪器里会变成「一条靛蓝横杠」。改用「选中行 accent-soft + 左侧 2px」表达强调。
3. **Material 50+ 色角色 token**：`ColorRole.ALL` 全套用于 MonetFX 动态取色；我们只有 14 个语义色，不要扩成色板（会重新变成两套令牌打架）。
4. **10px 副标题**：拉丁字体 10px 可读，中文 10px 会糊。我们最低 11，且只给 Tag/等宽读数。
5. **8px 卡片内距 + 80% 半透明**：中文两行列表在 8px 内距下会顶边；半透明卡片叠半透明壁纸在深色下会灰。取 12px 内距 + 实色（有壁纸时才半透明）。
6. **窗口开启动画 scale 0.8 / 600ms、全宽滑动转场**：启动器一天开十次，慢即是烦；我们保持 ≤200ms、≤16px 位移。
7. **两级各 200px 固定侧栏**：HMCL 在 1080 下内容只剩 680。我们要学「二级入口常驻可见」，但用「左侧一级 200 + 顶部二级 40」更省，不要两个 200。
8. **HMCL 主页「几乎全空 + 壁纸」**：它的用户路径是「启动按钮 + 侧栏」，我们的产品定位需要「当前实例是谁、版本/Java 是否匹配」的读数。**保留信息，但压到一行**，不要退回成仪表盘。

---

## 7. 给 root 的 5 条最关键结论（重复强调，供派单）

1. **删掉「页面级 chrome」和解释性文案**：页面标题进 40px 标题栏（14px），PageShell/区块副标题删除，10+ 条 Hint/内部术语文案删除。这是把首行数据从 y≈270/420 提到 y≈100–150 的唯一办法，也是「一眼看懂」的前提。
2. **列表行统一并升级**：行高 48（实例/版本 52）、标题 15、副标题 12、前导图标 32、动作图标 16–20、行 padding 10 16——全站一套。当前主页 40/20、实例页 56/32、版本表 40/无图标、设置 40 的四套规格是「不顺眼」的结构性来源。
3. **加载器/安装选项卡片化**：180×126 统一卡片 + 32 语义图标 + 状态句 + 互斥禁用 + 每屏唯一安装按钮。这是用户原话「卡片选项一眼望去就知道」在 HMCL 里的真实所指（`InstallerItem CARD`），我们当前完全缺这一层。
4. **颜色与密度两件事一起改**：中性色加蓝紫相位（canvas #12141A、layer-1 #1B1D24、text #F2F1F7、muted #B4B2BF）、页面 gutter 24→16、卡片内距 16→12、卡片去 1px 边框加 e1；强调色从点面积 3% 提到 5–6%（选中行 accent-soft）。「灰 + 硬 + 刺眼」是用户「不顺眼」最直接的体感。
5. **每屏一个主操作 + 修 960 裁切**：主页 96px 单行 hero + 唯一启动按钮（删 4 个重复快捷动作与 5 列读数条）；下载页保持单配置卡 + 底部唯一「开始安装」，**去掉行内「安装」按钮**（行内只留图标动作）；把 `1fr 380px` 改 `minmax(320px,380px)` 并给配置行 `flex-wrap`（证据：`n2n4/dark-download-960x620.png` 右栏按钮被裁）。

---

## 附录 A：HMCL 深色色板的复算方法（可复现）

1. 从 Maven Central 取 `org.glavo:MonetFX:0.4.0` + `org.openjfx:javafx-base/graphics:21.0.5:win`。
2. 按 `theme/ResolvedTheme.java:L23` 的默认参数构造：

```java
ColorScheme s = ColorScheme.newBuilder()
    .setPrimaryColorSeed(Color.web("#5C6BC0")) // ThemeColor.DEFAULT，theme/ThemeColor.java:L29
    .setColorStyle(ColorStyle.FIDELITY)
    .setBrightness(Brightness.DARK)            // 或 LIGHT
    .setSpecVersion(ColorSpecVersion.SPEC_2025) // ResolvedTheme.java:L33
    .setContrast(Contrast.DEFAULT)
    .build();
for (ColorRole r : ColorRole.ALL) System.out.println(r.getVariableName()+" = "+s.getColor(r));
```

3. **校验**：LIGHT 输出与 `assets/css/blue.css` 的角色 token 及派生透明色**逐值一致**（例如 surface `#FBF8FF`、container-low `#F5F2FA`、primary `#4352A5`、secondary-container `#D0D5FD`、outline-variant `#C6C5D3`、surface-transparent-50 `#FBF8FF80`），证明参数与版本正确；因此同参数下 DARK 输出即 HMCL 实际深色值（surface `#121318`、container-low `#1B1B21`、on-surface `#E3E1E9`、primary `#BAC3FF` 等）。
4. 对比度计算用 WCAG 2.x 相对亮度公式（sRGB 线性化 + 0.2126/0.7152/0.0722 加权）。

## 附录 B：数据来源清单（精确到行）

| 结论 | 证据 |
|---|---|
| 侧栏 200 | `ui/decorator/DecoratorAnimatedPage.java:L28` |
| 最小窗口 800×490 | `ui/decorator/Decorator.java:L85-88` |
| 标题栏 40 / 标题 14 | `assets/css/root.css:L679-685, L1826-1828` |
| 内容区无页面标题 | `ui/main/MainPage.java`（仅 launch/update/announcement）；`MainWindowPane.java:L259-322`（标题在 navBar） |
| 分类导航 | `ui/main/RootPage.java:L139-151`；`ui/main/LauncherSettingsPage.java:L62-96`；`ui/download/DownloadPage.java:L113-136` |
| 两行列表 15/12 | `root.css:L302-320` |
| 高级列表项 10 16 / 13 / 10，选中 50% | `root.css:L170-198`；`AdvancedListItemSkin.java:L25` |
| 分类标题 12 全大写 + 1px 下划线 | `root.css:L232-244` |
| Tag 11 / 999 / padding 0 5 | `root.css:L322-330` |
| 卡片 4 / 8 / 80% / depth-1 | `root.css:L1088-1114` |
| 安装器卡片 180×126 + FlowPane 16 + 单安装按钮 | `root.css:L398-423`；`InstallerItem.java:L160-330`；`AbstractInstallersPage.java:L114-179` |
| 设置行 48 / 13 / 12 / spacing 12 | `construct/LineComponent.java:L33-39`；`root.css:L1165-1214, L2021-2027` |
| 对话框 4 / 24 24 16 / heading 20 / body 400 | `root.css:L536-578` |
| 启动区 230×57 / 200×55 / 27 | `root.css:L431-483`；`MainPage.java:L201-298` |
| 动效 200ms EASE | `ui/animation/TransitionPane.java`（DEFAULT_DURATION=SHORT4、DEFAULT_INTERPOLATOR=Motion.EASE）；`Motion.java` |
| 空态 20px | `root.css:L225-230` |
| 基础字号 12 | `setting/FontManager.java:L37` |
| 深/浅色板 | `assets/css/blue.css`；`theme/ResolvedTheme.java` + MonetFX 0.4.0 复算（LIGHT 与 blue.css 逐值一致） |
| 我们的令牌 | `ui/src/styles/tokens.css:L71-209` |
| 我们的页面骨架 | `ui/src/styles/layout.css:L599-724`；`ui/src/design/PageShell.tsx` |
| 我们的卡片/行/设置 | `ui/src/styles/components.css:L16-30, L748-797, L981-1057, L1079-1266` |
| 我们的实例行/主页行 | `ui/src/styles/pages-home.css:L281-369, L1171-1466` |
| 我们的版本表/安装布局 | `ui/src/styles/pages-library.css:L135-182, L839-963` |
| 说明性文案 | `ui/src/i18n/zh-CN.ts`（39×Hint / 15×Desc / 9×Subtitle；具体行号见 C2/B4） |
