import { useCallback, useEffect, useRef, useState } from "react";
import { IconButton } from "../ui";
import { PageTransition, usePresence } from "../motion";
import { navigate } from "../nav";
import { requestJavaDownload } from "../events";
import { t } from "../i18n";
import { Logo } from "../Logo";
import {
  ONBOARDING_OPEN_EVENT,
  ONBOARDING_STEPS,
  ONBOARDING_STEP_TOTAL,
  STEP_LABEL_KEYS,
  acceptTerms,
  completeOnboarding,
  forcedOnboardingFromLocation,
  isTermsAcceptedCurrent,
  onboardingStatus,
  type OnboardingMode,
  type OnboardingStep,
  type SelfCheckOutcome,
} from "./state";
import { WelcomeStep } from "./WelcomeStep";
import { TermsStep } from "./TermsStep";
import { SelfCheckStep } from "./SelfCheckStep";

interface Session {
  open: boolean;
  mode: OnboardingMode;
  step: OnboardingStep;
}

function sessionForCurrentStatus(forceOpen: boolean): Session {
  const status = onboardingStatus();
  if (status.needed) {
    return { open: true, mode: status.mode, step: status.step };
  }
  // 已完成：只有深链强制或用户主动「重新查看」才打开，从欢迎步开始。
  return { open: forceOpen, mode: "replay", step: "welcome" };
}

/**
 * 首次引导浮层（M6b · REFINED-MATRIX §6.6）。
 * ---------------------------------------------------------------------------
 * App.tsx 只挂这一处（`Shell` 里 `<OnboardingGate />`），引导的开关、步骤、
 * 落盘、合规守卫都在本模块内：
 *   · 首次启动 / 条款版本变更：欢迎 → 条款（**必须滚到底才能同意**）→ 环境自检；
 *   · 自检被跳过：下次启动从自检继续（mode=resume）；
 *   · 全部完成：不再出现；设置 → 关于 →「重新查看引导」用 openOnboarding() 打开（mode=replay）。
 *
 * 合规：浮层打开期间主界面 `inert`（不可点、不可聚焦），条款步没有跳过/关闭；
 * first-run 下 Esc 也关不掉。只有 resume / replay 允许关闭。
 *
 * 动效全部复用 M6a：PageTransition（步骤切换 200ms）+ usePresence（退出 100ms）。
 */
export function OnboardingGate() {
  const [session, setSession] = useState<Session>(() =>
    sessionForCurrentStatus(forcedOnboardingFromLocation()),
  );
  const { mounted, exiting } = usePresence(session.open);
  const panelRef = useRef<HTMLDivElement | null>(null);

  const close = useCallback(() => {
    setSession((current) => ({ ...current, open: false }));
  }, []);

  const goTo = useCallback((step: OnboardingStep) => {
    setSession((current) => ({ ...current, step }));
  }, []);

  // 「重新查看引导」入口（设置 → 关于）通过全局事件打开，不新增 Provider。
  useEffect(() => {
    const handler = () => setSession(sessionForCurrentStatus(true));
    window.addEventListener(ONBOARDING_OPEN_EVENT, handler);
    return () => window.removeEventListener(ONBOARDING_OPEN_EVENT, handler);
  }, []);

  // 引导打开时主界面不可交互：条款未完成不能进主界面（合规，也是断言的一条）。
  useEffect(() => {
    if (!mounted) return;
    const frame = document.querySelector(".app-frame");
    if (!frame) return;
    frame.setAttribute("inert", "");
    frame.setAttribute("aria-hidden", "true");
    return () => {
      frame.removeAttribute("inert");
      frame.removeAttribute("aria-hidden");
    };
  }, [mounted]);

  // 键盘：first-run 不允许 Esc 关闭；Tab 焦点圈在浮层内（主界面已 inert，双保险）。
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (!mounted) return;
      if (event.key === "Escape") {
        event.preventDefault();
        if (session.mode !== "first-run") close();
        return;
      }
      if (event.key !== "Tab") return;
      const panel = panelRef.current;
      if (!panel) return;
      const focusables = [
        ...panel.querySelectorAll<HTMLElement>(
          'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])',
        ),
      ].filter((element) => element.offsetParent !== null);
      if (focusables.length === 0) return;
      const first = focusables[0];
      const last = focusables[focusables.length - 1];
      const active = document.activeElement as HTMLElement | null;
      const outside = !active || !panel.contains(active);
      if (event.shiftKey && (outside || active === first)) {
        event.preventDefault();
        last.focus();
      } else if (!event.shiftKey && (outside || active === last)) {
        event.preventDefault();
        first.focus();
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [mounted, session.mode, close]);

  const finish = (outcome: SelfCheckOutcome) => {
    // 合规守卫：条款没同意就拒绝落盘，并把界面带回条款步。
    if (!completeOnboarding(outcome)) {
      goTo("terms");
      return;
    }
    close();
  };

  const skipToJavaSettings = () => {
    if (!isTermsAcceptedCurrent()) {
      goTo("terms");
      return;
    }
    completeOnboarding("skipped");
    close();
    // 「下载 Java」直达：设置 → Java 分区，并请求直接打开下载抽屉（不再只是定位到锚点）
    navigate({ page: "settings", tab: "java" });
    requestJavaDownload();
  };

  if (!mounted) return null;

  const step = session.step;
  const stepIndex = ONBOARDING_STEPS.indexOf(step);
  const closable = session.mode !== "first-run";

  return (
    <div
      className={"onboarding-gate" + (exiting ? " is-exiting" : "")}
      role="dialog"
      aria-modal="true"
      aria-label={t("onboarding.dialogLabel")}
      data-onboarding-mode={session.mode}
      data-onboarding-step={step}
    >
      <div className="onboarding-panel" ref={panelRef}>
        <header className="onboarding-head">
          <span className="onboarding-head-brand">
            <Logo size={20} />
            <span className="onboarding-head-name">Dendrite Launcher</span>
          </span>
          <span className="onboarding-head-spacer" />
          <span className="onboarding-step-count tabular">
            {t("onboarding.stepCounter", {
              current: stepIndex + 1,
              total: ONBOARDING_STEP_TOTAL,
              label: t(STEP_LABEL_KEYS[step]),
            })}
          </span>
          {closable && (
            <IconButton
              icon="close"
              label={t("onboarding.closeReplay")}
              className="onboarding-close"
              onClick={close}
            />
          )}
        </header>

        <div className="onboarding-body">
          <div className="onboarding-step-host">
            {/* 步骤切换复用 M6a 的 PageTransition（200ms opacity + 6px 上移） */}
            <PageTransition key={step}>
              {step === "welcome" && <WelcomeStep mode={session.mode} onStart={() => goTo("terms")} />}
              {step === "terms" && (
                <TermsStep
                  onAgree={() => {
                    // 同意动作 = 写法律记录 + 进入自检；两步都成功才继续
                    acceptTerms();
                    goTo("selfcheck");
                  }}
                />
              )}
              {step === "selfcheck" && (
                <SelfCheckStep
                  onFinish={() => finish("done")}
                  onSkip={() => finish("skipped")}
                  onDownloadJava={skipToJavaSettings}
                />
              )}
            </PageTransition>
          </div>
        </div>
      </div>
    </div>
  );
}
