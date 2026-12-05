import { useEffect, useMemo, useRef, useState } from "react";
import {
  formatPlayTime,
  formatRelativeTime,
  loaderLabel,
  type Instance,
} from "../api";
import { Icon, type IconName } from "../icons";
import { InstanceIcon } from "../InstanceIcon";
import { navigate } from "../nav";
import { PHASE_LABELS, PHASE_ORDER, useLaunch, type LogLine } from "../state/launch";
import { useStore } from "../state/store";
import { Badge, Button, EmptyState, IconButton, Skeleton, UICard, UIInput, UIPrimaryButton, useSnackbar } from "../ui";
import type { PageId } from "../nav";

const FAVORITES_KEY = "dendrite.favoriteInstances.v1";

function loadFavorites(): ReadonlySet<string> {
  try {
    const raw = localStorage.getItem(FAVORITES_KEY);
    return raw ? new Set(JSON.parse(raw) as string[]) : new Set();
  } catch {
    return new Set();
  }
}

/**
 * 主页 · 启动中心（HMCL 主页结构）：
 *   左栏 = 实例列表（搜索 + 星标 + 运行徽标）；
 *   右侧 = 当前实例卡 + 快捷入口 + 启动按钮 + 阶段步进 + 游戏控制台。
 */
export default function Home() {
  return (
    <div className="home">
      <InstanceListPanel />
      <LaunchCenter />
    </div>
  );
}

// ---------------------------------------------------------------------------
//  左栏：实例列表
// ---------------------------------------------------------------------------

function InstanceListPanel() {
  const { instances, instancesLoading, selectedInstance, selectInstance, reloadInstances } =
    useStore();
  const [query, setQuery] = useState("");
  const [favorites, setFavorites] = useState<ReadonlySet<string>>(loadFavorites);

  const toggleFavorite = (instanceId: string) => {
    setFavorites((current) => {
      const next = new Set(current);
      if (next.has(instanceId)) {
        next.delete(instanceId);
      } else {
        next.add(instanceId);
      }
      try {
        localStorage.setItem(FAVORITES_KEY, JSON.stringify([...next]));
      } catch {
        // 忽略
      }
      return next;
    });
  };

  const filtered = useMemo(() => {
    const keyword = query.trim().toLowerCase();
    const list = instances.filter(
      (instance) =>
        !keyword ||
        instance.name.toLowerCase().includes(keyword) ||
        instance.gameVersion.toLowerCase().includes(keyword) ||
        loaderLabel(instance.loader).toLowerCase().includes(keyword),
    );
    return [...list].sort((a, b) => {
      const favDiff = Number(favorites.has(b.instanceId)) - Number(favorites.has(a.instanceId));
      if (favDiff !== 0) return favDiff;
      return b.lastPlayedAtMs - a.lastPlayedAtMs;
    });
  }, [instances, query, favorites]);

  return (
    <UICard as="aside" className="home-side" aria-label="实例列表">
      <header className="home-side-head">
        <h2 className="home-side-title">实例</h2>
        <IconButton icon="refresh" label="刷新实例列表" size={16} onClick={() => void reloadInstances()} />
      </header>

      <label className="ui-input-shell">
        <Icon name="search" size={16} />
        <UIInput
          type="search"
          aria-label="搜索实例"
          placeholder="搜索实例…"
          value={query}
          onChange={(event) => setQuery(event.target.value)}
        />
      </label>

      <div className="home-side-list scrollbar-slim">
        {instancesLoading && (
          <div className="skeleton-list">
            {[0, 1, 2].map((index) => (
              <div className="skeleton-row" key={index}>
                <Skeleton height={38} width="100%" />
              </div>
            ))}
          </div>
        )}

        {!instancesLoading && filtered.length === 0 && (
          <EmptyState
            icon="grid"
            title={instances.length === 0 ? "还没有实例" : "没有匹配的实例"}
            description={
              instances.length === 0
                ? "去资源下载页安装一个游戏版本，或在实例管理里创建。"
                : "换个关键词试试。"
            }
          />
        )}

        {filtered.map((instance) => (
          <InstanceListRow
            key={instance.instanceId}
            instance={instance}
            selected={selectedInstance?.instanceId === instance.instanceId}
            favorite={favorites.has(instance.instanceId)}
            onSelect={() => selectInstance(instance.instanceId)}
            onToggleFavorite={() => toggleFavorite(instance.instanceId)}
          />
        ))}
      </div>
    </UICard>
  );
}

function InstanceListRow({
  instance,
  selected,
  favorite,
  onSelect,
  onToggleFavorite,
}: {
  instance: Instance;
  selected: boolean;
  favorite: boolean;
  onSelect: () => void;
  onToggleFavorite: () => void;
}) {
  return (
    <div
      className={`inst-row${selected ? " selected" : ""}`}
      role="button"
      tabIndex={0}
      onClick={onSelect}
      onKeyDown={(event) => {
        if (event.key === "Enter" || event.key === " ") {
          event.preventDefault();
          onSelect();
        }
      }}
    >
      <InstanceIcon
        loader={instance.loader}
        gameVersion={instance.gameVersion}
        iconDataUrl={instance.iconDataUrl}
        defaultIconKey={instance.defaultIconKey}
        seed={instance.instanceId}
        size={30}
      />
      <span className="inst-row-main">
        <span className="inst-row-name">{instance.name}</span>
        <span className="inst-row-meta">
          {instance.gameVersion}
          {instance.loader !== "vanilla" && ` · ${loaderLabel(instance.loader)}`}
          {instance.isRunning && <span className="running-dot" title="运行中" />}
        </span>
      </span>
      <button
        type="button"
        className={`inst-row-star${favorite ? " on" : ""}`}
        aria-label={favorite ? "取消星标" : "星标"}
        title={favorite ? "取消星标" : "星标"}
        onClick={(event) => {
          event.stopPropagation();
          onToggleFavorite();
        }}
      >
        <Icon name="star" size={15} filled={favorite} />
      </button>
    </div>
  );
}

// ---------------------------------------------------------------------------
//  右侧：启动中心
// ---------------------------------------------------------------------------

function LaunchCenter() {
  const { selectedInstance, activeAccount, instances, instancesLoading, selectInstance } = useStore();
  const { sessions, start } = useLaunch();
  const [consoleOpen, setConsoleOpen] = useState(false);

  const session = selectedInstance ? sessions.get(selectedInstance.instanceId) ?? null : null;
  const running = session?.running ?? selectedInstance?.isRunning ?? false;

  // 有游戏在跑（未必是当前选中实例）时自动展开控制台
  useEffect(() => {
    if (session?.running) setConsoleOpen(true);
  }, [session?.running]);

  // 其它页面要求「打开某实例的控制台」（意外退出弹窗的「看游戏日志」、
  // 「重新启动」动作都走这两个事件）：页面不该自己去猜实例 id。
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

  if (instancesLoading) {
    return (
      <section className="home-center">
        <div className="skeleton-list">
          <Skeleton height={120} />
          <Skeleton height={72} />
        </div>
      </section>
    );
  }

  if (!selectedInstance) {
    return (
      <section className="home-center">
        <UICard>
          <EmptyState
            icon="gamepad"
            title="选择一个实例开始冒险"
            description="从左侧选择实例，或前往「资源下载」安装一个新版本。"
          />
        </UICard>
      </section>
    );
  }

  return (
    <section className="home-center">
      <div className="home-center-scroll scrollbar-slim">
        <header className="home-greeting">
          <span className="home-eyebrow">启动中心</span>
          <h1>{greeting()}，{activeAccount?.username ?? "冒险者"}</h1>
          <p>查看当前实例，继续你的下一段冒险。</p>
        </header>

        <InstanceHeroCard
          instance={selectedInstance}
          instanceCount={instances.length}
          consoleOpen={consoleOpen}
          onToggleConsole={() => setConsoleOpen((open) => !open)}
        />

        <div className="home-quick">
          <QuickLink to="instances" icon="grid" title="实例管理" desc="新建 / 克隆 / 设置" />
          <QuickLink to="download" icon="store" title="资源下载" desc="版本 / 模组 / 光影" />
          <QuickLink
            to="settings"
            tab="java"
            icon="coffee"
            title="Java 运行时"
            desc="安装 / 选择 / 评分"
          />
          <QuickLink to="crash" icon="bug" title="崩溃诊断" desc="粘贴日志定位原因" />
        </div>
      </div>

      <div className="home-bottom">
        {session && <PhaseStepper sessionId={session.phase} running={running} crashed={session.crashed} />}
        {/* 启动失败 ≠ 崩溃：环境问题（Java / 参数 / 库缺失）只在这里提示，不弹崩溃面板 */}
        {session?.launchFailed && (
          <div className="banner banner-warning home-crash-banner">
            <Icon name="error" size={17} />
            <span>
              启动失败（卡在{" "}
              <code>{session.failurePhase ? PHASE_LABELS[session.failurePhase] ?? session.failurePhase : "启动阶段"}</code>
              ，退出码 {session.exitCode ?? "—"}）
            </span>
            <Button variant="text" icon="terminal" onClick={() => setConsoleOpen(true)}>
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
        )}
        {session?.crashed && session.crashRuleId && (
          <div className="banner banner-warning home-crash-banner">
            <Icon name="warning" size={17} />
            <span>游戏异常退出，已识别崩溃模式 <code>{session.crashRuleId}</code></span>
            <Button
              variant="text"
              icon="bug"
              onClick={() => {
                sessionStorage.setItem("dendrite.crashPrefill", session.lines.slice(-80).map((line) => line.text).join("\n"));
                navigate("crash");
              }}
            >
              去诊断
            </Button>
          </div>
        )}
        <div className="home-bottom-row">
          <LaunchButton instance={selectedInstance} onOpenConsole={() => setConsoleOpen(true)} />
        </div>
        {consoleOpen && <GameConsole instanceId={selectedInstance.instanceId} onClose={() => setConsoleOpen(false)} />}
      </div>
    </section>
  );
}

function greeting(): string {
  const hour = new Date().getHours();
  if (hour < 5) return "夜深了";
  if (hour < 11) return "早上好";
  if (hour < 14) return "中午好";
  if (hour < 18) return "下午好";
  return "晚上好";
}

// ---------------------------------------------------------------------------
//  当前实例主卡
// ---------------------------------------------------------------------------

function InstanceHeroCard({
  instance,
  instanceCount,
  consoleOpen,
  onToggleConsole,
}: {
  instance: Instance;
  instanceCount: number;
  consoleOpen: boolean;
  onToggleConsole: () => void;
}) {
  const notify = useSnackbar();

  return (
    <UICard as="article" className="hero-card" aria-label="当前实例">
      <InstanceIcon
        loader={instance.loader}
        gameVersion={instance.gameVersion}
        iconDataUrl={instance.iconDataUrl}
        defaultIconKey={instance.defaultIconKey}
        seed={instance.instanceId}
        size={54}
      />

      <div className="hero-main">
        <div className="hero-label">当前实例 · 共 {instanceCount} 个</div>
        <div className="hero-name">{instance.name}</div>
        <div className="hero-chips">
          <span className="chip chip-primary">{instance.gameVersion}</span>
          {instance.loader !== "vanilla" && (
            <span className="chip chip-primary">
              {loaderLabel(instance.loader)}
              {instance.loaderVersion && ` ${instance.loaderVersion}`}
            </span>
          )}
          {instance.modCount > 0 && <span className="chip">{instance.modCount} 个模组</span>}
          <span className="chip">上次游玩 {formatRelativeTime(instance.lastPlayedAtMs)}</span>
          <span className="chip">总时长 {formatPlayTime(instance.totalPlayTimeMs)}</span>
          {instance.isolated && <span className="chip">版本隔离</span>}
        </div>
      </div>

      <div className="hero-actions">
        <IconButton
          icon="terminal"
          label={consoleOpen ? "收起日志" : "游戏日志"}
          active={consoleOpen}
          onClick={onToggleConsole}
        />
        <Button variant="text" icon="settings" onClick={() => notify("实例设置请前往「实例管理」页")}>
          实例设置
        </Button>
      </div>
    </UICard>
  );
}

// ---------------------------------------------------------------------------
//  快捷入口
// ---------------------------------------------------------------------------

function QuickLink({
  to,
  tab,
  icon,
  title,
  desc,
}: {
  to: PageId;
  tab?: "personalization" | "general" | "download" | "java";
  icon: IconName;
  title: string;
  desc: string;
}) {
  return (
    <UICard
      as="button"
      className="quick-link ui-card-compact"
      onClick={() => navigate(tab ? { page: to, tab } : to)}
    >
      <span className="quick-icon">
        <Icon name={icon} size={19} />
      </span>
      <span className="quick-text">
        <span className="quick-title">{title}</span>
        <span className="quick-desc">{desc}</span>
      </span>
    </UICard>
  );
}

// ---------------------------------------------------------------------------
//  阶段步进器（HMCL 启动进度习惯的横向化）
// ---------------------------------------------------------------------------

function PhaseStepper({ sessionId, running, crashed }: { sessionId: string; running: boolean; crashed: boolean }) {
  const index = PHASE_ORDER.indexOf(sessionId as (typeof PHASE_ORDER)[number]);
  return (
    <div className={`phase-stepper${crashed ? " crashed" : ""}`}>
      {PHASE_ORDER.map((phase, step) => {
        const done = index > step || (!running && !crashed && index === PHASE_ORDER.length - 1);
        const active = index === step && running;
        return (
          <span key={phase} className={`phase-step${done ? " done" : ""}${active ? " active" : ""}`}>
            <span className="phase-dot" />
            {PHASE_LABELS[phase]}
          </span>
        );
      })}
      {crashed && (
        <span className="phase-step crashed-now">
          <Icon name="warning" size={13} />
          异常退出
        </span>
      )}
    </div>
  );
}


// ---------------------------------------------------------------------------
//  启动按钮
// ---------------------------------------------------------------------------

function LaunchButton({ instance, onOpenConsole }: { instance: Instance; onOpenConsole: () => void }) {
  const { sessions, start, stop } = useLaunch();
  const notify = useSnackbar();
  const session = sessions.get(instance.instanceId) ?? null;
  const running = session?.running ?? instance.isRunning;
  const busy = session?.running ?? false;

  if (running || busy) {
    return (
      <div className="launch-running">
        <span className="launch-status">
          {session?.running
            ? (PHASE_LABELS[session.phase] ?? "启动中…")
            : "游戏运行中"}
          {session?.running && session.phaseMessage ? ` · ${session.phaseMessage}` : ""}
        </span>
        <Button variant="danger" icon="stop" onClick={() => void stop(instance.instanceId, false)}>
          停止游戏
        </Button>
        <IconButton icon="terminal" label="查看日志" onClick={onOpenConsole} />
      </div>
    );
  }

  return (
    <UIPrimaryButton
      className="launch-btn"
      onClick={() => {
        onOpenConsole();
        void start(instance.instanceId).catch(() => notify("启动失败，请查看日志"));
      }}
    >
      <span className="launch-btn-text">
        <span className="launch-btn-title">启动游戏</span>
        <span className="launch-btn-sub">{instance.gameVersion}</span>
      </span>
      <span className="launch-btn-icon">
        <Icon name="play" size={22} filled />
      </span>
    </UIPrimaryButton>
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
      // 实例还在运行但会话不存在（比如重启了界面）：重连控制台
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

  return (
    <UICard as="section" className="console" aria-label="游戏日志">
      <header className="console-head">
        <span className="console-title">
          <Icon name="terminal" size={15} />
          游戏日志
          {session?.running && <Badge tone="success">运行中</Badge>}
          {!session?.running && session?.exitCode !== null && session && (
            <Badge tone={session.crashed ? "error" : session.launchFailed ? "warning" : "default"}>
              {session.crashed
                ? `崩溃退出 · code ${session.exitCode}`
                : session.launchFailed
                  ? `启动失败 · code ${session.exitCode}`
                  : `已退出 · code ${session.exitCode}`}
            </Badge>
          )}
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
            size={15}
            onClick={() => setAutoScroll((value) => !value)}
          />
          <IconButton icon="trash" label="清空" size={15} onClick={() => clearLines(instanceId)} />
          <IconButton icon="close" label="收起" size={15} onClick={onClose} />
        </div>
      </header>
      <div className="console-body scrollbar-slim" ref={scrollRef}>
        {lines.length === 0 ? (
          <div className="console-empty">暂无日志 —— 启动游戏后这里会实时滚动输出。</div>
        ) : (
          lines.map((line) => (
            <div key={line.id} className={`console-line ${LEVEL_TONE[line.level] ?? ""}`}>
              {line.text}
            </div>
          ))
        )}
      </div>
    </UICard>
  );
}

// ---------------------------------------------------------------------------
//  小工具
// ---------------------------------------------------------------------------
