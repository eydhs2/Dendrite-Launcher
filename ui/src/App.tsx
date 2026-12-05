import { useEffect, useState, type ComponentType } from "react";
import { getCurrentWindow } from "@tauri-apps/api/window";
import { navigate, onNavigate, type PageId, type SettingsTabId } from "./nav";
import { Logo } from "./Logo";
import { Icon, type IconName } from "./icons";
import { useStore } from "./state/store";
import { useTheme } from "./theme";
import Home from "./pages/Home";
import Instances from "./pages/Instances";
import Download from "./pages/Download";
import InstallGame from "./pages/InstallGame";
import Accounts from "./pages/Accounts";
import Settings from "./pages/Settings";
import Crash from "./pages/Crash";
import About from "./pages/About";
import Terms, { TermsGate, readTermsAccepted } from "./pages/Terms";
import { ExitReportGate } from "./pages/ExitReport";
import { DialogProvider, SnackbarProvider, useSnackbar } from "./ui";
import { LaunchProvider } from "./state/launch";
import { StoreProvider } from "./state/store";
import { ThemeProvider } from "./theme";
import { PlayerHead } from "./PlayerHead";

/**
 * 页面组件表（设置页需要页签参数，单独处理，见 ActivePage）。
 */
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
  label: string;
  icon: IconName;
}

const NAV_MAIN: NavItem[] = [
  { id: "home", label: "主页", icon: "gamepad" },
  { id: "instances", label: "实例管理", icon: "grid" },
  { id: "download", label: "资源下载", icon: "store" },
  { id: "accounts", label: "账户", icon: "user" },
  { id: "settings", label: "启动器设置", icon: "settings" },
];

/**
 * 工具分组只剩崩溃诊断。
 *
 * 「Java 管理」已并入设置页的 Java 页签（见 pages/Settings.tsx）：
 * 运行时属于配置项，跟"下载 / 通用"放一起比单独挂一个一级入口更合理。
 */
const NAV_TOOLS: NavItem[] = [{ id: "crash", label: "崩溃诊断", icon: "bug" }];

/**
 * 关于只放在侧栏最底部一处。
 *
 * 设置页曾经有一个「关于」标签，两处入口展示同一批版本与许可信息，改一处忘另一处就会
 * 出现"设置页说 GPLv3、关于页说 AGPL"这种事故。现在说明性内容只在关于页，
 * 设置页只留下真正可以改的选项。
 */
const NAV_ABOUT: NavItem = { id: "about", label: "关于", icon: "info" };
const NAV_TERMS: NavItem = { id: "terms", label: "服务条款", icon: "shield" };

export default function App() {
  return (
    <ThemeProvider>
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
  // 深链接：?page=instances（截图与外部直达用）
  const requested = new URLSearchParams(window.location.search).get("page");
  return requested && isPageId(requested) ? requested : "home";
}

/** 深链接里的设置页签：?page=settings&tab=java */
function settingsTabFromLocation(): SettingsTabId {
  const requested = new URLSearchParams(window.location.search).get("tab");
  return requested === "java"
    || requested === "download"
    || requested === "general"
    || requested === "accounts"
    ? requested
    : "personalization";
}

function Shell() {
  const [page, setPage] = useState<PageId>(pageFromLocation);
  // 设置页的当前页签提到 Shell 里：其它页面可能"直接跳到 Java"（崩溃结论、意外退出弹窗）
  const [settingsTab, setSettingsTab] = useState<SettingsTabId>(settingsTabFromLocation);
  // 初次启动（或条款版本变更后）先过一遍服务条款：不做"静默同意"
  const [termsAccepted, setTermsAccepted] = useState(() => readTermsAccepted() !== "");

  // 页面内的跨页跳转（主页快捷入口、崩溃横幅「去诊断」等）
  useEffect(
    () =>
      onNavigate((target) => {
        if (target.tab) setSettingsTab(target.tab);
        setPage(target.page);
      }),
    [],
  );

  return (
    <div className="app">
        {!termsAccepted && <TermsGate onAccepted={() => setTermsAccepted(true)} />}
      {/* 背景层：壁纸（内置/本地/网络）+ 遮暗 + 模糊 */}
      <div className="app-bg" aria-hidden="true" />

      <div className="app-frame">
        <TitleBar />
        <div className="app-body">
          <NavRail page={page} onNavigate={setPage} />
          <main className="app-content">
            <div className="page-enter h-full">
              <ActivePage page={page} settingsTab={settingsTab} onSettingsTabChange={setSettingsTab} />
            </div>
          </main>
        </div>
      </div>

      {/* 游戏意外退出：全局挂一次，任何页面都能弹（切页不该让排查入口消失） */}
      <ExitReportGate />
    </div>
  );
}

function ActivePage({
  page,
  settingsTab,
  onSettingsTabChange,
}: {
  page: PageId;
  settingsTab: SettingsTabId;
  onSettingsTabChange: (tab: SettingsTabId) => void;
}) {
  if (page === "settings") {
    return <Settings tab={settingsTab} onTabChange={onSettingsTabChange} />;
  }
  const Page = PAGES[page];
  return <Page />;
}

// ---------------------------------------------------------------------------
//  标题栏：品牌 + 页面标题 + Core 状态 + 窗口控制
// ---------------------------------------------------------------------------

function TitleBar() {
  const win = getCurrentWindow();
  const { core, coreError, reconnect } = useStore();
  const notify = useSnackbar();

  const state = coreError ? "error" : core?.running ? "online" : "connecting";

  return (
    <header className="title-bar" data-tauri-drag-region>
      <div className="brand" data-tauri-drag-region>
        <span className="brand-mark">
          <Logo size={18} />
        </span>
        <span className="brand-name">Dendrite Launcher</span>
      </div>

      <AccountCapsule />

      <div className="title-bar-drag" data-tauri-drag-region />

      <button
        type="button"
        className={`core-pill core-${state}`}
        title={
          coreError
            ? `Core 连接失败：${coreError}（点击重试）`
            : core?.running
              ? `Core ${core.coreVersion} 已连接 · PID ${core.pid}`
              : "正在连接 Core…"
        }
        onClick={() =>
          void reconnect().then(() => notify("已尝试重新连接 Core"))
        }
      >
        <span className="core-dot" />
        {state === "online" ? "Core 已连接" : state === "error" ? "Core 未连接" : "连接中…"}
      </button>

      <div className="window-controls">
        <button
          type="button"
          aria-label="最小化"
          title="最小化"
          className="window-btn"
          onClick={() => void win.minimize()}
        >
          <Icon name="minimize" size={13} />
        </button>
        <button
          type="button"
          aria-label="最大化"
          title="最大化"
          className="window-btn"
          onClick={() => void win.toggleMaximize()}
        >
          <Icon name="maximize" size={13} />
        </button>
        <button
          type="button"
          aria-label="关闭"
          title="关闭"
          className="window-btn danger"
          onClick={() => void win.close()}
        >
          <Icon name="close" size={13} />
        </button>
      </div>
    </header>
  );
}

// ---------------------------------------------------------------------------
//  导航侧栏（HMCL 的左栏结构：主导航分组 + 工具分组）
// ---------------------------------------------------------------------------

/**
 * 标题栏左上角的账户胶囊。
 *
 * 之前账户入口出现了两次（侧栏底部胶囊 + 主页迷你卡），既啰嗦又抢焦点。
 * 现在只保留这一个，放在左上角：头部区域一眼能看到"当前是谁在玩"，
 * 换账户也只需要点一下。位置符合"标签栏即身份区"的习惯。
 */
function AccountCapsule() {
  const { activeAccount } = useStore();
  const notify = useSnackbar();

  return (
    <button
      type="button"
      className="title-account"
      title={activeAccount
        ? `当前账户：${activeAccount.username}（${accountKindLabel(activeAccount.kind)}）· 点击管理`
        : "尚未登录，点击添加账户"}
      onClick={() => {
        navigate("accounts");
        notify(activeAccount ? "已打开账户管理" : "去添加一个账户");
      }}
    >
      <span className="title-account-avatar">
        {activeAccount ? (
          <PlayerHead size={32} skinUrl={activeAccount.skinUrl} />
        ) : (
          // 未登录时不画头像：没有皮肤会渲染成一块棕色占位块，看着像贴图丢了
          <span className="title-account-avatar-empty" aria-hidden="true">
            <Icon name="user" size={16} />
          </span>
        )}
      </span>
      <span className="title-account-name">{activeAccount?.username ?? "未登录"}</span>
    </button>
  );
}

function NavRail({ page, onNavigate }: { page: PageId; onNavigate: (page: PageId) => void }) {
  const { appearance } = useTheme();
  const labeled = appearance.navStyle === "labeled";

  const renderItem = (item: NavItem) => {
    const active = item.id === page;
    return (
      <button
        key={item.id}
        type="button"
        className={`nav-item${active ? " active" : ""}`}
        onClick={() => onNavigate(item.id)}
        aria-current={active ? "page" : undefined}
        title={labeled ? undefined : item.label}
      >
        <span className="nav-indicator" />
        <span className="nav-icon">
          <Icon name={item.icon} size={labeled ? 19 : 21} />
        </span>
        {labeled && <span className="nav-label">{item.label}</span>}
      </button>
    );
  };

  return (
    <aside className={`nav-rail ${labeled ? "nav-labeled" : "nav-compact"}`}>
      <nav className="nav-group">{NAV_MAIN.map(renderItem)}</nav>

      <div className="nav-sep" />

      <nav className="nav-group">{NAV_TOOLS.map(renderItem)}</nav>

      <div className="nav-flex" />

      {/* 关于固定在侧栏底部：说明性内容进关于页，不占主功能区的位置 */}
      <div className="nav-sep" />

      <nav className="nav-group">{renderItem(NAV_ABOUT)}{renderItem(NAV_TERMS)}</nav>

      {/* 账户入口统一放在标题栏左上角（见 TitleBar），这里不再重复出现 */}
    </aside>
  );
}

function accountKindLabel(kind: string | undefined): string {
  switch (kind) {
    case "offline":
      return "离线账户";
    case "microsoft":
      return "微软账户";
    case "external":
      return "外置账户";
    default:
      return "点击添加";
  }
}
