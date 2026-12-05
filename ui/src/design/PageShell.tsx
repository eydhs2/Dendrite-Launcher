import type { ReactNode } from "react";

/**
 * PageShell —— 所有一级页面的唯一骨架。
 *
 * 规格（见 /DESIGN.md「Layout」）：
 *   h1 26/600（全页唯一）+ 副标题 13/muted（≤1 行）+ 右侧操作区（主操作最多 1 个）
 *   ────────────────────────────────
 *   内容区（默认 max-width 1120，居中）
 *
 * 页面自己**不允许**再写标题字号、页面 padding、内容最大宽。
 * 滚动只发生在 PageShell 内部（.ds-page 是滚动容器）。
 */
export interface PageShellProps {
  /** 页面标题（h1，26/600；每页最多一个） */
  title: ReactNode;
  /** 副标题：13/12 muted，单行截断；写“这页能做什么”，不写品牌口号 */
  subtitle?: ReactNode;
  /** 右侧操作区：主操作最多 1 个，其余降级为次按钮/图标按钮 */
  actions?: ReactNode;
  /** 标题与内容之间的工具栏（搜索、筛选、视图切换）；无则不占空间 */
  toolbar?: ReactNode;
  /** 页面内容 */
  children: ReactNode;
  /** 内容最大宽：默认 1120（阅读型页面）；wide = 表格/画廊铺满 */
  width?: "default" | "wide";
  className?: string;
  /** 供自动化断言/A11y 定位使用 */
  id?: string;
  testId?: string;
}

export function PageShell({
  title,
  subtitle,
  actions,
  toolbar,
  children,
  width = "default",
  className = "",
  id,
  testId,
}: PageShellProps) {
  return (
    <div className={`ds-page${className ? ` ${className}` : ""}`} id={id} data-testid={testId}>
      <div className={`ds-page-inner${width === "wide" ? " is-wide" : ""}`}>
        <header className="ds-page-head">
          <div className="ds-page-heading">
            <h1 className="ds-page-title">{title}</h1>
            {subtitle !== undefined && <p className="ds-page-subtitle">{subtitle}</p>}
          </div>
          {actions !== undefined && <div className="ds-page-actions">{actions}</div>}
        </header>
        {toolbar !== undefined && <div className="ds-page-toolbar">{toolbar}</div>}
        <div className="ds-page-body">{children}</div>
      </div>
    </div>
  );
}
