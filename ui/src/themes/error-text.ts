/**
 * 外观包错误 → 用户可读文案（具体原因，不是「导入失败」四个字）。
 *
 * key 统一放在 `themes.*` 命名空间；`field` / `detail` 由调用方拼在文案后面，
 * 这样校验层永远不需要知道当前语言。
 */

import { t, type MessageKey } from "../i18n";
import type { ThemeError, ThemeErrorCode } from "./manifest";

const ERROR_KEYS: Record<ThemeErrorCode, MessageKey> = {
  "zip-invalid": "themes.errorZipInvalid",
  "zip-unsupported": "themes.errorZipUnsupported",
  "zip-too-large": "themes.errorZipTooLarge",
  "zip-too-many-entries": "themes.errorZipTooManyEntries",
  "missing-manifest": "themes.errorMissingManifest",
  "invalid-json": "themes.errorInvalidJson",
  "invalid-root": "themes.errorInvalidRoot",
  "unsupported-schema": "themes.errorUnsupportedSchema",
  "missing-field": "themes.errorMissingField",
  "invalid-field": "themes.errorInvalidField",
  "too-many-vars": "themes.errorTooManyVars",
  "var-not-allowed": "themes.errorVarNotAllowed",
  "var-value-invalid": "themes.errorVarValueInvalid",
  "too-many-assets": "themes.errorTooManyAssets",
  "asset-path-invalid": "themes.errorAssetPathInvalid",
  "asset-type-not-allowed": "themes.errorAssetTypeNotAllowed",
  "asset-missing": "themes.errorAssetMissing",
  "asset-duplicate": "themes.errorAssetDuplicate",
  "image-too-large": "themes.errorImageTooLarge",
  "too-many-capabilities": "themes.errorTooManyCapabilities",
  "invalid-capability": "themes.errorInvalidCapability",
  "unsupported-file": "themes.errorUnsupportedFile",
  "duplicate-entry": "themes.errorDuplicateEntry",
  "path-traversal": "themes.errorPathTraversal",
  "contrast-too-low": "themes.errorContrastTooLow",
  unreadable: "themes.errorUnreadable",
};

/** 错误码 → 文案 key（未知码回退到 unreadable，不会出现空白提示）。 */
export function themeErrorKey(code: string): MessageKey {
  return ERROR_KEYS[code as ThemeErrorCode] ?? "themes.errorUnreadable";
}

/** 拼出「是什么 + 具体在哪 / 是什么值」的一行错误，给横幅展示。 */
export function describeThemeError(error: ThemeError): string {
  const head = t(themeErrorKey(error.code));
  const parts: string[] = [head];
  if (error.field) parts.push(`[${error.field}]`);
  if (error.detail) parts.push(error.detail);
  return parts.join(" ");
}
