# XYCraft Launcher

面向 **开发者 / 玩家双用** 的 Minecraft 启动器，使用 **Java 21 + JavaFX 21** 构建，界面与交互深度参考 [HMCL](https://github.com/HMCL-dev/HMCL)，遵循 **AGPL v3** 协议发布。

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
├── build.gradle              # 根构建脚本：版本、工具链、公共编译参数
├── settings.gradle           # 仓库集中管理与子模块声明
├── gradle.properties         # 固定 JDK 21 与 Gradle 守护进程参数
├── gradlew / gradlew.bat     # Gradle Wrapper 8.14.2
├── gradle/wrapper/           # wrapper 元数据（distributionUrl 指向腾讯云镜像）
├── launcher/                 # 主程序模块
│   ├── build.gradle
│   └── src/main/java/org/xycraft/launcher/
│       ├── LauncherMain.java          # 进程入口（先于 JavaFX 完成环境准备）
│       ├── XYCraftApplication.java    # JavaFX Application
│       ├── FatalErrorHandler.java     # 进程级未捕获异常兜底
│       ├── core/                      # 环境、设置、系统信息、内存规划
│       ├── ui/                        # 主窗口外壳、侧边栏、图标
│       └── ui/page/                   # 内容页（首页、设置）
└── .reference/HMCL/          # HMCL 上游源码（仅本地分析，不入版本库）
```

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

## 当前进度

- [x] 阶段一：工程骨架、Gradle 配置、JavaFX 外壳（侧边栏 + 内容区 + 主题）、内存规划器与设置持久化
- [ ] 模块 1：加载器生态与核心启动逻辑（版本隔离、Fabric/Forge/NeoForge 安装、JVM 调优）
- [ ] 模块 2：崩溃拦截与决策树智能诊断
- [ ] 模块 3：微软 OAuth 登录、Java 智能探测与补全
- [ ] 模块 4：Bootstrap 急救包与 `.rescue_pack` 引导框架

## 许可

本项目以 **GNU Affero General Public License v3.0** 发布，全文见 [LICENSE](LICENSE)。
