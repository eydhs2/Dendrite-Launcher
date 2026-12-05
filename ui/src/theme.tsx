import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { convertFileSrc } from "@tauri-apps/api/core";
import { getAccentColor } from "./api";

// ---------------------------------------------------------------------------
//  色彩引擎：sRGB ⇄ OKLab ⇄ OKLCH
//
//  为什么用 OKLCH 而不是 HSL：HSL 的"明度"不是感知亮度，用它生成色调会得到
//  蓝暗黄亮的失衡结果。OKLCH 近似感知均匀，按固定 L 取色可以得到稳定的对比度。
//
//  注意（P0-1 修复）：这里不再生成 M3 的 30 多个颜色角色。界面的表面/文字/边框/
//  语义色是**静态世界色**（ui/src/styles/tokens.css），运行时只负责「互动强调色」
//  的个性化（用户换主题色）与几条款式覆盖轴。任何计算失败都回退到 CSS 世界值，
//  绝不会把 undefined 写进 CSS 变量。
// ---------------------------------------------------------------------------

type Rgb = { r: number; g: number; b: number };
type Oklch = { l: number; c: number; h: number };

const toLinear = (channel: number): number => {
  const c = channel / 255;
  return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
};

const fromLinear = (value: number): number => {
  const v = value <= 0.0031308 ? value * 12.92 : 1.055 * Math.pow(value, 1 / 2.4) - 0.055;
  return Math.max(0, Math.min(255, Math.round(v * 255)));
};

export function hexToOklch(hex: string): Oklch {
  const normalized = hex.replace("#", "");
  const full =
    normalized.length === 3
      ? normalized
          .split("")
          .map((ch) => ch + ch)
          .join("")
      : normalized;
  const r = toLinear(parseInt(full.slice(0, 2), 16));
  const g = toLinear(parseInt(full.slice(2, 4), 16));
  const b = toLinear(parseInt(full.slice(4, 6), 16));

  const l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
  const m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
  const s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);

  const L = 0.2104542553 * l + 0.793617785 * m - 0.0040720468 * s;
  const a = 1.9779984951 * l - 2.428592205 * m + 0.4505937099 * s;
  const bb = 0.0259040371 * l + 0.7827717662 * m - 0.808675766 * s;

  const chroma = Math.sqrt(a * a + bb * bb);
  let hue = (Math.atan2(bb, a) * 180) / Math.PI;
  if (hue < 0) hue += 360;

  return { l: L, c: chroma, h: hue };
}

function oklchToRgbRaw({ l, c, h }: Oklch): Rgb {
  const hueRad = (h * Math.PI) / 180;
  const a = c * Math.cos(hueRad);
  const b = c * Math.sin(hueRad);

  const l_ = l + 0.3963377774 * a + 0.2158037573 * b;
  const m_ = l - 0.1055613458 * a - 0.0638541728 * b;
  const s_ = l - 0.0894841775 * a - 1.291485548 * b;

  const l3 = l_ * l_ * l_;
  const m3 = m_ * m_ * m_;
  const s3 = s_ * s_ * s_;

  return {
    r: 4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3,
    g: -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3,
    b: -0.0041960863 * l3 - 0.7034186147 * m3 + 1.707614701 * s3,
  };
}

const inGamut = ({ r, g, b }: Rgb): boolean =>
  r >= -0.001 && r <= 1.001 && g >= -0.001 && g <= 1.001 && b >= -0.001 && b <= 1.001;

/** 把 OKLCH 转成 sRGB 十六进制；超出色域时二分降低彩度。 */
export function oklchToHex(color: Oklch): string {
  let { c } = color;
  let rgb = oklchToRgbRaw({ ...color, c });

  if (!inGamut(rgb)) {
    let low = 0;
    let high = c;
    for (let i = 0; i < 18; i += 1) {
      const mid = (low + high) / 2;
      const candidate = oklchToRgbRaw({ ...color, c: mid });
      if (inGamut(candidate)) {
        low = mid;
        rgb = candidate;
      } else {
        high = mid;
      }
    }
  }

  const hex = (value: number) => fromLinear(value).toString(16).padStart(2, "0");
  return `#${hex(rgb.r)}${hex(rgb.g)}${hex(rgb.b)}`;
}

// ---------------------------------------------------------------------------
//  世界强调色：树突青（钻石青）
//
//  tokens.css 里写的是 WORLD-BRIEF 的固定值：
//    深色 accent #4FDCC0 / hover #63F2D2 / on-accent #05221A
//    浅色 accent #0E8F6C / hover #0B7A5C / 填充面 #0B7A5C / on-accent #FFFFFF
//
//  个性化「主题色」不改变表面/文字/边框/语义色，只把**强调色家族**按用户选的
//  色相重新着色：明度与彩度锁在世界值上，所以对比度与 3% 面积规则不会漂。默认
//  种子 = 世界强调色本身 → 不写任何覆盖，直接用 CSS 里的精确世界值。
// ---------------------------------------------------------------------------

/** 默认种子 = 树突青本身；选中它时不产生运行时覆盖。 */
export const DEFAULT_SEED = "#4FDCC0";

const ACCENT_SPEC = {
  dark: { l: 0.811, c: 0.127, hoverL: 0.875, hoverC: 0.132, solidL: 0.811, solidC: 0.127 },
  light: { l: 0.578, c: 0.115, hoverL: 0.516, hoverC: 0.102, solidL: 0.516, solidC: 0.102 },
} as const;

const HEX_PATTERN = /^#[0-9a-fA-F]{6}$/;

/** 由种子色推导「强调色家族」（只动色相，明度/彩度锁在世界值）。 */
export function deriveAccent(
  seed: string,
  scheme: "light" | "dark",
): { accent: string; accentHover: string; accentSolid: string; onAccent: string } | null {
  if (!HEX_PATTERN.test(seed)) return null;
  try {
    const { h } = hexToOklch(seed);
    if (!Number.isFinite(h)) return null;
    const spec = ACCENT_SPEC[scheme];
    const accent = oklchToHex({ l: spec.l, c: spec.c, h });
    const accentHover = oklchToHex({ l: spec.hoverL, c: spec.hoverC, h });
    const accentSolid = oklchToHex({ l: spec.solidL, c: spec.solidC, h });
    // 防御：任何一环算坏就整体放弃覆盖，回退到 CSS 世界值
    for (const value of [accent, accentHover, accentSolid]) {
      if (!HEX_PATTERN.test(value)) return null;
    }
    return {
      accent,
      accentHover,
      accentSolid,
      onAccent: scheme === "dark" ? "#05221A" : "#FFFFFF",
    };
  } catch {
    return null;
  }
}

// ---------------------------------------------------------------------------
//  外观设置
// ---------------------------------------------------------------------------

export type Scheme = "light" | "dark" | "system";
export type Density = "comfortable" | "compact";
/** 主题色来源：预设 / 自定义 / 跟随系统强调色。 */
export type ColorSource = "preset" | "custom" | "system";
/** 背景类型：无 / 内置壁纸 / 本地图片 / 网络图片。 */
export type BackgroundType = "none" | "builtin" | "custom" | "network";

export interface Appearance {
  scheme: Scheme;
  colorSource: ColorSource;
  /** 种子色（colorSource = preset/custom 时生效；system 时跟随系统强调色） */
  seed: string;
  backgroundType: BackgroundType;
  builtinBackground: string;
  /** 本地图片绝对路径（Tauri 内经 convertFileSrc 转换） */
  customBackgroundPath: string;
  networkBackgroundUrl: string;
  /** 背景遮暗 0 ~ 0.85 */
  backgroundDim: number;
  /** 背景模糊 0 ~ 24 px */
  backgroundBlur: number;

  /** 字体族（空 = 世界默认栈） */
  fontFamily: string;
  /** 字号缩放（设计系统规范值是 1；这是用户覆盖轴） */
  fontScale: number;
  density: Density;
  /** 形状缩放：0 = 直角，1 = 世界规范值（4/6/8/10），>1 = 用户放大 */
  shapeScale: number;
  /** 是否启用过渡动效 */
  motion: boolean;
  /** 导航样式：带文字 / 紧凑纯图标 */
  navStyle: "labeled" | "compact";
}

export interface SeedPreset {
  id: string;
  label: string;
  seed: string;
}

/**
 * 预设主题色（种子色）。
 *
 * 第一个是**世界强调色**（树突青）：它的取值与 WORLD-BRIEF / tokens.css 完全一致，
 * 选中时不会产生运行时覆盖。其余预设只改变强调色色相，表面层级与语义色保持不变。
 */
export const SEED_PRESETS: SeedPreset[] = [
  { id: "teal", label: "树突青", seed: DEFAULT_SEED },
  { id: "blue", label: "晴空蓝", seed: "#1A73E8" },
  { id: "purple", label: "Material 紫", seed: "#6750A4" },
  { id: "green", label: "草方块绿", seed: "#3F7A50" },
  { id: "orange", label: "熔岩橙", seed: "#C77400" },
  { id: "red", label: "红石红", seed: "#C0392B" },
  { id: "pink", label: "粉彩", seed: "#B3216E" },
  { id: "indigo", label: "下界靛", seed: "#3F51B5" },
  { id: "cyan", label: "湖蓝", seed: "#2596A8" },
  { id: "slate", label: "深板岩", seed: "#5E6B75" },
];

/** 内置壁纸（纯 CSS 渐变，零资源依赖）。 */
export interface BuiltinBackground {
  id: string;
  label: string;
  css: string;
}

export const BUILTIN_BACKGROUNDS: BuiltinBackground[] = [
  {
    id: "aurora",
    label: "极光",
    css: "radial-gradient(120% 90% at 85% 10%, #2dd4bf33 0%, transparent 60%), radial-gradient(100% 80% at 10% 90%, #6366f166 0%, transparent 65%), linear-gradient(135deg, #0f172a 0%, #134e4a 55%, #0f172a 100%)",
  },
  {
    id: "sunset",
    label: "黄昏",
    css: "radial-gradient(110% 80% at 15% 15%, #f59e0b44 0%, transparent 60%), radial-gradient(120% 90% at 90% 85%, #db277755 0%, transparent 62%), linear-gradient(150deg, #1c1917 0%, #7c2d12 70%, #1c1917 100%)",
  },
  {
    id: "meadow",
    label: "草甸",
    css: "radial-gradient(110% 80% at 80% 12%, #84cc1640 0%, transparent 58%), radial-gradient(100% 80% at 12% 88%, #0d948855 0%, transparent 60%), linear-gradient(140deg, #052e16 0%, #14532d 60%, #052e16 100%)",
  },
  {
    id: "dusk",
    label: "暮色",
    css: "radial-gradient(120% 90% at 88% 20%, #8b5cf644 0%, transparent 60%), radial-gradient(110% 85% at 8% 85%, #1d4ed855 0%, transparent 65%), linear-gradient(135deg, #0b1120 0%, #1e1b4b 70%, #0b1120 100%)",
  },
  {
    id: "mono",
    label: "玄石",
    css: "radial-gradient(120% 90% at 85% 12%, #94a3b833 0%, transparent 58%), linear-gradient(160deg, #0f172a 0%, #334155 65%, #0f172a 100%)",
  },
  {
    id: "sakura",
    label: "樱色",
    css: "radial-gradient(110% 85% at 82% 15%, #f472b644 0%, transparent 60%), radial-gradient(110% 85% at 12% 88%, #fb718544 0%, transparent 62%), linear-gradient(140deg, #1f1119 0%, #701a3f 68%, #1f1119 100%)",
  },
];

/** 字体选项（font-family 的完整值；空串 = 世界默认栈）。 */
export const FONT_OPTIONS: { id: string; label: string; value: string }[] = [
  { id: "default", label: "系统默认", value: "" },
  {
    id: "segoe",
    label: "Segoe UI",
    value: '"Segoe UI Variable Text", "Segoe UI", sans-serif',
  },
  {
    id: "yahei",
    label: "微软雅黑",
    value: '"Microsoft YaHei UI", "Microsoft YaHei", sans-serif',
  },
  {
    id: "noto",
    label: "思源黑体",
    value: '"Noto Sans SC", "Source Han Sans SC", sans-serif',
  },
  {
    id: "simhei",
    label: "黑体",
    value: 'SimHei, "Heiti SC", sans-serif',
  },
  {
    id: "kai",
    label: "楷体",
    value: 'KaiTi, "Kaiti SC", STKaiti, serif',
  },
];

/**
 * 默认外观：**深色 + 石墨仪器世界**。
 *
 * 深色是这个产品的主场景（开游戏前扫一眼、开游戏后挂着）；浅色仍可在设置里切。
 * 主题色默认树突青；背景默认无（世界要求安静的石墨台面）。
 * 所有数值都是「用户覆盖轴」的 100%，不是设计系统规范值——规范值在 tokens.css。
 */
export const DEFAULT_APPEARANCE: Appearance = {
  scheme: "dark",
  colorSource: "preset",
  seed: DEFAULT_SEED,
  backgroundType: "none",
  builtinBackground: BUILTIN_BACKGROUNDS[0].id,
  customBackgroundPath: "",
  networkBackgroundUrl: "",
  backgroundDim: 0.45,
  backgroundBlur: 0,
  fontFamily: "",
  fontScale: 1,
  density: "comfortable",
  shapeScale: 1,
  motion: true,
  navStyle: "labeled",
};

const STORAGE_KEY = "dendrite.appearance.v3";
const LEGACY_STORAGE_KEYS = ["dendrite.appearance.v2", "dendrite.appearance.v1"];

function loadAppearance(): Appearance {
  const load = (raw: string | null): Appearance | null => {
    if (!raw) return null;
    try {
      const parsed = JSON.parse(raw) as Partial<Appearance>;
      const { backgroundType, builtinBackground, customBackgroundPath, networkBackgroundUrl } =
        parsed;
      return {
        ...DEFAULT_APPEARANCE,
        ...parsed,
        backgroundType: backgroundType ?? DEFAULT_APPEARANCE.backgroundType,
        builtinBackground: builtinBackground ?? DEFAULT_APPEARANCE.builtinBackground,
        customBackgroundPath: customBackgroundPath ?? DEFAULT_APPEARANCE.customBackgroundPath,
        networkBackgroundUrl: networkBackgroundUrl ?? DEFAULT_APPEARANCE.networkBackgroundUrl,
      };
    } catch {
      return null;
    }
  };

  for (const key of [STORAGE_KEY, ...LEGACY_STORAGE_KEYS]) {
    const loaded = load(localStorage.getItem(key));
    if (loaded) return loaded;
  }
  return DEFAULT_APPEARANCE;
}

function resolveScheme(scheme: Scheme): "light" | "dark" {
  if (scheme !== "system") return scheme;
  return window.matchMedia?.("(prefers-color-scheme: light)").matches ? "light" : "dark";
}

/** 把本地路径转成 WebView 可显示的 URL（浏览器预览环境返回空）。 */
export function resolveFileUrl(path: string): string {
  if (!path) return "";
  try {
    return convertFileSrc(path);
  } catch {
    return "";
  }
}

/** 计算背景层的样式（背景类型 → CSS）。 */
export function resolveBackgroundStyle(appearance: Appearance): {
  image: string | null;
  dim: number;
  blur: number;
} {
  switch (appearance.backgroundType) {
    case "builtin": {
      const preset = BUILTIN_BACKGROUNDS.find(
        (item) => item.id === appearance.builtinBackground,
      );
      return preset
        ? { image: preset.css, dim: 0, blur: 0 }
        : { image: null, dim: 0, blur: 0 };
    }
    case "custom": {
      const url = resolveFileUrl(appearance.customBackgroundPath);
      return url
        ? { image: `url("${url}")`, dim: appearance.backgroundDim, blur: appearance.backgroundBlur }
        : { image: null, dim: 0, blur: 0 };
    }
    case "network": {
      const url = appearance.networkBackgroundUrl.trim();
      return /^https?:\/\//.test(url)
        ? { image: `url("${url}")`, dim: appearance.backgroundDim, blur: appearance.backgroundBlur }
        : { image: null, dim: 0, blur: 0 };
    }
    default:
      return { image: null, dim: 0, blur: 0 };
  }
}

/** 数字/字符串 → CSS 变量值；空值直接跳过（任何角色都不许变成 "undefined"）。 */
function setVar(root: HTMLElement, name: string, value: string | number | null | undefined) {
  if (value === null || value === undefined) return;
  const text = typeof value === "number" ? String(value) : value;
  if (!text || /^(undefined|null|NaN)$/i.test(text)) return;
  root.style.setProperty(name, text);
}

function removeVar(root: HTMLElement, name: string) {
  root.style.removeProperty(name);
}

/** 把外观设置写入 CSS 变量（只写覆盖轴，颜色世界值静留在 tokens.css）。 */
function applyAppearance(appearance: Appearance, accentSeed: string) {
  const root = document.documentElement;
  const resolved = resolveScheme(appearance.scheme);

  // —— 个性化覆盖轴 ——
  setVar(root, "--ds-font-scale", appearance.fontScale);
  setVar(root, "--ds-density", appearance.density === "compact" ? 0.82 : 1);
  setVar(root, "--ds-radius-scale", appearance.shapeScale);
  setVar(root, "--ds-motion", appearance.motion ? 1 : 0);
  if (appearance.fontFamily) setVar(root, "--ds-font-ui", appearance.fontFamily);
  else removeVar(root, "--ds-font-ui");

  // —— 背景壁纸 ——
  const background = resolveBackgroundStyle(appearance);
  setVar(root, "--ds-bg-image", background.image ?? "none");
  setVar(root, "--ds-bg-dim", background.dim);
  setVar(root, "--ds-bg-blur", `${background.blur}px`);

  // —— 强调色：默认世界值不覆盖，用户换色才推导 ——
  const accent = accentSeed === DEFAULT_SEED ? null : deriveAccent(accentSeed, resolved);
  if (accent) {
    setVar(root, "--ds-accent", accent.accent);
    setVar(root, "--ds-accent-hover", accent.accentHover);
    setVar(root, "--ds-accent-solid", accent.accentSolid);
    setVar(root, "--ds-on-accent", accent.onAccent);
  } else {
    for (const name of ["--ds-accent", "--ds-accent-hover", "--ds-accent-solid", "--ds-on-accent"]) {
      removeVar(root, name);
    }
  }

  root.dataset.scheme = resolved;
  root.dataset.hasBackground = appearance.backgroundType !== "none" ? "true" : "false";
  // 让原生滚动条与表单控件跟随主题
  root.style.colorScheme = resolved;
}

// ---------------------------------------------------------------------------

interface ThemeContextValue {
  appearance: Appearance;
  update: (patch: Partial<Appearance>) => void;
  reset: () => void;
  resolvedScheme: "light" | "dark";
  /** 跟随系统主题色时解析到的强调色（不可用环境为 null） */
  systemAccent: string | null;
}

const ThemeContext = createContext<ThemeContextValue | null>(null);

export function ThemeProvider({ children }: { children: ReactNode }) {
  const [appearance, setAppearance] = useState<Appearance>(loadAppearance);
  const [systemAccent, setSystemAccent] = useState<string | null>(null);

  // 「跟随系统主题色」：读取 Windows 强调色（其它平台暂不支持，回退默认）
  useEffect(() => {
    let cancelled = false;
    getAccentColor()
      .then((accent) => {
        if (!cancelled && accent) setSystemAccent(accent);
      })
      .catch(() => {
        // 浏览器预览 / 非 Windows 平台：忽略
      });
    return () => {
      cancelled = true;
    };
  }, []);

  // 主题色来源生效值：system 用强调色，其它用自定义种子
  const effectiveSeed =
    appearance.colorSource === "system" && systemAccent ? systemAccent : appearance.seed;

  useEffect(() => {
    applyAppearance(appearance, effectiveSeed);
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(appearance));
    } catch {
      // 隐私模式等场景下写入失败，忽略即可
    }
  }, [appearance, effectiveSeed]);

  // 「跟随系统」时监听系统外观变化
  useEffect(() => {
    if (appearance.scheme !== "system") return;
    const query = window.matchMedia("(prefers-color-scheme: light)");
    const handler = () => applyAppearance(appearance, effectiveSeed);
    query.addEventListener("change", handler);
    return () => query.removeEventListener("change", handler);
  }, [appearance, effectiveSeed]);

  const value = useMemo<ThemeContextValue>(
    () => ({
      appearance,
      update: (patch) => setAppearance((current) => ({ ...current, ...patch })),
      reset: () => setAppearance(DEFAULT_APPEARANCE),
      resolvedScheme: resolveScheme(appearance.scheme),
      systemAccent,
    }),
    [appearance, systemAccent],
  );

  return <ThemeContext.Provider value={value}>{children}</ThemeContext.Provider>;
}

export function useTheme(): ThemeContextValue {
  const value = useContext(ThemeContext);
  if (!value) throw new Error("useTheme 必须在 ThemeProvider 内使用");
  return value;
}
