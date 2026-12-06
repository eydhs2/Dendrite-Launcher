import { useSyncExternalStore } from "react";

/**
 * 动效运行时设置（M6a）
 * ---------------------------------------------------------------------------
 * 动效的事实来源有三个，优先级从高到低：
 *   1. 系统 `prefers-reduced-motion: reduce` —— 任何用户设置都不能覆盖它；
 *   2. 性能模式（M5 写 `data-performance="true"`）—— 关掉一切动画；
 *   3. 用户档位 `data-motion-level`（M5 的「动效：完整/精简/关闭」）。
 *
 * M5（个性化）负责把设置写到 `<html>` 的 dataset 上；本模块**只读**这些契约，
 * 不持有任何设置状态。若 dataset 尚未写入（例如旧版本/浏览器预览），回退到
 * CSS 令牌 `--ds-motion`（tokens.css：0 = 全部归零）判断。
 *
 * 约定（与 M5 对齐）：
 *   html[data-motion-level="full" | "reduced" | "off"]
 *   html[data-brand-effect="none" | "dendrite"]
 *   html[data-performance="true" | "false"]
 *
 * 「完整/精简/关闭」的落地方式：
 *   full    —— §6.7 允许清单里的全部动效；
 *   reduced —— CSS 过渡降时长（M5 把 base/slow 覆盖成 150ms）；
 *              页面切换、抽屉/对话框退出这类"大幅动效"由本模块做减法（不播放）；
 *   off     —— 全部不做（JS 侧不启动 rAF/退出态，CSS 侧时长由 --ds-motion=0 归零）。
 */

export type MotionLevel = "full" | "reduced" | "off";

const MOTION_LEVEL_ATTR = "data-motion-level";
const BRAND_EFFECT_ATTR = "data-brand-effect";
const PERFORMANCE_ATTR = "data-performance";
const APPEARANCE_STORAGE_KEY = "dendrite.appearance.v4";
/** 旧版本落盘键：v4 还没写、只有历史数据时仍要能读出品牌特效开关。 */
const LEGACY_APPEARANCE_STORAGE_KEYS = [
  "dendrite.appearance.v3",
  "dendrite.appearance.v2",
  "dendrite.appearance.v1",
];
const REDUCED_MOTION_QUERY = "(prefers-reduced-motion: reduce)";

// ---------------------------------------------------------------------------
//  订阅：dataset / 内联 style（--ds-motion 由 theme.tsx 写在 html 上）
//  与系统媒体查询变化都会触发重新求值。
// ---------------------------------------------------------------------------

const listeners = new Set<() => void>();
let observer: MutationObserver | null = null;
let media: MediaQueryList | null = null;

function emit(): void {
  for (const listener of listeners) listener();
}

function startWatching(): void {
  observer = new MutationObserver(emit);
  observer.observe(document.documentElement, {
    attributes: true,
    // style：theme.tsx 的个性化覆盖轴（--ds-motion 等）就写在 html 的内联样式里
    attributeFilter: ["style", MOTION_LEVEL_ATTR, BRAND_EFFECT_ATTR, PERFORMANCE_ATTR],
  });
  media = window.matchMedia?.(REDUCED_MOTION_QUERY) ?? null;
  media?.addEventListener("change", emit);
}

function stopWatching(): void {
  observer?.disconnect();
  observer = null;
  media?.removeEventListener("change", emit);
  media = null;
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  if (listeners.size === 1) startWatching();
  return () => {
    listeners.delete(listener);
    if (listeners.size === 0) stopWatching();
  };
}

// ---------------------------------------------------------------------------
//  读取
// ---------------------------------------------------------------------------

function prefersReducedMotion(): boolean {
  return typeof window !== "undefined" && (window.matchMedia?.(REDUCED_MOTION_QUERY).matches ?? false);
}

/** 当前动效档位（同步读取，供事件回调与渲染共用）。 */
export function motionLevel(): MotionLevel {
  if (typeof window === "undefined" || typeof document === "undefined") return "full";
  // 系统「减少动态效果」最高优先级：用户设置不能覆盖。
  if (prefersReducedMotion()) return "off";
  const root = document.documentElement;
  if (root.getAttribute(PERFORMANCE_ATTR) === "true") return "off";
  const declared = root.getAttribute(MOTION_LEVEL_ATTR);
  if (declared === "full" || declared === "reduced" || declared === "off") return declared;
  // 回退：旧版本没有 dataset 时只看 CSS 令牌（0 表示全部归零）。
  const token = getComputedStyle(root).getPropertyValue("--ds-motion").trim();
  if (token === "0" || token === "0s") return "off";
  return "full";
}

/** 是否允许「大幅动效」（页面切换、抽屉/对话框退出、Canvas 脉冲）。 */
export function allowsLargeMotion(level: MotionLevel = motionLevel()): boolean {
  return level === "full";
}

/** 品牌特效「树突信号」开关（缺省开启；M5 写 dataset 后即时生效）。 */
export function brandEffectEnabled(): boolean {
  if (typeof document === "undefined") return false;
  const root = document.documentElement;
  const declared = root.getAttribute(BRAND_EFFECT_ATTR);
  if (declared === "none") return false;
  if (declared === "dendrite") return true;
  // 回退：M5 尚未写 dataset 时，从落盘的外观设置里读字段（默认开）。
  try {
    for (const key of [APPEARANCE_STORAGE_KEY, ...LEGACY_APPEARANCE_STORAGE_KEYS]) {
      const raw = localStorage.getItem(key);
      if (!raw) continue;
      const parsed = JSON.parse(raw) as { brandEffect?: unknown };
      if (parsed.brandEffect === "none") return false;
      if (parsed.brandEffect === "dendrite") return true;
    }
  } catch {
    // 隐私模式 / 损坏数据：按默认开处理
  }
  return true;
}

// ---------------------------------------------------------------------------
//  时长读取（退出态/动画的 JS 侧调度需要真实毫秒数）
// ---------------------------------------------------------------------------

/** CSS 时间值（`0.1s` / `100ms` / `calc()` 的结果）→ 毫秒。 */
export function timeToMs(value: string): number {
  const text = (value || "").trim();
  if (!text) return 0;
  if (text.endsWith("ms")) return parseFloat(text) || 0;
  if (text.endsWith("s")) return (parseFloat(text) || 0) * 1000;
  return parseFloat(text) || 0;
}

function readDurationToken(name: string): number {
  if (typeof window === "undefined" || typeof document === "undefined") return 0;
  // 注意：直接读 html 的自定义属性只能拿到 token 流（例如 `calc(.1s * 1)`），
  // 这里用一个隐藏探针元素让浏览器真正把 calc 求值成 `0.1s`。
  const probe = document.createElement("span");
  probe.style.cssText =
    "position:absolute;left:-9999px;top:0;visibility:hidden;pointer-events:none;" +
    `transition-duration:var(${name})`;
  document.body.appendChild(probe);
  const value = getComputedStyle(probe).transitionDuration.split(",")[0] ?? "";
  probe.remove();
  return timeToMs(value);
}

/** `--ds-dur-exit`（100ms）：抽屉/对话框退出时长。动效关闭时为 0。 */
export function exitDurationMs(): number {
  return readDurationToken("--ds-dur-exit");
}

/** `--ds-dur-base`（200ms）：页面切换/反馈入场时长。 */
export function baseDurationMs(): number {
  return readDurationToken("--ds-dur-base");
}

// ---------------------------------------------------------------------------
//  React 绑定
// ---------------------------------------------------------------------------

let cachedLevel: MotionLevel = "full";

function levelSnapshot(): MotionLevel {
  const next = motionLevel();
  if (next !== cachedLevel) cachedLevel = next;
  return cachedLevel;
}

function brandSnapshot(): boolean {
  return brandEffectEnabled();
}

/** 当前动效档位的响应式值；`full` 以外不播放大幅动效。 */
export function useMotionLevel(): MotionLevel {
  return useSyncExternalStore(subscribe, levelSnapshot, () => "full" as MotionLevel);
}

/** 「品牌特效：树突信号」是否开启（响应设置变化）。 */
export function useBrandEffectEnabled(): boolean {
  return useSyncExternalStore(subscribe, brandSnapshot, () => true);
}
