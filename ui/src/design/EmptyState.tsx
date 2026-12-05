import type { ReactNode } from "react";
import { Logo } from "../Logo";

/**
 * EmptyState —— 空态。
 *
 * 规格（见 /DESIGN.md「Components · 空态」）：
 *   品牌标记 48 + 标题 14/500 + 说明 12/muted + **一个主操作**（可选次操作）。
 *   垂直居中于内容区；说明要解释“为什么是空的 + 下一步做什么”，
 *   禁止只写一句「暂无数据」。
 */
export interface EmptyStateProps {
  title: ReactNode;
  description?: ReactNode;
  /** 主操作（对应“下一步做什么”） */
  action?: ReactNode;
  /** 次操作（如“查看帮助”），别和主操作同权重 */
  secondaryAction?: ReactNode;
  /** 自定义标记；默认品牌标记 48 */
  mark?: ReactNode;
  className?: string;
}

export function EmptyState({
  title,
  description,
  action,
  secondaryAction,
  mark,
  className = "",
}: EmptyStateProps) {
  return (
    <div className={`ds-empty${className ? ` ${className}` : ""}`} role="status">
      <div className="ds-empty-mark" aria-hidden="true">
        {mark ?? <Logo size={48} />}
      </div>
      <div className="ds-empty-title">{title}</div>
      {description !== undefined && <div className="ds-empty-desc">{description}</div>}
      {(action !== undefined || secondaryAction !== undefined) && (
        <div className="ds-empty-actions">
          {action}
          {secondaryAction}
        </div>
      )}
    </div>
  );
}
