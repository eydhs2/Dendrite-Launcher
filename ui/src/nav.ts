/**
 * 页面标识与跨页跳转。独立成模块，让 App 与各页面共享类型而不产生循环 import。
 *
 * 「Java 管理」曾经是独立一级页面，现在并入设置（`设置 → Java`）：
 * 一个"运行时"页签挨着"下载/通用"更容易被想起来，也少了一个一级入口。
 * 「安装」也是独立页面（`?page=install`）：装游戏要选版本、选加载器、看进度，
 * 塞进对话框里既挤又容易误关。
 * 为了不让各处跳转各写一套（并因此漏掉页签），统一走 {@link navigate}。
 */
export type PageId =
  | "home"
  | "instances"
  | "download"
  | "install"
  | "accounts"
  | "settings"
  | "crash"
  | "about"
  | "terms";

/** 设置页内部页签（跨页跳转可以直指某一个）。 */
export type SettingsTabId = "personalization" | "general" | "download" | "java" | "accounts";

export interface NavigateTarget {
  page: PageId;
  /** 目标页内部的页签（目前只有设置页有） */
  tab?: SettingsTabId;
  /** 跳过去之后要不要带着某个关键词（实例页搜索用；空则保持原样） */
  query?: string;
}

const NAVIGATE_EVENT = "dendrite:navigate";

/** 触发一次跨页跳转（页面内任何地方都能调）。 */
export function navigate(target: PageId | NavigateTarget): void {
  const detail: NavigateTarget = typeof target === "string" ? { page: target } : target;
  if (typeof window === "undefined") return;
  window.dispatchEvent(new CustomEvent<NavigateTarget>(NAVIGATE_EVENT, { detail }));
}

/** 订阅跨页跳转（App 的 Shell 用）。返回取消订阅函数。 */
export function onNavigate(handler: (target: NavigateTarget) => void): () => void {
  if (typeof window === "undefined") return () => {};
  const listener = (event: Event) => {
    const detail = (event as CustomEvent<NavigateTarget | PageId>).detail;
    if (!detail) return;
    handler(typeof detail === "string" ? { page: detail } : detail);
  };
  window.addEventListener(NAVIGATE_EVENT, listener);
  return () => window.removeEventListener(NAVIGATE_EVENT, listener);
}

export const PAGE_TITLES: Record<PageId, string> = {
  home: "主页",
  instances: "实例管理",
  download: "资源下载",
  install: "安装游戏",
  accounts: "账户",
  settings: "启动器设置",
  crash: "崩溃诊断",
  about: "关于",
  terms: "服务条款",
};
