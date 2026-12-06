/**
 * 首次引导（M6b · REFINED-MATRIX §6.6）
 * ---------------------------------------------------------------------------
 * 3 步首次引导（欢迎 → 条款 → 环境自检）与条款阅读进度。对外只暴露两个东西：
 *
 *   <OnboardingGate />   挂在 App 外壳里（唯一一处），自己管开关/步骤/落盘；
 *   openOnboarding()     设置 → 关于 →「重新查看引导」调用它重新打开。
 *
 * 文案全部走 i18n key（onboarding.* / terms.*）；动效全部复用 M6a（motion/**）。
 */
export { OnboardingGate } from "./OnboardingGate";
export {
  ONBOARDING_STORAGE_KEY,
  ONBOARDING_STEP_TOTAL,
  ONBOARDING_STEPS,
  completeOnboarding,
  forcedOnboardingFromLocation,
  isTermsAcceptedCurrent,
  onboardingStatus,
  openOnboarding,
  suggestMemoryMb,
  totalMemoryGb,
  type OnboardingMode,
  type OnboardingRecord,
  type OnboardingStatus,
  type OnboardingStep,
  type SelfCheckOutcome,
} from "./state";
