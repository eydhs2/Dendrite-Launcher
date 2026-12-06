# M6b · 3 步首次引导 + 条款滚动进度与显式提示

> 阶段：Project: Refined Matrix · M6b（onboard-ux）
> 方案依据：`docs/design/REFINED-MATRIX.md` §6.6 / §6.7 / §6.8
> 前置：M4 i18n（中英成对，缺 key 编译报错）、M5 外观平台、M6a 动效层

## 1. 结果

| 项目 | 结果 |
| --- | --- |
| 3 步首次引导（欢迎 / 条款 / 环境自检） | ✅ |
| 条款必须滚到底才能同意（右侧进度条 + 已阅读 N% + 底部常驻提示 + 一键滚到底） | ✅ |
| 引导期间主界面 `inert`（条款未完成进不了主界面） | ✅ |
| 完成状态落盘（条款版本变更会重新触发） | ✅ |
| 设置 → 关于 →「重新查看引导」（replay 可关，不改同意记录） | ✅ |
| 全部文案 i18n（新增 `onboarding` 命名空间 42 key + `settings.reviewOnboarding`） | ✅ |
| `tsc --noEmit` / `vite build` | ✅ |
| `node scripts/ui-check.mjs` | **140 / 140 PASS**（基线 132；旧 1 条条款门槛断言重写为 6 条，新增 3 条页面级「无控制台错误」） |
| `impeccable detect --json ui/src` | **0 命中** |
| 截图 | `docs/design/after/m6b/01–11*.png`（1080×700，中英两套） |

## 2. 引导流程与落盘

### 2.1 状态机（`ui/src/onboarding/state.ts`）

```
onboardingStatus() → { needed, mode, step }
  无记录             → first-run / welcome   （首次启动）
  记录条款版本 ≠ 当前 → first-run / welcome   （条款版本变更，必须重读）
  记录 + selfCheck=skipped → resume / selfcheck（§6.6「可跳过，下次启动再提示」）
  记录 + selfCheck=done    → 不再出现
  只有旧版 terms 同意记录（升级用户）→ resume / selfcheck（不重复走欢迎+条款）
```

| mode | 触发 | 可否关闭 |
| --- | --- | --- |
| `first-run` | 首次启动 / 条款版本变更 | ❌ 唯一出口：条款滚到底 → 同意 → 自检完成/跳过 |
| `resume` | 上次自检被跳过 | ✅ Esc / 关闭按钮 |
| `replay` | 设置 →「重新查看引导」 | ✅ Esc / 关闭按钮 / `?onboarding=1` |

### 2.2 落盘位置（localStorage，均留在本机）

| key | 写入时机 | 内容 |
| --- | --- | --- |
| `dendrite.terms.accepted`（沿用） | 条款步点「同意并继续」 | `2026-11-01@<本地时间戳>`（条款页/关于页读同一份） |
| `dendrite.onboarding.v1`（新增） | 自检步点「进入启动器」/「跳过自检」 | `{ schema:1, termsVersion, completedAt, selfCheck:"done"|"skipped" }` |

**合规守卫**：`completeOnboarding()` 在 `dendrite.terms.accepted` 不是当前条款版本时直接返回 `null`，
调用方把界面带回条款步。这样即使通过深链/调试接口直接落到自检步，也无法跳过"滚到底 + 同意"。

### 2.3 挂载点（App.tsx 最小改动）

- `ui/src/App.tsx:26` `import { OnboardingGate } from "./onboarding";`
- `ui/src/App.tsx:204` `<OnboardingGate />`（替换原 `<TermsGate/>` 挂载点；移除 `termsAccepted` state 与 `readTermsAccepted` import）
- `ui/src/pages/Terms.tsx`：移除 `TermsGate`（含复选框旧门槛）与随之无用的 import；`TermsDocument` / `acceptTerms` / `readTermsAccepted` / `TERMS_VERSION` 保留，条款页与引导共用同一份正文。
- 给 M7 留的接口：引导只有 App.tsx 一处挂载（一行组件），M7 的 Logo 连点 5 次彩蛋只需 `openOnboarding()` 或自己的浮层，不冲突。

## 3. 条款滚动进度（`TermsStep.tsx`）

- 正文滚动区 `.onboarding-terms-scroll`（`tabIndex=0` + autoFocus，键盘可 PageDown/方向键阅读）。
- 滚动事件 + `ResizeObserver` + `resize` 三处驱动 `measure()`：
  `progress = clamp(scrollTop / (scrollHeight - clientHeight))`，距底 4px 内视为到底。
- **右侧进度条**：轨道 4px；填充用 `transform: scaleY(progress)`（`transform-origin: top`）——只动合成层，不触发布局；
  过渡 `--ds-dur-fast` + `--ds-ease-standard`（150ms，Fluent 曲线）。
- **已阅读 N%**：`已阅读 {percent}%`，向下取整，只有真到底才显示 100%。
- **底部常驻提示**：未到底 `滑到底部才能同意`（muted + chevron）；到底 `已到达底部，可以同意`（success + check，`aria-live="polite"`）。
- **同意按钮**：未到底 `disabled`，且按钮文字本身就是原因——`滑到条款底部后才能同意`；到底文案变 `同意并继续`。
- **一键滚到底**：未到底时显示；`allowsLargeMotion()` 为真才平滑滚动，否则瞬间跳底（动效关闭 / 系统 reduce）。
- 原生滚动条隐藏（`scrollbar-width: none`），避免与"阅读进度条"两条竖线并排。
- 面板材质：Acrylic layer-2 **94%** + `blur(30px) saturate(1.4)` + e3 阴影（旧门槛"必须读得清"的语义保留，断言实测 0.94 + backdrop-filter）。

## 4. 复用的动效（不新建第二套）

| 复用件（M6a `ui/src/motion/**`） | 用途 |
| --- | --- |
| `<DendriteSignal>` | 欢迎步品牌动画：挂载后抬一次 `active`，走一道 ≤700ms 光带（上升沿），**只播一次**、静置 0 CPU、可被「品牌特效=无」关闭 |
| `<PageTransition>` | 三步步骤切换（200ms opacity + 6px 上移，复用全站唯一整体动画） |
| `usePresence()` | 引导层退出（100ms opacity + 面板 scale .98），`MotionPresenceLayer` 不重复处理 |
| `allowsLargeMotion()` | 一键滚到底：reduce/关闭时不做平滑滚动 |
| `--ds-dur-*` / `--ds-ease-*` | 全部时长/曲线来自令牌，`--ds-motion=0` 时归零 |

## 5. i18n

- 新增命名空间 `onboarding`（42 key，中英逐 key 成对；`en-US.ts` 少 key 会编译报错）：
  `ui/src/i18n/zh-CN.ts:1156`、`ui/src/i18n/en-US.ts:1159`。
- 新增 `settings.reviewOnboarding`：zh-CN:849 / en-US:852。
- 复用既有 key：`terms.dendriteLauncherTermsOfService`、`terms.versionCoversTheLauncherItself`、`terms.iHaveReadAndAgree`、`settingsJava.ready`、`common.punctPeriod`。
- 模块级常量只存 key/id（`ONBOARDING_STEPS`、`STEP_LABEL_KEYS`、`STEPS` 顺序），切语言时重新 `t()`。
- 合计 key：**1343 / 1343**（zh/en 一致）。

## 6. ui-check 断言（`scripts/ui-check.mjs`）

基线 132 → **140 PASS**：

| # | 断言（新/重写） | 位置 | 覆盖 |
| --- | --- | --- | --- |
| 1 | 引导欢迎步与主界面锁定 | `ui-check.mjs:2362` | 首次启动 first-run/welcome、品牌标记 + 一句话 + 开始、树突信号只播一次标记、**`.app-frame` inert + aria-hidden**（条款未完成进不了主界面） |
| 2 | 条款未滚动：禁用 + 原因 + 提示 + 进度条 | `:2404` | 正文滚动区、右侧进度条轨道+填充、已阅读 N%、面板不透明 ≥0.9 + Acrylic blur、§章节数、同意按钮 `disabled` 且文字写明原因、底部常驻「滑到底部」、一键滚到底入口、进度 <100% |
| 3 | 一键滚到底后可同意 | `:2465` | 点按钮后轮询到 100%、提示切换、按钮点亮且文案变「同意并继续」、一键滚到底消失、点同意进入自检步 |
| 4 | 环境自检可达且完成落盘 | `:2505` | Java / 默认游戏目录 / 内存建议三行、跳过自检、完成后引导关闭 + inert 解除 + `dendrite.onboarding.v1`/`dendrite.terms.accepted` 落盘 |
| 5 | 设置→关于可重新查看引导 | `:2558` | replay 模式、欢迎步、可关闭、关闭后条款同意记录仍在 |
| 6 | EN 引导文案无中文残留 | `:2590` | `?onboarding=1&lang=en-US`：欢迎步无 CJK、英文标题/Start/步骤计数 |
| — | 旧 `TERMS_GATE_CHECK` | 已删除 | 核心语义全部并入 1–3：主界面锁定、未滚到底禁用 + 提示、面板不透明、章节 §、一键滚到底 |
| — | 新增 3 条「无控制台错误」 | 随新 CASE 自动生成 | 首次引导 / 重新查看入口 / EN 引导 三个 CASE |

配套修复：`waitForPageTarget()`（`:354` / 调用点 `:3421`）——headless 冷启动时 DevTools 端口先就绪、
页面 target 后出现（或残留浏览器占端口）会让旧写法拿到 `undefined.webSocketDebuggerUrl`；
改为轮询等真实 page target（10s），保留 M5 的 teardown 逻辑不改。

CASE 顺序：首次引导放在最前（全新 profile 首次启动必然出现；走完落盘后，后续功能断言不再被引导层遮挡）。

## 7. 截图（`docs/design/after/m6b/`，1080×700）

| 文件 | 内容 |
| --- | --- |
| `01-onboarding-welcome.png` | 欢迎步：品牌标记 56 + 树突信号 + 一句话 + 开始（中文） |
| `02-onboarding-terms-locked-top.png` | 条款未滚到底：0%、禁用按钮写明原因、底部常驻提示、右侧进度条空 |
| `03-onboarding-terms-mid.png` | 条款中段：已阅读 42%、进度条 42%、按钮仍禁用 |
| `04-onboarding-terms-bottom.png` | 条款到底：100%、提示切换「已到达底部，可以同意」、同意点亮 |
| `05-onboarding-selfcheck.png` | 环境自检：Java 结果 + 默认游戏目录 + 内存建议 + 跳过/进入启动器 |
| `06-onboarding-replay-entry.png` | 设置 → 关于 →「重新查看引导」入口 |
| `07-onboarding-replay-welcome.png` | replay 模式打开（可关闭 + 重新查看提示） |
| `08-onboarding-welcome-en.png` | 英文欢迎步 |
| `09-onboarding-terms-locked-en.png` | 英文条款未滚到底（禁用 + 提示 + 进度条） |
| `10-onboarding-selfcheck-en.png` | 英文环境自检 |
| `11-onboarding-replay-entry-en.png` | 英文「Review onboarding」入口 |

可复现脚本：`docs/design/after/m6b/capture.mjs`

```powershell
node scripts/serve-dist.mjs ui/dist 4205
$env:SHOT_BASE="http://localhost:4205"; $env:SHOT_PORT="9480"
node docs/design/after/m6b/capture.mjs
```

## 8. 验证记录

```powershell
cd ui; npx tsc --noEmit; npx vite build        # ✅（主 chunk 726.98 kB，gzip 249.89 kB）
node scripts/serve-dist.mjs ui/dist 4205
$env:SHOT_BASE="http://localhost:4205"; $env:SHOT_PORT="9482"; node scripts/ui-check.mjs
# ✅ === UI 自检全部通过 ✔（断言 140 条） ===
& .dsh/skills/impeccable/scripts/impeccable.cmd detect --json ui/src
# ✅ findings: 0
```

关键断言输出：

```
[PASS] 引导欢迎步与主界面锁定：首次引导从欢迎步开始：品牌标记 + 一句话 + 开始；引导期间主界面 inert（条款未完成进不了主界面）
[PASS] 条款未滚动：禁用 + 原因 + 提示 + 进度条：条款未滚动：已阅读 0%，同意按钮 disabled 且文字写明原因，底部常驻提示 + 右侧进度条齐全（面板不透明 0.94）
[PASS] 一键滚到底后可同意：一键滚到底：进度 100%、提示切换为「已到达底部」、同意按钮点亮且文案变为「同意并继续」，点击后进入自检步
[PASS] 环境自检可达且完成落盘：环境自检三项齐全（Java / 默认游戏目录 / 内存建议）且可跳过；完成后引导关闭、主界面解除 inert、完成状态与条款同意均落盘
[PASS] 设置→关于可重新查看引导：设置 → 关于 →「重新查看引导」以 replay 模式打开欢迎步，可关闭且不影响已落盘的条款同意记录
[PASS] EN 引导文案无中文残留：EN 模式引导文案完整（欢迎步），无中文残留
```

## 9. 文件清单

**新增**

```
ui/src/onboarding/index.ts          28 行   对外只暴露 OnboardingGate / openOnboarding / 状态工具
ui/src/onboarding/state.ts         170 行   状态机、落盘、合规守卫、内存建议、深链/事件入口
ui/src/onboarding/OnboardingGate.tsx 209 行 浮层、步骤、inert、焦点圈、键盘、presence
ui/src/onboarding/WelcomeStep.tsx    56 行   欢迎步（品牌动画只播一次）
ui/src/onboarding/TermsStep.tsx     144 行   条款步（滚动进度 / 提示 / 一键滚到底 / 同意门槛）
ui/src/onboarding/SelfCheckStep.tsx 153 行   自检步（Java / 游戏目录 / 内存建议 / 跳过）
docs/design/after/m6b/01–11*.png            11 张截图
docs/design/after/m6b/capture.mjs           截图采集脚本（可复现）
docs/design/after/m6b/M6B-REPORT.md         本报告
```

**修改**

| 文件 | 改动 |
| --- | --- |
| `ui/src/App.tsx` | 26 行 import；204 行挂载 `<OnboardingGate />`；移除 `termsAccepted` state 与 `readTermsAccepted` import（原 `<TermsGate/>` 挂载点） |
| `ui/src/pages/Terms.tsx` | 移除旧 `TermsGate`（勾选框门槛）与无用 import；`TermsDocument` 等导出保留给引导复用 |
| `ui/src/pages/Settings.tsx` | 38 行 import `openOnboarding`；1634–1637 行在 `AboutSettings()` 的 actions 里加 1 个「重新查看引导」按钮（lead 已授权的最小改动，未动其它结构/类名/顺序） |
| `ui/src/i18n/zh-CN.ts` | 849 行 `settings.reviewOnboarding`；1156 行起 `onboarding` 命名空间 42 key |
| `ui/src/i18n/en-US.ts` | 852 行；1159 行起英文同 key 集 |
| `ui/src/styles/pages-system.css` | 1243 行起：删除旧 `.terms-gate*` 整段，新增 `.onboarding-*`（遮罩/面板/欢迎/条款进度/自检） |
| `scripts/ui-check.mjs` | 354 行 `waitForPageTarget`；2349 行起 6 条引导断言；CASES 首次引导/重新查看/EN 三个 CASE；删除旧 `TERMS_GATE_CHECK` |

## 10. 遗留（给 M7 / M8）

1. **「下载 Java」直达深度**：自检失败时按钮 = 完成引导 + 跳 `设置 → Java` 锚点；没有自动打开 Java 下载抽屉
   （`JavaSettings.tsx` 不在本任务写作用域）。建议 M8 加 3 行：JavaSettings 监听
   `dendrite:open-java-download` 事件后 `setDrawerOpen(true)`，引导侧 `openOnboarding` 同款事件派发。
2. **自检"跳过"的再提示语义**：跳过 → 记录 `selfCheck:"skipped"` → 下次启动以 `resume` 模式只显示自检步（可关闭）。
   用户每次都关掉会每次都提示——这是 §6.6 的设计意图；若要"只提示一次"需产品决策。
3. **`?onboarding=1` 深链钩子**：只用于截图/ui-check 强制打开（replay）；不能绕过条款（同意按钮仍需滚到底，
   `completeOnboarding` 有条款守卫）。M8 若要收紧，可只在 `import.meta.env.DEV` 或测试 profile 下生效。
4. **包体**：主 chunk 713.48 → 726.98 kB（+13.5 kB，引导 6 个模块 + 自检 API 复用）。已列入
   `docs/OPTIMIZATION-GOALS.md` 的代码分割项；M8 可把引导切成 `React.lazy`（首屏不需要，只有首次/重看才载入）。
5. **截图背景为空态内容**：浏览器预览的实例/系统数据来自 `dev-browser` mock（`C:\Users\demo\...`、32 GB 内存、
   Java 21），真实 Core 下会显示本机值；截图不伪造真实用户数据。
6. **M7 改动不冲突**：引导只在 `App.tsx` 一处挂载（204 行）；M7 的 Logo 连点彩蛋 / About.tsx 许可声明可独立加，
   重新查看入口若要从 About 页也进，直接复用 `openOnboarding()`（已从 `ui/src/onboarding` 导出）。
7. **ui-check 冷启动竞态**：新增 `waitForPageTarget()` 轮询修复 headless 首次连接偶发拿不到 page target；
   若 M8 遇到同款 `undefined.webSocketDebuggerUrl`，先检查是否有残留 headless 浏览器占着 `SHOT_PORT`。
