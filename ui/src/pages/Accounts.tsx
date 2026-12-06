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
   * 旧实现的「打开页面 → 复制地址栏 → 粘贴回来」已被微软拦停（授权后会停在
   * "你已进入一个通常不会显示的页面"警告页），所以现在走自建 Azure 应用的标准 OAuth：
   * 本机回调（默认）或设备码，用户全程不需要复制任何东西。
   *
   * 没配置 Azure 应用 ID 时不假装能登：直接告诉用户怎么弄，并给一个跳转按钮。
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
 * 状态：checking（查设置里有没有 client id）→ idle（选方式）→ running（等授权）
 * → done / failed。所有步骤都从 Core 的登录流里来，前端不猜。
 */
function MicrosoftLoginWizard({ onSuccess }: { onSuccess: (account: Account) => void }) {
  const notify = useSnackbar();
  const [settings, setSettings] = useState<LauncherSettings | null>(null);
  const [checking, setChecking] = useState(true);
  const [flow, setFlow] = useState<MicrosoftLoginFlow>("loopback");
  const [phase, setPhase] = useState<"idle" | "running" | "failed">("idle");
  const [status, setStatus] = useState(t("accounts.readyClickingStartSignIn"));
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
    startedRef.current = true;
    setPhase("running");
    setError("");
    setUserCode("");
    setBrowserUrl("");
    setStatus(flow === "deviceCode" ? t("accounts.gettingADeviceCode") : t("accounts.startingTheLocalCallbackPort"));
    void startMicrosoftLogin({ flow, timeoutSeconds: 300 }, handleEvent).catch((e) => {
      startedRef.current = false;
      setPhase("failed");
      setError(String(e));
    });
  };

  if (checking) {
    return (
      <div className="msa-wizard">
        <LoadingState label={t("accounts.loadingSignInSettings")} rows={2} />
      </div>
    );
  }

  if (!configured) {
    return (
      <div className="msa-wizard">
        <div className="banner banner-warning">
          <Icon name="key" size={16} />
          <span>
            {t("accounts.noAzureApplicationIdConfigured")}
          </span>
        </div>
        <div className="msa-section-title">{t("accounts.registerAnAzureApp6")}</div>
        <ol className="msa-steps">
          <li>
            {t("accounts.open")} <code className="selectable">portal.azure.com</code> {t("accounts.thenGoToMicrosoftEntra")}
          </li>
          <li>
            {t("accounts.forSupportedAccountTypesChoose")}<strong>{t("accounts.personalMicrosoftAccountsOnly")}</strong>
            {t("accounts.theWrongChoiceGivesNo")}
          </li>
          <li>
            {t("accounts.forTheRedirectUriPlatform")} <strong>{t("accounts.mobileAndDesktopApplications")}</strong>{t("accounts.andFillIn")}
            <code className="selectable"> http://localhost </code>
            {t("common.punctPeriod")}
          </li>
          <li>
            {t("accounts.onTheAuthenticationPageEnable")} <strong>{t("accounts.allowPublicClientFlows")}</strong> {t("accounts.otherwiseYouLlGetAadsts7000218")}
          </li>
          <li>
            <strong>{t("accounts.applyForAndPassThe")}</strong> {t("accounts.thisStepDecides")}
            <code>XboxLive.signin</code> {t("accounts.whetherItWorksWithoutApproval")}
            <code> 403 Invalid app registration</code>
            {t("common.punctPeriod")}
          </li>
          <li>{t("accounts.pasteTheApplicationClientId")}</li>
        </ol>
        <div className="msa-links">
          <Button
            variant="outlined"
            icon="external"
            onClick={() =>
              void openExternalUrl("https://developer.microsoft.com/games/publish").catch(() => {})
            }
          >
            {t("accounts.xboxDeveloperProgram")}
          </Button>
          <Button
            variant="text"
            icon="external"
            onClick={() => void openExternalUrl("https://aka.ms/AppRegInfo").catch(() => {})}
          >
            {t("accounts.appRegistrationHelp")}
          </Button>
          <Button
            variant="text"
            icon="external"
            onClick={() => void openExternalUrl("https://portal.azure.com").catch(() => {})}
          >
            {t("accounts.azurePortal")}
          </Button>
        </div>
        <div className="msa-foot">
          <span className="msa-note">
            {t("accounts.untilApprovedOfflineAccountsAnd")}
          </span>
          <Button icon="settings" onClick={() => navigate({ page: "settings", tab: "accounts" })}>
            {t("accounts.fillItInSettings")}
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

      {phase === "failed" && /Xbox 开发者|app registration|应用 ID 不被微软|未被批准/i.test(error) && (
        <div className="msa-links">
          <Button
            variant="text"
            icon="external"
            onClick={() =>
              void openExternalUrl("https://developer.microsoft.com/games/publish").catch(() => {})
            }
          >
            {t("accounts.viewTheXboxDeveloperProgram")}
          </Button>
          <Button
            variant="text"
            icon="external"
            onClick={() => void openExternalUrl("https://aka.ms/AppRegInfo").catch(() => {})}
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
