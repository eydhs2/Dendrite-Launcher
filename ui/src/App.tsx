import { Suspense, lazy, useCallback, useEffect, useState, type ComponentType } from "react";
import { getCurrentWindow } from "@tauri-apps/api/window";
import {
  onNavigate,
  settingsAnchorFromLocation,
  settingsAnchorFromTab,
  type InstanceFocus,
  type PageId,
  type SettingsAnchorId,
} from "./nav";
import { Logo } from "./Logo";
import { Icon, type IconName } from "./icons";
import { useStore } from "./state/store";
import { useTheme } from "./theme";
import { ExitReportGate } from "./pages/ExitReport";
import { DialogProvider, SnackbarProvider, useDialog, useSnackbar } from "./ui";
import { LaunchProvider } from "./state/launch";
import { StoreProvider } from "./state/store";
import { ThemeProvider } from "./theme";
import { I18nProvider, t, useI18n, type MessageKey } from "./i18n";
import { setActiveAccount, type Account } from "./api";
import {
  AccountMenu,
  SidebarAccountCard,
  TITLEBAR_ACTIONS_SLOT_ID,
  TITLEBAR_TITLE_SLOT_ID,
} from "./design";
import {
  installConsoleSignature,
  LogoEasterEggContent,
  useLogoEasterEgg,
} from "./assets/brand/easter-eggs";
import {
  DendriteSignal,
  MotionPresenceLayer,
  PageTransition,
  useBrandEffectEnabled,
  useProgressSignal,
} from "./motion";

// 页面按需加载（M8 代码分割）：首屏只需要外壳 + 主页，其余页面/引导各自成块。
// 本地 Tauri 资源是磁盘读取，切页时多一次 chunk 读取（<10ms），换来主 chunk 明显变小。
const Home = lazy(() => import("./pages/Home"));
const Instances = lazy(() => import("./pages/Instances"));
const Download = lazy(() => import("./pages/Download"));
const InstallGame = lazy(() => import("./pages/InstallGame"));
const Accounts = lazy(() => import("./pages/Accounts"));
const Settings = lazy(() => import("./pages/Settings"));
const Crash = lazy(() => import("./pages/Crash"));
const About = lazy(() => import("./pages/About"));
const Terms = lazy(() => import("./pages/Terms"));
const OnboardingGate = lazy(() =>
  import("./onboarding").then((module) => ({ default: module.OnboardingGate })),
);

/**
 * 外壳（Graphite Instrument / 石墨仪器）。
 *
 * 结构固定（N1 起，见 docs/OPTIMIZATION-GOALS.md P1）：
 *   标题栏 40（可拖拽：品牌标记 + Core 状态 + 窗口控制）
 *   ├ 侧栏 216（账户分类 + 账户卡 + 一级导航 4 项：36 高行、
 *   │            选中 = layer-3 + 2px accent 左条）
 *   └ 内容区（唯一滚动容器；PageShell 负责页面标题与内容宽 1120）
 *
 * 一级导航只保留「任务对象」四项（PCL 式扁平）：主页 / 实例 / 下载 / 设置。
 * 账户从标题栏胶囊移到侧栏最上方（用户「最重要」）：账户卡点击进账户页、
 * 右键快速切换；崩溃诊断 / 关于 / 条款仍收在设置页锚点或旁路入口。
 *
 * 外壳不做页面级排版：标题、padding、最大宽都在 PageShell 里；
 * 这里只放"窗口是什么"——品牌、身份、进程状态、导航。
 */

/** 页面组件表（设置页需要页签参数，单独处理，见 ActivePage）。 */
const PAGES: Record<Exclude<PageId, "settings">, ComponentType> = {
  home: () => <Home />,
  instances: () => <Instances />,
  download: () => <Download />,
  install: () => <InstallGame />,
  accounts: () => <Accounts />,
  crash: () => <Crash />,
  about: () => <About />,
  terms: () => <Terms />,
};

/** 合法的 ?page= 取值（含需要参数的设置页）。 */
function isPageId(value: string): value is PageId {
  return value === "settings" || value in PAGES;
}

interface NavItem {
  id: PageId;
  /** 导航文案的 key（模块级常量不能存已经取好的文案：切语言时要重新取） */
  labelKey: MessageKey;
  icon: IconName;
}

/**
 * 一级导航 4 项（REFINED-MATRIX §3.2 硬规则：一级页面 ≤4，不新增一级页面）。
 *
 * 之前 7 个入口分「游戏 / 工具 / 说明」三组，视觉上像内容平台的频道列表；
 * 现在只留任务对象本身。账户是侧栏「账户」分类下的独立账户卡（不是第 5 个
 * 一级页面）；诊断/关于/条款是设置页里的分区，崩溃横幅仍是一键直达的旁路。
 */
const NAV_ITEMS: NavItem[] = [
  { id: "home", labelKey: "nav.pageHome", icon: "gamepad" },
  { id: "instances", labelKey: "nav.pageInstances", icon: "grid" },
  { id: "download", labelKey: "nav.pageDownload", icon: "store" },
  { id: "settings", labelKey: "nav.pageSettings", icon: "settings" },
];

/**
 * 子页面归属哪个一级导航（选中态用）。
 * 安装页属于「下载」流程；账户/诊断/关于/条款都是设置在管的内容。
 */
const NAV_PARENT: Partial<Record<PageId, PageId>> = {
  install: "download",
  crash: "settings",
  about: "settings",
  terms: "settings",
};

/**
 * 应用根：i18n Provider 在最外层（它持有语言状态，不随语言切换重挂）。
 *
 * 语言切换时**整棵界面按 locale 重挂**（AppRoot 的 key）：
 *  - 所有模块级 t() 调用在重挂时重新求值，页面 / Store / Mock 数据都换到新语言；
 *  - Shell 的当前页面与设置锚点在模块级变量里记住，重挂后回到同一页（不跳回主页）。
 */
let lastPage: PageId | null = null;
let lastSettingsAnchor: SettingsAnchorId | null = null;

export default function App() {
  return (
    <I18nProvider>
      <AppRoot />
    </I18nProvider>
  );
}

function AppRoot() {
  const { locale } = useI18n();
  return (
    <ThemeProvider key={locale}>
      <SnackbarProvider>
        <DialogProvider>
          <StoreProvider>
            <LaunchProvider>
              <Shell />
            </LaunchProvider>
          </StoreProvider>
        </DialogProvider>
      </SnackbarProvider>
    </ThemeProvider>
  );
}

function pageFromLocation(): PageId {
  if (lastPage) return lastPage;
  // 深链接：?page=instances（截图与外部直达用）
  const requested = new URLSearchParams(window.location.search).get("page");
  return requested && isPageId(requested) ? requested : "home";
}

function Shell() {
  const [page, setPageState] = useState<PageId>(pageFromLocation);
  const setPage = (next: PageId) => {
    lastPage = next;
    setPageState(next);
  };
  // 设置页当前锚点提到 Shell 里：其它页面可能"直接跳到 Java"（崩溃结论、意外退出弹窗），
  // 旧深链 `?page=settings&tab=java` 也在这里映射成锚点。
  const [settingsAnchor, setSettingsAnchorState] = useState<SettingsAnchorId>(
    () => lastSettingsAnchor ?? settingsAnchorFromLocation(),
  );
  const setSettingsAnchor = (next: SettingsAnchorId) => {
    lastSettingsAnchor = next;
    setSettingsAnchorState(next);
  };
  // 跨页"打开某实例的日志/详情"意图：目标页面消费一次后清空
  const [instanceFocus, setInstanceFocus] = useState<InstanceFocus | null>(null);
  // 页面内的跨页跳转（主页快捷入口、崩溃横幅「去诊断」等）
  useEffect(
    () =>
      onNavigate((target) => {
        if (target.page === "settings") {
          setSettingsAnchor(settingsAnchorFromTab(target.tab));
        }
        if (target.instanceId) {
          setInstanceFocus({ instanceId: target.instanceId, kind: target.focus ?? "detail" });
        }
        setPage(target.page);
      }),
    [],
  );

  // 键盘输入兜底：从其它程序切回启动器时把焦点收回页面。
  // 与 Rust 侧 repair_keyboard_focus 的窗口 Focused 处理是一件事的两端——
  // WebView2 在窗口重新激活后偶尔不恢复输入路由，这里补一次 DOM 层聚焦。
  // 注意：不要因此抢走对话框里正在编辑的输入框焦点（只在焦点落在 body 时才动手）。
  useEffect(() => {
    const refocus = () => {
      window.focus();
      const active = document.activeElement;
      if (!active || active === document.body) {
        const first = document.querySelector<HTMLElement>(
          '[data-autofocus], input:not([disabled]), textarea:not([disabled])',
        );
        first?.focus({ preventScroll: true });
      }
    };
    window.addEventListener("focus", refocus);
    return () => window.removeEventListener("focus", refocus);
  }, []);

  // M7 彩蛋 4：控制台首次出现 dendrite 关键字 → 品牌签名（仅 debug 构建）。
  // 生产构建里 installConsoleSignature 是空操作（import.meta.env.DEV = false）。
  const { appearance } = useTheme();
  useEffect(() => installConsoleSignature(appearance.easterEggs === "on"), [appearance.easterEggs]);

  return (
    <div className="app">
      {/* M6b：首次启动 / 条款版本变更时的 3 步引导（欢迎 → 条款滚动同意 → 环境自检）。
          引导自己管开关与落盘；这里只挂一处，不参与它的业务状态。 */}
      <Suspense fallback={null}>
        <OnboardingGate />
      </Suspense>
      {/* 背景层：壁纸（内置/本地/网络）+ 遮暗 + 模糊 */}
      <div className="app-bg" aria-hidden="true" />

      <div className="app-frame">
        <TitleBar />
        <div className="app-body">
          <NavRail page={page} onNavigate={setPage} />
          <main className="app-content">
            {/* 一级页面切换：内容区 200ms opacity + 6px 上移（全站唯一整体动画）。
                key 让每次切页都是"首帧起始态 → 下一帧终态"，不存在先显示再淡入。 */}
            <PageTransition key={page}>
              <Suspense fallback={null}>
                <ActivePage
                  page={page}
                  settingsAnchor={settingsAnchor}
                  onSettingsAnchorChange={setSettingsAnchor}
                  instanceFocus={instanceFocus}
                  onInstanceFocusConsumed={() => setInstanceFocus(null)}
                />
              </Suspense>
            </PageTransition>
          </main>
        </div>
      </div>

      {/* 游戏意外退出：全局挂一次，任何页面都能弹（切页不该让排查入口消失） */}
      <ExitReportGate />

      {/* M6a 动效层：抽屉/对话框退出态 + 成功/失败反馈入场（不渲染可见 DOM） */}
      <MotionPresenceLayer />
    </div>
  );
}

function ActivePage({
  page,
  settingsAnchor,
  onSettingsAnchorChange,
  instanceFocus,
  onInstanceFocusConsumed,
}: {
  page: PageId;
  settingsAnchor: SettingsAnchorId;
  onSettingsAnchorChange: (anchor: SettingsAnchorId) => void;
  instanceFocus: InstanceFocus | null;
  onInstanceFocusConsumed: () => void;
}) {
  if (page === "settings") {
    return <Settings anchor={settingsAnchor} onAnchorChange={onSettingsAnchorChange} />;
  }
  if (page === "home") {
    return <Home focus={instanceFocus} onFocusConsumed={onInstanceFocusConsumed} />;
  }
  if (page === "instances") {
    return <Instances focus={instanceFocus} onFocusConsumed={onInstanceFocusConsumed} />;
  }
  const Page = PAGES[page];
  return <Page />;
}

// ---------------------------------------------------------------------------
//  标题栏 40：品牌 + Core 状态 + 窗口控制（N1 起账户入口移到侧栏账户卡）
// ---------------------------------------------------------------------------

function TitleBar() {
  const win = getCurrentWindow();
  const { core, coreError, reconnect } = useStore();
  const notify = useSnackbar();
  const { showDialog } = useDialog();
  const { appearance } = useTheme();
  const brandEffect = useBrandEffectEnabled();
  const progress = useProgressSignal();

  const state = coreError ? "error" : core?.running ? "online" : "connecting";
  const stateLabel =
    state === "online" ? t("app.coreConnected") : state === "error" ? t("app.coreDisconnected") : t("app.connecting");
  // 「树突信号」的触发源：Core 连接状态 + 全站进度的 DOM 适配器（见 motion/useProgressSignal）
  const signalActive = state === "online" || progress.active;

  // M7 彩蛋 1：连点标题栏 Logo 5 次 → 枝杈生长（2s）+ Dendrite 名字的由来。
  // 面板是自定义内容 + 既有 Dialog 体系；开关关掉后钩子不再计数。
  const openLogoEasterEgg = () => {
    showDialog({
      title: t("easterEggs.logoTitle"),
      subtitle: t("easterEggs.logoSubtitle"),
      width: 460,
      children: <LogoEasterEggContent />,
      actions: [{ label: t("common.close"), variant: "filled", autoFocus: true }],
    });
  };
  const logoEasterEgg = useLogoEasterEgg(appearance.easterEggs === "on", openLogoEasterEgg);

  return (
    <header className="title-bar" data-tauri-drag-region>
      <div className="brand" data-tauri-drag-region {...logoEasterEgg}>
        <span className="brand-mark">
          {/* 品牌标记是「物品」：草方块绿只属于它，周围不加 accent 底色。
              16px 是 16 单位栅格的整数倍（1:1），标题栏里每一个方块边都落整像素。 */}
          <Logo size={16} />
        </span>
        <span className="brand-name">Dendrite Launcher</span>
      </div>

      {/* R8 P0-1：当前页名（14/600）与页面级动作由 PageShell portal 到这里。
          内容区不再有页面大标题/副标题，标题栏是唯一的「你在哪」指示（HMCL 口径）。 */}
      <div className="title-bar-slot title-bar-title-slot" id={TITLEBAR_TITLE_SLOT_ID} />

      <div className="title-bar-drag" data-tauri-drag-region />

      <div className="title-bar-slot title-bar-action-slot" id={TITLEBAR_ACTIONS_SLOT_ID} />

      <button
        type="button"
        className={`core-pill core-${state}`}
        title={
          coreError
            ? t("app.coreConnectionFailedClickTo", { coreError: coreError })
            : core?.running
              ? t("app.coreConnectedPid", { coreVersion: core.coreVersion, pid: core.pid })
              : t("app.connectingToCore")
        }
        onClick={() => void reconnect().then(() => notify(t("app.retriedCoreConnection")))}
      >
        <span className="core-dot" />
        {stateLabel}
      </button>

      {/* 品牌特效：信号沿树突分支传递。可关（设置 → 外观 → 品牌特效，M5 提供开关），
          关闭时不渲染；静置时不占 CPU（没有常驻 rAF）。
          M7：静帧颜色跟随 Core 状态（online / connecting / error）；进度 100% 的
          「完成闪」受彩蛋总开关控制（celebrate），与品牌特效是两条独立的轴。 */}
      <DendriteSignal
        className="title-bar-signal"
        active={signalActive}
        level={progress.active ? progress.level : undefined}
        enabled={brandEffect}
        state={state}
        celebrate={appearance.easterEggs === "on"}
      />

      <div className="window-controls">
        <button
          type="button"
          aria-label={t("app.minimize")}
          title={t("app.minimize")}
          className="window-btn"
          onClick={() => void win.minimize()}
        >
          <Icon name="minimize" size={14} />
        </button>
        <button
          type="button"
          aria-label={t("app.maximize")}
          title={t("app.maximize")}
          className="window-btn"
          onClick={() => void win.toggleMaximize()}
        >
          <Icon name="maximize" size={14} />
        </button>
        <button
          type="button"
          aria-label={t("app.close")}
          title={t("app.close")}
          className="window-btn danger"
          onClick={() => void win.close()}
        >
          <Icon name="close" size={14} />
        </button>
      </div>
    </header>
  );
}

// ---------------------------------------------------------------------------
//  导航侧栏 216：账户分类 + 账户卡（第一项）+ 一级导航 4 项 + 36 高导航行
//
//  折叠（窄窗口 / 用户选择紧凑）时只留头像与图标：
//   · 窄窗口阈值与页面边距断点一致（1040px，见 layout.css 末尾）；
//   · 账户名走 title 悬停提示 + aria-label（折叠后 DOM 里不再渲染文字）；
//   · 右键账户卡 → 快速切换弹层（列出各账户头像 + 名字 + 当前账户勾选）。
// ---------------------------------------------------------------------------

/**
 * 窗口是否窄到需要折叠侧栏。只监听一条媒体查询，不轮询 resize。
 * 用 matchMedia 而不是 CSS 规则：折叠后要真的少渲染文字（字号/可访问性都干净），
 * 而不是靠 display:none 把 DOM 留在那里。
 */
const NARROW_RAIL_QUERY = "(max-width: 1040px)";

function useNarrowWindow(): boolean {
  const [narrow, setNarrow] = useState(
    () => typeof window !== "undefined" && window.matchMedia(NARROW_RAIL_QUERY).matches,
  );
  useEffect(() => {
    const query = window.matchMedia(NARROW_RAIL_QUERY);
    const sync = () => setNarrow(query.matches);
    sync();
    query.addEventListener("change", sync);
    return () => query.removeEventListener("change", sync);
  }, []);
  return narrow;
}

function NavRail({ page, onNavigate }: { page: PageId; onNavigate: (page: PageId) => void }) {
  const { appearance } = useTheme();
  const { accounts, activeAccount, reloadAccounts } = useStore();
  const notify = useSnackbar();
  const narrow = useNarrowWindow();
  // 用户在外观设置里选「紧凑」也走同一套折叠渲染；窄窗口自动折叠优先。
  const collapsed = appearance.navStyle === "compact" || narrow;
  const activePage = NAV_PARENT[page] ?? page;
  // 右键弹层位置（视口坐标）；null = 关闭
  const [menuAt, setMenuAt] = useState<{ x: number; y: number } | null>(null);
  // 切换账户 / 刷新令牌进行中：账户卡头像叠 2px 环形进度
  const [switchingTo, setSwitchingTo] = useState<string | null>(null);

  const closeMenu = useCallback(() => setMenuAt(null), []);

  const switchAccount = (account: Account) => {
    setMenuAt(null);
    if (account.isActive) return;
    setSwitchingTo(account.accountId);
    void setActiveAccount(account.accountId)
      .then(() => reloadAccounts())
      .then(() => notify(t("accounts.switchedTo", { username: account.username })))
      .catch((error: unknown) =>
        notify(t("accounts.switchFailed", { value: String(error) }), "error"),
      )
      .finally(() => setSwitchingTo(null));
  };

  const renderItem = (item: NavItem) => {
    const active = item.id === activePage;
    return (
      <button
        key={item.id}
        type="button"
        className={`nav-item${active ? " active" : ""}`}
        onClick={() => onNavigate(item.id)}
        aria-current={active ? "page" : undefined}
        title={collapsed ? t(item.labelKey) : undefined}
      >
        <span className="nav-indicator" />
        <span className="nav-icon">
          <Icon name={item.icon} size={20} />
        </span>
        {!collapsed && <span className="nav-label">{t(item.labelKey)}</span>}
      </button>
    );
  };

  return (
    <aside className={`nav-rail${collapsed ? " nav-compact" : ""}`} aria-label={t("app.mainNavigation")}>
      <div className="nav-account-group">
        {/* 分类标题：一眼看出上面这块是「账户」而不是第 5 个页面 */}
        <div className="nav-group-title">{t("nav.pageAccounts")}</div>
        <SidebarAccountCard
          account={activeAccount}
          collapsed={collapsed}
          active={page === "accounts"}
          pending={Boolean(switchingTo)}
          onClick={() => onNavigate("accounts")}
          onRequestMenu={setMenuAt}
        />
      </div>
      <nav className="nav-group" aria-label={t("app.primaryNavigation")}>
        {NAV_ITEMS.map(renderItem)}
      </nav>
      {menuAt && accounts.length > 0 && (
        <AccountMenu
          accounts={accounts}
          activeAccountId={activeAccount?.accountId}
          x={menuAt.x}
          y={menuAt.y}
          pendingAccountId={switchingTo}
          onSwitch={switchAccount}
          onManage={() => {
            setMenuAt(null);
            onNavigate("accounts");
          }}
          onClose={closeMenu}
        />
      )}
    </aside>
  );
}
