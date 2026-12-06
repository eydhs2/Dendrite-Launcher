/**
 * 内置外观资源包（4 个）：Graphite（默认）/ Fluent Light / High Contrast / Performance。
 *
 * 为什么不把它们做成 zip 资源：内置包必须**零 IO、首屏可用**（性能模式下连列表
 * 读取都不该等磁盘）。内置包直接是声明式定义；导入包才走 Rust 解压（见 library.ts）。
 *
 * 约定：
 *   · `vars` 只覆盖白名单内的 `--ds-*`；颜色/材质强度这些"包能声明"的部分。
 *   · `appearance` 是**启用时一并应用的个性化推荐值**（内置包特权）：用户点「启用」
 *     是显式动作，所以 Performance 可以关掉模糊/动效；导入包永远不碰用户设置。
 *   · 包名/描述存 key，渲染期再 t()（切语言不冻结，见 M4 约定）。
 */

import type { MessageKey } from "../i18n";
import type { ThemeScheme } from "./backgrounds";
import type { ThemePackAppearancePatch, ThemePackModel } from "./types";

interface BuiltinThemePackDef {
  id: string;
  nameKey: MessageKey;
  descriptionKey: MessageKey;
  author: string;
  version: string;
  /** 建议明暗（缺省 = 保持用户当前） */
  scheme?: ThemeScheme;
  /** 按解析后的明暗给出变量（High Contrast 深/浅两套） */
  vars: (scheme: ThemeScheme) => Record<string, string>;
  /** 启用补丁（推荐设置） */
  appearance?: ThemePackAppearancePatch;
  /** 列表缩略图配色 */
  preview: { from: string; to: string; accent: string };
}

const DENDRITE_AUTHOR = "Dendrite";

export const BUILTIN_THEME_PACKS: BuiltinThemePackDef[] = [
  {
    id: "graphite",
    nameKey: "themes.packGraphite",
    descriptionKey: "themes.packGraphiteDesc",
    author: DENDRITE_AUTHOR,
    version: "1.0.0",
    // 默认包 = 世界出厂值，不覆盖任何变量；启用它等于「回到石墨仪器」
    vars: () => ({}),
    appearance: {
      performanceMode: false,
      acrylic: true,
      elevation: true,
      motion: "full",
      shapeScale: 1,
      density: "standard",
      fontScale: 1,
    },
    preview: { from: "#141414", to: "#292929", accent: "#479EF5" },
  },
  {
    id: "fluent-light",
    nameKey: "themes.packFluentLight",
    descriptionKey: "themes.packFluentLightDesc",
    author: DENDRITE_AUTHOR,
    version: "1.0.0",
    scheme: "light",
    vars: () => ({}),
    appearance: { scheme: "light" },
    preview: { from: "#F5F5F5", to: "#FFFFFF", accent: "#0F6CBD" },
  },
  {
    id: "high-contrast",
    nameKey: "themes.packHighContrast",
    descriptionKey: "themes.packHighContrastDesc",
    author: DENDRITE_AUTHOR,
    version: "1.0.0",
    // 不强制明暗：跟着用户当前深浅走，两套各自抬升正文/描边对比度
    vars: (scheme) =>
      scheme === "light"
        ? {
            "--ds-text-secondary": "#1A1A1A",
            "--ds-text-muted": "#3A3A3A",
            "--ds-border": "#6B6B6B",
            "--ds-border-strong": "#3D3D3D",
          }
        : {
            "--ds-text-secondary": "#FFFFFF",
            "--ds-text-muted": "#E6E6E6",
            "--ds-border": "#8F8F8F",
            "--ds-border-strong": "#C8C8C8",
          },
    preview: { from: "#000000", to: "#1F1F1F", accent: "#62ABF5" },
  },
  {
    id: "performance",
    nameKey: "themes.packPerformance",
    descriptionKey: "themes.packPerformanceDesc",
    author: DENDRITE_AUTHOR,
    version: "1.0.0",
    // 关模糊 = 材质强度归零；动效/阴影由 appearance 补丁一起关（性能模式）
    vars: () => ({
      "--ds-mica-blur": "0px",
      "--ds-glass-blur": "0px",
      "--ds-bg-blur": "0px",
    }),
    appearance: {
      performanceMode: true,
      acrylic: false,
      elevation: false,
      motion: "off",
    },
    preview: { from: "#0B0D10", to: "#1A1A1A", accent: "#8A8A8A" },
  },
];

/** 内置包的界面模型（vars 按解析后的明暗求值）。 */
export function builtinPackModels(
  scheme: ThemeScheme,
  translate: (key: MessageKey) => string,
): ThemePackModel[] {
  return BUILTIN_THEME_PACKS.map((pack) => ({
    id: pack.id,
    name: translate(pack.nameKey),
    description: translate(pack.descriptionKey),
    author: pack.author,
    version: pack.version,
    source: "builtin",
    scheme: pack.scheme,
    vars: { ...pack.vars(scheme) },
    assets: [],
    capabilities: [],
    appearance: pack.appearance,
  }));
}

/** 默认包 id（外观设置缺省值）。 */
export const DEFAULT_THEME_PACK_ID = "graphite";

/**
 * 解析内置包在给定明暗下的变量。
 * 导入包的变量已经在清单里，不需要这个函数。
 */
export function builtinPackVars(id: string, scheme: ThemeScheme): Record<string, string> {
  const pack = BUILTIN_THEME_PACKS.find((item) => item.id === id);
  if (!pack) return {};
  return { ...pack.vars(scheme) };
}

/** 是否为内置包 id（用于区分「能否删除」）。 */
export function isBuiltinThemePack(id: string): boolean {
  return BUILTIN_THEME_PACKS.some((pack) => pack.id === id);
}

/** 列表缩略图配色（导入包用清单变量近似，见 library.packPreviewStyle）。 */
export function builtinPackPreview(id: string): { from: string; to: string; accent: string } | null {
  const pack = BUILTIN_THEME_PACKS.find((item) => item.id === id);
  return pack ? pack.preview : null;
}
