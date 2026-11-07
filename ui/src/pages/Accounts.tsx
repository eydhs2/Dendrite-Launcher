import { useEffect, useState } from "react";
import {
  addExternalAccount,
  addExternalServer,
  addOfflineAccount,
  completeMicrosoftLogin,
  listExternalServers,
  openExternalUrl,
  refreshAccount,
  removeAccount,
  removeExternalServer,
  setActiveAccount,
  startMicrosoftLogin,
  type Account,
  type ExternalServer,
} from "../api";
import { Icon } from "../icons";
import { useStore } from "../state/store";
import {
  Badge,
  Button,
  Card,
  CardTitle,
  EmptyState,
  IconButton,
  ListRow,
  Skeleton,
  TextField,
  useDialog,
  useSnackbar,
} from "../ui";
import { PlayerHead } from "../PlayerHead";

/**
 * 账户（对应 HMCL 账户页）：离线账户 + 外置认证（authlib-injector）。
 * 令牌只在 Core 侧流转，界面永远看不到。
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
      width: 420,
      children: (
        <div className="dialog-form">
          <TextField
            label="用户名"
            autoFocus
            value={state.name}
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
            value={state.root}
            onChange={(event) => (state.root = event.target.value)}
            icon="globe"
          />
          <TextField
            label="显示名（可选）"
            placeholder="留空自动读取服务器名称"
            value={state.name}
            onChange={(event) => (state.name = event.target.value)}
          />
          <p className="muted">登记时会联网探测服务器元数据；之后即可用该服务器的账号登录。</p>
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
   * 为什么是「两步 + 粘贴」而不是"全自动"：官方第一方 client id 只允许
   * `https://login.live.com/oauth20_desktop.srf` 这个桌面回调，我们无权给它注册回环端口，
   * 所以登录完成后只能让用户把地址栏那段网址复制回来。好处是完全不需要申请 Azure 应用 ID、
   * 也不需要 Xbox 白名单审批。
   */
  const openMicrosoftLogin = () => {
    const state = { url: "", redirect: "", ready: false, busy: false, error: "" };
    const close = dialog.showDialog({
      title: "微软正版登录",
      subtitle: "打开浏览器登录 Microsoft 账号，然后把地址栏里的整段网址粘贴回来。",
      width: 560,
      children: <MicrosoftLoginBody state={state} notify={notify} />,
      actions: [
        { label: "取消", variant: "text" },
        {
          label: "获取登录页",
          icon: "globe",
          onClick: () => {
            void startMicrosoftLogin()
              .then((start) => {
                state.url = start.url;
                state.redirect = start.redirectUri;
                state.ready = true;
                void openExternalUrl(start.url).catch(() =>
                  notify("没能自动打开浏览器，请手动复制下面的登录页地址", "error"),
                );
                notify("已在浏览器打开微软登录页");
              })
              .catch((error) => notify(`获取登录页失败：${String(error)}`, "error"));
          },
        },
        {
          label: "完成登录",
          icon: "check",
          autoFocus: true,
          onClick: () => {
            const pasted = state.redirect.trim();
            if (!pasted) {
              notify("请先把浏览器地址栏里的整段网址粘贴到输入框", "error");
              return;
            }
            state.busy = true;
            void completeMicrosoftLogin(pasted)
              .then((account) => {
                notify(`欢迎，${account.username}`);
                void reloadAccounts();
                close();
              })
              .catch((error) => {
                state.busy = false;
                notify(`登录失败：${String(error)}`, "error");
              });
          },
        },
      ],
    });
  };

  const openLogin = (server: ExternalServer) => {
    const state = { username: "", password: "" };
    dialog.showDialog({
      title: `登录 ${server.name}`,
      subtitle: server.apiRoot,
      width: 440,
      children: (
        <div className="dialog-form">
          <TextField
            label="用户名 / 邮箱"
            autoFocus
            value={state.username}
            onChange={(event) => (state.username = event.target.value)}
            icon="user"
          />
          <TextField
            label="密码"
            type="password"
            value={state.password}
            onChange={(event) => (state.password = event.target.value)}
            icon="key"
          />
          <p className="muted">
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
    <div className="page">
      <header className="page-header">
        <div>
          <h1>账户</h1>
          <p className="page-subtitle">
            支持微软正版、离线账户与 authlib-injector 外置认证；令牌只在 Core 内，界面永远看不到。
          </p>
        </div>
        <div className="page-actions">
          <Button variant="tonal" icon="server" onClick={openAddServer}>
            添加认证服务器
          </Button>
          <Button variant="tonal" icon="user" onClick={openAddOffline}>
            添加离线账户
          </Button>
          <Button icon="shield" onClick={openMicrosoftLogin}>
            微软正版登录
          </Button>
        </div>
      </header>

      <div className="accounts-layout">
        <Card>
          <CardTitle icon="user">账户列表</CardTitle>
          {accounts.length === 0 && (
            <EmptyState
              icon="user"
              title="还没有账户"
              description="用微软账号登录可用正版皮肤与联机；不想登录就加一个离线账户。"
              action={
                <Button variant="tonal" icon="shield" onClick={openMicrosoftLogin}>
                  微软正版登录
                </Button>
              }
            />
          )}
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
        </Card>

        <Card>
          <CardTitle icon="server">外置认证服务器</CardTitle>
          {servers === null && <Skeleton height={80} />}
          {servers !== null && servers.length === 0 && (
            <EmptyState
              icon="server"
              title="尚未登记服务器"
              description="把 LittleSkin 等外置认证站的 API Root 登记到这里。"
              action={
                <Button variant="tonal" icon="server" onClick={openAddServer}>
                  添加服务器
                </Button>
              }
            />
          )}
          <div className="account-list">
            {servers?.map((server) => (
              <ListRow
                key={server.serverId}
                icon={<Icon name="server" size={19} />}
                title={
                  <span className="row-title-wrap">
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
                    <Button variant="tonal" icon="key" onClick={() => openLogin(server)}>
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
        </Card>
      </div>
    </div>
  );
}

/**
 * 微软登录向导的表单体。
 *
 * 用可变 state 对象在「静态 dialog actions 闭包」和「受控输入」之间共享状态——
 * 与页内其它对话框保持同一套写法，避免为了一个向导把整个对话框体系改成受控组件。
 */
function MicrosoftLoginBody({
  state,
  notify,
}: {
  state: { url: string; redirect: string; ready: boolean; busy: boolean; error: string };
  notify: (message: string, tone?: "default" | "error") => void;
}) {
  const [tick, setTick] = useState(0);
  const refresh = () => setTick((value) => value + 1);
  void tick;

  return (
    <div className="dialog-form">
      <ol className="msa-steps">
        <li>点「获取登录页」——会用系统浏览器打开微软官方登录页。</li>
        <li>在浏览器里登录 Microsoft 账号并同意授权。</li>
        <li>
          登录成功后浏览器会停在一个空白页，地址栏形如
          <code className="selectable"> https://login.live.com/oauth20_desktop.srf?code=M.C5… </code>
          ——把**整段网址**复制回来，粘到下面。
        </li>
        <li>点「完成登录」，启动器会自己换令牌、读皮肤并保存账号。</li>
      </ol>

      {state.url && (
        <div className="msa-url">
          <span className="muted">登录页地址</span>
          <code className="selectable">{state.url}</code>
          <span className="row-actions">
            <Button
              variant="tonal"
              icon="copy"
              onClick={() => {
                void navigator.clipboard
                  ?.writeText(state.url)
                  .then(() => notify("登录页地址已复制"))
                  .catch(() => notify("复制失败，请手动选择文本", "error"));
              }}
            >
              复制
            </Button>
            <Button
              variant="tonal"
              icon="external"
              onClick={() => {
                void openExternalUrl(state.url).catch(() =>
                  notify("没能打开浏览器，请手动复制地址", "error"),
                );
              }}
            >
              重新打开
            </Button>
          </span>
        </div>
      )}

      <TextField
        label="回调网址 / 授权码"
        placeholder="https://login.live.com/oauth20_desktop.srf?code=M.C5…"
        value={state.redirect}
        onChange={(event) => {
          state.redirect = event.target.value;
          refresh();
        }}
        icon="link"
        hint="整段网址或只粘贴 code 都行；粘贴的内容只发给微软，不经过任何第三方服务器。"
      />
      <p className="muted">
        说明：这套流程用的是微软自家启动器的公共客户端 ID，因此**不需要**你注册 Azure 应用、
        也不需要 Xbox 白名单审批；代价就是上面这一步手动粘贴。登录后长期免登录（自动续期）。
      </p>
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
        <span className="account-row-meta muted">
          {KIND_LABELS[account.kind] ?? account.kind}
          {account.serverName && ` · ${account.serverName}`} · UUID <span className="mono selectable">{account.uuid}</span>
        </span>
      </span>
      <span className="account-row-actions">
        {!account.isActive && (
          <Button
            variant="tonal"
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
