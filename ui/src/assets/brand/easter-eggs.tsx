import { useCallback, useEffect, useRef, type PointerEvent as ReactPointerEvent } from "react";
import { APP_VERSION } from "../../build-info";
import { t } from "../../i18n";
import { DendriteBranch, DendriteGrowth } from "./DendriteMotif";

/**
 * 彩蛋（REFINED-MATRIX §6.8，M7）
 * ---------------------------------------------------------------------------
 * 四个彩蛋 + 一个总开关（设置 → 外观 → 「彩蛋与幽默效果」，默认开）：
 *
 *   1. 连点标题栏 Logo 5 次        → <LogoEasterEggContent>（2s 枝杈生长 + 名字由来）
 *   2. 关于页长按版本号 3 秒        → <BuildEasterEggContent>（构建信息 + 品牌签名）
 *   3. 安装/下载进度到 100%        → 复用 M6a <DendriteSignal> 闪一次（600ms，
 *                                    在 App.tsx 里用 celebrate={彩蛋开关} 接线）
 *   4. 控制台首次出现 dendrite     → 品牌签名（**仅 debug 构建**，见 installConsoleSignature）
 *
 * 硬约束：
 *  · 全部「默认开、可关」：开关关掉后本文件的钩子/面板都不再出现；
 *  · 不阻塞主流程：面板只在触发时挂载，不参与首帧；没有常驻 rAF/计时器；
 *  · 面板是自定义内容 + 既有 Dialog 体系（不是 openOnboarding 的引导），
 *    视觉沿用设计系统（dialog-message / muted / mono / tabular）。
 */

/** 连点次数与「算作同一串点击」的最大间隔。 */
const LOGO_TAP_COUNT = 5;
const LOGO_TAP_RESET_MS = 1500;
/** 真实鼠标会先 pointerdown 再 click：click 在 pointerdown 后这段时间内视为同一次点击。 */
const POINTER_CLICK_DEDUPE_MS = 800;
/** 长按触发时长（§6.8：3 秒）。 */
export const BUILD_PRESS_MS = 3000;

// ---------------------------------------------------------------------------
//  钩子：连点 Logo / 长按版本号
// ---------------------------------------------------------------------------

/**
 * 连点标题栏 Logo 5 次触发。
 *
 * 为什么同时挂 pointerdown 与 click：标题栏是无边框窗口的拖拽区，
 * 真实 WebView 里 pointerdown 与 click 的送达顺序并不稳定；两条路都记一次，
 * 再用「pointerdown 之后的 click 不重复计数」去重，保证一次物理点击只算 1 次。
 * 键盘/自动化（`el.click()`）只走 click 一条路，同样成立。
 */
export function useLogoEasterEgg(enabled: boolean, onTrigger: () => void) {
  const taps = useRef(0);
  const lastTapAt = useRef(Number.NEGATIVE_INFINITY);
  const lastPointerDownAt = useRef(Number.NEGATIVE_INFINITY);

  const register = useCallback(() => {
    const now = performance.now();
    if (now - lastTapAt.current > LOGO_TAP_RESET_MS) taps.current = 0;
    lastTapAt.current = now;
    taps.current += 1;
    if (taps.current >= LOGO_TAP_COUNT) {
      taps.current = 0;
      onTrigger();
    }
  }, [onTrigger]);

  const onClick = useCallback(() => {
    if (!enabled) return;
    if (performance.now() - lastPointerDownAt.current < POINTER_CLICK_DEDUPE_MS) return;
    register();
  }, [enabled, register]);

  const onPointerDown = useCallback(() => {
    if (!enabled) return;
    lastPointerDownAt.current = performance.now();
    register();
  }, [enabled, register]);

  // 关掉开关时清空计数：关 → 开之后不会被关闭期间/之前的点击数立刻触发。
  useEffect(() => {
    if (!enabled) taps.current = 0;
  }, [enabled]);

  return { onClick, onPointerDown };
}

/**
 * 长按触发（关于页版本号 3 秒）。
 *
 * 用 pointer 事件而不是 mousedown：桌面鼠标、触控板、触屏共用一套。
 * 移出 / 抬起 / 取消都会终止计时，所以「按一下就走」不会误触。
 */
export function useLongPress(enabled: boolean, ms: number, onTrigger: () => void) {
  const timer = useRef<number | null>(null);

  const clear = useCallback(() => {
    if (timer.current !== null) {
      window.clearTimeout(timer.current);
      timer.current = null;
    }
  }, []);

  const onPointerDown = useCallback(
    (event: ReactPointerEvent) => {
      if (!enabled) return;
      if (event.pointerType === "mouse" && event.button !== 0) return;
      clear();
      timer.current = window.setTimeout(() => {
        timer.current = null;
        onTrigger();
      }, ms);
    },
    [clear, enabled, ms, onTrigger],
  );

  useEffect(() => clear, [clear]);

  return {
    onPointerDown,
    onPointerUp: clear,
    onPointerLeave: clear,
    onPointerCancel: clear,
  };
}

// ---------------------------------------------------------------------------
//  面板内容
// ---------------------------------------------------------------------------

/** 彩蛋一：连点 Logo 后的面板（2s 枝杈生长 + Dendrite 名字的由来）。 */
export function LogoEasterEggContent() {
  return (
    <div className="dialog-message" data-easter-egg="logo">
      <DendriteGrowth />
      <p style={{ margin: 0 }}>{t("easterEggs.logoOrigin")}</p>
      <p className="muted" style={{ margin: 0 }}>
        {t("easterEggs.logoSignature")}
      </p>
    </div>
  );
}

export interface BuildEasterEggContentProps {
  /** Core 版本（来自握手；未连接时为空） */
  coreVersion?: string;
  /** gRPC 协议版本（来自握手） */
  protocol?: string;
}

/** 彩蛋二：长按版本号 3 秒后的构建面板（构建信息 + 品牌签名）。 */
export function BuildEasterEggContent({ coreVersion, protocol }: BuildEasterEggContentProps) {
  const rows: readonly (readonly [string, string])[] = [
    [t("easterEggs.buildVersion"), `v${APP_VERSION}`],
    [
      t("easterEggs.buildMode"),
      import.meta.env.DEV ? t("easterEggs.buildModeDev") : t("easterEggs.buildModeProd"),
    ],
    [t("easterEggs.buildCore"), coreVersion || t("easterEggs.buildUnavailable")],
    [t("easterEggs.buildProtocol"), protocol || "—"],
  ];

  return (
    <div className="dialog-message" data-easter-egg="build">
      <DendriteBranch mode="connection" width={72} height={24} />
      <p style={{ margin: 0 }}>{t("easterEggs.buildIntro")}</p>
      <dl
        style={{
          display: "grid",
          gridTemplateColumns: "auto 1fr",
          gap: "var(--ds-space-1) var(--ds-space-4)",
          margin: 0,
        }}
      >
        {rows.map(([label, value]) => (
          <div key={label} style={{ display: "contents" }}>
            <dt className="muted" style={{ margin: 0 }}>
              {label}
            </dt>
            <dd className="mono tabular" style={{ margin: 0 }}>
              {value}
            </dd>
          </div>
        ))}
      </dl>
      <p style={{ margin: 0 }}>{t("easterEggs.buildSignature")}</p>
    </div>
  );
}

// ---------------------------------------------------------------------------
//  彩蛋四：控制台品牌签名（仅 debug 构建）
// ---------------------------------------------------------------------------

const CONSOLE_SIGNATURE_ARGS: [string, string, string] = [
  "%cDendrite Launcher%c · 树突会记住每一次连接 · a dendrite remembers every connection",
  "color:#63B33E;font-weight:600",
  "color:#8A949E",
];

const CONSOLE_METHODS = ["log", "info", "warn", "error", "debug"] as const;
type ConsoleMethod = (typeof CONSOLE_METHODS)[number];

/**
 * 控制台品牌签名（§6.8 彩蛋 4）。
 *
 * 「控制台首次出现 dendrite 关键字」→ 打印一行签名，之后不再重复。
 * **仅 debug 构建**：`import.meta.env.DEV` 在生产构建里是常量 false，
 * vite 会把整个函数体作为死代码消除；发布版控制台不会多一个字。
 * 实现是包装 console 方法：先原样调用原方法，不改变日志行为与 ui-check 的
 * console.error 收集；签名自身出现在日志里之前已置 signed，不会递归。
 *
 * 返回卸载函数（开发期热更新 / 开关变化时还原 console）。
 */
export function installConsoleSignature(enabled: boolean): () => void {
  if (!import.meta.env.DEV || !enabled) return () => {};
  if (typeof window === "undefined") return () => {};

  let signed = false;
  const restore: (() => void)[] = [];

  for (const method of CONSOLE_METHODS) {
    const original = console[method].bind(console) as (...data: unknown[]) => void;
    restore.push(() => {
      console[method] = original as Console[ConsoleMethod];
    });
    console[method] = ((...data: unknown[]) => {
      original(...data);
      if (signed) return;
      const text = data
        .map((value) =>
          typeof value === "string" ? value : value instanceof Error ? value.message : "",
        )
        .join(" ");
      if (!/dendrite/i.test(text)) return;
      signed = true;
      original(...CONSOLE_SIGNATURE_ARGS);
    }) as Console[ConsoleMethod];
  }

  return () => {
    for (const undo of restore) undo();
  };
}
