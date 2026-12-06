import agplUrl from "../assets/licenses/AGPL-3.0.txt?url";
import brandPolicyUrl from "../assets/brand/BRAND.md?url";
import assetAttribution from "../assets/instance-icons/ATTRIBUTION.txt?url";
import assetLicense from "../assets/instance-icons/LICENSE.txt?url";
import {
  BUILD_PRESS_MS,
  BuildEasterEggContent,
  useLongPress,
} from "../assets/brand/easter-eggs";
import { DendriteBranch } from "../assets/brand/DendriteMotif";
import { formatBytes, getSystemInfo, type SystemInfo } from "../api";
import { APP_VERSION } from "../build-info";
import { Logo } from "../Logo";
import { navigate } from "../nav";
import { useStore } from "../state/store";
import { useTheme } from "../theme";
import { Card, PageShell } from "../design";
import { Button, CardTitle, Chip, IconButton, useDialog, useSnackbar } from "../ui";
import { useEffect, useState, type ReactNode } from "react";
import { t } from "../i18n";

/**
 * 关于页（一级页面）。
 *
 * 为什么单独成页而不是塞进设置：启动器版本、运行环境、数据目录、隐私边界、
 * 技术构成与第三方素材版权，是用户"想知道这个程序到底是什么"时一次性要看的
 * 内容，塞进设置标签里会被折叠掉一半。设置页只保留改动项，说明性内容集中到这里。
 *
 * 两条硬约束（见 `docs/FEATURES.md §8.1` 与 `docs/design/UI-DIAGNOSIS.md`）：
 *  1. **素材来源与版权声明必须保留**：加载器图标与默认皮肤来自 HMCL 的图片资源，
 *     不得因为"看起来像历史残留"就删掉。
 *  2. **不编造状态**：版本、协议、PID、平台信息只来自 Core 的握手结果与
 *     `GetSystemInfo`；拿不到就显示「—」或「未连接」，不写死一个好看的假值。
 */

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
  const { showDialog } = useDialog();
  const { appearance } = useTheme();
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
      ? core.protocol
        ? t("about.coreLineProtocol", { version: core.coreVersion, protocol: core.protocol })
        : t("about.coreLine", { version: core.coreVersion })
      : t("about.coreLineDisconnected"),
  );
  if (core?.running) lines.push(t("about.processPid12700", { pid: core.pid, port: core.port }));
  if (system) {
    lines.push(
      t("about.platformThreads", { osName: system.osName, osVersion: system.osVersion, cpuLogicalCores: system.cpuLogicalCores, value: formatBytes(system.totalMemoryBytes) }),
    );
  }
  const versionSummary = lines.join("\n");

  const copyChecked = async (text: string, label: string) => {
    if (await copyText(text)) notify(t("about.copiedToClipboard", { label: label }));
    else notify(t("about.copyFailedClipboardAccessIsn"), "error");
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

  // M7 彩蛋 2：长按版本号 3 秒 → 构建彩蛋面板（构建信息 + 品牌签名）。
  // 面板内容走 M7 的自定义面板（不是首次引导），开关关掉后钩子不再计时。
  const openBuildEasterEgg = () => {
    showDialog({
      title: t("easterEggs.buildTitle"),
      subtitle: t("easterEggs.buildSubtitle"),
      width: 420,
      children: (
        <BuildEasterEggContent coreVersion={core?.coreVersion} protocol={core?.protocol} />
      ),
      actions: [{ label: t("common.close"), variant: "filled", autoFocus: true }],
    });
  };
  const versionLongPress = useLongPress(
    appearance.easterEggs === "on",
    BUILD_PRESS_MS,
    openBuildEasterEgg,
  );

  return (
    <PageShell
      className="about-page"
      title={t("about.about")}
      subtitle={t("about.versionRuntimeEnvironmentDataBoundaries")}
    >
      <div className="about-grid">
        {/* 品牌主卡：品牌标记是「物品」，用草方块绿本体，不加 accent 底色 */}
        <Card className="span-2 about-hero">
          <div className="about-brand">
            <span className="about-mark" aria-hidden="true">
              <Logo size={56} />
            </span>
            <div className="about-title">
              <h2 className="about-title-name">Dendrite Launcher</h2>
              <div className="about-chips">
                {/* 长按 3 秒：构建彩蛋（默认开，设置 → 外观 → 彩蛋与幽默效果可关） */}
                <span data-about-version="" {...versionLongPress}>
                  <Chip icon="package" tone="primary">
                    <span className="mono tabular">v{APP_VERSION}</span>
                  </Chip>
                </span>
                <Chip icon="cpu">{t("about.ui")} {import.meta.env.DEV ? t("about.development") : t("about.productionBuild")}</Chip>
                <Chip icon={core?.running ? "check" : "warning"} tone={coreState}>
                  {t("about.core")} {core?.running ? t("about.connected") : t("about.disconnected")}
                </Chip>
              </div>
            </div>
          </div>

          <p className="about-intro">{t("about.heroIntro")}</p>

          {/* M7 品牌母题：同一套枝杈，三种状态（连接 / 加载 / 空态） */}
          <div
            data-brand-motif-showcase=""
            style={{
              display: "flex",
              flexWrap: "wrap",
              alignItems: "center",
              gap: "var(--ds-space-4)",
              marginTop: "var(--ds-space-3)",
            }}
          >
            {(
              [
                ["connection", t("about.motifConnection")],
                ["loading", t("about.motifLoading")],
                ["empty", t("about.motifEmpty")],
              ] as const
            ).map(([mode, label]) => (
              <span
                key={mode}
                style={{ display: "inline-flex", alignItems: "center", gap: "var(--ds-space-2)" }}
              >
                <DendriteBranch mode={mode} />
                <span className="muted">{label}</span>
              </span>
            ))}
          </div>
          <p className="about-note">{t("about.motifNote")}</p>

          <div className="about-actions">
            <Button icon="copy" onClick={() => void copyChecked(versionSummary, t("about.versionInfo"))}>
              {t("about.copyVersionInfo")}
            </Button>
            <Button variant="outlined" icon="bug" onClick={() => navigateTo("crash")}>
              {t("about.crashDiagnosis")}
            </Button>
          </div>
        </Card>

        {/* 版本与运行环境 */}
        <Card>
          <CardTitle icon="package">{t("about.versionRuntime")}</CardTitle>
          <dl className="about-kv">
            <AboutRow label={t("about.launcherVersion")} value={`v${APP_VERSION}`} mono />
            <AboutRow label={t("about.coreVersion")} value={core?.coreVersion ? core.coreVersion : t("about.disconnected")} mono />
            <AboutRow label={t("about.protocol")} value={core?.protocol || "—"} mono />
            <AboutRow
              label={t("about.coreProcess")}
              value={core?.running ? `PID ${core.pid} · 127.0.0.1:${core.port}` : t("about.notRunning")}
              mono
            />
            <AboutRow label={t("about.operatingSystem")} value={system ? `${system.osName} ${system.osVersion}` : "—"} />
            <AboutRow label={t("about.processor")} value={system ? t("about.threads", { cpuLogicalCores: system.cpuLogicalCores }) : "—"} />
            <AboutRow
              label={t("about.memory")}
              value={
                system
                  ? t("about.totalAvailable", { value: formatBytes(system.totalMemoryBytes), value2: formatBytes(system.freeMemoryBytes) })
                  : "—"
              }
            />
          </dl>
        </Card>

        {/* 数据目录 */}
        <Card>
          <CardTitle icon="folder">{t("about.dataDirectories")}</CardTitle>
          <div className="about-path">
            <span className="about-path-label">{t("about.configDirectory")}</span>
            <code className="about-path-value selectable" title={configRoot || "—"}>{configRoot || "—"}</code>
            <IconButton
              icon="copy"
              label={t("about.copyConfigDirectory")}
              size={16}
              disabled={!configRoot}
              onClick={() => void copyChecked(configRoot, t("about.configDirectory"))}
            />
          </div>
          <div className="about-path">
            <span className="about-path-label">{t("about.gameDirectory")}</span>
            <code className="about-path-value selectable">{gameDir || "—"}</code>
            <IconButton
              icon="copy"
              label={t("about.copyGameDirectory")}
              size={16}
              disabled={!gameDir}
              onClick={() => void copyChecked(gameDir, t("about.gameDirectory"))}
            />
          </div>
          <dl className="about-kv">
            <AboutRow
              label={t("about.directorySource")}
              value={core ? (core.gameDirectoryIsDefault ? t("about.platformDefault") : t("about.customLocation")) : "—"}
            />
            <AboutRow label={t("about.singleWriter")} value={core?.dataLockAcquired ? t("about.dataLockHeld") : t("about.dataLockNotHeld")} />
          </dl>
          <p className="about-note">
            {t("about.configAndGameFilesAre")} <code>.minecraft</code> {t("about.toReuseItsVersionsAnd")} <code>portable.txt</code> {t("about.nextToTheProgramEnables")}<code>{t("about.programDirDendriteData")}</code>{t("common.punctCloseParenPeriod")}
          </p>
        </Card>

        {/* 数据与隐私 */}
        <Card>
          <CardTitle icon="shield">{t("about.dataPrivacy")}</CardTitle>
          <p className="about-note">
            {t("about.instancesAccountsLogsAndSettings")}
          </p>
          <dl className="about-kv">
            <AboutRow label={t("about.gameAssets")} value={t("about.officialMojangManifestsBmclapiMirror")} />
            <AboutRow label={t("about.loaderMetadata")} value={t("about.fabricQuiltMetaForgeNeoforge")} />
            <AboutRow label={t("about.contentSources")} value={t("about.modrinthOfficialApiCurseforgeKeyless")} />
            <AboutRow label={t("about.accountAuthentication")} value={t("about.onlyContactsTheRelevantEndpoint")} />
          </dl>
        </Card>

        {/* 技术构成 */}
        <Card>
          <CardTitle icon="layers">{t("about.technology")}</CardTitle>
          <dl className="about-kv">
            <AboutRow label={t("about.shell")} value={t("about.rustTauri2WindowCore")} />
            <AboutRow label={t("about.core2")} value={t("about.techCoreValue")} />
            <AboutRow label={t("about.ui2")} value={t("about.react19TypescriptVite6")} />
            <AboutRow label={t("about.protocol2")} value={t("about.protoLauncherProtoAsThe")} />
            <AboutRow label={t("about.download")} value={t("about.parallelChunksResumableTransfersSha1")} />
            <AboutRow label={t("about.crashDiagnosis")} value={t("about.crashTreeV1RuleTree")} />
          </dl>
          {core && core.capabilities.length > 0 && (
            <div className="chip-wrap">
              {core.capabilities.map((capability) => (
                <span key={capability} className="chip mono">
                  {capability}
                </span>
              ))}
            </div>
          )}
        </Card>

        {/* 开源许可：默认折叠全文，但许可名称与义务必须始终可见 */}
        <Card className="span-2">
          <CardTitle icon="shield">{t("about.openSourceLicense")}</CardTitle>
          <dl className="about-kv">
            <AboutRow
              label={t("about.applicationCode")}
              value={t("about.gnuAfferoGeneralPublicLicense")}
            />
            <AboutRow label={t("about.youMay")} value={t("about.runStudyModifyAndRedistribute")} />
            <AboutRow
              label={t("about.distributionDuty")}
              value={t("about.whenDistributingTheProgramOr")}
            />
            <AboutRow
              label={t("about.assetLicense")}
              value={t("about.gnuGplV3WithUpstream")}
            />
            <AboutRow label={t("about.assetCopyright")} value="Copyright (C) huangyuhui and contributors" />
            {/* M7 许可：代码 AGPL-3.0；品牌资产 ARR（详见仓库 BRAND.md） */}
            <AboutRow label={t("about.brandAssets")} value={t("about.brandAssetsLicense")} />
          </dl>

          <div className="about-actions">
            <Button
              variant="outlined"
              icon="info"
              aria-expanded={licenseOpen}
              onClick={() => void toggleLicense()}
            >
              {licenseOpen ? t("about.hideFullLicense") : t("about.readFullLicenseText")}
            </Button>
            <a className="about-link" href={agplUrl} download="DENDRITE-AGPL-3.0.txt">
              {t("about.downloadAgpl30Text")}
            </a>
            <a className="about-link" href={brandPolicyUrl} download="BRAND.md">
              {t("about.brandPolicy")}
            </a>
          </div>

          {licenseOpen && (
            <div className="about-license">
              <div className="about-license-head">
                <span>{t("about.gnuAfferoGeneralPublicLicense2")}</span>
              </div>
              {licenseError ? (
                <p className="about-note">{t("about.couldnTLoadTheFull")}</p>
              ) : licenseText === null ? (
                <p className="about-note">{t("about.loadingFullLicenseText")}</p>
              ) : (
                <pre className="about-license-text selectable scrollbar-slim" tabIndex={0}>
                  {licenseText}
                </pre>
              )}
            </div>
          )}
        </Card>

        {/* 素材来源与致谢：这一段不得删除（GPLv3 要求保留已展示的版权声明） */}
        <Card className="span-2">
          <CardTitle icon="image">{t("about.assetSourcesCredits")}</CardTitle>
          <p className="about-note">
            {t("about.theLoaderIconsGrassForge")}
          </p>
          <dl className="about-kv">
            <AboutRow
              label={t("about.codeBoundary")}
              value={t("about.noHmclJavaJavafxBusiness")}
            />
            <AboutRow
              label={t("about.featureReference")}
              value={t("about.installLaunchInstanceAccountAnd")}
            />
            <AboutRow
              label={t("about.trademarks")}
              value={t("about.minecraftLoaderAndModNames")}
            />
          </dl>
          <div className="about-links">
            <a href={assetLicense} download="HMCL-ASSET-LICENSE.txt">
              {t("about.imageAssetLicenseFullGplv3")}
            </a>
            <a href={assetAttribution} download="ASSET-ATTRIBUTION.txt">
              {t("about.sourcesAdditionalTerms")}
            </a>
          </div>
        </Card>

        {/* 免责声明 */}
        <Card>
          <CardTitle icon="warning">{t("about.disclaimer")}</CardTitle>
          <p className="about-note">
            {t("about.thisProjectIsNotAn")}
          </p>
        </Card>

        {/* 服务条款入口（条款全文在独立页，避免关于页变成长文） */}
        <Card>
          <CardTitle icon="shield">{t("about.termsOfService")}</CardTitle>
          <p className="about-note">
            {t("about.theFullTermsForUsing")}
            <button type="button" className="link-button" onClick={() => navigate("terms")}>
              {t("about.dendriteLauncherTermsOfService")}
            </button>
            {t("about.page")}
          </p>
        </Card>

        {/* 遇到问题 */}
        <Card className="span-2">
          <CardTitle icon="terminal">{t("about.whenSomethingGoesWrong")}</CardTitle>
          <p className="about-note">
            {t("about.whenTheGameExitsUnexpectedly")}
          </p>
          <div className="about-actions">
            <Button variant="outlined" icon="bug" onClick={() => navigateTo("crash")}>
              {t("about.openCrashDiagnosis")}
            </Button>
            <Button variant="text" icon="grid" onClick={() => navigateTo("instances")}>
              {t("about.manageInstances")}
            </Button>
          </div>
        </Card>
      </div>
    </PageShell>
  );
}
