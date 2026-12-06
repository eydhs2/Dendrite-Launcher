import { invoke, Channel } from "@tauri-apps/api/core";
import { cached, invalidate, peek } from "./cache";
import { formatDate, formatNumber, t, type MessageKey } from "./i18n";
import type {
  SystemFontsDto,
  ThemeImportOutcomeDto,
  ThemePackDto,
} from "./themes/types";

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
  // ---- 扫描优先 / 清单叠加（P0-B 新增；旧 Core 不返回时全部缺省） ----
  /** 扫到的/绑定的版本目录名（versions/<versionId>）；等于旧模型里的版本 ID。 */
  versionId?: string;
  /** 磁盘上是否找到该版本。missing = 叠加层引用的版本已被删除，UI 应显示「缺失」并允许移除配置。 */
  availability?: "available" | "missing" | "unknown";
  /** 图标真实来源；version = 没有真图标，应画「版本色块 + 首字母」，不要当成图片。 */
  iconSource?: "userCustom" | "directory" | "loader" | "version" | "unknown";
  /** 版本目录绝对路径（扫描条目的来源目录）。 */
  sourceDir?: string;
  /** 实际使用的清单路径；可能不是 `<versionId>.json`（识别只读，不重命名磁盘文件）。 */
  manifestPath?: string;
  /** 清单是否就是约定名 `<versionId>.json`；false = 回退规则找到的其它 json。 */
  manifestIsConventional?: boolean;
  /** 主 jar 是否存在（manifest 同名 sibling；清单 jar 字段优先）。 */
  hasPrimaryJar?: boolean;
  /** 是否有叠加层配置。false = 纯扫描条目：磁盘上的版本直接可玩，改设置时 Core 自动建叠加层。 */
  hasOverlay?: boolean;
  /** 清单 mainClass（加载器识别不出时的诊断信息）。 */
  mainClass?: string;
  /** 版本目录最近修改时间（epoch 毫秒）。 */
  lastModifiedMs?: number;
  /** 是否为 bin/minecraft.jar 的 Classic 老布局条目。 */
  isClassic?: boolean;
  /** 是否含 OptiFine 组件（作为组件而非主加载器时也 true）。 */
  hasOptifine?: boolean;
}

/** 一条「识别问题」：坏 JSON / 半装版本 / 非法目录 / 缺主 jar 等（扫描只读，不自动修复）。 */
export interface InstanceScanProblem {
  directoryPath: string;
  directoryId: string;
  /** 已定位到某个清单时非空。 */
  manifestPath: string;
  kind:
    | "invalidId"
    | "emptyDirectory"
    | "noManifest"
    | "malformedManifest"
    | "missingPrimaryJar"
    | "missingParent"
    | "parentCycle"
    | "nestedVersion"
    | "ioError"
    | "unknown";
  /** Core 给的中文说明（含文件名，可直接展示）。 */
  message: string;
  /** 技术细节（异常消息，可放「查看原因/复制诊断」）。 */
  detail: string;
  /** true = 该目录不会出现在实例列表；false = 仍可玩，只是有缺陷提示。 */
  blocking: boolean;
}

/** 一次扫描的统计（UI 可显示「已扫描 N 个目录 · 耗时 X ms · 缓存命中 M」）。 */
export interface InstanceScanStats {
  gameDirectory: string;
  scannedDirectories: number;
  cacheHits: number;
  failedDirectories: number;
  elapsedMs: number;
  scannedAtMs: number;
  /** true = 至少一个目录命中增量缓存，说明不是首次全量解析。 */
  incremental: boolean;
  classicInstances: number;
}

/** 识别问题列表（含统计）。 */
export interface InstanceScanIssues {
  problems: InstanceScanProblem[];
  stats?: InstanceScanStats;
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
  /** 实例自己的 Java 路径。空串 = 不修改（历史语义）；要恢复自动选择请传 clearJavaPath。 */
  javaPath?: string;
  /**
   * true = 清空实例自己的 Java，恢复「跟随全局默认 Java / 自动选择」。
   *
   * 为什么不是传空串：空串在历史协议里表示「不修改」，只传空串清不掉已 pin 的实例 Java。
   */
  clearJavaPath?: boolean;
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

// ---------------------------------------------------------------------------
//  版本清单的来源 / 缓存标记
//
//  Core 侧（task-19）给版本清单加了磁盘缓存：命中时 `fetched_from = "cache"`，
//  并带上缓存写入时刻 `cached_at_ms`；网络拉取时给镜像/官方（竞速胜者）。
//  Rust 命令最终返回 `[versions, fetchedFrom, cachedAtMs]`（旧的 2 元组也兼容），
//  这里统一归一化成 `GameVersionList` 供页面消费。
// ---------------------------------------------------------------------------

/** 一个下载源偏好：镜像优先（默认）/ 只用官方（镜像不可用时的恢复手段）。 */
export type DownloadSourcePreference = "mirror" | "official";

const DOWNLOAD_SOURCE_KEY = "dendrite.downloadSource.v1";

/** 读下载源偏好（界面偏好，落 localStorage，不进 Core 配置）。 */
export function readDownloadSourcePreference(): DownloadSourcePreference {
  try {
    return window.localStorage.getItem(DOWNLOAD_SOURCE_KEY) === "official" ? "official" : "mirror";
  } catch {
    return "mirror";
  }
}

export function writeDownloadSourcePreference(value: DownloadSourcePreference): void {
  try {
    window.localStorage.setItem(DOWNLOAD_SOURCE_KEY, value);
  } catch {
    // 存不了就只影响本次会话：这只是"下次请求优先走哪条线路"的提示
  }
}

/** 版本清单（含来源与缓存元数据）。 */
export interface GameVersionList {
  versions: GameVersion[];
  /** "bmclapi" / "mojang" / "cache"（缓存命中）/ 空（老返回形状）。 */
  fetchedFrom: string;
  /** 缓存写入时刻（毫秒）；0 = 未知。 */
  cachedAtMs: number;
  /** 是否来自 Core 的磁盘缓存（fetched_from === "cache"）。 */
  fromCache: boolean;
}

const gameVersionsKey = (includeSnapshots: boolean, limit: number) =>
  `game-versions:${includeSnapshots}:${limit}`;

/**
 * 清单元数据（来源/缓存时刻）单独存：`cache.ts` 的缓存值只放版本数组，
 * 这样能保留它"空数组不缓存"的语义（一次瞬时失败不该让界面 5 分钟都显示 0 个版本）。
 */
const gameVersionsMeta = new Map<string, { fetchedFrom: string; cachedAtMs: number }>();

/** 把 Rust 命令的返回归一化：3 元组 / 旧 2 元组 / 未来可能的对象 DTO 都能吃。 */
function normalizeGameVersionList(raw: unknown): {
  versions: GameVersion[];
  fetchedFrom: string;
  cachedAtMs: number;
} {
  if (Array.isArray(raw) && Array.isArray(raw[0])) {
    return {
      versions: raw[0] as GameVersion[],
      fetchedFrom: String(raw[1] ?? ""),
      cachedAtMs: Number(raw[2] ?? 0),
    };
  }
  if (raw !== null && typeof raw === "object" && Array.isArray((raw as { versions?: unknown }).versions)) {
    const record = raw as Record<string, unknown>;
    return {
      versions: record.versions as GameVersion[],
      fetchedFrom: String(record.fetchedFrom ?? record.fetched_from ?? ""),
      cachedAtMs: Number(record.cachedAtMs ?? record.cached_at_ms ?? 0),
    };
  }
  return { versions: Array.isArray(raw) ? (raw as GameVersion[]) : [], fetchedFrom: "", cachedAtMs: 0 };
}

const isCacheSource = (fetchedFrom: string) => fetchedFrom.toLowerCase() === "cache";

function toGameVersionList(key: string, versions: GameVersion[]): GameVersionList {
  const meta = gameVersionsMeta.get(key) ?? { fetchedFrom: "", cachedAtMs: 0 };
  return { versions, ...meta, fromCache: isCacheSource(meta.fetchedFrom) };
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
 * 游戏版本清单（带来源/缓存元数据）。
 *
 * 两层缓存各管一段：
 *   · Core 磁盘缓存（TTL 6h）：`forceRefresh` 可穿透；
 *   · 前端内存缓存（TTL 5min，见 cache.ts）：页面切换/重新挂载不闪白。
 *
 * `force=true` 用于用户显式刷新（缓存标记旁的刷新按钮 / 失败重试）。
 * `preferOfficial` 是"切换下载源"的提示：默认镜像优先，失败时用户可改走官方。
 */
export const loadGameVersions = async (
  includeSnapshots = false,
  limit = 0,
  options: { force?: boolean } = {},
): Promise<GameVersionList> => {
  const key = gameVersionsKey(includeSnapshots, limit);
  const force = options.force === true;
  const versions = await cached<GameVersion[]>(
    key,
    async () => {
      const raw = await invoke<unknown>("list_game_versions", {
        includeSnapshots,
        limit,
        forceRefresh: force,
        preferOfficial: readDownloadSourcePreference() === "official",
      });
      const normalized = normalizeGameVersionList(raw);
      gameVersionsMeta.set(key, {
        fetchedFrom: normalized.fetchedFrom,
        cachedAtMs: normalized.cachedAtMs,
      });
      return normalized.versions;
    },
    { force },
  );
  return toGameVersionList(key, versions);
};

/** 只读前端内存缓存（同步）：首帧先渲染旧清单，再后台刷新，不闪白。 */
export const peekGameVersions = (
  includeSnapshots = false,
  limit = 0,
): GameVersionList | undefined => {
  const key = gameVersionsKey(includeSnapshots, limit);
  const versions = peek<GameVersion[]>(key);
  return versions ? toGameVersionList(key, versions) : undefined;
};

/**
 * 兼容旧调用形状（`[versions, fetchedFrom]` 二元组）的薄封装。
 *
 * Instances 页等共享调用点仍按旧形状解构，不在本任务改动范围；
 * 新页面请直接用 `loadGameVersions` / `peekGameVersions` 拿缓存元数据。
 */
export const listGameVersions = (includeSnapshots = false, limit = 0, force = false) =>
  loadGameVersions(includeSnapshots, limit, { force }).then(
    (list) => [list.versions, list.fetchedFrom, list.cachedAtMs] as [GameVersion[], string, number],
  );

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
    () =>
      invoke<LoaderVersion[]>("list_loader_versions", {
        minecraftVersion,
        loader,
        forceRefresh: force,
      }),
    { force },
  );

/**
 * 只读加载器版本内存缓存（同步）。
 *
 * 安装页切换 MC 版本时先用它铺首帧：有缓存就立刻显示「N 个版本」，
 * 再让后台请求把结果刷新回来——不出现整列「检测中…」的空窗。
 */
export const peekLoaderVersions = (
  minecraftVersion: string,
  loader: string,
): LoaderVersion[] | undefined => peek<LoaderVersion[]>(`loader-versions:${loader}:${minecraftVersion}`);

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
/** 只读扫描的「识别问题」：坏 JSON / 半装版本 / 非法目录 / 缺主 jar 等。 */
export const listInstanceScanIssues = () =>
  invoke<InstanceScanIssues>("list_instance_scan_issues");
export const getInstance = (instanceId: string) => invoke<Instance>("get_instance", { instanceId });
/**
 * 新建实例（绑定一个已安装的版本）。
 *
 * 「转为独立实例」= 对扫描条目调用本函数并传 `{ isolation: true }`；
 * 不传 `isolation` 时跟随设置里的「新实例默认值」。
 */
export const createInstance = (
  name: string,
  gameVersion: string,
  maxMemoryMb: number,
  options?: { isolation?: boolean; iconPath?: string },
) =>
  invoke<Instance>("create_instance", {
    name,
    gameVersion,
    maxMemoryMb,
    isolation: options?.isolation,
    iconPath: options?.iconPath,
  });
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
  /**
   * 全局默认 Java（java 可执行文件绝对路径）；空串 = 未设置，启动时按目标版本自动选择。
   *
   * 启动优先级：实例的 `javaPath` > 这里的全局默认 > 自动选择。
   */
  javaPath?: string;
  /**
   * true = 清空全局默认 Java，恢复自动选择（优先于 `javaPath`）。
   *
   * 读取接口回显恒为 false；只在提交给 `updateInstanceDefaults` 时有意义。
   */
  clearJavaPath?: boolean;
}

export const getInstanceDefaults = () => invoke<InstanceDefaults>("get_instance_defaults");

/**
 * 覆盖新实例默认值（全量提交）。
 *
 * 越界值由 Core 收敛，返回的是**生效后**的值——界面应当用它刷新自己，
 * 而不是沿用用户输入的 99999 MB。
 *
 * 默认 Java 的两种意图：`javaPath` 非空 = 设为该路径；`clearJavaPath: true` = 恢复自动选择；
 * 两者都不传 = 保持现状（所以只改内存时不必关心 Java）。
 */
export const updateInstanceDefaults = (defaults: InstanceDefaults) =>
  invoke<InstanceDefaults>("update_instance_defaults", { defaults });

/**
 * 设置「全局默认 Java」——设置页 Java 分区的一步切换入口。
 *
 * @param javaPath java 可执行文件绝对路径（通常来自 `getJavaEnv().runtimes[i].path`）；
 *                 传 `null`/空串 = 恢复「自动选择」。
 * @returns 生效后的完整新实例默认值（含 `javaPath`）。
 */
export const setDefaultJava = (javaPath: string | null) =>
  invoke<InstanceDefaults>("set_default_java", { javaPath: javaPath ?? null });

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
//  外观资源包（M5 · *.dendrite-theme）
//
//  安全边界在 Rust：选择文件 → 安全解压到配置目录（路径穿越/大小/图片尺寸/
//  资源类型/CRC 全部在那边校验）→ 前端再跑一遍声明式清单校验（themes/manifest）。
//  这里只做类型与命令封装，不碰 gRPC 协议。
// ---------------------------------------------------------------------------

/** 已导入的外观包（内置 4 个包不在这里，它们零 IO 直接在 themes/builtin.ts）。 */
export const listThemePacks = () => invoke<ThemePackDto[]>("list_theme_packs");

/**
 * 导入 `.dendrite-theme`。
 *
 * 校验失败不是 IPC 错误：返回 `{ ok: false, error: { code, field, detail } }`，
 * 让界面能显示**具体原因**（而不是 "导入失败" 四个字）。
 * 用户取消文件对话框时前端根本不会调用本命令。
 */
export const importThemePack = (path: string) =>
  invoke<ThemeImportOutcomeDto>("import_theme_pack", { path });

export const deleteThemePack = (id: string) => invoke<void>("delete_theme_pack", { id });

/**
 * 导出当前外观：前端把 theme.json 组织好，Rust 负责原生「另存为」+ 写 zip
 * （只打进声明式清单与可选预览图，不写任何可执行内容）。
 * 返回保存路径；用户取消返回 null。
 */
export const exportThemePack = (manifestJson: string, previewSource: string | null) =>
  invoke<string | null>("export_theme_pack", { manifestJson, previewSource });

// ---------------------------------------------------------------------------
//  系统字体（N5 · 设置 → 外观 → 字体）
//
//  Rust 读系统注册表列出字体家族（只读，不加载字体文件）；非 Windows 或读取
//  失败时命令会回空列表 + detail，前端 themes/fonts.ts 自动降级为「常见字体
//  检测」而不是弹错误——字体选择失败绝不能阻塞设置页。
// ---------------------------------------------------------------------------

/** 系统字体家族清单（Windows：HKLM/HKCU 的 Fonts 注册表项）。 */
export const listSystemFonts = () => invoke<SystemFontsDto>("list_system_fonts");

// ---------------------------------------------------------------------------
//  展示辅助
// ---------------------------------------------------------------------------

/**
 * 把 Rust 侧传来的枚举字符串转成当前语言的标签。
 *
 * 映射表存 key 而不是文案：模块级常量在语言切换时不会重新求值，
 * 只有渲染期调用 t() 才能拿到新语言（见 i18n/index.tsx 的说明）。
 */
const SOURCE_LABELS: Record<string, MessageKey> = {
  javahome: "api.sourceJavahome",
  path: "api.sourcePath",
  windowsregistry: "api.sourceWindowsRegistry",
  commondirectory: "api.sourceCommonDirectory",
  launcherbundled: "api.sourceLauncherBundled",
  otherlauncher: "api.sourceOtherLauncher",
  userspecified: "api.sourceUserSpecified",
  unspecified: "api.sourceUnspecified",
};

export const describeSource = (source: string): string => {
  const key = SOURCE_LABELS[source.toLowerCase()];
  return key ? t(key) : source;
};

export const severityLabel = (severity: string): string =>
  ({ Fatal: t("api.fatal"), Error: t("api.error"), Warning: t("api.warning"), Info: t("api.info") }[severity] ?? severity);

export const formatBytes = (bytes: number): string => {
  if (bytes <= 0) return "—";
  const units = ["B", "KB", "MB", "GB", "TB"];
  let value = bytes;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit += 1;
  }
  const fractionDigits = value >= 100 || unit === 0 ? 0 : 1;
  return `${formatNumber(value, {
    minimumFractionDigits: fractionDigits,
    maximumFractionDigits: fractionDigits,
  })} ${units[unit]}`;
};

/** 加载器 id → 展示名；只有需要本地化的项存 key，其余是产品专名（不翻译）。 */
const LOADER_LABELS: Record<string, string | MessageKey> = {
  vanilla: "api.loaderVanilla",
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
  unknown: "api.loaderUnknown",
};

export const loaderLabel = (loader: string): string => {
  const label = LOADER_LABELS[loader];
  if (!label) return loader;
  return label.includes(".") ? t(label as MessageKey) : label;
};

export const formatPlayTime = (ms: number): string => {
  if (ms <= 0) return "—";
  const minutes = Math.floor(ms / 60000);
  if (minutes < 60) return t("api.min", { minutes: minutes });
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return t("api.hMin", { hours: hours, value: minutes % 60 });
  return t("api.dH", { value: Math.floor(hours / 24), value2: hours % 24 });
};

export const formatRelativeTime = (ms: number): string => {
  if (ms <= 0) return t("api.neverPlayed");
  const delta = Date.now() - ms;
  if (delta < 60000) return t("api.justNow");
  if (delta < 3600000) return t("api.minAgo", { value: Math.floor(delta / 60000) });
  if (delta < 86400000) return t("api.hAgo", { value: Math.floor(delta / 3600000) });
  if (delta < 86400000 * 30) return t("api.dAgo", { value: Math.floor(delta / 86400000) });
  return formatDate(ms);
};

export const formatSpeed = (bytesPerSecond: number): string => `${formatBytes(bytesPerSecond)}/s`;

export const formatEta = (seconds: number): string => {
  if (seconds <= 0 || !Number.isFinite(seconds)) return "—";
  if (seconds < 60) return t("api.s", { value: Math.ceil(seconds) });
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return t("api.minS", { minutes: minutes, value: Math.ceil(seconds % 60) });
  return t("api.hMin2", { value: Math.floor(minutes / 60), value2: minutes % 60 });
};
