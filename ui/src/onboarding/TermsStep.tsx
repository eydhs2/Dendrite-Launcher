import { useCallback, useEffect, useRef, useState } from "react";
import { Button } from "../ui";
import { Icon } from "../icons";
import { TermsDocument, TERMS_VERSION } from "../pages/Terms";
import { allowsLargeMotion } from "../motion";
import { t } from "../i18n";

/** 距底部多少像素内算「读到底」：4px 容忍亚像素滚动。 */
const BOTTOM_EPSILON_PX = 4;

/**
 * 第 2 步 · 服务条款（REFINED-MATRIX §6.6 表 2 与第 11 条决策）。
 *
 * 用户点名的问题：**条款页没有明确提示"要滑到页面底部"才能同意。** 这里三件事同时成立：
 *   1. 右侧滚动进度条（transform: scaleY，只动合成层）+ 底部常驻「已阅读 N%」；
 *   2. 底部常驻提示「滑到底部才能同意」——到底后变成「已到达底部，可以同意」；
 *   3. 未到底时同意按钮 disabled，且**按钮文字本身写明原因**（不是只灰一下），
 *      另给「一键滚到底」直达。
 *
 * 合规底线：条款必须真的读到末尾才能同意；本步没有「跳过」。
 */
export function TermsStep({ onAgree }: { onAgree: () => void }) {
  const scrollRef = useRef<HTMLDivElement | null>(null);
  const [progress, setProgress] = useState(0);
  const [atBottom, setAtBottom] = useState(false);

  const measure = useCallback(() => {
    const el = scrollRef.current;
    if (!el) return;
    const max = el.scrollHeight - el.clientHeight;
    if (max <= 0) {
      // 窗口特别大、条款一屏放得下：视为已读完，不制造"永远滚不到底"的死局。
      setProgress(1);
      setAtBottom(true);
      return;
    }
    const ratio = Math.min(1, Math.max(0, el.scrollTop / max));
    setProgress(ratio);
    setAtBottom(el.scrollTop + el.clientHeight >= el.scrollHeight - BOTTOM_EPSILON_PX);
  }, []);

  // 滚动 / 容器尺寸变化都重新测量；ResizeObserver 覆盖「窗口缩小后底部位置变了」。
  useEffect(() => {
    const el = scrollRef.current;
    if (!el) return;
    measure();
    el.addEventListener("scroll", measure, { passive: true });
    const observer = typeof ResizeObserver !== "undefined" ? new ResizeObserver(measure) : null;
    observer?.observe(el);
    window.addEventListener("resize", measure);
    return () => {
      el.removeEventListener("scroll", measure);
      observer?.disconnect();
      window.removeEventListener("resize", measure);
    };
  }, [measure]);

  const scrollToBottom = useCallback(() => {
    const el = scrollRef.current;
    if (!el) return;
    // 动效关闭 / 系统 reduce：直接跳底（不播放平滑滚动这种"大幅动效"）。
    if (allowsLargeMotion()) el.scrollTo({ top: el.scrollHeight, behavior: "smooth" });
    else el.scrollTop = el.scrollHeight;
    // 平滑滚动结束时浏览器可能不发最后一帧 scroll 事件：补一次测量兜底。
    window.setTimeout(measure, 420);
  }, [measure]);

  // 百分比向下取整：只有真的到底才显示 100%，避免"99% 却说已读完"。
  const percent = atBottom ? 100 : Math.min(99, Math.floor(progress * 100));

  return (
    <section
      className="onboarding-step onboarding-terms"
      data-read-progress={percent}
      data-scroll-hint={atBottom ? "bottom" : "top"}
    >
      <header className="onboarding-section-head">
        <h2 className="onboarding-section-title">{t("terms.dendriteLauncherTermsOfService")}</h2>
        <p className="onboarding-section-meta">
          {t("terms.versionCoversTheLauncherItself", { TERMS_VERSION: TERMS_VERSION })}
        </p>
      </header>

      <div className="onboarding-terms-main">
        {/* 正文滚动区：键盘可直接 PageDown/方向键阅读（tabIndex + autoFocus） */}
        <div
          className="onboarding-terms-scroll"
          ref={scrollRef}
          tabIndex={0}
          autoFocus
          data-terms-scroll=""
        >
          <TermsDocument />
        </div>
        {/* 右侧滚动进度条：只改 transform，不触发布局 */}
        <div className="onboarding-terms-rail" aria-hidden="true">
          <div className="onboarding-terms-track" data-terms-progress-track="">
            <div
              className="onboarding-terms-fill"
              data-terms-progress-fill=""
              style={{ transform: `scaleY(${progress})` }}
            />
          </div>
        </div>
      </div>

      <footer className="onboarding-terms-foot">
        <div className="onboarding-terms-status">
          <div className="onboarding-terms-status-line">
            <span className="onboarding-terms-percent tabular">
              {t("onboarding.readProgress", { percent: percent })}
            </span>
            <span className={"onboarding-terms-hint" + (atBottom ? " is-ready" : "")} aria-live="polite">
              <Icon name={atBottom ? "check" : "chevronDown"} size={14} />
              {atBottom ? t("onboarding.termsHintBottom") : t("onboarding.termsHintTop")}
            </span>
          </div>
          <p className="onboarding-terms-consent">{t("terms.iHaveReadAndAgree")}</p>
        </div>
        <div className="onboarding-terms-actions">
          {!atBottom && (
            <Button
              variant="text"
              icon="chevronDown"
              className="onboarding-scroll-bottom"
              onClick={scrollToBottom}
            >
              {t("onboarding.scrollToBottom")}
            </Button>
          )}
          <Button
            icon="check"
            className="onboarding-agree"
            disabled={!atBottom}
            autoFocus={atBottom}
            onClick={onAgree}
          >
            {atBottom ? t("onboarding.agreeAndContinue") : t("onboarding.agreeLocked")}
          </Button>
        </div>
      </footer>
    </section>
  );
}
