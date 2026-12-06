import { useCallback, useEffect, useMemo, useState, type ReactNode } from "react";
import {
  formatBytes,
  installMod,
  installModpack,
  listGameVersions,
  listModVersions,
  loadGameVersions,
  loaderLabel,
  peekGameVersions,
  readDownloadSourcePreference,
  revealPath,
  searchMods,
  writeDownloadSourcePreference,
  type DownloadSourcePreference,
  type GameVersion,
  type GameVersionList,
  type Instance,
  type ModProject,
  type ModVersion,
  type SearchModsResult,
} from "../api";
import { Icon, type IconName } from "../icons";
import { navigate } from "../nav";
import { INSTALL_VERSION_KEY } from "./InstallGame";
import { useStore } from "../state/store";
import { Button, IconButton, Segmented, Select, useDialog, useSnackbar } from "../ui";
import {
  EmptyState,
  ErrorState,
  LoadingState,
  PageShell,
  SectionHeader,
} from "../design";
import { useInstallRunner } from "./InstallDialog";
import { formatDate, formatNumber, t, type MessageKey } from "../i18n";

/**
 * 资源下载（对应 HMCL 下载页，页面结构按「石墨仪器」重排）：
 *   游戏版本 → 版本清单（40 行等宽读数）+ 考古视图（分级图例 + 失传条目）
 *   模组 / 整合包 / 材质包 / 光影 → 左侧筛选卡 + 右侧内容卡片网格 + 详情弹窗
 *
 * 设计约束（见 /DESIGN.md「页面巡检清单」）：
 *   - 页面骨架只用 PageShell（唯一 h1），本页不自写标题字号与页面 padding；
 *   - 版本表行内只用文本按钮「安装」——主按钮只出现在详情弹窗（一个）；
 *   - 版本号 / 日期 / 大小 / 下载量全部等宽（tabular-nums）。
 */

type DownloadTab = "game" | "mod" | "modpack" | "resourcepack" | "shader";

const TABS: { id: DownloadTab; labelKey: MessageKey; icon: IconName }[] = [
  { id: "game", labelKey: "download.tabGame", icon: "package" },
  { id: "mod", labelKey: "download.tabMod", icon: "zap" },
  { id: "modpack", labelKey: "download.tabModpack", icon: "layers" },
  { id: "resourcepack", labelKey: "download.tabResourcepack", icon: "image" },
  { id: "shader", labelKey: "download.tabShader", icon: "sparkle" },
];

const TAB_LABELS: Record<DownloadTab, MessageKey> = {
  game: "download.tabGame",
  mod: "download.tabMod",
  modpack: "download.tabModpack",
  resourcepack: "download.tabResourcepack",
  shader: "download.tabShader",
};

export default function Download() {
  const [tab, setTab] = useState<DownloadTab>("game");
  const { selectedInstance } = useStore();

  return (
    <PageShell
      className="download-page"
      title={t("download.downloads")}
      subtitle={t("download.gameVersionsComeFromOfficial")}
      toolbar={
        <div className="download-tabs">
          <Segmented<DownloadTab>
            value={tab}
            onChange={setTab}
            options={TABS.map((item) => ({ value: item.id, label: t(item.labelKey), icon: item.icon }))}
          />
        </div>
      }
    >
      {tab === "game" ? (
        <GameTab />
      ) : (
        <ContentTab
          key={tab}
          projectType={tab}
          defaultGameVersion={selectedInstance?.gameVersion ?? ""}
        />
      )}
    </PageShell>
  );
}

// ---------------------------------------------------------------------------
//  游戏 Tab：版本清单（正式版 / 快照 / 考古分级）
// ---------------------------------------------------------------------------

type Scope = "release" | "all" | "archaeology";

/** 首屏超过 1.2s → 「正在从镜像/官方获取」；超过 8s → 「仍在尝试另一条线路」。 */
const SLOW_HINT_MS = 1200;
const FALLBACK_HINT_MS = 8000;

/**
 * 分级加载提示（0 常规 / 1 慢 / 2 异常慢）。
 *
 * 为什么不是一颗转圈：第一次拉清单（无缓存）在坏网络或镜像超时下可能要十几秒，
 * 静止的骨架屏会让人以为卡死。分级文案说明「慢在哪、之后会走缓存」；
 * Core 侧（task-19）已改成镜像/官方竞速 + 磁盘缓存，所以是"首慢后快"。
 */
function useSlowTier(active: boolean): 0 | 1 | 2 {
  const [tier, setTier] = useState<0 | 1 | 2>(0);
  useEffect(() => {
    if (!active) {
      setTier(0);
      return;
    }
    setTier(0);
    const slow = window.setTimeout(() => setTier(1), SLOW_HINT_MS);
    const stuck = window.setTimeout(() => setTier(2), FALLBACK_HINT_MS);
    return () => {
      window.clearTimeout(slow);
      window.clearTimeout(stuck);
    };
  }, [active]);
  return tier;
}

/** 清单来源 → 人话；未知来源原样显示（不隐藏信息）。 */
function sourceLabelOf(fetchedFrom: string): string {
  if (fetchedFrom === "" || fetchedFrom === "cache") return t("download.cacheBadgeNoAge");
  if (fetchedFrom === "bmclapi") return t("download.bmclapiMirror");
  if (fetchedFrom === "mojang") return t("download.officialList");
  return fetchedFrom;
}

/** 缓存年龄：Core 给的是"写缓存时刻"，换算成「刚刚 / N 分钟前 / N 小时前」。 */
function cacheAgeLabel(list: GameVersionList): string {
  if (!list.cachedAtMs) return t("download.cacheBadgeNoAge");
  const minutes = Math.floor(Math.max(0, Date.now() - list.cachedAtMs) / 60000);
  if (minutes < 1) return t("download.cacheBadgeJustNow");
  if (minutes < 60) return t("download.cacheBadgeMinutesAgo", { minutes });
  return t("download.cacheBadgeHoursAgo", { hours: Math.floor(minutes / 60) });
}

function GameTab() {
  const { instances, core } = useStore();
  const notify = useSnackbar();

  /**
   * 清单口径：正式版 / 含快照与旧版 / 考古版本。
   *
   * 「考古版本」不是第三份清单，而是同一次完整清单请求的过滤视图：
   * 官方清单里 old_alpha / old_beta 就是远古版本，Core 会在完整清单里额外追加
   * 已失传条目（lost=true，只展示介绍，不给安装入口）。
   */
  const [scope, setScope] = useState<Scope>("release");
  const [query, setQuery] = useState("");
  const includeSnapshots = scope !== "release";

  /**
   * 清单状态：
   *   list    —— 已渲染的数据（首帧来自内存缓存：切页回来不闪白）
   *   error   —— 本次刷新失败；list 还在时降级为黄色提示条，不清空已有列表
   *   loading —— 后台请求进行中（有数据时只表现为工具栏上的刷新按钮转圈）
   */
  const [list, setList] = useState<GameVersionList | null>(() => peekGameVersions(false, 0) ?? null);
  const [error, setError] = useState("");
  const [loading, setLoading] = useState(list === null);
  /** seq 变更 = 重新拉一次；force = 穿透 Core 磁盘缓存（重试/手动刷新/like） */
  const [reload, setReload] = useState({ seq: 0, force: false });
  const [sourcePreference, setSourcePreference] = useState<DownloadSourcePreference>(
    readDownloadSourcePreference,
  );

  const requestReload = useCallback((force: boolean) => {
    setReload((current) => ({ seq: current.seq + 1, force }));
  }, []);

  useEffect(() => {
    let alive = true;
    // 先用内存缓存铺首帧；只有同口径数据才用（切「含快照」时不能拿正式版清单充数）
    setList(peekGameVersions(includeSnapshots, 0) ?? null);
    setError("");
    setLoading(true);
    void loadGameVersions(includeSnapshots, 0, { force: reload.force })
      .then((next) => {
        if (!alive) return;
        setList(next);
      })
      .catch((reason) => {
        if (!alive) return;
        setError(String(reason));
      })
      .finally(() => {
        if (alive) setLoading(false);
      });
    return () => {
      alive = false;
    };
    // reload.force 由 seq 变化带入；把它列进依赖会导致 effect 重跑两遍
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [includeSnapshots, reload.seq]);

  const slowTier = useSlowTier(loading && list === null);

  const filtered = useMemo(() => {
    if (!list) return [];
    // 考古视图只保留带分级标签的条目（含失传条目）
    const scoped =
      scope === "archaeology"
        ? list.versions.filter((version) => version.era !== "")
        : list.versions;
    const keyword = query.trim().toLowerCase();
    if (!keyword) return scoped;
    return scoped.filter(
      (version) =>
        version.id.toLowerCase().includes(keyword) ||
        version.eraLabel.toLowerCase().includes(keyword) ||
        version.notes.toLowerCase().includes(keyword),
    );
  }, [list, query, scope]);

  const installedVersions = useMemo(
    () => new Set(instances.map((instance) => instance.gameVersion)),
    [instances],
  );

  /**
   * 点版本行的「安装」→ 跳到独立的安装页面（选版本 / 选加载器版本 / 选目标 / 看进度）。
   *
   * 以前是弹对话框，但一次安装要选四样东西、还要盯住上百个文件的进度，
   * 塞进 560px 的弹窗里既挤又容易误关。版本号通过 sessionStorage 带过去。
   */
  const openInstall = (version: GameVersion) => {
    sessionStorage.setItem(INSTALL_VERSION_KEY, version.id);
    navigate({ page: "install" });
  };

  /** 「打开日志」：Core 的日志目录 = 配置目录下的 logs/（Core 启动时创建）。 */
  const openLogs = () => {
    const root = core?.configRoot ?? "";
    if (root === "") {
      notify(t("download.logsDirectoryUnavailable"), "error");
      return;
    }
    const logsDir = `${root.replace(/[\\/]+$/, "")}\\logs`;
    void revealPath(logsDir)
      .then(() => notify(t("download.logsDirectoryOpened")))
      .catch((reason) => notify(String(reason), "error"));
  };

  /** 切换下载源：记住偏好并立刻强制重拉（"镜像不行就走官方"的可操作出口）。 */
  const switchSource = (next: DownloadSourcePreference) => {
    setSourcePreference(next);
    writeDownloadSourcePreference(next);
    requestReload(true);
  };

  const resetFilters = () => {
    setQuery("");
    setScope(scope === "archaeology" ? "all" : "release");
  };

  return (
    <>
      <SectionHeader
        title={t("download.versionList")}
        count={list === null ? (error === "" ? "…" : "—") : filtered.length}
        subtitle={
          scope === "archaeology"
            ? t("download.groupedByEraLostBuilds")
            : t("download.sortedByReleaseDateClick")
        }
        actions={
          list !== null ? (
            <div className="download-list-meta">
              {list.fromCache && (
                <span
                  className="chip download-cache-badge"
                  title={t("download.cacheBadgeHint")}
                >
                  {cacheAgeLabel(list)}
                </span>
              )}
              <Button
                variant="text"
                icon="refresh"
                loading={loading}
                onClick={() => requestReload(true)}
              >
                {t("download.refreshVersionList")}
              </Button>
            </div>
          ) : undefined
        }
      />

      <div className="download-toolbar">
        <Segmented<Scope>
          value={scope}
          onChange={(value) => setScope(value)}
          options={[
            { value: "release", label: t("download.releases") },
            { value: "all", label: t("download.withSnapshots") },
            { value: "archaeology", label: t("download.archaeology") },
          ]}
        />
        <label className="content-search">
          <Icon name="search" size={16} />
          <input
            placeholder={t("download.searchVersions")}
            value={query}
            onChange={(event) => setQuery(event.target.value)}
            aria-label={t("download.searchGameVersions")}
          />
        </label>
        <span className="library-meta">
          {list === null
            ? error === ""
              ? t("download.loadingList")
              : t("download.listUnavailable")
            : t("download.listSource", { sourceLabel: sourceLabelOf(list.fetchedFrom) })}
        </span>
      </div>

      {error !== "" && list !== null && (
        <div className="banner banner-warning download-refresh-error">
          <Icon name="info" size={16} />
          <span>{t("download.refreshFailedKeepOld")}</span>
          <button type="button" className="btn btn-text" onClick={() => requestReload(true)}>
            {t("common.retry")}
          </button>
        </div>
      )}

      {error !== "" && list === null ? (
        <ErrorState
          title={t("download.couldnTLoadTheVersion")}
          message={t("download.noVersionDataFromThe")}
          detail={error}
          onRetry={() => requestReload(true)}
          retryLabel={t("download.reload")}
          action={
            <div className="download-recovery">
              <span className="download-recovery-label">{t("download.downloadSource")}</span>
              <Segmented<DownloadSourcePreference>
                value={sourcePreference}
                onChange={switchSource}
                options={[
                  { value: "mirror", label: t("download.sourceMirror") },
                  { value: "official", label: t("download.sourceOfficial") },
                ]}
              />
              <button
                type="button"
                className="btn btn-text"
                onClick={openLogs}
                title={t("download.openCoreLogsHint")}
              >
                <Icon name="terminal" size={16} />
                {t("download.openCoreLogs")}
              </button>
            </div>
          }
        />
      ) : list === null ? (
        <LoadingState
          label={
            slowTier === 2
              ? t("download.fetchingStillTrying")
              : slowTier === 1
                ? t("download.fetchingFromMirrors")
                : t("download.loadingVersionList")
          }
          rows={6}
        />
      ) : list.versions.length === 0 ? (
        <EmptyState
          title={t("download.couldnTLoadTheVersion")}
          description={t("download.emptyManifest")}
          action={
            <Button variant="outlined" icon="refresh" onClick={() => requestReload(true)}>
              {t("download.reload")}
            </Button>
          }
        />
      ) : filtered.length === 0 ? (
        <EmptyState
          title={t("download.noMatchingVersions")}
          description={
            query
              ? t("download.noVersionsContainTryAnother", { query: query })
              : t("download.noVersionsToShowIn")
          }
          action={
            <Button variant="outlined" onClick={resetFilters}>
              {t("download.switchView")}
            </Button>
          }
        />
      ) : (
        <div className="version-table" aria-label={t("download.gameVersionList")}>
          <div className="version-table-head">
            <span>{t("download.version")}</span>
            <span>{t("download.tier")}</span>
            <span>Java</span>
            <span>{t("download.releaseDate")}</span>
            <span>{t("download.actions")}</span>
          </div>

          {scope === "archaeology" && (
            <div className="version-legend">
              <span className="version-legend-title">{t("download.era")}</span>
              {[t("download.preClassic"), t("download.classic"), "Indev", "Infdev", "Alpha", "Beta"].map((era) => (
                <span key={era} className="version-legend-tag">
                  {era}
                </span>
              ))}
              <span className="version-legend-note">
                {t("download.lostNoMetadataInThe")}
              </span>
            </div>
          )}

          {filtered.slice(0, 160).map((version) => (
            <div
              key={version.id}
              className={`version-table-row${version.lost ? " version-lost" : ""}`}
            >
              <span className="version-table-id">
                <span className="version-table-name">{version.id}</span>
                {version.notes !== "" && (
                  <span className="version-notes" title={version.notes}>
                    {version.notes}
                  </span>
                )}
              </span>
              <span className="version-table-kind">
                <span className={versionKindClass(version)}>{versionKindLabel(version)}</span>
              </span>
              <span className="version-table-java">
                {version.javaMajor > 0 ? (
                  <span className="version-java">Java {version.javaMajor}</span>
                ) : (
                  <span className="version-java-empty">—</span>
                )}
              </span>
              <span className="version-table-date">{formatReleaseDate(version.releasedAtMs)}</span>
              <span className="version-table-actions">
                {installedVersions.has(version.id) && (
                  <span className="chip chip-success">{t("download.instanceCreated")}</span>
                )}
                {!version.lost && (
                  <button
                    type="button"
                    className="btn btn-text"
                    onClick={() => openInstall(version)}
                  >
                    {t("download.install")}
                  </button>
                )}
              </span>
            </div>
          ))}

          <div className="version-table-foot">
            {t("download.listSourceVersions", {
              sourceLabel: sourceLabelOf(list.fetchedFrom),
              length: filtered.length,
            })}
            {filtered.length > 160 ? t("download.showingFirst160SearchTo") : ""}
          </div>
        </div>
      )}
    </>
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
  if (version.lost) return t("download.lost");
  if (version.eraLabel !== "") return version.eraLabel;
  if (version.kind === "release") return t("download.releases");
  if (version.kind === "snapshot") return t("download.snapshot");
  return t("download.old");
}

/** 0 = 元数据里没有日期（失传条目）：显示破折号，绝不渲染成 1970。 */
function formatReleaseDate(ms: number): string {
  return ms > 0 ? formatDate(ms) : "—";
}

// ---------------------------------------------------------------------------
//  内容 Tab（模组 / 整合包 / 材质包 / 光影）
// ---------------------------------------------------------------------------

const PROJECT_TYPE_API: Record<string, string> = {
  mod: "mod",
  modpack: "modpack",
  resourcepack: "resourcepack",
  shader: "shader",
};

const TAB_NOTICES: Record<string, MessageKey> = {
  modpack: "download.noticeModpack",
  resourcepack: "download.noticeResourcepack",
  shader: "download.noticeShader",
};

const PAGE_SIZE = 20;

/** 内容页签 → 后端安装目标。 */
function targetOf(projectType: string): "mod" | "resourcepack" | "shader" {
  if (projectType === "resourcepack") return "resourcepack";
  if (projectType === "shader") return "shader";
  return "mod";
}

/** 下载量/关注数的紧凑写法：5800000 → 5.8M（内容平台的默认表达方式）。 */
function formatCount(value: number): string {
  if (!value || value <= 0) return "—";
  if (value >= 1_000) {
    // 5 800 000 → zh「580万」/ en「5.8M」：交给 Intl 决定量级后缀与小数位
    return formatNumber(value, { notation: "compact", maximumFractionDigits: 1 });
  }
  return formatNumber(value);
}

/** 内容源的中性标注（只是"我们查的是哪个公开接口"，不是品牌展示）。 */
const SOURCE_LABELS: Record<string, string> = {
  modrinth: "Modrinth",
  curseforge: "CurseForge",
};

/** 内容分类 → 现有图标集里的一个真实图标（没有图标 URL 时用它，而不是灰块）。 */
const CATEGORY_ICONS: Record<string, IconName> = {
  performance: "zap",
  optimization: "zap",
  library: "package",
  utility: "sliders",
  rendering: "image",
  graphics: "image",
  adventure: "gamepad",
  worldgen: "globe",
  technology: "cpu",
  storage: "server",
  decoration: "sparkle",
  magic: "sparkle",
};

function ContentTab({
  projectType,
  defaultGameVersion,
}: {
  projectType: string;
  defaultGameVersion: string;
}) {
  const notify = useSnackbar();
  const dialog = useDialog();
  const { instances, selectedInstance, reloadInstances } = useStore();
  const [source, setSource] = useState("modrinth");
  const [query, setQuery] = useState(projectType === "mod" ? "" : defaultQuery(projectType));
  const [gameVersion, setGameVersion] = useState(defaultGameVersion);
  const [loader, setLoader] = useState("");
  const [sort, setSort] = useState("relevance");
  const [category, setCategory] = useState("");
  const [targetId, setTargetId] = useState(selectedInstance?.instanceId ?? "");
  const [projects, setProjects] = useState<ModProject[]>([]);
  const [result, setResult] = useState<SearchModsResult | null>(null);
  const [offset, setOffset] = useState(0);
  const [loading, setLoading] = useState(false);
  const [searchError, setSearchError] = useState("");
  const [versionOptions, setVersionOptions] = useState<string[]>([]);
  const runner = useInstallRunner();

  const isMod = projectType === "mod";
  const noticeKey = TAB_NOTICES[projectType];
  const notice = noticeKey ? t(noticeKey) : undefined;

  // 游戏版本筛选下拉：拉一次正式版清单
  useEffect(() => {
    if (!isMod) return;
    void listGameVersions(false, 0)
      .then(([list]) => setVersionOptions(list.map((version) => version.id)))
      .catch(() => setVersionOptions([]));
  }, [isMod]);

  // 目标实例：store 加载完成后补上默认值
  useEffect(() => {
    if (targetId === "" && selectedInstance?.instanceId) setTargetId(selectedInstance.instanceId);
  }, [selectedInstance, targetId]);

  const fetchPage = useCallback(
    (nextOffset: number) =>
      searchMods({
        query,
        source,
        gameVersion: isMod ? gameVersion : "",
        loader: isMod ? loader : "",
        projectType: PROJECT_TYPE_API[projectType] ?? "mod",
        sort,
        limit: PAGE_SIZE,
        offset: nextOffset,
      }),
    [query, source, isMod, gameVersion, loader, projectType, sort],
  );

  const doSearch = useCallback(
    (nextOffset = 0) => {
      setOffset(nextOffset);
      setLoading(true);
      setSearchError("");
      fetchPage(nextOffset)
        .then((page) => {
          setResult(page);
          setProjects(page.projects);
        })
        .catch((error) => {
          setSearchError(String(error));
          setProjects([]);
          setResult(null);
        })
        .finally(() => setLoading(false));
    },
    [fetchPage],
  );

  // 换源/换排序/换版本/换加载器都要重新查第一页；分类是本地过滤，不重新请求
  useEffect(() => {
    doSearch(0);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [source, sort, gameVersion, loader]);

  // 分类是从当前结果里归纳出来的（平台上没有"分类清单"接口），换源/换查询会自动更新
  const categories = useMemo(() => {
    const counts = new Map<string, number>();
    for (const project of projects) {
      for (const tag of project.categories) {
        counts.set(tag, (counts.get(tag) ?? 0) + 1);
      }
    }
    return [...counts.entries()]
      .sort((a, b) => b[1] - a[1])
      .slice(0, 8)
      .map(([tag]) => tag);
  }, [projects]);

  const visible = useMemo(
    () => (category ? projects.filter((project) => project.categories.includes(category)) : projects),
    [projects, category],
  );

  const total = result?.totalHits ?? 0;
  const pageNumber = Math.floor(offset / PAGE_SIZE) + 1;
  const pageCount = Math.max(1, Math.ceil(total / PAGE_SIZE));

  const installVersion = (project: ModProject, version: ModVersion) => {
    // 整合包不需要预先选实例 —— 导入过程会自己建一个
    if (projectType === "modpack") {
      runner({
        title: t("download.importModpack", { title: project.title, versionNumber: version.versionNumber }),
        run: (onEvent) =>
          installModpack(onEvent, {
            projectId: project.projectId,
            source: project.source || source,
            versionId: version.versionId,
          }),
        onSettled: () => void reloadInstances(),
      });
      return;
    }
    const target = targetId || selectedInstance?.instanceId;
    if (!target) {
      notify(t("download.chooseATargetInstanceIn"), "error");
      return;
    }
    runner({
      title: t("download.install2", { title: project.title, versionNumber: version.versionNumber }),
      run: (onEvent) =>
        installMod(target, project.projectId, onEvent, {
          source: project.source || source,
          versionId: version.versionId,
          target: targetOf(projectType),
        }),
      onSettled: () => void reloadInstances(),
    });
  };

  const openProject = (project: ModProject) => {
    // 详情 = 安装详情：版本、目标实例与安装按钮在同一处，不再"详情 → 返回 → 选实例"。
    // 弹窗里只能有一个填充主按钮：行只负责选择，安装由动作区的「安装所选版本」执行。
    const selection: { version: ModVersion | null } = { version: null };
    const close = dialog.showDialog({
      title: project.title,
      subtitle: `${SOURCE_LABELS[project.source] ?? project.source}${
        project.license ? ` · ${project.license}` : ""
      }`,
      width: 640,
      children: (
        <ProjectDetail
          project={project}
          gameVersion={gameVersion}
          loader={loader}
          isMod={isMod}
          targetId={targetId || selectedInstance?.instanceId || ""}
          instances={instances}
          needsTarget={projectType !== "modpack"}
          onTargetChange={setTargetId}
          onSelect={(version) => {
            selection.version = version;
          }}
          onClose={() => close()}
          onCopyLink={async (version) => {
            const url = version.files.find((file) => file.isPrimary)?.url ?? version.files[0]?.url;
            if (!url) {
              notify(t("download.thisVersionHasNoUsable"), "error");
              return;
            }
            try {
              await navigator.clipboard.writeText(url);
              notify(t("download.downloadLinkCopied"));
            } catch {
              notify(t("download.copyFailedBrowserPermission"), "error");
            }
          }}
        />
      ),
      actions: [
        { label: t("download.close"), variant: "text" },
        {
          label: t("download.installSelectedVersion"),
          variant: "filled",
          icon: "download",
          onClick: () => {
            if (!selection.version) {
              notify(t("download.selectAVersionFirst"), "error");
              return false;
            }
            installVersion(project, selection.version);
            return true;
          },
        },
      ],
    });
  };

  const tabLabelKey = TAB_LABELS[projectType as DownloadTab];
  const tabLabel = tabLabelKey ? t(tabLabelKey) : t("download.content");

  return (
    <>
      <SectionHeader
        title={t("download.browse", { tabLabel: tabLabel })}
        count={loading ? "…" : formatCount(total)}
        subtitle={
          projectType === "modpack"
            ? t("download.modpacksBringTheirOwnInstance")
            : t("download.clickACardToPick")
        }
      />

      <div className="content-browser">
        {/* 左：筛选 */}
        <aside className="content-filters" aria-label={t("download.contentFilters")}>
          <div className="content-filter-group">
            <div className="content-filter-title">{t("download.contentSource")}</div>
            <div className="content-source-list">
              {["modrinth", "curseforge"].map((value) => (
                <button
                  key={value}
                  type="button"
                  className={`content-source${source === value ? " active" : ""}`}
                  onClick={() => setSource(value)}
                  aria-pressed={source === value}
                >
                  <Icon name="globe" size={16} />
                  <span>{SOURCE_LABELS[value]}</span>
                </button>
              ))}
            </div>
          </div>

          {isMod && (
            <>
              <FilterGroup title={t("download.gameVersion")}>
                <button
                  type="button"
                  className={`content-filter-chip${gameVersion === "" ? " active" : ""}`}
                  onClick={() => setGameVersion("")}
                >
                  {t("download.all")}
                </button>
                {defaultGameVersion !== "" && (
                  <button
                    type="button"
                    className={`content-filter-chip${
                      gameVersion === defaultGameVersion ? " active" : ""
                    }`}
                    onClick={() => setGameVersion(defaultGameVersion)}
                  >
                    {t("download.currentInstance", { defaultGameVersion: defaultGameVersion })}
                  </button>
                )}
                {versionOptions
                  .filter((version) => version !== defaultGameVersion)
                  .slice(0, 12)
                  .map((version) => (
                    <button
                      key={version}
                      type="button"
                      className={`content-filter-chip${gameVersion === version ? " active" : ""}`}
                      onClick={() => setGameVersion(version)}
                    >
                      {version}
                    </button>
                  ))}
              </FilterGroup>

              <FilterGroup title={t("download.loader")}>
                {[
                  { value: "", label: t("download.all") },
                  { value: "fabric", label: "Fabric" },
                  { value: "forge", label: "Forge" },
                  { value: "neoforge", label: "NeoForge" },
                  { value: "quilt", label: "Quilt" },
                ].map((option) => (
                  <button
                    key={option.value || "all"}
                    type="button"
                    className={`content-filter-chip${loader === option.value ? " active" : ""}`}
                    onClick={() => setLoader(option.value)}
                  >
                    {option.label}
                  </button>
                ))}
              </FilterGroup>
            </>
          )}

          {categories.length > 0 && (
            <FilterGroup title={t("download.category")}>
              <button
                type="button"
                className={`content-filter-chip${category === "" ? " active" : ""}`}
                onClick={() => setCategory("")}
              >
                {t("download.all")}
              </button>
              {categories.map((tag) => (
                <button
                  key={tag}
                  type="button"
                  className={`content-filter-chip${category === tag ? " active" : ""}`}
                  onClick={() => setCategory(tag === category ? "" : tag)}
                >
                  {tag}
                </button>
              ))}
            </FilterGroup>
          )}

          <FilterGroup title={t("download.sortBy")}>
            {[
              { value: "relevance", label: t("download.relevance") },
              { value: "downloads", label: t("download.downloads2") },
              { value: "follows", label: t("download.followers") },
              { value: "updated", label: t("download.recentlyUpdated") },
              { value: "newest", label: t("download.newest") },
            ].map((option) => (
              <button
                key={option.value}
                type="button"
                className={`content-filter-chip${sort === option.value ? " active" : ""}`}
                onClick={() => setSort(option.value)}
              >
                {option.label}
              </button>
            ))}
          </FilterGroup>

        </aside>

        {/* 右：搜索 + 卡片 */}
        <section className="content-main" aria-label={t("download.contentList")}>
          <div className="content-toolbar">
            <label className="content-search grow">
              <Icon name="search" size={16} />
              <input
                placeholder={defaultPlaceholder(projectType)}
                value={query}
                onChange={(event) => setQuery(event.target.value)}
                onKeyDown={(event) => {
                  if (event.key === "Enter") doSearch(0);
                }}
                aria-label={defaultPlaceholder(projectType)}
              />
            </label>
            <Button
              variant="outlined"
              icon="search"
              loading={loading}
              onClick={() => doSearch(0)}
            >
              {t("download.search")}
            </Button>
          </div>

          {notice !== undefined && (
            <div className="banner banner-info">
              <Icon name="info" size={16} />
              <span>{notice}</span>
            </div>
          )}

          {result !== null && result.notice !== null && result.notice !== "" && (
            <div className="banner banner-warning">
              <Icon name="info" size={16} />
              <span>{result.notice}</span>
            </div>
          )}

          {searchError !== "" ? (
            <ErrorState
              title={t("download.searchFailed")}
              message={t("download.theContentPlatformReturnedNothing")}
              detail={searchError}
              onRetry={() => doSearch(0)}
            />
          ) : loading ? (
            <LoadingState label={t("download.searchingContent")} rows={4} />
          ) : visible.length === 0 ? (
            <EmptyState
              title={t("download.noMatchingContent")}
              description={
                category !== ""
                  ? t("download.noResultsIn", { category: category })
                  : t("download.tryAnotherKeywordOrLoosen")
              }
              action={
                <Button
                  variant="outlined"
                  onClick={() => {
                    setCategory("");
                    setQuery("");
                    setLoader("");
                  }}
                >
                  {t("download.resetFilters")}
                </Button>
              }
            />
          ) : (
            <div className="content-grid">
              {visible.map((project) => (
                <ProjectCard
                  key={`${project.source}-${project.projectId}`}
                  project={project}
                  onOpen={() => openProject(project)}
                />
              ))}
            </div>
          )}

          {result !== null && (
            <div className="content-pager">
              <span className="content-pager-info">
                {t("download.pageOfOnThisPage", { pageNumber: pageNumber, pageCount: pageCount, length: visible.length, value: formatCount(total) })}
              </span>
              <div className="content-pager-actions">
                <Button
                  variant="outlined"
                  icon="chevronLeft"
                  disabled={offset === 0 || loading}
                  onClick={() => doSearch(Math.max(0, offset - PAGE_SIZE))}
                >
                  {t("download.previous")}
                </Button>
                <Button
                  variant="outlined"
                  trailingIcon="chevronRight"
                  disabled={!result.hasMore || loading}
                  onClick={() => doSearch(offset + PAGE_SIZE)}
                >
                  {t("download.next")}
                </Button>
              </div>
            </div>
          )}
        </section>
      </div>
    </>
  );
}

function FilterGroup({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className="content-filter-group">
      <div className="content-filter-title">{title}</div>
      <div className="content-filter-chips">{children}</div>
    </div>
  );
}

/** 内容卡片：真实图标（没有时用分类图标/首字母）+ 标题 + 简介 + 分类 + 数据。 */
function ProjectCard({ project, onOpen }: { project: ModProject; onOpen: () => void }) {
  return (
    <article
      className="content-card"
      role="button"
      tabIndex={0}
      onClick={onOpen}
      onKeyDown={(event) => {
        if (event.key === "Enter" || event.key === " ") {
          event.preventDefault();
          onOpen();
        }
      }}
    >
      <ProjectMark project={project} />

      <div className="content-card-body">
        <div className="content-card-head">
          <span className="content-card-title" title={project.title}>
            {project.title}
          </span>
          {project.compatible ? (
            <span className="chip chip-success">{t("download.compatible")}</span>
          ) : (
            <span className="chip">{t("download.unverified")}</span>
          )}
        </div>

        <div className="content-card-author">
          {SOURCE_LABELS[project.source] ?? project.source}
          {project.license ? ` · ${project.license}` : ""}
        </div>

        <p className="content-card-desc">{project.description}</p>

        <div className="content-card-foot">
          <span className="content-card-tags">
            {project.categories.slice(0, 3).map((tag) => (
              <span key={tag} className="chip">
                {tag}
              </span>
            ))}
          </span>
          <span className="content-card-stats">
            <span title={t("download.downloads2")}>
              <Icon name="download" size={14} />
              {formatCount(project.downloadCount)}
            </span>
            <span title={t("download.followers")}>
              <Icon name="star" size={14} />
              {formatCount(project.followerCount)}
            </span>
          </span>
        </div>
      </div>
    </article>
  );
}

/**
 * 内容图标位：真实图标 URL → 分类图标（icons.tsx）→ 首字母。
 *
 * 浏览器演示数据没有 iconUrl，因此截图里看到的是分类图标/首字母——
 * 这是「没有图标时的诚实降级」，不是灰块占位；真实数据会显示平台图标。
 */
function ProjectMark({ project, big = false }: { project: ModProject; big?: boolean }) {
  const initial = project.title.replace(/^\[[^\]]*\]\s*/, "").slice(0, 1).toUpperCase();
  const icon = project.categories
    .map((tag) => CATEGORY_ICONS[tag])
    .find((name): name is IconName => Boolean(name));

  return (
    <span className={`content-card-icon${big ? " big" : ""}`} aria-hidden="true">
      {project.iconUrl ? (
        <img src={project.iconUrl} alt="" loading="lazy" />
      ) : icon ? (
        <Icon name={icon} size={big ? 24 : 20} />
      ) : (
        <span className="content-card-icon-fallback">{initial}</span>
      )}
    </span>
  );
}

function defaultQuery(projectType: string): string {
  switch (projectType) {
    case "shader":
      return "shader";
    case "resourcepack":
      return "texture";
    default:
      return "";
  }
}

function defaultPlaceholder(projectType: string): string {
  switch (projectType) {
    case "modpack":
      return t("download.searchModpacks");
    case "resourcepack":
      return t("download.searchResourcePacks");
    case "shader":
      return t("download.searchShaders");
    default:
      return t("download.searchMods");
  }
}

// ---------------------------------------------------------------------------
//  项目详情（对话框内容）：行负责选版本，主按钮在对话框动作区（唯一一个）
// ---------------------------------------------------------------------------

function ProjectDetail({
  project,
  gameVersion,
  loader,
  isMod,
  targetId,
  instances,
  needsTarget,
  onTargetChange,
  onSelect,
  onClose,
  onCopyLink,
}: {
  project: ModProject;
  gameVersion: string;
  loader: string;
  isMod: boolean;
  /** 目标实例：安装到哪一个实例（与左侧筛选无关，详情内直接可选） */
  targetId: string;
  instances: Instance[];
  /** 整合包会自建实例，不需要选目标 */
  needsTarget: boolean;
  onTargetChange: (instanceId: string) => void;
  onSelect: (version: ModVersion) => void;
  onClose: () => void;
  onCopyLink: (version: ModVersion) => void | Promise<void>;
}) {
  const [versions, setVersions] = useState<ModVersion[] | null>(null);
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);
  const [selectedId, setSelectedId] = useState("");

  useEffect(() => {
    let alive = true;
    setVersions(null);
    setError("");
    void listModVersions(project.projectId, {
      source: project.source,
      gameVersion: isMod ? gameVersion : "",
      loader: isMod ? loader : "",
      limit: 30,
    })
      .then((list) => {
        if (!alive) return;
        setVersions(list);
        const first = list[0];
        if (first) {
          setSelectedId(first.versionId);
          onSelect(first);
        }
      })
      .catch((reason) => {
        if (!alive) return;
        setError(String(reason));
        setVersions([]);
      });
    return () => {
      alive = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [project, gameVersion, loader, isMod, attempt]);

  const choose = (version: ModVersion) => {
    setSelectedId(version.versionId);
    onSelect(version);
  };

  return (
    <div className="project-detail">
      <div className="project-hero">
        <ProjectMark project={project} big />
        <div className="project-hero-main">
          <div className="project-hero-meta">
            <span className="chip">{SOURCE_LABELS[project.source] ?? project.source}</span>
            {project.compatible ? (
              <span className="chip chip-success">{t("download.compatibleWithCurrentInstance")}</span>
            ) : (
              <span className="chip">{t("download.versionUnverified")}</span>
            )}
            {project.license ? <span className="chip">{project.license}</span> : null}
          </div>
          <div className="project-hero-stats">
            <span>
              <Icon name="download" size={14} />
              {t("download.downloads3", { value: formatCount(project.downloadCount) })}
            </span>
            <span>
              <Icon name="star" size={14} />
              {t("download.followers2", { value: formatCount(project.followerCount) })}
            </span>
          </div>
        </div>
      </div>

      <p className="project-desc">{project.description}</p>

      {project.categories.length > 0 && (
        <div className="chip-wrap">
          {project.categories.map((tag) => (
            <span key={tag} className="chip">
              {tag}
            </span>
          ))}
        </div>
      )}

      {/* 安装区：版本 + 目标实例 + 右下角安装按钮，一次到位 */}
      {needsTarget && (
        <div className="project-install">
          <div className="project-install-title">{t("download.installInto")}</div>
          {instances.length === 0 ? (
            <p className="project-install-hint">
              {t("download.noInstancesYetInstallA")}
            </p>
          ) : (
            <Select
              value={targetId}
              onChange={(event) => onTargetChange(event.target.value)}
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
      )}

      <div className="project-section-label">{t("download.availableVersions")}</div>

      <div className="project-versions" role="radiogroup" aria-label={t("download.availableVersions")}>
        {versions === null && <LoadingState rows={3} />}
        {error !== "" && (
          <ErrorState
            title={t("download.couldnTLoadTheVersion2")}
            message={t("download.couldnTGetTheFile")}
            detail={error}
            onRetry={() => setAttempt((value) => value + 1)}
          />
        )}
        {versions !== null && error === "" && versions.length === 0 && (
          <EmptyState
            title={t("download.noMatchingVersions")}
            description={t("download.noFilesForScope", {
              scope: `${gameVersion || t("download.allGameVersions")}${
                loader ? ` · ${loaderLabel(loader)}` : ""
              }`,
            })}
            action={
              <Button variant="outlined" onClick={onClose}>
                {t("download.closeAndLoosenFilters")}
              </Button>
            }
          />
        )}
        {error === "" &&
          versions?.map((version) => {
            const primary = version.files.find((file) => file.isPrimary) ?? version.files[0];
            const hasRequired = version.dependencies.some((dependency) => dependency.required);
            const selected = selectedId === version.versionId;
            return (
              <div
                key={version.versionId}
                className={`project-version-row${selected ? " selected" : ""}`}
                role="radio"
                aria-checked={selected}
                tabIndex={0}
                onClick={() => choose(version)}
                onKeyDown={(event) => {
                  if (event.key === "Enter" || event.key === " ") {
                    event.preventDefault();
                    choose(version);
                  }
                }}
              >
                <div className="project-version-main">
                  <div className="project-version-title">
                    <span className="mono">{version.versionNumber}</span>
                    {hasRequired && <span className="chip chip-warning">{t("download.hasDependencies")}</span>}
                    {version.loaders.slice(0, 3).map((item) => (
                      <span key={item} className="chip">
                        {item}
                      </span>
                    ))}
                  </div>
                  <div className="project-version-meta">
                    {version.gameVersions.slice(0, 4).join(" / ")}
                    {version.gameVersions.length > 4 ? " …" : ""}
            {` · ${formatReleaseDate(version.publishedAtMs)}`}
                    {primary ? ` · ${formatBytes(primary.sizeBytes)}` : ""}
                  </div>
                </div>
                <div className="project-version-actions">
                  <IconButton
                    icon="link"
                    label={t("download.copyDownloadLink")}
                    size={16}
                    onClick={(event) => {
                      event.stopPropagation();
                      void onCopyLink(version);
                    }}
                  />
                </div>
              </div>
            );
          })}
      </div>
    </div>
  );
}
