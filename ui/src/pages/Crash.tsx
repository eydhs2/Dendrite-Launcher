import { useEffect, useState } from "react";
import {
  analyzeCrash,
  severityLabel,
  type CrashAnalysis,
} from "../api";
import { Icon } from "../icons";
import { resolveAction, runAction } from "../crash-actions";
import { EmptyState, ErrorState, LoadingState, PageShell } from "../design";
import { Button, Card, CardTitle, useSnackbar } from "../ui";
import { formatNumber, t, type MessageKey } from "../i18n";

const SAMPLES: { id: string; labelKey: MessageKey; log: string }[] = [
  {
    id: "java-old",
    labelKey: "crash.sampleJavaOld",
    log: `java.lang.UnsupportedClassVersionError: net/fabricmc/loader/impl/launch/knot/KnotClient has been compiled by a more recent version of the Java Runtime (class file version 61.0), this version of the Java Runtime only recognizes class file versions up to 52.0
\tat java.lang.ClassLoader.defineClass1(Native Method)
\tat java.lang.ClassLoader.defineClass(ClassLoader.java:756)`,
  },
  {
    id: "missing-dep",
    labelKey: "crash.sampleMissingDep",
    log: `net.fabricmc.loader.impl.discovery.ModResolutionException: Could not find required mod: sodium requires fabric-api
\tat net.fabricmc.loader.impl.discovery.ModDiscoverer.lookupProvides(ModDiscoverer.java:312)
\tat net.fabricmc.loader.impl.FabricLoaderImpl.load(FabricLoaderImpl.java:184)`,
  },
  {
    id: "oom",
    labelKey: "crash.sampleOom",
    log: `java.lang.OutOfMemoryError: Java heap space
\tat java.util.Arrays.copyOf(Arrays.java:3332)
\tat net.minecraft.client.renderer.chunk.RenderChunk.rebuildChunk(RenderChunk.java:120)
There is insufficient memory for the Java Runtime Environment to continue.`,
  },
  {
    id: "mixin",
    labelKey: "crash.sampleMixin",
    log: `org.spongepowered.asm.mixin.throwables.MixinApplyError: Mixin apply for mod iris failed
\tat org.spongepowered.asm.mixin.transformer.MixinTransformer.apply(MixinTransformer.java:112)`,
  },
];

/**
 * 崩溃诊断：动态决策树引擎。支持从主页控制台的「去诊断」带入崩溃日志预填
 * （sessionStorage: dendrite.crashPrefill）。
 *
 * 布局：左侧是输入（示例样本 + 等宽日志 + 开始分析），右侧是输出
 * （结论 / 判定路径 / 证据 / 可执行动作）。判定路径用等宽文字 + 1px 连接线，
 * 不做彩色流程图——这是仪器读数，不是营销插画。
 *
 * 动作的「人话标签 + 落点」集中在 `crash-actions.ts`：
 * 「意外退出」弹窗用的是同一份映射，两处不能各写一套。
 */
export default function Crash() {
  const [log, setLog] = useState(SAMPLES[0].log);
  const [result, setResult] = useState<CrashAnalysis | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const notify = useSnackbar();

  // 从主页控制台带入的日志
  useEffect(() => {
    const prefill = sessionStorage.getItem("dendrite.crashPrefill");
    if (prefill) {
      setLog(prefill);
      sessionStorage.removeItem("dendrite.crashPrefill");
    }
  }, []);

  const run = async () => {
    setBusy(true);
    setError("");
    try {
      // 结论就地渲染；不再用 snackbar 报"分析完成"——toast 会盖住刚出现的结论
      setResult(await analyzeCrash(log, 1));
    } catch (reason) {
      setError(String(reason));
      notify(t("crash.analysisFailed", { value: String(reason) }), "error");
    } finally {
      setBusy(false);
    }
  };

  return (
    <PageShell
      title={t("crash.crashDiagnosis")}
      subtitle={t("crash.feedALogToThe")}
    >
      <div className="crash-layout">
        <Card className="crash-input">
          <CardTitle icon="bug">{t("crash.crashLog")}</CardTitle>
          <div className="sample-chips" role="group" aria-label={t("crash.sampleCrashLogs")}>
            {SAMPLES.map((sample) => (
              <button
                key={sample.id}
                type="button"
                className="sample-chip"
                onClick={() => {
                  setLog(sample.log);
                  setResult(null);
                  setError("");
                }}
              >
                {t(sample.labelKey)}
              </button>
            ))}
          </div>
          <textarea
            className="crash-log selectable"
            spellCheck={false}
            aria-label={t("crash.crashLog")}
            placeholder={t("crash.pasteTheTailOfA")}
            value={log}
            onChange={(event) => setLog(event.target.value)}
          />
          <div className="card-foot">
              <span className="crash-char-count tabular">{t("crash.characters", { value: formatNumber(log.length) })}</span>
            <Button
              icon="play"
              loading={busy}
              disabled={log.trim() === ""}
              onClick={() => void run()}
            >
              {t("crash.analyze")}
            </Button>
          </div>
        </Card>

        <section className="crash-results" aria-label={t("crash.analysisResult")}>
          {error !== "" && (
            <ErrorState
              title={t("crash.analysisFailed2")}
              message={t("crash.theLogCouldnTBe")}
              detail={error}
              onRetry={() => void run()}
              retryLabel={t("crash.analyzeAgain")}
            />
          )}

          {busy && <LoadingState label={t("crash.analyzingTheLogWithThe")} rows={3} />}

          {!busy && !result && error === "" && (
            <EmptyState
              title={t("crash.noAnalysisYet")}
              description={t("crash.pickASampleOnThe")}
              action={
                <Button variant="outlined" icon="play" onClick={() => void run()} disabled={!log.trim()}>
                  {t("crash.analyzeCurrentLog")}
                </Button>
              }
            />
          )}

          {result && (
            <>
              <div className="crash-summary">
                <Icon name="info" size={16} />
                <div className="crash-summary-text">
                  {t("crash.mainFinding")} <code className="mono">{result.primaryRuleId}</code>
                  <span className="crash-summary-sep" aria-hidden="true">
                    ·
                  </span>
                  {t("crash.engine")} <span className="mono">{result.engineVersion}</span>
                  <span className="crash-summary-sep" aria-hidden="true">
                    ·
                  </span>
                  {t("crash.elapsed")} <span className="mono tabular">{result.elapsedMs} ms</span>
                  <span className="crash-summary-sep" aria-hidden="true">
                    ·
                  </span>
                  <span className="mono tabular">{result.findings.length}</span> {t("crash.findings")}
                </div>
              </div>

              {result.findings.map((finding) => (
                <FindingCard key={finding.ruleId} finding={finding} />
              ))}

              {result.keywords.length > 0 && (
                <div className="crash-keywords">
                  <div className="crash-keywords-title">{t("crash.stackKeywords")}</div>
                  <div className="chip-wrap">
                    {result.keywords.map((keyword) => (
                      <span key={keyword} className="chip mono">
                        {keyword}
                      </span>
                    ))}
                  </div>
                </div>
              )}
            </>
          )}
        </section>
      </div>
    </PageShell>
  );
}

function FindingCard({ finding }: { finding: CrashAnalysis["findings"][number] }) {
  const severity = finding.severity.toLowerCase();
  const tone =
    severity === "fatal" || severity === "error"
      ? "error"
      : severity === "warning"
        ? "warning"
        : severity === "info"
          ? "primary"
          : "default";
  const icon = severity === "fatal" || severity === "error" ? "error" : severity === "info" ? "info" : "warning";
  const evidence = finding.evidence[0];

  return (
    <article className={`finding-card severity-${severity}`}>
      <header className="finding-head">
        <span className={`finding-icon tone-${tone}`}>
          <Icon name={icon} size={16} />
        </span>
        <div className="finding-title-wrap">
          <div className="finding-title">{finding.title}</div>
          <div className="finding-meta">
            <span className={`chip${tone === "default" ? "" : ` chip-${tone}`}`}>
              {severityLabel(finding.severity)}
            </span>
            <span className="finding-confidence">
              {t("crash.confidence")} <span className="mono tabular">{(finding.confidence * 100).toFixed(0)}%</span>
            </span>
            <code className="finding-rule mono">{finding.ruleId}</code>
          </div>
        </div>
      </header>

      <p className="finding-advice">{finding.advice}</p>

      {finding.decisionPath.length > 0 && (
        <div className="finding-section">
          <div className="finding-label">{t("crash.decisionPath")}</div>
          <ol className="decision-path">
            {finding.decisionPath.map((step, index) => (
              <li className="decision-step" key={`${step}-${index}`}>
                <code>{step}</code>
              </li>
            ))}
          </ol>
        </div>
      )}

      {evidence && evidence.excerpt && (
        <div className="finding-section">
          <div className="finding-label">
            {t("crash.evidence")}
            {evidence.lineNumber > 0 && (
              <>
                {t("crash.line")}
                <span className="mono tabular">{evidence.lineNumber}</span> {t("crash.text")}
              </>
            )}
          </div>
          <pre className="evidence selectable">{evidence.excerpt}</pre>
        </div>
      )}

      {finding.actions.length > 0 && (
        <div className="finding-actions">
          {finding.actions.map((action) => {
            const hint = resolveAction(action);
            return (
              <button
                key={action}
                type="button"
                className="finding-action"
                title={hint.description}
                onClick={() => runAction(action)}
              >
                <Icon name="zap" size={14} />
                <span>{hint.label}</span>
              </button>
            );
          })}
        </div>
      )}

      {finding.relatedMods.length > 0 && (
        <div className="chip-wrap">
          {finding.relatedMods.map((mod) => (
            <span key={mod} className="chip mono">
              {mod}
            </span>
          ))}
        </div>
      )}
    </article>
  );
}
