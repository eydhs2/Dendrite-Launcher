import type { CSSProperties } from "react";

/**
 * 图标系统（全站唯一图标来源）。
 *
 * 规格（见 /DESIGN.md「Components · Icons」）：
 *   · 24 网格；
 *   · 描边 1.5，端点圆角（stroke-linecap / linejoin = round）；
 *   · `currentColor`（不写死颜色；默认继承 text-secondary，hover 由使用处提亮）；
 *   · UI 内只允许 14 / 16 / 20 / 24 四种尺寸——`size` 会就近吸附到这四档，
 *     任何调用点传 10、17、32 之类的历史尺寸都会落回阶梯，保证像素密度一致；
 *   · 品牌标记不走这里（见 assets/brand + Logo.tsx）。
 *
 * 几何约定：所有路径落在 3.5–20.5 的绘图区内，1.5 描边不会切到 viewBox 边缘；
 * 同一行图标的视觉重量一致（圆角矩形用 r1.5 或直角，圆形半径按 8.5 统一）。
 */
export type IconName =
  | "coffee"
  | "bug"
  | "monitor"
  | "palette"
  | "sliders"
  | "refresh"
  | "star"
  | "check"
  | "warning"
  | "error"
  | "info"
  | "chevronRight"
  | "chevronDown"
  | "chevronLeft"
  | "close"
  | "minimize"
  | "maximize"
  | "play"
  | "stop"
  | "download"
  | "folder"
  | "sun"
  | "moon"
  | "system"
  | "search"
  | "cpu"
  | "zap"
  | "shield"
  | "dot"
  | "sparkle"
  | "power"
  | "home"
  | "gamepad"
  | "grid"
  | "store"
  | "user"
  | "users"
  | "settings"
  | "plus"
  | "trash"
  | "copy"
  | "pen"
  | "terminal"
  | "moreH"
  | "clock"
  | "globe"
  | "image"
  | "link"
  | "package"
  | "layers"
  | "external"
  | "server"
  | "key"
  | "memory"
  | "filter";

/** UI 允许的四种图标尺寸（封闭集合，对应 --ds-icon-*）。 */
export const ICON_SIZES = [14, 16, 20, 24] as const;
export type IconSize = (typeof ICON_SIZES)[number];

/**
 * 把任何历史尺寸就近吸附到 14 / 16 / 20 / 24。
 * 等距时取较大值（图标在低分辨率下更清楚）。
 */
export function normalizeIconSize(size: number): IconSize {
  if (!Number.isFinite(size) || size <= 0) return 16;
  let best: IconSize = ICON_SIZES[0];
  let bestDelta = Number.POSITIVE_INFINITY;
  for (const candidate of ICON_SIZES) {
    const delta = Math.abs(candidate - size);
    if (delta < bestDelta || (delta === bestDelta && candidate > best)) {
      best = candidate;
      bestDelta = delta;
    }
  }
  return best;
}

interface IconProps {
  name: IconName;
  /** 请求尺寸；会吸附到 14/16/20/24 */
  size?: number;
  /** 部分图标（星标、圆点、播放、闪电）支持实心渲染 */
  filled?: boolean;
  className?: string;
  style?: CSSProperties;
}

const PATHS: Record<IconName, string[]> = {
  coffee: [
    "M5 8h11v5.5a4.5 4.5 0 0 1-4.5 4.5h-2A4.5 4.5 0 0 1 5 13.5Z",
    "M16 9.5h1.5a2.75 2.75 0 0 1 0 5.5H16",
    "M4 21h14",
  ],
  bug: [
    "M12 6.5v4.5",
    "M9 6.5a3 3 0 0 1 6 0",
    "M8.5 9.5h7A2.5 2.5 0 0 1 18 12v3a6 6 0 0 1-12 0v-3a2.5 2.5 0 0 1 2.5-2.5Z",
    "M4 12.5h4.5M15.5 12.5H20",
    "M5 7l3.2 2M19 7l-3.2 2",
    "M5 18l3.2-2M19 18l-3.2-2",
  ],
  monitor: ["M3.5 5.5h17v10h-17z", "M9 19.5h6", "M12 15.5v4"],
  palette: [
    "M12 3.5a8.5 8.5 0 1 0 0 17h1.2a2.3 2.3 0 0 0 1.6-3.9 2.3 2.3 0 0 1 1.6-3.9h2.9a2.2 2.2 0 0 0 2.2-2.2C21.5 6.9 17.3 3.5 12 3.5Z",
    "M7.5 11.5h.01M9.8 8h.01M14 7.8h.01M16.8 10.6h.01M8 15.5h.01",
  ],
  sliders: [
    "M4 7h16M4 12h16M4 17h16",
    "M9 5.5a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3z",
    "M15.5 10.5a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3z",
    "M8 15.5a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3z",
  ],
  refresh: ["M19.5 12a7.5 7.5 0 1 1-2.2-5.3", "M19.5 4V8h-4"],
  star: ["M12 3.5l2.6 5.3 5.9.85-4.25 4.15 1 5.85L12 16.9l-5.25 2.75 1-5.85L3.5 9.65l5.9-.85Z"],
  check: ["M4.5 12.5l4.5 4.5 10-10.5"],
  warning: ["M12 4 20.5 19.5h-17Z", "M12 9v4.5", "M12 16.8h.01"],
  error: ["M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17Z", "M12 8v5", "M12 16.3h.01"],
  info: ["M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17Z", "M12 11v5.2", "M12 7.8h.01"],
  chevronRight: ["M9.5 5.5 16 12l-6.5 6.5"],
  chevronDown: ["M6.5 9.5 12 15l5.5-5.5"],
  chevronLeft: ["M14.5 5.5 8 12l6.5 6.5"],
  close: ["M6 6l12 12M18 6 6 18"],
  minimize: ["M5 12h14"],
  maximize: ["M5 5h14v14H5z"],
  play: ["M8 4.5 19 12 8 19.5Z"],
  stop: ["M6.5 6.5h11v11h-11z"],
  download: ["M12 4v11", "M7.5 10.5 12 15l4.5-4.5", "M4.5 20h15"],
  folder: [
    "M3.5 7.5A2.5 2.5 0 0 1 6 5h3.2l2 2H18a2.5 2.5 0 0 1 2.5 2.5v7A2.5 2.5 0 0 1 18 19H6a2.5 2.5 0 0 1-2.5-2.5Z",
  ],
  sun: [
    "M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z",
    "M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6 7 7M17 17l1.4 1.4M18.4 5.6 17 7M7 17l-1.4 1.4",
  ],
  moon: ["M20 14.2A8.2 8.2 0 0 1 9.8 4 8.4 8.4 0 1 0 20 14.2Z"],
  system: ["M3.5 5.5h17v10h-17z", "M9 19.5h6", "M12 15.5v4", "M7 9h10M7 12h6"],
  search: ["M10.5 4a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13z", "M15.3 15.3 20 20"],
  cpu: [
    "M7.5 7.5h9v9h-9z",
    "M10.5 10.5h3v3h-3z",
    "M10 4.5v3M14 4.5v3M10 16.5v3M14 16.5v3M4.5 10h3M4.5 14h3M16.5 10h3M16.5 14h3",
  ],
  zap: ["M13 3 5 13.5h6L10 21l8-10.5h-6Z"],
  shield: [
    "M12 3.5 20 6.2v5.9c0 4.4-3.2 7.2-8 8.4-4.8-1.2-8-4-8-8.4V6.2Z",
    "M8.8 12.2 11.4 15l4-4.6",
  ],
  dot: ["M12 6.5a5.5 5.5 0 1 0 0 11 5.5 5.5 0 0 0 0-11z"],
  sparkle: [
    "M12 4l1.7 4.4 4.4 1.7-4.4 1.7L12 16.2l-1.7-4.4L5.9 10.1l4.4-1.7Z",
    "M17.8 15.2l.8 2 2 .8-2 .8-.8 2-.8-2-2-.8 2-.8z",
  ],
  power: ["M12 4v7.5", "M7.8 6.7a7 7 0 1 0 8.4 0"],
  home: ["M4.5 11 12 4.5 19.5 11", "M6.8 9.6v9a1 1 0 0 0 1 1h8.4a1 1 0 0 0 1-1v-9"],
  gamepad: [
    "M8 7h8a5 5 0 0 1 4.9 4l.7 4.2a2.5 2.5 0 0 1-4.5 2l-1.3-1.7H8.2l-1.3 1.7a2.5 2.5 0 0 1-4.5-2l.7-4.2A5 5 0 0 1 8 7Z",
    "M8 10v3M6.5 11.5h3",
    "M16 10.5h.01M17.8 12.3h.01",
  ],
  grid: [
    "M4 4.5h6.5V11H4zM13.5 4.5H20V11h-6.5z",
    "M4 13.5h6.5V20H4zM13.5 13.5H20V20h-6.5z",
  ],
  store: [
    "M5 9.5 6.5 5h11L19 9.5",
    "M5 9.5h14V19a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1Z",
    "M9.5 20v-5h5v5",
  ],
  user: [
    "M12 4.5a3.75 3.75 0 1 0 0 7.5 3.75 3.75 0 0 0 0-7.5z",
    "M4.5 20c.8-3.6 3.8-5.6 7.5-5.6s6.7 2 7.5 5.6",
  ],
  users: [
    "M9.5 5.5a3.25 3.25 0 1 0 0 6.5 3.25 3.25 0 0 0 0-6.5z",
    "M3 19c.7-3 3.3-4.8 6.5-4.8s5.8 1.8 6.5 4.8",
    "M15.5 5.8a3.25 3.25 0 0 1 0 6.3",
    "M17.8 14.8c1.7.6 2.9 1.9 3.3 3.8",
  ],
  settings: [
    "M12 8.8a3.2 3.2 0 1 0 0 6.4 3.2 3.2 0 0 0 0-6.4z",
    "M19.4 12c0-.5 0-1-.1-1.4l2-1.6-1.9-3.3-2.4 1a7.6 7.6 0 0 0-2.4-1.4L14.2 3H9.8l-.4 2.3a7.6 7.6 0 0 0-2.4 1.4l-2.4-1L2.7 9l2 1.6a8 8 0 0 0 0 2.8l-2 1.6 1.9 3.3 2.4-1a7.6 7.6 0 0 0 2.4 1.4l.4 2.3h4.4l.4-2.3a7.6 7.6 0 0 0 2.4-1.4l2.4 1 1.9-3.3-2-1.6c.1-.4.1-.9.1-1.4z",
  ],
  plus: ["M12 5v14M5 12h14"],
  trash: [
    "M4.5 6.5h15",
    "M9 6.5V5a1.5 1.5 0 0 1 1.5-1.5h3A1.5 1.5 0 0 1 15 5v1.5",
    "M6.5 6.5 7.4 19a1.6 1.6 0 0 0 1.6 1.5h6a1.6 1.6 0 0 0 1.6-1.5l.9-12.5",
    "M10 10.5v6M14 10.5v6",
  ],
  copy: ["M8.5 8.5h11v11h-11z", "M15.5 8.5V4.5h-11v11h4"],
  pen: ["M4 20l1-4.6L16.4 4a1.6 1.6 0 0 1 2.3 0l1.3 1.3a1.6 1.6 0 0 1 0 2.3L8.6 19Z"],
  terminal: ["M3.5 4.5h17v15h-17z", "M7 9.5 10 12l-3 2.5", "M12.5 15h4"],
  moreH: ["M6 12h.01M12 12h.01M18 12h.01"],
  clock: ["M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17z", "M12 7.5V12l3 2"],
  globe: [
    "M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17z",
    "M3.5 12h17",
    "M12 3.5c2.3 2.1 3.6 5.1 3.6 8.5s-1.3 6.4-3.6 8.5c-2.3-2.1-3.6-5.1-3.6-8.5s1.3-6.4 3.6-8.5z",
  ],
  image: [
    "M4.5 4.5h15v15h-15z",
    "M9 9.5a1.5 1.5 0 1 0 0-3 1.5 1.5 0 0 0 0 3z",
    "M4.5 16.5 10 11l4 4 2.5-2.5 3 3",
  ],
  link: [
    "M10.2 14.5a4 4 0 0 0 5.9.4l2.5-2.5a4 4 0 0 0-5.7-5.7l-1.3 1.3",
    "M13.8 9.5a4 4 0 0 0-5.9-.4L5.4 11.6a4 4 0 0 0 5.7 5.7l1.3-1.3",
  ],
  package: ["M12 3.5 20 8v8L12 20.5 4 16V8Z", "M4.3 8.2 12 12.4l7.7-4.2", "M12 12.4v8.1"],
  layers: [
    "M12 4 20.5 8.5 12 13 3.5 8.5Z",
    "M4.5 12.8 12 16.8l7.5-4",
    "M4.5 16.8 12 20.8l7.5-4",
  ],
  external: ["M9.5 5H19v9.5", "M19 5 5 19"],
  server: ["M4 4.5h16v6H4zM4 13.5h16v6H4z", "M7.5 7.5h.01M7.5 16.5h.01"],
  key: [
    "M15.5 3.5a4.5 4.5 0 1 0-3.2 7.7L4 19.5V21h2.5l.8-.8v-1.7h1.7l.9-.9v-1.7h1.7l1.2-1.2a4.5 4.5 0 0 0 2.7-11.2z",
    "M17 7h.01",
  ],
  memory: ["M4.5 7.5h15v9h-15z", "M7.5 10.5v3M10.5 10.5v3M13.5 10.5v3M16.5 10.5v3", "M3 16.5h18"],
  filter: ["M4 5.5h16l-6 7v5.5l-4-2v-3.5Z"],
};

/** 需要实心渲染的图标。 */
const SOLID: ReadonlySet<IconName> = new Set<IconName>(["star", "dot", "play", "zap"]);

export function Icon({ name, size = 16, filled = false, className, style }: IconProps) {
  const paths = PATHS[name];
  const solid = filled && SOLID.has(name);
  const px = normalizeIconSize(size);

  return (
    <svg
      viewBox="0 0 24 24"
      width={px}
      height={px}
      fill={solid ? "currentColor" : "none"}
      stroke={solid ? "none" : "currentColor"}
      strokeWidth={solid ? 0 : 1.5}
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      style={style}
      data-icon={name}
      aria-hidden="true"
      focusable="false"
    >
      {paths.map((d, index) => (
        <path key={index} d={d} />
      ))}
    </svg>
  );
}
