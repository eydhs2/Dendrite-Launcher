# HMCL 核心 UI 实现剖析（XYCraft Launcher 移植依据）

> **署名声明**
> 本文档是 XYCraft Launcher 对 **Hello Minecraft! Launcher (HMCL)** 界面实现的剖析与移植依据记录。
> HMCL：Copyright © 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors，
> GNU General Public License v3.0，<https://github.com/HMCL-dev/HMCL>。
> 本项目以 GNU Affero GPL v3 发布（与 GPLv3 兼容，AGPLv3 §13）。
> 移植范围与许可证说明见仓库根目录 [NOTICE](../NOTICE)。
>
> **分析方法**：阅读本地浅克隆的上游源码（`git clone --depth 1`，约 1375 个文件），
> 逐文件精读窗口装饰、导航框架、组件库、主题系统、动画与对话框体系，
> 提取可量化的设计参数（像素、时长、颜色令牌、类名），再在 XYCraft 中同构重写。
> 下文所有 `路径:行号` 均指 HMCL 上游仓库。

---

## 1. 模块与源码分布

| 上游模块 | 作用 | UI 相关重点目录 |
| --- | --- | --- |
| `HMCL/` | 启动器 GUI 主程序 | `ui/`（decorator、construct、animation、main、instances、download、account、wizard、nbt、skin…）、`theme/`、`setting/` |
| `HMCLCore/` | 与 UI 无关的核心（版本解析、下载、启动） | — |
| `HMCLBoot/` | Bootstrap 引导层（本项目模块 4 的参照） | — |

UI 代码分层清晰：**窗口装饰（decorator）→ 页面（main / instances / download…）→ 组件（construct）→ 动画（animation）→ 主题（theme + resources/assets/css）**。
`ui/Controllers` 作为全局中介，持有 Stage/Decorator/页面单例与对话框栈。

---

## 2. 窗口装饰层（自绘 chrome）

### 2.1 结构与启动链路

`Launcher.java:139-148` → `Controllers.initialize`(`ui/Controllers.java:259`) → `new Decorator(getRootPage(), …)` + `attachStage(stage)` → `show()`。

窗口层级（`ui/decorator/MainWindowPane.java`）：

```
StackPane(root, 带 SHADOW_INSETS padding)
├── backgroundNode（用户壁纸/主题背景，鼠标穿透）
└── BorderPane frame（styleClass "jfx-decorator"）
    ├── top: BorderPane titleBar（"jfx-tool-bar"，高 40）
    │        ├── center: TransitionPane navBarPane（页面标题/返回键，随导航淡入）
    │        └── right : HBox（帮助 / 最小化 / 关闭，各 40×40）
    └── center: StackPane contentContainer（圆角裁剪 ARC=8，承载 Navigator）
```

### 2.2 关键常量（可直接复用）

| 常量 | 值 | 出处 |
| --- | --- | --- |
| `SHADOW_SIZE` | 8.0 | `decorator/Decorator.java:111` |
| `RESIZE_BORDER_SIZE` | 8.0 | `decorator/Decorator.java:114` |
| 最小内容区 | `800 × (450 + 40)` | `decorator/Decorator.java:102` |
| 窗口可见阈值 | 20 px | `decorator/Decorator.java` |
| 圆角 `ARC` | 8 | `decorator/MainWindowPane.java:61` |
| 窗口投影 | `DropShadow(ONE_PASS_BOX, rgba(0,0,0,.4), r=10, spread=.3)` | `decorator/Decorator.java:129-135` |
| 标题栏高 / 按钮 | 40 px / 40×40 px | `assets/css/root.css:673,689` |
| 导航栏内边距 / 标题左距 | `0 0 0 5` / 8 | `decorator/MainWindowPane.java:316-319,303` |

### 2.3 窗口样式策略

- 默认 `StageStyle.TRANSPARENT` 自绘边框；仅当 JavaFX ≥ 27、且满足 macOS 或 Windows 11+ 时，才反射改用
  原生 `StageStyle.EXTENDED + HeaderBar`（`decorator/NativeWindowDecoration.java:85-138`）。
  开关：`-Dhmcl.nativeDecoration` / `HMCL_NATIVE_DECORATION` = `false|true|auto`；
  透明窗口与 Windows 深色主题一律退回自绘（`isPreferred`，`:148-150`）。
- 主题/窗口透明度变化会**重建 Stage**（JavaFX 不允许改 style），保留同一个 `Scene`、焦点与最大化状态，
  并用 `runLater` 合并监听避免重复换窗（`decorator/Decorator.java:755-790,153-161`）。
- 最大化/全屏：`padding=EMPTY`、`effect=null`、`arc=0`（`MainWindowPane.java:316-321`）。

### 2.4 交互实现要点

- **拖动**：`capableDraggingWindow(node)` 用 `MOUSE_MOVED` 置 `allowMove`，`forbidDraggingWindow` 取反并 consume；
  拖动以屏幕坐标差 + `stageInit*` 绝对定位；拖动已最大化的窗口会先还原，并以鼠标为水平中心、Y=0。
- **八向缩放**：边缘热区 8 px，对角热区带宽 `max(insets) + 10`；`resizeStage` 强制 min 尺寸，
  **宽高必须成对 set**（规避 JDK-8344372 抖动），W/N 方向同时回填 `setX/setY`。
- **双模式缩放热区**：普通状态用外扩的 `SHADOW_INSETS`，最大化/全屏时 padding 归零，改用内缩的
  `RESIZE_INSETS`——`getResizeInsets()` 二选一（`Decorator.java:308-311`），否则热区会落在窗口之外。
- **最大化**：双击切换，受 `WindowState` 约束（macOS 透明窗口被系统误标 maximized，需屏蔽，issue 4290）。
- **窗口动画**：开窗 600 ms，opacity 0→1 且 scale 0.8→1，先 `jumpTo(ZERO)` 防首帧闪；
  最小化/还原 `SHORT4=200 ms` + `translateY 200` + `scale 0.4`；关闭 200 ms（`scaleZ .3→.8`）后 `stopApplication`；
  Linux/BSD 关闭窗口动画（`AnimationUtils.PLAY_WINDOW_ANIMATION`）。
- **边界持久化**：窗口 X/Y 以**主屏比例**存储、宽高以像素存储；恢复时按 20 px 可见阈值判越界，越界则居中
  （`Decorator.java:704-738`）；`WindowBounds` 采样 `scene − padding − 原生边框`。

---

## 3. 页面与导航模型

`DecoratorPage.State`（`ui/decorator/DecoratorPage.java`）携带：`title`、`titleNode`、`backable`、`refreshable`、`animate`、
以及一个历史遗留的 `leftPaneWidth`（死字段，实际宽度由 `DecoratorAnimatedPageSkin` 固定为 200）。

- **导航栈**：`ui/construct/Navigator`（继承 `TransitionPane`）内部 `Stack<Node>`；`navigate` push（同节点直接 return）、
  `close` pop 并按旧页记录的 `hmcl.navigator.animation` 取 `opposite()` **反向播放**、`clear()` 循环回根；
  `onNavigated` 重算 `canClose = size() > 2` 与 `showCloseAsHome = !isPageCloseable`（`Decorator.java:1099-1120`）。
- **标题栏动画**：`NavBarAnimations.NEXT/PREVIOUS` 以 ±50 px 横移 + 淡入淡出，其余 `FADE`，统一 `Motion.SHORT4`。
- **默认导航动画**：`Controllers.navigate` 用 `NAVIGATION`、`navigateForward` 用 `FORWARD`，均 200 ms + `Motion.EASE`。
- **页面缓存**：`Controllers` 以字面单例 / `Lazy` 持有页面；`prepareXxx` 用 dummy Scene + `applyCss/layout` 预热
  （`FXUtils.prepareNode`），侧栏 hover 即预建（`RootPage.java:134-136`）。
- **页面根节点**：`DecoratorAnimatedPage`（left VBox 200 px + center StackPane）/ `DecoratorTransitionPage`
  （合并子页 state）/ `DecoratorWizardDisplayer`（标题 `category + " - " + title`，`FORWARD/SHORT4/EASE`）。

---

## 4. 侧边栏组件族

| 类 | 职责 | 关键点 |
| --- | --- | --- |
| `construct/AdvancedListBox`（ScrollPane） | 侧栏容器 | 内容 VBox `.advanced-list-box-content`（padding `12 0 0 0`）；滚动条默认 `NEVER`，仅当鼠标进入且内容超高时才 `AS_NEEDED`；`add()` 对非 Pane 子节点自动包一层全宽 StackPane |
| `construct/AdvancedListItem`（Control） | 侧栏条目 | `LEFT_GRAPHIC_SIZE=32`、`LEFT_ICON_SIZE=20`、`LEFT_ICON_MARGIN=(0,6,0,6)`；属性 left/rightGraphic + title/subtitle + `active` |
| `construct/AdvancedListItemSkin` | 皮肤 | `RipplerContainer → BorderPane.container → TwoLineListItem`；`active` 驱动伪类 `:selected` |
| `construct/ClassTitle` | 分组标题 | VBox(Text + 高 1 px 的 Rectangle，宽度绑定 VBox) |
| `construct/TwoLineListItem` | 双行文本 | 覆写 `computePrefWidth`，把 tag 的**自然宽度**计入；`TagsBox.prefWidth=0` 避免 tag 抢占标题空间 |

CSS 数值（`assets/css/root.css:167-247`）：行内边距 `10 16`、双行文本再左移 10；标题 13 px、副标题 10 px；
选中态背景 `-monet-secondary-container-transparent-50`（`#D0D5FD80`）、标题 `-monet-on-secondary-container` + bold、图标同色；
`.class-title` 12 px、padding `8 16`。

**水波纹**：`construct/RipplerContainer` 内嵌 `JFXRippler`，mask 为圆角 3 的白色 StackPane 并绑定形状；
默认波纹色由 `.rippler-container { -jfx-rippler-fill: -monet-on-surface-variant }` 覆盖；
hover 时另有 200 ms 过渡，以 on-surface **4% 透明度**铺垫。

---

## 5. 设置页组件族

- `construct/LineComponent`（StackPane）：`MIN_HEIGHT=48`、`SPACING=12`、图标 20；按 `IDX_LEADING/IDX_TITLE/IDX_TRAILING` 稀疏装配；
  `contentBias=HORIZONTAL`，先扣除固定宽节点与间距，再用标题列宽推算副标题换行后的高度（`computeLineHeight`）。
- `LineButtonBase`：把容器包进水波纹并为子节点递归设置光标；`LineButton` 追加 trailingText（`CENTER_ELLIPSIS`）与 trailingIcon，
  且只在 `event.getTarget()==this` 时触发 onAction，屏蔽内部控件冒泡。
- `LineToggleButton`：内嵌 `JFXToggleButton`，`selected` 双向绑定，`fire()` 转发给开关。
- `LineSelectButton`：点击弹 `JFXPopup + PopupMenu`，选项为带水波纹的 `menu-container`，选中用伪类 `:selected` 着色为 `-monet-primary`；支持 ↑/↓ 循环与 ESC 收起。
- 分组容器：`ComponentList`（styleClass 实为 `.options-list`）、`ComponentSublist`（`.options-sublist`，`ComponentSublistWrapper` 做折叠动画）、
  以及重写版 `OptionsList`（`JFXListView` + `ListCell`，用 `-jfx-content-padding` 把首/中/尾段的 padding 拆开，只有 `ListElement` 能拿到首尾圆角）。
- 尺寸速查（`root.css`）：`.options-list-item` padding `10 16`、12 px、上边框 1 px、`:first/:last` 各自 4 px 圆角；
  `.line-component-container` padding `10 16`、`:large-title` 15 px；`.card` padding 8 / radius 4 / `-monet-surface-container-low-transparent-80` / blur 10。

---

## 6. 主题系统

### 6.1 颜色角色

颜色令牌来自 monetfx 的 `ColorRole`，CSS 变量名为 `-monet-<role>`，由主题文件一次性铺在 `*` 选择器上。
`blue.css` 关键取值：`primary #4352A5`、`primary-container #5C6BC0`、`on-primary-container #F8F6FF`、
`secondary-container #D0D5FD`、`surface #FBF8FF`、`surface-container #EFEDF5`、`surface-container-low #F5F2FA`、
`on-surface #1B1B21`、`on-surface-variant #454651`、`outline-variant #C6C5D3`、`error #BA1A1A`，
另有 8 个 `-monet-*-transparent-NN` 半透明变体。

### 6.2 注入链

`setting/StyleSheets.java:41-54` 维护样式表槽位：

```
[0] font.css 或「字体 data: URI」
[1] blue.css（默认主题）或「颜色角色 data: URI」
[2] brightness-light.css 或 brightness-dark.css
[3] root.css（最后加载，同优先级下覆盖前面）
```

- 通过 `Bindings.bindContent(scene.getStylesheets(), stylesheets)` 就地替换槽位，颜色方案变化时**不重挂场景**。
- 字体注入：`font.css` 只有一行 `.root { -fx-font-family: -fx-base-font-family }`；真正注入的是
  `getFontStyleSheet()` 生成的 `.root{ -fx-font-family:"X"; … }` data URI，并把 `font.style()` 映射为
  `font-weight`（100/200/500/600/800/900/lighter/bold）与 italic。

### 6.3 背景与透明度

`theme/Themes` + `theme/LauncherBackground`：背景来源有 CUSTOM / NETWORK / BUILTIN / PAINT / THEME_COLOR / DEFAULT；
透明度存于**节点属性**而非颜色 alpha；异步加载用 `backgroundLoadGeneration` 丢弃过期结果；
`BackgroundLoadPolicy` 决定"先显示占位图"还是"等真实图"；内置背景候选目录：程序 `background/`、`background.<ext>`、工作目录 `bg/`。
标题栏透明 / 窗口透明是独立开关，窗口透明会触发 Stage 重建（见 §2.3）。

### 6.4 主题包

`theme/ThemePackManager`（约 75 KB）+ `ThemePackManifest` / `ThemePackAsset` / `ThemePackAuthor` / `ThemePackExporter`：
支持拖入 `.hmcl-theme` 包、导入导出、按条件（`ThemeCondition`）覆盖颜色、壁纸取色（`WallpaperColorExtractor`）生成种子色，
并由 `ResolvedTheme(seed, brightness, style, contrast)` 构造 monet `ColorScheme`。

---

## 7. 动画系统

`animation/Motion` 提供 16 档时长：`SHORT1..4 = 50/100/150/200`、`MEDIUM1..4 = 250/300/350/400`、
`LONG1..4 = 450/500/550/600`、`EXTRA_LONG1..4 = 700/800/900/1000`（ms）；缓动统一 `Cubic(0.25, 0.1, 0.25, 1)`。

`animation/ContainerAnimations` 提供 8 种过渡：

| 名称 | 行为 |
| --- | --- |
| `NONE` | 直切 |
| `FADE` | 交叉淡入淡出 |
| `SWIPE_LEFT` / `SWIPE_RIGHT` | 整屏侧滑 |
| `FORWARD` / `BACKWARD` | Material 3 共享轴：位移 = `width * 0.2`（无宽则 50），三段关键帧 `0 / 0.5d / d` |
| `SLIDE_UP_FADE_IN` | Win11 设置页风格上滑淡入，唯一启用 `CacheHint.SPEED` 的过渡（issue 4789） |
| `NAVIGATION` | 半程交叉淡入，`left/center` 位移 ∓30 px |

`animation/TransitionPane` 的实现细节：仅当容器**已有宽高**时才保留旧节点并做动画；动画前先 `setMouseTransparent(true)`，
并延后到 `Platform.runLater` 才 `animate`（组件初始化阶段启动的动画不生效）；`onFinished` 移除旧节点、清 cache、恢复事件；
同 key 的动画用 `FXUtils.playAnimation(node, key, anim)` 停掉上一次，避免叠加。

---

## 8. 图标系统

`ui/SVG.java`（约 40 KB）是纯路径枚举：`DEFAULT_SIZE=24`；`setSize` 只做 `scaleX/Y = size/24`，
因此**节点布局尺寸由容器决定** —— `ui/SVGContainer` 的 pref/minWidth 返回 `iconSize`；
路径前缀 `"M24 24ZM0 0Z"` 把几何边界锁定为 24×24。

三种工厂：`createIcon()`（带 `.svg` 样式类的 SVGPath）、`createIcon(size)`（固定尺寸 SVGContainer）、
`createIcon(ObservableValue<Paint>)`（**直接绑定 fill**，实现随主题换色）。
`SVGContainer.setIcon(icon, Duration)` 用 `tempPath` + Timeline 做交叉淡入，受 `AnimationUtils.isAnimationEnabled()` 总开关约束。
颜色/悬停/选中/节奏全部由 CSS 与伪类承担，Java 只负责路径与尺寸。

---

## 9. 对话框 / Toast / 向导

- **基类** `construct/DialogPane`（继承 JFoenix `JFXDialogLayout`）：heading 绑定 title，actions = [warningLabel, SpinnerPane, cancel]，
  Esc→cancel，`onAccept/onCancel` 统一派发 `DialogCloseEvent`；`setLoading/onSuccess/onFailure` 把按钮内联 loading 与错误提示收敛在一处。
- **四种面板**：`MessageDialogPane`（40 px 图标 + 标题 + 正文 + actions，正文超 350 px 自动套 ScrollPane，`Builder` 提供 ok/yesOrNo/addCancel/actionOrCancel/addHyperLink）、
  `InputDialogPane`（CompletableFuture + 校验器绑定确定键可用性）、`PromptDialogPane`（多问题 GridPane）、
  `TaskExecutorDialogPane`（TaskListPane + 速度标签 + 取消，订阅 `FetchTask.SPEED_EVENT`）。
- **栈与调度**：`JFXDialogPane` 用 ArrayList 做嵌套栈；`DialogUtils` 把对话框存进容器 `properties` 复用单例，栈深为 1 时才真正关闭并弹出 `showLater` 队列。
  入口集中在 `Controllers.dialog/confirm/confirmAction/confirmWithCountdown/prompt/taskDialog/dialogLater`（`ui/Controllers.java:459-597`）。
- **Toast**：`Decorator` 内持一个 `JFXSnackbar`，`Controllers.showToast` 转发，默认 1.5 s。
- **向导**：`wizard/WizardController` 维护 pages 栈（`onNext` 生产下一页、`onPrev(cleanUp)` 先清理、`onFinish` 返回 Summary 或 Task），
  两种宿主：`DecoratorWizardDisplayer`（主窗口内导航）与 `TaskExecutorDialogWizardDisplayer`（复用同一个任务对话框）。

---

## 10. 崩溃窗口与日志窗口（模块 2 直接参照）

`ui/GameCrashWindow.java`：独立 Stage **800×480**，同样 `StyleSheets.init(scene)` 保持主题一致。
`View extends VBox` 五块拼接（`:473`）：

| 区块 | 内容 | 样式/组件 |
| --- | --- | --- |
| `titlePane`(`:310-330`) | 按 `exitType`（JVM_ERROR / APPLICATION_ERROR / SIGKILL）取标题 | `jfx-tool-bar-second`, `depth-1`, `padding-8` |
| `infoPane`(`:332-373`) | 7 个 `TwoLineListItem`：HMCL 版本、实例 ID、物理内存、分配内存、Java（架构不同则追加）、OS、CPU 架构 | `TwoLineListItem` |
| `moddedPane`(`:375-389`) | 遍历 `GameComponentAnalyzer.Mark`，每个加载器/组件一行 | `TwoLineListItem` |
| `gameDirPane`(`:391-425`) | 游戏目录、Java 路径（快速 Tooltip 显示全路径）、原因标题 + `reasonTextFlow`（ScrollPane）+ `feedbackTextFlow` | `.crash-reason-text-flow` |
| `toolBar`(`:427-471`) | 导出崩溃包（`SpinnerPane` 包裹 loading，打 zip 并在资源管理器定位）、打开日志窗口、帮助链接 | `jfx-tool-bar` |

**数据来源**（`analyzeCrashReport`，`:123-233`）两个并行 `Task.supplyAsync`：
① 全部日志拼串 → `CrashReportAnalyzer.findCrashReport`（读 crash-reports 文件）→ 失败则 `extractCrashReport` → `analyze(rawLog)` + `findKeywordsFromCrashReport`；
② 直接读 `logs/latest.log` 同样分析。结果汇总为 `EnumMap<Rule, Result>` + keywords；多条时插入 `game.crash.reason.multiple`，
并为 Fabric 模组 id 做翻译；0 条时降级为关键词提示或 `reason.unknown`。

`ui/LogWindow.java`：`Control` + `LogWindowSkin`，`ListView<Log>` + `CircularArrayList` 环形缓冲，按 `Log.getLogLines()` 裁头。
**着色不用 Java 颜色**，而是在 `updateItem` 打伪类 `empty/fatal/error/warn/info/debug/trace`，色值全部在 CSS（`-fixed-log-*`）。
级别过滤为 5 个 ToggleButton（文字实时显示各等级条数）；支持换行、Ctrl+C 复制、导出日志与 jstack dump。

---

## 11. 字体与 DPI

- `setting/FontManager`：`DEFAULT_FONT_SIZE = 12.0`；默认字体查找顺序为
  `程序目录/font.*` → 用户目录/font.* → 旧式 `font.ttf/otf/woff`（LOCAL_HOME → 当前目录 → USER_HOME → jar 目录）→ Linux 用 `fc-match`。
  显式 family 优先级：设置项 `launcherFontFamily` > `-Dhmcl.font.override` > 环境变量 `HMCL_FONT`。
- **抗锯齿决策在 `ui/Controllers.java:264-274`**（必须在 Toolkit 初始化前）：用户选 `lcd` → `prism.lcdtext=true`；
  选 `gray`，或 **Windows 且主屏 `outputScaleX > 1`** → `prism.lcdtext=false`；否则不设置。
  即：Windows 高 DPI 下默认**关闭**子像素渲染 —— 因为 ClearType 的子像素几何只在 1:1 缩放下成立。
- **UI 缩放**：`Launcher.java:463-541` 支持 `-Dhmcl.uiScale` / `HMCL_UI_SCALE`（可带 `%` 或 `dpi` 后缀），
  钳制后写入 `glass.win.uiScale` 或 `glass.gtk.uiScale`。

---

## 12. 移植映射（本项目 ← HMCL）

| XYCraft 文件 | HMCL 来源 | 移植程度 |
| --- | --- | --- |
| `ui/decorator/Decorator.java` | `decorator/Decorator.java` + `MainWindowPane.java` | 自绘边框/标题栏/八向缩放/导航动画/Toast；常量对齐（SHADOW 8、RESIZE 8、ARC 8、最小内容 800×490、投影 ONE_PASS_BOX r10 s0.3、开窗 600 ms） |
| `ui/decorator/RootPage.java` | `main/RootPage.java` + `DecoratorAnimatedPage` | 200 px 侧栏 + 当前实例卡片 + 分组导航 |
| `ui/construct/AdvancedListBox|AdvancedListItem(+Skin)|ClassTitle|TwoLineListItem` | 同名类 | 结构、常量、伪类选中态一致 |
| `ui/construct/LineComponent|ComponentList|HintPane` | `construct/LineComponent`、`ComponentList`/`OptionsList`、`HintPane` | 类名改为 HMCL 的 `options-list` / `options-list-item` 并实现 `:first/:last` |
| `ui/animation/Motion|ContainerAnimations|TransitionPane` | 同名类 | Motion 16 档全量 + `EASE` 曲线；过渡 4 种（FADE/SLIDE_UP/SLIDE_LEFT/NONE） |
| `ui/Svg.java` | `ui/SVG.java` + `SVGContainer` | 24×24 视口 + 边界前缀 + 固定尺寸容器 + fill 绑定重载 |
| `ui/theme/Themes.java` | `theme/Themes` + `setting/StyleSheets` | 样式表加载顺序、调色板常量、字体覆盖注入 |
| `ui/main/MainPage.java` | `main/MainPage.java` | padding 20、launch-pane 230×57（按钮 200×55 + 箭头 27）、卡片区 |
| `ui/main/SettingsPage|AboutPage|InstancesPage` | `main/SettingsPage`、`main/AboutPage`、`instances/GameListPage` | 行式设置与列表结构 |
| `assets/css/root.css` | `assets/css/root.css` | 同名类名、同层级选择器、同像素尺寸（子集） |
| `assets/css/monet-blue.css` | `assets/css/blue.css` | 颜色令牌逐项同值 |
| `assets/css/brightness-light.css` | 同名 | 亮度修正子集 |
| `core/RenderHints.java` | `Controllers.initialize` 字体段 + `Launcher` UI 缩放段 | HMCL 同款判定逻辑，另加 `-Dxycraft.uiScale` / `XYCRAFT_UI_SCALE` |

---

## 13. 尚未移植（有意留白）与后续路线

| HMCL 能力 | 现状 | 计划 |
| --- | --- | --- |
| `RipplerContainer` 水波纹 | 用 CSS hover 5% 底色替代 | 若需要点按反馈，再接入 JFoenix 或自绘波纹 |
| 主题包系统（`ThemePackManager`、`ThemeCondition`、壁纸取色） | 单套蓝色主题 | 模块 1 之后做主题包导入/导出 |
| 壁纸背景（`LauncherBackground`、网络背景缓存） | 无 | 与主题包一起做 |
| 暗色模式（`brightness-dark.css`） | 仅亮色 | 增加 `brightness-dark.css` + 切换开关 |
| 表头 TabHeader（滑动指示器）/ TabControl | 未实现（设置页暂为单列） | 模块 1 的"下载/安装"页需要时移植 |
| 对话框体系（DialogPane 家族、JFXSnackbar） | 已有自绘 Toast | 模块 2 的崩溃弹窗与模块 3 的登录提示需要，届时整体移植 |
| Wizard 分步流程 | 无 | 模块 1 的加载器安装向导需要 |
| 崩溃窗口 / 日志窗口（模块 2 核心） | 无 | 直接按 §10 的五块布局 + 伪类着色实现 |
| 内存状态条 `MemoryStatusBar`（4 px，3 s 轮询） | 用 `ProgressBar` 近似 | 模块 2 做详情页时替换 |
| UI 动画总开关（`AnimationUtils`） | 无 | 设置页加开关，统一约束所有过渡 |

---

## 14. 可移植工具方法（`ui/FXUtils`）

| 方法 | 作用 | 实现要点 |
| --- | --- | --- |
| `setOverflowHidden(Region[, arc])` | 圆角裁剪容器 | Rectangle clip 绑定宽高 |
| `setLimitWidth/Height` | 锁死尺寸 | min = pref = max |
| `playAnimation(node, key, anim)` | 同名动画互斥播放 | 按 property key 停掉上一次 |
| `smoothScrolling(ScrollPane/VirtualFlow)` | 平滑滚动 | 接 `ScrollUtils`，受动画总开关约束 |
| `prepareOnMouseEnter(node, action)` | 悬停懒预加载 | 一次性 `MOUSE_ENTERED` filter |
| `onScroll(node, list, finder, updater)` | 滚轮切换列表项 | `(index + size) % size` 环绕 |
| `prepareNode(node)` | 预排版 | dummy Scene + `applyCss/layout` |
| `SINE` | 缓动 | `sin(tπ/2)` 插值器 |
| `installFastTooltip(node, tip)` | 快速 Tooltip | 50 ms 显示 / 5000 ms 隐藏 |
| `setOnActionWithCooldown(node, action)` | 防连点 | 默认 200 ms 冷却 |
| `ignoreEvent(node)` | 事件拦截 | 装饰 EventDispatcher |

---

## 15. 踩坑清单（移植时需要注意）

1. **透明窗口的缩放热区**：`StageStyle.TRANSPARENT` 下没有系统边框，必须自己按 scene 坐标判断八向热区；
   且最大化/全屏时要改用内缩 insets（`getResizeInsets()` 双模式），否则热区落在窗口之外。
2. **窗口尺寸必须成对 set**（宽 + 高），否则部分 JDK 版本会出现拖拽抖动（JDK-8344372）。
3. **开窗首个动画帧**要 `jumpTo(ZERO)` 或先写起始关键值，否则会看到内容闪现。
4. **切换动画期间**旧节点必须 `mouseTransparent` 并及时移除，否则出现点击穿透与节点堆积；
   组件 `init` 阶段启动的动画无效，需延后到 `Platform.runLater`。
5. **选择/首尾/大标题等状态**在 HMCL 里用的是**伪类**（`:selected`、`:first`、`:last`、`:large-title`），不是 styleClass。
6. **`-fx-skin` 指向 HMCL 自带皮肤类**（如 `FloatScrollBarSkin`）的规则不能照抄，本项目相应规则已去掉。
7. **字体抗锯齿必须早于 Toolkit 初始化**写入系统属性，运行期改动无效。
8. **高 DPI 下不要开启 `prism.lcdtext`**：笔画会出现彩色镶边、粗细不匀（这也是本项目默认在 Windows 高 DPI 关闭子像素渲染的原因）。
9. **外观切换**必须替换 Stage（JavaFX 不允许改 style），保留同一个 Scene，并用 `runLater` 合并监听；
   每次窗口动画结束 `trimHeap()`，缓解启动后的物理内存峰值。
10. **已知上游遗留**：`State.leftPaneWidth` 是死字段；`root.css:1245` 的 50 px `.jfx-decorator-button` 被更高特异性的 40 px 规则覆盖。
11. 自定义字体可通过 `-Dxycraft.font.override="字体名"` / `XYCRAFT_FONT` / `-Dxycraft.font.size=14` 覆盖，便于对比排查观感问题。

---

## 16. 上游实现细节补充（易误读项）

以下几处若不精读源码很容易移植错，特此记录：

| 主题 | 实际实现 | 移植注意 |
| --- | --- | --- |
| `SpinnerPane` | 不是输入框校验器，而是 **loading / failed / content 三态容器**，靠 `TransitionPane.setContent(..., FADE)` 切换（`construct/SpinnerPane.java:203-241`） | 输入校验在 `NumberValidator` / `DoubleValidator` / `RequiredValidator`（JFoenix `ValidatorBase`），不要混用 |
| `LineComponent` 布局 | `MIN_HEIGHT=48`、`SPACING=12`、图标 20；HBox 用 `IDX_LEADING/IDX_TITLE/IDX_TRAILING` 稀疏装配；`contentBias=HORIZONTAL`，先扣固定宽节点再算副标题换行高度（`computeLineHeight`），宽度变化时冻结 min/prefHeight | 想做到"副标题自适应换行不抖动"，必须实现这条高度计算，不能用普通 VBox |
| `ComponentSublist` | 折叠动画由 `ComponentSublistWrapper` 用 Timeline 插值 `min/pref/maxHeight` 并旋转图标 −180°（`:77-145`） | 折叠不是简单 `setVisible`，否则没有过渡 |
| `OptionsList` vs `ComponentList` | 两者并存：`ComponentList` 的 styleClass 就是 `.options-list`；重写版 `OptionsList` 用 `JFXListView + ListCell`，靠 `-jfx-content-padding` 把首/中/尾 padding 拆开，只有 `ListElement` 能拿到首尾圆角 | 若自行实现，首尾圆角必须用 `:first/:last` 伪类，否则整组看起来是碎块 |
| `TabHeader` 指示器 | 用 `Scale + Rotate(180°)` 做"从中间反向生长"，`translateX` 双关键帧；横向时长 `0.24s`、纵向 `1.24s`（**不一致**）；`animateSelectionLine()` 可能在 `layoutChildren` 中被调用两次，靠 `isSelectingTab` 幂等；首次定位依赖 `Platform.runLater` | 构造期读宽度会得到 0；移植时应统一时长并做幂等 |
| `MemoryStatusBar` | 高 4 px；`memoryUsed` / `memoryAllocate` 是 `setManaged(false)` 的 Rectangle，手工 `resize/relocate`；已分配宽按 `used + allocated` 比例并 clamp；后台线程 3 s 轮询 + `WeakReference` 缓存属性；`disabled` 只降 CSS `opacity 0.4` | 用 `ProgressBar` 只能近似；真要做需自绘 Rectangle |
| `RipplerContainer` | StackPane + `JFXRippler(RipplerPos.BACK)`，mask 为圆角 3 的白色 StackPane 并绑定形状 Rectangle；hover 另有 200 ms 过渡铺 on-surface **4% alpha** | 改 padding 必须同步 `CornerRadii(3)`，否则波纹溢出圆角 |
| 字体注入 | `font.css` 那行 `-fx-font-family: -fx-base-font-family` 只是**引用 Modena 变量**；真正注入是 `getFontStyleSheet()` 生成的 `.root{...}` data URI | 不要以为改 `-fx-base-font-family` 就能换字体 |
| CSS 尺寸速查 | `.jfx-tool-bar-button` 高 37；`.md-list-cell` 下边框 1 px、`:selected` 用 `-monet-secondary-container`；scroll-bar thumb `#BCBCBC` / track `#F1F1F1`（但 ScrollPane 用自定义 `FloatScrollBarSkin`） | 自定义滚动条皮肤的规则不可照抄 |
