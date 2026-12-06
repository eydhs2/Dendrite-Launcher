import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  addGameDirectory,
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
  listGameDirectories,
  listGameVersions,
  listInstanceScanIssues,
  listLoaderVersions,
  loaderLabel,
  pickFile,
  scanMods,
  setActiveGameDirectory,
  updateInstance,
  type ExportModpackResult,
  type GameDirectoryList,
  type GameVersion,
  type Instance,
  type InstanceScanIssues,
  type InstanceScanProblem,
  type JavaRuntime,
  type LoaderVersion,
  type ModScanReport,
} from "../api";
import { Icon, type IconName } from "../icons";
import { navigate, type InstanceFocus } from "../nav";
import { useLaunch } from "../state/launch";
import { useStore } from "../state/store";
import {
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
import {
  ErrorState,
  InstanceMark,
  LoadingState,
  PageShell,
  instanceIsMissing,
  instanceIsScanOnly,
} from "../design";
import { useInstallRunner } from "./InstallDialog";
import { formatDate, formatDateTime, t, type MessageKey } from "../i18n";

/**
 * 实例管理（HMCL 式：左「游戏目录」列 + 右实例列表）。
 *
 * 信息层级（从上到下、从左到右）：
 *   1. 游戏目录列：切换目录即时换列表；末尾「新建 / 导入目录」「扫描已有实例」。
 *   2. 实例列表：32 图标（扫描器给的真实来源；没有真图时画版本色块）+ 名称 +
 *      副标题（版本 · 加载器 · 最近游玩）+ 行内动作（启动 / 日志 / 检查模组 / 更多）
 *      + 单选当前实例。
 *   3. 行内一切都能做：双击启动、右键菜单、行内按钮；仅「编辑设置」进右侧抽屉。
 *
 * 数据契约（P0-B · task-21）：availability=missing 显示「缺失」且不给启动按钮；
 * hasOverlay=false 是纯扫描条目（改设置时 Core 懒建叠加层，可「转为独立实例」）；
 * iconSource=version 没有真实图标，必须画「版本色块 + 首字母」，不能拿 grass 冒充。
 *
 * 性能：实例列表按固定行高虚拟化，1000 条也只渲染视口 + overscan 的行。
 */

// ---------------------------------------------------------------------------
//  扫描问题：kind → 文案 key（kind 本地化；message/detail 由 Core 直接给）
// ---------------------------------------------------------------------------

const SCAN_KIND_LABEL: Record<InstanceScanProblem["kind"], MessageKey> = {
  invalidId: "instances.scanKindInvalidId",
  emptyDirectory: "instances.scanKindEmptyDirectory",
  noManifest: "instances.scanKindNoManifest",
  malformedManifest: "instances.scanKindMalformedManifest",
  missingPrimaryJar: "instances.scanKindMissingPrimaryJar",
  missingParent: "instances.scanKindMissingParent",
  parentCycle: "instances.scanKindParentCycle",
  nestedVersion: "instances.scanKindNestedVersion",
  ioError: "instances.scanKindIoError",
  unknown: "instances.scanKindUnknown",
};

function scanKindLabel(kind: string): string {
  const key = SCAN_KIND_LABEL[kind as InstanceScanProblem["kind"]];
  return key ? t(key) : t("instances.scanKindUnknown");
}

// 图标位与两个语义务判定都下沉到 design（主页的当前实例卡 / 最近实例行也复用同一套规则）：
// iconSource=version 时必须画版本色块，不能拿 grass 冒充真实图标。
const isMissing = instanceIsMissing;
const isScanOnly = instanceIsScanOnly;

function loaderTextOf(instance: Instance): string {
  if (instance.loader === "vanilla") return t("instances.vanilla");
  return `${loaderLabel(instance.loader)}${instance.loaderVersion ? ` ${instance.loaderVersion}` : ""}`;
}

function lastPlayedTextOf(instance: Instance): string {
  return instance.lastPlayedAtMs > 0
    ? formatRelativeTime(instance.lastPlayedAtMs)
    : t("instances.neverPlayed");
}

// ---------------------------------------------------------------------------
//  页面
// ---------------------------------------------------------------------------

type StatusFilter = "all" | "running" | "missing";

/** 实例行固定高度（虚拟化步长）；与 CSS 的 .inst-list-slot 高度保持一致。 */
const INSTANCE_ROW_HEIGHT = 56;
/** 视口外多渲染几行，滚动时不出现白缝。 */
const OVERSCAN = 6;

export default function Instances({
  focus = null,
  onFocusConsumed,
}: {
  /** 跨页意图：其它页面要求打开某实例的详情抽屉 */
  focus?: InstanceFocus | null;
  onFocusConsumed?: () => void;
}) {
  const {
    instances,
    instancesLoading,
    reloadInstances,
    selectInstance,
    selectedInstanceId,
    coreError,
    reconnect,
  } = useStore();
  const { sessions, start, stop } = useLaunch();
  const [detailId, setDetailId] = useState<string | null>(null);
  const [createOpen, setCreateOpen] = useState(false);
  const [query, setQuery] = useState("");
  const [filter, setFilter] = useState<StatusFilter>("all");
  const [directories, setDirectories] = useState<GameDirectoryList | null>(null);
  const [directoriesLoading, setDirectoriesLoading] = useState(true);
  const [switchingDir, setSwitchingDir] = useState<string | null>(null);
  const [issues, setIssues] = useState<InstanceScanIssues | null>(null);
  const [scanOpen, setScanOpen] = useState(false);
  const [scanLoading, setScanLoading] = useState(false);
  const [contextMenu, setContextMenu] = useState<{ instance: Instance; x: number; y: number } | null>(
    null,
  );
  const notify = useSnackbar();
  const dialog = useDialog();
  const runner = useInstallRunner();

  // 消费跨页意图：主页行内「设置」→ 实例页直接打开该实例的抽屉
  useEffect(() => {
    if (!focus || focus.kind !== "detail") return;
    setDetailId(focus.instanceId);
    onFocusConsumed?.();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [focus?.instanceId, focus?.kind]);

  const detail = detailId ? instances.find((item) => item.instanceId === detailId) ?? null : null;

  const loadIssues = useCallback(async () => {
    setScanLoading(true);
    try {
      setIssues(await listInstanceScanIssues());
    } catch {
      setIssues(null);
    } finally {
      setScanLoading(false);
    }
  }, []);

  const loadDirectories = useCallback(async () => {
    try {
      setDirectories(await listGameDirectories());
    } catch {
      setDirectories(null);
    } finally {
      setDirectoriesLoading(false);
    }
  }, []);

  /** 列表 + 目录 + 识别问题一起刷新：删除/创建/切目录后读数保持一致。 */
  const refreshAll = useCallback(async () => {
    await reloadInstances();
    await Promise.all([loadDirectories(), loadIssues()]);
  }, [reloadInstances, loadDirectories, loadIssues]);

  useEffect(() => {
    void loadDirectories();
    void loadIssues();
  }, [loadDirectories, loadIssues]);

  const refreshRunning = useCallback(() => {
    // 运行态由 store 的 4s 轮询维护；这里只在启动/停止后立刻拉实例列表
    void reloadInstances();
  }, [reloadInstances]);

  const activePath = directories?.activePath ?? "";
  const missingCount = instances.filter(isMissing).length;
  const runningCount = instances.filter(
    (instance) => instance.isRunning || sessions.get(instance.instanceId)?.running,
  ).length;

  const filtered = useMemo(() => {
    const keyword = query.trim().toLowerCase();
    return instances
      .filter((instance) => {
        if (filter === "running" && !instance.isRunning) return false;
        if (filter === "missing" && !isMissing(instance)) return false;
        if (!keyword) return true;
        return (
          instance.name.toLowerCase().includes(keyword) ||
          instance.gameVersion.toLowerCase().includes(keyword) ||
          (instance.versionId ?? "").toLowerCase().includes(keyword) ||
          loaderLabel(instance.loader).toLowerCase().includes(keyword)
        );
      })
      .sort((a, b) => {
        // 缺失条目排最后；其余按最近游玩；都没玩过时按名称，保证顺序稳定
        const missingRank = Number(isMissing(a)) - Number(isMissing(b));
        if (missingRank !== 0) return missingRank;
        if (b.lastPlayedAtMs !== a.lastPlayedAtMs) return b.lastPlayedAtMs - a.lastPlayedAtMs;
        return a.name.localeCompare(b.name);
      });
  }, [instances, filter, query]);

  const issueCount = issues?.problems.length ?? 0;

  // -------------------------------------------------------------------------
  //  游戏目录
  // -------------------------------------------------------------------------

  const switchDirectory = async (path: string) => {
    if (path === activePath || switchingDir !== null) return;
    setSwitchingDir(path);
    try {
      const next = await setActiveGameDirectory(path);
      setDirectories(next);
      await reloadInstances();
      await loadIssues();
      notify(t("instances.switchedDirectory", { path }));
    } catch (error) {
      notify(t("instances.switchDirectoryFailed", { value: String(error) }), "error");
    } finally {
      setSwitchingDir(null);
    }
  };

  const addDirectory = async () => {
    const path = await pickFile(t("instances.newOrImportDirectory"));
    if (!path) return;
    try {
      const next = await addGameDirectory(path);
      setDirectories(next);
      notify(t("instances.addedDirectory"));
    } catch (error) {
      notify(t("instances.addDirectoryFailed", { value: String(error) }), "error");
    }
  };

  /** 「扫描已有实例」就是只读重扫一遍：不建实例、不改磁盘。 */
  const rescan = async () => {
    await refreshAll();
  };

  // -------------------------------------------------------------------------
  //  实例操作
  // -------------------------------------------------------------------------

  /** 选一个本地 .mrpack 导入：后端会连带补齐原版 / 加载器并建实例。 */
  const importModpackFile = async () => {
    const path = await pickFile(t("instances.chooseModpack"), ["mrpack", "zip"]);
    if (!path) return;
    runner({
      title: t("instances.importModpack"),
      run: (onEvent) => installModpack(onEvent, { modpackPath: path }),
      onSettled: () => void refreshAll(),
    });
  };

  const launchInstance = (instance: Instance) => {
    if (isMissing(instance)) return;
    selectInstance(instance.instanceId);
    void start(instance.instanceId)
      .then(() => refreshRunning())
      .catch((error) => notify(t("instances.launchFailed", { value: String(error) }), "error"));
  };

  const stopInstance = (instance: Instance) => {
    void stop(instance.instanceId).then(() => refreshRunning());
  };

  /** 从实例页看日志：日志面板在主页启动区下方，带上下文跳回去并展开。 */
  const openConsole = (instance: Instance) => {
    selectInstance(instance.instanceId);
    navigate({ page: "home", instanceId: instance.instanceId, focus: "console" });
  };

  /** 模组检查：本地只读、不联网，所以可以随手点。 */
  const openModScan = async (instance: Instance) => {
    let report: ModScanReport;
    try {
      report = await scanMods(instance.instanceId);
    } catch (error) {
      notify(t("instances.modCheckFailed", { value: String(error) }), "error");
      return;
    }
    dialog.showDialog({
      title: t("instances.modCheck", { name: instance.name }),
      subtitle: t("instances.jarsRecognizedMs", {
        jarCount: report.jarCount,
        recognisedMods: report.recognisedMods,
        elapsedMs: report.elapsedMs,
      }),
      width: 640,
      children: <ModScanBody report={report} />,
      actions: [
        {
          label: t("instances.copyReport"),
          variant: "text",
          icon: "copy",
          onClick: () => {
            void navigator.clipboard
              ?.writeText(renderModScanText(instance.name, report))
              .then(() => notify(t("instances.checkReportCopied")))
              .catch(() => notify(t("instances.copyFailedSelectTheText"), "error"));
          },
        },
        { label: t("instances.close"), variant: "tonal", autoFocus: true },
      ],
    });
  };

  /** 删除确认：先问「文件怎么处理」，再执行；不可逆动作必须走确认框。 */
  const removeInstance = async (instance: Instance) => {
    let deleteFiles = false;
    const confirmed = await dialog.confirm({
      title: t("instances.deleteInstance", { name: instance.name }),
      message: (
        <DeleteModeBody
          onChange={(value) => {
            deleteFiles = value;
          }}
        />
      ),
      confirmLabel: t("instances.delete"),
      danger: true,
    });
    if (!confirmed) return;
    try {
      const result = await deleteInstance(instance.instanceId, deleteFiles);
      if (result.deleted) {
        notify(t("instances.instanceDeleted"));
        setDetailId((current) => (current === instance.instanceId ? null : current));
        void refreshAll();
      } else {
        notify(t("instances.couldnTDelete", { reason: result.reason }), "error");
      }
    } catch (error) {
      notify(t("instances.deleteFailed", { value: String(error) }), "error");
    }
  };

  /** 缺失实例：只移除启动器配置（不碰磁盘）——这是它唯一的修复入口。 */
  const removeMissingConfig = async (instance: Instance) => {
    const confirmed = await dialog.confirm({
      title: t("instances.removeConfigTitle", { name: instance.name }),
      message: t("instances.removeConfigMessage"),
      confirmLabel: t("instances.removeConfig"),
      danger: true,
    });
    if (!confirmed) return;
    try {
      const result = await deleteInstance(instance.instanceId, false);
      if (result.deleted) {
        notify(t("instances.removeConfigDone"));
        setDetailId((current) => (current === instance.instanceId ? null : current));
        void refreshAll();
      } else {
        notify(t("instances.couldnTDelete", { reason: result.reason }), "error");
      }
    } catch (error) {
      notify(t("instances.removeConfigFailed", { value: String(error) }), "error");
    }
  };

  /**
   * 转为独立实例：走既有 CreateInstance(versionId, isolation=true)。
   *
   * 为什么不是改 hasOverlay 的开关：隔离实例需要一份独立数据目录骨架，
   * 这是 Core 的 create 流程，不是 UI 能「改个字段」的事。
   */
  const convertToIsolated = async (instance: Instance) => {
    const versionId = instance.versionId || instance.gameVersion;
    try {
      const created = await createInstance(instance.name, versionId, instance.maxMemoryMb, {
        isolation: true,
      });
      notify(t("instances.convertDone"));
      await refreshAll();
      selectInstance(created.instanceId);
      setDetailId(created.instanceId);
    } catch (error) {
      notify(t("instances.convertFailed", { value: String(error) }), "error");
    }
  };

  // -------------------------------------------------------------------------
  //  右键 / 更多菜单
  // -------------------------------------------------------------------------

  const openContextMenu = (instance: Instance, x: number, y: number) => {
    setContextMenu({ instance, x, y });
  };

  const menuActionsOf = (instance: Instance): MenuAction[] => {
    const missing = isMissing(instance);
    const scanOnly = isScanOnly(instance);
    const running = instance.isRunning || Boolean(sessions.get(instance.instanceId)?.running);
    if (missing) {
      return [
        {
          icon: "pen",
          label: t("instances.editInstance"),
          run: () => setDetailId(instance.instanceId),
        },
        {
          icon: "trash",
          label: t("instances.removeConfig"),
          danger: true,
          run: () => void removeMissingConfig(instance),
        },
      ];
    }
    return [
      running
        ? {
            icon: "stop",
            label: t("instances.stopGame"),
            run: () => stopInstance(instance),
          }
        : {
            icon: "play",
            label: t("instances.launch"),
            run: () => launchInstance(instance),
          },
      {
        icon: "terminal",
        label: t("instances.openLog"),
        run: () => openConsole(instance),
      },
      {
        icon: "bug",
        label: t("instances.checkMods"),
        run: () => void openModScan(instance),
      },
      {
        icon: "pen",
        label: t("instances.editInstance"),
        run: () => setDetailId(instance.instanceId),
      },
      ...(scanOnly
        ? [
            {
              icon: "layers" as IconName,
              label: t("instances.convertToIsolated"),
              run: () => void convertToIsolated(instance),
            },
          ]
        : []),
      // 纯扫描条目没有叠加层：Core 明确拒绝删除，菜单里就不给这个动作
      ...(scanOnly
        ? []
        : [
            {
              icon: "trash" as IconName,
              label: t("instances.deleteInstance2"),
              danger: true,
              run: () => void removeInstance(instance),
            },
          ]),
    ];
  };

  const empty = !instancesLoading && instances.length === 0;
  const currentId = selectedInstanceId;

  // -------------------------------------------------------------------------
  //  渲染
  // -------------------------------------------------------------------------

  return (
    <PageShell
      className="inst-page"
      title={t("instances.instanceManagement")}
      subtitle={t("instances.eachInstanceIsItsOwn")}
      actions={
        <>
          <Button
            variant={empty ? "outlined" : "filled"}
            icon="plus"
            onClick={() => setCreateOpen(true)}
          >
            {t("instances.newInstance")}
          </Button>
          <Button variant="outlined" icon="package" onClick={() => void importModpackFile()}>
            {t("instances.importModpack")}
          </Button>
          <IconButton
            icon="refresh"
            label={t("instances.refreshInstanceList")}
            onClick={() => void refreshAll()}
          />
        </>
      }
    >
      <div className="inst-layout">
        <GameDirectories
          directories={directories}
          loading={directoriesLoading}
          switchingPath={switchingDir}
          onSwitch={(path) => void switchDirectory(path)}
          onAdd={() => void addDirectory()}
          onScan={() => void rescan()}
        />

        <section className="inst-main" aria-label={t("instances.allInstances")}>
          {coreError && instances.length > 0 && (
            <div className="banner banner-error" role="alert">
              <Icon name="warning" size={16} />
              <span className="grow">{t("instances.coreDisconnectedTheListBelow")}</span>
              <Button variant="text" icon="refresh" onClick={() => void reconnect()}>
                {t("instances.reconnect")}
              </Button>
            </div>
          )}

          {instances.length > 0 && (
            <div className="inst-toolbar">
              <label className="search-field inst-search">
                <Icon name="search" size={16} />
                <input
                  type="search"
                  aria-label={t("instances.searchInstances")}
                  placeholder={t("instances.searchInstancesVersionsOrLoaders")}
                  value={query}
                  onChange={(event) => setQuery(event.target.value)}
                />
              </label>
              <Segmented<StatusFilter>
                value={filter}
                onChange={setFilter}
                options={[
                  { value: "all", label: t("instances.all", { length: instances.length }) },
                  { value: "running", label: t("instances.running", { runningCount }) },
                  { value: "missing", label: t("instances.missing", { missingCount }) },
                ]}
              />
              <button
                type="button"
                className={`btn btn-text inst-scan-button${issueCount > 0 ? " has-issues" : ""}`}
                data-scan-issues-button="true"
                onClick={() => {
                  setScanOpen(true);
                  void loadIssues();
                }}
                title={t("instances.identifyIssuesSubtitle")}
              >
                <Icon name="warning" size={16} />
                {t("instances.identifyIssues")}
                {issueCount > 0 && <span className="inst-issue-count tabular">{issueCount}</span>}
              </button>
              <span className="inst-toolbar-hint">{t("instances.doubleClickToLaunch")}</span>
            </div>
          )}

          {instancesLoading ? (
            <LoadingState label={t("instances.loadingInstances")} rows={6} withTrailing={false} />
          ) : coreError && instances.length === 0 ? (
            <ErrorState
              title={t("instances.couldnTLoadTheInstance")}
              message={t("instances.withCoreDisconnectedTheLauncher")}
              onRetry={() => void reconnect()}
            />
          ) : instances.length === 0 ? (
            <InstanceEmpty
              onInstall={() => navigate("download")}
              onScan={() => void rescan()}
              onImport={() => void importModpackFile()}
            />
          ) : filtered.length === 0 ? (
            <div className="inst-no-match" role="status">
              <Icon name="search" size={16} />
              <span className="grow">{t("instances.noMatchingInstancesTryAnother")}</span>
              <Button
                variant="text"
                onClick={() => {
                  setQuery("");
                  setFilter("all");
                }}
              >
                {t("instances.clearFilters")}
              </Button>
            </div>
          ) : (
            <>
              <div className="inst-list-head" aria-hidden="true">
                <span className="inst-list-head-radio" />
                <span>{t("instances.name")}</span>
                <span className="inst-list-head-actions">{t("instances.actions")}</span>
              </div>
              <VirtualInstanceList
                key={`${activePath}:${query}:${filter}`}
                instances={filtered}
                currentId={currentId}
                sessions={sessions}
                onOpen={(instance) => setDetailId(instance.instanceId)}
                onSelect={(instance) => selectInstance(instance.instanceId)}
                onLaunch={launchInstance}
                onStop={stopInstance}
                onLog={openConsole}
                onScan={(instance) => void openModScan(instance)}
                onMore={(instance, x, y) => openContextMenu(instance, x, y)}
                onContextMenu={(instance, event) => {
                  event.preventDefault();
                  openContextMenu(instance, event.clientX, event.clientY);
                }}
              />
              <div className="inst-list-foot">
                <span className="tabular">
                  {query.trim() || filter !== "all"
                    ? t("instances.filteredCount", {
                        filtered: filtered.length,
                        total: instances.length,
                      })
                    : t("instances.totalInstances", { count: instances.length })}
                </span>
                <span className="inst-foot-hint">{t("instances.virtualizedHint")}</span>
              </div>
            </>
          )}
        </section>
      </div>

      {detail && (
        <InstanceDetailDrawer
          key={detail.instanceId}
          instance={detail}
          onClose={() => setDetailId(null)}
          onChanged={() => void refreshAll()}
          onDelete={() => void removeInstance(detail)}
          onRemoveConfig={() => void removeMissingConfig(detail)}
          onConvert={() => void convertToIsolated(detail)}
          onLaunch={() => {
            launchInstance(detail);
            setDetailId(null);
          }}
        />
      )}

      {scanOpen && (
        <ScanIssuesDrawer
          issues={issues}
          loading={scanLoading}
          onClose={() => setScanOpen(false)}
          onRescan={() => void loadIssues()}
        />
      )}

      {contextMenu && (
        <InstanceContextMenu
          instance={contextMenu.instance}
          x={contextMenu.x}
          y={contextMenu.y}
          actions={menuActionsOf(contextMenu.instance)}
          onClose={() => setContextMenu(null)}
        />
      )}

      {createOpen && (
        <CreateInstanceDialog
          onClose={() => setCreateOpen(false)}
          onCreated={(instance) => {
            setCreateOpen(false);
            void refreshAll();
            selectInstance(instance.instanceId);
          }}
        />
      )}
    </PageShell>
  );
}

// ---------------------------------------------------------------------------
//  游戏目录列
// ---------------------------------------------------------------------------

function GameDirectories({
  directories,
  loading,
  switchingPath,
  onSwitch,
  onAdd,
  onScan,
}: {
  directories: GameDirectoryList | null;
  loading: boolean;
  switchingPath: string | null;
  onSwitch: (path: string) => void;
  onAdd: () => void;
  onScan: () => void;
}) {
  const items = directories?.directories ?? [];
  return (
    <aside className="inst-dirs" aria-label={t("instances.gameDirectories")}>
      <div className="inst-dirs-head">
        <span className="inst-dirs-title">{t("instances.gameDirectories")}</span>
        <span className="inst-dirs-count tabular">{items.length}</span>
      </div>

      {loading && items.length === 0 ? (
        <div className="inst-dirs-loading">
          <Skeleton height={44} />
          <Skeleton height={44} />
        </div>
      ) : (
        <div className="inst-dir-list" role="listbox" aria-label={t("instances.gameDirectories")}>
          {items.map((directory) => {
            const active = directory.isActive;
            const switching = switchingPath === directory.path;
            return (
              <button
                key={directory.path}
                type="button"
                role="option"
                aria-selected={active}
                className={`inst-dir${active ? " is-active" : ""}`}
                onClick={() => onSwitch(directory.path)}
                disabled={switching || active}
                title={directory.path}
              >
                <span className="inst-dir-icon" aria-hidden="true">
                  <Icon name="folder" size={16} />
                </span>
                <span className="inst-dir-main">
                  <span className="inst-dir-path">{directory.path}</span>
                  <span className="inst-dir-meta tabular">
                    {t("instances.directoryVersionCount", { count: directory.versionCount })}
                    {directory.isPlatformDefault ? ` · ${t("instances.directoryDefault")}` : ""}
                  </span>
                </span>
                <span className="inst-dir-mark" aria-hidden="true">
                  {switching ? <span className="spinner" /> : active ? <Icon name="check" size={14} /> : null}
                </span>
              </button>
            );
          })}
        </div>
      )}

      <div className="inst-dir-actions">
        <Button variant="outlined" icon="plus" onClick={onAdd}>
          {t("instances.newOrImportDirectory")}
        </Button>
        <Button variant="text" icon="search" onClick={onScan}>
          {t("instances.scanExisting")}
        </Button>
        <p className="inst-dir-hint">{t("instances.directorySwitchHint")}</p>
      </div>
    </aside>
  );
}

// ---------------------------------------------------------------------------
//  虚拟化实例列表
// ---------------------------------------------------------------------------

function VirtualInstanceList({
  instances,
  currentId,
  sessions,
  onOpen,
  onSelect,
  onLaunch,
  onStop,
  onLog,
  onScan,
  onMore,
  onContextMenu,
}: {
  instances: Instance[];
  currentId: string | null;
  sessions: ReadonlyMap<string, { running: boolean }>;
  onOpen: (instance: Instance) => void;
  onSelect: (instance: Instance) => void;
  onLaunch: (instance: Instance) => void;
  onStop: (instance: Instance) => void;
  onLog: (instance: Instance) => void;
  onScan: (instance: Instance) => void;
  onMore: (instance: Instance, x: number, y: number) => void;
  onContextMenu: (instance: Instance, event: React.MouseEvent) => void;
}) {
  const viewportRef = useRef<HTMLDivElement | null>(null);
  const [scrollTop, setScrollTop] = useState(0);
  const [viewportHeight, setViewportHeight] = useState(480);

  useEffect(() => {
    const element = viewportRef.current;
    if (!element) return;
    const measure = () => setViewportHeight(element.clientHeight);
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(element);
    return () => observer.disconnect();
  }, []);

  const start = Math.max(0, Math.floor(scrollTop / INSTANCE_ROW_HEIGHT) - OVERSCAN);
  const end = Math.min(
    instances.length,
    Math.ceil((scrollTop + viewportHeight) / INSTANCE_ROW_HEIGHT) + OVERSCAN,
  );
  const visible = instances.slice(start, end);

  return (
    <div
      className="inst-list"
      ref={viewportRef}
      role="listbox"
      aria-label={t("instances.allInstances")}
      onScroll={(event) => setScrollTop(event.currentTarget.scrollTop)}
    >
      <div className="inst-list-inner" style={{ height: instances.length * INSTANCE_ROW_HEIGHT }}>
        {visible.map((instance, index) => (
          <div
            key={instance.instanceId}
            className="inst-list-slot"
            style={{
              height: INSTANCE_ROW_HEIGHT,
              transform: `translateY(${(start + index) * INSTANCE_ROW_HEIGHT}px)`,
            }}
          >
            <InstanceRow
              instance={instance}
              current={instance.instanceId === currentId}
              running={
                instance.isRunning || Boolean(sessions.get(instance.instanceId)?.running)
              }
              onOpen={() => onOpen(instance)}
              onSelect={() => onSelect(instance)}
              onLaunch={() => onLaunch(instance)}
              onStop={() => onStop(instance)}
              onLog={() => onLog(instance)}
              onScan={() => onScan(instance)}
              onMore={(x, y) => onMore(instance, x, y)}
              onContextMenu={(event) => onContextMenu(instance, event)}
            />
          </div>
        ))}
      </div>
    </div>
  );
}

// ---------------------------------------------------------------------------
//  列表行
// ---------------------------------------------------------------------------

function InstanceRow({
  instance,
  current,
  running,
  onOpen,
  onSelect,
  onLaunch,
  onStop,
  onLog,
  onScan,
  onMore,
  onContextMenu,
}: {
  instance: Instance;
  current: boolean;
  running: boolean;
  onOpen: () => void;
  onSelect: () => void;
  onLaunch: () => void;
  onStop: () => void;
  onLog: () => void;
  onScan: () => void;
  onMore: (x: number, y: number) => void;
  onContextMenu: (event: React.MouseEvent) => void;
}) {
  const missing = isMissing(instance);
  const scanOnly = isScanOnly(instance);
  const loaderText = loaderTextOf(instance);
  return (
    <article
      className={`instance-card${current ? " is-current" : ""}${missing ? " is-missing" : ""}`}
      data-instance-id={instance.instanceId}
      data-icon-source={instance.iconSource ?? "unknown"}
      data-availability={instance.availability ?? "unknown"}
      data-overlay={instance.hasOverlay === false ? "scan" : "overlay"}
      role="option"
      aria-selected={current}
      onDoubleClick={() => {
        if (!missing) onLaunch();
      }}
      onContextMenu={onContextMenu}
    >
      <button
        type="button"
        className={`inst-current-btn${current ? " is-on" : ""}`}
        aria-pressed={current}
        aria-label={current ? t("instances.alreadyCurrent") : t("instances.setAsCurrent")}
        title={current ? t("instances.alreadyCurrent") : t("instances.setAsCurrent")}
        onClick={(event) => {
          event.stopPropagation();
          onSelect();
        }}
      >
        <span className="inst-radio" aria-hidden="true">
          {current && <Icon name="check" size={14} />}
        </span>
      </button>

      <div
        className="instance-card-head"
        role="button"
        tabIndex={0}
        aria-label={t("instances.openSettingsFor", { name: instance.name })}
        onClick={onOpen}
        onKeyDown={(event) => {
          if (event.key === "Enter" || event.key === " ") {
            event.preventDefault();
            onOpen();
          }
        }}
      >
        <InstanceMark instance={instance} size={32} />
        <span className="inst-name-block">
          <span className="inst-name" title={instance.name}>
            {instance.name}
          </span>
          <span className="inst-sub">
            <span className="tabular inst-sub-version">{instance.gameVersion}</span>
            <span className="inst-sub-sep" aria-hidden="true" />
            <span className="inst-sub-loader">{loaderText}</span>
            <span className="inst-sub-sep" aria-hidden="true" />
            <span className="tabular">{lastPlayedTextOf(instance)}</span>
            {missing && <span className="chip chip-error inst-tag">{t("instances.missingTag")}</span>}
            {scanOnly && !missing && (
              <span className="chip inst-tag" title={t("instances.scanOnlyHint")}>
                {t("instances.scanOnlyTag")}
              </span>
            )}
            {current && <span className="inst-current-tag">{t("instances.currentTag")}</span>}
          </span>
        </span>
      </div>

      <div className="instance-card-actions">
        {missing ? (
          <IconButton
            icon="trash"
            label={t("instances.removeConfig")}
            size={16}
            onClick={onOpen}
          />
        ) : running ? (
          <IconButton icon="stop" label={t("instances.stopGame")} size={16} onClick={onStop} />
        ) : (
          <IconButton icon="play" label={t("instances.launch")} size={16} onClick={onLaunch} />
        )}
        <IconButton icon="terminal" label={t("instances.openLog")} size={16} onClick={onLog} />
        <IconButton icon="bug" label={t("instances.checkMods")} size={16} onClick={onScan} />
        <IconButton
          icon="moreH"
          label={t("instances.moreActions")}
          size={16}
          onClick={(event) => {
            const rect = event.currentTarget.getBoundingClientRect();
            onMore(Math.round(rect.right - 188), Math.round(rect.bottom + 4));
          }}
        />
      </div>
    </article>
  );
}

// ---------------------------------------------------------------------------
//  右键 / 更多菜单
// ---------------------------------------------------------------------------

interface MenuAction {
  icon: IconName;
  label: string;
  danger?: boolean;
  run: () => void;
}

function InstanceContextMenu({
  instance,
  x,
  y,
  actions,
  onClose,
}: {
  instance: Instance;
  x: number;
  y: number;
  actions: MenuAction[];
  onClose: () => void;
}) {
  const ref = useRef<HTMLDivElement | null>(null);
  // 菜单不能出视口：右/下越界时往回贴（不依赖 CSS max-width 猜高度）
  const width = 200;
  const height = actions.length * 32 + 16;
  const left = Math.max(8, Math.min(x, window.innerWidth - width - 8));
  const top = Math.max(8, Math.min(y, window.innerHeight - height - 8));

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
    <div
      className="inst-context"
      role="menu"
      aria-label={t("instances.instanceActions")}
      style={{ left, top, width }}
      ref={ref}
      data-instance-menu={instance.instanceId}
    >
      {actions.map((action) => (
        <button
          key={action.label}
          type="button"
          role="menuitem"
          className={`inst-menu-item${action.danger ? " is-danger" : ""}`}
          onClick={() => {
            onClose();
            action.run();
          }}
        >
          <Icon name={action.icon} size={16} />
          {action.label}
        </button>
      ))}
    </div>
  );
}

// ---------------------------------------------------------------------------
//  空态（整块可点：安装第一个版本；同时给扫描 / 导入两个明确出口）
// ---------------------------------------------------------------------------

function InstanceEmpty({
  onInstall,
  onScan,
  onImport,
}: {
  onInstall: () => void;
  onScan: () => void;
  onImport: () => void;
}) {
  return (
    <div
      className="inst-empty"
      role="group"
      aria-label={t("instances.emptyInstall")}
      onClick={onInstall}
    >
      <div className="inst-empty-mark" aria-hidden="true">
        <Icon name="folder" size={24} />
      </div>
      <div className="inst-empty-title">{t("instances.emptyTitle")}</div>
      <p className="inst-empty-desc">{t("instances.emptyDescription")}</p>
      <div className="inst-empty-actions">
        <Button
          variant="filled"
          icon="download"
          onClick={(event) => {
            event.stopPropagation();
            onInstall();
          }}
        >
          {t("instances.emptyInstall")}
        </Button>
        <Button
          variant="outlined"
          icon="search"
          onClick={(event) => {
            event.stopPropagation();
            onScan();
          }}
        >
          {t("instances.emptyScan")}
        </Button>
        <Button
          variant="outlined"
          icon="package"
          onClick={(event) => {
            event.stopPropagation();
            onImport();
          }}
        >
          {t("instances.emptyImport")}
        </Button>
      </div>
      <span className="inst-empty-hint">{t("instances.emptyScannedNone")}</span>
    </div>
  );
}

// ---------------------------------------------------------------------------
//  识别问题抽屉（ListInstanceScanIssues）
// ---------------------------------------------------------------------------

function ScanIssuesDrawer({
  issues,
  loading,
  onClose,
  onRescan,
}: {
  issues: InstanceScanIssues | null;
  loading: boolean;
  onClose: () => void;
  onRescan: () => void;
}) {
  const notify = useSnackbar();
  const problems = issues?.problems ?? [];
  const stats = issues?.stats ?? null;
  const [expanded, setExpanded] = useState<Record<number, boolean>>({});
  const blockingCount = problems.filter((problem) => problem.blocking).length;

  const copyDiagnostics = () => {
    const text = [
      `[Dendrite] 实例识别问题 · ${stats?.gameDirectory ?? ""}`,
      ...problems.map((problem) => {
        const lines = [
          `- [${problem.blocking ? "blocking" : "info"}] ${scanKindLabel(problem.kind)} · ${problem.directoryId}`,
          `  path: ${problem.directoryPath}`,
          problem.manifestPath ? `  manifest: ${problem.manifestPath}` : "",
          `  message: ${problem.message}`,
          problem.detail ? `  detail: ${problem.detail}` : "",
        ];
        return lines.filter(Boolean).join("\n");
      }),
    ].join("\n");
    void navigator.clipboard
      ?.writeText(text)
      .then(() => notify(t("instances.scanDiagnosticsCopied")))
      .catch(() => notify(t("instances.copyFailedSelectTheText"), "error"));
  };

  return (
    <>
      <div className="drawer-overlay" onClick={onClose} />
      <aside className="drawer inst-scan-drawer" aria-label={t("instances.identifyIssuesTitle")}>
        <header className="drawer-head">
          <div className="drawer-title">
            <h2>{t("instances.identifyIssuesTitle")}</h2>
            <p className="muted">
              {problems.length > 0
                ? `${blockingCount} / ${problems.length}`
                : t("instances.scanNoIssues")}
            </p>
          </div>
          <IconButton icon="close" label={t("instances.close")} onClick={onClose} />
        </header>

        <div className="drawer-body">
          {stats && (
            <p className="inst-scan-stats tabular">
              {t("instances.scanStats", {
                scanned: stats.scannedDirectories,
                elapsed: stats.elapsedMs,
                cache: stats.cacheHits,
              })}
            </p>
          )}
          <p className="muted inst-scan-note">{t("instances.identifyIssuesSubtitle")}</p>

          {loading && problems.length === 0 ? (
            <LoadingState label={t("instances.loadingInstances")} rows={4} withTrailing={false} />
          ) : problems.length === 0 ? (
            <div className="inst-scan-empty" role="status">
              <Icon name="check" size={20} />
              <div>
                <div className="inst-scan-empty-title">{t("instances.scanNoIssues")}</div>
                <p className="muted">{t("instances.scanNoIssuesHint")}</p>
              </div>
            </div>
          ) : (
            <div className="inst-issue-list" role="list">
              {problems.map((problem, index) => {
                const open = expanded[index] ?? false;
                return (
                  <article
                    key={`${problem.directoryPath}:${problem.kind}`}
                    className={`inst-issue${problem.blocking ? " is-blocking" : ""}`}
                    role="listitem"
                    data-scan-kind={problem.kind}
                  >
                    <header className="inst-issue-head">
                      <span className="inst-issue-kind">{scanKindLabel(problem.kind)}</span>
                      <span className={`chip ${problem.blocking ? "chip-error" : "chip-warning"}`}>
                        {problem.blocking
                          ? t("instances.scanBlocking")
                          : t("instances.scanNonBlocking")}
                      </span>
                      <span className="inst-issue-id mono selectable">{problem.directoryId}</span>
                    </header>
                    <p className="inst-issue-message">{problem.message}</p>
                    <div className="inst-issue-path mono selectable">{problem.directoryPath}</div>
                    {problem.detail !== "" && (
                      <>
                        <button
                          type="button"
                          className="btn btn-text inst-issue-toggle"
                          onClick={() =>
                            setExpanded((current) => ({ ...current, [index]: !open }))
                          }
                        >
                          {open ? t("instances.scanHideReason") : t("instances.scanViewReason")}
                        </button>
                        {open && <pre className="inst-issue-detail selectable">{problem.detail}</pre>}
                      </>
                    )}
                  </article>
                );
              })}
            </div>
          )}
        </div>

        <footer className="drawer-foot">
          <div className="drawer-foot-actions">
            <Button variant="text" icon="copy" onClick={copyDiagnostics}>
              {t("instances.scanCopyDiagnostics")}
            </Button>
            <Button variant="outlined" icon="refresh" loading={loading} onClick={onRescan}>
              {t("instances.reloadScan")}
            </Button>
            <Button variant="tonal" onClick={onClose}>
              {t("instances.close")}
            </Button>
          </div>
        </footer>
      </aside>
    </>
  );
}

// ---------------------------------------------------------------------------
//  实例详情抽屉（一张长滚动承载全部设置；M2 起无页签）
// ---------------------------------------------------------------------------

function InstanceDetailDrawer({
  instance,
  onClose,
  onChanged,
  onDelete,
  onRemoveConfig,
  onConvert,
  onLaunch,
}: {
  instance: Instance;
  onClose: () => void;
  onChanged: () => void;
  onDelete: () => void;
  onRemoveConfig: () => void;
  onConvert: () => void;
  onLaunch: () => void;
}) {
  const notify = useSnackbar();
  const dialog = useDialog();
  const runner = useInstallRunner();
  const { activeAccount } = useStore();
  const missing = isMissing(instance);
  const scanOnly = isScanOnly(instance);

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
        // 实例 Java：非空 = pin 到该路径；空 = 恢复「跟随全局默认 / 自动选择」。
        // 协议里空串 javaPath 是「不修改」（历史语义），所以清空必须走 clearJavaPath。
        ...(draft.javaPath.trim()
          ? { javaPath: draft.javaPath.trim() }
          : { clearJavaPath: true }),
        maxMemoryMb: draft.maxMemoryMb,
        minMemoryMb: draft.minMemoryMb,
        windowWidth: draft.windowWidth,
        windowHeight: draft.windowHeight,
        notes: draft.notes,
        extraJvmArgs: splitArgs(draft.extraJvmArgs),
        extraGameArgs: splitArgs(draft.extraGameArgs),
        iconPath: draft.iconPath,
      });
      notify(t("instances.instanceSettingsSaved"));
      onChanged();
      onClose();
    } catch (error) {
      notify(t("instances.saveFailed", { value: String(error) }), "error");
    } finally {
      setSaving(false);
    }
  };

  const openClone = () => {
    let name = t("instances.copy", { name: instance.name });
    dialog.showDialog({
      title: t("instances.cloneInstance"),
      children: (
        <CloneBody
          initialName={name}
          onChange={(value) => {
            name = value;
          }}
        />
      ),
      actions: [
        { label: t("instances.cancel"), variant: "text" },
        {
          label: t("instances.clone"),
          icon: "copy",
          autoFocus: true,
          onClick: () => {
            void cloneInstance(instance.instanceId, name, true, false, false)
              .then(() => {
                notify(t("instances.cloneComplete"));
                onChanged();
              })
              .catch((error) =>
                notify(t("instances.cloneFailed", { value: String(error) }), "error"),
              );
          },
        },
      ],
    });
  };

  const downloadFiles = () => {
    runner({
      title: t("instances.downloadGameFiles", { gameVersion: instance.gameVersion }),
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
      notify(t("instances.exportFailed", { value: String(error) }), "error");
      return;
    }
    if (result === null) return; // 用户在另存为对话框点了取消
    const size =
      result.bytes >= 1024 * 1024
        ? `${(result.bytes / 1024 / 1024).toFixed(1)} MB`
        : `${Math.max(1, Math.round(result.bytes / 1024))} KB`;
    notify(
      t("instances.exportedFilesTo", {
        fileCount: result.fileCount,
        size: size,
        path: result.path,
      }),
    );
    if (result.warnings.length > 0) {
      dialog.showDialog({
        title: t("instances.exportCompleteAFewThings"),
        width: 520,
        children: (
          <div className="modscan">
            {result.warnings.map((warning) => (
              <div key={warning} className="modscan-issue severity-info">
                <div className="modscan-head">
                  <Icon name="info" size={16} />
                  <span className="modscan-title">{t("instances.info")}</span>
                </div>
                <p className="modscan-detail">{warning}</p>
              </div>
            ))}
          </div>
        ),
        actions: [{ label: t("instances.gotIt"), variant: "tonal", autoFocus: true }],
      });
    }
  };

  const openExport = () => {
    const form: ExportForm = { name: instance.name, version: "1.0.0", includeSaves: false };
    dialog.showDialog({
      title: t("instances.exportAsModpack", { name: instance.name }),
      subtitle: t("instances.modrinthMrpackModsAndConfig"),
      width: 520,
      children: <ExportBody initialName={instance.name} form={form} />,
      actions: [
        { label: t("instances.cancel"), variant: "text" },
        {
          label: t("instances.saveAs"),
          icon: "package",
          autoFocus: true,
          onClick: () => void runExport(form),
        },
      ],
    });
  };

  const iconSourceLabel = (() => {
    switch (instance.iconSource) {
      case "userCustom":
        return t("instances.drawerIconUserCustom");
      case "directory":
        return t("instances.drawerIconDirectory");
      case "loader":
        return t("instances.drawerIconLoader");
      case "version":
        return t("instances.drawerIconVersion");
      default:
        return "—";
    }
  })();

  return (
    <>
      <div className="drawer-overlay" onClick={onClose} />
      <aside
        className="drawer"
        aria-label={t("instances.instanceSettings", { name: instance.name })}
      >
        <header className="drawer-head">
          <InstanceMark instance={instance} size={40} />
          <div className="drawer-title">
            <h2>{instance.name}</h2>
            <p className="muted">
              {instance.gameVersion}
              {instance.loader !== "vanilla" &&
                ` · ${loaderLabel(instance.loader)}${
                  instance.loaderVersion ? " " + instance.loaderVersion : ""
                }`}
              {instance.isRunning && (
                <>
                  {" · "}
                  <span className="inst-inline-running">{t("instances.running2")}</span>
                </>
              )}
              {missing && (
                <>
                  {" · "}
                  <span className="chip chip-error">{t("instances.missingTag")}</span>
                </>
              )}
            </p>
          </div>
          <IconButton icon="close" label={t("instances.close")} onClick={onClose} />
        </header>

        <div className="drawer-actions">
          {missing ? (
            <Button variant="danger" icon="trash" onClick={onRemoveConfig}>
              {t("instances.removeConfig")}
            </Button>
          ) : (
            <>
              <Button icon="play" disabled={instance.isRunning} onClick={onLaunch}>
                {t("instances.launch")}
              </Button>
              {scanOnly && (
                <Button variant="outlined" icon="layers" onClick={onConvert}>
                  {t("instances.convertToIsolated")}
                </Button>
              )}
              <Button variant="outlined" icon="copy" onClick={openClone}>
                {t("instances.clone")}
              </Button>
              <Button variant="outlined" icon="package" onClick={openExport}>
                {t("instances.exportModpack")}
              </Button>
              {!scanOnly && (
                <Button
                  variant="text"
                  className="inst-danger-text"
                  icon="trash"
                  onClick={onDelete}
                >
                  {t("instances.delete")}
                </Button>
              )}
            </>
          )}
        </div>

        <div className="drawer-body">
          {missing && (
            <div className="banner banner-error inst-missing-banner" role="status">
              <Icon name="warning" size={16} />
              <span className="grow">{t("instances.drawerMissingWarn")}</span>
            </div>
          )}
          {scanOnly && !missing && (
            <div className="banner banner-info" role="status">
              <Icon name="info" size={16} />
              <span className="grow">{t("instances.scanOnlyDrawerHint")}</span>
            </div>
          )}

          <section className="drawer-section" aria-label={t("instances.gamePerformance")}>
            <h3 className="drawer-section-title">{t("instances.gamePerformance")}</h3>
            <div className="setting-row static">
              <span className="setting-text">
                <span className="setting-label">{t("instances.versionLoader")}</span>
                <span className="setting-desc mono selectable">
                  {t("instances.drawerSourceDir")}：{instance.sourceDir || instance.minecraftDir}
                </span>
              </span>
              <div className="setting-control">
                <Button variant="outlined" icon="download" onClick={downloadFiles}>
                  {t("instances.reDownloadFiles")}
                </Button>
              </div>
            </div>
            <div className="setting-row static">
              <span className="setting-text">
                <span className="setting-label">{t("instances.instanceIcon")}</span>
                <span className="setting-desc">{t("instances.withoutACustomIconOne")}</span>
              </span>
              <div className="setting-control icon-picker">
                <InstanceMark instance={{ ...instance, iconPath: draft.iconPath }} size={32} />
                <Button
                  variant="outlined"
                  icon="image"
                  onClick={async () => {
                    const path = await pickFile(t("instances.chooseInstanceIcon"), [
                      "png",
                      "jpg",
                      "jpeg",
                      "webp",
                    ]);
                    if (path) patch({ iconPath: path });
                  }}
                >
                  {t("instances.choose")}
                </Button>
                {draft.iconPath && (
                  <Button variant="text" icon="refresh" onClick={() => patch({ iconPath: "" })}>
                    {t("instances.reset")}
                  </Button>
                )}
              </div>
            </div>
            <TextField
              label={t("instances.instanceName")}
              value={draft.name}
              onChange={(event) => patch({ name: event.target.value })}
            />
            <Slider
              label={t("instances.maxMemoryMb")}
              min={512}
              max={32768}
              step={256}
              value={draft.maxMemoryMb}
              onChange={(maxMemoryMb) => patch({ maxMemoryMb })}
            />
            <Slider
              label={t("instances.minMemoryMb")}
              min={256}
              max={Math.max(1024, draft.maxMemoryMb)}
              step={128}
              value={Math.min(draft.minMemoryMb, draft.maxMemoryMb)}
              onChange={(minMemoryMb) => patch({ minMemoryMb })}
            />
            <div className="field-pair">
              <TextField
                label={t("instances.windowWidth")}
                type="number"
                value={String(draft.windowWidth)}
                onChange={(event) => patch({ windowWidth: Number(event.target.value) || 854 })}
              />
              <TextField
                label={t("instances.windowHeight")}
                type="number"
                value={String(draft.windowHeight)}
                onChange={(event) => patch({ windowHeight: Number(event.target.value) || 480 })}
              />
            </div>
            <Switch
              label={t("instances.versionIsolation")}
              description={t("instances.isolatedKeepsModsSavesConfig")}
              checked={draft.isolated}
              onChange={(isolated) => patch({ isolated })}
            />
            <div className="setting-row static">
              <span className="setting-text">
                <span className="setting-label">{t("instances.gameDirectory")}</span>
                <span className="setting-desc mono selectable">{instance.minecraftDir}</span>
              </span>
            </div>
            <div className="setting-row static">
              <span className="setting-text">
                <span className="setting-label">{t("instances.playHistory")}</span>
                <span className="setting-desc">
                  {t("instances.lastPlayedTotal", {
                    value: formatRelativeTime(instance.lastPlayedAtMs),
                    value2: " ",
                  })}
                  <span className="tabular">{formatPlayTime(instance.totalPlayTimeMs)}</span>
                </span>
              </span>
            </div>
            <div className="setting-row static">
              <span className="setting-text">
                <span className="setting-label">{t("instances.launchAccount")}</span>
                <span className="setting-desc">
                  {activeAccount
                    ? t("instances.accountsAreGlobalSwitchIn", { username: activeAccount.username })
                    : t("instances.notSignedInAddAn")}
                </span>
              </span>
              <div className="setting-control">
                <Button variant="text" icon="user" onClick={() => navigate("accounts")}>
                  {t("instances.manageAccounts")}
                </Button>
              </div>
            </div>
          </section>

          <section className="drawer-section" aria-label={t("instances.javaRuntime")}>
            <h3 className="drawer-section-title">{t("instances.javaRuntime")}</h3>
            <JavaPicker
              gameVersion={instance.gameVersion}
              value={draft.javaPath}
              onChange={(javaPath) => patch({ javaPath })}
            />
          </section>

          <section className="drawer-section" aria-label={t("instances.advancedArguments")}>
            <h3 className="drawer-section-title">{t("instances.advancedArguments")}</h3>
            <TextField
              label={t("instances.notes")}
              value={draft.notes}
              onChange={(event) => patch({ notes: event.target.value })}
              placeholder={t("instances.writeSomethingAboutThisInstance")}
            />
            <TextField
              label={t("instances.extraJvmArgumentsOnePer")}
              value={draft.extraJvmArgs}
              onChange={(event) => patch({ extraJvmArgs: event.target.value })}
              multiline
            />
            <TextField
              label={t("instances.extraGameArgumentsOnePer")}
              value={draft.extraGameArgs}
              onChange={(event) => patch({ extraGameArgs: event.target.value })}
              multiline
            />
          </section>

          {/* 识别诊断：扫描器给的元数据，用户排障时不用去翻目录 */}
          <section className="drawer-section" aria-label={t("instances.drawerScanSection")}>
            <h3 className="drawer-section-title">{t("instances.drawerScanSection")}</h3>
            <dl className="inst-diag">
              <div className="inst-diag-row">
                <dt>{t("instances.drawerManifest")}</dt>
                <dd className="mono selectable">
                  {instance.manifestPath || "—"}
                  {instance.manifestPath !== "" && instance.manifestIsConventional === false && (
                    <span className="chip chip-warning inst-diag-chip">
                      {t("instances.drawerManifestFallback")}
                    </span>
                  )}
                </dd>
              </div>
              <div className="inst-diag-row">
                <dt>{t("instances.drawerPrimaryJar")}</dt>
                <dd>{instance.hasPrimaryJar === false ? t("instances.drawerAbsent") : t("instances.drawerPresent")}</dd>
              </div>
              <div className="inst-diag-row">
                <dt>{t("instances.drawerIconSource")}</dt>
                <dd>{iconSourceLabel}</dd>
              </div>
              <div className="inst-diag-row">
                <dt>{t("instances.drawerOverlay")}</dt>
                <dd>{scanOnly ? t("instances.drawerOverlayScan") : t("instances.drawerOverlayUser")}</dd>
              </div>
              <div className="inst-diag-row">
                <dt>{t("instances.drawerLastModified")}</dt>
                <dd className="tabular">
                  {instance.lastModifiedMs ? formatDateTime(instance.lastModifiedMs) : "—"}
                </dd>
              </div>
              {instance.mainClass !== "" && (
                <div className="inst-diag-row">
                  <dt>{t("instances.drawerMainClass")}</dt>
                  <dd className="mono selectable">{instance.mainClass}</dd>
                </div>
              )}
              {instance.hasOptifine && (
                <div className="inst-diag-row">
                  <dt>{t("instances.drawerOptifine")}</dt>
                  <dd>{t("instances.drawerPresent")}</dd>
                </div>
              )}
              {instance.isClassic && (
                <div className="inst-diag-row">
                  <dt>{t("instances.drawerClassic")}</dt>
                  <dd>{t("instances.drawerPresent")}</dd>
                </div>
              )}
            </dl>
          </section>
        </div>

        <footer className="drawer-foot">
          {dirty && <span className="muted">{t("instances.unsavedChanges")}</span>}
          <div className="drawer-foot-actions">
            <Button variant="text" onClick={onClose}>
              {t("instances.cancel")}
            </Button>
            <Button icon="check" loading={saving} disabled={!dirty} onClick={() => void save()}>
              {t("instances.save")}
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
      <p>{t("instances.chooseWhatToDoWith")}</p>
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
        {t("instances.removeFromListOnlyKeep")}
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
        {t("instances.alsoDeleteTheVersionFolder")}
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
        label={t("instances.modpackName")}
        value={name}
        autoFocus
        onChange={(event) => {
          setName(event.target.value);
          form.name = event.target.value;
        }}
      />
      <TextField
        label={t("instances.modpackVersion")}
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
        label={t("instances.includeSaves")}
        description={t("instances.offByDefaultSavesAre")}
      />
      <p className="muted">{t("instances.packagesModsConfigResourcePacks")}</p>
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
        label={t("instances.newInstanceName")}
        value={name}
        autoFocus
        onChange={(event) => {
          setName(event.target.value);
          onChange(event.target.value);
        }}
      />
      <p className="muted">{t("instances.copiesTheVersionFolderMods")}</p>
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
        label={t("instances.javaRuntime")}
        value={value}
        onChange={(event) => onChange(event.target.value)}
      >
        <option value="">{t("instances.autoSelectMatchTargetGame")}</option>
        {runtimes.map((runtime) => (
          <option key={runtime.path} value={runtime.path}>
            Java {runtime.majorVersion} · {runtime.vendor} · {runtime.versionString}
            {runtime.isRecommended ? t("instances.recommended") : ""}
          </option>
        ))}
      </Select>

      <div className="java-list">
        {runtimes.length === 0 && (
          <div className="java-list-empty muted">{t("instances.noJavaFoundDownloadOne")}</div>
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
                {runtime.isRecommended && (
                  <span className="chip chip-primary">{t("instances.recommended2")}</span>
                )}
              </span>
              <span className="java-row-path" title={runtime.path}>
                {runtime.path}
              </span>
            </span>
            <span className="java-row-score muted tabular">
              {t("instances.pts", { suitabilityScore: runtime.suitabilityScore })}
            </span>
          </button>
        ))}
      </div>

      <TextField
        label={t("instances.customJavaPath")}
        placeholder={t("instances.leaveBlankToUseThe")}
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
        notify(t("instances.couldnTGetTheVersion", { value: String(error) }), "error");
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
      notify(t("instances.selectAGameVersionFirst"), "error");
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
              title: t("instances.install", { label: label, id: selectedVersion.id }),
              run: (onEvent) =>
                installLoader(instance.instanceId, selectedVersion.id, loader, onEvent, {
                  loaderVersion: loaderVersion || undefined,
                  // Forge 的官方 installer 会自己补原版之外的东西，但仍要求原版已装
                  installGameFirst: true,
                }),
            });
          } else {
            runner({
              title: t("instances.downloadGameFiles2", { id: selectedVersion.id }),
              run: (onEvent) => installGame(instance.instanceId, selectedVersion.id, onEvent),
            });
          }
        }
      } catch (error) {
        notify(t("instances.createFailed", { value: String(error) }), "error");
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
      <div
        className="dialog"
        style={{ width: 680 }}
        role="dialog"
        aria-label={t("instances.newInstance")}
      >
        <header className="dialog-head">
          <div>
            <h2 className="dialog-title">{t("instances.newInstance")}</h2>
            <p className="dialog-subtitle">
              {t("instances.chooseAGameVersionAnd")}
              {source && (
                <span className="muted">
                  {t("instances.listSource")}
                  {source === "bmclapi" ? t("instances.bmclapiMirror") : t("instances.mojangOfficial")}
                  {t("common.punctCloseParen")}
                </span>
              )}
            </p>
          </div>
          <IconButton icon="close" label={t("instances.close")} onClick={onClose} />
        </header>

        <div className="dialog-body">
          <div className="create-grid">
            <div className="create-versions">
              <div className="create-versions-head">
                <Segmented
                  value={includeSnapshots ? "all" : "release"}
                  onChange={(value) => setIncludeSnapshots(value === "all")}
                  options={[
                    { value: "release", label: t("instances.releases") },
                    { value: "all", label: t("instances.withSnapshots") },
                  ]}
                />
                <label className="search-field slim">
                  <Icon name="search" size={14} />
                  <input
                    placeholder={t("instances.searchVersions")}
                    aria-label={t("instances.searchVersions2")}
                    value={versionQuery}
                    onChange={(event) => setVersionQuery(event.target.value)}
                  />
                </label>
              </div>
              <div className="version-list scrollbar-slim">
                {versions === null && <Skeleton height={200} />}
                {versions !== null && filteredVersions.length === 0 && (
                  <div className="version-empty muted">{t("instances.noMatchingVersions")}</div>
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
                        ? t("instances.release")
                        : version.kind === "snapshot"
                          ? t("instances.snapshot")
                          : t("instances.old")}
                    </span>
                    <span className="version-row-date muted tabular">
                      {formatDate(version.releasedAtMs)}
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
                      {selectedVersion.kind === "release"
                        ? t("instances.releases")
                        : t("instances.snapshot")}{" "}
                      · {formatDate(selectedVersion.releasedAtMs)}
                    </div>
                  </>
                ) : (
                  <div className="muted">{t("instances.selectAGameVersionOn")}</div>
                )}
              </div>

              <TextField
                label={t("instances.instanceName")}
                placeholder={
                  selectedVersion
                    ? defaultInstanceName(selectedVersion.id, loader, loaderVersion)
                    : t("instances.selectAVersionFirst")
                }
                value={name}
                onChange={(event) => setName(event.target.value)}
              />

              <Segmented<CreateLoader>
                value={loader}
                onChange={setLoader}
                options={[
                  { value: "vanilla", label: t("instances.vanilla"), icon: "package" },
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
                      ? t("instances.fabricLoaderVersion")
                      : loader === "quilt"
                        ? t("instances.quiltLoaderVersion")
                        : t("instances.forgeVersion")
                  }
                  value={loaderVersion}
                  disabled={!loaderVersions || loaderVersions.length === 0}
                  onChange={(event) => setLoaderVersion(event.target.value)}
                >
                  {loaderVersions === null && <option>{t("instances.loading")}</option>}
                  {loaderVersions?.map((version) => (
                    <option key={version.version} value={version.version}>
                      {version.version}
                      {version.isRecommended ? t("instances.recommended") : ""}
                      {version.isLatest ? t("instances.latest") : ""}
                    </option>
                  ))}
                </Select>
              )}

              <Slider
                label={t("instances.maxMemoryMb")}
                min={1024}
                max={32768}
                step={512}
                value={memory}
                onChange={setMemory}
                format={(value) => `${value} MB`}
              />

              <Switch
                label={t("instances.versionIsolation")}
                description={t("instances.recommendedKeepModsSavesConfig")}
                checked={isolated}
                onChange={setIsolated}
              />
              <Switch
                label={t("instances.downloadGameFilesNow")}
                description={
                  loader === "fabric"
                    ? t("instances.vanillaAndFabricWillBe")
                    : t("instances.startDownloadingAfterCreationOptional")
                }
                checked={installNow}
                onChange={setInstallNow}
              />
            </div>
          </div>
        </div>

        <footer className="dialog-actions">
          <Button variant="text" onClick={onClose}>
            {t("instances.cancel")}
          </Button>
          <Button icon="plus" loading={busy} disabled={!selectedVersion} onClick={submit}>
            {t("instances.createInstance")}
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
          {t("instances.noIssuesAllRequiredDependencies", {
            recognisedMods: report.recognisedMods,
          })}
        </p>
        <p className="muted">{t("instances.checksMissingDependenciesDuplicatesLoader")}</p>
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
                issue.severity === "FATAL" ? "error" : issue.severity === "WARNING" ? "warning" : "info"
              }
              size={16}
            />
            <span className="modscan-title">{issue.title}</span>
            <span className="chip">
              {issue.severity === "FATAL"
                ? t("instances.fatal")
                : issue.severity === "WARNING"
                  ? t("instances.warning")
                  : t("instances.info")}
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
    t("instances.modCheck2", { instanceName: instanceName }),
    t("instances.jarsRecognizedMs2", {
      jarCount: report.jarCount,
      recognisedMods: report.recognisedMods,
      elapsedMs: report.elapsedMs,
    }),
  ];
  if (report.issues.length === 0) {
    lines.push(t("instances.resultNoIssuesFound"));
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
        issue.files.length > 0
          ? t("instances.files", { value: issue.files.join(t("common.punctEnum")) })
          : "",
      );
    }
  }
  return lines.filter((line) => line !== "").join("\n");
}
