import { useEffect, useRef, useState } from "react";
import {
  addExternalAccount,
  addExternalServer,
  addOfflineAccount,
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
  type MicrosoftLoginFlow,
} from "../api";
import { Icon } from "../icons";
import { useStore } from "../state/store";
import {
  ACCOUNT_ROW_AVATAR_SIZE,
  AccountAvatar,
  EmptyState as DesignEmptyState,
  PageShell,
  LoadingState,
  SectionHeader,
} from "../design";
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
import { t, type MessageKey } from "../i18n";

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
      title: t("accounts.addOfflineAccount"),
      subtitle: t("accounts.theUuidIsDerivedFrom"),
      width: 480,
      children: (
        <div className="dialog-form">
          <TextField
            label={t("accounts.username")}
            autoFocus
            defaultValue={state.name}
            onChange={(event) => (state.name = event.target.value)}
            icon="user"
          />
        </div>
      ),
      actions: [
        { label: t("accounts.cancel"), variant: "text" },
        {
          label: t("accounts.add"),
          icon: "plus",
          autoFocus: true,
          onClick: () => {
            const name = state.name.trim();
            if (!name) {
              notify(t("accounts.usernameCanTBeEmpty"), "error");
              return;
            }
            void addOfflineAccount(name)
              .then(() => {
                notify(t("accounts.added", { name: name }));
                void reloadAccounts();
              })
              .catch((error) => notify(t("accounts.couldnTAdd", { value: String(error) }), "error"));
          },
        },
      ],
    });
  };

  const openAddServer = () => {
    const state = { root: "", name: "" };
    dialog.showDialog({
      title: t("accounts.addExternalAuthServer"),
      subtitle: t("accounts.yggdrasilApiRootTheAuthlib"),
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
            label={t("accounts.displayNameOptional")}
            placeholder={t("accounts.leaveBlankToReadThe")}
            defaultValue={state.name}
            onChange={(event) => (state.name = event.target.value)}
          />
          <p className="dialog-help">{t("accounts.registeringProbesTheServerMetadata")}</p>
        </div>
      ),
      actions: [
        { label: t("accounts.cancel"), variant: "text" },
        {
          label: t("accounts.registerServer"),
          icon: "server",
          autoFocus: true,
          onClick: () => {
            const root = state.root.trim();
            if (!/^https?:\/\//.test(root)) {
              notify(t("accounts.enterAnApiRootStarting"), "error");
              return;
            }
            void addExternalServer(root, state.name.trim() || undefined)
              .then((server) => {
                notify(t("accounts.registered", { name: server.name }));
                loadServers();
              })
              .catch((error) => notify(t("accounts.registrationFailed", { value: String(error) }), "error"));
          },
        },
      ],
    });
  };

  /**
   * 微软正版登录向导。
   *
   * 默认直接用 Dendrite 自己的、已获 Mojang AppID allow list 批准的公共客户端：
   * 没有"先配置 Azure 应用 ID"这道前置条件，用户点开就能登录。
   * 两条标准 OAuth 流程二选一：本机回调（默认，浏览器登录完自动回来）或设备码。
   * 自定义客户端 ID 收在折叠的高级项里（填了只对本次登录生效，清空回内置）。
   */
  const openMicrosoftLogin = () => {
    const close = dialog.showDialog({
      title: t("accounts.microsoftSignIn"),
      subtitle: t("accounts.twoStandardOauthFlowsThe"),
      width: 560,
      children: (
        <MicrosoftLoginWizard
          onSuccess={(account) => {
            notify(t("accounts.welcome", { username: account.username }));
            void reloadAccounts();
            close();
          }}
        />
      ),
      actions: [{ label: t("accounts.close"), variant: "text" }],
    });
  };

  const openLogin = (server: ExternalServer) => {
    const state = { username: "", password: "" };
    dialog.showDialog({
      title: t("accounts.signInTo", { name: server.name }),
      subtitle: server.apiRoot,
      width: 480,
      children: (
        <div className="dialog-form">
          <TextField
            label={t("accounts.usernameEmail")}
            autoFocus
            defaultValue={state.username}
            onChange={(event) => (state.username = event.target.value)}
            icon="user"
          />
          <TextField
            label={t("accounts.password")}
            type="password"
            defaultValue={state.password}
            onChange={(event) => (state.password = event.target.value)}
            icon="key"
          />
          <p className="dialog-help">
            {t("accounts.thePasswordIsSentOnly")}
            <a className="selectable" href={server.registerUrl} target="_blank" rel="noreferrer">
              {t("accounts.signUp")}
            </a>
          </p>
        </div>
      ),
      actions: [
        { label: t("accounts.cancel"), variant: "text" },
        {
          label: t("accounts.signIn"),
          icon: "key",
          autoFocus: true,
          onClick: () => {
            if (!state.username.trim() || !state.password) {
              notify(t("accounts.enterAUsernameAndPassword"), "error");
              return;
            }
            void addExternalAccount(server.apiRoot, state.username.trim(), state.password)
              .then((account) => {
                notify(t("accounts.welcome", { username: account.username }));
                void reloadAccounts();
              })
              .catch((error) => notify(t("accounts.signInFailed", { value: String(error) }), "error"));
          },
        },
      ],
    });
  };

  return (
    <PageShell
      title={t("accounts.accounts")}
      subtitle={t("accounts.microsoftOfflineAndExternalAuth")}
      actions={
        <>
          <Button variant="text" icon="server" onClick={openAddServer}>
            {t("accounts.addAuthServer")}
          </Button>
          <Button variant="outlined" icon="user" onClick={openAddOffline}>
            {t("accounts.addOfflineAccount")}
          </Button>
          <Button variant="filled" icon="shield" onClick={openMicrosoftLogin}>
            {t("accounts.microsoftSignIn")}
          </Button>
        </>
      }
    >
      <div className="accounts-layout">
        <section className="accounts-section">
          <SectionHeader
            title={t("accounts.accountList")}
            count={accounts.length > 0 ? String(accounts.length) : undefined}
            subtitle={t("accounts.theActiveAccountDeterminesYour")}
          />
          <Card>
            {accounts.length === 0 ? (
              <DesignEmptyState
                title={t("accounts.noAccountsYet")}
                description={t("accounts.aMicrosoftAccountGivesOfficial")}
                action={
                  <Button variant="filled" icon="shield" onClick={openMicrosoftLogin}>
                    {t("accounts.microsoftSignIn")}
                  </Button>
                }
                secondaryAction={
                  <Button variant="text" icon="user" onClick={openAddOffline}>
                    {t("accounts.addOfflineAccount")}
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
                        notify(t("accounts.refreshedTheTokenFor", { username: account.username }));
                        void reloadAccounts();
                      } catch (error) {
                        notify(t("accounts.refreshFailed", { value: String(error) }), "error");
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
            title={t("accounts.externalAuthServers")}
            count={servers && servers.length > 0 ? String(servers.length) : undefined}
            subtitle={t("accounts.authlibInjectorSitesEG")}
          />
          <Card>
            {servers === null && <LoadingState label={t("accounts.loadingRegisteredAuthServers")} rows={2} />}
            {servers !== null && servers.length === 0 && (
              <DesignEmptyState
                title={t("accounts.noServersRegistered")}
                description={t("accounts.registerTheApiRootOf")}
                action={
                  <Button variant="outlined" icon="server" onClick={openAddServer}>
                    {t("accounts.addAuthServer")}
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
                          <Badge tone="success">{t("accounts.reachable")}</Badge>
                        ) : (
                          <Badge tone="danger">{t("accounts.unreachable")}</Badge>
                        )}
                      </span>
                    }
                    subtitle={<span className="mono">{server.apiRoot}</span>}
                    trailing={
                      <span className="row-actions">
                        <Button variant="text" icon="key" onClick={() => openLogin(server)}>
                          {t("accounts.signIn")}
                        </Button>
                        <IconButton
                          icon="trash"
                          label={t("accounts.removeServer")}
                          onClick={() =>
                            void dialog
                              .confirm({
                                title: t("accounts.remove", { name: server.name }),
                                message: t("accounts.removesTheRegistrationOnlySigned"),
                                confirmLabel: t("accounts.remove2"),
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
 * 状态：idle（选方式/可选自定义 ID）→ running（等授权）→ done / failed。
 * 默认用 Core 内置的、已获 Mojang 批准的 AppID——这里**不再读取/校验任何"已配置"状态**，
 * 也就没有"先去设置里填 Azure 应用 ID"的阻塞步骤。所有流程事实都从 Core 的登录流里来。
 */
function MicrosoftLoginWizard({ onSuccess }: { onSuccess: (account: Account) => void }) {
  const notify = useSnackbar();
  const [flow, setFlow] = useState<MicrosoftLoginFlow>("loopback");
  const [phase, setPhase] = useState<"idle" | "running" | "failed">("idle");
  const [status, setStatus] = useState(t("accounts.readyClickingStartSignIn"));
  const [browserUrl, setBrowserUrl] = useState("");
  const [userCode, setUserCode] = useState("");
  const [verifyUri, setVerifyUri] = useState("");
  /** 可选覆盖：空 = 用内置已批准 AppID；填了只在本次登录里传给 Core。 */
  const [customClientId, setCustomClientId] = useState("");
  const [showCustomClientId, setShowCustomClientId] = useState(false);
  const [error, setError] = useState("");
  const startedRef = useRef(false);

  const handleEvent = (event: AuthEvent) => {
    switch (event.kind) {
      case "browser":
        setBrowserUrl(event.url ?? "");
        setStatus(t("accounts.openedTheMicrosoftSignIn"));
        if (event.url) {
          void openExternalUrl(event.url).catch(() =>
            notify(t("accounts.couldnTOpenTheBrowser"), "error"),
          );
        }
        break;
      case "deviceCode":
        setUserCode(event.userCode ?? "");
        setVerifyUri(event.verificationUri ?? "");
        setStatus(t("accounts.openTheAddressBelowIn", { value: event.userCode ?? "" }));
        if (event.verificationUri) {
          void openExternalUrl(event.verificationUri).catch(() => {});
        }
        break;
      case "progress":
        setStatus(event.message ?? t("accounts.signingIn"));
        break;
      case "account":
        if (event.account) {
          setPhase("idle");
          setStatus(t("accounts.signedIn"));
          onSuccess(event.account);
        }
        break;
      case "error":
        setPhase("failed");
        setError(event.errorMessage ?? event.message ?? t("accounts.signInFailed2"));
        break;
      default:
        break;
    }
  };

  const begin = () => {
    if (startedRef.current) return;
    const override = customClientId.trim();
    if (override && !/^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/.test(override)) {
      setPhase("failed");
      setError(t("accounts.customClientIdInvalid"));
      return;
    }
    startedRef.current = true;
    setPhase("running");
    setError("");
    setUserCode("");
    setBrowserUrl("");
    setStatus(flow === "deviceCode" ? t("accounts.gettingADeviceCode") : t("accounts.startingTheLocalCallbackPort"));
    void startMicrosoftLogin({
      flow,
      clientId: override || undefined,
      timeoutSeconds: 300,
    }, handleEvent).catch((e) => {
      startedRef.current = false;
      setPhase("failed");
      setError(String(e));
    });
  };

  return (
    <div className="msa-wizard">
      {/* 默认就是已获批的官方客户端：没有"先去配置"这一步 */}
      <div className="banner banner-info">
        <Icon name="shield" size={16} />
        <span>{t("accounts.builtInApprovedClient")}</span>
      </div>

      <div className="msa-flow-picker">
        <button
          type="button"
          className={`msa-flow${flow === "loopback" ? " active" : ""}`}
          aria-pressed={flow === "loopback"}
          onClick={() => setFlow("loopback")}
          disabled={phase === "running"}
        >
          <span className="msa-flow-title">
            <Icon name="globe" size={16} /> {t("accounts.localCallbackRecommended")}
          </span>
          <span className="msa-flow-hint">{t("accounts.returnsAutomaticallyAfterBrowserSign")}</span>
        </button>
        <button
          type="button"
          className={`msa-flow${flow === "deviceCode" ? " active" : ""}`}
          aria-pressed={flow === "deviceCode"}
          onClick={() => setFlow("deviceCode")}
          disabled={phase === "running"}
        >
          <span className="msa-flow-title">
            <Icon name="key" size={16} /> {t("accounts.deviceCode")}
          </span>
          <span className="msa-flow-hint">{t("accounts.enterAShortCodeIn")}</span>
        </button>
      </div>

      {/* 高级项默认折叠：内置 AppID 已经够用，只有自定义/调试时才需要展开 */}
      <button
        type="button"
        className="chip chip-action"
        aria-expanded={showCustomClientId}
        disabled={phase === "running"}
        onClick={() => setShowCustomClientId((shown) => !shown)}
      >
        {t("accounts.useCustomClientId")}
      </button>
      {showCustomClientId && (
        <div className="msa-advanced">
          <TextField
            label={t("accounts.customClientIdLabel")}
            placeholder="00000000-0000-0000-0000-000000000000"
            value={customClientId}
            onChange={(event) => setCustomClientId(event.target.value)}
            icon="key"
            disabled={phase === "running"}
          />
          <p className="dialog-help">{t("accounts.customClientIdHint")}</p>
        </div>
      )}

      {phase === "running" && (
        <div className="msa-running">
          <span className="spinner" />
          <span className="msa-running-text">{status}</span>
        </div>
      )}

      {userCode && (
        <div className="msa-code">
          <span className="msa-code-label">{t("accounts.enterThisCodeInThe")}</span>
          <code className="msa-code-value selectable tabular">{userCode}</code>
          <div className="msa-links">
            <Button
              variant="outlined"
              icon="copy"
              onClick={() => {
                void navigator.clipboard
                  ?.writeText(userCode)
                  .then(() => notify(t("accounts.deviceCodeCopied")))
                  .catch(() => notify(t("accounts.copyFailedSelectTheText"), "error"));
              }}
            >
              {t("accounts.copyCode")}
            </Button>
            {verifyUri && (
              <Button
                variant="text"
                icon="external"
                onClick={() => void openExternalUrl(verifyUri).catch(() => {})}
              >
                {t("accounts.open2", { value: verifyUri.replace(/^https?:\/\//, "") })}
              </Button>
            )}
          </div>
        </div>
      )}

      {browserUrl && (
        <div className="msa-url">
          <span className="msa-code-label">{t("accounts.signInUrlUseThe")}</span>
          <code className="selectable">{browserUrl}</code>
          <div className="msa-links">
            <Button
              variant="text"
              icon="external"
              onClick={() => void openExternalUrl(browserUrl).catch(() => {})}
            >
              {t("accounts.reopen")}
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

      {phase === "failed"
        && customClientId.trim() !== ""
        && /allow list|app registration|AppID|应用 ID|未被批准|未获批/i.test(error) && (
        <div className="msa-links">
          <Button
            variant="text"
            icon="external"
            onClick={() => void openExternalUrl("https://aka.ms/mce-reviewappid").catch(() => {})}
          >
            {t("accounts.appRegistrationHelp")}
          </Button>
        </div>
      )}

      <div className="msa-foot">
        <span className="msa-note">
          {phase === "running"
            ? t("accounts.waitingForBrowserAuthorizationUp")
            : t("accounts.tokensAreKeptInThe")}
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
          {phase === "failed" ? t("accounts.retry") : t("accounts.startSignIn")}
        </Button>
      </div>
    </div>
  );
}

const KIND_LABELS: Record<string, MessageKey> = {
  offline: "accounts.kindOffline",
  microsoft: "accounts.kindMicrosoft",
  external: "accounts.kindExternal",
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
        <AccountAvatar account={account} size={ACCOUNT_ROW_AVATAR_SIZE} />
      </span>
      <span className="account-row-main">
        <span className="account-row-name">
          {account.username}
          {account.isActive && <Badge tone="primary">{t("accounts.inUse")}</Badge>}
          {!account.tokenValid && <Badge tone="danger">{t("accounts.tokenExpired")}</Badge>}
        </span>
        <span className="account-row-meta">
                  {KIND_LABELS[account.kind] ? t(KIND_LABELS[account.kind]) : account.kind}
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
                .then(() => notify(t("accounts.switchedTo", { username: account.username })))
                .catch((error) => notify(t("accounts.switchFailed", { value: String(error) }), "error"))
            }
          >
            {t("accounts.setAsActive")}
          </Button>
        )}
        {account.kind !== "offline" && (
          <IconButton icon="refresh" label={t("accounts.refreshToken")} onClick={() => void onRefresh()} />
        )}
        <IconButton
          icon="trash"
          label={t("accounts.remove2")}
          onClick={() =>
            void dialog
              .confirm({
                title: t("accounts.removeAccount", { username: account.username }),
                message: t("accounts.removesOnlyTheLauncherS"),
                confirmLabel: t("accounts.remove2"),
                danger: true,
              })
              .then((yes) => {
                if (yes) {
                  void removeAccount(account.accountId)
                    .then(onChanged)
                    .catch((error) => notify(t("accounts.removeFailed", { value: String(error) }), "error"));
                }
              })
          }
        />
      </span>
    </div>
  );
}
