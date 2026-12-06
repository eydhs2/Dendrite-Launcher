import type { ReactNode } from "react";
import { Icon } from "../icons";
import { t } from "../i18n";

/**
 * ErrorState —— 错误态。
 *
 * 规格：左侧 2px danger 条 + surface-1 底 + 13 正文；标题说明“什么失败了”，
 * 正文说明“为什么 + 怎么恢复”，可选 detail 用等宽块展示原始错误。
 * 恢复动作最多一个主操作（重试），其余为文本按钮。
 */
export interface ErrorStateProps {
  /** 标题；默认「加载失败」 */
  title?: ReactNode;
  /** 失败原因 + 恢复方向（必填，不允许只写“出错了”） */
  message: ReactNode;
  /** 原始错误/日志（等宽、可滚动、可选中） */
  detail?: ReactNode;
  /** 重试回调（渲染为「重试」按钮） */
  onRetry?: () => void;
  retryLabel?: string;
  /** 额外的恢复动作（文本按钮） */
  action?: ReactNode;
  className?: string;
}

export function ErrorState({
  title = t("common.couldnTLoad"),
  message,
  detail,
  onRetry,
  retryLabel = t("common.retry"),
  action,
  className = "",
}: ErrorStateProps) {
  return (
    <div className={`ds-error${className ? ` ${className}` : ""}`} role="alert">
      <div className="ds-error-head">
        <Icon name="error" size={16} />
        <span>{title}</span>
      </div>
      <div className="ds-error-message">{message}</div>
      {detail !== undefined && <pre className="ds-error-detail selectable">{detail}</pre>}
      {(onRetry !== undefined || action !== undefined) && (
        <div className="ds-error-actions">
          {onRetry !== undefined && (
            <button type="button" className="btn btn-outlined" onClick={onRetry}>
              <Icon name="refresh" size={16} />
              {retryLabel}
            </button>
          )}
          {action}
        </div>
      )}
    </div>
  );
}
