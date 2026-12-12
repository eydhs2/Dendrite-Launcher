/**
 * 纯浏览器预览垫片（仅在非 Tauri 环境下生效）。
 *
 * 用 vite dev server 直接在浏览器里打开 http://localhost:1420 时，
 * @tauri-apps/api 会因为缺少 window.__TAURI_INTERNALS__ 而在
 * getCurrentWindow() 处直接抛错，导致整页白屏。这里安装一个内存 mock：
 *
 *  - 窗口控制（最小化/最大化/关闭）变成 no-op；
 *  - invoke 对全部命令返回**自洽的演示数据**（实例/账号/版本清单/模组/进度流），
 *    让整套界面在浏览器里完全可走通，便于视觉回归与截图冒烟。
 *
 * 真实 Tauri WebView 里 window.__TAURI_INTERNALS__ 已存在，本模块不做任何事，
 * 不影响真实的 gRPC 通信链路。
 */

import grassIcon from "./assets/instance-icons/grass.png?inline";
import fabricIcon from "./assets/instance-icons/fabric.png?inline";
import forgeIcon from "./assets/instance-icons/forge.png?inline";
import { localizeMock, localizeMockArgs } from "./i18n/mock";

interface TauriInternals {
  metadata: {
    currentWindow: { label: string };
    currentWebview: { label: string };
  };
  invoke: (cmd: string, args?: unknown, options?: unknown) => Promise<unknown>;
  /**
   * @tauri-apps/api 的 Channel 构造时会调用它来注册回调。
   *
   * 缺了它整页会抛 `transformCallback is not a function` —— 之前一直没暴露，
   * 因为浏览器预览从没点过「启动游戏」这条走 Channel 的路径。
   */
  transformCallback?: (callback: (payload: unknown) => void, once?: boolean) => number;
}

// ---------------------------------------------------------------------------
//  演示数据（内存态，与真实 Core 的行为语义保持一致）
// ---------------------------------------------------------------------------

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

const now = Date.now();

interface FakeInstance {
  instanceId: string;
  name: string;
  gameVersion: string;
  loader: string;
  loaderVersion: string;
  isolated: boolean;
  minecraftDir: string;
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
  iconPath?: string;
  iconDataUrl?: string;
  defaultIconKey?: string;
  // -------------------------------------------------------------------------
  //  扫描优先 / 清单叠加（P0-B · task-21 契约；与 InstanceDto 同名可选字段）
  //
  //  浏览器预览里这些字段让实例页能真实演示：图标来源（version = 画色块）、
  //  纯扫描条目（hasOverlay=false，改设置时懒建叠加层）、缺失条目、来源目录诊断。
  // -------------------------------------------------------------------------
  versionId?: string;
  availability?: "available" | "missing";
  iconSource?: "userCustom" | "directory" | "loader" | "version";
  hasOverlay?: boolean;
  sourceDir?: string;
  manifestPath?: string;
  manifestIsConventional?: boolean;
  hasPrimaryJar?: boolean;
  mainClass?: string;
  lastModifiedMs?: number;
  isClassic?: boolean;
  hasOptifine?: boolean;
  /**
   * 预览垫片内部字段：该条目属于哪个游戏目录。
   *
   * 真实 Core 的 ListInstances 只返回「当前生效的游戏目录」里的条目；
   * 浏览器预览要在两个目录之间切换看列表变化，只能由垫片自己过滤。
   */
  gameDirectory?: string;
}

/** 预览里的两个游戏目录（必须与 fakeGameDirectories 的 path 一致）。 */
const ACTIVE_GAME_DIR = "C:\\Users\\预览\\AppData\\Roaming\\.minecraft";
const MODPACK_GAME_DIR = "D:\\Games\\MC-Modpacks";

const fakeInstances: FakeInstance[] = [
  {
    instanceId: "inst-fabric-1201",
    name: "1.20.1 fabric 轻量生存",
    gameVersion: "1.20.1",
    loader: "fabric",
    loaderVersion: "0.16.9",
    isolated: true,
    minecraftDir: "C:\\Users\\demo\\AppData\\Roaming\\.minecraft\\versions\\1.20.1-fabric",
    javaPath: "",
    maxMemoryMb: 4096,
    minMemoryMb: 1024,
    windowWidth: 854,
    windowHeight: 480,
    modCount: 42,
    isRunning: false,
    lastPlayedAtMs: now - 2 * 86400000,
    totalPlayTimeMs: 47 * 3600000,
    notes: "主力生存实例",
    extraJvmArgs: [],
    extraGameArgs: [],
    createdAtMs: now - 120 * 86400000,
    versionId: "1.20.1-fabric",
    availability: "available",
    iconSource: "userCustom",
    hasOverlay: true,
    sourceDir: `${ACTIVE_GAME_DIR}\\versions\\1.20.1-fabric`,
    manifestPath: `${ACTIVE_GAME_DIR}\\versions\\1.20.1-fabric\\1.20.1-fabric.json`,
    manifestIsConventional: true,
    hasPrimaryJar: true,
    mainClass: "net.fabricmc.loader.impl.launch.knot.KnotClient",
    lastModifiedMs: now - 30 * 86400000,
    isClassic: false,
    hasOptifine: false,
    gameDirectory: ACTIVE_GAME_DIR,
  },
  {
    instanceId: "inst-vanilla-1214",
    name: "1.21.4 原版实验",
    gameVersion: "1.21.4",
    loader: "vanilla",
    loaderVersion: "",
    isolated: false,
    minecraftDir: "C:\\Users\\demo\\AppData\\Roaming\\.minecraft\\versions\\1.21.4",
    javaPath: "",
    maxMemoryMb: 4096,
    minMemoryMb: 1024,
    windowWidth: 1280,
    windowHeight: 720,
    modCount: 0,
    isRunning: false,
    lastPlayedAtMs: now - 40 * 3600000,
    totalPlayTimeMs: 6 * 3600000,
    notes: "",
    extraJvmArgs: [],
    extraGameArgs: [],
    createdAtMs: now - 30 * 86400000,
    versionId: "1.21.4",
    availability: "available",
    // 扫描优先：版本目录里没有图标文件、加载器也没有官方图形 → 如实画「版本色块」
    iconSource: "version",
    hasOverlay: false,
    sourceDir: `${ACTIVE_GAME_DIR}\\versions\\1.21.4`,
    manifestPath: `${ACTIVE_GAME_DIR}\\versions\\1.21.4\\1.21.4.json`,
    manifestIsConventional: true,
    hasPrimaryJar: true,
    mainClass: "net.minecraft.client.main.Main",
    lastModifiedMs: now - 90 * 86400000,
    isClassic: false,
    hasOptifine: false,
    gameDirectory: ACTIVE_GAME_DIR,
  },
  {
    instanceId: "inst-vanilla-820",
    name: "1.8.9 Forge 怀旧 PVP",
    gameVersion: "1.8.9",
    loader: "forge",
    loaderVersion: "11.15.1.2318",
    isolated: false,
    minecraftDir: "C:\\Users\\demo\\AppData\\Roaming\\.minecraft\\versions\\1.8.9",
    javaPath: "C:\\Program Files\\Java\\jre1.8\\bin\\javaw.exe",
    maxMemoryMb: 2048,
    minMemoryMb: 512,
    windowWidth: 854,
    windowHeight: 480,
    modCount: 0,
    isRunning: false,
    lastPlayedAtMs: 0,
    totalPlayTimeMs: 31 * 3600000,
    notes: "老版本需要 Java 8",
    extraJvmArgs: [],
    extraGameArgs: [],
    createdAtMs: now - 400 * 86400000,
    versionId: "1.8.9-forge-11.15.1.2318",
    availability: "available",
    iconSource: "loader",
    hasOverlay: true,
    sourceDir: `${ACTIVE_GAME_DIR}\\versions\\1.8.9-forge-11.15.1.2318`,
    // 识别契约：清单回退规则找到的其它 json —— UI 可显示「清单名不规范」诊断
    manifestPath: `${ACTIVE_GAME_DIR}\\versions\\1.8.9-forge-11.15.1.2318\\1.8.9-forge.json`,
    manifestIsConventional: false,
    hasPrimaryJar: true,
    mainClass: "net.minecraftforge.fml.relauncher.ServerLaunchWrapper",
    lastModifiedMs: now - 300 * 86400000,
    isClassic: false,
    hasOptifine: true,
    gameDirectory: ACTIVE_GAME_DIR,
  },
  {
    instanceId: "inst-scan-1122",
    name: "1.12.2 机械时代（扫描）",
    gameVersion: "1.12.2",
    loader: "vanilla",
    loaderVersion: "",
    isolated: false,
    minecraftDir: "C:\\Users\\demo\\AppData\\Roaming\\.minecraft\\versions\\1.12.2",
    javaPath: "",
    maxMemoryMb: 4096,
    minMemoryMb: 1024,
    windowWidth: 854,
    windowHeight: 480,
    modCount: 0,
    isRunning: false,
    lastPlayedAtMs: 0,
    totalPlayTimeMs: 0,
    notes: "",
    extraJvmArgs: [],
    extraGameArgs: [],
    createdAtMs: 0,
    versionId: "1.12.2",
    availability: "available",
    // 纯扫描条目：没有叠加层、没有真图标 → 版本色块；改设置时 Core 会懒建叠加层
    iconSource: "version",
    hasOverlay: false,
    sourceDir: `${ACTIVE_GAME_DIR}\\versions\\1.12.2`,
    manifestPath: `${ACTIVE_GAME_DIR}\\versions\\1.12.2\\1.12.2.json`,
    manifestIsConventional: true,
    hasPrimaryJar: true,
    mainClass: "net.minecraft.launchwrapper.Launch",
    lastModifiedMs: now - 700 * 86400000,
    isClassic: false,
    hasOptifine: false,
    gameDirectory: ACTIVE_GAME_DIR,
  },
  {
    instanceId: "inst-missing-1165",
    name: "1.16.5 老整合包（配置）",
    gameVersion: "1.16.5",
    loader: "forge",
    loaderVersion: "36.2.39",
    isolated: true,
    minecraftDir: "C:\\Users\\demo\\AppData\\Roaming\\.minecraft\\versions\\1.16.5-oldpack",
    javaPath: "",
    maxMemoryMb: 6144,
    minMemoryMb: 1024,
    windowWidth: 1280,
    windowHeight: 720,
    modCount: 0,
    isRunning: false,
    lastPlayedAtMs: 0,
    totalPlayTimeMs: 0,
    notes: "版本目录被删掉了，配置还在",
    extraJvmArgs: [],
    extraGameArgs: [],
    createdAtMs: now - 200 * 86400000,
    versionId: "1.16.5-oldpack",
    // 叠加层引用的版本已被删除 → 列表显示「缺失」并允许移除配置
    availability: "missing",
    iconSource: "version",
    hasOverlay: true,
    sourceDir: `${ACTIVE_GAME_DIR}\\versions\\1.16.5-oldpack`,
    manifestPath: "",
    manifestIsConventional: false,
    hasPrimaryJar: false,
    mainClass: "",
    lastModifiedMs: 0,
    isClassic: false,
    hasOptifine: false,
    gameDirectory: ACTIVE_GAME_DIR,
  },
  {
    instanceId: "inst-atm10-1201",
    name: "ATM10 · All the Mods 10",
    gameVersion: "1.20.1",
    loader: "neoforge",
    loaderVersion: "21.1.80",
    isolated: true,
    minecraftDir: "D:\\Games\\MC-Modpacks\\instances\\ATM10\\.minecraft",
    javaPath: "",
    maxMemoryMb: 8192,
    minMemoryMb: 2048,
    windowWidth: 1280,
    windowHeight: 720,
    modCount: 412,
    isRunning: false,
    lastPlayedAtMs: now - 6 * 3600000,
    totalPlayTimeMs: 12 * 3600000,
    notes: "",
    extraJvmArgs: [],
    extraGameArgs: [],
    createdAtMs: now - 60 * 86400000,
    versionId: "1.20.1-neoforge-21.1.80",
    availability: "available",
    iconSource: "version",
    hasOverlay: true,
    sourceDir: `${MODPACK_GAME_DIR}\\versions\\1.20.1-neoforge-21.1.80`,
    manifestPath: `${MODPACK_GAME_DIR}\\versions\\1.20.1-neoforge-21.1.80\\1.20.1-neoforge-21.1.80.json`,
    manifestIsConventional: true,
    hasPrimaryJar: true,
    mainClass: "cpw.mods.bootstraplauncher.BootstrapLauncher",
    lastModifiedMs: now - 10 * 86400000,
    isClassic: false,
    hasOptifine: false,
    gameDirectory: MODPACK_GAME_DIR,
  },
  {
    instanceId: "inst-create-1201",
    name: "Create 机械生存",
    gameVersion: "1.20.1",
    loader: "forge",
    loaderVersion: "47.2.0",
    isolated: false,
    minecraftDir: "D:\\Games\\MC-Modpacks\\versions\\1.20.1-forge-47.2.0",
    javaPath: "",
    maxMemoryMb: 6144,
    minMemoryMb: 1024,
    windowWidth: 1280,
    windowHeight: 720,
    modCount: 86,
    isRunning: false,
    lastPlayedAtMs: 0,
    totalPlayTimeMs: 3 * 3600000,
    notes: "",
    extraJvmArgs: [],
    extraGameArgs: [],
    createdAtMs: 0,
    versionId: "1.20.1-forge-47.2.0",
    availability: "available",
    iconSource: "version",
    hasOverlay: false,
    sourceDir: `${MODPACK_GAME_DIR}\\versions\\1.20.1-forge-47.2.0`,
    manifestPath: `${MODPACK_GAME_DIR}\\versions\\1.20.1-forge-47.2.0\\1.20.1-forge-47.2.0.json`,
    manifestIsConventional: true,
    hasPrimaryJar: true,
    mainClass: "net.minecraftforge.fml.relauncher.ServerLaunchWrapper",
    lastModifiedMs: now - 45 * 86400000,
    isClassic: false,
    hasOptifine: false,
    gameDirectory: MODPACK_GAME_DIR,
  },
];

// 只用于浏览器演示：同一 PNG Base64 字段形态，真实 Tauri 由 Core gRPC 填充。
// 有真实图标的条目才填 iconDataUrl；iconSource=version 的条目没有真图，
// 实例页必须画「版本色块 + 首字母」（不能拿 grass 冒充真实图标）。
for (const instance of fakeInstances) {
  instance.iconPath = "";
  instance.defaultIconKey = instance.loader === "vanilla" ? "grass" : instance.loader;
  if (instance.iconSource === "userCustom") instance.iconDataUrl = fabricIcon;
  else if (instance.iconSource === "loader") instance.iconDataUrl = forgeIcon;
  else if (instance.iconSource === "directory") instance.iconDataUrl = grassIcon;
}

const fakeAccounts = [
  {
    accountId: "acc-offline-steve",
    username: "Steve",
    uuid: "b50ad3851c9053d93b58c8dd3d4d3ec6",
    kind: "offline",
    tokenValid: true,
    isActive: true,
    serverId: "",
    serverName: "",
  },
  {
    accountId: "acc-ext-littleserver",
    username: "alex@littleserver",
    uuid: "7c1e6f40a2b34d5e8f90a1b2c3d4e5f6",
    kind: "external",
    tokenValid: true,
    isActive: false,
    serverId: "srv-little",
    serverName: "LittleSkin",
  },
];

const fakeServers = [
  {
    serverId: "srv-little",
    name: "LittleSkin",
    apiRoot: "https://littleskin.cn/api/yggdrasil",
    registerUrl: "https://littleskin.cn/auth/register",
    reachable: true,
    implementation: "authlib-injector/yggdrasil",
  },
];

function fakeDownloadSourceDetails(): string[] {
  return [
    "[优先] launchermeta.mojang.com → bmclapi2.bangbang93.com",
    "[优先] piston-meta.mojang.com → bmclapi2.bangbang93.com",
    "[优先] libraries.minecraft.net → bmclapi2.bangbang93.com",
    "[优先] maven.minecraftforge.net → bmclapi2.bangbang93.com",
    "[优先] meta.fabricmc.net → bmclapi2.bangbang93.com",
    "[优先] repo1.maven.org → mirrors.cloud.tencent.com",
    "[回退] api.modrinth.com → mod.mcimirror.top",
  ];
}
/** 多游戏目录演示数据：一个生效、一个备用、一个平台默认。 */
let fakeGameDirectories: {
  path: string;
  isActive: boolean;
  isPlatformDefault: boolean;
  exists: boolean;
  versionCount: number;
}[] = [
  {
    path: ACTIVE_GAME_DIR,
    isActive: true,
    isPlatformDefault: true,
    exists: true,
    versionCount: 4,
  },
  {
    path: MODPACK_GAME_DIR,
    isActive: false,
    isPlatformDefault: false,
    exists: true,
    versionCount: 2,
  },
];

function fakeDirectoryList() {
  const active = fakeGameDirectories.find((dir) => dir.isActive);
  return {
    // versionCount 按当前演示实例数刷新：切目录后侧栏读数与列表一致，不写死旧数字
    directories: fakeGameDirectories.map((dir) => ({
      ...dir,
      versionCount: fakeInstances.filter(
        (instance) =>
          (instance.gameDirectory ?? ACTIVE_GAME_DIR) === dir.path &&
          instance.availability !== "missing",
      ).length,
    })),
    activePath: active?.path ?? "",
    restartRequired: false,
  };
}

/**
 * 识别问题演示数据（ListInstanceScanIssues）。
 *
 * 按游戏目录分开：切到「整合包」目录后问题列表也要跟着变，否则「识别问题」
 * 徽标看起来像个假数字。kind 覆盖阻断/非阻断两类，UI 负责本地化 kind、
 * message 直接展示、detail 放「查看原因」。
 */
function fakeScanIssues(gameDirectory: string) {
  if (gameDirectory === MODPACK_GAME_DIR) {
    return [
      {
        directoryPath: `${MODPACK_GAME_DIR}\\versions\\broken-pack`,
        directoryId: "broken-pack",
        manifestPath: `${MODPACK_GAME_DIR}\\versions\\broken-pack\\broken-pack.json`,
        kind: "malformedManifest",
        message: "版本清单 JSON 无法解析：broken-pack.json（第 7 行缺少逗号）",
        detail: "com.google.gson.stream.MalformedJsonException: Expected ',' at line 7 column 18",
        blocking: true,
      },
      {
        directoryPath: `${MODPACK_GAME_DIR}\\versions\\half-installed`,
        directoryId: "half-installed",
        manifestPath: "",
        kind: "noManifest",
        message: "目录里没有版本清单（缺少 half-installed.json）：下载中断留下的半装目录",
        detail: "expected half-installed.json, found: libraries/ assets/",
        blocking: true,
      },
    ];
  }
  return [
    {
      directoryPath: `${ACTIVE_GAME_DIR}\\versions\\broken-json`,
      directoryId: "broken-json",
      manifestPath: `${ACTIVE_GAME_DIR}\\versions\\broken-json\\broken-json.json`,
      kind: "malformedManifest",
      message: "版本清单 JSON 无法解析：broken-json.json",
      detail: "com.google.gson.stream.MalformedJsonException: Unexpected end of input at line 1 column 42",
      blocking: true,
    },
    {
      directoryPath: `${ACTIVE_GAME_DIR}\\versions\\empty-dir`,
      directoryId: "empty-dir",
      manifestPath: "",
      kind: "emptyDirectory",
      message: "空版本目录：里面没有清单，也没有 bin/minecraft.jar",
      detail: "",
      blocking: true,
    },
    {
      directoryPath: `${ACTIVE_GAME_DIR}\\versions\\not-json`,
      directoryId: "not-json",
      manifestPath: "",
      kind: "noManifest",
      message: "目录里没有版本清单（缺少 not-json.json）",
      detail: "checked: not-json.json, *.json (0 candidates)",
      blocking: true,
    },
    {
      directoryPath: `${ACTIVE_GAME_DIR}\\versions\\missing-jar`,
      directoryId: "missing-jar",
      manifestPath: `${ACTIVE_GAME_DIR}\\versions\\missing-jar\\missing-jar.json`,
      kind: "missingPrimaryJar",
      message: "缺少主 jar：missing-jar.jar（清单同名 sibling 不存在）",
      detail: "resolved primary jar: versions/missing-jar/missing-jar.jar (not found)",
      blocking: false,
    },
    {
      directoryPath: `${ACTIVE_GAME_DIR}\\versions\\broken-chain`,
      directoryId: "broken-chain",
      manifestPath: `${ACTIVE_GAME_DIR}\\versions\\broken-chain\\broken-chain.json`,
      kind: "missingParent",
      message: "inheritsFrom 指向的版本不存在：9.9.9（半装或父版本被删）",
      detail: "inheritsFrom=9.9.9, parent manifest not found",
      blocking: false,
    },
  ];
}

function fakeScanStats(gameDirectory: string) {
  const visible = fakeInstances.filter(
    (instance) =>
      (instance.gameDirectory ?? ACTIVE_GAME_DIR) === gameDirectory &&
      instance.availability !== "missing",
  ).length;
  return {
    gameDirectory,
    scannedDirectories: visible + 5,
    cacheHits: visible + 3,
    failedDirectories: 3,
    elapsedMs: 287,
    scannedAtMs: Date.now(),
    incremental: true,
    classicInstances: 0,
  };
}

/**
 * `?instances=1000`：生成大量扫描条目，用来验证实例列表虚拟化。
 *
 * 生成的是「纯扫描条目」（hasOverlay=false、iconSource=version）：
 * 列 1000 条时每行都画版本色块 + 首字母，正好覆盖最坏渲染路径。
 */
function fakeManyInstances(count: number, gameDirectory: string): FakeInstance[] {
  const loaders = ["vanilla", "fabric", "forge", "neoforge", "quilt"];
  const versions = ["1.21.4", "1.20.1", "1.19.4", "1.18.2", "1.16.5", "1.12.2", "1.8.9"];
  const created = Date.now();
  return Array.from({ length: count }, (_, index) => {
    const loader = loaders[index % loaders.length];
    const version = versions[index % versions.length];
    const versionId = `${version}-${loader}-${index + 1}`;
    return {
      instanceId: `inst-bulk-${index + 1}`,
      name: `${version} ${loader} #${index + 1}`,
      gameVersion: version,
      loader,
      loaderVersion: loader === "vanilla" ? "" : `0.${(index % 20) + 1}.0`,
      isolated: false,
      minecraftDir: `${gameDirectory}\\versions\\${versionId}`,
      javaPath: "",
      maxMemoryMb: 4096,
      minMemoryMb: 1024,
      windowWidth: 854,
      windowHeight: 480,
      modCount: 0,
      isRunning: false,
      lastPlayedAtMs: 0,
      totalPlayTimeMs: 0,
      notes: "",
      extraJvmArgs: [],
      extraGameArgs: [],
      createdAtMs: 0,
      versionId,
      availability: "available" as const,
      iconSource: "version" as const,
      hasOverlay: false,
      sourceDir: `${gameDirectory}\\versions\\${versionId}`,
      manifestPath: `${gameDirectory}\\versions\\${versionId}\\${versionId}.json`,
      manifestIsConventional: true,
      hasPrimaryJar: true,
      mainClass: "net.minecraft.client.main.Main",
      lastModifiedMs: created - index * 3600000,
      isClassic: false,
      hasOptifine: false,
      gameDirectory,
    };
  });
}

/** 设置页代理：演示一个"配置里已有本地代理"的常见形态。 */
let fakeHttpProxy = "http://127.0.0.1:7890";

/**
 * 预览用的 Azure 应用 ID。
 *
 * 给一个已配置的值，是为了让浏览器预览能走通「微软登录」整条交互；
 * 真实构建里默认是空（未配置），界面显示注册指引——那才是用户的初始状态。
 */
let fakeMicrosoftClientId = "00000000-1111-2222-3333-444444444444";

/** 新实例默认值（演示数据）。 */
let fakeInstanceDefaults: {
  maxMemoryMb: number;
  isolation: string;
  windowWidth: number;
  windowHeight: number;
  extraJvmArgs: string[];
  extraGameArgs: string[];
  /** 全局默认 Java（空 = 自动选择）；预览垫片要能让「默认 Java 下拉」真的有反馈。 */
  javaPath: string;
} = {
  maxMemoryMb: 6144,
  isolation: "isolated",
  windowWidth: 1280,
  windowHeight: 720,
  extraJvmArgs: ["-XX:+UseG1GC"],
  extraGameArgs: [],
  javaPath: "",
};

function fakeGameVersions(includeSnapshots: boolean) {
  const releases = [
    "1.21.5", "1.21.4", "1.21.3", "1.21.1", "1.21", "1.20.6", "1.20.4", "1.20.1",
    "1.19.4", "1.19.2", "1.18.2", "1.17.1", "1.16.5", "1.15.2", "1.14.4", "1.13.2",
    "1.12.2", "1.11.2", "1.10.2", "1.9.4", "1.8.9", "1.7.10",
  ].map((id, index) => ({
    id,
    kind: "release",
    releasedAtMs: now - index * 75 * 86400000,
    url: `https://example.com/versions/${id}.json`,
    era: "",
    eraLabel: "",
    lost: false,
    notes: "",
    javaMajor: 0,
  }));
  const legacy = [
    ["b1.7.3", "old_beta", "beta", "Beta", 8, "正式版前夜：村庄、要塞、末影人与创造模式都在这一段定型。"],
    ["a1.2.6", "old_alpha", "alpha", "Alpha", 8, "生存模式成型：下界、生物群系与多人生存都在这一段。"],
    ["inf-20100618", "old_alpha", "infdev", "Infdev（无限世界）", 8, "无限世界试验版：地形生成器重写。"],
    ["c0.30_01c", "old_alpha", "classic", "经典版", 8, "创造模式的前身：无限方块与飞行。"],
    ["rd-132211", "old_alpha", "pre_classic", "先经典版", 8, "RubyDung 时期的最早构建：只有方块与草。"],
  ].map(([id, kind, era, eraLabel, javaMajor, notes], index) => ({
    id: id as string,
    kind: kind as string,
    releasedAtMs: now - (6000 + index * 40) * 86400000,
    url: `https://example.com/versions/${id}.json`,
    era: era as string,
    eraLabel: eraLabel as string,
    lost: false,
    notes: notes as string,
    javaMajor: javaMajor as number,
  }));
  const lost = [
    ["indev-era", "indev", "Indev（试验版）", "官方版本清单里连一个 in-* 条目都没有（0 个已收录构建）。官方 launchwrapper 1.6 里仍留有 IndevVanillaTweaker，说明当年做过兼容准备，但客户端与元数据从未公开，因此无法安装，只能标注为已失传。"],
    ["classic-missing", "classic", "经典版", "官方清单只收录了 4 个 Classic 构建（c0.30_01c ～ c0.0.11a），0.0.2a 一类早期构建与其余补丁都没有官方元数据，已失传。"],
  ].map(([id, era, eraLabel, notes]) => ({
    id: id as string,
    kind: "lost",
    releasedAtMs: 0,
    url: "",
    era: era as string,
    eraLabel: eraLabel as string,
    lost: true,
    notes: notes as string,
    javaMajor: 8,
  }));
  if (!includeSnapshots) return releases;
  const snapshots = ["25w15a", "25w14a", "24w46a", "24w45a"].map((id, index) => ({
    id,
    kind: "snapshot",
    releasedAtMs: now - index * 7 * 86400000,
    url: `https://example.com/versions/${id}.json`,
    era: "",
    eraLabel: "",
    lost: false,
    notes: "",
    javaMajor: 0,
  }));
  return [...snapshots, ...releases, ...legacy, ...lost];
}

const MOD_TITLES = [
  ["Sodium", "现代化的渲染优化模组，大幅提升帧率", "performance", 5820000],
  ["Lithium", "游戏逻辑与物理优化，不改变游戏机制", "performance", 2310000],
  ["Iris Shaders", "在 Fabric 上支持 OptiFine 光影包", "rendering", 1980000],
  ["Fabric API", "Fabric 生态的核心基础库", "library", 8950000],
  ["JEI", "物品与合成表查询", "utility", 6420000],
  ["Create", "机械动力：旋转传动与自动化", "adventure", 4110000],
  ["Xaero's Minimap", "轻量小地图，兼容世界地图", "utility", 3050000],
  ["Mod Menu", "查看已安装模组与配置入口", "utility", 7230000],
  ["Cloth Config", "模组配置界面基础库", "library", 3890000],
  ["Sodium Extra", "Sodium 的额外图形选项", "performance", 1240000],
] as const;

function fakeProjects(source: string, query: string, projectType: string) {
  const typePrefix =
    projectType === "modpack" ? "[整合包] " : projectType === "shader" ? "[光影] " : projectType === "resourcepack" ? "[材质] " : "";
  return MOD_TITLES.filter(([title]) =>
    query ? title.toLowerCase().includes(query.toLowerCase()) || !query : true,
  ).map(([title, description, category, downloads], index) => ({
    projectId: `${source}-proj-${index}-${projectType}`,
    slug: title.toLowerCase().replace(/[^a-z0-9]+/g, "-"),
    title: typePrefix + title,
    description,
    iconUrl: "",
    downloadCount: downloads,
    followerCount: Math.floor(downloads / 40),
    source,
    latestVersionId: `${source}-ver-${index}`,
    categories: [category],
    projectUrl: `https://${source}.example.com/${title.toLowerCase()}`,
    license: "MIT",
    compatible: index % 7 !== 3,
  }));
}

function fakeModVersions(projectId: string, source: string) {
  return [0, 1, 2].map((index) => ({
    versionId: `${projectId}-ver-${index}`,
    name: `${projectId} 版本 ${index}`,
    versionNumber: ["1.20.1-5.2.1", "1.20.1-5.1.0", "1.19.4-5.0.3"][index],
    gameVersions: index === 2 ? ["1.19.4"] : ["1.20.1", "1.20.2"],
    loaders: source === "curseforge" ? ["forge"] : ["fabric", "quilt"],
    publishedAtMs: now - (index + 1) * 45 * 86400000,
    downloadCount: 120000 - index * 30000,
    files: [
      {
        fileName: `${projectId}-${5 - index}.jar`,
        url: `https://cdn.example.com/${projectId}-${5 - index}.jar`,
        sizeBytes: 1200000 - index * 200000,
        sha1: "deadbeefdeadbeefdeadbeefdeadbeefdeadbeef",
        isPrimary: true,
      },
    ],
    dependencies:
      index === 0
        ? [{ projectId: `${source}-proj-3`, versionId: "", required: true }]
        : [],
  }));
}

const PHASE_MESSAGES: Record<string, string> = {
  preparing: "正在准备启动环境",
  jvmLaunching: "正在启动 JVM",
  mixinLoading: "正在加载 Mixin",
  modsLoading: "正在加载模组",
  gameWindowOpened: "游戏窗口已打开",
  inGame: "已进入游戏",
  exiting: "游戏退出中",
};

// ---------------------------------------------------------------------------
//  垫片安装
// ---------------------------------------------------------------------------

if (typeof window !== "undefined" && !("__TAURI_INTERNALS__" in window)) {
  // 预置外观（仅浏览器预览）：?dark=1&bg=noise&dim=0.35&blur=16&seed=%234F52B2
  // 让 headless 截图能覆盖「深色 + 生成背景 + 遮暗/模糊 + 自定义强调色」的组合。
  // M5 起外观存储是 v4（背景类型 / 动效档位 / 密度档位改过形状）。
  {
    const params = new URLSearchParams(window.location.search);
    const preset: Record<string, unknown> = {};
    if (params.get("dark") === "1") preset.scheme = "dark";
    if (params.get("bg")) {
      preset.backgroundType = "builtin";
      preset.builtinBackground = params.get("bg");
    }
    if (params.get("dim")) preset.backgroundDim = Number(params.get("dim"));
    if (params.get("blur")) preset.micaBlur = Number(params.get("blur"));
    if (params.get("perf") === "1") preset.performanceMode = true;
    if (params.get("effect") === "none") preset.brandEffect = "none";
    if (params.get("motion")) preset.motion = params.get("motion");
    if (params.get("seed")) preset.seed = params.get("seed");
    if (params.get("nav") === "compact") preset.navStyle = "compact";
    if (Object.keys(preset).length > 0) {
      localStorage.setItem("dendrite.appearance.v4", JSON.stringify(preset));
    }

    /*
     * N1 侧栏账户联调：
     *   ?accounts=none  清空演示账户 → 未登录态（默认皮肤 +「未登录 / 点击添加账户」）
     *   ?accountMenu=1  首帧后自动在账户卡上打开右键切换弹层（截图用；真实交互由
     *                   App.tsx 的 onContextMenu 触发，这里只是替用户按右键）
     */
    if (params.get("accounts") === "none") fakeAccounts.length = 0;
    if (params.get("accountMenu") === "1") {
      let attempts = 0;
      const openAccountMenu = () => {
        attempts += 1;
        const card = document.querySelector<HTMLElement>(".nav-rail .nav-account");
        if (card) {
          const rect = card.getBoundingClientRect();
          card.dispatchEvent(
            new MouseEvent("contextmenu", {
              bubbles: true,
              cancelable: true,
              button: 2,
              clientX: Math.round(rect.left + rect.width / 2),
              clientY: Math.round(rect.bottom - 12),
            }),
          );
          return;
        }
        // React 首屏还没挂载完就再等一拍（最多 4s，避免截图脚本一直等）
        if (attempts < 40) window.setTimeout(openAccountMenu, 100);
      };
      window.setTimeout(openAccountMenu, 300);
    }
    /*
     * N2/N3/N4 截图联调（等价用户手动操作，真实交互仍由页面自己处理）：
     *   ?scanDrawer=1  打开「识别问题」抽屉
     *   ?instMenu=1    在第一条实例行上派发右键（行内上下文菜单）
     *   ?launchMenu=1  在主页大启动按钮上派发右键（启动/快速启动菜单）
     *   ?homeSwitch=1  打开主页「当前实例」切换弹层
     */
    const dispatchOn = (selector: string, eventName: "click" | "contextmenu", delay = 320) => {
      let attempts = 0;
      const run = () => {
        attempts += 1;
        const target = document.querySelector<HTMLElement>(selector);
        if (target) {
          const rect = target.getBoundingClientRect();
          target.dispatchEvent(
            new MouseEvent(eventName, {
              bubbles: true,
              cancelable: true,
              button: eventName === "contextmenu" ? 2 : 0,
              clientX: Math.round(rect.left + rect.width / 2),
              clientY: Math.round(rect.top + rect.height / 2),
            }),
          );
          return;
        }
        if (attempts < 40) window.setTimeout(run, 100);
      };
      window.setTimeout(run, delay);
    };
    if (params.get("scanDrawer") === "1") dispatchOn("[data-scan-issues-button]", "click");
    if (params.get("instMenu") === "1") dispatchOn(".instance-card", "contextmenu");
    if (params.get("launchMenu") === "1") dispatchOn(".launch-btn", "contextmenu");
    if (params.get("homeSwitch") === "1") dispatchOn(".home-switch-trigger", "click");
    /*
     * 截图/预览用：?onboarding=done 视为「已完成首次引导」。
     *
     * 否则每次全新 profile 打开都会被引导层挡住，截不到设置页 / 下载页。
     * 只写浏览器预览的 localStorage；条款版本与 `pages/Terms.tsx` 的
     * TERMS_VERSION 保持一致（改了条款版本时这里也要同步，否则截图会带回引导层）。
     */
    if (params.get("onboarding") === "done") {
      try {
        localStorage.setItem("dendrite.terms.accepted", "2026-11-01@preview");
        localStorage.setItem(
          "dendrite.onboarding.v1",
          JSON.stringify({
            schema: 1,
            termsVersion: "2026-11-01",
            completedAt: new Date().toISOString(),
            selfCheck: "done",
          }),
        );
      } catch {
        // 隐私模式写不进去：截图会带引导层，不影响真实环境
      }
    }
  }

  let taskCounter = 0;
  // Channel 注册回调的自增 id（浏览器预览里不会真的回传，只需要一个稳定数字）
  let callbackIdCounter = 0;

  /** 模拟一条安装进度流：解析 → 下载若干文件 → 完成。 */
  async function emitInstallProgress(args: Record<string, unknown>, label: string) {
    const deliver = (event: unknown) => {
      const onEvent = args.onEvent as { onmessage?: (event: unknown) => void } | undefined;
      onEvent?.onmessage?.(event);
    };
    const taskId = `fake-task-${(taskCounter += 1)}`;
    let sequence = 0;
    const base = () => ({
      taskId,
      sequence: (sequence += 1),
      timestampMs: Date.now(),
      kind: "tick",
      message: null,
      transfer: null,
      logLevel: null,
      logText: null,
      summary: null,
      errorCode: null,
      errorMessage: null,
      retryable: null,
    });

    deliver({ ...base(), stage: "resolving", overallProgress: 0.04, message: `正在解析 ${label}…` });
    await sleep(420);
    const filesTotal = 6;
    for (let index = 1; index <= filesTotal; index += 1) {
      deliver({
        ...base(),
        stage: "downloading",
        overallProgress: 0.05 + 0.9 * (index / filesTotal),
        kind: "transfer",
        transfer: {
          currentFile: `assets/file-${index}.jar`,
          currentFileUrl: `https://example.com/file-${index}.jar`,
          bytesReceived: index * 340000,
          bytesTotal: filesTotal * 340000,
          filesCompleted: index,
          filesTotal,
          bytesPerSecond: 2400000,
          etaSeconds: (filesTotal - index) * 2,
          activeConnections: 8,
        },
      });
      await sleep(340);
    }
    deliver({ ...base(), stage: "completed", overallProgress: 1, message: "安装完成" });
    deliver({
      ...base(),
      stage: "completed",
      kind: "summary",
      summary: {
        success: true,
        instanceId: String(args.instanceId ?? ""),
        installedVersionId: label,
        totalDownloadedBytes: filesTotal * 340000,
        elapsedMs: 2600,
        warnings: [],
      },
    });
    return taskId;
  }

  const internals: TauriInternals = {
    metadata: {
      currentWindow: { label: "main" },
      currentWebview: { label: "main" },
    },
    transformCallback: (_callback: (payload: unknown) => void) => {
      callbackIdCounter += 1;
      return callbackIdCounter;
    },
    invoke: async (rawCmd: string, rawArgs?: unknown) => {
      const args = (rawArgs ?? {}) as Record<string, unknown>;
      void sleep(90); // 模拟 IPC 延迟

      switch (rawCmd) {
        case "bootstrap_core":
          return {
            running: true,
            pid: 4242,
            port: 52341,
            protocol: "browser-preview",
            coreVersion: "0.4.0-preview",
            dataRoot: "C:\\Users\\demo\\AppData\\Roaming\\.minecraft",
            configRoot: "C:\\Users\\demo\\AppData\\Roaming\\DendriteLauncher",
            gameDirectoryIsDefault: true,
            capabilities: ["fabric-install", "modrinth", "curseforge-mirror-only"],
            dataLockAcquired: true,
          };
        case "get_system_info":
          return {
            osName: "Windows 11 专业版",
            osVersion: "10.0.26100",
            osFamily: "windows",
            cpuLogicalCores: 16,
            cpuModel: "AMD Ryzen 7 7800X3D 8-Core Processor",
            totalMemoryBytes: 34359738368,
            freeMemoryBytes: 19327352832,
            locale: "zh-CN",
            dataRoot: "C:\\Users\\demo\\AppData\\Roaming\\.minecraft",
          };
        case "get_java_env":
          return {
            runtimes: [
              {
                path: "C:\\Program Files\\Java\\jdk-21\\bin\\java.exe",
                home: "C:\\Program Files\\Java\\jdk-21",
                vendor: "Oracle Corporation",
                versionString: "21.0.5",
                majorVersion: 21,
                arch: "x64",
                is64Bit: true,
                source: "commondirectory",
                suitabilityScore: 96,
                isRecommended: true,
                features: ["LTS"],
                probeDurationMs: 320,
              },
              {
                path: "C:\\Program Files\\Java\\jdk-17\\bin\\java.exe",
                home: "C:\\Program Files\\Java\\jdk-17",
                vendor: "Eclipse Adoptium",
                versionString: "17.0.13",
                majorVersion: 17,
                arch: "x64",
                is64Bit: true,
                source: "windowsregistry",
                suitabilityScore: 88,
                isRecommended: false,
                features: ["LTS"],
                probeDurationMs: 290,
              },
              {
                path: "C:\\Program Files (x86)\\Java\\jre1.8.0_202\\bin\\javaw.exe",
                home: "C:\\Program Files (x86)\\Java\\jre1.8.0_202",
                vendor: "Oracle Corporation",
                versionString: "1.8.0_202",
                majorVersion: 8,
                arch: "x86",
                is64Bit: false,
                source: "windowsregistry",
                suitabilityScore: 41,
                isRecommended: false,
                features: [],
                probeDurationMs: 410,
              },
              {
                // 启动器自己装的那个：设置 → Java 里应当能删（managed 判定看 source）
                path: "C:\\Users\\demo\\AppData\\Roaming\\DendriteLauncher\\jre\\jdk-21.0.13+9\\bin\\java.exe",
                home: "C:\\Users\\demo\\AppData\\Roaming\\DendriteLauncher\\jre\\jdk-21.0.13+9",
                vendor: "Eclipse Temurin",
                versionString: "21.0.13+9-LTS",
                majorVersion: 21,
                arch: "x64",
                is64Bit: true,
                source: "launcherbundled",
                suitabilityScore: 92,
                isRecommended: false,
                features: ["LTS"],
                probeDurationMs: 180,
              },
            ],
            recommendedIndex: 0,
            scanDurationMs: 1420,
            warnings: [],
            scannedLocations: ["JAVA_HOME", "PATH", "Windows 注册表", "常见安装目录"],
          };
        case "analyze_crash":
          await sleep(600);
          return {
            primaryRuleId: "java/unsupported-class-version",
            crashed: true,
            analysisComplete: true,
            findings: [
              {
                ruleId: "java/unsupported-class-version",
                category: "javaVersion",
                severity: "Fatal",
                title: "Java 版本过低：class 文件版本不受支持",
                advice:
                  "游戏或模组需要更高版本的 Java。1.20.5+ 需要 Java 21，1.18~1.20.4 需要 Java 17，1.17 需要 Java 16/17。请在 Java 管理中选择匹配的运行时，或在实例设置里指定。",
                confidence: 0.93,
                decisionPath: ["root", "分类: Java 版本", "规则: class 文件版本比对"],
                actions: ["打开 Java 管理", "更换实例 Java"],
                relatedMods: [],
                evidence: [
                  {
                    lineNumber: 1,
                    excerpt:
                      "UnsupportedClassVersionError: … class file version 61.0, this version … up to 52.0",
                  },
                ],
              },
            ],
            keywords: ["UnsupportedClassVersionError", "class file version"],
            crashReportExcerpt: "",
            elapsedMs: 42,
            engineVersion: "crash-tree-v1",
          };
        /*
         * 版本清单的「慢 / 失败 / 缓存命中」演示开关（供 ui-check 与截图复现真实网络形态）：
         *   ?versionsSlow=12000  —— 12 秒后才返回（验证 >1.2s / >8s 的分级加载提示）
         *   ?versionsFail=1      —— 请求失败（验证错误态的三个动作；切到官方源可恢复）
         *   ?versionsCache=1     —— 首次返回磁盘缓存（fetched_from="cache" + cached_at_ms）
         *
         * 与真实 Core 的契约一致：返回 [versions, fetchedFrom, cachedAtMs]，
         * forceRefresh=true 时穿透磁盘缓存；preferOfficial=true 时不再走镜像。
         */
        case "list_game_versions": {
          const params = new URLSearchParams(window.location.search);
          const slowMs = Number(params.get("versionsSlow") ?? 0);
          const failMode = params.get("versionsFail") === "1";
          const cacheMode = params.get("versionsCache") === "1";
          const preferOfficial = Boolean(args.preferOfficial ?? args.prefer_official);
          const forceRefresh = Boolean(args.forceRefresh ?? args.force_refresh);
          if (slowMs > 0) await sleep(slowMs);
          if (failMode && !preferOfficial) {
            throw new Error(
              "版本清单服务器无响应：镜像连接超时，官方源也被拒绝（浏览器预览模拟失败）",
            );
          }
          const versions = fakeGameVersions(Boolean(args.includeSnapshots));
          if (cacheMode && !forceRefresh) {
            return [versions, "cache", Date.now() - 3 * 60 * 1000];
          }
          return [versions, preferOfficial ? "mojang" : "bmclapi", Date.now()];
        }
        case "list_loaders":
          return [
            {
              id: "fabric",
              displayName: "Fabric Loader",
              category: "metaApi",
              officialUrl: "https://fabricmc.net/",
              installNotes: "自动安装：从 Fabric 元数据接口获取版本并合成版本 JSON。",
              installImplemented: true,
              caveats: [],
            },
            {
              id: "forge",
              displayName: "Forge",
              category: "externalInstaller",
              officialUrl: "https://files.minecraftforge.net/",
              installNotes: "暂不支持自动安装：1.13+ 需要运行官方 installer 处理器。",
              installImplemented: false,
              caveats: ["工程深水区：需要运行官方安装器"],
            },
            {
              id: "quilt",
              displayName: "Quilt",
              category: "metaApi",
              officialUrl: "https://quiltmc.org/",
              installNotes: "目录已登记，自动安装即将支持。",
              installImplemented: false,
              caveats: ["即将支持"],
            },
          ];
        case "list_fabric_versions":
          return ["0.16.9", "0.16.5", "0.15.11", "0.14.24"].map((version, index) => ({
            version,
            isRecommended: index === 0,
            isLatest: index === 0,
            note: index === 0 ? "稳定版" : "",
          }));
        /*
         * 加载器版本探测（安装页 / 新建实例对话框）。
         *
         * 这是 Phase 2 重写后在预览垫片里缺失的命令：LoaderPicker 用
         * "探测失败：命令 list_loader_versions 不可用" 渲染加载器行，
         * 让截图与自检看到的是假错误。真实 Core 走 Fabric 元数据接口，
         * 这里给同一形状的自洽数据（与 list_loaders 里 installImplemented 的加载器一致）。
         */
        case "list_loader_versions": {
          // ?loadersEmpty=1：模拟「该加载器没有此 MC 版本的发布」（空列表文案与禁用态）
          if (new URLSearchParams(window.location.search).get("loadersEmpty") === "1") {
            return [];
          }
          const loaderId = String(args.loader ?? "");
          if (loaderId !== "fabric") return [];
          return ["0.16.9", "0.16.5", "0.15.11", "0.14.24"].map((version, index) => ({
            version,
            isRecommended: index === 0,
            isLatest: index === 0,
            note: index === 0 ? "稳定版" : "",
          }));
        }
        case "list_instances": {
          const params = new URLSearchParams(window.location.search);
          const activeDir = fakeGameDirectories.find((dir) => dir.isActive)?.path ?? ACTIVE_GAME_DIR;
          // 真实 Core 只返回「当前生效的游戏目录」里的条目；预览垫片同样过滤
          const list = fakeInstances.filter(
            (instance) => (instance.gameDirectory ?? ACTIVE_GAME_DIR) === activeDir,
          );
          // ?instances=0 → 空态；?instances=1000 → 虚拟化压测（含基础条目）
          const requested = params.get("instances");
          if (requested === "0") return [];
          const bulk = Number(requested ?? "");
          const base = list.map(({ gameDirectory: _dir, ...instance }) => ({ ...instance }));
          if (!Number.isFinite(bulk) || bulk <= 0) return base;
          return [...base, ...fakeManyInstances(bulk, activeDir)];
        }
        case "get_instance": {
          const instance = fakeInstances.find((item) => item.instanceId === args.instanceId);
          if (!instance) throw new Error("实例不存在（浏览器演示数据）");
          return { ...instance };
        }
        case "list_instance_scan_issues": {
          const activeDir = fakeGameDirectories.find((dir) => dir.isActive)?.path ?? ACTIVE_GAME_DIR;
          return {
            problems: fakeScanIssues(activeDir),
            stats: fakeScanStats(activeDir),
          };
        }
        case "update_instance": {
          const instance = fakeInstances.find((item) => item.instanceId === args.instanceId);
          if (!instance) throw new Error("实例不存在（浏览器演示数据）");
          if (args.name) instance.name = String(args.name);
          if (typeof args.isolated === "boolean") instance.isolated = args.isolated;
          // clearJavaPath 优先于 javaPath（与 Core 的显式清空语义一致）
          if (args.clearJavaPath === true) instance.javaPath = "";
          else if (typeof args.javaPath === "string") instance.javaPath = args.javaPath;
          if (typeof args.maxMemoryMb === "number") instance.maxMemoryMb = args.maxMemoryMb;
          if (typeof args.minMemoryMb === "number") instance.minMemoryMb = args.minMemoryMb;
          if (typeof args.windowWidth === "number") instance.windowWidth = args.windowWidth;
          if (typeof args.windowHeight === "number") instance.windowHeight = args.windowHeight;
          if (typeof args.notes === "string") instance.notes = args.notes;
          if (Array.isArray(args.extraJvmArgs)) instance.extraJvmArgs = args.extraJvmArgs.map(String);
          if (Array.isArray(args.extraGameArgs)) instance.extraGameArgs = args.extraGameArgs.map(String);
          // 纯扫描条目：Core 在第一次 UpdateInstance 时**懒建叠加层**，
          // 之后 hasOverlay=true（浏览器预览同样切换，抽屉里的入口随之变化）
          if (instance.hasOverlay === false) instance.hasOverlay = true;
          return { ...instance };
        }
        case "create_instance": {
          const id = `inst-new-${Date.now()}`;
          const activeDir = fakeGameDirectories.find((dir) => dir.isActive)?.path ?? ACTIVE_GAME_DIR;
          const versionId = String(args.gameVersion ?? "1.21.4");
          const instance: FakeInstance = {
            instanceId: id,
            name: String(args.name ?? "新实例"),
            gameVersion: String(args.gameVersion ?? "1.21.4"),
            loader: "vanilla",
            loaderVersion: "",
            // 「转为独立实例」= create_instance(..., { isolation: true })；
            // 不传时跟随新实例默认值（预览里默认 isolated）
            isolated: args.isolation === undefined ? true : Boolean(args.isolation),
            minecraftDir: `${activeDir}\\versions\\${versionId}`,
            javaPath: "",
            maxMemoryMb: Number(args.maxMemoryMb ?? 4096),
            minMemoryMb: 1024,
            windowWidth: 854,
            windowHeight: 480,
            modCount: 0,
            isRunning: false,
            lastPlayedAtMs: 0,
            totalPlayTimeMs: 0,
            notes: "",
            extraJvmArgs: [],
            extraGameArgs: [],
            createdAtMs: Date.now(),
            versionId,
            availability: "available",
            iconSource: "version",
            hasOverlay: true,
            sourceDir: `${activeDir}\\versions\\${versionId}`,
            manifestPath: `${activeDir}\\versions\\${versionId}\\${versionId}.json`,
            manifestIsConventional: true,
            hasPrimaryJar: true,
            mainClass: "net.minecraft.client.main.Main",
            lastModifiedMs: Date.now(),
            isClassic: false,
            hasOptifine: false,
            gameDirectory: activeDir,
          };
          fakeInstances.unshift(instance);
          // 与真实 Core 的合并规则对齐（InstanceServiceImpl.merge）：
          // 叠加层按 versionId 认领扫描条目 —— 创建（含「转为独立实例」）后，
          // 同版本的**纯扫描条目**必须被叠加层吃掉，列表里同一版本只出现一次。
          // 之前这里没做合并，浏览器预览会出现「转换后同版本两条目」的假象。
          for (let index = fakeInstances.length - 1; index >= 0; index -= 1) {
            const candidate = fakeInstances[index];
            if (
              candidate !== instance &&
              candidate.hasOverlay === false &&
              (candidate.versionId ?? candidate.gameVersion) === versionId
            ) {
              fakeInstances.splice(index, 1);
            }
          }
          return { ...instance };
        }
        case "delete_instance": {
          const instance = fakeInstances.find((item) => item.instanceId === args.instanceId);
          // 与 Core 契约一致：纯扫描条目没有叠加层，明确拒绝（绝不动磁盘）
          if (instance && instance.hasOverlay === false) {
            return {
              deleted: false,
              reason: "这是扫描到的版本目录，没有可删除的配置；删除磁盘文件请手动处理",
            };
          }
          const index = fakeInstances.findIndex((item) => item.instanceId === args.instanceId);
          if (index >= 0) fakeInstances.splice(index, 1);
          return { deleted: true, reason: "" };
        }
        case "clone_instance": {
          const source = fakeInstances.find((item) => item.instanceId === args.sourceInstanceId);
          if (!source) throw new Error("实例不存在（浏览器演示数据）");
          const clone: FakeInstance = {
            ...source,
            instanceId: `inst-clone-${Date.now()}`,
            name: String(args.newName ?? `${source.name} 副本`),
            isRunning: false,
            availability: "available",
            hasOverlay: true,
            iconSource: source.iconSource === "version" ? "version" : source.iconSource,
          };
          fakeInstances.unshift(clone);
          return { ...clone };
        }
        case "launch_game": {
          const instance = fakeInstances.find((item) => item.instanceId === args.instanceId);
          const taskId = `fake-launch-${(taskCounter += 1)}`;
          // ?crash=1 → 演示"意外退出"：直接走到崩溃帧，用来验证排查面板
          const crashMode = new URLSearchParams(window.location.search).has("crash");
          // ?fail=1 → 演示「启动失败」（Java 版本过低这类环境问题）：只到 jvmLaunching 就退出，
          // 此时 Core 判定 launch_failed 而不是 crashed，界面不该弹崩溃排查面板。
          const failMode = new URLSearchParams(window.location.search).has("fail");
          if (instance) instance.isRunning = true;
          const deliver = (event: unknown) => {
            const onEvent = args.onEvent as { onmessage?: (event: unknown) => void } | undefined;
            onEvent?.onmessage?.(event);
          };
          let sequence = 0;
          const emitState = (phase: string) =>
            deliver({
              taskId,
              sequence: (sequence += 1),
              timestampMs: Date.now(),
              kind: "state",
              text: null,
              level: null,
              phase,
              message: PHASE_MESSAGES[phase] ?? phase,
              pid: phase === "jvmLaunching" ? 8123 : null,
              exitCode: null,
              crashed: null,
              primaryRuleId: null,
            });
          const emitLog = (text: string, level = "info") =>
            deliver({
              taskId,
              sequence: (sequence += 1),
              timestampMs: Date.now(),
              kind: "log",
              text,
              level,
              phase: null,
              message: null,
              pid: null,
              exitCode: null,
              crashed: null,
              primaryRuleId: null,
            });
          if (failMode) {
            void (async () => {
              emitState("preparing");
              emitLog("[Dendrite] 校验实例文件完整性…");
              await sleep(200);
              emitState("jvmLaunching");
              emitLog("[Dendrite] JVM 参数构造完成，正在拉起进程…");
              await sleep(400);
              emitLog(
                "Error: LinkageError occurred while loading main class net.minecraft.client.main.Main",
                "error",
              );
              emitLog(
                "java.lang.UnsupportedClassVersionError: net/minecraft/client/main/Main has been compiled by a more recent version of the Java Runtime",
                "error",
              );
              emitState("exiting");
              if (instance) instance.isRunning = false;
              deliver({
                taskId,
                sequence: (sequence += 1),
                timestampMs: Date.now(),
                kind: "exited",
                text: null,
                level: null,
                phase: null,
                message: null,
                pid: null,
                exitCode: 1,
                crashed: false,
                primaryRuleId: null,
                crashReportPath: null,
                lastLogPath: "C:\\\\Users\\\\demo\\\\AppData\\\\Roaming\\\\DendriteLauncher\\\\logs\\\\game-1.20.1.log",
                reachedGameplay: false,
                launchFailed: true,
                failurePhase: "jvmLaunching",
              });
            })();
            return taskId;
          }
          if (crashMode) {
            void (async () => {
              emitState("preparing");
              emitLog("[Dendrite] 校验实例文件完整性…");
              await sleep(180);
              emitState("jvmLaunching");
              emitLog("[Dendrite] JVM 参数构造完成，正在拉起进程…");
              await sleep(180);
              emitState("mixinLoading");
              emitLog("[Fabric Loader] Loading 42 mods…");
              await sleep(180);
              emitLog(
                "net.fabricmc.loader.impl.discovery.ModResolutionException: Could not find required mod: sodium requires fabric-api",
                "error",
              );
              emitLog("\tat net.fabricmc.loader.impl.FabricLoaderImpl.load(FabricLoaderImpl.java:184)", "error");
              emitState("exiting");
              if (instance) instance.isRunning = false;
              deliver({
                taskId,
                sequence: (sequence += 1),
                timestampMs: Date.now(),
                kind: "crashHint",
                text: null,
                level: null,
                phase: null,
                message: "C:\\Users\\demo\\AppData\\Roaming\\.minecraft\\crash-reports\\crash-2026-11-02.txt",
                pid: null,
                exitCode: null,
                crashed: true,
                primaryRuleId: "fabric/missing-required-mod",
                crashReportPath: "C:\\Users\\demo\\AppData\\Roaming\\.minecraft\\crash-reports\\crash-2026-11-02.txt",
                lastLogPath: "C:\\Users\\demo\\AppData\\Roaming\\DendriteLauncher\\logs\\game-1.20.1.log",
                reachedGameplay: true,
                launchFailed: false,
                failurePhase: "gameWindowOpened",
                analysis: {
                  primaryRuleId: "fabric/missing-required-mod",
                  crashed: true,
                  analysisComplete: true,
                  findings: [
                    {
                      ruleId: "fabric/missing-required-mod",
                      category: "modConflict",
                      severity: "Fatal",
                      title: "缺少前置模组：fabric-api",
                      advice:
                        "「Sodium」声明依赖 fabric-api，但 mods 目录里没有。装上 fabric-api（对应游戏版本）后重试，否则加载器会直接拒绝加载。",
                      confidence: 0.94,
                      decisionPath: ["root", "分类: 模组冲突", "规则: 缺前置"],
                      actions: ["REMOVE_MOD", "CHANGE_JAVA"],
                      relatedMods: ["sodium"],
                      evidence: [
                        {
                          lineNumber: 12,
                          excerpt: "Could not find required mod: sodium requires fabric-api",
                        },
                      ],
                    },
                  ],
                  keywords: ["ModResolutionException", "missing", "fabric-api"],
                  crashReportExcerpt: "",
                  elapsedMs: 34,
                  engineVersion: "1",
                },
              });
              await sleep(120);
              deliver({
                taskId,
                sequence: (sequence += 1),
                timestampMs: Date.now(),
                kind: "exited",
                text: null,
                level: null,
                phase: null,
                message: null,
                pid: null,
                exitCode: 1,
                crashed: true,
                primaryRuleId: null,
                crashReportPath: "C:\\Users\\demo\\AppData\\Roaming\\.minecraft\\crash-reports\\crash-2026-11-02.txt",
                lastLogPath: "C:\\Users\\demo\\AppData\\Roaming\\DendriteLauncher\\logs\\game-1.20.1.log",
                reachedGameplay: true,
                launchFailed: false,
                failurePhase: "gameWindowOpened",
              });
            })();
            return taskId;
          }
          void (async () => {
            emitState("preparing");
            emitLog("[Dendrite] 校验实例文件完整性…");
            await sleep(600);
            emitState("jvmLaunching");
            emitLog("[Dendrite] JVM 参数构造完成，正在拉起进程…");
            await sleep(700);
            emitState("mixinLoading");
            emitLog("[Fabric Loader] Loading 42 mods…");
            await sleep(650);
            emitState("modsLoading");
            emitLog("[Dendrite] 模组加载中，进度 18/42");
            await sleep(900);
            emitState("gameWindowOpened");
            emitLog("Setting user: Steve", "info");
            await sleep(1000);
            emitState("inGame");
            emitLog("[Render thread] Sound engine started");
            await sleep(2600);
            emitState("exiting");
            emitLog("[Dendrite] 游戏进程退出（exit code 0）");
            if (instance) instance.isRunning = false;
            deliver({
              taskId,
              sequence: (sequence += 1),
              timestampMs: Date.now(),
              kind: "exited",
              text: null,
              level: null,
              phase: null,
              message: null,
              pid: null,
              exitCode: 0,
              crashed: false,
              reachedGameplay: true,
              launchFailed: false,
              failurePhase: "inGame",
              primaryRuleId: null,
            });
          })();
          return taskId;
        }
        case "attach_console": {
          const deliver = (event: unknown) => {
            const onEvent = args.onEvent as { onmessage?: (event: unknown) => void } | undefined;
            onEvent?.onmessage?.(event);
          };
          void (async () => {
            for (let index = 1; index <= 8; index += 1) {
              deliver({
                taskId: "backlog",
                sequence: index,
                timestampMs: Date.now(),
                kind: "log",
                text: `[历史] 日志行 ${index}`,
                level: "info",
                phase: null,
                message: null,
                pid: null,
                exitCode: null,
                crashed: null,
                primaryRuleId: null,
              });
              await sleep(120);
            }
          })();
          return "attached";
        }
        case "stop_game": {
          const instance = fakeInstances.find((item) => item.instanceId === args.instanceId);
          if (instance) instance.isRunning = false;
          return 0;
        }
        case "get_run_state":
          return {
            instanceId: String(args.instanceId ?? ""),
            running: false,
            pid: 0,
            phase: "unknown",
            startedAtMs: 0,
            gameVersion: "",
            loader: "vanilla",
            accountName: "",
            taskId: "",
          };
        case "list_running_games":
          return fakeInstances
            .filter((instance) => instance.isRunning)
            .map((instance) => ({
              instanceId: instance.instanceId,
              running: true,
              pid: 8123,
              phase: "inGame",
              startedAtMs: Date.now() - 300000,
              gameVersion: instance.gameVersion,
              loader: instance.loader,
              accountName: "Steve",
              taskId: "fake",
            }));
        case "install_game":
          await emitInstallProgress(args, String(args.minecraftVersion ?? "vanilla"));
          return `fake-task-${taskCounter}`;
        case "install_loader":
          await emitInstallProgress(args, `${args.loader} ${args.loaderVersion ?? ""}`);
          return `fake-task-${taskCounter}`;
        case "install_mod":
          await emitInstallProgress(args, String(args.projectId ?? "mod"));
          return `fake-task-${taskCounter}`;
        case "cancel_task":
          return { cancelled: true, wasRunning: true };
        case "list_accounts":
          return fakeAccounts.map((account) => ({ ...account }));
        case "add_offline_account": {
          const username = String(args.username ?? "Player");
          const account = {
            accountId: `acc-offline-${Date.now()}`,
            username,
            uuid: username.toLowerCase().padEnd(32, "0").slice(0, 32).replace(/-/g, ""),
            kind: "offline",
            tokenValid: true,
            isActive: false,
            serverId: "",
            serverName: "",
          };
          fakeAccounts.push(account);
          return { ...account };
        }
        case "set_active_account": {
          for (const account of fakeAccounts) {
            account.isActive = account.accountId === args.accountId;
          }
          return null;
        }
        case "remove_account": {
          const index = fakeAccounts.findIndex((item) => item.accountId === args.accountId);
          if (index >= 0) fakeAccounts.splice(index, 1);
          return null;
        }
        case "refresh_account": {
          const account = fakeAccounts.find((item) => item.accountId === args.accountId);
          if (!account) throw new Error("账号不存在（浏览器演示数据）");
          return { ...account };
        }
        case "list_external_servers":
          return fakeServers.map((server) => ({ ...server }));
        case "add_external_server": {
          const server = {
            serverId: `srv-${Date.now()}`,
            name: String(args.name ?? "") || "外置认证服务器",
            apiRoot: String(args.apiRoot ?? ""),
            registerUrl: "https://example.com/auth/register",
            reachable: true,
            implementation: "authlib-injector/yggdrasil",
          };
          fakeServers.push(server);
          return server;
        }
        case "remove_external_server": {
          const index = fakeServers.findIndex((item) => item.serverId === args.serverId);
          if (index >= 0) fakeServers.splice(index, 1);
          return null;
        }
        case "add_external_account": {
          const account = {
            accountId: `acc-ext-${Date.now()}`,
            username: String(args.username ?? "player"),
            uuid: "a1b2c3d4e5f60718293a4b5c6d7e8f90",
            kind: "external",
            tokenValid: true,
            isActive: false,
            serverId: fakeServers[0]?.serverId ?? "",
            serverName: fakeServers[0]?.name ?? "",
          };
          fakeAccounts.push(account);
          return account;
        }
        case "search_mods": {
          const projects = fakeProjects(
            String(args.source ?? "modrinth"),
            String(args.query ?? ""),
            String(args.projectType ?? "mod"),
          ).filter((project) => project.title.toLowerCase().includes(String(args.query ?? "").toLowerCase()) || !(args.query ?? ""));
          return {
            projects,
            totalHits: projects.length,
            offset: 0,
            hasMore: false,
            notice:
              String(args.source ?? "") === "curseforge"
                ? "CurseForge 走免 Key 镜像，内容可能略滞后官方。"
                : "",
          };
        }
        case "list_mod_versions":
          return fakeModVersions(String(args.projectId ?? ""), "modrinth");
        case "scan_mods":
          return {
            instanceId: String(args.instanceId ?? ""),
            jarCount: 3,
            recognisedMods: 3,
            elapsedMs: 12,
            hasFatal: true,
            mods: [
              {
                fileName: "sodium.jar",
                modId: "sodium",
                name: "Sodium",
                version: "0.5.8",
                loaderFormat: "fabric",
                sizeBytes: 812345,
                recognised: true,
                missingDependencies: ["fabric-api"],
              },
              {
                fileName: "fabric-api.jar",
                modId: "fabric-api",
                name: "Fabric API",
                version: "0.92.0",
                loaderFormat: "fabric",
                sizeBytes: 1900000,
                recognised: true,
                missingDependencies: [],
              },
              {
                fileName: "create.jar",
                modId: "create",
                name: "Create",
                version: "0.5.1",
                loaderFormat: "forge",
                sizeBytes: 9200000,
                recognised: true,
                missingDependencies: [],
              },
            ],
            issues: [
              {
                severity: "FATAL",
                kind: "MISSING_DEPENDENCY",
                title: "缺前置模组：fabric-api",
                detail:
                  "「Sodium」（sodium.jar）声明需要这些模组，但 mods 目录里没有。装上前置再启动，否则加载器会直接拒绝加载。",
                files: ["sodium.jar"],
              },
              {
                severity: "FATAL",
                kind: "LOADER_MISMATCH",
                title: "1 个模组的加载器类型和实例不一致",
                detail:
                  "实例是 fabric，但这些 jar 是另一种加载器的格式：create.jar（Forge）。跨加载器一定加载失败。",
                files: ["create.jar"],
              },
            ],
          };
        case "get_instance_defaults":
          return fakeInstanceDefaults;
        case "set_default_java": {
          // 单独入口：null/空串 = 恢复自动选择（设置页 Java 分区的一步切换）
          const requested = typeof args.javaPath === "string" ? args.javaPath.trim() : "";
          fakeInstanceDefaults = { ...fakeInstanceDefaults, javaPath: requested };
          return fakeInstanceDefaults;
        }
        case "update_instance_defaults": {
          const asked = (args.defaults ?? {}) as Record<string, unknown>;
          const clampValue = (value: unknown, min: number, max: number, fallback: number) => {
            const number = Number(value);
            if (!Number.isFinite(number) || number <= 0) return fallback;
            return Math.min(max, Math.max(min, Math.round(number)));
          };
          const nextJavaPath =
            asked.clearJavaPath === true
              ? ""
              : typeof asked.javaPath === "string" && asked.javaPath.trim() !== ""
                ? asked.javaPath.trim()
                : fakeInstanceDefaults.javaPath;
          fakeInstanceDefaults = {
            maxMemoryMb: clampValue(asked.maxMemoryMb, 256, 65536, 2048),
            isolation: asked.isolation === "shared" ? "shared" : "isolated",
            windowWidth: clampValue(asked.windowWidth, 320, 7680, 854),
            windowHeight: clampValue(asked.windowHeight, 320, 7680, 480),
            extraJvmArgs: Array.isArray(asked.extraJvmArgs)
              ? (asked.extraJvmArgs as string[]).filter((item) => item.trim() !== "")
              : [],
            extraGameArgs: Array.isArray(asked.extraGameArgs)
              ? (asked.extraGameArgs as string[]).filter((item) => item.trim() !== "")
              : [],
            javaPath: nextJavaPath,
          };
          return fakeInstanceDefaults;
        }
        case "detect_external_launchers":
          return [
            {
              kind: "hmcl",
              root: "C:\\Users\\预览\\.hmcl",
              exists: true,
              gameDirectories: ["C:\\Users\\预览\\.hmcl\\instances\\整合包A\\.minecraft"],
              instanceCount: 3,
              note: "只读取目录结构（instances/<名>/.minecraft）；不解析、不导入 HMCL 的账号与令牌。",
            },
            {
              kind: "prism",
              root: "C:\\Users\\预览\\AppData\\Roaming\\PrismLauncher",
              exists: false,
              gameDirectories: [],
              instanceCount: 0,
              note: "只读取目录结构（instances/<名>/minecraft）；不解析 Prism 的实例配置。",
            },
            {
              kind: "official",
              root: "C:\\Users\\预览\\AppData\\Roaming\\.minecraft",
              exists: true,
              gameDirectories: ["C:\\Users\\预览\\AppData\\Roaming\\.minecraft"],
              instanceCount: 75,
              note: "官方启动器的标准位置。",
            },
          ];
        case "list_game_directories":
          return fakeDirectoryList();
        case "add_game_directory": {
          const path = String(args.path ?? "").trim();
          if (path !== "" && !fakeGameDirectories.some((dir) => dir.path === path)) {
            fakeGameDirectories.push({
              path,
              isActive: false,
              isPlatformDefault: false,
              exists: true,
              versionCount: 0,
            });
          }
          return fakeDirectoryList();
        }
        case "remove_game_directory": {
          const path = String(args.path ?? "");
          const target = fakeGameDirectories.find((dir) => dir.path === path);
          if (target?.isActive) {
            throw new Error("不能移除当前生效的游戏目录，请先切换到别的目录");
          }
          fakeGameDirectories = fakeGameDirectories.filter((dir) => dir.path !== path);
          return fakeDirectoryList();
        }
        case "set_active_game_directory": {
          const path = String(args.path ?? "");
          const target = fakeGameDirectories.find((dir) => dir.path === path);
          if (!target) throw new Error("目录不存在或不是文件夹：" + path);
          for (const dir of fakeGameDirectories) dir.isActive = dir.path === path;
          return fakeDirectoryList();
        }
        case "get_launcher_settings":
          return {
            configRoot: "C:\\Users\\预览\\AppData\\Roaming\\DendriteLauncher",
            gameDirectory: "C:\\Users\\预览\\AppData\\Roaming\\.minecraft",
            gameDirectoryIsDefault: true,
            httpProxy: fakeHttpProxy,
            httpProxyEffective: fakeHttpProxy === "none" ? "" : fakeHttpProxy,
            httpProxySource: fakeHttpProxy === "" ? "none" : "config",
            httpProxyExplicitDirect: fakeHttpProxy === "none",
            downloadSources: [
              "游戏资源：镜像优先（piston-meta.mojang.com → bmclapi2.bangbang93.com），失败回落官方源",
              "模组内容：Modrinth 官方直连",
              "CurseForge：只走免 Key 镜像，内容可能略滞后官方",
            ],
            curseforgeOfficial: false,
            microsoftClientId: fakeMicrosoftClientId,
            microsoftClientConfigured: fakeMicrosoftClientId !== "",
            microsoftClientSource: fakeMicrosoftClientId === "" ? "none" : "config",
            downloadSourceDetails: fakeDownloadSourceDetails(),
          };
        case "update_launcher_settings": {
          const asked = String(args.httpProxy ?? "").trim();
          // 与 Core 同款校验：格式不对要抛错，界面必须能把原因显示出来
          if (asked !== "" && !/^(none|off|direct|no)$/i.test(asked)
            && !/^(https?|socks[45]h?):\/\/[^\s/]+:\d+$/i.test(asked)
            && !/^[^\s/:]+:\d+$/i.test(asked)) {
            throw new Error("无法识别的代理地址，请用 host:port、http://host:port 或 socks5://host:port");
          }
          fakeHttpProxy = asked;
          const askedClientId = String(args.microsoftClientId ?? "").trim();
          if (askedClientId !== "" && !/^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/.test(askedClientId)) {
            throw new Error("Azure 应用 ID 应当形如 xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx（32 位十六进制、四段连字符）");
          }
          fakeMicrosoftClientId = askedClientId;
          return {
            configRoot: "C:\\Users\\预览\\AppData\\Roaming\\DendriteLauncher",
            gameDirectory: "C:\\Users\\预览\\AppData\\Roaming\\.minecraft",
            gameDirectoryIsDefault: true,
            httpProxy: asked,
            httpProxyEffective: asked === "none" ? "" : asked,
            httpProxySource: asked === "" ? "none" : "config",
            httpProxyExplicitDirect: asked === "none",
            downloadSources: [
              "游戏资源：镜像优先（piston-meta.mojang.com → bmclapi2.bangbang93.com），失败回落官方源",
              "模组内容：Modrinth 官方直连",
              "CurseForge：只走免 Key 镜像，内容可能略滞后官方",
            ],
            curseforgeOfficial: false,
            microsoftClientId: fakeMicrosoftClientId,
            microsoftClientConfigured: fakeMicrosoftClientId !== "",
            microsoftClientSource: fakeMicrosoftClientId === "" ? "none" : "config",
            downloadSourceDetails: fakeDownloadSourceDetails(),
          };
        }
        case "export_modpack":
          return {
            path: `C:\\Users\\预览\\Desktop\\${String(args.packName || "整合包")}.mrpack`,
            fileCount: 42,
            bytes: 31_457_280,
            warnings: [
              "有 3 个模组文件超过 64 MB，已跳过（避免导出包过大）。",
              "skills 目录不在默认打包范围内，需要的话手动复制。",
            ],
          };
        case "start_microsoft_login": {
          const deliverAuth = (event: unknown) => {
            const onEvent = args.onEvent as { onmessage?: (event: unknown) => void } | undefined;
            onEvent?.onmessage?.(event);
          };
          const msaTask = `fake-msa-${(taskCounter += 1)}`;
          const msaFlow = String(args.flow ?? "loopback");
          const clientId = String(args.clientId ?? fakeMicrosoftClientId);
          if (!/^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/.test(clientId)) {
            throw new Error("还没有配置微软登录用的 Azure 应用 ID（浏览器预览：可在 设置 → 账户 填一个）");
          }
          void (async () => {
            await sleep(240);
            if (msaFlow === "deviceCode") {
              deliverAuth({
                taskId: msaTask,
                sequence: 1,
                kind: "deviceCode",
                userCode: "K7QP-2F9M",
                verificationUri: "https://microsoft.com/link",
                expiresInSeconds: 300,
                intervalSeconds: 5,
                message: "在浏览器里打开 https://microsoft.com/link 并输入这个代码。",
              });
            } else {
              deliverAuth({
                taskId: msaTask,
                sequence: 1,
                kind: "browser",
                url:
                  "https://login.microsoftonline.com/consumers/oauth2/v0.0/authorize"
                  + "?client_id=" + encodeURIComponent(clientId)
                  + "&response_type=code&response_mode=query"
                  + "&scope=XboxLive.signin%20offline_access"
                  + "&redirect_uri=" + encodeURIComponent("http://localhost:51234/dendrite/callback")
                  + "&code_challenge=preview&code_challenge_method=S256",
                redirectUri: "http://localhost:51234/dendrite/callback",
                callbackPort: 51234,
                expiresInSeconds: 300,
                message: "已在浏览器中打开微软登录页（浏览器预览模式：不会真的打开），登录完会自动回来。",
              });
            }
            await sleep(900);
            deliverAuth({
              taskId: msaTask,
              sequence: 2,
              kind: "progress",
              stage: "exchanging",
              message: "授权成功，正在换取令牌…",
            });
            await sleep(700);
            const demo = {
              accountId: "msa:069a79f444e94726a5befca90e38aaf5",
              username: "StevePreview",
              uuid: "069a79f4-44e9-4726-a5be-fca90e38aaf5",
              kind: "microsoft",
              tokenValid: true,
              isActive: true,
              serverId: "",
              serverName: "",
              skinUrl: "",
            };
            for (const account of fakeAccounts) account.isActive = false;
            if (!fakeAccounts.some((item) => item.accountId === demo.accountId)) {
              fakeAccounts.push(demo as (typeof fakeAccounts)[number]);
            }
            deliverAuth({ taskId: msaTask, sequence: 3, kind: "account", account: demo });
          })();
          return msaTask;
        }
        case "open_external_url":
          return null;
        case "get_accent_color":
          return null;
        case "reveal_path":
          // 浏览器里没有资源管理器：返回成功，让"打开日志位置"这条路径可点通
          return null;
        case "list_java_candidates":
          return {
            candidates: [
              {
                majorVersion: 8,
                releaseName: "jdk8u512-b09",
                vendor: "Eclipse Temurin",
                imageType: "jdk",
                archiveType: "zip",
                os: "windows",
                arch: "x64",
                downloadUrl: "https://example.invalid/temurin8.zip",
                sizeBytes: 106490535,
                checksumSha256: "20f248ddd600" + "0".repeat(52),
                suits: "1.16.5 及更早；Pre-Classic～Beta 考古版本必须用 8",
                installed: false,
                installedPath: "",
                installedVersion: "",
                managed: false,
              },
              {
                majorVersion: 17,
                releaseName: "jdk-17.0.21+9",
                vendor: "Eclipse Temurin",
                imageType: "jdk",
                archiveType: "zip",
                os: "windows",
                arch: "x64",
                downloadUrl: "https://example.invalid/temurin17.zip",
                sizeBytes: 191117380,
                checksumSha256: "98518ecf5544" + "0".repeat(52),
                suits: "1.17 ～ 1.20.4（Forge / Fabric 主流区间）",
                installed: false,
                installedPath: "",
                installedVersion: "",
                managed: false,
              },
              {
                majorVersion: 21,
                releaseName: "jdk-21.0.13+9",
                vendor: "Eclipse Temurin",
                imageType: "jdk",
                archiveType: "zip",
                os: "windows",
                arch: "x64",
                downloadUrl: "https://example.invalid/temurin21.zip",
                sizeBytes: 205421281,
                checksumSha256: "a4dbaa05fca4" + "0".repeat(52),
                suits: "1.20.5 ～ 最新正式版；NeoForge 1.21.x 必须用 21",
                installed: true,
                installedPath: "C:\\Users\\demo\\AppData\\Roaming\\DendriteLauncher\\jre\\jdk-21.0.13+9\\bin\\java.exe",
                installedVersion: "21.0.13+9-LTS",
                managed: true,
              },
            ],
            notices: [],
            fromCache: false,
            elapsedMs: 512,
          };
        case "install_java_runtime": {
          const deliver = (event: unknown) => {
            const onEvent = args.onEvent as { onmessage?: (event: unknown) => void } | undefined;
            onEvent?.onmessage?.(event);
          };
          const taskId = `fake-java-${(taskCounter += 1)}`;
          const major = Number(args.majorVersion ?? 17);
          const stages: [string, number, string][] = [
            ["resolving", 0.02, "准备安装 jdk"],
            ["downloading", 0.35, "正在下载 Java 安装包"],
            ["downloading", 0.72, "正在下载 Java 安装包"],
            ["verifying", 0.83, "校验官方 SHA256…"],
            ["extracting", 0.9, "解压运行时…"],
            ["probing", 0.97, "验证运行时可用性…"],
            ["completed", 1, "安装完成"],
          ];
          void (async () => {
            let sequence = 0;
            for (const [stage, progress, message] of stages) {
              await sleep(160);
              deliver({
                taskId,
                sequence: (sequence += 1),
                timestampMs: Date.now(),
                stage,
                progress,
                message: `${message}（Java ${major}）`,
                bytesReceived: Math.round(205421281 * progress),
                bytesTotal: 205421281,
                bytesPerSecond: 8_400_000,
                installedHome: stage === "completed" ? `C:\\Users\\demo\\jre\\jdk-${major}` : null,
                installedExecutable:
                  stage === "completed" ? `C:\\Users\\demo\\jre\\jdk-${major}\\bin\\java.exe` : null,
                installedVersion: stage === "completed" ? `${major}.0.13` : null,
                errorMessage: null,
              });
            }
          })();
          return taskId;
        }
        case "remove_java_runtime":
          return { removed: true, reason: "" };
        // ------------------------------------------------------------------
        //  外观资源包（M5）：浏览器预览没有文件系统，用固定演示包模拟解压结果。
        //  导入失败场景由 ?themePack=invalid 触发（pick_file 返回一个哨兵路径，
        //  import_theme_pack 回传带具体原因的校验失败），供 ui-check 断言与截图用。
        // ------------------------------------------------------------------
        case "list_theme_packs":
          return [
            {
              id: "aurora-glass",
              name: "Aurora Glass",
              author: "demo",
              version: "1.0.0",
              description: "Declarative demo pack: cool accent, darker layers.",
              scheme: "dark",
              vars: {
                "--ds-accent": "#7FD1C7",
                "--ds-accent-fill": "#1C5C52",
                "--ds-accent-hover": "#227467",
                "--ds-accent-pressed": "#123A34",
                "--ds-accent-text": "#7FD1C7",
                "--ds-layer-1": "#1B2430",
                "--ds-canvas": "#11161D",
                // 模拟 M5 时期导出的旧包：三个缩放轴在 N5 已退役。
                // 启用时前端必须**丢弃不应用**并给出非阻断说明（不是非法包，不报错）。
                "--ds-radius-scale": "1.5",
                "--ds-density": "1.15",
                "--ds-font-scale": "1.2",
              },
              assets: [],
              capabilities: [],
              previewPath: "",
              dir: "C:\\Users\\demo\\AppData\\Roaming\\DendriteLauncher\\themes\\aurora-glass",
              installedAtMs: 1765000000000,
            },
          ];
        case "import_theme_pack": {
          const path = String(args.path ?? "");
          if (path.includes("invalid") || path.includes("broken")) {
            return {
              ok: false,
              pack: null,
              error: {
                code: "unsupported-schema",
                field: "schemaVersion",
                detail: "2 (supported: 1)",
              },
            };
          }
          return { ok: false, pack: null, error: { code: "unreadable", field: null, detail: "" } };
        }
        case "delete_theme_pack":
          return null;
        case "export_theme_pack":
          return "C:\\Users\\demo\\Desktop\\my-appearance.dendrite-theme";
        case "pick_file":
          if (
            (args.extensions as string[] | undefined)?.includes("dendrite-theme") &&
            new URLSearchParams(window.location.search).get("themePack") === "invalid"
          ) {
            return "C:\\Users\\demo\\Downloads\\invalid.dendrite-theme";
          }
          return null;
        case "shutdown_core":
          return null;
        default:
          return Promise.reject(new Error(`浏览器预览模式：命令 ${rawCmd} 不可用`));
      }
    },
  };

  // i18n（M4）：预览数据模拟的是「Core 返回值」。真实 Tauri 环境里这些数据由 Core
  // 提供、前端不翻译；浏览器预览为了英文截图与「EN 模式无中文残留」断言，在返回值
  // 与事件帧上按当前语言做一次本地化（字典见 ui/src/i18n/mock.ts）。
  const rawInvoke = internals.invoke;
  internals.invoke = async (cmd, args) =>
    localizeMock(await rawInvoke(cmd, localizeMockArgs(args)));

  Object.defineProperty(window, "__TAURI_INTERNALS__", {
    value: internals,
    configurable: false,
  });

  // 视觉回归小工具：http://localhost:1420/?static 时禁用所有动画/过渡，
  // 让 headless 截图与 CSS 入场动画的时序解耦（仅浏览器预览生效）。
  const params = new URLSearchParams(window.location.search);
  if (params.has("static")) {
    const style = document.createElement("style");
    style.textContent =
      "*, *::before, *::after { animation: none !important; transition: none !important; }";
    document.addEventListener("DOMContentLoaded", () => document.head.append(style), {
      once: true,
    });
  }
}
