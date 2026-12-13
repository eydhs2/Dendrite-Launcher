import { createPortal } from "react-dom";
import { useLayoutEffect, useState, type ReactNode } from "react";

/**
 * PageShell —— 所有一级页面的唯一骨架（R8 P0-1 起「标题在标题栏」）。
 *
 * 结构（HMCL 口径：内容区没有页面级 chrome，标题只在 40px 标题栏里）：
 *
 *   ┌ 标题栏 40（.title-bar）：品牌 | 当前页名 14/600 | 页面动作 | Core 状态 | 窗口控制
 *   └ 内容区（.ds-page，唯一滚动容器）
 *       ├ 可选工具栏（搜索 / 筛选 / 页签，32 高控件带）
 *       └ 内容（.ds-page-body）：从第一条数据开始
 *
 * PageShell 通过 portal 把 `title` 与 `actions` 放进标题栏的两个槽位
 * （id 见 TITLEBAR_*_SLOT_ID）；内容区不再渲染 h1 / 副标题 / 动作行。
 * 页面副标题降级为页面名的 tooltip：信息还在，但不占纵向空间。
 *
 * 页面自己**不允许**再写标题字号、页面 padding、页面级动作行。
 * 正文宽度对阅读型页面（条款/关于）保留 1120 上限；表格/画廊用 width="wide"。
 */
export const TITLEBAR_TITLE_SLOT_ID = "ds-titlebar-title-slot";
export const TITLEBAR_ACTIONS_SLOT_ID = "ds-titlebar-actions-slot";

export interface PageShellProps {
  /** 页面名（14/600，渲染进标题栏；每页唯一）。 */
  title: ReactNode;
  /**
   * 页面副标题。R8 P0-1 起**不再占内容区纵向空间**：
   * 只作为页面名的 tooltip（信息保留，chrome 删除）。功能性说明请写在设置行/空态里。
   */
  subtitle?: ReactNode;
  /** 页面级动作：渲染在标题栏右侧（主操作最多 1 个）。 */
  actions?: ReactNode;
  /** 页面内容上方的工具栏（搜索、筛选、视图切换）；无则不占空间。 */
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
  // 标题栏槽位在 Shell 里，与页面同时提交；layout effect 里拿节点后同步重渲染，
  // 保证 portal 在首帧绘制前就位（不会出现「先看到无标题页」的闪烁）。
  const [slots, setSlots] = useState<{ title: HTMLElement | null; actions: HTMLElement | null }>({
    title: null,
    actions: null,
  });

  useLayoutEffect(() => {
    setSlots({
      title: document.getElementById(TITLEBAR_TITLE_SLOT_ID),
      actions: document.getElementById(TITLEBAR_ACTIONS_SLOT_ID),
    });
  }, []);

  // 窗口标题跟随页面名（浏览器预览与 WebView 都适用）
  useLayoutEffect(() => {
    if (typeof title === "string" && title !== "") {
      document.title = `${title} · Dendrite Launcher`;
    }
  }, [title]);

  const tooltip = typeof subtitle === "string" && subtitle !== "" ? subtitle : undefined;

  return (
    <div className={`ds-page${className ? ` ${className}` : ""}`} id={id} data-testid={testId}>
      {slots.title !== null &&
        createPortal(
          <h1 className="title-bar-page" title={tooltip}>
            {title}
          </h1>,
          slots.title,
        )}
      {slots.actions !== null &&
        actions !== undefined &&
        createPortal(<div className="title-bar-actions">{actions}</div>, slots.actions)}
      <div className={`ds-page-inner${width === "wide" ? " is-wide" : ""}`}>
        {toolbar !== undefined && <div className="ds-page-toolbar">{toolbar}</div>}
        <div className="ds-page-body">{children}</div>
      </div>
    </div>
  );
}
