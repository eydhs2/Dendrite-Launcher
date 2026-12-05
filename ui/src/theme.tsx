import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { convertFileSrc } from "@tauri-apps/api/core";
import { getAccentColor } from "./api";

// ---------------------------------------------------------------------------
//  色彩引擎：sRGB ⇄ OKLab ⇄ OKLCH
//
//  为什么用 OKLCH 而不是 HSL：HSL 的"明度"不是感知亮度，用它生成色调板会得到
//  蓝暗黄亮的失衡结果。OKLCH 近似感知均匀，按固定 L 取色能得到与 Material 3
//  一致的色调阶梯（tone 0/10/…/100）。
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
//  M3 色调板
// ---------------------------------------------------------------------------

/** 生成 0~100 的色调阶梯。彩度随明度两端收敛，避免极暗/极亮处失真。 */
function tonalPalette(hue: number, chroma: number, weights: Record<number, number>) {
  const palette: Record<number, string> = {};
  for (const [toneKey, tone] of Object.entries(weights)) {
    // 两端压低彩度，中间保持，得到 Material 式的柔和过渡
    const taper = 1 - Math.pow(Math.abs(tone - 50) / 50, 2.2) * 0.72;
    palette[Number(toneKey)] = oklchToHex({
      l: tone / 100,
      c: Math.max(0, chroma * taper),
      h: hue,
    });
  }
  return palette;
}

const TONES = [0, 10, 20, 30, 40, 50, 60, 70, 80, 90, 95, 99, 100] as const;
const toneWeights = Object.fromEntries(TONES.map((t) => [t, t])) as Record<number, number>;

/** 一套完整的 M3 颜色角色。 */
export interface ColorRoles {
  primary: string;
  onPrimary: string;
  primaryContainer: string;
  onPrimaryContainer: string;
  secondary: string;
  onSecondary: string;
  secondaryContainer: string;
  onSecondaryContainer: string;
  tertiary: string;
  onTertiary: string;
  tertiaryContainer: string;
  onTertiaryContainer: string;
  error: string;
  onError: string;
  errorContainer: string;
  onErrorContainer: string;
  surface: string;
  onSurface: string;
  onSurfaceVariant: string;
  surfaceDim: string;
  surfaceBright: string;
  surfaceContainerLowest: string;
  surfaceContainerLow: string;
  surfaceContainer: string;
  surfaceContainerHigh: string;
  surfaceContainerHighest: string;
  outline: string;
  outlineVariant: string;
  inverseSurface: string;
  inverseOnSurface: string;
  inversePrimary: string;
  scrim: string;
}

/**
 * 由种子色推导整套颜色角色。
 *
 * @param seed   种子色（HEX）
 * @param scheme light / dark
 */
export function deriveRoles(seed: string, scheme: "light" | "dark"): ColorRoles {
  const { c, h } = hexToOklch(seed);
  const primaryChroma = Math.max(0.055, Math.min(0.16, c * 1.15));
  const neutralChroma = Math.max(0.004, c * 0.045);

  const primary = tonalPalette(h, primaryChroma, toneWeights);
  const secondary = tonalPalette(h, primaryChroma * 0.42, toneWeights);
  const tertiary = tonalPalette((h + 60) % 360, primaryChroma * 0.72, toneWeights);
  const neutral = tonalPalette(h, neutralChroma, toneWeights);
  const neutralVariant = tonalPalette(h, neutralChroma * 3.4, toneWeights);
  // 错误色用固定红相，保持语义稳定
  const error = tonalPalette(25, 0.16, toneWeights);

  if (scheme === "light") {
    return {
      primary: primary[40],
      onPrimary: primary[100],
      primaryContainer: primary[90],
      onPrimaryContainer: primary[10],
      secondary: secondary[40],
      onSecondary: secondary[100],
      secondaryContainer: secondary[90],
      onSecondaryContainer: secondary[10],
      tertiary: tertiary[40],
      onTertiary: tertiary[100],
      tertiaryContainer: tertiary[90],
      onTertiaryContainer: tertiary[10],
      error: error[40],
      onError: error[100],
      errorContainer: error[90],
      onErrorContainer: error[10],
      surface: neutral[99],
      onSurface: neutral[10],
      onSurfaceVariant: neutralVariant[30],
      surfaceDim: neutral[87],
      surfaceBright: neutral[98],
      surfaceContainerLowest: "#ffffff",
      surfaceContainerLow: neutral[96],
      surfaceContainer: neutral[94],
      surfaceContainerHigh: neutral[92],
      surfaceContainerHighest: neutral[90],
      outline: neutralVariant[50],
      outlineVariant: neutralVariant[80],
      inverseSurface: neutral[20],
      inverseOnSurface: neutral[95],
      inversePrimary: primary[80],
      scrim: "#000000",
    };
  }

  return {
    primary: primary[80],
    onPrimary: primary[20],
    primaryContainer: primary[30],
    onPrimaryContainer: primary[90],
    secondary: secondary[80],
    onSecondary: secondary[20],
    secondaryContainer: secondary[30],
    onSecondaryContainer: secondary[90],
    tertiary: tertiary[80],
    onTertiary: tertiary[20],
    tertiaryContainer: tertiary[30],
    onTertiaryContainer: tertiary[90],
    error: error[80],
    onError: error[20],
    errorContainer: error[30],
    onErrorContainer: error[90],
    surface: neutral[6],
    onSurface: neutral[90],
    onSurfaceVariant: neutralVariant[80],
    surfaceDim: neutral[6],
    surfaceBright: neutral[24],
    surfaceContainerLowest: neutral[4],
    surfaceContainerLow: neutral[10],
    surfaceContainer: neutral[12],
    surfaceContainerHigh: neutral[17],
    surfaceContainerHighest: neutral[22],
    outline: neutralVariant[60],
    outlineVariant: neutralVariant[30],
    inverseSurface: neutral[90],
    inverseOnSurface: neutral[20],
    inversePrimary: primary[40],
    scrim: "#000000",
  };
}

/** 颜色角色 → CSS 变量名。 */
const CSS_KEYS: Record<keyof ColorRoles, string> = {
  primary: "md-primary",
  onPrimary: "md-on-primary",
  primaryContainer: "md-primary-container",
  onPrimaryContainer: "md-on-primary-container",
  secondary: "md-secondary",
  onSecondary: "md-on-secondary",
  secondaryContainer: "md-secondary-container",
  onSecondaryContainer: "md-on-secondary-container",
  tertiary: "md-tertiary",
  onTertiary: "md-on-tertiary",
  tertiaryContainer: "md-tertiary-container",
  onTertiaryContainer: "md-on-tertiary-container",
  error: "md-error",
  onError: "md-on-error",
  errorContainer: "md-error-container",
  onErrorContainer: "md-on-error-container",
  surface: "md-surface",
  onSurface: "md-on-surface",
  onSurfaceVariant: "md-on-surface-variant",
  surfaceDim: "md-surface-dim",
  surfaceBright: "md-surface-bright",
  surfaceContainerLowest: "md-surface-container-lowest",
  surfaceContainerLow: "md-surface-container-low",
  surfaceContainer: "md-surface-container",
  surfaceContainerHigh: "md-surface-container-high",
  surfaceContainerHighest: "md-surface-container-highest",
  outline: "md-outline",
  outlineVariant: "md-outline-variant",
  inverseSurface: "md-inverse-surface",
  inverseOnSurface: "md-inverse-on-surface",
  inversePrimary: "md-inverse-primary",
  scrim: "md-scrim",
};

// ---------------------------------------------------------------------------
//  外观设置（HMCL 级别的高度自定义）
// ---------------------------------------------------------------------------

export type Scheme = "light" | "dark" | "system";
export type Density = "comfortable" | "compact";
/** 主题色来源：预设 / 自定义 / 跟随系统强调色（HMCL 的 ThemeColorType 子集）。 */
export type ColorSource = "preset" | "custom" | "system";
/** 背景类型：无 / 内置壁纸 / 本地图片 / 网络图片（HMCL 的 BackgroundType 子集）。 */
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

  /** 字体族（空 = 系统默认栈） */
  fontFamily: string;
  /** 字号缩放 */
  fontScale: number;
  density: Density;
  /** 形状缩放：0 = 直角，1 = M3 默认，1.5 = 更圆润 */
  shapeScale: number;
  /** 是否启用页面切换与元素动效 */
  motion: boolean;
  /** 导航样式：带文字 / 紧凑纯图标 */
  navStyle: "labeled" | "compact";
}

export interface SeedPreset {
  id: string;
  label: string;
  seed: string;
}

/** 预设主题色（种子色）。 */
export const SEED_PRESETS: SeedPreset[] = [
  { id: "blue", label: "晴空蓝", seed: "#1A73E8" },
  { id: "purple", label: " Material 紫", seed: "#6750A4" },
  { id: "green", label: "草方块绿", seed: "#3F7A50" },
  { id: "teal", label: "青金石", seed: "#00696D" },
  { id: "orange", label: "熔岩橙", seed: "#C77400" },
  { id: "red", label: "红石红", seed: "#C0392B" },
  { id: "pink", label: "粉彩", seed: "#B3216E" },
  { id: "indigo", label: "下界靛", seed: "#3F51B5" },
  { id: "cyan", label: "钻石青", seed: "#2596A8" },
  { id: "slate", label: "深板岩", seed: "#5E6B75" },
];

/** 内置壁纸（纯 CSS 渐变，零资源依赖，兼顾浅/深两种主题模式）。 */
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

/** 字体选项（font-family 的完整值；空串 = 系统默认栈）。 */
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
 * 默认外观：**深色 + 内容平台式排版**。
 *
 * 为什么默认深色：这个启动器的主场景是"开游戏前扫一眼、开游戏后挂着"，
 * 深色在长时间停留和游戏窗口切换时不刺眼；浅色仍可在设置里切回，
 * 所以不是把浅色砍掉，只是换了出厂值。
 *
 * 种子色换成"青柠玻璃"（teal 系）而不是默认蓝：内容平台那一类界面的主色
 * 通常更中性，蓝色留给"主操作按钮"，避免整页都是蓝。
 */
export const DEFAULT_APPEARANCE: Appearance = {
  scheme: "dark",
  colorSource: "preset",
  seed: SEED_PRESETS.find((preset) => preset.id === "teal")?.seed ?? SEED_PRESETS[0].seed,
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

const STORAGE_KEY = "dendrite.appearance.v2";
const LEGACY_STORAGE_KEY = "dendrite.appearance.v1";

function loadAppearance(): Appearance {
  const load = (raw: string | null): Appearance | null => {
    if (!raw) return null;
    try {
      const parsed = JSON.parse(raw) as Partial<Appearance>;
      // 背景对象整体覆盖，避免旧结构字段残留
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

  return (
    load(localStorage.getItem(STORAGE_KEY)) ??
    load(localStorage.getItem(LEGACY_STORAGE_KEY)) ??
    DEFAULT_APPEARANCE
  );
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

/** 把外观设置写入 CSS 变量。 */
function applyAppearance(appearance: Appearance) {
  const root = document.documentElement;
  const resolved = resolveScheme(appearance.scheme);
  const roles = deriveRoles(appearance.seed, resolved);

  for (const [role, cssName] of Object.entries(CSS_KEYS)) {
    root.style.setProperty(`--${cssName}`, roles[role as keyof ColorRoles]);
  }

  // 形状：M3 的形状阶梯按比例缩放
  const scale = appearance.shapeScale;
  root.style.setProperty("--md-shape-xs", `${(4 * scale).toFixed(1)}px`);
  root.style.setProperty("--md-shape-sm", `${(8 * scale).toFixed(1)}px`);
  root.style.setProperty("--md-shape-md", `${(12 * scale).toFixed(1)}px`);
  root.style.setProperty("--md-shape-lg", `${(16 * scale).toFixed(1)}px`);
  root.style.setProperty("--md-shape-xl", `${(28 * scale).toFixed(1)}px`);

  root.style.setProperty("--md-density", appearance.density === "compact" ? "0.82" : "1");
  root.style.setProperty("--md-font-scale", String(appearance.fontScale));
  root.style.setProperty("--md-motion", appearance.motion ? "1" : "0");
  root.style.setProperty("--app-font", appearance.fontFamily || DEFAULT_FONT_STACK);

  const background = resolveBackgroundStyle(appearance);
  root.style.setProperty("--app-bg-image", background.image ?? "none");
  root.style.setProperty("--app-bg-dim", String(background.dim));
  root.style.setProperty("--app-bg-blur", `${background.blur}px`);
  root.dataset.scheme = resolved;
  root.dataset.hasBackground = appearance.backgroundType !== "none" ? "true" : "false";
  // 让原生滚动条与表单控件跟随主题
  root.style.colorScheme = resolved;
}

const DEFAULT_FONT_STACK =
  '"Segoe UI Variable Text", "Segoe UI", -apple-system, BlinkMacSystemFont, "PingFang SC", "Microsoft YaHei UI", "Noto Sans SC", sans-serif';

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
    applyAppearance({ ...appearance, seed: effectiveSeed });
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
    const handler = () => applyAppearance({ ...appearance, seed: effectiveSeed });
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
