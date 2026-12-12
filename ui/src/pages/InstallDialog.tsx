import { useEffect, useState } from "react";
import { cancelTask, formatBytes, formatEta, formatSpeed, type InstallEvent } from "../api";
import { Icon } from "../icons";
import { useDialog } from "../ui";
import { t, type MessageKey } from "../i18n";
import { CopyDiagnosticsButton, CoreErrorMessage } from "../i18n/errors";

// ---------------------------------------------------------------------------
//  安装任务运行器：任何「流式安装」都在这个进度对话框里跑
//  （原版 / 加载器 / 模组 —— Core 三条安装流共用同一个 InstallProgress 信封）
// ---------------------------------------------------------------------------

export interface InstallRunOptions {
  title: string;
  /** 发起安装，返回 task id；onEvent 收进度帧 */
  run: (onEvent: (event: InstallEvent) => void) => Promise<string>;
  /** 成功回调（收到 summary 且 success） */
  onSuccess?: (summary: NonNullable<InstallEvent["summary"]>) => void;
  /** 无论成败，收尾回调（用于刷新列表） */
  onSettled?: () => void;
}

export function useInstallRunner() {
  const { showDialog } = useDialog();

  return (options: InstallRunOptions) => {
    let taskId = "";
    let finished = false;
    let listener: ((events: readonly InstallEvent[]) => void) | null = null;
    const events: InstallEvent[] = [];

    const push = (event: InstallEvent) => {
      events.push(event);
      // 必须传新引用：listener 是 React setState，传同一个数组引用会被 Object.is 判等而
      // bail out，进度条就会永远停在第一帧（用户报告的"进度条根本不动"）。
      // 只保留最近 400 条，避免长时间安装时数组无限增长。
      if (events.length > 400) events.splice(0, events.length - 400);
      listener?.([...events]);
      if (event.kind === "summary") {
        finished = true;
        if (event.summary?.success) options.onSuccess?.(event.summary);
      }
      if (event.kind === "error") finished = true;
    };

    const close = showDialog({
      title: options.title,
      dismissable: false,
      width: 520,
      children: (
        <InstallProgressBody
          subscribe={(callback) => {
            listener = callback;
            return () => {
              listener = null;
            };
          }}
        />
      ),
      actions: [
        {
          label: t("install.cancel"),
          variant: "text",
          onClick: () => {
            if (taskId && !finished) void cancelTask(taskId, true);
          },
        },
      ],
    });

    void (async () => {
      try {
        taskId = await options.run(push);
      } catch (error) {
        push({
          taskId: "",
          sequence: -1,
          timestampMs: 0,
          stage: "failed",
          stageProgress: 0,
          overallProgress: 0,
          message: null,
          kind: "error",
          transfer: null,
          logLevel: null,
          logText: null,
          summary: null,
          errorCode: null,
          errorMessage: String(error),
          retryable: null,
        });
      } finally {
        options.onSettled?.();
      }
    })();

    return close;
  };
}

/** 安装阶段 → 文案 key（模块级常量存 key，渲染期用 stageLabel 取当前语言）。 */
const STAGE_LABELS: Record<string, MessageKey> = {
  resolving: "install.stageResolving",
  resolvingDependencies: "install.stageResolvingDependencies",
  downloading: "install.stageDownloading",
  verifying: "install.stageVerifyingSha1",
  extractingNatives: "install.stageExtracting",
  runningInstaller: "install.stageInstaller",
  patching: "install.stagePatching",
  finalizing: "install.stageFinalizing",
  completed: "install.stageCompleted",
  failed: "install.stageFailed",
  cancelled: "install.stageCancelled",
};

function stageLabel(stage: string): string {
  const key = STAGE_LABELS[stage];
  return key ? t(key) : t("install.stagePreparing");
}

function InstallProgressBody({
  subscribe,
}: {
  subscribe: (callback: (events: readonly InstallEvent[]) => void) => () => void;
}) {
  const [events, setEvents] = useState<readonly InstallEvent[]>([]);

  useEffect(() => {
    const unsubscribe = subscribe(setEvents);
    return unsubscribe;
  }, [subscribe]);

  const last = events[events.length - 1];
  const summary = [...events].reverse().find((event) => event.summary)?.summary ?? null;
  const error = [...events].reverse().find((event) => event.kind === "error") ?? null;
  const transfer = [...events].reverse().find((event) => event.transfer)?.transfer ?? null;
  // 进度取"已见过的最大 overallProgress"：日志/心跳帧的 overallProgress 可能是 0，
  // 取最后一条会把百分比打回 0（进度条回跳）。
  const progress = Math.min(
    100,
    Math.round(events.reduce((max, event) => Math.max(max, event.overallProgress ?? 0), 0) * 100),
  );

  return (
    <div className="install-progress">
      {error ? (
        <div className="banner banner-error">
          <Icon name="error" size={17} />
          <span>
            {t("install.installFailed")}
            <CoreErrorMessage
              code={error.errorCode}
              message={error.errorMessage}
              fallback={t("install.unknownError")}
            />
            <CopyDiagnosticsButton code={error.errorCode} message={error.errorMessage} />
          </span>
        </div>
      ) : summary ? (
        summary.success ? (
          <div className="banner banner-success">
            <Icon name="check" size={17} />
            <span>
              {t("install.installedS", { value: formatBytes(summary.totalDownloadedBytes), value2: " ", value3: (summary.elapsedMs / 1000).toFixed(1) })}
              {summary.warnings.length > 0 && t("install.warnings", { length: summary.warnings.length })}
            </span>
          </div>
        ) : (
          <div className="banner banner-error">
            <Icon name="error" size={17} />
            <span>{t("install.installIncompleteThePartialDownload")}</span>
          </div>
        )
      ) : (
        <>
          <div className="install-stage">
            {stageLabel(last?.stage ?? "")}
            {last?.message ? ` · ${last.message}` : ""}
          </div>
          <div className="progress big">
            <div className="progress-fill" style={{ width: `${progress}%` }} />
          </div>
          <div className="install-meta">
            <span className="tabular">{progress}%</span>
            {transfer && (
              <span className="tabular">
                {t("install.filesLeft", { filesCompleted: transfer.filesCompleted, filesTotal: transfer.filesTotal, value: " ", value2: formatBytes(transfer.bytesReceived), value3: formatBytes(transfer.bytesTotal), value4: " ", value5: formatSpeed(transfer.bytesPerSecond), value6: formatEta(transfer.etaSeconds) })}
              </span>
            )}
          </div>
          {transfer && (
            <div className="install-file mono" title={transfer.currentFileUrl}>
              {transfer.currentFile}
            </div>
          )}
        </>
      )}
    </div>
  );
}
