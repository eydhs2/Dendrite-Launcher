import { useEffect, useRef, useState } from "react";
import {
  addExternalAccount,
  addExternalServer,
  addOfflineAccount,
  getLauncherSettings,
  listExternalServers,
  openExternalUrl,
  refreshAccount,
  removeAccount,
  removeExternalServer,
  setActiveAccount,
  startMicrosoftLogin,
  type Account,
  type AuthEvent,
  type ExternalServer,
  type LauncherSettings,
  type MicrosoftLoginFlow,
} from "../api";
import { Icon } from "../icons";
import { navigate } from "../nav";
import { useStore } from "../state/store";
import { EmptyState as DesignEmptyState, PageShell, LoadingState, SectionHeader } from "../design";
import {
  Badge,
  Button,
  Card,
  IconButton,
  ListRow,
  TextField,
  useDialog,
  useSnackbar,
} from "../ui";
import { PlayerHead } from "../PlayerHead";

/**
 * 账户（对应 HMCL 账户页）：微软正版 + 离线账户 + 外置认证（authlib-injector）。
 * 令牌只在 Core 侧流转，界面永远看不到。
 *
 * 主次：整页只有一个填充主操作「微软正版登录」；离线账户是次按钮，
 * 添加认证服务器是文本动作——不再出现三个同权重的填色按钮。
 */
export default function Accounts() {
  const { accounts, reloadAccounts } = useStore();
  const [servers, setServers] = useState<ExternalServer[] | null>(null);
  const dialog = useDialog();
  const notify = useSnackbar();

  const loadServers = () => {
    void listExternalServers()
      .then(setServers)
      .catch(() => setServers([]));
  };

  // 初次加载外置服务器列表
  useEffect(() => {
    loadServers();
  }, []);

  const openAddOffline = () => {
    const state = { name: "" };
    dialog.showDialog({
      title: "添加离线账户",
      subtitle: "UUID 由用户名派生（与官方启动器/HMCL 规则一致），存档互通。",
      width: 480,
      children: (
        <div className="dialog-form">
          <TextField
            label="用户名"
            autoFocus
            defaultValue={state.name}
            onChange={(event) => (state.name = event.target.value)}
            icon="user"
          />
        </div>
      ),
      actions: [
        { label: "取消", variant: "text" },
        {
          label: "添加",
          icon: "plus",
          autoFocus: true,
          onClick: () => {
            const name = state.name.trim();
            if (!name) {
              notify("用户名不能为空", "error");
              return;
            }
            void addOfflineAccount(name)
              .then(() => {
                notify(`已添加 ${name}`);
                void reloadAccounts();
              })
              .catch((error) => notify(`添加失败：${String(error)}`, "error"));
          },
        },
      ],
    });
  };

  const openAddServer = () => {
    const state = { root: "", name: "" };
    dialog.showDialog({
      title: "添加外置认证服务器",
      subtitle: "填入 Yggdrasil API Root（authlib-injector 服务器的 yggdrasil 接口地址）。",
      width: 480,
      children: (
        <div className="dialog-form">
          <TextField
            label="API Root"
            placeholder="https://example.com/api/yggdrasil"
            autoFocus
            defaultValue={state.root}
            onChange={(event) => (state.root = event.target.value)}
            icon="globe"
          />
          <TextField
            label="显示名（可选）"
            placeholder="留空自动读取服务器名称"
            defaultValue={state.name}
            onChange={(event) => (state.name = event.target.value)}
          />
          <p className="dialog-help">登记时会联网探测服务器元数据；之后即可用该服务器的账号登录。</p>
        </div>
      ),
      actions: [
        { label: "取消", variant: "text" },
        {
          label: "登记服务器",
          icon: "server",
          autoFocus: true,
          onClick: () => {
            const root = state.root.trim();
            if (!/^https?:\/\//.test(root)) {
              notify("请输入以 http(s):// 开头的 API Root", "error");
              return;
            }
            void addExternalServer(root, state.name.trim() || undefined)
              .then((server) => {
                notify(`已登记 ${server.name}`);
                loadServers();
              })
              .catch((error) => notify(`登记失败：${String(error)}`, "error"));
          },
        },
      ],
    });
  };

  /**
   * 微软正版登录向导。
   *
   * 旧实现的「打开页面 → 复制地址栏 → 粘贴回来」已被微软拦停（授权后会停在
   * "你已进入一个通常不会显示的页面"警告页），所以现在走自建 Azure 应用的标准 OAuth：
   * 本机回调（默认）或设备码，用户全程不需要复制任何东西。
   *
   * 没配置 Azure 应用 ID 时不假装能登：直接告诉用户怎么弄，并给一个跳转按钮。
   */
  const openMicrosoftLogin = () => {
    const close = dialog.showDialog({
      title: "微软正版登录",
      subtitle: "标准 OAuth 两种流程：浏览器登录完成后自动回到启动器，不用复制任何东西。",
      width: 560,
      children: (
        <MicrosoftLoginWizard
          onSuccess={(account) => {
            notify(`欢迎，${account.username}`);
            void reloadAccounts();
            close();
          }}
        />
      ),
      actions: [{ label: "关闭", variant: "text" }],
    });
  };

  const openLogin = (server: ExternalServer) => {
    const state = { username: "", password: "" };
    dialog.showDialog({
      title: `登录 ${server.name}`,
      subtitle: server.apiRoot,
      width: 480,
      children: (
        <div className="dialog-form">
          <TextField
            label="用户名 / 邮箱"
            autoFocus
            defaultValue={state.username}
            onChange={(event) => (state.username = event.target.value)}
            icon="user"
          />
          <TextField
            label="密码"
            type="password"
            defaultValue={state.password}
            onChange={(event) => (state.password = event.target.value)}
            icon="key"
          />
          <p className="dialog-help">
            密码只发送给该服务器（Yggdrasil authenticate）；令牌由 Core 保管，界面不会显示。
            没有账号？
            <a className="selectable" href={server.registerUrl} target="_blank" rel="noreferrer">
              前往注册
            </a>
          </p>
        </div>
      ),
      actions: [
        { label: "取消", variant: "text" },
        {
          label: "登录",
          icon: "key",
          autoFocus: true,
          onClick: () => {
            if (!state.username.trim() || !state.password) {
              notify("请填写用户名与密码", "error");
              return;
            }
            void addExternalAccount(server.apiRoot, state.username.trim(), state.password)
              .then((account) => {
                notify(`欢迎，${account.username}`);
                void reloadAccounts();
              })
              .catch((error) => notify(`登录失败：${String(error)}`, "error"));
          },
        },
      ],
    });
  };

  return (
    <PageShell
      title="账户"
      subtitle="微软正版、离线账户与 authlib-injector 外置认证；令牌只在 Core 内，界面永远看不到。"
      actions={
        <>
          <Button variant="text" icon="server" onClick={openAddServer}>
            添加认证服务器
          </Button>
          <Button variant="outlined" icon="user" onClick={openAddOffline}>
            添加离线账户
          </Button>
          <Button variant="filled" icon="shield" onClick={openMicrosoftLogin}>
            微软正版登录
          </Button>
        </>
      }
    >
      <div className="accounts-layout">
        <section className="accounts-section">
          <SectionHeader
            title="账户列表"
            count={accounts.length > 0 ? String(accounts.length) : undefined}
            subtitle="当前使用的账户决定启动游戏时的身份与皮肤。"
          />
          <Card>
            {accounts.length === 0 ? (
              <DesignEmptyState
                title="还没有账户"
                description="用微软账号登录可用正版皮肤与联机；不想登录就加一个离线账户，存档与联机都不受影响。"
                action={
                  <Button variant="filled" icon="shield" onClick={openMicrosoftLogin}>
                    微软正版登录
                  </Button>
                }
                secondaryAction={
                  <Button variant="text" icon="user" onClick={openAddOffline}>
                    添加离线账户
                  </Button>
                }
              />
            ) : (
              <div className="account-list">
                {accounts.map((account) => (
                  <AccountRow
                    key={account.accountId}
                    account={account}
                    onChanged={() => void reloadAccounts()}
                    onRefresh={async () => {
                      try {
                        await refreshAccount(account.accountId);
                        notify(`已刷新 ${account.username} 的令牌`);
                        void reloadAccounts();
                      } catch (error) {
                        notify(`刷新失败：${String(error)}`, "error");
                      }
                    }}
                  />
                ))}
              </div>
            )}
          </Card>
        </section>

        <section className="accounts-section">
          <SectionHeader
            title="外置认证服务器"
            count={servers && servers.length > 0 ? String(servers.length) : undefined}
            subtitle="authlib-injector 站点（如 LittleSkin）：登记后可用该站账号登录。"
          />
          <Card>
            {servers === null && <LoadingState label="正在读取已登记的认证服务器…" rows={2} />}
            {servers !== null && servers.length === 0 && (
              <DesignEmptyState
                title="尚未登记服务器"
                description="把 LittleSkin 等外置认证站的 API Root 登记到这里，就能用该站账号登录。"
                action={
                  <Button variant="outlined" icon="server" onClick={openAddServer}>
                    添加认证服务器
                  </Button>
                }
              />
            )}
            {servers !== null && servers.length > 0 && (
              <div className="account-list">
                {servers.map((server) => (
                  <ListRow
                    key={server.serverId}
                    icon={<Icon name="server" size={20} />}
                    title={
                      <span className="server-title">
                        {server.name}
                        {server.reachable ? (
                          <Badge tone="success">可达</Badge>
                        ) : (
                          <Badge tone="danger">不可达</Badge>
                        )}
                      </span>
                    }
                    subtitle={<span className="mono">{server.apiRoot}</span>}
                    trailing={
                      <span className="row-actions">
                        <Button variant="text" icon="key" onClick={() => openLogin(server)}>
                          登录
                        </Button>
                        <IconButton
                          icon="trash"
                          label="移除服务器"
                          onClick={() =>
                            void dialog
                              .confirm({
                                title: `移除 ${server.name}`,
                                message: "只移除登记信息，不影响已登录的账户。",
                                confirmLabel: "移除",
                                danger: true,
                              })
                              .then((yes) => {
                                if (yes) {
                                  void removeExternalServer(server.serverId).then(() => loadServers());
                                }
                              })
                          }
                        />
                      </span>
                    }
                  />
                ))}
              </div>
            )}
          </Card>
        </section>
      </div>
    </PageShell>
  );
}

/**
 * 微软登录向导（自管理状态机）。
 *
 * 状态：checking（查设置里有没有 client id）→ idle（选方式）→ running（等授权）
 * → done / failed。所有步骤都从 Core 的登录流里来，前端不猜。
 */
function MicrosoftLoginWizard({ onSuccess }: { onSuccess: (account: Account) => void }) {
  const notify = useSnackbar();
  const [settings, setSettings] = useState<LauncherSettings | null>(null);
  const [checking, setChecking] = useState(true);
  const [flow, setFlow] = useState<MicrosoftLoginFlow>("loopback");
  const [phase, setPhase] = useState<"idle" | "running" | "failed">("idle");
  const [status, setStatus] = useState("准备就绪，点「开始登录」会打开浏览器。");
  const [browserUrl, setBrowserUrl] = useState("");
  const [userCode, setUserCode] = useState("");
  const [verifyUri, setVerifyUri] = useState("");
  const [error, setError] = useState("");
  const startedRef = useRef(false);

  useEffect(() => {
    let alive = true;
    void getLauncherSettings()
      .then((value) => {
        if (alive) setSettings(value);
      })
      .catch(() => {
        if (alive) setSettings(null);
      })
      .finally(() => {
        if (alive) setChecking(false);
      });
    return () => {
      alive = false;
    };
  }, []);

  const configured = settings?.microsoftClientConfigured ?? false;

  const handleEvent = (event: AuthEvent) => {
    switch (event.kind) {
      case "browser":
        setBrowserUrl(event.url ?? "");
        setStatus("已在浏览器打开微软登录页：登录完成后会自动回到启动器，不用复制任何东西。");
        if (event.url) {
          void openExternalUrl(event.url).catch(() =>
            notify("没能自动打开浏览器，请手动点「重新打开」", "error"),
          );
        }
        break;
      case "deviceCode":
        setUserCode(event.userCode ?? "");
        setVerifyUri(event.verificationUri ?? "");
        setStatus(`在浏览器里打开下面的地址，输入代码 ${event.userCode ?? ""}。`);
        if (event.verificationUri) {
          void openExternalUrl(event.verificationUri).catch(() => {});
        }
        break;
      case "progress":
        setStatus(event.message ?? "正在登录…");
        break;
      case "account":
        if (event.account) {
          setPhase("idle");
          setStatus("登录成功。");
          onSuccess(event.account);
        }
        break;
      case "error":
        setPhase("failed");
        setError(event.errorMessage ?? event.message ?? "登录失败");
        break;
      default:
        break;
    }
  };

  const begin = () => {
    if (startedRef.current) return;
    startedRef.current = true;
    setPhase("running");
    setError("");
    setUserCode("");
    setBrowserUrl("");
    setStatus(flow === "deviceCode" ? "正在获取设备码…" : "正在启动本机回调端口…");
    void startMicrosoftLogin({ flow, timeoutSeconds: 300 }, handleEvent).catch((e) => {
      startedRef.current = false;
      setPhase("failed");
      setError(String(e));
    });
  };

  if (checking) {
    return (
      <div className="msa-wizard">
        <LoadingState label="正在读取登录配置…" rows={2} />
      </div>
    );
  }

  if (!configured) {
    return (
      <div className="msa-wizard">
        <div className="banner banner-warning">
          <Icon name="key" size={16} />
          <span>
            还没有配置 Azure 应用 ID。微软已经拦停「借别家启动器 client id + 手动粘贴授权码」的旧做法，
            所以现在必须用你自己的应用；而自建应用又要 Xbox 开发者计划获批才能登录 Minecraft。
          </span>
        </div>
        <div className="msa-section-title">注册一个 Azure 应用（6 步）</div>
        <ol className="msa-steps">
          <li>
            打开 <code className="selectable">portal.azure.com</code> → 「Microsoft Entra ID」→
            「应用注册」→「新注册」。
          </li>
          <li>
            支持的账户类型选最后一个：<strong>仅个人 Microsoft 账户</strong>
            （选错会拿不到 Xbox 身份）。
          </li>
          <li>
            重定向 URI 平台选 <strong>「移动和桌面应用程序」</strong>，填
            <code className="selectable"> http://localhost </code>。
          </li>
          <li>
            「身份验证」页把 <strong>「允许公共客户端流」</strong> 勾上（不勾会回
            AADSTS7000218）。
          </li>
          <li>
            <strong>申请 Xbox 开发者计划（ID@Xbox）并通过</strong> —— 这一步才决定
            <code>XboxLive.signin</code> 能不能用；没获批时登录会止步于
            <code> 403 Invalid app registration</code>。
          </li>
          <li>把「应用程序(客户端) ID」这串 GUID 填到 设置 → 账户。</li>
        </ol>
        <div className="msa-links">
          <Button
            variant="outlined"
            icon="external"
            onClick={() =>
              void openExternalUrl("https://developer.microsoft.com/games/publish").catch(() => {})
            }
          >
            Xbox 开发者计划
          </Button>
          <Button
            variant="text"
            icon="external"
            onClick={() => void openExternalUrl("https://aka.ms/AppRegInfo").catch(() => {})}
          >
            应用注册说明
          </Button>
          <Button
            variant="text"
            icon="external"
            onClick={() => void openExternalUrl("https://portal.azure.com").catch(() => {})}
          >
            Azure 门户
          </Button>
        </div>
        <div className="msa-foot">
          <span className="msa-note">
            在获批之前，离线账户与外置认证（LittleSkin 等）照常可用 —— 只是没有正版皮肤。
          </span>
          <Button icon="settings" onClick={() => navigate({ page: "settings", tab: "accounts" })}>
            去设置里填写
          </Button>
        </div>
      </div>
    );
  }

  return (
    <div className="msa-wizard">
      <div className="msa-flow-picker">
        <button
          type="button"
          className={`msa-flow${flow === "loopback" ? " active" : ""}`}
          aria-pressed={flow === "loopback"}
          onClick={() => setFlow("loopback")}
          disabled={phase === "running"}
        >
          <span className="msa-flow-title">
            <Icon name="globe" size={16} /> 本机自动回调（推荐）
          </span>
          <span className="msa-flow-hint">浏览器登录完自动回来，不用抄任何东西</span>
        </button>
        <button
          type="button"
          className={`msa-flow${flow === "deviceCode" ? " active" : ""}`}
          aria-pressed={flow === "deviceCode"}
          onClick={() => setFlow("deviceCode")}
          disabled={phase === "running"}
        >
          <span className="msa-flow-title">
            <Icon name="key" size={16} /> 设备码
          </span>
          <span className="msa-flow-hint">浏览器里输一次短码；本机回调被拦时用这个</span>
        </button>
      </div>

      {phase === "running" && (
        <div className="msa-running">
          <span className="spinner" />
          <span className="msa-running-text">{status}</span>
        </div>
      )}

      {userCode && (
        <div className="msa-code">
          <span className="msa-code-label">在浏览器里输入这个代码</span>
          <code className="msa-code-value selectable tabular">{userCode}</code>
          <div className="msa-links">
            <Button
              variant="outlined"
              icon="copy"
              onClick={() => {
                void navigator.clipboard
                  ?.writeText(userCode)
                  .then(() => notify("设备码已复制"))
                  .catch(() => notify("复制失败，请手动选择文本", "error"));
              }}
            >
              复制代码
            </Button>
            {verifyUri && (
              <Button
                variant="text"
                icon="external"
                onClick={() => void openExternalUrl(verifyUri).catch(() => {})}
              >
                打开 {verifyUri.replace(/^https?:\/\//, "")}
              </Button>
            )}
          </div>
        </div>
      )}

      {browserUrl && (
        <div className="msa-url">
          <span className="msa-code-label">登录页地址（没自动打开就点右边）</span>
          <code className="selectable">{browserUrl}</code>
          <div className="msa-links">
            <Button
              variant="text"
              icon="external"
              onClick={() => void openExternalUrl(browserUrl).catch(() => {})}
            >
              重新打开
            </Button>
          </div>
        </div>
      )}

      {phase === "failed" && (
        <div className="banner banner-error">
          <Icon name="error" size={16} />
          <span>{error}</span>
        </div>
      )}

      {phase === "failed" && /Xbox 开发者|app registration|应用 ID 不被微软|未被批准/i.test(error) && (
        <div className="msa-links">
          <Button
            variant="text"
            icon="external"
            onClick={() =>
              void openExternalUrl("https://developer.microsoft.com/games/publish").catch(() => {})
            }
          >
            去看 Xbox 开发者计划
          </Button>
          <Button
            variant="text"
            icon="external"
            onClick={() => void openExternalUrl("https://aka.ms/AppRegInfo").catch(() => {})}
          >
            应用注册说明
          </Button>
        </div>
      )}

      <div className="msa-foot">
        <span className="msa-note">
          {phase === "running"
            ? "等待浏览器完成授权…（最多等 5 分钟）"
            : "令牌只保存在本机 Core 内，界面永远看不到；登录后长期无需重复登录，到期会自动续期。"}
        </span>
        <Button
          icon={phase === "failed" ? "refresh" : "play"}
          disabled={phase === "running"}
          onClick={() => {
            if (phase === "running") return;
            setPhase("idle");
            startedRef.current = false;
            begin();
          }}
        >
          {phase === "failed" ? "重试" : "开始登录"}
        </Button>
      </div>
    </div>
  );
}

const KIND_LABELS: Record<string, string> = {
  offline: "离线",
  microsoft: "微软",
  external: "外置",
};

function AccountRow({
  account,
  onChanged,
  onRefresh,
}: {
  account: Account;
  onChanged: () => void;
  onRefresh: () => void | Promise<void>;
}) {
  const notify = useSnackbar();
  const dialog = useDialog();

  return (
    <div className={`account-row${account.isActive ? " active" : ""}`}>
      <span className="account-row-avatar">
        <PlayerHead size={40} skinUrl={account.skinUrl} />
      </span>
      <span className="account-row-main">
        <span className="account-row-name">
          {account.username}
          {account.isActive && <Badge tone="primary">当前使用</Badge>}
          {!account.tokenValid && <Badge tone="danger">令牌失效</Badge>}
        </span>
        <span className="account-row-meta">
          {KIND_LABELS[account.kind] ?? account.kind}
          {account.serverName && ` · ${account.serverName}`} · UUID{" "}
          <span className="mono selectable">{account.uuid}</span>
        </span>
      </span>
      <span className="account-row-actions">
        {!account.isActive && (
          <Button
            variant="text"
            icon="check"
            onClick={() =>
              void setActiveAccount(account.accountId)
                .then(onChanged)
                .then(() => notify(`已切换到 ${account.username}`))
                .catch((error) => notify(`切换失败：${String(error)}`, "error"))
            }
          >
            设为主用
          </Button>
        )}
        {account.kind !== "offline" && (
          <IconButton icon="refresh" label="刷新令牌" onClick={() => void onRefresh()} />
        )}
        <IconButton
          icon="trash"
          label="移除"
          onClick={() =>
            void dialog
              .confirm({
                title: `移除账户 ${account.username}`,
                message: "只移除启动器里的登录信息，不影响服务器上的账号。",
                confirmLabel: "移除",
                danger: true,
              })
              .then((yes) => {
                if (yes) {
                  void removeAccount(account.accountId)
                    .then(onChanged)
                    .catch((error) => notify(`移除失败：${String(error)}`, "error"));
                }
              })
          }
        />
      </span>
    </div>
  );
}
