import { useEffect, useRef, type CSSProperties } from "react";
import type { Account } from "../api";
import { Icon } from "../icons";
import { PlayerHead } from "../PlayerHead";
import { t } from "../i18n";

/**
 * 侧栏账户卡（N1）与右键快速切换菜单。
 * ---------------------------------------------------------------------------
 * 行为参照本地 HMCL `RootPage` 的「账户分类 + 账户卡第一项」与
 * `AccountAdvancedListItem`：点击进账户页、右键弹层切换账户、未登录显示
 * 默认皮肤 +「未登录 / 点击添加账户」。只参考信息架构与交互，不复制其代码/样式
 * （HMCL 为 GPL-3.0）。
 *
 * 规格（用户确认）：
 *   · 头像：2D 平面（PlayerHead），侧栏 40×40、菜单行 32×32，圆角 8，轻微阴影；
 *   · 卡：40 头像 + 账户名 13/500 + 登录类型 11/muted；登录中叠 2px 环形进度；
 *     离线账户右下 8px 灰点；aria-label = 账户名 + 登录类型；
 *   · 折叠（窄窗口）只留头像，名字走 title 悬停提示 + aria-label。
 */

function kindLabel(kind: string | undefined): string {
  switch (kind) {
    case "offline":
      return t("app.offlineAccount");
    case "microsoft":
      return t("app.microsoftAccount");
    case "external":
      return t("app.externalAccount");
    default:
      return t("app.clickToAdd");
  }
}

/** 卡上的登录类型副标题：外置账户追加来源服务器（HMCL 行为）。 */
export function accountSubtitle(account: Account | null): string {
  if (!account) return t("app.clickToAddAccount");
  const base = kindLabel(account.kind);
  return account.serverName ? `${base} · ${account.serverName}` : base;
}

/** 菜单项/断言用的纯登录类型（不含来源服务器）。 */
export function accountKindText(account: Account): string {
  return kindLabel(account.kind);
}

export interface AccountAvatarProps {
  account: Account | null;
  /** 40（侧栏卡）/ 32（菜单行、账户列表行） */
  size?: number;
  /** 登录 / 刷新 / 切换中：叠加 2px 环形进度 */
  pending?: boolean;
  className?: string;
}

/**
 * 2D 平面头像容器：圆角 8 + 轻微阴影（外层），画布本身只负责像素。
 * 深色 `0 1px 2px rgb(0 0 0/.35), 0 0 0 1px var(--ds-border)`；
 * 浅色只保留 `0 1px 2px rgb(0 0 0/.12)`（浅底上黑描边会显脏）。
 */
export function AccountAvatar({
  account,
  size = 40,
  pending = false,
  className = "",
}: AccountAvatarProps) {
  const style: CSSProperties = { width: size, height: size, borderRadius: 8 };
  return (
    <span
      className={`account-avatar${pending ? " is-pending" : ""}${className ? ` ${className}` : ""}`}
      style={style}
    >
      <PlayerHead size={size} skinUrl={account?.skinUrl} />
      {pending && <span className="account-avatar-ring" aria-hidden="true" />}
      {account?.kind === "offline" && (
        <span className="account-avatar-offline" aria-hidden="true" />
      )}
    </span>
  );
}

export interface SidebarAccountCardProps {
  account: Account | null;
  /** 侧栏折叠（窄窗口 / 用户选择紧凑）：只渲染头像 */
  collapsed: boolean;
  /** 当前页就是账户页：与一级导航同样的 layer-3 + 2px accent 左条选中态 */
  active: boolean;
  /** 切换账户 / 刷新令牌进行中：头像叠环形进度 */
  pending: boolean;
  onClick: () => void;
  /** 右键 / Server-menu 键打开切换菜单（坐标 = 视口坐标） */
  onRequestMenu: (position: { x: number; y: number }) => void;
}

export function SidebarAccountCard({
  account,
  collapsed,
  active,
  pending,
  onClick,
  onRequestMenu,
}: SidebarAccountCardProps) {
  const kind = account ? accountKindText(account) : t("app.clickToAddAccount");
  const name = account ? account.username : t("app.notSignedIn");
  const ariaLabel = account
    ? t("app.accountAriaLabel", { username: account.username, type: accountKindText(account) })
    : t("app.noAccountAriaLabel");
  const title = account
    ? t("app.accountCardTitle", {
        username: account.username,
        type: accountSubtitle(account),
      })
    : t("app.notSignedInClickTo");

  const openMenuAt = (x: number, y: number) => {
    if (!account) return;
    onRequestMenu({ x, y });
  };

  return (
    <button
      type="button"
      className={`nav-account${active ? " active" : ""}`}
      title={title}
      aria-label={ariaLabel}
      aria-current={active ? "page" : undefined}
      aria-haspopup={account ? "menu" : undefined}
      data-account-id={account?.accountId}
      onClick={onClick}
      onContextMenu={(event) => {
        // 未登录时没有可切换对象：仍然吃掉 WebView 的默认菜单。
        if (!account) {
          event.preventDefault();
          return;
        }
        event.preventDefault();
        openMenuAt(event.clientX, event.clientY);
      }}
      onKeyDown={(event) => {
        const menuKey =
          event.key === "ContextMenu" || (event.shiftKey && event.key === "F10");
        if (!menuKey) return;
        const rect = event.currentTarget.getBoundingClientRect();
        event.preventDefault();
        openMenuAt(Math.round(rect.right), Math.round(rect.top));
      }}
    >
      <span className="nav-account-avatar">
        <AccountAvatar account={account} size={40} pending={pending} />
      </span>
      {!collapsed && (
        <span className="nav-account-text">
          <span className="nav-account-name">{name}</span>
          <span className="nav-account-kind">{kind}</span>
        </span>
      )}
      <span className="nav-account-rail" aria-hidden="true" />
    </button>
  );
}

export interface AccountMenuProps {
  accounts: Account[];
  activeAccountId?: string | null;
  /** 右键位置（视口坐标） */
  x: number;
  y: number;
  /** 正在切换到的账户（行内可显示进度） */
  pendingAccountId?: string | null;
  onSwitch: (account: Account) => void;
  onManage: () => void;
  onClose: () => void;
}

const MENU_WIDTH = 232;
const MENU_ROW = 44;

/**
 * 右键快速切换弹层（Acrylic + e2，浮层是唯一允许阴影的层级）。
 * Esc / 点击外部关闭；键盘 ContextMenu / Shift+F10 也能打开（见账户卡）。
 */
export function AccountMenu({
  accounts,
  activeAccountId,
  x,
  y,
  pendingAccountId,
  onSwitch,
  onManage,
  onClose,
}: AccountMenuProps) {
  const ref = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const onPointerDown = (event: PointerEvent) => {
      if (!ref.current?.contains(event.target as Node)) onClose();
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        event.stopPropagation();
        onClose();
      }
    };
    document.addEventListener("pointerdown", onPointerDown, true);
    document.addEventListener("keydown", onKeyDown);
    return () => {
      document.removeEventListener("pointerdown", onPointerDown, true);
      document.removeEventListener("keydown", onKeyDown);
    };
  }, [onClose]);

  const height = accounts.length * MENU_ROW + MENU_ROW + 16;
  const left = Math.max(8, Math.min(x, window.innerWidth - MENU_WIDTH - 8));
  const top = Math.max(8, Math.min(y, window.innerHeight - height - 8));

  return (
    <div
      ref={ref}
      className="account-menu"
      role="menu"
      aria-label={t("app.switchAccount")}
      style={{ left, top, width: MENU_WIDTH }}
    >
      {accounts.map((account) => {
        const isActive = account.accountId === activeAccountId;
        const subtitle = accountSubtitle(account);
        return (
          <button
            key={account.accountId}
            type="button"
            role="menuitemradio"
            aria-checked={isActive}
            className={`account-menu-item${isActive ? " is-active" : ""}`}
            onClick={() => onSwitch(account)}
            title={t("app.accountAriaLabel", {
              username: account.username,
              type: accountKindText(account),
            })}
          >
            <AccountAvatar
              account={account}
              size={32}
              pending={pendingAccountId === account.accountId}
            />
            <span className="account-menu-text">
              <span className="account-menu-name">{account.username}</span>
              <span className="account-menu-kind">{subtitle}</span>
            </span>
            {isActive && <Icon name="check" size={16} className="account-menu-check" />}
          </button>
        );
      })}
      <div className="account-menu-sep" />
      <button
        type="button"
        role="menuitem"
        className="account-menu-item"
        onClick={onManage}
      >
        <span className="account-menu-glyph" aria-hidden="true">
          <Icon name="settings" size={16} />
        </span>
        <span className="account-menu-text">
          <span className="account-menu-name">{t("app.manageAccounts")}</span>
        </span>
      </button>
    </div>
  );
}

/** 账户页列表行头像尺寸（用户规格：列表行 32）。导出给 Accounts.tsx 用。 */
export const ACCOUNT_ROW_AVATAR_SIZE = 32;
