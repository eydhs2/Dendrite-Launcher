package org.dendrite.core.grpc;

import com.google.protobuf.Empty;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.dendrite.core.auth.Account;
import org.dendrite.core.auth.AccountStore;
import org.dendrite.core.auth.AuthlibInjector;
import org.dendrite.core.auth.MicrosoftAuthClient;
import org.dendrite.core.auth.YggdrasilClient;
import org.dendrite.core.fs.DataRoot;
import org.dendrite.proto.v1.AccountType;
import org.dendrite.proto.v1.AddExternalAccountRequest;
import org.dendrite.proto.v1.AddExternalServerRequest;
import org.dendrite.proto.v1.AddOfflineAccountRequest;
import org.dendrite.proto.v1.AuthAccount;
import org.dendrite.proto.v1.AuthEvent;
import org.dendrite.proto.v1.AuthFlow;
import org.dendrite.proto.v1.AuthProgress;
import org.dendrite.proto.v1.AuthServiceGrpc;
import org.dendrite.proto.v1.BrowserLaunchRequest;
import org.dendrite.proto.v1.CompleteMicrosoftLoginRequest;
import org.dendrite.proto.v1.DeviceCodePrompt;
import org.dendrite.proto.v1.ErrorCode;
import org.dendrite.proto.v1.ErrorDetail;
import org.dendrite.proto.v1.ExternalServer;
import org.dendrite.proto.v1.ListAccountsResponse;
import org.dendrite.proto.v1.ListExternalServersResponse;
import org.dendrite.proto.v1.RemoveAccountRequest;
import org.dendrite.proto.v1.RemoveExternalServerRequest;
import org.dendrite.proto.v1.SetActiveAccountRequest;
import org.dendrite.proto.v1.StartMicrosoftLoginRequest;
import org.dendrite.proto.v1.AuthEvent;

import java.util.List;
import java.util.Optional;

/**
 * {@code AuthService} 实现：离线账号 + 外置认证（authlib-injector / Yggdrasil）。
 *
 * <p>安全约定：**令牌永不出 Core**。对外只返回 {@code tokenValid} 与过期时间，
 * 真正的 accessToken 只在启动游戏时注入到命令行参数里。
 *
 * <p>微软登录走「内置 AppID + 微软身份平台 v2.0 标准 OAuth」：AppID 是我们自己的
 * 公共客户端，已通过 Mojang 的 AppID allow list 审核，所以用户不需要自建 Azure 应用、
 * 也不需要粘贴任何东西；授权码 + PKCE（本机回环回调）或设备码二选一。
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
    public void refreshAccount(org.dendrite.proto.v1.RefreshAccountRequest request,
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
                    Account refreshed = refreshMicrosoftAccount(account);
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
    //  微软正版登录（内置已批准 AppID + 标准 OAuth 2.0）
    //
    //  为什么不再用「官方启动器 client id + login.live.com + 手动粘 code」：
    //  那条路 2026 年被微软拦了——授权完成后浏览器会停在
    //  「你已进入一个通常不会显示的页面 / 绝不要分享此 URL」的警告页，
    //  拿不到可用的 code。现在用我们自己的、已通过 Mojang AppID allow list
    //  审核的公共客户端走标准流程：
    //   · 授权码 + PKCE，本机 loopback 收回调（无需任何粘贴）；
    //   · 设备码，无浏览器环境兜底。
    //  client id 默认用内置的已批准 AppID；设置页 / 环境变量 DENDRITE_MS_CLIENT_ID
    //  可覆盖成自定义 Azure 应用（可选，仅进阶用户/调试用）。
    // ------------------------------------------------------------------

    /** 本机回调监听的地址：必须用 localhost 域，Azure 才认。 */
    private static final String CALLBACK_PATH = "/dendrite/callback";

    private volatile java.util.function.Supplier<String> microsoftClientIdSupplier = () -> "";

    /** 由 CoreMain 注入：从配置/环境变量读取自定义 client id（空 = 用内置 AppID）。 */
    public void onMicrosoftClientId(java.util.function.Supplier<String> supplier) {
        if (supplier != null) {
            this.microsoftClientIdSupplier = supplier;
        }
    }

    /**
     * 本次登录实际要用的 client id：请求覆盖 > 配置/环境变量 > 内置已批准 AppID。
     *
     * <p>内置值永远存在，所以这里**不可能返回空串**——账户页因此不需要"先配置才能登录"
     * 这道前置条件。
     */
    private String resolveClientId(String override) {
        if (override != null && !override.isBlank()) {
            return override.trim();
        }
        String configured = microsoftClientIdSupplier.get();
        if (configured != null && !configured.isBlank()) {
            return configured.trim();
        }
        return MicrosoftAuthClient.defaultClientId();
    }

    /**
     * 第一步：启动登录流。
     *
     * <p>默认直接用内置 AppID：用户点「开始登录」即可，不再需要先填 Azure 应用 ID。
     * 自定义客户端 ID 只是可选覆盖；形态不对或还是旧式 16 位 hex 时在这里就说清楚。
     *
     * <p>流式语义：先给一帧「打开这个页面 / 去输这个码」，然后 Core 自己等回调或轮询，
     * 成功推 {@code account}，失败推 {@code error}。客户端取消流 = 用户放弃，Core 关监听。
     */
    @Override
    public void startMicrosoftLogin(StartMicrosoftLoginRequest request,
                                    StreamObserver<AuthEvent> observer) {
        String taskId = "msa-login-" + Long.toHexString(System.nanoTime());
        String clientId = resolveClientId(request.getClientId());
        if (!MicrosoftAuthClient.looksLikeClientId(clientId)) {
            observer.onError(Status.FAILED_PRECONDITION
                    .withDescription("微软登录用的客户端 ID 形态不对：应是不带空格的 Azure AD 应用 GUID"
                            + "（内置值已配置好）。如果填了自定义客户端 ID，请清空后重试。")
                    .asRuntimeException());
            return;
        }
        long timeoutSeconds = request.getTimeoutSeconds() > 0 ? request.getTimeoutSeconds() : 300;
        AuthFlow flow = request.getFlow();

        // 取消时用来打断等待
        java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<com.sun.net.httpserver.HttpServer> serverRef =
                new java.util.concurrent.atomic.AtomicReference<>();
        if (observer instanceof io.grpc.stub.ServerCallStreamObserver<AuthEvent> server) {
            server.setOnCancelHandler(() -> {
                cancelled.set(true);
                com.sun.net.httpserver.HttpServer http = serverRef.get();
                if (http != null) {
                    http.stop(0);
                }
            });
        }

        Thread.ofVirtual().name("dendrite-msa-login-", 0).start(() -> {
            java.util.concurrent.atomic.AtomicLong sequence = new java.util.concurrent.atomic.AtomicLong();
            try {
                if (flow == AuthFlow.AUTH_FLOW_DEVICE_CODE) {
                    runDeviceCodeFlow(taskId, clientId, timeoutSeconds, cancelled, sequence, observer);
                } else {
                    runLoopbackFlow(taskId, clientId, timeoutSeconds, cancelled, sequence, observer, serverRef);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                emitAuthError(observer, sequence, taskId, "登录被中断");
                observer.onCompleted();
            } catch (MicrosoftAuthClient.AuthException e) {
                LOG.warn("微软登录失败：{}（{}）", e.getMessage(), e.code());
                emitAuthError(observer, sequence, taskId, e.getMessage());
                observer.onCompleted();
            } catch (RuntimeException e) {
                LOG.error("微软登录异常", e);
                emitAuthError(observer, sequence, taskId, "微软登录失败：" + e.getMessage());
                observer.onCompleted();
            } finally {
                com.sun.net.httpserver.HttpServer http = serverRef.getAndSet(null);
                if (http != null) {
                    http.stop(0);
                }
            }
        });
    }

    /** 授权码 + PKCE：起本机回环监听，浏览器授权后自动回到这里。 */
    private void runLoopbackFlow(String taskId, String clientId, long timeoutSeconds,
                                 java.util.concurrent.atomic.AtomicBoolean cancelled,
                                 java.util.concurrent.atomic.AtomicLong sequence,
                                 StreamObserver<AuthEvent> observer,
                                 java.util.concurrent.atomic.AtomicReference<com.sun.net.httpserver.HttpServer> serverRef)
            throws MicrosoftAuthClient.AuthException {

        com.sun.net.httpserver.HttpServer http;
        try {
            // 显式绑 IPv4 回环：浏览器对 localhost 可能优先解析 ::1，而服务器只监听 127.0.0.1 时
            // 会出现"拒绝连接"。Core 启动时已设 preferIPv4Stack，这里再把地址钉死。
            http = com.sun.net.httpserver.HttpServer.create(
                    new java.net.InetSocketAddress(java.net.InetAddress.getByName("127.0.0.1"), 0), 0);
        } catch (java.io.IOException e) {
            throw new MicrosoftAuthClient.AuthException("loopback",
                    "无法在本机开启回调端口（可能被杀软拦截）：" + e.getMessage(), e);
        }
        serverRef.set(http);
        int port = http.getAddress().getPort();
        String redirectUri = "http://localhost:" + port + CALLBACK_PATH;

        MicrosoftAuthClient.Method method = MicrosoftAuthClient.methodFor(clientId, redirectUri);
        if (!method.modern()) {
            throw new MicrosoftAuthClient.AuthException("legacy_client_id",
                    "自定义客户端 ID 是 16 位十六进制的旧式 Live 形态，微软已停用那条授权流程。"
                            + "请清空 设置 → 账户 里的客户端 ID（或环境变量 DENDRITE_MS_CLIENT_ID），"
                            + "改用内置的官方 AppID（已获 Mojang 批准，无需配置）。");
        }
        String state = MicrosoftAuthClient.newCodeVerifier();
        String verifier = MicrosoftAuthClient.newCodeVerifier();
        String challenge = MicrosoftAuthClient.codeChallengeOf(verifier);

        java.util.concurrent.CompletableFuture<String> codeFuture = new java.util.concurrent.CompletableFuture<>();
        http.createContext(CALLBACK_PATH, exchange -> {
            try {
                java.util.Map<String, String> params = MicrosoftAuthClient.parseQueryLike(
                        String.valueOf(exchange.getRequestURI().getRawQuery()));
                String error = params.get("error");
                String receivedState = params.get("state");
                String code = params.get("code");
                String body;
                if (error != null && !error.isBlank()) {
                    String description = params.getOrDefault("error_description", "");
                    codeFuture.completeExceptionally(new MicrosoftAuthClient.AuthException(
                            "oauth_" + error,
                            "你在授权页拒绝了本次登录（" + error
                                    + (description.isBlank() ? "" : "：" + description) + "）"));
                    body = "<h3>登录未完成</h3><p>你在授权页面取消了登录，可以回到启动器重试。</p>";
                } else if (receivedState == null || !receivedState.equals(state)) {
                    codeFuture.completeExceptionally(new MicrosoftAuthClient.AuthException(
                            "state_mismatch", "回调中的 state 与请求不匹配，已拒绝这次回调（防 CSRF）。"));
                    body = "<h3>登录未完成</h3><p>回调校验失败，请回到启动器重试。</p>";
                } else if (code == null || code.isBlank()) {
                    codeFuture.completeExceptionally(new MicrosoftAuthClient.AuthException(
                            "no_code", "回调里没有授权码，请重新登录。"));
                    body = "<h3>登录未完成</h3><p>没有拿到授权码，请回到启动器重试。</p>";
                } else {
                    codeFuture.complete(code);
                    body = "<h3>登录完成</h3><p>可以关闭这个页面，回到 Dendrite Launcher。</p>";
                }
                byte[] bytes = ("<!doctype html><meta charset=\"utf-8\">"
                        + "<title>Dendrite Launcher</title>"
                        + "<body style=\"font-family:system-ui;padding:40px;color:#222\">"
                        + body + "</body>").getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
                exchange.sendResponseHeaders(200, bytes.length);
                try (java.io.OutputStream out = exchange.getResponseBody()) {
                    out.write(bytes);
                }
            } catch (RuntimeException | java.io.IOException e) {
                LOG.debug("回调处理失败：{}", e.toString());
            }
        });
        http.start();

        String approveUrl = microsoft.authorizeUrlModern(method, redirectUri, state, challenge);
        LOG.info("微软登录（loopback）：已起回调端口 {}，等待浏览器授权", port);
        emitAuthBrowser(observer, sequence, taskId, approveUrl, redirectUri, port, timeoutSeconds);

        String code;
        try {
            code = codeFuture.get(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            throw new MicrosoftAuthClient.AuthException("timeout",
                    "等了 " + timeoutSeconds + " 秒还没完成授权。可以重试，或在登录方式里改用「设备码」。");
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof MicrosoftAuthClient.AuthException auth) {
                throw auth;
            }
            throw new MicrosoftAuthClient.AuthException("callback_failed",
                    "回调处理失败：" + (cause == null ? "未知原因" : cause.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MicrosoftAuthClient.AuthException("interrupted", "登录被中断");
        } finally {
            // 不能立即 stop(0)：浏览器跳转到回调地址后还要读完响应页面，
            // 立刻关端口会让用户看到"localhost 拒绝连接"（授权码其实已经拿到了）。
            // 延迟 6 秒足够浏览器渲染"登录完成"页；期间端口仍可响应。
            final com.sun.net.httpserver.HttpServer toStop = http;
            Thread stopper = new Thread(() -> {
                try {
                    Thread.sleep(6_000L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                try {
                    toStop.stop(0);
                } catch (RuntimeException ignored) {
                    // 取消路径可能已经停过
                }
            }, "dendrite-loopback-stop");
            stopper.setDaemon(true);
            stopper.start();
            serverRef.set(null);
        }
        if (cancelled.get()) {
            return;
        }

        emitAuthProgress(observer, sequence, taskId, "exchanging", "授权成功，正在换取令牌…");
        MicrosoftAuthClient.Result result =
                microsoft.loginWithCodeModern(method, redirectUri, code, verifier);
        finishMicrosoftLogin(observer, sequence, taskId, result, clientId);
    }

    /** 设备码：用户在浏览器里输一次码，Core 轮询直到完成。 */
    private void runDeviceCodeFlow(String taskId, String clientId, long timeoutSeconds,
                                   java.util.concurrent.atomic.AtomicBoolean cancelled,
                                   java.util.concurrent.atomic.AtomicLong sequence,
                                   StreamObserver<AuthEvent> observer)
            throws MicrosoftAuthClient.AuthException, InterruptedException {

        MicrosoftAuthClient.Method method =
                MicrosoftAuthClient.methodFor(clientId, MicrosoftAuthClient.DEFAULT_REDIRECT_URI);
        MicrosoftAuthClient.DeviceCode device = microsoft.requestDeviceCode(method);
        LOG.info("微软登录（设备码）：user_code={} uri={}", device.userCode(), device.verificationUri());
        observer.onNext(AuthEvent.newBuilder()
                .setTaskId(taskId)
                .setSequence(sequence.incrementAndGet())
                .setDeviceCode(DeviceCodePrompt.newBuilder()
                        .setUserCode(device.userCode())
                        .setVerificationUri(device.verificationUri())
                        .setExpiresInSeconds(device.expiresIn())
                        .setIntervalSeconds(device.intervalSeconds())
                        .setMessage(device.message().isBlank()
                                ? "在浏览器里打开上面的地址，输入这个码即可完成登录。"
                                : device.message())
                        .build())
                .build());

        long deadline = System.currentTimeMillis() + Math.min(timeoutSeconds, device.expiresIn()) * 1000L;
        long interval = Math.max(2, device.intervalSeconds());
        MicrosoftAuthClient.Result result = null;
        while (System.currentTimeMillis() < deadline) {
            if (cancelled.get()) {
                return;
            }
            Thread.sleep(interval * 1000L);
            try {
                result = microsoft.pollDeviceCodeOnce(method, device.deviceCode());
                break;
            } catch (MicrosoftAuthClient.PendingException pending) {
                // 用户还没输完码：继续等，不打扰界面
                continue;
            }
        }
        if (result == null) {
            throw new MicrosoftAuthClient.AuthException("device_timeout",
                    "设备码已过期，请重新获取一次。");
        }
        emitAuthProgress(observer, sequence, taskId, "exchanging", "授权成功，正在换取令牌…");
        finishMicrosoftLogin(observer, sequence, taskId, result, clientId);
    }

    /** 登录收尾：保存账号、设为当前、推 account 帧。 */
    private void finishMicrosoftLogin(StreamObserver<AuthEvent> observer,
                                      java.util.concurrent.atomic.AtomicLong sequence,
                                      String taskId,
                                      MicrosoftAuthClient.Result result,
                                      String clientId) {
        Account account = Account.microsoft(result.username(), result.uuid(),
                result.accessToken(), result.refreshToken(), result.skinUrl(),
                result.skinModel(), result.expiresAtMs(), clientId);
        store.put(account);
        store.setActive(account.id());
        LOG.info("微软登录成功并已保存：{}（{}）", account.username(), account.uuid());
        observer.onNext(AuthEvent.newBuilder()
                .setTaskId(taskId)
                .setSequence(sequence.incrementAndGet())
                .setAccount(toProto(account, store.activeAccountId()))
                .build());
        observer.onCompleted();
    }

    private void emitAuthBrowser(StreamObserver<AuthEvent> observer,
                                 java.util.concurrent.atomic.AtomicLong sequence,
                                 String taskId, String url, String redirectUri, int port, long expiresSeconds) {
        observer.onNext(AuthEvent.newBuilder()
                .setTaskId(taskId)
                .setSequence(sequence.incrementAndGet())
                .setBrowser(BrowserLaunchRequest.newBuilder()
                        .setUrl(url)
                        .setRedirectUri(redirectUri)
                        .setCallbackPort(port)
                        .setExpiresInSeconds(expiresSeconds)
                        .setMessage("已在浏览器中打开微软登录页：登录完成后会自动返回，不用复制任何东西。")
                        .build())
                .build());
    }

    private void emitAuthProgress(StreamObserver<AuthEvent> observer,
                                  java.util.concurrent.atomic.AtomicLong sequence,
                                  String taskId, String stage, String message) {
        observer.onNext(AuthEvent.newBuilder()
                .setTaskId(taskId)
                .setSequence(sequence.incrementAndGet())
                .setProgress(AuthProgress.newBuilder().setStage(stage).setMessage(message).build())
                .build());
    }

    private void emitAuthError(StreamObserver<AuthEvent> observer,
                               java.util.concurrent.atomic.AtomicLong sequence,
                               String taskId, String message) {
        try {
            observer.onNext(AuthEvent.newBuilder()
                    .setTaskId(taskId)
                    .setSequence(sequence.incrementAndGet())
                    .setError(ErrorDetail.newBuilder()
                            .setCode(ErrorCode.ERROR_CODE_AUTH_FAILED)
                            .setMessage(message == null ? "微软登录失败" : message)
                            .setRetryable(true)
                            .setTaskId(taskId)
                            .build())
                    .build());
        } catch (RuntimeException e) {
            LOG.debug("推送登录错误帧失败（客户端可能已断开）：{}", e.toString());
        }
    }

    /**
     * 旧方案的「粘贴回调地址」入口。
     *
     * <p>保留只是为了给老版本界面一个明确答复：**该流程已被微软停用**，
     * 现在必须用自建 Azure 应用（见 {@link #startMicrosoftLogin}）。
     */
    @Override
    public void completeMicrosoftLogin(CompleteMicrosoftLoginRequest request,
                                       StreamObserver<AuthAccount> observer) {
        observer.onError(Status.UNIMPLEMENTED
                .withDescription("「粘贴回调地址」的旧登录流程已被微软停用（授权后会停在警告页）。"
                        + "请在账户页用新的微软登录（本机自动回调或设备码）；"
                        + "默认使用内置的、已获 Mojang 批准的 AppID，不需要配置任何东西。")
                .asRuntimeException());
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
            return refreshMicrosoftAccount(account);
        } catch (MicrosoftAuthClient.AuthException e) {
            LOG.warn("微软令牌续期失败（需要重新登录）：{}", e.getMessage());
            return account.withTokens("", "", 0);
        }
    }

    /**
     * 微软续期：refresh token 绑 client id，必须用当初登录时的那个。
     *
     * <p>老账号的 {@code msClientId} 可能是 16 位 hex（旧 Live 方案）或空（更早的版本）。
     * 空值时回退到内置 AppID；形态再交给 {@link MicrosoftAuthClient#methodFor} 选端点，
     * 这样旧账号至少能得到"需要重新登录"的可读提示，而不是直接崩。
     */
    private Account refreshMicrosoftAccount(Account account) throws MicrosoftAuthClient.AuthException {
        String clientId = account.msClientId().isBlank()
                ? resolveClientId("")
                : account.msClientId();
        MicrosoftAuthClient.Method method =
                MicrosoftAuthClient.methodFor(clientId, MicrosoftAuthClient.DEFAULT_REDIRECT_URI);
        MicrosoftAuthClient.Result result = microsoft.refresh(method, account.refreshToken());
        Account updated = account.withMicrosoftTokens(result.accessToken(),
                result.refreshToken(), result.skinUrl(), result.skinModel(), result.expiresAtMs())
                .withMicrosoftClientId(clientId);
        store.put(updated);
        LOG.info("微软令牌已续期：{}", updated.username());
        return updated;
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
