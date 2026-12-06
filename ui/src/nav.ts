import type { MessageKey } from "./i18n";

/**
 * 页面标识与跨页跳转。独立成模块，让 App 与各页面共享类型而不产生循环 import。
 *
 * 信息架构（M2 · REFINED-MATRIX §3.2）：
 *   一级导航只有 4 项：主页 / 实例 / 下载 / 设置。
 *   账户、崩溃诊断、关于、服务条款不再占一级入口——它们的「管理入口」在设置页的
 *   锚点分区里（账户 / 关于），崩溃诊断同时保留主页快捷入口；页面本身仍可深链直达
 *   （`?page=accounts`、`?page=crash`……），因为截图、排障与旧书签要能用。
 *
 * 设置页从「5 页签」改成「单页长滚动 + 左侧锚点」。旧深链 `?page=settings&tab=java`
 * 仍然必须工作：{@link settingsAnchorFromTab} 把旧页签 id 映射到新锚点，
 * 未识别的值落到「外观」（页首）。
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

/**
 * 设置页旧页签 id（深链与既有调用点仍在用）。
 *
 * 设置页内部已经不再渲染页签；这个类型只作为「跳转到设置页时希望落在哪个分区」的
 * 兼容取值，由 {@link settingsAnchorFromTab} 换成 {@link SettingsAnchorId}。
 */
export type SettingsTabId = "personalization" | "general" | "download" | "java" | "accounts";

/** 设置页的 6 个锚点分区（顺序即页面从上到下的顺序）。 */
export const SETTINGS_ANCHOR_IDS = ["look", "launch", "network", "account", "java", "about"] as const;

export type SettingsAnchorId = (typeof SETTINGS_ANCHOR_IDS)[number];

/** 旧页签 → 新锚点。`java` / `accounts` 保持不变（`accounts` 单复数不同）。 */
const TAB_TO_ANCHOR: Record<SettingsTabId, SettingsAnchorId> = {
  personalization: "look",
  general: "launch",
  download: "network",
  java: "java",
  accounts: "account",
};

const ANCHOR_SET = new Set<string>(SETTINGS_ANCHOR_IDS);

/** 旧页签 id 或直接的锚点 id → 稳定锚点；未知值回落到「外观」。 */
export function settingsAnchorFromTab(tab: string | undefined | null): SettingsAnchorId {
  if (!tab) return "look";
  if (tab in TAB_TO_ANCHOR) return TAB_TO_ANCHOR[tab as SettingsTabId];
  return ANCHOR_SET.has(tab) ? (tab as SettingsAnchorId) : "look";
}

/** 深链接：`?page=settings&tab=java`（旧）或 `?page=settings&anchor=java`（新）。 */
export function settingsAnchorFromLocation(): SettingsAnchorId {
  if (typeof window === "undefined") return "look";
  const params = new URLSearchParams(window.location.search);
  return settingsAnchorFromTab(params.get("anchor") ?? params.get("tab"));
}

/** 打开某个实例时要落到哪：右侧详情抽屉 / 游戏日志（控制台）/ 直接启动。 */
export type InstanceFocusKind = "detail" | "console" | "launch";

/** 跨页跳转时附带的「打开某个实例的什么」意图；由 App 分发给目标页面。 */
export interface InstanceFocus {
  instanceId: string;
  kind: InstanceFocusKind;
}

export interface NavigateTarget {
  page: PageId;
  /** 目标页内部的分区：设置页锚点（兼容旧页签 id） */
  tab?: SettingsTabId | SettingsAnchorId;
  /** 目标页内要上的搜索词（实例页/下载页搜索用；空则保持原样） */
  query?: string;
  /** 目标页要聚焦的实例（主页打开日志、主页行内「设置」打开实例抽屉等） */
  instanceId?: string;
  /** 与 instanceId 配合：打开抽屉（默认）/ 打开日志 / 直接启动 */
  focus?: InstanceFocusKind;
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

/**
 * 页面标题 key（深链/调试展示用；页面自己的 PageShell 标题以各页面为准）。
 *
 * 存 key 而不是文案：模块级常量不能在语言切换时重新求值。
 */
export const PAGE_TITLES: Record<PageId, MessageKey> = {
  home: "nav.pageHome",
  instances: "nav.pageInstances",
  download: "nav.pageDownload",
  install: "nav.pageInstall",
  accounts: "nav.pageAccounts",
  settings: "nav.pageSettings",
  crash: "nav.pageCrash",
  about: "nav.pageAbout",
  terms: "nav.pageTerms",
};
