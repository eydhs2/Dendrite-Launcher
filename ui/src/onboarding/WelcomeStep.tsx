import { useEffect, useRef, useState } from "react";
import { Logo } from "../Logo";
import { Button } from "../ui";
import { DendriteSignal, useBrandEffectEnabled } from "../motion";
import { t } from "../i18n";
import type { OnboardingMode } from "./state";

/**
 * 第 1 步 · 欢迎（REFINED-MATRIX §6.6 表 1）。
 *
 * 品牌标记 + 一句话 + 开始。品牌动画**只播一次**：复用 M6a 的
 * `<DendriteSignal>`（上升沿触发一道 ≤700ms 的光带，之后静置、无常驻 rAF），
 * 这里不新建第二套动效或 Canvas。
 */
export function WelcomeStep({ mode, onStart }: { mode: OnboardingMode; onStart: () => void }) {
  const brandEffect = useBrandEffectEnabled();
  const [signalActive, setSignalActive] = useState(false);
  const played = useRef(false);

  useEffect(() => {
    if (played.current) return;
    played.current = true;
    // 挂载后抬一次 active：DendriteSignal 只在上升沿播放一次，不会循环。
    const timer = window.setTimeout(() => setSignalActive(true), 240);
    return () => window.clearTimeout(timer);
  }, []);

  return (
    <section className="onboarding-step onboarding-welcome" data-onboarding-brand="once">
      <div className="onboarding-brand">
        <span className="onboarding-brand-mark">
          <Logo size={56} />
        </span>
        <DendriteSignal
          className="onboarding-brand-signal"
          active={signalActive}
          enabled={brandEffect}
          width={260}
          height={64}
        />
      </div>

      <h2 className="onboarding-welcome-title">{t("onboarding.welcomeTitle")}</h2>
      <p className="onboarding-welcome-tagline">{t("onboarding.welcomeTagline")}</p>
      <p className="onboarding-welcome-lead">{t("onboarding.welcomeLead")}</p>

      <div className="onboarding-actions onboarding-welcome-actions">
        <Button autoFocus onClick={onStart}>
          {t("onboarding.start")}
        </Button>
      </div>

      {mode === "replay" && <p className="onboarding-replay-hint">{t("onboarding.replayHint")}</p>}
    </section>
  );
}
