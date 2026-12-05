import { invoke, Channel } from "@tauri-apps/api/core";
import { cached, invalidate } from "./cache";

// ---------------------------------------------------------------------------
//  与 Rust 命令一一对应的类型（Rust 侧用 camelCase 序列化）
// ---------------------------------------------------------------------------

export interface CoreStatus {
  running: boolean;
  pid: number;
  port: number;
  protocol: string;
  coreVersion: string;
  dataRoot: string;
  configRoot: string;
  gameDirectoryIsDefault: boolean;
  capabilities: string[];
  dataLockAcquired: boolean;
}

export interface JavaRuntime {
  path: string;
  home: string;
  vendor: string;
  versionString: string;
  majorVersion: number;
  arch: string;
  is64Bit: boolean;
  source: string;
  suitabilityScore: number;
  isRecommended: boolean;
  features: string[];
  probeDurationMs: number;
}

export interface JavaEnv {
  runtimes: JavaRuntime[];
  recommendedIndex: number;
  scanDurationMs: number;
  warnings: string[];
  scannedLocations: string[];
}

export interface SystemInfo {
  osName: string;
  osVersion: string;
  osFamily: string;
  cpuLogicalCores: number;
  cpuModel: string;
  totalMemoryBytes: number;
  freeMemoryBytes: number;
  locale: string;
  dataRoot: string;
}

export interface Evidence {
  lineNumber: number;
  excerpt: string;
}

export interface Finding {
  ruleId: string;
  category: string;
  severity: string;
  title: string;
  advice: string;
  confidence: number;
  decisionPath: string[];
  actions: string[];
  relatedMods: string[];
  evidence: Evidence[];
}

export interface CrashAnalysis {
  primaryRuleId: string;
  crashed: boolean;
  analysisComplete: boolean;
  findings: Finding[];
  keywords: string[];
  crashReportExcerpt: string;
  elapsedMs: number;
  engineVersion: string;
}

// ---------------------------------------------------------------------------
//  实例
// ---------------------------------------------------------------------------

export interface Instance {
  instanceId: string;
  name: string;
  gameVersion: string;
  /** "vanilla" / "fabric" / "forge" / "neoforge" / "quilt" / … */
  loader: string;
  loaderVersion: string;
  isolated: boolean;
  minecraftDir: string;
  /** 空 = 自动选择 Java */
  javaPath: string;
  maxMemoryMb: number;
  minMemoryMb: number;
  windowWidth: number;
  windowHeight: number;
  modCount: number;
  isRunning: boolean;
  lastPlayedAtMs: number;
  totalPlayTimeMs: number;
  notes: string;
  extraJvmArgs: string[];
  extraGameArgs: string[];
  createdAtMs: number;
  /** 用户配置路径；空表示自动发现。不要作为列表图片地址。 */
  iconPath: string;
  /** Core经gRPC提供的只读PNG Base64图片，兼容旧Core时可缺省。 */
  iconDataUrl?: string;
  defaultIconKey?: string;
  /** 该实例绑定的版本在当前生效的游戏目录里是否存在；切换目录后旧实例会变 false。 */
  versionInstalled?: boolean;
}

export interface RunState {
  instanceId: string;
  running: boolean;
  pid: number;
  phase: string;
  startedAtMs: number;
  gameVersion: string;
  loader: string;
  accountName: string;
  taskId: string;
}

export interface DeleteResult {
  deleted: boolean;
  reason: string;
}

export interface InstancePatch {
  name?: string;
  isolated?: boolean;
  javaPath?: string;
  maxMemoryMb?: number;
  minMemoryMb?: number;
  windowWidth?: number;
  windowHeight?: number;
  notes?: string;
  extraJvmArgs?: string[];
  extraGameArgs?: string[];
  /** 空串 = 清除自定义图标，回到自动生成的色块。 */
  iconPath?: string;
}

// ---------------------------------------------------------------------------
//  安装
// ---------------------------------------------------------------------------

export interface GameVersion {
  id: string;
  /** "release" | "snapshot" | "old_beta" | "old_alpha" | "lost" */
  kind: string;
  releasedAtMs: number;
  url: string;
  /** 考古分级："pre_classic" / "classic" / "indev" / "infdev" / "alpha" / "beta"；空 = 非考古版本。 */
  era: string;
  /** 考古分级中文名。 */
  eraLabel: string;
  /** true = 元数据与资源已失传：只展示介绍，安装入口禁用。 */
  lost: boolean;
  /** 兼容层说明（失传原因 / 需要的 Java 等）。 */
  notes: string;
  /** 该版本需要的 Java 主版本；0 = 未知。 */
  javaMajor: number;
}

export interface LoaderDescriptor {
  id: string;
  displayName: string;
  category: string;
  officialUrl: string;
  installNotes: string;
  installImplemented: boolean;
  caveats: string[];
}

export interface LoaderVersion {
  version: string;
  isRecommended: boolean;
  isLatest: boolean;
  note: string;
}

/** 安装进度事件（原版 / 加载器 / 模组共用一份信封）。 */
export interface FileTransfer {
  currentFile: string;
  currentFileUrl: string;
  bytesReceived: number;
  bytesTotal: number;
  filesCompleted: number;
  filesTotal: number;
  bytesPerSecond: number;
  etaSeconds: number;
  activeConnections: number;
}

export interface InstallSummary {
  success: boolean;
  instanceId: string;
  installedVersionId: string;
  totalDownloadedBytes: number;
  elapsedMs: number;
  warnings: string[];
}

export interface InstallEvent {
  taskId: string;
  sequence: number;
  timestampMs: number;
  /** "resolving" / "downloading" / "completed" / "failed" / … */
  stage: string;
  stageProgress: number;
  overallProgress: number;
  message: string | null;
  /** "transfer" | "log" | "summary" | "error" | "tick" */
  kind: string;
  transfer: FileTransfer | null;
  logLevel: string | null;
  logText: string | null;
  summary: InstallSummary | null;
  errorCode: string | null;
  errorMessage: string | null;
  retryable: boolean | null;
}

// ---------------------------------------------------------------------------
//  启动
// ---------------------------------------------------------------------------

export interface LaunchEvent {
  taskId: string;
  sequence: number;
  timestampMs: number;
  /** "log" | "state" | "exited" | "crashHint" | "error" */
  kind: string;
  text: string | null;
  level: string | null;
  phase: string | null;
  message: string | null;
  pid: number | null;
  exitCode: number | null;
  crashed: boolean | null;
  primaryRuleId: string | null;
  /** 崩溃报告文件路径（exited / crashHint 帧带） */
  crashReportPath?: string | null;
  /** 最后一份游戏日志路径（exited 帧带） */
  lastLogPath?: string | null;
  /** 随崩溃一起推下来的分析结果（crashHint 帧带，省一次 AnalyzeCrash） */
  analysis?: CrashAnalysis | null;
  /** 游戏侧代码是否真的跑起来过（进过 Mixin / 模组加载阶段） */
  reachedGameplay?: boolean | null;
  /** true = 启动阶段就失败（环境问题，不是崩溃） */
  launchFailed?: boolean | null;
  /** 停住的最远阶段名，例如 "jvmLaunching" */
  failurePhase?: string | null;
}

// ---------------------------------------------------------------------------
//  账号
// ---------------------------------------------------------------------------

export interface Account {
  /** 可选完整皮肤地址；后端未提供时使用本地默认头像，不发起第三方请求。 */
  skinUrl?: string;
  accountId: string;
  username: string;
  uuid: string;
  /** "offline" / "microsoft" / "external" */
  kind: string;
  tokenValid: boolean;
  isActive: boolean;
  serverId: string;
  serverName: string;
}

export interface ExternalServer {
  serverId: string;
  name: string;
  apiRoot: string;
  registerUrl: string;
  reachable: boolean;
  implementation: string;
}

// ---------------------------------------------------------------------------
//  内容生态（Modrinth / CurseForge）
// ---------------------------------------------------------------------------

export interface ModProject {
  projectId: string;
  slug: string;
  title: string;
  description: string;
  iconUrl: string;
  downloadCount: number;
  followerCount: number;
  /** "modrinth" | "curseforge" | "unspecified" */
  source: string;
  latestVersionId: string;
  categories: string[];
  projectUrl: string;
  license: string;
  compatible: boolean;
}

export interface SearchModsResult {
  projects: ModProject[];
  totalHits: number;
  offset: number;
  hasMore: boolean;
  notice: string | null;
}

export interface ModFile {
  fileName: string;
  url: string;
  sizeBytes: number;
  sha1: string;
  isPrimary: boolean;
}

export interface ModDependency {
  projectId: string;
  versionId: string;
  required: boolean;
}

export interface ModVersion {
  versionId: string;
  name: string;
  versionNumber: string;
  gameVersions: string[];
  loaders: string[];
  publishedAtMs: number;
  downloadCount: number;
  files: ModFile[];
  dependencies: ModDependency[];
}

// ---------------------------------------------------------------------------
//  命令封装
// ---------------------------------------------------------------------------

export const bootstrapCore = () => invoke<CoreStatus>("bootstrap_core");
export const shutdownCore = () => invoke<void>("shutdown_core");

export const getJavaEnv = (forMinecraftVersion?: string, forceRescan = false) =>
  invoke<JavaEnv>("get_java_env", {
    forMinecraftVersion: forMinecraftVersion ?? null,
    forceRescan,
  });

export const getSystemInfo = () => invoke<SystemInfo>("get_system_info");

// ---------------------------------------------------------------------------
//  Java 一键安装（Adoptium 官方包）
//
//  目录清单、SHA256、包大小全部来自官方 API；启动器只负责下载 + 校验 + 解压自检。
//  安装位置固定在配置目录 jre/ 下，装完 GetJavaEnv 立刻能看到。
// ---------------------------------------------------------------------------

/** 一个可安装的 Java 候选（一个主版本一条）。 */
export interface JavaCandidate {
  majorVersion: number;
  releaseName: string;
  vendor: string;
  /** "jdk" */
  imageType: string;
  /** "zip" / "tar.gz" */
  archiveType: string;
  os: string;
  arch: string;
  downloadUrl: string;
  sizeBytes: number;
  /** 官方 SHA256；空 = 清单没给，Core 安装时会去官方 .sha256.txt 现取 */
  checksumSha256: string;
  /** 适合哪些 Minecraft 版本（人话） */
  suits: string;
  installed: boolean;
  installedPath: string;
  installedVersion: string;
  /** true = 装在启动器自己的 jre 目录里，允许删除 */
  managed: boolean;
}

export interface JavaCandidates {
  candidates: JavaCandidate[];
  notices: string[];
  fromCache: boolean;
  elapsedMs: number;
}

export const listJavaCandidates = (forceRefresh = false) =>
  invoke<JavaCandidates>("list_java_candidates", { forceRefresh });

export interface JavaInstallEvent {
  taskId: string;
  sequence: number;
  /** "resolving" | "downloading" | "verifying" | "extracting" | "probing" | "completed" | "failed" | "cancelled" */
  stage: string;
  /** 0 ~ 1 */
  progress: number;
  message: string;
  bytesReceived: number;
  bytesTotal: number;
  bytesPerSecond: number;
  installedHome?: string | null;
  installedExecutable?: string | null;
  installedVersion?: string | null;
  errorMessage?: string | null;
}

/**
 * 下载并安装一个 Java 运行时。
 *
 * 传 `majorVersion` 即可（Core 自己去清单里挑最新的官方发布）；只有排障时才显式传
 * `downloadUrl` + `checksumSha256`。
 */
export const installJavaRuntime = (
  majorVersion: number,
  onEvent: (event: JavaInstallEvent) => void,
  options: {
    downloadUrl?: string;
    checksumSha256?: string;
    releaseName?: string;
    sizeBytes?: number;
    taskId?: string;
  } = {},
) => {
  const channel = new Channel<JavaInstallEvent>();
  channel.onmessage = onEvent;
  return invoke<string>("install_java_runtime", {
    majorVersion,
    downloadUrl: options.downloadUrl ?? null,
    checksumSha256: options.checksumSha256 ?? null,
    releaseName: options.releaseName ?? null,
    sizeBytes: options.sizeBytes ?? null,
    taskId: options.taskId ?? null,
    onEvent: channel,
  });
};

/** 删除由启动器安装的 Java（系统装的会被拒绝，理由是面向用户的中文）。 */
export const removeJavaRuntime = (path: string) =>
  invoke<{ removed: boolean; reason: string }>("remove_java_runtime", { path });

/**
 * 在资源管理器里定位文件/目录。
 *
 * 只接受已存在的绝对路径：这条路会被「意外退出」弹窗用来打开崩溃报告与日志，
 * 不该给任意路径一个"被打开"的入口。
 */
export const revealPath = (path: string) => invoke<void>("reveal_path", { path });

export const analyzeCrash = (logText: string, exitCode: number) =>
  invoke<CrashAnalysis>("analyze_crash", { logText, exitCode });

// 安装
/**
 * 游戏版本清单。
 *
 * 带缓存：这份清单几小时内不会变，而「切页面 → 重新拉一次」会让界面明显卡一下。
 * `force=true` 用于用户显式刷新（例如刚装完游戏想看到新的已安装状态）。
 */
export const listGameVersions = (includeSnapshots = false, limit = 0, force = false) =>
  cached(`game-versions:${includeSnapshots}:${limit}`, () =>
    invoke<[GameVersion[], string]>("list_game_versions", { includeSnapshots, limit }), { force });

/** 加载器目录（11 个已收录加载器的能力与限制），同样带缓存。 */
export const listLoaders = (force = false) =>
  cached("loaders", () => invoke<LoaderDescriptor[]>("list_loaders"), { force });

/**
 * 列出某个加载器在指定 MC 版本下的可选版本。
 *
 * 缓存键含 MC 版本与加载器：同一组合重复打开安装对话框时不再发请求；
 * 不同组合互不影响（无版本时会返回空数组，那个结果也缓存，省得反复空等）。
 */
export const listLoaderVersions = (minecraftVersion: string, loader: string, force = false) =>
  cached(
    `loader-versions:${loader}:${minecraftVersion}`,
    () => invoke<LoaderVersion[]>("list_loader_versions", { minecraftVersion, loader }),
    { force },
  );

export const listFabricVersions = (minecraftVersion: string) =>
  invoke<LoaderVersion[]>("list_fabric_versions", { minecraftVersion });

/**
 * 装完东西后让缓存失效：版本清单里的"已安装"、加载器版本都不该再信旧值。
 * 页面在安装结束回调里调用它，然后正常重新拉取即可。
 */
export const invalidateInstallCaches = () => {
  invalidate("game-versions:");
  invalidate("loader-versions:");
};

export const installGame = (
  instanceId: string,
  minecraftVersion: string,
  onEvent: (event: InstallEvent) => void,
  taskId?: string,
) => {
  const channel = new Channel<InstallEvent>();
  channel.onmessage = onEvent;
  return invoke<string>("install_game", {
    instanceId,
    minecraftVersion,
    taskId: taskId ?? null,
    onEvent: channel,
  });
};

export const installLoader = (
  instanceId: string,
  minecraftVersion: string,
  loader: string,
  onEvent: (event: InstallEvent) => void,
  options?: { loaderVersion?: string; javaPath?: string; installGameFirst?: boolean },
) => {
  const channel = new Channel<InstallEvent>();
  channel.onmessage = onEvent;
  return invoke<string>("install_loader", {
    instanceId,
    minecraftVersion,
    loader,
    loaderVersion: options?.loaderVersion ?? null,
    javaPath: options?.javaPath ?? null,
    installGameFirst: options?.installGameFirst ?? true,
    taskId: null,
    onEvent: channel,
  });
};

export const cancelTask = (taskId: string, cleanup = true) =>
  invoke<{ cancelled: boolean; wasRunning: boolean }>("cancel_task", {
    taskId,
    cleanupPartialOutput: cleanup,
  });

// 实例
export const listInstances = () => invoke<Instance[]>("list_instances");
export const getInstance = (instanceId: string) => invoke<Instance>("get_instance", { instanceId });
export const createInstance = (name: string, gameVersion: string, maxMemoryMb: number) =>
  invoke<Instance>("create_instance", { name, gameVersion, maxMemoryMb });
export const updateInstance = (instanceId: string, patch: InstancePatch) =>
  invoke<Instance>("update_instance", { instanceId, ...patch });
export const deleteInstance = (instanceId: string, deleteGameFiles: boolean) =>
  invoke<DeleteResult>("delete_instance", { instanceId, deleteGameFiles });
export const cloneInstance = (
  sourceInstanceId: string,
  newName: string,
  copyMods: boolean,
  copySaves: boolean,
  copyConfig: boolean,
) =>
  invoke<Instance>("clone_instance", {
    sourceInstanceId,
    newName,
    copyMods,
    copySaves,
    copyConfig,
  });

// 启动
export const stopGame = (instanceId: string, force = false) =>
  invoke<number>("stop_game", { instanceId, force });

export const getRunState = (instanceId: string) => invoke<RunState>("get_run_state", { instanceId });
export const listRunningGames = () => invoke<RunState[]>("list_running_games");

export const launchGame = (
  instanceId: string,
  onEvent: (event: LaunchEvent) => void,
  taskId?: string,
) => {
  const channel = new Channel<LaunchEvent>();
  channel.onmessage = onEvent;
  return invoke<string>("launch_game", {
    instanceId,
    taskId: taskId ?? null,
    onEvent: channel,
  });
};

export const attachConsole = (instanceId: string, onEvent: (event: LaunchEvent) => void) => {
  const channel = new Channel<LaunchEvent>();
  channel.onmessage = onEvent;
  return invoke<string>("attach_console", { instanceId, onEvent: channel });
};

// 账号
export const listAccounts = () => invoke<Account[]>("list_accounts");
export const addOfflineAccount = (username: string) =>
  invoke<Account>("add_offline_account", { username });
export const setActiveAccount = (accountId: string) =>
  invoke<void>("set_active_account", { accountId });
export const removeAccount = (accountId: string) => invoke<void>("remove_account", { accountId });
export const refreshAccount = (accountId: string) =>
  invoke<Account>("refresh_account", { accountId });

// ---------------------------------------------------------------------------
//  微软正版登录（标准 OAuth 2.0）
//
//  旧方案（借官方启动器的 client id + 手动粘贴回调地址）已被微软拦截：
//  授权完成后浏览器会停在「你已进入一个通常不会显示的页面 / 绝不要分享此 URL」警告页。
//  现在只走自建 Azure 应用的两种标准流程，**用户不需要复制任何东西**：
//    · loopback：Core 在本机起回调端口，浏览器授权后自动返回；
//    · deviceCode：Core 给一个短码，用户在浏览器输一次，Core 自己轮询结果。
//  令牌始终只在 Core 内，前端拿不到。
// ---------------------------------------------------------------------------

export type MicrosoftLoginFlow = "loopback" | "deviceCode";

/** 登录流的一帧。kind: browser / deviceCode / progress / account / error */
export interface AuthEvent {
  taskId: string;
  sequence: number;
  kind: string;
  url?: string | null;
  redirectUri?: string | null;
  callbackPort?: number | null;
  message?: string | null;
  userCode?: string | null;
  verificationUri?: string | null;
  expiresInSeconds?: number | null;
  intervalSeconds?: number | null;
  /** progress 帧：waiting_callback / exchanging / xbox / minecraft */
  stage?: string | null;
  account?: Account | null;
  errorMessage?: string | null;
}

/**
 * 起一条微软登录流。
 *
 * 返回 task id；进度与结果都从 `onEvent` 进来。调用方应在取消时断开
 * （Core 会关掉本机回调端口）。
 */
export const startMicrosoftLogin = (
  options: { flow?: MicrosoftLoginFlow; clientId?: string; timeoutSeconds?: number } | undefined,
  onEvent: (event: AuthEvent) => void,
) => {
  const channel = new Channel<AuthEvent>();
  channel.onmessage = onEvent;
  return invoke<string>("start_microsoft_login", {
    flow: options?.flow ?? "loopback",
    clientId: options?.clientId ?? null,
    timeoutSeconds: options?.timeoutSeconds ?? 300,
    onEvent: channel,
  });
};

/** 旧方案入口（已停用）：调用会得到一句明确的中文解释，而不是静默失败。 */
export const completeMicrosoftLogin = (redirectUrl: string) =>
  invoke<Account>("complete_microsoft_login", { redirectUrl });

/** 用系统默认浏览器打开 https 链接。 */
export const openExternalUrl = (url: string) => invoke<void>("open_external_url", { url });
export const listExternalServers = () => invoke<ExternalServer[]>("list_external_servers");
export const addExternalServer = (apiRoot: string, name?: string) =>
  invoke<ExternalServer>("add_external_server", { apiRoot, name: name ?? null });
export const removeExternalServer = (serverId: string) =>
  invoke<void>("remove_external_server", { serverId });
export const addExternalAccount = (apiRoot: string, username: string, password: string) =>
  invoke<Account>("add_external_account", { apiRoot, username, password });

// 内容
export const searchMods = (options: {
  query?: string;
  source?: string;
  gameVersion?: string;
  loader?: string;
  projectType?: string;
  sort?: string;
  limit?: number;
  offset?: number;
}) =>
  invoke<SearchModsResult>("search_mods", {
    query: options.query ?? null,
    source: options.source ?? null,
    gameVersion: options.gameVersion ?? null,
    loader: options.loader ?? null,
    projectType: options.projectType ?? null,
    sort: options.sort ?? null,
    limit: options.limit ?? null,
    offset: options.offset ?? null,
  });

export const listModVersions = (
  projectId: string,
  options?: { source?: string; gameVersion?: string; loader?: string; limit?: number },
) =>
  invoke<ModVersion[]>("list_mod_versions", {
    projectId,
    source: options?.source ?? null,
    gameVersion: options?.gameVersion ?? null,
    loader: options?.loader ?? null,
    limit: options?.limit ?? null,
  });

/** 内容目标：装进 mods / resourcepacks / shaderpacks。 */
export type ContentTarget = "mod" | "resourcepack" | "shader";

export const installMod = (
  instanceId: string,
  projectId: string,
  onEvent: (event: InstallEvent) => void,
  options?: {
    source?: string;
    versionId?: string;
    target?: ContentTarget;
    resolveDependencies?: boolean;
  },
) => {
  const channel = new Channel<InstallEvent>();
  channel.onmessage = onEvent;
  return invoke<string>("install_mod", {
    instanceId,
    projectId,
    source: options?.source ?? null,
    versionId: options?.versionId ?? null,
    resolveDependencies: options?.resolveDependencies ?? null,
    target: options?.target ?? "mod",
    taskId: null,
    onEvent: channel,
  });
};

/**
 * 导入本地整合包（`.mrpack`）。
 *
 * 后端会连着做四件事：补齐原版与加载器 → 创建实例 → 按索引下载文件 → 铺开 overrides。
 * 所以这条流可能跑很久，进度里会分阶段给出提示。
 */
export const installModpack = (
  onEvent: (event: InstallEvent) => void,
  options?: {
    /** 本地 .mrpack 路径（与 projectId 二选一，优先本地）。 */
    modpackPath?: string;
    /** 在线整合包：Modrinth 项目 ID。 */
    projectId?: string;
    source?: string;
    versionId?: string;
    instanceName?: string;
    overwrite?: boolean;
  },
) => {
  const channel = new Channel<InstallEvent>();
  channel.onmessage = onEvent;
  return invoke<string>("install_modpack", {
    modpackPath: options?.modpackPath ?? null,
    projectId: options?.projectId ?? null,
    source: options?.source ?? null,
    versionId: options?.versionId ?? null,
    instanceName: options?.instanceName ?? null,
    overwrite: options?.overwrite ?? null,
    taskId: null,
    onEvent: channel,
  });
};

// ---------------------------------------------------------------------------
//  本地模组检查
//
//  只读 mods/ 目录，不联网。用来回答"这个实例为什么起不来"：
//  缺前置 / 同一模组多份 / 跨加载器（Fabric 模组放进 Forge 实例）/ 坏包。
// ---------------------------------------------------------------------------

export interface ScannedMod {
  fileName: string;
  modId: string;
  name: string;
  version: string;
  /** "fabric" / "quilt" / "forge" / "neoforge" / "unknown" */
  loaderFormat: string;
  sizeBytes: number;
  recognised: boolean;
  missingDependencies: string[];
}

export interface ModIssue {
  /** "FATAL" / "WARNING" / "INFO" */
  severity: string;
  kind: string;
  title: string;
  detail: string;
  files: string[];
}

export interface ModScanReport {
  instanceId: string;
  jarCount: number;
  recognisedMods: number;
  elapsedMs: number;
  hasFatal: boolean;
  mods: ScannedMod[];
  issues: ModIssue[];
}

export const scanMods = (instanceId: string) =>
  invoke<ModScanReport>("scan_mods", { instanceId });

/** 导出结果。`fileCount`/`bytes` 是写进 zip 的条目数与总字节。 */
export interface ExportModpackResult {
  path: string;
  fileCount: number;
  bytes: number;
  warnings: string[];
}

/**
 * 把实例导出成 Modrinth `.mrpack`。
 *
 * 目标路径由原生"另存为"对话框决定；用户取消时返回 `null`（不是异常）。
 */
export const exportModpack = (
  instanceId: string,
  packName: string,
  packVersion: string,
  includeSaves: boolean,
) =>
  invoke<ExportModpackResult | null>("export_modpack", {
    instanceId,
    packName,
    packVersion,
    includeSaves,
  });


/** 启动器设置：目录信息 + 出站代理（含生效来源）。 */
export interface LauncherSettings {
  configRoot: string;
  gameDirectory: string;
  gameDirectoryIsDefault: boolean;
  /** 配置文件里存的值；空 = 没配过。 */
  httpProxy: string;
  /** 实际生效的代理端点；空 = 直连。 */
  httpProxyEffective: string;
  /** "system-property" / "env:DENDRITE_HTTP_PROXY" / … / "config" / "none" */
  httpProxySource: string;
  httpProxyExplicitDirect: boolean;
  /** 下载源策略摘要（当前只读，按用途逐条列出实际生效的源/镜像链） */
  downloadSources: string[];
  /** CurseForge 是否已配置官方 Key */
  curseforgeOfficial: boolean;
  /** 下载源明细（原始 host→镜像映射，界面默认折叠） */
  downloadSourceDetails: string[];
  /** 微软登录用的 Azure 应用 client id（配置值，可能为空） */
  microsoftClientId: string;
  /** 是否已有可用 client id（配置或环境变量） */
  microsoftClientConfigured: boolean;
  /** "config" / "env:DENDRITE_MS_CLIENT_ID" / "none" */
  microsoftClientSource: string;
}

export const getLauncherSettings = () => invoke<LauncherSettings>("get_launcher_settings");

/**
 * 改启动器设置。
 *
 * 两个字段一起提交（Core 是整笔校验、整笔落盘）：只改代理就把 client id 传原值，
 * 否则会被当成"清空"。`httpProxy` 传空串表示清除，`none`/`direct` 表示显式直连；
 * `microsoftClientId` 必须是 GUID，形态不对由 Core 拒绝。
 */
export const updateLauncherSettings = (options: {
  httpProxy?: string;
  microsoftClientId?: string;
}) =>
  invoke<LauncherSettings>("update_launcher_settings", {
    httpProxy: options.httpProxy ?? null,
    microsoftClientId: options.microsoftClientId ?? null,
  });

/** 新实例默认值（设置页编辑，创建实例时生效）。 */
export interface InstanceDefaults {
  maxMemoryMb: number;
  /** "isolated" / "shared" */
  isolation: string;
  windowWidth: number;
  windowHeight: number;
  extraJvmArgs: string[];
  extraGameArgs: string[];
}

export const getInstanceDefaults = () => invoke<InstanceDefaults>("get_instance_defaults");

/**
 * 覆盖新实例默认值（全量提交）。
 *
 * 越界值由 Core 收敛，返回的是**生效后**的值——界面应当用它刷新自己，
 * 而不是沿用用户输入的 99999 MB。
 */
export const updateInstanceDefaults = (defaults: InstanceDefaults) =>
  invoke<InstanceDefaults>("update_instance_defaults", { defaults });

/** 一个已知的游戏目录。 */
export interface GameDirectory {
  path: string;
  isActive: boolean;
  isPlatformDefault: boolean;
  exists: boolean;
  versionCount: number;
}

export interface GameDirectoryList {
  directories: GameDirectory[];
  activePath: string;
  /** 切换后需要重启 Core 才生效（Rust 侧切换命令会自动重启，正常不会看到 true）。 */
  restartRequired: boolean;
}

/** 一个被探测到的外部启动器（只读目录结构，不含它的账号数据）。 */
export interface ExternalLauncher {
  /** "hmcl" / "prism" / "official" */
  kind: string;
  root: string;
  exists: boolean;
  gameDirectories: string[];
  instanceCount: number;
  /** 说明我们读了什么、没读什么。 */
  note: string;
}

/** 探测本机其它启动器（HMCL / Prism / 官方）。 */
export const detectExternalLaunchers = () =>
  invoke<ExternalLauncher[]>("detect_external_launchers");

export const listGameDirectories = () => invoke<GameDirectoryList>("list_game_directories");
export const addGameDirectory = (path: string) =>
  invoke<GameDirectoryList>("add_game_directory", { path });
export const removeGameDirectory = (path: string) =>
  invoke<GameDirectoryList>("remove_game_directory", { path });
/**
 * 切换生效的游戏目录。
 *
 * 外壳会改配置 → 重启 Core → 返回新清单，所以这个调用会比其它命令慢 2～3 秒；
 * 有游戏在跑时会被拒绝（重启会中断它）。
 */
export const setActiveGameDirectory = (path: string) =>
  invoke<GameDirectoryList>("set_active_game_directory", { path });

// 系统辅助
export const getAccentColor = () => invoke<string | null>("get_accent_color");

export const pickFile = (title: string, extensions?: string[]) =>
  invoke<string | null>("pick_file", { title, extensions: extensions ?? null });

export const pickFolder = (title: string) => invoke<string | null>("pick_folder", { title });

// ---------------------------------------------------------------------------
//  展示辅助
// ---------------------------------------------------------------------------

/**
 * 把 Rust 侧传来的枚举字符串转成中文标签。
 */
const SOURCE_LABELS: Record<string, string> = {
  javahome: "JAVA_HOME",
  path: "PATH",
  windowsregistry: "Windows 注册表",
  commondirectory: "常见安装目录",
  launcherbundled: "启动器自带",
  otherlauncher: "其它启动器",
  userspecified: "用户指定",
  unspecified: "未知来源",
};

export const describeSource = (source: string): string =>
  SOURCE_LABELS[source.toLowerCase()] ?? source;

export const severityLabel = (severity: string): string =>
  ({ Fatal: "致命", Error: "错误", Warning: "警告", Info: "提示" }[severity] ?? severity);

export const formatBytes = (bytes: number): string => {
  if (bytes <= 0) return "—";
  const units = ["B", "KB", "MB", "GB", "TB"];
  let value = bytes;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit += 1;
  }
  return `${value.toFixed(value >= 100 || unit === 0 ? 0 : 1)} ${units[unit]}`;
};

const LOADER_LABELS: Record<string, string> = {
  vanilla: "原版",
  fabric: "Fabric",
  forge: "Forge",
  neoforge: "NeoForge",
  quilt: "Quilt",
  legacyfabric: "Legacy Fabric",
  liteloader: "LiteLoader",
  optifine: "OptiFine",
  cleanroom: "Cleanroom",
  forbric: "Forbric",
  morrow: "Morrow",
  unknown: "未知",
};

export const loaderLabel = (loader: string): string => LOADER_LABELS[loader] ?? loader;

export const formatPlayTime = (ms: number): string => {
  if (ms <= 0) return "—";
  const minutes = Math.floor(ms / 60000);
  if (minutes < 60) return `${minutes} 分钟`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours} 小时 ${minutes % 60} 分`;
  return `${Math.floor(hours / 24)} 天 ${hours % 24} 小时`;
};

export const formatRelativeTime = (ms: number): string => {
  if (ms <= 0) return "从未游玩";
  const delta = Date.now() - ms;
  if (delta < 60000) return "刚刚";
  if (delta < 3600000) return `${Math.floor(delta / 60000)} 分钟前`;
  if (delta < 86400000) return `${Math.floor(delta / 3600000)} 小时前`;
  if (delta < 86400000 * 30) return `${Math.floor(delta / 86400000)} 天前`;
  return new Date(ms).toLocaleDateString();
};

export const formatSpeed = (bytesPerSecond: number): string => `${formatBytes(bytesPerSecond)}/s`;

export const formatEta = (seconds: number): string => {
  if (seconds <= 0 || !Number.isFinite(seconds)) return "—";
  if (seconds < 60) return `${Math.ceil(seconds)} 秒`;
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes} 分 ${Math.ceil(seconds % 60)} 秒`;
  return `${Math.floor(minutes / 60)} 时 ${minutes % 60} 分`;
};
