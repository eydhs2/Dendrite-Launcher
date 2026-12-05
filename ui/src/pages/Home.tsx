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
import { InstanceIcon } from "../InstanceIcon";
import { navigate } from "../nav";
import {
  PHASE_LABELS,
  PHASE_ORDER,
  useLaunch,
  type LaunchSession,
  type LogLine,
} from "../state/launch";
import { useStore } from "../state/store";
import { Badge, Button, IconButton, useSnackbar } from "../ui";
import { Card, EmptyState, LoadingState, PageShell, SectionHeader } from "../design";

/**
 * 主页（Operate 语法：仪器读数 + 唯一主操作，不是内容平台的 hero）。
 *
 * 一屏回答三件事：
 *   1. 当前实例是谁、版本 / 加载器 / Java 是什么（等宽读数）；
 *   2. 可不可以启动（唯一的主操作），失败了在哪看原因（提示条 + 控制台）；
 *   3. 最近玩过哪些实例（40 高列表行，点击切换）。
 *
 * 没有问候语、没有 eyebrow、没有等大快捷卡、没有渐变发光 CTA —— 那些属于
 * 消费产品首页，不属于一台启动器。规格见 /DESIGN.md 与 docs/design/WORLD-BRIEF.md。
 */
export default function Home() {
  const {
    instances,
    instancesLoading,
    selectedInstance,
    selectInstance,
    reloadInstances,
    coreError,
    reconnect,
  } = useStore();
  const { sessions, start } = useLaunch();
  const [consoleOpen, setConsoleOpen] = useState(false);

  const session = selectedInstance ? sessions.get(selectedInstance.instanceId) ?? null : null;

  // 有游戏在跑时自动展开控制台：启动器在游戏旁边挂着时，日志就是主界面。
  useEffect(() => {
    if (session?.running) setConsoleOpen(true);
  }, [session?.running]);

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
      title="主页"
      subtitle="当前实例、最近游玩与游戏日志。"
      actions={
        <>
          <Button
            variant="text"
            icon="terminal"
            disabled={!selectedInstance}
            onClick={() => setConsoleOpen((open) => !open)}
          >
            {consoleOpen ? "收起日志" : "游戏日志"}
          </Button>
          <IconButton
            icon="refresh"
            label="刷新实例列表"
            onClick={() => void reloadInstances()}
          />
        </>
      }
    >
      {coreError && (
        <div className="banner banner-error home-core-banner" role="alert">
          <Icon name="warning" size={16} />
          <span className="grow">
            Core 未连接：实例与启动数据暂不可用。
            <span className="home-banner-hint">连接恢复后本页会自动刷新。</span>
          </span>
          <Button variant="text" icon="refresh" onClick={() => void reconnect()}>
            重新连接
          </Button>
        </div>
      )}

      {instancesLoading ? (
        <LoadingState label="正在读取实例…" rows={3} />
      ) : noInstances ? (
        <EmptyState
          title="还没有可启动的实例"
          description="启动器需要一份游戏版本才能启动。先安装一个版本；装好后它会出现在这里。"
          action={
            <Button variant="filled" icon="download" onClick={() => navigate("download")}>
              安装第一个版本
            </Button>
          }
          secondaryAction={
            <Button variant="outlined" icon="plus" onClick={() => navigate("instances")}>
              新建实例
            </Button>
          }
        />
      ) : !selectedInstance ? (
        <LoadingState label="正在选择实例…" rows={2} />
      ) : (
        <>
          <div className="home-launch-block">
            <LaunchZone
              instance={selectedInstance}
              session={session}
              consoleOpen={consoleOpen}
              onOpenConsole={() => setConsoleOpen(true)}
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
  session,
  consoleOpen,
  onOpenConsole,
}: {
  instance: Instance;
  session: LaunchSession | null;
  consoleOpen: boolean;
  onOpenConsole: () => void;
}) {
  const { start, stop } = useLaunch();
  const notify = useSnackbar();
  const java = useJavaRuntime(instance);

  const running = session?.running ?? instance.isRunning;
  const status: "running" | "missing" | "stopped" = running
    ? "running"
    : instance.versionInstalled === false
      ? "missing"
      : "stopped";

  const loaderText =
    instance.loader === "vanilla"
      ? "原版"
      : `${loaderLabel(instance.loader)}${instance.loaderVersion ? ` ${instance.loaderVersion}` : ""}`;

  const javaReadout = describeJava(instance, java);

  const launch = () => {
    onOpenConsole();
    void start(instance.instanceId).catch(() => notify("启动失败，详情见游戏日志", "error"));
  };

  return (
    <Card as="section" className="home-launch">
      <div className="home-launch-head">
        <InstanceIcon
          loader={instance.loader}
          gameVersion={instance.gameVersion}
          iconDataUrl={instance.iconDataUrl}
          defaultIconKey={instance.defaultIconKey}
          seed={instance.instanceId}
          size={40}
        />

        <div className="home-launch-id">
          <h2 className="home-instance-name" title={instance.name}>
            {instance.name}
          </h2>
          <div className="home-instance-sub">
            <span className="tabular">{instance.gameVersion}</span>
            <span className="home-sub-sep" aria-hidden="true" />
            <span>{loaderText}</span>
            <span className="home-sub-sep" aria-hidden="true" />
            <span className="tabular">{instance.maxMemoryMb} MB 内存</span>
            {instance.modCount > 0 && (
              <>
                <span className="home-sub-sep" aria-hidden="true" />
                <span className="tabular">{instance.modCount} 个模组</span>
              </>
            )}
            <span className="home-sub-sep" aria-hidden="true" />
            <span>{instance.isolated ? "版本隔离" : "共享目录"}</span>
          </div>
        </div>

        <span className={`home-status home-status-${status}`}>
          <span className="home-status-dot" aria-hidden="true" />
          {status === "running" ? "运行中" : status === "missing" ? "版本缺失" : "已停止"}
        </span>

        <div className="home-launch-actions">
          {running ? (
            <Button
              variant="danger"
              className="launch-btn"
              icon="stop"
              onClick={() => void stop(instance.instanceId)}
            >
              停止游戏
            </Button>
          ) : (
            <Button variant="filled" className="launch-btn" icon="play" onClick={launch}>
              启动游戏
            </Button>
          )}
          <IconButton
            icon="terminal"
            label={consoleOpen ? "收起游戏日志" : "打开游戏日志"}
            active={consoleOpen}
            onClick={onOpenConsole}
          />
        </div>
      </div>

      <dl className="home-specs">
        <div className="home-spec">
          <dt>版本</dt>
          <dd className="tabular" title={instance.gameVersion}>
            {instance.gameVersion}
          </dd>
        </div>
        <div className="home-spec">
          <dt>加载器</dt>
          <dd title={loaderText}>{loaderText}</dd>
        </div>
        <div className="home-spec">
          <dt>Java 运行时</dt>
          <dd
            className={`tabular${javaReadout.tone ? ` is-${javaReadout.tone}` : ""}`}
            title={javaReadout.title}
          >
            {javaReadout.value}
          </dd>
        </div>
        <div className="home-spec">
          <dt>上次游玩</dt>
          <dd
            className={`tabular${instance.lastPlayedAtMs <= 0 ? " is-muted" : ""}`}
            title={instance.lastPlayedAtMs > 0 ? new Date(instance.lastPlayedAtMs).toLocaleString() : "从未游玩"}
          >
            {formatRelativeTime(instance.lastPlayedAtMs)}
          </dd>
        </div>
        <div className="home-spec">
          <dt>总时长</dt>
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
      : { value: "实例指定", title: instance.javaPath, tone: "muted" };
  }

  if (state.status === "loading") return { value: "扫描中…", tone: "muted" };
  if (state.status === "error") {
    return { value: "未知", title: "Java 运行时扫描失败；可在「设置 → Java」重试", tone: "warning" };
  }

  const recommended =
    state.env && state.env.recommendedIndex >= 0
      ? state.env.runtimes[state.env.recommendedIndex]
      : undefined;

  if (!recommended) {
    return { value: "未找到", title: "没有可用于该版本的 Java；请到「设置 → Java」安装", tone: "warning" };
  }

  return {
    value: `Java ${recommended.majorVersion}`,
    title: `自动选择 · ${recommended.vendor} ${recommended.versionString}\n${recommended.path}`,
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
  const phaseLabel = session.failurePhase
    ? PHASE_LABELS[session.failurePhase] ?? session.failurePhase
    : "启动阶段";

  return (
    <div className="home-banners">
      {session.launchFailed && (
        <div className="banner banner-warning home-crash-banner" role="status">
          <Icon name="warning" size={16} />
          <span className="grow">
            启动失败：卡在「{phaseLabel}」，退出码 <code className="tabular">{session.exitCode ?? "—"}</code>
          </span>
          <div className="home-banner-actions">
            <Button variant="text" icon="terminal" onClick={onOpenConsole}>
              看日志
            </Button>
            <Button
              variant="text"
              icon="coffee"
              onClick={() => navigate({ page: "settings", tab: "java" })}
            >
              检查 Java
            </Button>
          </div>
        </div>
      )}

      {session.crashed && session.crashRuleId && (
        <div className="banner banner-error home-crash-banner" role="status">
          <Icon name="error" size={16} />
          <span className="grow">
            游戏异常退出：已识别崩溃模式 <code>{session.crashRuleId}</code>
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
              去崩溃诊断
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
    { icon: "grid" as const, label: "实例管理", run: () => navigate("instances") },
    { icon: "store" as const, label: "资源下载", run: () => navigate("download") },
    {
      icon: "coffee" as const,
      label: "Java 运行时",
      run: () => navigate({ page: "settings", tab: "java" }),
    },
    { icon: "bug" as const, label: "崩溃诊断", run: () => navigate("crash") },
  ];

  return (
    <nav className="home-actions" aria-label="快捷入口">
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
    <div className="phase-stepper" aria-label="启动阶段">
      {PHASE_ORDER.map((phase, index) => (
        <span
          key={phase}
          className={`phase-step${index < current ? " done" : ""}${index === current ? " active" : ""}`}
        >
          <span className="phase-dot" aria-hidden="true" />
          {PHASE_LABELS[phase]}
        </span>
      ))}
    </div>
  );
}

// ---------------------------------------------------------------------------
//  最近实例（40 高列表行）
// ---------------------------------------------------------------------------

function RecentInstances({
  instances,
  selectedId,
  onSelect,
}: {
  instances: Instance[];
  selectedId: string;
  onSelect: (instanceId: string) => void;
}) {
  return (
    <section className="home-recent">
      <SectionHeader
        title="最近实例"
        count={instances.length}
        subtitle="按上次游玩排序；点击切换当前实例。"
        actions={
          <Button variant="text" trailingIcon="chevronRight" onClick={() => navigate("instances")}>
            实例管理
          </Button>
        }
      />
      <div className="home-inst-list">
        {instances.map((instance) => {
          const current = instance.instanceId === selectedId;
          return (
            <button
              key={instance.instanceId}
              type="button"
              className={`home-inst-row${current ? " is-current" : ""}`}
              aria-current={current ? "true" : undefined}
              onClick={() => onSelect(instance.instanceId)}
            >
              <InstanceIcon
                loader={instance.loader}
                gameVersion={instance.gameVersion}
                iconDataUrl={instance.iconDataUrl}
                defaultIconKey={instance.defaultIconKey}
                seed={instance.instanceId}
                size={20}
              />
              <span className="home-inst-name" title={instance.name}>
                {instance.name}
              </span>
              <span className="home-inst-meta tabular">
                {instance.gameVersion}
                {instance.loader !== "vanilla" ? ` · ${loaderLabel(instance.loader)}` : ""}
              </span>
              <span className="home-inst-time tabular">
                {instance.isRunning ? "运行中" : formatRelativeTime(instance.lastPlayedAtMs)}
              </span>
              {current && <span className="home-inst-mark">当前</span>}
            </button>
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
    ? { tone: "success", label: "运行中" }
    : session && session.exitCode !== null
      ? session.crashed
        ? { tone: "error", label: `崩溃退出 · code ${session.exitCode}` }
        : session.launchFailed
          ? { tone: "warning", label: `启动失败 · code ${session.exitCode}` }
          : { tone: "default", label: `已退出 · code ${session.exitCode}` }
      : null;

  return (
    <section className="console" aria-label="游戏日志">
      <header className="console-head">
        <span className="console-title">
          <Icon name="terminal" size={16} />
          游戏日志
          {badge && <Badge tone={badge.tone}>{badge.label}</Badge>}
        </span>
        <div className="console-tools">
          <select
            className="console-filter"
            value={filter}
            onChange={(event) => setFilter(event.target.value)}
            aria-label="日志级别"
          >
            <option value="all">全部</option>
            <option value="info">Info</option>
            <option value="warn">警告+错误</option>
            <option value="error">错误</option>
            <option value="debug">调试</option>
          </select>
          <IconButton
            icon="chevronDown"
            label="自动滚动"
            active={autoScroll}
            onClick={() => setAutoScroll((value) => !value)}
          />
          <IconButton icon="trash" label="清空日志" onClick={() => clearLines(instanceId)} />
          <IconButton icon="close" label="收起日志" onClick={onClose} />
        </div>
      </header>
      <div className="console-body" ref={scrollRef}>
        {lines.length === 0 ? (
          <div className="console-empty">暂无日志 —— 启动游戏后这里会实时输出。</div>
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
