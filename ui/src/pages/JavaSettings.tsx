import { useCallback, useEffect, useMemo, useState, type ReactElement } from "react";
import {
  cancelTask,
  describeSource,
  formatBytes,
  getJavaEnv,
  installJavaRuntime,
  listJavaCandidates,
  removeJavaRuntime,
  type JavaCandidate,
  type JavaCandidates,
  type JavaEnv,
  type JavaInstallEvent,
  type JavaRuntime,
} from "../api";
import { Icon, type IconName } from "../icons";
import { useStore } from "../state/store";
import { Button, Card, CardTitle, IconButton, ProgressBar, Skeleton, useSnackbar } from "../ui";

// ---------------------------------------------------------------------------
//  Java 运行时（设置 → Java）
//
//  这一页回答三个问题，顺序就是用户的思考顺序：
//    1. 我机器上有哪些 Java？（扫描结果 + 适配评分）
//    2. 缺不缺？缺就一键装（官方 Adoptium 包，SHA256 校验）
//    3. 装坏了怎么办？—— 删掉重装（只删自己装的那个）
//
//  为什么下载走 Core 而不是前端：下载、SHA256、解压、自检都要落在配置目录里，
//  前端没有文件系统权限；而且这样"装了 Java"能被扫描器立刻发现，不需要重启。
// ---------------------------------------------------------------------------

const STAGE_LABELS: Record<string, string> = {
  resolving: "解析版本",
  downloading: "下载安装包",
  verifying: "校验 SHA256",
  extracting: "解压运行时",
  probing: "验证可用性",
  completed: "安装完成",
  failed: "安装失败",
  cancelled: "已取消",
};

export default function JavaSettings() {
  const notify = useSnackbar();
  const { core } = useStore();
  const [env, setEnv] = useState<JavaEnv | null>(null);
  const [scanning, setScanning] = useState(false);
  const [candidates, setCandidates] = useState<JavaCandidates | null>(null);
  const [loadingCandidates, setLoadingCandidates] = useState(false);
  const [installing, setInstalling] = useState<InstallState | null>(null);
  const [query, setQuery] = useState("");
  const [showLocations, setShowLocations] = useState(false);

  const scan = useCallback(
    async (force: boolean, quiet = false) => {
      setScanning(true);
      try {
        const result = await getJavaEnv("1.20.1", force);
        setEnv(result);
        if (!quiet) {
          notify(
            result.runtimes.length > 0
              ? `扫描完成：${result.runtimes.length} 个运行时（${result.scanDurationMs} ms）`
              : "未发现任何 Java 运行时",
            result.runtimes.length > 0 ? "default" : "error",
          );
        }
        return result;
      } catch (error) {
        notify(`检测失败：${String(error)}`, "error");
        return null;
      } finally {
        setScanning(false);
      }
    },
    [notify],
  );

  const loadCandidates = useCallback(
    async (force: boolean) => {
      setLoadingCandidates(true);
      try {
        const result = await listJavaCandidates(force);
        setCandidates(result);
        if (result.notices.length > 0) notify(result.notices[0], "error");
        return result;
      } catch (error) {
        notify(`读取 Java 下载清单失败：${String(error)}`, "error");
        return null;
      } finally {
        setLoadingCandidates(false);
      }
    },
    [notify],
  );

  useEffect(() => {
    void scan(false, true);
    void loadCandidates(false);
  }, [scan, loadCandidates]);

  const startInstall = (candidate: JavaCandidate) => {
    setInstalling({
      major: candidate.majorVersion,
      stage: "resolving",
      progress: 0,
      message: "正在准备下载…",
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
          bytesPerSecond: event.bytesPerSecond,
        }));
        if (event.stage === "completed") {
          notify(`Java ${candidate.majorVersion} 安装完成：${event.installedVersion ?? ""}`);
          setInstalling(null);
          void scan(true, true);
          void loadCandidates(false);
        } else if (event.stage === "failed") {
          notify(event.errorMessage ?? "安装失败", "error");
          setInstalling(null);
        } else if (event.stage === "cancelled") {
          notify("已取消下载");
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
      .catch((error) => {
        notify(`安装失败：${String(error)}`, "error");
        setInstalling(null);
      });
  };

  const removeRuntime = (runtime: JavaRuntime) => {
    void removeJavaRuntime(runtime.home || runtime.path)
      .then((result) => {
        if (result.removed) {
          notify("已删除该运行时");
          void scan(true, true);
        } else {
          notify(result.reason || "删除被拒绝", "error");
        }
      })
      .catch((error) => notify(`删除失败：${String(error)}`, "error"));
  };

  const filtered = useMemo<JavaRuntime[]>(() => {
    if (!env) return [];
    const keyword = query.trim().toLowerCase();
    if (!keyword) return env.runtimes;
    return env.runtimes.filter(
      (runtime) =>
        runtime.path.toLowerCase().includes(keyword) ||
        runtime.vendor.toLowerCase().includes(keyword) ||
        runtime.versionString.toLowerCase().includes(keyword) ||
        `java${runtime.majorVersion}`.includes(keyword),
    );
  }, [env, query]);

  const recommended = env && env.recommendedIndex >= 0 ? env.runtimes[env.recommendedIndex] : undefined;
  const managedRoot = core?.configRoot ? `${core.configRoot}\\jre` : "";

  return (
    <div className="settings-grid java-settings">
      {/* 概览 */}
      <Card className="span-2">
        <CardTitle icon="coffee">运行时概览</CardTitle>
        <div className="java-stats">
          <JavaStat icon="coffee" label="可用运行时" value={env ? String(env.runtimes.length) : "—"} hint="本机检测到的 Java 总数" />
          <JavaStat icon="zap" label="扫描耗时" value={env ? `${env.scanDurationMs} ms` : "—"} hint="虚拟线程并行探测" />
          <JavaStat
            icon="star"
            label="推荐版本"
            value={recommended ? `Java ${recommended.majorVersion}` : "—"}
            hint="按与 Minecraft 1.20.1 的匹配度"
          />
        </div>
        {env && env.warnings.length > 0 && (
          <div className="banner banner-warning">
            <Icon name="warning" size={16} />
            <div>
              {env.warnings.map((warning) => (
                <div key={warning}>{warning}</div>
              ))}
            </div>
          </div>
        )}
        <div className="card-foot">
          <span className="muted">
            覆盖 JAVA_HOME、PATH、Windows 注册表、各发行商目录与其它启动器自带运行时。
          </span>
          <Button variant="outlined" icon="refresh" loading={scanning} onClick={() => void scan(true)}>
            重新扫描
          </Button>
        </div>
      </Card>

      {/* 下载 */}
      <Card className="span-2">
        <CardTitle icon="download">下载 Java</CardTitle>
        <p className="muted">
          官方 Eclipse Temurin（Adoptium）JDK 包：地址与 SHA256 都来自官方 API，安装到本启动器
          配置目录的 <code>jre/</code> 下，装完立刻可用。受限网络请在「下载 → 出站代理」配置代理。
        </p>

        {loadingCandidates && (
          <div className="skeleton-list">
            {[0, 1, 2].map((index) => (
              <Skeleton key={index} height={52} />
            ))}
          </div>
        )}

        {!loadingCandidates && candidates && candidates.candidates.length === 0 && (
          <div className="java-empty">
            <Icon name="warning" size={16} />
            <span>
              暂时取不到官方清单{candidates.notices.length > 0 ? `：${candidates.notices[0]}` : ""}
            </span>
            <Button variant="text" icon="refresh" onClick={() => void loadCandidates(true)}>
              重试
            </Button>
          </div>
        )}

        {!loadingCandidates && candidates && candidates.candidates.length > 0 && (
          <>
            <div className="java-candidates">
              {candidates.candidates.map((candidate) => (
                <JavaCandidateRow
                  key={candidate.majorVersion}
                  candidate={candidate}
                  installing={installing?.major === candidate.majorVersion ? installing : null}
                  busy={installing !== null}
                  onInstall={() => startInstall(candidate)}
                  onRemove={() => {
                    void removeJavaRuntime(candidate.installedPath)
                      .then((result) => {
                        if (result.removed) {
                          notify(`已删除 Java ${candidate.majorVersion}`);
                          void scan(true, true);
                          void loadCandidates(false);
                        } else {
                          notify(result.reason || "删除被拒绝", "error");
                        }
                      })
                      .catch((error) => notify(`删除失败：${String(error)}`, "error"));
                  }}
                  onCancel={() => {
                    if (installing?.taskId) {
                      void cancelTask(installing.taskId, true).catch(() => {});
                    }
                  }}
                />
              ))}
            </div>
            <div className="card-foot">
              <span className="muted">
                {candidates.fromCache ? "清单来自缓存" : `清单已更新 · ${candidates.elapsedMs} ms`}
                {candidates.notices.length > 0 ? ` · ${candidates.notices.join("；")}` : ""}
              </span>
              <Button
                variant="text"
                icon="refresh"
                loading={loadingCandidates}
                onClick={() => void loadCandidates(true)}
              >
                刷新清单
              </Button>
            </div>
          </>
        )}
      </Card>

      {/* 已安装 */}
      <Card className="span-2">
        <CardTitle icon="folder">已安装的运行时</CardTitle>
        <div className="java-toolbar">
          <label className="ui-input-shell java-search">
            <Icon name="search" size={15} />
            <input
              className="ui-input"
              placeholder="筛选路径 / 厂商 / 版本"
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              aria-label="筛选 Java 运行时"
            />
          </label>
          <span className="muted">
            {env ? `${filtered.length} / ${env.runtimes.length} 项` : "扫描中…"}
          </span>
        </div>

        <div className="java-runtimes">
          {scanning && !env && <Skeleton height={64} />}
          {env && filtered.length === 0 && (
            <div className="java-empty">
              <Icon name="coffee" size={16} />
              <span>{query ? "没有匹配的运行时" : "未检测到 Java，用上面的「下载 Java」装一个"}</span>
            </div>
          )}
          {filtered.map((runtime) => (
            <RuntimeRow
              key={runtime.path}
              runtime={runtime}
              recommended={
                Boolean(env) && env ? env.runtimes.indexOf(runtime) === env.recommendedIndex : false
              }
              managed={Boolean(managedRoot) && runtime.home.startsWith(managedRoot)}
              onRemove={() => removeRuntime(runtime)}
            />
          ))}
        </div>

        {env && env.scannedLocations.length > 0 && (
          <div className="java-locations">
            <button
              type="button"
              className="chip chip-action"
              onClick={() => setShowLocations((value) => !value)}
            >
              {showLocations ? "收起搜索位置" : `已搜索位置（${env.scannedLocations.length}）`}
            </button>
            {showLocations && (
              <div className="chip-wrap">
                {env.scannedLocations.map((location) => (
                  <span key={location} className="chip">
                    {location}
                  </span>
                ))}
              </div>
            )}
          </div>
        )}
      </Card>
    </div>
  );
}

// ---------------------------------------------------------------------------

interface InstallState {
  major: number;
  stage: string;
  progress: number;
  message: string;
  taskId: string;
  bytesReceived?: number;
  bytesTotal?: number;
  bytesPerSecond?: number;
}

function JavaStat({ icon, label, value, hint }: { icon: IconName; label: string; value: string; hint: string }) {
  return (
    <div className="java-stat">
      <span className="java-stat-icon">
        <Icon name={icon} size={17} />
      </span>
      <span className="java-stat-text">
        <span className="java-stat-label">{label}</span>
        <span className="java-stat-value tabular">{value}</span>
        <span className="java-stat-hint">{hint}</span>
      </span>
    </div>
  );
}

function JavaCandidateRow({
  candidate,
  installing,
  busy,
  onInstall,
  onRemove,
  onCancel,
}: {
  candidate: JavaCandidate;
  installing: InstallState | null;
  busy: boolean;
  onInstall: () => void;
  onRemove: () => void;
  onCancel: () => void;
}) {
  return (
    <div className={`java-candidate${installing ? " installing" : ""}`}>
      <span className="java-candidate-major">Java {candidate.majorVersion}</span>
      <div className="java-candidate-main">
        <div className="java-candidate-title">
          <span className="mono">{candidate.releaseName}</span>
          <span className="chip">{candidate.os}/{candidate.arch}</span>
          <span className="chip">{formatBytes(candidate.sizeBytes)}</span>
          {candidate.installed && (
            <span className="chip chip-success">
              已安装{candidate.installedVersion ? ` ${candidate.installedVersion}` : ""}
            </span>
          )}
        </div>
        <div className="java-candidate-hint">{candidate.suits}</div>
        {installing && (
          <div className="java-install-progress">
            <ProgressBar value={Math.round(installing.progress * 100)} />
            <div className="java-install-status">
              <span>{STAGE_LABELS[installing.stage] ?? installing.stage}</span>
              <span className="muted">{installing.message}</span>
              {installing.bytesTotal ? (
                <span className="muted tabular">
                  {formatBytes(installing.bytesReceived ?? 0)} / {formatBytes(installing.bytesTotal)}
                </span>
              ) : null}
            </div>
          </div>
        )}
      </div>
      <div className="java-candidate-actions">
        {installing ? (
          <Button variant="text" icon="close" onClick={onCancel}>
            取消
          </Button>
        ) : candidate.installed && candidate.managed ? (
          <>
            <span className="chip chip-success">已就绪</span>
            <Button variant="text" icon="trash" onClick={onRemove}>
              删除
            </Button>
          </>
        ) : candidate.installed ? (
          <span className="chip" title={candidate.installedPath}>
            系统中已存在
          </span>
        ) : (
          <Button variant="outlined" icon="download" disabled={busy} onClick={onInstall}>
            安装
          </Button>
        )}
      </div>
    </div>
  );
}

function toneOfScore(score: number): "good" | "fair" | "poor" {
  return score >= 80 ? "good" : score >= 50 ? "fair" : "poor";
}

function RuntimeRow({
  runtime,
  recommended,
  managed,
  onRemove,
}: {
  runtime: JavaRuntime;
  recommended: boolean;
  managed: boolean;
  onRemove: () => void;
}): ReactElement {
  const tone = toneOfScore(runtime.suitabilityScore);
  return (
    <div className={`java-runtime${recommended ? " recommended" : ""}`}>
      <div className="java-runtime-score tone-${tone}">
        <span className="tabular">{runtime.suitabilityScore}</span>
        <span className="java-runtime-score-label">适配</span>
      </div>
      <div className="java-runtime-main">
        <div className="java-runtime-title">
          <span className="java-runtime-vendor">{runtime.vendor}</span>
          <span className="tabular muted">{runtime.versionString}</span>
          <span className={`chip chip-${tone === "good" ? "success" : tone === "fair" ? "warning" : "error"}`}>
            Java {runtime.majorVersion}
          </span>
          {recommended && (
            <span className="chip chip-primary">
              <Icon name="star" size={10} filled /> 推荐
            </span>
          )}
          {managed && <span className="chip">启动器安装</span>}
          {!runtime.is64Bit && <span className="chip chip-error">32 位</span>}
        </div>
        <div className="java-runtime-path selectable mono" title={runtime.path} dir="rtl">
          {runtime.path}
        </div>
        <div className="chip-wrap">
          <span className="chip">{describeSource(runtime.source)}</span>
          <span className="chip">{runtime.arch}</span>
          {runtime.probeDurationMs > 0 && (
            <span className="chip">探测 {runtime.probeDurationMs} ms</span>
          )}
          {runtime.features.map((feature) => (
            <span key={feature} className="chip chip-warning">
              {feature}
            </span>
          ))}
        </div>
      </div>
      {managed && (
        <IconButton icon="trash" label="删除该运行时" size={16} onClick={onRemove} />
      )}
    </div>
  );
}
