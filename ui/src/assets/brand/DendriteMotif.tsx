import { useEffect, useState } from "react";
import { useMotionLevel } from "../../motion";

/**
 * 品牌母题：**信号沿分支传递**（REFINED-MATRIX §6.8）
 * ---------------------------------------------------------------------------
 * 这是品牌的语言层，不是动效层：M6a 的 `<DendriteSignal>`（Canvas）负责
 * 「连接/进度变化时走一道光」，本文件只提供**静态的枝杈图形**，两种用法：
 *
 *   <DendriteBranch mode="connection" />  三条枝全亮 —— 已连接
 *   <DendriteBranch mode="loading" />     主干 + 前段亮 —— 加载中（逐段点亮）
 *   <DendriteBranch mode="empty" />       低对比线稿 —— 空态插画
 *
 *   <DendriteGrowth />                    枝杈生长（2s，一次）：Logo 彩蛋用
 *
 * 约束：
 *  · 不改色相——亮部只允许 `--ds-accent`，暗部 `--ds-border-strong` / `--ds-text-muted`；
 *  · 不新建 Canvas（同一母题的动态版仍只有 M6a 那一套）；
 *  · 图形落在 96×32 / 240×120 的整数坐标上，任意尺寸缩放都锐利；
 *  · 带 `data-brand-motif` / `data-brand-growth`，ui-check 的图标断言按它豁免
 *    （同 `.logo-svg` 的品牌标记豁免）。
 */

export type DendriteMotifMode = "connection" | "loading" | "empty";

type Point = readonly [number, number];

interface MotifSegment {
  points: readonly Point[];
  /** 1 = 主干与第一段（「加载中」只亮这一段）；2 = 末梢与短枝（只有「已连接」亮） */
  phase: 1 | 2;
}

const ROOT: Point = [3, 16];
const SPLIT: Point = [27, 16];

/** 96×32 栅格：一个胞体（左）→ 主干 → 三叉 + 两根短枝。 */
const MOTIF_SEGMENTS: readonly MotifSegment[] = [
  { points: [ROOT, SPLIT], phase: 1 },
  { points: [SPLIT, [54, 7]], phase: 1 },
  { points: [SPLIT, [58, 16]], phase: 1 },
  { points: [SPLIT, [54, 25]], phase: 1 },
  { points: [[54, 7], [93, 4]], phase: 2 },
  { points: [[58, 16], [93, 16]], phase: 2 },
  { points: [[54, 25], [93, 28]], phase: 2 },
  { points: [[54, 7], [69, 3]], phase: 2 },
  { points: [[54, 25], [69, 29]], phase: 2 },
];

function polyline(points: readonly Point[]): string {
  return points.map(([x, y], index) => `${index === 0 ? "M" : "L"}${x} ${y}`).join(" ");
}

export interface DendriteBranchProps {
  /** 图形语义：连接 / 加载 / 空态 */
  mode?: DendriteMotifMode;
  /** 渲染宽高（默认 72×24，与 96×32 同比例） */
  width?: number;
  height?: number;
  className?: string;
}

/**
 * 静态枝杈（品牌母题）。默认尺寸 72×24，视觉重量与标题栏的树突信号一致；
 * 空态用它当插画时给 96 以上即可。
 */
export function DendriteBranch({
  mode = "connection",
  width = 72,
  height = 24,
  className = "",
}: DendriteBranchProps) {
  const accent = "var(--ds-accent)";
  const resting = mode === "empty" ? "var(--ds-text-muted)" : "var(--ds-border-strong)";
  const lit = (segment: MotifSegment): boolean =>
    mode === "connection" || (mode === "loading" && segment.phase === 1);

  return (
    <svg
      className={className}
      data-brand-motif={mode}
      aria-hidden="true"
      focusable="false"
      viewBox="0 0 96 32"
      width={width}
      height={height}
    >
      {MOTIF_SEGMENTS.map((segment, index) => (
        <path
          key={index}
          d={polyline(segment.points)}
          fill="none"
          stroke={lit(segment) ? accent : resting}
          strokeOpacity={lit(segment) ? 0.9 : mode === "empty" ? 0.55 : 0.75}
          strokeWidth={2}
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      ))}
      {/* 胞体：信号最终汇入的那一点 */}
      <circle
        cx={ROOT[0]}
        cy={ROOT[1]}
        r={2.4}
        fill={mode === "empty" ? "var(--ds-text-muted)" : accent}
        fillOpacity={mode === "empty" ? 0.55 : 1}
      />
    </svg>
  );
}

// ---------------------------------------------------------------------------
//  枝杈生长（2s，一次性）：Logo 彩蛋
// ---------------------------------------------------------------------------

interface GrowthStroke {
  d: string;
  /** 生长起点延迟（ms，相对面板打开） */
  delay: number;
  /** 单段生长时长（ms） */
  duration: number;
}

/**
 * 生长时序（总长 2000ms，§6.8「枝杈生长动画（2s）」）：
 *   0–800ms 主干；650–1500ms 三条一级枝错开抽出；1350–2000ms 末梢与短枝。
 * 每段用 pathLength=1 归一化，`stroke-dashoffset` 1→0 就是从根部「长出来」。
 * 系统 reduce / 动效=精简/关闭 时直接呈现终态（不做这个一次性动画）。
 */
const GROWTH_STROKES: readonly GrowthStroke[] = [
  { d: "M10 60 H86", delay: 0, duration: 800 },
  { d: "M86 60 L150 30", delay: 650, duration: 650 },
  { d: "M86 60 L158 60", delay: 800, duration: 650 },
  { d: "M86 60 L150 90", delay: 950, duration: 650 },
  { d: "M150 30 L230 14", delay: 1350, duration: 500 },
  { d: "M158 60 L232 58", delay: 1450, duration: 500 },
  { d: "M150 90 L226 106", delay: 1500, duration: 500 },
  { d: "M150 30 L188 8", delay: 1600, duration: 400 },
  { d: "M150 90 L188 112", delay: 1600, duration: 400 },
];

/** 2s 枝杈生长动画（Logo 彩蛋面板内使用；静置后不再占帧）。 */
export function DendriteGrowth({ className = "" }: { className?: string }) {
  const motion = useMotionLevel();
  const animate = motion === "full";
  const [grown, setGrown] = useState(!animate);

  useEffect(() => {
    if (!animate) {
      setGrown(true);
      return;
    }
    // 首帧先画「未生长」状态，下一帧再切到终态，transition 才会真的跑。
    setGrown(false);
    const frame = requestAnimationFrame(() => setGrown(true));
    return () => cancelAnimationFrame(frame);
  }, [animate]);

  return (
    <svg
      className={className}
      data-brand-growth=""
      aria-hidden="true"
      focusable="false"
      viewBox="0 0 240 120"
      style={{ display: "block", width: "100%", height: "auto" }}
    >
      {GROWTH_STROKES.map((stroke) => (
        <path
          key={stroke.d}
          d={stroke.d}
          fill="none"
          stroke="var(--ds-accent)"
          strokeWidth={2.4}
          strokeLinecap="round"
          strokeLinejoin="round"
          pathLength={1}
          strokeDasharray={1}
          strokeDashoffset={grown ? 0 : 1}
          style={{
            transition: animate
              ? `stroke-dashoffset ${stroke.duration}ms cubic-bezier(0.1, 0.9, 0.2, 1) ${stroke.delay}ms`
              : "none",
          }}
        />
      ))}
      {/* 胞体：图形生长的起点 */}
      <circle cx={10} cy={60} r={3.4} fill="var(--ds-accent)" />
      <circle cx={10} cy={60} r={7} fill="none" stroke="var(--ds-accent)" strokeOpacity={0.35} strokeWidth={1.4} />
    </svg>
  );
}
