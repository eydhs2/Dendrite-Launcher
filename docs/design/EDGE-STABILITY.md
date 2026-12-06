# Edge 稳定性取证与修复（EDGE-STABILITY）

> 日期：2026-12-06
> 触发问题：用户报告「Edge 老是无缘无故崩溃退出」「Edge 标签页全部关闭，但后台进程还在」。
> 结论先行：**这不是 Edge 的 bug，也不是系统/驱动/内存问题——是 agent 与机器上长期存在的
> 「按进程名全局杀浏览器」命令把用户正在用的 Edge 结束了。** 另一个独立问题是 headless
> 浏览器清理只杀主进程、不删临时 profile，留下孤儿进程与几十 GB 磁盘泄漏。
> 现场证据（19:34:19 正在执行的全局杀命令）与系统日志（7 天内 msedge 零崩溃记录）都已留档。

---

## 0. 结论摘要（TL;DR）

| # | 结论 | 证据 |
| --- | --- | --- |
| R1 | **用户的 Edge 是被外部强制结束的（TerminateProcess），不是崩溃** | 7 天 Application 日志 0 条 msedge `Application Error` / `Application Hang`；WER 报告归档 0 条 msedge 崩溃；外部 TerminateProcess 不产生 WER 事件 |
| R2 | **直接杀手是「按进程名全局杀」的命令** | 19:34:19 现场抓到由 DSH web（PID 62668）派生的 pwsh 子进程（node PID 67512）执行 `Get-Process msedge \| Stop-Process -Force`；执行瞬间用户 Edge 整棵进程树（主 PID 78176 + 12 子进程）消失 |
| R3 | **「标签页全关但后台还有进程」= 主进程被杀后的必然表象** | kill 后 8 秒 `explorer.exe` 拉起了 `pwahelper.exe`（PID 87592）→ 新 Edge 主进程 PID 148092（只剩 PWA 窗口，普通标签页全部消失）；同时部分 Edge 服务进程（crashpad / gpu / utility）在杀进程瞬间会短暂残留 |
| R4 | **Edge 自身健康度正常** | 7 天内只有 1 个 2026-11-28 的 Crashpad **renderer hang** dump（旧版本 158.0.4370.33），无重复模式；无 GPU TDR；无低内存诊断；无计划任务/启动项在杀 Edge |
| R5 | **独立问题：headless 清理逻辑泄漏进程与磁盘** | `scripts/ui-check.mjs` 与多个 `capture.mjs` 只 `child.kill()` 主进程、从不删除 `%TEMP%\dendrite-*` profile；曾累计 218 个 / 33 GB 写满磁盘（ENOSPC） |

已修复：新增 `scripts/clean-edge-sessions.ps1`、`scripts/check-dev-env.ps1`，加固
`docs/design/after/n2n4/tools/capture.mjs`、`docs/design/after/final/tools/capture.mjs`，
`docs/HANDOFF.md` 新增「绝不要全局杀 msedge」坑位。`scripts/ui-check.mjs` 因正被
`instances-download-ui` 修改（task-23 in_progress），本次**未落盘**，补丁建议见 §6。

---

## 1. 系统级取证

### 1.1 Windows 事件日志（近 7 天，2026-11-30 ~ 12-06）

| 日志 | 过滤 | 结果 |
| --- | --- | --- |
| Application | 全量 4791 条，检索 `msedge` / `Application Error` / `Application Hang` / `Windows Error Reporting` | **0 条 msedge 崩溃或挂起**。同期其它应用崩溃存在（PAD.Console、SnippingTool、svchost_Winmgmt、XboxPcTray、UDClientService），说明日志本身是工作的 |
| Application | WER `ReportArchive` / `ReportQueue`（全量） | 无 msedge 崩溃报告；唯一相关条目是 `NonCritical_MicrosoftEdgeUpd_…`（Edge 更新器自启 `OnLogonLaunchError 0x80070002`，与崩溃无关） |
| System | 全量 4037 条，过滤显示驱动 TDR（4101/4102/4104）、`Resource-Exhaustion-Detector`(2004)、`Kernel-Power`(41) | **全部为 0**：无显卡驱动崩溃/重置、无低内存诊断、无异常掉电重启 |

> 关键判据：**被 `taskkill /F` / `Stop-Process -Force` 结束的进程不会产生 Application Error 或
> WER 崩溃记录**（TerminateProcess 不是崩溃）。而 Edge 真崩溃必然留下 WER 或 Crashpad 记录。
> 因此「事件日志查不到 Edge 崩溃 + Preferences 显示上次退出不干净」这一组合，本身就是
> 「被外部强杀」的强证据。

### 1.2 Edge 自身记录

| 项 | 结果 |
| --- | --- |
| `%LOCALAPPDATA%\Microsoft\Edge\User Data\Crashpad\reports` | **仅 1 个** `a19a7821-6825-4edd-97ee-2bc2c3826bc2.dmp`，2026-11-28 13:14:19 |
| 该 dump 的 `watson_metadata` | `EventType=crashpad_hang`、`ProcessType=renderer`、`ApplicationVersion=158.0.4370.33`、`StackHash=8fa7` —— 是**旧版本的 renderer 挂起快照**，单发、不与近 7 天窗口相关 |
| `User Data\Default\Preferences` 的 `profile.exit_type` | **`Crashed`**（19:33:5x 读取；当时用户 Edge 正在运行，说明**上一次会话不是正常关闭**）。19:36 用户 Edge 被重新拉起后再次读取仍为 `Crashed` |
| `chrome_debug.log` | 不存在 |
| `Crashpad\temp\edge_shutdown_crash.txt` | 1 字节空文件 |
| Edge 版本 | `158.0.4370.61`（`msedge.exe` ProductVersion；崩溃 dump 记录的版本更旧） |

### 1.3 内存 / GPU / 计划任务 / 启动项

| 检查 | 结果 |
| --- | --- |
| 物理内存 | 31.49 GB 总计 / **15.5 GB 空闲**（无内存压力） |
| 磁盘 | C: 135 GB 空闲（不是 ENOSPC 时的状态；历史 33 GB 泄漏已清理） |
| GPU 驱动崩溃 | 无 TDR / 无 LiveKernelEvent 关联记录（11-30 有一次 `LKD_0x1A1_WIN32K_CALLOUT_WATCHDOG`，是系统级 LiveKernelEvent，与 msedge 无关） |
| 计划任务 | 无 edge/kill/clean 类任务；仅 `MicrosoftEdgeUpdateTaskMachine*`、`PlatformExperiencesHelper_*`（微软自带） |
| 用户启动项 | `HKCU\…\Run` 只有 `MicrosoftEdgeAutoLaunch = msedge.exe --no-startup-window --win-session-start`；Startup 文件夹仅 `AdsPower.lnk`（与本问题无关） |
| 结论 | **系统里没有第三方程序在定期杀 Edge**；唯一「杀 Edge 的东西」是我们自己的 agent 命令 |

### 1.4 现场证据（决定性）

**19:33:41 快照**：`msedge.exe` 共 24 个——

- 我们的 headless：11 个（主 PID 78984，`--headless=new --user-data-dir="%TEMP%\dendrite-check-1796556670859"`，
  其父进程 162120 **已消失** → 上一轮工具被中断后留下的**孤儿浏览器**）；
- 用户的 Edge：13 个（主 PID 78176，默认 profile、无 `--user-data-dir`，
  `--app-id=hgiemfgfjhalibdoboikeiepnnjapnpc --ip-proc-id=…`，父进程已消失）。

**19:34:19 抓到的正在执行的命令**（`node.exe` PID 67512，父进程 = DSH web 的 `node.exe` PID 62668）：

```powershell
Get-Process msedge -ErrorAction SilentlyContinue | Stop-Process -Force; Start-Sleep -Seconds 1;
$env:SHOT_BASE="http://localhost:4227"; $env:SHOT_PORT="9527";
node scripts/ui-check.mjs *> "$env:TEMP\n2n4-check3.log"; ...
```

这条命令的**第一条语句**就是全局杀；执行瞬间：

- 用户 Edge 主进程树（PID 78176 + 12 个 child）全部消失；
- 我们的 headless 树（PID 78984 + 10 个 child）也一起消失；
- 19:34:21 该命令继续启动了新的 ui-check headless（PID 81784，profile `dendrite-check-1796556861358`）；
- **19:34:27** `explorer.exe`（PID 14236）拉起 `pwahelper.exe`（PID 87592）
  → 新 Edge 主进程 **PID 148092**（`--app-id=hgiemfgfjhalibdoboikeiepnnjapnpc`，只有 PWA 窗口）。
  这就是用户看到的「Edge 标签页全部关闭，又自己回来/后台还有进程」。

> 旁证：`%APPDATA%\Microsoft\Windows\PowerShell\PSReadLine\ConsoleHost_history.txt`
> （最后写入 12-05 19:51）里有 11 条同类的全局杀命令，例如：
> 行 501-502 `taskkill /f /im chrome.exe` / `taskkill /f /im msedge.exe`；
> 行 528-530 循环 `@("chrome","msedge")` + `Get-Process … | Stop-Process -Force`；
> 行 607/629 `Stop-Process -Name msedge -Force`；
> 行 3220 `taskkill /f /im msedge.exe`；行 3322 `Get-Process -Name "msedge" | Stop-Process -Force`。
> 说明「全局杀浏览器」在这台机器上是**长期存在的坏习惯**，本次事故只是 agent 指令沿用了它。

### 1.5 项目内代码检索（谁会杀进程）

| 位置 | 清理方式 | 判定 |
| --- | --- | --- |
| `scripts/ui-check.mjs`（4917-5048） | `spawn` headless 后 `finally { child.kill() }`；**不删 profile** | ⚠️ 泄漏源：只杀主进程，子进程成孤儿；每次 60–70 MB profile 永久累积 |
| `docs/design/after/final/tools/capture.mjs`、`…/n2n4/tools/capture.mjs` | 同上（`child.kill()`，不删 profile） | ⚠️ 已由本次修复加固 |
| `docs/design/after/m5/capture.mjs`、`…/m6b/capture.mjs` | `spawn("taskkill", ["/PID", pid, "/T", "/F"])`（精确 PID 树） | ✅ 进程安全，但**仍不删 profile** |
| `docs/design/after/{m3,m4,n1}/capture.mjs` | `child.kill()` | ⚠️ 同泄漏（不在本次写作用域） |
| `scripts/screenshot.mjs`、`scripts/build-icons.mjs` | `child.kill()`；build-icons 另有 `/PID /T /F` 清理 | ⚠️ 需按同样方式加固（build-icons 无 profile 删除） |
| `scripts/*.ps1`（verify-download-cache / check-keyboard-uia / experiment-keyboard-clean） | `Stop-Process -Id $proc.Id`（记录 PID） | ✅ 精确；但 `verify-download-cache.ps1` 还有按名字杀 java 的反例（见 §7） |
| **全项目 `md` 文档** | grep `msedge` / `taskkill` / `Stop-Process` = **0 命中** | 错误指引只存在于 agent 对话/指令，不在仓库文档 |
| **全项目 `scripts`/`docs` 代码** | grep `taskkill /f /im` / `Stop-Process msedge` = **0 命中** | 项目脚本里没有全局杀（与 lead 的初步排查一致） |

---

## 2. 时间线（2026-12-06）

| 时间 | 事件 |
| --- | --- |
| 19:19:26 | 另一个 agent 起 `scripts/serve-dist.mjs`（4230/4231，n2n4 截图用）；**这两个 node 直到 19:38 后仍未退出** |
| 19:33:41 | 快照：msedge 24 = 我们 11（孤儿 headless 78984）+ 用户 13（PWA 主进程 78176）；`Preferences.profile.exit_type=Crashed` |
| 19:34:06 | 有工具启动过一轮 headless（profile `dendrite-check-1796556670859`） |
| 19:34:11 | 另一 agent 起 `serve-dist ui/dist 4227` |
| **19:34:19** | **agent 执行 `Get-Process msedge \| Stop-Process -Force`，随后启动 ui-check** |
| 19:34:19~21 | 用户 Edge 主进程树（78176，13 进程）与孤儿 headless（78984，11 进程）全部消失 |
| 19:34:21 | 新一轮 ui-check headless 启动（PID 81784，profile `dendrite-check-1796556861358`） |
| 19:34:27 | `explorer.exe → pwahelper.exe(87592)` 拉起 Edge PWA 主进程 **148092**（标签页已丢失） |
| 19:34:56 | 快照：msedge 18 = 我们 8 + 用户 10 |
| 19:37:32 | ui-check 进程结束；**headless 已退出但 profile 目录 `dendrite-check-1796556861358`（~63 MB）留在 TEMP** ← ui-check 泄漏实证 |
| 19:37:55 | 另一 agent 的 n2n4 capture 运行，结束后留下 `dendrite-n2n4-shots-1796557075024`（旧版逻辑） |
| 19:40:20 | 本次交付：`clean-edge-sessions.ps1` 精确自测通过（只杀自建 headless，用户 Edge 148092 存活） |
| 19:40:5x | 加固后的 n2n4 capture 单张自测：截图成功、临时 profile 被删除、我们 msedge 0 个 |

---

## 3. 根因

1. **R1（直接原因）**：agent 在跑 UI 检查前用「按进程名全局杀」清场。
   我们的 headless Edge 与用户 Edge 进程名相同，`Stop-Process -Name msedge -Force`
   无法区分，必然连带杀掉用户浏览器。
2. **R2（表象放大）**：Edge 主进程被 TerminateProcess 后，Windows 不级联；
   子进程（crashpad-handler / gpu / utility）可能短暂残留；PWA helper 再把 Edge 拉起，
   于是用户看到「标签页全没了、后台还有进程、Edge 自己又出现」。
3. **R3（独立泄漏）**：工具只用 `child.kill()` 杀主进程且从不删临时 profile →
   孤儿 headless 占 CDP 端口、profile 占磁盘（历史 218 个 / 33 GB → ENOSPC）。
4. **R4（指引缺口）**：`docs/HANDOFF.md` 只有「按命令行核对 java PID 再停」的提醒，
   没有关于 Edge 的同等规则；agent 之间也没有「谁拥有哪个浏览器实例」的登记。

---

## 4. 修复清单

| 文件 | 行为 |
| --- | --- |
| `scripts/clean-edge-sessions.ps1`（新建） | **只清本项目产生的** Edge/Chrome 与 node 残留。匹配规则：浏览器仅当 `--user-data-dir` 在 `%TEMP%` 下、目录名以 `dendrite-` 开头（即本项目工具所用 profile）才算「我们的」，按记录的 PID `taskkill /T /F`；用户正常 Edge 永不触碰并显式列出「受保护」。node 只清命令行含 `serve-dist.mjs` / `ui-check.mjs` / `capture.mjs` 且启动 ≥10 分钟的。临时 profile 只删「Chromium profile（含 Local State）+ 未被存活进程占用 + 闲置 ≥15 分钟」的。默认 **DryRun**，`-Force` 才执行；支持 `-SkipNode/-SkipProfiles/-SkipBrowsers/-OnlyProfile/-MinNodeAgeMinutes/-ProfileMinAgeMinutes`；输出逐项列表与统计（释放空间、受保护进程）。 |
| `scripts/check-dev-env.ps1`（新建） | 只读自检：C 盘空闲 <5 GB 告警；`%TEMP%\dendrite-*` profile >2 GB 或 >30 个告警；我们遗留的 headless >0 告警；`serve-dist/ui-check/capture` node 进程 >10 分钟告警；输出内存 / Edge 版本 / Crashpad dump 数 / 上次 `exit_type`。支持 `-Json`，退出码 0/1/2。 |
| `docs/design/after/n2n4/tools/capture.mjs`（改） | 记录本次 `child.pid` 与 profile；"Browser.close → 等退出 → `taskkill /PID <记录的PID> /T /F`"；`finally` 里删除临时 profile（重试 5s）；`SIGINT/SIGTERM` 也收尾；新增稳定 flags（`--disable-dev-shm-usage --no-first-run --no-default-browser-check --disable-background-networking --disable-component-update --disable-breakpad`）；新增 `SHOT_LIMIT` 仅供自测。 |
| `docs/design/after/final/tools/capture.mjs`（改） | 同上。 |
| `docs/HANDOFF.md`（改） | §7 坑区新增第 50 条「绝不要全局杀 msedge」（原因、正确做法、脚本用法、事故实证）。 |
| `scripts/ui-check.mjs` | **未改**（`instances-download-ui` 正在 task-23 修改），补丁建议见 §6。 |

---

## 5. 验证记录

### 5.1 `clean-edge-sessions.ps1 -DryRun`（19:38:06）

```
发现我们的浏览器进程 16 个（主进程 1，headless 2）
受保护（用户正常 Edge，不碰）主进程 1 个：PID 148092
node 残留：9 个中 4 个启动 ≥10 分钟（2 个 n2n4 serve-dist + 其 pwsh 包装）
临时 profile：9 个 / 468.3 MB，可清理 4 个约 184.0 MB
```

关键点：**用户 Edge 主进程 148092 在「受保护」列表里**，我们自己的 headless/主进程在「将清理」列表里。

### 5.2 精确杀自测（只杀自建实例）

- 自建：`msedge --headless=new --user-data-dir=%TEMP%\dendrite-cleanup-selftest-1796557113677`（PID 101656）；
- 执行：`pwsh -File scripts/clean-edge-sessions.ps1 -Force -SkipNode -SkipProfiles -OnlyProfile cleanup-selftest`；
- 结果：我们的 14 个进程树全灭、`selftest` profile 删除成功；**用户 Edge 主进程 148092 存活**；
  其他 agent 正在跑的 capture 浏览器（PID 55684，不在 `-OnlyProfile` 内）也被正确跳过。

### 5.3 加固后的 `capture.mjs` 自测

```
$env:SHOT_LIMIT='1'; $env:SHOT_PORT='9577'
node docs/design/after/n2n4/tools/capture.mjs "$env:TEMP\edge-doctor-verify"
→ saved dark-instances-1080x700.png
→ 共 1 张截图 …（临时 profile 已清理，无进程残留）
→ 运行后：我们 msedge = 0，用户 msedge = 11；该次 profile 目录已不存在
```

对比旧逻辑：19:37 另一 agent 的同类 run 结束后仍留下
`%TEMP%\dendrite-n2n4-shots-1796557075024`（~63.7 MB）与孤儿风险。

### 5.4 临时 profile 清理实测

`pwsh -File scripts/clean-edge-sessions.ps1 -Force -SkipNode -SkipBrowsers -OnlyProfile check-`

- 前：`%TEMP%\dendrite-*` 10 个目录，其中 7 个是 Chromium profile、合计 412.3 MB；
- 后：删除 3 个闲置最久的（147.9 MB）；随后第二次
  `-Force -SkipNode -SkipBrowsers`（不限 `-OnlyProfile`）又清掉 2 个过期的（103.9 MB），
  累计回收 **5 个 profile / 251.8 MB**；
- 最终：6 个目录（4 个 check profile + 1 个 n2n4 profile + 1 个 serve 根目录，后者**不是**
  profile，脚本按 `Local State` 精确识别；剩下的 check profile 是并行 agent 正在跑/未满 15 分钟的）。
- ui-check 19:34 那轮结束后留下 `dendrite-check-1796556861358`（63 MB），直接证明 §3-R3 的泄漏机制。

### 5.5 `check-dev-env.ps1`

```
[ OK ] disk_free        C: 135.2 GB
[ OK ] temp_profiles    9 个 / 512.1 MB
[ OK ] our_browsers     0 个
[WARN] stale_node       4 个（n2n4 serve-dist 等 >10 分钟未退出）
[ OK ] memory           15.53 GB 可用 / 31.49 GB 总计
[ OK ] edge_info        版本 158.0.4370.61；Crashpad 转储 1 个；上次退出类型 Crashed
```

`-Json` 模式可给 CI/agent 读，退出码 1 表示有告警。

> 上面的「0 个我们的浏览器」是 19:39 两次 run 之间的静止值；19:42 并行 agent 又起了
> ui-check，`our_browsers` 变成 10（真阳性告警）、`stale_node` 4 个（n2n4 的 serve-dist
> 已存活 23 分钟且无人回收）。这说明自检脚本能抓到真实残留，不是死值。

### 5.6 当前计数（收尾快照）

| 指标 | 事故前/清理前 | 现在 |
| --- | --- | --- |
| `msedge.exe` 总数 | 24（19:33:41） | 21（19:42，含并行 agent 正在跑的一组 headless） |
| 其中我们 vs 用户 | 11 vs 13 | 10 vs 11（静止时 0 vs 11） |
| `%TEMP%\dendrite-*` 目录 | 10 个（其中 7 个 profile / 412.3 MB） | 6 个（5 个 profile / 327.8 MB，含正在用的） |

> 注：另有 agent 在并行跑 UI 检查，`msedge` 进程数与 `dendrite-*` 目录数会随 run 波动；
> 任何时刻用 `scripts/check-dev-env.ps1` 的 `temp_profiles` / `our_browsers` 两项即可核对。

---

## 6. 给 root 的 `scripts/ui-check.mjs` 补丁建议（未应用）

> 背景：`scripts/ui-check.mjs` 正被 `instances-download-ui` 修改（task-23 in_progress），
> 按任务要求不抢占写作用域，补丁以「建议」形式给出。等 task-23 收口后由 root 合入。

**(1) import 增加 `rm`**

```diff
-import { readdir, readFile } from "node:fs/promises";
+import { readdir, readFile, rm } from "node:fs/promises";
```

**(2) 在 `browser` / `profile` 定义之后加清理助手（约 4917 行附近）**

```js
// 只结束本次 ui-check 自己启动的浏览器进程树，并删除本次临时 profile。
// ⚠️ 绝不要 Get-Process msedge | Stop-Process -Force / taskkill /F /IM msedge.exe：
//    那会把用户正在用的 Edge 一起杀掉（见 docs/design/EDGE-STABILITY.md）。
async function killOwnBrowser(child) {
  if (!child?.pid || child.exitCode !== null) return;
  await new Promise((resolve) => {
    const killer = spawn("taskkill", ["/PID", String(child.pid), "/T", "/F"], { stdio: "ignore" });
    killer.on("exit", resolve);
    killer.on("error", resolve);
  });
  for (let i = 0; i < 25 && child.exitCode === null; i += 1) await sleep(150);
}
async function removeOwnProfile(profile) {
  for (let i = 0; i < 25; i += 1) {
    try {
      await rm(profile, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
      if (!existsSync(profile)) return;
    } catch { /* 等文件锁释放后重试 */ }
    await sleep(200);
  }
  console.warn(`临时 profile 未能删除，可稍后跑 scripts/clean-edge-sessions.ps1：${profile}`);
}
```

**(3) 启动参数补稳定 flags（约 4922 行数组里）**

```diff
       "--headless=new",
       "--disable-gpu",
       "--no-sandbox",
       "--hide-scrollbars",
+      "--disable-dev-shm-usage",
+      "--no-first-run",
+      "--no-default-browser-check",
+      "--disable-background-networking",
+      "--disable-component-update",
+      // 不参与崩溃上报；减少无谓子进程
+      "--disable-breakpad",
```

**(4) `finally` 改成「杀自己的树 + 删自己的 profile」（约 5045 行）**

```diff
   } finally {
-    child.kill();
-    await sleep(300);
+    // 已发 Browser.close；仍存活才按记录的 PID 结束整树，随后删除本次 profile。
+    await killOwnBrowser(child);
+    await removeOwnProfile(profile);
   }
```

**(5)（可选，推荐）运行前做一次磁盘/环境自检**，避免再把磁盘写满后报 ENOSPC：

```js
// ui-check 启动前：磁盘剩余 < 5 GB 直接失败，提示先清理。
// 也可以直接 shell 调用 `pwsh -File scripts/check-dev-env.ps1 -Json`。
```

---

## 7. 剩余风险与后续建议

1. `scripts/screenshot.mjs`、`scripts/build-icons.mjs` 仍是 `child.kill()`（build-icons 有 `/PID /T` 但无 profile 删除）→ 建议按 §6 同样加固。
2. `docs/design/after/{m3,m4,n1}/capture.mjs` 与不在 `tools/` 下的 `m5/m6b/capture.mjs` 仍会泄漏 profile（m5/m6b 至少按 PID 杀树）→ 一次性 `clean-edge-sessions.ps1 -Force` 可回收；长期建议统一走 `tools/` 加固版本。
3. `scripts/verify-download-cache.ps1:117` 仍按名字杀近 5 分钟启动的 java 进程
   （`Get-Process java | Where StartTime -gt … | Stop-Process`）——多 agent 并发时会误伤别人的 java/游戏进程，建议改成记录 PID（本次不在写作用域，记录为风险）。
4. 多 agent 并发时 TEMP profile 与 CDP 端口仍会互相干扰：本次 19:33 的孤儿 headless（PID 78984）就是上一轮工具被中断、`finally` 没跑留下的。建议每个 agent 用独立 `SHOT_PORT`，收工前跑一次 `clean-edge-sessions.ps1 -DryRun` 确认没有自己的残留。
5. 历史 218 个 / 33 GB 的泄漏已手工清理；本次修复只能保证**加固过的工具**不再泄漏，**已存在的**旧 profile 需要手动跑一次 `-Force` 清理（脚本会自动跳过正在用的）。
6. 无法修复的部分：用户被结束时丢失的标签页无法恢复；建议向用户说明原因（外部强杀，非 Edge 故障），并确认其 Edge「启动时恢复上次页面」设置是否开启，以减少同类事故的可见损失。

---

## 8. 快速核对命令（复制即用）

```powershell
# 只列「将清理什么」，不修改任何东西（默认 DryRun）
pwsh -File scripts/clean-edge-sessions.ps1

# 环境自检：磁盘 / TEMP profile / 残留进程（退出码 1 = 有告警）
pwsh -File scripts/check-dev-env.ps1
pwsh -File scripts/check-dev-env.ps1 -Json

# 手工查看「我们 vs 用户」的 Edge 进程（不要用 Stop-Process -Name msedge！）
Get-CimInstance Win32_Process -Filter "Name='msedge.exe'" |
  Select-Object ProcessId, ParentProcessId, CreationDate, CommandLine |
  Where-Object { $_.CommandLine -notmatch '--type=' } |
  Format-List

# 加固后的截图工具自测（跑一张，验证不留下进程/profile）
$env:SHOT_LIMIT='1'; $env:SHOT_PORT='9577'
node docs/design/after/n2n4/tools/capture.mjs "$env:TEMP\edge-doctor-verify"
```
