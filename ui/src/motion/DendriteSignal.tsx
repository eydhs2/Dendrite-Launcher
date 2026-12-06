import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useMotionLevel } from "./settings";

/**
 * 树突信号 · DendriteSignal（M6a 品牌特效，REFINED-MATRIX §6.7 第 7 条 / §6.8）
 * ---------------------------------------------------------------------------
 * 「信号沿分支传递」的 Canvas 实现：
 *   · 静置：只画一根树突（主干 + 三条分支 + 两根短枝），像素级静止，**0 CPU**；
 *   · 触发：连接状态变化 / 安装进度变化时，沿一条分支走一道 ≤700ms 的光带；
 *   · 进度：给了 `level`（0..1）就按进度点亮分支长度，反映"走到哪里了"；
 *   · 结束：光带跑完立即收束回静帧，rAF 停止。
 *
 * 只有 transform/opacity 之外的绘制发生在 Canvas 内部（每帧一次 72×20 的 2D 描边），
 * 不触发页面 reflow：DOM 侧不移动、不改尺寸，只有 canvas 像素在变。
 *
 * 开关与减弱：
 *   · 品牌特效 = 无（M5）：不渲染（enabled=false）；
 *   · prefers-reduced-motion / 动效=关闭：只画静帧 + 进度点亮，不脉冲（rAF 不启动）；
 *   · 精简：保留光带（小面积、短时长，属于"有目的的反馈"），但页面/浮层的大幅动效已减。
 *   · 后台标签页：rAF 自动停；visibilitychange 时直接收束到终帧。
 *
 * 暴露 `<DendriteSignal active level enabled />`，App.tsx 的标题栏消费它：
 *   active ← Core 连接状态 / 安装进度活跃；level ← 安装进度。
 */

/**
 * 光带单次时长。§6.7 要求 ≤800ms；§6.8 把「进度 100% 的完成闪」定成 600ms
 * （M7 统一到 600，连接状态与安装完成共用同一条光带，不再分两套时长）。
 */
const PULSE_DURATION_MS = 600;

/** Core 连接状态的静帧语义色（M7 品牌母题：同一套枝杈，状态不同则颜色不同）。 */
export type DendriteSignalState = "online" | "connecting" | "error";

export interface DendriteSignalProps {
  /** 活动状态（连接在线 / 安装进行中）：上升沿触发一次光带 */
  active: boolean;
  /** 0..1 进度：分支按此长度点亮（安装进度） */
  level?: number;
  /** 品牌特效总开关（M5「品牌特效：无」→ false 时不渲染） */
  enabled?: boolean;
  /** Core 连接状态：只改静帧颜色，不新增动画（M7 品牌母题） */
  state?: DendriteSignalState;
  /**
   * 进度到 100% 时是否额外闪一次（M7 彩蛋开关关掉后 = false）。
   * 连接状态的光带不受它影响：那是品牌特效轴，不是彩蛋。
   */
  celebrate?: boolean;
  width?: number;
  height?: number;
  className?: string;
}

interface Point {
  x: number;
  y: number;
}

interface Geometry {
  root: Point;
  branches: Point[][];
  twigs: Point[][];
}

function buildGeometry(width: number, height: number): Geometry {
  const root: Point = { x: 1.5, y: height / 2 };
  const split: Point = { x: width * 0.32, y: height / 2 };
  const branch = (midY: number, tipY: number, midX = width * 0.62): Point[] => [
    root,
    split,
    { x: midX, y: height * midY },
    { x: width - 1.5, y: height * tipY },
  ];
  const midA: Point = { x: width * 0.62, y: height * 0.3 };
  const midC: Point = { x: width * 0.62, y: height * 0.7 };
  return {
    root,
    branches: [branch(0.3, 0.16), branch(0.5, 0.5, width * 0.6), branch(0.7, 0.84)],
    twigs: [
      [midA, { x: width * 0.76, y: height * 0.08 }],
      [midC, { x: width * 0.76, y: height * 0.92 }],
    ],
  };
}

const distance = (a: Point, b: Point): number => Math.hypot(b.x - a.x, b.y - a.y);

function pathLength(points: Point[]): number {
  let total = 0;
  for (let index = 0; index < points.length - 1; index += 1) {
    total += distance(points[index], points[index + 1]);
  }
  return total;
}

function pointAt(points: Point[], t: number): Point {
  const total = pathLength(points);
  if (total <= 0) return points[0];
  let remaining = Math.max(0, Math.min(1, t)) * total;
  for (let index = 0; index < points.length - 1; index += 1) {
    const a = points[index];
    const b = points[index + 1];
    const length = distance(a, b);
    if (remaining <= length || index === points.length - 2) {
      const ratio = length <= 0 ? 0 : Math.min(1, remaining / length);
      return { x: a.x + (b.x - a.x) * ratio, y: a.y + (b.y - a.y) * ratio };
    }
    remaining -= length;
  }
  return points[points.length - 1];
}

function strokePolyline(ctx: CanvasRenderingContext2D, points: Point[]): void {
  ctx.beginPath();
  ctx.moveTo(points[0].x, points[0].y);
  for (let index = 1; index < points.length; index += 1) {
    ctx.lineTo(points[index].x, points[index].y);
  }
  ctx.stroke();
}

/** 只描 `[from, to]`（0..1 的路径比例）并沿程做亮度衰减（光带的尾巴）。 */
function strokeRange(
  ctx: CanvasRenderingContext2D,
  points: Point[],
  from: number,
  to: number,
  maxAlpha: number,
): void {
  const total = pathLength(points);
  if (total <= 0 || to <= from) return;
  const headFraction = Math.max(0, Math.min(1, to));
  const tailFraction = Math.max(0, Math.min(1, from));
  const span = Math.max(0.001, headFraction - tailFraction);

  let travelled = 0;
  for (let index = 0; index < points.length - 1; index += 1) {
    const a = points[index];
    const b = points[index + 1];
    const segmentLength = distance(a, b);
    if (segmentLength <= 0) continue;
    const start = travelled / total;
    const end = (travelled + segmentLength) / total;
    travelled += segmentLength;

    const localFrom = Math.max(0, (tailFraction - start) / (end - start));
    const localTo = Math.min(1, (headFraction - start) / (end - start));
    if (localTo <= localFrom) continue;

    // 细分 4 段做沿程衰减：头亮尾暗，像一道通过的光带（不是整条线闪一下）
    const steps = 4;
    for (let step = 0; step < steps; step += 1) {
      const t0 = localFrom + ((localTo - localFrom) * step) / steps;
      const t1 = localFrom + ((localTo - localFrom) * (step + 1)) / steps;
      const mid = (t0 + t1) / 2;
      const world = start + (end - start) * mid;
      const alpha = maxAlpha * Math.max(0.08, 1 - (headFraction - world) / span);
      ctx.globalAlpha = Math.min(1, alpha);
      ctx.beginPath();
      ctx.moveTo(a.x + (b.x - a.x) * t0, a.y + (b.y - a.y) * t0);
      ctx.lineTo(a.x + (b.x - a.x) * t1, a.y + (b.y - a.y) * t1);
      ctx.stroke();
    }
  }
}

function dot(ctx: CanvasRenderingContext2D, point: Point, radius: number): void {
  ctx.beginPath();
  ctx.arc(point.x, point.y, radius, 0, Math.PI * 2);
  ctx.fill();
}

const clamp01 = (value: number): number => Math.max(0, Math.min(1, value));

export function DendriteSignal({
  active,
  level,
  enabled = true,
  state = "online",
  celebrate = true,
  width = 72,
  height = 20,
  className = "",
}: DendriteSignalProps) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const geometry = useMemo<Geometry>(() => buildGeometry(width, height), [width, height]);
  const motion = useMotionLevel();

  const levelRef = useRef<number | undefined>(level);
  const pulseRef = useRef<{ t: number; seed: number } | null>(null);
  const rafRef = useRef<number | null>(null);
  const prevActive = useRef(active);
  const prevLevel = useRef<number | undefined>(level);
  const pulseSeed = useRef(0);
  const aliveRef = useRef(true);
  const [pulseState, setPulseState] = useState<"idle" | "pulsing">("idle");

  // 每一帧都从 DOM 读强调色：主题/强调色切换后无需重建 Canvas。
  const paint = useCallback(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const dpr = Math.max(1, Math.min(3, window.devicePixelRatio || 1));
    const pixelWidth = Math.max(1, Math.round(width * dpr));
    const pixelHeight = Math.max(1, Math.round(height * dpr));
    if (canvas.width !== pixelWidth || canvas.height !== pixelHeight) {
      canvas.width = pixelWidth;
      canvas.height = pixelHeight;
    }
    const ctx = canvas.getContext("2d");
    if (!ctx) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, width, height);
    ctx.lineCap = "round";
    ctx.lineJoin = "round";
    const accent = getComputedStyle(canvas).color || "#479ef5";

    // 1) 静帧：细枝干（低对比，像仪表面板上的一条刻线）
    ctx.strokeStyle = accent;
    ctx.fillStyle = accent;
    ctx.lineWidth = 1.1;
    ctx.globalAlpha = 0.3;
    for (const branch of geometry.branches) strokePolyline(ctx, branch);
    ctx.lineWidth = 0.9;
    ctx.globalAlpha = 0.18;
    for (const twig of geometry.twigs) strokePolyline(ctx, twig);
    ctx.globalAlpha = 0.4;
    dot(ctx, geometry.root, 1.5);

    // 2) 进度点亮：沿中支走到 level（安装进度）
    const fill = clamp01(levelRef.current ?? 0);
    if (fill > 0.001) {
      const path = geometry.branches[1];
      ctx.lineWidth = 1.6;
      ctx.globalAlpha = 0.85;
      strokeRange(ctx, path, 0, fill, 0.85);
      const tip = pointAt(path, fill);
      ctx.globalAlpha = 0.95;
      ctx.shadowColor = accent;
      ctx.shadowBlur = 5;
      dot(ctx, tip, 1.7);
      ctx.shadowBlur = 0;
    }

    // 3) 光带：沿一条分支跑一道头亮尾暗的光
    const pulse = pulseRef.current;
    if (pulse) {
      const path = geometry.branches[pulse.seed % geometry.branches.length];
      const eased = pulse.t * pulse.t * (3 - 2 * pulse.t); // smoothstep：进慢出慢
      const head = clamp01(eased);
      const tail = Math.max(0, head - 0.42);
      ctx.lineWidth = 1.9;
      ctx.shadowColor = accent;
      ctx.shadowBlur = 6;
      strokeRange(ctx, path, tail, head, 0.95);
      ctx.shadowBlur = 0;
      ctx.globalAlpha = 1;
      const headPoint = pointAt(path, head);
      ctx.shadowColor = accent;
      ctx.shadowBlur = 7;
      dot(ctx, headPoint, 1.9);
      ctx.shadowBlur = 0;
    }
    ctx.globalAlpha = 1;
  }, [geometry, width, height]);

  // 每次渲染同步进度并重绘（进度事件是离散的：一次事件一次绘制，没有常驻 rAF）。
  useEffect(() => {
    levelRef.current = level;
    paint();
  });

  const stopPulse = useCallback(() => {
    if (rafRef.current !== null) cancelAnimationFrame(rafRef.current);
    rafRef.current = null;
    if (pulseRef.current !== null) {
      pulseRef.current = null;
      paint();
    }
    if (aliveRef.current) setPulseState("idle");
  }, [paint]);

  const startPulse = useCallback(() => {
    if (rafRef.current !== null) cancelAnimationFrame(rafRef.current);
    pulseSeed.current += 1;
    const startedAt = performance.now();
    pulseRef.current = { t: 0, seed: pulseSeed.current };
    setPulseState("pulsing");

    const step = (now: number) => {
      if (!aliveRef.current) return;
      const t = Math.min(1, (now - startedAt) / PULSE_DURATION_MS);
      pulseRef.current = { t, seed: pulseSeed.current };
      paint();
      if (t < 1) {
        rafRef.current = requestAnimationFrame(step);
      } else {
        rafRef.current = null;
        pulseRef.current = null;
        paint();
        setPulseState("idle");
      }
    };
    rafRef.current = requestAnimationFrame(step);
  }, [paint]);

  // 上升沿触发：连接建立 / 进度走到 100% 各闪一次（不重复、不常驻）。
  useEffect(() => {
    const activeRising = active && !prevActive.current;
    const activeFalling = !active && prevActive.current;
    const levelStarted = level !== undefined && prevLevel.current === undefined;
    const levelDone =
      celebrate && level !== undefined && level >= 0.999 && (prevLevel.current ?? 0) < 0.999;
    prevActive.current = active;
    prevLevel.current = level;

    if (!enabled || motion !== "full") {
      stopPulse();
      return;
    }
    // 连接建立/断开、安装开始/完成，都是"状态真的变了"——各走一道光带。
    if (activeRising || activeFalling || levelStarted || levelDone) startPulse();
  }, [active, level, enabled, celebrate, motion, startPulse, stopPulse]);

  // 后台标签页：没有可见帧预算，收束到终帧（rAF 本身也会被浏览器暂停）。
  useEffect(() => {
    aliveRef.current = true;
    const onVisibilityChange = () => {
      if (document.visibilityState === "hidden") stopPulse();
    };
    document.addEventListener("visibilitychange", onVisibilityChange);
    return () => {
      aliveRef.current = false;
      document.removeEventListener("visibilitychange", onVisibilityChange);
      if (rafRef.current !== null) cancelAnimationFrame(rafRef.current);
      rafRef.current = null;
    };
  }, [stopPulse]);

  if (!enabled) return null;

  // 静帧颜色：在线 = 强调色；连接中 = 辅助文字色（尚未建立）；错误 = 语义红。
  // 只改颜色不改几何——「信号沿分支传递」在三种状态下是同一张图。
  const signalColor =
    state === "error"
      ? "var(--ds-danger)"
      : state === "connecting"
        ? "var(--ds-text-muted)"
        : "var(--ds-accent)";

  return (
    <span
      className={`dendrite-signal${className ? ` ${className}` : ""}`}
      data-dendrite-signal=""
      data-core-state={state}
      data-signal-state={pulseState}
      data-signal-level={level === undefined ? "" : level.toFixed(3)}
      aria-hidden="true"
      style={{ width, height, color: signalColor }}
    >
      <canvas ref={canvasRef} width={width} height={height} style={{ width, height }} />
    </span>
  );
}
