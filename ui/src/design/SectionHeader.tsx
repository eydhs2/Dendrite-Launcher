import type { ReactNode } from "react";

/**
 * SectionHeader —— 页面内区块标题。
 *
 * 规格（R8 P0-1 起）：16/600 标题 + 可选等宽计数 + 右侧动作。
 * **不再渲染区块副标题**：设计说明式的一句话解释是「文档感」的主要来源
 * （HMCL 的内容区没有任何解释自己怎么设计的句子）。需要保留的信息降级为
 * 标题 tooltip（`subtitle` 仍接收，只做悬停提示，不占纵向空间）。
 *
 * 层级靠尺寸/颜色/间距，不靠加粗；不要在这里再套一层卡片。
 */
export interface SectionHeaderProps {
  title: ReactNode;
  /** 已退役的区块副标题：仅作为标题 tooltip 保留信息，不渲染成段落。 */
  subtitle?: ReactNode;
  /** 等宽计数（如 “3” / “12 个版本”），11/12 mono muted */
  count?: ReactNode;
  /** 区块级动作（最多一个主操作，其余用文本/图标按钮） */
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
  const tooltip = typeof subtitle === "string" && subtitle !== "" ? subtitle : undefined;
  return (
    <div className={`ds-section-header${className ? ` ${className}` : ""}`} id={id}>
      <div className="ds-section-header-main">
        <div className="ds-section-heading">
          <h2 className="ds-section-title" title={tooltip}>
            {title}
          </h2>
          {count !== undefined && <span className="ds-section-count">{count}</span>}
        </div>
      </div>
      {actions !== undefined && <div className="ds-section-actions">{actions}</div>}
    </div>
  );
}
