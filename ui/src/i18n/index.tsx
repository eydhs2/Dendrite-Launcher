/**
 * 轻量 i18n（M4 · REFINED-MATRIX §6）
 * ---------------------------------------------------------------------------
 * 为什么不引 react-i18next / react-intl：包体已经 524 kB，本项目的需求只有
 * 「中英双语 + {name} 插值 + 显式复数 key」，引一个框架换来的是 ICU 与
 * 命名空间插件，不值。
 *
 * 设计要点：
 *   1. key 的完整形状由 `zh-CN.ts` 推导（`Messages`），`en-US.ts` 用
 *      `Localized<Messages>` 声明 → 少 key 编译报错（见 types.ts）。
 *   2. `t(key, params)` 是**全局函数**：页面里直接 `import { t } from "../i18n"`。
 *      语言切换时 App 会把整棵界面按 locale 重挂（App.tsx），所以不存在
 *      "t 读不到最新语言"的问题，也不需要给每个组件塞 hook。
 *   3. `useT()` / `useI18n()` 供需要订阅语言变化或读/写语言偏好的组件使用
 *      （设置 → 外观 → 语言）。
 *   4. 插值只支持 `{name}`；复数用显式 key（`…one` / `…many`），不做 ICU。
 *   5. 语言偏好持久化到 localStorage；默认「跟随系统」（navigator.language）。
 *      深链参数 `?lang=zh-CN|en-US` 用于截图/自检固定语言，会写回偏好。
 *   6. 日期/数字统一走 Intl（数字列仍由 CSS 的 tabular-nums 保证等宽）。
 */

import {
  createContext,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from "react";
import { zhCN } from "./zh-CN";
import { enUS } from "./en-US";
import type { Localized } from "./types";
import { clearAll as clearApiCache } from "../cache";

export type Messages = typeof zhCN;
type Namespace = keyof Messages;

/** 语言目录的运行时形状：把 zh 的字面量放宽成 string。 */
export type Catalog = Localized<Messages>;

/** 扁平 key：`<命名空间>.<语义>`，例如 `settings.language.title`。 */
export type MessageKey = {
  [N in Namespace]: `${N & string}.${keyof Messages[N] & string}`;
}[Namespace];

/** 插值参数：只接受字符串/数字（调用方负责先格式化日期与小数）。 */
export type TParams = Record<string, string | number>;

export type TFunction = (key: MessageKey, params?: TParams) => string;

export const LOCALES = ["zh-CN", "en-US"] as const;
export type Locale = (typeof LOCALES)[number];

/** 语言偏好：跟随系统 / 明确指定。 */
export type LanguagePreference = "system" | Locale;

const CATALOG: Record<Locale, Catalog> = { "zh-CN": zhCN, "en-US": enUS };

// ---------------------------------------------------------------------------
//  当前语言（模块级）
//
//  Provider 在渲染子树的同一轮里先写入这里，因此子组件调用全局 t() 时
//  读到的就是本次渲染的语言。语言切换 = 整棵界面重挂（App.tsx），
//  不会出现"部分组件停在旧语言"的中间态。
// ---------------------------------------------------------------------------

let activeLocale: Locale = "zh-CN";
let activeCatalog: Catalog = CATALOG["zh-CN"];

/** 当前语言（给日期/数字格式化器用）。 */
export function getLocale(): Locale {
  return activeLocale;
}

/** 当前是否英文（只在确实需要分支时用；优先用文案 key 表达差异）。 */
export function isEnglish(): boolean {
  return activeLocale === "en-US";
}

function interpolate(template: string, params?: TParams): string {
  if (!params) return template;
  return template.replace(/\{(\w+)\}/g, (match, name: string) => {
    const value = params[name];
    return value === undefined ? match : String(value);
  });
}

/**
 * 取一条文案。
 *
 * `key` 是编译期校验过的扁平 key；运行时按第一个 `.` 切命名空间。
 * 找不到时退回 zh（并原样返回 key），保证界面不会因为漏 key 变空白。
 */
export function t(key: MessageKey, params?: TParams): string {
  const dot = key.indexOf(".");
  const namespace = key.slice(0, dot) as Namespace;
  const id = key.slice(dot + 1);
  const catalog = activeCatalog[namespace] as Record<string, string> | undefined;
  const fallback = CATALOG["zh-CN"][namespace] as Record<string, string> | undefined;
  const message = catalog?.[id] ?? fallback?.[id];
  if (message === undefined) return key;
  return interpolate(message, params);
}

// ---------------------------------------------------------------------------
//  语言检测与偏好
// ---------------------------------------------------------------------------

const LANGUAGE_PREF_KEY = "dendrite.language.v1";

/** 跟随系统时的语言：只有 zh 开头才给中文，其余（含非中文系统）给英文。 */
export function systemLocale(): Locale {
  if (typeof navigator === "undefined") return "en-US";
  const languages = navigator.languages?.length ? navigator.languages : [navigator.language];
  const first = languages[0] ?? "en-US";
  return /^zh\b/i.test(first) || /^zh-/i.test(first) ? "zh-CN" : "en-US";
}

/** 读语言偏好：深链参数 > localStorage > 跟随系统。 */
export function readLanguagePreference(): LanguagePreference {
  if (typeof window === "undefined") return "system";
  try {
    const fromQuery = new URLSearchParams(window.location.search).get("lang");
    if (fromQuery === "zh-CN" || fromQuery === "en-US") return fromQuery;
    const stored = window.localStorage.getItem(LANGUAGE_PREF_KEY);
    if (stored === "system" || stored === "zh-CN" || stored === "en-US") return stored;
  } catch {
    // localStorage 不可用（隐私模式）：跟随系统
  }
  return "system";
}

/** 偏好 → 实际语言（跟随系统时解析 navigator.language）。 */
export function resolveLocale(preference: LanguagePreference): Locale {
  return preference === "system" ? systemLocale() : preference;
}

/** 把偏好写盘；切换语言时由 Provider 调用。 */
export function writeLanguagePreference(preference: LanguagePreference): void {
  try {
    window.localStorage.setItem(LANGUAGE_PREF_KEY, preference);
  } catch {
    // 存不了就只在本次会话生效
  }
}

// ---------------------------------------------------------------------------
//  React 集成
// ---------------------------------------------------------------------------

export interface I18nContextValue {
  /** 实际生效的语言 */
  locale: Locale;
  /** 用户偏好（跟随系统 / 具体语言） */
  preference: LanguagePreference;
  /** 设置语言偏好（设置 → 外观 → 语言） */
  setPreference: (preference: LanguagePreference) => void;
  /** 当前语言的取文案函数（等同全局 t） */
  t: TFunction;
}

const I18nContext = createContext<I18nContextValue | null>(null);

export function I18nProvider({ children }: { children: ReactNode }) {
  const [preference, setPreference] = useState<LanguagePreference>(readLanguagePreference);
  const [system, setSystem] = useState<Locale>(systemLocale);

  // 跟随系统：系统语言变化时实时切换
  useEffect(() => {
    if (typeof window === "undefined") return;
    const handler = () => {
      // 语言变了，API 内存缓存里是旧语言的数据（含 mock 演示数据）：切之前清掉
      clearApiCache();
      setSystem(systemLocale());
    };
    window.addEventListener("languagechange", handler);
    return () => window.removeEventListener("languagechange", handler);
  }, []);

  const locale = preference === "system" ? system : preference;

  // 在渲染子树的同一轮写入模块级状态（子组件 render 时即读到新语言）
  activeLocale = locale;
  activeCatalog = CATALOG[locale];

  useEffect(() => {
    writeLanguagePreference(preference);
  }, [preference]);

  useEffect(() => {
    if (typeof document !== "undefined") document.documentElement.lang = locale;
  }, [locale]);

  const value = useMemo<I18nContextValue>(
    () => ({
      locale,
      preference,
      setPreference: (next: LanguagePreference) => {
        // 同 AppRoot 注释：先清缓存再切语言，重挂后的页面才会按新语言重新取数据
        clearApiCache();
        setPreference(next);
      },
      t,
    }),
    [locale, preference],
  );

  return <I18nContext.Provider value={value}>{children}</I18nContext.Provider>;
}

/** 订阅语言并拿到 t（组件里按需使用；页面重挂机制不依赖它）。 */
export function useT(): TFunction {
  const value = useContext(I18nContext);
  return value?.t ?? t;
}

/** 读语言状态 + 切换入口（设置页语言选择用）。 */
export function useI18n(): I18nContextValue {
  const value = useContext(I18nContext);
  if (!value) {
    // 理论上 App 永远在 Provider 内；给个可用的降级，不让组件崩掉
    return { locale: activeLocale, preference: "system", setPreference: writeLanguagePreference, t };
  }
  return value;
}

// ---------------------------------------------------------------------------
//  Intl：数字 / 日期
// ---------------------------------------------------------------------------

/** 数字格式化（千分位等），跟随当前语言。 */
export function formatNumber(value: number, options?: Intl.NumberFormatOptions): string {
  return new Intl.NumberFormat(activeLocale, options).format(value);
}

/** 日期时间（2024-06-01 14:05 这类"上次游玩"时间戳 tooltip）。 */
export function formatDateTime(ms: number): string {
  return new Intl.DateTimeFormat(activeLocale, {
    dateStyle: "medium",
    timeStyle: "short",
  }).format(new Date(ms));
}

/** 纯日期；options 可覆盖默认的 dateStyle。 */
export function formatDate(ms: number, options?: Intl.DateTimeFormatOptions): string {
  return new Intl.DateTimeFormat(
    activeLocale,
    options ?? { year: "numeric", month: "2-digit", day: "2-digit" },
  ).format(new Date(ms));
}
