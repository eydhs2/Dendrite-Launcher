import agplUrl from "../assets/licenses/AGPL-3.0.txt?url";
import assetAttribution from "../assets/instance-icons/ATTRIBUTION.txt?url";
import assetLicense from "../assets/instance-icons/LICENSE.txt?url";
import { formatBytes, getSystemInfo, type SystemInfo } from "../api";
import { APP_VERSION } from "../build-info";
import { Icon } from "../icons";
import { navigate } from "../nav";
import { useStore } from "../state/store";
import { Button, CardTitle, Chip, UICard, UIPrimaryButton, useSnackbar } from "../ui";
import { useEffect, useState, type ReactNode } from "react";

/**
 * 关于页（一级页面）。
 *
 * 为什么单独成页而不是塞进设置：启动器版本、运行环境、数据目录、隐私边界、
 * 技术构成与第三方素材版权，是用户"想知道这个程序到底是什么"时一次性要看的
 * 内容，塞进设置标签里会被折叠掉一半。设置页只保留改动项，说明性内容集中到这里。
 *
 * 两条硬约束（见 `docs/FEATURES.md §8.1` 与 `styles/DESIGN_TOKENS.md`）：
 *  1. **素材来源与版权声明必须保留**：加载器图标与默认皮肤来自 HMCL 的图片资源，
 *     不得因为"看起来像历史残留"就删掉。
 *  2. **不编造状态**：版本、协议、PID、平台信息只来自 Core 的握手结果与
 *     `GetSystemInfo`；拿不到就显示「—」或「未连接」，不写死一个好看的假值。
 */

const HERO_INTRO =
  "面向 Minecraft: Java Edition 的启动器。Rust + Tauri 2 负责窗口与 IPC，Java 21 无头核心负责安装、" +
  "启动与崩溃诊断，两者通过只监听回环地址的 gRPC 通信——模组把 JVM 搞崩，界面也不会跟着一起退出。";

function navigateTo(page: "crash" | "instances") {
  navigate(page);
}

/**
 * 复制到剪贴板。
 *
 * WebView2 的 Clipboard API 需要安全上下文与用户手势，两者任一不满足都会 Reject，
 * 所以再回退一次临时 textarea + `execCommand`：宁可多写十行，也不要点了复制却什么都没发生。
 */
async function copyText(text: string): Promise<boolean> {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    try {
      const area = document.createElement("textarea");
      area.value = text;
      area.setAttribute("readonly", "");
      area.style.position = "fixed";
      area.style.top = "-1000px";
      area.style.opacity = "0";
      document.body.append(area);
      area.select();
      const copied = document.execCommand("copy");
      area.remove();
      return copied;
    } catch {
      return false;
    }
  }
}

function AboutRow({
  label,
  value,
  mono = false,
}: {
  label: string;
  value: ReactNode;
  mono?: boolean;
}) {
  return (
    <div className="about-row">
      <dt className="about-row-label">{label}</dt>
      <dd className={`about-row-value${mono ? " mono" : ""}`}>{value}</dd>
    </div>
  );
}

export default function About() {
  const { core } = useStore();
  const notify = useSnackbar();
  const [system, setSystem] = useState<SystemInfo | null>(null);
  const [licenseOpen, setLicenseOpen] = useState(false);
  const [licenseText, setLicenseText] = useState<string | null>(null);
  const [licenseError, setLicenseError] = useState(false);

  // 平台信息走 Core 的 GetSystemInfo；Core 未连接或调用失败时保持「—」。
  useEffect(() => {
    if (!core?.running) {
      setSystem(null);
      return;
    }
    let cancelled = false;
    void getSystemInfo()
      .then((info) => {
        if (!cancelled) setSystem(info);
      })
      .catch(() => {
        if (!cancelled) setSystem(null);
      });
    return () => {
      cancelled = true;
    };
  }, [core?.running]);

  const lines = [`Dendrite Launcher v${APP_VERSION}`];
  lines.push(
    core?.coreVersion
      ? `核心：${core.coreVersion}${core.protocol ? `（协议 ${core.protocol}）` : ""}`
      : "核心：未连接",
  );
  if (core?.running) lines.push(`进程：PID ${core.pid} · 127.0.0.1:${core.port}`);
  if (system) {
    lines.push(
      `平台：${system.osName} ${system.osVersion} · ${system.cpuLogicalCores} 线程 / ${formatBytes(system.totalMemoryBytes)}`,
    );
  }
  const versionSummary = lines.join("\n");

  const copyChecked = async (text: string, label: string) => {
    if (await copyText(text)) notify(`${label}已复制到剪贴板`);
    else notify("复制失败：当前环境不允许访问剪贴板", "error");
  };

  /**
   * 许可全文按需加载。
   *
   * 34 kB 的正文只有少数人会点开，所以走动态 import 单独切块，
   * 不塞进首屏主包（包体是 `docs/ROADMAP.md §M5` 明确盯着的一项指标）。
   */
  const toggleLicense = async () => {
    const open = !licenseOpen;
    setLicenseOpen(open);
    if (!open || licenseText !== null) return;
    try {
      const module = await import("../assets/licenses/AGPL-3.0.txt?raw");
      setLicenseText(module.default);
    } catch {
      setLicenseError(true);
    }
  };

  const configRoot = core?.configRoot ?? "";
  const gameDir = core?.dataRoot ?? "";
  const coreState = core?.running ? "success" : "warning";

  return (
    <div className="page about-page">
      <header className="page-header">
        <div>
          <h1>关于</h1>
          <p className="page-subtitle">
            版本、运行环境、数据边界与第三方素材的版权归属，都集中在这一页。
          </p>
        </div>
      </header>

      <div className="about-grid">
        {/* 品牌主卡 */}
        <UICard as="article" className="span-2" aria-label="启动器信息">
          <div className="about-brand">
            <span className="about-mark" aria-hidden="true">
              <Icon name="sparkle" size={26} />
            </span>
            <div className="about-title">
              <h2>Dendrite Launcher</h2>
              <div className="about-chips">
                <Chip icon="package" tone="primary">
                  v{APP_VERSION}
                </Chip>
                <Chip icon="cpu">界面 · {import.meta.env.DEV ? "开发模式" : "生产构建"}</Chip>
                <Chip icon={core?.running ? "check" : "warning"} tone={coreState}>
                  核心 · {core?.running ? "已连接" : "未连接"}
                </Chip>
              </div>
            </div>
          </div>

          <p className="about-intro">{HERO_INTRO}</p>

          <div className="about-actions">
            <UIPrimaryButton icon="copy" onClick={() => void copyChecked(versionSummary, "版本信息")}>
              复制版本信息
            </UIPrimaryButton>
            <Button variant="outlined" icon="bug" onClick={() => navigateTo("crash")}>
              崩溃诊断
            </Button>
          </div>
        </UICard>

        {/* 版本与运行环境 */}
        <UICard as="section">
          <CardTitle icon="package">版本与运行环境</CardTitle>
          <dl className="about-kv">
            <AboutRow label="启动器版本" value={`v${APP_VERSION}`} mono />
            <AboutRow
              label="核心版本"
              value={core?.coreVersion ? core.coreVersion : "未连接"}
              mono
            />
            <AboutRow label="通信协议" value={core?.protocol || "—"} mono />
            <AboutRow
              label="核心进程"
              value={core?.running ? `PID ${core.pid} · 127.0.0.1:${core.port}` : "未运行"}
              mono
            />
            <AboutRow
              label="操作系统"
              value={system ? `${system.osName} ${system.osVersion}` : "—"}
            />
            <AboutRow
              label="处理器"
              value={system ? `${system.cpuLogicalCores} 线程` : "—"}
            />
            <AboutRow
              label="内存"
              value={
                system
                  ? `${formatBytes(system.totalMemoryBytes)} 总计 · ${formatBytes(system.freeMemoryBytes)} 可用`
                  : "—"
              }
            />
          </dl>
        </UICard>

        {/* 数据目录 */}
        <UICard as="section">
          <CardTitle icon="folder">数据目录</CardTitle>
          <div className="about-path">
            <span className="about-path-label">配置目录</span>
            <code className="about-path-value selectable">{configRoot || "—"}</code>
            <button
              type="button"
              className="icon-btn"
              aria-label="复制配置目录"
              title="复制配置目录"
              disabled={!configRoot}
              onClick={() => void copyChecked(configRoot, "配置目录")}
            >
              <Icon name="copy" size={16} />
            </button>
          </div>
          <div className="about-path">
            <span className="about-path-label">游戏目录</span>
            <code className="about-path-value selectable">{gameDir || "—"}</code>
            <button
              type="button"
              className="icon-btn"
              aria-label="复制游戏目录"
              title="复制游戏目录"
              disabled={!gameDir}
              onClick={() => void copyChecked(gameDir, "游戏目录")}
            >
              <Icon name="copy" size={16} />
            </button>
          </div>
          <dl className="about-kv">
            <AboutRow
              label="目录来源"
              value={core ? (core.gameDirectoryIsDefault ? "平台默认位置" : "自定义位置") : "—"}
            />
            <AboutRow label="单写者" value={core?.dataLockAcquired ? "已持有数据锁" : "未持有数据锁"} />
          </dl>
          <p className="about-note">
            配置与游戏文件刻意分开：指向已有的 <code>.minecraft</code> 即可复用其中的版本与存档；
            在程序目录放一个 <code>portable.txt</code> 则切到便携模式
            （<code>&lt;程序目录&gt;/dendrite-data</code>）。
          </p>
        </UICard>

        {/* 数据与隐私 */}
        <UICard as="section">
          <CardTitle icon="shield">数据与隐私</CardTitle>
          <p className="about-note">
            实例、账号、日志与配置全部留在本机。除下面这些公开接口外不与任何服务器通信，
            不收集使用统计，也不上传日志或实例信息。
          </p>
          <dl className="about-kv">
            <AboutRow label="游戏资源" value="Mojang 官方清单，BMCLAPI 镜像优先、官方源回退" />
            <AboutRow label="加载器元数据" value="Fabric / Quilt Meta；Forge / NeoForge 官方安装器与清单镜像" />
            <AboutRow label="内容源" value="Modrinth 官方 API、CurseForge（默认免 Key 镜像）" />
            <AboutRow label="账号认证" value="仅在你发起认证、或登记外置认证服务器时访问对应地址" />
          </dl>
        </UICard>

        {/* 技术构成 */}
        <UICard as="section">
          <CardTitle icon="layers">技术构成</CardTitle>
          <dl className="about-kv">
            <AboutRow label="外壳" value="Rust · Tauri 2（窗口、Core 进程托管、IPC 通道）" />
            <AboutRow label="核心" value="Java 21 · gRPC 1.85（Netty shaded）· Gson · Logback" />
            <AboutRow label="界面" value="React 19 · TypeScript · Tailwind CSS 4 · Vite 6" />
            <AboutRow label="协议" value="proto/launcher.proto 单一来源，两侧各自生成代码" />
            <AboutRow label="下载" value="并行分块 + 断点续传 + SHA1 校验" />
            <AboutRow label="崩溃诊断" value="crash-tree-v1 规则树，41 个根节点 / 13 分类，改规则不用改代码" />
          </dl>
          {core && core.capabilities.length > 0 && (
            <div className="chip-wrap">
              {core.capabilities.map((capability) => (
                <span key={capability} className="chip">
                  {capability}
                </span>
              ))}
            </div>
          )}
        </UICard>

        {/* 开源许可：默认折叠全文，但许可名称与义务必须始终可见 */}
        <UICard as="section" className="span-2">
          <CardTitle icon="shield">开源许可</CardTitle>
          <dl className="about-kv">
            <AboutRow
              label="应用代码"
              value="GNU Affero General Public License v3.0（AGPL-3.0），随程序附带完整文本"
            />
            <AboutRow
              label="你可以"
              value="自由运行、研究、修改与再分发本程序（包括商业用途）"
            />
            <AboutRow
              label="分发义务"
              value="分发本程序、或以网络服务形式提供时，须提供完整的对应源码，并保持同一许可"
            />
            <AboutRow
              label="素材许可"
              value="GNU GPL v3，并遵循上游附加条款：合理标注修改版本、保留已展示的版权声明"
            />
            <AboutRow label="素材版权" value="Copyright (C) huangyuhui and contributors" />
          </dl>

          <div className="about-actions">
            <Button
              variant="outlined"
              icon="info"
              aria-expanded={licenseOpen}
              onClick={() => void toggleLicense()}
            >
              {licenseOpen ? "收起许可全文" : "阅读完整许可文本"}
            </Button>
            <a className="about-link" href={agplUrl} download="DENDRITE-AGPL-3.0.txt">
              下载 AGPL-3.0 文本
            </a>
          </div>

          {licenseOpen && (
            <div className="about-license">
              <div className="about-license-head">
                <span>GNU Affero General Public License v3.0 · 全文</span>
              </div>
              {licenseError ? (
                <p className="about-note">许可全文加载失败，可用上方的下载链接直接取得该文本。</p>
              ) : licenseText === null ? (
                <p className="about-note">正在加载许可全文…</p>
              ) : (
                <pre className="about-license-text selectable scrollbar-slim" tabIndex={0}>
                  {licenseText}
                </pre>
              )}
            </div>
          )}
        </UICard>

        {/* 素材来源与致谢：这一段不得删除（GPLv3 要求保留已展示的版权声明） */}
        <UICard as="article" className="span-2">
          <CardTitle icon="image">素材来源与致谢</CardTitle>
          <p className="about-note">
            加载器图标（grass / forge / fabric / neoforge / quilt / optifine / legacyfabric /
            cleanroom / command / craft_table / chicken）与默认皮肤 steve.png，来自 HMCL 项目的
            图片资源，按原样复制、未作任何图像修改。
          </p>
          <dl className="about-kv">
            <AboutRow
              label="代码边界"
              value="未复制任何 HMCL 的 Java / JavaFX 业务源码；头像投影、图标读取等均由本项目独立实现"
            />
            <AboutRow
              label="功能参考"
              value="安装、启动、实例、账户与内容生态的功能面参考 HMCL，仅作行为与布局参考"
            />
            <AboutRow
              label="商标"
              value="Minecraft、各加载器与模组的名称与标识归其所有者；此处仅表示兼容性，不表示官方背书或隶属关系"
            />
          </dl>
          <div className="about-links">
            <a href={assetLicense} download="HMCL-ASSET-LICENSE.txt">
              图片素材许可证（GPLv3 全文）
            </a>
            <a href={assetAttribution} download="ASSET-ATTRIBUTION.txt">
              来源与附加条款
            </a>
          </div>
        </UICard>

        {/* 免责声明 */}
        <UICard as="section">
          <CardTitle icon="warning">免责声明</CardTitle>
          <p className="about-note">
            本项目不是 Mojang Studios 或 Microsoft 的官方产品，也未获得其授权或认可。
            启动器按 Mojang 官方清单在你本机下载与运行游戏文件，不修改、不重新分发游戏本体。
            Minecraft 及相关名称与素材的权利归各自所有者。
          </p>
        </UICard>


        {/* 服务条款入口（条款全文在独立页，避免关于页变成长文） */}
        <UICard as="section">
          <CardTitle icon="shield">服务条款</CardTitle>
          <p className="about-note">
            使用本启动器的完整条款——EULA 边界、第三方内容责任、无担保声明与底线——见
            <button
              type="button"
              className="link-button"
              onClick={() => navigate("terms")}
            >
              「Dendrite Launcher 服务条款」
            </button>
            页。
          </p>
        </UICard>
        {/* 遇到问题 */}
        <UICard as="section">
          <CardTitle icon="terminal">遇到问题时</CardTitle>
          <p className="about-note">
            游戏异常退出时，主页控制台保留了完整输出，并会标注命中的崩溃规则编号。
            把日志粘到「崩溃诊断」即可得到结论与原文证据行；安装与启动失败的原始输出同样在控制台里。
          </p>
          <div className="about-actions">
            <Button variant="outlined" icon="bug" onClick={() => navigateTo("crash")}>
              打开崩溃诊断
            </Button>
            <Button variant="text" icon="grid" onClick={() => navigateTo("instances")}>
              管理实例
            </Button>
          </div>
        </UICard>
      </div>
    </div>
  );
}
