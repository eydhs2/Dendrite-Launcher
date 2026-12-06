/**
 * 浏览器预览垫片（dev-browser.ts）的双语演示数据字典。
 *
 * 为什么不是 i18n key：这些是**模拟 Core 返回的数据**（实例名/说明/日志/错误原文），
 * 不是界面文案；真实 Tauri 环境里它们来自 Core，前端不做翻译。浏览器预览为了
 * 「EN 模式无中文残留」断言与英文截图，才在 mock 返回值上做一次本地化。
 *
 * 本文件由 docs/design/after/m4/tools/gen-mock-dict.mjs 生成，不要手改；
 * 字典源：docs/design/after/m4/tools/dev-browser-zh-en.json。
 *
 * 规则：按 key 长度从长到短做子串替换，因此完整句子优先于其碎片；
 * 所有 mock 返回对象都会被**深拷贝**后再替换，不会污染模块级演示数据。
 */
import { isEnglish } from "./index";

export const MOCK_ZH_EN: Record<string, string> = {
  "官方版本清单里连一个 in-* 条目都没有（0 个已收录构建）。官方 launchwrapper 1.6 里仍留有 IndevVanillaTweaker，说明当年做过兼容准备，但客户端与元数据从未公开，因此无法安装，只能标注为已失传。": "The official version manifest has no in-* entries at all (0 known builds). launchwrapper 1.6 still ships IndevVanillaTweaker, suggesting compatibility work back then, but the client and metadata were never published — it can't be installed and is marked as lost.",
  "游戏或模组需要更高版本的 Java。1.20.5+ 需要 Java 21，1.18~1.20.4 需要 Java 17，1.17 需要 Java 16/17。请在 Java 管理中选择匹配的运行时，或在实例设置里指定。": "The game or a mod needs a newer Java. 1.20.5+ needs Java 21, 1.18~1.20.4 needs Java 17, and 1.17 needs Java 16/17. Pick a matching runtime in Java settings, or specify one in the instance settings.",
  "官方清单只收录了 4 个 Classic 构建（c0.30_01c ～ c0.0.11a），0.0.2a 一类早期构建与其余补丁都没有官方元数据，已失传。": "The official manifest only lists 4 Classic builds (c0.30_01c – c0.0.11a); early builds like 0.0.2a and other patches have no official metadata and are lost.",
  "「Sodium」声明依赖 fabric-api，但 mods 目录里没有。装上 fabric-api（对应游戏版本）后重试，否则加载器会直接拒绝加载。": "\"Sodium\" declares a dependency on fabric-api, but it isn't in mods. Install fabric-api for your game version and retry, otherwise the loader refuses to start.",
  "Azure 应用 ID 应当形如 xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx（32 位十六进制、四段连字符）": "The Azure application ID should look like xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx (32 hex digits in four hyphenated groups)",
  "游戏资源：镜像优先（piston-meta.mojang.com → bmclapi2.bangbang93.com），失败回落官方源": "Game assets: mirror first (piston-meta.mojang.com → bmclapi2.bangbang93.com), falling back to the official source",
  "「Sodium」（sodium.jar）声明需要这些模组，但 mods 目录里没有。装上前置再启动，否则加载器会直接拒绝加载。": "\"Sodium\" (sodium.jar) declares these mods as required, but they aren't in mods. Install the dependencies before launching, otherwise the loader refuses to start.",
  "无法识别的代理地址，请用 host:port、http://host:port 或 socks5://host:port": "Unrecognized proxy address; use host:port, http://host:port or socks5://host:port",
  "实例是 fabric，但这些 jar 是另一种加载器的格式：create.jar（Forge）。跨加载器一定加载失败。": "The instance is fabric, but these jars target a different loader: create.jar (Forge). Cross-loader setups always fail to load.",
  "[优先] maven.minecraftforge.net → bmclapi2.bangbang93.com": "[priority] maven.minecraftforge.net → bmclapi2.bangbang93.com",
  "[优先] launchermeta.mojang.com → bmclapi2.bangbang93.com": "[priority] launchermeta.mojang.com → bmclapi2.bangbang93.com",
  "[优先] libraries.minecraft.net → bmclapi2.bangbang93.com": "[priority] libraries.minecraft.net → bmclapi2.bangbang93.com",
  "只读取目录结构（instances/<名>/.minecraft）；不解析、不导入 HMCL 的账号与令牌。": "Reads only the directory layout (instances/<name>/.minecraft); never parses or imports HMCL accounts or tokens.",
  "[优先] piston-meta.mojang.com → bmclapi2.bangbang93.com": "[priority] piston-meta.mojang.com → bmclapi2.bangbang93.com",
  "只读取目录结构（instances/<名>/minecraft）；不解析 Prism 的实例配置。": "Reads only the directory layout (instances/<name>/minecraft); never parses Prism instance settings.",
  "[优先] meta.fabricmc.net → bmclapi2.bangbang93.com": "[priority] meta.fabricmc.net → bmclapi2.bangbang93.com",
  "[优先] repo1.maven.org → mirrors.cloud.tencent.com": "[priority] repo1.maven.org → mirrors.cloud.tencent.com",
  "还没有配置微软登录用的 Azure 应用 ID（浏览器预览：可在 设置 → 账户 填一个）": "No Azure application ID is configured for Microsoft sign-in (browser preview: set one in Settings → Account)",
  "C:\\Users\\预览\\AppData\\Roaming\\DendriteLauncher": "C:\\Users\\demo\\AppData\\Roaming\\DendriteLauncher",
  "C:\\Users\\预览\\.hmcl\\instances\\整合包A\\.minecraft": "C:\\Users\\demo\\.hmcl\\instances\\ModpackA\\.minecraft",
  "在浏览器里打开 https://microsoft.com/link 并输入这个代码。": "Open https://microsoft.com/link in a browser and enter this code.",
  "[回退] api.modrinth.com → mod.mcimirror.top": "[fallback] api.modrinth.com → mod.mcimirror.top",
  "C:\\Users\\预览\\AppData\\Roaming\\PrismLauncher": "C:\\Users\\demo\\AppData\\Roaming\\PrismLauncher",
  "已在浏览器中打开微软登录页（浏览器预览模式：不会真的打开），登录完会自动回来。": "Opened the Microsoft sign-in page in your browser (browser preview: it won't really open); it returns automatically after sign-in.",
  "C:\\Users\\预览\\AppData\\Roaming\\.minecraft": "C:\\Users\\demo\\AppData\\Roaming\\.minecraft",
  "1.16.5 及更早；Pre-Classic～Beta 考古版本必须用 8": "1.16.5 and earlier; Pre-Classic to Beta archaeology builds require 8",
  "1.20.5 ～ 最新正式版；NeoForge 1.21.x 必须用 21": "1.20.5 through the latest release; NeoForge 1.21.x requires 21",
  "暂不支持自动安装：1.13+ 需要运行官方 installer 处理器。": "Automatic install isn't supported yet: 1.13+ requires running the official installer processor.",
  "自动安装：从 Fabric 元数据接口获取版本并合成版本 JSON。": "Automatic install: fetch versions from the Fabric metadata API and compose the version JSON.",
  "1.17 ～ 1.20.4（Forge / Fabric 主流区间）": "1.17 – 1.20.4 (main range for Forge / Fabric)",
  "CurseForge 走免 Key 镜像，内容可能略滞后官方。": "CurseForge uses the keyless mirror; content may lag behind the official source.",
  "CurseForge：只走免 Key 镜像，内容可能略滞后官方": "CurseForge: keyless mirror only; content may lag behind the official source",
  "有 3 个模组文件超过 64 MB，已跳过（避免导出包过大）。": "3 mod files exceed 64 MB and were skipped (to keep the export small).",
  "[Dendrite] 游戏进程退出（exit code 0）": "[Dendrite] Game process exited (exit code 0)",
  "[Dendrite] JVM 参数构造完成，正在拉起进程…": "[Dendrite] JVM arguments ready, starting the process…",
  "正式版前夜：村庄、要塞、末影人与创造模式都在这一段定型。": "Eve of the release: villages, strongholds, endermen and creative mode were all shaped here.",
  "skills 目录不在默认打包范围内，需要的话手动复制。": "The skills directory isn't included by default; copy it manually if needed.",
  "生存模式成型：下界、生物群系与多人生存都在这一段。": "Survival takes shape: the Nether, biomes and multiplayer survival all date to this stretch.",
  "在 Fabric 上支持 OptiFine 光影包": "OptiFine shader pack support on Fabric",
  "[Dendrite] 模组加载中，进度 18/42": "[Dendrite] Loading mods, 18/42",
  "RubyDung 时期的最早构建：只有方块与草。": "The earliest RubyDung-era build: blocks and grass only.",
  "Java 版本过低：class 文件版本不受支持": "Java version too old: unsupported class file version",
  "不能移除当前生效的游戏目录，请先切换到别的目录": "Can't remove the active game directory; switch to another one first",
  "[Dendrite] 校验实例文件完整性…": "[Dendrite] Verifying instance file integrity…",
  "C:\\Users\\预览\\Desktop\\": "C:\\Users\\demo\\Desktop\\",
  "1.20.1 fabric 轻量生存": "1.20.1 Fabric Light Survival",
  "1.8.9 Forge 怀旧 PVP": "1.8.9 Forge Nostalgia PvP",
  "模组内容：Modrinth 官方直连": "Mod content: direct connection to Modrinth",
  "现代化的渲染优化模组，大幅提升帧率": "Modern rendering optimization mod; big frame-rate gains",
  "游戏逻辑与物理优化，不改变游戏机制": "Game logic and physics optimizations without changing mechanics",
  "缺少前置模组：fabric-api": "Missing dependency: fabric-api",
  "1 个模组的加载器类型和实例不一致": "1 mod targets a loader that doesn't match the instance",
  "C:\\Users\\预览\\.hmcl": "C:\\Users\\demo\\.hmcl",
  "无限世界试验版：地形生成器重写。": "Infinite world test build: rewritten terrain generator.",
  "创造模式的前身：无限方块与飞行。": "The forerunner of creative mode: infinite blocks and flight.",
  "规则: class 文件版本比对": "Rule: class file version comparison",
  "缺前置模组：fabric-api": "Missing dependency: fabric-api",
  "Fabric 生态的核心基础库": "Core Fabric ecosystem library",
  "工程深水区：需要运行官方安装器": "Deep end: requires running the official installer",
  "目录已登记，自动安装即将支持。": "Directory registered; automatic install is coming soon.",
  "Sodium 的额外图形选项": "Extra graphics options for Sodium",
  "Windows 11 专业版": "Windows 11 Pro",
  "实例不存在（浏览器演示数据）": "Instance not found (browser demo data)",
  "账号不存在（浏览器演示数据）": "Account not found (browser demo data)",
  "机械动力：旋转传动与自动化": "Create: rotational power and automation",
  "正在下载 Java 安装包": "Downloading the Java package",
  "老版本需要 Java 8": "Old versions need Java 8",
  "Infdev（无限世界）": "Infdev (Infinite World)",
  "轻量小地图，兼容世界地图": "Lightweight minimap compatible with world maps",
  "查看已安装模组与配置入口": "View installed mods and their configs",
  "目录不存在或不是文件夹：": "Directory doesn't exist or isn't a folder: ",
  "授权成功，正在换取令牌…": "Authorized; exchanging tokens…",
  "校验官方 SHA256…": "Verifying the official SHA256…",
  "1.21.4 原版实验": "1.21.4 Vanilla Experiment",
  "Windows 注册表": "Windows registry",
  "分类: Java 版本": "Category: Java version",
  "官方启动器的标准位置。": "Standard location of the official launcher.",
  "浏览器预览模式：命令 ": "Browser preview: command ",
  "Indev（试验版）": "Indev (Test)",
  "正在加载 Mixin": "Loading Mixin",
  "打开 Java 管理": "Open Java management",
  "模组配置界面基础库": "Config screen library for mods",
  "更换实例 Java": "Change instance Java",
  "[历史] 日志行 ": "[history] log line ",
  "验证运行时可用性…": "Verifying the runtime…",
  "物品与合成表查询": "Item and recipe lookup",
  "正在准备启动环境": "Preparing the launch environment",
  "正在启动 JVM": "Starting the JVM",
  "分类: 模组冲突": "Category: mod conflict",
  "准备安装 jdk": "Preparing to install jdk",
  "游戏窗口已打开": "Game window opened",
  "规则: 缺前置": "Rule: missing dependency",
  "外置认证服务器": "External auth server",
  "主力生存实例": "Main survival instance",
  "[整合包] ": "[Modpack] ",
  "正在加载模组": "Loading mods",
  "常见安装目录": "Common install directory",
  "解压运行时…": "Extracting the runtime…",
  "（Java ": " (Java ",
  "[光影] ": "[Shaders] ",
  "[材质] ": "[Resource packs] ",
  "已进入游戏": "In game",
  "游戏退出中": "Game exiting",
  "正在解析 ": "Resolving ",
  "先经典版": "Pre-Classic",
  " 版本 ": " version ",
  "安装完成": "Installed",
  "即将支持": "Coming soon",
  " 不可用": " isn't available",
  "经典版": "Classic",
  "稳定版": "Stable",
  "新实例": "New instance",
  " 副本": " copy",
  "整合包": "Modpack",
  "）": ")",
  "预览": "Preview",
  "1.12.2 机械时代（扫描）": "1.12.2 Industrial Era (scanned)",
  "1.16.5 老整合包（配置）": "1.16.5 Old Modpack (config)",
  "Create 机械生存": "Create Mechanical Survival",
  "版本目录被删掉了，配置还在": "The version directory was deleted; the config remains",
  "这是扫描到的版本目录，没有可删除的配置；删除磁盘文件请手动处理": "This is a scanned version directory without a config to delete; delete files on disk manually",
  "版本清单 JSON 无法解析：broken-json.json": "Version manifest isn't valid JSON: broken-json.json",
  "版本清单 JSON 无法解析：broken-pack.json（第 7 行缺少逗号）": "Version manifest isn't valid JSON: broken-pack.json (missing comma on line 7)",
  "空版本目录：里面没有清单，也没有 bin/minecraft.jar": "Empty version directory: no manifest and no bin/minecraft.jar",
  "目录里没有版本清单（缺少 not-json.json）": "No version manifest in the directory (missing not-json.json)",
  "目录里没有版本清单（缺少 half-installed.json）：下载中断留下的半装目录": "No version manifest in the directory (missing half-installed.json): a half-installed folder left by an interrupted download",
  "缺少主 jar：missing-jar.jar（清单同名 sibling 不存在）": "Missing primary jar: missing-jar.jar (no same-name sibling on disk)",
  "inheritsFrom 指向的版本不存在：9.9.9（半装或父版本被删）": "inheritsFrom points to a version that doesn't exist: 9.9.9 (half-installed or parent deleted)",
  "扫描到的版本目录：没有可删除的配置": "Scanned version directory: there is no config to delete",
};

/** 长 key 优先，避免「版本」先于「版本清单」命中。 */
const ORDERED_MOCK_DICT = Object.entries(MOCK_ZH_EN).sort((a, b) => b[0].length - a[0].length);

function localizeString(value: string): string {
  let out = value;
  for (const [zh, en] of ORDERED_MOCK_DICT) {
    if (out.includes(zh)) out = out.split(zh).join(en);
  }
  return out;
}

/** 深拷贝 + 本地化 mock 返回数据（EN 模式）；中文模式原样返回。 */
export function localizeMock<T>(value: T): T {
  if (!isEnglish()) return value;
  if (typeof value === "string") return localizeString(value) as T;
  if (Array.isArray(value)) return value.map((item) => localizeMock(item)) as T;
  if (value && typeof value === "object") {
    const copy: Record<string, unknown> = {};
    for (const [key, item] of Object.entries(value as Record<string, unknown>)) {
      copy[key] = localizeMock(item);
    }
    return copy as T;
  }
  return value;
}

/**
 * 包一层事件参数：mock 用 args.onEvent.onmessage 直接推流，
 * 这里在回调前把事件帧本地化（安装进度 / 启动日志 / 微软登录帧都走同一条路）。
 */
export function localizeMockArgs<T>(args: T): T {
  if (!args || typeof args !== "object") return args;
  const record = args as Record<string, unknown>;
  const channel = record.onEvent as { onmessage?: (event: unknown) => void } | undefined;
  if (!channel || typeof channel.onmessage !== "function") return args;
  const original = channel.onmessage.bind(channel);
  return {
    ...record,
    onEvent: { onmessage: (event: unknown) => original(localizeMock(event)) },
  } as T;
}
