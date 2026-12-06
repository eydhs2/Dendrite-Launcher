import { useEffect, useMemo, useState } from "react";
import {
  createInstance,
  formatBytes,
  formatEta,
  formatSpeed,
  installGame,
  installLoader,
  loadGameVersions,
  loaderLabel,
  peekGameVersions,
  type FileTransfer,
  type GameVersion,
  type InstallEvent,
  type InstallSummary,
} from "../api";
import { Icon } from "../icons";
import { navigate } from "../nav";
import { useStore } from "../state/store";
import { Button, ProgressBar, Segmented, Select, TextField, useSnackbar } from "../ui";
import {
  Card,
  EmptyState,
  ErrorState,
  LoadingState,
  PageShell,
  SectionHeader,
} from "../design";
import { LoaderPicker } from "../LoaderPicker";
import { formatDate, t, type MessageKey } from "../i18n";
import { CopyDiagnosticsButton, describeCoreError } from "../i18n/errors";

/** 下载页点「安装」时把版本号放这里，安装页读它做预选。 */
export const INSTALL_VERSION_KEY = "dendrite.installVersion";

type Scope = "release" | "all" | "archaeology";

/** 安装阶段 → 文案 key（模块级常量存 key，渲染期用 stageLabel 取当前语言）。 */
const STAGE_LABELS: Record<string, MessageKey> = {
  resolving: "install.stageResolving",
  resolvingDependencies: "install.stageResolvingDependencies",
  downloading: "install.stageDownloading",
  verifying: "install.stageVerifyingFiles",
  extractingNatives: "install.stageExtracting",
  runningInstaller: "install.stageInstaller",
  patching: "install.stagePatching",
  finalizing: "install.stageFinalizing",
  completed: "install.stageCompleted",
  failed: "install.stageFailed",
  cancelled: "install.stageCancelled",
};

/** 阶段名 → 当前语言文案；未知阶段原样显示（不隐藏信息）。 */
function stageLabel(stage: string): string {
  const key = STAGE_LABELS[stage];
  return key ? t(key) : stage !== "" ? stage : t("install.stagePreparing");
}

/**
 * 安装游戏（独立页面）。
 *
 * 布局：左「游戏版本」列表（自己滚）+ 右「安装目标 / 加载器 / 动作 dock」。
 * 页面占满内容区高度，动作 dock 固定在右栏底部——主操作永远在首屏，
 * 不再像旧版那样埋在版本列表的折叠线下。
 */
export default function InstallGame() {
  const notify = useSnackbar();
  const { instances, reloadInstances, selectInstance } = useStore();

  const [scope, setScope] = useState<Scope>("release");
  const [query, setQuery] = useState("");
  // 首帧直接用内存缓存（切页回来/二次进入不出现"正在读取"白屏）；随后后台刷新
  const [versions, setVersions] = useState<GameVersion[] | null>(
    () => peekGameVersions(false, 0)?.versions ?? null,
  );
  const [loadError, setLoadError] = useState("");
  const [attempt, setAttempt] = useState(0);
  const [selected, setSelected] = useState<string>(
    () => sessionStorage.getItem(INSTALL_VERSION_KEY) ?? "",
  );

  const [mode, setMode] = useState<"new" | "existing">("new");
  const [name, setName] = useState("");
  const [targetId, setTargetId] = useState(instances[0]?.instanceId ?? "");
  const [memory, setMemory] = useState(4096);
  const [loader, setLoader] = useState("vanilla");
  const [loaderVersion, setLoaderVersion] = useState("");

  const [running, setRunning] = useState(false);
  const [stage, setStage] = useState("");
  const [progress, setProgress] = useState(0);
  const [transfer, setTransfer] = useState<FileTransfer | null>(null);
  const [message, setMessage] = useState("");
  const [failure, setFailure] = useState("");
  const [failureCode, setFailureCode] = useState<string | null>(null);
  const [summary, setSummary] = useState<InstallSummary | null>(null);

  const includeSnapshots = scope !== "release";

  useEffect(() => {
    let alive = true;
    // 换口径（正式版/含快照）时先看同口径缓存：有就立即渲染，没有才骨架
    setVersions(peekGameVersions(includeSnapshots, 0)?.versions ?? null);
    setLoadError("");
    void loadGameVersions(includeSnapshots, 0, { force: attempt > 0 })
      .then((next) => {
        if (alive) setVersions(next.versions);
      })
      .catch((error) => {
        if (!alive) return;
        setLoadError(String(error));
        setVersions([]);
      });
    return () => {
      alive = false;
    };
  }, [includeSnapshots, attempt]);

  const filtered = useMemo(() => {
    if (!versions) return [];
    const scoped =
      scope === "archaeology" ? versions.filter((version) => version.era !== "") : versions;
    const keyword = query.trim().toLowerCase();
    if (!keyword) return scoped;
    return scoped.filter(
      (version) =>
        version.id.toLowerCase().includes(keyword) ||
        version.eraLabel.toLowerCase().includes(keyword) ||
        version.notes.toLowerCase().includes(keyword),
    );
  }, [versions, query, scope]);

  useEffect(() => {
    if (selected !== "" && name === "") setName(selected);
  }, [selected, name]);

  useEffect(() => {
    if (targetId === "" && instances[0]) setTargetId(instances[0].instanceId);
  }, [instances, targetId]);

  const install = async () => {
    if (selected === "") {
      notify(t("install.selectAGameVersionFirst"), "error");
      return;
    }
    setFailure("");
    setFailureCode(null);
    setSummary(null);
    setTransfer(null);
    setRunning(true);
    setStage("resolving");
    setProgress(0);
    setMessage(t("install.preparing2"));

    try {
      let instanceId = targetId;
      if (mode === "new") {
        const created = await createInstance(name.trim() || selected, selected, memory);
        instanceId = created.instanceId;
        await reloadInstances();
        selectInstance(instanceId);
      } else if (instanceId === "") {
        notify(t("install.selectATargetInstanceFirst"), "error");
        setRunning(false);
        return;
      }

      const onEvent = (event: InstallEvent) => {
        if (event.kind === "error") {
          setFailureCode(event.errorCode);
          setFailure(event.errorMessage ?? t("install.installFailed2"));
          setRunning(false);
          return;
        }
        if (event.kind === "summary") {
          setRunning(false);
          if (event.summary?.success) {
            setProgress(1);
            setStage("completed");
            setTransfer(null);
            setSummary(event.summary);
            notify(t("install.installed"));
            void reloadInstances();
          } else {
            setFailure(t("install.installIncomplete"));
          }
          return;
        }
        setStage(event.stage);
        setProgress(event.overallProgress);
        if (event.message !== null) setMessage(event.message);
        if (event.transfer !== null) setTransfer(event.transfer);
      };

      const taskId =
        loader === "vanilla"
          ? await installGame(instanceId, selected, onEvent)
          : await installLoader(instanceId, selected, loader, onEvent, {
              loaderVersion,
              installGameFirst: true,
            });
      if (!taskId) {
        setFailure(t("install.couldnTStartTheInstall"));
        setRunning(false);
      }
    } catch (error) {
      setFailure(String(error));
      setRunning(false);
    }
  };

  const percent = Math.round(progress * 100);
  const currentStageLabel = stageLabel(stage);
  const currentFile = transfer?.currentFile ?? (message !== "" ? message : t("install.preparing"));
  const targetName =
    mode === "new"
      ? t("install.newInstanceName", {
          name: name.trim() || selected || t("install.unspecifiedVersion"),
        })
      : instances.find((instance) => instance.instanceId === targetId)?.name ?? t("install.noTargetInstanceSelected");

  return (
    <PageShell
      className="install-page"
      title={t("install.installGame")}
      subtitle={t("install.pickAVersionAndLoader")}
      actions={
        <Button variant="text" icon="chevronLeft" onClick={() => navigate("download")}>
          {t("install.backToDownloads")}
        </Button>
      }
    >
      <div className="install-layout">
        {/* 左：版本列表 */}
        <section className="install-versions" aria-label={t("install.gameVersion")}>
          <SectionHeader
            title={t("install.gameVersion")}
            count={versions === null ? "…" : filtered.length}
            actions={
              selected !== "" ? (
                <span className="chip chip-primary mono">{selected}</span>
              ) : undefined
            }
          />

          <div className="install-versions-head">
            <Segmented<Scope>
              value={scope}
              onChange={(value) => setScope(value)}
              options={[
                { value: "release", label: t("install.releases") },
                { value: "all", label: t("install.withSnapshots") },
                { value: "archaeology", label: t("install.archaeology") },
              ]}
            />
            <label className="content-search">
              <Icon name="search" size={16} />
              <input
                placeholder={t("install.searchVersions")}
                value={query}
                onChange={(event) => setQuery(event.target.value)}
                aria-label={t("install.searchGameVersions")}
              />
            </label>
          </div>

          <div className="install-version-list">
            {loadError !== "" ? (
              <ErrorState
                title={t("install.couldnTLoadTheVersion")}
                message={t("install.couldnTGetTheVersion")}
                detail={loadError}
                onRetry={() => setAttempt((value) => value + 1)}
                retryLabel={t("install.reload")}
              />
            ) : versions === null ? (
              <LoadingState label={t("install.loadingVersionList")} rows={4} />
            ) : filtered.length === 0 ? (
              <EmptyState
                title={t("install.noMatchingVersions")}
                description={
                  query !== ""
                    ? t("install.noVersionsContainTryAnother", { query: query })
                    : t("install.noVersionsToShowIn")
                }
                action={
                  <Button
                    variant="outlined"
                    onClick={() => {
                      setQuery("");
                      setScope(scope === "archaeology" ? "all" : "release");
                    }}
                  >
                    {t("install.switchView")}
                  </Button>
                }
              />
            ) : (
              filtered.slice(0, 300).map((version) => (
                <button
                  key={version.id}
                  type="button"
                  className={`install-version-row${selected === version.id ? " selected" : ""}`}
                  onClick={() => {
                    setSelected(version.id);
                    setFailure("");
                    setFailureCode(null);
                    setSummary(null);
                  }}
                  disabled={version.lost}
                >
                  <span className="install-version-id">{version.id}</span>
                  <span className="install-version-kind">
                    <span className={versionKindClass(version)}>{versionKindLabel(version)}</span>
                  </span>
                  <span className="install-version-java">
                    {version.javaMajor > 0 ? (
                      <span className="version-java">Java {version.javaMajor}</span>
                    ) : (
                      <span className="version-java-empty">—</span>
                    )}
                  </span>
                  <span className="install-version-date">
                    {version.releasedAtMs > 0
                  ? formatDate(version.releasedAtMs)
                      : "—"}
                  </span>
                </button>
              ))
            )}
          </div>

          <div className="install-versions-foot">
            {versions === null || loadError !== "" || filtered.length === 0
              ? " "
              : t("install.versionCount", { count: filtered.length }) +
                (filtered.length > 300 ? t("install.versionCountTruncated") : "")}
          </div>
        </section>

        {/* 右：配置 + 动作 dock */}
        <aside className="install-config" aria-label={t("install.installSettings")}>
          <div className="install-config-scroll">
            <Card title={t("install.installTarget")}>
              <div className="install-fields">
                <Segmented
                  value={mode}
                  onChange={(value) => setMode(value)}
                  options={[
                    { value: "new", label: t("install.newInstance") },
                    { value: "existing", label: t("install.existingInstance"), disabled: instances.length === 0 },
                  ]}
                />
                {mode === "new" ? (
                  <>
                    <TextField
                      label={t("install.instanceName")}
                      value={name}
                      placeholder={selected || t("install.eG1201")}
                      onChange={(event) => setName(event.target.value)}
                    />
                    <TextField
                      label={t("install.maxMemoryMb")}
                      value={String(memory)}
                      inputMode="numeric"
                      onChange={(event) =>
                        setMemory(Number(event.target.value.replace(/\D/g, "")) || 2048)
                      }
                      hint={t("install.youCanChangeThisLater")}
                    />
                  </>
                ) : (
                  <Select
                    label={t("install.targetInstance")}
                    value={targetId}
                    onChange={(event) => setTargetId(event.target.value)}
                  >
                    {instances.map((instance) => (
                      <option key={instance.instanceId} value={instance.instanceId}>
                        {instance.name}
                        {t("common.punctOpenParen")}
                        {instance.gameVersion}
                        {instance.loader !== "vanilla" ? ` · ${loaderLabel(instance.loader)}` : ""}
                        {t("common.punctCloseParen")}
                      </option>
                    ))}
                  </Select>
                )}
              </div>
            </Card>

            <Card title={t("install.loaderVersion")}>
              {selected !== "" ? (
                <LoaderPicker
                  minecraftVersion={selected}
                  value={loader}
                  version={loaderVersion}
                  onChange={(loaderId, version) => {
                    setLoader(loaderId);
                    setLoaderVersion(version);
                  }}
                />
              ) : (
                <p className="install-hint">
                  <Icon name="layers" size={16} />
                  <span>{t("install.selectAGameVersionOn")}</span>
                </p>
              )}
            </Card>
          </div>

          {/* 动作 dock：主操作 + 进度永远在首屏 */}
          <div className="install-dock">
            {running ? (
              <div className="install-progress" aria-live="polite">
                <div className="install-progress-head">
                <span className="install-progress-stage">{currentStageLabel}</span>
                  <span className="install-progress-pct">{`${percent}%`}</span>
                </div>
                <ProgressBar value={percent} />
                <div className="install-progress-meta">
                  <span>{t("install.left", { value: transfer ? formatEta(transfer.etaSeconds) : "—" })}</span>
                  <span>
                    {transfer
                      ? `${formatBytes(transfer.bytesReceived)} / ${formatBytes(transfer.bytesTotal)}`
                      : t("install.waitingForProgress")}
                  </span>
                  <span>{transfer ? `${formatSpeed(transfer.bytesPerSecond)}` : ""}</span>
                  <span>
                    {transfer
                      ? t("install.files", { filesCompleted: transfer.filesCompleted, filesTotal: transfer.filesTotal })
                      : ""}
                  </span>
                </div>
                <div className="install-progress-file" title={transfer?.currentFileUrl ?? ""}>
                  {currentFile}
                </div>
              </div>
            ) : failure !== "" ? (
              <div className="banner banner-error">
                <Icon name="error" size={16} />
                <span>
                  {t("install.installFailedDownloadedFilesAre", {
                    failure: describeCoreError(failureCode) ?? failure,
                  })}
                  <CopyDiagnosticsButton code={failureCode} message={failure} />
                </span>
              </div>
            ) : summary !== null ? (
              <div className="banner banner-success">
                <Icon name="check" size={16} />
                <span>
                  {t("install.installedS2", { value: formatBytes(summary.totalDownloadedBytes), value2: (
                    summary.elapsedMs / 1000
                  ).toFixed(1) })}
                  {summary.warnings.length > 0 ? t("install.warnings", { length: summary.warnings.length }) : ""}
                </span>
              </div>
            ) : (
              <div className="install-dock-row">
                <div className="install-dock-info">
                  <span className="install-dock-title">
                    {selected !== "" ? (
                      <>
                        {t("install.willInstall")}
                        <span className="mono">{selected}</span>
                        {loader !== "vanilla" && (
                          <>
                            {" + "}
                            <span className="mono">
                              {loaderLabel(loader)}
                              {loaderVersion !== "" ? ` ${loaderVersion}` : ""}
                            </span>
                          </>
                        )}
                      </>
                    ) : (
                      t("install.selectAGameVersionOn2")
                    )}
                  </span>
                  <span className="install-dock-sub">
                    {selected !== ""
                      ? t(
                          loader === "vanilla" ? "install.summaryVanilla" : "install.summaryWithLoader",
                          { target: targetName, memory },
                        )
                      : t("install.theInstallSummaryAppearsHere")}
                  </span>
                </div>
              </div>
            )}

            <div className="install-dock-row">
              <span className="install-dock-sub">
                {running
                  ? t("install.youCanSwitchPagesDuring")
                  : t("install.allFilesComeFromOfficial")}
              </span>
              {running ? (
                <Button variant="filled" icon="download" loading disabled>
                  {t("install.installing")}
                </Button>
              ) : failure !== "" ? (
                <Button variant="filled" icon="refresh" onClick={() => void install()}>
                  {t("install.retryInstall")}
                </Button>
              ) : summary !== null ? (
                <Button
                  variant="outlined"
                  icon="grid"
                  onClick={() => navigate("instances")}
                >
                  {t("install.viewInstance")}
                </Button>
              ) : (
                <Button
                  variant="filled"
                  icon="download"
                  disabled={selected === ""}
                  onClick={() => void install()}
                >
                  {t("install.startInstall")}
                </Button>
              )}
            </div>
          </div>
        </aside>
      </div>
    </PageShell>
  );
}

/** 分级徽标：失传用危险色（状态），考古/正式版/快照用中性底。 */
function versionKindClass(version: GameVersion): string {
  if (version.lost) return "version-kind kind-lost";
  if (version.era !== "") return "version-kind kind-legacy";
  if (version.kind === "release") return "version-kind kind-release";
  if (version.kind === "snapshot") return "version-kind kind-snapshot";
  return "version-kind kind-legacy";
}

function versionKindLabel(version: GameVersion): string {
  if (version.lost) return t("install.lost");
  if (version.eraLabel !== "") return version.eraLabel;
  if (version.kind === "release") return t("install.releases");
  if (version.kind === "snapshot") return t("install.snapshot");
  return t("install.old");
}
