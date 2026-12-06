/**
 * `.dendrite-theme` 声明式清单（theme.json）——结构校验与变量白名单。
 * ---------------------------------------------------------------------------
 * 设计边界（REFINED-MATRIX §6.5 / §8 第 8 条）：
 *   1. 外观资源包**只能声明变量覆盖**，不执行任何 CSS / JS。变量名必须落在
 *      `THEME_VAR_WHITELIST` 内；`--ds-bg-image`、`--ds-acrylic-filter` 这类能
 *      引入 URL/滤镜的令牌**永远不在白名单**（否则等于允许任意外部资源/计算）。
 *   2. 本文件**零 import**：既给浏览器端用，也给 `scripts/ui-check.mjs` 在 Node
 *      里直接 transpile 跑校验用例（静态断言），不把 React/i18n 拖进来。
 *   3. 值与路径都在这里做 schema 校验；真正解压 zip 的安全边界在 Rust
 *      （`ui/src-tauri/src/lib.rs`：路径穿越、大小上限、图片尺寸、CRC）。
 *      Rust 侧的白名单与本文件必须一致（两份实现，各自有测试）。
 *   4. 错误一律带**具体原因**：code + field/detail，由 i18n 映射成用户可读文案。
 */

// ---------------------------------------------------------------------------
//  schema 常量
// ---------------------------------------------------------------------------

export const THEME_SCHEMA_VERSION = 1;

/** 单个包最多声明多少个变量。 */
export const THEME_MAX_VARS = 64;
/** 最多引用多少个资源文件。 */
export const THEME_MAX_ASSETS = 64;
/** 最多声明多少个 capability。 */
export const THEME_MAX_CAPABILITIES = 16;
/** 包（zip 文件本身与解压后合计）大小上限：20 MB。 */
export const THEME_MAX_PACKAGE_BYTES = 20 * 1024 * 1024;
/** 单张图片边长上限。 */
export const THEME_MAX_IMAGE_EDGE = 8192;
/** 允许的资源扩展名（小写，不含点）。 */
export const THEME_ASSET_EXTENSIONS = ["png", "jpg", "jpeg", "webp", "svg", "woff2", "ogg"] as const;
/** 允许的 capability（声明式：告诉启动器这个包想用哪些能力，不是权限）。 */
export const THEME_CAPABILITIES = ["background-image", "font", "sound"] as const;

export type ThemeAssetExtension = (typeof THEME_ASSET_EXTENSIONS)[number];
export type ThemeCapability = (typeof THEME_CAPABILITIES)[number];

// ---------------------------------------------------------------------------
//  变量白名单
// ---------------------------------------------------------------------------

export type ThemeVarKind = "color" | "length" | "number";

export interface ThemeVarSpec {
  kind: ThemeVarKind;
  /** number / length 的下限 / 上限（length 单位 px） */
  min?: number;
  max?: number;
}

/**
 * 外观包可以覆盖的令牌。
 *
 * 颜色：世界色（画布/层级/描边/文字/强调色家族/语义色）。
 * 长度：材质强度（Mica / 玻璃 / 壁纸模糊，0–40px）。
 * 数值：缩放轴（圆角 0–1.5 / 密度 0.85–1.15 / 字号 0.9–1.2）——
 *   这三个轴在「启用资源包」时**迁移成外观设置本身的值**（见 themes/library.ts），
 *   界面控件与包声明不会出现两套真相。
 *
 * 不在表里 = 不允许（`--ds-bg-image` 接受 URL、`--ds-acrylic-filter` 是滤镜、
 * `--ds-elevation-*` 是复合阴影，全部拒绝）。
 */
export const THEME_VAR_WHITELIST: Record<string, ThemeVarSpec> = {
  // 颜色：层级
  "--ds-canvas": { kind: "color" },
  "--ds-layer-1": { kind: "color" },
  "--ds-layer-2": { kind: "color" },
  "--ds-layer-3": { kind: "color" },
  "--ds-layer-hover": { kind: "color" },
  "--ds-border": { kind: "color" },
  "--ds-border-strong": { kind: "color" },
  // 颜色：文字
  "--ds-text": { kind: "color" },
  "--ds-text-secondary": { kind: "color" },
  "--ds-text-muted": { kind: "color" },
  // 颜色：强调色家族（on-accent 是填充面文字色）
  "--ds-accent": { kind: "color" },
  "--ds-accent-fill": { kind: "color" },
  "--ds-accent-hover": { kind: "color" },
  "--ds-accent-pressed": { kind: "color" },
  "--ds-accent-text": { kind: "color" },
  "--ds-on-accent": { kind: "color" },
  // 颜色：语义
  "--ds-success": { kind: "color" },
  "--ds-warning": { kind: "color" },
  "--ds-danger": { kind: "color" },
  // 材质强度
  "--ds-mica-blur": { kind: "length", min: 0, max: 40 },
  "--ds-glass-blur": { kind: "length", min: 0, max: 40 },
  "--ds-bg-blur": { kind: "length", min: 0, max: 40 },
  // 退役的缩放轴（N5）：仍接受以兼容 M5 导出的旧包，但启用时**丢弃不应用**
  // （见 themes/library.ts 的 RETIRED_AXIS_VARS——缩放控件已移除，布局只认标准档）
  "--ds-radius-scale": { kind: "number", min: 0, max: 1.5 },
  "--ds-density": { kind: "number", min: 0.85, max: 1.15 },
  "--ds-font-scale": { kind: "number", min: 0.9, max: 1.2 },
};

/** 外观包的「包 id」格式：小写字母数字与 `-`，2–64 字符。 */
export const THEME_ID_PATTERN = /^[a-z0-9][a-z0-9-]{1,63}$/;
/** 资源路径：`assets/` 下的相对路径，只允许安全字符。 */
const ASSET_PATH_PATTERN = /^assets\/(?:[a-z0-9][a-z0-9._-]*\/)*[a-z0-9][a-z0-9._-]*$/;
const COLOR_PATTERN = /^#(?:[0-9a-f]{3}|[0-9a-f]{4}|[0-9a-f]{6}|[0-9a-f]{8})$/i;
const LENGTH_PATTERN = /^(?:0|[1-9]\d{0,3}(?:\.\d{1,2})?)px$/;
const NUMBER_PATTERN = /^(?:0|1|0?\.\d{1,3})$/;
const SEMVER_PATTERN = /^\d{1,3}(?:\.\d{1,3}){0,2}(?:[-+][0-9a-z.-]{1,20})?$/i;

// ---------------------------------------------------------------------------
//  错误
// ---------------------------------------------------------------------------

export type ThemeErrorCode =
  | "zip-invalid"
  | "zip-unsupported"
  | "zip-too-large"
  | "zip-too-many-entries"
  | "missing-manifest"
  | "invalid-json"
  | "invalid-root"
  | "unsupported-schema"
  | "missing-field"
  | "invalid-field"
  | "too-many-vars"
  | "var-not-allowed"
  | "var-value-invalid"
  | "too-many-assets"
  | "asset-path-invalid"
  | "asset-type-not-allowed"
  | "asset-missing"
  | "asset-duplicate"
  | "image-too-large"
  | "too-many-capabilities"
  | "invalid-capability"
  | "unsupported-file"
  | "duplicate-entry"
  | "path-traversal"
  | "contrast-too-low"
  | "unreadable";

export interface ThemeError {
  code: ThemeErrorCode;
  /** 出问题的字段 / 变量名 / 条目名（可选） */
  field?: string;
  /** 具体细节（数值、路径、期望值）——用户能看到"为什么" */
  detail?: string;
}

/** 判断一个对象是不是 ThemeError（用于 catch/传播时的类型收窄）。 */
export function isThemeError(value: unknown): value is ThemeError {
  return (
    typeof value === "object" &&
    value !== null &&
    typeof (value as ThemeError).code === "string" &&
    (value as ThemeError).code.length > 0
  );
}

const fail = (code: ThemeErrorCode, field?: string, detail?: string): ThemeError => ({
  code,
  ...(field === undefined ? {} : { field }),
  ...(detail === undefined ? {} : { detail }),
});

// ---------------------------------------------------------------------------
//  清单类型
// ---------------------------------------------------------------------------

export interface ThemeManifest {
  schemaVersion: number;
  name: string;
  author: string;
  version: string;
  description?: string;
  /** dark / light：启用时建议切换的明暗模式（可缺省 = 不改用户设置） */
  scheme?: "light" | "dark";
  /** 变量覆盖（白名单内、值为颜色/长度/数值） */
  vars: Record<string, string>;
  /** 引用的资源（相对 zip 根，例如 assets/background.png） */
  assets: string[];
  capabilities: ThemeCapability[];
}

export interface ThemeValidationOptions {
  /** 解压器实际拿到的文件条目（含 theme.json / preview.png / assets/**）。
   *  传了就校验「清单引用的资源必须真的存在」；浏览器预览没有 zip 时可不传。 */
  availableEntries?: string[];
}

export interface ThemeValidationOk {
  ok: true;
  manifest: ThemeManifest;
}

export interface ThemeValidationFail {
  ok: false;
  error: ThemeError;
}

export type ThemeValidationResult = ThemeValidationOk | ThemeValidationFail;

// ---------------------------------------------------------------------------
//  校验
// ---------------------------------------------------------------------------

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function readString(
  raw: Record<string, unknown>,
  field: string,
  max: number,
  required: boolean,
): string | ThemeError {
  const value = raw[field];
  if (value === undefined || value === null || value === "") {
    if (required) return fail("missing-field", field, field);
    return "";
  }
  if (typeof value !== "string") return fail("invalid-field", field, `期望字符串，实际 ${typeof value}`);
  const text = value.trim();
  if (text.length > max) {
    return fail("invalid-field", field, `长度 ${text.length} 超过上限 ${max}`);
  }
  // 控制字符会污染界面/日志（如换行、NUL）
  if (/[\u0000-\u001f\u007f]/.test(text)) return fail("invalid-field", field, "包含控制字符");
  return text;
}

/** 校验路径：拒绝 `\`、绝对路径、`..`、盘符、控制字符。 */
export function checkAssetPath(path: string): ThemeError | null {
  if (path.length === 0 || path.length > 160) {
    return fail("asset-path-invalid", path, `长度 ${path.length}（允许 1–160）`);
  }
  if (path.includes("\\")) return fail("asset-path-invalid", path, "不允许反斜杠");
  if (path.includes("\u0000") || /[\u0000-\u001f\u007f]/.test(path)) {
    return fail("asset-path-invalid", path, "包含控制字符");
  }
  if (path.startsWith("/") || /^[a-zA-Z]:/.test(path)) {
    return fail("asset-path-invalid", path, "不允许绝对路径");
  }
  // 先看穿越，再报格式：`assets/../evil.js` 要明确说"路径穿越"
  const segments = path.split("/");
  if (segments.some((segment) => segment === "..")) {
    return fail("path-traversal", path, "包含 `..` 路径穿越段");
  }
  if (segments.some((segment) => segment === "" || segment === ".")) {
    return fail("asset-path-invalid", path, "包含空段或 `.` 段");
  }
  if (!ASSET_PATH_PATTERN.test(path)) {
    return fail("asset-path-invalid", path, "只允许 assets/ 下的小写字母、数字、点、下划线、连字符");
  }
  const extension = path.slice(path.lastIndexOf(".") + 1).toLowerCase();
  if (!(THEME_ASSET_EXTENSIONS as readonly string[]).includes(extension)) {
    return fail(
      "asset-type-not-allowed",
      path,
      `扩展名 .${extension}；只允许 ${THEME_ASSET_EXTENSIONS.join(" / ")}`,
    );
  }
  return null;
}

/** 校验单个变量（名字 + 值）。 */
export function checkThemeVar(name: string, value: unknown): ThemeError | null {
  const spec = THEME_VAR_WHITELIST[name];
  if (!spec) {
    return fail("var-not-allowed", name, "不在声明式变量白名单内（不接受 CSS/JS/URL/滤镜）");
  }
  if (typeof value !== "string" || value.length === 0 || value.length > 80) {
    return fail("var-value-invalid", name, "值必须是 1–80 字符的字符串");
  }
  if (/[;{}<>"'\\/]|\burl\s*\(|\bvar\s*\(|expression|javascript:/i.test(value)) {
    return fail("var-value-invalid", name, "包含 CSS/脚本/URL 片段");
  }
  if (spec.kind === "color") {
    if (!COLOR_PATTERN.test(value)) {
      return fail("var-value-invalid", name, `颜色必须是 #RGB / #RRGGBB / #RRGGBBAA，实际 "${value}"`);
    }
    return null;
  }
  if (spec.kind === "length") {
    if (!LENGTH_PATTERN.test(value)) {
      return fail("var-value-invalid", name, `长度必须是整数 px（如 "12px"），实际 "${value}"`);
    }
    const number = Number.parseFloat(value);
    if (spec.min !== undefined && number < spec.min) {
      return fail("var-value-invalid", name, `${number}px 小于下限 ${spec.min}px`);
    }
    if (spec.max !== undefined && number > spec.max) {
      return fail("var-value-invalid", name, `${number}px 超过上限 ${spec.max}px`);
    }
    return null;
  }
  // number
  if (!NUMBER_PATTERN.test(value)) {
    return fail("var-value-invalid", name, `数值必须形如 0.5 / 1，实际 "${value}"`);
  }
  const number = Number.parseFloat(value);
  if (spec.min !== undefined && number < spec.min) {
    return fail("var-value-invalid", name, `${number} 小于下限 ${spec.min}`);
  }
  if (spec.max !== undefined && number > spec.max) {
    return fail("var-value-invalid", name, `${number} 超过上限 ${spec.max}`);
  }
  return null;
}

/**
 * 校验 theme.json 的完整结构。
 *
 * 调用方：Rust 解压后把 `theme.json` 原文交给前端做这一层（见 themes/library.ts），
 * 以及 `scripts/ui-check.mjs` 的 Node 静态用例。返回第一条具体错误，不做"尽力修复"。
 */
export function validateThemeManifest(
  raw: unknown,
  options: ThemeValidationOptions = {},
): ThemeValidationResult {
  if (!isRecord(raw)) {
    return { ok: false, error: fail("invalid-root", "theme.json", "顶层必须是 JSON 对象") };
  }

  // schemaVersion：先校验它，未知版本要给出"支持 1"的具体提示
  const schemaVersion = raw.schemaVersion;
  if (schemaVersion === undefined) {
    return { ok: false, error: fail("missing-field", "schemaVersion", "缺少 schemaVersion") };
  }
  if (typeof schemaVersion !== "number" || !Number.isInteger(schemaVersion)) {
    return { ok: false, error: fail("invalid-field", "schemaVersion", "schemaVersion 必须是整数") };
  }
  if (schemaVersion !== THEME_SCHEMA_VERSION) {
    return {
      ok: false,
      error: fail(
        "unsupported-schema",
        "schemaVersion",
        `${schemaVersion}（当前启动器只支持 schemaVersion ${THEME_SCHEMA_VERSION}）`,
      ),
    };
  }

  const name = readString(raw, "name", 64, true);
  if (!name) return { ok: false, error: fail("missing-field", "name", "缺少 name") };
  if (typeof name !== "string") return { ok: false, error: name };

  const author = readString(raw, "author", 64, true);
  if (typeof author !== "string") return { ok: false, error: author };
  if (!author) return { ok: false, error: fail("missing-field", "author", "缺少 author") };

  const version = readString(raw, "version", 32, true);
  if (typeof version !== "string") return { ok: false, error: version };
  if (!version) return { ok: false, error: fail("missing-field", "version", "缺少 version") };
  if (!SEMVER_PATTERN.test(version)) {
    return { ok: false, error: fail("invalid-field", "version", `版本号 "${version}" 不是 1.0.0 这类格式`) };
  }

  const description = readString(raw, "description", 140, false);
  if (typeof description !== "string") return { ok: false, error: description };

  // scheme（可选）
  let scheme: "light" | "dark" | undefined;
  if (raw.scheme !== undefined && raw.scheme !== null && raw.scheme !== "") {
    if (raw.scheme !== "light" && raw.scheme !== "dark") {
      return {
        ok: false,
        error: fail("invalid-field", "scheme", `只允许 "light" / "dark"，实际 "${String(raw.scheme)}"`),
      };
    }
    scheme = raw.scheme;
  }

  // vars
  if (raw.vars === undefined) {
    return { ok: false, error: fail("missing-field", "vars", "缺少 vars（可以是空对象）") };
  }
  if (!isRecord(raw.vars)) {
    return { ok: false, error: fail("invalid-field", "vars", "vars 必须是对象") };
  }
  const entries = Object.entries(raw.vars);
  if (entries.length > THEME_MAX_VARS) {
    return {
      ok: false,
      error: fail("too-many-vars", "vars", `${entries.length} 个变量（上限 ${THEME_MAX_VARS}）`),
    };
  }
  const vars: Record<string, string> = {};
  for (const [varName, value] of entries) {
    const problem = checkThemeVar(varName, value);
    if (problem) return { ok: false, error: problem };
    vars[varName] = value as string;
  }

  // assets（可选；引用必须存在）
  const assets: string[] = [];
  if (raw.assets !== undefined && raw.assets !== null) {
    if (!Array.isArray(raw.assets)) {
      return { ok: false, error: fail("invalid-field", "assets", "assets 必须是字符串数组") };
    }
    if (raw.assets.length > THEME_MAX_ASSETS) {
      return {
        ok: false,
        error: fail("too-many-assets", "assets", `${raw.assets.length} 个资源（上限 ${THEME_MAX_ASSETS}）`),
      };
    }
    for (const item of raw.assets) {
      if (typeof item !== "string") {
        return { ok: false, error: fail("invalid-field", "assets", "assets 里出现非字符串") };
      }
      const problem = checkAssetPath(item);
      if (problem) return { ok: false, error: problem };
      if (assets.includes(item)) {
        return { ok: false, error: fail("asset-duplicate", item, "同一个资源被引用两次") };
      }
      if (options.availableEntries && !options.availableEntries.includes(item)) {
        return { ok: false, error: fail("asset-missing", item, "theme.json 引用了不存在的资源") };
      }
      assets.push(item);
    }
  }

  // capabilities（可选）
  const capabilities: ThemeCapability[] = [];
  if (raw.capabilities !== undefined && raw.capabilities !== null) {
    if (!Array.isArray(raw.capabilities)) {
      return { ok: false, error: fail("invalid-field", "capabilities", "capabilities 必须是字符串数组") };
    }
    if (raw.capabilities.length > THEME_MAX_CAPABILITIES) {
      return {
        ok: false,
        error: fail(
          "too-many-capabilities",
          "capabilities",
          `${raw.capabilities.length} 个（上限 ${THEME_MAX_CAPABILITIES}）`,
        ),
      };
    }
    for (const item of raw.capabilities) {
      if (typeof item !== "string" || !(THEME_CAPABILITIES as readonly string[]).includes(item)) {
        return {
          ok: false,
          error: fail(
            "invalid-capability",
            String(item),
            `只允许 ${THEME_CAPABILITIES.join(" / ")}`,
          ),
        };
      }
      capabilities.push(item as ThemeCapability);
    }
  }

  const manifest: ThemeManifest = {
    schemaVersion,
    name,
    author,
    version,
    vars,
    assets,
    capabilities,
  };
  if (description) manifest.description = description;
  if (scheme) manifest.scheme = scheme;
  return { ok: true, manifest };
}

/**
 * 校验「变量落地后」的关键正文对比度（WCAG 相对亮度公式）。
 *
 * 用于启用外观包前的安全闸：包可以只改背景色不改文字色，也可能把文字压到
 * 看不清。阈值与 ui-check 的令牌断言一致：正文/次文字/muted ≥ 4.5:1。
 * 传入的是**落地后的实际颜色**（调用方从 getComputedStyle 读），不是清单值。
 */
export function relativeLuminance(rgb: [number, number, number]): number {
  const channel = (value: number): number => {
    const c = value / 255;
    return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
  };
  return 0.2126 * channel(rgb[0]) + 0.7152 * channel(rgb[1]) + 0.0722 * channel(rgb[2]);
}

export function contrastRatio(
  foreground: [number, number, number],
  background: [number, number, number],
): number {
  const a = relativeLuminance(foreground);
  const b = relativeLuminance(background);
  const light = Math.max(a, b);
  const dark = Math.min(a, b);
  return (light + 0.05) / (dark + 0.05);
}

/** 解析 `#RGB` / `#RRGGBB` / `#RRGGBBAA` 为 [r,g,b]；失败返回 null。 */
export function parseHexColor(value: string): [number, number, number] | null {
  const text = value.trim();
  if (!COLOR_PATTERN.test(text)) return null;
  let hex = text.slice(1);
  if (hex.length === 3 || hex.length === 4) {
    hex = hex
      .slice(0, 3)
      .split("")
      .map((ch) => ch + ch)
      .join("");
  }
  return [
    Number.parseInt(hex.slice(0, 2), 16),
    Number.parseInt(hex.slice(2, 4), 16),
    Number.parseInt(hex.slice(4, 6), 16),
  ];
}

/** 对比度阈值（与 ui-check 的 CONTRAST_CHECK 一致）。 */
export const CONTRAST_MIN_BODY = 4.5;
export const CONTRAST_MIN_LARGE = 3;

/**
 * 检查一组落地后的令牌颜色是否仍可读。
 * `pairs` 由调用方给出（label + 前景 + 背景），返回第一条不达标项。
 */
export function checkContrastPairs(
  pairs: { label: string; foreground: string; background: string; min: number }[],
): ThemeError | null {
  for (const pair of pairs) {
    const foreground = parseHexColor(pair.foreground);
    const background = parseHexColor(pair.background);
    if (!foreground || !background) continue;
    const ratio = contrastRatio(foreground, background);
    if (ratio < pair.min) {
      return fail(
        "contrast-too-low",
        pair.label,
        `${pair.foreground} 对 ${pair.background} = ${ratio.toFixed(2)}:1（要求 ≥ ${pair.min}:1）`,
      );
    }
  }
  return null;
}
