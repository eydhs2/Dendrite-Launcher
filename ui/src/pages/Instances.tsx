import { useEffect, useMemo, useState } from "react";
import {
  cloneInstance,
  createInstance,
  deleteInstance,
  exportModpack,
  formatPlayTime,
  formatRelativeTime,
  getInstanceDefaults,
  getJavaEnv,
  installGame,
  installLoader,
  installModpack,
  listLoaderVersions,
  listGameVersions,
  loaderLabel,
  pickFile,
  scanMods,
  updateInstance,
  type GameVersion,
  type Instance,
  type ExportModpackResult,
  type ModScanReport,
  type JavaRuntime,
  type LoaderVersion,
} from "../api";
import { Icon } from "../icons";
import { InstanceIcon } from "../InstanceIcon";
import { useStore } from "../state/store";
import { useLaunch } from "../state/launch";
import {
  Badge,
  Button,
  EmptyState,
  IconButton,
  Segmented,
  Select,
  Skeleton,
  Slider,
  Switch,
  TextField,
  useDialog,
  useSnackbar,
} from "../ui";
import { useInstallRunner } from "./InstallDialog";

/**
 * 实例管理（对应 HMCL 的版本列表 + 版本设置）：
 * 网格卡片 + 右侧详情抽屉（游戏设置 / Java / 高级）+ 新建 / 克隆 / 删除。
 */
export default function Instances() {
  const { instances, instancesLoading, reloadInstances, selectInstance } = useStore();
  const [detailId, setDetailId] = useState<string | null>(null);
  const [createOpen, setCreateOpen] = useState(false);
  const notify = useSnackbar();
  const dialog = useDialog();
  const runner = useInstallRunner();

  const detail = detailId ? instances.find((item) => item.instanceId === detailId) ?? null : null;

  /**
   * 模组检查：本地只读、不联网，所以可以随手点。
   *
   * 结果按严重级别排序展示，每条都带文件名和"为什么"——
   * 只给结论不附证据的诊断等于让用户猜。
   */
  const openModScan = async (instance: Instance) => {
    let report: ModScanReport;
    try {
      report = await scanMods(instance.instanceId);
    } catch (error) {
      notify(`模组检查失败：${String(error)}`, "error");
      return;
    }
    dialog.showDialog({
      title: `模组检查 · ${instance.name}`,
      subtitle: `${report.jarCount} 个 jar · ${report.recognisedMods} 个可识别 · 用时 ${report.elapsedMs} ms`,
      width: 640,
      children: <ModScanBody report={report} />,
      actions: [
        {
          label: "复制报告",
          variant: "text",
          icon: "copy",
          onClick: () => {
            void navigator.clipboard
              ?.writeText(renderModScanText(instance.name, report))
              .then(() => notify("检查报告已复制"))
              .catch(() => notify("复制失败，请手动选择文本", "error"));
          },
        },
        { label: "关闭", variant: "tonal", autoFocus: true },
      ],
    });
  };

  /** 选一个本地 .mrpack 导入：后端会连带补齐原版/加载器并建实例。 */
  const importModpack = async () => {
    const path = await pickFile("选择整合包", ["mrpack", "zip"]);
    if (!path) return;
    // 两种格式都由 Core 识别：.mrpack 读 modrinth.index.json，CurseForge zip 读 manifest.json
    runner({
      title: "导入整合包",
      run: (onEvent) => installModpack(onEvent, { modpackPath: path }),
      onSettled: () => void reloadInstances(),
    });
  };

  return (
    <div className="page">
      <header className="page-header">
        <div>
          <h1>实例管理</h1>
          <p className="page-subtitle">
            每个实例都是一份独立或共享的游戏目录；版本隔离默认开启，多实例互不干扰。
          </p>
        </div>
        <div className="page-actions">
          <Button variant="tonal" icon="plus" onClick={() => setCreateOpen(true)}>
            新建实例
          </Button>
          <Button variant="outlined" icon="package" onClick={() => void importModpack()}>
            导入整合包
          </Button>
          <Button variant="outlined" icon="refresh" onClick={() => void reloadInstances()}>
            刷新
          </Button>
        </div>
      </header>

      {instancesLoading && (
        <div className="instance-grid">
          {[0, 1, 2, 3].map((index) => (
            <Skeleton height={148} key={index} />
          ))}
        </div>
      )}

      {!instancesLoading && instances.length === 0 && (
        <EmptyState
          icon="grid"
          title="还没有实例"
          description="新建一个实例绑定游戏版本，或到「资源下载」页安装游戏。"
          action={
            <Button icon="plus" onClick={() => setCreateOpen(true)}>
              新建实例
            </Button>
          }
        />
      )}

      <div className="instance-grid">
        {instances.map((instance) => (
          <InstanceCard
            key={instance.instanceId}
            instance={instance}
            onOpen={() => setDetailId(instance.instanceId)}
            onScanMods={() => void openModScan(instance)}
          />
        ))}
        <button type="button" className="instance-add" onClick={() => setCreateOpen(true)}>
          <Icon name="plus" size={22} />
          <span>新建实例</span>
        </button>
      </div>

      {detail && (
        <InstanceDetailDrawer
          key={detail.instanceId}
          instance={detail}
          onClose={() => setDetailId(null)}
          onChanged={() => void reloadInstances()}
          onDeleted={() => {
            setDetailId(null);
            void reloadInstances();
          }}
        />
      )}

      {createOpen && (
        <CreateInstanceDialog
          onClose={() => setCreateOpen(false)}
          onCreated={(instance) => {
            setCreateOpen(false);
            void reloadInstances();
            selectInstance(instance.instanceId);
          }}
        />
      )}
    </div>
  );
}

// ---------------------------------------------------------------------------
//  实例卡片
// ---------------------------------------------------------------------------

function InstanceCard({
  instance,
  onOpen,
  onScanMods,
}: {
  instance: Instance;
  onOpen: () => void;
  onScanMods: () => void;
}) {
  const { start } = useLaunch();
  const { selectInstance } = useStore();

  return (
    <article className={`instance-card${instance.isRunning ? " running" : ""}`}>
      <header className="instance-card-head" onClick={onOpen} role="button" tabIndex={0}
        onKeyDown={(event) => { if (event.key === "Enter") onOpen(); }}>
        <InstanceIcon
          loader={instance.loader}
          gameVersion={instance.gameVersion}
          iconDataUrl={instance.iconDataUrl}
          defaultIconKey={instance.defaultIconKey}
          seed={instance.instanceId}
          size={40}
        />
        <div className="instance-card-title">
          <div className="instance-card-name" title={instance.name}>{instance.name}</div>
          <div className="instance-card-meta">
            {instance.gameVersion}
            {instance.loader !== "vanilla" && ` · ${loaderLabel(instance.loader)}`}
          </div>
        </div>
        {instance.isRunning && <Badge tone="success">运行中</Badge>}
        {instance.versionInstalled === false && <Badge tone="error">版本缺失</Badge>}
      </header>

      <div className="instance-card-body">
        <span className="chip">{instance.modCount} 模组</span>
        <span className="chip">内存 {instance.maxMemoryMb} MB</span>
        <span className="chip">{instance.isolated ? "隔离" : "共享"}</span>
      </div>

      <footer className="instance-card-foot">
        <span className="muted">
          {instance.lastPlayedAtMs > 0
            ? `上次游玩 ${formatRelativeTime(instance.lastPlayedAtMs)} · ${formatPlayTime(instance.totalPlayTimeMs)}`
            : "从未游玩"}
        </span>
        <div className="instance-card-actions">
          <IconButton
            icon="play"
            label="启动"
            filled
            onClick={() => {
              selectInstance(instance.instanceId);
              void start(instance.instanceId);
            }}
          />
          <IconButton icon="bug" label="检查模组" onClick={onScanMods} />
          <IconButton icon="pen" label="设置" onClick={onOpen} />
        </div>
      </footer>
    </article>
  );
}

// ---------------------------------------------------------------------------
//  详情抽屉
// ---------------------------------------------------------------------------

type DetailTab = "game" | "java" | "advanced";

function InstanceDetailDrawer({
  instance,
  onClose,
  onChanged,
  onDeleted,
}: {
  instance: Instance;
  onClose: () => void;
  onChanged: () => void;
  onDeleted: () => void;
}) {
  const [tab, setTab] = useState<DetailTab>("game");
  const notify = useSnackbar();
  const dialog = useDialog();
  const { start } = useLaunch();
  const runner = useInstallRunner();

  const [draft, setDraft] = useState(() => snapshotOf(instance));
  const [saving, setSaving] = useState(false);
  const dirty = useMemo(
    () => JSON.stringify(draft) !== JSON.stringify(snapshotOf(instance)),
    [draft, instance],
  );

  const patch = (partial: Partial<InstanceDraft>) => setDraft((current) => ({ ...current, ...partial }));

  const save = async () => {
    setSaving(true);
    try {
      await updateInstance(instance.instanceId, {
        name: draft.name,
        isolated: draft.isolated,
        javaPath: draft.javaPath,
        maxMemoryMb: draft.maxMemoryMb,
        minMemoryMb: draft.minMemoryMb,
        windowWidth: draft.windowWidth,
        windowHeight: draft.windowHeight,
        notes: draft.notes,
        extraJvmArgs: splitArgs(draft.extraJvmArgs),
        extraGameArgs: splitArgs(draft.extraGameArgs),
        iconPath: draft.iconPath,
      });
      notify("实例设置已保存");
      onChanged();
      onClose();
    } catch (error) {
      notify(`保存失败：${String(error)}`, "error");
    } finally {
      setSaving(false);
    }
  };

  const confirmDelete = async () => {
    const deleteFiles = await dialog.confirm({
      title: `删除实例「${instance.name}」`,
      message: (
        <div className="dialog-message">
          <p>决定如何处理磁盘上的游戏文件：</p>
          <label className="dialog-option">
            <input type="radio" name="delete-mode" defaultChecked={false} id="delete-keep" />
            仅从列表移除（保留文件，之后可重新扫描）
          </label>
          <label className="dialog-option">
            <input type="radio" name="delete-mode" id="delete-files" />
            同时删除版本目录（version JSON / 模组 / 存档）
          </label>
        </div>
      ),
      confirmLabel: "删除",
      danger: true,
    });
    if (!deleteFiles) return;
    const deleteGameFiles =
      document.querySelector<HTMLInputElement>("#delete-files")?.checked ?? false;
    try {
      const result = await deleteInstance(instance.instanceId, deleteGameFiles);
      if (result.deleted) {
        notify("实例已删除");
        onDeleted();
      } else {
        notify(`未能删除：${result.reason}`, "error");
      }
    } catch (error) {
      notify(`删除失败：${String(error)}`, "error");
    }
  };

  const openClone = () => {
    let name = `${instance.name} 副本`;
    const close = dialog.showDialog({
      title: "克隆实例",
      children: (
        <CloneBody
          initialName={name}
          onChange={(value) => {
            name = value;
          }}
        />
      ),
      actions: [
        { label: "取消", variant: "text" },
        {
          label: "克隆",
          icon: "copy",
          autoFocus: true,
          onClick: () => {
            void cloneInstance(instance.instanceId, name, true, false, false)
              .then(() => {
                notify("克隆完成");
                onChanged();
              })
              .catch((error) => notify(`克隆失败：${String(error)}`, "error"));
          },
        },
      ],
    });
    void close;
  };

  const downloadFiles = () => {
    runner({
      title: `下载游戏文件 · ${instance.gameVersion}`,
      run: (onEvent) => installGame(instance.instanceId, instance.gameVersion, onEvent),
      onSettled: onChanged,
    });
  };

  /**
   * 导出整合包。
   *
   * 包名与版本号是给「别人装的时候」看的元数据，所以先问清楚；
   * 真正的落盘位置交给原生另存为对话框（用户取消就什么都不做）。
   */
  const runExport = async (form: ExportForm) => {
    let result: ExportModpackResult | null;
    try {
      result = await exportModpack(
        instance.instanceId,
        form.name.trim(),
        form.version.trim(),
        form.includeSaves,
      );
    } catch (error) {
      notify(`导出失败：${String(error)}`, "error");
      return;
    }
    if (result === null) return; // 用户在另存为对话框点了取消
    const size =
      result.bytes >= 1024 * 1024
        ? `${(result.bytes / 1024 / 1024).toFixed(1)} MB`
        : `${Math.max(1, Math.round(result.bytes / 1024))} KB`;
    notify(`已导出 ${result.fileCount} 个文件（${size}）到 ${result.path}`);
    if (result.warnings.length > 0) {
      dialog.showDialog({
        title: "导出完成，但有几点需要知道",
        width: 520,
        children: (
          <div className="modscan">
            {result.warnings.map((warning) => (
              <div key={warning} className="modscan-issue severity-info">
                <div className="modscan-head">
                  <Icon name="info" size={16} />
                  <span className="modscan-title">提示</span>
                </div>
                <p className="modscan-detail">{warning}</p>
              </div>
            ))}
          </div>
        ),
        actions: [{ label: "知道了", variant: "tonal", autoFocus: true }],
      });
    }
  };

  const openExport = () => {
    const form: ExportForm = { name: instance.name, version: "1.0.0", includeSaves: false };
    dialog.showDialog({
      title: `导出为整合包 · ${instance.name}`,
      subtitle: "Modrinth .mrpack：模组与配置进 overrides/，不伪造下载地址",
      width: 520,
      children: <ExportBody initialName={instance.name} form={form} />,
      actions: [
        { label: "取消", variant: "text" },
        { label: "另存为…", icon: "package", autoFocus: true, onClick: () => void runExport(form) },
      ],
    });
  };

  return (
    <>
      <div className="drawer-overlay" onClick={onClose} />
      <aside className="drawer scrollbar-slim">
        <header className="drawer-head">
          <InstanceIcon
            loader={instance.loader}
            gameVersion={instance.gameVersion}
            iconDataUrl={instance.iconDataUrl}
          defaultIconKey={instance.defaultIconKey}
            seed={instance.instanceId}
            size={44}
          />
          <div className="drawer-title">
            <h2>{instance.name}</h2>
            <p className="muted">
              {instance.gameVersion}
              {instance.loader !== "vanilla" &&
                ` · ${loaderLabel(instance.loader)}${instance.loaderVersion ? " " + instance.loaderVersion : ""}`}
            </p>
          </div>
          <IconButton icon="close" label="关闭" onClick={onClose} />
        </header>

        <div className="drawer-actions">
          <Button
            icon="play"
            disabled={instance.isRunning}
            onClick={() => {
              void start(instance.instanceId);
              onClose();
            }}
          >
            启动
          </Button>
          {instance.loader === "vanilla" && (
            <Button variant="tonal" icon="download" onClick={downloadFiles}>
              下载游戏文件
            </Button>
          )}
          <Button variant="tonal" icon="copy" onClick={openClone}>
            克隆
          </Button>
          <Button variant="tonal" icon="package" onClick={openExport}>
            导出整合包
          </Button>
          <Button variant="danger" icon="trash" onClick={() => void confirmDelete()}>
            删除
          </Button>
        </div>

        <Segmented<DetailTab>
          value={tab}
          onChange={setTab}
          options={[
            { value: "game", label: "游戏设置" },
            { value: "java", label: "Java" },
            { value: "advanced", label: "高级" },
          ]}
        />

        <div className="drawer-body">
          {tab === "game" && (
            <>
              <div className="setting-row">
                <span className="setting-text">
                  <span className="setting-label">实例图标</span>
                  <span className="setting-desc">
                    不设图标时，按加载器与版本号自动生成辨识色块。
                  </span>
                </span>
                <div className="setting-control icon-picker">
                  <InstanceIcon
                    loader={instance.loader}
                    gameVersion={instance.gameVersion}
                    iconPath={draft.iconPath}
                    seed={instance.instanceId}
                    size={44}
                  />
                  <Button
                    variant="tonal"
                    icon="image"
                    onClick={async () => {
                      const path = await pickFile("选择实例图标", ["png", "jpg", "jpeg", "webp"]);
                      if (path) patch({ iconPath: path });
                    }}
                  >
                    选择
                  </Button>
                  {draft.iconPath && (
                    <Button variant="text" icon="refresh" onClick={() => patch({ iconPath: "" })}>
                      重置
                    </Button>
                  )}
                </div>
              </div>
              <TextField
                label="实例名称"
                value={draft.name}
                onChange={(event) => patch({ name: event.target.value })}
              />
              <Slider
                label="最大内存 (MB)"
                min={512}
                max={32768}
                step={256}
                value={draft.maxMemoryMb}
                onChange={(maxMemoryMb) => patch({ maxMemoryMb })}
                format={(value) => `${value} MB`}
              />
              <Slider
                label="最小内存 (MB)"
                min={256}
                max={Math.max(1024, draft.maxMemoryMb)}
                step={128}
                value={Math.min(draft.minMemoryMb, draft.maxMemoryMb)}
                onChange={(minMemoryMb) => patch({ minMemoryMb })}
                format={(value) => `${value} MB`}
              />
              <div className="field-pair">
                <TextField
                  label="窗口宽度"
                  type="number"
                  value={String(draft.windowWidth)}
                  onChange={(event) => patch({ windowWidth: Number(event.target.value) || 854 })}
                />
                <TextField
                  label="窗口高度"
                  type="number"
                  value={String(draft.windowHeight)}
                  onChange={(event) => patch({ windowHeight: Number(event.target.value) || 480 })}
                />
              </div>
              <Switch
                label="版本隔离"
                description="隔离后 mods / saves / config 位于本实例目录内（推荐）"
                checked={draft.isolated}
                onChange={(isolated) => patch({ isolated })}
              />
              <div className="setting-row">
                <span className="setting-text">
                  <span className="setting-label">游戏目录</span>
                  <span className="setting-desc mono selectable">{instance.minecraftDir}</span>
                </span>
              </div>
            </>
          )}

          {tab === "java" && (
            <JavaPicker
              gameVersion={instance.gameVersion}
              value={draft.javaPath}
              onChange={(javaPath) => patch({ javaPath })}
            />
          )}

          {tab === "advanced" && (
            <>
              <TextField
                label="备注"
                value={draft.notes}
                onChange={(event) => patch({ notes: event.target.value })}
                placeholder="给这个实例写点什么…"
              />
              <TextField
                label="额外 JVM 参数（每行一条）"
                value={draft.extraJvmArgs}
                onChange={(event) => patch({ extraJvmArgs: event.target.value })}
                multiline
              />
              <TextField
                label="额外游戏参数（每行一条）"
                value={draft.extraGameArgs}
                onChange={(event) => patch({ extraGameArgs: event.target.value })}
                multiline
              />
            </>
          )}
        </div>

        <footer className="drawer-foot">
          {dirty && <span className="muted">有未保存的修改</span>}
          <div className="drawer-foot-actions">
            <Button variant="text" onClick={onClose}>
              取消
            </Button>
            <Button icon="check" loading={saving} disabled={!dirty} onClick={() => void save()}>
              保存
            </Button>
          </div>
        </footer>
      </aside>
    </>
  );
}

interface InstanceDraft {
  name: string;
  isolated: boolean;
  javaPath: string;
  maxMemoryMb: number;
  minMemoryMb: number;
  windowWidth: number;
  windowHeight: number;
  notes: string;
  extraJvmArgs: string;
  extraGameArgs: string;
  /** 空串 = 使用自动生成的加载器色块。 */
  iconPath: string;
}

function snapshotOf(instance: Instance): InstanceDraft {
  return {
    name: instance.name,
    isolated: instance.isolated,
    javaPath: instance.javaPath,
    maxMemoryMb: instance.maxMemoryMb,
    minMemoryMb: instance.minMemoryMb,
    windowWidth: instance.windowWidth,
    windowHeight: instance.windowHeight,
    notes: instance.notes,
    extraJvmArgs: instance.extraJvmArgs.join("\n"),
    extraGameArgs: instance.extraGameArgs.join("\n"),
    iconPath: instance.iconPath,
  };
}

function splitArgs(text: string): string[] {
  return text
    .split("\n")
    .map((line) => line.trim())
    .filter((line) => line.length > 0);
}

/** 导出表单的当前值（对话框动作里读的就是这一份）。 */
interface ExportForm {
  name: string;
  version: string;
  includeSaves: boolean;
}

function ExportBody({ initialName, form }: { initialName: string; form: ExportForm }) {
  const [name, setName] = useState(initialName);
  const [version, setVersion] = useState(form.version);
  const [includeSaves, setIncludeSaves] = useState(form.includeSaves);
  return (
    <div className="dialog-form">
      <TextField
        label="整合包名称"
        value={name}
        autoFocus
        onChange={(event) => {
          setName(event.target.value);
          form.name = event.target.value;
        }}
      />
      <TextField
        label="整合包版本号"
        value={version}
        onChange={(event) => {
          setVersion(event.target.value);
          form.version = event.target.value;
        }}
      />
      <Switch
        checked={includeSaves}
        onChange={(value) => {
          setIncludeSaves(value);
          form.includeSaves = value;
        }}
        label="包含存档"
        description="默认不含：存档是私人东西，分享包里带出去容易后悔。"
      />
      <p className="muted">
        打包 mods / config / resourcepacks / shaderpacks 与 options.txt 等；
        日志和崩溃报告永远不进包。装的人需要自己准备同版本的模组来源——
        本地 jar 没有可信下载地址，这里不会编。
      </p>
    </div>
  );
}

function CloneBody({ initialName, onChange }: { initialName: string; onChange: (value: string) => void }) {
  const [name, setName] = useState(initialName);
  return (
    <div className="dialog-form">
      <TextField
        label="新实例名称"
        value={name}
        autoFocus
        onChange={(event) => {
          setName(event.target.value);
          onChange(event.target.value);
        }}
      />
      <p className="muted">将复制版本目录；模组与存档的复制范围由 Core 决定（当前全部复制）。</p>
    </div>
  );
}

// ---------------------------------------------------------------------------
//  Java 选择器
// ---------------------------------------------------------------------------

function JavaPicker({
  gameVersion,
  value,
  onChange,
}: {
  gameVersion: string;
  value: string;
  onChange: (value: string) => void;
}) {
  const [runtimes, setRuntimes] = useState<JavaRuntime[] | null>(null);

  useEffect(() => {
    void getJavaEnv(gameVersion, false)
      .then((env) => setRuntimes(env.runtimes))
      .catch(() => setRuntimes([]));
  }, [gameVersion]);

  if (runtimes === null) {
    return <Skeleton height={120} />;
  }

  return (
    <div className="java-picker">
      <Select
        label="Java 运行时"
        value={value}
        onChange={(event) => onChange(event.target.value)}
      >
        <option value="">自动选择（按适配评分）</option>
        {runtimes.map((runtime) => (
          <option key={runtime.path} value={runtime.path}>
            Java {runtime.majorVersion} · {runtime.vendor} · {runtime.versionString}
            {runtime.isRecommended ? "（推荐）" : ""}
          </option>
        ))}
      </Select>
      <div className="java-list">
        {runtimes.map((runtime) => (
          <button
            key={runtime.path}
            type="button"
            className={`java-row${value === runtime.path ? " selected" : ""}`}
            onClick={() => onChange(runtime.path)}
          >
            <span className={`java-badge score-${runtime.suitabilityScore >= 80 ? "good" : runtime.suitabilityScore >= 50 ? "fair" : "poor"}`}>
              {runtime.majorVersion}
            </span>
            <span className="java-row-main">
              <span className="java-row-title">
                {runtime.vendor} · {runtime.versionString}
                {runtime.isRecommended && <span className="chip chip-primary">推荐</span>}
              </span>
              <span className="java-row-path mono">{runtime.path}</span>
            </span>
            <span className="muted tabular">{runtime.suitabilityScore} 分</span>
          </button>
        ))}
      </div>
      <TextField
        label="自定义 Java 路径"
        placeholder="留空使用上面的选择"
        value={value}
        onChange={(event) => onChange(event.target.value)}
        icon="coffee"
      />
    </div>
  );
}

// ---------------------------------------------------------------------------
//  新建实例
// ---------------------------------------------------------------------------

type CreateLoader = "vanilla" | "fabric" | "quilt" | "forge" | "neoforge";

function CreateInstanceDialog({
  onClose,
  onCreated,
}: {
  onClose: () => void;
  onCreated: (instance: Instance) => void;
}) {
  const notify = useSnackbar();
  const [versions, setVersions] = useState<GameVersion[] | null>(null);
  const [source, setSource] = useState<string>("");
  const [includeSnapshots, setIncludeSnapshots] = useState(false);
  const [versionQuery, setVersionQuery] = useState("");
  const [selectedVersion, setSelectedVersion] = useState<GameVersion | null>(null);
  const [name, setName] = useState("");
  const [loader, setLoader] = useState<CreateLoader>("vanilla");
  const [loaderVersions, setLoaderVersions] = useState<LoaderVersion[] | null>(null);
  const [loaderVersion, setLoaderVersion] = useState("");
  const [memory, setMemory] = useState(4096);
  const [isolated, setIsolated] = useState(true);
  const [installNow, setInstallNow] = useState(true);
  const [busy, setBusy] = useState(false);
  const runner = useInstallRunner();

  // 用设置页里的「新实例默认值」预填：用户不动就等于接受默认，动了就覆盖。
  // 拿不到时静默退回本地缺省，不拦创建流程。
  useEffect(() => {
    let alive = true;
    void getInstanceDefaults()
      .then((defaults) => {
        if (!alive) return;
        setMemory(defaults.maxMemoryMb);
        setIsolated(defaults.isolation !== "shared");
      })
      .catch(() => {
        // 忽略：默认值拿不到不影响创建
      });
    return () => {
      alive = false;
    };
  }, []);

  useEffect(() => {
    void listGameVersions(includeSnapshots, 0)
      .then(([list, fetchedFrom]) => {
        setVersions(list);
        setSource(fetchedFrom);
      })
      .catch((error) => {
        notify(`获取版本清单失败：${String(error)}`, "error");
        setVersions([]);
      });
  }, [includeSnapshots, notify]);

  // 加载器版本清单：Fabric / Quilt 走 meta，Forge 走官方 promotions（同一命令不同 kind）
  useEffect(() => {
    if (loader === "vanilla" || !selectedVersion) return;
    setLoaderVersions(null);
    void listLoaderVersions(selectedVersion.id, loader)
      .then((list) => {
        setLoaderVersions(list);
        setLoaderVersion(list[0]?.version ?? "");
      })
      .catch(() => {
        setLoaderVersions([]);
        setLoaderVersion("");
      });
  }, [loader, selectedVersion]);

  const filteredVersions = useMemo(() => {
    if (!versions) return [];
    const keyword = versionQuery.trim().toLowerCase();
    if (!keyword) return versions;
    return versions.filter((version) => version.id.toLowerCase().includes(keyword));
  }, [versions, versionQuery]);

  const submit = () => {
    if (!selectedVersion) {
      notify("请先选择游戏版本", "error");
      return;
    }
    setBusy(true);
    const instanceName = name.trim() || defaultInstanceName(selectedVersion.id, loader, loaderVersion);
    void (async () => {
      try {
        const instance = await createInstance(instanceName, selectedVersion.id, memory);
        await updateInstance(instance.instanceId, { isolated }).catch(() => {});
        onCreated(instance);
        if (installNow) {
          if (loader !== "vanilla") {
            const label = loaderLabel(loader);
            runner({
              title: `安装 ${label} · ${selectedVersion.id}`,
              run: (onEvent) =>
                installLoader(instance.instanceId, selectedVersion.id, loader, onEvent, {
                  loaderVersion: loaderVersion || undefined,
                  // Forge 的官方 installer 会自己补原版之外的东西，但仍要求原版已装
                  installGameFirst: true,
                }),
            });
          } else {
            runner({
              title: `下载游戏文件 · ${selectedVersion.id}`,
              run: (onEvent) => installGame(instance.instanceId, selectedVersion.id, onEvent),
            });
          }
        }
      } catch (error) {
        notify(`创建失败：${String(error)}`, "error");
      } finally {
        setBusy(false);
      }
    })();
  };

  return (
    <div className="dialog-overlay" onMouseDown={(event) => event.target === event.currentTarget && onClose()}>
      <div className="dialog" style={{ width: 640 }} role="dialog" aria-label="新建实例">
        <header className="dialog-head">
          <div>
            <h2 className="dialog-title">新建实例</h2>
            <p className="dialog-subtitle">
              选择游戏版本与加载器；文件可以在创建后立即下载。
              {source && <span className="muted">（清单来源：{source === "bmclapi" ? "BMCLAPI 镜像" : "Mojang 官方"}）</span>}
            </p>
          </div>
          <IconButton icon="close" label="关闭" onClick={onClose} />
        </header>

        <div className="dialog-body">
          <div className="create-grid">
            <div className="create-versions">
              <div className="create-versions-head">
                <Segmented
                  value={includeSnapshots ? "all" : "release"}
                  onChange={(value) => setIncludeSnapshots(value === "all")}
                  options={[
                    { value: "release", label: "正式版" },
                    { value: "all", label: "含快照" },
                  ]}
                />
                <div className="search-field slim">
                  <Icon name="search" size={14} />
                  <input
                    placeholder="搜索版本…"
                    value={versionQuery}
                    onChange={(event) => setVersionQuery(event.target.value)}
                  />
                </div>
              </div>
              <div className="version-list scrollbar-slim">
                {versions === null && <Skeleton height={200} />}
                {versions !== null && filteredVersions.length === 0 && (
                  <div className="muted" style={{ padding: 12 }}>没有匹配的版本</div>
                )}
                {filteredVersions.map((version) => (
                  <button
                    key={version.id}
                    type="button"
                    className={`version-row${selectedVersion?.id === version.id ? " selected" : ""}`}
                    onClick={() => setSelectedVersion(version)}
                  >
                    <span className="version-row-id">{version.id}</span>
                    <span className={`version-kind kind-${version.kind}`}>
                      {version.kind === "release" ? "正式" : version.kind === "snapshot" ? "快照" : "旧版"}
                    </span>
                    <span className="muted">{new Date(version.releasedAtMs).toLocaleDateString()}</span>
                  </button>
                ))}
              </div>
            </div>

            <div className="create-form">
              <div className="create-selected">
                {selectedVersion ? (
                  <>
                    <div className="create-selected-version">{selectedVersion.id}</div>
                    <div className="muted">
                      {selectedVersion.kind === "release" ? "正式版" : "快照"} ·{" "}
                      {new Date(selectedVersion.releasedAtMs).toLocaleDateString()}
                    </div>
                  </>
                ) : (
                  <div className="muted">在左侧选择一个游戏版本</div>
                )}
              </div>

              <TextField
                label="实例名称"
                placeholder={selectedVersion ? defaultInstanceName(selectedVersion.id, loader, loaderVersion) : "先选择版本"}
                value={name}
                onChange={(event) => setName(event.target.value)}
              />

              <Segmented<CreateLoader>
                value={loader}
                onChange={setLoader}
                options={[
                  { value: "vanilla", label: "原版", icon: "package" },
                  { value: "fabric", label: "Fabric", icon: "layers" },
                  { value: "quilt", label: "Quilt", icon: "layers" },
                  { value: "forge", label: "Forge", icon: "sliders" },
                  { value: "neoforge", label: "NeoForge", icon: "sliders" },
                ]}
              />

              {loader !== "vanilla" && (
                <Select
                  label={
                    loader === "fabric" ? "Fabric Loader 版本"
                      : loader === "quilt" ? "Quilt Loader 版本"
                        : "Forge 版本"
                  }
                  value={loaderVersion}
                  disabled={!loaderVersions || loaderVersions.length === 0}
                  onChange={(event) => setLoaderVersion(event.target.value)}
                >
                  {loaderVersions === null && <option>加载中…</option>}
                  {loaderVersions?.map((version) => (
                    <option key={version.version} value={version.version}>
                      {version.version}
                      {version.isRecommended ? "（推荐）" : ""}
                      {version.isLatest ? " · 最新" : ""}
                    </option>
                  ))}
                </Select>
              )}

              <Slider
                label="最大内存 (MB)"
                min={1024}
                max={32768}
                step={512}
                value={memory}
                onChange={setMemory}
                format={(value) => `${value} MB`}
              />

              <Switch
                label="版本隔离"
                description="推荐开启：每个实例独立 mods / saves / config"
                checked={isolated}
                onChange={setIsolated}
              />
              <Switch
                label="立即下载游戏文件"
                description={loader === "fabric" ? "原版与 Fabric 将依次下载安装" : "创建后立即开始下载（可跳过，稍后在实例里下载）"}
                checked={installNow}
                onChange={setInstallNow}
              />
            </div>
          </div>
        </div>

        <footer className="dialog-actions">
          <Button variant="text" onClick={onClose}>
            取消
          </Button>
          <Button icon="plus" loading={busy} disabled={!selectedVersion} onClick={submit}>
            创建实例
          </Button>
        </footer>
      </div>
    </div>
  );
}

function defaultInstanceName(versionId: string, loader: CreateLoader, loaderVersion: string): string {
  if (loader === "vanilla" || !loaderVersion) {
    return versionId;
  }
  // Forge 的版本目录由官方 installer 决定（<mc>-forge-<ver>），实例名不必跟着变
  return loader === "forge"
    ? `${versionId}-forge-${loaderVersion}`
    : `${versionId}-${loader}-${loaderVersion}`;
}
// ---------------------------------------------------------------------------
//  模组检查报告
// ---------------------------------------------------------------------------

/** 把报告按严重级别渲染；每条都给出文件名与原因，而不是只说"有问题"。 */
function ModScanBody({ report }: { report: ModScanReport }) {
  if (report.issues.length === 0) {
    return (
      <div className="modscan">
        <p className="modscan-ok">
          <Icon name="check" size={16} />
          没发现问题：{report.recognisedMods} 个模组的必需前置都在，也没有重复或跨加载器。
        </p>
        <p className="muted">
          检查范围：缺前置、同一模组多份、加载器类型不一致、无法识别的 jar。
          版本范围是否真的兼容需要加载器自己判断，这里不做猜测。
        </p>
      </div>
    );
  }
  return (
    <div className="modscan">
      {report.issues.map((issue, index) => (
        <div
          key={`${issue.kind}-${index}`}
          className={`modscan-issue severity-${issue.severity.toLowerCase()}`}
        >
          <div className="modscan-head">
            <Icon
              name={issue.severity === "FATAL" ? "error" : issue.severity === "WARNING" ? "warning" : "info"}
              size={16}
            />
            <span className="modscan-title">{issue.title}</span>
            <span className="chip">
              {issue.severity === "FATAL" ? "致命" : issue.severity === "WARNING" ? "警告" : "提示"}
            </span>
          </div>
          <p className="modscan-detail">{issue.detail}</p>
          {issue.files.length > 0 && (
            <div className="modscan-files">
              {issue.files.map((file) => (
                <code key={file} className="selectable">
                  {file}
                </code>
              ))}
            </div>
          )}
        </div>
      ))}
    </div>
  );
}

/** 纯文本版报告：用户可以直接贴到社区求助，不用截图。 */
function renderModScanText(instanceName: string, report: ModScanReport): string {
  const lines = [
    `模组检查 · ${instanceName}`,
    `jar ${report.jarCount} 个，可识别 ${report.recognisedMods} 个，用时 ${report.elapsedMs} ms`,
  ];
  if (report.issues.length === 0) {
    lines.push("结果：没发现问题");
  } else {
    const order = { FATAL: 0, WARNING: 1, INFO: 2 } as Record<string, number>;
    const sorted = [...report.issues].sort(
      (a, b) => (order[a.severity] ?? 9) - (order[b.severity] ?? 9),
    );
    for (const issue of sorted) {
      lines.push(
        "",
        `[${issue.severity}] ${issue.title}`,
        issue.detail,
        issue.files.length > 0 ? `文件：${issue.files.join("、")}` : "",
      );
    }
  }
  return lines.filter((line) => line !== "").join("\n");
}
