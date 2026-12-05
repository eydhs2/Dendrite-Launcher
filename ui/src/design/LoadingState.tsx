import type { ReactNode } from "react";

/**
 * LoadingState —— 加载态（骨架屏，不用转圈）。
 *
 * 世界规定：surface-2 → surface-3 脉冲，1.2s，低频；不给大面积 spinner。
 * 行数默认 3；有已知阶段文案时传给 label（如「正在读取实例列表…」）。
 */
export interface LoadingStateProps {
  /** 12/muted 阶段说明；没有就不显示 */
  label?: ReactNode;
  /** 骨架行数（1–8），默认 3 */
  rows?: number;
  /** 每行右侧是否带短块（表格型页面用） */
  withTrailing?: boolean;
  className?: string;
}

export function LoadingState({
  label,
  rows = 3,
  withTrailing = true,
  className = "",
}: LoadingStateProps) {
  const count = Math.min(8, Math.max(1, rows));
  return (
    <div className={`ds-loading${className ? ` ${className}` : ""}`} role="status" aria-live="polite">
      {label !== undefined && <div className="ds-loading-label">{label}</div>}
      <div className="ds-loading-rows">
        {Array.from({ length: count }, (_, index) => (
          <div className="ds-loading-row" key={index}>
            <div className="skeleton" style={{ height: 12, width: `${100 - index * 6}%` }} />
            {withTrailing && <div className="skeleton" style={{ height: 12 }} />}
          </div>
        ))}
      </div>
    </div>
  );
}
