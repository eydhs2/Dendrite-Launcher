import { useEffect, useState } from "react";
import { getJavaEnv, getSystemInfo, type JavaEnv, type SystemInfo } from "../api";
import { Button, Chip } from "../ui";
import { Icon } from "../icons";
import { useStore } from "../state/store";
import { formatNumber, t } from "../i18n";
import { suggestMemoryMb, totalMemoryGb } from "./state";

type JavaState =
  | { status: "loading" }
  | { status: "ready"; env: JavaEnv }
  | { status: "error"; error: string };

interface SelfCheckStepProps {
  onFinish: () => void;
  onSkip: () => void;
  onDownloadJava: () => void;
}

/**
 * 第 3 步 · 环境自检（REFINED-MATRIX §6.6 表 3）。
 *
 * 三件事一次看全：Java 检测结果、默认游戏目录、内存建议。全是只读事实
 * （来自 Core / GetSystemInfo，不在界面上编造默认值），改都在「设置」里。
 * 检测失败或没有 Java 时给「下载 Java」直达设置 → Java 分区。
 * 可跳过：跳过只影响下次启动是否再提示自检，不影响条款同意记录。
 */
export function SelfCheckStep({ onFinish, onSkip, onDownloadJava }: SelfCheckStepProps) {
  const { core } = useStore();
  const [java, setJava] = useState<JavaState>({ status: "loading" });
  const [system, setSystem] = useState<SystemInfo | null>(null);

  useEffect(() => {
    let alive = true;
    void getJavaEnv()
      .then((env) => {
        if (alive) setJava({ status: "ready", env });
      })
      .catch((error) => {
        if (alive) setJava({ status: "error", error: String(error) });
      });
    void getSystemInfo()
      .then((info) => {
        if (alive) setSystem(info);
      })
      .catch(() => {
        if (alive) setSystem(null);
      });
    return () => {
      alive = false;
    };
  }, []);

  const runtimes = java.status === "ready" ? java.env.runtimes : [];
  const recommendedIndex = java.status === "ready" ? java.env.recommendedIndex : -1;
  const recommended = recommendedIndex >= 0 ? runtimes[recommendedIndex] : runtimes[0];
  const javaMissing = java.status === "error" || (java.status === "ready" && runtimes.length === 0);
  const suggestedMemoryMb = suggestMemoryMb(system?.totalMemoryBytes);
  const memoryGb = totalMemoryGb(system?.totalMemoryBytes);
  const gameDirectory = core?.dataRoot ?? "";

  let javaText: string;
  if (java.status === "loading") javaText = t("onboarding.detecting");
  else if (java.status === "error") javaText = t("onboarding.javaFailed", { value: java.error });
  else if (recommended) {
    javaText = t("onboarding.javaDetected", {
      count: String(runtimes.length),
      majorVersion: String(recommended.majorVersion),
      vendor: recommended.vendor,
    });
  } else javaText = t("onboarding.javaMissing");

  return (
    <section className="onboarding-step onboarding-selfcheck" data-check-ready={!javaMissing}>
      <header className="onboarding-section-head">
        <h2 className="onboarding-section-title">{t("onboarding.stepSelfCheck")}</h2>
        <p className="onboarding-section-meta">{t("onboarding.selfCheckLead")}</p>
      </header>

      <div className="onboarding-selfcheck-body">
        <div className="onboarding-checks">
          <div className="onboarding-check" data-check-item="java">
            <span className="onboarding-check-icon" aria-hidden="true">
              <Icon name="coffee" size={20} />
            </span>
            <div className="onboarding-check-main">
              <span className="onboarding-check-label">{t("onboarding.javaLabel")}</span>
              <span className="onboarding-check-value" title={javaText}>
                {javaText}
              </span>
            </div>
            <div className="onboarding-check-side">
              {java.status === "loading" && <Chip>{t("onboarding.detecting")}</Chip>}
              {java.status === "ready" && recommended && (
                <Chip icon="check" tone="success">
                  {t("settingsJava.ready")}
                </Chip>
              )}
              {javaMissing && (
                <Button variant="outlined" icon="download" onClick={onDownloadJava}>
                  {t("onboarding.downloadJava")}
                </Button>
              )}
            </div>
          </div>

          <div className="onboarding-check" data-check-item="gameDirectory">
            <span className="onboarding-check-icon" aria-hidden="true">
              <Icon name="folder" size={20} />
            </span>
            <div className="onboarding-check-main">
              <span className="onboarding-check-label">{t("onboarding.gameDirectoryLabel")}</span>
              <code
                className="onboarding-check-value onboarding-check-path selectable"
                title={gameDirectory || t("onboarding.gameDirectoryUnknown")}
              >
                {gameDirectory || t("onboarding.gameDirectoryUnknown")}
              </code>
            </div>
          </div>

          <div className="onboarding-check" data-check-item="memory">
            <span className="onboarding-check-icon" aria-hidden="true">
              <Icon name="memory" size={20} />
            </span>
            <div className="onboarding-check-main">
              <span className="onboarding-check-label">{t("onboarding.memoryLabel")}</span>
              <span className="onboarding-check-value">
                {suggestedMemoryMb !== null
                  ? t("onboarding.memoryValue", { memoryMb: formatNumber(suggestedMemoryMb) })
                  : t("onboarding.memoryUnknown")}
              </span>
              {suggestedMemoryMb !== null && memoryGb !== null && (
                <span className="onboarding-check-hint">
                  {t("onboarding.memoryHint", { totalGb: formatNumber(memoryGb) })}
                </span>
              )}
            </div>
          </div>
        </div>
      </div>

      <div className="onboarding-actions onboarding-selfcheck-actions">
        <Button variant="text" onClick={onSkip}>
          {t("onboarding.skipSelfCheck")}
        </Button>
        <Button icon="check" autoFocus onClick={onFinish}>
          {t("onboarding.finish")}
        </Button>
      </div>
    </section>
  );
}
