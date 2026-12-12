/**
 * 外观资源包的应用层逻辑（纯函数，不依赖 React）。
 * ---------------------------------------------------------------------------
 * 三件事：
 *   1. 把「包声明的 vars」拆成两部分：材质强度（Mica 模糊）迁移到个性化设置
 *      本身（单一真相，界面控件与包声明不打架），其余留在运行时覆盖。
 *      注意：N5 起缩放轴（信息密度 / 字号 / 圆角）已退役——旧包里的这三个
 *      变量仍通过白名单校验（兼容），但**只丢弃不应用**，不会改布局；
 *   2. 列表缩略图：用包声明里的颜色合成一块"迷你界面"色板；
 *   3. 导出当前外观：把强调色家族 + 材质强度写成 theme.json（不再导出缩放轴）。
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
 * 退役的缩放轴变量（N5）：包声明里仍然允许出现（旧包兼容），但启用时**丢弃**。
 *
 * 为什么不改白名单把它们判成非法：M5 导出的 `.dendrite-theme` 里可能带这三个
 * 变量，升级后如果直接拒绝会把用户自己导出的包变成"非法包"；丢弃是最小破坏。
 */
export const RETIRED_AXIS_VARS = [
  "--ds-radius-scale",
  "--ds-density",
  "--ds-font-scale",
] as const;

/** 包声明里需要迁移成「设置值」的材质轴（单一真相：设置控件说了算）。 */
export const PACK_SETTING_VARS = ["--ds-mica-blur"] as const;

export interface SplitPackVars {
  /** 迁移到 Appearance 的补丁（目前只有 Mica 模糊这一条材质轴） */
  appearance: ThemePackAppearancePatch;
  /** 剩余运行时变量（颜色 + 材质强度） */
  rest: Record<string, string>;
  /**
   * 旧包声明里被忽略的退役缩放轴变量名（N5）。非空时调用方应给一条
   * **非阻断说明**（"已启用，但包里的缩放轴已退役"），而不是静默丢弃。
   */
  ignoredRetiredVars: string[];
}

/** 拆分包变量：材质轴 → Appearance 补丁，退役缩放轴 → 记入 ignoredRetiredVars，其余 → 运行时变量。 */
export function splitPackVars(vars: Record<string, string>): SplitPackVars {
  const micaVar = vars["--ds-mica-blur"];
  const rest: Record<string, string> = {};
  const appearance: SplitPackVars["appearance"] = {};
  const ignoredRetiredVars: string[] = [];
  if (micaVar) {
    const numeric = Number.parseFloat(micaVar);
    if (Number.isFinite(numeric)) {
      appearance.micaBlur = Math.min(40, Math.max(0, numeric));
    }
  }
  for (const [name, value] of Object.entries(vars)) {
    // 退役缩放轴：旧包可能声明，丢弃但记下来（启用结果里给非阻断说明）
    if ((RETIRED_AXIS_VARS as readonly string[]).includes(name)) {
      ignoredRetiredVars.push(name);
      continue;
    }
    rest[name] = value;
  }
  return { appearance, rest, ignoredRetiredVars };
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
}

/**
 * 构建「导出当前外观」的 theme.json。
 *
 * 只导出**声明式变量**：强调色家族（仅非默认蓝时）与材质强度（Mica/玻璃模糊）；
 * 另外写 `scheme` 建议值。背景图/字体这类资源本轮不随导出（见 M5 README 遗留）；
 * N5 起缩放轴退役，导出清单里不再出现 `--ds-radius-scale / --ds-density / --ds-font-scale`。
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
