import { useEffect, useMemo, useState } from "react";
import {
  createInstance,
  formatBytes,
  formatEta,
  formatSpeed,
  installGame,
  installLoader,
  listGameVersions,
  loaderLabel,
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

/** 下载页点「安装」时把版本号放这里，安装页读它做预选。 */
export const INSTALL_VERSION_KEY = "dendrite.installVersion";

type Scope = "release" | "all" | "archaeology";

const STAGE_LABELS: Record<string, string> = {
  resolving: "解析元数据",
  resolvingDependencies: "解析依赖",
  downloading: "下载文件",
  verifying: "校验文件",
  extractingNatives: "解压本地库",
  runningInstaller: "运行安装器",
  patching: "写入版本配置",
  finalizing: "收尾",
  completed: "完成",
  failed: "失败",
  cancelled: "已取消",
};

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
  const [versions, setVersions] = useState<GameVersion[] | null>(null);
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
  const [summary, setSummary] = useState<InstallSummary | null>(null);

  const includeSnapshots = scope !== "release";

  useEffect(() => {
    let alive = true;
    setVersions(null);
    setLoadError("");
    void listGameVersions(includeSnapshots, 0)
      .then(([list]) => {
        if (alive) setVersions(list);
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
      notify("先选一个游戏版本", "error");
      return;
    }
    setFailure("");
    setSummary(null);
    setTransfer(null);
    setRunning(true);
    setStage("resolving");
    setProgress(0);
    setMessage("正在准备…");

    try {
      let instanceId = targetId;
      if (mode === "new") {
        const created = await createInstance(name.trim() || selected, selected, memory);
        instanceId = created.instanceId;
        await reloadInstances();
        selectInstance(instanceId);
      } else if (instanceId === "") {
        notify("先选一个目标实例", "error");
        setRunning(false);
        return;
      }

      const onEvent = (event: InstallEvent) => {
        if (event.kind === "error") {
          setFailure(event.errorMessage ?? "安装失败");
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
            notify("安装完成");
            void reloadInstances();
          } else {
            setFailure("安装未完成");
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
        setFailure("没能启动安装任务");
        setRunning(false);
      }
    } catch (error) {
      setFailure(String(error));
      setRunning(false);
    }
  };

  const percent = Math.round(progress * 100);
  const stageLabel = STAGE_LABELS[stage] ?? (stage !== "" ? stage : "准备中");
  const currentFile = transfer?.currentFile ?? (message !== "" ? message : "准备中…");
  const targetName =
    mode === "new"
      ? `新实例「${name.trim() || selected || "未选版本"}」`
      : instances.find((instance) => instance.instanceId === targetId)?.name ?? "未选目标实例";

  return (
    <PageShell
      className="install-page"
      title="安装游戏"
      subtitle="选版本 → 选加载器（可指定加载器版本）→ 选目标 → 开始。原版会随任何加载器一起装好。"
      actions={
        <Button variant="text" icon="chevronLeft" onClick={() => navigate("download")}>
          返回资源下载
        </Button>
      }
    >
      <div className="install-layout">
        {/* 左：版本列表 */}
        <section className="install-versions" aria-label="游戏版本">
          <SectionHeader
            title="游戏版本"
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
                { value: "release", label: "正式版" },
                { value: "all", label: "含快照" },
                { value: "archaeology", label: "考古版本" },
              ]}
            />
            <label className="content-search">
              <Icon name="search" size={16} />
              <input
                placeholder="搜索版本号…"
                value={query}
                onChange={(event) => setQuery(event.target.value)}
                aria-label="搜索游戏版本"
              />
            </label>
          </div>

          <div className="install-version-list">
            {loadError !== "" ? (
              <ErrorState
                title="版本清单读取失败"
                message="没能拿到游戏版本清单。先重试；仍失败时检查网络与代理设置。"
                detail={loadError}
                onRetry={() => setAttempt((value) => value + 1)}
                retryLabel="重新读取"
              />
            ) : versions === null ? (
              <LoadingState label="正在读取版本清单…" rows={4} />
            ) : filtered.length === 0 ? (
              <EmptyState
                title="没有匹配的版本"
                description={
                  query !== ""
                    ? `没有版本号包含「${query}」的条目；换个关键词，或放宽到其它视图。`
                    : "当前视图下没有可展示的版本。"
                }
                action={
                  <Button
                    variant="outlined"
                    onClick={() => {
                      setQuery("");
                      setScope(scope === "archaeology" ? "all" : "release");
                    }}
                  >
                    换一个视图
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
                      ? new Date(version.releasedAtMs).toLocaleDateString("zh-CN")
                      : "—"}
                  </span>
                </button>
              ))
            )}
          </div>

          <div className="install-versions-foot">
            {versions === null || loadError !== "" || filtered.length === 0
              ? " "
              : `共 ${filtered.length} 个版本${filtered.length > 300 ? " · 显示前 300 个" : ""}`}
          </div>
        </section>

        {/* 右：配置 + 动作 dock */}
        <aside className="install-config" aria-label="安装配置">
          <div className="install-config-scroll">
            <Card title="安装目标">
              <div className="install-fields">
                <Segmented
                  value={mode}
                  onChange={(value) => setMode(value)}
                  options={[
                    { value: "new", label: "新建实例" },
                    { value: "existing", label: "装入现有实例", disabled: instances.length === 0 },
                  ]}
                />
                {mode === "new" ? (
                  <>
                    <TextField
                      label="实例名称"
                      value={name}
                      placeholder={selected || "例如：1.20.1 生存"}
                      onChange={(event) => setName(event.target.value)}
                    />
                    <TextField
                      label="最大内存（MB）"
                      value={String(memory)}
                      inputMode="numeric"
                      onChange={(event) =>
                        setMemory(Number(event.target.value.replace(/\D/g, "")) || 2048)
                      }
                      hint="装完可以在实例设置里再改"
                    />
                  </>
                ) : (
                  <Select
                    label="目标实例"
                    value={targetId}
                    onChange={(event) => setTargetId(event.target.value)}
                  >
                    {instances.map((instance) => (
                      <option key={instance.instanceId} value={instance.instanceId}>
                        {instance.name}（{instance.gameVersion}
                        {instance.loader !== "vanilla" ? ` · ${loaderLabel(instance.loader)}` : ""}）
                      </option>
                    ))}
                  </Select>
                )}
              </div>
            </Card>

            <Card title="加载器与版本">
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
                  <span>先在左侧选一个游戏版本，这里会列出该版本支持的加载器与加载器版本。</span>
                </p>
              )}
            </Card>
          </div>

          {/* 动作 dock：主操作 + 进度永远在首屏 */}
          <div className="install-dock">
            {running ? (
              <div className="install-progress" aria-live="polite">
                <div className="install-progress-head">
                  <span className="install-progress-stage">{stageLabel}</span>
                  <span className="install-progress-pct">{`${percent}%`}</span>
                </div>
                <ProgressBar value={percent} />
                <div className="install-progress-meta">
                  <span>{`剩余 ${transfer ? formatEta(transfer.etaSeconds) : "—"}`}</span>
                  <span>
                    {transfer
                      ? `${formatBytes(transfer.bytesReceived)} / ${formatBytes(transfer.bytesTotal)}`
                      : "等待进度数据"}
                  </span>
                  <span>{transfer ? `${formatSpeed(transfer.bytesPerSecond)}` : ""}</span>
                  <span>
                    {transfer
                      ? `${transfer.filesCompleted}/${transfer.filesTotal} 个文件`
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
                  {`安装失败：${failure}。已下载的文件会保留，检查网络或镜像后重试。`}
                </span>
              </div>
            ) : summary !== null ? (
              <div className="banner banner-success">
                <Icon name="check" size={16} />
                <span>
                  {`安装完成 · ${formatBytes(summary.totalDownloadedBytes)} · ${(
                    summary.elapsedMs / 1000
                  ).toFixed(1)} 秒`}
                  {summary.warnings.length > 0 ? ` · ${summary.warnings.length} 条警告` : ""}
                </span>
              </div>
            ) : (
              <div className="install-dock-row">
                <div className="install-dock-info">
                  <span className="install-dock-title">
                    {selected !== "" ? (
                      <>
                        {"将安装 "}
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
                      "先在左侧选择一个游戏版本"
                    )}
                  </span>
                  <span className="install-dock-sub">
                    {selected !== ""
                      ? `${targetName} · ${loader === "vanilla" ? "原版" : "原版会一起装好"} · 最大内存 ${memory} MB`
                      : "选好后这里会显示安装摘要，动作按钮只保留一个。"}
                  </span>
                </div>
              </div>
            )}

            <div className="install-dock-row">
              <span className="install-dock-sub">
                {running
                  ? "安装过程中可以切到别的页面，回来还能看到进度。"
                  : "文件全部来自官方源与镜像，逐个校验。"}
              </span>
              {running ? (
                <Button variant="filled" icon="download" loading disabled>
                  安装中…
                </Button>
              ) : failure !== "" ? (
                <Button variant="filled" icon="refresh" onClick={() => void install()}>
                  重试安装
                </Button>
              ) : summary !== null ? (
                <Button
                  variant="outlined"
                  icon="grid"
                  onClick={() => navigate("instances")}
                >
                  查看实例
                </Button>
              ) : (
                <Button
                  variant="filled"
                  icon="download"
                  disabled={selected === ""}
                  onClick={() => void install()}
                >
                  开始安装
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
  if (version.lost) return "已失传";
  if (version.eraLabel !== "") return version.eraLabel;
  if (version.kind === "release") return "正式版";
  if (version.kind === "snapshot") return "快照";
  return "旧版";
}
