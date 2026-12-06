/**
 * i18n 类型工具（M4 · REFINED-MATRIX §6）。
 *
 * 语言目录的**唯一真相**是 `zh-CN.ts`：它的 key 形状推导出 `Messages`，
 * `en-US.ts` 用 `Localized<Messages>` 声明 → 少一个 key / 多一个 key 都会编译报错。
 * 这样"新增文案忘了翻译"在 `tsc` 阶段就暴露，而不是等到用户切到英文。
 */
export type Localized<T> = {
  [K in keyof T]: T[K] extends string ? string : Localized<T[K]>;
};
