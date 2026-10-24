# XYCraft Launcher

面向 **开发者 / 玩家双用** 的 Minecraft 启动器，使用 **Java 21 + JavaFX 21** 构建。
界面与交互深度对标 [HMCL](https://github.com/HMCL-dev/HMCL)：自绘窗口装饰、Material(monet) 主题色板、
`AdvancedListBox` 侧边导航、`LineComponent` 设置行、`launch-pane` 启动按钮组，均按 HMCL 的实现同构移植。
遵循 **AGPL v3** 协议发布。

> ### 设计来源与致谢（重要）
>
> **本项目的 UI 设计、组件结构与主题色板参考并移植自 [Hello Minecraft! Launcher (HMCL)](https://github.com/HMCL-dev/HMCL)
> （Copyright © 2020-2026 huangyuhui and contributors，GPL v3）。**
> 具体移植范围、类名对应关系与许可证兼容性说明见 [NOTICE](NOTICE)，每个派生文件头部亦保留原始版权声明。
> 深度剖析文档：[docs/HMCL-UI-ANALYSIS.md](docs/HMCL-UI-ANALYSIS.md)。
> AGPL v3 与 GPL v3 相互兼容（AGPLv3 §13），因此本项目可合法包含源自 HMCL 的实现。

## 技术栈

| 项目 | 选型 |
| --- | --- |
| 语言 / 运行时 | Java 21（`C:\Program Files\Java\jdk-21.0.10`） |
| UI | JavaFX 21.0.13（base / graphics / controls / web） |
| 构建 | Gradle 8.14.2（Wrapper 镜像：腾讯云） |
| JSON | Gson 2.11.0 |
| 日志 | SLF4J 2.0.17 + Logback 1.5.18 |
| 测试 | JUnit 5（junit-bom 5.11.4） |
| 协议 | AGPL v3 |

## 目录结构

```
xycraft-launcher/
├── build.gradle / settings.gradle / gradle.properties   # 根：JDK21 工具链、仓库、公共编译参数
├── gradlew / gradlew.bat / gradle/wrapper/              # Wrapper 8.14.2（腾讯云镜像）
├── LICENSE                                              # AGPL v3 全文
├── launcher/
│   ├── build.gradle
│   └── src/main/java/org/xycraft/launcher/
│       ├── LauncherMain.java              # 进程入口：环境准备 → 崩溃兜底 → JavaFX
│       ├── XYCraftApplication.java        # 装配上下文 + 窗口装饰器 + 根页面
│       ├── FatalErrorHandler.java         # 未捕获异常：日志 + crash-reports + Swing 兜底弹窗
│       ├── core/                          # LauncherEnv / LauncherSettings / SystemInfo / JvmMemoryPlanner / LauncherContext
│       ├── ui/
│       │   ├── Controllers.java           # 页面单例 + 导航 + Toast（对标 HMCL Controllers）
│       │   ├── DecoratorPage.java         # 页面契约（标题、刷新、动画）
│       │   ├── FXUtils.java / Svg.java    # 工具与 24×24 矢量图标（颜色交给 CSS）
│       │   ├── animation/                 # Motion 时长、ContainerAnimations（FADE/SLIDE）、TransitionPane
│       │   ├── construct/                 # AdvancedListBox / AdvancedListItem(+Skin) / ClassTitle /
│       │   │                              # TwoLineListItem / LineComponent / ComponentList / HintPane
│       │   ├── decorator/                 # Decorator（自绘边框/标题栏/八向缩放/导航动画）、RootPage（侧边栏+启动页）
│       │   ├── main/                      # MainPage / InstancesPage / SettingsPage / AboutPage
│       │   └── theme/Themes.java          # 样式表加载顺序与调色板常量
│       └── util/ShellOpen.java            # 打开目录/链接
│   └── src/main/resources/assets/css/      # monet-blue.css（色板）+ brightness-light.css + root.css（组件样式）
└── .reference/HMCL/                       # HMCL 上游源码（仅本地分析，不入版本库）
```

## 与 HMCL 的对齐点

| HMCL 实现 | 本项目实现 | 说明 |
| --- | --- | --- |
| `decorator/Decorator` + `MainWindowPane` | `ui/decorator/Decorator` | 透明 Stage + 圆角裁剪 + 投影 + 40px 自绘标题栏 + 八向边缘缩放 + 双击最大化 |
| `jfx-tool-bar` / `jfx-decorator-button` | 同名 CSS 类 | 标题栏 indigo(`#5C6BC0`)，右侧帮助/最小化/关闭 40×40 按钮 |
| `main/RootPage` | `ui/decorator/RootPage` | 200px 侧边栏 + `ClassTitle` 分组 + 当前实例卡片 |
| `construct/AdvancedListBox` / `AdvancedListItem(Skin)` | 同名同构实现 | 双行文本 + 左图标 + `:selected` 伪类高亮 |
| `construct/LineComponent` / `ComponentList` | 同名同构实现 | 设置页「标题/说明 + 右侧控件」行式布局 |
| `main/MainPage` 的 `launch-pane` | `ui/main/MainPage` | 右下角 200×55 启动按钮 + 27×55 箭头按钮 |
| `animation/TransitionPane` + `ContainerAnimations` | 同名同构实现 | 页面自右滑入 / 上滑入场 / 淡入淡出 |
| `assets/css/{blue,brightness-light,root}.css` | `assets/css/{monet-blue,brightness-light,root}.css` | 同一套 `-monet-*` 颜色令牌与类名 |

## 构建与运行

```bash
./gradlew build          # 编译 + 单元测试 + 打包
./gradlew run            # 开发模式启动 GUI
./gradlew printToolchain # 打印当前使用的 JDK / Gradle 版本
```

数据目录解析优先级：

1. `-Dxycraft.home=<path>` 显式覆盖；
2. 程序目录存在 `portable.txt` → 便携模式（`<dir>/xycraft-data`）；
3. Windows → `%APPDATA%\XYCraftLauncher`；macOS → `~/Library/Application Support/XYCraftLauncher`；其他 → `~/.xycraft`。

## 进度

- [x] 阶段一：Gradle 多模块骨架、JDK 21 工具链、内存规划器、设置持久化
- [x] 阶段一补充：UI 按 HMCL 重构（自绘窗口装饰 / 侧边导航 / 启动页 / 设置页 / 关于页 / 过渡动画 / monet 主题）
- [x] 阶段一补充：HMCL 核心 UI 剖析文档（[docs/HMCL-UI-ANALYSIS.md](docs/HMCL-UI-ANALYSIS.md)）、[NOTICE](NOTICE) 移植清单与逐文件版权头、程序内「开源致谢」页
- [ ] 模块 1：加载器生态与核心启动逻辑（版本隔离、Fabric/Forge/NeoForge 安装、加载器 SPI、JVM 调优、进程日志采集）
- [ ] 模块 2：崩溃拦截与决策树智能诊断（参照 HMCL `GameCrashWindow` 五块布局 + `LogWindow` 伪类着色）
- [ ] 模块 3：微软 OAuth 登录、Java 智能探测与补全
- [ ] 模块 4：Bootstrap 急救包与 `.rescue_pack` 引导框架

## 显示与字体调优

```bash
# 强制子像素抗锯齿（默认在 Windows 高 DPI 下关闭，与 HMCL 策略一致）
/Dprism.lcdtext=true

# 指定字体族与基础字号（也支持环境变量 XYCRAFT_FONT）
-Dxycraft.font.override="Microsoft YaHei UI"  -Dxycraft.font.size=14

# 整体 UI 缩放（支持 1.5 / 150% / 144dpi 三种写法）
-Dxycraft.uiScale=1.5
```

## 许可

本项目以 **GNU Affero General Public License v3.0** 发布，全文见 [LICENSE](LICENSE)。
界面实现参考 HMCL（GPL v3），版权归 HMCL 作者与贡献者所有，详见文件头注释。
