/**
 * 外观资源包的共享类型。
 *
 * `ThemePackModel` 是界面真正消费的模型：内置包（Graphite / Fluent Light /
 * High Contrast / Performance）与导入包（`.dendrite-theme` 解压结果）统一成它，
 * 列表 / 启用 / 删除 / 导出都不需要区分来源。
 */

import type { ThemeError } from "./manifest";

export type ThemePackSource = "builtin" | "imported";

/** 启用外观包时允许一并应用的「个性化设置推荐值」（仅内置包会带）。 */
export interface ThemePackAppearancePatch {
  scheme?: "light" | "dark";
  performanceMode?: boolean;
  motion?: "full" | "reduced" | "off";
  acrylic?: boolean;
  elevation?: boolean;
  micaBlur?: number;
}

export interface ThemePackModel {
  id: string;
  name: string;
  author: string;
  version: string;
  description?: string;
  source: ThemePackSource;
  /** 建议明暗（缺省 = 保持用户当前明暗） */
  scheme?: "light" | "dark";
  /** 变量覆盖：内置包按当前解析明暗给出；导入包是清单原文 */
  vars: Record<string, string>;
  assets: string[];
  capabilities: string[];
  /** 导入包 preview.png 的绝对路径（浏览器预览为空） */
  previewPath?: string;
  /** 导入包的解压目录（绝对路径；资源解析用） */
  dir?: string;
  installedAtMs?: number;
  /** 内置包的启用补丁（导入包没有） */
  appearance?: ThemePackAppearancePatch;
}

// ---------------------------------------------------------------------------
//  与 Rust 命令一一对应的 DTO（Rust 侧 camelCase）
// ---------------------------------------------------------------------------

export interface ThemePackDto {
  id: string;
  name: string;
  author: string;
  version: string;
  description: string;
  /** "" | "light" | "dark" */
  scheme: string;
  vars: Record<string, string>;
  assets: string[];
  capabilities: string[];
  previewPath: string;
  dir: string;
  installedAtMs: number;
}

export interface ThemeImportErrorDto {
  code: string;
  field?: string | null;
  detail?: string | null;
}

/** 导入结果：校验失败不算 IPC 错误，用 ok/error  discriminated union 回传。 */
export interface ThemeImportOutcomeDto {
  ok: boolean;
  pack?: ThemePackDto | null;
  error?: ThemeImportErrorDto | null;
}

/** 导出时要求 Rust 打包进 zip 的资源：zip 内路径 ← 源文件绝对路径。 */
export interface ThemeExportAssetDto {
  zipPath: string;
  sourcePath: string;
}

// ---------------------------------------------------------------------------
//  系统字体（N5 · 设置 → 外观 → 字体）
//
//  Rust 只回「家族名 + 来源」，不回字体文件/字重表：
//    · 家族名是 CSS font-family 的唯一输入，前端再拼「世界默认栈」兜底；
//    · 字重不跟字体走——界面只用设计系统的 400/500/600（SAFE_UI_WEIGHTS），
//      不让用户把标题设成 Light 导致低对比或把正文设成 Black。
// ---------------------------------------------------------------------------

/** 单个系统字体家族（Rust `list_system_fonts` 的 DTO）。 */
export interface SystemFontDto {
  /** CSS font-family 里使用的家族名（已去掉 (TrueType) 等后缀） */
  family: string;
  /** 展示名（当前与 family 相同；保留字段给以后本地化字体名） */
  displayName: string;
  /** "machine"（HKLM 全局安装）| "user"（HKCU 当前用户安装） */
  source: string;
}

/** 系统字体枚举结果：失败不算 IPC 错误，回空列表 + 原因。 */
export interface SystemFontsDto {
  fonts: SystemFontDto[];
  /** 是否因数量上限被截断（前端只展示前 N 个，避免下拉过长） */
  truncated: boolean;
  /** 空列表时的原因（前端降级为「常见字体检测」） */
  detail: string;
}

/** 把 Rust DTO 映射成界面模型（preview 可用路径统一成字符串）。 */
export function fromThemePackDto(dto: ThemePackDto): ThemePackModel {
  return {
    id: dto.id,
    name: dto.name,
    author: dto.author,
    version: dto.version,
    description: dto.description || undefined,
    source: "imported",
    scheme: dto.scheme === "light" || dto.scheme === "dark" ? dto.scheme : undefined,
    vars: { ...dto.vars },
    assets: [...dto.assets],
    capabilities: [...dto.capabilities],
    previewPath: dto.previewPath || undefined,
    dir: dto.dir || undefined,
    installedAtMs: dto.installedAtMs,
  };
}

/** 类型收窄：`isThemeError` 的 re-export（UI 层调用方便）。 */
export type { ThemeError };
