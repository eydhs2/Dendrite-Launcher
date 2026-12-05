import { useId } from "react";

/**
 * 应用 Logo（内联 SVG，无外部资源）。
 *
 * 形态：一个等距立方体的三个面 + 中间的"上升气流"折线——立方体对应 Minecraft，
 * 折线对应 Dendrite（以太/上升）。三面用同色不同明度，缩到 16px 仍能分辨。
 *
 * 为什么内联而不是引 png：标题栏、关于页、对话框都要用，尺寸从 16 到 44 不等，
 * SVG 在任何缩放下都锐利，也不用管打包资源路径。
 */
export function Logo({ size = 26 }: { size?: number }) {
  // 渐变 id 必须唯一，否则同页多个 Logo 会互相抢定义
  const id = useId().replace(/:/g, "");
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 32 32"
      role="img"
      aria-label="Dendrite Launcher"
      className="logo-svg"
    >
      <defs>
        <linearGradient id={`top-${id}`} x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor="#ffffff" stopOpacity="0.95" />
          <stop offset="100%" stopColor="#ffffff" stopOpacity="0.72" />
        </linearGradient>
      </defs>
      {/* 立方体：顶面 + 左右侧面 */}
      <path d="M16 3.2 28 9.6 16 16 4 9.6Z" fill={`url(#top-${id})`} />
      <path d="M4 9.6 16 16v12.8L4 22.4Z" fill="#000000" fillOpacity="0.28" />
      <path d="M28 9.6 16 16v12.8l12-6.4Z" fill="#000000" fillOpacity="0.46" />
      {/* 以太：向上的气流折线 */}
      <path
        d="M11.5 20.6 16 12l4.5 8.6"
        fill="none"
        stroke="#0b1b33"
        strokeOpacity="0.82"
        strokeWidth="2.2"
        strokeLinecap="round"
        strokeLinejoin="round"
      />
      <circle cx="16" cy="9.2" r="1.5" fill="#0b1b33" fillOpacity="0.82" />
    </svg>
  );
}