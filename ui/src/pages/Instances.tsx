import { useEffect, useMemo, useRef, useState } from "react";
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
  listGameVersions,
  listLoaderVersions,
  loaderLabel,
  pickFile,
  scanMods,
  updateInstance,
  type ExportModpackResult,
  type GameVersion,
  type Instance,
  type JavaRuntime,
  type LoaderVersion,
  type ModScanReport,
} from "../api";
import { Icon } from "../icons";
import { InstanceIcon } from "../InstanceIcon";
import { navigate } from "../nav";
import { useLaunch } from "../state/launch";
import { useStore } from "../state/store";
import {
  Badge,
  Button,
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
import { EmptyState, ErrorState, LoadingState, PageShell, SectionHeader } from "../design";
import { useInstallRunner } from "./InstallDialog";

/**
 * 实例管理（Operate 语法：固定槽位的实例表，不是等大卡片墙）。
 *
 * 每行 40 高、列固定：图标 · 名称 · 版本 · 加载器 · 上次游玩 · 状态 · 行内动作。
 * 详情 / 模组检查 / 克隆 / 导出 / 删除都在抽屉与操作菜单里完成，
 * 列表本身保持安静，方便一眼扫出「哪个实例有问题」。
 */
export default function Instances() {
  const {
    instances,
    instancesLoading,
    reloadInstances,
    selectInstance,
    coreError,
    reconnect,
  } = useStore();
  const { start } = useLaunch();
  const [detailId, setDetailId] = useState<string | null>(null);
  const [createOpen, setCreateOpen] = useState(false);
  const [query, setQuery] = useState("");
  const [filter, setFilter] = useState<StatusFilter>("all");
  const notify = useSnackbar();
  const dialog = useDialog();
  const runner = useInstallRunner();

  const detail = detailId ? instances.find((item) => item.instanceId === detailId) ?? null : null;
  const runningCount = instances.filter((instance) => instance.isRunning).length;
  const missingCount = instances.filter((instance) => instance.versionInstalled === false).length;

  const filtered = useMemo(() => {
    const keyword = query.trim().toLowerCase();
    return instances
      .filter((instance) => {
        if (filter === "running" && !instance.isRunning) return false;
        if (filter === "missing" && instance.versionInstalled !== false) return false;
        if (!keyword) return true;
        return (
          instance.name.toLowerCase().includes(keyword) ||
          instance.gameVersion.toLowerCase().includes(keyword) ||
          loaderLabel(instance.loader).toLowerCase().includes(keyword)
        );
      })
      .sort((a, b) => b.lastPlayedAtMs - a.lastPlayedAtMs);
  }, [instances, filter, query]);

  /**
   * 模组检查：本地只读、不联网，所以可以随手点。
   * 结果按严重级别排序展示，每条都带文件名和「为什么」——只给结论不附证据等于让用户猜。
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

  /** 选一个本地 .mrpack 导入：后端会连带补齐原版 / 加载器并建实例。 */
  const importModpackFile = async () => {
    const path = await pickFile("选择整合包", ["mrpack", "zip"]);
    if (!path) return;
    runner({
      title: "导入整合包",
      run: (onEvent) => installModpack(onEvent, { modpackPath: path }),
      onSettled: () => void reloadInstances(),
    });
  };

  const launchInstance = (instance: Instance) => {
    selectInstance(instance.instanceId);
    void start(instance.instanceId).catch((error) =>
      notify(`启动失败：${String(error)}`, "error"),
    );
  };

  /** 删除确认：先问「文件怎么处理」，再执行；不可逆动作必须走确认框。 */
  const removeInstance = async (instance: Instance) => {
    let deleteFiles = false;
    const confirmed = await dialog.confirm({
      title: `删除实例「${instance.name}」`,
      message: <DeleteModeBody onChange={(value) => { deleteFiles = value; }} />,
      confirmLabel: "删除",
      danger: true,
    });
    if (!confirmed) return;
    try {
      const result = await deleteInstance(instance.instanceId, deleteFiles);
      if (result.deleted) {
        notify("实例已删除");
        setDetailId((current) => (current === instance.instanceId ? null : current));
        void reloadInstances();
      } else {
        notify(`未能删除：${result.reason}`, "error");
      }
    } catch (error) {
      notify(`删除失败：${String(error)}`, "error");
    }
  };

  const empty = !instancesLoading && instances.length === 0;

  return (
    <PageShell
      title="实例管理"
      subtitle="每个实例是一份独立的版本 + 加载器 + 模组组合。"
      actions={
        <>
          <Button
            variant={empty ? "outlined" : "filled"}
            icon="plus"
            onClick={() => setCreateOpen(true)}
          >
            新建实例
          </Button>
          <Button variant="outlined" icon="package" onClick={() => void importModpackFile()}>
            导入整合包
          </Button>
          <IconButton
            icon="refresh"
            label="刷新实例列表"
            onClick={() => void reloadInstances()}
          />
        </>
      }
      toolbar={
        instances.length > 0 ? (
          <div className="inst-toolbar">
            <label className="search-field inst-search">
              <Icon name="search" size={16} />
              <input
                type="search"
                aria-label="搜索实例"
                placeholder="搜索实例、版本或加载器"
                value={query}
                onChange={(event) => setQuery(event.target.value)}
              />
            </label>
            <Segmented<StatusFilter>
              value={filter}
              onChange={setFilter}
              options={[
                { value: "all", label: `全部 ${instances.length}` },
                { value: "running", label: `运行中 ${runningCount}` },
                { value: "missing", label: `版本缺失 ${missingCount}` },
              ]}
            />
            <span className="inst-toolbar-hint">按上次游玩排序</span>
          </div>
        ) : undefined
      }
    >
      {coreError && instances.length > 0 && (
        <div className="banner banner-error" role="alert">
          <Icon name="warning" size={16} />
          <span className="grow">Core 未连接：下面的实例是上次读取的结果，启动与编辑暂不可用。</span>
          <Button variant="text" icon="refresh" onClick={() => void reconnect()}>
            重新连接
          </Button>
        </div>
      )}

      {instancesLoading ? (
        <LoadingState label="正在读取实例…" rows={4} />
      ) : coreError && instances.length === 0 ? (
        <ErrorState
          title="无法读取实例列表"
          message="实例数据保存在 Core 里；Core 断开时启动器只保留界面。连接恢复后列表会自动出现，也可以点「重试」立即重连。"
          onRetry={() => void reconnect()}
        />
      ) : instances.length === 0 ? (
        <EmptyState
          title="还没有实例"
          description="实例 = 版本 + 加载器 + 模组目录。先安装一个游戏版本，启动器会为它建一个实例；也可以手动新建。"
          action={
            <Button variant="filled" icon="download" onClick={() => navigate("download")}>
              安装第一个版本
            </Button>
          }
          secondaryAction={
            <Button variant="outlined" icon="plus" onClick={() => setCreateOpen(true)}>
              手动新建
            </Button>
          }
        />
      ) : (
        <section className="inst-section">
          <SectionHeader
            title="全部实例"
            count={filtered.length}
            subtitle={
              filter === "all" && !query.trim()
                ? "行内动作直接可用；点名称打开设置抽屉。"
                : `筛选结果：${filtered.length} / ${instances.length} 个实例。`
            }
          />

          {filtered.length === 0 ? (
            <div className="inst-no-match" role="status">
              <Icon name="search" size={16} />
              <span className="grow">没有匹配的实例：换个关键词，或清除筛选条件。</span>
              <Button
                variant="text"
                onClick={() => {
                  setQuery("");
                  setFilter("all");
                }}
              >
                清除筛选
              </Button>
            </div>
          ) : (
            <div className="inst-table">
              <div className="inst-table-head" aria-hidden="true">
                <div className="inst-table-head-main">
                  <span>名称</span>
                  <span>版本</span>
                  <span>加载器</span>
                  <span>上次游玩</span>
                  <span className="inst-col-status">状态</span>
                </div>
                <div className="inst-table-head-actions">操作</div>
              </div>
              {filtered.map((instance) => (
                <InstanceRow
                  key={instance.instanceId}
                  instance={instance}
                  onOpen={() => setDetailId(instance.instanceId)}
                  onLaunch={() => launchInstance(instance)}
                  onScan={() => void openModScan(instance)}
                  onDelete={() => void removeInstance(instance)}
                />
              ))}
            </div>
          )}
        </section>
      )}

      {detail && (
        <InstanceDetailDrawer
          key={detail.instanceId}
          instance={detail}
          onClose={() => setDetailId(null)}
          onChanged={() => void reloadInstances()}
          onDelete={() => void removeInstance(detail)}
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
    </PageShell>
  );
}

type StatusFilter = "all" | "running" | "missing";

// ---------------------------------------------------------------------------
//  列表行
// ---------------------------------------------------------------------------

function InstanceRow({
  instance,
  onOpen,
  onLaunch,
  onScan,
  onDelete,
}: {
  instance: Instance;
  onOpen: () => void;
  onLaunch: () => void;
  onScan: () => void;
  onDelete: () => void;
}) {
  const [menuOpen, setMenuOpen] = useState(false);
  const [menuUp, setMenuUp] = useState(false);

  const status = instance.isRunning
    ? { tone: "success", label: "运行中" }
    : instance.versionInstalled === false
      ? { tone: "danger", label: "版本缺失" }
      : { tone: "idle", label: "已停止" };

  const loaderText =
    instance.loader === "vanilla"
      ? "原版"
      : `${loaderLabel(instance.loader)}${instance.loaderVersion ? ` ${instance.loaderVersion}` : ""}`;

  const closeMenu = () => setMenuOpen(false);

  return (
    <article className="instance-card">
      <div
        className="instance-card-head"
        role="button"
        tabIndex={0}
        aria-label={`打开实例「${instance.name}」的设置`}
        onClick={onOpen}
        onKeyDown={(event) => {
          if (event.key === "Enter" || event.key === " ") {
            event.preventDefault();
            onOpen();
          }
        }}
      >
        <InstanceIcon
          loader={instance.loader}
          gameVersion={instance.gameVersion}
          iconDataUrl={instance.iconDataUrl}
          defaultIconKey={instance.defaultIconKey}
          seed={instance.instanceId}
          size={20}
        />
        <span className="inst-name" title={instance.name}>
          {instance.name}
        </span>
        <span className="inst-cell inst-version tabular" title={`游戏版本 ${instance.gameVersion}`}>
          {instance.gameVersion}
        </span>
        <span className="inst-cell inst-loader" title={loaderText}>
          {loaderText}
        </span>
        <span className="inst-cell inst-played tabular">
          {instance.lastPlayedAtMs > 0 ? formatRelativeTime(instance.lastPlayedAtMs) : "从未游玩"}
        </span>
        <span className={`inst-cell inst-status is-${status.tone}`}>
          <span className="inst-status-dot" aria-hidden="true" />
          {status.label}
        </span>
      </div>

      <div className="instance-card-actions">
        <IconButton
          icon="play"
          label="启动"
          size={16}
          disabled={instance.isRunning}
          onClick={onLaunch}
        />
        <IconButton icon="bug" label="检查模组" size={16} onClick={onScan} />
        <IconButton
          icon="moreH"
          label="更多操作"
          size={16}
          active={menuOpen}
          onClick={(event) => {
            setMenuUp(window.innerHeight - event.currentTarget.getBoundingClientRect().bottom < 220);
            setMenuOpen((open) => !open);
          }}
        />
        {menuOpen && (
          <RowMenu
            up={menuUp}
            onClose={closeMenu}
            onLaunch={() => {
              closeMenu();
              onLaunch();
            }}
            onScan={() => {
              closeMenu();
              onScan();
            }}
            onEdit={() => {
              closeMenu();
              onOpen();
            }}
            onDelete={() => {
              closeMenu();
              onDelete();
            }}
          />
        )}
      </div>
    </article>
  );
}

function RowMenu({
  up,
  onLaunch,
  onScan,
  onEdit,
  onDelete,
  onClose,
}: {
  up: boolean;
  onLaunch: () => void;
  onScan: () => void;
  onEdit: () => void;
  onDelete: () => void;
  onClose: () => void;
}) {
  const ref = useRef<HTMLDivElement | null>(null);

  useEffect(() => {
    const onPointerDown = (event: MouseEvent) => {
      if (ref.current && event.target instanceof Node && !ref.current.contains(event.target)) {
        onClose();
      }
    };
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") onClose();
    };
    document.addEventListener("mousedown", onPointerDown);
    document.addEventListener("keydown", onKeyDown);
    return () => {
      document.removeEventListener("mousedown", onPointerDown);
      document.removeEventListener("keydown", onKeyDown);
    };
  }, [onClose]);

  return (
    <div className={`inst-menu${up ? " is-up" : ""}`} role="menu" aria-label="实例操作" ref={ref}>
      <button type="button" role="menuitem" className="inst-menu-item" onClick={onLaunch}>
        <Icon name="play" size={16} />
        启动
      </button>
      <button type="button" role="menuitem" className="inst-menu-item" onClick={onScan}>
        <Icon name="bug" size={16} />
        检查模组
      </button>
      <button type="button" role="menuitem" className="inst-menu-item" onClick={onEdit}>
        <Icon name="pen" size={16} />
        编辑实例
      </button>
      <div className="inst-menu-sep" />
      <button
        type="button"
        role="menuitem"
        className="inst-menu-item is-danger"
        onClick={onDelete}
      >
        <Icon name="trash" size={16} />
        删除实例
      </button>
    </div>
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
  onDelete,
}: {
  instance: Instance;
  onClose: () => void;
  onChanged: () => void;
  onDelete: () => void;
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

  const patch = (partial: Partial<InstanceDraft>) =>
    setDraft((current) => ({ ...current, ...partial }));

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

  const openClone = () => {
    let name = `${instance.name} 副本`;
    dialog.showDialog({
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
  };

  const downloadFiles = () => {
    runner({
      title: `下载游戏文件 · ${instance.gameVersion}`,
      run: (onEvent) => installGame(instance.instanceId, instance.gameVersion, onEvent),
      onSettled: onChanged,
    });
  };

  /**
   * 导出整合包：包名与版本号是给「别人装的时候」看的元数据，所以先问清楚；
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
      <aside className="drawer" aria-label={`实例设置 · ${instance.name}`}>
        <header className="drawer-head">
          <InstanceIcon
            loader={instance.loader}
            gameVersion={instance.gameVersion}
            iconDataUrl={instance.iconDataUrl}
            defaultIconKey={instance.defaultIconKey}
            seed={instance.instanceId}
            size={36}
          />
          <div className="drawer-title">
            <h2>{instance.name}</h2>
            <p className="muted">
              {instance.gameVersion}
              {instance.loader !== "vanilla" &&
                ` · ${loaderLabel(instance.loader)}${instance.loaderVersion ? " " + instance.loaderVersion : ""}`}
              {instance.isRunning && (
                <>
                  {" · "}
                  <Badge tone="success">运行中</Badge>
                </>
              )}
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
            <Button variant="outlined" icon="download" onClick={downloadFiles}>
              下载游戏文件
            </Button>
          )}
          <Button variant="outlined" icon="copy" onClick={openClone}>
            克隆
          </Button>
          <Button variant="outlined" icon="package" onClick={openExport}>
            导出整合包
          </Button>
          <Button
            variant="text"
            className="inst-danger-text"
            icon="trash"
            onClick={onDelete}
          >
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
              <div className="setting-row static">
                <span className="setting-text">
                  <span className="setting-label">实例图标</span>
                  <span className="setting-desc">
                    不设图标时，按加载器与版本号自动生成辨识图标。
                  </span>
                </span>
                <div className="setting-control icon-picker">
                  <InstanceIcon
                    loader={instance.loader}
                    gameVersion={instance.gameVersion}
                    iconPath={draft.iconPath}
                    seed={instance.instanceId}
                    size={32}
                  />
                  <Button
                    variant="outlined"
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
              />
              <Slider
                label="最小内存 (MB)"
                min={256}
                max={Math.max(1024, draft.maxMemoryMb)}
                step={128}
                value={Math.min(draft.minMemoryMb, draft.maxMemoryMb)}
                onChange={(minMemoryMb) => patch({ minMemoryMb })}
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
              <div className="setting-row static">
                <span className="setting-text">
                  <span className="setting-label">游戏目录</span>
                  <span className="setting-desc mono selectable">{instance.minecraftDir}</span>
                </span>
              </div>
              <div className="setting-row static">
                <span className="setting-text">
                  <span className="setting-label">游玩记录</span>
                  <span className="setting-desc">
                    上次游玩 {formatRelativeTime(instance.lastPlayedAtMs)} · 累计{" "}
                    <span className="tabular">{formatPlayTime(instance.totalPlayTimeMs)}</span>
                  </span>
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
  /** 空串 = 使用自动生成的加载器图标。 */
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

/** 删除确认里的「文件怎么处理」选项。 */
function DeleteModeBody({ onChange }: { onChange: (deleteFiles: boolean) => void }) {
  const [mode, setMode] = useState<"keep" | "files">("keep");
  return (
    <div className="dialog-message">
      <p>决定如何处理磁盘上的游戏文件：</p>
      <label className="dialog-option">
        <input
          type="radio"
          name="delete-mode"
          checked={mode === "keep"}
          onChange={() => {
            setMode("keep");
            onChange(false);
          }}
        />
        仅从列表移除（保留文件，之后可重新扫描）
      </label>
      <label className="dialog-option">
        <input
          type="radio"
          name="delete-mode"
          checked={mode === "files"}
          onChange={() => {
            setMode("files");
            onChange(true);
          }}
        />
        同时删除版本目录（版本 JSON / 模组 / 存档）
      </label>
    </div>
  );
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

function CloneBody({
  initialName,
  onChange,
}: {
  initialName: string;
  onChange: (value: string) => void;
}) {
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
    return (
      <div className="java-picker">
        <Skeleton height={32} />
        <Skeleton height={120} />
      </div>
    );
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
        {runtimes.length === 0 && (
          <div className="java-list-empty muted">
            没有扫描到 Java。去「设置 → Java」安装一个，再回来选择。
          </div>
        )}
        {runtimes.map((runtime) => (
          <button
            key={runtime.path}
            type="button"
            className={`java-row${value === runtime.path ? " selected" : ""}`}
            onClick={() => onChange(runtime.path)}
          >
            <span
              className={`java-badge score-${
                runtime.suitabilityScore >= 80
                  ? "good"
                  : runtime.suitabilityScore >= 50
                    ? "fair"
                    : "poor"
              } tabular`}
            >
              {runtime.majorVersion}
            </span>
            <span className="java-row-main">
              <span className="java-row-title">
                {runtime.vendor} · {runtime.versionString}
                {runtime.isRecommended && <span className="chip chip-primary">推荐</span>}
              </span>
              <span className="java-row-path" title={runtime.path}>
                {runtime.path}
              </span>
            </span>
            <span className="java-row-score muted tabular">{runtime.suitabilityScore} 分</span>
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
    const instanceName =
      name.trim() || defaultInstanceName(selectedVersion.id, loader, loaderVersion);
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
    <div
      className="dialog-overlay"
      onMouseDown={(event) => event.target === event.currentTarget && onClose()}
    >
      <div className="dialog" style={{ width: 680 }} role="dialog" aria-label="新建实例">
        <header className="dialog-head">
          <div>
            <h2 className="dialog-title">新建实例</h2>
            <p className="dialog-subtitle">
              选择游戏版本与加载器；文件可以在创建后立即下载。
              {source && (
                <span className="muted">
                  （清单来源：{source === "bmclapi" ? "BMCLAPI 镜像" : "Mojang 官方"}）
                </span>
              )}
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
                <label className="search-field slim">
                  <Icon name="search" size={14} />
                  <input
                    placeholder="搜索版本…"
                    aria-label="搜索版本"
                    value={versionQuery}
                    onChange={(event) => setVersionQuery(event.target.value)}
                  />
                </label>
              </div>
              <div className="version-list scrollbar-slim">
                {versions === null && <Skeleton height={200} />}
                {versions !== null && filteredVersions.length === 0 && (
                  <div className="version-empty muted">没有匹配的版本</div>
                )}
                {filteredVersions.map((version) => (
                  <button
                    key={version.id}
                    type="button"
                    className={`version-row${selectedVersion?.id === version.id ? " selected" : ""}`}
                    onClick={() => setSelectedVersion(version)}
                  >
                    <span className="version-row-id tabular">{version.id}</span>
                    <span className={`version-kind kind-${version.kind}`}>
                      {version.kind === "release"
                        ? "正式"
                        : version.kind === "snapshot"
                          ? "快照"
                          : "旧版"}
                    </span>
                    <span className="version-row-date muted tabular">
                      {new Date(version.releasedAtMs).toLocaleDateString()}
                    </span>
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
                placeholder={
                  selectedVersion
                    ? defaultInstanceName(selectedVersion.id, loader, loaderVersion)
                    : "先选择版本"
                }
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
                    loader === "fabric"
                      ? "Fabric Loader 版本"
                      : loader === "quilt"
                        ? "Quilt Loader 版本"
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
                description={
                  loader === "fabric"
                    ? "原版与 Fabric 将依次下载安装"
                    : "创建后立即开始下载（可跳过，稍后在实例里下载）"
                }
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

function defaultInstanceName(
  versionId: string,
  loader: CreateLoader,
  loaderVersion: string,
): string {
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

/** 把报告按严重级别渲染；每条都给出文件名与原因，而不是只说「有问题」。 */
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
              name={
                issue.severity === "FATAL"
                  ? "error"
                  : issue.severity === "WARNING"
                    ? "warning"
                    : "info"
              }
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
