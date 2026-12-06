//! gRPC 客户端：连接 Java Core 并调用各服务。
//!
//! 关于鉴权：每个请求都插入 `dendrite-token` metadata。这里没有用复杂的
//! interceptor，而是集中在 `with_token` 一处，原因是「每个调用都必须带令牌」
//! 这件事在代码里显式可见，比隐藏在拦截器里更不容易漏。

pub mod proto {
    tonic::include_proto!("dendrite.launcher.v1");
}

use proto::core_service_client::CoreServiceClient;
use proto::crash_service_client::CrashServiceClient;
use proto::install_service_client::InstallServiceClient;
use tonic::metadata::MetadataValue;
use tonic::transport::{Channel, Endpoint};
use tonic::Request;

/// 与 Core 的已建立连接。
#[derive(Clone)]
pub struct CoreClient {
    channel: Channel,
    token: String,
}

impl CoreClient {
    /// 连接本地 Core。
    pub async fn connect(port: u16, token: String) -> Result<Self, String> {
        let endpoint = Endpoint::from_shared(format!("http://127.0.0.1:{port}"))
            .map_err(|e| format!("Core 地址非法: {e}"))?
            .connect_timeout(std::time::Duration::from_secs(10))
            .timeout(std::time::Duration::from_secs(120));

        let channel = endpoint
            .connect()
            .await
            .map_err(|e| format!("连接 Core 失败（127.0.0.1:{port}）: {e}"))?;

        Ok(Self { channel, token })
    }

    fn token_value(&self) -> MetadataValue<tonic::metadata::Ascii> {
        self.token
            .parse()
            .unwrap_or_else(|_| MetadataValue::from_static("invalid"))
    }

    /// 把令牌放进请求头。所有调用都必须经过这里。
    fn with_token<T>(&self, message: T) -> Request<T> {
        let mut request = Request::new(message);
        request
            .metadata_mut()
            .insert("dendrite-token", self.token_value());
        request
    }

    /// 就绪探测。
    pub async fn health(&self) -> Result<proto::HealthResponse, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        client
            .health(self.with_token(()))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// Java 环境探测。
    pub async fn get_java_env(
        &self,
        for_minecraft_version: Option<String>,
        force_rescan: bool,
    ) -> Result<proto::JavaEnvResponse, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        let request = proto::GetJavaEnvRequest {
            force_rescan,
            include_registry_scan: true,
            extra_search_paths: vec![],
            min_major_version: 0,
            for_minecraft_version: for_minecraft_version.unwrap_or_default(),
            for_loader: proto::LoaderKind::Unspecified as i32,
            timeout_ms: 20_000,
        };
        client
            .get_java_env(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 系统信息。
    pub async fn get_system_info(&self) -> Result<proto::SystemInfoResponse, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        client
            .get_system_info(self.with_token(()))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 可一键安装的 Java 运行时清单（Adoptium 官方 API）。
    pub async fn list_java_candidates(
        &self,
        force_refresh: bool,
    ) -> Result<proto::ListJavaCandidatesResponse, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        let request = proto::ListJavaCandidatesRequest { force_refresh };
        client
            .list_java_candidates(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 下载并安装一个 Java 运行时，返回流式进度。
    pub async fn install_java_runtime(
        &self,
        request: proto::InstallJavaRuntimeRequest,
    ) -> Result<tonic::Streaming<proto::JavaInstallProgress>, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        client
            .install_java_runtime(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 删除由本启动器安装的 Java 运行时。
    pub async fn remove_java_runtime(
        &self,
        path: String,
    ) -> Result<proto::RemoveJavaRuntimeResponse, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        let request = proto::RemoveJavaRuntimeRequest { path };
        client
            .remove_java_runtime(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 读取启动器设置（目录 + 出站代理及其来源）。
    pub async fn get_launcher_settings(&self) -> Result<proto::LauncherSettings, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        client
            .get_launcher_settings(self.with_token(()))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 修改启动器设置（出站代理 + 微软登录 client id）；校验在 Core 侧完成。
    pub async fn update_launcher_settings(
        &self,
        http_proxy: String,
        microsoft_client_id: String,
    ) -> Result<proto::LauncherSettings, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        let request = proto::UpdateLauncherSettingsRequest {
            http_proxy,
            microsoft_client_id,
        };
        client
            .update_launcher_settings(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 读取「新实例默认值」。
    pub async fn get_instance_defaults(&self) -> Result<proto::InstanceDefaults, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        client
            .get_instance_defaults(self.with_token(()))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 覆盖「新实例默认值」与全局默认 Java（全量提交；越界值由 Core 收敛后返回）。
    pub async fn update_instance_defaults(
        &self,
        request: proto::UpdateInstanceDefaultsRequest,
    ) -> Result<proto::InstanceDefaults, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        client
            .update_instance_defaults(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 探测本机其它启动器（只读目录结构）。
    pub async fn detect_external_launchers(&self) -> Result<proto::ExternalLauncherReport, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        client
            .detect_external_launchers(self.with_token(()))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 游戏目录清单（登记过的 + 生效的 + 平台默认）。
    pub async fn list_game_directories(&self) -> Result<proto::GameDirectoryList, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        client
            .list_game_directories(self.with_token(()))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 登记游戏目录（幂等）。
    pub async fn add_game_directory(
        &self,
        path: String,
    ) -> Result<proto::GameDirectoryList, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        let request = proto::AddGameDirectoryRequest { path };
        client
            .add_game_directory(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 从清单移除游戏目录。
    pub async fn remove_game_directory(
        &self,
        path: String,
    ) -> Result<proto::GameDirectoryList, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        let request = proto::RemoveGameDirectoryRequest { path };
        client
            .remove_game_directory(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 切换生效游戏目录（改配置，需重启 Core 生效）。
    pub async fn set_active_game_directory(
        &self,
        path: String,
    ) -> Result<proto::GameDirectoryList, String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        let request = proto::SetActiveGameDirectoryRequest { path };
        client
            .set_active_game_directory(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 崩溃诊断。
    pub async fn analyze_crash(
        &self,
        log_text: String,
        exit_code: i32,
    ) -> Result<proto::CrashAnalysisResponse, String> {
        let mut client = CrashServiceClient::new(self.channel.clone());
        let request = proto::CrashRequest {
            log_source: Some(proto::crash_request::LogSource::LogText(log_text)),
            exit_code,
            instance_id: String::new(),
            minecraft_version: String::new(),
            loader: proto::LoaderKind::Unspecified as i32,
            loader_version: String::new(),
            mods: vec![],
            java_version: String::new(),
            max_log_bytes: 4 * 1024 * 1024,
            crash_report_path: String::new(),
            include_evidence: true,
        };
        client
            .analyze_crash(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 列出启动器收录的全部加载器。
    pub async fn list_loaders(&self) -> Result<proto::ListLoadersResponse, String> {
        let mut client = InstallServiceClient::new(self.channel.clone());
        client
            .list_loaders(self.with_token(()))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 列出可安装的原版游戏版本（BMCLAPI 镜像优先）。
    ///
    /// `force_refresh = true` 会穿透 Core 的磁盘缓存强制联网（前端「刷新」按钮）。
    pub async fn list_game_versions(
        &self,
        include_snapshots: bool,
        limit: i32,
        force_refresh: bool,
    ) -> Result<proto::ListGameVersionsResponse, String> {
        let mut client = InstallServiceClient::new(self.channel.clone());
        let request = proto::ListGameVersionsRequest {
            include_snapshots,
            limit,
            force_refresh,
        };
        client
            .list_game_versions(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 安装原版游戏，返回流式安装进度。
    pub async fn install_game(
        &self,
        request: proto::InstallGameRequest,
    ) -> Result<tonic::Streaming<proto::InstallProgress>, String> {
        let mut client = InstallServiceClient::new(self.channel.clone());
        client
            .install_game(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 安装加载器，返回流式安装进度。
    pub async fn install_loader(
        &self,
        request: proto::LoaderRequest,
    ) -> Result<tonic::Streaming<proto::InstallProgress>, String> {
        let mut client = InstallServiceClient::new(self.channel.clone());
        client
            .install_loader(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 取消一个长任务（安装 / 下载）。
    pub async fn cancel_task(
        &self,
        task_id: String,
        cleanup_partial_output: bool,
    ) -> Result<proto::CancelTaskResponse, String> {
        let mut client = proto::core_service_client::CoreServiceClient::new(self.channel.clone());
        let request = proto::CancelTaskRequest {
            task_id,
            cleanup_partial_output,
        };
        client
            .cancel_task(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 列出任一加载器（fabric / quilt / forge / neoforge）的可选版本。
    pub async fn list_loader_versions(
        &self,
        minecraft_version: String,
        loader: proto::LoaderKind,
        include_snapshots: bool,
        force_refresh: bool,
    ) -> Result<proto::ListLoaderVersionsResponse, String> {
        let mut client = InstallServiceClient::new(self.channel.clone());
        let request = proto::ListLoaderVersionsRequest {
            minecraft_version,
            loader: loader as i32,
            include_snapshots,
            force_refresh,
        };
        client
            .list_loader_versions(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 列出 Fabric 加载器版本（阶段 3 首页会用到）。
    pub async fn list_fabric_versions(
        &self,
        minecraft_version: String,
    ) -> Result<proto::ListLoaderVersionsResponse, String> {
        let mut client = InstallServiceClient::new(self.channel.clone());
        let request = proto::ListLoaderVersionsRequest {
            minecraft_version,
            loader: proto::LoaderKind::Fabric as i32,
            include_snapshots: false,
            force_refresh: false,
        };
        client
            .list_loader_versions(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 请求 Core 优雅退出。
    pub async fn shutdown(&self) -> Result<(), String> {
        let mut client = CoreServiceClient::new(self.channel.clone());
        client
            .shutdown(self.with_token(()))
            .await
            .map(|_| ())
            .map_err(status_to_string)
    }

    // ------------------------------------------------------------------
    //  实例 / 游戏进程
    // ------------------------------------------------------------------

    fn instance_client(&self) -> proto::instance_service_client::InstanceServiceClient<Channel> {
        proto::instance_service_client::InstanceServiceClient::new(self.channel.clone())
    }

    /// 实例列表。
    pub async fn list_instances(&self) -> Result<proto::InstanceList, String> {
        let mut client = self.instance_client();
        client
            .list_instances(self.with_token(()))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 只读扫描的「识别问题」列表（坏 JSON / 半装版本 / 非法目录等）。
    pub async fn list_instance_scan_issues(
        &self,
    ) -> Result<proto::InstanceScanIssueList, String> {
        let mut client = self.instance_client();
        client
            .list_instance_scan_issues(self.with_token(()))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 实例详情。
    pub async fn get_instance(&self, instance_id: String) -> Result<proto::InstanceInfo, String> {
        let mut client = self.instance_client();
        let request = proto::InstanceRef { instance_id };
        client
            .get_instance(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 更新实例（提交完整 InstanceInfo；调用方先 get 再改再 update）。
    ///
    /// `clear_java_path = true` 表示清空实例自己的 Java、恢复「跟随全局默认 / 自动选择」；
    /// 为 false 时 `instance.java_path` 的空串仍表示「不修改」（旧语义）。
    pub async fn update_instance(
        &self,
        instance: proto::InstanceInfo,
        clear_java_path: bool,
    ) -> Result<proto::InstanceInfo, String> {
        let mut client = self.instance_client();
        let request = proto::UpdateInstanceRequest {
            instance: Some(instance),
            clear_java_path,
        };
        client
            .update_instance(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 克隆实例。
    pub async fn clone_instance(
        &self,
        source_instance_id: String,
        new_name: String,
        copy_mods: bool,
        copy_saves: bool,
        copy_config: bool,
    ) -> Result<proto::InstanceInfo, String> {
        let mut client = self.instance_client();
        let request = proto::CloneInstanceRequest {
            source_instance_id,
            new_name,
            copy_mods,
            copy_saves,
            copy_config,
        };
        client
            .clone_instance(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 新建实例（绑定一个已安装的版本）。
    pub async fn create_instance(
        &self,
        name: String,
        game_version: String,
        max_memory_mb: i32,
        isolation: Option<bool>,
        icon_path: Option<String>,
    ) -> Result<proto::InstanceInfo, String> {
        let mut client = self.instance_client();
        let mut request = proto::CreateInstanceRequest {
            name,
            game_version,
            max_memory_mb,
            icon_path: icon_path.unwrap_or_default(),
            ..Default::default()
        };
        if let Some(isolated) = isolation {
            request.isolation = if isolated {
                proto::InstanceIsolationMode::Isolated as i32
            } else {
                proto::InstanceIsolationMode::Shared as i32
            };
        }
        client
            .create_instance(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 删除实例。
    pub async fn delete_instance(
        &self,
        instance_id: String,
        delete_game_files: bool,
    ) -> Result<proto::DeleteInstanceResponse, String> {
        let mut client = self.instance_client();
        let request = proto::DeleteInstanceRequest {
            instance_id,
            delete_game_files,
        };
        client
            .delete_instance(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 启动游戏，返回**流式**事件（日志 / 状态 / 退出 / 崩溃诊断）。
    pub async fn launch_game(
        &self,
        instance_id: String,
        task_id: String,
    ) -> Result<tonic::Streaming<proto::LaunchLogResponse>, String> {
        let mut client = proto::game_service_client::GameServiceClient::new(self.channel.clone());
        let request = proto::LaunchRequest {
            task_id,
            instance: Some(proto::InstanceRef { instance_id }),
            ..Default::default()
        };
        client
            .launch_game(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 停止游戏。
    pub async fn stop_game(
        &self,
        instance_id: String,
        force: bool,
    ) -> Result<proto::StopGameResponse, String> {
        let mut client = proto::game_service_client::GameServiceClient::new(self.channel.clone());
        let request = proto::StopGameRequest {
            instance_id,
            force,
            grace_seconds: 10,
        };
        client
            .stop_game(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 查询单个实例的运行态。
    pub async fn get_run_state(&self, instance_id: String) -> Result<proto::RunState, String> {
        let mut client = proto::game_service_client::GameServiceClient::new(self.channel.clone());
        let request = proto::InstanceRef { instance_id };
        client
            .get_run_state(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 列出全部运行中的游戏。
    pub async fn list_running_games(&self) -> Result<proto::RunningGames, String> {
        let mut client = proto::game_service_client::GameServiceClient::new(self.channel.clone());
        client
            .list_running_games(self.with_token(()))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 重连游戏控制台（补发历史日志 + 续传实时流）。
    pub async fn attach_console(
        &self,
        request: proto::AttachConsoleRequest,
    ) -> Result<tonic::Streaming<proto::LaunchLogResponse>, String> {
        let mut client = proto::game_service_client::GameServiceClient::new(self.channel.clone());
        client
            .attach_console(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    // ------------------------------------------------------------------
    //  内容（Modrinth）
    // ------------------------------------------------------------------

    fn content_client(&self) -> proto::content_service_client::ContentServiceClient<Channel> {
        proto::content_service_client::ContentServiceClient::new(self.channel.clone())
    }

    /// 搜索模组 / 整合包 / 资源包 / 光影。
    pub async fn search_mods(
        &self,
        request: proto::SearchModsRequest,
    ) -> Result<proto::SearchModsResponse, String> {
        let mut client = self.content_client();
        client
            .search_mods(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 某项目的可用版本列表。
    pub async fn list_mod_versions(
        &self,
        request: proto::ListModVersionsRequest,
    ) -> Result<proto::ListModVersionsResponse, String> {
        let mut client = self.content_client();
        client
            .list_mod_versions(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 导入本地 `.mrpack` 整合包（建实例 + 装环境 + 拉文件 + 铺 overrides）。
    pub async fn install_modpack(
        &self,
        request: proto::InstallModpackRequest,
    ) -> Result<tonic::Streaming<proto::InstallProgress>, String> {
        let mut client = InstallServiceClient::new(self.channel.clone());
        client
            .install_modpack(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 安装模组，返回与安装原版/加载器同款的进度流。
    pub async fn install_mod(
        &self,
        request: proto::InstallModRequest,
    ) -> Result<tonic::Streaming<proto::InstallProgress>, String> {
        let mut client = self.content_client();
        client
            .install_mod(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    // ------------------------------------------------------------------
    //  账号 / 外置认证
    // ------------------------------------------------------------------
    fn auth_client(&self) -> proto::auth_service_client::AuthServiceClient<Channel> {
        proto::auth_service_client::AuthServiceClient::new(self.channel.clone())
    }

    /// 账号列表。
    pub async fn list_accounts(&self) -> Result<proto::ListAccountsResponse, String> {
        let mut client = self.auth_client();
        client
            .list_accounts(self.with_token(()))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 新增离线账号。
    pub async fn add_offline_account(
        &self,
        username: String,
    ) -> Result<proto::AuthAccount, String> {
        let mut client = self.auth_client();
        let request = proto::AddOfflineAccountRequest {
            username,
            uuid_override: String::new(),
        };
        client
            .add_offline_account(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 切换当前账号。
    pub async fn set_active_account(&self, account_id: String) -> Result<(), String> {
        let mut client = self.auth_client();
        let request = proto::SetActiveAccountRequest { account_id };
        client
            .set_active_account(self.with_token(request))
            .await
            .map(|_| ())
            .map_err(status_to_string)
    }

    /// 移除账号。
    pub async fn remove_account(&self, account_id: String) -> Result<(), String> {
        let mut client = self.auth_client();
        let request = proto::RemoveAccountRequest { account_id };
        client
            .remove_account(self.with_token(request))
            .await
            .map(|_| ())
            .map_err(status_to_string)
    }

    /// 刷新账号令牌。
    pub async fn refresh_account(&self, account_id: String) -> Result<proto::AuthAccount, String> {
        let mut client = self.auth_client();
        let request = proto::RefreshAccountRequest { account_id };
        client
            .refresh_account(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 微软登录：起一条登录流（授权码 + PKCE 本机回调，或设备码）。
    ///
    /// 这条流会一直开着直到登录成功/失败/超时/客户端取消，所以返回的是流本身，
    /// 由命令层转成前端 Channel。
    pub async fn start_microsoft_login(
        &self,
        request: proto::StartMicrosoftLoginRequest,
    ) -> Result<tonic::Streaming<proto::AuthEvent>, String> {
        let mut client = self.auth_client();
        client
            .start_microsoft_login(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 微软登录第二步：提交浏览器回调 URL，完成令牌链并保存账号。
    pub async fn complete_microsoft_login(
        &self,
        redirect_url: String,
    ) -> Result<proto::AuthAccount, String> {
        let mut client = self.auth_client();
        let request = proto::CompleteMicrosoftLoginRequest { redirect_url };
        client
            .complete_microsoft_login(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 检查实例本地 mods 目录（缺前置 / 重复 / 跨加载器）。
    pub async fn scan_mods(&self, instance_id: String) -> Result<proto::ModScanReport, String> {
        let mut client = self.content_client();
        let request = proto::ScanModsRequest { instance_id };
        client
            .scan_mods(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 把实例导出成 `.mrpack`。
    pub async fn export_modpack(
        &self,
        instance_id: String,
        output_path: String,
        pack_name: String,
        pack_version: String,
        include_saves: bool,
    ) -> Result<proto::ExportModpackResult, String> {
        let mut client = self.content_client();
        let request = proto::ExportModpackRequest {
            instance_id,
            output_path,
            pack_name,
            pack_version,
            include_saves,
        };
        client
            .export_modpack(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 移除外置认证服务器。
    pub async fn remove_external_server(&self, server_id: String) -> Result<(), String> {
        let mut client = self.auth_client();
        let request = proto::RemoveExternalServerRequest { server_id };
        client
            .remove_external_server(self.with_token(request))
            .await
            .map(|_| ())
            .map_err(status_to_string)
    }

    /// 已登记的外置认证服务器。
    pub async fn list_external_servers(
        &self,
    ) -> Result<proto::ListExternalServersResponse, String> {
        let mut client = self.auth_client();
        client
            .list_external_servers(self.with_token(()))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 登记外置认证服务器（会联网校验 meta）。
    pub async fn add_external_server(
        &self,
        api_root: String,
        name: String,
    ) -> Result<proto::ExternalServer, String> {
        let mut client = self.auth_client();
        let request = proto::AddExternalServerRequest {
            api_root,
            name,
            validate: true,
        };
        client
            .add_external_server(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }

    /// 在外置认证服务器上登录。
    pub async fn add_external_account(
        &self,
        api_root: String,
        username: String,
        password: String,
    ) -> Result<proto::AuthAccount, String> {
        let mut client = self.auth_client();
        let request = proto::AddExternalAccountRequest {
            server_id: String::new(),
            api_root,
            username,
            password,
        };
        client
            .add_external_account(self.with_token(request))
            .await
            .map(|response| response.into_inner())
            .map_err(status_to_string)
    }
}

fn status_to_string(status: tonic::Status) -> String {
    format!("{:?}: {}", status.code(), status.message())
}
