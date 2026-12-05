import { useCallback, useEffect, useMemo, useState, type ReactNode } from "react";
import {
  formatBytes,
  installMod,
  installModpack,
  listGameVersions,
  listModVersions,
  loaderLabel,
  searchMods,
  type GameVersion,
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

const TABS: { id: DownloadTab; label: string; icon: IconName }[] = [
  { id: "game", label: "游戏", icon: "package" },
  { id: "mod", label: "模组", icon: "zap" },
  { id: "modpack", label: "整合包", icon: "layers" },
  { id: "resourcepack", label: "材质包", icon: "image" },
  { id: "shader", label: "光影", icon: "sparkle" },
];

const TAB_LABELS: Record<DownloadTab, string> = {
  game: "游戏",
  mod: "模组",
  modpack: "整合包",
  resourcepack: "材质包",
  shader: "光影",
};

export default function Download() {
  const [tab, setTab] = useState<DownloadTab>("game");
  const { selectedInstance } = useStore();

  return (
    <PageShell
      className="download-page"
      title="资源下载"
      subtitle="游戏版本走 BMCLAPI 镜像（官方回退）；模组、整合包、材质与光影来自 Modrinth / CurseForge 公开接口。"
      toolbar={
        <div className="download-tabs">
          <Segmented<DownloadTab>
            value={tab}
            onChange={setTab}
            options={TABS.map((item) => ({ value: item.id, label: item.label, icon: item.icon }))}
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

function GameTab() {
  const { instances } = useStore();
  const [versions, setVersions] = useState<GameVersion[] | null>(null);
  const [source, setSource] = useState("");
  const [loadError, setLoadError] = useState("");
  const [attempt, setAttempt] = useState(0);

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

  useEffect(() => {
    let alive = true;
    setVersions(null);
    setLoadError("");
    void listGameVersions(includeSnapshots, 0)
      .then(([list, fetchedFrom]) => {
        if (!alive) return;
        setVersions(list);
        setSource(fetchedFrom);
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
    // 考古视图只保留带分级标签的条目（含失传条目）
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

  const sourceLabel = source === "bmclapi" ? "BMCLAPI 镜像" : "官方清单";

  const resetFilters = () => {
    setQuery("");
    setScope(scope === "archaeology" ? "all" : "release");
  };

  return (
    <>
      <SectionHeader
        title="版本清单"
        count={versions === null ? "…" : filtered.length}
        subtitle={
          scope === "archaeology"
            ? "按年代展示考古版本；已失传条目只保留介绍，没有可下载的元数据。"
            : "按发布日期排列；点「安装」进入安装页，再选加载器与目标实例。"
        }
      />

      <div className="download-toolbar">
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
        <span className="library-meta">
          {versions === null ? "正在读取清单…" : `清单来源：${sourceLabel}`}
        </span>
      </div>

      {loadError !== "" ? (
        <ErrorState
          title="版本清单读取失败"
          message={`没能从镜像或官方清单拿到版本数据。先重试一次；仍失败时检查网络与代理设置。`}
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
            query
              ? `没有版本号包含「${query}」的条目；换个关键词，或放宽到其它视图。`
              : "当前视图下没有可展示的版本。"
          }
          action={
            <Button variant="outlined" onClick={resetFilters}>
              换一个视图
            </Button>
          }
        />
      ) : (
        <div className="version-table" aria-label="游戏版本清单">
          <div className="version-table-head">
            <span>版本</span>
            <span>分级</span>
            <span>Java</span>
            <span>发布日期</span>
            <span>操作</span>
          </div>

          {scope === "archaeology" && (
            <div className="version-legend">
              <span className="version-legend-title">考古分级</span>
              {["先经典版", "经典版", "Indev", "Infdev", "Alpha", "Beta"].map((era) => (
                <span key={era} className="version-legend-tag">
                  {era}
                </span>
              ))}
              <span className="version-legend-note">
                已失传的构建只剩介绍：官方清单里没有它们的元数据，无法安装。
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
                  <span className="chip chip-success">已有实例</span>
                )}
                {!version.lost && (
                  <button
                    type="button"
                    className="btn btn-text"
                    onClick={() => openInstall(version)}
                  >
                    安装
                  </button>
                )}
              </span>
            </div>
          ))}

          <div className="version-table-foot">
            {`清单来源：${sourceLabel} · 共 ${filtered.length} 个版本`}
            {filtered.length > 160 ? " · 只显示前 160 条，用搜索缩小范围" : ""}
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
  if (version.lost) return "已失传";
  if (version.eraLabel !== "") return version.eraLabel;
  if (version.kind === "release") return "正式版";
  if (version.kind === "snapshot") return "快照";
  return "旧版";
}

/** 0 = 元数据里没有日期（失传条目）：显示破折号，绝不渲染成 1970。 */
function formatReleaseDate(ms: number): string {
  return ms > 0 ? new Date(ms).toLocaleDateString("zh-CN") : "—";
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

const TAB_NOTICES: Record<string, string> = {
  modpack:
    "整合包支持 Modrinth `.mrpack`：点安装会自动补齐原版与加载器、建独立实例、下载全部文件并铺开作者预置配置。",
  resourcepack: "材质包装进实例的 resourcepacks/ 目录，与模组互不影响。",
  shader: "光影装进实例的 shaderpacks/ 目录；需要实例本身装有 Iris/OptiFine 才能生效。",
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
  if (value >= 1_000_000) return `${(value / 1_000_000).toFixed(1)}M`;
  if (value >= 1_000) return `${(value / 1_000).toFixed(1)}K`;
  return String(value);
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
  const notice = TAB_NOTICES[projectType];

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
        title: `导入整合包 ${project.title} · ${version.versionNumber}`,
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
      notify("请先在左侧筛选里选择安装目标实例", "error");
      return;
    }
    runner({
      title: `安装 ${project.title} · ${version.versionNumber}`,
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
    // 弹窗里只能有一个填充主按钮：行只负责选择，安装由动作区的「安装所选版本」执行。
    const selection: { version: ModVersion | null } = { version: null };
    const close = dialog.showDialog({
      title: project.title,
      subtitle: `${SOURCE_LABELS[project.source] ?? project.source}${
        project.license ? ` · ${project.license}` : ""
      }`,
      width: 560,
      children: (
        <ProjectDetail
          project={project}
          gameVersion={gameVersion}
          loader={loader}
          isMod={isMod}
          onSelect={(version) => {
            selection.version = version;
          }}
          onClose={() => close()}
          onCopyLink={async (version) => {
            const url = version.files.find((file) => file.isPrimary)?.url ?? version.files[0]?.url;
            if (!url) {
              notify("该版本没有可用的文件链接", "error");
              return;
            }
            try {
              await navigator.clipboard.writeText(url);
              notify("下载链接已复制");
            } catch {
              notify("复制失败（浏览器权限）", "error");
            }
          }}
        />
      ),
      actions: [
        { label: "关闭", variant: "text" },
        {
          label: "安装所选版本",
          variant: "filled",
          icon: "download",
          onClick: () => {
            if (!selection.version) {
              notify("先选择一个版本", "error");
              return false;
            }
            installVersion(project, selection.version);
            return true;
          },
        },
      ],
    });
  };

  const tabLabel = TAB_LABELS[projectType as DownloadTab] ?? "内容";

  return (
    <>
      <SectionHeader
        title={`${tabLabel}浏览`}
        count={loading ? "…" : formatCount(total)}
        subtitle={
          projectType === "modpack"
            ? "整合包会自带实例与加载器；点卡片查看可用版本，再从动作区安装。"
            : "内容来自公开接口；点卡片查看版本，选中后再安装到目标实例。"
        }
      />

      <div className="content-browser">
        {/* 左：筛选 */}
        <aside className="content-filters" aria-label="内容筛选">
          <div className="content-filter-group">
            <div className="content-filter-title">内容源</div>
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
              <FilterGroup title="游戏版本">
                <button
                  type="button"
                  className={`content-filter-chip${gameVersion === "" ? " active" : ""}`}
                  onClick={() => setGameVersion("")}
                >
                  全部
                </button>
                {defaultGameVersion !== "" && (
                  <button
                    type="button"
                    className={`content-filter-chip${
                      gameVersion === defaultGameVersion ? " active" : ""
                    }`}
                    onClick={() => setGameVersion(defaultGameVersion)}
                  >
                    {defaultGameVersion}（当前实例）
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

              <FilterGroup title="加载器">
                {[
                  { value: "", label: "全部" },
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
            <FilterGroup title="分类">
              <button
                type="button"
                className={`content-filter-chip${category === "" ? " active" : ""}`}
                onClick={() => setCategory("")}
              >
                全部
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

          <FilterGroup title="排序">
            {[
              { value: "relevance", label: "相关度" },
              { value: "downloads", label: "下载量" },
              { value: "follows", label: "关注数" },
              { value: "updated", label: "最近更新" },
              { value: "newest", label: "最新发布" },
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

          {projectType !== "modpack" && (
            <div className="content-filter-group">
              <div className="content-filter-title">安装到</div>
              <Select value={targetId} onChange={(event) => setTargetId(event.target.value)}>
                <option value="">当前实例</option>
                {instances.map((instance) => (
                  <option key={instance.instanceId} value={instance.instanceId}>
                    {instance.name}
                  </option>
                ))}
              </Select>
            </div>
          )}
        </aside>

        {/* 右：搜索 + 卡片 */}
        <section className="content-main" aria-label="内容列表">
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
              搜索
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
              title="搜索失败"
              message="内容平台接口没有返回可用的结果。先重试；仍失败时检查网络或稍后再试。"
              detail={searchError}
              onRetry={() => doSearch(0)}
            />
          ) : loading ? (
            <LoadingState label="正在搜索内容…" rows={4} />
          ) : visible.length === 0 ? (
            <EmptyState
              title="没有找到相关内容"
              description={
                category !== ""
                  ? `当前分类「${category}」下没有结果。`
                  : "换个关键词，或放宽游戏版本 / 加载器筛选。"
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
                  重置筛选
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
                {`第 ${pageNumber} / ${pageCount} 页 · 本页 ${visible.length} 项 · 共 ${formatCount(total)} 个`}
              </span>
              <div className="content-pager-actions">
                <Button
                  variant="outlined"
                  icon="chevronLeft"
                  disabled={offset === 0 || loading}
                  onClick={() => doSearch(Math.max(0, offset - PAGE_SIZE))}
                >
                  上一页
                </Button>
                <Button
                  variant="outlined"
                  trailingIcon="chevronRight"
                  disabled={!result.hasMore || loading}
                  onClick={() => doSearch(offset + PAGE_SIZE)}
                >
                  下一页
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
            <span className="chip chip-success">兼容</span>
          ) : (
            <span className="chip">未验证</span>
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
            <span title="下载量">
              <Icon name="download" size={14} />
              {formatCount(project.downloadCount)}
            </span>
            <span title="关注数">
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
      return "搜索整合包…";
    case "resourcepack":
      return "搜索材质包…";
    case "shader":
      return "搜索光影…";
    default:
      return "搜索模组…";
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
  onSelect,
  onClose,
  onCopyLink,
}: {
  project: ModProject;
  gameVersion: string;
  loader: string;
  isMod: boolean;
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
              <span className="chip chip-success">与当前实例兼容</span>
            ) : (
              <span className="chip">版本未验证</span>
            )}
            {project.license ? <span className="chip">{project.license}</span> : null}
          </div>
          <div className="project-hero-stats">
            <span>
              <Icon name="download" size={14} />
              {formatCount(project.downloadCount)} 次下载
            </span>
            <span>
              <Icon name="star" size={14} />
              {formatCount(project.followerCount)} 关注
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

      <div className="project-section-label">可用版本（选中后点右下角安装）</div>

      <div className="project-versions" role="radiogroup" aria-label="可用版本">
        {versions === null && <LoadingState rows={3} />}
        {error !== "" && (
          <ErrorState
            title="版本列表读取失败"
            message="没有拿到该项目的文件清单。先重试；仍失败时检查网络或换一个内容源。"
            detail={error}
            onRetry={() => setAttempt((value) => value + 1)}
          />
        )}
        {versions !== null && error === "" && versions.length === 0 && (
          <EmptyState
            title="没有匹配的版本"
            description={`在 ${gameVersion || "全部游戏版本"}${
              loader ? ` · ${loaderLabel(loader)}` : ""
            } 下没有可用文件；放宽筛选后再看。`}
            action={
              <Button variant="outlined" onClick={onClose}>
                关闭弹窗，放宽筛选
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
                    {hasRequired && <span className="chip chip-warning">有前置</span>}
                    {version.loaders.slice(0, 3).map((item) => (
                      <span key={item} className="chip">
                        {item}
                      </span>
                    ))}
                  </div>
                  <div className="project-version-meta">
                    {version.gameVersions.slice(0, 4).join(" / ")}
                    {version.gameVersions.length > 4 ? " …" : ""}
                    {` · ${new Date(version.publishedAtMs).toLocaleDateString("zh-CN")}`}
                    {primary ? ` · ${formatBytes(primary.sizeBytes)}` : ""}
                  </div>
                </div>
                <div className="project-version-actions">
                  <IconButton
                    icon="link"
                    label="复制下载链接"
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
