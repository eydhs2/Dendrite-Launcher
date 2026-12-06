/**
 * 内置壁纸 —— **全部由 CSS / SVG 生成**（零外链图片）。
 * ---------------------------------------------------------------------------
 * REFINED-MATRIX §6.5 的硬要求：
 *   · 6 张内置背景分别是：径向渐变 / 网格 / feTurbulence 噪点 / 像素点阵 /
 *     等高线 / 树突线稿；
 *   · 不随包分发第三方图片（版权可控），单张 < 2 KB，**跟随强调色与深浅变化**；
 *   · 真实照片只允许用户本地导入。
 *
 * 跟随强调色的办法：调用方把当前**解析后的强调色 HEX**（不是 CSS 变量）传进来，
 * 这里把它混进透明度后拼进 CSS / SVG data URI。切强调色或深浅时 theme.tsx 会
 * 重新构建一次字符串，所以不需要在 SVG 里做变量（data URI 里也用不了 var()）。
 *
 * 本文件**零 import**：`scripts/ui-check.mjs` 会在 Node 里直接 transpile 它，
 * 断言「6 张内置背景都在、每张 ≤2 KB、不含 http(s) 外链」。
 */

export type ThemeScheme = "light" | "dark";

export interface BuiltinBackground {
  id: string;
  /** 文案 key（模块级常量只存 key，渲染期 t()） */
  labelKey:
    | "theme.bgRadial"
    | "theme.bgGrid"
    | "theme.bgNoise"
    | "theme.bgPixels"
    | "theme.bgContour"
    | "theme.bgDendrite";
}

export const BUILTIN_BACKGROUNDS: BuiltinBackground[] = [
  { id: "radial", labelKey: "theme.bgRadial" },
  { id: "grid", labelKey: "theme.bgGrid" },
  { id: "noise", labelKey: "theme.bgNoise" },
  { id: "pixels", labelKey: "theme.bgPixels" },
  { id: "contour", labelKey: "theme.bgContour" },
  { id: "dendrite", labelKey: "theme.bgDendrite" },
];

/** 壁纸层的渲染参数（theme.tsx 写到 .app-bg 的 inline style）。 */
export interface BackgroundRender {
  image: string;
  size: string;
  repeat: string;
  position: string;
}

/** 上限：内置背景单张 < 2 KB（ui-check 会断言）。 */
export const BUILTIN_BACKGROUND_MAX_BYTES = 2048;

// ---------------------------------------------------------------------------
//  工具
// ---------------------------------------------------------------------------

/** `#RRGGBB` → `rgb(r g b / alpha)`；只有 6 位 HEX 会进来（来自 deriveAccent / 常量）。 */
function rgba(hex: string, alpha: number): string {
  const value = hex.replace("#", "");
  const r = Number.parseInt(value.slice(0, 2), 16);
  const g = Number.parseInt(value.slice(2, 4), 16);
  const b = Number.parseInt(value.slice(4, 6), 16);
  return `rgb(${r} ${g} ${b} / ${alpha})`;
}

/** SVG → 紧凑的 data URI（encodeURIComponent 保证引号/井号安全）。 */
function svgUrl(svg: string): string {
  return `url("data:image/svg+xml,${encodeURIComponent(svg)}")`;
}

interface Palette {
  accent: string;
  base: [string, string, string];
  ink: string;
  inkSoft: string;
}

function palette(scheme: ThemeScheme, accent: string): Palette {
  if (scheme === "light") {
    return {
      accent,
      base: ["#f7f8fa", "#eceff3", "#f4f5f7"],
      ink: "#1f2328",
      inkSoft: "rgb(31 35 40 / 0.07)",
    };
  }
  return {
    accent,
    base: ["#0d0f12", "#14181d", "#0b0d10"],
    ink: "#ffffff",
    inkSoft: "rgb(255 255 255 / 0.06)",
  };
}

// ---------------------------------------------------------------------------
//  6 张内置背景
// ---------------------------------------------------------------------------

/** 1 · 径向渐变：两层强调色光晕 + 基础渐变，最安静的一张。 */
function radial(p: Palette): BackgroundRender {
  return {
    image: [
      `radial-gradient(120% 90% at 82% 4%, ${rgba(p.accent, 0.24)} 0%, transparent 58%)`,
      `radial-gradient(90% 80% at 8% 98%, ${rgba(p.accent, 0.1)} 0%, transparent 62%)`,
      `linear-gradient(162deg, ${p.base[0]} 0%, ${p.base[1]} 52%, ${p.base[2]} 100%)`,
    ].join(", "),
    size: "auto",
    repeat: "no-repeat",
    position: "center",
  };
}

/** 2 · 网格：repeating-linear-gradient 画 40px 细网格（不需要 background-size）。 */
function grid(p: Palette): BackgroundRender {
  const line = p.inkSoft;
  return {
    image: [
      `repeating-linear-gradient(90deg, ${line} 0 1px, transparent 1px 40px)`,
      `repeating-linear-gradient(0deg, ${line} 0 1px, transparent 1px 40px)`,
      `radial-gradient(120% 80% at 78% 0%, ${rgba(p.accent, 0.18)} 0%, transparent 62%)`,
      `linear-gradient(165deg, ${p.base[0]} 0%, ${p.base[1]} 58%, ${p.base[2]} 100%)`,
    ].join(", "),
    size: "auto",
    repeat: "no-repeat",
    position: "center",
  };
}

/** 3 · 噪点：SVG feTurbulence 生成胶片颗粒（240×240 平铺）。 */
function noise(p: Palette): BackgroundRender {
  const speck = p.ink === "#ffffff" ? "#ffffff" : "#000000";
  const opacity = p.ink === "#ffffff" ? 0.16 : 0.1;
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" width="240" height="240">` +
    `<filter id="n"><feTurbulence type="fractalNoise" baseFrequency=".9" numOctaves="2" stitchTiles="stitch"/>` +
    `<feColorMatrix type="matrix" values="0 0 0 0 ${speck === "#ffffff" ? 1 : 0} 0 0 0 0 ${speck === "#ffffff" ? 1 : 0} 0 0 0 0 ${speck === "#ffffff" ? 1 : 0} 0 0 0 .9 0"/>` +
    `</filter><rect width="240" height="240" filter="url(#n)" opacity="${opacity}"/></svg>`;
  return {
    image: [
      svgUrl(svg),
      `radial-gradient(110% 85% at 80% 6%, ${rgba(p.accent, 0.2)} 0%, transparent 60%)`,
      `linear-gradient(168deg, ${p.base[0]} 0%, ${p.base[1]} 60%, ${p.base[2]} 100%)`,
    ].join(", "),
    size: "240px 240px, auto, auto",
    repeat: "repeat, no-repeat, no-repeat",
    position: "center",
  };
}

/** 4 · 像素点阵：SVG path 画 8×8 离散方块，按 32px 平铺（Minecraft 的方块语言）。 */
function pixels(p: Palette): BackgroundRender {
  const rect = p.ink === "#ffffff" ? "#ffffff" : "#000000";
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" width="32" height="32">` +
    `<path d="M2 2h6v6H2zm14 0h6v6h-6zM8 12h6v6H8zm14 8h6v6h-6zM2 22h6v6H2zM18 24h6v6h-6z" fill="${rect}" opacity="${p.ink === "#ffffff" ? 0.09 : 0.07}"/>` +
    `</svg>`;
  return {
    image: [
      svgUrl(svg),
      `radial-gradient(120% 80% at 18% 0%, ${rgba(p.accent, 0.16)} 0%, transparent 58%)`,
      `linear-gradient(160deg, ${p.base[0]} 0%, ${p.base[1]} 55%, ${p.base[2]} 100%)`,
    ].join(", "),
    size: "32px 32px, auto, auto",
    repeat: "repeat, no-repeat, no-repeat",
    position: "center",
  };
}

/** 5 · 等高线：SVG 四条 C 曲线（仪器刻度感），强调色描边。 */
function contour(p: Palette): BackgroundRender {
  const stroke = p.ink === "#ffffff" ? rgba("#ffffff", 0.1) : rgba("#000000", 0.09);
  const accent = rgba(p.accent, 0.22);
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 800 500" preserveAspectRatio="xMidYMid slice" fill="none" stroke-width="1.25">` +
    `<g stroke="${stroke}">` +
    `<path d="M-40 300C120 240 230 350 380 270S630 150 840 210"/>` +
    `<path d="M-40 360C120 300 220 420 380 340S620 220 840 280"/>` +
    `<path d="M-40 420C140 360 240 480 400 400S640 280 840 340"/>` +
    `</g><path d="M-40 480C150 420 260 540 420 460S650 350 840 410" stroke="${accent}"/>` +
    `</svg>`;
  return {
    image: [
      svgUrl(svg),
      `radial-gradient(100% 80% at 12% 90%, ${rgba(p.accent, 0.12)} 0%, transparent 60%)`,
      `linear-gradient(172deg, ${p.base[0]} 0%, ${p.base[1]} 58%, ${p.base[2]} 100%)`,
    ].join(", "),
    size: "cover, auto, auto",
    repeat: "no-repeat, no-repeat, no-repeat",
    position: "center",
  };
}

/** 6 · 树突线稿：分叉线条 + 一个强调色节点（品牌母题「信号沿分支传递」的静态形态）。 */
function dendrite(p: Palette): BackgroundRender {
  const stroke = p.ink === "#ffffff" ? rgba("#ffffff", 0.1) : rgba("#000000", 0.08);
  const strokeSoft = p.ink === "#ffffff" ? rgba("#ffffff", 0.06) : rgba("#000000", 0.05);
  const accent = rgba(p.accent, 0.45);
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 800 600" preserveAspectRatio="xMidYMid slice" fill="none" stroke-linecap="round">` +
    `<g stroke="${stroke}" stroke-width="2">` +
    `<path d="M180 520C260 470 300 410 340 330M340 330C380 250 470 210 560 200M340 330C360 400 430 450 520 470"/>` +
    `<path d="M560 200C610 150 690 130 760 130M560 200C590 250 650 280 710 290M520 470C560 500 620 510 680 500"/>` +
    `</g><g stroke="${strokeSoft}" stroke-width="1.25">` +
    `<path d="M760 130l26-20M710 290l30 12M680 500l30 18M180 520l-34 18"/>` +
    `</g><circle cx="340" cy="330" r="5" fill="${accent}"/><circle cx="560" cy="200" r="3.5" fill="${accent}"/>` +
    `<circle cx="520" cy="470" r="3" fill="${accent}"/>` +
    `</svg>`;
  return {
    image: [
      svgUrl(svg),
      `radial-gradient(90% 80% at 20% 100%, ${rgba(p.accent, 0.12)} 0%, transparent 58%)`,
      `linear-gradient(175deg, ${p.base[0]} 0%, ${p.base[1]} 54%, ${p.base[2]} 100%)`,
    ].join(", "),
    size: "cover, auto, auto",
    repeat: "no-repeat, no-repeat, no-repeat",
    position: "center",
  };
}

const BUILDERS: Record<string, (palette: Palette) => BackgroundRender> = {
  radial,
  grid,
  noise,
  pixels,
  contour,
  dendrite,
};

/**
 * 构建某张内置背景的渲染参数。
 *
 * @param id      背景 id（BUILTIN_BACKGROUNDS 之一）
 * @param scheme  解析后的明暗（深色/浅色各一套底色与墨色）
 * @param accent  解析后的强调色 HEX（强调色家族里信号色的最终值）
 */
export function buildBuiltinBackground(
  id: string,
  scheme: ThemeScheme,
  accent: string,
): BackgroundRender | null {
  const builder = BUILDERS[id];
  if (!builder) return null;
  return builder(palette(scheme, accent));
}
