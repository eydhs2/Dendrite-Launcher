# HMCL 源码行为与信息架构分析（Dendrite Launcher 对标）

> **分析对象**：`hmcl_reference/`（HMCL-dev/HMCL，commit `2ab99eb`，JavaFX + Gradle，GPL-3.0）
> **分析范围**：`HMCL/src/main/java/org/jackhuang/hmcl`（454 个 Java 文件 / 99,278 行）、`HMCLCore/src/main/java`（437 个文件 / 63,157 行）、`HMCL/src/main/resources/assets/css/root.css`（2,226 行）、`assets/lang/I18N_zh_Hans.properties`。
> **交付物**：本文件（新建，只读分析，不改任何代码/其它文档）。
> **合规声明**：本报告只提炼**行为与信息架构**（交互序列、信息结构、尺寸/节奏/状态模型），**不复制代码、图标、文案、样式表**；下文出现的类名/方法名仅作证据定位。GPL-3.0 下「抄行为」与「抄实现」是两件事，落地时按行为点重写。
> **证据口径**：每条结论后给 `路径:行号` 或「类/方法」。凡不能从源码确认的，明确标「未确认」。

---

## 0. 文件路径与规模

| 项 | 值 |
|---|---|
| 报告文件 | `docs/design/HMCL-ANALYSIS.md`（本文件，新建） |
| 参考源码 | `hmcl_reference/`，HEAD = `2ab99eb`（"使用流式解析优化更新日志的流量请求 (#7468)"） |
| HMCL 模块 | 454 个 `.java` / 99,278 行；`ui` 包 205 个文件 |
| HMCLCore 模块 | 437 个 `.java` / 63,157 行（`download` 69 文件 / 7,692 行、`auth` 48 / 4,456、`task` 14 / 3,439、`game` 50 / 9,519） |
| 关键子包 | `ui/account` 10 文件 / 2,461 行；`ui/download` 12 / 2,529；`ui/instances` 28 / 10,309；`ui/construct` 62 / 10,287；`ui/decorator` 9 / 2,523；`theme` 24 / 5,610；`setting` 45 / 10,203 |
| 样式 | `assets/css/root.css` 2,226 行（M3/Monet 动态色角色 + 组件样式）；另有 4 个主题相关 css |
| 对照项目 | Dendrite Launcher：`ui/src`（React/TSX）+ `core/src/main/java/org/dendrite`（Java）+ `proto/launcher.proto`（gRPC） |

---

## 1. 一句话总结

**HMCL 最值得学的不是某个控件，而是两条结构性习惯：**

1. **「每个页面都是一个自带左侧子导航的完整工作台」**——进入页面 = 整页替换（页面自己拥有 200px 固定侧栏 + 内容区），所以左侧导航天然「换成该页的子导航」，返回靠导航栈 + 标题栏返回按钮，而不是页面里再套页面（`DecoratorAnimatedPage.java:26-33`、`RootPage.java:138-151`、`AccountListPage.java:90-173`）。
2. **「所有耗时操作都有一个分级状态机，且永远看得到『现在在干什么』」**——阶段（stage）→ 子任务（task）→ 文件/字节（transfer），配合任务列表、聚合速度、可后台化任务对话框；不靠一根「总进度条」撑场面（`TaskListPane.java:84-188`、`TaskExecutorDialogPane.java:80-146`、`Task.java:344-393`、`FetchTask.java:586-601`）。

把这两条做对，用户抱怨的「登录页不像账户管理器」「进度条不动」「一个套一个」会同时被解决；它们其实是同一个问题的三个投影：**信息架构没有被组织成页面/任务的状态机**。

---

## 2. A. 账户系统（最重要，直接对标）

> 参考：`ui/account/`（10 文件）、`setting/Accounts.java`、`ui/DialogController.java`、`game/TexturesLoader.java`、`ui/skin/`、`HMCLCore/auth/`

1. **账户页 = 自带侧栏的独立页面**：`AccountListPage extends DecoratorAnimatedPage implements DecoratorPage`，标题 `账户列表`（`state = State.fromTitle(i18n("account.manage"))`），因此进入后整页替换、左上角出现返回箭头（`AccountListPage.java:37,63`；`ui/decorator/DecoratorPage.java:32-48`）。
2. **左侧子导航 = 「添加账户」分类 + 各认证服务器**：分类标题 `i18n("account.create").toUpperCase()`（中文「添加账户」），条目依次为微软账户（`SVG.MICROSOFT`）、离线模式（`SVG.PERSON`）、每个已注册 authlib-injector 服务器（`SVG.DRESSER`，标题=服务器名，副标题=`getDisplayHostUrl()`，右侧行内 `SVG.CLOSE` 删除按钮）。侧栏内容由 `authServers` 列表监听重建（`AccountListPage.java:90-152`）。
3. **底部固定「添加认证服务器」**：`setSidebarBottom(addAuthServerItem)`，标题 `account.injector.add`（「添加认证服务器」），副标题「外置登录」，图标 `SVG.ADD_CIRCLE`，点击弹 `AddAuthlibInjectorServerPane`（`AccountListPage.java:160-173`；中文串见 `I18N_zh_Hans.properties` `account.injector.add`）。
4. **右侧账户行 = 卡片列表**：`ScrollPane + VBox`，styleClass `card-list`（padding 10 / spacing 10，`root.css:1111-1114`），每行是一个 `AccountListItem`（RadioButton + 自定义 skin），行内容 = 32px 头像 + 两行文本（`AccountListPage.java:175-189`；`AccountListItemSkin.java:51-76`）。
5. **行内文本语义**：标题 = 角色名（为空则显示 profile UUID 字符串），Classic 账户追加 ` - 登录名`；副标题 = 本地化登录类型（微软账户/离线模式/外置登录）+ 便携后缀（`account.portable`）+ 外置登录追加 `认证服务器: <name>`；authlib 副标题悬停显示服务器完整地址 tooltip（`AccountListItem.java:58-77`；`AccountListItemSkin.java:64-69`）。
6. **选中态 = 行首单选按钮**：`JFXRadioButton` 绑定 `skinnable.selectedProperty()`，整行 `setCursor(HAND)`、点击行即选中；`createSelectedItemPropertyFor(items, Account.class)` 与全局 `Accounts.selectedAccountProperty` 双向绑定（`AccountListItemSkin.java:45-49`；`AccountListPage.java:76`；`Controllers.java:219-227`）。
7. **行内 5 个图标操作（用户截图里看到的那些）**，从左到右：①**移动到便携/全局**（`PUBLIC`/`OUTPUT`，tooltip `account.move_to_portable`/`move_to_global`）②**刷新令牌**（`REFRESH` + spinner；非官方构建禁用并给说明 tooltip）③**皮肤**（`CHECKROOM`；离线账户打开 `OfflineAccountSkinPane`，在线账户选 PNG 上传）④**复制 UUID**（`CONTENT_COPY`，`FXUtils.copyText(account.getProfileID().toString())`，tooltip「复制该账户的 UUID」）⑤**删除**（`DELETE_FOREVER`，先 `Controllers.confirm` 二次确认）。均使用 30px 小 spinner 包裹，操作中行内转圈（`AccountListItemSkin.java:81-157`）。
8. **账户数据来源与持久化**：`Accounts.accounts` 是可观察列表（`observableArrayList(account -> new Observable[]{account})`，账户自身状态变化会触发 UI 刷新），来源是本地（便携/工作区）与全局两份元数据，写回时拆成 metadata + private data；`selectedAccount` 单独属性（`setting/Accounts.java:102-103,110-180`）。UI 侧由 `Controllers.getAccountListPage()` 一次性绑定（`Controllers.java:219-227`）。
9. **刷新机制（令牌过期/登录中）**：`refreshAsync()` = `account.clearCache()` + `logIn()`；若抛 `CredentialExpiredException` → `DialogController.logIn(account)` 弹出交互式重新登录（微软走 OAuth 向导、Classic 走账号密码框）；按钮 spinner 在 `whenComplete` 里收（`AccountListItem.java:85-104`；`DialogController.java:20-47`；`AccountListItemSkin.java:107-129`）。
10. **快捷切换账户**：侧栏账户卡右键 → `AccountListPopupMenu`（宽 220、maxHeight 260 的 `AdvancedListBox`，每项 = 32px 头像 + 名字 + 登录类型，当前账户 `setActive(true)`，点击即切换并关闭；无账户时显示斜体占位「暂无账户」）（`AccountListPopupMenu.java:43-75`；`RootPage.java:54-57`；`AccountAdvancedListItem.java:31-79`）。
11. **皮肤更改流程**：在线账户 = 行内皮肤按钮 → `FileChooser(*.png)` → 校验 64×32 / 64×64 → `NormalizedSkin` 判定 slim/wide → `account.uploadSkin(...)` → 再刷新；失败 dialog「皮肤上传失败」（`AccountListItem.java:125-168`）。离线账户 = `OfflineAccountSkinPane`：左侧 260×260 的 3D 皮肤画布（挥手/跑动动画、可旋转、支持拖 PNG 进画布），右侧皮肤来源选择（默认/Steve/Alex/本地文件/LittleSkin/CSL API），本地文件展开「模型(宽/细)+皮肤文件+披风文件」，CSL API 输入地址且有 1 秒防抖、URL 校验、地址非法时禁用确定（`OfflineAccountSkinPane.java:62-85,101-108,124-165,180-244`）。
12. **默认皮肤由 UUID 决定**：内置 9 slim + 9 wide 共 18 张默认皮肤，`Math.floorMod(uuid.hashCode(), 18)` 取图与模型；头像绘制从皮肤头部区域裁切（`TexturesLoader.java:117-136,235-311`）。
13. **离线账户高级项（用户会用到）**：离线创建表单里「UUID」收在「高级」折叠中，`promptText` 实时显示用户名派生 UUID；上传/创建时若用户名含特殊字符或 >16，先弹 10 秒倒计时警告确认；同时给出「购买 Minecraft」外链（`CreateAccountPane.java:240-249,462-502`；`I18N_zh_Hans.properties` `account.methods.offline.*`）。
14. **微软登录向导是显式状态机**：`sealed Step { Init, StartAuthorizationCodeLogin, WaitForOpenBrowser(url), StartDeviceCodeLogin, WaitForScanQrCode(userCode, verificationUri), DeviceLoginCompleted, LoginFailed(message) }`；每个 step 渲染不同 body：Init 给提示 + 登录按钮；浏览器流程等待时给可复制链接 + spinner；设备码流程给二维码（SVGPath 填充主色）+ 等宽字体大号代码（点击复制）+ 扫码说明；失败给 ERROR HintPane + 登录按钮可重试；全程底部固定「编辑账户个人信息 / 购买 Minecraft」链接；非官方构建直接禁用登录并提示（`MicrosoftAccountLoginPane.java:101-119,122-272,285-302,334-358`）。
15. **账户页的「留白」怎么控制**：侧栏固定 200px，右侧是 `card-list`（spacing 10），行本身即卡片（`card` 类：radius 4、padding 8、depth 1 阴影），没有大标题 hero、没有指标卡、没有同权重的大按钮组——页面只由「分类 + 行」构成（`AccountListPage.java:175-189`；`root.css:1088-1094`；`AccountListItemSkin.java:160-162`）。

> **与我们现状的差距（详见 §9）**：我们是**单页两段**（账户列表卡 + 外置认证服务器卡）+ 页头三个同权重按钮（`ui/src/pages/Accounts.tsx:234-364`），行内只有「设为主用/刷新/删除」（`Accounts.tsx:615-685`），没有左侧「添加账户」分类、没有皮肤、没有复制 UUID 图标、没有便携账户。

---

## 3. B. 下载与安装（用户说「根本没法用」）

> 参考：`ui/download/`（12 文件）、`ui/instances/DownloadPage.java`、`ui/instances/DownloadListPage.java`、`ui/InstallerItem.java`、`ui/instances/InstallerListPage.java`、`HMCLCore/task/`、`HMCLCore/download/`

1. **下载页是一个一级页面 + 两个分类的侧栏**：`DownloadPage extends DecoratorAnimatedPage`，侧栏 `下载游戏`（新游戏 / 整合包）与 `下载内容`（模组 / 资源包 / 光影 / 世界）两组，右侧内容区是 `TransitionPane + TabController`（tab 惰性初始化、切 tab 有上下滑动画 `TAB_UP/TAB_DOWN`）（`ui/download/DownloadPage.java:91-143`；`TabController.java:105-130`）。
2. **「新游戏」页 = 版本选择列表（VersionsPage）**：顶部卡片式搜索栏（搜索框 + 类型下拉 + 刷新按钮），中间列表，底部无操作条；行 = 32px 图标（正式版草方块/快照命令方块/旧版工作台 + 各加载器专属图标）+ 标题（显示版本号）+ 副标题（发布时间）+ 右侧 Tag（正式版/快照/愚人节/旧版/平台未测试/不支持）+ 尾随 2 个图标按钮（Wiki 外链、前进箭头）（`ui/download/VersionsPage.java:138-285,287-450`）。
3. **搜索与筛选**：搜索框支持 `regex:` 前缀正则；类型下拉对游戏版本是 `全部/正式版/快照/愚人节/旧版`（默认「正式版」），对加载器是 `全部/正式版/快照`（默认「全部」）；类型筛选只在「版本列表源能区分 release/snapshot」时出现（`DownloadProvider.hasType()` 仅 GAME/OPTIFINE/NEO_FORGE/LITELOADER 为 true）；有 loading / failed（点击重试）/ empty（点击返回）三态 notice-pane（`VersionsPage.java:315-365,414-489`；`HMCLCore/download/DownloadProvider.java:49-54`）。
4. **选择版本后不是「安装页」，而是「安装向导」**：`versionPageNavigator.onGameSelected()` → `Controllers.getDecorator().startWizard(new VanillaInstallWizardProvider(...))`，把向导页压到导航栈（有返回箭头/上一步），第一步就是加载器选择页；返回时回下载页同一 tab，状态不丢（`ui/download/DownloadPage.java:284-291,374-381`；`ui/instances/DownloadPage.java:120-143`；`Controllers.java:685-693`）。
5. **加载器选择 UI = 卡片网格 + 状态 + 互斥矩阵**：`InstallerItem.InstallerItemGroup` 按游戏版本给出一组卡片（FlowPane gap 16×16，卡片 180px 宽、高=0.7×宽），每张卡 = 加载器图标 + 名称 + 状态文字 + 右侧「安装/更换/移除」图标；状态有 4 种：可安装（「不安装」/「未安装」）、已安装（「版本 x」）、外部导入（「外部版本 x」）、不兼容（「与 Forge 冲突」置灰）。互斥关系硬编码：Forge/Fabric/Quilt/NeoForge/Cleanroom/LegacyFabric 两两互斥，LiteLoader/OptiFine/FabricAPI/QuiltAPI/LegacyFabricAPI 与一批互斥（`ui/InstallerItem.java:160-243`；`root.css:394-423`）。
6. **加载器集合按 MC 版本裁剪**：`gameVersion == null` 给全部 12 项；`1.12.2` 只给 {游戏, Forge, Cleanroom, LiteLoader, LegacyFabric(+API), OptiFine}；`<=1.13.2` 给 {游戏, Forge, LiteLoader, OptiFine, LegacyFabric(+API)}；其余给 {游戏, Forge, NeoForge, OptiFine, Fabric(+API), Quilt(+API)}（`ui/InstallerItem.java:210-234`）。
7. **安装的对象模型是「版本补丁（patch）」而不是「复制文件」**：每个组件安装后写入一份 `GameInstancePatch` 到实例清单，多个 patch 叠加 = 实例由「游戏 + 若干组件」组成；实例页的「已安装组件」列表也是从 patch/库坐标反推（`HMCLCore/game/GameInstancePatch.java`；`ui/instances/InstallerListPage.java:69-90`；`HMCLCore/download/*/*InstallTask.java` 均返回 `Task<GameInstancePatch>`）。
8. **安装进度不是一根总进度条，而是「阶段 + 子任务 + 传输」三层**：进度对话框（500×300）= 标题 + 任务列表 + 左下角聚合速度 + 取消按钮；任务列表里：**阶段行**（等待/运行/成功/失败 4 种图标，标题带 `count/total` 计数，如「下载库文件 - 12/37」）、**子任务行**（标题 + 右侧消息 + 自己的一根进度条，绑定该 Task 的 `progressProperty`）；阶段名通过 `StagesHintTask` 预注册（安装器会预先声明 `hmcl.install.game:1.21.4`、`hmcl.install.forge:<ver>` 等阶段串）（`ui/construct/TaskExecutorDialogPane.java:80-146`；`ui/construct/TaskListPane.java:40-188,317-434`）。
9. **进度的更新频率与来源是量化的**：`Task.updateProgress` 节流为「每秒最多一帧 + 完成必须发」，并做了 FX 线程合并（`Task.java:344-393`）；单文件进度来自 HTTP `Content-Length` 累计（`FetchTask.java:271`）；聚合速度由 1 秒一次的 `Timer` 广播 `SpeedEvent`，对话框左下角只显示速度（`FetchTask.java:586-601`；`TaskExecutorDialogPane.java:137-143`）；**HMCL 不显示「剩余时间/ETA」**（全仓只有 `formatSpeed`，无 ETA 实现；「剩余」相关匹配均为无关代码）——这点很重要：用户要学的不是 ETA，而是「阶段 + 计数 + 单任务进度 + 速度」。
10. **进度对话框可后台化、并进入任务中心**：对话框可「最小化到后台」继续跑，标题栏右上角任务按钮随 `TaskManager` 状态切换为空/待办 spinner/运行 spinner，点开 `TaskManagerPage` 看所有任务；任务按串行队列提交，后台完成的任务把「下一步动作」（如「安装」）挂起，回来再执行（`TaskExecutorDialogPane.java:164-220,268-306`；`MainWindowPane.java:179-205`；`Controllers.java:662-693`）。
11. **完成/失败/取消的呈现**：成功 = 成功 dialog（可带 success_message）后结束；失败 = 错误 dialog（带堆栈，或走 `FailureCallback`），OOM 单独处理；取消 = `CancellationException` 静默收尾；向导注册的 `TaskCleanup` 在流结束时释放仓库草稿，避免 UI 与磁盘不一致（`TaskExecutorDialogWizardDisplayer.java:31-112`；`ui/instances/DownloadPage.java:337-361`）。
12. **版本号从哪来（每个加载器一条 API）**：游戏 = Mojang `piston-meta .../version_manifest.json`；Forge = HMCL 聚合元数据 `https://hmcl.glavo.site/metadata/forge/`（失败回退 maven 直链）；NeoForge = `https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge`（含 forgecdn 镜像）；Fabric = `https://meta.fabricmc.net/v2/versions/loader` + `/game`；Quilt = `https://meta.quiltmc.org/v3/versions/loader` + `/game`；LegacyFabric = `https://meta.legacyfabric.net/v2/versions/loader` + `/game`；LiteLoader = **内置资源** `assets/liteloader/versions.json`（随 HMCL 发布，不联网拉列表；安装包从 `https://dl.liteloader.com/versions/` 取）；Cleanroom = `https://hmcl.glavo.site/metadata/cleanroom/index.json`；OptiFine = 仅 BMCLAPI 镜像 list（基类对官方源直接 `UnsupportedOperationException`）；Fabric API / Quilt API / LegacyFabric API = Modrinth 项目版本（`HMCLCore/download/*/*RemoteVersion.java`；`DownloadProvider.java:159-234,240-310`；`HMCLDownloadProvider.java:158-197`）。
13. **下载源/镜像模型**：版本列表源与文件下载源是两个独立设置（`DownloadSource {DEFAULT, OFFICIAL, MIRROR}`），`DownloadCandidates` 负责「多 URL 顺序回退」，BMCLAPI 规则表把 mojang/maven/fabric-meta/liteloader/authlib-injector 等 host 映射到镜像；Forge/NeoForge 版本列表在官方与镜像之间做 `FallbackTask`（`ui/main/DownloadSettingsPage.java:53-120`；`HMCLDownloadProvider.java:139-197,207-254`；`HMCLCore/download/DownloadCandidates.java`）。
14. **内容（模组/整合包/资源包/光影/世界）是另一套浏览页**：`DownloadListPage` = 搜索 + 分类树（带缩进层级）+ 排序 + 分页（50/页）+ 来源切换 + 「安装到实例」选择器，卡片点击进详情弹窗（版本、依赖列表按 REQUIRED/OPTIONAL/EMBEDDED 分组、变更日志、安装/另存为）；下载完成后可「后台继续」，完成后任务面板保留「安装」动作（`ui/instances/DownloadListPage.java:101-187`；`ui/instances/DownloadPage.java:496-660`；`Instances.java:80-118`）。
15. **「没有实例」时的默认路径是全自动的**：主页主按钮文案变「开始游戏」，点击 = 拉最新正式版列表 → 过滤平台不支持 → 建实例 → 调用 builder 安装 → 启动，全程只显示任务对话框；tooltip 写「安装并启动最新正式版游戏」（`ui/main/MainPage.java:223-245,345-381`）。

> **与我们现状的差距**：我们的进度条**确实有可静态定位的 bug**：`ui/src/pages/InstallDialog.tsx:30` 用 `const events: InstallEvent[] = []`，`push()` 里 `events.push(event)` 后 `listener?.(events)`，而 `InstallProgressBody` 的订阅是 `useState` 的 `setEvents`（`InstallDialog.tsx:122-127`）——**每帧传入的是同一个数组引用，React 会 bail out 不重渲染**，所以对话框内进度「根本不动」；同一文件 `InstallDialog.tsx:133` 又用「最后一条事件的 `overallProgress`」，日志帧会把百分比打回去。`InstallGame` 全页路径（`ui/src/pages/InstallGame.tsx:168-193`）用的是逐字段 `setProgress`，不触发该 bug，但它的进度/主操作在折叠线下（见 `docs/design/UI-DIAGNOSIS.md` §9 04-install）。HMCL 的做法是从信息模型上避免「一根总条」：按任务/阶段显示，天然不会「不动」。

---

## 4. C. 导航与主框架

> 参考：`ui/decorator/`（9 文件）、`ui/main/RootPage.java`、`ui/main/MainPage.java`、`ui/construct/Navigator.java`、`ui/construct/AdvancedListBox.java`、`ui/animation/`

1. **HMCL 没有「共享侧栏」，而是每个页面自带侧栏**：`DecoratorAnimatedPage = BorderPane`，左侧固定 200px（`FXUtils.setLimitWidth(left, 200)`）+ 中间内容；侧栏是一个 `AdvancedListBox`（可放分类标题 `ClassTitle`、行项 `AdvancedListItem`、tab 项、底部固定项）。所以「点左侧导航进入页面 → 左侧导航换成该页子导航」实际是**整页替换**：新页面渲染它自己的侧栏（`DecoratorAnimatedPage.java:26-33`；`AdvancedListBox.java:47-147`）。
2. **主页就是 RootPage**：侧栏分三组——`账户`（账户卡，右键快速切换）、`实例`（当前实例卡、实例列表、下载）、`启动器设置`（设置、Terracotta、反馈）；主页内容 `MainPage` 由 RootPage 放在中间（`RootPage.java:44-155`）。
3. **账户页/下载页/设置页/实例页/实例详情页各自有一套子导航**：账户页 = 添加账户分类 + 认证服务器；下载页 = 新游戏/整合包/模组/资源包/光影/世界；设置页 = 全局游戏设置/Java/通用/外观/下载/帮助/反馈/关于；实例详情页 = 游戏设置/已安装组件/模组/资源包/世界/蓝图/截图/服务器（`AccountListPage.java:90-173`；`ui/download/DownloadPage.java:132-141`；`ui/main/LauncherSettingsPage.java:67-77`；`ui/instances/GameInstancePage.java:82-104`）。
4. **页面栈 + 标题栏状态是返回机制的全部**：`Navigator extends TransitionPane` 内部 `Stack<Node>`，`navigate()` push、`close()` pop，`canGoBack() = size>1`，每次切换发 `NAVIGATING/NAVIGATED/EXITED` 事件并回调 `PageAware.onPageShown/Hidden`（`Navigator.java:44-133`）。
5. **返回箭头在标题栏「左上角」（不是右上角）**：`MainWindowPane.createNavBar()` 在 `state.backable()` 时把 `SVG.ARROW_BACK` 按钮加在标题栏最左侧，点击 `decorator.back()` → `navigator.close()`；`state.backable()` 由页面声明（`State.fromTitle` 默认 true，主页 MainPage 显式 false）；ESC 也触发返回（`MainWindowPane.java:259-273`；`DecoratorPage.java:32-48`；`Decorator.java:1058-1067,1147`；`MainPage.java:114`）。
6. **返回/关闭的层级语义**：导航栈 > 2 时标题栏出现「关闭/主页」按钮（`canClose` + `showCloseAsHome`）；页面实现 `isPageCloseable()` 时优先走 `closePage()`，否则 `navigator.clear()` 回根页（`MainWindowPane.java:275-285`；`Decorator.java:1050-1056,1080-1101`）。
7. **标题栏本身也在「导航」**：页面状态变化时标题栏整体换一帧，按方向做 50px 水平位移 + 渐隐（NEXT 从右进 / PREVIOUS 从左进），时长 `Motion.SHORT4 = 200ms`、曲线 `Motion.EASE`（`MainWindowPane.java:232-253,329-403`；`Motion.java:715-724`；`TransitionPane.java:26-32`）。
8. **页面切换动画是「双栏差速 + 淡入」**：`ContainerAnimations.NAVIGATION`——旧页左栏向 -30px、内容 +30px 并淡出；新页左栏/内容从 -30/+30 回到 0，总时长 200ms（两段 half=100ms）；`FORWARD/BACKWARD` 用于向导推入（基于宽度 20% 的位移 + 淡入，M3 transition pattern），返回时自动用 opposite（`ContainerAnimations.java:119-253`；`Navigator.java:111-116`）。
9. **页面实例会被缓存并预热**：`Controllers` 持有 Root/GameList/GameInstance/Settings/Account/Download 等页面单例；`prepareXxxPage()` 在鼠标悬停导航项时通过 `prewarmPage()` 在隐藏层做一次布局，点进去首帧不卡（`Controllers.java:143-248`；`AdvancedListItem.setPrepareAction`；`RipplerContainer.setPrepareAction`；`Decorator.java:320-327`）。
10. **页面内子导航 = TabController（惰性 + 保持状态）**：`TabItem` 首次选中才创建节点；切 tab 用 `TAB_UP/TAB_DOWN` 上下滑动；离开页面时 `onPageHidden` 停掉定时器/监听（`TabController.java:105-130`；`LauncherSettingsPage.java:82-90`）。
11. **导航不是「弹窗叠弹窗」**：安装/整合包安装是**向导页**（压栈，可返回上一步），不是 modals；modal 只用于确认/表单/任务进度。这个划分让我们能直接判定「一个套一个」的修法：**把子流程做成压栈页面或页内 tab，而不是在当前页里再铺一层页面壳**。
12. **窗口尺寸（回答「初始窗口太大」）**：内容区**初始 = 最小 = 800 × 490**（`MIN_CONTENT_WIDTH=800`；`MIN_CONTENT_HEIGHT = 450 + 40 标题栏`；初始值取 `max(800, 上次宽度)`、`max(490, 上次高度)`，`LauncherState` 默认 0 → 首次即 800×490）。窗口位置/尺寸以屏幕比例保存（`Decorator.java:85-88,697-720`；`LauncherState.java:100-175`；`WindowBounds.java`）。换言之：**HMCL 在 800×450 的页面区里放下账户/下载/实例/设置全部内容**。
13. **窗口装饰细节**：自绘阴影 8px、圆角 8px（Windows）/32px（其它）、标题栏可拖动/双击最大化、F11 全屏、可用原生装饰时接管（`Decorator.java:96-121`；`MainWindowPane.java:41-44,126-137`；`Decorator.java:1104-1157`）。
14. **标题栏右侧固定 4 个按钮**：任务（状态图标/spinner）、帮助（打开反馈链接）、最小化、关闭；标题栏左侧是返回（可返回时）+ 关闭/主页（栈>2 时）+ 标题；`state.refreshable()` 时右侧再加刷新（`MainWindowPane.java:170-230,259-327`）。
15. **导航的可访问性/键盘**：ESC=返回；事件路由会把键盘事件转发到当前页面/弹窗（`Decorator.setupInputRouting`）；导航项支持 hover 预热、右键弹出上下文（账户/实例卡）（`Decorator.java:1104-1147`；`RootPage.java:54-57,74-85`）。

> **与我们现状的差距**：我们是**固定 4 项 rail + 页内锚点/抽屉**（`ui/src/nav.ts:16-125`；`ui/src/design/PageShell.tsx:3-59`），子页面（install/accounts/about）不换侧栏、不在标题栏放返回，而是在页头放一个「返回资源下载」文字按钮（`ui/src/pages/InstallGame.tsx:223-232`）——这就是用户说的「一个套一个」。HMCL 的模型是「整页替换 + 页面自带子导航 + 标题栏返回」，两者要在同一层解决，而不是加更多按钮。

---

## 5. D. 启动区与实例

> 参考：`ui/main/MainPage.java`、`ui/instances/GameListPopupMenu.java`、`ui/instances/GameListPage.java`、`ui/instances/GameListCell.java`、`ui/instances/GameInstancePage.java`、`ui/instances/Instances.java`、`HMCLCore/game/GameComponentAnalyzer.java`、`DefaultGameInstance.java`

1. **启动区是主页右下角的一个「按钮组」**：`launch-pane` 固定 230×57，内含主按钮 200×55（VBox：16px「启动游戏」+ 12px 当前实例 id）+ 27×55 的三角按钮；主按钮背景 = `primary-container`，两者拼成一个圆角组（主按钮右侧 3px 分隔线、左圆角；三角按钮右圆角），整个按钮组带 1px 上移（`MainPage.java:201-302`；`root.css:431-483`）。
2. **三角按钮的弹窗在按钮「上方」**：`GameListPopupMenu.showAndGetPopup(menuButton, PopupVPosition.BOTTOM, PopupHPosition.RIGHT, 0, -menuButton.getHeight(), instances)`；结合 JFXPopup 的定位实现：`anchorY = owner 底部 + offsetY`，再由 `JFXPopupSkin.reset()` 在 `vAlign==BOTTOM` 时整体上移自身高度 `control.setY(y - container.height + offsetY)` → 弹窗底边正好贴在按钮顶边；`hAlign==RIGHT` 时右对齐按钮右缘（`MainPage.java:250-298`；`hmcl_reference/HMCL/src/main/java/com/jfoenix/controls/JFXPopup.java:133-163`；`hmcl_reference/HMCL/src/main/java/com/jfoenix/skins/JFXPopupSkin.java:87-93`）。**注意**：`JFXPopup.java`/`JFXPopupSkin.java` 是 HMCL 仓库内自带的 jfoenix 实现，属第三方 MIT 代码，我们只借鉴定位行为。
3. **三角的交互细节**：再点一次关闭（`GameListPopupMenu.hideShowing(owner)`）；打开时三角 `ARROW_DROP_UP` 旋转 -180°（200ms，`RotateTransition`），关闭时转回；右键点主按钮或三角也等于打开弹窗；tooltip「切换实例」（`MainPage.java:250-298`）。
4. **悬浮窗内容 = 实例列表**：`JFXListView` 固定行高 50、宽 300、高度按 `items*50+2` 自适应、最大 365；每行 = 32px 图标 + 两行（实例标题 + 版本/标签），点击行即选中实例并关闭；空列表显示斜体「实例为空」（`GameListPopupMenu.java:90-186`）。
5. **无实例时的启动按钮是「全自动安装 + 启动」**：主按钮文案「开始游戏」、tooltip「安装并启动最新正式版游戏」，点击 → 拉官方版本表 → 取最新正式版且平台受支持 → 建实例 → builder 安装 → 启动；出错弹错误 dialog 并给「前往下载」按钮（`MainPage.java:223-245,345-381`；`Instances.java:353-373`）。
6. **启动前强制账户检查**：`Instances.launch` 先 `ensureSelectedAccount`——没账户/新建配置等情况先弹 `CreateAccountPane`（含新建即选服务器逻辑），登录成功后才继续启动；取消则不启动（`Instances.java:399-427`）。
7. **主页还承载「状态反馈」**：开发版公告卡（可关闭、记住已读）、更新气泡（230×55，从右侧滑入 320ms，可关闭）、启动区按钮副标题显示当前实例（`MainPage.java:118-199,319-336,396-420`）。
8. **实例列表页 = 侧栏（游戏目录）+ 列表 + 工具条**：侧栏列出多个游戏目录（每个目录右键「编辑/在文件夹中打开」）+「新建游戏目录」，底部「全局游戏设置」；列表工具条 = 刷新 / 新建游戏 / 导入整合包 / 搜索（搜索框与按钮工具条之间用 `FADE` 切换，搜索 100ms 防抖、支持 `regex:`）；空态和失败态都有动作（`GameListPage.java:57-106,117-268`）。
9. **实例行 = 单选 + 图标 + 两行 + Tag + 3 个行内动作**：`radio + 32px 图标 + 标题/副标题 + Tag（如「可更新」）+ 右侧〔更新 / 设置 / 更多〕`；更多菜单 = 测试启动、生成启动脚本、重命名、复制、删除、导出整合包、打开游戏文件夹、实例管理；行右键同样弹该菜单（`GameListCell.java:59-231`）。
10. **实例识别（加载器）是显式的组件分析器**：`GameComponentAnalyzer` 先读清单 `patches`（patch id 命中 `GameComponentType` 即认，版本取 patch.version），再对 launch manifest 的 libraries 逐个用 `GameComponentType.matchLibrary` 匹配（Forge 按 `net.minecraftforge` + artifacts 且排除 NeoForge；NeoForge 按 `net.neoforged.fancymodloader`；Fabric 按 `net.fabricmc:fabric-loader` 且排除 legacyfabric；Quilt 按 `org.quiltmc:quilt-loader`；LiteLoader/OptiFine/Cleanroom/LegacyFabric 各有坐标规则）；版本号有专门提取（Forge 从库版本正则、NeoForge 从 `--fml.neoForgeVersion` 参数），并判断 `isModded()`（mainClass 包名）（`HMCLCore/game/GameComponentAnalyzer.java:19-56,140-179`；`HMCLCore/game/GameComponentType.java:19-211`）。
11. **Minecraft 版本识别**：优先用 client jar SHA1 在已知版本表里查，查不到再从 jar 内容探测；识别失败返回 unknown 并日志告警（`DefaultGameInstance.java:155-237`；`GameVersionNumber.getKnownVersions()/detectFromJar`）。
12. **实例详情页 = 8 个子页的自带侧栏页面**：游戏设置 / 已安装组件 / 模组 / 资源包 / 世界 / 蓝图 / 截图 / 服务器；标题栏左上角返回箭头回实例列表（`GameInstancePage.java:38-120`）。
13. **全局/实例双层设置是 HMCL 的实例模型核心**：全局有一组预设（`GameSettingsPage<Preset>`），每个实例可继承或覆盖（`IndependentSettingBinder` / `InheritableProperty`），典型字段包括内存、窗口、Java、版本隔离、JVM 参数等；「版本隔离」决定实例运行目录（全局/实例特定）（`setting/GameSettings.java`；`ui/game/GameSettingsPage.java`；`ui/game/IndependentSettingBinder.java`；`setting/DefaultIsolationType.java`；`ui/instances/DownloadPage.java:333-352`）。
14. **启动能力面**：正常启动、测试启动（`setTestMode`）、快速进入世界/服务器（`QuickPlayOption.SinglePlayer/MultiPlayer`）、生成启动脚本（Windows .bat/.ps1、macOS .command、Linux .sh，可选 QuickPlay 注入）（`Instances.java:297-343,375-397`；`LauncherHelper.java`）。
15. **仓库快照模型**：实例列表/详情都读 `HMCLGameRepositorySnapshot`（不可变快照），仓库 refresh 后发布新快照，UI 监听快照更新；安装/删除等写入走 draft（`HMCLGameRepositorySnapshot` / `HMCLGameRepositoryDraft` / `repository.refreshAsync()`；`GameListPage.java:204-222`；`GameInstancePage.java:64-72`）。

> **与我们现状的差距**：我们的启动区在主按钮右键才出菜单（启动/快速启动），没有三角、没有「上方悬浮窗选实例」；实例切换在实例名旁边的下拉里（`ui/src/pages/Home.tsx:313-366,400-451`）。我们已有实例行内菜单的基础（`Instances.tsx` 的抽屉/菜单）但缺「测试启动/启动脚本/快速进入世界/服务器」等动作。

---

## 6. E. 加载器支持清单（供裁剪决策）

> 证据：`HMCLCore/game/GameComponentType.java`（组件枚举 + 识别规则）、`HMCLCore/download/*/`（安装任务与版本 API）、`ui/InstallerItem.java`（UI/互斥/版本裁剪）。

**HMCL 的组件枚举一共 12 项，其中没有 Forbric / Morrow**（Terracotta 是官方联机平台，不在此枚举内）：

| 组件 | 识别依据（源码） | 安装方式（源码） | 版本列表 API | 主流度 | 裁剪建议 |
|---|---|---|---|---|---|
| Vanilla（GAME） | 版本由实例版本识别提供，`matchLibrary=false`（`GameComponentType.java:22-27`） | `GameInstallTask`（client + libraries + assets） | `piston-meta …/version_manifest.json` | 必须 | **保留** |
| Forge | `net.minecraftforge` + `forge/fmlloader/minecraftforge`，排除 NeoForge（`:69-96`） | `ForgeNewInstallTask`/`ForgeOldInstallTask`（官方 installer 无头运行） | HMCL 聚合元数据 `hmcl.glavo.site/metadata/forge/`，回退 maven | 必须 | **保留** |
| NeoForge | `net.neoforged.fancymodloader:core/loader`（`:103-184`） | `NeoForgeInstallTask`/`NeoForgeOldInstallTask` | `maven.neoforged.net/api/maven/.../neoforge`（+forgecdn 镜像） | 必须（1.20.2+ 生态） | **保留** |
| Fabric | `net.fabricmc:fabric-loader` 且无 `net.legacyfabric`（`:47-62`） | `FabricInstallTask`（meta JSON → 写 patch） | `meta.fabricmc.net/v2/versions/loader` + `/game` | 必须 | **保留** |
| Fabric API | `net.fabricmc:fabric-api`（`:63-68`） | `FabricAPIInstallTask`（下载并放进 mods） | Modrinth 项目版本 | 主流（大量整合包依赖） | 保留但**后置**（可作为普通 mod 下载） |
| Quilt | `org.quiltmc:quilt-loader`（`:199-204`） | `QuiltInstallTask` | `meta.quiltmc.org/v3/versions/loader` + `/game` | 小众（Fabric 生态分支） | 可裁剪/后置 |
| Quilt API（QSL/QFAPI） | `org.quiltmc:quilt-api`（`:205-210`） | `QuiltAPIInstallTask` | Modrinth | 很小众 | **可裁剪** |
| Legacy Fabric | `net.fabricmc:fabric-loader` 且存在 `net.legacyfabric`（`:28-40`） | `LegacyFabricInstallTask` | `meta.legacyfabric.net/v2/...` | 小众（1.3–1.13.2 老版本） | **可裁剪** |
| Legacy Fabric API | `net.legacyfabric:legacyfabric-api`（`:41-46`） | `LegacyFabricAPIInstallTask` | Modrinth | 很小众 | **可裁剪** |
| LiteLoader | `com.mumfrey:liteloader`（`:185-190`） | `LiteLoaderInstallTask`（手写继承 JSON + launchwrapper tweaker） | 内置 `assets/liteloader/versions.json`（不联网；安装包 `dl.liteloader.com/versions/`） | 已停更（1.5.2–1.12.2） | **可裁剪**（或标「已停止维护」只读展示） |
| OptiFine | `net.optifine/optifine` 且 artifactId 不含 launchwrapper（`:191-198`） | `OptiFineInstallTask`（下 installer、抽 jar、打 patch） | **仅 BMCLAPI 镜像 list**（官方源基类直接不支持） | 主流（但作为优化 mod 更常见） | 保留为「组件/手动安装说明」，**不要**当独立 loader 承诺 |
| Cleanroom | `com.cleanroommc:cleanroom`（`:97-102`） | `CleanroomInstallTask`（GitHub Release installer 无头运行） | `hmcl.glavo.site/metadata/cleanroom/index.json` | 小众（仅 1.12.2） | **可裁剪** |

**另外两类「不是加载器、但被 HMCL 当组件管理」的**：Java 运行时（`download/java/`：Mojang `all.json` + foojay Disco API，`JavaDownloadDialog`/`JavaManagementPage`）与各类内容（`addon/`：模组/资源包/数据包/光影/世界/整合包，`ModLoaderType` 供内容过滤）。**HMCL 没有 Forbric、Morrow、Terracotta 加载器支持**（`GameComponentType` 无对应项；Terracotta 是官方联机平台，`ui/terracotta/`，与加载器无关）。

---

## 7. F. 实用小功能清单（用户要「学着加」）

> 「我们当前」列基于本仓库 `ui/src`、`core/src` 现状（有证据的给路径；未核对的标「未核对」）。

> 合并为 15 组（组内多项仍对应 §9 的具体编号）。

| # | 功能组（HMCL 行为） | HMCL 源码位置 | 我们当前 | 该抄的行为点 |
|---|---|---|---|---|
| 1 | **账户列表**：多账户 + 单选当前账户 + 令牌过期 Badge + 便携账户标记 | `ui/account/AccountListPage.java`；`AccountListItem.java:58-77` | **有**（`ui/src/pages/Accounts.tsx:615-685`：Badge「使用中/令牌过期」） | ACC-01/02/09 |
| 2 | **账户行内动作**：移除 / 刷新令牌 / 皮肤 / 复制 UUID / 移动便携/全局 | `AccountListItemSkin.java:81-157`；`AccountListItem.java:85-168` | **部分**（只有设为主用/刷新/删除；UUID 仅可选文本 `Accounts.tsx:640`） | ACC-03 |
| 3 | **账户快捷入口**：右键账户卡快速切换；认证服务器注册/删除/登录/拖 URL 注册 | `AccountListPopupMenu.java`；`AccountListPage.java:118-173`；`AddAuthlibInjectorServerPane`；`AuthlibInjectorDnD`（`Decorator.java:261-264`） | **部分**（服务器 CRUD/登录/可达 Badge 已有 `Accounts.tsx:297-363`；无快速切换浮层、无拖 URL） | ACC-04/05 |
| 4 | **账户创建**：离线 UUID 高级折叠 + 用户名合法性 10s 倒计时警告 + 购买链接；微软双流程（本机回调/设备码二维码）+ 错误码分诊 + 复制代码 | `CreateAccountPane.java:240-249,462-502`；`MicrosoftAccountLoginPane.java:101-272` | **部分**（离线 UUID 派生说明 `Accounts.tsx:68`；微软两流程 + 错误文案已有 `Accounts.tsx:155-593`，无二维码/无购买链接/无倒计时） | ACC-06/07 |
| 5 | **皮肤**：3D 预览（旋转/动画）/ 拖放改皮肤 / 来源选择（默认/本地/皮肤站）/ 默认皮肤按 UUID 派生 | `OfflineAccountSkinPane.java:62-165`；`TexturesLoader.java:117-136`；`ui/skin/` | **无** | ACC-08 |
| 6 | **实例行内动作**：更新 / 设置 / 更多（测试启动、生成启动脚本、重命名、复制、删除、导出整合包、打开目录） | `GameListCell.java:102-231` | **部分**（`Instances.tsx` 有启动/设置/更多与导入导出；无测试启动/启动脚本） | INS-03 |
| 7 | **设置继承模型**：全局设置预设 + 实例级字段覆盖（「跟随全局/独立」）+ 版本隔离 | `ui/game/GameSettingsPage.java`；`IndependentSettingBinder.java`；`setting/GameSettings.java` | **部分**（实例抽屉有内存/Java/加载器版本 `Instances.tsx`；无统一「跟随全局」模型） | INS-04 |
| 8 | **多游戏目录**：目录列表 + 新建/编辑 + 目录级设置 + 侧栏切换 | `ui/directory/GameDirectoryPage.java`；`GameDirectoryManager` | **未核对**（Core 有 `GameDirectory`，UI 未见目录管理页） | INS-05 |
| 9 | **世界备份**：按时间戳命名，创建/恢复/删除；备份文件随世界管理页 | `ui/instances/WorldBackupsPage.java:50-120`；`WorldBackupTask.java` | **无** | QOL-01 |
| 10 | **模组管理**：更新检查 + 模组列表（启用/禁用/搜索/打开目录） | `ui/instances/AddonUpdatesPage.java`；`ModListPage.java` | **部分**（只有一次性「检查模组」扫描 `Instances.tsx:311-335`；无启停列表） | QOL-02 |
| 11 | **Java 与内存**：扫描 / 下载安装 / 禁用 / 适配评分 / 内存占用状态条 | `ui/main/JavaManagementPage.java`；`JavaDownloadDialog.java`；`MemoryStatusBar.java` | **有**（`JavaSettings.tsx` 已含安装/评分；未见内存状态条） | QOL-03 |
| 12 | **外观**：主题包导入/导出/优先级 + 主题色/背景（内置/网络/纯色/主题色）/ 字体（UI+日志）/ 抗锯齿 / 标题栏透明 / 关闭动画 | `ui/main/ThemePackManagementPage.java`；`PersonalizationPage.java:416-1293`；`FontManager.java`；`AnimationUtils` | **有**（`ui/src/pages/Settings.tsx` 外观区 + `ui/src/themes/`；主题包导入导出已有；字体/动画开关未核对） | QOL-04/12 |
| 13 | **网络与缓存**：版本列表源/文件源/默认内容源（Modrinth/CurseForge）/代理/镜像映射/缓存目录与清理/并发 | `ui/main/DownloadSettingsPage.java:53-120`；`HMCLDownloadProvider.java` | **部分**（Settings 有下载源与镜像说明；缓存清理/并发/代理未核对） | QOL-05 |
| 14 | **诊断**：日志导出（最近 5 个日志 zip）/ 打开日志文件夹 / 日志窗口 / 崩溃窗口 / 崩溃分析（结论+置信度+判定路径） | `ui/main/SettingsPage.java:189-372`；`ui/LogWindow.java`；`GameCrashWindow.java`；`HMCLCore/game/CrashReportAnalyzer.java` | **部分**（`Settings.tsx`/`Crash.tsx`/`ExitReport.tsx` 有导出与诊断；未见日志窗口） | QOL-06 |
| 15 | **效率/工具**：任务中心（后台任务+待完成动作+标题栏状态）/ 启动脚本（bat/sh/ps1）/ QuickPlay（进世界/服务器）/ 拖拽整合包·json·NBT 入窗 / NBT 编辑器 / 世界·服务器·截图·蓝图管理 / 公告·更新气泡·多语言 | `ui/TaskManagerPage.java`；`Instances.java:297-343,375-397`；`RootPage.java:162-185`；`ui/nbt/NBTEditorPage.java`；`ui/instances/*Page.java`；`ui/main/MainPage.java:118-199` | **部分**（无任务中心/脚本/QuickPlay/拖拽安装/NBT/世界·服务器·截图页；公告与多语言未核对） | QOL-07..12 |

---

## 8. G. UI 设计理念总结（用于收敛留白）

> 证据：`assets/css/root.css`（行号见括号）、`ui/decorator/Decorator.java`、`ui/main/MainPage.java`、`ui/construct/*`。HMCL 的视觉是 Material 3 / Monet 动态色（`theme/` 24 文件，种子色可从壁纸提取，`WallpaperColorExtractor`；`Themes.java:166-240`）。

1. **固定信息骨架，不固定留白**：侧栏固定 200px（`DecoratorAnimatedPage.java:28`），内容区自己滚动；页面 = 标题栏 + 内容，没有 hero/问候/指标卡这种「内容平台语法」。
2. **卡片不是页面结构，只是行的容器**：`.card` = radius 4、padding 8、低透明度 surface + 极浅阴影；`card-list` = padding 10 / spacing 10；`md-list-cell` = 仅底部 1px 分隔线、选中时换 `secondary-container` 底色。没有「每行一个大卡片 + 大按钮」的卡片墙（`root.css:1088-1127`）。
3. **基础字号阶梯小且克制**：正文/列表标题 13–15px、副标题 10–12px、Tag 11px、标题栏 14px、对话框正文 14px；`CLASS_TITLE` 分类标题 12px + 下划线；没有 20px+ 的页面大标题（`root.css:121-145,175-185,232-244,302-339,1826-1828`；`FontManager.DEFAULT_FONT_SIZE=12`）。
4. **列表行高由内容定：** 高级列表项 padding `10 16`（上下留 10）；两行列表标题 15 / 副标题 12；tab 标签 padding `10 17`；安装器卡片宽 180、高 = 0.7×宽（≈126）；`advanced-list-box-content` 顶部只留 12px（`root.css:170-173,302-320,512-522,398-423,249-252`）。
5. **对话框尺寸克制**：`jfx-dialog-layout` padding `24 24 16 24`、radius 4；任务进度对话框固定 500×300；账户创建对话框宽度 560；微软登录最大宽度 650（`root.css:536-539`；`TaskExecutorDialogPane.java:83-84`；`CreateAccountPane.java:184`；`MicrosoftAccountLoginPane.java:84`）。
6. **控件尺寸有明确档位（不是连续自由值）**：启动区 230×57、主按钮 200×55、三角 27×55、圆角 4；分类行 padding 10/16；图标按钮 30×30；Tag 圆角 999；安装器卡片 prew 180。整体是「32 图标 / 30 小按钮 / 40 行高 / 55 主按钮」几个档（`root.css:431-483`；`AccountListItemSkin.java:107-110`；`InstallerItem`）。
7. **选中/激活靠「浅色底 + 粗体 + 图标换填充」**：`advanced-list-item:selected` 用 `secondary-container` 底 + 标题加粗 + SVG 换 `on-secondary-container`；tab 项选中换 filled 图标；列表 cell 选中换浅底，不用大描边/大色块（`root.css:161-198`；`AdvancedListBox.addNavigationDrawerTab(..., unselected, selected)`）。
8. **语义色只有一套（身份角色）**：primary 用于关键动作/链接/选中，surface 系列分三级（surface / container low / container high），on-surface 系列负责文字；没有「每个区块一种颜色」的装饰（`root.css` 全量 `-monet-*` 引用；`ThemeAppearance`）。
9. **色彩来源可外部化**：主题包 + 壁纸取色 + 明暗 + 标题栏透明/窗口透明开关；同一套 CSS 变量换主题（`Themes.java:166-240,1066-1124`；`PersonalizationPage.java`）。
10. **状态反馈密度高、但只占一行**：行内 spinner（30px）、任务行状态图标（14px）、Tag（11px）、标题栏任务按钮随状态换图标/spinner；失败用 HintPane/dialog 而不是把错误塞满页面（`TaskListPane.java:191-311`；`MainWindowPane.java:191-205`）。
11. **滚动策略：整页自己滚，列表固定行高**：`ScrollPane` + 平滑滚动（`ScrollUtils.installSmoothScrolling`）；版本列表用 dummy cell 计算固定行高（`list.setFixedCellSize(...)`）避免抖动（`VersionsPage.java:387-400`；`GameListPage`/`DownloadListPage` 同理）。
12. **窗口最小化留白而不是放大留白**：800×490 内容区（页面区 450 高）仍能放下账户列表/下载列表/实例列表；「内容不够高」时用滚动，而不是把卡片拉高填满（`Decorator.java:85-88`；`LauncherState`）。
13. **间距刻度少**：主要用 4/8/10/12/16/24 这几档（从 `root.css` 的 padding/gap 分布可见），且同一区域用同一档；`card-list` 10、列表行 10/16、对话框 24、启动区 20（`MainPage.java:116`；`root.css:1111-1114`）。
14. **图标 = 同一 SVG 家族，尺寸档位少**：`AdvancedListItem.LEFT_ICON_SIZE=20`、`LEFT_GRAPHIC_SIZE=32`、行内小按钮 14、启动三角 30、Tag 内无图标；SVG 填充跟随文字色（`root.css .svg{fill:on-surface}`；`AdvancedListItem.java:32-38`）。
15. **「初始窗口/最小窗口」结论**：初始 = 最小 = **800×490 内容（含 40px 标题栏）**；最小宽度/高度是硬下限（`Decorator.java:85-88,698-720`；`WindowBounds` 把 min 交给 Stage）。用户觉得我们「初始窗口太大」的直接对照：我们是 1080×700、最小 960×620（`ui/src-tauri/tauri.conf.json`）。

> **收敛留白的建议（可执行）**：先把「页面 padding / 卡片内距 / 页面级留白」从 24–32 收到 12–16；页面结构从「卡片墙」改为「列表 + 行」（HMCL 的 `.md-list-cell` 模式）；每页只保留一个页面标题（14–16px，而非 26–30px），把纵向空间还给列表；初始窗口先降到 1000×620（min 880×560）观测，再决定是否继续收（HMCL 用 800×490 是因为它的信息密度是「13px 行为主」；我们若先降窗不改密度，会变成新的拥挤）。

---

## 9. 「我们该抄的行为点」清单（编号，供计划文档引用）

> 只写行为与验收标准，不写实现细节。优先级：**P0 = 下轮必须**，P1 = 下轮尽量，P2 = 后置。

### A. 账户（ACC）

| 编号 | 行为点 | HMCL 证据 | 验收标准 | 优先级 |
|---|---|---|---|---|
| **ACC-01** | 账户页改为「页面自带左侧子导航」：左栏分组「添加账户」+ 每台认证服务器，底部固定「添加认证服务器」 | `AccountListPage.java:90-173` | 进入账户页后左侧不再是全局 4 项 rail；左栏含「添加账户」分类与已注册服务器列表；底部有固定「添加认证服务器」；页面标题栏出现返回按钮 | P0 |
| **ACC-02** | 右侧账户行 = 卡片行：32px 头像 + 两行（名字 / 登录类型 + 服务器 + UUID）+ 行内图标操作 + 行首选中态 | `AccountListItemSkin.java:45-157`；`AccountListItem.java:58-77` | 行内可见 头像/名字/类型/认证服务器；当前账户有明确选中态；行内至少 4 个图标按钮（刷新、皮肤、复制 UUID、删除） | P0 |
| **ACC-03** | 补齐行内动作：刷新令牌（带 spinner/失败 toast）、皮肤（离线=编辑器/在线=上传 PNG）、复制 UUID、删除（二次确认）、便携/全局移动 | `AccountListItemSkin.java:81-157`；`AccountListItem.java:85-168` | 每个动作都有进度反馈与失败提示；复制 UUID 成功有 toast；删除有确认框 | P0（复制/刷新/删除）/P1（皮肤/便携） |
| **ACC-04** | 侧栏账户卡右键 → 快速切换账户浮层（当前项高亮，点选即切换，空态斜体提示） | `AccountListPopupMenu.java:43-75`；`RootPage.java:54-57` | 任意页面右键账户卡可切换；切换后主页/侧栏状态即时更新 | P1 |
| **ACC-05** | 认证服务器行：显示服务器名 + 地址、右删除、点击登录；添加服务器对话框（URL 校验、名称、探活）；支持拖 URL 到窗口注册 | `AccountListPage.java:118-173`；`AddAuthlibInjectorServerPane.java`；`Decorator.java:261-264` | 注册后侧栏出现该服务器条目；删除有二次确认；拖 URL 可直接打开添加对话框 | P1 |
| **ACC-06** | 离线账户表单：用户名建议/16 字符限制校验、非法名的倒计时确认、UUID 高级折叠（placeholder 实时显示派生 UUID）、购买链接 | `CreateAccountPane.java:240-249,462-502` | 非法用户名先警告后确认；高级折叠里有 UUID 输入；有购买/档案链接 | P1 |
| **ACC-07** | 微软登录向导弹窗：Init → 浏览器等待（可复制链接）/ 设备码（二维码 + 大号代码可复制）→ 完成/失败可重试；错误按码给中文说明 | `MicrosoftAccountLoginPane.java:101-272,285-302` | 两种流程都能走通；失败时弹窗内给可读错误且可重试；代码可一键复制 | P1 |
| **ACC-08** | 皮肤编辑器：3D 预览（旋转/动画）、拖放 PNG、来源选择（默认/本地/皮肤站）、模型宽/细、实时应用 | `OfflineAccountSkinPane.java:62-165`；`TexturesLoader.java:117-136` | 改皮肤后头像立即更新；非法 PNG 有提示 | P2 |
| **ACC-09** | 账户状态语义：当前账户/令牌过期/外部服务器 用行内 Badge 表达，不做整行变色 | `AccountListItem.java`；`Accounts.java` | 状态能扫读；不依赖颜色 | P1 |
| **ACC-10** | 账户页不放大按钮组：添加账户动作全部收进左侧分类，右栏只有列表 | `AccountListPage.java:78-152` | 页面内没有 ≥3 个同权重主按钮 | P0 |

### B. 下载与安装（DL）

| 编号 | 行为点 | HMCL 证据 | 验收标准 | 优先级 |
|---|---|---|---|---|
| **DL-01** | 版本选择列表：搜索（支持 `regex:`）+ 类型筛选（正式/快照/愚人节/旧版）+ 刷新 + loading/failed/empty 三态 | `VersionsPage.java:287-490` | 搜索/筛选即时生效；失败可点重试；空态给返回动作 | P1 |
| **DL-02** | 版本行信息结构：图标（正式/快照/旧版/加载器）+ 版本号 + 时间 + Tag（类型/平台支持） + 尾随动作（Wiki/进入） | `VersionsPage.java:199-284` | 行内不需要读按钮文案就知道状态；Tag 表达类型与平台风险 | P1 |
| **DL-03** | 「下载 → 安装」层级：点击版本进入**安装向导（压栈页，可返回）**，第一步选加载器，第二步选加载器版本，最后安装；返回不丢选择 | `ui/download/DownloadPage.java:284-291,374-381`；`InstallersPage`/`VersionsPage` | 从下载页进安装后，左侧/标题栏能返回；返回后仍停在原 tab 与筛选 | P0 |
| **DL-04** | 安装进度改为「阶段 + 子任务 + 传输」三层显示：阶段行（带 count/total）、当前文件/字节、聚合速度；**不显示假的 ETA**；可取消、可后台化 | `TaskListPane.java:84-188`；`TaskExecutorDialogPane.java:80-146`；`Task.java:344-393`；`FetchTask.java:586-601` | 进度每帧都变化（不再恒 0/恒 100）；能看出「在装哪个阶段/下哪个文件/多快」；可取消且取消后状态正确 | **P0** |
| **DL-05** | 先修「进度条不动」的前端根因：状态更新必须用新引用/逐字段 setState；百分比取「最后一条带进度的帧」，忽略纯日志帧 | 我们：`ui/src/pages/InstallDialog.tsx:30-34,122-133`（同一数组引用 + 最后事件取值）；对照 HMCL 的任务绑定模型 | 对话框内百分比随时间单调不倒退；日志帧不把进度打回 0 | **P0** |
| **DL-06** | 加载器选择 = 卡片网格 + 状态文字（可安装/已安装 x/不兼容 y/外部版本）+ 互斥禁用；按 MC 版本裁剪候选 | `InstallerItem.java:160-386`；`root.css:394-423` | 选 Forge 后 Fabric/Quilt/NeoForge 自动置灰并说明原因；不同 MC 版本只显示可用 loader | P1 |
| **DL-07** | 安装产物模型：安装 loader 后实例「组件列表」可查、可改、可移除（不是黑盒）；组件带版本号 | `InstallerListPage.java:69-90`；`GameComponentAnalyzer.java` | 实例详情可看到「已安装组件 + 版本」，并能升级/移除 | P1 |
| **DL-08** | 下载源模型：版本列表源与文件源分开；多镜像候选顺序回退；国内镜像规则表 | `DownloadSettingsPage.java:53-120`；`HMCLDownloadProvider.java:139-197`；`DownloadCandidates` | 设置里能分别选「版本列表源/文件源」；失败自动换镜像；镜像失败有可读提示 | P1 |
| **DL-09** | 无实例时的默认入口 = 「安装并启动最新正式版」全自动，只给任务进度 | `MainPage.java:223-245,345-381` | 新用户点「开始游戏」能一键装+启动 | P1 |
| **DL-10** | 后台任务：安装/下载对话框可最小化，标题栏任务按钮显示运行态，点开任务中心 | `TaskExecutorDialogPane.java:268-306`；`TaskManagerPage.java`；`MainWindowPane.java:179-205` | 最小化后任务继续；标题栏有运行指示；可回到任务 | P2 |
| **DL-11** | 安装完成/失败/取消的三种收尾：成功 dialog、失败 dialog（含可复制堆栈）、取消静默；OOM 特判 | `TaskExecutorDialogWizardDisplayer.java:53-111` | 失败时用户能复制诊断；取消不弹错误 | P1 |
| **DL-12** | 内容下载（模组/整合包）成功后把「安装」动作挂在后台任务里，不阻塞继续浏览；内容详情内直接选目标实例 | `Instances.java:80-118`；`ui/instances/DownloadPage.java:496-660` | 下载完成不强制跳转；详情弹窗内可选目标实例并安装 | P2 |
| **DL-13** | 安装页/下载页的版本列表固定行高 + 空/失败/加载三态；列表不出现半行裁切 | `VersionsPage.java:387-400` | 列表底部不露半行；滚动不抖 | P1 |
| **DL-14** | 每个加载器明确标注「安装方式 + 数据源 + 已知限制」，未实现的不显示为可点（或标注待支持） | `LoaderCatalog`（我们已有相似物）；HMCL：`InstallerItem` 状态 + 各 InstallTask | 未支持 loader 不给「安装」按钮；给出限制说明 | P1 |
| **DL-15** | 安装/下载错误文案可被用户理解并附「重试/换源/看日志」动作 | HMCL dialog + `FailureCallback`；我们 `i18n/errors.tsx` | 错误弹窗里至少 1 个恢复动作 + 可复制诊断 | P1 |

### C. 导航与主框架（NAV）

| 编号 | 行为点 | HMCL 证据 | 验收标准 | 优先级 |
|---|---|---|---|---|
| **NAV-01** | 一级页 = 完整工作台：每个一级页可拥有自己的左侧子导航（下载/设置/实例），子导航随页切换 | `DecoratorAnimatedPage.java:26-33`；各页 `getSidebar()` | 进入下载页后左栏是下载分类；进入设置页后左栏是设置分类；不再在页面里再铺一层页面壳 | P0 |
| **NAV-02** | 二级流程用「压栈页 + 标题栏返回箭头」，返回箭头在标题栏左侧，ESC 也可返回；栈深>2 时出现「关闭/主页」 | `MainWindowPane.java:259-285`；`Navigator.java`；`Decorator.java:1050-1067,1147` | 任意二级页/向导左上角有返回；ESC 返回；返回后状态保留 | P0 |
| **NAV-03** | 页面切换动效：旧页双栏差速位移+淡出、新页反向归位，200ms；标题栏按方向滑入；尊重「减少动画」 | `ContainerAnimations.java:181-253`；`MainWindowPane.java:232-253,329-403`；`Motion.SHORT4` | 切页有方向感、不闪烁；关闭动画设置后立即切换 | P1 |
| **NAV-04** | 子导航（页内 tab）惰性创建、保持状态、有方向动画；切走时停监听 | `TabController.java:105-130`；`LauncherSettingsPage.java:82-90` | 下载/设置/实例子页来回切换不重置、不重拉 | P1 |
| **NAV-05** | 页面缓存 + hover 预热，点开首帧不空白 | `Controllers.java:143-248`；`AdvancedListItem.setPrepareAction` | 悬停导航项后点击，页面首帧有内容 | P2 |
| **NAV-06** | 标题栏固定结构：左返回/关闭 + 标题 + 右〔刷新（可选）/任务/帮助/最小化/关闭〕；窗口可拖动、双击最大化、F11 全屏 | `MainWindowPane.java:170-327`；`Decorator.java:1104-1157` | 所有页面标题栏结构一致；按钮功能可用 | P1 |
| **NAV-07** | 初始窗口/最小窗口收敛（HMCL 800×490 内容）；位置尺寸记忆 | `Decorator.java:85-88,697-720`；`LauncherState.java` | 初始窗口显著变小且内容不挤（配合 G 的密度调整）；记忆上次尺寸/位置 | P0 |
| **NAV-08** | 模态只用于确认/表单/任务进度；流程性内容（安装、导入）用页面/向导 | `Decorator.startWizard`；`TaskExecutorDialogWizardDisplayer` | 安装流程不再是「页面里套弹窗再套页面」 | P1 |

### D. 启动区与实例（INS）

| 编号 | 行为点 | HMCL 证据 | 验收标准 | 优先级 |
|---|---|---|---|---|
| **INS-01** | 启动按钮 = 主按钮 + 右侧三角的按钮组；三角点击在**按钮上方**弹出实例/版本快速选择浮层（右对齐、再点关闭、箭头旋转、右键也可打开） | `MainPage.java:201-302`；`JFXPopup.java:133-163`；`JFXPopupSkin.java:87-93`；`GameListPopupMenu.java:90-186` | 点三角后弹窗出现在按钮上方，列出所有实例（图标+名称+版本/加载器），点选即切换并关闭；再点三角关闭 | **P0** |
| **INS-02** | 无实例时主按钮 = 「开始游戏」全自动安装并启动最新正式版 | `MainPage.java:223-245,345-381` | 新用户 1 次点击可装+启动 | P1 |
| **INS-03** | 实例行内动作：更新 / 设置 / 更多（测试启动、生成启动脚本、重命名、复制、删除、导出、打开目录） | `GameListCell.java:102-231` | 实例行内可见更多菜单，含上述动作 | P1 |
| **INS-04** | 实例设置 = 全局默认 + 实例覆盖（字段级「跟随全局/独立」），并明确版本隔离 | `GameSettingsPage`/`IndependentSettingBinder`/`GameSettings` | 实例设置里每个关键字段可切「跟随全局」；隔离状态可见 | P1 |
| **INS-05** | 多游戏目录：侧栏列出目录、可新建/编辑、切换后列表/设置/下载目标随之切换 | `GameListPage.java:57-106`；`GameDirectoryPage.java` | 可管理多个目录并切换 | P2 |
| **INS-06** | 仓库快照模型：刷新后列表/详情来自同一快照，安装/删除写 draft 后 refresh | `HMCLGameRepositorySnapshot`/`Draft`；`GameListPage.java:204-222` | 安装后实例列表/详情一致，不出现「列表有、详情无」 | P2 |

### E. 加载器裁剪（LOAD）

| 编号 | 行为点 | 依据 | 验收标准 | 优先级 |
|---|---|---|---|---|
| **LOAD-01** | 加载器目录收敛为主流 4+1：Vanilla / Forge / NeoForge / Fabric（+Quilt 视产品决策）；OptiFine 作为「组件/手动说明」 | `GameComponentType.java`；`InstallerItem.java:174-181` | 安装向导默认只显示 4–5 个 loader；其余进「更多/已停止维护」 | P1 |
| **LOAD-02** | 删除/隐藏非主流：Forbric、Morrow、Cleanroom、LiteLoader、Legacy Fabric(+API)、Quilt API | HMCL 的 `GameComponentType` 无 Forbric/Morrow/…；我们 `core/.../LoaderCatalog.java:50-181` 目前把它们列为「已实现/已收录」 | 目录里不再出现这些条目（或只在「实验/手动」区） | P1 |
| **LOAD-03** | 每个保留 loader 明确数据源 + 安装方式 + 已知限制（如 NeoForge 需 Java 21、Forge 需先有原版） | HMCL 各 InstallTask + `InstallerItem` 状态 | 选择 loader 时能看到限制；失败时不误导 | P2 |
| **LOAD-04** | 互斥矩阵：同一实例只能装一个主 loader（Forge/NeoForge/Fabric/Quilt 互斥），API/优化类按规则互斥 | `InstallerItem.java:174-181` | 选了一个后其它置灰并给原因 | P2 |

### F. 小功能（QOL）

| 编号 | 行为点 | HMCL 证据 | 验收标准 | 优先级 |
|---|---|---|---|---|
| **QOL-01** | 世界备份：列出备份（时间戳）、创建备份、恢复、删除 | `WorldBackupsPage.java:50-120` | 世界页有「备份」入口；恢复有确认 | P2 |
| **QOL-02** | 模组列表：启用/禁用、搜索、更新检查、打开目录 | `ModListPage.java`；`AddonUpdatesPage.java` | 模组页能启停并保存 | P2 |
| **QOL-03** | Java：扫描/下载安装/禁用/适配评分/内存占用条 | `JavaManagementPage.java`；`MemoryStatusBar.java` | Java 页可安装与禁用；有内存可视化 | P2 |
| **QOL-04** | 主题包：导入/导出/优先级 + 背景/字体/明暗/标题栏透明 | `ThemePackManagementPage.java`；`PersonalizationPage.java` | 主题可导入导出，设置即时生效 | P2 |
| **QOL-05** | 网络：版本列表源/文件源/代理/缓存清理 | `DownloadSettingsPage.java` | 设置里可查/可改以上项 | P2 |
| **QOL-06** | 日志与崩溃：日志导出 zip、打开日志目录、崩溃窗口 | `SettingsPage.java:189-372`；`LogWindow`；`GameCrashWindow` | 一键导出最近日志；崩溃后可查看 | P1（日志）/P2 |
| **QOL-07** | NBT 编辑器：拖 `.dat` 打开、树编辑、保存 | `NBTEditorPage.java` | 能打开/保存 NBT | P2 |
| **QOL-08** | 世界/服务器/截图/蓝图/资源包/数据包管理 | `ui/instances/*Page.java` | 实例详情有对应子页 | P2 |
| **QOL-09** | 任务中心：后台任务、待确认完成动作、运行状态 | `TaskManagerPage.java`；`TaskExecutorDialogPane.java:268-306` | 有任务列表可查看/恢复 | P2 |
| **QOL-10** | 启动脚本生成（bat/sh/ps1）+ QuickPlay（进入世界/服务器） | `Instances.java:297-343,375-397` | 实例菜单可生成脚本；世界/服务器可一键进入 | P2 |
| **QOL-11** | 拖拽：整合包 / `.json` / NBT 拖进窗口直接导入/打开 | `RootPage.java:162-185`；`GameListPage.java:97-105` | 拖入文件有确认/进度 | P2 |
| **QOL-12** | 公告/更新气泡/多语言/字体/动画开关 | `MainPage.java:118-199`；`PersonalizationPage.java` | 公告可关且记住；字体/动画可改 | P2 |

---

## 10. 加载器裁剪建议（保留 / 去掉）

**保留（立刻，主流必须）**

1. **Vanilla**（Mojang 官方 manifest）
2. **Forge**（HMCL 聚合元数据 + 官方 installer；1.12.2/1.13.2 老版本用旧安装路径）
3. **NeoForge**（1.20.2+ 事实标准；与 Forge 同 installation 路径）
4. **Fabric**（meta.fabricmc.net）
5. **OptiFine**：保留为「组件/手动安装说明」，不承诺自动安装（HMCL 本身版本列表也只剩 BMCL 镜像，官方源不支持；我们 `LoaderCatalog.java:110-122` 也已经明确「不代下、不代装」——这个立场可以保留）

**视产品决策保留（后置）**

6. **Quilt**（Fabric 生态分支，用户量小但比其它分支大）
7. **Fabric API**（作为普通模组/组件，不占 loader 位）
8. **OptiFine 之外的优化 mod**（Sodium/Iris 等，走模组分发，不占 loader 位）

**建议去掉/隐藏（小众 + 维护成本高）**

9. **Forbric**：HMCL 组件枚举里根本没有；我们 `LoaderCatalog` 有，且描述里自带「磁盘峰值约 730MB、十几分钟、已知崩」——ROI 极低
10. **Morrow**：HMCL 没有；我们自己也标明「Windows 跑不起来」；直接移除
11. **Cleanroom**：仅 1.12.2；HMCL 有但属于小众；建议移除或只留「手动说明」
12. **LiteLoader**：停更（1.5.2–1.12.2）；建议移除或只读展示
13. **Legacy Fabric / Legacy Fabric API**：老版本分支，用户极少；建议移除
14. **Quilt API（QSL/QFAPI）**：用户极少；建议移除（作为普通 mod 即可）

**注意**：自己的 `core/src/main/java/org/dendrite/core/install/LoaderCatalog.java:50-181` 里已有「implemented / caveats」的数据结构，裁剪只需改这份目录 + 安装分支，不需要改 UI 结构；**建议保留目录结构、只收窄条目**，这样「实验/已停止维护」区还能如实展示。

---

## 11. 优先级建议

**P0（下一轮必须，先做，做完用户能感知「能用了」）**

1. **DL-05 修进度条 bug + DL-04 进度信息模型**（阶段/子任务/传输/速度；取消/失败可读）——用户原话「根本没法用」。
2. **ACC-01/ACC-02/ACC-03/ACC-10 账户页重构**（左分类 + 右行 + 行内动作 + 底部添加认证服务器；去掉三个同权重按钮）——用户第一优先级。
3. **NAV-01/NAV-02/NAV-07 导航与窗口**（一级页自带子导航、标题栏返回、初始窗口收敛）——用户「一个套一个」+「窗口太大」。
4. **INS-01 启动按钮三角 + 上方悬浮窗选实例**——用户明确点名的交互。

**P1（下一轮尽量）**

5. **LOAD-01/02/03 加载器裁剪**（先删 Forbric/Morrow/Cleanroom/LiteLoader/LegacyFabric，保留主力四件套 + OptiFine 手动）——注意：**这一步要早于安装向导 UI 重构**，否则会白做已删 loader 的卡片。
6. **DL-01/02/03/06/07 版本列表与安装向导**（搜索/筛选/三态、加载器卡片、组件列表可管理）。
7. **ACC-04..07 账户交互细节**（快速切换、认证服务器、离线 UUID、微软向导二维码/错误分诊）。
8. **NAV-03/04/06 动效与标题栏统一**；**INS-03 实例行内菜单**；**QOL-06 日志导出**；**DL-11 安装失败/取消收尾**。
9. **G 的留白收敛**：页面 padding 24→12/16、卡片内距 24→12/16、行高按 10/16、标题字号收敛到 14–16px、窗口 1080×700 → 1000×620（min 880×560）先观测。

**P2（后置）**

10. DL-10 后台任务中心；DL-12 内容下载后台化；QOL-01/02/07/08/09/10/11/12；ACC-08 皮肤编辑器；INS-04 起实例设置「跟随全局」模型（这个改造大，但价值高，可单独立项）；INS-05 多目录。

---

## 12. 与我们现状的差距表（HMCL → Dendrite）

> 「现状证据」只列可直接复核的文件；「差距」按「行为/信息结构」判断，不评价视觉品味。

| # | 维度 | HMCL（证据） | Dendrite 现状（证据） | 差距 | 归属行为点 |
|---|---|---|---|---|---|
| 1 | 账户页 IA | 自带侧栏：添加账户分类 + 认证服务器 + 底部添加服务器（`AccountListPage.java:90-173`） | 单页两段卡片 + 页头 3 个同权重按钮（`ui/src/pages/Accounts.tsx:234-364`） | **大** | ACC-01/02/10 |
| 2 | 账户行动作 | 刷新/皮肤/复制 UUID/删除/便携移动（`AccountListItemSkin.java:81-157`） | 设为主用/刷新/删除；UUID 仅可选择文本（`Accounts.tsx:615-685`） | **大** | ACC-03 |
| 3 | 账户快速切换 | 右键账户卡浮层（`AccountListPopupMenu.java`） | 无 | 中 | ACC-04 |
| 4 | 认证服务器 | 行 + 登录 + 删除 + 探活 + 拖 URL（`AccountListPage.java:118-173`） | 有列表/注册/登录/删除/可达 Badge（`Accounts.tsx:297-363`），无拖 URL | 小 | ACC-05 |
| 5 | 微软登录 | 状态机 7 step + 二维码 + 错误分诊（`MicrosoftAccountLoginPane.java`） | 自管理向导，两流程 + 错误文案，无二维码（`Accounts.tsx:155-593`） | 中 | ACC-07 |
| 6 | 下载进度 | 阶段+子任务+传输+速度+可后台（`TaskListPane`/`TaskExecutorDialogPane`/`FetchTask`） | 对话框进度因同一数组引用 setState 不刷新；全页进度在折叠线下（`ui/src/pages/InstallDialog.tsx:30-133`、`InstallGame.tsx:415-436`） | **致命** | DL-04/05 |
| 7 | 安装层级 | 下载页 tab → 安装向导压栈（可返回）（`ui/download/DownloadPage.java:284-291`） | 下载页 → 独立 install 页（页头「返回资源下载」文字按钮）（`ui/src/pages/InstallGame.tsx:223-232`） | 大 | DL-03/NAV-02 |
| 8 | 版本列表 | 搜索+regex+类型筛选+三态+固定行高（`VersionsPage.java`） | 有搜索/筛选（`InstallGame.tsx:246-265`）；无 regex/空失败态一致性待核 | 小~中 | DL-01/13 |
| 9 | 加载器选择 | 卡片网格 + 状态 + 互斥 + 版本裁剪（`InstallerItem.java`） | LoaderPicker 下拉 + 可用性探测（`ui/src/LoaderPicker.tsx`） | 中 | DL-06/LOAD-01 |
| 10 | 加载器范围 | 12 组件、无 Forbric/Morrow（`GameComponentType.java`） | 收录 10 项含 Forbric/Morrow（`core/.../LoaderCatalog.java:50-181`） | 大（该裁） | LOAD-02 |
| 11 | 导航结构 | 每页自带子导航 + 标题栏返回（`DecoratorAnimatedPage`/`MainWindowPane`） | 固定 4 项 rail + 页内锚点/抽屉 + 子页无统一返回（`ui/src/nav.ts`、`ui/src/design/PageShell.tsx`） | **大** | NAV-01/02 |
| 12 | 启动按钮 | 主按钮+三角，弹窗在按钮上方（`MainPage.java:201-302`） | 无三角；菜单走右键，实例切换在名字旁下拉（`Home.tsx:313-366,400-451`） | **大** | INS-01 |
| 13 | 初始窗口 | 800×490 内容（含 40 标题栏）（`Decorator.java:85-88`） | 1080×700，min 960×620（`ui/src-tauri/tauri.conf.json`） | **大** | NAV-07/G |
| 14 | 留白/密度 | 13px 行为主、行 padding 10/16、卡片 4px 圆角 8px 内距（`root.css:170-185,302-339,1088-1127`） | 26–30px 页标题、24px 卡片内距、12px 注释字主导、大块空卡（`docs/design/UI-DIAGNOSIS.md` P1-7） | **大** | G 建议 |
| 15 | 实例行 | 单选+图标+两行+Tag+更新/设置/更多（`GameListCell.java`） | 列表/抽屉有部分；无「更新/测试启动/脚本」完整菜单（`Instances.tsx`） | 中 | INS-03 |
| 16 | 实例设置 | 全局预设 + 实例覆盖（`IndependentSettingBinder`） | 实例抽屉直接改，无「跟随全局」模型（`Instances.tsx`） | 大（架构级） | INS-04 |
| 17 | 任务中心 | 可后台 + 任务页 + 标题栏状态（`TaskManagerPage`） | 仅安装/Java 进度对话 | 中 | DL-10/QOL-09 |
| 18 | 小功能 | 世界备份/模组启停/截图/服务器/蓝图/NBT/脚本/QuickPlay（§7） | 大部分缺失（见 §7） | 中~大 | QOL-* |
| 19 | 加载器数据源 | 每个 loader 明确 API + 镜像回退（§B-12） | Core 已有各 loader 安装器；数据源/镜像细节未核对 | 中 | DL-08/LOAD-03 |
| 20 | 主题/外观 | 主题包 + 壁纸取色 + 字体/动画开关（`theme/`） | 已有主题/明暗/字体基础（`ui/src/themes`、`Settings.tsx`）；取色/主题包细节待核 | 小~中 | QOL-04 |

---

## 13. 未确认 / 风险 / 依赖

1. **未确认（需运行态复现）**：`ui/src/pages/InstallDialog.tsx:30-34` 的同一数组引用是否在 React 19 下确实 bail out（静态推理成立：`setEvents` 收到同一引用）。若 React 版本行为不同，仍需按「不可变更新」修，属正确性问题。
2. **未确认**：`overall_progress` 在 Forge/NeoForge 外部安装器阶段是否会出现「长时间不变」（`ForgeInstaller.java:656-670` 是按输出行 +0.0009 递增，理论上会动，但外部 installer 下载依赖时可能长时间无输出）→ 这正是 HMCL 用「阶段 + 子任务 + 速度」而不是单一条的原因，改造后不依赖单值。
3. **未确认**：我们 `ui/src-tauri` 的 Bridge 是否对高频 Channel 帧做节流（`lib.rs:2361-2380,2605-2668` 未见节流，但 Tauri Channel 的背压行为需实测）。
4. **依赖前置**：本报告 A/C/G 的「表面/层级」结论以 `docs/design/UI-DIAGNOSIS.md` 的 P0-1（主题 surface 角色 undefined）修复为前提；账户页/弹窗/搜索框在修复前无论如何改 IA 都会「看不清」。
5. **依赖顺序**：LOAD-02 裁剪应在 DL-03/DL-06 的安装向导改造之前做，否则会为即将删除的 loader 做 UI。
6. **不改代码**：本文件为纯分析；所有「行为点」都是待排期项，未触碰 `ui/`、`core/`、`proto/`。
7. **GPL 合规**：`JFXPopup.java`/`JFXPopupSkin.java` 为 HMCL 仓库内 vendored 的 MIT 代码，我们只借鉴「BOTTOM+负 offset → 弹窗在按钮上方」这一行为结论，不复制其实现；图标/文案/样式表均不复制（本报告对中文串的引用仅作为「HMCL 行为语义」的证据，落地时用我们自己的文案体系）。

---

## 14. 证据索引（按文件）

| 主题 | 关键文件 |
|---|---|
| 账户页/行 | `hmcl_reference/HMCL/src/main/java/org/jackhuang/hmcl/ui/account/{AccountListPage,AccountListItem,AccountListItemSkin,AccountAdvancedListItem,AccountListPopupMenu,CreateAccountPane,MicrosoftAccountLoginPane,OfflineAccountSkinPane,AddAuthlibInjectorServerPane}.java`；`setting/Accounts.java`；`ui/DialogController.java`；`game/TexturesLoader.java`；`ui/skin/` |
| 下载/安装 | `ui/download/{DownloadPage,VersionsPage,AbstractInstallersPage,InstallersPage,AdditionalInstallersPage,OptionalFilesPage}.java`；`ui/instances/{DownloadPage,DownloadListPage}.java`；`ui/InstallerItem.java`；`ui/instances/InstallerListPage.java`；`HMCLCore/download/**` |
| 进度/任务 | `HMCLCore/task/{Task,TaskExecutor,TaskListener,FetchTask,FileDownloadTask}.java`；`ui/construct/{TaskExecutorDialogPane,TaskListPane}.java`；`ui/wizard/TaskExecutorDialogWizardDisplayer.java`；`ui/TaskManagerPage.java`；`ui/construct/SpinnerPane.java` |
| 导航/框架 | `ui/decorator/{Decorator,MainWindowPane,DecoratorPage,DecoratorAnimatedPage,Navigator(在 construct),WindowBounds}.java`；`ui/construct/{Navigator,AdvancedListBox,TabController,ClassTitle}.java`；`ui/animation/{ContainerAnimations,TransitionPane,Motion}.java`；`ui/Controllers.java` |
| 启动/实例 | `ui/main/{RootPage,MainPage,LauncherSettingsPage}.java`；`ui/instances/{GameListPage,GameListCell,GameInstancePage,Instances,GameListPopupMenu}.java`；`HMCLCore/game/{GameComponentAnalyzer,GameComponentType,DefaultGameInstance,GameInstanceManifest,GameInstancePatch}.java` |
| 主题/尺寸 | `resources/assets/css/root.css`；`ui/main/PersonalizationPage.java`；`theme/Themes.java`；`setting/LauncherState.java` |
| 我们现状 | `ui/src/nav.ts`、`ui/src/design/PageShell.tsx`、`ui/src/pages/*.tsx`、`ui/src-tauri/tauri.conf.json`、`core/src/main/java/org/dendrite/core/{install,grpc}/*.java`、`docs/design/UI-DIAGNOSIS.md`、`docs/design/IA-AUDIT.md` |
