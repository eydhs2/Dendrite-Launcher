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
/// 「新实例默认值」：设置页编辑，创建实例时生效。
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
}
fn to_defaults_dto(defaults: proto::InstanceDefaults) -> InstanceDefaultsDto {
    InstanceDefaultsDto {
        max_memory_mb: defaults.max_memory_mb,
        isolation: defaults.isolation,
        window_width: defaults.window_width,
        window_height: defaults.window_height,
        extra_jvm_args: defaults.extra_jvm_args,
        extra_game_args: defaults.extra_game_args,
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
    let request = proto::InstanceDefaults {
        max_memory_mb: defaults.max_memory_mb,
        isolation: defaults.isolation,
        window_width: defaults.window_width,
        window_height: defaults.window_height,
        extra_jvm_args: defaults.extra_jvm_args,
        extra_game_args: defaults.extra_game_args,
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
) -> Result<Vec<LoaderVersionDto>, String> {
    let client = session(&state).await?;
    let response = client
        .list_loader_versions(
            minecraft_version,
            loader_kind_from_name(&loader),
            include_snapshots.unwrap_or(false),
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
/// 新建实例（绑定一个已安装的版本）。
#[tauri::command]
async fn create_instance(
    state: State<'_, AppState>,
    name: String,
    game_version: String,
    max_memory_mb: i32,
) -> Result<InstanceDto, String> {
    let client = session(&state).await?;
    client
        .create_instance(name, game_version, max_memory_mb)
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
    if let Some(value) = java_path {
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
    let updated = client.update_instance(instance_for_update(info)).await?;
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
#[tauri::command]
async fn list_game_versions(
    state: State<'_, AppState>,
    include_snapshots: Option<bool>,
    limit: Option<i32>,
) -> Result<(Vec<GameVersionDto>, String), String> {
    let client = session(&state).await?;
    let response = client
        .list_game_versions(include_snapshots.unwrap_or(false), limit.unwrap_or(0))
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
    Ok((versions, response.fetched_from))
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
            shutdown_core,
        ])
        .run(tauri::generate_context!())
        .expect("Tauri 应用启动失败");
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
