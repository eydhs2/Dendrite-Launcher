/**
 * M6a · 动效层（REFINED-MATRIX §6.7）
 * ---------------------------------------------------------------------------
 * 全站只有这一处定义"动效怎么动"；页面不写动画，只组合组件。
 *
 *   PageTransition   一级页面切换：200ms opacity + 6px 上移（全站唯一整体动画）
 *   MotionPresenceLayer  抽屉/对话框退出态（100ms）+ 成功/失败反馈入场（200ms）
 *   DendriteSignal   品牌特效「树突信号」（Canvas，单次 600ms，可关，静置 0 CPU）
 *   useProgressSignal 安装/下载进度 → 树突信号的适配器
 *   usePresence      React 浮层重写时可用的退出态钩子
 *   settings        动效档位 / 品牌特效开关 / 系统 reduce 的只读运行时
 */
export { PageTransition } from "./pageTransition";
export { MotionPresenceLayer, usePresence } from "./presence";
export {
  DendriteSignal,
  type DendriteSignalProps,
  type DendriteSignalState,
} from "./DendriteSignal";
export { useProgressSignal, type ProgressSignal } from "./useProgressSignal";
export {
  allowsLargeMotion,
  baseDurationMs,
  brandEffectEnabled,
  exitDurationMs,
  motionLevel,
  timeToMs,
  useBrandEffectEnabled,
  useMotionLevel,
  type MotionLevel,
} from "./settings";
