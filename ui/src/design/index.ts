/**
 * Dendrite Launcher · 设计系统组件（Phase 1 地基）
 * ---------------------------------------------------------------------------
 * 页面重构（Phase 2A/2B/2C）只需要 import 这个文件，不要再写页面级标题字号、
 * 页面 padding、卡片圆角或阴影。规格：/DESIGN.md。
 *
 *   PageShell     页面骨架（h1 26/600 + 副标题 + 操作区 + 内容 1120）
 *   SectionHeader 区块标题（16/600 + 计数 + 说明 + 动作）
 *   Card          唯一卡片原语（surface-1 + 1px border + radius 8 + padding 16）
 *   EmptyState    空态（品牌标记 48 + 标题 + 说明 + 一个主操作）
 *   LoadingState  加载态（surface-2→3 脉冲骨架行，不用转圈）
 *   ErrorState    错误态（左 2px danger 条 + 原因 + 恢复动作）
 *   AccountAvatar 2D 平面头像容器（圆角 8 + 轻微阴影 + 状态环/离线点）
 *   SidebarAccountCard / AccountMenu  侧栏账户卡与右键快速切换
 */
export {
  PageShell,
  TITLEBAR_ACTIONS_SLOT_ID,
  TITLEBAR_TITLE_SLOT_ID,
  type PageShellProps,
} from "./PageShell";
export { SectionHeader, type SectionHeaderProps } from "./SectionHeader";
export { Card, type CardProps } from "./Card";
export { EmptyState, type EmptyStateProps } from "./EmptyState";
export { LoadingState, type LoadingStateProps } from "./LoadingState";
export { ErrorState, type ErrorStateProps } from "./ErrorState";
export { OptionCard, type OptionCardProps } from "./OptionCard";
export { LoaderCards } from "./LoaderCards";
export { VersionMark, versionToneOf, type VersionTone } from "./VersionMark";
export { LoaderMark, loaderMonogram, loaderTone, LOADER_TONES } from "./LoaderMark";
export {
  InstanceMark,
  instanceIconInitial,
  instanceIsMissing,
  instanceIsScanOnly,
  type InstanceMarkProps,
} from "./InstanceMark";
export {
  AccountAvatar,
  AccountMenu,
  SidebarAccountCard,
  ACCOUNT_ROW_AVATAR_SIZE,
  accountKindText,
  accountSubtitle,
  type AccountAvatarProps,
  type AccountMenuProps,
  type SidebarAccountCardProps,
} from "./AccountCard";
