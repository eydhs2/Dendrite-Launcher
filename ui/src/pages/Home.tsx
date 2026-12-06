import { useEffect, useMemo, useRef, useState } from "react";
import {
  formatPlayTime,
  formatRelativeTime,
  getJavaEnv,
  loaderLabel,
  type Instance,
  type JavaEnv,
} from "../api";
import { Icon } from "../icons";
import { navigate, type InstanceFocus } from "../nav";
import {
  PHASE_ORDER,
  phaseLabel,
  useLaunch,
  type LaunchSession,
  type LogLine,
} from "../state/launch";
import { useStore } from "../state/store";
import { Badge, Button, IconButton, useSnackbar } from "../ui";
import {
  Card,
  EmptyState,
  InstanceMark,
  LoadingState,
  PageShell,
  SectionHeader,
  instanceIsMissing,
} from "../design";
import { formatDateTime, t } from "../i18n";

/**
 * 主页（Operate 语法：仪器读数 + 唯一主操作，不是内容平台的 hero）。
 *
 * 一屏回答三件事：
 *   1. 当前实例是谁、版本 / 加载器 / Java 是什么（等宽读数）；
 *   2. 可不可以启动（唯一的主操作），失败了在哪看原因（提示条 + 控制台）；
 *   3. 最近玩过哪些实例（40 高列表行：点击切换；行内直接给启动 / 日志 / 设置）。
 *
 * 没有问候语、没有 eyebrow、没有等大快捷卡、没有渐变发光 CTA —— 那些属于
 * 消费产品首页，不属于一台启动器。规格见 /DESIGN.md 与 docs/design/WORLD-BRIEF.md。
 */
export default function Home({
  focus = null,
  onFocusConsumed,
}: {
  /** 跨页意图：从实例页「日志」或其它页面跳回来后要打开哪个实例的什么 */
  focus?: InstanceFocus | null;
  onFocusConsumed?: () => void;
}) {
  const {
    instances,
    instancesLoading,
    selectedInstance,
    selectInstance,
    reloadInstances,
    coreError,
    reconnect,
  } = useStore();
  const { sessions, start, stop } = useLaunch();
  const notify = useSnackbar();
  const [consoleOpen, setConsoleOpen] = useState(false);

  const session = selectedInstance ? sessions.get(selectedInstance.instanceId) ?? null : null;

  // 有游戏在跑时自动展开控制台：启动器在游戏旁边挂着时，日志就是主界面。
  useEffect(() => {
    if (session?.running) setConsoleOpen(true);
  }, [session?.running]);

  /**
   * 消费跨页意图：其它页面点「日志 / 启动」时先 navigate 到主页，再把
   * 「哪个实例、要做什么」带过来。放在这里消费一次，避免下次进主页又触发。
   */
  useEffect(() => {
    if (!focus) return;
    selectInstance(focus.instanceId);
    if (focus.kind === "console") {
      setConsoleOpen(true);
    } else if (focus.kind === "launch") {
      setConsoleOpen(true);
      void start(focus.instanceId).catch(() => {});
    }
    onFocusConsumed?.();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [focus?.instanceId, focus?.kind]);

  // 其它页面要「打开某实例控制台 / 启动某实例」（意外退出弹窗、崩溃诊断的修复动作）。
  useEffect(() => {
    const onOpenConsole = (event: Event) => {
      const instanceId = (event as CustomEvent<string>).detail;
      if (!instanceId) return;
      selectInstance(instanceId);
      setConsoleOpen(true);
    };
    const onLaunch = (event: Event) => {
      const instanceId = (event as CustomEvent<string>).detail;
      if (!instanceId) return;
      selectInstance(instanceId);
      setConsoleOpen(true);
      void start(instanceId).catch(() => {});
    };
    window.addEventListener("dendrite:openConsole", onOpenConsole);
    window.addEventListener("dendrite:launchInstance", onLaunch);
    return () => {
      window.removeEventListener("dendrite:openConsole", onOpenConsole);
      window.removeEventListener("dendrite:launchInstance", onLaunch);
    };
  }, [selectInstance, start]);

  const recent = useMemo(
    () => [...instances].sort((a, b) => b.lastPlayedAtMs - a.lastPlayedAtMs).slice(0, 6),
    [instances],
  );

  const noInstances = !instancesLoading && instances.length === 0;

  return (
    <PageShell
      title={t("home.home")}
      subtitle={t("home.currentInstanceRecentActivityAnd")}
      actions={
        <>
          <Button
            variant="text"
            icon="terminal"
            disabled={!selectedInstance}
            onClick={() => setConsoleOpen((open) => !open)}
          >
            {consoleOpen ? t("home.hideLog") : t("home.gameLog")}
          </Button>
          <IconButton
            icon="refresh"
            label={t("home.refreshInstanceList")}
            onClick={() => void reloadInstances()}
          />
        </>
      }
    >
      {coreError && (
        <div className="banner banner-error home-core-banner" role="alert">
          <Icon name="warning" size={16} />
          <span className="grow">
            {t("home.coreDisconnectedInstancesAndLaunch")}
            <span className="home-banner-hint">{t("home.thisPageRefreshesAutomaticallyWhen")}</span>
          </span>
          <Button variant="text" icon="refresh" onClick={() => void reconnect()}>
            {t("home.reconnect")}
          </Button>
        </div>
      )}

      {instancesLoading ? (
        <LoadingState label={t("home.loadingInstances")} rows={3} />
      ) : noInstances ? (
        <EmptyState
          title={t("home.noInstancesToLaunchYet")}
          description={t("home.installAGameVersionFirst")}
          action={
            <Button variant="filled" icon="download" onClick={() => navigate("download")}>
              {t("home.installYourFirstVersion")}
            </Button>
          }
          secondaryAction={
            <Button variant="outlined" icon="plus" onClick={() => navigate("instances")}>
              {t("home.newInstance")}
            </Button>
          }
        />
      ) : !selectedInstance ? (
        <LoadingState label={t("home.selectingInstance")} rows={2} />
      ) : (
        <>
          <div className="home-launch-block">
            <LaunchZone
              instance={selectedInstance}
              instances={instances}
              session={session}
              consoleOpen={consoleOpen}
              onOpenConsole={() => setConsoleOpen(true)}
              onSwitch={(instanceId) => selectInstance(instanceId)}
            />
            <LaunchBanners session={session} onOpenConsole={() => setConsoleOpen(true)} />
            <QuickActions />
          </div>

          {consoleOpen && (
            <GameConsole
              instanceId={selectedInstance.instanceId}
              onClose={() => setConsoleOpen(false)}
            />
          )}

          <RecentInstances
            instances={recent}
            selectedId={selectedInstance.instanceId}
            onSelect={selectInstance}
            onLaunch={(instance) => {
              selectInstance(instance.instanceId);
              setConsoleOpen(true);
              void start(instance.instanceId).catch(() =>
                notify(t("home.launchFailedSeeTheGame"), "error"),
              );
            }}
            onOpenConsole={(instance) => {
              selectInstance(instance.instanceId);
              setConsoleOpen(true);
            }}
            onStop={(instance) => void stop(instance.instanceId)}
            onOpenSettings={(instance) =>
              navigate({
                page: "instances",
                instanceId: instance.instanceId,
                focus: "detail",
              })
            }
          />
        </>
      )}
    </PageShell>
  );
}

// ---------------------------------------------------------------------------
//  启动区：当前实例读数 + 唯一主操作
// ---------------------------------------------------------------------------

function LaunchZone({
  instance,
  instances,
  session,
  consoleOpen,
  onOpenConsole,
  onSwitch,
}: {
  instance: Instance;
  instances: Instance[];
  session: LaunchSession | null;
  consoleOpen: boolean;
  onOpenConsole: () => void;
  onSwitch: (instanceId: string) => void;
}) {
  const { start, stop } = useLaunch();
  const notify = useSnackbar();
  const java = useJavaRuntime(instance);
  const [switchOpen, setSwitchOpen] = useState(false);
  const [launchMenuOpen, setLaunchMenuOpen] = useState(false);
  const switchRef = useRef<HTMLDivElement | null>(null);
  const launchRef = useRef<HTMLSpanElement | null>(null);

  // 两个浮层（实例切换 / 启动菜单）共用一个「点外面或 Esc 关闭」监听
  useEffect(() => {
    if (!switchOpen && !launchMenuOpen) return;
    const onPointerDown = (event: MouseEvent) => {
      const target = event.target;
      if (!(target instanceof Node)) return;
      if (switchOpen && switchRef.current && !switchRef.current.contains(target)) {
        setSwitchOpen(false);
      }
      if (launchMenuOpen && launchRef.current && !launchRef.current.contains(target)) {
        setLaunchMenuOpen(false);
      }
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        setSwitchOpen(false);
        setLaunchMenuOpen(false);
      }
    };
    document.addEventListener("mousedown", onPointerDown);
    document.addEventListener("keydown", onKeyDown);
    return () => {
      document.removeEventListener("mousedown", onPointerDown);
      document.removeEventListener("keydown", onKeyDown);
    };
  }, [switchOpen, launchMenuOpen]);

  const running = session?.running ?? instance.isRunning;
  const status: "running" | "missing" | "stopped" = running
    ? "running"
    : instance.versionInstalled === false || instance.availability === "missing"
      ? "missing"
      : "stopped";

  const loaderText =
    instance.loader === "vanilla"
      ? t("home.vanilla")
      : `${loaderLabel(instance.loader)}${instance.loaderVersion ? ` ${instance.loaderVersion}` : ""}`;

  const javaReadout = describeJava(instance, java);

  /** 启动（打开日志面板：启动器在游戏旁边挂着时，日志就是主界面）。 */
  const launch = () => {
    setLaunchMenuOpen(false);
    if (status === "missing") {
      notify(t("home.launchBlockedMissing"), "error");
      return;
    }
    onOpenConsole();
    void start(instance.instanceId).catch(() => notify(t("home.launchFailedSeeTheGame"), "error"));
  };

  /** 快速启动：不主动展开日志面板，直接拉起游戏。 */
  const quickLaunch = () => {
    setLaunchMenuOpen(false);
    if (status === "missing") {
      notify(t("home.launchBlockedMissing"), "error");
      return;
    }
    void start(instance.instanceId).catch(() => notify(t("home.launchFailedSeeTheGame"), "error"));
  };

  return (
    <Card as="section" className="home-launch">
      <div className="home-launch-head">
        <InstanceMark instance={instance} size={64} />

        <div className="home-launch-id">
          <div className="home-switch" ref={switchRef}>
            <button
              type="button"
              className="home-inst-pick home-switch-trigger"
              aria-haspopup="menu"
              aria-expanded={switchOpen}
              title={t("home.switchInstanceHint")}
              onClick={() => setSwitchOpen((open) => !open)}
            >
              <span className="home-instance-name" title={instance.name}>
                {instance.name}
              </span>
              <Icon name="chevronDown" size={16} />
            </button>

            {switchOpen && (
              <div className="home-switch-menu" role="menu" aria-label={t("home.switchInstance")}>
                {instances.length <= 1 ? (
                  <div className="home-switch-empty">{t("home.noOtherInstances")}</div>
                ) : (
                  instances.map((item) => {
                    const current = item.instanceId === instance.instanceId;
                    return (
                      <button
                        key={item.instanceId}
                        type="button"
                        role="menuitem"
                        className={`home-switch-item${current ? " is-current" : ""}`}
                        aria-label={t("home.switchToInstance", { name: item.name })}
                        onClick={() => {
                          setSwitchOpen(false);
                          if (!current) onSwitch(item.instanceId);
                        }}
                      >
                        <InstanceMark instance={item} size={20} />
                        <span className="home-switch-name">{item.name}</span>
                        <span className="home-switch-meta tabular">
                          {item.gameVersion}
                          {item.loader !== "vanilla" ? ` · ${loaderLabel(item.loader)}` : ""}
                        </span>
                        {current && <Icon name="check" size={14} />}
                      </button>
                    );
                  })
                )}
              </div>
            )}
          </div>

          <div className="home-instance-sub">
            <span className="tabular">{instance.gameVersion}</span>
            <span className="home-sub-sep" aria-hidden="true" />
            <span>{loaderText}</span>
            <span className="home-sub-sep" aria-hidden="true" />
            <span className="tabular">{t("home.mbRam", { maxMemoryMb: instance.maxMemoryMb })}</span>
            {instance.modCount > 0 && (
              <>
                <span className="home-sub-sep" aria-hidden="true" />
                <span className="tabular">{t("home.mods", { modCount: instance.modCount })}</span>
              </>
            )}
            <span className="home-sub-sep" aria-hidden="true" />
            <span>{instance.isolated ? t("home.isolated") : t("home.sharedDir")}</span>
            <span className="home-sub-sep" aria-hidden="true" />
            <span className="tabular">
              {instance.lastPlayedAtMs > 0
                ? formatRelativeTime(instance.lastPlayedAtMs)
                : t("home.neverPlayed")}
            </span>
          </div>
        </div>

        <span className={`home-status home-status-${status}`}>
          <span className="home-status-dot" aria-hidden="true" />
          {status === "running"
            ? t("home.running")
            : status === "missing"
              ? t("home.versionMissing")
              : t("home.stopped")}
        </span>

        <div className="home-launch-actions">
          {running ? (
            <Button
              variant="danger"
              className="launch-btn is-large"
              icon="stop"
              onClick={() => void stop(instance.instanceId)}
            >
              {t("home.stopGame")}
            </Button>
          ) : (
            <span className="home-launch-wrap" ref={launchRef}>
              <Button
                variant="filled"
                className="launch-btn is-large"
                icon="play"
                onClick={launch}
                onContextMenu={(event) => {
                  // 右键 = 启动/快速启动菜单（HMCL 习惯：主操作只有一个，变体收进右键）
                  event.preventDefault();
                  setLaunchMenuOpen((open) => !open);
                }}
              >
                {t("home.launchGame")}
              </Button>
              {launchMenuOpen && (
                <div className="home-launch-menu" role="menu" aria-label={t("home.launchMenu")}>
                  <button type="button" role="menuitem" className="inst-menu-item" onClick={launch}>
                    <Icon name="play" size={16} />
                    {t("home.launchNow")}
                  </button>
                  <button
                    type="button"
                    role="menuitem"
                    className="inst-menu-item"
                    title={t("home.quickLaunchHint")}
                    onClick={quickLaunch}
                  >
                    <Icon name="zap" size={16} />
                    {t("home.quickLaunch")}
                  </button>
                </div>
              )}
            </span>
          )}
          <IconButton
            icon="terminal"
            label={consoleOpen ? t("home.hideGameLog") : t("home.openGameLog")}
            active={consoleOpen}
            onClick={onOpenConsole}
          />
        </div>
      </div>

      <dl className="home-specs">
        <div className="home-spec">
          <dt>{t("home.version")}</dt>
          <dd className="tabular" title={instance.gameVersion}>
            {instance.gameVersion}
          </dd>
        </div>
        <div className="home-spec">
          <dt>{t("home.loader")}</dt>
          <dd title={loaderText}>{loaderText}</dd>
        </div>
        <div className="home-spec">
          <dt>{t("home.javaRuntime")}</dt>
          <dd
            className={`tabular${javaReadout.tone ? ` is-${javaReadout.tone}` : ""}`}
            title={javaReadout.title}
          >
            {javaReadout.value}
          </dd>
        </div>
        <div className="home-spec">
          <dt>{t("home.lastPlayed")}</dt>
          <dd
            className={`tabular${instance.lastPlayedAtMs <= 0 ? " is-muted" : ""}`}
            title={
              instance.lastPlayedAtMs > 0
                ? formatDateTime(instance.lastPlayedAtMs)
                : t("home.neverPlayed")
            }
          >
            {formatRelativeTime(instance.lastPlayedAtMs)}
          </dd>
        </div>
        <div className="home-spec">
          <dt>{t("home.totalPlaytime")}</dt>
          <dd className={`tabular${instance.totalPlayTimeMs <= 0 ? " is-muted" : ""}`}>
            {formatPlayTime(instance.totalPlayTimeMs)}
          </dd>
        </div>
      </dl>

      {session?.running && <PhaseStepper session={session} />}
    </Card>
  );
}

interface JavaReadout {
  value: string;
  title?: string;
  tone?: "warning" | "muted";
}

interface JavaState {
  status: "loading" | "ready" | "error";
  env: JavaEnv | null;
}

/**
 * 当前实例实际会用哪个 Java。
 *
 * 数据源与「设置 → Java」相同（Core 扫描结果）；实例指定了路径就以实例为准。
 * 拿不到扫描结果时如实说「未知」，不假装自动选择一定成功。
 */
function useJavaRuntime(instance: Instance): JavaState {
  const [state, setState] = useState<JavaState>({ status: "loading", env: null });

  useEffect(() => {
    let alive = true;
    setState({ status: "loading", env: null });
    void getJavaEnv(instance.gameVersion, false)
      .then((env) => {
        if (alive) setState({ status: "ready", env });
      })
      .catch(() => {
        if (alive) setState({ status: "error", env: null });
      });
    return () => {
      alive = false;
    };
  }, [instance.instanceId, instance.gameVersion]);

  return state;
}

function describeJava(instance: Instance, state: JavaState): JavaReadout {
  const runtimes = state.env?.runtimes ?? [];

  if (instance.javaPath) {
    const pinned = runtimes.find((runtime) => runtime.path === instance.javaPath);
    return pinned
      ? {
          value: `Java ${pinned.majorVersion}`,
          title: `${pinned.vendor} · ${pinned.versionString}\n${pinned.path}`,
        }
      : { value: t("home.setPerInstance"), title: instance.javaPath, tone: "muted" };
  }

  if (state.status === "loading") return { value: t("home.scanning"), tone: "muted" };
  if (state.status === "error") {
    return { value: t("home.unknown"), title: t("home.javaRuntimeScanFailedRetry"), tone: "warning" };
  }

  const recommended =
    state.env && state.env.recommendedIndex >= 0
      ? state.env.runtimes[state.env.recommendedIndex]
      : undefined;

  if (!recommended) {
    return { value: t("home.notFound"), title: t("home.noJavaAvailableForThis"), tone: "warning" };
  }

  return {
    value: `Java ${recommended.majorVersion}`,
    title: t("home.autoSelected", { vendor: recommended.vendor, versionString: recommended.versionString, path: recommended.path }),
  };
}

// ---------------------------------------------------------------------------
//  启动失败 / 崩溃提示条（.home-crash-banner 语义保留：启动失败 ≠ 崩溃）
// ---------------------------------------------------------------------------

function LaunchBanners({
  session,
  onOpenConsole,
}: {
  session: LaunchSession | null;
  onOpenConsole: () => void;
}) {
  if (!session) return null;
  const failurePhaseLabel = session.failurePhase
    ? phaseLabel(session.failurePhase)
    : t("home.launchPhase");

  return (
    <div className="home-banners">
      {session.launchFailed && (
        <div className="banner banner-warning home-crash-banner" role="status">
          <Icon name="warning" size={16} />
          <span className="grow">
            {t("home.launchFailedAtExitCode", { phaseLabel: failurePhaseLabel })} <code className="tabular">{session.exitCode ?? "—"}</code>
          </span>
          <div className="home-banner-actions">
            <Button variant="text" icon="terminal" onClick={onOpenConsole}>
              {t("home.viewLog")}
            </Button>
            <Button
              variant="text"
              icon="coffee"
              onClick={() => navigate({ page: "settings", tab: "java" })}
            >
              {t("home.checkJava")}
            </Button>
          </div>
        </div>
      )}

      {session.crashed && session.crashRuleId && (
        <div className="banner banner-error home-crash-banner" role="status">
          <Icon name="error" size={16} />
          <span className="grow">
            {t("home.gameExitedUnexpectedlyCrashPattern")} <code>{session.crashRuleId}</code>
          </span>
          <div className="home-banner-actions">
            <Button
              variant="text"
              icon="bug"
              onClick={() => {
                sessionStorage.setItem(
                  "dendrite.crashPrefill",
                  session.lines.slice(-80).map((line) => line.text).join("\n"),
                );
                navigate("crash");
              }}
            >
              {t("home.diagnoseCrash")}
            </Button>
          </div>
        </div>
      )}
    </div>
  );
}

// ---------------------------------------------------------------------------
//  次级动作行（紧凑一行文本按钮，不做等大快捷卡）
// ---------------------------------------------------------------------------

function QuickActions() {
  const actions = [
    { icon: "grid" as const, label: t("home.instances"), run: () => navigate("instances") },
    { icon: "store" as const, label: t("home.download"), run: () => navigate("download") },
    {
      icon: "coffee" as const,
      label: t("home.javaRuntime"),
      run: () => navigate({ page: "settings", tab: "java" }),
    },
    { icon: "bug" as const, label: t("home.crashDiagnosis"), run: () => navigate("crash") },
  ];

  return (
    <nav className="home-actions" aria-label={t("home.quickActions")}>
      {actions.map((action) => (
        <Button key={action.label} variant="text" icon={action.icon} onClick={action.run}>
          {action.label}
        </Button>
      ))}
    </nav>
  );
}

// ---------------------------------------------------------------------------
//  阶段步进（仪器刻线：静态圆点，不做入场与循环动画）
// ---------------------------------------------------------------------------

function PhaseStepper({ session }: { session: LaunchSession }) {
  const current = (PHASE_ORDER as readonly string[]).indexOf(session.phase);

  return (
    <div className="phase-stepper" aria-label={t("home.launchPhase")}>
      {PHASE_ORDER.map((phase, index) => (
        <span
          key={phase}
          className={`phase-step${index < current ? " done" : ""}${index === current ? " active" : ""}`}
        >
          <span className="phase-dot" aria-hidden="true" />
          {phaseLabel(phase)}
        </span>
      ))}
    </div>
  );
}

// ---------------------------------------------------------------------------
//  最近实例（40 高列表行 + 行内动作：启动 / 日志 / 设置）
// ---------------------------------------------------------------------------

function RecentInstances({
  instances,
  selectedId,
  onSelect,
  onLaunch,
  onStop,
  onOpenConsole,
  onOpenSettings,
}: {
  instances: Instance[];
  selectedId: string;
  onSelect: (instanceId: string) => void;
  onLaunch: (instance: Instance) => void;
  onStop: (instance: Instance) => void;
  onOpenConsole: (instance: Instance) => void;
  onOpenSettings: (instance: Instance) => void;
}) {
  return (
    <section className="home-recent">
      <SectionHeader
        title={t("home.recentInstances")}
        count={instances.length}
        subtitle={t("home.clickARowToSwitch")}
        actions={
          <Button variant="text" trailingIcon="chevronRight" onClick={() => navigate("instances")}>
            {t("home.allInstances")}
          </Button>
        }
      />
      <div className="home-inst-list">
        {instances.map((instance) => {
          const current = instance.instanceId === selectedId;
          return (
            <div
              key={instance.instanceId}
              className={`home-inst-row${current ? " is-current" : ""}`}
              role="button"
              tabIndex={0}
              aria-current={current ? "true" : undefined}
              onClick={() => onSelect(instance.instanceId)}
              onKeyDown={(event) => {
                if (event.key === "Enter" || event.key === " ") {
                  event.preventDefault();
                  onSelect(instance.instanceId);
                }
              }}
            >
              <InstanceMark instance={instance} size={20} />
              <span className="home-inst-name" title={instance.name}>
                {instance.name}
              </span>
              <span className="home-inst-meta tabular">
                {instance.gameVersion}
                {instance.loader !== "vanilla" ? ` · ${loaderLabel(instance.loader)}` : ""}
              </span>
              <span className="home-inst-time tabular">
                {instance.isRunning ? t("home.running") : formatRelativeTime(instance.lastPlayedAtMs)}
              </span>
              {/* 固定槽位：非当前行也占位，否则行内动作会错位到「当前」列 */}
              <span className="home-inst-mark" aria-hidden={!current}>
                {current ? t("home.current") : ""}
              </span>
              <span className="home-inst-actions">
                {instance.isRunning ? (
                  <IconButton
                    icon="stop"
                    label={t("home.stop", { name: instance.name })}
                    size={16}
                    onClick={(event) => {
                      event.stopPropagation();
                      onStop(instance);
                    }}
                  />
                ) : (
                  <IconButton
                    icon="play"
                    label={
                      instanceIsMissing(instance)
                        ? t("home.launchBlockedMissing")
                        : t("home.launch", { name: instance.name })
                    }
                    size={16}
                    disabled={instanceIsMissing(instance)}
                    onClick={(event) => {
                      event.stopPropagation();
                      onLaunch(instance);
                    }}
                  />
                )}
                <IconButton
                  icon="terminal"
                  label={t("home.openLogFor", { name: instance.name })}
                  size={16}
                  onClick={(event) => {
                    event.stopPropagation();
                    onOpenConsole(instance);
                  }}
                />
                <IconButton
                  icon="pen"
                  label={t("home.instanceSettingsFor", { name: instance.name })}
                  size={16}
                  onClick={(event) => {
                    event.stopPropagation();
                    onOpenSettings(instance);
                  }}
                />
              </span>
            </div>
          );
        })}
      </div>
    </section>
  );
}

// ---------------------------------------------------------------------------
//  游戏控制台
// ---------------------------------------------------------------------------

const LEVEL_TONE: Record<string, string> = {
  info: "",
  warn: "warn",
  error: "error",
  debug: "debug",
  trace: "debug",
};

function GameConsole({ instanceId, onClose }: { instanceId: string; onClose: () => void }) {
  const { sessions, attach, clearLines } = useLaunch();
  const session = sessions.get(instanceId);
  const [filter, setFilter] = useState("all");
  const [autoScroll, setAutoScroll] = useState(true);
  const scrollRef = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    if (!session && instanceId) {
      // 实例还在运行但界面重开了：重连控制台，补发历史日志
      void attach(instanceId);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [instanceId]);

  useEffect(() => {
    if (autoScroll && scrollRef.current) {
      scrollRef.current.scrollTop = scrollRef.current.scrollHeight;
    }
  }, [session?.lines.length, autoScroll]);

  const lines: LogLine[] = (session?.lines ?? []).filter((line) => {
    if (filter === "all") return true;
    if (filter === "warn") return line.level === "warn" || line.level === "error";
    return line.level === filter;
  });

  const badge = session?.running
    ? { tone: "success", label: t("home.running") }
    : session && session.exitCode !== null
      ? session.crashed
        ? { tone: "error", label: t("home.crashedCode", { exitCode: session.exitCode }) }
        : session.launchFailed
          ? { tone: "warning", label: t("home.launchFailedCode", { exitCode: session.exitCode }) }
          : { tone: "default", label: t("home.exitedCode", { exitCode: session.exitCode }) }
      : null;

  return (
    <section className="console" aria-label={t("home.gameLog")}>
      <header className="console-head">
        <span className="console-title">
          <Icon name="terminal" size={16} />
          {t("home.gameLog")}
          {badge && <Badge tone={badge.tone}>{badge.label}</Badge>}
        </span>
        <div className="console-tools">
          <select
            className="console-filter"
            value={filter}
            onChange={(event) => setFilter(event.target.value)}
            aria-label={t("home.logLevel")}
          >
            <option value="all">{t("home.all")}</option>
            <option value="info">Info</option>
            <option value="warn">{t("home.warningsErrors")}</option>
            <option value="error">{t("home.errors")}</option>
            <option value="debug">{t("home.debug")}</option>
          </select>
          <IconButton
            icon="chevronDown"
            label={t("home.autoScroll")}
            active={autoScroll}
            onClick={() => setAutoScroll((value) => !value)}
          />
          <IconButton icon="trash" label={t("home.clearLog")} onClick={() => clearLines(instanceId)} />
          <IconButton icon="close" label={t("home.hideLog")} onClick={onClose} />
        </div>
      </header>
      <div className="console-body" ref={scrollRef}>
        {lines.length === 0 ? (
          <div className="console-empty">{t("home.noLogYetOutputAppears")}</div>
        ) : (
          lines.map((line) => (
            <div key={line.id} className={`console-line ${LEVEL_TONE[line.level] ?? ""}`}>
              {line.text}
            </div>
          ))
        )}
      </div>
    </section>
  );
}
