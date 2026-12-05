# UI 设计令牌与组件规范

## 定位与配置
- 面向 Minecraft 启动器用户：选择实例、启动游戏、查看日志；视觉为 Google clean 白灰蓝。
- 本地 HMCL 仅作布局、留白与信息层次的纯视觉参考，零业务代码复制。
- Tailwind 4 采用 CSS-first：`ui/src/index.css` 的 `@import "tailwindcss"` 与 `@theme`。
- Vite 接入路径：`ui/vite.config.ts` 的 `@tailwindcss/vite` 插件；不新增 JS 主题配置。
- `index.css` 的 `:root` 定义 `--ui-*`；`[data-scheme="dark"]` 提供深色覆盖。
- `ui/src/styles.css` 尾部是基础组件及迁移覆盖区，采用非 layer 规则覆盖遗留 CSS。

## 完整 UI 颜色表
深色表中的 `md-* / 值` 表示读取现有运行时变量，后面的值仅为缺省回退。
| CSS 变量 | light 默认 | dark | 用途 |
| --- | --- | --- | --- |
| `--ui-primary` | `#1A73E8` | 相同 | 固定品牌、主按钮底色 |
| `--ui-primary-hover` | `#1765CC` | 相同 | 主按钮 hover / active |
| `--ui-on-primary` | `#FFFFFF` | 相同 | 主按钮文字与图标 |
| `--ui-accent` | primary | `#8AB4F8` | 状态、选中、链接、焦点 |
| `--ui-primary-soft` | `#E8F0FE` | `#1F304B` | 蓝色弱强调面 |
| `--ui-background` | `#F8F9FA` | md-surface / `#202124` | 页面底色 |
| `--ui-card` | `#FFFFFF` | md-surface-container-low / `#292A2D` | 卡片与输入框 |
| `--ui-text` | `#202124` | md-on-surface / `#E8EAED` | 主文字 |
| `--ui-text-secondary` | `#5F6368` | md-on-surface-variant / `#BDC1C6` | 次文字 |
| `--ui-border` | `#DADCE0` | md-outline-variant / `#5F6368` | 线、输入框边界 |
| `--ui-hover` | `#F1F3F4` | text 8% + card | 中性 hover 面 |
| `--ui-disabled-background` | `#F1F3F4` | text 10% + card | 禁用控件底色 |
| `--ui-disabled-text` | `#80868B` | `#9AA0A6` | 禁用文字 |
| `--ui-error` | `#D93025` | `#F28B82` | 错误文字 |
| `--ui-error-soft` | `#FCE8E6` | `#3C2425` | 错误弱强调面 |
| `--ui-warning` | `#B06000` | `#FDD663` | 警告文字 |
| `--ui-warning-soft` | `#FEF7E0` | `#3A3020` | 警告弱强调面 |
| `--ui-success` | `#1E8E3E` | `#81C995` | 确有成功状态时使用 |
| `--ui-focus-ring` | accent 24% + transparent | 同一公式 | 输入焦点外环 |
| `--ui-shadow-card` | 1px/3px 中性黑 10% + 1px/2px 6% | 黑 24% + 16% | 轻阴影 |
| `--ui-shadow-hover` | 3px/10px 中性黑 12% | 黑 28% | 可交互卡片 hover |
- 混色统一使用 `color-mix(in srgb, …)`；完整阴影声明以 `index.css` 为准。
- `@theme` 映射 `primary`、`on-primary`、`primary-container`、`on-primary-container` 和 `ui-*` 语义色。
- 可用类：`bg-ui-background`、`bg-ui-card`、`text-ui-text`、`text-ui-text-secondary`、`border-ui-border`。
- 品牌类 `bg-primary` 固定蓝；深色状态文字使用 `text-ui-accent`，不要直接使用蓝底色作小字。
- 遗留 g* 固定色保留：蓝 `#1A73E8` / hover `#1765CC` / soft `#E8F0FE`；青 `#00BCD4` / soft `#E0F7FA`。
- 遗留 g*：绿 `#1E8E3E` / soft `#E6F4EA`；红 `#D93025` / soft `#FCE8E6`；黄 `#F9AB00` / soft `#FEF7E0`；橙 `#E8710A`。

## 必用基础组件
- 从 `ui/src/ui.tsx` 导入 `UICard`、`UIPrimaryButton`、`UIInput`，不要在页面重造基础外观。
- `UICard` 默认 div，支持 `as="div|section|article|aside|button"` 及对应 HTML props。
- button 卡片默认 `type="button"`，表单提交需显式 `type="submit"`；禁用使用原生 disabled。
- `.ui-card` 默认等价 `bg-white rounded-2xl shadow-sm p-6 border-none`，深色自动替换底色与文字。
- 卡片统一 16px 圆角、轻阴影、24px padding；只在紧凑场景添加 `.ui-card-compact`，padding 为 16px。
- 禁止每个页面用 p-*、rounded-*、shadow-*、内联 style 或高优先级选择器私改基础卡片。
- `UIPrimaryButton` 沿用 Button 的图标、loading、disabled、HTML props 和涟漪，统一 40px 高、12px 圆角。
- `UIInput` 是原生 input，支持 id、type、value、onChange、disabled 等；提供 hover / focus / disabled。
- 旧 Card 自动附加 `.ui-card`；旧 Button 的 filled 自动附加 `.ui-button-primary`。

```tsx
<UICard as="article" className="flex flex-col gap-4">实例详情</UICard>
<UICard as="button" className="ui-card-compact flex items-center gap-3" onClick={open}>快捷入口</UICard>
<UIPrimaryButton icon="play" onClick={start}>启动游戏</UIPrimaryButton>
<label className="ui-input-shell"><Icon name="search" /><UIInput aria-label="搜索实例" value={query} onChange={change} /></label>
<div className="bg-ui-background text-ui-text"><span className="text-ui-text-secondary">说明</span></div>
```

## 间距、字体与响应式
- 间距令牌 `--ui-space-1/2/3/4/6/8` 对应 4/8/12/16/24/32px；布局可组合 gap-3、gap-4、gap-6。
- 卡片外间距通常 24px，紧凑操作区 12–16px；页面内边距窄屏 16px，但卡片 padding 仍为 24px。
- 沿用 `--app-font` 系统中西文字体栈及 `--font-scale`，正文 13–14px，说明 12px，标题 22–28px。
- 主页标题用 clamp；名称允许截断，日志允许换行与选择复制，不依赖固定文字宽度。
- 桌面是左实例列表 + 右启动区；快捷入口默认两列，1500px 起四列，760px 以下纵向布局，480px 以下快捷一列。
- 不隐藏搜索、停止游戏、日志工具等业务操作；短窗口各滚动区域保留 min-height: 0。

## 可访问性与主题兼容
- 输入必须有 label 或 aria-label；图标按钮沿用 IconButton 的可读标签与 title。
- 保留 Enter / Space 操作；focus-visible 使用 2px accent 轮廓，输入另有 3px 弱色外环。
- 禁用不只改变颜色，还必须传 disabled；错误与运行状态始终保留文字，不只用色点表达。
- 尊重 prefers-reduced-motion；状态只能来自现有账户、实例和会话数据，不能编造登录或准备完成。
- theme.tsx 继续管理 light / dark / system、--md-*、字号、密度、壁纸、透明度与字体，不改其持久化逻辑。
- UI 主色固定；深色中性色引用 --md-*，未迁移组件仍跟随种子色与形状、密度设置。
- UI 卡片尺寸按本规范固定；壁纸启用时背景混色读取现有 --panel-alpha，保留透明度与模糊能力。
- 账户胶囊为 12px 圆角、38px 高，头像槽 32×32 透明且不裁剪；no-drag 与焦点样式不可删除。

## 迁移边界
- 本轮接管主页实例 aside、hero、快捷 button、控制台、搜索和启动按钮，以及旧 Card / filled Button 外观。
- 其余页面、Material 角色映射和非 filled 按钮保留；后续逐块迁移，避免整站替换 --md-*。
- 启动、停止、筛选、收藏、导航、日志业务逻辑保持；头像与账户入口只接管显示层。
- 页面禁止硬编码品牌 HEX / RGB，统一用令牌或 Tailwind 语义类；加载器识别色与真实图片素材除外。

## 头像约定（PlayerHead.tsx）
- 输入必须是完整皮肤，不是裁好的2D脸；正面 `(8,8)`、玩家左侧 `(16,8)`、顶部 `(8,0)`，每面8×8。
- 外层对应 `(40,8)`、`(48,8)`、`(40,0)`；高清坐标与裁剪尺寸统一乘以 `皮肤宽/64`。
- 支持64×64、64×32及整数倍高清；非法尺寸或加载失败保留本地默认头像。
- Canvas 固定三面投影：Y轴30°、X轴20°，正脸横边自身倾斜，不是正方形平贴；基础边长8、外层9、保留6%安全边距、关闭插值；不使用持续旋转动画。
- 明暗在裁出的面上用 source-atop 合成，必须保留透明与半透明配饰；`overlay={false}` 可关闭外层。
- `Account.skinUrl` 是可选显示字段，胶囊与账户列表已传递；现有后端未提供时使用本地HMCL原始Steve材质，加载期间用自绘占位，不声称已完成正版皮肤拉取。
- 本地视觉依据：`TexturesLoader.java:250–268`、`SkinCanvas.java:34`、`SkinMultipleCubes.java:117–151`。
- HMCL 二维 Avatar 不是三维；本项目三面仿射算法独立实现，未复制 Java/JavaFX 业务代码。

## 实例图标约定
- 禁止版本号文字色块、hue-rotate与Logo染色；实例名称旁已经有版本信息，不在图标上重复。
- `InstanceInfo.icon_data_url=22` 与 `default_icon_key=23` 为只读；Core读取→PNG Base64→gRPC→Rust DTO→React `iconDataUrl`。
- 优先级：用户配置路径→versions/<version>/icon.png/jpg/jpeg/bmp/gif→加载器原始Logo→草方块。
- Core上限2MiB、边长4096；ImageReader预检，输出最大边128 PNG，坏图失败回退，不阻断实例列表。
- ImageIO未支持SVG/WebP：这两种自定义格式会回退，而不是声称与HMCL支持格式完全相同。
- `iconPath`仅配置及未保存选择预览；列表必须传 `iconDataUrl`，不依赖Tauri文件URL。
- `<InstanceIcon>` 使用原始PNG、object-fit: contain、pixelated、透明底；图片加载失败回退同加载器素材再草方块。
- 图片来源与GPLv3、附加条款保留在assets/instance-icons，关于页必须展示素材来源，不得删除版权说明。

## 考古版本条目（资源下载 · 游戏）
- 版本行可以带**考古分级徽标**（`pre_classic` / `classic` / `indev` / `infdev` / `alpha` / `beta`）：用 `.version-kind.kind-legacy`（`--ui-primary-soft` 底色 + `--ui-accent` 文字），与「正式版/快照」同尺寸，只换配色。
- 需要恰好 Java 8 的条目在名称右侧显示 `Java 8` 胶囊（`.version-java`），不要用警告色——它是版本属性，不是错误。
- **已失传**条目（`lost=true`）：整行 `.version-lost` 用 `--ui-error-soft` 弱底、名称加删除线，徽标换 `.version-kind.kind-lost`；
  名称下方的 `.version-notes`（失传原因/介绍）在该行允许换行完整显示，**不得**折叠成悬停提示才可见——介绍本身就是这行的内容。
- 失传条目**不渲染安装按钮**，用 `chip chip-error` 的「已失传」代替；不要做成"按钮置灰但仍可点"。
- 日期缺失（`releasedAtMs<=0`）显示 `—`，不要 `new Date(0)` 变成 1970。
- 搜索同时匹配 id、分级中文名与介绍文本；「考古版本」视图只收 `era !== ""` 的条目，与「含快照」共用同一次清单请求。

## 关于页约定（pages/About.tsx）
- 关于页是版本、许可与素材来源的**唯一**入口：侧栏底部固定一个 `.nav-item`（`id="about"`、`icon="info"`），设置页不再保留「关于」标签。要改说明性内容只改关于页，避免两处口径不一致。
- 结构固定：`page-header` → `.about-grid`（两列，`gap: var(--ui-space-6)`，`980px` 以下单列）→ 品牌主卡（`.span-2`）→ 版本与运行环境 / 数据目录 / 数据与隐私 / 技术构成 → 开源许可（`.span-2`）→ 素材来源与致谢（`.span-2`）→ 免责声明 / 遇到问题时。
- 卡片一律用 `UICard`（`.ui-card`），不写 `p-*`、`rounded-*`、阴影或高优先级选择器覆盖；行式信息用 `.about-row`（`dt` 标签 + `dd` 取值），目录路径用 `.about-path`（等宽 + 复制按钮）。颜色只用 `--ui-*` 令牌。
- 取值必须来自真实数据：`CoreStatus`（握手返回的 `coreVersion` / `protocol` / `pid` / `port` / 目录 / 能力）与 `GetSystemInfo`（系统 / 线程 / 内存）。取不到写「—」或「未连接」，不得写死演示值。
- 版本号取自 `ui/src/build-info.ts`（读 `package.json`），不新增第二份硬编码；`:core:checkVersion` 保证它与 `gradle.properties` 一致。
- 许可全文 `ui/src/assets/licenses/AGPL-3.0.txt` 必须是仓库根 `LICENSE` 的逐字副本（前端不能跨 Vite root 导入），改许可时要同步副本，`scripts/ui-check.mjs` 会比对两者。
- AGPL 全文默认折叠，用动态 `import("…?raw")` 单独切块，展开后卡内滚动（`max-height: 320px`）：既不撑爆卡片，也不把 34 kB 正文塞进主包。
- 素材来源与版权声明必须保留（GPLv3 与上游附加条款要求展示已声明的版权），不得以「历史残留」为由删除；`scripts/ui-check.mjs` 会断言该段落与两份下载链接存在。

## 导航结构变更（1.0.0-preview.1）
- **「Java 管理」不再是一级页面**：侧栏工具组只剩「崩溃诊断」，Java 变成 `设置 → Java` 页签。
- 跨页跳转一律走 `nav.ts` 的 `navigate(target)`，不再各页面自己 `dispatchEvent("dendrite:navigate")`；
  需要落到某个页签时传 `{ page: "settings", tab: "java" }`。`nav.ts` 同时导出 `onNavigate()` 供 Shell 订阅。
- 深链接支持 `?page=settings&tab=java`（截图与外部直达用），`tab` 只接受 `personalization / general / download / java`。
- 设置导航现在是**三组**（外观 / 应用 / 运行时）、**四个页签**；`scripts/ui-check.mjs` 会断言这组数字，
  加页签时**必须同时改断言**，否则自检会红——这是有意的（防止"加了个入口但没人验证它真的能点开"）。

## 内容浏览（资源下载 · 模组/整合包/材质/光影）
- 布局：`.content-browser` 两列 = 左 `.content-filters`（内容源 / 游戏版本 / 加载器 / 分类 / 排序 / 安装目标）
  + 右 `.content-main`（`.content-topbar` 搜索 + `.content-grid` 卡片 + `.content-more` 加载更多）。
  1080px 以下自动单列。
- 卡片 `.content-card`：56px 图标位（`.content-card-icon`）、标题、`.content-card-author`（内容源 · 许可）、
  两行截断简介、分类 chip、右下 `.content-card-stats`（下载量 / 关注数）。hover 只做 **-2px 上浮 + 主色边框**。
- **严禁品牌元素**：可以借内容平台（Modrinth / CurseForge）的**布局与信息密度**，
  但不得出现它们的 logo、品牌色、slogan 或"Powered by …"，也不得把它们的图片作为资源加载。
  内容源只作为**事实标注**出现在 chip / 作者行里（"我们查的是哪个公开接口"）。
  `scripts/ui-check.mjs` 的「内容浏览」断言会扫描页面文本与 `<img>` 来源来守这条红线。
- 游戏页签的版本表保持既有类名（`.version-table` / `.version-table-row` / `.version-kind` /
  `kind-lost` / `.version-notes` / `.version-java` / `.version-lost`），因为考古与滚动断言依赖它们；
  只把工具栏换成 `.download-toolbar.panel` + 圆角搜索框。

## 游戏意外退出 · 排查面板（pages/ExitReport.tsx）
- 结构固定：`.exit-facts`（4 项事实）→ `.exit-finding`（结论，按严重度换左色条）→
  `.exit-section-title` + `.exit-actions`（8 个 `.exit-action`）→ 可选 `.exit-scan-result` → `.exit-pref` 开关。
- 每个动作必须是**能真的执行**的动作（跳页 / 调 RPC / 复制），不允许只放说明文字。
- 判定边界：「主动停止游戏」「退出码 0 且无崩溃证据」不弹；同一会话只弹一次；
  关掉提醒只关弹窗，主页崩溃横幅与崩溃诊断页照旧。
- 弹窗挂在 Shell（不是主页）：用户可能在退出前已经切到别的页面。

## 设置 · Java 运行时（pages/JavaSettings.tsx）
- 三张卡：`.java-stats`（概览 + 重新扫描）→ `.java-candidates`（官方可安装清单 + 进度）→
  `.java-runtimes`（已扫描到的运行时 + 删除入口）。
- 适配评分用 `.java-runtime-score.tone-good/fair/poor`（主色 / 第三色 / 错误色），**不要**给分数加环形图等装饰。
- "启动器安装"的运行时标 chip 且提供删除；系统安装的 Java 只显示「系统中已存在」，**不提供删除**。
- 下载失败必须显示中文原因（例如"若所在网络访问 github.com 受限，请配置出站代理"），
  不允许只留一个红色进度条。

## 深色优先的内容平台外观（1.0.0-preview.2）
- **默认外观是深色**（`theme.tsx` 的 `DEFAULT_APPEARANCE.scheme = "dark"`，种子色换成青蓝 teal）。
  浅色仍可在设置 → 个性化里切回；不是砍掉浅色，而是换了出厂值。
- `--ui-*` 令牌**跟随运行时 `--md-*`**（`index.css` 的 `:root` 里全部写成 `var(--md-xxx, 兜底值)`）：
  换主题色 / 换深浅 / 换密度时卡片、文字、主按钮自动一致，页面里不要再写死 HEX。
  浅色分支只做两件事：卡片底色回纯白、阴影回一点点（浅色里阴影才是有效层次）。
- 卡片：**深色下用「底色 + 1px 描边」分层，不用阴影**（`--ui-shadow-card: none`）。
  `.ui-card` 统一 16px 圆角 / 24px 内距 / 1px `--ui-border-soft` 描边。
- 主操作按钮跟随主题主色（原来的写死品牌蓝已去掉），圆角 10px。
- 页面标题 `h1` = 30px / 字重 700 / `letter-spacing: -0.022em`；`.page-subtitle` 行宽上限 680px。
- 侧栏选中项：主色文字 + 主色 16% 底色（不再只靠左侧小竖条）。

## 安装页（`?page=install`，独立页面）
- 装游戏从对话框改成**独立页面**：左列版本清单（正式版 / 含快照 / 考古 + 搜索），
  右列三张卡（安装目标 / 加载器与版本 / 开始安装）。
- 为什么改：一次安装要选版本、选加载器、选**加载器版本**、选目标，还要盯住上百个文件的进度；
  塞进 560px 弹窗里既挤又容易误关，而且进度无处安放。
- 下载页的「安装」按钮只负责 `sessionStorage.dendrite.installVersion = <版本>` 再跳过来，
  安装页读它做预选——**不要**再在下载页里自己弹安装框。
- 加载器与版本复用 `LoaderPicker`（`useLoaderAvailability` 会按 `installImplemented` 过滤），
  新增可安装加载器时不用改这个页面。

## 微软登录向导（`pages/Accounts.tsx`）
- 两种流程并列成两张可点卡片：**本机自动回调**（默认）/ **设备码**；选了之后点「开始登录」。
- 未配置 Azure 应用 ID 时，向导显示注册步骤 + 「去设置里填写」按钮，**不显示**假的"开始登录"。
- 设备码用大号等宽字展示（`.msa-code-value`），并给「复制代码」。
- 红线：**不要再要求用户复制浏览器地址栏**。旧方案已被微软拦到警告页，
  任何"粘贴回调地址"的文案都视为回归（`scripts/ui-check.mjs` 的「微软登录向导」断言会检查）。
