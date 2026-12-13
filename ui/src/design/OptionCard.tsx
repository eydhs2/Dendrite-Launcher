import type { ReactNode } from "react";
import { Icon } from "../icons";

/**
 * OptionCard —— 「卡片选项」原语（R8 P0-6）。
 *
 * 用途：加载器选择这类**互斥选项**。规格对标 HMCL 的 InstallerItem CARD：
 *   默认 180×126（宽 180 / 高 126），32 语义图标 + 名称 14 + 状态文字 12；
 *   选中 = accent 边框 + soft 底 + 右上角勾；禁用 = opacity .6 + 卡片内写明原因。
 *   网格：repeat(auto-fill, minmax(180px, 1fr))，gap 16。
 *
 * 窄容器（下载页右栏 320–380，放不下两张 180 卡）由容器 CSS 收成
 * 3×2 紧凑卡（≈96×76）——仍是「卡片选项」而不是 40px 纵列：
 * 6 个加载器同屏可见，图标/名称/状态三件事都在卡里。
 *
 * 交互：选择与执行分离——点卡片只**选**，安装永远只有 dock 里一个主按钮。
 */
export interface OptionCardProps {
  /** 32px 语义图标位（像素块 / 首字母章 / 真实图标） */
  icon: ReactNode;
  /** 选项名（14/500，例如 Fabric / Forge / Minecraft） */
  label: ReactNode;
  /** 卡片内状态（12：未安装 / 已安装 x / 与该版本不兼容） */
  state?: ReactNode;
  /** 互斥选中态 */
  selected?: boolean;
  /** 禁用（不可用 / 互斥），禁用原因应写在 state 里 */
  disabled?: boolean;
  /** 悬停完整说明（caveats / 安装备注） */
  title?: string;
  onClick?: () => void;
  className?: string;
}

export function OptionCard({
  icon,
  label,
  state,
  selected = false,
  disabled = false,
  title,
  onClick,
  className = "",
}: OptionCardProps) {
  const classes = [
    "option-card",
    selected ? "is-selected" : "",
    disabled ? "is-disabled" : "",
    className,
  ]
    .filter(Boolean)
    .join(" ");
  return (
    <button
      type="button"
      className={classes}
      disabled={disabled}
      aria-pressed={selected}
      title={title}
      onClick={onClick}
    >
      <span className="option-card-icon" aria-hidden="true">
        {icon}
      </span>
      <span className="option-card-label">{label}</span>
      {state !== undefined && <span className="option-card-state">{state}</span>}
      {selected && (
        <span className="option-card-check" aria-hidden="true">
          <Icon name="check" size={14} />
        </span>
      )}
    </button>
  );
}
