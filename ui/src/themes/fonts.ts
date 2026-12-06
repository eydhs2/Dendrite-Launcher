/**
 * 字体（N5）：系统字体枚举 + 安全字体栈。
 * ---------------------------------------------------------------------------
 * 为什么需要「枚举 + 降级」两层：
 *   · 真实桌面（Tauri/Windows）：Rust 的 `list_system_fonts` 读系统注册表，
 *     给出机器上全部字体家族（含用户安装的字体）。
 *   · 浏览器预览 / 非 Windows / 注册表读取失败：IPC 会 reject。这里**不阻塞**
 *     界面，改为用 canvas 宽度差检测一组常见字体在本机是否真的装了，仍然只
 *     展示「本机可用」的字体；一个都检测不到就只剩「系统默认」。
 *
 * 安全边界（与 manifests 的「只接受声明式变量」同一原则）：
 *   · 只接受**字体家族名字符串**，不读字体文件、不解析二进制、不加载远程字体；
 *   · 写进 `--ds-font-ui` 前必须过 `sanitizeFontFamily`：拒绝 `;{}()<>`、`url(`、
 *     `@import` 与超长值——localStorage 可以被手动改，纵深防御不能只靠上游；
 *   · 字重固定为设计系统的 400/500/600（SAFE_UI_WEIGHTS）：字体选择只换家族，
 *     不提供任意字重，避免 Light 正文看不清 / Black 标题破坏层级。
 */

import { useCallback, useEffect, useState } from "react";
import { listSystemFonts } from "../api";
import type { MessageKey } from "../i18n";
import type { SystemFontDto } from "./types";

// ---------------------------------------------------------------------------
//  安全约束
// ---------------------------------------------------------------------------

/** 界面允许使用的字重（DESIGN.md 三档字重；不提供任意字重选择）。 */
export const SAFE_UI_WEIGHTS = [400, 500, 600] as const;

/**
 * 字体栈/家族名的字符白名单：字母（含 CJK 等 Unicode 字母）、数字、空格与
 * 少量标点。CSS 的注入字符（`;` `{` `}` `(` `)` `<` `>` `\`）全部不在其中，
 * 因此不需要额外的黑名单判断。
 */
const FONT_VALUE_PATTERN = /^[\p{L}\p{N} "'.,_-]{0,240}$/u;

/** 校验并规范化存入 `Appearance.fontFamily` 的值；非法值返回空串（= 世界默认栈）。 */
export function sanitizeFontFamily(value: unknown): string {
  if (typeof value !== "string") return "";
  const trimmed = value.trim();
  if (!trimmed || trimmed.length > 240) return "";
  if (!FONT_VALUE_PATTERN.test(trimmed)) return "";
  return trimmed;
}

/** 世界默认字体栈（与 tokens.css 的 `--ds-font-ui` 保持一致）。 */
export const WORLD_FONT_STACK =
  '"Segoe UI Variable Text", "Segoe UI", "Inter", system-ui, sans-serif';

/**
 * 把「家族名」拼成完整 CSS 字体栈：用户选的家族在前，世界默认栈兜底。
 *
 * 为什么不做 `"Family"` 单值：缺字时浏览器会回退到默认字体，中文/符号的
 * 观感会跳；补上世界默认栈后，缺字落到与出厂一致的 Segoe UI / 微软雅黑。
 */
export function fontStackFor(family: string): string {
  const safe = sanitizeFontFamily(family);
  if (!safe) return "";
  // 已经是完整栈（旧版本存的 "A", "B", sans-serif）时直接沿用，避免二次包裹
  if (safe.includes(",")) return safe;
  return `"${safe}", ${WORLD_FONT_STACK}`;
}

/**
 * v4 及更早版本存的字体栈（旧 FONT_OPTIONS 的 value）→ 新家族名的归一化。
 *
 * 旧值本来就是合法 CSS，保留也能用；这里做一次映射只是为了让下拉框能对上
 * 「当前选中项」，否则升级后会出现一个没有选中态的空下拉。
 */
const LEGACY_FONT_STACKS: Record<string, string> = {
  '"Segoe UI Variable Text", "Segoe UI", sans-serif': "Segoe UI",
  '"Microsoft YaHei UI", "Microsoft YaHei", sans-serif': "Microsoft YaHei UI",
  '"Noto Sans SC", "Source Han Sans SC", sans-serif': "Noto Sans SC",
  'SimHei, "Heiti SC", sans-serif': "SimHei",
  'KaiTi, "Kaiti SC", STKaiti, serif': "KaiTi",
};

/** 把任意来源的字体值归一化成「完整栈」；空串 = 世界默认。 */
export function normalizeFontValue(value: unknown): string {
  const safe = sanitizeFontFamily(value);
  if (!safe) return "";
  if (safe.includes(",")) return LEGACY_FONT_STACKS[safe] ? fontStackFor(LEGACY_FONT_STACKS[safe]) : safe;
  return fontStackFor(safe);
}

// ---------------------------------------------------------------------------
//  降级：常见字体检测（canvas 宽度差）
//
//  这是**真实检测**而不是硬编码列表：同一段文本用「monospace/sans-serif/serif」
//  三种基准字体量宽度，再用 `"候选字体", 基准` 量一次；宽度变化 = 字体被采用。
//  检测失败的候选直接不展示，所以用户不会选到一个「看起来装了其实没有」的字体。
// ---------------------------------------------------------------------------

/** 常见字体候选（Windows 自带 + 常见中文字体 + 常见编程字体）。 */
export const COMMON_FONT_CANDIDATES = [
  "Segoe UI",
  "Microsoft YaHei UI",
  "Microsoft YaHei",
  "SimSun",
  "SimHei",
  "KaiTi",
  "FangSong",
  "DengXian",
  "Noto Sans SC",
  "Source Han Sans SC",
  "Arial",
  "Calibri",
  "Tahoma",
  "Verdana",
  "Georgia",
  "Consolas",
  "Cascadia Code",
  "JetBrains Mono",
] as const;

const BASE_FONTS = ["monospace", "sans-serif", "serif"] as const;

/** 用 canvas 量宽判断某个字体家族在本机是否可用（浏览器环境）。 */
export function isFontFamilyAvailable(family: string): boolean {
  if (typeof document === "undefined") return false;
  const canvas = document.createElement("canvas");
  const context = canvas.getContext("2d");
  if (!context) return false;
  const sample = "mmmmmmmmmmlli";
  const fallbacks = BASE_FONTS.map((base) => {
    context.font = `72px ${base}`;
    return context.measureText(sample).width;
  });
  for (let index = 0; index < BASE_FONTS.length; index += 1) {
    context.font = `72px "${family}", ${BASE_FONTS[index]}`;
    if (context.measureText(sample).width !== fallbacks[index]) return true;
  }
  return false;
}

/** 检测本机可用的常见字体，作为 IPC 枚举失败时的降级清单。 */
export function detectCommonFonts(): SystemFontDto[] {
  if (typeof document === "undefined") return [];
  return COMMON_FONT_CANDIDATES.filter((family) => isFontFamilyAvailable(family)).map((family) => ({
    family,
    displayName: family,
    source: "detected",
  }));
}

// ---------------------------------------------------------------------------
//  下拉选项
// ---------------------------------------------------------------------------

/** 字体下拉项：`value` 是完整 CSS 栈（空串 = 世界默认）。 */
export interface FontChoice {
  id: string;
  value: string;
  /** 展开后的显示名（系统字体用家族名，常见字体用本地化文案） */
  label: string;
  source: "default" | "system" | "common";
}

/** 常见字体的本地化显示名（枚举失败时才会用到；找不到就用家族名）。 */
const COMMON_FONT_LABEL_KEYS: Record<string, MessageKey> = {
  "Segoe UI": "theme.fontSegoe",
  "Microsoft YaHei UI": "theme.fontYahei",
  "Microsoft YaHei": "theme.fontYahei",
  "Noto Sans SC": "theme.fontNoto",
  "Source Han Sans SC": "theme.fontNoto",
  SimHei: "theme.fontSimhei",
  KaiTi: "theme.fontKai",
};

export interface BuildFontChoicesOptions {
  /** Rust 枚举/降级检测得到的字体 */
  systemFonts: SystemFontDto[];
  /** 枚举是否来自真实系统（false = 降级检测，显示不同帮助文案） */
  fromSystem: boolean;
  /** 取文案（Settings 传入 useT 或全局 t） */
  translate: (key: MessageKey) => string;
  /** 当前已保存的字体栈（可能是 v4 遗留下来的旧栈） */
  current: string;
}

/**
 * 构建字体下拉项：默认 → 系统/检测到的字体。
 *
 * 当前值不在列表里（v4 旧栈或字体被卸载）时，追加一条「当前（已保存）」项，
 * 保证下拉框不会是空的——静默把用户设置改掉比多一个选项更糟。
 */
export function buildFontChoices({
  systemFonts,
  fromSystem,
  translate,
  current,
}: BuildFontChoicesOptions): FontChoice[] {
  const choices: FontChoice[] = [
    { id: "default", value: "", label: translate("theme.fontSystem"), source: "default" },
  ];
  const seen = new Set<string>();
  for (const font of systemFonts) {
    const value = fontStackFor(font.family);
    if (!value || seen.has(value)) continue;
    seen.add(value);
    const labelKey = !fromSystem ? COMMON_FONT_LABEL_KEYS[font.family] : undefined;
    choices.push({
      id: `font:${font.family}`,
      value,
      label: labelKey ? translate(labelKey) : font.family,
      source: fromSystem ? "system" : "common",
    });
  }
  const normalized = normalizeFontValue(current);
  if (normalized && !choices.some((choice) => choice.value === normalized)) {
    choices.push({
      id: "current",
      value: normalized,
      label: translate("settings.fontCurrentSaved"),
      source: "common",
    });
  }
  return choices;
}

// ---------------------------------------------------------------------------
//  React hook：枚举 → 失败降级检测
// ---------------------------------------------------------------------------

export type SystemFontMode = "system" | "detected" | "none";

export interface SystemFontsState {
  fonts: SystemFontDto[];
  loading: boolean;
  /** 枚举来源：真实系统 / 常见字体检测降级 / 没有可用字体（只剩系统默认） */
  mode: SystemFontMode;
  /** 降级或为空时的原因（展示给用户，说明为什么只看到这些字体） */
  detail: string;
  reload: () => void;
}

export function useSystemFonts(): SystemFontsState {
  const [fonts, setFonts] = useState<SystemFontDto[]>([]);
  const [loading, setLoading] = useState(true);
  const [mode, setMode] = useState<SystemFontMode>("none");
  const [detail, setDetail] = useState("");
  const [token, setToken] = useState(0);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    void listSystemFonts()
      .then((result) => {
        if (cancelled) return;
        const list = Array.isArray(result?.fonts) ? result.fonts : [];
        if (list.length > 0) {
          setFonts(list);
          setMode("system");
          setDetail(result?.truncated ? "truncated" : "");
          return;
        }
        // 命令成功但空列表（非 Windows）：也走常见字体检测
        const detected = detectCommonFonts();
        setFonts(detected);
        setMode(detected.length > 0 ? "detected" : "none");
        setDetail(result?.detail || "empty");
      })
      .catch((reason) => {
        if (cancelled) return;
        const detected = detectCommonFonts();
        setFonts(detected);
        setMode(detected.length > 0 ? "detected" : "none");
        setDetail(String(reason ?? "unavailable"));
      })
      .finally(() => {
        if (!cancelled) setLoading(false);
      });
    return () => {
      cancelled = true;
    };
  }, [token]);

  const reload = useCallback(() => setToken((value) => value + 1), []);
  return { fonts, loading, mode, detail, reload };
}
