import { useEffect, useMemo, useState } from "react";
import {
  createInstance,
  installGame,
  installLoader,
  listGameVersions,
  loaderLabel,
  type GameVersion,
  type InstallEvent,
} from "../api";
import { Icon } from "../icons";
import { navigate } from "../nav";
import { useStore } from "../state/store";
import {
  Badge,
  Button,
  Card,
  CardTitle,
  EmptyState,
  ProgressBar,
  Segmented,
  Skeleton,
  TextField,
  useSnackbar,
} from "../ui";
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
 * 为什么从对话框改成独立页面：装一次游戏要选版本、选加载器、选加载器版本、
 * 选目标实例，还要看着几十上百个文件下载——四步塞进一个 560px 的对话框里，
 * 稍微一晃神就点歪了，而且没有任何地方能显示"装到哪一步了"。
 * 页面化之后这些全部平铺，进度也能留得住。
 */
export default function InstallGame() {
  const notify = useSnackbar();
  const { instances, reloadInstances, selectInstance } = useStore();

  const [scope, setScope] = useState<Scope>("release");
  const [query, setQuery] = useState("");
  const [versions, setVersions] = useState<GameVersion[] | null>(null);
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
  const [message, setMessage] = useState("");
  const [failure, setFailure] = useState("");

  const includeSnapshots = scope !== "release";

  useEffect(() => {
    setVersions(null);
    void listGameVersions(includeSnapshots, 0)
      .then(([list]) => setVersions(list))
      .catch((error) => {
        notify(`获取版本清单失败：${String(error)}`, "error");
        setVersions([]);
      });
  }, [includeSnapshots, notify]);

  const filtered = useMemo(() => {
    if (!versions) return [];
    const scoped = scope === "archaeology" ? versions.filter((version) => version.era !== "") : versions;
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
    if (selected && !name) setName(selected);
  }, [selected, name]);

  const install = async () => {
    if (!selected) {
      notify("先选一个游戏版本", "error");
      return;
    }
    setFailure("");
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
      } else if (!instanceId) {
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
            setMessage("安装完成，可以回主页启动了");
            notify("安装完成");
            void reloadInstances();
          } else {
            setFailure("安装未完成");
          }
          return;
        }
        setStage(event.stage);
        setProgress(event.overallProgress);
        setMessage(event.message ?? "");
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

  const loaderTitle = loader === "vanilla" ? "原版" : loaderLabel(loader);

  return (
    <div className="page install-page">
      <header className="page-header">
        <div>
          <h1>安装游戏</h1>
          <p className="page-subtitle">
            选版本 → 选加载器（可指定加载器版本）→ 选目标 → 开始。原版会随任何加载器一起装好。
          </p>
        </div>
        <div className="page-actions">
          <Button variant="text" icon="chevronLeft" onClick={() => navigate("download")}>
            返回资源下载
          </Button>
        </div>
      </header>

      <div className="install-layout">
        {/* 左：版本列表 */}
        <section className="install-versions panel">
          <div className="install-versions-head">
            <Segmented<Scope>
              value={scope}
              onChange={setScope}
              options={[
                { value: "release", label: "正式版" },
                { value: "all", label: "含快照" },
                { value: "archaeology", label: "考古版本" },
              ]}
            />
            <label className="content-search">
              <Icon name="search" size={15} />
              <input
                placeholder="搜索版本号…"
                value={query}
                onChange={(event) => setQuery(event.target.value)}
                aria-label="搜索游戏版本"
              />
            </label>
          </div>

          <div className="install-version-list scrollbar-slim">
            {versions === null && <Skeleton height={260} />}
            {versions !== null && filtered.length === 0 && (
              <EmptyState icon="search" title="没有匹配的版本" />
            )}
            {filtered.slice(0, 300).map((version) => (
              <button
                key={version.id}
                type="button"
                className={`install-version-row${selected === version.id ? " selected" : ""}${
                  version.lost ? " version-lost" : ""
                }`}
                onClick={() => {
                  if (version.lost) return;
                  setSelected(version.id);
                  setName(version.id);
                }}
                disabled={version.lost}
              >
                <span className="install-version-id">{version.id}</span>
                <span
                  className={
                    version.lost
                      ? "version-kind kind-lost"
                      : version.era
                        ? "version-kind kind-legacy"
                        : `version-kind kind-${version.kind}`
                  }
                >
                  {version.lost
                    ? "已失传"
                    : version.eraLabel ||
                      (version.kind === "release" ? "正式版" : version.kind === "snapshot" ? "快照" : "旧版")}
                </span>
                {version.javaMajor > 0 && <span className="version-java">Java {version.javaMajor}</span>}
                <span className="muted install-version-date">
                  {version.releasedAtMs > 0 ? new Date(version.releasedAtMs).toLocaleDateString() : "—"}
                </span>
              </button>
            ))}
          </div>
        </section>

        {/* 右：配置 + 进度 */}
        <section className="install-config">
          <Card>
            <CardTitle icon="package">
              安装目标 {selected && <Badge tone="primary">{selected}</Badge>}
            </CardTitle>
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
                  onChange={(event) => setMemory(Number(event.target.value.replace(/\D/g, "")) || 2048)}
                  hint="装完可以在实例设置里再改"
                />
              </>
            ) : (
              <label className="field">
                <span className="field-label">目标实例</span>
                <span className="select-field">
                  <select
                    value={targetId}
                    onChange={(event) => setTargetId(event.target.value)}
                  >
                    {instances.map((instance) => (
                      <option key={instance.instanceId} value={instance.instanceId}>
                        {instance.name}（{instance.gameVersion}
                        {instance.loader !== "vanilla" ? ` · ${loaderLabel(instance.loader)}` : ""}）
                      </option>
                    ))}
                  </select>
                  <span className="select-chevron">
                    <Icon name="chevronDown" size={14} />
                  </span>
                </span>
              </label>
            )}
          </Card>

          <Card>
            <CardTitle icon="layers">加载器与版本</CardTitle>
            {selected ? (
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
              <p className="muted">先在左边选一个游戏版本，这里会列出该版本支持的加载器与版本。</p>
            )}
          </Card>

          <Card>
            <CardTitle icon="download">开始安装</CardTitle>
            {running ? (
              <>
                <ProgressBar value={Math.round(progress * 100)} />
                <div className="install-status">
                  <span>{STAGE_LABELS[stage] ?? stage ?? "准备中"}</span>
                  <span className="muted">{message}</span>
                  <span className="tabular muted">{Math.round(progress * 100)}%</span>
                </div>
              </>
            ) : failure ? (
              <div className="banner banner-error">
                <Icon name="error" size={17} />
                <span>{failure}</span>
              </div>
            ) : (
              <p className="muted">
                将安装 <strong>{selected || "（未选版本）"}</strong>
                {loader !== "vanilla" && <> + <strong>{loaderTitle}{loaderVersion ? ` ${loaderVersion}` : ""}</strong></>}
                {loader === "vanilla" ? "（原版）" : "（原版会一起装好）"}。
              </p>
            )}
            <div className="card-foot">
              <span className="muted">
                {running ? "安装过程中可以切到别的页面，回来还能看到进度。" : "文件全部来自官方源与镜像，逐个校验。"}
              </span>
              <Button icon="download" loading={running} disabled={!selected} onClick={() => void install()}>
                {running ? "安装中…" : "开始安装"}
              </Button>
            </div>
          </Card>
        </section>
      </div>
    </div>
  );
}
