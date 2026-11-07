import { useCallback, useEffect, useMemo, useState, type ReactNode } from "react";
import {
  createInstance,
  formatBytes,
  installGame,
  installLoader,
  installMod,
  installModpack,
  listModVersions,
  listGameVersions,
  loaderLabel,
  searchMods,
  type GameVersion,
  type Instance,
  type ModProject,
  type ModVersion,
  type SearchModsResult,
} from "../api";
import { Icon, type IconName } from "../icons";
import { useStore } from "../state/store";
import {
  Badge,
  Button,
  EmptyState,
  IconButton,
  Segmented,
  Select,
  Skeleton,
  TextField,
  useDialog,
  useSnackbar,
} from "../ui";
import { LoaderPicker } from "../LoaderPicker";
import { useInstallRunner } from "./InstallDialog";

type DownloadTab = "game" | "mod" | "modpack" | "resourcepack" | "shader";

const TABS: { id: DownloadTab; label: string; icon: IconName }[] = [
  { id: "game", label: "游戏", icon: "package" },
  { id: "mod", label: "模组", icon: "zap" },
  { id: "modpack", label: "整合包", icon: "layers" },
  { id: "resourcepack", label: "材质包", icon: "image" },
  { id: "shader", label: "光影", icon: "sparkle" },
];

/**
 * 资源下载（对应 HMCL 下载页，视觉按内容平台的浏览习惯组织）：
 *   游戏版本 → 版本清单 + 加载器安装
 *   模组 / 整合包 / 材质包 / 光影 → 双源内容浏览 + 一键安装
 *
 * 浏览区是「左侧筛选 + 右侧卡片网格」：内容平台（Modrinth/CurseForge）的信息
 * 密度与筛选习惯值得借，但**不借任何品牌元素**——不用它们的 logo、配色或命名，
 * 内容源只作为事实标注（我们查的是哪个接口）。
 */
export default function Download() {
  const [tab, setTab] = useState<DownloadTab>("game");
  const { selectedInstance } = useStore();

  return (
    <div className="page download-page">
      <header className="page-header">
        <div>
          <h1>资源下载</h1>
          <p className="page-subtitle">
            游戏版本走 BMCLAPI 镜像（官方回退）；模组内容来自 Modrinth 与 CurseForge 双源，
            只读取公开接口，不内置任何游戏本体或第三方内容。
          </p>
        </div>
      </header>

      <div className="download-tabs">
        <Segmented<DownloadTab>
          value={tab}
          onChange={setTab}
          options={TABS.map((item) => ({ value: item.id, label: item.label, icon: item.icon }))}
        />
      </div>

      {tab === "game" ? (
        <GameTab />
      ) : (
        <ContentTab
          key={tab}
          projectType={tab}
          defaultGameVersion={selectedInstance?.gameVersion ?? ""}
        />
      )}
    </div>
  );
}

// ---------------------------------------------------------------------------
//  游戏 Tab：版本清单 + 安装
// ---------------------------------------------------------------------------

function GameTab() {
  const notify = useSnackbar();
  const dialog = useDialog();
  const { instances, reloadInstances, selectInstance } = useStore();
  const [versions, setVersions] = useState<GameVersion[] | null>(null);
  const [source, setSource] = useState("");
  /**
   * 清单口径：正式版 / 含快照与旧版 / 考古版本。
   *
   * "考古版本"并不是第三份清单，而是**同一次完整清单请求**的过滤视图：
   * 官方清单里 old_alpha / old_beta 就是远古版本，Core 会在完整清单里额外追加
   * 已失传条目（lost=true，只展示介绍，不给安装按钮）。
   */
  const [scope, setScope] = useState<"release" | "all" | "archaeology">("release");
  const [query, setQuery] = useState("");
  const runner = useInstallRunner();
  const includeSnapshots = scope !== "release";

  useEffect(() => {
    setVersions(null);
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

  const filtered = useMemo(() => {
    if (!versions) return [];
    // 考古视图只保留带分级标签的条目（含失传条目）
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

  const installedVersions = useMemo(
    () => new Set(instances.map((instance) => instance.gameVersion)),
    [instances],
  );

  /**
   * 点版本行 → 安装对话框。
   *
   * 这里是「装新游戏」的唯一入口：先选目标（新建实例 / 装入现有实例），
   * 再选加载器（原版或任一在本版本可用的加载器）。没实现的加载器也会列出来，
   * 但灰掉并写明原因——用户至少知道我们认它。
   */
  const openInstall = (version: GameVersion) => {
    // 用可变对象在「静态 actions 闭包」与「受控表单组件」之间共享状态
    const state = {
      mode: "new" as "new" | "existing",
      name: version.id,
      target: instances[0]?.instanceId ?? "",
      loader: "vanilla",
      loaderVersion: "",
    };

    dialog.showDialog({
      title: `安装 ${version.id}`,
      subtitle: "选加载器 → 选目标。原版会一起装好，加载器装完后实例就能直接开。",
      width: 560,
      children: <InstallTargetBody state={state} instances={instances} minecraftVersion={version.id} />,
      actions: [
        { label: "取消", variant: "text" },
        {
          label: "开始安装",
          icon: "download",
          autoFocus: true,
          onClick: () => {
            void (async () => {
              try {
                let instanceId = state.target;
                if (state.mode === "new") {
                  const created = await createInstance(state.name.trim() || version.id, version.id, 4096);
                  instanceId = created.instanceId;
                  await reloadInstances();
                  selectInstance(instanceId);
                }
                const loader = state.loader || "vanilla";
                const title =
                  loader === "vanilla"
                    ? `下载游戏文件 · ${version.id}`
                    : `安装 ${loaderLabel(loader)} · ${version.id}`;
                runner({
                  title,
                  run: (onEvent) =>
                    loader === "vanilla"
                      ? installGame(instanceId, version.id, onEvent)
                      : installLoader(instanceId, version.id, loader, onEvent, {
                          loaderVersion: state.loaderVersion,
                          installGameFirst: true,
                        }),
                  onSettled: () => void reloadInstances(),
                });
              } catch (error) {
                notify(`创建实例失败：${String(error)}`, "error");
              }
            })();
          },
        },
      ],
    });
  };

  return (
    <div className="game-browser">
      <div className="download-toolbar panel">
        <Segmented
          value={scope}
          onChange={(value) => setScope(value as "release" | "all" | "archaeology")}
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
        <span className="muted">
          {versions === null
            ? "加载中…"
            : `共 ${filtered.length} 个版本 · 清单来源 ${source === "bmclapi" ? "BMCLAPI 镜像" : "官方"}`}
        </span>
      </div>

      <div className="version-table panel scrollbar-slim">
        {versions === null && (
          <div className="skeleton-list">
            {[0, 1, 2, 3, 4].map((index) => (
              <Skeleton key={index} height={44} />
            ))}
          </div>
        )}
        {versions !== null && filtered.length === 0 && (
          <EmptyState icon="search" title="没有匹配的版本" />
        )}
        {filtered.slice(0, 160).map((version) => (
          <div
            key={version.id}
            className={`version-table-row${version.lost ? " version-lost" : ""}`}
          >
            <span className="version-table-id">
              <span className="version-table-name">{version.id}</span>
              {version.notes && (
                <span className="version-notes" title={version.notes}>
                  {version.notes}
                </span>
              )}
            </span>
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
                : version.eraLabel || (version.kind === "release" ? "正式版" : version.kind === "snapshot" ? "快照" : "旧版")}
            </span>
            {version.javaMajor > 0 && (
              <span className="version-java">Java {version.javaMajor}</span>
            )}
            <span className="muted">
              {version.releasedAtMs > 0
                ? new Date(version.releasedAtMs).toLocaleDateString()
                : "—"}
            </span>
            <span className="version-table-actions">
              {installedVersions.has(version.id) && <span className="chip chip-success">已有实例</span>}
              {version.lost ? (
                <span className="chip chip-error" title={version.notes}>
                  已失传
                </span>
              ) : (
                <Button variant="tonal" icon="download" onClick={() => openInstall(version)}>
                  安装
                </Button>
              )}
            </span>
          </div>
        ))}
        {filtered.length > 120 && (
          <div className="muted" style={{ padding: "10px 16px" }}>
            仅显示前 120 条，请用搜索缩小范围。
          </div>
        )}
      </div>
    </div>
  );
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
    "整合包支持 Modrinth `.mrpack`：点安装会自动补齐原版与加载器、建独立实例、下载全部文件并铺开作者预置配置。" +
    "在线浏览只接了内容平台公开接口；本地导入已支持整合包 zip（实例页「导入整合包」选 .zip）。",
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
  const [loading, setLoading] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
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

  const fetchPage = useCallback(
    (offset: number) =>
      searchMods({
        query,
        source,
        gameVersion: isMod ? gameVersion : "",
        loader: isMod ? loader : "",
        projectType: PROJECT_TYPE_API[projectType] ?? "mod",
        sort,
        limit: PAGE_SIZE,
        offset,
      }),
    [query, source, isMod, gameVersion, loader, projectType, sort],
  );

  const doSearch = useCallback(
    (offset = 0) => {
      if (offset === 0) {
        setLoading(true);
        setProjects([]);
      } else {
        setLoadingMore(true);
      }
      fetchPage(offset)
        .then((page) => {
          setResult(page);
          setProjects((current) => (offset === 0 ? page.projects : [...current, ...page.projects]));
        })
        .catch((error) => notify(`搜索失败：${String(error)}`, "error"))
        .finally(() => {
          setLoading(false);
          setLoadingMore(false);
        });
    },
    [fetchPage, notify],
  );

  // 换源/换排序/换版本/换加载器/换分类都要重新查第一页
  useEffect(() => {
    doSearch(0);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [source, sort, gameVersion, loader, category]);

  // 分类是从当前结果里归纳出来的（平台上没有"分类清单"接口），换源/换查询会自动更新
  const categories = useMemo(() => {
    const counts = new Map<string, number>();
    for (const project of projects) {
      for (const tag of project.categories) {
        counts.set(tag, (counts.get(tag) ?? 0) + 1);
      }
    }
    return [...counts.entries()].sort((a, b) => b[1] - a[1]).slice(0, 8).map(([tag]) => tag);
  }, [projects]);

  const visible = useMemo(
    () => (category ? projects.filter((project) => project.categories.includes(category)) : projects),
    [projects, category],
  );

  const openProject = (project: ModProject) => {
    dialog.showDialog({
      title: project.title,
      subtitle: project.description,
      width: 680,
      children: (
        <ProjectDetail
          project={project}
          gameVersion={gameVersion}
          loader={loader}
          isMod={isMod}
          onInstall={(version) => {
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
          }}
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
      actions: [{ label: "关闭", variant: "text" }],
    });
  };

  return (
    <div className="content-browser">
      {/* 左：筛选 */}
      <aside className="content-filters panel scrollbar-slim" aria-label="内容筛选">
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
                <Icon name="globe" size={14} />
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
              {defaultGameVersion && (
                <button
                  type="button"
                  className={`content-filter-chip${gameVersion === defaultGameVersion ? " active" : ""}`}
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
      <section className="content-main">
        <div className="content-topbar panel">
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
          <Button icon="search" loading={loading} onClick={() => doSearch(0)}>
            搜索
          </Button>
        </div>

        {notice && (
          <div className="banner banner-info">
            <Icon name="info" size={17} />
            <span>{notice}</span>
          </div>
        )}

        {result?.notice && (
          <div className="banner banner-warning">
            <Icon name="info" size={17} />
            <span>{result.notice}</span>
          </div>
        )}

        <div className="content-count">
          {loading ? (
            "正在搜索…"
          ) : (
            <>
              共 <strong>{formatCount(result?.totalHits ?? 0)}</strong> 个结果
              {visible.length > 0 && ` · 已显示 ${visible.length}`}
            </>
          )}
        </div>

        {loading && (
          <div className="content-grid">
            {[...Array(6)].map((_, index) => (
              <Skeleton key={index} height={124} />
            ))}
          </div>
        )}

        {!loading && visible.length === 0 && (
          <EmptyState
            icon="search"
            title="没有找到相关内容"
            description="换个关键词，或放宽游戏版本 / 加载器筛选。"
          />
        )}

        {!loading && visible.length > 0 && (
          <div className="content-grid">
            {visible.map((project) => (
              <ProjectCard key={`${project.source}-${project.projectId}`} project={project} onOpen={() => openProject(project)} />
            ))}
          </div>
        )}

        {!loading && result?.hasMore && visible.length > 0 && (
          <div className="content-more">
            <Button
              variant="outlined"
              icon="chevronDown"
              loading={loadingMore}
              onClick={() => doSearch(projects.length)}
            >
              加载更多
            </Button>
          </div>
        )}
      </section>
    </div>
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

/** 内容卡片：图标 + 标题 + 简介 + 分类 + 数据。点击打开详情。 */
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
      <span className="content-card-icon">
        {project.iconUrl ? (
          <img src={project.iconUrl} alt="" loading="lazy" />
        ) : (
          <span className="content-card-icon-fallback">
            {project.title.replace(/^\[[^\]]*\]\s*/, "").slice(0, 1).toUpperCase()}
          </span>
        )}
      </span>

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
            <span className="tabular" title="下载量">
              <Icon name="download" size={12} /> {formatCount(project.downloadCount)}
            </span>
            <span className="tabular" title="关注数">
              <Icon name="star" size={12} /> {formatCount(project.followerCount)}
            </span>
          </span>
        </div>
      </div>
    </article>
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
//  安装目标选择（对话框内容）
// ---------------------------------------------------------------------------

function InstallTargetBody({
  state,
  instances,
  minecraftVersion,
}: {
  state: {
    mode: "new" | "existing";
    name: string;
    target: string;
    loader: string;
    loaderVersion: string;
  };
  instances: Instance[];
  minecraftVersion: string;
}) {
  const [mode, setMode] = useState(state.mode);
  const [name, setName] = useState(state.name);
  const [target, setTarget] = useState(state.target);
  const [loader, setLoader] = useState(state.loader);
  const [loaderVersion, setLoaderVersion] = useState(state.loaderVersion);

  return (
    <div className="dialog-form">
      <LoaderPicker
        minecraftVersion={minecraftVersion}
        value={loader}
        version={loaderVersion}
        onChange={(loaderId, version) => {
          setLoader(loaderId);
          setLoaderVersion(version);
          state.loader = loaderId;
          state.loaderVersion = version;
        }}
      />
      <div className="dialog-divider" />
      <Segmented
        value={mode}
        onChange={(value) => {
          setMode(value);
          state.mode = value;
        }}
        options={[
          { value: "new", label: "新建实例" },
          { value: "existing", label: "装入现有实例", disabled: instances.length === 0 },
        ]}
      />
      <TextField
        label="新实例名称"
        value={name}
        onChange={(event) => {
          setName(event.target.value);
          state.name = event.target.value;
        }}
      />
      <Select
        label="或选择现有实例"
        value={target}
        onChange={(event) => {
          setTarget(event.target.value);
          state.target = event.target.value;
          state.mode = "existing";
          setMode("existing");
        }}
      >
        {instances.map((instance) => (
          <option key={instance.instanceId} value={instance.instanceId}>
            {instance.name}（{instance.gameVersion}
            {instance.loader !== "vanilla" ? ` · ${loaderLabel(instance.loader)}` : ""}）
          </option>
        ))}
      </Select>
    </div>
  );
}

// ---------------------------------------------------------------------------
//  项目详情（对话框内容）
// ---------------------------------------------------------------------------

function ProjectDetail({
  project,
  gameVersion,
  loader,
  isMod,
  onInstall,
  onCopyLink,
}: {
  project: ModProject;
  gameVersion: string;
  loader: string;
  isMod: boolean;
  onInstall: (version: ModVersion) => void;
  onCopyLink: (version: ModVersion) => void | Promise<void>;
}) {
  const [versions, setVersions] = useState<ModVersion[] | null>(null);

  useEffect(() => {
    void listModVersions(project.projectId, {
      source: project.source,
      gameVersion: isMod ? gameVersion : "",
      loader: isMod ? loader : "",
      limit: 30,
    })
      .then(setVersions)
      .catch(() => setVersions([]));
  }, [project, gameVersion, loader, isMod]);

  return (
    <div className="project-detail">
      <div className="project-hero">
        <span className="content-card-icon big">
          {project.iconUrl ? (
            <img src={project.iconUrl} alt="" />
          ) : (
            <span className="content-card-icon-fallback">
              {project.title.replace(/^\[[^\]]*\]\s*/, "").slice(0, 1).toUpperCase()}
            </span>
          )}
        </span>
        <div className="project-hero-main">
          <div className="project-hero-title">{project.title}</div>
          <div className="project-hero-meta">
            <Badge tone="primary">{SOURCE_LABELS[project.source] ?? project.source}</Badge>
            {project.compatible ? <Badge tone="success">与当前实例兼容</Badge> : <Badge>版本未验证</Badge>}
            {project.license && <span className="chip">{project.license}</span>}
          </div>
          <div className="project-hero-stats">
            <span>
              <Icon name="download" size={13} /> {formatCount(project.downloadCount)} 次下载
            </span>
            <span>
              <Icon name="star" size={13} /> {formatCount(project.followerCount)} 关注
            </span>
          </div>
        </div>
      </div>

      <p className="project-desc">{project.description}</p>

      <div className="chip-wrap">
        {project.categories.map((tag) => (
          <span key={tag} className="chip">
            {tag}
          </span>
        ))}
      </div>

      <div className="project-versions scrollbar-slim">
        {versions === null && <Skeleton height={140} />}
        {versions !== null && versions.length === 0 && (
          <EmptyState
            icon="package"
            title="没有匹配的版本"
            description={`在 ${gameVersion || "全部版本"}${loader ? ` · ${loaderLabel(loader)}` : ""} 下没有可用文件。`}
          />
        )}
        {versions?.map((version) => {
          const primary = version.files.find((file) => file.isPrimary) ?? version.files[0];
          const hasRequired = version.dependencies.some((dependency) => dependency.required);
          return (
            <div key={version.versionId} className="project-version-row">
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
                <div className="project-version-meta muted">
                  {version.gameVersions.slice(0, 4).join(", ")}
                  {version.gameVersions.length > 4 && " …"} ·{" "}
                  {new Date(version.publishedAtMs).toLocaleDateString()}
                  {primary && ` · ${formatBytes(primary.sizeBytes)}`}
                </div>
              </div>
              <div className="project-version-actions">
                <IconButton icon="link" label="复制下载链接" onClick={() => void onCopyLink(version)} />
                <Button variant="tonal" icon="download" onClick={() => onInstall(version)}>
                  安装
                </Button>
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
}
