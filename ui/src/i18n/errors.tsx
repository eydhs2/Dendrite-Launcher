/**
 * Core 错误码 → 用户可读文案（M4 · REFINED-MATRIX §6「Core 错误」）。
 * ---------------------------------------------------------------------------
 * 为什么前端要有一层映射：
 *   Core 的 ErrorDetail 同时带 `code`（稳定枚举）与 `message`（Core 侧中文）。
 *   英文界面下直接显示 Core 的 message 会中英混排；但错误码是稳定的，所以
 *   「已登记的错误码 → 当前语言文案」，「未登记的 → 原样显示原文 + 复制诊断」。
 *   错误码以 `proto/launcher.proto` 的 ErrorCode 枚举为唯一来源（不重复定义数值，
 *   只镜像字符串名；新增码在这里补一条映射即可）。
 *
 * 文案原则：是什么 + 怎么办（错误态模板见 DESIGN.md）。
 */
import { t, type MessageKey } from "./index";
import { useSnackbar } from "../ui";

/** proto/launcher.proto · ErrorCode 的字符串形态（Rust/gRPC 透传名）。 */
export const CORE_ERROR_CODES = [
  "ERROR_CODE_UNSPECIFIED",
  "ERROR_CODE_INTERNAL",
  "ERROR_CODE_INVALID_ARGUMENT",
  "ERROR_CODE_NOT_FOUND",
  "ERROR_CODE_PERMISSION_DENIED",
  "ERROR_CODE_UNAUTHENTICATED",
  "ERROR_CODE_UNIMPLEMENTED",
  "ERROR_CODE_TASK_CANCELLED",
  "ERROR_CODE_TASK_BUSY",
  "ERROR_CODE_JAVA_NOT_FOUND",
  "ERROR_CODE_JAVA_UNSUPPORTED",
  "ERROR_CODE_VERSION_NOT_FOUND",
  "ERROR_CODE_LOADER_UNSUPPORTED",
  "ERROR_CODE_LOADER_INSTALL_FAILED",
  "ERROR_CODE_INSTANCE_LOCKED",
  "ERROR_CODE_INSTANCE_NOT_FOUND",
  "ERROR_CODE_DOWNLOAD_FAILED",
  "ERROR_CODE_CHECKSUM_MISMATCH",
  "ERROR_CODE_MIRROR_UNAVAILABLE",
  "ERROR_CODE_DISK_FULL",
  "ERROR_CODE_AUTH_FAILED",
  "ERROR_CODE_AUTH_EXPIRED",
  "ERROR_CODE_AUTH_CANCELLED",
  "ERROR_CODE_GAME_ALREADY_RUNNING",
  "ERROR_CODE_GAME_LAUNCH_FAILED",
  "ERROR_CODE_GAME_NOT_RUNNING",
] as const;

export type CoreErrorCode = (typeof CORE_ERROR_CODES)[number];

/** 枚举 → 文案 key。UNSPECIFIED 视为「未分类」，显示通用兜底。 */
const CORE_ERROR_KEYS: Record<CoreErrorCode, MessageKey> = {
  ERROR_CODE_UNSPECIFIED: "errors.unknown",
  ERROR_CODE_INTERNAL: "errors.internal",
  ERROR_CODE_INVALID_ARGUMENT: "errors.invalidArgument",
  ERROR_CODE_NOT_FOUND: "errors.notFound",
  ERROR_CODE_PERMISSION_DENIED: "errors.permissionDenied",
  ERROR_CODE_UNAUTHENTICATED: "errors.unauthenticated",
  ERROR_CODE_UNIMPLEMENTED: "errors.unimplemented",
  ERROR_CODE_TASK_CANCELLED: "errors.taskCancelled",
  ERROR_CODE_TASK_BUSY: "errors.taskBusy",
  ERROR_CODE_JAVA_NOT_FOUND: "errors.javaNotFound",
  ERROR_CODE_JAVA_UNSUPPORTED: "errors.javaUnsupported",
  ERROR_CODE_VERSION_NOT_FOUND: "errors.versionNotFound",
  ERROR_CODE_LOADER_UNSUPPORTED: "errors.loaderUnsupported",
  ERROR_CODE_LOADER_INSTALL_FAILED: "errors.loaderInstallFailed",
  ERROR_CODE_INSTANCE_LOCKED: "errors.instanceLocked",
  ERROR_CODE_INSTANCE_NOT_FOUND: "errors.instanceNotFound",
  ERROR_CODE_DOWNLOAD_FAILED: "errors.downloadFailed",
  ERROR_CODE_CHECKSUM_MISMATCH: "errors.checksumMismatch",
  ERROR_CODE_MIRROR_UNAVAILABLE: "errors.mirrorUnavailable",
  ERROR_CODE_DISK_FULL: "errors.diskFull",
  ERROR_CODE_AUTH_FAILED: "errors.authFailed",
  ERROR_CODE_AUTH_EXPIRED: "errors.authExpired",
  ERROR_CODE_AUTH_CANCELLED: "errors.authCancelled",
  ERROR_CODE_GAME_ALREADY_RUNNING: "errors.gameAlreadyRunning",
  ERROR_CODE_GAME_LAUNCH_FAILED: "errors.gameLaunchFailed",
  ERROR_CODE_GAME_NOT_RUNNING: "errors.gameNotRunning",
};

export function isCoreErrorCode(code: string | null | undefined): code is CoreErrorCode {
  return Boolean(code) && (CORE_ERROR_CODES as readonly string[]).includes(code as string);
}

/**
 * 错误码 → 当前语言文案；未映射返回 null（调用方回退到原始 message）。
 */
export function describeCoreError(code: string | null | undefined): string | null {
  if (!isCoreErrorCode(code) || code === "ERROR_CODE_UNSPECIFIED") return null;
  return t(CORE_ERROR_KEYS[code]);
}

/** 复制诊断用的原文：错误码 + Core message（排障时贴给开发者）。 */
export function coreErrorDiagnostics(
  code: string | null | undefined,
  message: string | null | undefined,
): string {
  return [code ?? "ERROR_CODE_UNKNOWN", message ?? ""].filter(Boolean).join(": ");
}

/**
 * 渲染一条 Core 错误：已映射显示本地化文案，未映射显示原文。
 * 原文永远通过 `CopyDiagnosticsButton` 可达，不会被吞掉。
 */
export function CoreErrorMessage({
  code,
  message,
  fallback,
}: {
  code?: string | null;
  message?: string | null;
  fallback?: string;
}) {
  const mapped = describeCoreError(code);
  if (mapped) return <>{mapped}</>;
  return <>{message || fallback || t("errors.unknown")}</>;
}

/** 「复制诊断」文本按钮：把错误码 + 原文复制到剪贴板，并给 toast 反馈。 */
export function CopyDiagnosticsButton({
  code,
  message,
}: {
  code?: string | null;
  message?: string | null;
}) {
  const notify = useSnackbar();
  return (
    <button
      type="button"
      className="link-button"
      onClick={() => {
        void navigator.clipboard
          .writeText(coreErrorDiagnostics(code, message))
          .then(() => notify(t("common.copied")))
          .catch(() => notify(t("common.copyFailed"), "error"));
      }}
    >
      {t("common.copyDiagnostics")}
    </button>
  );
}
