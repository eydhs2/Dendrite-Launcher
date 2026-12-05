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
        title: "游戏意外退出",
        subtitle: instance ? instance.name : session.instanceId,
        width: 640,
        children: <ExitReportBody session={session} instance={instance} />,
        actions: [
          { label: "知道了", variant: "text" },
          {
            label: "重新启动",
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
      notify(`这次没有生成${label}（可能是启动阶段就失败了）`, "error");
      return;
    }
    try {
      await revealPath(path);
    } catch (error) {
      notify(`打不开${label}：${String(error)}`, "error");
    }
  };

  const runScan = () => {
    setScanning(true);
    void scanMods(session.instanceId)
      .then((report) => setScan(report))
      .catch((error) => notify(`模组检查失败：${String(error)}`, "error"))
      .finally(() => setScanning(false));
  };

  const copySummary = async () => {
    const lines = [
      `实例：${instance?.name ?? session.instanceId}`,
      `游戏版本：${instance ? instance.gameVersion : "—"}${instance && instance.loader !== "vanilla" ? ` · ${loaderLabel(instance.loader)} ${instance.loaderVersion}` : ""}`,
      `退出码：${session.exitCode ?? "—"}`,
      `运行时长：${formatPlayTime(duration)}`,
      finding ? `主结论：${finding.title}（${finding.ruleId}，置信度 ${(finding.confidence * 100).toFixed(0)}%）` : "主结论：未识别出崩溃模式",
      finding ? `建议：${finding.advice}` : "",
      session.crashReportPath ? `崩溃报告：${session.crashReportPath}` : "",
      session.lastLogPath ? `游戏日志：${session.lastLogPath}` : "",
    ].filter(Boolean);
    try {
      await navigator.clipboard.writeText(lines.join("\n"));
      notify("排查摘要已复制，可直接贴到社区求助");
    } catch {
      notify("复制失败（剪贴板权限）", "error");
    }
  };

  return (
    <div className="exit-report">
      {/* 4 项事实：等宽读数，用 1px 刻线分隔（仪器面板语言） */}
      <div className="exit-facts">
        <Fact label="退出码" value={session.exitCode === null ? "—" : String(session.exitCode)} mono />
        <Fact label="运行时长" value={formatPlayTime(duration)} />
        <Fact
          label="版本"
          value={
            instance
              ? `${instance.gameVersion}${instance.loader !== "vanilla" ? ` · ${loaderLabel(instance.loader)}` : ""}`
              : "—"
          }
        />
        <Fact label="内存上限" value={instance ? `${instance.maxMemoryMb} MB` : "—"} mono />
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
              {finding.ruleId} · 置信度 {(finding.confidence * 100).toFixed(0)}%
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
            <span className="exit-finding-title">没有识别出已知崩溃模式</span>
          </div>
          <p className="exit-finding-advice">
            这不等于没问题：日志里通常还有线索。先打开日志看最后的报错，或用「崩溃诊断」把
            整段栈交给决策树分析。
          </p>
        </div>
      )}

      <div className="exit-section-title">排查选项</div>
      <div className="exit-actions">
        <ExitAction
          icon="bug"
          title="崩溃诊断"
          hint="把本次日志带进决策树，列出可解释的结论"
          onClick={openCrashPage}
        />
        <ExitAction
          icon="terminal"
          title="看游戏日志"
          hint="回到主页展开控制台，看最后几十行"
          onClick={openLog}
        />
        <ExitAction
          icon="folder"
          title="打开日志文件"
          hint={session.lastLogPath ? "在资源管理器中定位" : "本次没有生成日志"}
          disabled={!session.lastLogPath}
          onClick={() => void revealLog(session.lastLogPath, "日志文件")}
        />
        <ExitAction
          icon="warning"
          title="打开崩溃报告"
          hint={session.crashReportPath ? "官方崩溃报告，含完整栈" : "本次没有生成崩溃报告"}
          disabled={!session.crashReportPath}
          onClick={() => void revealLog(session.crashReportPath, "崩溃报告")}
        />
        <ExitAction
          icon="coffee"
          title="检查 Java"
          hint={instance?.javaPath ? "该实例已指定 Java，可换一个" : "当前为自动选择，可换版本"}
          onClick={() => navigate({ page: "settings", tab: "java" })}
        />
        <ExitAction
          icon="zap"
          title="检查模组冲突"
          hint="缺前置 / 同模组多份 / 跨加载器 / 坏包"
          loading={scanning}
          onClick={runScan}
        />
        <ExitAction
          icon="sliders"
          title="调大内存"
          hint={instance ? `现在是 ${instance.maxMemoryMb} MB` : "到实例设置修改"}
          onClick={() => navigate("instances")}
        />
        <ExitAction icon="copy" title="复制排查摘要" hint="贴到社区求助时用" onClick={() => void copySummary()} />
      </div>

      {scan && (
        <div className="exit-scan-result scrollbar-slim">
          <div className="exit-scan-head">
            <Icon name="package" size={16} />
            <span>
              模组检查：<span className="mono tabular">{scan.mods.length}</span> 个模组，
              <span className="mono tabular">{scan.issues.length}</span> 个问题
            </span>
          </div>
          {scan.issues.length === 0 ? (
            <p className="exit-scan-empty">
              没发现缺前置、重复或跨加载器的问题。若仍崩溃，优先怀疑加载器版本与 Java。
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
        <span>以后游戏意外退出时不再自动弹出（仍可在设置 → 通用里打开）</span>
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
