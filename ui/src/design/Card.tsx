import type { ReactNode } from "react";

/**
 * Card —— 唯一的卡片原语。
 *
 * 规格（见 /DESIGN.md「Components · Cards」）：
 *   surface-1 底 + 1px border + radius 8 + padding 16，**零阴影**，**不嵌套卡片**。
 *   需要在一个卡片里再分组时，用 `variant="inset"`（surface-2 + 细分隔线），
 *   不要放第二张卡。
 *
 * 旧页面里的 `.ui-card` / `.card` 也会落到同一表面，迁移完成后可以删除。
 */
export interface CardProps {
  /** 卡片标题（13/600），可选 */
  title?: ReactNode;
  /** 标题下方的 12/muted 补充说明（≤2 行） */
  subtitle?: ReactNode;
  /** 标题行右侧动作（图标按钮/文本按钮，不要放第二个主按钮） */
  actions?: ReactNode;
  /** 卡片底部动作区（分隔线上方） */
  footer?: ReactNode;
  /** default = surface-1 卡片；inset = 卡内分组；flat = 无边框无底色 */
  variant?: "default" | "inset" | "flat";
  /** md = 16（默认）；sm = 12（紧凑行卡） */
  padding?: "md" | "sm";
  as?: "section" | "div" | "article" | "aside";
  className?: string;
  children?: ReactNode;
  id?: string;
  testId?: string;
}

export function Card({
  title,
  subtitle,
  actions,
  footer,
  variant = "default",
  padding = "md",
  as: Component = "section",
  className = "",
  children,
  id,
  testId,
}: CardProps) {
  const classes = [
    "ds-card",
    variant === "inset" ? "is-inset" : "",
    variant === "flat" ? "is-flat" : "",
    padding === "sm" ? "is-compact" : "",
    className,
  ]
    .filter(Boolean)
    .join(" ");

  return (
    <Component className={classes} id={id} data-testid={testId}>
      {(title !== undefined || actions !== undefined) && (
        <div className="ds-card-head">
          <div className="ds-card-head-main">
            {title !== undefined && <div className="ds-card-title">{title}</div>}
            {subtitle !== undefined && <div className="ds-card-subtitle">{subtitle}</div>}
          </div>
          {actions !== undefined && <div className="ds-card-actions">{actions}</div>}
        </div>
      )}
      {children !== undefined && (
        <div className={`ds-card-body${title !== undefined || actions !== undefined ? " has-head" : ""}`}>
          {children}
        </div>
      )}
      {footer !== undefined && <div className="card-foot">{footer}</div>}
    </Component>
  );
}
