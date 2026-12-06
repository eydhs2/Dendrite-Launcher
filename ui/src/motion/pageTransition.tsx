import { useLayoutEffect, useRef, useState, type ReactNode } from "react";
import { useMotionLevel } from "./settings";

/**
 * 一级页面切换（REFINED-MATRIX §6.7 · 允许清单第 1 条）
 * ---------------------------------------------------------------------------
 * 内容区 200ms opacity + 6px 上移。这是**全站唯一的整体动画**：
 * 页面内部不再有入场、逐项 stagger 或位移。
 *
 * 实现用 CSS transition（不是 keyframes）：ui-check 的 MOTION_CHECK 只封闭
 * `transition-duration` 集合 {0,100,150,200,250}ms 与 Fluent 三曲线，新动画名
 * 会被判为"未登记的动画"。transition 还能在 `--ds-motion: 0` 时天然归零。
 *
 * 时序（不能有"先显示一下再淡入"的闪动）：
 *   1. 外层按页面 key 重挂，首帧渲染就是起始态（opacity 0 / translateY(6px)）；
 *   2. useLayoutEffect 在浏览器绘制前强制一次样式计算，把起始态记录下来；
 *   3. 立刻切到终态类——浏览器把这次变化当作一次 style change，transition 起跑。
 *   （不用双 rAF：那会多出 2 帧"看不见内容"的空窗。）
 *
 * 动效档位不是 full（精简/关闭/系统 reduce）时直接渲染终态，不做位移与淡入。
 */
export function PageTransition({ children }: { children: ReactNode }) {
  const motion = useMotionLevel();
  const stageRef = useRef<HTMLDivElement | null>(null);
  // full 档：首帧以起始态挂载；其它档：首帧即终态（不要一次"无意义位移"）。
  const [entered, setEntered] = useState(motion !== "full");

  useLayoutEffect(() => {
    if (motion !== "full") {
      setEntered(true);
      return;
    }
    const node = stageRef.current;
    if (!node) return;
    // 强制一次样式计算：确保浏览器已记录起始态（opacity 0 / 6px 位移）。
    void node.offsetWidth;
    // 同一帧内切终态：下一次样式计算就是过渡的起点。
    setEntered(true);
  }, [motion]);

  return (
    <div
      ref={stageRef}
      className={`ds-page-stage${entered ? " is-entered" : ""}`}
      data-page-stage={motion === "full" ? "animated" : "static"}
    >
      {children}
    </div>
  );
}
