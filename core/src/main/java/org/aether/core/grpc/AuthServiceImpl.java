package org.aether.core.grpc;

import com.google.protobuf.Empty;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.aether.core.auth.Account;
import org.aether.core.auth.AccountStore;
import org.aether.core.auth.AuthlibInjector;
import org.aether.core.auth.MicrosoftAuthClient;
import org.aether.core.auth.YggdrasilClient;
import org.aether.core.fs.DataRoot;
import org.aether.proto.v1.AccountType;
import org.aether.proto.v1.AddExternalAccountRequest;
import org.aether.proto.v1.AddExternalServerRequest;
import org.aether.proto.v1.AddOfflineAccountRequest;
import org.aether.proto.v1.AuthAccount;
import org.aether.proto.v1.AuthServiceGrpc;
import org.aether.proto.v1.BrowserLaunchRequest;
import org.aether.proto.v1.CompleteMicrosoftLoginRequest;
import org.aether.proto.v1.ExternalServer;
import org.aether.proto.v1.ListAccountsResponse;
import org.aether.proto.v1.ListExternalServersResponse;
import org.aether.proto.v1.RemoveAccountRequest;
import org.aether.proto.v1.RemoveExternalServerRequest;
import org.aether.proto.v1.SetActiveAccountRequest;
import org.aether.proto.v1.StartMicrosoftLoginRequest;
import org.aether.proto.v1.AuthEvent;

import java.util.List;
import java.util.Optional;

/**
 * {@code AuthService} 实现：离线账号 + 外置认证（authlib-injector / Yggdrasil）。
 *
 * <p>安全约定：**令牌永不出 Core**。对外只返回 {@code tokenValid} 与过期时间，
 * 真正的 accessToken 只在启动游戏时注入到命令行参数里。
 *
 * <p>微软登录走「官方第一方 client id + login.live.com 旧版授权端点」，
 * 不需要注册 Azure 应用、也不需要 ID@Xbox 白名单；代价是首登要把回调 URL 粘回来。
 * 令牌链与错误映射见 {@link MicrosoftAuthClient}。
 */
public final class AuthServiceImpl extends AuthServiceGrpc.AuthServiceImplBase {

    private static final Logger LOG = LoggerFactory.getLogger(AuthServiceImpl.class);

    private final DataRoot configDir;
    private final AccountStore store;
    private final YggdrasilClient yggdrasil;
    private final AuthlibInjector injector;
    private final MicrosoftAuthClient microsoft;

    public AuthServiceImpl(DataRoot configDir, AccountStore store) {
        this.configDir = configDir;
        this.store = store;
        this.yggdrasil = new YggdrasilClient();
        this.injector = new AuthlibInjector(configDir.root());
        this.microsoft = new MicrosoftAuthClient();
    }

    // ------------------------------------------------------------------
    //  账号
    // ------------------------------------------------------------------

    @Override
    public void listAccounts(Empty request, StreamObserver<ListAccountsResponse> observer) {
        try {
            List<AuthAccount> accounts = store.accounts().stream()
                    .map(account -> toProto(account, store.activeAccountId()))
                    .toList();
            observer.onNext(ListAccountsResponse.newBuilder()
                    .addAllAccounts(accounts)
                    .setActiveAccountId(Optional.ofNullable(store.activeAccountId()).orElse(""))
                    .build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("读取账号列表失败", e));
        }
    }

    @Override
    public void addOfflineAccount(AddOfflineAccountRequest request,
                                  StreamObserver<AuthAccount> observer) {
        try {
            Account account = Account.offline(request.getUsername(), request.getUuidOverride());
            store.put(account);
            LOG.info("已添加离线账号：{}（{}）", account.username(), account.uuid());
            observer.onNext(toProto(account, store.activeAccountId()));
            observer.onCompleted();
        } catch (IllegalArgumentException e) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage())
                    .asRuntimeException());
        } catch (RuntimeException e) {
            observer.onError(internal("添加离线账号失败", e));
        }
    }

    @Override
    public void removeAccount(RemoveAccountRequest request, StreamObserver<Empty> observer) {
        try {
            if (!store.remove(request.getAccountId())) {
                observer.onError(Status.NOT_FOUND
                        .withDescription("账号不存在：" + request.getAccountId())
                        .asRuntimeException());
                return;
            }
            observer.onNext(Empty.getDefaultInstance());
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("删除账号失败", e));
        }
    }

    @Override
    public void setActiveAccount(SetActiveAccountRequest request, StreamObserver<Empty> observer) {
        try {
            store.setActive(request.getAccountId());
            observer.onNext(Empty.getDefaultInstance());
            observer.onCompleted();
        } catch (IllegalArgumentException e) {
            observer.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
        } catch (RuntimeException e) {
            observer.onError(internal("切换账号失败", e));
        }
    }

    @Override
    public void refreshAccount(org.aether.proto.v1.RefreshAccountRequest request,
                               StreamObserver<AuthAccount> observer) {
        try {
            Optional<Account> found = store.byId(request.getAccountId());
            if (found.isEmpty()) {
                observer.onError(Status.NOT_FOUND
                        .withDescription("账号不存在：" + request.getAccountId())
                        .asRuntimeException());
                return;
            }
            Account account = found.get();

            if (account.isMicrosoft()) {
                // 微软账号：用 refresh token 走一遍完整令牌链（refresh token 会轮换）
                try {
                    MicrosoftAuthClient.Result result = microsoft.refresh(
                            MicrosoftAuthClient.OFFICIAL_PC, account.refreshToken());
                    Account refreshed = account.withMicrosoftTokens(result.accessToken(),
                            result.refreshToken(), result.skinUrl(), result.skinModel(),
                            result.expiresAtMs());
                    store.put(refreshed);
                    LOG.info("微软账号令牌已刷新：{}", refreshed.username());
                    observer.onNext(toProto(refreshed, store.activeAccountId()));
                    observer.onCompleted();
                } catch (MicrosoftAuthClient.AuthException e) {
                    LOG.warn("微软账号刷新失败：{}", e.getMessage());
                    observer.onError(Status.FAILED_PRECONDITION
                            .withDescription("刷新微软令牌失败：" + e.getMessage())
                            .asRuntimeException());
                }
                return;
            }

            if (!account.isExternal()) {
                // 离线账号没有令牌可刷
                observer.onNext(toProto(account, store.activeAccountId()));
                observer.onCompleted();
                return;
            }

            YggdrasilClient.Session session = yggdrasil.refresh(
                    account.serverApiRoot(), account.accessToken(), account.clientToken());
            Account refreshed = account.withTokens(session.accessToken(), session.clientToken(), 0);
            store.put(refreshed);
            LOG.info("外置账号令牌已刷新：{}@{}", refreshed.username(), refreshed.serverName());
            observer.onNext(toProto(refreshed, store.activeAccountId()));
            observer.onCompleted();
        } catch (YggdrasilClient.AuthException e) {
            observer.onError(Status.FAILED_PRECONDITION
                    .withDescription("刷新令牌失败：" + e.getMessage()).asRuntimeException());
        } catch (RuntimeException e) {
            observer.onError(internal("刷新令牌失败", e));
        }
    }

    // ------------------------------------------------------------------
    //  外置认证服务器
    // ------------------------------------------------------------------

    @Override
    public void addExternalServer(AddExternalServerRequest request,
                                  StreamObserver<ExternalServer> observer) {
        try {
            String apiRoot = YggdrasilClient.normalizeRoot(request.getApiRoot());
            String serverId = YggdrasilClient.serverId(apiRoot);

            String name = request.getName();
            String registerUrl = "";
            String implementation = "";
            boolean reachable = false;

            if (request.getValidate()) {
                try {
                    YggdrasilClient.ServerMeta meta = yggdrasil.fetchMeta(apiRoot);
                    reachable = true;
                    registerUrl = meta.registerUrl() == null ? "" : meta.registerUrl();
                    implementation = meta.implementation() == null ? "" : meta.implementation();
                    if (name == null || name.isBlank()) {
                        name = meta.name();
                    }
                } catch (YggdrasilClient.AuthException e) {
                    LOG.warn("外置认证服务器探测失败：{}（{}）", apiRoot, e.getMessage());
                    observer.onError(Status.UNAVAILABLE
                            .withDescription("无法验证该认证服务器：" + e.getMessage())
                            .asRuntimeException());
                    return;
                }
            }
            if (name == null || name.isBlank()) {
                name = java.net.URI.create(apiRoot).getHost();
            }

            AccountStore.ExternalServer server = new AccountStore.ExternalServer(
                    serverId, name, apiRoot, registerUrl, implementation, reachable,
                    System.currentTimeMillis());
            store.putServer(server);
            LOG.info("已登记外置认证服务器：{}（{}）", name, apiRoot);

            observer.onNext(toProto(server));
            observer.onCompleted();
        } catch (IllegalArgumentException e) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage())
                    .asRuntimeException());
        } catch (RuntimeException e) {
            observer.onError(internal("登记认证服务器失败", e));
        }
    }

    @Override
    public void listExternalServers(Empty request,
                                    StreamObserver<ListExternalServersResponse> observer) {
        try {
            observer.onNext(ListExternalServersResponse.newBuilder()
                    .addAllServers(store.servers().stream().map(AuthServiceImpl::toProto).toList())
                    .build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("读取认证服务器列表失败", e));
        }
    }

    @Override
    public void removeExternalServer(RemoveExternalServerRequest request,
                                     StreamObserver<Empty> observer) {
        try {
            if (!store.removeServer(request.getServerId())) {
                observer.onError(Status.NOT_FOUND
                        .withDescription("认证服务器不存在：" + request.getServerId())
                        .asRuntimeException());
                return;
            }
            observer.onNext(Empty.getDefaultInstance());
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("移除认证服务器失败", e));
        }
    }

    @Override
    public void addExternalAccount(AddExternalAccountRequest request,
                                   StreamObserver<AuthAccount> observer) {
        try {
            String apiRoot;
            String serverId;
            String serverName;

            if (request.getServerId() != null && !request.getServerId().isBlank()) {
                Optional<AccountStore.ExternalServer> server = store.server(request.getServerId());
                if (server.isEmpty()) {
                    observer.onError(Status.NOT_FOUND
                            .withDescription("认证服务器不存在：" + request.getServerId())
                            .asRuntimeException());
                    return;
                }
                apiRoot = server.get().apiRoot();
                serverId = server.get().serverId();
                serverName = server.get().name();
            } else if (request.getApiRoot() != null && !request.getApiRoot().isBlank()) {
                apiRoot = YggdrasilClient.normalizeRoot(request.getApiRoot());
                serverId = YggdrasilClient.serverId(apiRoot);
                serverName = java.net.URI.create(apiRoot).getHost();
            } else {
                observer.onError(Status.INVALID_ARGUMENT
                        .withDescription("必须提供 server_id 或 api_root")
                        .asRuntimeException());
                return;
            }

            YggdrasilClient.Session session = yggdrasil.authenticate(
                    apiRoot, request.getUsername(), request.getPassword(), null);

            Account account = new Account(
                    "external:" + serverId + ":" + session.uuid(),
                    session.name(),
                    session.uuid(),
                    Account.Kind.EXTERNAL,
                    session.accessToken(),
                    session.clientToken(),
                    serverId,
                    serverName,
                    apiRoot,
                    "default",
                    0,
                    "",
                    "");

            store.put(account);
            store.setActive(account.id());
            LOG.info("外置认证登录成功：{}@{}（uuid={}）",
                    account.username(), serverName, account.uuid());

            observer.onNext(toProto(account, store.activeAccountId()));
            observer.onCompleted();
        } catch (YggdrasilClient.AuthException e) {
            observer.onError(Status.UNAUTHENTICATED
                    .withDescription("登录失败：" + e.getMessage()).asRuntimeException());
        } catch (IllegalArgumentException e) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage())
                    .asRuntimeException());
        } catch (RuntimeException e) {
            observer.onError(internal("外置认证失败", e));
        }
    }

    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    //  微软正版登录（官方第一方 client id，无需 Azure 注册 / Xbox 白名单）
    // ------------------------------------------------------------------

    /**
     * 第一步：把授权页地址交给前端（由 Rust 侧打开系统浏览器）。
     *
     * <p>为什么不做「回环监听自动回调」：官方第一方 client id 只允许
     * {@code https://login.live.com/oauth20_desktop.srf} 这个桌面回调，
     * 我们无权给它注册 {@code http://127.0.0.1:<port>}。所以流程是
     * 「打开页面 → 用户登录 → 复制地址栏 URL → CompleteMicrosoftLogin」。
     * 协议里不假装它是全自动的。
     */
    @Override
    public void startMicrosoftLogin(StartMicrosoftLoginRequest request,
                                    StreamObserver<AuthEvent> observer) {
        try {
            String taskId = "msa-login-" + Long.toHexString(System.nanoTime());
            long timeoutSeconds = request.getTimeoutSeconds() > 0
                    ? request.getTimeoutSeconds() : 600;
            String url = microsoft.authorizeUrl(MicrosoftAuthClient.OFFICIAL_PC, taskId);
            LOG.info("微软登录：已生成授权页（client id {}，flow {}）",
                    MicrosoftAuthClient.OFFICIAL_PC.clientId(), request.getFlow());

            observer.onNext(AuthEvent.newBuilder()
                    .setTaskId(taskId)
                    .setSequence(1)
                    .setBrowser(BrowserLaunchRequest.newBuilder()
                            .setUrl(url)
                            .setRedirectUri(MicrosoftAuthClient.OFFICIAL_PC.redirectUri())
                            // 没有本地回调端口：完成登录靠前端把回调 URL 提交回来
                            .setCallbackPort(0)
                            .setExpiresInSeconds(timeoutSeconds)
                            .setMessage("已在浏览器中打开微软登录页：登录完成后，"
                                    + "把浏览器地址栏里的**整段网址**（含 code=…）复制回启动器即可。")
                            .build())
                    .build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            LOG.warn("微软登录：生成授权页失败", e);
            observer.onError(internal("微软登录失败", e));
        }
    }

    /**
     * 第二步：接收回调 URL / 授权码，跑完令牌链并保存账号。
     *
     * <p>令牌只落 Core：账号存 refresh token 与 access token，对外只回不含令牌的
     * {@code AuthAccount}。refresh token 每次续期都会轮换，所以这里也一并写回。
     */
    @Override
    public void completeMicrosoftLogin(CompleteMicrosoftLoginRequest request,
                                       StreamObserver<AuthAccount> observer) {
        try {
            String code = MicrosoftAuthClient.extractCode(request.getRedirectUrl());
            MicrosoftAuthClient.Result result = microsoft.loginWithCode(
                    MicrosoftAuthClient.OFFICIAL_PC, code);

            Account account = Account.microsoft(result.username(), result.uuid(),
                    result.accessToken(), result.refreshToken(), result.skinUrl(),
                    result.skinModel(), result.expiresAtMs());
            store.put(account);
            store.setActive(account.id());
            LOG.info("微软登录成功并已保存：{}（{}）", account.username(), account.uuid());

            observer.onNext(toProto(account, store.activeAccountId()));
            observer.onCompleted();
        } catch (MicrosoftAuthClient.AuthException e) {
            LOG.warn("微软登录失败：{}（code={}）", e.getMessage(), e.code());
            observer.onError(Status.UNAUTHENTICATED
                    .withDescription(e.getMessage()).asRuntimeException());
        } catch (RuntimeException e) {
            observer.onError(internal("微软登录失败", e));
        }
    }

    /**
     * 启动/列举前把微软账号的令牌刷新到可用状态。
     *
     * <p>成功时返回更新后的账号（refresh token 已轮换并落盘）；失败时返回原账号并置为
     * 「令牌无效」——不抛异常，因为启动链路要能继续给出可读提示而不是直接崩掉。
     */
    public Account ensureMicrosoftTokenFresh(Account account) {
        if (account == null || !account.isMicrosoft() || account.tokenValid()) {
            return account;
        }
        try {
            MicrosoftAuthClient.Result result = microsoft.refresh(
                    MicrosoftAuthClient.OFFICIAL_PC, account.refreshToken());
            Account updated = account.withMicrosoftTokens(result.accessToken(),
                    result.refreshToken(), result.skinUrl(), result.skinModel(),
                    result.expiresAtMs());
            store.put(updated);
            LOG.info("微软令牌已续期：{}", updated.username());
            return updated;
        } catch (MicrosoftAuthClient.AuthException e) {
            LOG.warn("微软令牌续期失败（需要重新登录）：{}", e.getMessage());
            return account.withTokens("", "", 0);
        }
    }

    /** 供启动流程取用：当前账号 + 注入 authlib-injector 所需参数。 */
    public List<String> authlibJvmArgsFor(Account account) throws java.io.IOException {
        if (account == null || !account.isExternal()) {
            return List.of();
        }
        java.nio.file.Path jar = injector.ensureInstalled();
        String metaRaw = injector.tryFetchMetaRaw(account.serverApiRoot());
        return AuthlibInjector.jvmArgs(jar, account.serverApiRoot(), metaRaw);
    }

    /** 供启动流程使用：当前选中账号。 */
    public Optional<Account> activeAccount() {
        return store.activeAccount();
    }

    public java.nio.file.Path configRoot() {
        return configDir.root();
    }

    private static AuthAccount toProto(Account account, String activeAccountId) {
        AccountType type = switch (account.kind()) {
            case OFFLINE -> AccountType.ACCOUNT_TYPE_OFFLINE;
            case MICROSOFT -> AccountType.ACCOUNT_TYPE_MICROSOFT;
            case EXTERNAL -> AccountType.ACCOUNT_TYPE_AUTHLIB_INJECTOR;
        };
        return AuthAccount.newBuilder()
                .setAccountId(account.id())
                .setUsername(account.username())
                .setUuid(account.uuid())
                .setType(type)
                .setSkinModel(account.skinModel() == null ? "default" : account.skinModel())
                .setTokenValid(account.tokenValid())
                .setTokenExpiresAtMs(account.expiresAtMs())
                .setIsActive(account.id().equals(activeAccountId))
                .setServerId(account.serverId() == null ? "" : account.serverId())
                .setServerName(account.serverName() == null ? "" : account.serverName())
                // 皮肤地址来自微软档案（离线/外置为空）：头像组件据此拉真实皮肤，
                // 取不到时它自己回退本地默认皮肤，不会编造。
                .setAvatarUrl(account.skinUrl() == null ? "" : account.skinUrl())
                .build();
    }

    private static ExternalServer toProto(AccountStore.ExternalServer server) {
        return ExternalServer.newBuilder()
                .setServerId(server.serverId())
                .setName(server.name())
                .setApiRoot(server.apiRoot())
                .setRegisterUrl(server.registerUrl() == null ? "" : server.registerUrl())
                .setReachable(server.reachable())
                .setImplementation(server.implementation() == null ? "" : server.implementation())
                .setLastCheckedMs(server.lastCheckedMs())
                .build();
    }

    private static RuntimeException internal(String what, RuntimeException cause) {
        LOG.error("{}：{}", what, cause.toString());
        return Status.INTERNAL.withDescription(what + "：" + cause.getMessage()).asRuntimeException();
    }
}
