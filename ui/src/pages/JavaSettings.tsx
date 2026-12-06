import { useCallback, useEffect, useMemo, useState, type ReactElement } from "react";
import {
  cancelTask,
  describeSource,
  formatBytes,
  getJavaEnv,
  getInstanceDefaults,
  installJavaRuntime,
  listJavaCandidates,
  removeJavaRuntime,
  setDefaultJava,
  type JavaCandidate,
  type JavaCandidates,
  type JavaEnv,
  type JavaInstallEvent,
  type JavaRuntime,
} from "../api";
import { EmptyState, ErrorState, LoadingState } from "../design";
import { Icon } from "../icons";
import { useStore } from "../state/store";
import { Button, Card, CardTitle, IconButton, ProgressBar, Select, SettingRow, useSnackbar } from "../ui";
import { t, type MessageKey } from "../i18n";
import { OPEN_JAVA_DOWNLOAD_EVENT, consumeJavaDownloadRequest } from "../events";

// ---------------------------------------------------------------------------
//  Java 运行环境（设置 → Java 分区，M3 重做）
//
//  这一屏只回答两个问题：
//    1. 游戏会用哪个 Java？（默认 Java 下拉，一步切换）
//    2. 我机器上有哪些、缺不缺？（已安装 N 个折叠 + 下载 Java… 抽屉）
//
//  刻意不再出现的东西：候选列表常驻、适配评分、扫描耗时、搜索框、来源位置列表、
//  「为什么这么选」的长说明——它们要么是内部细节（收进下载抽屉），要么属于文档。
//
//  默认 Java 是**全局**默认：写入 Core 的 InstanceDefaults（`setDefaultJava`），
//  启动优先级为「实例单独指定 > 全局默认 > 按目标版本自动选择」。
//  实例抽屉里的实例级 Java 会覆盖这里的默认，所以行说明里带一句「以实例为准」。
// ---------------------------------------------------------------------------

interface JavaEnvState {
  status: "loading" | "ready" | "error";
  env: JavaEnv | null;
  error: string;
}

interface InstallState {
  major: number;
  stage: string;
  progress: number;
  message: string;
  taskId: string;
  bytesReceived?: number;
  bytesTotal?: number;
}

/** Java 安装阶段 → 文案 key（模块级常量存 key，渲染期用 stageLabel 取当前语言）。 */
const STAGE_LABELS: Record<string, MessageKey> = {
  resolving: "settingsJava.stageResolvingVersion",
  downloading: "settingsJava.stageDownloadingPackage",
  verifying: "settingsJava.stageVerifyingSha256",
  extracting: "settingsJava.stageExtractingRuntime",
  probing: "settingsJava.stageVerifyingRuntime",
  completed: "settingsJava.stageInstalled",
  failed: "settingsJava.stageInstallFailed",
  cancelled: "settingsJava.stageCancelled",
};

/** 阶段名 → 当前语言文案；未知阶段原样显示。 */
function stageLabel(stage: string): string {
  const key = STAGE_LABELS[stage];
  return key ? t(key) : stage;
}

export default function JavaSettings() {
  const notify = useSnackbar();
  const { core, selectedInstance } = useStore();
  const targetVersion = selectedInstance?.gameVersion ?? "";
  const [state, setState] = useState<JavaEnvState>({ status: "loading", env: null, error: "" });
  const [refreshing, setRefreshing] = useState(false);
  const [expanded, setExpanded] = useState(false);
  const [drawerOpen, setDrawerOpen] = useState(false);
  /** 全局默认 Java（路径）；null = 还在读取；"" = 自动选择 */
  const [defaultJava, setDefaultJavaPath] = useState<string | null>(null);
  const [savingDefault, setSavingDefault] = useState(false);

  // M6b 引导自检的「下载 Java」直达：引导跳转到本分区时请求打开下载抽屉。
  // 已挂载就响应事件；刚导航过来的情况由一次性标记兜底（见 events.ts）。
  useEffect(() => {
    if (consumeJavaDownloadRequest()) setDrawerOpen(true);
    const openDrawer = () => {
      consumeJavaDownloadRequest();
      setDrawerOpen(true);
    };
    window.addEventListener(OPEN_JAVA_DOWNLOAD_EVENT, openDrawer);
    return () => window.removeEventListener(OPEN_JAVA_DOWNLOAD_EVENT, openDrawer);
  }, []);

  const scan = useCallback(
    async (force: boolean, quiet: boolean) => {
      setRefreshing(true);
      try {
        const env = await getJavaEnv(targetVersion || undefined, force);
        setState({ status: "ready", env, error: "" });
        if (!quiet) {
          notify(
            env.runtimes.length > 0
              ? t("settingsJava.foundJavaRuntimes", { length: env.runtimes.length })
              : t("settingsJava.noJavaRuntimeFound"),
            env.runtimes.length > 0 ? "default" : "error",
          );
        }
      } catch (error) {
        setState({ status: "error", env: null, error: String(error) });
      } finally {
        setRefreshing(false);
      }
    },
    [notify, targetVersion],
  );

  useEffect(() => {
    void scan(false, true);
  }, [scan]);

  // 全局默认 Java 与扫描并行：下拉的值必须来自 Core（不是本地猜测）
  useEffect(() => {
    let alive = true;
    void getInstanceDefaults()
      .then((defaults) => {
        if (alive) setDefaultJavaPath(defaults.javaPath ?? "");
      })
      .catch(() => {
        // 读不到就保持占位，不把「读取失败」伪装成「自动选择」
      });
    return () => {
      alive = false;
    };
  }, []);

  const env = state.env;
  const runtimes = env?.runtimes ?? [];
  const managedRoot = useMemo(() => (core?.configRoot ? `${core.configRoot}\\jre` : ""), [core?.configRoot]);

  const refresh = () => void scan(true, false);

  /** 一步切换：写 Core 的全局默认；path=null = 恢复「自动选择」。 */
  const applyDefaultJava = async (path: string | null) => {
    setSavingDefault(true);
    try {
      const next = await setDefaultJava(path);
      setDefaultJavaPath(next.javaPath ?? "");
      notify(path ? t("settingsJava.defaultJavaSwitched") : t("settingsJava.restoredToAutoSelect"));
    } catch (error) {
      notify(t("settingsJava.couldnTSwitchTheDefault", { value: String(error) }), "error");
    } finally {
      setSavingDefault(false);
    }
  };

  return (
    <>
      <div className="settings-grid java-settings">
        <Card className="span-2">
          <div className="java-card-head">
            <CardTitle icon="coffee">{t("settingsJava.javaRuntimes")}</CardTitle>
            <IconButton
              icon="refresh"
              label={t("settingsJava.rescanJava")}
              size={16}
              disabled={refreshing}
              onClick={refresh}
            />
          </div>

          {state.status === "loading" && (
            <LoadingState label={t("settingsJava.detectingLocalJava")} rows={2} />
          )}

          {state.status === "error" && (
            <ErrorState
              title={t("settingsJava.couldnTReadLocalJava")}
              message={t("settingsJava.anErrorOccurredWhileScanning")}
              onRetry={refresh}
            />
          )}

          {state.status === "ready" && env && runtimes.length === 0 && (
            <EmptyState
              title={t("settingsJava.noJavaFound")}
              description={t("settingsJava.theGameNeedsAJava")}
              action={
                <Button icon="download" onClick={() => setDrawerOpen(true)}>
                  {t("settingsJava.downloadJava")}
                </Button>
              }
            />
          )}

          {state.status === "ready" && env && runtimes.length > 0 && (
            <>
              <div className="java-default-block">
                <SettingRow label={t("settingsJava.defaultJava")}>
                  {defaultJava === null ? (
                    <span className="settings-help settings-help-inline">{t("settingsJava.loading")}</span>
                  ) : (
                    <DefaultJavaSelect
                      value={defaultJava}
                      runtimes={runtimes}
                      disabled={savingDefault}
                      onChange={(path) => void applyDefaultJava(path)}
                      onClear={() => void applyDefaultJava(null)}
                    />
                  )}
                </SettingRow>
                {/* 全屏宽度的一行说明：规则的唯一解释，不再拆成两行挂在标签下 */}
                <p className="java-default-hint">
                  {t("settingsJava.autoSelectMatchTheTarget")}
                </p>
              </div>

              <div className="java-installed-row">
                <button
                  type="button"
                  className="java-installed-toggle"
                  aria-expanded={expanded}
                  onClick={() => setExpanded((value) => !value)}
                >
                  <Icon name={expanded ? "chevronDown" : "chevronRight"} size={14} />
                  <span className="java-installed-count">
                    {t("settingsJava.installed")} <span className="tabular">{runtimes.length}</span> {t("settingsJava.javaRuntimes2")}
                  </span>
                  <span className="java-installed-majors" title={runtimes.map((r) => r.path).join("\n")}>
                    {majorSummary(runtimes)}
                  </span>
                </button>
                <Button variant="outlined" icon="download" onClick={() => setDrawerOpen(true)}>
                  {t("settingsJava.downloadJava2")}
                </Button>
              </div>

              {expanded && (
                <ul className="java-runtime-list" aria-label={t("settingsJava.installedJavaRuntimes")}>
                  {runtimes.map((runtime) => (
                    <RuntimeRow
                      key={runtime.path}
                      runtime={runtime}
                      managed={isManaged(runtime, managedRoot)}
                      onRemove={() => {
                        void removeJavaRuntime(runtime.home || runtime.path)
                          .then((result) => {
                            if (result.removed) {
                              notify(t("settingsJava.deletedJava", { majorVersion: runtime.majorVersion }));
                              void scan(true, true);
                            } else {
                              notify(result.reason || t("settingsJava.thisJavaWasnTInstalled"), "error");
                            }
                          })
                          .catch((reason) => notify(t("settingsJava.deleteFailed", { value: String(reason) }), "error"));
                      }}
                    />
                  ))}
                </ul>
              )}
            </>
          )}
        </Card>
      </div>

      {drawerOpen && (
        <JavaDownloadDrawer
          onClose={() => setDrawerOpen(false)}
          onInstalled={() => void scan(true, true)}
        />
      )}
    </>
  );
}

/**
 * 「默认 Java」下拉：一步切换全局默认；"自动选择（推荐）" = 恢复按目标版本匹配。
 *
 * 读值是 Core 的 `InstanceDefaults.javaPath`；写入走 `setDefaultJava`（传 null 清空）。
 * 实例自己指定的 Java 优先级更高（实例抽屉里单独设置，本分区不越权修改）。
 */
function DefaultJavaSelect({
  value,
  runtimes,
  disabled,
  onChange,
  onClear,
}: {
  /** "" = 自动选择 */
  value: string;
  runtimes: JavaRuntime[];
  disabled?: boolean;
  onChange: (path: string) => void;
  onClear: () => void;
}) {
  const known = runtimes.some((runtime) => runtime.path === value);
  return (
    <Select
      label=""
      aria-label={t("settingsJava.defaultJava")}
      value={value}
      disabled={disabled}
      onChange={(event) => {
        const next = event.target.value;
        if (next === "") onClear();
        else onChange(next);
      }}
    >
      <option value="">{t("settingsJava.autoSelectRecommended")}</option>
      {/* 默认 Java 指向的运行时被删掉/移走时：如实显示，不静默跳回自动选择 */}
      {value !== "" && !known && <option value={value}>{t("settingsJava.staleJavaNotInThe")}</option>}
      {runtimes.map((runtime) => (
        <option key={runtime.path} value={runtime.path}>
          Java {runtime.majorVersion} · {runtime.vendor} · {runtime.versionString}
        </option>
      ))}
    </Select>
  );
}

// ---------------------------------------------------------------------------
//  已安装列表（折叠后的行）
// ---------------------------------------------------------------------------

function majorSummary(runtimes: JavaRuntime[]): string {
  const majors = [...new Set(runtimes.map((runtime) => runtime.majorVersion))].sort((a, b) => b - a);
  return majors.map((major) => `Java ${major}`).join(" · ");
}

function isManaged(runtime: JavaRuntime, managedRoot: string): boolean {
  if (runtime.source.toLowerCase() === "launcherbundled") return true;
  return managedRoot !== "" && runtime.home.startsWith(managedRoot);
}

function RuntimeRow({
  runtime,
  managed,
  onRemove,
}: {
  runtime: JavaRuntime;
  managed: boolean;
  onRemove: () => void;
}): ReactElement {
  return (
    <li className="java-runtime-row">
      <span className="java-runtime-major">Java {runtime.majorVersion}</span>
      <span className="java-runtime-main">
        <span className="java-runtime-line">
          <span className="java-runtime-vendor">
            {runtime.vendor} · {runtime.versionString}
          </span>
          {runtime.source.toLowerCase() === "launcherbundled" && (
            <span className="chip">{t("settingsJava.installedByLauncher")}</span>
          )}
          {!runtime.is64Bit && <span className="chip chip-warning">{t("settingsJava.32Bit")}</span>}
        </span>
        <span className="java-runtime-path mono selectable" title={runtime.path} dir="rtl">
          {runtime.path}
        </span>
      </span>
      <span className="java-runtime-source">{describeSource(runtime.source)}</span>
      {managed ? (
        <IconButton icon="trash" label={t("settingsJava.deleteJava", { majorVersion: runtime.majorVersion })} size={16} onClick={onRemove} />
      ) : (
        <span className="java-runtime-lock" title={t("settingsJava.javaInstalledByTheSystem")}>
          <Icon name="shield" size={14} />
        </span>
      )}
    </li>
  );
}

// ---------------------------------------------------------------------------
//  下载 Java 抽屉：版本 + 大小 + 安装，一层
// ---------------------------------------------------------------------------

function JavaDownloadDrawer({
  onClose,
  onInstalled,
}: {
  onClose: () => void;
  onInstalled: () => void;
}) {
  const notify = useSnackbar();
  const [candidates, setCandidates] = useState<JavaCandidates | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [installing, setInstalling] = useState<InstallState | null>(null);

  const load = useCallback(
    async (force: boolean) => {
      setLoading(true);
      setError("");
      try {
        const result = await listJavaCandidates(force);
        setCandidates(result);
      } catch (reason) {
        setError(String(reason));
      } finally {
        setLoading(false);
      }
    },
    [],
  );

  useEffect(() => {
    void load(false);
  }, [load]);

  // Esc = 关闭：抽屉是一次查看，不该要求用户找关闭按钮
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [onClose]);

  const startInstall = (candidate: JavaCandidate) => {
    setInstalling({
      major: candidate.majorVersion,
      stage: "resolving",
      progress: 0,
      message: t("settingsJava.preparingInstall"),
      taskId: "",
    });
    void installJavaRuntime(
      candidate.majorVersion,
      (event: JavaInstallEvent) => {
        setInstalling((current) => ({
          major: candidate.majorVersion,
          stage: event.stage,
          progress: event.progress,
          message: event.message,
          taskId: event.taskId || current?.taskId || "",
          bytesReceived: event.bytesReceived,
          bytesTotal: event.bytesTotal,
        }));
        if (event.stage === "completed") {
          notify(t("settingsJava.javaInstalled", { majorVersion: candidate.majorVersion }));
          setInstalling(null);
          void load(false);
          onInstalled();
        } else if (event.stage === "failed") {
          notify(event.errorMessage ?? t("settingsJava.installFailed"), "error");
          setInstalling(null);
        } else if (event.stage === "cancelled") {
          notify(t("settingsJava.downloadCancelled"));
          setInstalling(null);
        }
      },
      {
        downloadUrl: candidate.downloadUrl,
        checksumSha256: candidate.checksumSha256,
        releaseName: candidate.releaseName,
        sizeBytes: candidate.sizeBytes,
      },
    )
      .then((taskId) => setInstalling((current) => (current ? { ...current, taskId } : current)))
      .catch((reason) => {
        notify(t("settingsJava.installFailed2", { value: String(reason) }), "error");
        setInstalling(null);
      });
  };

  const cancel = () => {
    if (installing?.taskId) void cancelTask(installing.taskId, true).catch(() => {});
  };

  return (
    <>
      <div className="drawer-overlay" onClick={onClose} />
      <aside className="drawer java-drawer" aria-label={t("settingsJava.downloadJava")}>
        <header className="drawer-head">
          <span className="java-drawer-mark">
            <Icon name="download" size={20} />
          </span>
          <div className="drawer-title">
            <h2>{t("settingsJava.downloadJava")}</h2>
            <p className="muted">{t("settingsJava.officialEclipseTemurinAdoptium")}</p>
          </div>
          <IconButton icon="close" label={t("settingsJava.close")} onClick={onClose} />
        </header>

        <div className="drawer-body">
          {loading && <LoadingState label={t("settingsJava.loadingTheOfficialVersionList")} rows={3} />}

          {!loading && error !== "" && (
            <ErrorState
              title={t("settingsJava.couldnTGetTheJava")}
              message={t("settingsJava.theOfficialApiReturnedNo")}
              onRetry={() => void load(true)}
            />
          )}

          {!loading &&
            error === "" &&
            candidates &&
            candidates.candidates.map((candidate) => {
              const current = installing?.major === candidate.majorVersion ? installing : null;
              const busy = installing !== null && !current;
              return (
                <div key={candidate.majorVersion} className="java-candidate">
                  <div className="java-candidate-main">
                    <div className="java-candidate-head">
                      <span className="java-candidate-major">Java {candidate.majorVersion}</span>
                      <span className="java-candidate-size mono tabular">
                        {formatBytes(candidate.sizeBytes)}
                      </span>
                    </div>
                    <span className="java-candidate-suits">{candidate.suits}</span>
                    {current && (
                      <div className="java-install-progress">
                        <ProgressBar value={Math.round(current.progress * 100)} />
                        <div className="java-install-status">
                    <span>{stageLabel(current.stage)}</span>
                          {current.bytesTotal ? (
                            <span className="muted tabular">
                              {formatBytes(current.bytesReceived ?? 0)} / {formatBytes(current.bytesTotal)}
                            </span>
                          ) : null}
                        </div>
                      </div>
                    )}
                  </div>
                  {current ? (
                    <Button variant="text" icon="close" onClick={cancel}>
                      {t("settingsJava.cancel")}
                    </Button>
                  ) : candidate.installed ? (
                    <span className="java-candidate-ready">
                      <Icon name="check" size={16} />
                      {t("settingsJava.ready")}
                    </span>
                  ) : (
                    <Button
                      variant="outlined"
                      icon="download"
                      disabled={busy}
                      onClick={() => startInstall(candidate)}
                    >
                      {t("settingsJava.install")}
                    </Button>
                  )}
                </div>
              );
            })}
        </div>

        <footer className="drawer-foot">
          <span className="muted">{t("settingsJava.installsIntoTheLauncherDirectory")}</span>
          <div className="drawer-foot-actions">
            <Button
              variant="text"
              icon="refresh"
              loading={loading}
              onClick={() => void load(true)}
            >
              {t("settingsJava.refreshList")}
            </Button>
          </div>
        </footer>
      </aside>
    </>
  );
}
