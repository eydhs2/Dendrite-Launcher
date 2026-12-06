// ---------------------------------------------------------------------------
//  崩溃结论 → 可执行动作的映射
//
//  引擎给的 action 是协议里的短码（CHANGE_JAVA 等），也可能给中文动作名。
//  只把短码显示给用户等于让他自己去猜，所以这里统一补一层"人话 + 落到哪一页"。
//  崩溃诊断页与「意外退出」弹窗共用这一份，避免两处口径不一致。
// ---------------------------------------------------------------------------

import { navigate, type NavigateTarget, type PageId, type SettingsTabId } from "./nav";
import { t, type MessageKey } from "./i18n";

export interface ActionHint {
  label: string;
  description: string;
  target?: PageId;
  tab?: SettingsTabId;
}

/** 动作短码 → 文案 key + 落点。模块级常量存 key，渲染/提示期再用 t() 取文案。 */
interface ActionHintDef {
  labelKey: MessageKey;
  descriptionKey: MessageKey;
  target?: PageId;
  tab?: SettingsTabId;
}

const ACTION_HINT_DEFS: Record<string, ActionHintDef> = {
  // 中文动作名（引擎与演示数据会用这种写法）
  打开Java管理: {
    labelKey: "crashActions.gotoJava",
    descriptionKey: "crashActions.gotoJavaHint",
    target: "settings",
    tab: "java",
  },
  "打开 Java 管理": {
    labelKey: "crashActions.gotoJava",
    descriptionKey: "crashActions.gotoJavaHint",
    target: "settings",
    tab: "java",
  },
  "更换实例 Java": {
    labelKey: "crashActions.instanceJava",
    descriptionKey: "crashActions.instanceJavaHint",
    target: "instances",
  },
  更换实例Java: {
    labelKey: "crashActions.instanceJava",
    descriptionKey: "crashActions.instanceJavaHint",
    target: "instances",
  },
  安装Java: {
    labelKey: "crashActions.installJava",
    descriptionKey: "crashActions.installJavaHint",
    target: "settings",
    tab: "java",
  },
  调大内存: {
    labelKey: "crashActions.increaseMemory",
    descriptionKey: "crashActions.increaseMemoryHint",
    target: "instances",
  },
  移除模组: {
    labelKey: "crashActions.removeMod",
    descriptionKey: "crashActions.removeModHint",
    target: "instances",
  },
  重装版本: {
    labelKey: "crashActions.reinstall",
    descriptionKey: "crashActions.reinstallHint",
    target: "download",
  },
  更新加载器: {
    labelKey: "crashActions.updateLoader",
    descriptionKey: "crashActions.updateLoaderHint",
    target: "download",
  },
  CHANGE_JAVA: {
    labelKey: "crashActions.gotoJava",
    descriptionKey: "crashActions.gotoJavaHint",
    target: "settings",
    tab: "java",
  },
  INSTALL_JAVA: {
    labelKey: "crashActions.installJava",
    descriptionKey: "crashActions.installJavaHint",
    target: "settings",
    tab: "java",
  },
  REMOVE_MOD: {
    labelKey: "crashActions.handleMod",
    descriptionKey: "crashActions.handleModHint",
    target: "instances",
  },
  INCREASE_MEMORY: {
    labelKey: "crashActions.increaseMemory",
    descriptionKey: "crashActions.increaseMemoryHint",
    target: "instances",
  },
  REINSTALL: {
    labelKey: "crashActions.reinstall",
    descriptionKey: "crashActions.reinstallHint",
    target: "download",
  },
  UPDATE_LOADER: {
    labelKey: "crashActions.updateLoader",
    descriptionKey: "crashActions.updateLoaderHint",
    target: "download",
  },
  CHECK_LOG: {
    labelKey: "crashActions.checkLog",
    descriptionKey: "crashActions.checkLogHint",
    target: "crash",
  },
  // 英文别名：浏览器预览的演示数据在 EN 模式下会把动作名本地化，
  // 这里保留同义入口，避免「标签是英文但按钮点不动」。
  "Open Java management": {
    labelKey: "crashActions.gotoJava",
    descriptionKey: "crashActions.gotoJavaHint",
    target: "settings",
    tab: "java",
  },
  "Change instance Java": {
    labelKey: "crashActions.instanceJava",
    descriptionKey: "crashActions.instanceJavaHint",
    target: "instances",
  },
};

/** 查动作提示；没登记的原样返回（不隐藏信息）。 */
export function resolveAction(action: string): ActionHint {
  const def = ACTION_HINT_DEFS[action];
  if (!def) return { label: action, description: action };
  return {
    label: t(def.labelKey),
    description: t(def.descriptionKey),
    target: def.target,
    tab: def.tab,
  };
}

/** 跳到动作对应的页面（没有落点时什么都不做）。 */
export function runAction(action: string): void {
  const def = ACTION_HINT_DEFS[action];
  if (!def?.target) return;
  const target: NavigateTarget = def.tab ? { page: def.target, tab: def.tab } : { page: def.target };
  navigate(target);
}
