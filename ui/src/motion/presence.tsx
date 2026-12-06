import { useEffect, useState } from "react";
import { allowsLargeMotion, exitDurationMs, motionLevel } from "./settings";

/**
 * 浮层「退出态」与成功/失败反馈入场（M6a）
 * ---------------------------------------------------------------------------
 * 现状：抽屉/对话框由 `ui.tsx` 的 DialogProvider 与页面内的 `drawerOpen &&` 直接
 * 控制，关闭时 React 立即卸载 DOM——CSS 里 `--ds-dur-exit` 根本没有机会播放。
 *
 * 不越界改页面/弹窗组件的前提下，这里用一层**全局 presence 驱动**补上退出态：
 *   · MutationObserver 监听 body 子树里被移除的 `.dialog-overlay` / `.drawer-overlay`
 *     / `.drawer`；
 *   · 把这些节点挂回 body（节点是真实的、状态/滚动位置都在），先强制记录"退出前"
 *     样式，再切到退出类，跑 100ms opacity + scale(.98) 过渡；
 *   · 过渡结束后移除节点。节点带 `inert`/`pointer-events:none`，不会挡住下一次操作。
 *
 * 这是「旧浮层零改动 + 统一退出态」的过渡方案：M6b/M8 之后若把浮层重写成
 * 带 presence 的 React 组件，可以用 `usePresence()` 直接替换本层，视觉不变。
 *
 * 顺带承担 §6.7 允许清单第 6 条：成功/失败提示（banner / error / snackbar）出现时
 * 200ms 图标弹入 + 淡入（不用 toast 盖结论）。
 *
 * 动效 = 关闭 / 系统 reduce：不挂节点、不做动画（CSS 时长也已归零，双保险）。
 */

const EXIT_SELECTOR = ".dialog-overlay, .drawer-overlay, .drawer";
const ENTER_SELECTOR = ".banner, .snackbar, .ds-error";
/** 过渡结束后的回收余量：小于 ui-check「关闭后 200ms 不得残留」的判定窗口 */
const EXIT_CLEANUP_GRACE_MS = 50;
const ENTER_CLEANUP_MS = 400;

function nodesOf(records: MutationRecord[], key: "addedNodes" | "removedNodes"): HTMLElement[] {
  const out = new Set<HTMLElement>();
  for (const record of records) {
    for (const node of record[key]) {
      if (node.nodeType !== Node.ELEMENT_NODE) continue;
      const element = node as HTMLElement;
      if (element.matches(EXIT_SELECTOR)) out.add(element);
      // 整棵子树被移除/插入时（例如切页），也要找到浮层与提示条本身
      for (const descendant of element.querySelectorAll(EXIT_SELECTOR)) out.add(descendant as HTMLElement);
    }
  }
  return [...out];
}

/** 对齐节点自身尺寸：阅读一次布局，避免两次样式计算之间被合并。 */
function flushLayout(node: HTMLElement): void {
  void node.getBoundingClientRect();
}

function playExit(node: HTMLElement): void {
  // React 已经把它从文档里摘掉了；同一批里重复出现（overlay + 抽屉子树）只处理一次。
  if (node.dataset.exitGhost === "true") return;
  const duration = exitDurationMs();
  if (duration <= 0) return;

  node.dataset.exitGhost = "true";
  node.setAttribute("aria-hidden", "true");
  node.setAttribute("inert", "");
  node.classList.add("ds-exit-before");

  // 挂回 body：保持真实节点（缓存/滚动位置/内容都还在），只是脱离 React 管理。
  document.body.appendChild(node);
  flushLayout(node);

  // 同步切换到退出态：下一步样式计算从"不透明、无位移"过渡到"透明、scale(.98)"。
  node.classList.remove("ds-exit-before");
  node.classList.add("ds-exit-run");

  window.setTimeout(() => {
    node.remove();
  }, duration + EXIT_CLEANUP_GRACE_MS);
}

function playEnter(node: HTMLElement): void {
  if (node.dataset.motionEnter !== undefined) return;
  node.dataset.motionEnter = "pending";
  node.classList.add("ds-enter-before");
  requestAnimationFrame(() => {
    if (!node.isConnected) return;
    node.classList.remove("ds-enter-before");
    node.classList.add("ds-enter-run");
    node.dataset.motionEnter = "done";
    window.setTimeout(() => node.classList.remove("ds-enter-run"), ENTER_CLEANUP_MS);
  });
}

/**
 * 全局动效层：挂在 App 根部（`<MotionPresenceLayer />`）。
 * 不渲染任何可见 DOM，只驱动旧组件的退出/入场状态。
 */
export function MotionPresenceLayer(): null {
  useEffect(() => {
    const observer = new MutationObserver((records) => {
      const level = motionLevel();
      // 退出态是"大幅动效"：精简/关闭/reduce 都不播放（立即消失，与旧行为一致）。
      if (allowsLargeMotion(level)) {
        for (const node of nodesOf(records, "removedNodes")) playExit(node);
      }
      // 成功/失败反馈是小幅反馈：full / reduced 都保留（时长走 CSS 令牌）。
      if (level !== "off") {
        const added = new Set<HTMLElement>();
        for (const record of records) {
          for (const node of record.addedNodes) {
            if (node.nodeType !== Node.ELEMENT_NODE) continue;
            const element = node as HTMLElement;
            if (element.matches(ENTER_SELECTOR)) added.add(element);
            for (const descendant of element.querySelectorAll(ENTER_SELECTOR)) {
              added.add(descendant as HTMLElement);
            }
          }
        }
        for (const node of added) playEnter(node);
      }
    });
    observer.observe(document.body, { childList: true, subtree: true });
    return () => observer.disconnect();
  }, []);
  return null;
}

/**
 * React 浮层的 presence 钩子（供后续重写浮层时使用，行为与全局层一致）：
 *
 * ```tsx
 * const { mounted, exiting } = usePresence(open);
 * if (!mounted) return null;
 * return <div className={`drawer${exiting ? " is-exiting" : ""}`}>…</div>;
 * ```
 */
export function usePresence(
  open: boolean,
  duration?: number,
): { mounted: boolean; exiting: boolean } {
  const [mounted, setMounted] = useState(open);
  const [exiting, setExiting] = useState(false);

  useEffect(() => {
    if (open) {
      setMounted(true);
      setExiting(false);
      return;
    }
    if (!mounted) return;
    const wait = allowsLargeMotion() ? Math.max(0, duration ?? exitDurationMs()) : 0;
    setExiting(true);
    const timer = window.setTimeout(() => {
      setExiting(false);
      setMounted(false);
    }, wait);
    return () => window.clearTimeout(timer);
  }, [open, duration, mounted]);

  return { mounted, exiting };
}
