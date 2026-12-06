/**
 * 首次引导（M6b · REFINED-MATRIX §6.6）的状态、触发与落盘。
 * ---------------------------------------------------------------------------
 * 为什么单独成模块（不塞进 App）：
 *   · App 只负责"挂一处"（`<OnboardingGate />`），不持有引导的业务状态；
 *   · 条款已同意的法律记录仍由 `pages/Terms.tsx` 的 `acceptTerms()` 写
 *     `dendrite.terms.accepted`（条款页沿用同一份真相），本模块只在它之上
 *     记"引导是否走完"，两者各管一件事；
 *   · 任何地方都能 `openOnboarding()` 重新查看（设置 → 关于 → 重新查看引导）。
 *
 * 触发规则（合规）：
 *   1. 没有当前条款版本的引导记录 → 首次引导（欢迎 → 条款 → 自检）；
 *   2. 记录存在但条款版本变了 → 重新走首次引导（必须重读条款）；
 *   3. 条款已同意、只跳过了自检 → 下次启动直接从自检步继续（§6.6「可跳过，下次启动再提示」）；
 *   4. 什么都完成 → 不再打扰，只在设置里保留「重新查看引导」。
 *
 * 注意：引导记录**不能**绕过条款——`completeOnboarding()` 在条款未同意时直接拒绝落盘。
 */

import { acceptTerms, readTermsAccepted, TERMS_VERSION } from "../pages/Terms";
import type { MessageKey } from "../i18n";

export type OnboardingStep = "welcome" | "terms" | "selfcheck";

/**
 * 打开引导的三种来由：
 *   first-run —— 首次启动 / 条款版本变更：不可关闭，条款必须滚到底才能同意；
 *   resume    —— 条款已同意、自检被跳过：直接从自检继续，可关闭（下次再提示）；
 *   replay    —— 已完成，用户从设置里重新查看：可关闭，不改任何记录。
 */
export type OnboardingMode = "first-run" | "resume" | "replay";

/** 自检结果：done = 看过；skipped = 跳过（下次启动再提示）。 */
export type SelfCheckOutcome = "done" | "skipped";

/** 步骤顺序（模块级常量只存 key / id，不存取好的文案：切语言要重新取）。 */
export const ONBOARDING_STEPS: readonly OnboardingStep[] = ["welcome", "terms", "selfcheck"];
export const ONBOARDING_STEP_TOTAL = ONBOARDING_STEPS.length;
export const STEP_LABEL_KEYS: Record<OnboardingStep, MessageKey> = {
  welcome: "onboarding.stepWelcome",
  terms: "onboarding.stepTerms",
  selfcheck: "onboarding.stepSelfCheck",
};

export const ONBOARDING_STORAGE_KEY = "dendrite.onboarding.v1";
/** 设置页「重新查看引导」→ 引导层的跨模块事件（不引入新 store）。 */
export const ONBOARDING_OPEN_EVENT = "dendrite:onboarding";

/** 自检里的内存建议：物理内存的 1/4，夹在 2–8 GB，按 1 GB 取整。 */
const MEMORY_MIN_MB = 2048;
const MEMORY_MAX_MB = 8192;
const BYTES_PER_MB = 1024 * 1024;

export function suggestMemoryMb(totalMemoryBytes: number | null | undefined): number | null {
  if (!totalMemoryBytes || totalMemoryBytes <= 0) return null;
  const totalMb = totalMemoryBytes / BYTES_PER_MB;
  const quarterGb = Math.floor(totalMb / 1024 / 4);
  const suggested = Math.min(MEMORY_MAX_MB, Math.max(MEMORY_MIN_MB, quarterGb * 1024));
  return suggested;
}

/** 物理内存 → 整数 GB（自检提示用）。 */
export function totalMemoryGb(totalMemoryBytes: number | null | undefined): number | null {
  if (!totalMemoryBytes || totalMemoryBytes <= 0) return null;
  return Math.round(totalMemoryBytes / BYTES_PER_MB / 1024);
}

export interface OnboardingRecord {
  schema: 1;
  /** 完成引导时生效的条款版本；版本一变就要重走条款。 */
  termsVersion: string;
  completedAt: string;
  selfCheck: SelfCheckOutcome;
}

export interface OnboardingStatus {
  needed: boolean;
  mode: OnboardingMode;
  step: OnboardingStep;
}

function readOnboardingRecord(): OnboardingRecord | null {
  if (typeof localStorage === "undefined") return null;
  try {
    const raw = localStorage.getItem(ONBOARDING_STORAGE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<OnboardingRecord>;
    if (parsed.schema !== 1) return null;
    if (typeof parsed.termsVersion !== "string") return null;
    if (parsed.selfCheck !== "done" && parsed.selfCheck !== "skipped") return null;
    return {
      schema: 1,
      termsVersion: parsed.termsVersion,
      completedAt: typeof parsed.completedAt === "string" ? parsed.completedAt : "",
      selfCheck: parsed.selfCheck,
    };
  } catch {
    return null;
  }
}

/** 当前条款版本是否已同意（条款页与引导共用同一条法律记录）。 */
export function isTermsAcceptedCurrent(): boolean {
  const value = readTermsAccepted();
  if (!value) return false;
  return value === TERMS_VERSION || value.startsWith(`${TERMS_VERSION}@`);
}

/**
 * 当前该不该出引导、从哪一步开始。
 *
 * 覆盖升级场景：预览版用户（只有 `dendrite.terms.accepted`、没有引导记录）
 * 不重复走欢迎与条款，只补一次环境自检。
 */
export function onboardingStatus(): OnboardingStatus {
  const record = readOnboardingRecord();
  if (record && record.termsVersion === TERMS_VERSION) {
    return record.selfCheck === "skipped"
      ? { needed: true, mode: "resume", step: "selfcheck" }
      : { needed: false, mode: "replay", step: "welcome" };
  }
  // 老版本已同意当前条款（升级用户）：条款不必重读，补自检即可。
  if (!record && isTermsAcceptedCurrent()) {
    return { needed: true, mode: "resume", step: "selfcheck" };
  }
  // 首次启动 / 条款版本变更：完整走三步。
  return { needed: true, mode: "first-run", step: "welcome" };
}

/**
 * 落盘「引导完成」。
 *
 * 合规守卫：条款还没同意时**拒绝落盘**（返回 null），调用方必须把界面带回条款步；
 * 这样即使有人通过深链/调试接口直接跳到自检，也没法跳过条款同意。
 */
export function completeOnboarding(selfCheck: SelfCheckOutcome): OnboardingRecord | null {
  if (!isTermsAcceptedCurrent()) return null;
  const record: OnboardingRecord = {
    schema: 1,
    termsVersion: TERMS_VERSION,
    completedAt: new Date().toISOString(),
    selfCheck,
  };
  try {
    localStorage.setItem(ONBOARDING_STORAGE_KEY, JSON.stringify(record));
  } catch {
    // 隐私模式写不进去：本次会话内仍按完成处理（App 内状态），只是下次会再提示
  }
  return record;
}

/** 引导层打开期间由它自己保证条款记录存在（首次引导的条款步会调用）。 */
export { acceptTerms };

/**
 * 从设置页等处重新查看引导：派发一次全局事件，由挂在 App 上的引导层接收。
 * 用事件而不是 Context：App 外壳已经有很多 Provider，只为"打开一次浮层"
 * 再塞一个 Provider 不值得，而且事件天然不依赖渲染顺序。
 */
export function openOnboarding(): void {
  if (typeof window === "undefined") return;
  window.dispatchEvent(new CustomEvent(ONBOARDING_OPEN_EVENT));
}

/** 深链 `?onboarding=1`：截图与自检用，强制打开引导（不改变记录）。 */
export function forcedOnboardingFromLocation(): boolean {
  if (typeof window === "undefined") return false;
  const value = new URLSearchParams(window.location.search).get("onboarding");
  return value === "1" || value === "true" || value === "replay";
}
