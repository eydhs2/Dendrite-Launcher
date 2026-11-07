import type { CSSProperties } from "react";

/**
 * 图标集：全部为内联 SVG，`stroke="currentColor"`，因此能自动跟随主题色与状态色。
 * 不引入图标库依赖，避免字体加载闪烁与版本漂移。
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

interface IconProps {
  name: IconName;
  size?: number;
  /** 部分图标（星标、圆点）支持实心渲染 */
  filled?: boolean;
  className?: string;
  style?: CSSProperties;
}

const PATHS: Record<IconName, string[]> = {
  coffee: [
    "M4 8h13v6a5 5 0 0 1-5 5H9a5 5 0 0 1-5-5z",
    "M17 9.5h2a2.75 2.75 0 0 1 0 5.5h-2",
    "M4 22h14",
  ],
  bug: [
    "M8 6a4 4 0 0 1 8 0",
    "M9 10h6a2 2 0 0 1 2 2v3a5 5 0 0 1-10 0v-3a2 2 0 0 1 2-2z",
    "M12 6v4",
    "M3 12h3M18 12h3",
    "M4.5 18.5 7 16.5M19.5 18.5 17 16.5",
    "M4.5 6.5 7 8.5M19.5 6.5 17 8.5",
  ],
  monitor: ["M3 4.5h18v11.5H3z", "M9 20.5h6", "M12 16v4.5"],
  palette: [
    "M12 3a9 9 0 1 0 0 18h1.4a2.4 2.4 0 0 0 2.4-2.4 2.4 2.4 0 0 1 2.4-2.4H20a2.6 2.6 0 0 0 2.6-2.6C22.6 7.2 17.9 3 12 3z",
    "M7.5 11.5h.01M10 7.8h.01M14.5 7.8h.01M17.5 11h.01M8 16h.01",
  ],
  sliders: [
    "M4 7h16M4 12h16M4 17h16",
    "M9 7a1.6 1.6 0 1 0 0-.01M16 12a1.6 1.6 0 1 0 0-.01M11 17a1.6 1.6 0 1 0 0-.01",
  ],
  refresh: ["M20.5 12a8.5 8.5 0 1 1-2.9-6.4", "M20.5 3.5v5h-5"],
  star: ["M12 3.2l2.75 5.7 6.25.9-4.5 4.4 1.05 6.2L12 17.5l-5.55 2.9L7.5 14.2 3 9.8l6.25-.9z"],
  check: ["M4.5 12.5l5 5L19.5 7"],
  warning: ["M12 3.4 21.4 20H2.6z", "M12 9.5v4.6", "M12 17.2v.6"],
  error: ["M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z", "M12 7.8v5", "M12 16.2v.6"],
  info: ["M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z", "M12 11v5.4", "M12 7.6v.6"],
  chevronRight: ["M9.5 5.5 16 12l-6.5 6.5"],
  chevronDown: ["M6.5 9.5 12 15l5.5-5.5"],
  chevronLeft: ["M14.5 5.5 8 12l6.5 6.5"],
  close: ["M6 6l12 12M18 6L6 18"],
  minimize: ["M5 12h14"],
  maximize: ["M4 9.5V4h5.5M20 14.5V20h-5.5M14.5 4H20v5.5M9.5 20H4v-5.5"],
  play: ["M7.5 4.5 19 12 7.5 19.5z"],
  stop: ["M6.5 6.5h11v11h-11z"],
  download: ["M12 3.5v11.5", "M7.2 10.5 12 15.3l4.8-4.8", "M4 20.5h16"],
  folder: ["M3 7.5A2.5 2.5 0 0 1 5.5 5h3.2l2 2h8.3A2.5 2.5 0 0 1 21.5 9.5v7.5A2.5 2.5 0 0 1 19 19.5H5.5A2.5 2.5 0 0 1 3 17z"],
  sun: [
    "M12 7.5a4.5 4.5 0 1 0 0 9 4.5 4.5 0 0 0 0-9z",
    "M12 2.5v2M12 19.5v2M2.5 12h2M19.5 12h2M5.3 5.3l1.4 1.4M17.3 17.3l1.4 1.4M18.7 5.3l-1.4 1.4M6.7 17.3l-1.4 1.4",
  ],
  moon: ["M20.5 14.6A8.6 8.6 0 0 1 9.4 3.5 8.6 8.6 0 1 0 20.5 14.6z"],
  system: ["M3 4.5h18v11.5H3z", "M9 20.5h6", "M12 16v4.5"],
  search: ["M10.5 3.5a7 7 0 1 0 0 14 7 7 0 0 0 0-14z", "M15.6 15.6 21 21"],
  cpu: [
    "M7 7h10v10H7z",
    "M10.5 10.5h3v3h-3z",
    "M9.5 3v2M14.5 3v2M9.5 19v2M14.5 19v2M3 9.5h2M3 14.5h2M19 9.5h2M19 14.5h2",
  ],
  zap: ["M13 2.5 4.5 14H10l-1 7.5L19 10h-5.5z"],
  shield: ["M12 3.2 20 6v6.2c0 4.7-3.3 7.6-8 8.6-4.7-1-8-3.9-8-8.6V6z", "M8.8 12.2 11.4 15l4-4.6"],
  dot: ["M12 6.5a5.5 5.5 0 1 0 0 11 5.5 5.5 0 0 0 0-11z"],
  sparkle: [
    "M12 3.5l1.9 4.9 4.9 1.9-4.9 1.9L12 17.1l-1.9-4.9-4.9-1.9 4.9-1.9z",
    "M18.5 15.5l.8 2 2 .8-2 .8-.8 2-.8-2-2-.8 2-.8z",
  ],
  power: ["M12 3.5v8.2", "M7.2 6.4a7.5 7.5 0 1 0 9.6 0"],
  home: ["M4.5 11.3 12 4.6l7.5 6.7", "M6.8 9.7v8.8a1 1 0 0 0 1 1h8.4a1 1 0 0 0 1-1V9.7"],
  gamepad: [
    "M7.5 6.5h9a5.5 5.5 0 0 1 5.4 4.5l.9 4.6a2.8 2.8 0 0 1-5 2.2l-1.5-2H7.7l-1.5 2a2.8 2.8 0 0 1-5-2.2l.9-4.6A5.5 5.5 0 0 1 7.5 6.5z",
    "M8 10.2v3.2M6.4 11.8h3.2",
    "M16.2 10.6h.01M18 12.6h.01",
  ],
  grid: [
    "M4 4.5h6.5V11H4zM13.5 4.5H20V11h-6.5z",
    "M4 13.5h6.5V20H4zM13.5 13.5H20V20h-6.5z",
  ],
  store: [
    "M4.5 8.5 6 4.5h12l1.5 4",
    "M4.5 8.5h15v2.2a3 3 0 0 1-6 .3 3 3 0 0 1-6 0 3 3 0 0 1-3-2.5z",
    "M5.5 12.8V19a1 1 0 0 0 1 1h11a1 1 0 0 0 1-1v-6.2",
    "M9.5 20v-5h5v5",
  ],
  user: [
    "M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8z",
    "M4.5 20.2c.8-3.6 3.9-5.7 7.5-5.7s6.7 2.1 7.5 5.7",
  ],
  users: [
    "M9.5 5a3.4 3.4 0 1 0 0 6.8A3.4 3.4 0 0 0 9.5 5z",
    "M2.8 19.4c.7-3 3.4-4.9 6.7-4.9s6 1.9 6.7 4.9",
    "M15.4 5.3a3.4 3.4 0 0 1 0 6.5",
    "M17.7 14.9c1.8.7 3.1 2 3.5 4",
  ],
  settings: [
    "M12 8.8a3.2 3.2 0 1 0 0 6.4 3.2 3.2 0 0 0 0-6.4z",
    "M19.4 12c0-.5 0-1-.1-1.4l2-1.6-1.9-3.3-2.4 1a7.6 7.6 0 0 0-2.4-1.4L14.2 3H9.8l-.4 2.3a7.6 7.6 0 0 0-2.4 1.4l-2.4-1L2.7 9l2 1.6a8 8 0 0 0 0 2.8l-2 1.6 1.9 3.3 2.4-1a7.6 7.6 0 0 0 2.4 1.4l.4 2.3h4.4l.4-2.3a7.6 7.6 0 0 0 2.4-1.4l2.4 1 1.9-3.3-2-1.6c.1-.4.1-.9.1-1.4z",
  ],
  plus: ["M12 5v14M5 12h14"],
  trash: [
    "M4.5 6.5h15",
    "M8 6.5V5a1.5 1.5 0 0 1 1.5-1.5h5A1.5 1.5 0 0 1 16 5v1.5",
    "M6.5 6.5 7.4 19a1.6 1.6 0 0 0 1.6 1.5h6a1.6 1.6 0 0 0 1.6-1.5l.9-12.5",
    "M10 10.5v6M14 10.5v6",
  ],
  copy: [
    "M9 9h10.5v10.5H9z",
    "M15 9V4.5H4.5V15H9",
  ],
  pen: ["M4 20l.9-4.2L16.6 4.1a1.6 1.6 0 0 1 2.3 0l1 1a1.6 1.6 0 0 1 0 2.3L8.2 19.1z"],
  terminal: ["M3.5 4.5h17v15h-17z", "M7 9.5 10 12l-3 2.5", "M12.5 15h4"],
  moreH: ["M5.5 12h.01M12 12h.01M18.5 12h.01"],
  clock: ["M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17z", "M12 7.5V12l3 2"],
  globe: [
    "M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 0 0 0-17z",
    "M3.5 12h17",
    "M12 3.5c2.3 2.1 3.6 5.1 3.6 8.5s-1.3 6.4-3.6 8.5c-2.3-2.1-3.6-5.1-3.6-8.5s1.3-6.4 3.6-8.5z",
  ],
  image: [
    "M4 4.5h16v15H4z",
    "M8.8 9a1.6 1.6 0 1 0 0-3.2A1.6 1.6 0 0 0 8.8 9z",
    "M4 16.5 9.5 11l4 4 2.5-2.5 4 4",
  ],
  link: [
    "M10 14.2a4.4 4.4 0 0 0 6.6.4l2.6-2.6a4.4 4.4 0 0 0-6.2-6.2l-1.5 1.5",
    "M14 9.8a4.4 4.4 0 0 0-6.6-.4l-2.6 2.6a4.4 4.4 0 0 0 6.2 6.2l1.5-1.5",
  ],
  package: [
    "M12 3.2 20.5 8v8L12 20.8 3.5 16V8z",
    "M3.8 8.2 12 12.6l8.2-4.4",
    "M12 12.6v8",
  ],
  layers: [
    "M12 3.5 21 8.5l-9 5-9-5z",
    "M4.5 12.5 12 16.7l7.5-4.2",
    "M4.5 16.5 12 20.7l7.5-4.2",
  ],
  external: ["M9 5h10v10", "M19 5 5 19"],
  server: [
    "M4 4.5h16v6H4zM4 13.5h16v6H4z",
    "M7.5 7.5h.01M7.5 16.5h.01",
  ],
  key: [
    "M14.5 3.5a6 6 0 1 0-4.8 9.6L4 18.8V21h2.8l.7-.7v-1.8h1.8l1.3-1.3v-1.8h1.8l1.4-1.4a6 6 0 0 0 .7-10.5z",
    "M16.8 7.2h.01",
  ],
  memory: [
    "M4 7.5h16v9H4z",
    "M7 10v4M10.3 10v4M13.7 10v4M17 10v4",
    "M2.5 16.5h19",
  ],
  filter: ["M4 5.5h16l-6.2 7.2v5.8l-3.6-2v-3.8z"],
};

/** 需要实心渲染的图标。 */
const SOLID: ReadonlySet<IconName> = new Set<IconName>(["star", "dot", "play", "zap"]);

export function Icon({ name, size = 18, filled = false, className, style }: IconProps) {
  const paths = PATHS[name];
  const solid = filled && SOLID.has(name);

  return (
    <svg
      viewBox="0 0 24 24"
      width={size}
      height={size}
      fill={solid ? "currentColor" : "none"}
      stroke="currentColor"
      strokeWidth={solid ? 0 : 1.85}
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      style={style}
      aria-hidden="true"
      focusable="false"
    >
      {paths.map((d, index) => (
        <path key={index} d={d} />
      ))}
    </svg>
  );
}
