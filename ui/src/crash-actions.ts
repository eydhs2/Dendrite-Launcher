// ---------------------------------------------------------------------------
//  崩溃结论 → 可执行动作的映射
//
//  引擎给的 action 是协议里的短码（CHANGE_JAVA 等），也可能给中文动作名。
//  只把短码显示给用户等于让他自己去猜，所以这里统一补一层"人话 + 落到哪一页"。
//  崩溃诊断页与「意外退出」弹窗共用这一份，避免两处口径不一致。
// ---------------------------------------------------------------------------

import { navigate, type NavigateTarget, type PageId, type SettingsTabId } from "./nav";

export interface ActionHint {
  label: string;
  description: string;
  target?: PageId;
  tab?: SettingsTabId;
}

export const ACTION_HINTS: Record<string, ActionHint> = {
  // 中文动作名（引擎与演示数据会用这种写法）
  打开Java管理: {
    label: "去装/换 Java",
    description: "到设置 → Java 安装或选择一个合适的运行时",
    target: "settings",
    tab: "java",
  },
  "打开 Java 管理": {
    label: "去装/换 Java",
    description: "到设置 → Java 安装或选择一个合适的运行时",
    target: "settings",
    tab: "java",
  },
  "更换实例 Java": {
    label: "更换实例 Java",
    description: "到实例详情把该实例的 Java 换成需要的版本",
    target: "instances",
  },
  更换实例Java: {
    label: "更换实例 Java",
    description: "到实例详情把该实例的 Java 换成需要的版本",
    target: "instances",
  },
  安装Java: {
    label: "安装/选择 Java",
    description: "到设置 → Java 装一个合适的运行时",
    target: "settings",
    tab: "java",
  },
  调大内存: {
    label: "调大内存",
    description: "到实例设置调高最大内存",
    target: "instances",
  },
  移除模组: {
    label: "移除冲突模组",
    description: "到实例管理检查模组并移除",
    target: "instances",
  },
  重装版本: {
    label: "重装该版本",
    description: "文件可能损坏，去资源下载重装",
    target: "download",
  },
  更新加载器: {
    label: "更新加载器",
    description: "去资源下载安装更新的加载器",
    target: "download",
  },
  CHANGE_JAVA: {
    label: "换一个 Java",
    description: "到设置 → Java 换成本实例需要的 Java 版本",
    target: "settings",
    tab: "java",
  },
  INSTALL_JAVA: {
    label: "安装/选择 Java",
    description: "到设置 → Java 安装或指定一个合适版本的 Java",
    target: "settings",
    tab: "java",
  },
  REMOVE_MOD: {
    label: "处理冲突模组",
    description: "到实例管理 → 检查模组，看是哪个模组并移除",
    target: "instances",
  },
  INCREASE_MEMORY: {
    label: "调大内存",
    description: "到实例设置把最大内存调高",
    target: "instances",
  },
  REINSTALL: {
    label: "重装该版本",
    description: "文件可能损坏，到资源下载重装此版本",
    target: "download",
  },
  UPDATE_LOADER: {
    label: "更新加载器",
    description: "到资源下载安装更新的加载器版本",
    target: "download",
  },
  CHECK_LOG: {
    label: "查看完整日志",
    description: "日志里通常还有更多线索",
    target: "crash",
  },
};

/** 查动作提示；没登记的原样返回（不隐藏信息）。 */
export function resolveAction(action: string): ActionHint {
  return ACTION_HINTS[action] ?? { label: action, description: action };
}

/** 跳到动作对应的页面（没有落点时什么都不做）。 */
export function runAction(action: string): void {
  const hint = ACTION_HINTS[action];
  if (!hint?.target) return;
  const target: NavigateTarget = hint.tab ? { page: hint.target, tab: hint.tab } : { page: hint.target };
  navigate(target);
}
