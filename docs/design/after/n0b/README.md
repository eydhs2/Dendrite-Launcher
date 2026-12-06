# n0b · 下载加载体验 + 设置能力框移除（task-20）

本目录是 task-20 的截图证据与复现说明。所有页面都跑在**浏览器预览垫片**
（`ui/src/dev-browser.ts`）上；`?onboarding=done` 表示"已完成首次引导"，避免
全新 profile 被引导层挡住（只写浏览器预览的 localStorage，不影响真实环境）。

## 截图清单

| 文件 | 场景 | 复现参数（`?page=...`） |
| --- | --- | --- |
| `download-loading.png` | 加载中 >1.2s：分级提示（首次较慢，之后会走缓存） | `download&onboarding=done&versionsSlow=12000`，`SHOT_SETTLE_MS=2300` |
| `download-loading-fallback.png` | 加载中 >8s：仍在尝试另一条线路 | `download&onboarding=done&versionsSlow=20000`，`SHOT_SETTLE_MS=9000` |
| `download-ready.png` | 就绪：来源读数（清单来源：BMCLAPI 镜像）+ 刷新按钮 | `download&onboarding=done` |
| `download-cache.png` | 缓存命中：标题旁「缓存 · 3 分钟前」+ 刷新清单 | `download&onboarding=done&versionsCache=1` |
| `download-error.png` | 失败可操作：重试 / 下载源（镜像·官方）/ 打开日志 | `download&onboarding=done&versionsFail=1` |
| `settings-launch.png` | 设置 → 启动分区：Core 进程卡只剩「运行状态 / 数据锁」，无「能力」标签流 | `settings&onboarding=done&anchor=launch` |
| `settings-launch-960x620.png` | 同一分区在最小窗口（960×620）下：不再被能力标签撑出换行 | 同上，`SHOT_WIDTH=960 SHOT_HEIGHT=620` |

生成命令（静态服务：`node scripts/serve-dist.mjs ui/dist 4210`）：

```powershell
$env:SHOT_BASE="http://localhost:4210"; $env:SHOT_PORT="9491"
$env:SHOT_SETTLE_MS="1100"
node scripts/screenshot.mjs docs/design/after/n0b "download&onboarding=done" "download&onboarding=done&versionsCache=1" "download&onboarding=done&versionsFail=1"
```

## 浏览器预览的 mock 开关（dev-browser.ts）

| 参数 | 行为 |
| --- | --- |
| `?versionsSlow=<ms>` | `list_game_versions` 延迟返回（验证 1.2s / 8s 分级提示） |
| `?versionsFail=1` | 镜像/官方都失败（错误态三个动作）；`preferOfficial=true` 时改用官方并成功，所以点「官方」能恢复 |
| `?versionsCache=1` | 首次返回磁盘缓存形状 `[versions, "cache", cachedAtMs]`（现在-3 分钟）；`forceRefresh=true` 时穿透缓存 |
| `?loadersEmpty=1` | `list_loader_versions` 返回空数组（验证「该加载器没有此 MC 版本的发布」） |
| `?onboarding=done` | 预写"条款已同意 + 引导已完成"记录（截图/预览用） |

## 与 Core（task-19）的接口契约

已确认 core-net 落地（`proto/launcher.proto` + `ui/src-tauri/src/lib.rs`），前端按此适配：

- `list_game_versions`：invoke 参数新增 `forceRefresh`（Rust `force_refresh: Option<bool>`），
  返回 `[versions, fetchedFrom, cachedAtMs]`（3 元组；`ui/src/api.ts` 做了宽容解析，
  旧的 2 元组 / 未来可能的对象 DTO 都能吃）。缓存命中时 `fetchedFrom === "cache"`，
  `cachedAtMs` = 缓存写入时刻（epoch ms）。
- `list_loader_versions`：invoke 参数新增 `forceRefresh`，返回形状保持数组（不破坏
  LoaderPicker / Instances / InstallGame）。
- `preferOfficial: boolean` 是"切换下载源"的前端提示：**Core 当前未消费**（镜像/官方
  竞速由 Core 的 `MetaRace` 自动完成）。Tauri 忽略未知命令参数，所以传了也安全；
  若后续 Core 想支持"只用官方"，加 `ListGameVersionsRequest.bool prefer_official = 新tag`
  即可，前端已经把 `preferOfficial` 传到位。

## Core 实测数据（core-net 提供，用于解释分级阈值为什么是 1.2s / 8s）

| 场景 | 实测 | 对前端加载态的含义 |
| --- | --- | --- |
| 同进程缓存命中 | 4–11 ms | 正常情况看不到加载态（首帧即数据） |
| 重启后读磁盘缓存 | 4–7 ms | 「缓存 · N 分钟前」标记是主要可见反馈 |
| 无缓存首拉（网络正常） | ≈1.5 s | **跨过 1.2s 阈值** → 出现「首次较慢，之后会走缓存」 |
| 本机偶发 DNS 异常首拉 | 15–19 s | **跨过 8s 阈值** → 出现「仍在尝试另一条线路…」 |
| Quilt / LegacyFabric（无镜像）冷拉 | 5–9 s | 第二级提示覆盖；之后走磁盘缓存 |

结论：1.2s 的分级点刻意放在"正常首拉 ≈1.5s"之下，8s 的分级点覆盖 DNS/CDN 异常与
无镜像加载器的冷拉；缓存命中（4–11ms）不会闪任何加载提示。「缓存 · N 分钟前」直接用
Core 返回的 `cachedAtMs` 计算，与 Core 的 TTL（6h）解耦。
