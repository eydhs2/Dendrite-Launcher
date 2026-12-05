// ---------------------------------------------------------------------------
//  本地偏好（不属于 Core 配置，只影响界面行为）
//
//  为什么不用 config.json：这些是"这台机器上这个人的习惯"，
//  不该跟着游戏目录/配置目录一起被拷来拷去，也不值得为它加一个 RPC + proto 字段。
//  localStorage 在 Tauri 里同样是持久的（WebView 数据目录在配置目录下）。
// ---------------------------------------------------------------------------

import { useEffect, useState } from "react";

const EXIT_REPORT_KEY = "dendrite.exitReport.v1";

/** 游戏意外退出时的提醒偏好。 */
export interface ExitReportPrefs {
  /** 游戏异常退出后自动弹排查面板（默认开） */
  autoOpen: boolean;
}

const DEFAULT_EXIT_PREFS: ExitReportPrefs = { autoOpen: true };

export function readExitReportPrefs(): ExitReportPrefs {
  try {
    const raw = localStorage.getItem(EXIT_REPORT_KEY);
    if (!raw) return DEFAULT_EXIT_PREFS;
    const parsed = JSON.parse(raw) as Partial<ExitReportPrefs>;
    return { autoOpen: parsed.autoOpen !== false };
  } catch {
    return DEFAULT_EXIT_PREFS;
  }
}

export function writeExitReportPrefs(prefs: ExitReportPrefs): void {
  try {
    localStorage.setItem(EXIT_REPORT_KEY, JSON.stringify(prefs));
  } catch {
    // 存不了就只在本次会话生效，不弹错误：这只是个偏好
  }
  window.dispatchEvent(new CustomEvent("dendrite:exitReportPrefs", { detail: prefs }));
}

/**
 * 读写「意外退出提醒」偏好。
 *
 * 弹窗自己改这个值时，设置页也要跟着变，所以走一次 window 事件通知，
 * 避免两处各存一份 state 互相不同步。
 */
export function useExitReportPrefs(): [ExitReportPrefs, (prefs: ExitReportPrefs) => void] {
  const [prefs, setPrefs] = useState<ExitReportPrefs>(readExitReportPrefs);

  useEffect(() => {
    const handler = (event: Event) => {
      const detail = (event as CustomEvent<ExitReportPrefs>).detail;
      if (detail) setPrefs({ autoOpen: detail.autoOpen !== false });
    };
    window.addEventListener("dendrite:exitReportPrefs", handler);
    return () => window.removeEventListener("dendrite:exitReportPrefs", handler);
  }, []);

  return [prefs, writeExitReportPrefs];
}
