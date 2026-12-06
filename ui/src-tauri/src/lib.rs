//! Dendrite Launcher — Tauri 外壳。
//!
//! 职责边界很明确：
//! * **外壳不实现任何 Minecraft 逻辑**，只负责窗口、进程托管和协议转发；
//! * 所有业务能力都通过 gRPC 问 Java Core 要；
//! * Core 采用**懒启动**：第一次需要时拉起，之后的命令复用同一条连接。
mod core_process;
mod grpc_client;
use grpc_client::proto;
use grpc_client::CoreClient;
use serde::{Deserialize, Serialize};
use tauri::{Manager, State};
/// 一次会话：已启动的 Core 进程 + 已建立的 gRPC 连接。
struct Session {
    process: core_process::CoreProcess,
    client: CoreClient,
}
#[derive(Default)]
pub struct AppState {
    session: tokio::sync::Mutex<Option<Session>>,
}
// ---------------------------------------------------------------------------
//
//  返回给前端的 DTO（camelCase，便于 TS 直接消费）
// ---------------------------------------------------------------------------
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CoreStatusDto {
    pub running: bool,
    pub pid: u32,
    pub port: u16,
    pub protocol: String,
    pub core_version: String,
    /// 游戏目录（`.minecraft`），UI 的「打开游戏目录」用它    
    pub data_root: String,
    /// 启动器配置目录（config.json / 日志 / 锁）    
    pub config_root: String,
    /// 游戏目录是否仍为平台默认位置    
    pub game_directory_is_default: bool,
    pub capabilities: Vec<String>,
    pub data_lock_acquired: bool,
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct JavaRuntimeDto {
    pub path: String,
    pub home: String,
    pub vendor: String,
    pub version_string: String,
    pub major_version: i32,
    pub arch: String,
    pub is64_bit: bool,
    pub source: String,
    pub suitability_score: i32,
    pub is_recommended: bool,
    pub features: Vec<String>,
    pub probe_duration_ms: i64,
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct JavaEnvDto {
    pub runtimes: Vec<JavaRuntimeDto>,
    pub recommended_index: i32,
    pub scan_duration_ms: i64,
    pub warnings: Vec<String>,
    pub scanned_locations: Vec<String>,
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SystemInfoDto {
    pub os_name: String,
    pub os_version: String,
    pub os_family: String,
    pub cpu_logical_cores: i32,
    pub cpu_model: String,
    pub total_memory_bytes: i64,
    pub free_memory_bytes: i64,
    pub locale: String,
    pub data_root: String,
}
#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct EvidenceDto {
    pub line_number: i32,
    pub excerpt: String,
}
#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct FindingDto {
    pub rule_id: String,
    pub category: String,
    pub severity: String,
    pub title: String,
    pub advice: String,
    pub confidence: f64,
    pub decision_path: Vec<String>,
    pub actions: Vec<String>,
    pub related_mods: Vec<String>,
    pub evidence: Vec<EvidenceDto>,
}
#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct CrashAnalysisDto {
    pub primary_rule_id: String,
    pub crashed: bool,
    pub analysis_complete: bool,
    pub findings: Vec<FindingDto>,
    pub keywords: Vec<String>,
    pub crash_report_excerpt: String,
    pub elapsed_ms: i64,
    pub engine_version: String,
}
// ---------------------------------------------------------------------------
//
//  枚举 → 字符串（prost 已剥离枚举名前缀，这里统一转小写/原名给前端）
// ---------------------------------------------------------------------------
fn lower_enum<T: std::fmt::Debug + TryFrom<i32>>(value: i32) -> String {
    match T::try_from(value) {
        Ok(v) => format!("{v:?}").to_lowercase(),
        Err(_) => "unknown".to_string(),
    }
}
fn plain_enum<T: std::fmt::Debug + TryFrom<i32>>(value: i32) -> String {
    match T::try_from(value) {
        Ok(v) => format!("{v:?}"),
        Err(_) => "Unspecified".to_string(),
    }
}
// 让泛型约束可用：prost 生成的枚举都实现了 TryFrom<i32>
fn _assert_enums_impl_try_from() {
    let _ = proto::JavaArch::try_from(0i32);
    let _ = proto::JavaDiscoverySource::try_from(0i32);
    let _ = proto::CrashCategory::try_from(0i32);
    let _ = proto::AdviceSeverity::try_from(0i32);
    let _ = proto::SuggestedAction::try_from(0i32);
}
// ---------------------------------------------------------------------------
//
//  会话管理
// ---------------------------------------------------------------------------
/// 取（必要时拉起）一个可用的 Core 连接。
async fn session(state: &AppState) -> Result<CoreClient, String> {
    let mut guard = state.session.lock().await;
    if let Some(existing) = guard.as_mut() {
        if existing.process.is_alive() {
            return Ok(existing.client.clone());
        }
        eprintln!("[shell] 检测到 Core 已退出，准备重启");
        *guard = None;
    }
    eprintln!("[shell] 正在启动 Java Core…");
    let process = core_process::spawn().await?;
    eprintln!(
        "[shell] Core 已就绪：port={} pid={} protocol={}",
        process.port, process.pid, process.protocol
    );
    let client = CoreClient::connect(process.port, process.token.clone()).await?;
    let handle = client.clone();
    *guard = Some(Session { process, client });
    Ok(handle)
}
// ---------------------------------------------------------------------------
//
//  Tauri 命令
// ---------------------------------------------------------------------------
/// 确保 Core 已启动，并返回其状态。前端首屏调用一次即可。
#[tauri::command]
async fn bootstrap_core(state: State<'_, AppState>) -> Result<CoreStatusDto, String> {
    let client = session(&state).await?;
    let health = client.health().await?;
    let (pid, port, protocol) = {
        let guard = state.session.lock().await;
        match guard.as_ref() {
            Some(s) => (s.process.pid, s.process.port, s.process.protocol.clone()),
            None => (0, 0, String::new()),
        }
    };
    Ok(CoreStatusDto {
        running: health.ready,
        pid,
        port,
        protocol,
        core_version: health.core_version,
        data_root: health.data_root,
        config_root: health.config_root,
        game_directory_is_default: health.game_directory_is_default,
        capabilities: health.capabilities,
        data_lock_acquired: health.data_lock_acquired,
    })
}
/// 探测本机 Java 环境。
#[tauri::command]
async fn get_java_env(
    state: State<'_, AppState>,
    for_minecraft_version: Option<String>,
    force_rescan: bool,
) -> Result<JavaEnvDto, String> {
    let client = session(&state).await?;
    let response = client
        .get_java_env(for_minecraft_version, force_rescan)
        .await?;
    let runtimes = response
        .runtimes
        .into_iter()
        .map(|runtime| JavaRuntimeDto {
            path: runtime.path,
            home: runtime.home,
            vendor: runtime.vendor,
            version_string: runtime.version_string,
            major_version: runtime.major_version,
            arch: lower_enum::<proto::JavaArch>(runtime.arch),
            is64_bit: runtime.is_64bit,
            source: lower_enum::<proto::JavaDiscoverySource>(runtime.source),
            suitability_score: runtime.suitability_score,
            is_recommended: runtime.is_recommended,
            features: runtime.features,
            probe_duration_ms: runtime.probe_duration_ms,
        })
        .collect();
    Ok(JavaEnvDto {
        runtimes,
        recommended_index: response.recommended_index,
        scan_duration_ms: response.scan_duration_ms,
        warnings: response.warnings,
        scanned_locations: response.scanned_locations,
    })
}
// ---------------------------------------------------------------------------
//  Java 一键安装（Adoptium 官方包）
// ---------------------------------------------------------------------------

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct JavaCandidateDto {
    pub major_version: i32,
    pub release_name: String,
    pub vendor: String,
    pub image_type: String,
    pub archive_type: String,
    pub os: String,
    pub arch: String,
    pub download_url: String,
    pub size_bytes: i64,
    /// 官方 SHA256；空 = 清单没给（Core 会在安装时再去 `.sha256.txt` 现取）
    pub checksum_sha256: String,
    /// 适合哪些 Minecraft 版本（人话）
    pub suits: String,
    pub installed: bool,
    pub installed_path: String,
    pub installed_version: String,
    /// true = 装在启动器自己的 jre 目录里，允许删除
    pub managed: bool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct JavaCandidatesDto {
    pub candidates: Vec<JavaCandidateDto>,
    pub notices: Vec<String>,
    pub from_cache: bool,
    pub elapsed_ms: i64,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct JavaInstallEventDto {
    pub task_id: String,
    pub sequence: i64,
    pub timestamp_ms: i64,
    /// resolving / downloading / verifying / extracting / probing / completed / failed / cancelled
    pub stage: String,
    /// 0.0 ~ 1.0
    pub progress: f64,
    pub message: String,
    /// 下载字节进度（非下载阶段为 0）
    pub bytes_received: i64,
    pub bytes_total: i64,
    pub bytes_per_second: i64,
    pub installed_home: Option<String>,
    pub installed_executable: Option<String>,
    pub installed_version: Option<String>,
    pub error_message: Option<String>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoveJavaResultDto {
    pub removed: bool,
    pub reason: String,
}

fn java_install_stage_name(value: i32) -> String {
    match proto::JavaInstallStage::try_from(value) {
        Ok(proto::JavaInstallStage::Resolving) => "resolving",
        Ok(proto::JavaInstallStage::Downloading) => "downloading",
        Ok(proto::JavaInstallStage::Verifying) => "verifying",
        Ok(proto::JavaInstallStage::Extracting) => "extracting",
        Ok(proto::JavaInstallStage::Probing) => "probing",
        Ok(proto::JavaInstallStage::Completed) => "completed",
        Ok(proto::JavaInstallStage::Failed) => "failed",
        Ok(proto::JavaInstallStage::Cancelled) => "cancelled",
        _ => "unknown",
    }
    .to_string()
}

fn to_java_install_event(frame: proto::JavaInstallProgress) -> JavaInstallEventDto {
    let (bytes_received, bytes_total, bytes_per_second) = match frame.transfer {
        Some(transfer) => (
            transfer.bytes_received,
            transfer.bytes_total,
            transfer.bytes_per_second,
        ),
        None => (0, 0, 0),
    };
    JavaInstallEventDto {
        task_id: frame.task_id,
        sequence: frame.sequence,
        timestamp_ms: frame.timestamp_ms,
        stage: java_install_stage_name(frame.stage),
        progress: frame.progress,
        message: frame.message,
        bytes_received,
        bytes_total,
        bytes_per_second,
        installed_home: non_empty(frame.installed_home),
        installed_executable: non_empty(frame.installed_executable),
        installed_version: non_empty(frame.installed_version),
        error_message: frame.error.map(|error| error.message),
    }
}

/// 列出可一键安装的 Java 运行时（来源：Adoptium 官方 API）。
#[tauri::command]
async fn list_java_candidates(
    state: State<'_, AppState>,
    force_refresh: Option<bool>,
) -> Result<JavaCandidatesDto, String> {
    let client = session(&state).await?;
    let response = client
        .list_java_candidates(force_refresh.unwrap_or(false))
        .await?;
    Ok(JavaCandidatesDto {
        candidates: response
            .candidates
            .into_iter()
            .map(|candidate| JavaCandidateDto {
                major_version: candidate.major_version,
                release_name: candidate.release_name,
                vendor: candidate.vendor,
                image_type: candidate.image_type,
                archive_type: candidate.archive_type,
                os: candidate.os,
                arch: candidate.arch,
                download_url: candidate.download_url,
                size_bytes: candidate.size_bytes,
                checksum_sha256: candidate.checksum_sha256,
                suits: candidate.suits,
                installed: candidate.installed,
                installed_path: candidate.installed_path,
                installed_version: candidate.installed_version,
                managed: candidate.managed,
            })
            .collect(),
        notices: response.notices,
        from_cache: response.from_cache,
        elapsed_ms: response.elapsed_ms,
    })
}

/// 下载并安装一个 Java 运行时（流式进度）。
#[tauri::command]
#[allow(clippy::too_many_arguments)]
async fn install_java_runtime(
    state: State<'_, AppState>,
    major_version: i32,
    download_url: Option<String>,
    checksum_sha256: Option<String>,
    release_name: Option<String>,
    size_bytes: Option<i64>,
    task_id: Option<String>,
    on_event: tauri::ipc::Channel<JavaInstallEventDto>,
) -> Result<String, String> {
    let client = session(&state).await?;
    let task = task_id
        .filter(|value| !value.is_empty())
        .unwrap_or_else(simple_task_id);
    let request = proto::InstallJavaRuntimeRequest {
        task_id: task.clone(),
        major_version,
        download_url: download_url.unwrap_or_default(),
        checksum_sha256: checksum_sha256.unwrap_or_default(),
        size_bytes: size_bytes.unwrap_or(-1),
        release_name: release_name.unwrap_or_default(),
    };
    let stream = client.install_java_runtime(request).await?;
    tauri::async_runtime::spawn(async move {
        let mut stream = stream;
        loop {
            match stream.message().await {
                Ok(Some(frame)) => {
                    if on_event.send(to_java_install_event(frame)).is_err() {
                        break;
                    }
                }
                Ok(None) => break,
                Err(status) => {
                    let _ = on_event.send(JavaInstallEventDto {
                        task_id: String::new(),
                        sequence: -1,
                        timestamp_ms: 0,
                        stage: "failed".to_string(),
                        progress: 0.0,
                        message: format!("安装流出错：{}", status.message()),
                        bytes_received: 0,
                        bytes_total: 0,
                        bytes_per_second: 0,
                        installed_home: None,
                        installed_executable: None,
                        installed_version: None,
                        error_message: Some(status.to_string()),
                    });
                    break;
                }
            }
        }
    });
    Ok(task)
}

/// 删除由本启动器安装的 Java 运行时（系统装的会被 Core 拒绝）。
#[tauri::command]
async fn remove_java_runtime(
    state: State<'_, AppState>,
    path: String,
) -> Result<RemoveJavaResultDto, String> {
    let client = session(&state).await?;
    let response = client.remove_java_runtime(path).await?;
    Ok(RemoveJavaResultDto {
        removed: response.removed,
        reason: response.reason,
    })
}

/// 在资源管理器里定位一个文件/目录（只接受已存在的绝对路径，不经 shell）。
///
/// 「游戏意外退出」弹窗要能一键打开崩溃报告与日志目录：让用户自己去
/// `%APPDATA%\.minecraft` 里翻文件，等于这个功能没做。
#[tauri::command]
fn reveal_path(path: String) -> Result<(), String> {
    let target = std::path::Path::new(&path);
    if path.trim().is_empty() {
        return Err("没有给出路径".to_string());
    }
    if !target.is_absolute() {
        return Err(format!("只接受绝对路径：{path}"));
    }
    if !target.exists() {
        return Err(format!("路径不存在：{path}"));
    }
    #[cfg(target_os = "windows")]
    {
        // explorer.exe 即使成功也常返回非 0，这里只关心能否拉起，不检查退出码
        let mut command = std::process::Command::new("explorer.exe");
        if target.is_dir() {
            command.arg(&path);
        } else {
            command.arg(format!("/select,{path}"));
        }
        command
            .spawn()
            .map_err(|e| format!("打开资源管理器失败：{e}"))?;
        return Ok(());
    }
    #[cfg(target_os = "macos")]
    {
        let mut command = std::process::Command::new("open");
        if target.is_dir() {
            command.arg(&path);
        } else {
            command.arg("-R").arg(&path);
        }
        command
            .spawn()
            .map_err(|e| format!("打开访达失败：{e}"))?;
        return Ok(());
    }
    #[cfg(all(unix, not(target_os = "macos")))]
    {
        let directory = if target.is_dir() {
            target.to_path_buf()
        } else {
            target.parent().unwrap_or(target).to_path_buf()
        };
        std::process::Command::new("xdg-open")
            .arg(directory)
            .spawn()
            .map_err(|e| format!("打开文件管理器失败：{e}"))?;
        return Ok(());
    }
    #[allow(unreachable_code)]
    Err("当前平台不支持打开文件位置".to_string())
}

/// 系统信息（内存规划、界面上展示）。
#[tauri::command]
async fn get_system_info(state: State<'_, AppState>) -> Result<SystemInfoDto, String> {
    let client = session(&state).await?;
    let info = client.get_system_info().await?;
    Ok(SystemInfoDto {
        os_name: info.os_name,
        os_version: info.os_version,
        os_family: lower_enum::<proto::OsFamily>(info.os_family),
        cpu_logical_cores: info.cpu_logical_cores,
        cpu_model: info.cpu_model,
        total_memory_bytes: info.total_memory_bytes,
        free_memory_bytes: info.free_memory_bytes,
        locale: info.locale,
        data_root: info.data_root,
    })
}
/// 启动器设置（目录 + 出站代理及其生效来源）。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LauncherSettingsDto {
    pub config_root: String,
    pub game_directory: String,
    pub game_directory_is_default: bool,
    /// 配置文件里存的值（空 = 没配过）。    
    pub http_proxy: String,
    /// 实际生效的代理端点（空 = 直连）。    
    pub http_proxy_effective: String,
    /// "system-property" / "env:DENDRITE_HTTP_PROXY" / … / "config" / "none"    
    pub http_proxy_source: String,
    pub http_proxy_explicit_direct: bool,
    /// 下载源策略摘要（当前只读，按用途逐条列出实际生效的源/镜像链）    
    pub download_sources: Vec<String>,
    /// CurseForge 是否已配置官方 Key    
    pub curseforge_official: bool,
    /// 下载源明细（原始 host→镜像映射，界面默认折叠）    
    pub download_source_details: Vec<String>,
    /// 微软登录用的 Azure 应用 client id（配置值，可能为空）    
    pub microsoft_client_id: String,
    /// 是否已有可用 client id（配置或环境变量）    
    pub microsoft_client_configured: bool,
    /// "config" / "env:DENDRITE_MS_CLIENT_ID" / "none"    
    pub microsoft_client_source: String,
}
fn to_settings_dto(settings: proto::LauncherSettings) -> LauncherSettingsDto {
    LauncherSettingsDto {
        config_root: settings.config_root,
        game_directory: settings.game_directory,
        game_directory_is_default: settings.game_directory_is_default,
        http_proxy: settings.http_proxy,
        http_proxy_effective: settings.http_proxy_effective,
        http_proxy_source: settings.http_proxy_source,
        http_proxy_explicit_direct: settings.http_proxy_explicit_direct,
        download_sources: settings.download_sources,
        curseforge_official: settings.curseforge_official,
        download_source_details: settings.download_source_details,
        microsoft_client_id: settings.microsoft_client_id,
        microsoft_client_configured: settings.microsoft_client_configured,
        microsoft_client_source: settings.microsoft_client_source,
    }
}
/// 读取启动器设置。
#[tauri::command]
async fn get_launcher_settings(state: State<'_, AppState>) -> Result<LauncherSettingsDto, String> {
    let client = session(&state).await?;
    let settings = client.get_launcher_settings().await?;
    Ok(to_settings_dto(settings))
}
/// 修改启动器设置（校验在 Core 侧做：格式不对直接拒绝，不会落盘一个连不通的地址）。
#[tauri::command]
async fn update_launcher_settings(
    state: State<'_, AppState>,
    http_proxy: Option<String>,
    microsoft_client_id: Option<String>,
) -> Result<LauncherSettingsDto, String> {
    let client = session(&state).await?;
    // 两个字段一起提交：Core 侧是"整笔校验、整笔落盘"，避免改一个把另一个清空
    let settings = client
        .update_launcher_settings(
            http_proxy.unwrap_or_default(),
            microsoft_client_id.unwrap_or_default(),
        )
        .await?;
    Ok(to_settings_dto(settings))
}
/// 「新实例默认值」+ 全局默认 Java：设置页编辑，创建实例 / 启动游戏时生效。
#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InstanceDefaultsDto {
    pub max_memory_mb: i32,
    /// "isolated" / "shared"
    pub isolation: String,
    pub window_width: i32,
    pub window_height: i32,
    pub extra_jvm_args: Vec<String>,
    pub extra_game_args: Vec<String>,
    /// 全局默认 Java（java 可执行文件绝对路径）；空 = 未设置（启动时自动选择）。
    #[serde(default)]
    pub java_path: String,
    /// true = 清空全局默认 Java（恢复自动选择）。只在提交时使用，读取回显恒为 false。
    #[serde(default)]
    pub clear_java_path: bool,
}
fn to_defaults_dto(defaults: proto::InstanceDefaults) -> InstanceDefaultsDto {
    InstanceDefaultsDto {
        max_memory_mb: defaults.max_memory_mb,
        isolation: defaults.isolation,
        window_width: defaults.window_width,
        window_height: defaults.window_height,
        extra_jvm_args: defaults.extra_jvm_args,
        extra_game_args: defaults.extra_game_args,
        java_path: defaults.java_path,
        // 读取没有「清空」语义，避免前端把回显原样提交时被当成一次清空
        clear_java_path: false,
    }
}
/// 读取新实例默认值。
#[tauri::command]
async fn get_instance_defaults(state: State<'_, AppState>) -> Result<InstanceDefaultsDto, String> {
    let client = session(&state).await?;
    let defaults = client.get_instance_defaults().await?;
    Ok(to_defaults_dto(defaults))
}
/// 覆盖新实例默认值（全量提交；越界值由 Core 收敛，返回的是生效值）。
#[tauri::command]
async fn update_instance_defaults(
    state: State<'_, AppState>,
    defaults: InstanceDefaultsDto,
) -> Result<InstanceDefaultsDto, String> {
    let client = session(&state).await?;
    let request = proto::UpdateInstanceDefaultsRequest {
        max_memory_mb: defaults.max_memory_mb,
        isolation: defaults.isolation,
        window_width: defaults.window_width,
        window_height: defaults.window_height,
        extra_jvm_args: defaults.extra_jvm_args,
        extra_game_args: defaults.extra_game_args,
        java_path: defaults.java_path,
        clear_java_path: defaults.clear_java_path,
    };
    let effective = client.update_instance_defaults(request).await?;
    Ok(to_defaults_dto(effective))
}
/// 只改「全局默认 Java」：`java_path` 传空串/null = 恢复自动选择，返回生效后的完整默认值。
///
/// 为什么不复用 `update_instance_defaults`：那个命令是**全量提交**，而设置页的 Java 分区
/// 只持有 Java 这一项；为了换个 Java 把内存/窗口等默认值一起提交，传错一个字段就会
/// 改掉用户别的设置。这里先读当前值、只替换 Java、再整笔提交，调用方不用自己拼全量对象。
#[tauri::command]
async fn set_default_java(
    state: State<'_, AppState>,
    java_path: Option<String>,
) -> Result<InstanceDefaultsDto, String> {
    let client = session(&state).await?;
    let current = client.get_instance_defaults().await?;
    let trimmed = java_path.unwrap_or_default().trim().to_string();
    let clear_java_path = trimmed.is_empty();
    let request = proto::UpdateInstanceDefaultsRequest {
        max_memory_mb: current.max_memory_mb,
        isolation: current.isolation,
        window_width: current.window_width,
        window_height: current.window_height,
        extra_jvm_args: current.extra_jvm_args,
        extra_game_args: current.extra_game_args,
        java_path: trimmed,
        // 空串是「恢复自动选择」的显式意图（这个命令只改 Java，没有"保持现状"的含义）
        clear_java_path,
    };
    let effective = client.update_instance_defaults(request).await?;
    Ok(to_defaults_dto(effective))
}
/// 一个已知的游戏目录。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct GameDirectoryDto {
    pub path: String,
    pub is_active: bool,
    pub is_platform_default: bool,
    pub exists: bool,
    pub version_count: i32,
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct GameDirectoryListDto {
    pub directories: Vec<GameDirectoryDto>,
    pub active_path: String,
    pub restart_required: bool,
}
fn to_directory_list_dto(list: proto::GameDirectoryList) -> GameDirectoryListDto {
    GameDirectoryListDto {
        active_path: list.active_path,
        restart_required: list.restart_required,
        directories: list
            .directories
            .into_iter()
            .map(|entry| GameDirectoryDto {
                path: entry.path,
                is_active: entry.is_active,
                is_platform_default: entry.is_platform_default,
                exists: entry.exists,
                version_count: entry.version_count,
            })
            .collect(),
    }
}
/// 一个被探测到的外部启动器。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ExternalLauncherDto {
    /// "hmcl" / "prism" / "official"    
    pub kind: String,
    pub root: String,
    pub exists: bool,
    pub game_directories: Vec<String>,
    pub instance_count: i32,
    pub note: String,
}
/// 探测本机其它启动器（只读目录结构，不碰它们的账号数据）。
#[tauri::command]
async fn detect_external_launchers(
    state: State<'_, AppState>,
) -> Result<Vec<ExternalLauncherDto>, String> {
    let client = session(&state).await?;
    let report = client.detect_external_launchers().await?;
    Ok(report
        .launchers
        .into_iter()
        .map(|launcher| ExternalLauncherDto {
            kind: launcher.kind,
            root: launcher.root,
            exists: launcher.exists,
            game_directories: launcher.game_directories,
            instance_count: launcher.instance_count,
            note: launcher.note,
        })
        .collect())
}
/// 列出已知游戏目录。
#[tauri::command]
async fn list_game_directories(state: State<'_, AppState>) -> Result<GameDirectoryListDto, String> {
    let client = session(&state).await?;
    Ok(to_directory_list_dto(client.list_game_directories().await?))
}
/// 登记一个游戏目录。
#[tauri::command]
async fn add_game_directory(
    state: State<'_, AppState>,
    path: String,
) -> Result<GameDirectoryListDto, String> {
    let client = session(&state).await?;
    Ok(to_directory_list_dto(
        client.add_game_directory(path).await?,
    ))
}
/// 从清单移除一个游戏目录。
#[tauri::command]
async fn remove_game_directory(
    state: State<'_, AppState>,
    path: String,
) -> Result<GameDirectoryListDto, String> {
    let client = session(&state).await?;
    Ok(to_directory_list_dto(
        client.remove_game_directory(path).await?,
    ))
}
/// 切换生效的游戏目录，并**自动重启 Core** 让它真正生效。
///
/// 为什么要重启：`GameDirectory` 在 Core 启动时注入给所有服务（安装器、启动器、内容服务），
/// 热替换会造出"实例用一个目录、安装器用另一个"的半新半旧状态。重启是唯一干净的做法，
/// 所以这里把「改配置 → 重启 → 取新清单」串成一个动作，前端只需点一次。
#[tauri::command]
async fn set_active_game_directory(
    state: State<'_, AppState>,
    path: String,
) -> Result<GameDirectoryListDto, String> {
    let client = session(&state).await?;
    let switched = client.set_active_game_directory(path).await?;
    if !switched.restart_required {
        return Ok(to_directory_list_dto(switched));
    }
    drop(client);
    restart_core_inner(&state).await?;
    let client = session(&state).await?;
    Ok(to_directory_list_dto(client.list_game_directories().await?))
}
/// 重启 Core（游戏在跑时拒绝）。
#[tauri::command]
async fn restart_core(state: State<'_, AppState>) -> Result<CoreStatusDto, String> {
    restart_core_inner(&state).await?;
    bootstrap_core(state).await
}
/// 真正的重启实现：先确认没有游戏在跑，再 shutdown + 重新拉起。
async fn restart_core_inner(state: &AppState) -> Result<(), String> {
    {
        // 有游戏在跑就不能重启：Core 负责监督游戏进程，重启等于把它扔了
        if let Ok(client) = session(state).await {
            if let Ok(running) = client.list_running_games().await {
                if !running.games.is_empty() {
                    return Err("有游戏正在运行，切换目录需要重启 Core——请先退出游戏".to_string());
                }
            }
        }
    }
    {
        let mut guard = state.session.lock().await;
        if let Some(existing) = guard.as_mut() {
            let _ = existing.client.shutdown().await;
            existing.process.terminate();
        }
        *guard = None;
    }
    Ok(())
}
/// 选取一个本地文件夹（游戏目录 / 壁纸目录等）。
#[tauri::command]
async fn pick_folder(title: Option<String>) -> Result<Option<String>, String> {
    let mut dialog = rfd::FileDialog::new();
    if let Some(title) = title {
        dialog = dialog.set_title(title);
    }
    tauri::async_runtime::spawn_blocking(move || {
        Ok(dialog.pick_folder().map(|path| path.display().to_string()))
    })
    .await
    .map_err(|e| format!("文件夹对话框失败: {e}"))?
}
/// 崩溃诊断。
#[tauri::command]
async fn analyze_crash(
    state: State<'_, AppState>,
    log_text: String,
    exit_code: i32,
) -> Result<CrashAnalysisDto, String> {
    let client = session(&state).await?;
    let analysis = client.analyze_crash(log_text, exit_code).await?;
    Ok(to_analysis_dto(analysis))
}

/// proto 的崩溃分析 → 前端 DTO。
///
/// 抽出来是因为有**两处**要用同一份映射：
/// 用户主动分析（analyze_crash）和启动流里随崩溃一起推下来的 crash_hint。
/// 两处各写一份迟早会漂移（字段少一个就会让"意外退出"弹窗里没有结论）。
fn to_analysis_dto(analysis: proto::CrashAnalysisResponse) -> CrashAnalysisDto {
    let findings = analysis
        .findings
        .into_iter()
        .map(|finding| FindingDto {
            rule_id: finding.rule_id,
            category: plain_enum::<proto::CrashCategory>(finding.category),
            severity: plain_enum::<proto::AdviceSeverity>(finding.severity),
            title: finding.title,
            advice: finding.advice,
            confidence: finding.confidence,
            decision_path: finding.decision_path,
            actions: finding
                .actions
                .into_iter()
                .map(|action| plain_enum::<proto::SuggestedAction>(action))
                .collect(),
            related_mods: finding.related_mods,
            evidence: finding
                .evidence
                .into_iter()
                .map(|evidence| EvidenceDto {
                    line_number: evidence.line_number,
                    excerpt: evidence.excerpt,
                })
                .collect(),
        })
        .collect();
    CrashAnalysisDto {
        primary_rule_id: analysis.primary_rule_id,
        crashed: analysis.crashed,
        analysis_complete: analysis.analysis_complete,
        findings,
        keywords: analysis.keywords,
        crash_report_excerpt: analysis.crash_report_excerpt,
        elapsed_ms: analysis.elapsed_ms,
        engine_version: analysis.engine_version,
    }
}
/// 列出 Fabric 加载器版本（首页"新建实例"用）。
#[tauri::command]
async fn list_loader_versions(
    state: State<'_, AppState>,
    minecraft_version: String,
    loader: String,
    include_snapshots: Option<bool>,
    force_refresh: Option<bool>,
) -> Result<Vec<LoaderVersionDto>, String> {
    let client = session(&state).await?;
    let response = client
        .list_loader_versions(
            minecraft_version,
            loader_kind_from_name(&loader),
            include_snapshots.unwrap_or(false),
            force_refresh.unwrap_or(false),
        )
        .await?;
    Ok(response
        .versions
        .into_iter()
        .map(|version| LoaderVersionDto {
            version: version.version,
            is_recommended: version.is_recommended,
            is_latest: version.is_latest,
            note: version.note,
        })
        .collect())
}
#[tauri::command]
async fn list_fabric_versions(
    state: State<'_, AppState>,
    minecraft_version: String,
) -> Result<Vec<LoaderVersionDto>, String> {
    let client = session(&state).await?;
    let response = client.list_fabric_versions(minecraft_version).await?;
    Ok(response
        .versions
        .into_iter()
        .map(|version| LoaderVersionDto {
            version: version.version,
            is_recommended: version.is_recommended,
            is_latest: version.is_latest,
            note: version.note,
        })
        .collect())
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LoaderVersionDto {
    pub version: String,
    pub is_recommended: bool,
    pub is_latest: bool,
    pub note: String,
}
// ---------------------------------------------------------------------------
//
//  账号 / 外置认证命令
// ---------------------------------------------------------------------------
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AccountDto {
    pub account_id: String,
    pub username: String,
    pub uuid: String,
    /// "offline" / "microsoft" / "external"    
    pub kind: String,
    pub token_valid: bool,
    pub is_active: bool,
    pub server_id: String,
    pub server_name: String,
    /// 皮肤 PNG 地址（微软账号登录时由档案接口带回；离线/外置为空）。    
    pub skin_url: String,
}
/// 本地模组检查结果。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ModScanReportDto {
    pub instance_id: String,
    pub jar_count: i32,
    pub recognised_mods: i32,
    pub elapsed_ms: i64,
    /// true = 有 FATAL 级发现，这个实例大概率起不来。    
    pub has_fatal: bool,
    pub mods: Vec<ScannedModDto>,
    pub issues: Vec<ModIssueDto>,
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ScannedModDto {
    pub file_name: String,
    pub mod_id: String,
    pub name: String,
    pub version: String,
    /// "fabric" / "quilt" / "forge" / "neoforge" / "unknown"    
    pub loader_format: String,
    pub size_bytes: i64,
    pub recognised: bool,
    pub missing_dependencies: Vec<String>,
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ModIssueDto {
    /// "FATAL" / "WARNING" / "INFO"    
    pub severity: String,
    pub kind: String,
    pub title: String,
    pub detail: String,
    pub files: Vec<String>,
}
/// 整合包导出结果。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ExportModpackDto {
    pub path: String,
    pub file_count: i32,
    pub bytes: i64,
    pub warnings: Vec<String>,
}
/// 微软登录流的一帧。
///
/// 一条流里可能出现：打开浏览器（browser）→ 等待/换取令牌（progress）→ 账号（account），
/// 或者设备码（deviceCode）→ progress → account，失败则走 error（终止）。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AuthEventDto {
    pub task_id: String,
    pub sequence: i64,
    /// browser / deviceCode / progress / account / error
    pub kind: String,
    pub url: Option<String>,
    pub redirect_uri: Option<String>,
    pub callback_port: Option<i32>,
    pub message: Option<String>,
    pub user_code: Option<String>,
    pub verification_uri: Option<String>,
    pub expires_in_seconds: Option<i64>,
    pub interval_seconds: Option<i64>,
    /// progress 帧的阶段短码：waiting_callback / exchanging / xbox / minecraft
    pub stage: Option<String>,
    pub account: Option<AccountDto>,
    pub error_message: Option<String>,
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ExternalServerDto {
    pub server_id: String,
    pub name: String,
    pub api_root: String,
    pub register_url: String,
    pub reachable: bool,
    pub implementation: String,
}
fn account_kind_name(value: i32) -> String {
    match proto::AccountType::try_from(value) {
        Ok(proto::AccountType::Offline) => "offline".to_string(),
        Ok(proto::AccountType::Microsoft) => "microsoft".to_string(),
        Ok(proto::AccountType::AuthlibInjector) => "external".to_string(),
        _ => "unknown".to_string(),
    }
}
fn to_account_dto(account: proto::AuthAccount) -> AccountDto {
    AccountDto {
        account_id: account.account_id,
        username: account.username,
        uuid: account.uuid,
        kind: account_kind_name(account.r#type),
        token_valid: account.token_valid,
        is_active: account.is_active,
        server_id: account.server_id,
        server_name: account.server_name,
        skin_url: account.avatar_url,
    }
}
/// 列出所有账号。
#[tauri::command]
async fn list_accounts(state: State<'_, AppState>) -> Result<Vec<AccountDto>, String> {
    let client = session(&state).await?;
    let response = client.list_accounts().await?;
    Ok(response.accounts.into_iter().map(to_account_dto).collect())
}
/// 新增离线账号。
#[tauri::command]
async fn add_offline_account(
    state: State<'_, AppState>,
    username: String,
) -> Result<AccountDto, String> {
    let client = session(&state).await?;
    client
        .add_offline_account(username)
        .await
        .map(to_account_dto)
}
/// 切换当前账号。
#[tauri::command]
async fn set_active_account(state: State<'_, AppState>, account_id: String) -> Result<(), String> {
    let client = session(&state).await?;
    client.set_active_account(account_id).await
}
/// 列出外置认证服务器。
#[tauri::command]
async fn list_external_servers(
    state: State<'_, AppState>,
) -> Result<Vec<ExternalServerDto>, String> {
    let client = session(&state).await?;
    let response = client.list_external_servers().await?;
    Ok(response
        .servers
        .into_iter()
        .map(|server| ExternalServerDto {
            server_id: server.server_id,
            name: server.name,
            api_root: server.api_root,
            register_url: server.register_url,
            reachable: server.reachable,
            implementation: server.implementation,
        })
        .collect())
}
/// 登记外置认证服务器（会联网校验其 meta）。
#[tauri::command]
async fn add_external_server(
    state: State<'_, AppState>,
    api_root: String,
    name: Option<String>,
) -> Result<ExternalServerDto, String> {
    let client = session(&state).await?;
    let server = client
        .add_external_server(api_root, name.unwrap_or_default())
        .await?;
    Ok(ExternalServerDto {
        server_id: server.server_id,
        name: server.name,
        api_root: server.api_root,
        register_url: server.register_url,
        reachable: server.reachable,
        implementation: server.implementation,
    })
}
/// 在外置认证服务器上登录（Yggdrasil authenticate）。
#[tauri::command]
async fn add_external_account(
    state: State<'_, AppState>,
    api_root: String,
    username: String,
    password: String,
) -> Result<AccountDto, String> {
    let client = session(&state).await?;
    client
        .add_external_account(api_root, username, password)
        .await
        .map(to_account_dto)
}
/// 移除账号。
#[tauri::command]
async fn remove_account(state: State<'_, AppState>, account_id: String) -> Result<(), String> {
    let client = session(&state).await?;
    client.remove_account(account_id).await
}
/// 刷新账号令牌。
#[tauri::command]
async fn refresh_account(
    state: State<'_, AppState>,
    account_id: String,
) -> Result<AccountDto, String> {
    let client = session(&state).await?;
    client.refresh_account(account_id).await.map(to_account_dto)
}
/// 检查实例本地 mods 目录。
#[tauri::command]
async fn scan_mods(
    state: State<'_, AppState>,
    instance_id: String,
) -> Result<ModScanReportDto, String> {
    let client = session(&state).await?;
    let report = client.scan_mods(instance_id).await?;
    Ok(ModScanReportDto {
        instance_id: report.instance_id,
        jar_count: report.jar_count,
        recognised_mods: report.recognised_mods,
        elapsed_ms: report.elapsed_ms,
        has_fatal: report.has_fatal,
        mods: report
            .mods
            .into_iter()
            .map(|item| ScannedModDto {
                file_name: item.file_name,
                mod_id: item.mod_id,
                name: item.name,
                version: item.version,
                loader_format: item.loader_format,
                size_bytes: item.size_bytes,
                recognised: item.recognised,
                missing_dependencies: item.missing_dependencies,
            })
            .collect(),
        issues: report
            .issues
            .into_iter()
            .map(|item| ModIssueDto {
                severity: item.severity,
                kind: item.kind,
                title: item.title,
                detail: item.detail,
                files: item.files,
            })
            .collect(),
    })
}
/// 把实例导出成 Modrinth `.mrpack`。
///
/// 目标路径由原生"另存为"对话框选，前端不用自己拼路径。
/// 返回 `Ok(None)` 表示用户取消了对话框——这不是错误，前端当无事发生即可。
#[tauri::command]
async fn export_modpack(
    state: State<'_, AppState>,
    instance_id: String,
    pack_name: String,
    pack_version: String,
    include_saves: bool,
) -> Result<Option<ExportModpackDto>, String> {
    let suggested = format!("{}.mrpack", sanitize_file_stem(&pack_name));
    // rfd 的 Windows 实现要求 COM STA；spawn_blocking 避免阻塞 Tauri 主线程。
    let picked = tauri::async_runtime::spawn_blocking(move || {
        rfd::FileDialog::new()
            .set_title("导出整合包")
            .add_filter("Modrinth 整合包", &["mrpack"])
            .set_file_name(&suggested)
            .save_file()
    })
    .await
    .map_err(|e| format!("保存对话框失败: {e}"))?;
    let Some(path) = picked else {
        return Ok(None);
    };
    // 用户可能手输一个不带后缀的名字：补上，别导出个无扩展名的 zip
    let mut target = path.clone();
    if !target
        .extension()
        .map(|ext| ext.eq_ignore_ascii_case("mrpack"))
        .unwrap_or(false)
    {
        target.set_extension("mrpack");
    }
    let client = session(&state).await?;
    let result = client
        .export_modpack(
            instance_id,
            target.display().to_string(),
            pack_name,
            pack_version,
            include_saves,
        )
        .await?;
    Ok(Some(ExportModpackDto {
        path: result.path,
        file_count: result.file_count,
        bytes: result.bytes,
        warnings: result.warnings,
    }))
}
/// 把整合包名变成安全的文件名主干（Windows 不允许 `\ / : * ? " < > |`）。
fn sanitize_file_stem(name: &str) -> String {
    let cleaned: String = name
        .chars()
        .map(|c| match c {
            '\\' | '/' | ':' | '*' | '?' | '"' | '<' | '>' | '|' => '_',
            c if c.is_control() => '_',
            c => c,
        })
        .collect();
    let trimmed = cleaned.trim().trim_end_matches('.').trim();
    if trimmed.is_empty() {
        "整合包".to_string()
    } else {
        trimmed.to_string()
    }
}
/// 微软登录（流式）：起来一条登录流，把「打开这个页面 / 去输这个码 / 登录完成 / 失败」实时推给前端。
///
/// 为什么改成一整条流：新流程里 Core 自己起本机回调端口（或轮询设备码），
/// 用户不需要复制任何东西；前端只要显示等待态、在收到 browser 帧时打开浏览器即可。
#[tauri::command]
async fn start_microsoft_login(
    state: State<'_, AppState>,
    flow: Option<String>,
    client_id: Option<String>,
    timeout_seconds: Option<i64>,
    on_event: tauri::ipc::Channel<AuthEventDto>,
) -> Result<String, String> {
    let client = session(&state).await?;
    let task = simple_task_id();
    let flow_value = match flow.as_deref() {
        Some("deviceCode") | Some("device_code") | Some("DEVICE_CODE") => {
            proto::AuthFlow::DeviceCode as i32
        }
        _ => proto::AuthFlow::BrowserLoopback as i32,
    };
    let request = proto::StartMicrosoftLoginRequest {
        flow: flow_value,
        // 打开浏览器始终由外壳做：三大平台上行为最一致
        auto_open_browser: false,
        preferred_account_id: String::new(),
        timeout_seconds: timeout_seconds.unwrap_or(300),
        client_id: client_id.unwrap_or_default(),
    };
    let stream = client.start_microsoft_login(request).await?;
    tauri::async_runtime::spawn(async move {
        let mut stream = stream;
        loop {
            match stream.message().await {
                Ok(Some(frame)) => {
                    if let Some(event) = to_auth_event(frame) {
                        if on_event.send(event).is_err() {
                            break;
                        }
                    }
                }
                Ok(None) => break,
                Err(status) => {
                    let _ = on_event.send(AuthEventDto {
                        task_id: String::new(),
                        sequence: -1,
                        kind: "error".to_string(),
                        url: None,
                        redirect_uri: None,
                        callback_port: None,
                        message: Some(format!("登录流出错：{}", status.message())),
                        user_code: None,
                        verification_uri: None,
                        expires_in_seconds: None,
                        interval_seconds: None,
                        stage: None,
                        account: None,
                        error_message: Some(status.to_string()),
                    });
                    break;
                }
            }
        }
    });
    Ok(task)
}

/// 微软登录：把 auth 流的一帧转成前端 DTO。
fn to_auth_event(frame: proto::AuthEvent) -> Option<AuthEventDto> {
    use proto::auth_event::Payload;
    let base = |kind: &str| AuthEventDto {
        task_id: frame.task_id.clone(),
        sequence: frame.sequence,
        kind: kind.to_string(),
        url: None,
        redirect_uri: None,
        callback_port: None,
        message: None,
        user_code: None,
        verification_uri: None,
        expires_in_seconds: None,
        interval_seconds: None,
        stage: None,
        account: None,
        error_message: None,
    };
    match frame.payload? {
        Payload::Browser(browser) => Some(AuthEventDto {
            url: Some(browser.url),
            redirect_uri: Some(browser.redirect_uri),
            callback_port: Some(browser.callback_port),
            message: Some(browser.message),
            expires_in_seconds: Some(browser.expires_in_seconds),
            ..base("browser")
        }),
        Payload::DeviceCode(prompt) => Some(AuthEventDto {
            user_code: Some(prompt.user_code),
            verification_uri: Some(prompt.verification_uri),
            expires_in_seconds: Some(prompt.expires_in_seconds),
            interval_seconds: Some(prompt.interval_seconds),
            message: Some(prompt.message),
            ..base("deviceCode")
        }),
        Payload::Progress(progress) => Some(AuthEventDto {
            stage: Some(progress.stage),
            message: Some(progress.message),
            ..base("progress")
        }),
        Payload::Account(account) => Some(AuthEventDto {
            account: Some(to_account_dto(account)),
            ..base("account")
        }),
        Payload::Error(error) => Some(AuthEventDto {
            message: Some(error.message.clone()),
            error_message: Some(error.message),
            ..base("error")
        }),
    }
}

/// 微软登录第二步（旧方案，已停用）：提交回调 URL / 授权码。
///
/// 保留命令是为了让老界面得到一句明确解释，而不是「命令不存在」。
#[tauri::command]
async fn complete_microsoft_login(
    state: State<'_, AppState>,
    redirect_url: String,
) -> Result<AccountDto, String> {
    let client = session(&state).await?;
    client
        .complete_microsoft_login(redirect_url)
        .await
        .map(to_account_dto)
}
/// 用系统默认浏览器打开一个 https URL。
///
/// 为什么自己实现而不是引插件：只为一个用途引一个依赖不划算。安全性上做了两道：
/// 只接受 `https://` 开头的地址，且不含空格、引号、控制字符（防命令拼接）；
/// 打开的进程用 `rundll32 url.dll,FileProtocolHandler`（Windows）/`open`/`xdg-open`，
/// **不经过 shell**，所以即使 URL 里带奇怪字符也不会被当成命令执行。
#[tauri::command]
fn open_external_url(url: String) -> Result<(), String> {
    let trimmed = url.trim();
    if !trimmed.starts_with("https://") {
        return Err("只允许打开 https:// 链接".to_string());
    }
    if trimmed
        .chars()
        .any(|c| c.is_whitespace() || c.is_control() || c == '"' || c == '\'' || c == '`')
    {
        return Err("链接里含有不安全字符，已拒绝打开".to_string());
    }
    #[cfg(target_os = "windows")]
    let mut command = {
        let mut command = std::process::Command::new("rundll32.exe");
        command.arg("url.dll,FileProtocolHandler").arg(trimmed);
        command
    };
    #[cfg(target_os = "macos")]
    let mut command = {
        let mut command = std::process::Command::new("open");
        command.arg(trimmed);
        command
    };
    #[cfg(all(unix, not(target_os = "macos")))]
    let mut command = {
        let mut command = std::process::Command::new("xdg-open");
        command.arg(trimmed);
        command
    };
    command
        .spawn()
        .map(|_| ())
        .map_err(|error| format!("打开浏览器失败：{error}"))
}
/// 移除外置认证服务器。
#[tauri::command]
async fn remove_external_server(
    state: State<'_, AppState>,
    server_id: String,
) -> Result<(), String> {
    let client = session(&state).await?;
    client.remove_external_server(server_id).await
}
// ---------------------------------------------------------------------------
//
//  系统级辅助（个性化设置用）
// ---------------------------------------------------------------------------
/// 读取 Windows 系统强调色（个性化「跟随系统主题色」用）。
///
/// 走 `reg query` 而不是引 Windows 绑定 crate：零依赖，且 reg 在所有 Windows 上都有。
#[tauri::command]
fn get_accent_color() -> Option<String> {
    #[cfg(target_os = "windows")]
    {
        use std::os::windows::process::CommandExt;
        let output = std::process::Command::new("reg")
            .args([
                "query",
                r"HKCU\Software\Microsoft\Windows\CurrentVersion\Explorer\Accent",
                "/v",
                "AccentColor",
            ])
            .creation_flags(0x0800_0000)
            // CREATE_NO_WINDOW
            .output()
            .ok()?;
        let text = String::from_utf8_lossy(&output.stdout);
        let hex = text
            .split_whitespace()
            .find(|token| token.starts_with("0x"))?;
        let value = u32::from_str_radix(hex.trim_start_matches("0x"), 16).ok()?;
        // 注册表里是 COLORREF（0x00BBGGRR）
        let r = value & 0xFF;
        let g = (value >> 8) & 0xFF;
        let b = (value >> 16) & 0xFF;
        Some(format!("#{r:02x}{g:02x}{b:02x}"))
    }
    #[cfg(not(target_os = "windows"))]
    {
        None
    }
}
/// 选取背景壁纸等本地文件。rfd 是 Tauri 生态标准的原生文件对话框。
#[tauri::command]
async fn pick_file(
    title: Option<String>,
    extensions: Option<Vec<String>>,
) -> Result<Option<String>, String> {
    let mut dialog = rfd::FileDialog::new();
    if let Some(title) = title {
        dialog = dialog.set_title(title);
    }
    if let Some(extensions) = extensions {
        if !extensions.is_empty() {
            dialog = dialog.add_filter(
                "文件",
                &extensions.iter().map(String::as_str).collect::<Vec<_>>(),
            );
        }
    }
    // rfd 的 Windows 实现要求 COM STA；spawn_blocking 避免阻塞 Tauri 主线程。
    tauri::async_runtime::spawn_blocking(move || {
        Ok(dialog.pick_file().map(|path| path.display().to_string()))
    })
    .await
    .map_err(|e| format!("文件对话框失败: {e}"))?
}
// ---------------------------------------------------------------------------
//
//  实例 / 游戏启动（流式）
// ---------------------------------------------------------------------------
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct InstanceDto {
    pub instance_id: String,
    pub name: String,
    pub game_version: String,
    /// "vanilla" / "fabric" / "forge" / "neoforge" / "quilt" …    
    pub loader: String,
    pub loader_version: String,
    pub isolated: bool,
    pub minecraft_dir: String,
    /// 空 = 自动选择 Java。    
    pub java_path: String,
    pub max_memory_mb: i32,
    pub min_memory_mb: i32,
    pub window_width: i32,
    pub window_height: i32,
    pub mod_count: i32,
    pub is_running: bool,
    pub last_played_at_ms: i64,
    pub total_play_time_ms: i64,
    pub notes: String,
    /// 自定义图标配置路径；空 = 自动发现/默认图标。    
    pub icon_path: String,
    /// Core 提供的只读 PNG Base64 图片地址。    
    pub icon_data_url: String,
    /// Core 按加载器推断的只读默认图标键。    
    pub default_icon_key: String,
    pub extra_jvm_args: Vec<String>,
    pub extra_game_args: Vec<String>,
    pub created_at_ms: i64,
    // ---- 扫描优先 / 清单叠加（P0-B 新字段） ----
    /// 绑定的版本目录名（`versions/<version_id>`）；= 旧模型里的版本 ID。
    pub version_id: String,
    /// "available" = 磁盘上找到该版本；"missing" = 叠加层指向的版本已不在当前游戏目录。
    pub availability: String,
    /// "userCustom" | "directory" | "loader" | "version"（version = UI 应画版本色块，不伪造图片）。
    pub icon_source: String,
    /// 版本目录绝对路径（扫描条目的「来源目录」）。
    pub source_dir: String,
    /// 实际使用的清单路径；可能不是 `<version_id>.json`。
    pub manifest_path: String,
    /// 清单是否就是约定名 `<version_id>.json`。
    pub manifest_is_conventional: bool,
    /// 主 jar 是否存在（manifest 同名 sibling；清单 `jar` 字段优先）。
    pub has_primary_jar: bool,
    /// 是否有叠加层配置。false = 纯扫描条目（改任一设置时 Core 自动建叠加层）。
    pub has_overlay: bool,
    /// 清单 mainClass（加载器识别不出时的诊断信息）。
    pub main_class: String,
    /// 版本目录最近修改时间（epoch 毫秒）。
    pub last_modified_ms: i64,
    /// 是否为 `bin/minecraft.jar` 的 Classic 老布局条目。
    pub is_classic: bool,
    /// 是否含 OptiFine 组件（作为组件而非主加载器时也 true）。
    pub has_optifine: bool,
}
fn loader_name(value: i32) -> String {
    match proto::LoaderKind::try_from(value) {
        Ok(proto::LoaderKind::Vanilla) => "vanilla",
        Ok(proto::LoaderKind::Fabric) => "fabric",
        Ok(proto::LoaderKind::Forge) => "forge",
        Ok(proto::LoaderKind::Neoforge) => "neoforge",
        Ok(proto::LoaderKind::Quilt) => "quilt",
        Ok(proto::LoaderKind::LegacyFabric) => "legacyfabric",
        Ok(proto::LoaderKind::Liteloader) => "liteloader",
        Ok(proto::LoaderKind::Optifine) => "optifine",
        Ok(proto::LoaderKind::Cleanroom) => "cleanroom",
        Ok(proto::LoaderKind::Forbric) => "forbric",
        Ok(proto::LoaderKind::Morrow) => "morrow",
        _ => "unknown",
    }
    .to_string()
}
/// `loader_name` 的逆映射。前端传字符串更自然，未知值返回 `None` 表示"不限"。
fn loader_from_name(name: &str) -> Option<proto::LoaderKind> {
    match name.trim().to_ascii_lowercase().as_str() {
        "vanilla" => Some(proto::LoaderKind::Vanilla),
        "fabric" => Some(proto::LoaderKind::Fabric),
        "forge" => Some(proto::LoaderKind::Forge),
        "neoforge" => Some(proto::LoaderKind::Neoforge),
        "quilt" => Some(proto::LoaderKind::Quilt),
        "legacyfabric" | "legacy-fabric" => Some(proto::LoaderKind::LegacyFabric),
        "liteloader" => Some(proto::LoaderKind::Liteloader),
        "optifine" => Some(proto::LoaderKind::Optifine),
        "cleanroom" => Some(proto::LoaderKind::Cleanroom),
        "forbric" => Some(proto::LoaderKind::Forbric),
        "morrow" => Some(proto::LoaderKind::Morrow),
        _ => None,
    }
}
/// `loader_name` 的逆映射（供 update/clone 命令重建 proto 消息用）。
fn loader_kind_from_name(name: &str) -> proto::LoaderKind {
    loader_from_name(name).unwrap_or(proto::LoaderKind::Vanilla)
}
/// 扫描/叠加层可用性 → 前端字符串（前端据此显示「缺失」态）。
fn instance_availability_name(value: i32) -> String {
    match proto::InstanceAvailability::try_from(value) {
        Ok(proto::InstanceAvailability::Available) => "available",
        Ok(proto::InstanceAvailability::Missing) => "missing",
        _ => "unknown",
    }
    .to_string()
}
/// 图标真实来源 → 前端字符串；`version` 表示 UI 应画版本色块而不是图片。
fn instance_icon_source_name(value: i32) -> String {
    match proto::InstanceIconSource::try_from(value) {
        Ok(proto::InstanceIconSource::UserCustom) => "userCustom",
        Ok(proto::InstanceIconSource::Directory) => "directory",
        Ok(proto::InstanceIconSource::Loader) => "loader",
        Ok(proto::InstanceIconSource::Version) => "version",
        _ => "unknown",
    }
    .to_string()
}
/// 识别问题类型 → 前端字符串（前端按它做本地化，message/detail 做兜底）。
fn scan_problem_kind_name(value: i32) -> String {
    match proto::InstanceScanProblemKind::try_from(value) {
        Ok(proto::InstanceScanProblemKind::InvalidId) => "invalidId",
        Ok(proto::InstanceScanProblemKind::EmptyDirectory) => "emptyDirectory",
        Ok(proto::InstanceScanProblemKind::NoManifest) => "noManifest",
        Ok(proto::InstanceScanProblemKind::MalformedManifest) => "malformedManifest",
        Ok(proto::InstanceScanProblemKind::MissingPrimaryJar) => "missingPrimaryJar",
        Ok(proto::InstanceScanProblemKind::MissingParent) => "missingParent",
        Ok(proto::InstanceScanProblemKind::ParentCycle) => "parentCycle",
        Ok(proto::InstanceScanProblemKind::NestedVersion) => "nestedVersion",
        Ok(proto::InstanceScanProblemKind::IoError) => "ioError",
        _ => "unknown",
    }
    .to_string()
}
fn error_code_name(value: i32) -> String {
    match proto::ErrorCode::try_from(value) {
        Ok(proto::ErrorCode::Internal) => "internal",
        Ok(proto::ErrorCode::InvalidArgument) => "invalidArgument",
        Ok(proto::ErrorCode::NotFound) => "notFound",
        Ok(proto::ErrorCode::PermissionDenied) => "permissionDenied",
        Ok(proto::ErrorCode::Unauthenticated) => "unauthenticated",
        Ok(proto::ErrorCode::Unimplemented) => "unimplemented",
        Ok(proto::ErrorCode::TaskCancelled) => "cancelled",
        Ok(proto::ErrorCode::TaskBusy) => "busy",
        Ok(proto::ErrorCode::JavaNotFound) => "javaNotFound",
        Ok(proto::ErrorCode::JavaUnsupported) => "javaUnsupported",
        Ok(proto::ErrorCode::VersionNotFound) => "versionNotFound",
        Ok(proto::ErrorCode::LoaderUnsupported) => "loaderUnsupported",
        Ok(proto::ErrorCode::LoaderInstallFailed) => "loaderInstallFailed",
        Ok(proto::ErrorCode::InstanceLocked) => "instanceLocked",
        Ok(proto::ErrorCode::InstanceNotFound) => "instanceNotFound",
        Ok(proto::ErrorCode::DownloadFailed) => "downloadFailed",
        Ok(proto::ErrorCode::ChecksumMismatch) => "checksumMismatch",
        Ok(proto::ErrorCode::MirrorUnavailable) => "mirrorUnavailable",
        Ok(proto::ErrorCode::DiskFull) => "diskFull",
        Ok(proto::ErrorCode::AuthFailed) => "authFailed",
        Ok(proto::ErrorCode::AuthExpired) => "authExpired",
        Ok(proto::ErrorCode::AuthCancelled) => "authCancelled",
        Ok(proto::ErrorCode::GameAlreadyRunning) => "gameAlreadyRunning",
        Ok(proto::ErrorCode::GameLaunchFailed) => "gameLaunchFailed",
        Ok(proto::ErrorCode::GameNotRunning) => "gameNotRunning",
        _ => "unspecified",
    }
    .to_string()
}
fn to_instance_dto(info: proto::InstanceInfo) -> InstanceDto {
    InstanceDto {
        instance_id: info.instance_id,
        name: info.name,
        game_version: info.game_version,
        loader: loader_name(info.loader),
        loader_version: info.loader_version,
        isolated: info.isolation != proto::InstanceIsolationMode::Shared as i32,
        minecraft_dir: info.minecraft_dir,
        java_path: info.java_path,
        max_memory_mb: info.max_memory_mb,
        min_memory_mb: info.min_memory_mb,
        window_width: info.game_window_width,
        window_height: info.game_window_height,
        mod_count: info.mod_count,
        is_running: info.is_running,
        last_played_at_ms: info.last_played_at_ms,
        total_play_time_ms: info.total_play_time_ms,
        notes: info.notes,
        icon_path: info.icon_path,
        icon_data_url: info.icon_data_url,
        default_icon_key: info.default_icon_key,
        extra_jvm_args: info.extra_jvm_args,
        extra_game_args: info.extra_game_args,
        created_at_ms: info.created_at_ms,
        version_id: info.version_id,
        availability: instance_availability_name(info.availability),
        icon_source: instance_icon_source_name(info.icon_source),
        source_dir: info.source_dir,
        manifest_path: info.manifest_path,
        manifest_is_conventional: info.manifest_is_conventional,
        has_primary_jar: info.has_primary_jar,
        has_overlay: info.has_overlay,
        main_class: info.main_class,
        last_modified_ms: info.last_modified_ms,
        is_classic: info.is_classic,
        has_optifine: info.has_optifine,
    }
}
/// 启动事件：日志 / 状态 / 退出 / 崩溃诊断 / 错误。
///
/// 用扁平的 `kind` 字段而不是 serde 标签枚举，前端做 switch 更直观。
#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct LaunchEventDto {
    pub task_id: String,
    pub sequence: i64,
    pub timestamp_ms: i64,
    /// "log" | "state" | "exited" | "crashHint" | "error"    
    pub kind: String,
    pub text: Option<String>,
    pub level: Option<String>,
    pub phase: Option<String>,
    pub message: Option<String>,
    pub pid: Option<i32>,
    pub exit_code: Option<i32>,
    pub crashed: Option<bool>,
    pub primary_rule_id: Option<String>,
    /// 崩溃报告与最后一份日志的路径（exited 帧带）。
    ///
    /// 「游戏意外退出」弹窗要能一键打开这两个位置：只给一句话"去诊断"等于让用户
    /// 自己去 %APPDATA% 翻目录。路径由 Core 提供，外壳不对它做任何猜测。
    pub crash_report_path: Option<String>,
    pub last_log_path: Option<String>,
    /// 崩溃分析结果（crash_hint 帧带）。有它弹窗就能直接显示"最可能的原因"，
    /// 不必再让 UI 发一次 AnalyzeCrash。
    pub analysis: Option<CrashAnalysisDto>,
    /// 游戏侧代码是否真的跑起来过（进过 Mixin / 模组加载阶段）
    pub reached_gameplay: Option<bool>,
    /// true = 启动阶段就失败（不是崩溃，不该弹崩溃面板）
    pub launch_failed: Option<bool>,
    /// 停住的最远阶段名，例如 "jvmLaunching"
    pub failure_phase: Option<String>,
}
fn log_level_name(value: i32) -> String {
    match proto::LogLevel::try_from(value) {
        Ok(proto::LogLevel::Info) => "info",
        Ok(proto::LogLevel::Warn) => "warn",
        Ok(proto::LogLevel::Error) => "error",
        Ok(proto::LogLevel::DebugGame) => "debug",
        Ok(proto::LogLevel::Trace) => "trace",
        Ok(proto::LogLevel::Debug) => "debug",
        _ => "info",
    }
    .to_string()
}
fn phase_name(value: i32) -> String {
    match proto::LaunchPhase::try_from(value) {
        Ok(proto::LaunchPhase::Preparing) => "preparing",
        Ok(proto::LaunchPhase::JvmLaunching) => "jvmLaunching",
        Ok(proto::LaunchPhase::MixinLoading) => "mixinLoading",
        Ok(proto::LaunchPhase::ModsLoading) => "modsLoading",
        Ok(proto::LaunchPhase::GameWindowOpened) => "gameWindowOpened",
        Ok(proto::LaunchPhase::InGame) => "inGame",
        Ok(proto::LaunchPhase::Exiting) => "exiting",
        _ => "unknown",
    }
    .to_string()
}
fn to_launch_event(frame: proto::LaunchLogResponse) -> Option<LaunchEventDto> {
    use proto::launch_log_response::Payload;
    let base = |kind: &str| LaunchEventDto {
        task_id: frame.task_id.clone(),
        sequence: frame.sequence,
        timestamp_ms: frame.timestamp_ms,
        kind: kind.to_string(),
        text: None,
        level: None,
        phase: None,
        message: None,
        pid: None,
        exit_code: None,
        crashed: None,
        primary_rule_id: None,
        crash_report_path: None,
        last_log_path: None,
        analysis: None,
        reached_gameplay: None,
        launch_failed: None,
        failure_phase: None,
    };
    match frame.payload? {
        Payload::Log(chunk) => Some(LaunchEventDto {
            text: Some(chunk.text),
            level: Some(log_level_name(chunk.level)),
            ..base("log")
        }),
        Payload::State(state) => Some(LaunchEventDto {
            phase: Some(phase_name(state.phase)),
            message: Some(state.message),
            pid: if state.pid > 0 { Some(state.pid) } else { None },
            ..base("state")
        }),
        Payload::Exited(exited) => Some(LaunchEventDto {
            exit_code: Some(exited.exit_code),
            crashed: Some(exited.crashed),
            crash_report_path: non_empty(exited.crash_report_path),
            last_log_path: non_empty(exited.last_log_path),
            reached_gameplay: Some(exited.reached_gameplay),
            launch_failed: Some(exited.launch_failed),
            failure_phase: non_empty(exited.failure_phase),
            ..base("exited")
        }),
        Payload::CrashHint(hint) => {
            let (primary_rule_id, analysis) = match hint.analysis {
                Some(response) if !response.primary_rule_id.is_empty()
                    || !response.findings.is_empty()
                    || response.crashed =>
                {
                    let rule = non_empty(response.primary_rule_id.clone());
                    (rule, Some(to_analysis_dto(response)))
                }
                _ => (None, None),
            };
            Some(LaunchEventDto {
                primary_rule_id,
                crash_report_path: non_empty(hint.crash_report_path.clone()),
                message: Some(hint.crash_report_path),
                analysis,
                ..base("crashHint")
            })
        }
        Payload::Error(error) => Some(LaunchEventDto {
            message: Some(error.message),
            ..base("error")
        }),
    }
}

/// 空串当成"没有"，避免前端拿到 `""` 还得自己判一遍。
fn non_empty(value: String) -> Option<String> {
    if value.trim().is_empty() {
        None
    } else {
        Some(value)
    }
}
fn simple_task_id() -> String {
    let nanos = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0);
    format!("task-{:x}-{}", nanos, std::process::id())
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LoaderDto {
    /// "fabric" / "forbric" / "morrow" …    
    pub id: String,
    pub display_name: String,
    /// "metaApi" / "externalInstaller" / "crossLoader" / "native"    
    pub category: String,
    pub official_url: String,
    pub install_notes: String,
    pub install_implemented: bool,
    pub caveats: Vec<String>,
}
fn loader_category_name(value: i32) -> String {
    match proto::LoaderCategory::try_from(value) {
        Ok(proto::LoaderCategory::MetaApi) => "metaApi",
        Ok(proto::LoaderCategory::ExternalInstaller) => "externalInstaller",
        Ok(proto::LoaderCategory::CrossLoader) => "crossLoader",
        Ok(proto::LoaderCategory::Native) => "native",
        _ => "unknown",
    }
    .to_string()
}
/// 启动器收录的全部加载器（含安装方式与已知限制）。
#[tauri::command]
async fn list_loaders(state: State<'_, AppState>) -> Result<Vec<LoaderDto>, String> {
    let client = session(&state).await?;
    let response = client.list_loaders().await?;
    Ok(response
        .loaders
        .into_iter()
        .map(|loader| LoaderDto {
            id: loader.id,
            display_name: loader.display_name,
            category: loader_category_name(loader.category),
            official_url: loader.official_url,
            install_notes: loader.install_notes,
            install_implemented: loader.install_implemented,
            caveats: loader.caveats,
        })
        .collect())
}
/// 实例列表。
#[tauri::command]
async fn list_instances(state: State<'_, AppState>) -> Result<Vec<InstanceDto>, String> {
    let client = session(&state).await?;
    let list = client.list_instances().await?;
    Ok(list.instances.into_iter().map(to_instance_dto).collect())
}
/// 一条「识别问题」：坏 JSON / 半装版本 / 非法目录 / 缺主 jar 等。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct InstanceScanProblemDto {
    pub directory_path: String,
    pub directory_id: String,
    pub manifest_path: String,
    /// "invalidId" | "emptyDirectory" | "noManifest" | "malformedManifest" |
    /// "missingPrimaryJar" | "missingParent" | "parentCycle" | "nestedVersion" | "ioError"
    pub kind: String,
    pub message: String,
    pub detail: String,
    /// true = 该目录不会出现在实例列表（阻断）；false = 仍可玩，只是有缺陷提示。
    pub blocking: bool,
}
/// 一次扫描的统计（UI 可显示「已扫描 N 个目录 · 耗时 X ms · 缓存命中 M」）。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct InstanceScanStatsDto {
    pub game_directory: String,
    pub scanned_directories: i32,
    pub cache_hits: i32,
    pub failed_directories: i32,
    pub elapsed_ms: i64,
    pub scanned_at_ms: i64,
    pub incremental: bool,
    pub classic_instances: i32,
}
/// 识别问题列表（含统计）。
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct InstanceScanIssuesDto {
    pub problems: Vec<InstanceScanProblemDto>,
    pub stats: Option<InstanceScanStatsDto>,
}
fn to_scan_problem_dto(problem: proto::InstanceScanProblem) -> InstanceScanProblemDto {
    InstanceScanProblemDto {
        directory_path: problem.directory_path,
        directory_id: problem.directory_id,
        manifest_path: problem.manifest_path,
        kind: scan_problem_kind_name(problem.kind),
        message: problem.message,
        detail: problem.detail,
        blocking: problem.blocking,
    }
}
fn to_scan_stats_dto(stats: proto::InstanceScanStats) -> InstanceScanStatsDto {
    InstanceScanStatsDto {
        game_directory: stats.game_directory,
        scanned_directories: stats.scanned_directories,
        cache_hits: stats.cache_hits,
        failed_directories: stats.failed_directories,
        elapsed_ms: stats.elapsed_ms,
        scanned_at_ms: stats.scanned_at_ms,
        incremental: stats.incremental,
        classic_instances: stats.classic_instances,
    }
}
/// 只读扫描的「识别问题」列表（坏 JSON / 半装版本 / 非法目录等，可查具体原因）。
#[tauri::command]
async fn list_instance_scan_issues(
    state: State<'_, AppState>,
) -> Result<InstanceScanIssuesDto, String> {
    let client = session(&state).await?;
    let list = client.list_instance_scan_issues().await?;
    Ok(InstanceScanIssuesDto {
        problems: list.problems.into_iter().map(to_scan_problem_dto).collect(),
        stats: list.stats.map(to_scan_stats_dto),
    })
}
/// 新建实例（绑定一个已安装的版本）。
///
/// 「转为独立实例」= 对扫描条目调用本命令并传 `isolation: true`：Core 会为它生成
/// 叠加层配置与隔离目录；不传 `isolation` 时跟随设置里的「新实例默认值」。
#[tauri::command]
#[allow(clippy::too_many_arguments)]
async fn create_instance(
    state: State<'_, AppState>,
    name: String,
    game_version: String,
    max_memory_mb: i32,
    // true = 隔离；false = 共享；None = 跟随全局新实例默认值。
    isolation: Option<bool>,
    // 自定义图标路径；空 = 自动发现。
    icon_path: Option<String>,
) -> Result<InstanceDto, String> {
    let client = session(&state).await?;
    client
        .create_instance(name, game_version, max_memory_mb, isolation, icon_path)
        .await
        .map(to_instance_dto)
}
/// 删除实例。
#[tauri::command]
async fn delete_instance(
    state: State<'_, AppState>,
    instance_id: String,
    delete_game_files: bool,
) -> Result<DeleteResultDto, String> {
    let client = session(&state).await?;
    let response = client
        .delete_instance(instance_id, delete_game_files)
        .await?;
    Ok(DeleteResultDto {
        deleted: response.deleted,
        reason: response.reason,
    })
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct DeleteResultDto {
    pub deleted: bool,
    pub reason: String,
}
/// 实例详情（含 java_path 等列表页不展示的字段）。
#[tauri::command]
async fn get_instance(
    state: State<'_, AppState>,
    instance_id: String,
) -> Result<InstanceDto, String> {
    let client = session(&state).await?;
    client.get_instance(instance_id).await.map(to_instance_dto)
}
fn instance_for_update(mut info: proto::InstanceInfo) -> proto::InstanceInfo {
    // 展示字段只由 Core 计算，更新请求不回传图片数据。
    info.icon_data_url = String::new();
    info.default_icon_key = String::new();
    info
}
/// 更新实例设置：先取当前值，再覆盖前端提交的字段，最后整包提交。
#[tauri::command]
#[allow(clippy::too_many_arguments)]
async fn update_instance(
    state: State<'_, AppState>,
    instance_id: String,
    name: Option<String>,
    isolated: Option<bool>,
    java_path: Option<String>,
    max_memory_mb: Option<i32>,
    min_memory_mb: Option<i32>,
    window_width: Option<i32>,
    window_height: Option<i32>,
    notes: Option<String>,
    extra_jvm_args: Option<Vec<String>>,
    extra_game_args: Option<Vec<String>>,
    icon_path: Option<String>,
    clear_java_path: Option<bool>,
) -> Result<InstanceDto, String> {
    let client = session(&state).await?;
    let mut info = client.get_instance(instance_id.clone()).await?;
    if let Some(value) = name {
        if !value.trim().is_empty() {
            info.name = value.trim().to_string();
        }
    }
    if let Some(value) = isolated {
        info.isolation = if value {
            proto::InstanceIsolationMode::Isolated as i32
        } else {
            proto::InstanceIsolationMode::Shared as i32
        };
    }
    let clear_java_path = clear_java_path.unwrap_or(false);
    if clear_java_path {
        // 显式清空优先于 java_path：UI 从「指定」切回「自动选择」时两个参数可能同时带着
        info.java_path = String::new();
    } else if let Some(value) = java_path {
        // 空串仍按历史语义 = 不修改；要清空必须传 clear_java_path=true
        info.java_path = value.trim().to_string();
    }
    if let Some(value) = max_memory_mb {
        info.max_memory_mb = value;
    }
    if let Some(value) = min_memory_mb {
        info.min_memory_mb = value;
    }
    if let Some(value) = window_width {
        info.game_window_width = value;
    }
    if let Some(value) = window_height {
        info.game_window_height = value;
    }
    if let Some(value) = notes {
        info.notes = value;
    }
    if let Some(value) = extra_jvm_args {
        info.extra_jvm_args = value
            .into_iter()
            .filter(|arg| !arg.trim().is_empty())
            .collect();
    }
    if let Some(value) = extra_game_args {
        info.extra_game_args = value
            .into_iter()
            .filter(|arg| !arg.trim().is_empty())
            .collect();
    }
    if let Some(value) = icon_path {
        // 空串是"清除自定义图标"的显式语义，不能用 `if !is_empty` 过滤掉
        info.icon_path = value.trim().to_string();
    }
    let updated = client
        .update_instance(instance_for_update(info), clear_java_path)
        .await?;
    Ok(to_instance_dto(updated))
}
/// 克隆实例。
#[tauri::command]
async fn clone_instance(
    state: State<'_, AppState>,
    source_instance_id: String,
    new_name: String,
    copy_mods: bool,
    copy_saves: bool,
    copy_config: bool,
) -> Result<InstanceDto, String> {
    let client = session(&state).await?;
    let cloned = client
        .clone_instance(
            source_instance_id,
            new_name,
            copy_mods,
            copy_saves,
            copy_config,
        )
        .await?;
    Ok(to_instance_dto(cloned))
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct RunStateDto {
    pub instance_id: String,
    pub running: bool,
    pub pid: i32,
    pub phase: String,
    pub started_at_ms: i64,
    pub game_version: String,
    pub loader: String,
    pub account_name: String,
    pub task_id: String,
}
fn to_run_state_dto(state: proto::RunState) -> RunStateDto {
    RunStateDto {
        instance_id: state.instance_id,
        running: state.running,
        pid: state.pid,
        phase: phase_name(state.phase),
        started_at_ms: state.started_at_ms,
        game_version: state.game_version,
        loader: loader_name(state.loader),
        account_name: state.account_name,
        task_id: state.task_id,
    }
}
/// 查询单个实例的运行态。
#[tauri::command]
async fn get_run_state(
    state: State<'_, AppState>,
    instance_id: String,
) -> Result<RunStateDto, String> {
    let client = session(&state).await?;
    client
        .get_run_state(instance_id)
        .await
        .map(to_run_state_dto)
}
/// 列出运行中的游戏。
#[tauri::command]
async fn list_running_games(state: State<'_, AppState>) -> Result<Vec<RunStateDto>, String> {
    let client = session(&state).await?;
    let response = client.list_running_games().await?;
    Ok(response.games.into_iter().map(to_run_state_dto).collect())
}
/// 重连游戏控制台：补发历史日志后续传实时流（复用 launch 事件信封）。
#[tauri::command]
async fn attach_console(
    state: State<'_, AppState>,
    instance_id: String,
    on_event: tauri::ipc::Channel<LaunchEventDto>,
) -> Result<String, String> {
    let client = session(&state).await?;
    let request = proto::AttachConsoleRequest {
        instance_id,
        max_backlog_lines: 300,
        include_logs: true,
        include_state: true,
    };
    let mut stream = client.attach_console(request).await?;
    tauri::async_runtime::spawn(async move {
        loop {
            match stream.message().await {
                Ok(Some(frame)) => {
                    if let Some(event) = to_launch_event(frame) {
                        if on_event.send(event).is_err() {
                            break;
                        }
                    }
                }
                Ok(None) => break,
                Err(_) => break,
            }
        }
    });
    Ok("attached".to_string())
}
/// 启动游戏：日志与状态通过 `Channel` 流式推给前端。
///
/// 前端用法：
/// ```ts
///
/// const channel = new Channel<LaunchEvent>();
/// channel.onmessage = (event) => { ... };
/// await invoke("launch_game", { instanceId, onEvent: channel });
/// ```
#[tauri::command]
async fn launch_game(
    state: State<'_, AppState>,
    instance_id: String,
    task_id: Option<String>,
    on_event: tauri::ipc::Channel<LaunchEventDto>,
) -> Result<String, String> {
    let client = session(&state).await?;
    let task = task_id
        .filter(|value| !value.is_empty())
        .unwrap_or_else(simple_task_id);
    let mut stream = client.launch_game(instance_id, task.clone()).await?;
    let stream_task_id = task.clone();
    // 后台任务把 gRPC 流逐帧转发到前端 Channel。

    // 用 `Streaming::message()` 而不是 StreamExt，避免引入额外依赖。
    tauri::async_runtime::spawn(async move {
        loop {
            match stream.message().await {
                Ok(Some(frame)) => {
                    if let Some(event) = to_launch_event(frame) {
                        if on_event.send(event).is_err() {
                            break;
                            // 前端已关闭监听
                        }
                    }
                }
                Ok(None) => break,
                Err(status) => {
                    let _ = on_event.send(LaunchEventDto {
                        task_id: stream_task_id.clone(),
                        sequence: -1,
                        timestamp_ms: 0,
                        kind: "error".to_string(),
                        text: None,
                        level: None,
                        phase: None,
                        message: Some(format!("{:?}: {}", status.code(), status.message())),
                        pid: None,
                        exit_code: None,
                        crashed: None,
                        primary_rule_id: None,
                        crash_report_path: None,
                        last_log_path: None,
                        analysis: None,
                        reached_gameplay: None,
                        launch_failed: None,
                        failure_phase: None,
                    });
                    break;
                }
            }
        }
    });
    Ok(task)
}
/// 停止游戏。
#[tauri::command]
async fn stop_game(
    state: State<'_, AppState>,
    instance_id: String,
    force: Option<bool>,
) -> Result<i32, String> {
    let client = session(&state).await?;
    client
        .stop_game(instance_id, force.unwrap_or(false))
        .await
        .map(|response| response.exit_code)
}
// ---------------------------------------------------------------------------
//
//  安装（原版 / 加载器）与任务取消
// ---------------------------------------------------------------------------
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct GameVersionDto {
    pub id: String,
    /// "release" | "snapshot" | "old_beta" | "old_alpha" | "lost"    
    pub kind: String,
    pub released_at_ms: i64,
    pub url: String,
    /// 考古分级（"pre_classic" / "classic" / "indev" / "infdev" / "alpha" / "beta"），空 = 非考古版本。    
    pub era: String,
    /// 考古分级中文名。    
    pub era_label: String,
    /// true = 元数据与资源已失传：界面只能展示介绍，安装入口必须禁用。    
    pub lost: bool,
    /// 兼容层说明（失传原因 / 需要的 Java 等）。    
    pub notes: String,
    /// 该版本需要的 Java 主版本；0 = 未知。    
    pub java_major: i32,
}
/// 列出可安装的原版版本（来自官方清单，BMCLAPI 镜像优先）。
///
/// 返回 `[versions, fetchedFrom, cachedAtMs]`：
/// - `fetchedFrom == "cache"` 表示命中 Core 磁盘缓存；
/// - `cachedAtMs` 是缓存写入时刻（epoch ms），实时拉取时=本次写入时刻。
#[tauri::command]
async fn list_game_versions(
    state: State<'_, AppState>,
    include_snapshots: Option<bool>,
    limit: Option<i32>,
    force_refresh: Option<bool>,
) -> Result<(Vec<GameVersionDto>, String, i64), String> {
    let client = session(&state).await?;
    let response = client
        .list_game_versions(
            include_snapshots.unwrap_or(false),
            limit.unwrap_or(0),
            force_refresh.unwrap_or(false),
        )
        .await?;
    let versions = response
        .versions
        .into_iter()
        .map(|version| GameVersionDto {
            id: version.id,
            kind: if version.r#type.is_empty() {
                "release".to_string()
            } else {
                version.r#type
            },
            released_at_ms: version.released_at_ms,
            url: version.url,
            era: version.era,
            era_label: version.era_label,
            lost: version.lost,
            notes: version.notes,
            java_major: version.java_major,
        })
        .collect();
    Ok((versions, response.fetched_from, response.cached_at_ms))
}
/// 把安装进度流转发给前端 Channel（原版 / 加载器 / 模组共用一份逻辑）。
fn spawn_install_stream(
    mut stream: tonic::Streaming<proto::InstallProgress>,
    on_event: tauri::ipc::Channel<InstallEventDto>,
) {
    tauri::async_runtime::spawn(async move {
        loop {
            match stream.message().await {
                Ok(Some(frame)) => {
                    if let Some(event) = to_install_event(frame) {
                        if on_event.send(event).is_err() {
                            break;
                        }
                    }
                }
                Ok(None) => break,
                Err(status) => {
                    let _ = on_event.send(InstallEventDto {
                        task_id: String::new(),
                        sequence: -1,
                        timestamp_ms: 0,
                        stage: "failed".to_string(),
                        stage_progress: 0.0,
                        overall_progress: 0.0,
                        message: None,
                        kind: "error".to_string(),
                        transfer: None,
                        log_level: None,
                        log_text: None,
                        summary: None,
                        error_code: Some(format!("{:?}", status.code())),
                        error_message: Some(status.message().to_string()),
                        retryable: Some(false),
                    });
                    break;
                }
            }
        }
    });
}
/// 安装原版游戏到已有实例（流式进度）。
#[tauri::command]
async fn install_game(
    state: State<'_, AppState>,
    instance_id: String,
    minecraft_version: String,
    task_id: Option<String>,
    on_event: tauri::ipc::Channel<InstallEventDto>,
) -> Result<String, String> {
    let client = session(&state).await?;
    let task = task_id
        .filter(|value| !value.is_empty())
        .unwrap_or_else(simple_task_id);
    let request = proto::InstallGameRequest {
        task_id: task.clone(),
        instance_id,
        minecraft_version,
        download: None,
        install_assets: true,
        install_natives: true,
    };
    let stream = client.install_game(request).await?;
    spawn_install_stream(stream, on_event);
    Ok(task)
}
/// 安装加载器到已有实例（流式进度）。目前 Core 支持 Fabric；其它加载器会得到中文原因。
#[tauri::command]
#[allow(clippy::too_many_arguments)]
async fn install_loader(
    state: State<'_, AppState>,
    instance_id: String,
    minecraft_version: String,
    loader: String,
    loader_version: Option<String>,
    java_path: Option<String>,
    install_game_first: Option<bool>,
    task_id: Option<String>,
    on_event: tauri::ipc::Channel<InstallEventDto>,
) -> Result<String, String> {
    let client = session(&state).await?;
    let task = task_id
        .filter(|value| !value.is_empty())
        .unwrap_or_else(simple_task_id);
    let request = proto::LoaderRequest {
        task_id: task.clone(),
        instance_id,
        minecraft_version,
        loader: loader_kind_from_name(&loader) as i32,
        loader_version: loader_version.unwrap_or_default(),
        java_path: java_path.unwrap_or_default(),
        install_game_first: install_game_first.unwrap_or(true),
        download: None,
        force_reinstall: false,
        installer_timeout_ms: 0,
    };
    let stream = client.install_loader(request).await?;
    spawn_install_stream(stream, on_event);
    Ok(task)
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CancelResultDto {
    pub cancelled: bool,
    pub was_running: bool,
}
/// 取消一个进行中的长任务。
#[tauri::command]
async fn cancel_task(
    state: State<'_, AppState>,
    task_id: String,
    cleanup_partial_output: Option<bool>,
) -> Result<CancelResultDto, String> {
    let client = session(&state).await?;
    let response = client
        .cancel_task(task_id, cleanup_partial_output.unwrap_or(true))
        .await?;
    Ok(CancelResultDto {
        cancelled: response.cancelled,
        was_running: response.was_running,
    })
}
// ---------------------------------------------------------------------------
//
//  内容 / 模组（Modrinth）
// ---------------------------------------------------------------------------
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ModProjectDto {
    pub project_id: String,
    pub slug: String,
    pub title: String,
    pub description: String,
    pub icon_url: String,
    pub download_count: i64,
    pub follower_count: i64,
    /// "modrinth" | "curseforge" | "unspecified"    
    pub source: String,
    pub latest_version_id: String,
    pub categories: Vec<String>,
    pub project_url: String,
    pub license: String,
    pub compatible: bool,
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SearchModsResultDto {
    pub projects: Vec<ModProjectDto>,
    pub total_hits: i32,
    pub offset: i32,
    pub has_more: bool,
    /// Core 给出的中文说明（例如 CurseForge 未内置）。    
    pub notice: Option<String>,
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ModFileDto {
    pub file_name: String,
    pub url: String,
    pub size_bytes: i64,
    pub sha1: String,
    pub is_primary: bool,
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ModDependencyDto {
    pub project_id: String,
    pub version_id: String,
    pub required: bool,
}
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ModVersionDto {
    pub version_id: String,
    pub name: String,
    pub version_number: String,
    pub game_versions: Vec<String>,
    pub loaders: Vec<String>,
    pub published_at_ms: i64,
    pub download_count: i64,
    pub files: Vec<ModFileDto>,
    pub dependencies: Vec<ModDependencyDto>,
}
#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct InstallEventDto {
    pub task_id: String,
    pub sequence: i64,
    pub timestamp_ms: i64,
    /// 协议枚举的小写名，例如 "downloading" / "completed" / "failed"。    
    pub stage: String,
    pub stage_progress: f64,
    pub overall_progress: f64,
    pub message: Option<String>,
    /// "transfer" | "log" | "summary" | "error" | "tick"    
    pub kind: String,
    pub transfer: Option<FileTransferDto>,
    pub log_level: Option<String>,
    pub log_text: Option<String>,
    pub summary: Option<InstallSummaryDto>,
    pub error_code: Option<String>,
    pub error_message: Option<String>,
    pub retryable: Option<bool>,
}
#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct FileTransferDto {
    pub current_file: String,
    pub current_file_url: String,
    pub bytes_received: i64,
    pub bytes_total: i64,
    pub files_completed: i32,
    pub files_total: i32,
    pub bytes_per_second: i64,
    pub eta_seconds: i64,
    pub active_connections: i32,
}
#[derive(Serialize, Clone)]
#[serde(rename_all = "camelCase")]
pub struct InstallSummaryDto {
    pub success: bool,
    pub instance_id: String,
    pub installed_version_id: String,
    pub total_downloaded_bytes: i64,
    pub elapsed_ms: i64,
    pub warnings: Vec<String>,
}
fn install_stage_name(value: i32) -> String {
    match proto::InstallStage::try_from(value) {
        Ok(proto::InstallStage::Unspecified) => "unspecified",
        Ok(proto::InstallStage::Resolving) => "resolving",
        Ok(proto::InstallStage::ResolvingDependencies) => "resolvingDependencies",
        Ok(proto::InstallStage::Downloading) => "downloading",
        Ok(proto::InstallStage::Verifying) => "verifying",
        Ok(proto::InstallStage::ExtractingNatives) => "extractingNatives",
        Ok(proto::InstallStage::RunningInstaller) => "runningInstaller",
        Ok(proto::InstallStage::Patching) => "patching",
        Ok(proto::InstallStage::Finalizing) => "finalizing",
        Ok(proto::InstallStage::Completed) => "completed",
        Ok(proto::InstallStage::Failed) => "failed",
        Ok(proto::InstallStage::Cancelled) => "cancelled",
        _ => "unspecified",
    }
    .to_string()
}
/// 把 Core 的安装进度帧转成前端 DTO。
///
/// 返回 `None` 表示该帧无需展示（当前不存在这种情况，但保留以匹配 launch 的写法）。
fn to_install_event(frame: proto::InstallProgress) -> Option<InstallEventDto> {
    use proto::install_progress::Payload;
    let mut event = InstallEventDto {
        task_id: frame.task_id,
        sequence: frame.sequence,
        timestamp_ms: frame.timestamp_ms,
        stage: install_stage_name(frame.stage),
        stage_progress: frame.stage_progress,
        overall_progress: frame.overall_progress,
        message: if frame.message.is_empty() {
            None
        } else {
            Some(frame.message)
        },
        kind: "tick".to_string(),
        transfer: None,
        log_level: None,
        log_text: None,
        summary: None,
        error_code: None,
        error_message: None,
        retryable: None,
    };
    match frame.payload {
        Some(Payload::Transfer(transfer)) => {
            event.kind = "transfer".to_string();
            event.transfer = Some(FileTransferDto {
                current_file: transfer.current_file,
                current_file_url: transfer.current_file_url,
                bytes_received: transfer.bytes_received,
                bytes_total: transfer.bytes_total,
                files_completed: transfer.files_completed,
                files_total: transfer.files_total,
                bytes_per_second: transfer.bytes_per_second,
                eta_seconds: transfer.eta_seconds,
                active_connections: transfer.active_connections,
            });
        }
        Some(Payload::Log(line)) => {
            event.kind = "log".to_string();
            event.log_level = Some(log_level_name(line.level));
            event.log_text = Some(line.text);
        }
        Some(Payload::Summary(summary)) => {
            event.kind = "summary".to_string();
            event.summary = Some(InstallSummaryDto {
                success: summary.success,
                instance_id: summary.instance_id,
                installed_version_id: summary.installed_version_id,
                total_downloaded_bytes: summary.total_downloaded_bytes,
                elapsed_ms: summary.elapsed_ms,
                warnings: summary.warnings,
            });
        }
        Some(Payload::Error(error)) => {
            event.kind = "error".to_string();
            event.error_code = Some(error_code_name(error.code));
            event.error_message = Some(error.message);
            event.retryable = Some(error.retryable);
        }
        None => {}
    }
    Some(event)
}
fn content_source_name(value: i32) -> String {
    match proto::ContentSource::try_from(value) {
        Ok(proto::ContentSource::Modrinth) => "modrinth",
        Ok(proto::ContentSource::Curseforge) => "curseforge",
        _ => "unspecified",
    }
    .to_string()
}
/// 内容目标 → 协议枚举。未知值按 MOD 处理（保持旧客户端行为）。
fn content_target_from_name(name: &str) -> i32 {
    match name.trim().to_ascii_lowercase().as_str() {
        "resourcepack" | "resource_pack" | "resourcepackdir" => {
            proto::ContentTarget::Resourcepack as i32
        }
        "shader" | "shaders" => proto::ContentTarget::Shader as i32,
        _ => proto::ContentTarget::Mod as i32,
    }
}
fn content_source_from_name(name: &str) -> i32 {
    match name {
        "curseforge" => proto::ContentSource::Curseforge as i32,
        "modrinth" => proto::ContentSource::Modrinth as i32,
        _ => proto::ContentSource::Unspecified as i32,
    }
}
fn mod_sort_from_name(name: &str) -> i32 {
    match name {
        "downloads" => proto::ModSortBy::Downloads as i32,
        "follows" => proto::ModSortBy::Follows as i32,
        "updated" => proto::ModSortBy::Updated as i32,
        "newest" => proto::ModSortBy::Newest as i32,
        _ => proto::ModSortBy::Relevance as i32,
    }
}
fn to_mod_project_dto(project: proto::ModProject) -> ModProjectDto {
    ModProjectDto {
        project_id: project.project_id,
        slug: project.slug,
        title: project.title,
        description: project.description,
        icon_url: project.icon_url,
        download_count: project.download_count,
        follower_count: project.follower_count,
        source: content_source_name(project.source),
        latest_version_id: project.latest_version_id,
        categories: project.categories,
        project_url: project.project_url,
        license: project.license,
        compatible: project.compatible,
    }
}
fn to_mod_version_dto(version: proto::ModVersion) -> ModVersionDto {
    ModVersionDto {
        version_id: version.version_id,
        name: version.name,
        version_number: version.version_number,
        game_versions: version.game_versions,
        loaders: version.loaders,
        published_at_ms: version.published_at_ms,
        download_count: version.download_count,
        files: version
            .files
            .into_iter()
            .map(|file| ModFileDto {
                file_name: file.file_name,
                url: file.url,
                size_bytes: file.size_bytes,
                sha1: file.sha1,
                is_primary: file.is_primary,
            })
            .collect(),
        dependencies: version
            .dependencies
            .into_iter()
            .map(|dependency| ModDependencyDto {
                project_id: dependency.project_id,
                version_id: dependency.version_id,
                required: dependency.required,
            })
            .collect(),
    }
}
/// 搜索模组。参数全部可选，默认在 Modrinth 搜 "mod" 类项目。
#[tauri::command]
async fn search_mods(
    state: State<'_, AppState>,
    query: Option<String>,
    source: Option<String>,
    game_version: Option<String>,
    loader: Option<String>,
    project_type: Option<String>,
    sort: Option<String>,
    limit: Option<i32>,
    offset: Option<i32>,
) -> Result<SearchModsResultDto, String> {
    let client = session(&state).await?;
    let request = proto::SearchModsRequest {
        query: query.unwrap_or_default(),
        source: content_source_from_name(source.as_deref().unwrap_or("modrinth")),
        game_version: game_version.unwrap_or_default(),
        loader: loader_from_name(loader.as_deref().unwrap_or(""))
            .unwrap_or(proto::LoaderKind::Unspecified) as i32,
        categories: Vec::new(),
        sort: mod_sort_from_name(sort.as_deref().unwrap_or("relevance")),
        limit: limit.unwrap_or(20),
        offset: offset.unwrap_or(0),
        project_type: project_type.unwrap_or_else(|| "mod".to_string()),
    };
    let response = client.search_mods(request).await?;
    Ok(SearchModsResultDto {
        projects: response
            .projects
            .into_iter()
            .map(to_mod_project_dto)
            .collect(),
        total_hits: response.total_hits,
        offset: response.offset,
        has_more: response.has_more,
        notice: if response.notice.is_empty() {
            None
        } else {
            Some(response.notice)
        },
    })
}
/// 列出某项目的可用版本。
#[tauri::command]
async fn list_mod_versions(
    state: State<'_, AppState>,
    project_id: String,
    source: Option<String>,
    game_version: Option<String>,
    loader: Option<String>,
    limit: Option<i32>,
) -> Result<Vec<ModVersionDto>, String> {
    let client = session(&state).await?;
    let request = proto::ListModVersionsRequest {
        source: content_source_from_name(source.as_deref().unwrap_or("modrinth")),
        project_id,
        game_version: game_version.unwrap_or_default(),
        loader: loader_from_name(loader.as_deref().unwrap_or(""))
            .unwrap_or(proto::LoaderKind::Unspecified) as i32,
        limit: limit.unwrap_or(50),
    };
    let response = client.list_mod_versions(request).await?;
    Ok(response
        .versions
        .into_iter()
        .map(to_mod_version_dto)
        .collect())
}
/// 导入本地整合包（`.mrpack`）。进度通过 Channel 流式回传。
///
/// 导入会做四件事：装好所需的原版与加载器、创建实例、按索引下载文件、铺开 overrides。
#[tauri::command]
async fn install_modpack(
    state: State<'_, AppState>,
    modpack_path: Option<String>,
    project_id: Option<String>,
    source: Option<String>,
    version_id: Option<String>,
    instance_name: Option<String>,
    overwrite: Option<bool>,
    task_id: Option<String>,
    on_event: tauri::ipc::Channel<InstallEventDto>,
) -> Result<String, String> {
    let client = session(&state).await?;
    let task = task_id
        .filter(|value| !value.is_empty())
        .unwrap_or_else(simple_task_id);
    // 二选一：本地文件优先；否则按在线项目引用处理
    let pack_source = match modpack_path.filter(|value| !value.is_empty()) {
        Some(path) => proto::install_modpack_request::Source::ModpackPath(path),
        None => proto::install_modpack_request::Source::Remote(proto::ModpackRef {
            source: content_source_from_name(source.as_deref().unwrap_or("modrinth")),
            project_id: project_id.unwrap_or_default(),
            version_id: version_id.unwrap_or_default(),
        }),
    };
    let request = proto::InstallModpackRequest {
        task_id: task.clone(),
        instance_name: instance_name.unwrap_or_default(),
        download: None,
        overwrite: overwrite.unwrap_or(false),
        source: Some(pack_source),
    };
    let stream = client.install_modpack(request).await?;
    spawn_install_stream(stream, on_event);
    Ok(task)
}
/// 安装模组到实例，进度通过 Channel 流式回传。
///
/// 前端用法：
/// ```ts
///
/// const channel = new Channel<InstallEvent>();
/// channel.onmessage = (event) => { ... };
/// await invoke("install_mod", { instanceId, projectId, onEvent: channel });
/// ```
#[tauri::command]
async fn install_mod(
    state: State<'_, AppState>,
    instance_id: String,
    project_id: String,
    source: Option<String>,
    version_id: Option<String>,
    resolve_dependencies: Option<bool>,
    dry_run: Option<bool>,
    target: Option<String>,
    task_id: Option<String>,
    on_event: tauri::ipc::Channel<InstallEventDto>,
) -> Result<String, String> {
    let client = session(&state).await?;
    let task = task_id
        .filter(|value| !value.is_empty())
        .unwrap_or_else(simple_task_id);
    let request = proto::InstallModRequest {
        task_id: task.clone(),
        instance_id,
        source: content_source_from_name(source.as_deref().unwrap_or("modrinth")),
        project_id,
        version_id: version_id.unwrap_or_default(),
        resolve_dependencies: resolve_dependencies.unwrap_or(true),
        download: None,
        dry_run: dry_run.unwrap_or(false),
        target: content_target_from_name(target.as_deref().unwrap_or("mod")),
    };
    let mut stream = client.install_mod(request).await?;
    let stream_task_id = task.clone();
    tauri::async_runtime::spawn(async move {
        loop {
            match stream.message().await {
                Ok(Some(frame)) => {
                    if let Some(event) = to_install_event(frame) {
                        if on_event.send(event).is_err() {
                            break;
                        }
                    }
                }
                Ok(None) => break,
                Err(status) => {
                    let _ = on_event.send(InstallEventDto {
                        task_id: stream_task_id.clone(),
                        sequence: -1,
                        timestamp_ms: 0,
                        stage: "failed".to_string(),
                        stage_progress: 0.0,
                        overall_progress: 0.0,
                        message: None,
                        kind: "error".to_string(),
                        transfer: None,
                        log_level: None,
                        log_text: None,
                        summary: None,
                        error_code: Some(format!("{:?}", status.code())),
                        error_message: Some(status.message().to_string()),
                        retryable: Some(false),
                    });
                    break;
                }
            }
        }
    });
    Ok(task)
}
/// 关闭 Core（应用退出前调用；不调用也会被 kill_on_drop 兜底）。
#[tauri::command]
async fn shutdown_core(state: State<'_, AppState>) -> Result<(), String> {
    let mut guard = state.session.lock().await;
    if let Some(session) = guard.as_mut() {
        let _ = session.client.shutdown().await;
        session.process.terminate();
    }
    *guard = None;
    Ok(())
}
// ---------------------------------------------------------------------------
/// 启动/切回窗口时把键盘焦点推进 webview。
///
/// 背景（2026-12 排查）：真实窗口里"点输入框后打字没反应"的报告，
/// 实测在**真实鼠标点击**路径下输入是实时生效的；程序化（UIA）设焦点后打字会丢，
/// 那是探针的假象而非产品缺陷。但「从其它程序切回启动器后第一下按键丢失」是真实存在的，
/// 这条在窗口每次重新获得焦点时把焦点推回 webview，补上输入路由。
/// 注意：不要用 hide/show 或 minimize/unminimize 来重建焦点——实测无效且会闪窗。
fn repair_keyboard_focus(app: &tauri::AppHandle) {
    let Some(window) = app.get_webview_window("main") else {
        return;
    };

    let for_startup = window.clone();
    std::thread::spawn(move || {
        std::thread::sleep(std::time::Duration::from_millis(350));
        let _ = for_startup.set_focus();
        let _ = for_startup.eval("window.focus();");
    });

    let w = window.clone();
    window.on_window_event(move |event| {
        if let tauri::WindowEvent::Focused(true) = event {
            let _ = w.set_focus();
            let _ = w.eval("window.focus();");
        }
    });
}

pub fn run() {
    tauri::Builder::default()
        .manage(AppState::default())
        .setup(|app| {
            repair_keyboard_focus(app.handle());
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            bootstrap_core,
            get_java_env,
            list_java_candidates,
            install_java_runtime,
            remove_java_runtime,
            reveal_path,
            get_system_info,
            get_launcher_settings,
            update_launcher_settings,
            get_instance_defaults,
            update_instance_defaults,
            set_default_java,
            detect_external_launchers,
            list_game_directories,
            add_game_directory,
            remove_game_directory,
            set_active_game_directory,
            restart_core,
            pick_folder,
            analyze_crash,
            list_loaders,
            list_fabric_versions,
            list_loader_versions,
            list_game_versions,
            install_game,
            install_loader,
            cancel_task,
            list_accounts,
            add_offline_account,
            set_active_account,
            remove_account,
            refresh_account,
            scan_mods,
            export_modpack,
            start_microsoft_login,
            complete_microsoft_login,
            open_external_url,
            list_external_servers,
            add_external_server,
            add_external_account,
            remove_external_server,
            list_instances,
            list_instance_scan_issues,
            get_instance,
            update_instance,
            create_instance,
            delete_instance,
            clone_instance,
            launch_game,
            attach_console,
            get_run_state,
            list_running_games,
            stop_game,
            search_mods,
            list_mod_versions,
            install_mod,
            install_modpack,
            get_accent_color,
            pick_file,
            list_theme_packs,
            import_theme_pack,
            delete_theme_pack,
            export_theme_pack,
            list_system_fonts,
            shutdown_core,
        ])
        .run(tauri::generate_context!())
        .expect("Tauri 应用启动失败");
}
// ===========================================================================
//  外观资源包（M5 · *.dendrite-theme）
//
//  安全边界（REFINED-MATRIX §6.5 / §8 第 8 条）：
//   · 只接受声明式 `theme.json` + 白名单资源（png/jpg/webp/svg/woff2/ogg），
//     **不执行任何 CSS/JS**，不写可执行文件；
//   · 自实现 zip 读取（store/deflate）而不是引 zip crate：依赖面更小，且能把
//     「拒绝加密 / 拒绝 ZIP64 / 拒绝路径穿越 / CRC 校验 / 解压炸弹上限」逐条讲清楚；
//   · 校验失败回 `ThemeImportOutcomeDto { ok: false, error: { code, field, detail } }`，
//     前端把 code 映射成本地化文案，detail 给出具体原因（不是"导入失败"四个字）；
//   · 与前端 `ui/src/themes/manifest.ts` 的白名单保持一致（两份实现各自有测试，
//     前端那份在 ui-check 的 Node 静态用例里覆盖）。
// ===========================================================================

use std::collections::{BTreeMap, HashSet};
use std::io::Read;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

const THEME_MAX_PACKAGE_BYTES: u64 = 20 * 1024 * 1024;
const THEME_MAX_ENTRIES: usize = 128;
const THEME_MAX_SINGLE_ENTRY_BYTES: u64 = 16 * 1024 * 1024;
const THEME_MAX_MANIFEST_BYTES: usize = 1024 * 1024;
const THEME_MAX_IMAGE_EDGE: u32 = 8192;
const THEME_MAX_VARS: usize = 64;
const THEME_MAX_ASSETS: usize = 64;
const THEME_MAX_CAPABILITIES: usize = 16;
const THEME_SCHEMA_VERSION: i64 = 1;
const THEME_ASSET_EXTENSIONS: [&str; 7] = ["png", "jpg", "jpeg", "webp", "svg", "woff2", "ogg"];
const THEME_CAPABILITIES: [&str; 3] = ["background-image", "font", "sound"];

#[derive(Serialize, Clone, Default, Debug)]
#[serde(rename_all = "camelCase")]
pub struct ThemePackDto {
    pub id: String,
    pub name: String,
    pub author: String,
    pub version: String,
    pub description: String,
    /// "" | "light" | "dark"
    pub scheme: String,
    pub vars: BTreeMap<String, String>,
    pub assets: Vec<String>,
    pub capabilities: Vec<String>,
    pub preview_path: String,
    pub dir: String,
    pub installed_at_ms: i64,
}

#[derive(Serialize, Clone, Default, Debug)]
#[serde(rename_all = "camelCase")]
pub struct ThemeErrorDto {
    pub code: String,
    pub field: Option<String>,
    pub detail: Option<String>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ThemeImportOutcomeDto {
    pub ok: bool,
    pub pack: Option<ThemePackDto>,
    pub error: Option<ThemeErrorDto>,
}

fn theme_error(code: &str, field: Option<&str>, detail: Option<&str>) -> ThemeErrorDto {
    ThemeErrorDto {
        code: code.to_string(),
        field: field.map(str::to_string),
        detail: detail.map(str::to_string),
    }
}

fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

// ---------------------------------------------------------------------------
//  变量白名单（与前端 themes/manifest.ts 一致）
// ---------------------------------------------------------------------------

#[derive(Clone, Copy)]
enum ThemeVarSpec {
    Color,
    Length { min: f64, max: f64 },
    Number { min: f64, max: f64 },
}

fn theme_var_spec(name: &str) -> Option<ThemeVarSpec> {
    const COLORS: [&str; 19] = [
        "--ds-canvas",
        "--ds-layer-1",
        "--ds-layer-2",
        "--ds-layer-3",
        "--ds-layer-hover",
        "--ds-border",
        "--ds-border-strong",
        "--ds-text",
        "--ds-text-secondary",
        "--ds-text-muted",
        "--ds-accent",
        "--ds-accent-fill",
        "--ds-accent-hover",
        "--ds-accent-pressed",
        "--ds-accent-text",
        "--ds-on-accent",
        "--ds-success",
        "--ds-warning",
        "--ds-danger",
    ];
    if COLORS.contains(&name) {
        return Some(ThemeVarSpec::Color);
    }
    match name {
        "--ds-mica-blur" | "--ds-glass-blur" | "--ds-bg-blur" => {
            Some(ThemeVarSpec::Length { min: 0.0, max: 40.0 })
        }
        "--ds-radius-scale" => Some(ThemeVarSpec::Number { min: 0.0, max: 1.5 }),
        "--ds-density" => Some(ThemeVarSpec::Number { min: 0.85, max: 1.15 }),
        "--ds-font-scale" => Some(ThemeVarSpec::Number { min: 0.9, max: 1.2 }),
        _ => None,
    }
}

fn is_hex_color(value: &str) -> bool {
    let Some(rest) = value.strip_prefix('#') else {
        return false;
    };
    matches!(rest.len(), 3 | 4 | 6 | 8) && rest.chars().all(|c| c.is_ascii_hexdigit())
}

fn parse_decimal(value: &str) -> Option<f64> {
    if value.is_empty() || value.len() > 8 {
        return None;
    }
    if !value
        .chars()
        .all(|c| c.is_ascii_digit() || c == '.')
    {
        return None;
    }
    value.parse::<f64>().ok().filter(|n| n.is_finite())
}

fn validate_theme_var(name: &str, value: &str) -> Result<(), ThemeErrorDto> {
    let spec = theme_var_spec(name).ok_or_else(|| {
        theme_error(
            "var-not-allowed",
            Some(name),
            Some("not in the declarative --ds-* whitelist (no CSS/JS/URL/filter)"),
        )
    })?;
    if value.is_empty() || value.len() > 80 {
        return Err(theme_error(
            "var-value-invalid",
            Some(name),
            Some("value must be 1-80 characters"),
        ));
    }
    let lowered = value.to_ascii_lowercase();
    if value.chars().any(|c| {
        matches!(
            c,
            ';' | '{' | '}' | '<' | '>' | '"' | '\'' | '\\' | '/' | '\u{0}'
        ) || c.is_control()
    }) || lowered.contains("url(")
        || lowered.contains("var(")
        || lowered.contains("javascript:")
        || lowered.contains("expression")
    {
        return Err(theme_error(
            "var-value-invalid",
            Some(name),
            Some("contains CSS/script/URL fragments"),
        ));
    }
    match spec {
        ThemeVarSpec::Color => {
            if is_hex_color(value) {
                Ok(())
            } else {
                Err(theme_error(
                    "var-value-invalid",
                    Some(name),
                    Some("color must be #RGB / #RRGGBB / #RRGGBBAA"),
                ))
            }
        }
        ThemeVarSpec::Length { min, max } => {
            let number = value
                .strip_suffix("px")
                .and_then(parse_decimal)
                .ok_or_else(|| {
                    theme_error(
                        "var-value-invalid",
                        Some(name),
                        Some("length must be an integer px value such as \"12px\""),
                    )
                })?;
            if number < min || number > max {
                return Err(theme_error(
                    "var-value-invalid",
                    Some(name),
                    Some(&format!("{number}px outside {min}-{max}px")),
                ));
            }
            Ok(())
        }
        ThemeVarSpec::Number { min, max } => {
            let number = parse_decimal(value).ok_or_else(|| {
                theme_error(
                    "var-value-invalid",
                    Some(name),
                    Some("value must be a number such as 0.5"),
                )
            })?;
            if number < min || number > max {
                return Err(theme_error(
                    "var-value-invalid",
                    Some(name),
                    Some(&format!("{number} outside {min}-{max}")),
                ));
            }
            Ok(())
        }
    }
}

// ---------------------------------------------------------------------------
//  路径 / 清单校验
// ---------------------------------------------------------------------------

fn asset_extension(path: &str) -> &str {
    match path.rsplit_once('.') {
        Some((_, extension)) => extension,
        None => "",
    }
}

fn validate_asset_path(path: &str) -> Result<(), ThemeErrorDto> {
    if path.is_empty() || path.len() > 160 {
        return Err(theme_error(
            "asset-path-invalid",
            Some(path),
            Some("length must be 1-160"),
        ));
    }
    if path.contains('\\') {
        return Err(theme_error(
            "asset-path-invalid",
            Some(path),
            Some("backslashes are not allowed"),
        ));
    }
    if path.chars().any(|c| c.is_control()) {
        return Err(theme_error(
            "asset-path-invalid",
            Some(path),
            Some("control characters are not allowed"),
        ));
    }
    if path.starts_with('/') || (path.len() > 1 && path.as_bytes().get(1) == Some(&b':')) {
        return Err(theme_error(
            "asset-path-invalid",
            Some(path),
            Some("absolute paths are not allowed"),
        ));
    }
    let segments: Vec<&str> = path.split('/').collect();
    if segments.iter().any(|segment| *segment == "..") {
        return Err(theme_error(
            "path-traversal",
            Some(path),
            Some("contains a `..` path traversal segment"),
        ));
    }
    if segments
        .iter()
        .any(|segment| segment.is_empty() || *segment == ".")
    {
        return Err(theme_error(
            "asset-path-invalid",
            Some(path),
            Some("contains an empty or `.` segment"),
        ));
    }
    if !path.starts_with("assets/") {
        return Err(theme_error(
            "asset-path-invalid",
            Some(path),
            Some("assets must live under assets/"),
        ));
    }
    for segment in &segments {
        let first = segment.chars().next().unwrap_or(' ');
        if !first.is_ascii_lowercase() && !first.is_ascii_digit() {
            return Err(theme_error(
                "asset-path-invalid",
                Some(path),
                Some("segments must start with a lowercase letter or digit"),
            ));
        }
        if !segment
            .chars()
            .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || matches!(c, '.' | '_' | '-'))
        {
            return Err(theme_error(
                "asset-path-invalid",
                Some(path),
                Some("only lowercase letters, digits, dot, underscore and hyphen are allowed"),
            ));
        }
    }
    let extension = asset_extension(path).to_ascii_lowercase();
    if !THEME_ASSET_EXTENSIONS.contains(&extension.as_str()) {
        return Err(theme_error(
            "asset-type-not-allowed",
            Some(path),
            Some(&format!(
                "extension .{extension}; allowed: {}",
                THEME_ASSET_EXTENSIONS.join(" / ")
            )),
        ));
    }
    Ok(())
}

fn validate_entry_name(name: &str) -> Result<(), ThemeErrorDto> {
    if name.is_empty() || name.len() > 256 {
        return Err(theme_error(
            "unsupported-file",
            Some(name),
            Some("entry name length must be 1-256"),
        ));
    }
    if name.contains('\\') || name.starts_with('/') || (name.len() > 1 && name.as_bytes()[1] == b':') {
        return Err(theme_error(
            "path-traversal",
            Some(name),
            Some("absolute or backslash paths are not allowed"),
        ));
    }
    if name.chars().any(|c| c.is_control()) {
        return Err(theme_error(
            "unsupported-file",
            Some(name),
            Some("control characters are not allowed"),
        ));
    }
    let segments: Vec<&str> = name.split('/').collect();
    if segments.iter().any(|segment| *segment == ".." || *segment == ".") {
        return Err(theme_error(
            "path-traversal",
            Some(name),
            Some("contains a `.` or `..` segment"),
        ));
    }
    if name.starts_with("assets/") {
        return validate_asset_path(name);
    }
    if name == "theme.json" || name == "preview.png" {
        return Ok(());
    }
    Err(theme_error(
        "unsupported-file",
        Some(name),
        Some("only theme.json, preview.png and assets/<whitelisted files> are allowed"),
    ))
}

fn read_manifest_string(
    object: &serde_json::Map<String, serde_json::Value>,
    field: &str,
    max: usize,
    required: bool,
) -> Result<String, ThemeErrorDto> {
    let value = object.get(field);
    match value {
        None | Some(serde_json::Value::Null) => {
            if required {
                Err(theme_error(
                    "missing-field",
                    Some(field),
                    Some("required field is missing"),
                ))
            } else {
                Ok(String::new())
            }
        }
        Some(serde_json::Value::String(text)) => {
            let trimmed = text.trim().to_string();
            if trimmed.is_empty() && required {
                return Err(theme_error(
                    "missing-field",
                    Some(field),
                    Some("required field is empty"),
                ));
            }
            if trimmed.chars().count() > max {
                return Err(theme_error(
                    "invalid-field",
                    Some(field),
                    Some(&format!("length {} exceeds {max}", trimmed.chars().count())),
                ));
            }
            if trimmed.chars().any(|c| c.is_control()) {
                return Err(theme_error(
                    "invalid-field",
                    Some(field),
                    Some("contains control characters"),
                ));
            }
            Ok(trimmed)
        }
        Some(other) => Err(theme_error(
            "invalid-field",
            Some(field),
            Some(&format!("expected string, got {}", other_type_name(other))),
        )),
    }
}

fn other_type_name(value: &serde_json::Value) -> &'static str {
    match value {
        serde_json::Value::Null => "null",
        serde_json::Value::Bool(_) => "boolean",
        serde_json::Value::Number(_) => "number",
        serde_json::Value::String(_) => "string",
        serde_json::Value::Array(_) => "array",
        serde_json::Value::Object(_) => "object",
    }
}

struct ParsedThemeManifest {
    name: String,
    author: String,
    version: String,
    description: String,
    scheme: String,
    vars: BTreeMap<String, String>,
    assets: Vec<String>,
    capabilities: Vec<String>,
}

fn parse_theme_manifest(
    root: &serde_json::Value,
    available_entries: &[String],
) -> Result<ParsedThemeManifest, ThemeErrorDto> {
    let serde_json::Value::Object(object) = root else {
        return Err(theme_error(
            "invalid-root",
            Some("theme.json"),
            Some("top level must be a JSON object"),
        ));
    };

    let schema_version = match object.get("schemaVersion") {
        None => {
            return Err(theme_error(
                "missing-field",
                Some("schemaVersion"),
                Some("schemaVersion is required"),
            ))
        }
        Some(serde_json::Value::Number(number)) => number.as_i64(),
        Some(other) => {
            return Err(theme_error(
                "invalid-field",
                Some("schemaVersion"),
                Some(&format!("expected integer, got {}", other_type_name(other))),
            ))
        }
    };
    match schema_version {
        Some(version) if version == THEME_SCHEMA_VERSION => {}
        Some(version) => {
            return Err(theme_error(
                "unsupported-schema",
                Some("schemaVersion"),
                Some(&format!(
                    "{version} (this launcher supports schemaVersion {THEME_SCHEMA_VERSION})"
                )),
            ))
        }
        None => {
            return Err(theme_error(
                "invalid-field",
                Some("schemaVersion"),
                Some("schemaVersion must be an integer"),
            ))
        }
    }

    let name = read_manifest_string(object, "name", 64, true)?;
    let author = read_manifest_string(object, "author", 64, true)?;
    let version = read_manifest_string(object, "version", 32, true)?;
    if !version
        .chars()
        .all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '+'))
    {
        return Err(theme_error(
            "invalid-field",
            Some("version"),
            Some("version must look like 1.0.0"),
        ));
    }
    let description = read_manifest_string(object, "description", 140, false)?;

    let scheme = match object.get("scheme") {
        None | Some(serde_json::Value::Null) => String::new(),
        Some(serde_json::Value::String(value)) if value == "light" || value == "dark" => {
            value.clone()
        }
        Some(other) => {
            return Err(theme_error(
                "invalid-field",
                Some("scheme"),
                Some(&format!(
                    "only \"light\"/\"dark\" are allowed, got {}",
                    other_type_name(other)
                )),
            ))
        }
    };

    let serde_json::Value::Object(var_object) = object.get("vars").ok_or_else(|| {
        theme_error(
            "missing-field",
            Some("vars"),
            Some("vars is required (may be an empty object)"),
        )
    })? else {
        return Err(theme_error(
            "invalid-field",
            Some("vars"),
            Some("vars must be an object"),
        ));
    };
    if var_object.len() > THEME_MAX_VARS {
        return Err(theme_error(
            "too-many-vars",
            Some("vars"),
            Some(&format!(
                "{} vars (max {THEME_MAX_VARS})",
                var_object.len()
            )),
        ));
    }
    let mut vars = BTreeMap::new();
    for (var_name, var_value) in var_object {
        let Some(text) = var_value.as_str() else {
            return Err(theme_error(
                "var-value-invalid",
                Some(var_name),
                Some("value must be a string"),
            ));
        };
        validate_theme_var(var_name, text)?;
        vars.insert(var_name.clone(), text.to_string());
    }

    let mut assets = Vec::new();
    if let Some(value) = object.get("assets") {
        let serde_json::Value::Array(items) = value else {
            return Err(theme_error(
                "invalid-field",
                Some("assets"),
                Some("assets must be an array of strings"),
            ));
        };
        if items.len() > THEME_MAX_ASSETS {
            return Err(theme_error(
                "too-many-assets",
                Some("assets"),
                Some(&format!("{} entries (max {THEME_MAX_ASSETS})", items.len())),
            ));
        }
        for item in items {
            let Some(path) = item.as_str() else {
                return Err(theme_error(
                    "invalid-field",
                    Some("assets"),
                    Some("assets must contain strings"),
                ));
            };
            validate_asset_path(path)?;
            if assets.iter().any(|existing| existing == path) {
                return Err(theme_error(
                    "asset-duplicate",
                    Some(path),
                    Some("the same asset is referenced twice"),
                ));
            }
            if !available_entries.is_empty() && !available_entries.iter().any(|entry| entry == path)
            {
                return Err(theme_error(
                    "asset-missing",
                    Some(path),
                    Some("theme.json references a file that is not inside the pack"),
                ));
            }
            assets.push(path.to_string());
        }
    }

    let mut capabilities = Vec::new();
    if let Some(value) = object.get("capabilities") {
        let serde_json::Value::Array(items) = value else {
            return Err(theme_error(
                "invalid-field",
                Some("capabilities"),
                Some("capabilities must be an array of strings"),
            ));
        };
        if items.len() > THEME_MAX_CAPABILITIES {
            return Err(theme_error(
                "too-many-capabilities",
                Some("capabilities"),
                Some(&format!(
                    "{} entries (max {THEME_MAX_CAPABILITIES})",
                    items.len()
                )),
            ));
        }
        for item in items {
            let Some(capability) = item.as_str() else {
                return Err(theme_error(
                    "invalid-capability",
                    None,
                    Some("capabilities must contain strings"),
                ));
            };
            if !THEME_CAPABILITIES.contains(&capability) {
                return Err(theme_error(
                    "invalid-capability",
                    Some(capability),
                    Some(&format!("allowed: {}", THEME_CAPABILITIES.join(" / "))),
                ));
            }
            capabilities.push(capability.to_string());
        }
    }

    Ok(ParsedThemeManifest {
        name,
        author,
        version,
        description,
        scheme,
        vars,
        assets,
        capabilities,
    })
}

// ---------------------------------------------------------------------------
//  zip 读取（store / deflate；拒绝加密、ZIP64、数据描述符外的花活）
// ---------------------------------------------------------------------------

struct ZipEntry {
    name: String,
    method: u16,
    flags: u16,
    crc: u32,
    compressed_size: u64,
    uncompressed_size: u64,
    local_header_offset: u64,
    is_dir: bool,
}

fn read_u16(bytes: &[u8], offset: usize) -> Option<u16> {
    Some(u16::from_le_bytes(bytes.get(offset..offset + 2)?.try_into().ok()?))
}

fn read_u32(bytes: &[u8], offset: usize) -> Option<u32> {
    Some(u32::from_le_bytes(bytes.get(offset..offset + 4)?.try_into().ok()?))
}

fn read_u32_be(bytes: &[u8], offset: usize) -> Option<u32> {
    Some(u32::from_be_bytes(bytes.get(offset..offset + 4)?.try_into().ok()?))
}

fn crc32(bytes: &[u8]) -> u32 {
    let mut crc: u32 = 0xFFFF_FFFF;
    for &byte in bytes {
        crc ^= byte as u32;
        for _ in 0..8 {
            let mask = (crc & 1).wrapping_neg();
            crc = (crc >> 1) ^ (0xEDB8_8320 & mask);
        }
    }
    !crc
}

fn find_end_of_central_directory(bytes: &[u8]) -> Result<usize, ThemeErrorDto> {
    if bytes.len() < 22 {
        return Err(theme_error(
            "zip-invalid",
            None,
            Some("file is shorter than a zip end-of-central-directory record"),
        ));
    }
    let scan_from = bytes.len().saturating_sub(22 + 65535);
    let mut offset = bytes.len() - 22;
    loop {
        if read_u32(bytes, offset) == Some(0x0605_4B50) {
            return Ok(offset);
        }
        if offset == scan_from {
            break;
        }
        offset -= 1;
    }
    Err(theme_error(
        "zip-invalid",
        None,
        Some("end-of-central-directory record not found"),
    ))
}

fn parse_zip_entries(bytes: &[u8]) -> Result<Vec<ZipEntry>, ThemeErrorDto> {
    let eocd = find_end_of_central_directory(bytes)?;
    let disk_number = read_u16(bytes, eocd + 4).unwrap_or(0);
    let cd_disk = read_u16(bytes, eocd + 6).unwrap_or(0);
    let entry_count = read_u16(bytes, eocd + 10).unwrap_or(0) as usize;
    let cd_size = read_u32(bytes, eocd + 12).unwrap_or(0) as u64;
    let cd_offset = read_u32(bytes, eocd + 16).unwrap_or(0) as u64;
    if disk_number != 0 || cd_disk != 0 {
        return Err(theme_error(
            "zip-unsupported",
            None,
            Some("multi-disk archives are not supported"),
        ));
    }
    if entry_count == 0xFFFF || cd_size == 0xFFFF_FFFF || cd_offset == 0xFFFF_FFFF {
        return Err(theme_error(
            "zip-unsupported",
            None,
            Some("ZIP64 archives are not supported"),
        ));
    }
    if entry_count > THEME_MAX_ENTRIES {
        return Err(theme_error(
            "zip-too-many-entries",
            None,
            Some(&format!(
                "{entry_count} entries (max {THEME_MAX_ENTRIES})"
            )),
        ));
    }
    let mut entries = Vec::with_capacity(entry_count);
    let mut total_uncompressed: u64 = 0;
    let mut cursor = cd_offset as usize;
    for _ in 0..entry_count {
        if read_u32(bytes, cursor) != Some(0x0201_4B50) {
            return Err(theme_error(
                "zip-invalid",
                None,
                Some("central directory entry signature mismatch"),
            ));
        }
        let flags = read_u16(bytes, cursor + 8).unwrap_or(0);
        let method = read_u16(bytes, cursor + 10).unwrap_or(0);
        let crc = read_u32(bytes, cursor + 16).unwrap_or(0);
        let compressed_size = read_u32(bytes, cursor + 20).unwrap_or(0) as u64;
        let uncompressed_size = read_u32(bytes, cursor + 24).unwrap_or(0) as u64;
        let name_len = read_u16(bytes, cursor + 28).unwrap_or(0) as usize;
        let extra_len = read_u16(bytes, cursor + 30).unwrap_or(0) as usize;
        let comment_len = read_u16(bytes, cursor + 32).unwrap_or(0) as usize;
        let local_header_offset = read_u32(bytes, cursor + 42).unwrap_or(0) as u64;
        let name_bytes = bytes
            .get(cursor + 46..cursor + 46 + name_len)
            .ok_or_else(|| theme_error("zip-invalid", None, Some("entry name out of bounds")))?;
        let name = String::from_utf8(name_bytes.to_vec()).map_err(|_| {
            theme_error(
                "zip-invalid",
                None,
                Some("entry names must be UTF-8 (non-UTF-8 archives are not supported)"),
            )
        })?;
        if flags & 0x0001 != 0 {
            return Err(theme_error(
                "zip-unsupported",
                Some(&name),
                Some("encrypted entries are not supported"),
            ));
        }
        if method != 0 && method != 8 {
            return Err(theme_error(
                "zip-unsupported",
                Some(&name),
                Some(&format!(
                    "compression method {method} (only store/deflate are supported)"
                )),
            ));
        }
        if uncompressed_size > THEME_MAX_SINGLE_ENTRY_BYTES {
            return Err(theme_error(
                "zip-too-large",
                Some(&name),
                Some(&format!(
                    "{uncompressed_size} bytes for one entry (max {THEME_MAX_SINGLE_ENTRY_BYTES})"
                )),
            ));
        }
        total_uncompressed = total_uncompressed.saturating_add(uncompressed_size);
        if total_uncompressed > THEME_MAX_PACKAGE_BYTES {
            return Err(theme_error(
                "zip-too-large",
                None,
                Some(&format!(
                    "uncompressed size exceeds {THEME_MAX_PACKAGE_BYTES} bytes"
                )),
            ));
        }
        entries.push(ZipEntry {
            is_dir: name.ends_with('/'),
            name,
            method,
            flags,
            crc,
            compressed_size,
            uncompressed_size,
            local_header_offset,
        });
        cursor += 46 + name_len + extra_len + comment_len;
    }
    Ok(entries)
}

fn extract_zip_entry(bytes: &[u8], entry: &ZipEntry) -> Result<Vec<u8>, ThemeErrorDto> {
    let offset = entry.local_header_offset as usize;
    if read_u32(bytes, offset) != Some(0x0403_4B50) {
        return Err(theme_error(
            "zip-invalid",
            Some(&entry.name),
            Some("local file header signature mismatch"),
        ));
    }
    let name_len = read_u16(bytes, offset + 26).unwrap_or(0) as usize;
    let extra_len = read_u16(bytes, offset + 28).unwrap_or(0) as usize;
    let data_start = offset + 30 + name_len + extra_len;
    let compressed_size = entry.compressed_size as usize;
    let raw = bytes
        .get(data_start..data_start + compressed_size)
        .ok_or_else(|| {
            theme_error(
                "zip-invalid",
                Some(&entry.name),
                Some("compressed data is out of bounds"),
            )
        })?;
    let data = match entry.method {
        0 => raw.to_vec(),
        8 => {
            let mut decoder = flate2::read::DeflateDecoder::new(raw);
            let mut output = Vec::new();
            decoder
                .by_ref()
                .take(entry.uncompressed_size + 1)
                .read_to_end(&mut output)
                .map_err(|error| {
                    theme_error(
                        "zip-invalid",
                        Some(&entry.name),
                        Some(&format!("deflate stream is corrupted: {error}")),
                    )
                })?;
            output
        }
        method => {
            return Err(theme_error(
                "zip-unsupported",
                Some(&entry.name),
                Some(&format!("compression method {method}")),
            ))
        }
    };
    if data.len() as u64 != entry.uncompressed_size {
        return Err(theme_error(
            "zip-invalid",
            Some(&entry.name),
            Some(&format!(
                "uncompressed size mismatch: declared {}, actual {}",
                entry.uncompressed_size,
                data.len()
            )),
        ));
    }
    if crc32(&data) != entry.crc {
        return Err(theme_error(
            "zip-invalid",
            Some(&entry.name),
            Some("CRC check failed"),
        ));
    }
    let _ = entry.flags;
    Ok(data)
}

// ---------------------------------------------------------------------------
//  图片尺寸（只读文件头，不解码像素）
// ---------------------------------------------------------------------------

fn png_dimensions(bytes: &[u8]) -> Option<(u32, u32)> {
    if bytes.len() < 24 || bytes.get(0..8) != Some(&[0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A]) {
        return None;
    }
    if bytes.get(12..16) != Some(b"IHDR") {
        return None;
    }
    // PNG 的 IHDR 宽高是大端（与 zip 的小端字段不同）
    let width = read_u32_be(bytes, 16)?;
    let height = read_u32_be(bytes, 20)?;
    Some((width, height))
}

fn jpeg_dimensions(bytes: &[u8]) -> Option<(u32, u32)> {
    if bytes.len() < 4 || bytes[0] != 0xFF || bytes[1] != 0xD8 {
        return None;
    }
    let mut cursor = 2usize;
    while cursor + 9 < bytes.len() {
        if bytes[cursor] != 0xFF {
            cursor += 1;
            continue;
        }
        let marker = bytes[cursor + 1];
        if marker == 0xFF {
            cursor += 1;
            continue;
        }
        if marker == 0xD8 || marker == 0xD9 {
            cursor += 2;
            continue;
        }
        let length = ((bytes[cursor + 2] as usize) << 8) | bytes[cursor + 3] as usize;
        if length < 2 || cursor + 2 + length > bytes.len() {
            return None;
        }
        let is_sof = matches!(
            marker,
            0xC0 | 0xC1
                | 0xC2
                | 0xC3
                | 0xC5
                | 0xC6
                | 0xC7
                | 0xC9
                | 0xCA
                | 0xCB
                | 0xCD
                | 0xCE
                | 0xCF
        );
        if is_sof {
            let height = ((bytes[cursor + 5] as u32) << 8) | bytes[cursor + 6] as u32;
            let width = ((bytes[cursor + 7] as u32) << 8) | bytes[cursor + 8] as u32;
            return Some((width, height));
        }
        cursor += 2 + length;
    }
    None
}

fn webp_dimensions(bytes: &[u8]) -> Option<(u32, u32)> {
    if bytes.len() < 30
        || bytes.get(0..4) != Some(b"RIFF")
        || bytes.get(8..12) != Some(b"WEBP")
    {
        return None;
    }
    let chunk = bytes.get(12..16)?;
    if chunk == b"VP8X" {
        let width = 1 + (*bytes.get(24)? as u32 | (*bytes.get(25)? as u32) << 8 | (*bytes.get(26)? as u32) << 16);
        let height = 1 + (*bytes.get(27)? as u32 | (*bytes.get(28)? as u32) << 8 | (*bytes.get(29)? as u32) << 16);
        return Some((width, height));
    }
    if chunk == b"VP8L" {
        let bits = u32::from_le_bytes(bytes.get(21..25)?.try_into().ok()?);
        let width = 1 + (bits & 0x3FFF);
        let height = 1 + ((bits >> 14) & 0x3FFF);
        return Some((width, height));
    }
    if chunk == b"VP8 " {
        if bytes.get(23..26)? != &[0x9D, 0x01, 0x2A] {
            return None;
        }
        let width = u16::from_le_bytes(bytes.get(26..28)?.try_into().ok()?) as u32 & 0x3FFF;
        let height = u16::from_le_bytes(bytes.get(28..30)?.try_into().ok()?) as u32 & 0x3FFF;
        return Some((width, height));
    }
    None
}

fn svg_dimensions(bytes: &[u8]) -> Option<(u32, u32)> {
    let text = String::from_utf8_lossy(bytes);
    let parse_attr = |name: &str| -> Option<u32> {
        let needle = format!("{name}=\"");
        let start = text.find(&needle)? + needle.len();
        let end = text[start..].find('"')? + start;
        let raw = text.get(start..end)?.trim().trim_end_matches("px");
        raw.parse::<f64>().ok().filter(|n| *n > 0.0).map(|n| n.round() as u32)
    };
    if let (Some(width), Some(height)) = (parse_attr("width"), parse_attr("height")) {
        return Some((width, height));
    }
    let viewbox_start = text.find("viewBox=\"")? + "viewBox=\"".len();
    let viewbox_end = text[viewbox_start..].find('"')? + viewbox_start;
    let parts: Vec<&str> = text[viewbox_start..viewbox_end]
        .split(|c: char| c == ',' || c == ' ')
        .filter(|part| !part.is_empty())
        .collect();
    if parts.len() == 4 {
        let width = parts[2].parse::<f64>().ok()?;
        let height = parts[3].parse::<f64>().ok()?;
        if width > 0.0 && height > 0.0 {
            return Some((width.round() as u32, height.round() as u32));
        }
    }
    None
}

/// 校验资源图片：尺寸可读时必须 ≤8192²；SVG 允许没有像素尺寸（矢量）。
fn validate_image_asset(path: &str, bytes: &[u8]) -> Result<(), ThemeErrorDto> {
    let extension = asset_extension(path).to_ascii_lowercase();
    let dimensions = match extension.as_str() {
        "png" => png_dimensions(bytes),
        "jpg" | "jpeg" => jpeg_dimensions(bytes),
        "webp" => webp_dimensions(bytes),
        "svg" => svg_dimensions(bytes),
        _ => None,
    };
    if extension == "svg" {
        // 矢量图没有固有尺寸是合法的（viewBox 缺失时按容器缩放）
        return match dimensions {
            Some((width, height)) if width > THEME_MAX_IMAGE_EDGE || height > THEME_MAX_IMAGE_EDGE => {
                Err(theme_error(
                    "image-too-large",
                    Some(path),
                    Some(&format!("{width}x{height} (max {THEME_MAX_IMAGE_EDGE})")),
                ))
            }
            _ => Ok(()),
        };
    }
    let (width, height) = dimensions.ok_or_else(|| {
        theme_error(
            "unsupported-file",
            Some(path),
            Some("could not read image dimensions (file may be corrupted)"),
        )
    })?;
    if width > THEME_MAX_IMAGE_EDGE || height > THEME_MAX_IMAGE_EDGE {
        return Err(theme_error(
            "image-too-large",
            Some(path),
            Some(&format!("{width}x{height} (max {THEME_MAX_IMAGE_EDGE})")),
        ));
    }
    Ok(())
}

// ---------------------------------------------------------------------------
//  zip 写入（导出用；store 模式，足够小且无需压缩）
// ---------------------------------------------------------------------------

fn write_u16(buffer: &mut Vec<u8>, value: u16) {
    buffer.extend_from_slice(&value.to_le_bytes());
}

fn write_u32(buffer: &mut Vec<u8>, value: u32) {
    buffer.extend_from_slice(&value.to_le_bytes());
}

fn build_zip(files: &[(String, Vec<u8>)]) -> Vec<u8> {
    let mut output: Vec<u8> = Vec::new();
    let mut central: Vec<u8> = Vec::new();
    for (name, data) in files {
        let offset = output.len() as u32;
        let crc = crc32(data);
        let name_bytes = name.as_bytes();
        // local file header
        write_u32(&mut output, 0x0403_4B50);
        write_u16(&mut output, 20);
        write_u16(&mut output, 0x0800); // UTF-8
        write_u16(&mut output, 0); // store
        write_u16(&mut output, 0); // time
        write_u16(&mut output, 0x0021); // 1980-01-01
        write_u32(&mut output, crc);
        write_u32(&mut output, data.len() as u32);
        write_u32(&mut output, data.len() as u32);
        write_u16(&mut output, name_bytes.len() as u16);
        write_u16(&mut output, 0);
        output.extend_from_slice(name_bytes);
        output.extend_from_slice(data);
        // central directory header
        write_u32(&mut central, 0x0201_4B50);
        write_u16(&mut central, 20);
        write_u16(&mut central, 20);
        write_u16(&mut central, 0x0800);
        write_u16(&mut central, 0);
        write_u16(&mut central, 0);
        write_u16(&mut central, 0x0021);
        write_u32(&mut central, crc);
        write_u32(&mut central, data.len() as u32);
        write_u32(&mut central, data.len() as u32);
        write_u16(&mut central, name_bytes.len() as u16);
        write_u16(&mut central, 0); // extra
        write_u16(&mut central, 0); // comment
        write_u16(&mut central, 0); // disk
        write_u16(&mut central, 0); // internal attrs
        write_u32(&mut central, 0); // external attrs
        write_u32(&mut central, offset);
        central.extend_from_slice(name_bytes);
    }
    let central_offset = output.len() as u32;
    let central_size = central.len() as u32;
    output.extend_from_slice(&central);
    write_u32(&mut output, 0x0605_4B50);
    write_u16(&mut output, 0);
    write_u16(&mut output, 0);
    write_u16(&mut output, files.len() as u16);
    write_u16(&mut output, files.len() as u16);
    write_u32(&mut output, central_size);
    write_u32(&mut output, central_offset);
    write_u16(&mut output, 0);
    output
}

// ---------------------------------------------------------------------------
//  主题目录 / 包 id
// ---------------------------------------------------------------------------

fn slugify(text: &str, max: usize) -> String {
    let mut output = String::new();
    let mut last_dash = false;
    for character in text.chars().flat_map(char::to_lowercase) {
        if output.len() >= max {
            break;
        }
        if character.is_ascii_alphanumeric() {
            output.push(character);
            last_dash = false;
        } else if !last_dash && !output.is_empty() {
            output.push('-');
            last_dash = true;
        }
    }
    output.trim_matches('-').to_string()
}

fn fnv1a(text: &str) -> u32 {
    let mut hash: u32 = 0x811C_9DC5;
    for byte in text.as_bytes() {
        hash ^= *byte as u32;
        hash = hash.wrapping_mul(0x0100_0193);
    }
    hash
}

/// 包 id = 名称 slug + 名称/作者/版本的稳定哈希；同一包重复导入会覆盖而不是堆积。
fn theme_pack_id(name: &str, author: &str, version: &str) -> String {
    let slug = slugify(name, 32);
    let slug = if slug.is_empty() { "theme".to_string() } else { slug };
    format!("{slug}-{:08x}", fnv1a(&format!("{name}|{author}|{version}")))
}

fn validate_theme_pack_id(id: &str) -> Result<(), String> {
    if id.len() < 2 || id.len() > 64 {
        return Err("外观包 id 长度不合法".to_string());
    }
    if !id
        .chars()
        .all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '-')
    {
        return Err("外观包 id 含非法字符".to_string());
    }
    Ok(())
}

fn themes_root(app: &tauri::AppHandle) -> Result<PathBuf, String> {
    let base = app
        .path()
        .app_config_dir()
        .map_err(|error| format!("无法定位配置目录: {error}"))?;
    Ok(base.join("themes"))
}

fn write_theme_file(dir: &Path, relative: &str, data: &[u8]) -> Result<(), ThemeErrorDto> {
    let mut target = dir.to_path_buf();
    for segment in relative.split('/') {
        if segment.is_empty() {
            continue;
        }
        target.push(segment);
    }
    if let Some(parent) = target.parent() {
        std::fs::create_dir_all(parent).map_err(|error| {
            theme_error(
                "unreadable",
                Some(relative),
                Some(&format!("could not create asset directory: {error}")),
            )
        })?;
    }
    std::fs::write(&target, data).map_err(|error| {
        theme_error(
            "unreadable",
            Some(relative),
            Some(&format!("could not write asset: {error}")),
        )
    })
}

/// 解压 + 校验 + 写盘（staging 目录由调用方创建，成功后由调用方 rename 到最终目录）。
fn extract_theme_pack(package: &[u8], staging_dir: &Path) -> Result<ThemePackDto, ThemeErrorDto> {
    if package.len() as u64 > THEME_MAX_PACKAGE_BYTES {
        return Err(theme_error(
            "zip-too-large",
            None,
            Some(&format!(
                "package is {} bytes (max {THEME_MAX_PACKAGE_BYTES})",
                package.len()
            )),
        ));
    }
    let entries = parse_zip_entries(package)?;

    let mut seen: HashSet<String> = HashSet::new();
    let mut available: Vec<String> = Vec::new();
    for entry in &entries {
        if entry.is_dir {
            continue;
        }
        validate_entry_name(&entry.name)?;
        let lowered = entry.name.to_ascii_lowercase();
        if !seen.insert(lowered) {
            return Err(theme_error(
                "duplicate-entry",
                Some(&entry.name),
                Some("the same entry appears twice"),
            ));
        }
        available.push(entry.name.clone());
    }

    let manifest_entry = entries
        .iter()
        .find(|entry| !entry.is_dir && entry.name == "theme.json")
        .ok_or_else(|| {
            theme_error(
                "missing-manifest",
                Some("theme.json"),
                Some("theme.json must exist at the archive root"),
            )
        })?;
    let manifest_bytes = extract_zip_entry(package, manifest_entry)?;
    if manifest_bytes.len() > THEME_MAX_MANIFEST_BYTES {
        return Err(theme_error(
            "invalid-field",
            Some("theme.json"),
            Some("theme.json is larger than 1 MB"),
        ));
    }
    let manifest_text = String::from_utf8(manifest_bytes).map_err(|_| {
        theme_error(
            "invalid-json",
            Some("theme.json"),
            Some("theme.json must be UTF-8"),
        )
    })?;
    let manifest_value: serde_json::Value =
        serde_json::from_str(&manifest_text).map_err(|error| {
            theme_error(
                "invalid-json",
                Some("theme.json"),
                Some(&format!("JSON parse error: {error}")),
            )
        })?;
    let manifest = parse_theme_manifest(&manifest_value, &available)?;

    let preview_entry = entries
        .iter()
        .find(|entry| !entry.is_dir && entry.name == "preview.png");
    let mut preview_bytes: Option<Vec<u8>> = None;
    if let Some(entry) = preview_entry {
        let data = extract_zip_entry(package, entry)?;
        // 预览图必须是 PNG（列表直接用 <img>/背景图显示）
        let (width, height) = png_dimensions(&data).ok_or_else(|| {
            theme_error(
                "unsupported-file",
                Some("preview.png"),
                Some("preview.png must be a valid PNG image"),
            )
        })?;
        if width > THEME_MAX_IMAGE_EDGE || height > THEME_MAX_IMAGE_EDGE {
            return Err(theme_error(
                "image-too-large",
                Some("preview.png"),
                Some(&format!("{width}x{height} (max {THEME_MAX_IMAGE_EDGE})")),
            ));
        }
        preview_bytes = Some(data);
    }

    let mut asset_files: Vec<(String, Vec<u8>)> = Vec::new();
    for path in &manifest.assets {
        let entry = entries
            .iter()
            .find(|entry| !entry.is_dir && &entry.name == path)
            .ok_or_else(|| {
                theme_error(
                    "asset-missing",
                    Some(path),
                    Some("theme.json references a file that is not inside the pack"),
                )
            })?;
        let data = extract_zip_entry(package, entry)?;
        validate_image_asset(path, &data)?;
        asset_files.push((path.clone(), data));
    }

    std::fs::create_dir_all(staging_dir).map_err(|error| {
        theme_error(
            "unreadable",
            None,
            Some(&format!("could not create theme directory: {error}")),
        )
    })?;
    std::fs::write(staging_dir.join("theme.json"), manifest_text.as_bytes()).map_err(|error| {
        theme_error(
            "unreadable",
            Some("theme.json"),
            Some(&format!("could not write theme.json: {error}")),
        )
    })?;
    if let Some(preview) = &preview_bytes {
        std::fs::write(staging_dir.join("preview.png"), preview).map_err(|error| {
            theme_error(
                "unreadable",
                Some("preview.png"),
                Some(&format!("could not write preview.png: {error}")),
            )
        })?;
    }
    for (path, data) in &asset_files {
        write_theme_file(staging_dir, path, data)?;
    }
    let installed_at_ms = now_ms();
    let meta = serde_json::json!({ "installedAtMs": installed_at_ms });
    let _ = std::fs::write(staging_dir.join("meta.json"), meta.to_string());

    Ok(ThemePackDto {
        id: theme_pack_id(&manifest.name, &manifest.author, &manifest.version),
        name: manifest.name,
        author: manifest.author,
        version: manifest.version,
        description: manifest.description,
        scheme: manifest.scheme,
        vars: manifest.vars,
        assets: manifest.assets,
        capabilities: manifest.capabilities,
        preview_path: if preview_bytes.is_some() {
            staging_dir.join("preview.png").display().to_string()
        } else {
            String::new()
        },
        dir: staging_dir.display().to_string(),
        installed_at_ms,
    })
}

fn collect_theme_files(dir: &Path, prefix: &str, output: &mut Vec<String>, depth: usize) {
    if depth > 4 {
        return;
    }
    let Ok(entries) = std::fs::read_dir(dir) else {
        return;
    };
    for entry in entries.flatten() {
        let name = entry.file_name().to_string_lossy().to_string();
        let relative = if prefix.is_empty() {
            name.clone()
        } else {
            format!("{prefix}/{name}")
        };
        if entry.file_type().map(|kind| kind.is_dir()).unwrap_or(false) {
            collect_theme_files(&entry.path(), &relative, output, depth + 1);
        } else if relative.starts_with("assets/") {
            output.push(relative);
        }
    }
}

fn read_theme_pack_from_dir(dir: &Path) -> Option<ThemePackDto> {
    let manifest_text = std::fs::read_to_string(dir.join("theme.json")).ok()?;
    let value: serde_json::Value = serde_json::from_str(&manifest_text).ok()?;
    let mut available = Vec::new();
    collect_theme_files(dir, "", &mut available, 0);
    let manifest = parse_theme_manifest(&value, &available).ok()?;
    let installed_at_ms = std::fs::read_to_string(dir.join("meta.json"))
        .ok()
        .and_then(|text| serde_json::from_str::<serde_json::Value>(&text).ok())
        .and_then(|value| value.get("installedAtMs")?.as_i64())
        .unwrap_or_else(|| {
            std::fs::metadata(dir)
                .ok()
                .and_then(|meta| meta.modified().ok())
                .and_then(|time| time.duration_since(UNIX_EPOCH).ok())
                .map(|duration| duration.as_millis() as i64)
                .unwrap_or(0)
        });
    let preview_path = dir.join("preview.png");
    Some(ThemePackDto {
        id: dir
            .file_name()
            .map(|name| name.to_string_lossy().to_string())
            .unwrap_or_default(),
        name: manifest.name,
        author: manifest.author,
        version: manifest.version,
        description: manifest.description,
        scheme: manifest.scheme,
        vars: manifest.vars,
        assets: manifest.assets,
        capabilities: manifest.capabilities,
        preview_path: if preview_path.exists() {
            preview_path.display().to_string()
        } else {
            String::new()
        },
        dir: dir.display().to_string(),
        installed_at_ms,
    })
}

fn list_theme_packs_in(root: &Path) -> Vec<ThemePackDto> {
    let Ok(entries) = std::fs::read_dir(root) else {
        return Vec::new();
    };
    let mut packs: Vec<ThemePackDto> = entries
        .flatten()
        .filter(|entry| entry.file_type().map(|kind| kind.is_dir()).unwrap_or(false))
        .filter(|entry| {
            !entry
                .file_name()
                .to_string_lossy()
                .starts_with('.')
        })
        .filter_map(|entry| read_theme_pack_from_dir(&entry.path()))
        .collect();
    packs.sort_by(|left, right| right.installed_at_ms.cmp(&left.installed_at_ms));
    packs
}

/// 导入一个外观包到 `themes_root`（staging → 校验 → rename；失败不留半成品）。
fn import_theme_into(package: &[u8], themes_root: &Path) -> Result<ThemePackDto, ThemeErrorDto> {
    // 先只解析 manifest 拿到 id（解析两遍成本可忽略：包 ≤20MB，theme.json ≤1MB）
    let entries = parse_zip_entries(package)?;
    let manifest_entry = entries
        .iter()
        .find(|entry| !entry.is_dir && entry.name == "theme.json")
        .ok_or_else(|| {
            theme_error(
                "missing-manifest",
                Some("theme.json"),
                Some("theme.json must exist at the archive root"),
            )
        })?;
    let manifest_bytes = extract_zip_entry(package, manifest_entry)?;
    let manifest_text = String::from_utf8(manifest_bytes).map_err(|_| {
        theme_error(
            "invalid-json",
            Some("theme.json"),
            Some("theme.json must be UTF-8"),
        )
    })?;
    let manifest_value: serde_json::Value =
        serde_json::from_str(&manifest_text).map_err(|error| {
            theme_error(
                "invalid-json",
                Some("theme.json"),
                Some(&format!("JSON parse error: {error}")),
            )
        })?;
    let manifest = parse_theme_manifest(&manifest_value, &[])?;
    let id = theme_pack_id(&manifest.name, &manifest.author, &manifest.version);

    std::fs::create_dir_all(themes_root).map_err(|error| {
        theme_error(
            "unreadable",
            None,
            Some(&format!("could not create themes directory: {error}")),
        )
    })?;
    let staging = themes_root.join(format!(".staging-{id}-{}", now_ms()));
    if staging.exists() {
        let _ = std::fs::remove_dir_all(&staging);
    }
    let result = extract_theme_pack(package, &staging);
    let mut pack = match result {
        Ok(pack) => pack,
        Err(error) => {
            let _ = std::fs::remove_dir_all(&staging);
            return Err(error);
        }
    };
    let final_dir = themes_root.join(&id);
    if final_dir.exists() {
        let _ = std::fs::remove_dir_all(&final_dir);
    }
    if let Err(error) = std::fs::rename(&staging, &final_dir) {
        let _ = std::fs::remove_dir_all(&staging);
        return Err(theme_error(
            "unreadable",
            None,
            Some(&format!("could not move imported pack into place: {error}")),
        ));
    }
    pack.id = id;
    pack.dir = final_dir.display().to_string();
    if !pack.preview_path.is_empty() {
        pack.preview_path = final_dir.join("preview.png").display().to_string();
    }
    Ok(pack)
}

// ---------------------------------------------------------------------------
//  Tauri 命令
// ---------------------------------------------------------------------------

#[tauri::command]
async fn list_theme_packs(app: tauri::AppHandle) -> Result<Vec<ThemePackDto>, String> {
    let root = themes_root(&app)?;
    tauri::async_runtime::spawn_blocking(move || list_theme_packs_in(&root))
        .await
        .map_err(|error| format!("读取外观包失败: {error}"))
}

#[tauri::command]
async fn import_theme_pack(app: tauri::AppHandle, path: String) -> Result<ThemeImportOutcomeDto, String> {
    let root = themes_root(&app)?;
    let outcome = tauri::async_runtime::spawn_blocking(move || {
        let bytes = std::fs::read(&path).map_err(|error| {
            theme_error(
                "unreadable",
                None,
                Some(&format!("{path}: {error}")),
            )
        })?;
        import_theme_into(&bytes, &root)
    })
    .await
    .map_err(|error| format!("解压外观包失败: {error}"))?;
    Ok(match outcome {
        Ok(pack) => ThemeImportOutcomeDto {
            ok: true,
            pack: Some(pack),
            error: None,
        },
        Err(error) => ThemeImportOutcomeDto {
            ok: false,
            pack: None,
            error: Some(error),
        },
    })
}

#[tauri::command]
async fn delete_theme_pack(app: tauri::AppHandle, id: String) -> Result<(), String> {
    validate_theme_pack_id(&id)?;
    let root = themes_root(&app)?;
    let target = root.join(&id);
    let root_canonical = root.canonicalize().map_err(|error| format!("读取外观目录失败: {error}"))?;
    let target_canonical = target
        .canonicalize()
        .map_err(|error| format!("外观包不存在: {error}"))?;
    if !target_canonical.starts_with(&root_canonical) {
        return Err("外观包路径越界".to_string());
    }
    std::fs::remove_dir_all(&target_canonical).map_err(|error| format!("删除外观包失败: {error}"))
}

#[tauri::command]
async fn export_theme_pack(
    manifest_json: String,
    preview_source: Option<String>,
) -> Result<Option<String>, String> {
    let value: serde_json::Value = serde_json::from_str(&manifest_json)
        .map_err(|error| format!("theme.json 解析失败: {error}"))?;
    parse_theme_manifest(&value, &[]).map_err(|error| {
        format!(
            "theme.json 校验失败: {} {}",
            error.code,
            error.detail.unwrap_or_default()
        )
    })?;
    let mut files: Vec<(String, Vec<u8>)> = vec![(
        "theme.json".to_string(),
        manifest_json.into_bytes(),
    )];
    if let Some(source) = preview_source.filter(|path| !path.is_empty()) {
        let bytes = std::fs::read(&source).map_err(|error| format!("读取预览图失败: {error}"))?;
        if bytes.len() as u64 > THEME_MAX_PACKAGE_BYTES {
            return Err("预览图过大".to_string());
        }
        if png_dimensions(&bytes).is_none() {
            return Err("预览图必须是 PNG".to_string());
        }
        files.push(("preview.png".to_string(), bytes));
    }
    let package = build_zip(&files);
    let picked = tauri::async_runtime::spawn_blocking(move || {
        rfd::FileDialog::new()
            .set_title("导出外观资源包")
            .add_filter("Dendrite 外观包", &["dendrite-theme"])
            .set_file_name("appearance.dendrite-theme")
            .save_file()
    })
    .await
    .map_err(|error| format!("保存对话框失败: {error}"))?;
    let Some(mut target) = picked else {
        return Ok(None);
    };
    if !target
        .extension()
        .map(|extension| extension.eq_ignore_ascii_case("dendrite-theme"))
        .unwrap_or(false)
    {
        target.set_extension("dendrite-theme");
    }
    std::fs::write(&target, package).map_err(|error| format!("写入外观包失败: {error}"))?;
    Ok(Some(target.display().to_string()))
}

// ===========================================================================
//  系统字体枚举（N5 · 设置 → 外观 → 字体）
//
//  为什么走 `reg query` 而不是引 Windows 绑定 crate：与 get_accent_color 同一
//  取舍——零新增依赖（项目刻意保持最小供应链面），且 reg 在全部 Windows 上都有。
//  输出解码：现代 Windows 的 reg.exe 被重定向到管道时输出 UTF-8；若旧系统混入
//  非 UTF-8 字节，lossy 解码后非法字符会在 parse 阶段被丢弃，前端还有「常见字体
//  检测」兜底——字体枚举失败绝不能阻塞设置页。
//
//  安全边界：只回字体**家族名**（CSS font-family 的输入），不读字体文件、不解析
//  字体二进制、不写磁盘；前端还会再过一遍字符白名单（themes/fonts.ts）。
// ===========================================================================

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SystemFontDto {
    pub family: String,
    pub display_name: String,
    /// "machine"（HKLM 全局安装）| "user"（HKCU 当前用户安装）
    pub source: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SystemFontsDto {
    pub fonts: Vec<SystemFontDto>,
    /// 超过数量上限被截断（前端只展示前 N 个，避免下拉长到不可用）
    pub truncated: bool,
    /// 空列表 / 降级时的原因（前端据此显示"已降级"而不是错误）
    pub detail: String,
}

/// 字体家族数量上限：注册表里可能有几百个（含各家设计字体），下拉只放前 400。
const SYSTEM_FONT_LIMIT: usize = 400;

/// 从注册表字体项的**值名**提取 CSS 家族名。
///
/// 典型值名：
///   `Arial (TrueType)`
///   `Microsoft YaHei & Microsoft YaHei UI (TrueType)`（一个值名注册多个家族）
///   `@Microsoft YaHei (TrueType)`（`@` 前缀 = 竖排变体）
fn font_families_from_registry_name(name: &str) -> Vec<String> {
    let base = match name.find(" (") {
        Some(index) => &name[..index],
        None => name,
    };
    let mut families = Vec::new();
    for part in base.split('&') {
        let family = part.trim().trim_start_matches('@').trim();
        if family.is_empty() || family.chars().count() > 64 {
            continue;
        }
        // 只接受能安全写进 CSS font-family 的字符（与前端 themes/fonts.ts 同口径）
        let safe = family
            .chars()
            .all(|ch| ch.is_alphanumeric() || matches!(ch, ' ' | '.' | '_' | '-'));
        if !safe {
            continue;
        }
        families.push(family.to_string());
    }
    families
}

/// 解析 `reg query <key> /s` 的输出：只认 `REG_SZ` 值行（子键头行跳过）。
fn parse_reg_font_entries(text: &str, source: &str) -> Vec<SystemFontDto> {
    let mut fonts = Vec::new();
    for line in text.lines() {
        let trimmed = line.trim_start();
        if trimmed.is_empty() || trimmed.starts_with("HKEY_") {
            continue;
        }
        let mut parts = trimmed.splitn(3, "    ");
        let Some(name) = parts.next() else {
            continue;
        };
        if parts.next().map(str::trim) != Some("REG_SZ") {
            continue;
        }
        for family in font_families_from_registry_name(name.trim()) {
            fonts.push(SystemFontDto {
                display_name: family.clone(),
                family,
                source: source.to_string(),
            });
        }
    }
    fonts
}

#[cfg(target_os = "windows")]
fn query_registry_fonts(key: &str, source: &str) -> Result<Vec<SystemFontDto>, String> {
    use std::os::windows::process::CommandExt;
    let output = std::process::Command::new("reg")
        .args(["query", key, "/s"])
        // CREATE_NO_WINDOW：设置页打开时不要弹黑框
        .creation_flags(0x0800_0000)
        .output()
        .map_err(|error| format!("无法调用 reg.exe: {error}"))?;
    if !output.status.success() {
        return Err(format!("reg query 失败（{}）", output.status));
    }
    let text = String::from_utf8_lossy(&output.stdout);
    Ok(parse_reg_font_entries(&text, source))
}

fn collect_system_fonts() -> (Vec<SystemFontDto>, String) {
    #[cfg(not(target_os = "windows"))]
    {
        return (Vec::new(), "当前平台不支持系统字体枚举".to_string());
    }
    #[cfg(target_os = "windows")]
    {
        let machine = query_registry_fonts(
            r"HKLM\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Fonts",
            "machine",
        );
        let user = query_registry_fonts(
            r"HKCU\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Fonts",
            "user",
        );
        let mut fonts = Vec::new();
        let mut errors = Vec::new();
        match machine {
            Ok(items) => fonts.extend(items),
            Err(error) => errors.push(error),
        }
        match user {
            Ok(items) => fonts.extend(items),
            Err(error) => errors.push(error),
        }
        (fonts, errors.join("；"))
    }
}

/// 列出系统字体家族（只读、声明式；失败回空列表 + 原因，由前端降级）。
#[tauri::command]
fn list_system_fonts() -> SystemFontsDto {
    let (fonts, detail) = collect_system_fonts();
    // 去重：机器级先于用户级（同一家族以 HKLM 的来源为准）
    let mut seen = std::collections::HashSet::new();
    let mut unique: Vec<SystemFontDto> = Vec::new();
    for font in fonts {
        if seen.insert(font.family.to_lowercase()) {
            unique.push(font);
        }
    }
    unique.sort_by(|left, right| left.family.to_lowercase().cmp(&right.family.to_lowercase()));
    let truncated = unique.len() > SYSTEM_FONT_LIMIT;
    unique.truncate(SYSTEM_FONT_LIMIT);
    SystemFontsDto {
        fonts: unique,
        truncated,
        detail,
    }
}

#[cfg(test)]
mod system_font_tests {
    use super::*;

    #[test]
    fn registry_names_become_css_families() {
        assert_eq!(font_families_from_registry_name("Arial (TrueType)"), vec!["Arial"]);
        assert_eq!(
            font_families_from_registry_name("Microsoft YaHei & Microsoft YaHei UI (TrueType)"),
            vec!["Microsoft YaHei", "Microsoft YaHei UI"]
        );
        assert_eq!(
            font_families_from_registry_name("@SimSun (TrueType)"),
            vec!["SimSun"]
        );
        // 注入字符与括号必须被拒绝（纵深防御：注册表被改也不许进 CSS）
        assert!(font_families_from_registry_name("Bad;name (TrueType)").is_empty());
        assert!(font_families_from_registry_name("url(evil) (TrueType)").is_empty());
        assert!(font_families_from_registry_name("Cascadia Code (TrueType)").contains(&"Cascadia Code".to_string()));
    }

    #[test]
    fn reg_output_parser_keeps_reg_sz_rows_only() {
        let sample = concat!(
            "HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion\\Fonts\r\n",
            "    Arial (TrueType)    REG_SZ    arial.ttf\r\n",
            "    SomeDword    REG_DWORD    0x1\r\n",
            "HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion\\Fonts\\pkg\r\n",
            "    方正舒体 (TrueType)    REG_SZ    FZSTK.TTF\r\n",
        );
        let fonts = parse_reg_font_entries(sample, "machine");
        assert_eq!(fonts.len(), 2);
        assert_eq!(fonts[0].family, "Arial");
        assert_eq!(fonts[1].family, "方正舒体");
        assert_eq!(fonts[0].source, "machine");
    }
}

#[cfg(test)]
mod instance_icon_tests {
    use super::*;
    use prost::Message;
    #[test]
    fn protobuf_icon_round_trip_serializes_as_camel_case() {
        let info = proto::InstanceInfo {
            instance_id: "test-id".to_string(),
            icon_path: "C:/icons/custom.png".to_string(),
            icon_data_url: "data:image/png;base64,test-payload".to_string(),
            default_icon_key: "fabric".to_string(),
            loader: proto::LoaderKind::Fabric as i32,
            ..Default::default()
        };
        let encoded = info.encode_to_vec();
        let decoded = proto::InstanceInfo::decode(encoded.as_slice()).expect("协议应可解码");
        let dto = to_instance_dto(decoded);
        let value = serde_json::to_value(dto).expect("DTO 应可序列化");
        assert_eq!(value["iconPath"], info.icon_path);
        assert_eq!(value["iconDataUrl"], info.icon_data_url);
        assert_eq!(value["defaultIconKey"], "fabric");
        assert_eq!(value["loader"], "fabric");
        assert!(value.get("icon_data_url").is_none());
        assert!(value.get("default_icon_key").is_none());
    }
    #[test]
    fn absent_readonly_icon_fields_remain_empty() {
        let dto = to_instance_dto(proto::InstanceInfo::default());
        assert!(dto.icon_path.is_empty());
        assert!(dto.icon_data_url.is_empty());
        assert!(dto.default_icon_key.is_empty());
        let value = serde_json::to_value(dto).expect("空图标也应可序列化");
        assert_eq!(value["iconDataUrl"], "");
        assert_eq!(value["defaultIconKey"], "");
    }
    #[test]
    fn update_strips_readonly_fields_but_preserves_configured_or_reset_path() {
        for path in ["C:/icons/custom.png", ""] {
            let info = proto::InstanceInfo {
                instance_id: "test-id".to_string(),
                name: "实例".to_string(),
                icon_path: path.to_string(),
                icon_data_url: "data:image/png;base64,readonly".to_string(),
                default_icon_key: "forge".to_string(),
                max_memory_mb: 4096,
                notes: "备注".to_string(),
                extra_jvm_args: vec!["-Dtest=true".to_string()],
                ..Default::default()
            };
            let update = instance_for_update(info.clone());
            let mut expected = info;
            expected.icon_data_url = String::new();
            expected.default_icon_key = String::new();
            assert_eq!(update, expected, "更新只能剥离只读展示字段");
            assert_eq!(update.icon_path, path, "空路径必须原样提交以清除配置");
        }
    }
}

#[cfg(test)]
mod theme_pack_tests {
    use super::*;

    fn temp_dir(label: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "dendrite-theme-test-{label}-{}-{}",
            std::process::id(),
            now_ms()
        ));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).expect("临时目录应可创建");
        dir
    }

    /// 最小合法 PNG 头（24 字节）：签名 + IHDR 长度 + "IHDR" + 宽高。
    fn fake_png(width: u32, height: u32) -> Vec<u8> {
        let mut bytes = vec![0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A];
        bytes.extend_from_slice(&13u32.to_be_bytes());
        bytes.extend_from_slice(b"IHDR");
        bytes.extend_from_slice(&width.to_be_bytes());
        bytes.extend_from_slice(&height.to_be_bytes());
        bytes
    }

    fn valid_manifest() -> String {
        r##"{"schemaVersion":1,"name":"Aurora Glass","author":"tester","version":"1.0.0","description":"demo pack","vars":{"--ds-accent":"#7FD1C7","--ds-mica-blur":"12px"},"assets":[],"capabilities":["background-image"]}"##.to_string()
    }

    fn zip_of(files: &[(&str, Vec<u8>)]) -> Vec<u8> {
        let owned: Vec<(String, Vec<u8>)> = files
            .iter()
            .map(|(name, data)| (name.to_string(), data.clone()))
            .collect();
        build_zip(&owned)
    }

    fn error_code(result: Result<ThemePackDto, ThemeErrorDto>) -> String {
        match result {
            Ok(_) => "ok".to_string(),
            Err(error) => error.code,
        }
    }

    #[test]
    fn zip_roundtrip_preserves_bytes_and_crc() {
        let payload = b"hello dendrite".to_vec();
        let png = fake_png(16, 16);
        let package = zip_of(&[
            ("theme.json", valid_manifest().into_bytes()),
            ("preview.png", png.clone()),
        ]);
        let entries = parse_zip_entries(&package).expect("应可解析 zip");
        assert_eq!(entries.len(), 2);
        let theme_entry = entries
            .iter()
            .find(|entry| entry.name == "theme.json")
            .expect("应包含 theme.json");
        let extracted = extract_zip_entry(&package, theme_entry).expect("应可解压");
        assert_eq!(extracted, valid_manifest().into_bytes());
        let preview_entry = entries
            .iter()
            .find(|entry| entry.name == "preview.png")
            .expect("应包含 preview.png");
        let extracted_preview = extract_zip_entry(&package, preview_entry).expect("应可解压预览图");
        assert_eq!(extracted_preview, png);
        assert_ne!(crc32(&payload), 0);
    }

    #[test]
    fn valid_pack_imports_and_lists() {
        let root = temp_dir("valid");
        let package = zip_of(&[
            ("theme.json", valid_manifest().into_bytes()),
            ("preview.png", fake_png(64, 36)),
        ]);
        let pack = import_theme_into(&package, &root).expect("合法包应导入成功");
        assert!(pack.id.starts_with("aurora-glass-"), "id 应可读且带稳定哈希：{}", pack.id);
        assert_eq!(pack.vars.get("--ds-accent").map(String::as_str), Some("#7FD1C7"));
        assert!(Path::new(&pack.dir).join("theme.json").exists());
        assert!(Path::new(&pack.preview_path).exists(), "预览图应写入最终目录");
        let listed = list_theme_packs_in(&root);
        assert_eq!(listed.len(), 1);
        assert_eq!(listed[0].name, "Aurora Glass");
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_path_traversal_entries() {
        let root = temp_dir("traversal");
        let package = zip_of(&[
            ("theme.json", valid_manifest().into_bytes()),
            ("assets/../evil.js", b"alert(1)".to_vec()),
        ]);
        assert_eq!(error_code(import_theme_into(&package, &root)), "path-traversal");
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_missing_manifest() {
        let root = temp_dir("missing");
        let package = zip_of(&[("preview.png", fake_png(8, 8))]);
        assert_eq!(error_code(import_theme_into(&package, &root)), "missing-manifest");
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_unsupported_schema_version() {
        let root = temp_dir("schema");
        let manifest = valid_manifest().replace(r#""schemaVersion":1"#, r#""schemaVersion":2"#);
        let package = zip_of(&[("theme.json", manifest.into_bytes())]);
        assert_eq!(error_code(import_theme_into(&package, &root)), "unsupported-schema");
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_variables_outside_whitelist() {
        let root = temp_dir("vars");
        let manifest = valid_manifest().replace(
            r#""--ds-mica-blur":"12px""#,
            r#""--ds-bg-image":"url(https://evil.example/x.png)""#,
        );
        let package = zip_of(&[("theme.json", manifest.into_bytes())]);
        assert_eq!(error_code(import_theme_into(&package, &root)), "var-not-allowed");
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_asset_with_disallowed_extension() {
        let root = temp_dir("asset-type");
        let manifest = valid_manifest().replace(r#""assets":[]"#, r#""assets":["assets/payload.exe"]"#);
        let package = zip_of(&[
            ("theme.json", manifest.into_bytes()),
            ("assets/payload.exe", b"MZ".to_vec()),
        ]);
        assert_eq!(error_code(import_theme_into(&package, &root)), "asset-type-not-allowed");
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_oversized_image_assets() {
        let root = temp_dir("image");
        let manifest = valid_manifest().replace(r#""assets":[]"#, r#""assets":["assets/huge.png"]"#);
        let package = zip_of(&[
            ("theme.json", manifest.into_bytes()),
            ("assets/huge.png", fake_png(9000, 512)),
        ]);
        assert_eq!(error_code(import_theme_into(&package, &root)), "image-too-large");
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_crc_mismatch() {
        let root = temp_dir("crc");
        let manifest = valid_manifest();
        let mut package = zip_of(&[("theme.json", manifest.into_bytes())]);
        // 破坏数据区（本地头 30 字节 + 文件名 10 字节之后是数据）
        let data_index = 30 + "theme.json".len() + 3;
        package[data_index] ^= 0xFF;
        assert_eq!(error_code(import_theme_into(&package, &root)), "zip-invalid");
        let _ = std::fs::remove_dir_all(&root);
    }

    #[test]
    fn rejects_encypted_and_zip64_flags() {
        // ZIP64：把 EOCD 的 entry count 改成 0xFFFF
        let mut package = zip_of(&[("theme.json", valid_manifest().into_bytes())]);
        let eocd = find_end_of_central_directory(&package).expect("应有 EOCD");
        package[eocd + 10] = 0xFF;
        package[eocd + 11] = 0xFF;
        assert_eq!(error_code(import_theme_into(&package, &temp_dir("zip64"))), "zip-unsupported");
        // 加密位：改第一个中央目录条目的 flags
        let mut encrypted = zip_of(&[("theme.json", valid_manifest().into_bytes())]);
        let eocd = find_end_of_central_directory(&encrypted).expect("应有 EOCD");
        let cd_offset = read_u32(&encrypted, eocd + 16).expect("cd offset") as usize;
        encrypted[cd_offset + 8] |= 0x01;
        assert_eq!(
            error_code(import_theme_into(&encrypted, &temp_dir("encrypted"))),
            "zip-unsupported"
        );
    }

    #[test]
    fn manifest_validation_matches_frontend_rules() {
        let value: serde_json::Value =
            serde_json::from_str(&valid_manifest()).expect("合法清单应能解析");
        let manifest = parse_theme_manifest(&value, &[]).expect("合法清单应通过");
        assert_eq!(manifest.name, "Aurora Glass");
        assert_eq!(manifest.scheme, "");
        assert_eq!(manifest.vars.len(), 2);

        let bad_scheme: serde_json::Value = serde_json::from_str(
            r#"{"schemaVersion":1,"name":"x","author":"y","version":"1.0.0","vars":{},"scheme":"sepia"}"#,
        )
        .unwrap();
        assert_eq!(
            parse_theme_manifest(&bad_scheme, &[]).err().map(|error| error.code),
            Some("invalid-field".to_string())
        );
    }

    #[test]
    fn theme_pack_id_is_stable_and_path_safe() {
        let first = theme_pack_id("Aurora Glass", "tester", "1.0.0");
        let second = theme_pack_id("Aurora Glass", "tester", "1.0.0");
        assert_eq!(first, second);
        assert!(validate_theme_pack_id(&first).is_ok());
        assert!(validate_theme_pack_id("../evil").is_err());
        assert!(validate_theme_pack_id("UPPER").is_err());
    }
}
