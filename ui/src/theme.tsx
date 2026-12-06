import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { convertFileSrc } from "@tauri-apps/api/core";
import { getAccentColor } from "./api";
import type { MessageKey } from "./i18n";
import { BUILTIN_BACKGROUNDS, buildBuiltinBackground, type ThemeScheme } from "./themes/backgrounds";
import { builtinPackVars, isBuiltinThemePack } from "./themes/builtin";
import { checkThemeVar, THEME_VAR_WHITELIST } from "./themes/manifest";

// ---------------------------------------------------------------------------
//  色彩引擎：sRGB ⇄ OKLab ⇄ OKLCH
//
//  为什么用 OKLCH 而不是 HSL：HSL 的"明度"不是感知亮度，用它生成色调会得到
//  蓝暗黄亮的失衡结果。OKLCH 近似感知均匀，按固定 L 取色可以得到稳定的对比度。
//
//  注意（P0-1 修复）：这里不再生成 M3 的 30 多个颜色角色。界面的表面/文字/边框/
//  语义色是**静态世界色**（ui/src/styles/tokens.css），运行时只负责「互动强调色」
//  的个性化（用户换主题色）、几条款式覆盖轴与**外观资源包声明的变量**。
//  任何计算失败都回退到 CSS 世界值，绝不会把 undefined 写进 CSS 变量。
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
//  世界强调色：Fluent 品牌蓝（brandWeb ramp）
//
//  tokens.css 里写的是 Fluent 官方值：
//    深色  信号 #479EF5（brand[100]）/ 填充 #115EA3（brand[70]）/
//          填充 hover #0F6CBD（brand[80]）/ 填充 pressed #0C3B5E（brand[40]）
//    浅色  信号与填充 #0F6CBD（brand[80]）/ 填充 hover #115EA3（brand[70]）/
//          填充 pressed #0C3B5E / 文字强调 #115EA3
//
//  个性化「主题色」不改变表面/文字/边框/语义色，只把**强调色家族**按用户选的
//  色相重新着色：明度与彩度锁在 Fluent 蓝的锚点上，所以对比度与 3% 面积规则
//  不会漂。默认种子 = 世界强调色本身 → 不写任何覆盖，直接用 CSS 里的精确值。
// ---------------------------------------------------------------------------

/** 默认种子 = Fluent 品牌蓝 brand[100]；选中它时不产生运行时覆盖。 */
export const DEFAULT_SEED = "#479EF5";

/**
 * Fluent 蓝各角色锚点的 OKLCH（由 tokens.css 的 HEX 反算）。
 * 派生自定义主题色时只借 L/C，色相来自用户种子。
 */
const ACCENT_SPEC = {
  dark: {
    accent: { l: 0.6863, c: 0.1534 },
    fill: { l: 0.4764, c: 0.131 },
    hover: { l: 0.5263, c: 0.1493 },
    pressed: { l: 0.3412, c: 0.0783 },
    // 文字档比信号档亮一阶（brand[90] 锚点）：深色选中行底是 layer-3 #333333，
    // 若沿用 brand[100] 的 L/C，自定义强调色在选中行上只有约 4.49:1（不达 AA）。
    text: { l: 0.7250, c: 0.1309 },
    onAccent: "#FFFFFF",
  },
  light: {
    accent: { l: 0.5263, c: 0.1493 },
    fill: { l: 0.5263, c: 0.1493 },
    hover: { l: 0.4764, c: 0.131 },
    pressed: { l: 0.3412, c: 0.0783 },
    text: { l: 0.4764, c: 0.131 },
    onAccent: "#FFFFFF",
  },
} as const;

const HEX_PATTERN = /^#[0-9a-fA-F]{6}$/;

/** 由种子色推导「强调色家族」（只动色相，明度/彩度锁在 Fluent 蓝锚点）。 */
export interface DerivedAccent {
  accent: string;
  accentFill: string;
  accentHover: string;
  accentPressed: string;
  accentText: string;
  onAccent: string;
}

export function deriveAccent(seed: string, scheme: "light" | "dark"): DerivedAccent | null {
  if (!HEX_PATTERN.test(seed)) return null;
  try {
    const { h } = hexToOklch(seed);
    if (!Number.isFinite(h)) return null;
    const spec = ACCENT_SPEC[scheme];
    const accent = oklchToHex({ l: spec.accent.l, c: spec.accent.c, h });
    const accentFill = oklchToHex({ l: spec.fill.l, c: spec.fill.c, h });
    const accentHover = oklchToHex({ l: spec.hover.l, c: spec.hover.c, h });
    const accentPressed = oklchToHex({ l: spec.pressed.l, c: spec.pressed.c, h });
    const accentText = oklchToHex({ l: spec.text.l, c: spec.text.c, h });
    // 防御：任何一环算坏就整体放弃覆盖，回退到 CSS 世界值
    for (const value of [accent, accentFill, accentHover, accentPressed, accentText]) {
      if (!HEX_PATTERN.test(value)) return null;
    }
    return {
      accent,
      accentFill,
      accentHover,
      accentPressed,
      accentText,
      onAccent: spec.onAccent,
    };
  } catch {
    return null;
  }
}

// ---------------------------------------------------------------------------
//  外观设置
// ---------------------------------------------------------------------------

export type Scheme = "light" | "dark" | "system";
export type ColorSource = "preset" | "custom" | "system";
/** 背景类型：无 / 内置（CSS·SVG 生成）/ 本地图片 / 本地视频（循环静音）。 */
export type BackgroundType = "none" | "builtin" | "image" | "video";
/** 信息密度：90% / 100% / 110%。 */
export type Density = "compact" | "standard" | "comfortable";
/** 动效档位：完整 / 精简 / 关闭（系统 reduce 优先级最高）。 */
export type MotionLevel = "full" | "reduced" | "off";
/** 品牌特效：无 / 树突信号（默认开，M6a 的 Canvas 只读 dataset.brandEffect）。 */
export type BrandEffect = "none" | "dendrite";
/**
 * 彩蛋与幽默效果（M7）：默认开。
 *
 * 覆盖「连点 Logo 5 次」「长按版本号 3 秒」「进度 100% 分支闪一次」与
 * debug 控制台签名。它**不**覆盖品牌特效本身（那是上一行的独立轴）：
 * 关掉彩蛋后，连接状态与进度的树突信号仍在，只是不再额外闪「完成」那一下。
 */
export type EasterEggs = "on" | "off";

export interface Appearance {
  scheme: Scheme;
  colorSource: ColorSource;
  /** 种子色（colorSource = preset/custom 时生效；system 时跟随系统强调色） */
  seed: string;

  backgroundType: BackgroundType;
  /** 内置背景 id（themes/backgrounds.ts 的 6 张 CSS/SVG 生成背景） */
  builtinBackground: string;
  /** 本地图片绝对路径（Tauri 内经 convertFileSrc 转换） */
  customImagePath: string;
  /** 本地视频绝对路径（循环、静音、自动播放） */
  customVideoPath: string;
  /** 背景遮暗 0 ~ 0.8（0–80%） */
  backgroundDim: number;
  /** Mica 窗口模糊 0 ~ 40 px */
  micaBlur: number;
  /** Acrylic 浮层开关（性能模式下强制关闭） */
  acrylic: boolean;
  /** elevation 阴影开关（性能模式下强制关闭） */
  elevation: boolean;
  /** 性能模式：关模糊 / 关 Acrylic / 关阴影 / 关动效（一键） */
  performanceMode: boolean;

  /** 字体族（空 = 世界默认栈） */
  fontFamily: string;
  /** 字号缩放 0.9 ~ 1.2（90%–120%） */
  fontScale: number;
  density: Density;
  /** 形状缩放：0 = 直角，1 = 世界规范值（4/8），1.5 = 圆润 */
  shapeScale: number;
  motion: MotionLevel;
  /** 导航样式：带文字 / 紧凑纯图标 */
  navStyle: "labeled" | "compact";

  brandEffect: BrandEffect;
  easterEggs: EasterEggs;

  /** 当前启用的外观资源包 id（graphite / fluent-light / high-contrast / performance / 导入包 id） */
  themePackId: string;
  /** 导入包声明的运行时变量（内置包按 id 即时求值，不存这里） */
  themePackVars: Record<string, string>;
  /** 导入包建议的明暗（"" = 不干预） */
  themePackScheme: "light" | "dark" | null;
}

export interface SeedPreset {
  id: string;
  /** 文案 key：模块级常量不能存已经取好的文案（切语言时要重新取） */
  labelKey: MessageKey;
  seed: string;
}

/**
 * 预设主题色（种子色）。
 *
 * 第一个是**世界强调色**（Fluent 品牌蓝 brand[100]）：它的取值与 tokens.css 完全
 * 一致，选中时不会产生运行时覆盖。其余预设只改变强调色色相，表面层级与语义色
 * 保持不变。草方块绿不在此列：品牌绿只属于图标本体，不做界面强调色。
 */
export const SEED_PRESETS: SeedPreset[] = [
  { id: "blue", labelKey: "theme.seedBlue", seed: DEFAULT_SEED },
  { id: "indigo", labelKey: "theme.seedIndigo", seed: "#4F52B2" },
  { id: "purple", labelKey: "theme.seedPurple", seed: "#7F85F5" },
  { id: "magenta", labelKey: "theme.seedMagenta", seed: "#B3216E" },
  { id: "orange", labelKey: "theme.seedOrange", seed: "#C77400" },
  { id: "red", labelKey: "theme.seedRed", seed: "#C0392B" },
  { id: "cyan", labelKey: "theme.seedCyan", seed: "#2596A8" },
  { id: "slate", labelKey: "theme.seedSlate", seed: "#5E6B75" },
];

/** 字体选项（font-family 的完整值；空串 = 世界默认栈）。 */
export const FONT_OPTIONS: { id: string; labelKey: MessageKey; value: string }[] = [
  { id: "default", labelKey: "theme.fontSystem", value: "" },
  {
    id: "segoe",
    labelKey: "theme.fontSegoe",
    value: '"Segoe UI Variable Text", "Segoe UI", sans-serif',
  },
  {
    id: "yahei",
    labelKey: "theme.fontYahei",
    value: '"Microsoft YaHei UI", "Microsoft YaHei", sans-serif',
  },
  {
    id: "noto",
    labelKey: "theme.fontNoto",
    value: '"Noto Sans SC", "Source Han Sans SC", sans-serif',
  },
  {
    id: "simhei",
    labelKey: "theme.fontSimhei",
    value: 'SimHei, "Heiti SC", sans-serif',
  },
  {
    id: "kai",
    labelKey: "theme.fontKai",
    value: 'KaiTi, "Kaiti SC", STKaiti, serif',
  },
];

/** 重新导出内置背景清单（设置页用）。 */
export { BUILTIN_BACKGROUNDS };

/**
 * 默认外观：**深色 + 石墨仪器世界 × Fluent 材质**。
 *
 * 深色是这个产品的主场景（开游戏前扫一眼、开游戏后挂着）；浅色仍可在设置里切。
 * 主题色默认 Fluent 蓝；背景默认无（世界要求安静的石墨台面，Mica 只在用户
 * 选了壁纸时才有东西可透）。
 * 所有数值都是「用户覆盖轴」的 100%，不是设计系统规范值——规范值在 tokens.css。
 */
export const DEFAULT_APPEARANCE: Appearance = {
  scheme: "dark",
  colorSource: "preset",
  seed: DEFAULT_SEED,
  backgroundType: "none",
  builtinBackground: BUILTIN_BACKGROUNDS[0].id,
  customImagePath: "",
  customVideoPath: "",
  /* Fluent Mica：遮暗默认 20%，让壁纸/材质真正透出来 */
  backgroundDim: 0.2,
  micaBlur: 20,
  acrylic: true,
  elevation: true,
  performanceMode: false,
  fontFamily: "",
  fontScale: 1,
  density: "standard",
  shapeScale: 1,
  motion: "full",
  navStyle: "labeled",
  brandEffect: "dendrite",
  easterEggs: "on",
  themePackId: "graphite",
  themePackVars: {},
  themePackScheme: null,
};

const STORAGE_KEY = "dendrite.appearance.v4";
const LEGACY_STORAGE_KEYS = [
  "dendrite.appearance.v3",
  "dendrite.appearance.v2",
  "dendrite.appearance.v1",
];

/**
 * 存量设置（v1–v3）的形状：v4 改了背景类型、动效档位与密度档位，
 * 这三个字段在旧数据里可能是旧字面量（如 motion: true），所以放宽成 unknown。
 */
type LegacyAppearance = Partial<Omit<Appearance, "motion" | "density" | "backgroundType">> & {
  motion?: unknown;
  density?: unknown;
  backgroundType?: unknown;
  customBackgroundPath?: string;
  backgroundBlur?: number;
  networkBackgroundUrl?: string;
  [key: string]: unknown;
};

/**
 * 把旧设置迁到 v4：
 *   · 动效 boolean → 三档；密度 comfortable（旧 100%）→ standard；
 *   · 背景 custom → image；network 背景退役（不可控的外链）→ none；
 *   · 背景模糊（壁纸层）并入 Mica 模糊；
 *   · v1/v2 的树突青默认种子退役 → 统一回 Fluent 蓝。
 */
function migrateAppearance(parsed: LegacyAppearance): Appearance {
  const next: Appearance = { ...DEFAULT_APPEARANCE };

  if (parsed.scheme === "light" || parsed.scheme === "dark" || parsed.scheme === "system") {
    next.scheme = parsed.scheme;
  }
  if (parsed.colorSource === "preset" || parsed.colorSource === "custom" || parsed.colorSource === "system") {
    next.colorSource = parsed.colorSource;
  }

  // 退役的树突青默认种子：升级后统一迁到 Fluent 蓝（不是用户主动选择）
  const retiredSeeds = new Set(["#4FDCC0", "#63F2D2", "#0E8F6C", "#0B7A5C"]);
  const legacySeed = typeof parsed.seed === "string" ? parsed.seed.toUpperCase() : "";
  next.seed = retiredSeeds.has(legacySeed) ? DEFAULT_SEED : typeof parsed.seed === "string" ? parsed.seed : DEFAULT_SEED;

  if (parsed.backgroundType === "none" || parsed.backgroundType === "builtin") {
    next.backgroundType = parsed.backgroundType;
  } else if (parsed.backgroundType === "custom" || parsed.backgroundType === "image") {
    next.backgroundType = "image";
    next.customImagePath = String(parsed.customImagePath ?? parsed.customBackgroundPath ?? "");
  } else if (parsed.backgroundType === "video") {
    next.backgroundType = "video";
    next.customVideoPath = String(parsed.customVideoPath ?? "");
  }
  // 旧 network 背景（外链 URL）退役：默认关闭，不迁移
  if (typeof parsed.builtinBackground === "string" && parsed.builtinBackground) {
    next.builtinBackground = parsed.builtinBackground;
  }
  if (typeof parsed.backgroundDim === "number") {
    next.backgroundDim = Math.min(0.8, Math.max(0, parsed.backgroundDim));
  }
  // 旧「背景模糊」= 壁纸层 blur；v4 起统一映射到 Mica 模糊轴
  const legacyBlur = typeof parsed.backgroundBlur === "number" ? parsed.backgroundBlur : parsed.micaBlur;
  if (typeof legacyBlur === "number" && Number.isFinite(legacyBlur)) {
    next.micaBlur = Math.min(40, Math.max(0, legacyBlur));
  }
  if (typeof parsed.acrylic === "boolean") next.acrylic = parsed.acrylic;
  if (typeof parsed.elevation === "boolean") next.elevation = parsed.elevation;
  if (typeof parsed.performanceMode === "boolean") next.performanceMode = parsed.performanceMode;
  if (typeof parsed.fontFamily === "string") next.fontFamily = parsed.fontFamily;
  if (typeof parsed.fontScale === "number") {
    next.fontScale = Math.min(1.2, Math.max(0.9, parsed.fontScale));
  }
  // 旧密度只有 comfortable / compact 两档；旧 comfortable 的数值就是 100% → 新 standard
  if (parsed.density === "compact") next.density = "compact";
  else if (parsed.density === "comfortable" || parsed.density === "standard") next.density = "standard";
  if (typeof parsed.shapeScale === "number") {
    next.shapeScale = Math.min(1.5, Math.max(0, parsed.shapeScale));
  }
  // 旧动效 boolean → 三档
  if (parsed.motion === "full" || parsed.motion === "reduced" || parsed.motion === "off") {
    next.motion = parsed.motion;
  } else if (typeof parsed.motion === "boolean") {
    next.motion = parsed.motion ? "full" : "off";
  }
  if (parsed.navStyle === "compact" || parsed.navStyle === "labeled") next.navStyle = parsed.navStyle;
  if (parsed.brandEffect === "none" || parsed.brandEffect === "dendrite") {
    next.brandEffect = parsed.brandEffect;
  }
  // 彩蛋开关（M7）：v4 之前的数据没有这个字段 → 保持默认「开」。
  if (parsed.easterEggs === "on" || parsed.easterEggs === "off") {
    next.easterEggs = parsed.easterEggs;
  }
  if (typeof parsed.themePackId === "string" && parsed.themePackId) {
    next.themePackId = parsed.themePackId;
  }
  if (parsed.themePackVars && typeof parsed.themePackVars === "object") {
    next.themePackVars = { ...(parsed.themePackVars as Record<string, string>) };
  }
  if (parsed.themePackScheme === "light" || parsed.themePackScheme === "dark") {
    next.themePackScheme = parsed.themePackScheme;
  }
  return next;
}

export function loadAppearance(): Appearance {
  const parse = (raw: string | null): Appearance | null => {
    if (!raw) return null;
    try {
      const parsed = JSON.parse(raw) as LegacyAppearance;
      if (!parsed || typeof parsed !== "object") return null;
      return migrateAppearance(parsed);
    } catch {
      return null;
    }
  };
  for (const key of [STORAGE_KEY, ...LEGACY_STORAGE_KEYS]) {
    const loaded = parse(localStorage.getItem(key));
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

/** 背景层的渲染参数（theme.tsx 写到 .app-bg 的 inline style）。 */
export interface BackgroundRender {
  image: string | null;
  size: string;
  repeat: string;
  position: string;
}

/** 背景类型 → 渲染参数（内置背景由 CSS/SVG 生成，跟随强调色与明暗）。 */
export function resolveBackgroundRender(
  appearance: Appearance,
  scheme: ThemeScheme,
  accent: string,
): BackgroundRender {
  switch (appearance.backgroundType) {
    case "builtin": {
      const builtin = buildBuiltinBackground(appearance.builtinBackground, scheme, accent);
      if (builtin) {
        return {
          image: builtin.image,
          size: builtin.size,
          repeat: builtin.repeat,
          position: builtin.position,
        };
      }
      return { image: null, size: "auto", repeat: "no-repeat", position: "center" };
    }
    case "image": {
      const url = resolveFileUrl(appearance.customImagePath);
      return url
        ? { image: `url("${url}")`, size: "cover", repeat: "no-repeat", position: "center" }
        : { image: null, size: "auto", repeat: "no-repeat", position: "center" };
    }
    case "video":
      // 视频由 <video> 元素承担（见 applyBackgroundVideo），背景图层为空
      return { image: null, size: "auto", repeat: "no-repeat", position: "center" };
    default:
      return { image: null, size: "auto", repeat: "no-repeat", position: "center" };
  }
}

/** 背景层是否有内容（控制 data-has-background，决定卡片是否浮起）。 */
export function hasBackgroundLayer(appearance: Appearance): boolean {
  if (appearance.backgroundType === "none") return false;
  if (appearance.backgroundType === "image") return Boolean(resolveFileUrl(appearance.customImagePath));
  if (appearance.backgroundType === "video") return Boolean(resolveFileUrl(appearance.customVideoPath));
  return true;
}

/** 解析后的强调色 HEX（内置背景的强调色光晕用它着色）。 */
function resolvedAccentHex(
  appearance: Appearance,
  scheme: ThemeScheme,
  effectiveSeed: string,
): string {
  if (appearance.colorSource !== "system") {
    if (effectiveSeed.toLowerCase() === DEFAULT_SEED.toLowerCase()) {
      return scheme === "light" ? "#0F6CBD" : "#479EF5";
    }
    return deriveAccent(effectiveSeed, scheme)?.accent ?? (scheme === "light" ? "#0F6CBD" : "#479EF5");
  }
  // 跟随系统强调色：取系统色（不做明度锚定，系统色用于背景光晕即可）
  return HEX_PATTERN.test(effectiveSeed) ? effectiveSeed : scheme === "light" ? "#0F6CBD" : "#479EF5";
}

/**
 * 设置页缩略图用的强调色 HEX：只看用户种子（不掺系统色）。
 * 与 applyAppearance 内部的 resolvedAccentHex 同一套锚点，避免缩略图和实际背景色漂移。
 */
export function resolveAccentPreview(appearance: Appearance, scheme: ThemeScheme): string {
  const fallback = scheme === "light" ? "#0F6CBD" : "#479EF5";
  if (appearance.colorSource === "system") return fallback;
  if (appearance.seed.toLowerCase() === DEFAULT_SEED.toLowerCase()) return fallback;
  return deriveAccent(appearance.seed, scheme)?.accent ?? fallback;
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

/** 已写入的外发包变量（切换包时先清掉，避免上一包的色值残留）。 */
const appliedPackVars = new Set<string>();

/** 运行时变量必须先过白名单 + 值校验（纵深防御：localStorage 也可能被改）。 */
function applyPackVars(root: HTMLElement, vars: Record<string, string>) {
  for (const name of appliedPackVars) removeVar(root, name);
  appliedPackVars.clear();
  for (const [name, value] of Object.entries(vars)) {
    if (!Object.prototype.hasOwnProperty.call(THEME_VAR_WHITELIST, name)) continue;
    // 缩放轴/材质轴由设置控件承担（启用时已迁移），不再重复写
    if (
      name === "--ds-radius-scale" ||
      name === "--ds-density" ||
      name === "--ds-font-scale" ||
      name === "--ds-mica-blur"
    ) {
      continue;
    }
    if (checkThemeVar(name, value)) continue;
    setVar(root, name, value);
    appliedPackVars.add(name);
  }
}

/** 内置包按当前明暗求值；导入包用启用时存下的清单变量。 */
function resolvePackVars(appearance: Appearance, scheme: ThemeScheme): Record<string, string> {
  if (isBuiltinThemePack(appearance.themePackId)) {
    return builtinPackVars(appearance.themePackId, scheme);
  }
  return appearance.themePackVars ?? {};
}

/**
 * 背景层（静态图 + 本地视频）。
 *
 * 为什么用命令方式而不是改 App.tsx：M5 与 M6a 并行，App.tsx 是 M6a 的写作用域
 * （页面切换动画钩子在那里）。`.app-bg` 是纯装饰空节点（aria-hidden），由
 * ThemeProvider 负责它的背景与视频子节点，边界清晰。
 */
function applyBackgroundLayer(
  appearance: Appearance,
  scheme: ThemeScheme,
  accent: string,
) {
  const layer = document.querySelector<HTMLElement>(".app-bg");
  if (!layer) return;

  // 1) 本地视频（循环 / 静音 / 自动播放；音频交给游戏的场景不该被壁纸抢）
  const videoUrl =
    appearance.backgroundType === "video" ? resolveFileUrl(appearance.customVideoPath) : "";
  let video = layer.querySelector<HTMLVideoElement>("video.app-bg-video");
  if (videoUrl) {
    if (!video) {
      video = document.createElement("video");
      video.className = "app-bg-video";
      video.muted = true;
      video.loop = true;
      video.autoplay = true;
      video.playsInline = true;
      video.preload = "auto";
      video.setAttribute("aria-hidden", "true");
      video.setAttribute("tabindex", "-1");
      Object.assign(video.style, {
        position: "absolute",
        inset: "0",
        width: "100%",
        height: "100%",
        objectFit: "cover",
        pointerEvents: "none",
      });
      layer.prepend(video);
    }
    if (video.getAttribute("src") !== videoUrl) {
      video.setAttribute("src", videoUrl);
      void video.play?.().catch(() => {
        /* 自动播放被拒时静帧即可，不打扰用户 */
      });
    }
  } else if (video) {
    video.remove();
  }

  // 2) 静态背景（CSS/SVG 生成的内置背景、本地图片；视频模式下清空）
  const render = resolveBackgroundRender(appearance, scheme, accent);
  layer.style.backgroundImage = render.image ?? "none";
  layer.style.backgroundSize = render.size;
  layer.style.backgroundRepeat = render.repeat;
  layer.style.backgroundPosition = render.position;
}

/** 把外观设置写入 CSS 变量（只写覆盖轴 + 外观包变量；颜色世界值静留在 tokens.css）。 */
function applyAppearance(appearance: Appearance, effectiveSeed: string) {
  const root = document.documentElement;
  const resolved = resolveScheme(appearance.scheme);
  const accentHex = resolvedAccentHex(appearance, resolved, effectiveSeed);
  const performance = appearance.performanceMode;

  // —— 0) 外观资源包变量（最先写；缩放轴/材质轴在启用时已迁移成设置值） ——
  applyPackVars(root, resolvePackVars(appearance, resolved));

  // —— 1) 个性化覆盖轴 ——
  const densityScale =
    appearance.density === "compact" ? 0.9 : appearance.density === "comfortable" ? 1.1 : 1;
  setVar(root, "--ds-font-scale", appearance.fontScale);
  setVar(root, "--ds-density", densityScale);
  setVar(root, "--ds-radius-scale", appearance.shapeScale);
  if (appearance.fontFamily) setVar(root, "--ds-font-ui", appearance.fontFamily);
  else removeVar(root, "--ds-font-ui");

  // 动效三档：完整 / 精简（大动效关，颜色过渡保留 150ms）/ 关闭。
  // 精简档把 base/slow 收到 fast 档；时长仍引用 var(--ds-motion)，所以系统
  // prefers-reduced-motion 的 !important 归零依然优先。
  if (performance || appearance.motion === "off") {
    setVar(root, "--ds-motion", 0);
    removeVar(root, "--ds-dur-base");
    removeVar(root, "--ds-dur-slow");
  } else if (appearance.motion === "reduced") {
    setVar(root, "--ds-motion", 1);
    setVar(root, "--ds-dur-base", "calc(150ms * var(--ds-motion))");
    setVar(root, "--ds-dur-slow", "calc(150ms * var(--ds-motion))");
  } else {
    setVar(root, "--ds-motion", 1);
    removeVar(root, "--ds-dur-base");
    removeVar(root, "--ds-dur-slow");
  }

  // —— 2) 材质强度：Mica 模糊 / 遮暗 / Acrylic / elevation（性能模式一键关） ——
  const materialVars = resolvePackVars(appearance, resolved);
  const packGlass = materialVars["--ds-glass-blur"];
  const packBgBlur = materialVars["--ds-bg-blur"];
  setVar(root, "--ds-mica-blur", `${performance ? 0 : appearance.micaBlur}px`);
  if (performance) {
    // 性能模式：三个模糊全部归零（卡片的 backdrop-filter 也就没有成本）
    setVar(root, "--ds-glass-blur", "0px");
    setVar(root, "--ds-bg-blur", "0px");
  } else {
    if (!packGlass) removeVar(root, "--ds-glass-blur");
    if (!packBgBlur) removeVar(root, "--ds-bg-blur");
  }
  const acrylicOn = appearance.acrylic && !performance;
  if (acrylicOn) {
    removeVar(root, "--ds-acrylic-filter");
    removeVar(root, "--ds-acrylic-layer-2");
  } else {
    // 关 Acrylic：浮层退化为实心 layer-2（无模糊、可读性反而更高）
    setVar(root, "--ds-acrylic-filter", "none");
    setVar(root, "--ds-acrylic-layer-2", "var(--ds-layer-2)");
  }
  const elevationOn = appearance.elevation && !performance;
  for (const name of ["--ds-elevation-1", "--ds-elevation-2", "--ds-elevation-3"]) {
    if (elevationOn) removeVar(root, name);
    else setVar(root, name, "none");
  }

  // —— 3) 背景遮暗（所有背景类型统一；无背景时归零，不为空图层付合成成本） ——
  const hasBackground = hasBackgroundLayer(appearance);
  setVar(root, "--ds-bg-dim", hasBackground ? appearance.backgroundDim : 0);

  // —— 4) 强调色：默认 Fluent 蓝不覆盖；用户换色才把整个 accent 家族按种子色相重算。
  //    注意：清空时必须把 6 个变量全部移除，否则浅色主题会残留上一轮的深色值。
  const accent =
    effectiveSeed.toLowerCase() === DEFAULT_SEED.toLowerCase()
      ? null
      : deriveAccent(effectiveSeed, resolved);
  const accentVars: [string, string | undefined][] = [
    ["--ds-accent", accent?.accent],
    ["--ds-accent-fill", accent?.accentFill],
    ["--ds-accent-hover", accent?.accentHover],
    ["--ds-accent-pressed", accent?.accentPressed],
    ["--ds-accent-text", accent?.accentText],
    ["--ds-on-accent", accent?.onAccent],
  ];
  for (const [name, value] of accentVars) {
    if (value) setVar(root, name, value);
    else removeVar(root, name);
  }

  // —— 5) 背景层（静态图 / 视频）——
  applyBackgroundLayer(appearance, resolved, accentHex);

  // —— 6) DOM 契约（M6a 动效层 / 后续 CSS 只读）——
  root.dataset.scheme = resolved;
  root.dataset.hasBackground = hasBackground ? "true" : "false";
  root.dataset.performance = performance ? "true" : "false";
  root.dataset.brandEffect = appearance.brandEffect;
  root.dataset.motionLevel = performance ? "off" : appearance.motion;
  // M7 彩蛋开关的 DOM 契约：easter-eggs.tsx 的钩子与 ui-check 都只读这一处。
  root.dataset.easterEggs = appearance.easterEggs === "off" ? "off" : "on";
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

/** 内置背景清单（给设置页的「内置背景」网格用）。 */
export type { BuiltinBackground } from "./themes/backgrounds";
