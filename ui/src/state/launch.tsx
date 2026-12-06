import {
  createContext,
  useCallback,
  useContext,
  useMemo,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { attachConsole, launchGame, stopGame, type CrashAnalysis, type LaunchEvent } from "../api";
import { useStore } from "./store";
import { t, type MessageKey } from "../i18n";

// ---------------------------------------------------------------------------
//  启动会话：每个实例一条，包含日志缓冲、阶段、退出与崩溃提示
//
//  放在全局：主页的启动按钮 / 控制台抽屉 / 实例页的「启动」/ 标题栏运行徽标
//  都要读写同一份状态。
// ---------------------------------------------------------------------------

const MAX_LOG_LINES = 2400;

export interface LogLine {
  id: number;
  text: string;
  level: string;
  timestampMs: number;
}

export interface LaunchSession {
  instanceId: string;
  taskId: string;
  phase: string;
  phaseMessage: string;
  pid: number | null;
  startedAtMs: number;
  lines: LogLine[];
  running: boolean;
  exitCode: number | null;
  crashed: boolean;
  crashRuleId: string | null;
  error: string | null;
  /** 退出发生的时刻（用于「排障弹窗只弹一次」与运行时长展示） */
  exitedAtMs: number | null;
  /** Core 给出的崩溃报告路径（有就说明真的崩了） */
  crashReportPath: string | null;
  /** Core 保存的最后一份游戏日志路径 */
  lastLogPath: string | null;
  /** 随崩溃推下来的诊断结论（省一次 AnalyzeCrash） */
  analysis: CrashAnalysis | null;
  /** 游戏侧代码是否真的跑起来过（进过 Mixin / 模组加载阶段） */
  reachedGameplay: boolean;
  /** 启动阶段就失败（环境问题：Java 版本、参数、库缺失），**不是**崩溃 */
  launchFailed: boolean;
  /** 停住的最远阶段名，例如 "jvmLaunching" */
  failurePhase: string;
  /** 用户主动按了「停止游戏」：这种情况退出不算意外 */
  stopRequested: boolean;
  /** 「意外退出」弹窗是否已经为用户展示过（每个会话只弹一次） */
  exitReportShown: boolean;
}

interface LaunchValue {
  sessions: ReadonlyMap<string, LaunchSession>;
  activeSession: LaunchSession | null;
  start: (instanceId: string) => Promise<void>;
  stop: (instanceId: string, force?: boolean) => Promise<void>;
  attach: (instanceId: string) => Promise<void>;
  clearLines: (instanceId: string) => void;
  markExitReportShown: (instanceId: string) => void;
}

const LaunchContext = createContext<LaunchValue | null>(null);

/**
 * LaunchPhase → 文案 key。
 *
 * 存 key 而不是中文：这是模块级常量，语言切换时不会重新求值；
 * 渲染期用 {@link phaseLabel} 取当前语言的文案。
 */
export const PHASE_LABELS: Record<string, MessageKey> = {
  preparing: "launch.phasePreparing",
  jvmLaunching: "launch.phaseJvm",
  mixinLoading: "launch.phaseMixin",
  modsLoading: "launch.phaseMods",
  gameWindowOpened: "launch.phaseWindow",
  inGame: "launch.phaseInGame",
  exiting: "launch.phaseExiting",
  unknown: "launch.phaseUnknown",
};

/** 阶段名 → 当前语言文案；未知阶段原样显示（不隐藏信息）。 */
export function phaseLabel(phase: string): string {
  const key = PHASE_LABELS[phase];
  return key ? t(key) : phase;
}

/** 阶段步进器用的固定顺序。 */
export const PHASE_ORDER = [
  "preparing",
  "jvmLaunching",
  "mixinLoading",
  "modsLoading",
  "gameWindowOpened",
  "inGame",
] as const;

export function LaunchProvider({ children }: { children: ReactNode }) {
  const [sessions, setSessions] = useState<ReadonlyMap<string, LaunchSession>>(
    new Map<string, LaunchSession>(),
  );
  const lineCounter = useRef(0);
  const { refreshRunning, reloadInstances } = useStore();

  const patchSession = useCallback(
    (instanceId: string, patch: (session: LaunchSession) => LaunchSession) => {
      setSessions((current) => {
        const session = current.get(instanceId);
        if (!session) return current;
        const next = new Map(current);
        next.set(instanceId, patch(session));
        return next;
      });
    },
    [],
  );

  const handleEvent = useCallback(
    (instanceId: string, event: LaunchEvent) => {
      switch (event.kind) {
        case "log": {
          const id = (lineCounter.current += 1);
          patchSession(instanceId, (session) => {
            const lines = [
              ...session.lines,
              {
                id,
                text: event.text ?? "",
                level: event.level ?? "info",
                timestampMs: event.timestampMs,
              },
            ];
            return {
              ...session,
              lines: lines.length > MAX_LOG_LINES ? lines.slice(-MAX_LOG_LINES) : lines,
            };
          });
          break;
        }
        case "state":
          patchSession(instanceId, (session) => ({
            ...session,
            phase: event.phase ?? session.phase,
            phaseMessage: event.message ?? session.phaseMessage,
            pid: event.pid ?? session.pid,
          }));
          break;
        case "exited":
          patchSession(instanceId, (session) => ({
            ...session,
            running: false,
            phase: "exiting",
            exitCode: event.exitCode ?? 0,
            crashed: event.crashed ?? false,
            exitedAtMs: Date.now(),
            crashReportPath: event.crashReportPath ?? session.crashReportPath,
            lastLogPath: event.lastLogPath ?? session.lastLogPath,
            reachedGameplay: event.reachedGameplay ?? session.reachedGameplay,
            launchFailed: event.launchFailed ?? session.launchFailed,
            failurePhase: event.failurePhase ?? session.failurePhase,
          }));
          void refreshRunning();
          void reloadInstances();
          break;
        case "crashHint":
          patchSession(instanceId, (session) => ({
            ...session,
            crashed: true,
            crashRuleId: event.primaryRuleId ?? session.crashRuleId,
            crashReportPath: event.crashReportPath ?? session.crashReportPath,
            analysis: event.analysis ?? session.analysis,
          }));
          break;
        case "error":
          patchSession(instanceId, (session) => ({
            ...session,
            running: false,
            error: event.message ?? t("launch.launchFailed"),
          }));
          break;
        default:
          break;
      }
    },
    [patchSession, refreshRunning, reloadInstances],
  );

  const start = useCallback(
    async (instanceId: string) => {
      if (sessions.get(instanceId)?.running) return;
      setSessions((current) => {
        const next = new Map(current);
        next.set(instanceId, {
          instanceId,
          taskId: "",
          phase: "preparing",
          phaseMessage: t("launch.preparingLaunchEnvironment"),
          pid: null,
          startedAtMs: Date.now(),
          lines: [],
          running: true,
          exitCode: null,
          crashed: false,
          crashRuleId: null,
          error: null,
          exitedAtMs: null,
          crashReportPath: null,
          lastLogPath: null,
          analysis: null,
          reachedGameplay: false,
          launchFailed: false,
          failurePhase: "",
          stopRequested: false,
          exitReportShown: false,
        });
        return next;
      });
      try {
        const taskId = await launchGame(instanceId, (event) => handleEvent(instanceId, event));
        patchSession(instanceId, (session) => ({ ...session, taskId }));
        void refreshRunning();
      } catch (error) {
        patchSession(instanceId, (session) => ({
          ...session,
          running: false,
          error: String(error),
        }));
      }
    },
    [sessions, handleEvent, patchSession, refreshRunning],
  );

  const stop = useCallback(
    async (instanceId: string, force = false) => {
      // 先记下"是用户要求停的"：主动停止后的非零退出不该被当成崩溃弹窗
      patchSession(instanceId, (session) => ({ ...session, stopRequested: true }));
      try {
        await stopGame(instanceId, force);
        void refreshRunning();
      } catch {
        // 停止失败留给轮询状态纠正
      }
    },
    [patchSession, refreshRunning],
  );

  const attach = useCallback(
    async (instanceId: string) => {
      // 重连控制台：补发历史日志，之后实时续传
      await attachConsole(instanceId, (event) => handleEvent(instanceId, event)).catch(() => {});
    },
    [handleEvent],
  );

  const clearLines = useCallback(
    (instanceId: string) => {
      patchSession(instanceId, (session) => ({ ...session, lines: [] }));
    },
    [patchSession],
  );

  /** 标记「意外退出」弹窗已经为该会话弹出过（同一个会话不重复骚扰）。 */
  const markExitReportShown = useCallback(
    (instanceId: string) => {
      patchSession(instanceId, (session) => ({ ...session, exitReportShown: true }));
    },
    [patchSession],
  );

  const activeSession = useMemo(() => {
    let latest: LaunchSession | null = null;
    for (const session of sessions.values()) {
      if (!latest || session.startedAtMs > latest.startedAtMs) latest = session;
    }
    return latest;
  }, [sessions]);

  const value = useMemo<LaunchValue>(
    () => ({ sessions, activeSession, start, stop, attach, clearLines, markExitReportShown }),
    [sessions, activeSession, start, stop, attach, clearLines, markExitReportShown],
  );

  return <LaunchContext.Provider value={value}>{children}</LaunchContext.Provider>;
}

export function useLaunch(): LaunchValue {
  const value = useContext(LaunchContext);
  if (!value) throw new Error("useLaunch 必须在 LaunchProvider 内使用");
  return value;
}
