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
  shapeScale?: number;
  density?: "compact" | "standard" | "comfortable";
  fontScale?: number;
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
