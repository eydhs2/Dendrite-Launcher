import type { ReactNode } from "react";

/**
 * SectionHeader —— 页面内区块标题。
 *
 * 规格：16/600 标题 + 可选等宽计数 + 12/muted 说明 + 右侧动作。
 * 层级靠尺寸/颜色/间距，不靠加粗；不要在这里再套一层卡片。
 */
export interface SectionHeaderProps {
  title: ReactNode;
  subtitle?: ReactNode;
  /** 等宽计数（如 “3” / “12 个版本”），11/12 mono muted */
  count?: ReactNode;
  /** 区块级动作（最多一个主操作，其余用文本按钮） */
  actions?: ReactNode;
  className?: string;
  id?: string;
}

export function SectionHeader({
  title,
  subtitle,
  count,
  actions,
  className = "",
  id,
}: SectionHeaderProps) {
  return (
    <div className={`ds-section-header${className ? ` ${className}` : ""}`} id={id}>
      <div className="ds-section-header-main">
        <div className="ds-section-heading">
          <h2 className="ds-section-title">{title}</h2>
          {count !== undefined && <span className="ds-section-count">{count}</span>}
        </div>
        {subtitle !== undefined && <p className="ds-section-subtitle">{subtitle}</p>}
      </div>
      {actions !== undefined && <div className="ds-section-actions">{actions}</div>}
    </div>
  );
}
