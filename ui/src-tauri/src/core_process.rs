//! 拉起并托管 Java Core 子进程。
//!
//! 关键约定与 Core 侧严格对齐：
//! * Core 把**握手行**写在 stdout，格式 `DENDRITE_CORE_READY {json}`；
//! * 所有日志走 stderr，因此解析 stdout 不会被日志污染；
//! * 端口由 Core 用 `0` 让系统分配，真实端口通过握手行回传——所以不存在端口冲突；
//! * 设置 `DENDRITE_PARENT_PID`，Core 侧看门狗会在外壳消失后自杀（第二道保险）；
//! * `kill_on_drop(true)` 是外壳侧的第一道保险：应用退出时子进程随之结束。

use serde::Deserialize;
use std::path::{Path, PathBuf};
use std::process::Stdio;

/// Windows 上创建进程时不要弹出控制台窗口。
///
/// 没有这个标志，`java.exe` 作为**控制台子系统程序**被 GUI 进程拉起时，
/// Windows 会给它新开一个黑窗口——用户看到的就是"启动器一起来就冒出个黑框"。
/// （`CREATE_NO_WINDOW = 0x08000000`）
#[cfg(windows)]
const CREATE_NO_WINDOW: u32 = 0x0800_0000;
use std::time::Duration;
use tokio::io::{AsyncBufReadExt, BufReader};
use tokio::process::{Child, Command};

const HANDSHAKE_PREFIX: &str = "DENDRITE_CORE_READY ";
const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(60);

#[derive(Debug, Deserialize)]
struct Handshake {
    port: u16,
    pid: u32,
    #[serde(default)]
    protocol: String,
    token: String,
}

/// 一个已经完成握手的 Core 进程。
pub struct CoreProcess {
    child: Child,
    pub port: u16,
    pub pid: u32,
    pub protocol: String,
    pub token: String,
}

impl CoreProcess {
    pub fn is_alive(&mut self) -> bool {
        matches!(self.child.try_wait(), Ok(None))
    }

    /// 结束子进程（外壳退出时调用）。
    pub fn terminate(&mut self) {
        let _ = self.child.start_kill();
    }
}

impl Drop for CoreProcess {
    fn drop(&mut self) {
        // 双保险：即使调用方忘了 terminate，drop 时也会杀掉子进程
        let _ = self.child.start_kill();
    }
}

/// 启动 Core 并等待握手。
pub async fn spawn() -> Result<CoreProcess, String> {
    let jar = locate_core_jar()?;
    let java = locate_java();

    let mut command = Command::new(&java);
    command
        // 注意顺序：-D 必须在 -jar 之前才是 JVM 参数；写在 jar 之后会变成 Core 的
        // main(String[]) 参数而被忽略。（JDK 18+ 默认已是 UTF-8，这里仍是显式声明。）
        .arg("-Dfile.encoding=UTF-8")
        .arg("-jar")
        .arg(&jar)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        // 外壳退出 → 子进程随之结束（R2 孤儿进程对策的第一层）
        .kill_on_drop(true)
        .env("DENDRITE_PARENT_PID", std::process::id().to_string())
        .env("DENDRITE_CORE_PORT", "0");

    // 关键：不弹黑窗口。Core 是控制台程序，从 GUI 外壳拉起时会被分配一个新控制台。
    #[cfg(windows)]
    command.creation_flags(CREATE_NO_WINDOW);

    let mut child = command
        .spawn()
        .map_err(|e| format!("无法启动 Java Core（{java}）：{e}"))?;

    let stderr = child.stderr.take();
    if let Some(stderr) = stderr {
        // Core 的日志转发到外壳的 stderr，开发期可直接看到
        tokio::spawn(async move {
            let mut lines = BufReader::new(stderr).lines();
            while let Ok(Some(line)) = lines.next_line().await {
                eprintln!("[core] {line}");
            }
        });
    }

    let stdout = child
        .stdout
        .take()
        .ok_or_else(|| "无法读取 Core 的 stdout".to_string())?;

    let handshake = read_handshake(stdout).await?;

    Ok(CoreProcess {
        child,
        port: handshake.port,
        pid: handshake.pid,
        protocol: handshake.protocol,
        token: handshake.token,
    })
}

async fn read_handshake(stdout: tokio::process::ChildStdout) -> Result<Handshake, String> {
    let mut lines = BufReader::new(stdout).lines();

    let read = async {
        while let Some(line) = lines
            .next_line()
            .await
            .map_err(|e| format!("读取 Core 输出失败: {e}"))?
        {
            if let Some(payload) = line.strip_prefix(HANDSHAKE_PREFIX) {
                return serde_json::from_str::<Handshake>(payload)
                    .map_err(|e| format!("握手行解析失败: {e}（原始内容: {payload}）"));
            }
        }
        Err("Core 在握手前就退出了，请检查 Java 版本与 core jar".to_string())
    };

    match tokio::time::timeout(HANDSHAKE_TIMEOUT, read).await {
        Ok(result) => result,
        Err(_) => Err(format!(
            "等待 Core 握手超时（{}s）",
            HANDSHAKE_TIMEOUT.as_secs()
        )),
    }
}

/// 查找可执行的 Core jar。
///
/// 优先级（**发布期优先**，避免安装版误用开发机上的旧产物）：
/// 1. 环境变量 `DENDRITE_CORE_JAR`（显式覆盖）；
/// 2. 可执行文件同级的打包产物 `core-all.jar` / `resources/core-all.jar`
///    （由 Tauri `bundle.resources` 打进安装包）；
/// 3. 可执行文件同级的 `core/*-all.jar` 或任意 `*-all.jar`（便携版手工摆放）；
/// 4. 仓库开发目录 `core/build/libs/*-all.jar`（`cargo run` 时用）。
fn locate_core_jar() -> Result<PathBuf, String> {
    if let Ok(explicit) = std::env::var("DENDRITE_CORE_JAR") {
        let path = PathBuf::from(&explicit);
        if path.is_file() {
            return Ok(path);
        }
        return Err(format!("DENDRITE_CORE_JAR 指向的文件不存在: {explicit}"));
    }

    let mut candidates: Vec<PathBuf> = Vec::new();

    // 发布期：可执行文件旁（安装包、便携版）
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            // Tauri 把 resources 原样展开到可执行文件同级或 resources/ 子目录
            for name in ["core-all.jar", "resources/core-all.jar"] {
                let candidate = dir.join(name);
                if candidate.is_file() {
                    candidates.push(candidate);
                }
            }
            push_libs(&mut candidates, &dir.join("core"));
            push_libs(&mut candidates, dir);
        }
    }

    // 开发期：从 crate 目录向上找到仓库根，再进 core/build/libs
    let manifest_dir = PathBuf::from(env!("CARGO_MANIFEST_DIR"));
    if let Some(repo_root) = manifest_dir.ancestors().nth(2) {
        push_libs(
            &mut candidates,
            &repo_root.join("core").join("build").join("libs"),
        );
    }

    candidates.into_iter().next().ok_or_else(|| {
        "找不到 Core jar。开发期请先在仓库根执行 `gradlew :core:fatJar`；\
             安装版请确认 core-all.jar 与可执行文件在同一目录；\
             也可以用环境变量 DENDRITE_CORE_JAR 显式指定"
            .to_string()
    })
}

/// 把目录下所有 `*-all.jar` 加入候选，**按修改时间从新到旧**排序。
///
/// 这里刻意不用文件名排序：改项目名/版本号后 `build/libs` 里会同时存在
/// `core-0.1.0-alpha-all.jar` 与 `core-0.3.0-alpha.1-all.jar`，
/// 按名字排序会选中过期产物，导致外壳拉到旧的 Core（曾真实发生）。
fn push_libs(candidates: &mut Vec<PathBuf>, dir: &Path) {
    let Ok(entries) = std::fs::read_dir(dir) else {
        return;
    };
    let mut found: Vec<(std::time::SystemTime, PathBuf)> = entries
        .flatten()
        .map(|e| e.path())
        .filter(|p| {
            p.is_file()
                && p.file_name()
                    .and_then(|n| n.to_str())
                    .map(|n| n.ends_with("-all.jar"))
                    .unwrap_or(false)
        })
        .map(|path| {
            let modified = std::fs::metadata(&path)
                .and_then(|meta| meta.modified())
                .unwrap_or(std::time::UNIX_EPOCH);
            (modified, path)
        })
        .collect();
    // 越新越靠前
    found.sort_by(|a, b| b.0.cmp(&a.0));
    candidates.extend(found.into_iter().map(|(_, path)| path));
}

/// 查找 Java 可执行文件。
///
/// 优先级：可执行文件旁的内置 JRE（`jre/` 或 `runtime/`，便携版可自行放入）→
/// `JAVA_HOME` → `PATH`。
///
/// 内置 JRE 放第一位是有意的：玩家机器上经常有多个 Java，而 Core 要求 **21**；
/// 把 JRE 摆在程序旁边就能保证"带得走、跑得对"，不必赌系统环境。
fn locate_java() -> String {
    let exe_name = if cfg!(windows) { "java.exe" } else { "java" };

    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            for bundle in ["jre", "runtime", "jre-minimal"] {
                let candidate = dir.join(bundle).join("bin").join(exe_name);
                if candidate.is_file() {
                    return candidate.to_string_lossy().into_owned();
                }
            }
        }
    }

    if let Ok(home) = std::env::var("JAVA_HOME") {
        let candidate = PathBuf::from(&home).join("bin").join(exe_name);
        if candidate.is_file() {
            return candidate.to_string_lossy().into_owned();
        }
    }
    exe_name.to_string()
}
