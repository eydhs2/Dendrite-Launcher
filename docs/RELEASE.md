# 发行与打包

## 1. 一条命令出包

```powershell
pwsh -File scripts/build-release.ps1
```

脚本按顺序做六件事（任一步失败即中止，不会产出半成品）：

1. `:core:checkVersion` —— 四端版本号（gradle / Cargo / tauri.conf / package）必须一致
2. `:core:test` —— 全部离线测试
3. `:core:stageCoreJar` —— 打 fat jar 并复制成 `ui/src-tauri/resources/core-all.jar`
4. `pnpm tauri build` —— 前端构建 + cargo release + NSIS 安装包
5. 组装便携版 zip（exe + `core-all.jar` + `README.txt`）
6. 生成 `dist/SHA256SUMS.txt`（只覆盖 `dist/` 顶层文件；旧版本请先移进 `dist/previous/`）

可选开关：

```powershell
pwsh -File scripts/build-release.ps1 -SkipInstaller   # 只出便携版
pwsh -File scripts/build-release.ps1 -SkipTests      # 跳过测试（不推荐用于正式发布）
```

## 2. 产物与布局

| 产物 | 说明 |
| --- | --- |
| `dist/Dendrite-Launcher-<ver>-x64-setup.exe` | NSIS 安装包，当前用户安装，无需管理员 |
| `dist/Dendrite-Launcher-<ver>-portable-x64.zip` | 便携版，解压即用 |
| `dist/SHA256SUMS.txt` | 两个产物的 SHA-256 |
| `dist/RELEASE-NOTES-<ver>.md` | 发行说明（人工撰写） |
| `dist/previous/<旧版本>/` | 历史版本产物（不参与当前 `SHA256SUMS.txt`） |

**分发红线**：产物里**只准有启动器自己的文件**（exe + core-all.jar + README）。Minecraft 的
client jar / libraries / assets、加载器本体、模组与整合包一律运行时下载并校验，绝不随包分发——
否则就等同于二次分发游戏客户端。详见 FEATURES §6.6。

两种布局都必须被 `locate_core_jar` / `locate_java` 找到：

```
安装版                                   便携版
<安装目录>/                              <解压目录>/
├── dendrite-launcher.exe                  ├── dendrite-launcher.exe
├── uninstall.exe                        ├── core-all.jar
└── resources/                           └── README.txt
    └── core-all.jar                     （可选 jre/ —— 打进去就"带得走、跑得对"）
```

## 3. 运行时查找顺序（改这里前先读）

Rust 外壳启动 Core 时需要回答两个问题：**用哪个 Java**、**跑哪个 jar**。

**jar（`locate_core_jar`）**

1. 环境变量 `DENDRITE_CORE_JAR`
2. 可执行文件旁 `core-all.jar`
3. 可执行文件旁 `resources/core-all.jar`
4. 可执行文件旁 `core/*-all.jar` 或 `*-all.jar`（按修改时间从新到旧）
5. 仓库开发目录 `core/build/libs/*-all.jar`（按修改时间从新到旧）

**Java（`locate_java`）**

1. 可执行文件旁 `jre/bin/java`（也接受 `runtime/`）
2. `JAVA_HOME`
3. `PATH`

两条顺序都是刻意的：

- **发布期优先**：安装版绝不能因为开发机上存在仓库目录就去跑旧 jar。
- **内置 JRE 优先**：玩家机器上常有多个 Java，而 Core 要求 21；
  把 JRE 摆在旁边比赌系统环境可靠。
- **按修改时间而非文件名排序**：改名/换版本后 `build/libs` 里会同时存在多代产物，
  按名排序会选中过期的那份（症状是某些 RPC 莫名 `UNIMPLEMENTED`）。

## 4. 为什么 jar 叫 `core-all.jar` 而不是带版本号

带版本号意味着 `tauri.conf.json` 的 `resources` 也要跟着版本改 —— 那就多出**第五处**版本同步点。
固定文件名把版本同步点继续钉在原来的四处（`checkVersion` 全都能校验到），
发版时少一个出错的机会。

## 5. 发版检查清单

```powershell
# 1) 全绿
./gradlew.bat :core:build :core:checkVersion
cd ui; pnpm build; cd ../src-tauri; cargo build

# 2) 联网用例（打真实 API / CDN）
$env:DENDRITE_SMOKE="true"
./gradlew.bat :core:test --tests "*ModrinthClientTest*"
./gradlew.bat :core:test --tests "*CurseForgeClientTest*"
./gradlew.bat :core:test --tests "*JavaDownloadSmokeTest*"
# 想连真实 JDK 一起验（约 200 MB 下载，需要能访问 github.com 的资产域）：
$env:DENDRITE_SMOKE_JAVA_DOWNLOAD="true"

# 3) UI 断言自检（必须对生产构建跑）
node scripts/serve-dist.mjs ui/dist 4174        # 另一个终端
$env:SHOT_BASE="http://localhost:4174"; node scripts/ui-check.mjs

# 4) 端到端（会真实下载并启动一次游戏）
./gradlew.bat :core:smokeClient

# 5) 出包
pwsh -File scripts/build-release.ps1

# 6) 装一遍验证（别只看构建成功）
#    · 静默安装到临时目录，确认布局含 resources/core-all.jar
#    · 启动后确认 Core 子进程被拉起并完成握手
#    · 便携版解压后同样验一遍
```

第 6 步不能省：「构建成功」和「装完能跑」是两件事，本项目已经吃过一次
「jar 找到了但是旧版本」的亏。

> **环境变量坑（本项目踩过）**：跑 `:core:test` 时**不要**把 `DENDRITE_HOME` / `DENDRITE_GAME_DIR`
> 设成测试临时目录之外的地方——`ModpackExporterTest` 等用例有"游戏目录必须落在测试临时目录内"
> 的守卫，会按设计直接失败（这不是产品缺陷，是防污染开发机真实 `.minecraft` 的保险）。
> 冒烟（`smokeClient`）自己会创建隔离目录，也不需要外部设置。

## 6. 安装包的几个细节

- `installMode: currentUser` —— 装到用户目录，不需要 UAC 提权。
- `languages: [SimpChinese, English]` —— 安装向导双语。
- NSIS 工具链由 Tauri 在首次打包时下载（带哈希校验），之后本地缓存；
  纯离线环境需预先缓存 `~/.cache/tauri`。
- 前端产物**已内嵌进 exe**（`frontendDist: ../dist`），发行包里看不到 `dist/` 是正常的。

## 7. 已知的包体构成

| 组成 | 大小 |
| --- | --- |
| `core-all.jar`（Core + Netty/gRPC/Gson 等全部依赖） | 约 22.6 MB |
| `dendrite-launcher.exe`（外壳 + 内嵌前端） | 约 7.6 MB |
| 安装包（压缩后） | 约 22.6 MB |

要不要把 Core 的依赖瘦身、或把 jlink 出来的 JRE 一起打进去，是后续优化项；
现阶段优先保证"装上就能跑"。
