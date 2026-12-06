/**
 * 外观资源包的应用层逻辑（纯函数，不依赖 React）。
 * ---------------------------------------------------------------------------
 * 三件事：
 *   1. 把「包声明的 vars」拆成两部分：缩放轴（圆角/密度/字号）迁移到个性化设置
 *      本身（单一真相，界面控件与包声明不打架），其余留在运行时覆盖；
 *   2. 列表缩略图：用包声明里的颜色合成一块"迷你界面"色板；
 *   3. 导出当前外观：把用户可声明的轴 + 强调色家族 + 材质强度写成 theme.json。
 */

import { APP_VERSION } from "../build-info";
import { t } from "../i18n";
import type { ThemeScheme } from "./backgrounds";
import { builtinPackPreview } from "./builtin";
import {
  THEME_SCHEMA_VERSION,
  type ThemeManifest,
  type ThemeVarSpec,
} from "./manifest";
import type { ThemePackAppearancePatch, ThemePackModel } from "./types";

/**
 * 轴变量的去向：这几个轴在设置界面是显式控件，包声明必须迁移成设置值，
 * 否则「包说圆角 1.5 / 控件显示标准」会形成两套真相。
 */
export const AXIS_VARS = [
  "--ds-radius-scale",
  "--ds-density",
  "--ds-font-scale",
  "--ds-mica-blur",
] as const;
export type ThemeAxisVar = (typeof AXIS_VARS)[number];

export interface SplitPackVars {
  /** 迁移到 Appearance 覆盖轴的补丁 */
  axes: ThemePackAppearancePatch;
  /** 剩余运行时变量（颜色 + 材质强度） */
  rest: Record<string, string>;
}

function densityFromScale(value: number): "compact" | "standard" | "comfortable" {
  if (value < 0.97) return "compact";
  if (value > 1.03) return "comfortable";
  return "standard";
}

function scaleFromDensity(density: "compact" | "standard" | "comfortable"): number {
  return density === "compact" ? 0.9 : density === "comfortable" ? 1.1 : 1;
}

/** 拆分包变量：轴 → Appearance 补丁，其余 → 运行时变量。 */
export function splitPackVars(vars: Record<string, string>): SplitPackVars {
  const micaVar = vars["--ds-mica-blur"];
  const rest: Record<string, string> = {};
  const axes: SplitPackVars["axes"] = {};
  if (micaVar) {
    const numeric = Number.parseFloat(micaVar);
    if (Number.isFinite(numeric)) {
      axes.micaBlur = Math.min(40, Math.max(0, numeric));
    }
  }
  for (const [name, value] of Object.entries(vars)) {
    if (name === "--ds-radius-scale") {
      const numeric = Number.parseFloat(value);
      if (Number.isFinite(numeric)) axes.shapeScale = Math.min(1.5, Math.max(0, numeric));
      continue;
    }
    if (name === "--ds-density") {
      const numeric = Number.parseFloat(value);
      if (Number.isFinite(numeric)) axes.density = densityFromScale(numeric);
      continue;
    }
    if (name === "--ds-font-scale") {
      const numeric = Number.parseFloat(value);
      if (Number.isFinite(numeric)) axes.fontScale = Math.min(1.2, Math.max(0.9, numeric));
      continue;
    }
    rest[name] = value;
  }
  return { axes, rest };
}

/** 判定某个变量 key 是否属于白名单（导出时用）。 */
export function isWhitelistedVar(name: string, whitelist: Record<string, ThemeVarSpec>): boolean {
  return Object.prototype.hasOwnProperty.call(whitelist, name);
}

// ---------------------------------------------------------------------------
//  列表缩略图
// ---------------------------------------------------------------------------

/**
 * 用包声明的颜色合成缩略图背景（深色/浅色两套底色兜底）。
 * 导入包没有 preview.png 时也能看到「这个包大概长什么样」。
 *
 * M8：缩略图改成**纯色拼出的迷你界面**（强调色左条 + 下沿画布带），不再用渐变——
 * 渐变缩略图会被设计检测判成「AI 配色」（cyan/purple gradient tell），也不符合
 * DESIGN.md 的「Don't 紫→蓝渐变」。
 */
export function packPreviewStyle(
  pack: ThemePackModel,
  scheme: ThemeScheme,
): { backgroundColor: string; boxShadow: string } {
  const fallback = builtinPackPreview(pack.id);
  const base =
    pack.vars["--ds-layer-1"] ?? (scheme === "light" ? "#ffffff" : "#1f1f1f");
  const canvas =
    pack.vars["--ds-canvas"] ?? (scheme === "light" ? "#f5f5f5" : "#141414");
  const accent =
    pack.vars["--ds-accent"] ??
    fallback?.accent ??
    (scheme === "light" ? "#0F6CBD" : "#479EF5");
  // 一块"迷你界面"：左侧强调色导航条 + 下沿更深一档的画布带（纯色，无渐变）
  return {
    backgroundColor: base,
    boxShadow: `inset 3px 0 0 0 ${accent}, inset 0 -12px 0 0 ${canvas}`,
  };
}

/** 导入包的 preview.png 绝对路径（Tauri 环境）；浏览器预览返回空。 */
export function importedPackPreviewPath(pack: ThemePackModel): string {
  return pack.source === "imported" ? pack.previewPath ?? "" : "";
}

// ---------------------------------------------------------------------------
//  导出当前外观
// ---------------------------------------------------------------------------

/** 导出清单里用户可声明的变量集合（与白名单一致，但不含缩放轴时按需补）。 */
export interface ExportAppearanceSource {
  /** 解析后的明暗 */
  scheme: ThemeScheme;
  seed: string;
  defaultSeed: string;
  /** deriveAccent 的结果（强调色家族；null = 默认蓝，不导出） */
  accent: Record<string, string> | null;
  /** 材质强度 */
  micaBlur: number;
  acrylic: boolean;
  elevation: boolean;
  performanceMode: boolean;
  /** 缩放轴（默认值时不导出，避免把"我的设置"强加给导入者） */
  shapeScale: number;
  density: "compact" | "standard" | "comfortable";
  fontScale: number;
}

/**
 * 构建「导出当前外观」的 theme.json。
 *
 * 只导出**声明式变量**：强调色家族（仅非默认蓝时）、材质强度、非默认的缩放轴；
 * 另外写 `scheme` 建议值。背景图/字体这类资源本轮不随导出（见 M5 README 遗留）。
 */
export function buildExportManifest(source: ExportAppearanceSource): ThemeManifest {
  const vars: Record<string, string> = {};
  if (source.accent) {
    for (const [name, value] of Object.entries(source.accent)) {
      vars[name] = value;
    }
  }
  const mica = source.performanceMode ? 0 : Math.round(source.micaBlur);
  vars["--ds-mica-blur"] = `${mica}px`;
  vars["--ds-glass-blur"] = source.performanceMode ? "0px" : "20px";
  if (source.shapeScale !== 1) vars["--ds-radius-scale"] = String(Math.round(source.shapeScale * 100) / 100);
  if (source.density !== "standard") {
    vars["--ds-density"] = String(scaleFromDensity(source.density));
  }
  if (source.fontScale !== 1) vars["--ds-font-scale"] = String(Math.round(source.fontScale * 100) / 100);

  return {
    schemaVersion: THEME_SCHEMA_VERSION,
    name: t("themes.exportDefaultName"),
    author: "Dendrite Launcher",
    version: APP_VERSION,
    description: t("themes.exportDefaultDesc"),
    scheme: source.scheme,
    vars,
    assets: [],
    capabilities: [],
  };
}
