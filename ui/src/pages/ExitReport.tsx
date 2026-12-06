import { useEffect, useRef, useState, type ReactElement } from "react";
import {
  formatPlayTime,
  loaderLabel,
  revealPath,
  scanMods,
  type Instance,
  type ModScanReport,
} from "../api";
import { Icon, type IconName } from "../icons";
import { navigate } from "../nav";
import { readExitReportPrefs, writeExitReportPrefs } from "../prefs";
import { useLaunch, type LaunchSession } from "../state/launch";
import { useStore } from "../state/store";
import { useDialog, useSnackbar } from "../ui";
import { resolveAction } from "../crash-actions";
import { t } from "../i18n";

// ---------------------------------------------------------------------------
//  游戏意外退出 → 排查面板
//
//  为什么要有它：游戏闪退时用户手上只有一句"游戏关了"。真正的排查入口
//  （崩溃报告、日志、Java 版本、内存、模组冲突）散落在四个页面，
//  而此刻人已经在别的页面上了。所以这里在**退出那一刻**把入口一次给全：
//    · 结论来自 Core 随崩溃推下来的诊断（没有就让用户自己去看日志）；
//    · 每个选项都是**真的能执行**的动作，不是说明文字；
//    · 同一个会话只弹一次，主动"停止游戏"不弹（那不是意外）。
//
//  视觉语言：提示条 = surface-2 底 + 左侧 2px 语义色条，不整块红；
//  8 个动作是次级行式按钮（40 高），不抢"重新启动"这一个主操作。
// ---------------------------------------------------------------------------

/**
 * 判定"这次退出要不要弹排查面板"。
 *
 * 只认 **Core 判定的崩溃**（游戏侧代码已经开始运行后的非 0 退出）。
 * 启动阶段就失败的情况（Java 版本不对、参数错、库缺失）**不弹**——
 * 那是环境问题，不是"玩游戏玩崩了"；每次启动失败都弹一整个面板纯属骚扰。
 * 这类情况由主页启动区显示「启动失败」+ 原因入口（不打扰，但也不藏）。
 */
export function isUnexpectedExit(session: LaunchSession): boolean {
  if (session.running || session.exitedAtMs === null) return false;
  if (session.stopRequested || session.error) return false;
  return session.crashed;
}

/**
 * 全局挂载点：盯着所有启动会话，发现"意外退出"就弹一次排查面板。
 *
 * 放在 Shell 里而不是主页里：用户退出前可能已经切到下载页了，
 * 提示跟着页面走等于没提示。
 */
export function ExitReportGate() {
  const { sessions, markExitReportShown } = useLaunch();
  const { instances } = useStore();
  const dialog = useDialog();
  const shownRef = useRef<Set<string>>(new Set());

  useEffect(() => {
    const prefs = readExitReportPrefs();
    for (const session of sessions.values()) {
      if (!isUnexpectedExit(session) || session.exitReportShown) continue;
      const key = `${session.instanceId}@${session.startedAtMs}`;
      if (shownRef.current.has(key)) continue;
      shownRef.current.add(key);

      // 偏好关掉时也标记为已处理：否则用户下次打开偏好会看到一堆过期的弹窗
      markExitReportShown(session.instanceId);
      if (!prefs.autoOpen) continue;

      const instance = instances.find((item) => item.instanceId === session.instanceId) ?? null;
      dialog.showDialog({
        title: t("exitReport.gameExitedUnexpectedly"),
        subtitle: instance ? instance.name : session.instanceId,
        width: 640,
        children: <ExitReportBody session={session} instance={instance} />,
        actions: [
          { label: t("exitReport.gotIt"), variant: "text" },
          {
            label: t("exitReport.launchAgain"),
            icon: "play",
            autoFocus: true,
            onClick: () => {
              window.dispatchEvent(
                new CustomEvent("dendrite:launchInstance", { detail: session.instanceId }),
              );
            },
          },
        ],
      });
    }
  }, [sessions, instances, dialog, markExitReportShown]);

  return null;
}

// ---------------------------------------------------------------------------

function ExitReportBody({ session, instance }: { session: LaunchSession; instance: Instance | null }) {
  const notify = useSnackbar();
  const [scan, setScan] = useState<ModScanReport | null>(null);
  const [scanning, setScanning] = useState(false);
  const [autoOpen, setAutoOpen] = useState(() => readExitReportPrefs().autoOpen);

  const finding = session.analysis?.findings?.[0];
  const duration = session.exitedAtMs !== null ? session.exitedAtMs - session.startedAtMs : 0;

  const openLog = () => {
    // 先把会话日志塞进崩溃诊断页，再把主页控制台展开
    const excerpt = session.lines.slice(-120).map((line) => line.text).join("\n");
    if (excerpt) sessionStorage.setItem("dendrite.crashPrefill", excerpt);
    window.dispatchEvent(
      new CustomEvent("dendrite:openConsole", { detail: session.instanceId }),
    );
    navigate("home");
  };

  const openCrashPage = () => {
    const excerpt = session.lines.slice(-240).map((line) => line.text).join("\n");
    if (excerpt) sessionStorage.setItem("dendrite.crashPrefill", excerpt);
    navigate("crash");
  };

  const revealLog = async (path: string | null, label: string) => {
    if (!path) {
      notify(t("exitReport.noWasGeneratedThisTime", { label: label }), "error");
      return;
    }
    try {
      await revealPath(path);
    } catch (error) {
      notify(t("exitReport.couldnTOpenThe", { label: label, value: String(error) }), "error");
    }
  };

  const runScan = () => {
    setScanning(true);
    void scanMods(session.instanceId)
      .then((report) => setScan(report))
      .catch((error) => notify(t("exitReport.modCheckFailed", { value: String(error) }), "error"))
      .finally(() => setScanning(false));
  };

  const copySummary = async () => {
    const lines = [
      t("exitReport.instance", { instanceId: instance?.name ?? session.instanceId }),
      t("exitReport.gameVersion", { value: instance ? instance.gameVersion : "—", value2: instance && instance.loader !== "vanilla" ? ` · ${loaderLabel(instance.loader)} ${instance.loaderVersion}` : "" }),
      t("exitReport.exitCode", { value: session.exitCode ?? "—" }),
      t("exitReport.playtime", { value: formatPlayTime(duration) }),
      finding ? t("exitReport.mainFindingConfidence", { title: finding.title, ruleId: finding.ruleId, value: (finding.confidence * 100).toFixed(0) }) : t("exitReport.mainFindingNoKnownCrash"),
      finding ? t("exitReport.advice", { advice: finding.advice }) : "",
      session.crashReportPath ? t("exitReport.crashReport", { crashReportPath: session.crashReportPath }) : "",
      session.lastLogPath ? t("exitReport.gameLog", { lastLogPath: session.lastLogPath }) : "",
    ].filter(Boolean);
    try {
      await navigator.clipboard.writeText(lines.join("\n"));
      notify(t("exitReport.troubleshootingSummaryCopiedPasteIt"));
    } catch {
      notify(t("exitReport.copyFailedClipboardPermission"), "error");
    }
  };

  return (
    <div className="exit-report">
      {/* 4 项事实：等宽读数，用 1px 刻线分隔（仪器面板语言） */}
      <div className="exit-facts">
        <Fact label={t("exitReport.exitCode2")} value={session.exitCode === null ? "—" : String(session.exitCode)} mono />
        <Fact label={t("exitReport.playtime2")} value={formatPlayTime(duration)} />
        <Fact
          label={t("exitReport.version")}
          value={
            instance
              ? `${instance.gameVersion}${instance.loader !== "vanilla" ? ` · ${loaderLabel(instance.loader)}` : ""}`
              : "—"
          }
        />
        <Fact label={t("exitReport.memoryLimit")} value={instance ? `${instance.maxMemoryMb} MB` : "—"} mono />
      </div>

      {/* 一个结论 + 置信度 + 依据，不铺整块红 */}
      {finding ? (
        <div className={`exit-finding severity-${finding.severity.toLowerCase()}`}>
          <div className="exit-finding-head">
            <span className="exit-finding-icon">
              <Icon name={finding.severity.toLowerCase() === "info" ? "info" : "warning"} size={16} />
            </span>
            <span className="exit-finding-title">{finding.title}</span>
            <span className="chip mono">
              {t("exitReport.confidence", { ruleId: finding.ruleId, value: (finding.confidence * 100).toFixed(0) })}
            </span>
          </div>
          <p className="exit-finding-advice">{finding.advice}</p>
          {finding.actions.length > 0 && (
            <div className="exit-finding-tags">
              {finding.actions.map((action) => {
                const hint = resolveAction(action);
                return (
                  <span key={action} className="exit-finding-tag" title={hint.description}>
                    {hint.label}
                  </span>
                );
              })}
            </div>
          )}
        </div>
      ) : (
        <div className="exit-finding exit-finding-plain">
          <div className="exit-finding-head">
            <span className="exit-finding-icon">
              <Icon name="info" size={16} />
            </span>
            <span className="exit-finding-title">{t("exitReport.noKnownCrashPatternRecognized")}</span>
          </div>
          <p className="exit-finding-advice">
            {t("exitReport.thatDoesnTMeanIt")}
          </p>
        </div>
      )}

      <div className="exit-section-title">{t("exitReport.troubleshootingOptions")}</div>
      <div className="exit-actions">
        <ExitAction
          icon="bug"
          title={t("exitReport.crashDiagnosis")}
          hint={t("exitReport.runThisLogThroughThe")}
          onClick={openCrashPage}
        />
        <ExitAction
          icon="terminal"
          title={t("exitReport.viewGameLog")}
          hint={t("exitReport.goToHomeAndOpen")}
          onClick={openLog}
        />
        <ExitAction
          icon="folder"
          title={t("exitReport.openLogFile")}
          hint={session.lastLogPath ? t("exitReport.revealInFileExplorer") : t("exitReport.noLogWasGeneratedThis")}
          disabled={!session.lastLogPath}
          onClick={() => void revealLog(session.lastLogPath, t("exitReport.logFile"))}
        />
        <ExitAction
          icon="warning"
          title={t("exitReport.openCrashReport")}
          hint={session.crashReportPath ? t("exitReport.officialCrashReportWithThe") : t("exitReport.noCrashReportWasGenerated")}
          disabled={!session.crashReportPath}
          onClick={() => void revealLog(session.crashReportPath, t("exitReport.crashReport2"))}
        />
        <ExitAction
          icon="coffee"
          title={t("exitReport.checkJava")}
          hint={instance?.javaPath ? t("exitReport.thisInstancePinsItsJava") : t("exitReport.currentlyAutoSelectedYouCan")}
          onClick={() => navigate({ page: "settings", tab: "java" })}
        />
        <ExitAction
          icon="zap"
          title={t("exitReport.checkModConflicts")}
          hint={t("exitReport.missingDependenciesDuplicatesCrossLoader")}
          loading={scanning}
          onClick={runScan}
        />
        <ExitAction
          icon="sliders"
          title={t("exitReport.increaseMemory")}
          hint={instance ? t("exitReport.currentlyMb", { maxMemoryMb: instance.maxMemoryMb }) : t("exitReport.changeItInInstanceSettings")}
          onClick={() => navigate("instances")}
        />
        <ExitAction icon="copy" title={t("exitReport.copyTroubleshootingSummary")} hint={t("exitReport.useItWhenAskingFor")} onClick={() => void copySummary()} />
      </div>

      {scan && (
        <div className="exit-scan-result scrollbar-slim">
          <div className="exit-scan-head">
            <Icon name="package" size={16} />
            <span>
              {t("exitReport.modCheck")}<span className="mono tabular">{scan.mods.length}</span> {t("exitReport.mods")}
              <span className="mono tabular">{scan.issues.length}</span> {t("exitReport.issues")}
            </span>
          </div>
          {scan.issues.length === 0 ? (
            <p className="exit-scan-empty">
              {t("exitReport.noMissingDependenciesDuplicatesOr")}
            </p>
          ) : (
            <ul>
              {scan.issues.slice(0, 6).map((issue, index) => (
                <li key={`${issue.kind}-${index}`}>
                  <span className={`exit-scan-kind kind-${issue.severity.toLowerCase()}`}>
                    {issue.severity}
                  </span>
                  <span className="exit-scan-text">
                    {issue.title}
                    {issue.files.length > 0 && <code>{issue.files[0]}</code>}
                  </span>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}

      <label className="exit-pref">
        <input
          type="checkbox"
          checked={!autoOpen}
          onChange={(event) => {
            const next = { autoOpen: !event.target.checked };
            setAutoOpen(next.autoOpen);
            writeExitReportPrefs(next);
          }}
        />
        <span>{t("exitReport.thePanelWonTOpen")}</span>
      </label>
    </div>
  );
}

function Fact({ label, value, mono }: { label: string; value: string; mono?: boolean }) {
  return (
    <div className="exit-fact">
      <span className="exit-fact-label">{label}</span>
      <span className={`exit-fact-value${mono ? " mono tabular" : ""}`}>{value}</span>
    </div>
  );
}

function ExitAction({
  icon,
  title,
  hint,
  onClick,
  disabled,
  loading,
}: {
  icon: IconName;
  title: string;
  hint: string;
  onClick: () => void;
  disabled?: boolean;
  loading?: boolean;
}): ReactElement {
  return (
    <button
      type="button"
      className="exit-action"
      disabled={disabled || loading}
      title={hint}
      onClick={onClick}
    >
      <span className="exit-action-icon">
        {loading ? <span className="spinner small" /> : <Icon name={icon} size={16} />}
      </span>
      <span className="exit-action-text">
        <span className="exit-action-title">{title}</span>
        <span className="exit-action-hint">{hint}</span>
      </span>
    </button>
  );
}
