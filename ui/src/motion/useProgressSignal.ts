import { useEffect, useState } from "react";

/**
 * 安装/下载进度的信号源（M6a 接线用）
 * ---------------------------------------------------------------------------
 * 安装进度目前是页面局部状态（InstallGame / InstallDialog / JavaSettings 各自
 * `useState`），没有进全局 store；而 M6a 的写作用域不允许改页面。为了不把品牌
 * 特效做成"只在某一页出现一次"的死组件，这里用 DOM 侧适配器读统一的进度语言：
 *
 *   所有进度条都渲染成 `.progress > .progress-fill[style="width: N%"]`
 *   （见 ui.tsx 的 ProgressBar 与各页面），观察 width 变化即可得到 level。
 *
 * 观察器只做「离散事件 → 状态」的合并（rAF 合并），不轮询、不常驻计时器；
 * 没有进度条时直接静默。等 M5/M8 把安装进度提到全局 store 后，这个适配器可以
 * 整个删掉，`DendriteSignal` 的 props 不变。
 */

export interface ProgressSignal {
  /** 是否有可见进度条正在推进 */
  active: boolean;
  /** 0..1；未知进度（indeterminate）沿用上一次值 */
  level: number;
}

const FILL_SELECTOR = ".progress-fill";
const LEVEL_EPSILON = 0.002;

function isVisible(element: Element): boolean {
  const rect = element.getBoundingClientRect();
  if (rect.width <= 0 || rect.height <= 0) return false;
  const style = getComputedStyle(element);
  return style.visibility !== "hidden" && style.display !== "none";
}

function readLevel(fill: HTMLElement): number {
  const inline = fill.style.width.match(/^([\d.]+)%$/);
  if (inline) return Math.max(0, Math.min(1, parseFloat(inline[1]) / 100));
  const bar = fill.parentElement;
  const barWidth = bar?.getBoundingClientRect().width ?? 0;
  if (barWidth <= 0) return 0;
  return Math.max(0, Math.min(1, fill.getBoundingClientRect().width / barWidth));
}

function findProgress(): { active: boolean; level: number } {
  const fills = [...document.querySelectorAll<HTMLElement>(FILL_SELECTOR)].filter(isVisible);
  if (fills.length === 0) return { active: false, level: 0 };
  // 取"最靠上"的一条作为主进度（安装页只有一条；抽屉里可能同时有 Java 安装进度）
  let primary = fills[0];
  let top = primary.getBoundingClientRect().top;
  for (const fill of fills.slice(1)) {
    const candidate = fill.getBoundingClientRect().top;
    if (candidate < top) {
      top = candidate;
      primary = fill;
    }
  }
  const indeterminate = Boolean(primary.closest(".progress.indeterminate"));
  // indeterminate 时没有可读的比例：保持 active，但不要把 level 打回 0
  return { active: true, level: indeterminate ? Number.NaN : readLevel(primary) };
}

/** 订阅全站进度条，返回给 `<DendriteSignal active level>` 消费。 */
export function useProgressSignal(): ProgressSignal {
  const [signal, setSignal] = useState<ProgressSignal>({ active: false, level: 0 });

  useEffect(() => {
    let frame = 0;

    const evaluate = () => {
      frame = 0;
      const next = findProgress();
      setSignal((current) => {
        if (!next.active) {
          return current.active ? { active: false, level: current.level } : current;
        }
        if (Number.isNaN(next.level)) {
          return current.active ? current : { active: true, level: current.level };
        }
        if (current.active && Math.abs(current.level - next.level) < LEVEL_EPSILON) return current;
        return { active: true, level: next.level };
      });
    };

    const schedule = () => {
      if (frame !== 0) return;
      frame = requestAnimationFrame(evaluate);
    };

    const observer = new MutationObserver(schedule);
    observer.observe(document.body, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ["style", "class", "hidden"],
    });
    schedule();

    return () => {
      observer.disconnect();
      if (frame !== 0) cancelAnimationFrame(frame);
    };
  }, []);

  return signal;
}
