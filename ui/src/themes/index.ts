/**
 * 外观平台（M5）对外入口。
 *
 * 页面只从这里 import，不要直接摸子模块（内部拆分随时可调）：
 *   backgrounds  6 张 CSS/SVG 生成的内置背景
 *   builtin      4 个内置外观包（Graphite / Fluent Light / High Contrast / Performance）
 *   fonts        系统字体枚举（Tauri）/ 常见字体检测降级 / 安全字体栈
 *   manifest     `.dendrite-theme` 清单类型、变量白名单、结构/对比度校验
 *   library      包变量拆分、缩略图、导出清单构建
 *   useThemePacks 列表/导入/启用/删除/导出的 React 状态
 */

export * from "./backgrounds";
export * from "./builtin";
export * from "./error-text";
export * from "./fonts";
export * from "./library";
export * from "./manifest";
export * from "./types";
export { useThemePacks, type ThemePacksApi } from "./use-theme-packs";
