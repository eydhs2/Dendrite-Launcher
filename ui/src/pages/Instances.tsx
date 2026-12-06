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
import { navigate, type InstanceFocus } from "../nav";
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
import { formatDate, t } from "../i18n";

/**
 * 实例管理（Operate 语法：固定槽位的实例表，不是等大卡片墙）。
 *
 * 每行 40 高、列固定：图标 · 名称 · 版本 · 加载器 · 上次游玩 · 状态 · 行内动作。
 * 详情 / 模组检查 / 克隆 / 导出 / 删除都在抽屉与操作菜单里完成，
 * 列表本身保持安静，方便一眼扫出「哪个实例有问题」。
 *
 * M2：详情抽屉不再有「游戏设置 / Java / 高级」分段页签——所有实例设置在一张
 * 长滚动里按段落排开，点开即改，不要求用户先猜设置藏在哪个页签。
 */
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
    coreError,
    reconnect,
  } = useStore();
  const { start, stop } = useLaunch();
  const [detailId, setDetailId] = useState<string | null>(null);
  const [createOpen, setCreateOpen] = useState(false);
  const [query, setQuery] = useState("");
  const [filter, setFilter] = useState<StatusFilter>("all");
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
      notify(t("instances.modCheckFailed", { value: String(error) }), "error");
      return;
    }
    dialog.showDialog({
      title: t("instances.modCheck", { name: instance.name }),
      subtitle: t("instances.jarsRecognizedMs", { jarCount: report.jarCount, recognisedMods: report.recognisedMods, elapsedMs: report.elapsedMs }),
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

  /** 选一个本地 .mrpack 导入：后端会连带补齐原版 / 加载器并建实例。 */
  const importModpackFile = async () => {
    const path = await pickFile(t("instances.chooseModpack"), ["mrpack", "zip"]);
    if (!path) return;
    runner({
      title: t("instances.importModpack"),
      run: (onEvent) => installModpack(onEvent, { modpackPath: path }),
      onSettled: () => void reloadInstances(),
    });
  };

  const launchInstance = (instance: Instance) => {
    selectInstance(instance.instanceId);
    void start(instance.instanceId).catch((error) =>
      notify(t("instances.launchFailed", { value: String(error) }), "error"),
    );
  };

  /** 从实例页看日志：日志面板在主页启动区下方，带上下文跳回去并展开。 */
  const openConsole = (instance: Instance) => {
    selectInstance(instance.instanceId);
    navigate({ page: "home", instanceId: instance.instanceId, focus: "console" });
  };

  /** 删除确认：先问「文件怎么处理」，再执行；不可逆动作必须走确认框。 */
  const removeInstance = async (instance: Instance) => {
    let deleteFiles = false;
    const confirmed = await dialog.confirm({
      title: t("instances.deleteInstance", { name: instance.name }),
      message: <DeleteModeBody onChange={(value) => { deleteFiles = value; }} />,
      confirmLabel: t("instances.delete"),
      danger: true,
    });
    if (!confirmed) return;
    try {
      const result = await deleteInstance(instance.instanceId, deleteFiles);
      if (result.deleted) {
        notify(t("instances.instanceDeleted"));
        setDetailId((current) => (current === instance.instanceId ? null : current));
        void reloadInstances();
      } else {
        notify(t("instances.couldnTDelete", { reason: result.reason }), "error");
      }
    } catch (error) {
      notify(t("instances.deleteFailed", { value: String(error) }), "error");
    }
  };

  const empty = !instancesLoading && instances.length === 0;

  return (
    <PageShell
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
                { value: "running", label: t("instances.running", { runningCount: runningCount }) },
                { value: "missing", label: t("instances.missing", { missingCount: missingCount }) },
              ]}
            />
            <span className="inst-toolbar-hint">{t("instances.sortedByLastPlayed")}</span>
          </div>
        ) : undefined
      }
    >
      {coreError && instances.length > 0 && (
        <div className="banner banner-error" role="alert">
          <Icon name="warning" size={16} />
          <span className="grow">{t("instances.coreDisconnectedTheListBelow")}</span>
          <Button variant="text" icon="refresh" onClick={() => void reconnect()}>
            {t("instances.reconnect")}
          </Button>
        </div>
      )}

      {instancesLoading ? (
        <LoadingState label={t("instances.loadingInstances")} rows={4} />
      ) : coreError && instances.length === 0 ? (
        <ErrorState
          title={t("instances.couldnTLoadTheInstance")}
          message={t("instances.withCoreDisconnectedTheLauncher")}
          onRetry={() => void reconnect()}
        />
      ) : instances.length === 0 ? (
        <EmptyState
          title={t("instances.noInstancesYet")}
          description={t("instances.anInstanceVersionLoaderMods")}
          action={
            <Button variant="filled" icon="download" onClick={() => navigate("download")}>
              {t("instances.installYourFirstVersion")}
            </Button>
          }
          secondaryAction={
            <Button variant="outlined" icon="plus" onClick={() => setCreateOpen(true)}>
              {t("instances.createManually")}
            </Button>
          }
        />
      ) : (
        <section className="inst-section">
          <SectionHeader
            title={t("instances.allInstances")}
            count={filtered.length}
            subtitle={
              filter === "all" && !query.trim()
                ? t("instances.inlineActionsAreReadyTo")
                : t("instances.filteredOfInstances", { length: filtered.length, length2: instances.length })
            }
          />

          {filtered.length === 0 ? (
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
            <div className="inst-table">
              <div className="inst-table-head" aria-hidden="true">
                <div className="inst-table-head-main">
                  <span>{t("instances.name")}</span>
                  <span>{t("instances.version")}</span>
                  <span>{t("instances.loader")}</span>
                  <span>{t("instances.lastPlayed")}</span>
                  <span className="inst-col-status">{t("instances.status")}</span>
                </div>
                <div className="inst-table-head-actions">{t("instances.actions")}</div>
              </div>
              {filtered.map((instance) => (
                <InstanceRow
                  key={instance.instanceId}
                  instance={instance}
                  onOpen={() => setDetailId(instance.instanceId)}
                  onLaunch={() => launchInstance(instance)}
                  onStop={() => void stop(instance.instanceId)}
                  onLog={() => openConsole(instance)}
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
  onStop,
  onLog,
  onScan,
  onDelete,
}: {
  instance: Instance;
  onOpen: () => void;
  onLaunch: () => void;
  onStop: () => void;
  onLog: () => void;
  onScan: () => void;
  onDelete: () => void;
}) {
  const [menuOpen, setMenuOpen] = useState(false);
  const [menuUp, setMenuUp] = useState(false);

  const status = instance.isRunning
    ? { tone: "success", label: t("instances.running2") }
    : instance.versionInstalled === false
      ? { tone: "danger", label: t("instances.versionMissing") }
      : { tone: "idle", label: t("instances.stopped") };

  const loaderText =
    instance.loader === "vanilla"
      ? t("instances.vanilla")
      : `${loaderLabel(instance.loader)}${instance.loaderVersion ? ` ${instance.loaderVersion}` : ""}`;

  const closeMenu = () => setMenuOpen(false);

  return (
    <article className="instance-card">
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
        <span className="inst-cell inst-version tabular" title={t("instances.gameVersion", { gameVersion: instance.gameVersion })}>
          {instance.gameVersion}
        </span>
        <span className="inst-cell inst-loader" title={loaderText}>
          {loaderText}
        </span>
        <span className="inst-cell inst-played tabular">
          {instance.lastPlayedAtMs > 0 ? formatRelativeTime(instance.lastPlayedAtMs) : t("instances.neverPlayed")}
        </span>
        <span className={`inst-cell inst-status is-${status.tone}`}>
          <span className="inst-status-dot" aria-hidden="true" />
          {status.label}
        </span>
      </div>

      <div className="instance-card-actions">
        {instance.isRunning ? (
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
            onLog={() => {
              closeMenu();
              onLog();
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
  onLog,
  onScan,
  onEdit,
  onDelete,
  onClose,
}: {
  up: boolean;
  onLaunch: () => void;
  onLog: () => void;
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
    <div className={`inst-menu${up ? " is-up" : ""}`} role="menu" aria-label={t("instances.instanceActions")} ref={ref}>
      <button type="button" role="menuitem" className="inst-menu-item" onClick={onLaunch}>
        <Icon name="play" size={16} />
        {t("instances.launch")}
      </button>
      <button type="button" role="menuitem" className="inst-menu-item" onClick={onLog}>
        <Icon name="terminal" size={16} />
        {t("instances.openLog")}
      </button>
      <button type="button" role="menuitem" className="inst-menu-item" onClick={onScan}>
        <Icon name="bug" size={16} />
        {t("instances.checkMods")}
      </button>
      <button type="button" role="menuitem" className="inst-menu-item" onClick={onEdit}>
        <Icon name="pen" size={16} />
        {t("instances.editInstance")}
      </button>
      <div className="inst-menu-sep" />
      <button
        type="button"
        role="menuitem"
        className="inst-menu-item is-danger"
        onClick={onDelete}
      >
        <Icon name="trash" size={16} />
        {t("instances.deleteInstance2")}
      </button>
    </div>
  );
}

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
  const notify = useSnackbar();
  const dialog = useDialog();
  const { start } = useLaunch();
  const runner = useInstallRunner();
  const { activeAccount } = useStore();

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
        // 协议里空串 javaPath 是「不修改」（历史语义），所以清空必须走 clearJavaPath，
        // 否则用户点「自动选择」再保存后，实例仍停在旧 Java 上。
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
              .catch((error) => notify(t("instances.cloneFailed", { value: String(error) }), "error"));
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
    notify(t("instances.exportedFilesTo", { fileCount: result.fileCount, size: size, path: result.path }));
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
        { label: t("instances.saveAs"), icon: "package", autoFocus: true, onClick: () => void runExport(form) },
      ],
    });
  };

  return (
    <>
      <div className="drawer-overlay" onClick={onClose} />
      <aside className="drawer" aria-label={t("instances.instanceSettings", { name: instance.name })}>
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
                  <Badge tone="success">{t("instances.running2")}</Badge>
                </>
              )}
            </p>
          </div>
          <IconButton icon="close" label={t("instances.close")} onClick={onClose} />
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
            {t("instances.launch")}
          </Button>
          <Button variant="outlined" icon="copy" onClick={openClone}>
            {t("instances.clone")}
          </Button>
          <Button variant="outlined" icon="package" onClick={openExport}>
            {t("instances.exportModpack")}
          </Button>
          <Button
            variant="text"
            className="inst-danger-text"
            icon="trash"
            onClick={onDelete}
          >
            {t("instances.delete")}
          </Button>
        </div>

        <div className="drawer-body">
          {/* 所有实例设置在一张长滚动里按段落排开：不再有页签，也没有第二步 */}
          <section className="drawer-section" aria-label={t("instances.gamePerformance")}>
            <h3 className="drawer-section-title">{t("instances.gamePerformance")}</h3>
            <div className="setting-row static">
              <span className="setting-text">
                <span className="setting-label">{t("instances.versionLoader")}</span>
                <span className="setting-desc mono selectable">
                  {instance.gameVersion}
                  {instance.loader !== "vanilla"
                    ? ` · ${loaderLabel(instance.loader)}${
                        instance.loaderVersion ? ` ${instance.loaderVersion}` : ""
                      }`
                    : t("instances.vanilla2")}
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
                  <span className="setting-desc">
                    {t("instances.withoutACustomIconOne")}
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
                      const path = await pickFile(t("instances.chooseInstanceIcon"), ["png", "jpg", "jpeg", "webp"]);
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
                    {t("instances.lastPlayedTotal", { value: formatRelativeTime(instance.lastPlayedAtMs), value2: " " })}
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
          <div className="java-list-empty muted">
            {t("instances.noJavaFoundDownloadOne")}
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
                {runtime.isRecommended && <span className="chip chip-primary">{t("instances.recommended2")}</span>}
              </span>
              <span className="java-row-path" title={runtime.path}>
                {runtime.path}
              </span>
            </span>
            <span className="java-row-score muted tabular">{t("instances.pts", { suitabilityScore: runtime.suitabilityScore })}</span>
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
      <div className="dialog" style={{ width: 680 }} role="dialog" aria-label={t("instances.newInstance")}>
        <header className="dialog-head">
          <div>
            <h2 className="dialog-title">{t("instances.newInstance")}</h2>
            <p className="dialog-subtitle">
              {t("instances.chooseAGameVersionAnd")}
              {source && (
                <span className="muted">
                  {t("instances.listSource")}{source === "bmclapi" ? t("instances.bmclapiMirror") : t("instances.mojangOfficial")}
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
                      {selectedVersion.kind === "release" ? t("instances.releases") : t("instances.snapshot")} ·{" "}
                      {formatDate(selectedVersion.releasedAtMs)}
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
          {t("instances.noIssuesAllRequiredDependencies", { recognisedMods: report.recognisedMods })}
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
              {issue.severity === "FATAL" ? t("instances.fatal") : issue.severity === "WARNING" ? t("instances.warning") : t("instances.info")}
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
    t("instances.jarsRecognizedMs2", { jarCount: report.jarCount, recognisedMods: report.recognisedMods, elapsedMs: report.elapsedMs }),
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
        issue.files.length > 0 ? t("instances.files", { value: issue.files.join(t("common.punctEnum")) }) : "",
      );
    }
  }
  return lines.filter((line) => line !== "").join("\n");
}
