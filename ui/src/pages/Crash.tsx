import { useEffect, useState } from "react";
import {
  analyzeCrash,
  severityLabel,
  type CrashAnalysis,
} from "../api";
import { Icon } from "../icons";
import { resolveAction, runAction } from "../crash-actions";
import { Button, Card, CardTitle, Chip, useSnackbar } from "../ui";

const SAMPLES: { id: string; label: string; log: string }[] = [
  {
    id: "java-old",
    label: "Java 版本过低",
    log: `java.lang.UnsupportedClassVersionError: net/fabricmc/loader/impl/launch/knot/KnotClient has been compiled by a more recent version of the Java Runtime (class file version 61.0), this version of the Java Runtime only recognizes class file versions up to 52.0
\tat java.lang.ClassLoader.defineClass1(Native Method)
\tat java.lang.ClassLoader.defineClass(ClassLoader.java:756)`,
  },
  {
    id: "missing-dep",
    label: "缺少前置模组",
    log: `net.fabricmc.loader.impl.discovery.ModResolutionException: Could not find required mod: sodium requires fabric-api
\tat net.fabricmc.loader.impl.discovery.ModDiscoverer.lookupProvides(ModDiscoverer.java:312)
\tat net.fabricmc.loader.impl.FabricLoaderImpl.load(FabricLoaderImpl.java:184)`,
  },
  {
    id: "oom",
    label: "内存不足",
    log: `java.lang.OutOfMemoryError: Java heap space
\tat java.util.Arrays.copyOf(Arrays.java:3332)
\tat net.minecraft.client.renderer.chunk.RenderChunk.rebuildChunk(RenderChunk.java:120)
There is insufficient memory for the Java Runtime Environment to continue.`,
  },
  {
    id: "mixin",
    label: "Mixin 注入失败",
    log: `org.spongepowered.asm.mixin.throwables.MixinApplyError: Mixin apply for mod iris failed
\tat org.spongepowered.asm.mixin.transformer.MixinTransformer.apply(MixinTransformer.java:112)`,
  },
];

/**
 * 崩溃诊断：动态决策树引擎。支持从主页控制台的「去诊断」带入崩溃日志预填
 * （sessionStorage: dendrite.crashPrefill）。
 *
 * 动作的「人话标签 + 落点」集中在 `crash-actions.ts`：
 * 「意外退出」弹窗用的是同一份映射，两处不能各写一套。
 */
export default function Crash() {
  const [log, setLog] = useState(SAMPLES[0].log);
  const [result, setResult] = useState<CrashAnalysis | null>(null);
  const [busy, setBusy] = useState(false);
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
    try {
      const analysis = await analyzeCrash(log, 1);
      setResult(analysis);
      notify(`分析完成：主结论 ${analysis.primaryRuleId}（${analysis.elapsedMs} ms）`);
    } catch (error) {
      notify(`分析失败：${String(error)}`, "error");
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="page">
      <header className="page-header">
        <div>
          <h1>崩溃诊断</h1>
          <p className="page-subtitle">
              动态决策树引擎：输出中文建议、置信度、可执行动作与可解释的判定路径。
              结论来自日志规则而非凭空猜测，但它只给「最可能」的原因，最终判断仍在你手上。
            </p>
          </div>
      </header>

      <Card>
        <div className="card-head">
          <CardTitle icon="bug">崩溃日志</CardTitle>
          <div className="chip-wrap">
            {SAMPLES.map((sample) => (
              <button
                key={sample.id}
                type="button"
                className="sample-chip"
                onClick={() => {
                  setLog(sample.log);
                  setResult(null);
                }}
              >
                {sample.label}
              </button>
            ))}
          </div>
        </div>

        <textarea
          className="textarea selectable"
          spellCheck={false}
          value={log}
          onChange={(event) => setLog(event.target.value)}
        />

        <div className="card-foot">
          <span className="muted">{log.length.toLocaleString()} 字符</span>
          <Button
            icon="play"
            loading={busy}
            disabled={log.trim() === ""}
            onClick={() => void run()}
          >
            开始分析
          </Button>
        </div>
      </Card>

      {result && (
        <>
          <div className="banner banner-info">
            <Icon name="info" size={17} />
            <div>
              主结论 <code>{result.primaryRuleId}</code> · 引擎 {result.engineVersion} · 耗时{" "}
              {result.elapsedMs} ms · {result.findings.length} 条结论
            </div>
          </div>

          {result.findings.map((finding) => (
            <FindingCard key={finding.ruleId} finding={finding} />
          ))}

          {result.keywords.length > 0 && (
            <Card variant="outlined">
              <CardTitle icon="search">堆栈关键词</CardTitle>
              <div className="chip-wrap">
                {result.keywords.map((keyword) => (
                  <Chip key={keyword}>{keyword}</Chip>
                ))}
              </div>
            </Card>
          )}
        </>
      )}
    </div>
  );
}

function FindingCard({ finding }: { finding: CrashAnalysis["findings"][number] }) {
  const severity = finding.severity.toLowerCase();
  const tone =
    severity === "fatal" ? "error" : severity === "error" ? "warning" : severity === "info" ? "primary" : "default";

  const icon = severity === "fatal" || severity === "error" ? "error" : severity === "info" ? "info" : "warning";

  return (
    <div className={`finding-card severity-${severity}`}>
      <div className="finding-head">
        <span className={`finding-icon tone-${tone}`}>
          <Icon name={icon} size={17} />
        </span>
        <div className="finding-title-wrap">
          <div className="finding-title">{finding.title}</div>
          <div className="finding-meta">
            <Chip tone={tone === "default" ? "default" : tone}>{severityLabel(finding.severity)}</Chip>
            <span className="muted">置信度 {(finding.confidence * 100).toFixed(0)}%</span>
            <span className="muted">·</span>
            <code className="muted">{finding.ruleId}</code>
          </div>
        </div>
      </div>

      <p className="finding-advice">{finding.advice}</p>

      {finding.decisionPath.length > 0 && (
        <div className="decision-path">
          <Icon name="chevronRight" size={13} />
          {finding.decisionPath.map((step, index) => (
            <span key={`${step}-${index}`}>
              <code>{step}</code>
              {index < finding.decisionPath.length - 1 && <span className="path-arrow">→</span>}
            </span>
          ))}
        </div>
      )}

      {finding.evidence.length > 0 && finding.evidence[0].excerpt && (
        <pre className="evidence selectable">
          {finding.evidence[0].lineNumber > 0 ? `第 ${finding.evidence[0].lineNumber} 行 · ` : ""}
          {finding.evidence[0].excerpt}
        </pre>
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
                <Icon name="zap" size={13} />
                <span>{hint.label}</span>
              </button>
            );
          })}
        </div>
      )}

      {finding.relatedMods.length > 0 && (
        <div className="chip-wrap">
          {finding.relatedMods.map((mod) => (
            <Chip key={mod} icon="folder">
              {mod}
            </Chip>
          ))}
        </div>
      )}
    </div>
  );
}
