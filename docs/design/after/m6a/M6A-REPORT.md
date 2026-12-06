# M6a · 交互动效统一 + 品牌「树突信号」— 交付报告

> Project: Refined Matrix · M6a（REFINED-MATRIX §6.7 / §6.8）
> 写作用域：`ui/src/motion/**`（新建）、`ui/src/styles/components.css`（仅 M6a 动效段）、`ui/src/App.tsx`（页面切换钩子 + 标题栏信号 + 全局动效层）、`docs/design/after/m6a/**`。
> 未改：`tokens.css`、`pages-*.css`、`ui/src/pages/**`、`ui/src/i18n/**`、`scripts/ui-check.mjs`、`core/**`、`ui/src-tauri/**`。
> 与 M5 的契约（已对齐并落地在 theme.tsx）：`html[data-motion-level="full|reduced|off"]`、`html[data-brand-effect="none|dendrite"]`、`html[data-performance="true|false"]`。

---

## 1. 交互动效接入点与时长（§6.7 允许清单逐条落地）

| # | 允许清单条目 | 接入点 | 实现 | 时长 / 曲线 |
| - | --- | --- | --- | --- |
| 1 | 一级页面切换 | `App.tsx` → `<PageTransition key={page}>` 包住 `ActivePage` | 新页面首帧 `opacity:0; translateY(6px)`，`useLayoutEffect` 强制一次样式计算后同一帧切终态 → 触发 transition；`components.css .ds-page-stage` | **200ms**（`--ds-dur-base`）+ `--ds-ease-enter`；全站唯一整体动画 |
| 2 | 抽屉/对话框进入 | `.dialog` / `.drawer`（既有规则由 M1 定为 250ms） | 进入曲线改为 **scale(.98)→1 + 淡入**（原来 dialog 是 translateY(4px)、drawer 是 translateX(4px)）；`transform-origin`：dialog 居中 / drawer 右侧 | **250ms**（`--ds-dur-slow`）+ `--ds-ease-enter` |
| 2b | 抽屉/对话框退出 | `MotionPresenceLayer`（挂在 `App.tsx` 根部） | MutationObserver 捕获被 React 移除的 `.drawer-overlay` / `.drawer` / `.dialog-overlay`，把真实节点挂回 body，先定格（`ds-exit-before`）再切 `ds-exit-run`：100ms opacity + scale(.98)；节点 `inert` + `pointer-events:none`，结束后移除 | **100ms**（`--ds-dur-exit`）+ `--ds-ease-exit` |
| 3 | 列表行 hover | 既有 `.list-row.clickable` / 页面行（`.home-inst-row`、`.instance-card`、`.version-row`、`.content-card` 等均已有 transition） | 只换 background，不位移；M6a 复核全站行 hover 过渡时长均 ∈ 令牌集合 | **150ms**（`--ds-dur-fast`）+ `--ds-ease-standard` |
| 4 | 按钮按压 | `.btn`、`.icon-btn`、`.chip-action`、`.segment` | 按压 `transform: scale(.98)`（原 `.btn` 是 translateY(1px)），按下过渡 100ms、释放回落 150ms | **100ms 按下 / 150ms 释放** |
| 5 | 加载 | 既有 skeleton 1.2s、未知进度 1.2s、spinner 0.8s | 时长乘 `var(--ds-motion)`（用户关动效 → 0s）；「动效=关闭 / 性能模式」时 `animation: none !important` 摘掉 animation-name | 1.2s / 0.8s（功能例外，白名单） |
| 6 | 成功/失败反馈 | `MotionPresenceLayer` 的入场驱动：新增 `.banner`（success/error/warning）、`.ds-error`、`.snackbar` | 200ms 淡入 + 2px 上浮；`.banner > svg` / `.ds-error-head > svg` 额外 200ms scale(.8→1) 弹入（"图标弹入 + 颜色过渡"），不用 toast 盖结论 | **200ms**（`--ds-dur-base`）+ `--ds-ease-enter` |
| 7 | 品牌「树突信号」 | `TitleBar` → `<DendriteSignal active level enabled>` | Canvas 光带沿分支走一道，详见 §3 | **≤700ms**（预算 800ms），静置后 rAF 停止 |

**删除/禁止项核对**：全站源码 `animation:` 只剩 7 条（`overlay-in` / `dialog-in` / `drawer-in` / `skeleton-pulse` / `progress-slide` / `spin`；以及 M6a 未新增 keyframes）。没有 stagger、没有装饰性无限循环、没有 >300ms 的等待动画；`animation-delay` / `transition-delay` 全站为 0（见 §6 断言片段）。所有新动效只动 transform / opacity（+ 既有组件的颜色过渡）。

---

## 2. presence / 退出态实现（为什么不是直接改页面）

**问题**：抽层的关闭是 `drawerOpen &&` / DialogProvider 直接卸载——`--ds-dur-exit` 定义了也永远没机会播放；而 M6a 的写作用域不允许改 `ui/src/pages/**`。

**方案**（`ui/src/motion/presence.tsx`）：

```
关闭 → React 移除节点 → MutationObserver（microtask，早于下一帧绘制）
     → playExit(node)：
        node.classList.add("ds-exit-before")   // 定格真实节点 + 关掉进入动画（animation:none）
        body.appendChild(node)                 // 节点还是原来那个：内容/滚动位置/尺寸全在
        node.getBoundingClientRect()           // 强制样式计算，记录"退出前"状态
        移除 before / 加 ds-exit-run           // 100ms opacity + scale(.98) transition 起跑
        150ms 后 node.remove()                 // 100ms 过渡 + 50ms 余量，早于 ui-check 的 200ms 静默窗口
```

- 定向样式在 `components.css` 的 M6a 段：`.ds-exit-before` 把 `animation` / `transition` 全部 `!important` 关掉（否则 `dialog-in` 的 `animation-fill-mode: both` 会覆盖退出终态），`.ds-exit-run` 再打开 100ms 过渡。
- 可访问性/输入：退出节点 `aria-hidden="true"` + `inert` + `pointer-events:none`，不会抢焦点、不会挡住用户 100ms 内的下一次点击。
- 动效档位：只有 `motionLevel === "full"` 才播退出态；`reduced` / `off` / 系统 reduce 直接卸载（与旧行为一致），不产生额外 DOM。
- 回归保护：ui-check 里「关闭按钮没有关闭对话框」「知道了后弹窗关闭」「抽屉关闭」等既有断言都在关闭后 `sleep(200)`，150ms 回收窗口满足。
- 给后续重写的钩子：同文件导出 `usePresence(open)`（React 浮层用），M6b/M8 重写浮层时可直接替换全局驱动，视觉不变。

**实拍证据**（`05-drawer-exit-frozen.png`，用 CDP 把过渡定格在 ~54ms）：

| 采样 | 值 |
| --- | --- |
| 退出态节点 | 2 个（`.drawer` + `.drawer-overlay`，均带 `data-exit-ghost="true"`） |
| class | `drawer ds-exit-run` / `drawer-overlay ds-exit-run` |
| transition-duration | `0.1s, 0.1s ×2` / 遮罩 `0.1s` |
| 定格瞬间 | 面板 `opacity 0.81`、`scale 0.9962`；遮罩 `opacity 0.81` |
| inert | `true`；`pointer-events: none` |
| 240ms 后 | 退出态节点 0 个（已回收） |

---

## 3. 品牌「树突信号」`<DendriteSignal active level enabled />`

### 实现（`ui/src/motion/DendriteSignal.tsx` + Canvas）

- 静帧：一根主干 + 三条分支 + 两根短枝（72×20 CSS px，DPR 缩放），强调色取 `getComputedStyle(canvas).color`（= `--ds-accent`，跟随主题色/深浅色，用蓝色信号而非品牌绿——品牌绿仍只属于 Logo）。
- 脉冲：`active` 上升/下降沿、`level` 从无到有、`level` 到 100% 各触发一次光带；沿一条分支走 0.42 头亮尾暗的渐变尾迹 + 头部辉光点，`smoothstep` 缓动，**700ms** 结束（预算 ≤800ms）。
- 进度：`level` 0..1 时沿中支按比例点亮（安装进度），只重绘静帧，不启动 rAF。
- **静置 0 CPU**：没有常驻 rAF / 定时器；脉冲结束立即取消 rAF 并收束到静帧。实测静置 1.2s 内应用主动 `requestAnimationFrame` 次数 = **0**。
- 后台标签页：rAF 本身会被浏览器暂停；`visibilitychange` 时直接收束到终帧，回到前台不会补播。
- 只改 Canvas 像素，DOM 尺寸/位置不变 → 不触发页面 reflow；不抢 `aria`（容器 `aria-hidden="true"`）。

### 开关与接线

| 维度 | 来源 | 行为 |
| --- | --- | --- |
| 品牌特效开关 | M5 `html[data-brand-effect]`（缺省 `dendrite`=开；`none` 时**整个 canvas 不渲染**） | 即时响应（dataset MutationObserver） |
| 动效档位 | M5 `html[data-motion-level]` + 系统 `prefers-reduced-motion` + `html[data-performance]` | `full` 才脉冲；`reduced/off` 只画静帧 + 进度点亮 |
| Core 连接状态 | `App.tsx TitleBar` 读 `useStore()`：`core?.running` / `coreError` | 连接建立/断开各走一道光带（`active` 沿） |
| 安装进度 | `ui/src/motion/useProgressSignal.ts`：全站 `.progress-fill` 的 DOM 适配器（安装页 / 安装对话框 / Java 安装抽屉统一走 `ui.tsx ProgressBar`） | 进度变化 → `level` 点亮分支；开始与 100% 各闪一道；安装结束回到静帧 |

> 为什么安装进度是 DOM 适配器：安装进度目前是 `InstallGame` / `InstallDialog` / `JavaSettings` 的页面局部 state（没有全局 store），而 M6a 不能改页面。适配器只做「离散 DOM 变化 → 状态合并（rAF 合并）」，无轮询；等 M8/M9 把安装进度提到全局 store 后，删掉 `useProgressSignal`、把 `level` 直接传进 `DendriteSignal` 即可，组件 props 不变。

### 证据

- `08/09/10-signal-pulse-*.png`：标题栏信号的 3× 特写（光带在主干→分支行进，头部辉光）。
- `11-signal-resting.png`：静置 + 进度点亮的静帧。
- `01/02/03-page-transition-*.png`：切页中/终态；`04/05/06-drawer-*.png`：抽屉打开/退出定格/已关闭。
- `m6a-metrics.json`：全部时序/帧率/开关采样原始数据。

---

## 4. `prefers-reduced-motion` 与「动效=关闭/精简/性能模式」

| 输入 | CSS 层 | JS 层（本任务） |
| --- | --- | --- |
| 系统 `prefers-reduced-motion: reduce` | `tokens.css` 把 `--ds-motion:0`（!important）+ `base.css` 全站 `transition/animation-duration: 0s` | `motionLevel()` 直接判 off：页面切换不走动画分支、退出态不挂节点、树突信号不脉冲 |
| 用户「动效=关闭」 | M5 写 `--ds-motion:0`，全部 calc 时长归零；功能性循环（skeleton/progress/spinner）本任务额外 `animation:none !important` | 同上（`data-motion-level="off"`） |
| 用户「动效=精简」 | M5 把 `--ds-dur-base/slow` 覆盖为 150ms（仍在 ui-check 允许集合） | 大幅动效做减法：页面切换直接终态、抽屉退出不播；保留 150ms 颜色/反馈过渡与树突信号（小面积、短时长、有信息量） |
| 性能模式 | M5 写 `data-performance="true"` + `--ds-motion:0` | `motionLevel()` 返回 off；另加 CSS `animation:none` 摘掉功能循环 |
| 后台标签页 | — | `visibilitychange` 收束树突信号脉冲；rAF 天然暂停 |

**实测（CDP `Emulation.setEmulatedMedia reduce`）**：`--ds-motion: 0`、页面切换 `transition-duration: 0s`、`data-page-stage="static"`、注入进度变化后信号 `data-signal-state="idle"`、静置 rAF 计数 0。

---

## 5. 性能数据（headless Edge `--disable-gpu`，1080×700，rAF 帧间隔采样）

> 采样方法：页面内自建持续 `requestAnimationFrame` 循环，记录真实合成帧间隔；`--disable-gpu` 软件渲染下仍稳定 60Hz。

| 场景 | 平均 FPS | p95 帧时间 | 最差帧 | >20ms 长帧 |
| --- | --- | --- | --- | --- |
| 静置（主页 1.2s） | **60.33** | 16.8ms | 16.8ms | 0 |
| 树突信号脉冲期间（800ms） | **60.64** | 16.7ms | 16.8ms | 0 |
| 连续切页压力（2.2s 内 9 次切页 + 页面重挂 + 页面切换动画） | **60.07** | 16.8ms | 16.8ms | 0 |
| reduce-motion 下（900ms） | 60.48 | 16.7ms | 16.8ms | 0 |
| 静置 1.2s 内应用主动 rAF 次数（树突信号） | **0**（`data-signal-state="idle"`） | — | — | — |

---

## 6. 可直接合并的断言片段（给 M8）

> M6a 按要求**没有改** `scripts/ui-check.mjs`（M5 同时在改它）。以下片段已在真实 `ui/dist` + CDP 上逐条跑通（4/4 PASS），可直接粘贴。
> 每个片段以 `return {...}` 结尾，`session.evaluate` 会自动包 `(async () => { ... })()`；`DS_HELPERS` 只在用到 `visible()/px()` 时需要，这四段都**不依赖**它。

### 6.1 加进 `CASES` 的接线位置

```js
// 主页（现有 15 条检查之后追加 2 条）
{ label: "动效纪律（无无限循环/无 stagger）", script: MOTION_DISCIPLINE_CHECK },
{ label: "页面切换 200ms/6px", script: PAGE_TRANSITION_CHECK },

// 实例页（追加 1 条；放在「实例抽屉」之后）
{ label: "presence 退出态", script: EXIT_PRESENCE_CHECK },

// main() 的动效段：现有 REDUCED_MOTION_CHECK 之后追加 1 条（此时 media 仍是 reduce）
await runCheck(session, "reduce 下无大幅动效", REDUCED_MOTION_SIGNAL_CHECK);
```

### 6.2 `MOTION_DISCIPLINE_CHECK`

```js
/**
 * 动效纪律（M6a）：无限循环动画白名单 + 禁止 stagger（animation/transition delay 必须 0）。
 * 白名单 = 功能态：骨架脉冲 / 未知进度 / 小 spinner。
 */
const MOTION_DISCIPLINE_CHECK = `
  const problems = [];
  const allowedLoopAnimations = new Set(['skeleton-pulse', 'progress-slide', 'spin']);
  for (const el of document.querySelectorAll('*')) {
    const style = getComputedStyle(el);
    if (style.animationName && style.animationName !== 'none') {
      const loops = style.animationIterationCount.split(',').map((value) => value.trim());
      if (loops.includes('infinite') && !allowedLoopAnimations.has(style.animationName)) {
        problems.push('未登记的无限循环动画：' + style.animationName + '（'
          + el.tagName.toLowerCase() + '.' + String(el.className).slice(0, 30) + '）');
      }
      if (style.animationDelay !== '0s') {
        problems.push('动画有延迟（stagger 禁止）：' + style.animationName + ' ' + style.animationDelay);
      }
    }
    const delays = style.transitionDelay.split(',').map((value) => value.trim());
    if (style.transitionDuration !== '0s' && delays.some((value) => value !== '0s')) {
      problems.push('过渡有延迟（stagger 禁止）：' + style.transitionDelay);
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '无未登记无限循环、无动画/过渡延迟（stagger 禁止）；骨架/未知进度/spinner 是白名单功能循环',
  };
`;
```

### 6.3 `PAGE_TRANSITION_CHECK`

```js
/**
 * 一级页面切换（REFINED-MATRIX §6.7 第 1 条）：起始 opacity 0 + translateY(6px)，
 * 200ms 两条过渡（curveDecelerateMax），结束回终态；容器全站唯一。
 */
const PAGE_TRANSITION_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const navs = [...document.querySelectorAll('.nav-item')];
  if (navs.length < 2) return { ok: false, detail: '一级导航不足 2 项，无法验证页面切换' };
  if (document.querySelectorAll('.ds-page-stage').length !== 1) {
    problems.push('页面切换容器不唯一：' + document.querySelectorAll('.ds-page-stage').length);
  }
  navs[1].click();
  // React 的提交发生在 click 之后的微任务：等一个宏任务再取新页面的容器与过渡
  await new Promise((resolve) => setTimeout(resolve, 0));
  const stage = document.querySelector('.ds-page-stage');
  if (!stage) return { ok: false, detail: '切页后没有 .ds-page-stage' };
  const animations = document.getAnimations().filter((animation) => animation.effect?.target === stage);
  animations.forEach((animation) => animation.pause());
  const start = getComputedStyle(stage);
  const startOpacity = Number(start.opacity);
  const matrix = start.transform === 'none' ? null : new DOMMatrixReadOnly(start.transform);
  const startTranslate = matrix ? matrix.m42 : 0;
  if (startOpacity > 0.05) problems.push('切页起始 opacity 不是 0：' + startOpacity);
  if (Math.abs(startTranslate - 6) > 0.5) problems.push('切页起始位移不是 6px：' + startTranslate.toFixed(2) + 'px');
  if (animations.length !== 2) problems.push('切页过渡不是 opacity + transform 两条：' + animations.length);
  for (const animation of animations) {
    const timing = animation.effect.getTiming();
    if (Math.round(Number(timing.duration)) !== 200) problems.push('切页时长不是 200ms：' + timing.duration);
    const easing = String(timing.easing).replace(/\\s+/g, '');
    if (easing !== 'cubic-bezier(0.1,0.9,0.2,1)') problems.push('切页曲线不是 curveDecelerateMax：' + timing.easing);
  }
  animations.forEach((animation) => animation.play());
  await sleep(320);
  const settled = getComputedStyle(stage);
  if (Number(settled.opacity) !== 1) problems.push('切页结束后 opacity 不是 1：' + settled.opacity);
  if (settled.transform !== 'none') problems.push('切页结束后仍有位移：' + settled.transform);
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || ('页面切换：起始 opacity 0 + 6px 上移，200ms ' + animations.length + ' 条过渡（curveDecelerateMax），结束回终态'),
  };
`;
```

### 6.4 `EXIT_PRESENCE_CHECK`

```js
/**
 * 抽屉退出态（M6a）：关闭后 100ms 内必须存在 `[data-exit-ghost]` 节点（真实组件
 * 卸载前的定格 + 退出过渡），带 inert / pointer-events:none，≤240ms 回收。
 * 防止回归："--ds-dur-exit 定义了但组件立即卸载、退出动画永远不播"。
 */
const EXIT_PRESENCE_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const head = document.querySelector('.instance-card-head');
  if (!head) return { ok: false, detail: '实例页没有实例行，无法验证抽屉退出态' };
  head.click();
  await sleep(500);
  const drawer = document.querySelector('.drawer');
  if (!drawer) return { ok: false, detail: '点击实例行后没有打开抽屉' };
  const close = drawer.querySelector('.drawer-head .icon-btn');
  if (!close) return { ok: false, detail: '抽屉没有关闭按钮' };
  close.click();
  await sleep(40);
  const ghosts = [...document.querySelectorAll('[data-exit-ghost="true"]')];
  if (ghosts.length === 0) problems.push('关闭后没有 presence 退出态（DOM 被立即卸载，--ds-dur-exit 没机会播放）');
  const panel = document.querySelector('.drawer[data-exit-ghost="true"]');
  const overlay = document.querySelector('.drawer-overlay[data-exit-ghost="true"]');
  if (!panel) problems.push('缺少抽屉面板的退出态节点');
  else {
    const style = getComputedStyle(panel);
    const durations = style.transitionDuration.split(',').map((value) => value.trim());
    if (!durations.includes('0.1s')) problems.push('抽屉退出时长不是 100ms：' + style.transitionDuration);
    if (Number(style.opacity) >= 1 && style.transform === 'none') problems.push('抽屉退出态没有开始过渡（opacity/transform 都没动）');
    if (!panel.hasAttribute('inert')) problems.push('抽屉退出态缺少 inert（会挡住下一次操作）');
    if (style.pointerEvents !== 'none') problems.push('抽屉退出态仍可点击：' + style.pointerEvents);
  }
  if (overlay && getComputedStyle(overlay).transitionDuration !== '0.1s') {
    problems.push('遮罩退出时长不是 100ms：' + getComputedStyle(overlay).transitionDuration);
  }
  await sleep(240);
  if (document.querySelectorAll('[data-exit-ghost="true"]').length > 0) problems.push('退出态节点 240ms 后没有回收');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || ('退出态成立：抽屉 + 遮罩 2 个节点 + 100ms 过渡 + inert/pointer-events:none，240ms 内回收（采样 ' + ghosts.length + ' 个）'),
  };
`;
```

### 6.5 `REDUCED_MOTION_SIGNAL_CHECK`

```js
/**
 * reduce-motion 下的大幅动效归零（M6a）：页面切换走静态分支（0s）、`--ds-motion=0`、
 * 树突信号不脉冲（进度照常静态点亮，只是不做逐帧动画）。
 * 运行时机：main() 里 `Emulation.setEmulatedMedia({prefers-reduced-motion: reduce})` 之后、恢复媒体之前。
 */
const REDUCED_MOTION_SIGNAL_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const stage = document.querySelector('.ds-page-stage');
  if (!stage) problems.push('缺少 .ds-page-stage');
  else {
    if (stage.dataset.pageStage !== 'static') problems.push('reduce 下页面切换仍走动画分支：' + stage.dataset.pageStage);
    const style = getComputedStyle(stage);
    if (style.transitionDuration !== '0s') problems.push('reduce 下页面切换仍有过渡：' + style.transitionDuration);
  }
  const motionVar = getComputedStyle(document.documentElement).getPropertyValue('--ds-motion').trim();
  if (motionVar !== '0') problems.push('reduce 下 --ds-motion 不是 0：' + motionVar);
  // 注入一条进度条触发进度变化：reduce 下树突信号不得进入 pulsing
  const host = document.createElement('div');
  host.id = 'm6a-reduce-probe';
  host.style.cssText = 'position:fixed;left:0;bottom:0;width:320px;height:8px;opacity:0.02;pointer-events:none;z-index:0';
  host.innerHTML = '<div class="progress"><div class="progress-fill" style="width:10%"></div></div>';
  document.body.appendChild(host);
  await sleep(120);
  host.querySelector('.progress-fill').style.width = '85%';
  await sleep(260);
  const signal = document.querySelector('[data-dendrite-signal]');
  host.remove();
  if (signal && signal.dataset.signalState !== 'idle') problems.push('reduce 下树突信号仍在脉冲：' + signal.dataset.signalState);
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || 'reduce 下页面切换归零（static/0s）、--ds-motion=0、树突信号不脉冲（idle）',
  };
`;
```

### 6.6 可选（如果 M8 想把品牌特效开关也钉住）

```js
// 默认开：标题栏存在树突信号 canvas；把 dataset 置 none 后 canvas 卸载，置回 dendrite 后恢复。
// （设置项本身由 M5 的断言覆盖，这里只保证 M6a 的消费端没坏。）
const SIGNAL_SWITCH_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const mounted = () => Boolean(document.querySelector('[data-dendrite-signal] canvas'));
  if (!mounted()) problems.push('标题栏没有树突信号 canvas（品牌特效默认应开启）');
  const root = document.documentElement;
  const original = root.dataset.brandEffect;
  root.dataset.brandEffect = 'none';
  await sleep(120);
  if (mounted()) problems.push('品牌特效关闭后 canvas 没有卸载');
  root.dataset.brandEffect = 'dendrite';
  await sleep(120);
  if (!mounted()) problems.push('品牌特效重新开启后 canvas 没有恢复');
  if (original) root.dataset.brandEffect = original;
  return { ok: problems.length === 0, detail: problems.join('；') || '品牌特效开关即时生效：none 卸载 canvas / dendrite 恢复' };
`;
```

---

## 7. 验证记录

| 项目 | 结果 |
| --- | --- |
| `cd ui; npx tsc --noEmit` | ✅ 通过（M5 文件落地后复跑） |
| `cd ui; npx vite build` | ✅ 通过 |
| `node scripts/ui-check.mjs`（SHOT_BASE 4205 / SHOT_PORT 9476） | ✅ **132/132 PASS**（M6a 改动 + M5 已合并其个性化断言后的当前树；M6a 单独运行时为 122/122 PASS） |
| M6a 新断言片段预跑（真实 dist + CDP） | ✅ 4/4 PASS（§6.2–6.5） |
| 60fps 证据 | ✅ 见 §5 表（静置/脉冲/连续切页均 ≥60 fps，p95 16.8ms） |
| `impeccable detect` | ✅ `detect --json` 返回 `[]`（0 命中） |

---

## 8. 遗留 / 交接

1. **M8 合并后的最终口径**：当前树 132/132 PASS（M5 断言已在其位；M6a 片段尚未由 M8 并入）。M8 合并本报告 §6 的 4 条片段后应 ≥136 条全 PASS。M6a 片段里的 `[data-exit-ghost]`、`[data-dendrite-signal]`、`data-page-stage` 均为稳定 DOM 契约。
2. **安装进度建议进全局 store**：目前树突信号的进度来自 `useProgressSignal` 的 DOM 适配器（不改页面的权宜）；M8/M9 若把安装进度提到 `LaunchProvider`/`StoreProvider`，删除适配器即可。
3. **M7 复用**：M7 的「启动进度 100% → 分支闪一次（600ms）」不要再写第二套 Canvas——直接复用 `<DendriteSignal active level>`（`active` 上升沿 + `level>=0.999` 各闪一次，已是 700ms）。
4. **DESIGN.md 动效段仍写旧值**（120/160/180、`.2,.7,.3,1`），属 M8 文档同步范围。
5. **`ui/src/ui.tsx` 顶部注释仍写「按下只下沉 1px」**（按钮按压已改 scale(.98)），属 M8 顺手清理；`ui.tsx` 不在 M6a 写作用域。
6. **抽屉/对话框进入曲线**：改成 scale(.98)→1 后，`.dialog` 不再有 4px 下浮；若 M8 认为"对话框仍需轻微位移"，改 `components.css` 的 `dialog-in` 一处即可。
7. **退出态驱动是"全局 DOM 层"方案**：优点是不越界改页面、所有旧浮层统一生效；缺点是被移除节点会先挂回 body 100ms（内容/状态原样，无克隆）。M6b 重写引导/条款浮层时可用 `usePresence()`（同文件导出）走 React 原生 presence，届时可把全局驱动保留给其它旧浮层或整体删除。
