# GitHub 仓库文案（可直接复制）

> 仓库地址：https://github.com/eydhs2/Dendrite-Launcher
> （**待办**：在 GitHub 上把仓库从 Aether-Launcher 改名为 Dendrite-Launcher；
> 改名后旧地址会自动重定向，本地执行 
> git remote set-url origin https://github.com/eydhs2/Dendrite-Launcher.git 即可）

> 用途：创建仓库时填的 Description、Topics、README 首屏。**不含任何 Modrinth / CurseForge 品牌元素**，
> 只借鉴它们的布局与信息密度做法。

## 1. 仓库描述（GitHub「Description」字段，选一条）

**中文（推荐，约 90 字）**

```
Minecraft 启动器（Rust + Tauri 2 外壳 / Java 21 无 UI Core，gRPC 互联）：原版与四类加载器、整合包导入导出、模组检查、崩溃诊断、可换主题。不对标任何官方或商业启动器品牌。
```

**中文（更短，约 45 字）**

```
面向 Windows 的 Minecraft 启动器：装游戏、开游戏、装模组、查崩溃，一个程序搞定。
```

**English（约 150 chars）**

```
A Minecraft launcher built as a two-process app: Rust/Tauri shell + headless Java 21 core over gRPC. Install, launch, mods, crash diagnostics.
```

## 2. About 右侧补充（Website / 说明）

- **Website**：留空，或填仓库内 `docs/` 的说明页链接（不建议指向任何第三方站点）
- **⚠ 必填提醒**：在仓库描述或 README 顶部写清"非官方、与 Mojang/Microsoft 无关联"，
  避免被误认为官方项目

## 3. Topics（GitHub 标签，建议 12～16 个）

```
minecraft  minecraft-launcher  launcher  tauri  rust  java  grpc  desktop-app
fabric  forge  neoforge  quilt  modpack  modrinth  curseforge  windows
```

> 说明：`modrinth` / `curseforge` 只用来说明"支持这些内容源"，不是品牌合作声明。

## 4. README 首屏建议（放在标题下第一段）

```markdown
# Dendrite Launcher

**非官方**的 Minecraft 启动器。Rust + Tauri 2 外壳，Java 21 无 UI Core 通过 gRPC 互联。

装游戏（原版 / Fabric / Quilt / Forge / NeoForge）、开游戏、装模组与整合包、查崩溃，
一个程序都干；界面可换主题、可换壁纸，数据全在你本机。

> 本项目与 Mojang Studios、Microsoft 无任何隶属或授权关系。
> 不提供、不分发任何 Minecraft 游戏本体文件——所有游戏内容都在你运行时从官方渠道下载并校验。

[功能](#功能) · [截图](#截图) · [构建](#从源码构建) · [服务条款](docs/FEATURES.md#66-分发边界不内置不缓存不代发游戏主体)
```

## 5. 建议的仓库元信息

| 项 | 建议 |
| --- | --- |
| 许可证 | **AGPL-3.0**（与代码内声明一致；`:core:checkVersion` 不校验此项，但 README/关于页已写明） |
| 默认分支 | `main` |
| Issues | 开启（模板可后续补：崩溃报告请附「关于」页版本号 + `logs/` + 模组检查报告） |
| Discussions | 可选开启（FAQ / 使用求助） |
| Releases | 上传 `dist/Dendrite-Launcher-<version>-x64-setup.exe` 与 `-portable-x64.zip`，正文用 `RELEASE-NOTES-<version>.md` |
| 建议 `.gitignore` 已含 | `dist/`、`build/`、`target/`、`node_modules/`（现有 `.gitignore` 已覆盖，注意 `dist/` 不进仓库，只发 Releases） |

## 6. 版本号（预览版）

上传前把版本改成预览版，四端同步（`:core:checkVersion` 会校验）：

```
gradle.properties      dendrite.version=1.0.0-preview.1
ui/src-tauri/Cargo.toml        version = "1.0.0-preview.1"
ui/src-tauri/tauri.conf.json   "version": "1.0.0-preview.1",
ui/package.json                "version": "1.0.0-preview.1",
```

同时把 `gradle.properties` 里"预发布后缀允许 alpha / beta / rc"的注释补上 `preview`，
免得下次看注释的人以为 `preview` 不合法（校验任务本身只比对字符串，不限制后缀）。

## 7. 首次上传前检查清单（2026-11-02 已完成，保留作为下次发版的清单）

> 现状：origin 已配置，main 已推送，tag `v1.0.0-preview.1` 已推；工作树干净。


- [ ] `dist/` 已在 `.gitignore`，**不要把安装包提交进仓库**；产物只放 Releases
- [ ] 仓库里不含任何游戏本体文件（核对：`git ls-files | grep -Ei '\.jar$'` 只应出现构建产物或测试夹具）
- [ ] README 顶部已写明"非官方 + 不提供游戏本体"
- [ ] 四端版本号一致（`./gradlew :core:checkVersion`）
- [ ] `:core:build` / `cargo build` / `pnpm --dir ui build` / UI 自检 四项全绿
- [ ] LICENSE 为 AGPL-3.0，且关于页展示的副本与仓库 `LICENSE` 一致（UI 自检里有这条断言）
