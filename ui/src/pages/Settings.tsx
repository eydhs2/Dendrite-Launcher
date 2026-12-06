import { useEffect, useState } from "react";
import {
  BUILTIN_BACKGROUNDS,
  FONT_OPTIONS,
  SEED_PRESETS,
  resolveFileUrl,
  useTheme,
  type Appearance,
  type BackgroundType,
  type ColorSource,
  type Density,
  type Scheme,
} from "../theme";
import {
  addGameDirectory,
  detectExternalLaunchers,
  getInstanceDefaults,
  getLauncherSettings,
  listGameDirectories,
  openExternalUrl,
  pickFile,
  pickFolder,
  removeGameDirectory,
  setActiveGameDirectory,
  updateInstanceDefaults,
  updateLauncherSettings,
  type ExternalLauncher,
  type GameDirectoryList,
  type InstanceDefaults,
  type LauncherSettings,
} from "../api";
import { Icon, type IconName } from "../icons";
import type { SettingsTabId } from "../nav";
import { useExitReportPrefs } from "../prefs";
import { useStore } from "../state/store";
import { PageShell, SectionHeader } from "../design";
import JavaSettings from "./JavaSettings";
import {
  Button,
  Card,
  CardTitle,
  Segmented,
  Select,
  SettingRow,
  Slider,
  Switch,
  TextField,
  useDialog,
  useSnackbar,
} from "../ui";

type SettingsTab = SettingsTabId;

interface TabDef {
  id: SettingsTab;
  label: string;
  icon: IconName;
  hint: string;
}

/**
 * 设置导航按「作用对象」分三组，而不是把标签平铺：
 * 外观改的是**看起来什么样**，应用改的是**跑起来怎么样**，
 * 运行时（Java）改的是**用什么跑游戏**。
 *
 * 「Java 管理」原本是侧栏里的一级页面，现已并入这里（见 pages/JavaSettings.tsx）。
 * 说明性内容（版本 / 许可 / 素材来源）不在设置里，收敛在侧栏底部的「关于」页。
 */
const NAV_GROUPS: { title: string; tabs: TabDef[] }[] = [
  {
    title: "外观",
    tabs: [
      { id: "personalization", label: "个性化", icon: "palette", hint: "主题色 / 背景 / 排版" },
    ],
  },
  {
    title: "应用",
    tabs: [
      { id: "general", label: "通用", icon: "settings", hint: "核心状态、目录与提醒" },
      { id: "download", label: "下载", icon: "download", hint: "镜像、代理与内容源" },
      { id: "accounts", label: "账户", icon: "key", hint: "微软登录应用 ID" },
    ],
  },
  {
    title: "运行时",
    tabs: [{ id: "java", label: "Java", icon: "coffee", hint: "扫描 / 安装 / 适配评分" }],
  },
];

/**
 * 启动器设置。
 *
 * 布局：PageShell 提供 h1 / 副标题；内容区是「左侧分组导航 + 右侧设置卡」两列。
 * 设置卡之间用卡片分组，卡内一律"左说明 / 右控件"的行式排布，行间 1px 分隔线
 * （.setting-row 自带），不把每一行做成一张卡。
 */
export default function Settings({
  tab,
  onTabChange,
}: {
  tab: SettingsTab;
  onTabChange: (tab: SettingsTab) => void;
}) {
  const active = NAV_GROUPS.flatMap((group) => group.tabs).find((item) => item.id === tab);

  return (
    <PageShell
      className="settings-page"
      title="启动器设置"
      subtitle={
        active
          ? `${active.label} · ${active.hint}；所有改动即时生效并保存在本机。`
          : "所有改动即时生效并保存在本机；版本、许可与数据边界在「关于」页。"
      }
    >
      <div className="settings-layout">
        <nav className="settings-nav" aria-label="设置分组">
          {NAV_GROUPS.map((group) => (
            <div key={group.title} className="settings-nav-group">
              <div className="settings-nav-title">{group.title}</div>
              {group.tabs.map((item) => (
                <button
                  key={item.id}
                  type="button"
                  className={`settings-nav-item${item.id === tab ? " active" : ""}`}
                  aria-current={item.id === tab ? "page" : undefined}
                  title={item.hint}
                  onClick={() => onTabChange(item.id)}
                >
                  <Icon name={item.icon} size={16} />
                  <span>{item.label}</span>
                </button>
              ))}
            </div>
          ))}
        </nav>

        <div className="settings-content">
          {tab === "personalization" && <Personalization />}
          {tab === "general" && (
            <>
              <General />
              <InstanceDefaultsSettings />
            </>
          )}
          {tab === "download" && (
            <>
              <DownloadSettings />
              <NetworkSettings />
            </>
          )}
          {tab === "java" && <JavaSettings />}
          {tab === "accounts" && <AccountSettings />}
        </div>
      </div>
    </PageShell>
  );
}

// ---------------------------------------------------------------------------
//  个性化
// ---------------------------------------------------------------------------

function Personalization() {
  const { appearance, update, reset, systemAccent } = useTheme();
  const dialog = useDialog();

  const confirmReset = () => {
    void dialog
      .confirm({
        title: "恢复默认外观？",
        message:
          "主题色、背景、字体、圆角、信息密度与动效都会回到出厂值；不影响实例与账户，但当前外观设置无法撤销。",
        confirmLabel: "恢复默认外观",
        danger: true,
      })
      .then((yes) => {
        if (yes) reset();
      });
  };

  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="palette">主题色</CardTitle>
        <p className="settings-help">
          主题色<strong>只影响强调色</strong>（主按钮、焦点环、选中条与进度条）。石墨中性色、
          文字色与语义色是锁定的，保证对比度与「强调色面积 ≤ 3%」不会被配色带偏。
        </p>
        <SettingRow label="取色方式" description="预设一组常用色，或直接用取色器指定任意颜色">
          <Segmented<ColorSource>
            value={appearance.colorSource}
            onChange={(colorSource) => update({ colorSource })}
            options={[
              { value: "preset", label: "预设" },
              { value: "custom", label: "自定义" },
              { value: "system", label: "跟随系统", disabled: !systemAccent },
            ]}
          />
        </SettingRow>

        {appearance.colorSource === "preset" && (
          <div className="seed-grid">
            {SEED_PRESETS.map((preset) => (
              <button
                key={preset.id}
                type="button"
                className={`seed-swatch${appearance.seed === preset.seed ? " selected" : ""}`}
                style={{ ["--swatch" as string]: preset.seed }}
                title={preset.label}
                aria-pressed={appearance.seed === preset.seed}
                onClick={() => update({ seed: preset.seed, colorSource: "preset" })}
              >
                <span className="seed-dot" />
                <span className="seed-name">{preset.label}</span>
              </button>
            ))}
          </div>
        )}

        {appearance.colorSource === "custom" && (
          <div className="custom-color-row">
            <input
              type="color"
              className="color-well"
              value={appearance.seed}
              onChange={(event) => update({ seed: event.target.value })}
              aria-label="自定义主题色"
            />
            <TextField
              label="HEX 颜色值"
              value={appearance.seed}
              onChange={(event) => {
                const value = event.target.value.trim();
                if (/^#[0-9a-fA-F]{6}$/.test(value)) update({ seed: value });
              }}
            />
            <span
              className="seed-preview"
              style={{ background: appearance.seed }}
              title={appearance.seed}
              aria-hidden="true"
            />
          </div>
        )}

        {appearance.colorSource === "system" && (
          <p className="settings-help">
            正在使用系统强调色
            {systemAccent && <code className="mono selectable"> {systemAccent}</code>}
            （仅 Windows 支持；其它平台自动回退默认色）
          </p>
        )}
      </Card>

      <Card>
        <CardTitle icon="sun">明暗模式</CardTitle>
        <SettingRow label="界面配色" description="跟随系统会随系统外观实时切换">
          <Segmented<Scheme>
            value={appearance.scheme}
            onChange={(scheme) => update({ scheme })}
            options={[
              { value: "light", label: "浅色", icon: "sun" },
              { value: "dark", label: "深色", icon: "moon" },
              { value: "system", label: "跟随", icon: "system" },
            ]}
          />
        </SettingRow>
      </Card>

      <Card>
        <CardTitle icon="sliders">信息密度与动效</CardTitle>
        <SettingRow label="列表与卡片间距" description="紧凑模式一屏能多看几行">
          <Segmented<Density>
            value={appearance.density}
            onChange={(density) => update({ density })}
            options={[
              { value: "comfortable", label: "宽松" },
              { value: "compact", label: "紧凑" },
            ]}
          />
        </SettingRow>
        <Switch
          label="启用动效"
          description="页面切换与元素过渡（关闭后界面零动画）"
          checked={appearance.motion}
          onChange={(motion) => update({ motion })}
        />
      </Card>

      <Card className="span-2">
        <CardTitle icon="image">背景壁纸</CardTitle>
        <SettingRow label="背景来源" description="壁纸垫在内容层下方；面板为纯色，只在内容区空隙可见">
          <Segmented<BackgroundType>
            value={appearance.backgroundType}
            onChange={(backgroundType) => update({ backgroundType })}
            options={[
              { value: "none", label: "无" },
              { value: "builtin", label: "内置" },
              { value: "custom", label: "本地图片" },
              { value: "network", label: "网络图片" },
            ]}
          />
        </SettingRow>

        {appearance.backgroundType === "builtin" && (
          <div className="bg-grid">
            {BUILTIN_BACKGROUNDS.map((preset) => (
              <button
                key={preset.id}
                type="button"
                className={`bg-swatch${appearance.builtinBackground === preset.id ? " selected" : ""}`}
                style={{ background: preset.css }}
                aria-pressed={appearance.builtinBackground === preset.id}
                onClick={() => update({ builtinBackground: preset.id })}
              >
                <span className="bg-swatch-label">{preset.label}</span>
                {appearance.builtinBackground === preset.id && (
                  <span className="bg-check">
                    <Icon name="check" size={14} />
                  </span>
                )}
              </button>
            ))}
          </div>
        )}

        {appearance.backgroundType === "custom" && (
          <div className="bg-custom-row">
            <TextField
              label="图片路径"
              value={appearance.customBackgroundPath}
              placeholder="点击右侧按钮选择图片…"
              readOnly
              className="grow"
            />
            <Button
              variant="outlined"
              icon="folder"
              className="bg-pick"
              onClick={async () => {
                const path = await pickFile("选择背景图片", ["jpg", "jpeg", "png", "webp", "bmp", "gif"]);
                if (path) update({ customBackgroundPath: path });
              }}
            >
              选择图片
            </Button>
            {appearance.customBackgroundPath && resolveFileUrl(appearance.customBackgroundPath) && (
              <div
                className="bg-preview"
                style={{ backgroundImage: `url("${resolveFileUrl(appearance.customBackgroundPath)}")` }}
              />
            )}
          </div>
        )}

        {appearance.backgroundType === "network" && (
          <div className="bg-custom-row">
            <TextField
              label="图片 URL"
              placeholder="https://…"
              value={appearance.networkBackgroundUrl}
              onChange={(event) => update({ networkBackgroundUrl: event.target.value })}
              icon="link"
              className="grow"
            />
            {/^https?:\/\//.test(appearance.networkBackgroundUrl.trim()) && (
              <div
                className="bg-preview"
                style={{ backgroundImage: `url("${appearance.networkBackgroundUrl.trim()}")` }}
              />
            )}
          </div>
        )}

        {appearance.backgroundType !== "none" && appearance.backgroundType !== "builtin" && (
          <div className="bg-tune">
            <Slider
              label="背景遮暗"
              min={0}
              max={0.85}
              step={0.05}
              value={appearance.backgroundDim}
              onChange={(backgroundDim) => update({ backgroundDim })}
              format={(value) => `${Math.round(value * 100)}%`}
            />
            <Slider
              label="背景模糊"
              min={0}
              max={24}
              step={1}
              value={appearance.backgroundBlur}
              onChange={(backgroundBlur) => update({ backgroundBlur })}
              format={(value) => `${value} px`}
            />
          </div>
        )}
      </Card>

      <Card>
        <CardTitle icon="pen">字体</CardTitle>
        <Select
          label="界面字体"
          value={appearance.fontFamily}
          onChange={(event) => update({ fontFamily: event.target.value })}
        >
          {FONT_OPTIONS.map((option) => (
            <option key={option.id} value={option.value}>
              {option.label}
            </option>
          ))}
        </Select>
        <Slider
          label="字号缩放"
          min={0.85}
          max={1.25}
          step={0.05}
          value={appearance.fontScale}
          onChange={(fontScale) => update({ fontScale })}
          format={(value) => `${Math.round(value * 100)}%`}
        />
      </Card>

      <Card>
        <CardTitle icon="grid">形状与导航</CardTitle>
        <Slider
          label="圆角缩放"
          min={0}
          max={1.6}
          step={0.1}
          value={appearance.shapeScale}
          onChange={(shapeScale) => update({ shapeScale })}
          format={(value) => `${Math.round(value * 100)}%`}
        />
        <SettingRow label="侧栏样式" description="紧凑模式只留图标，给内容让出宽度">
          <Segmented<Appearance["navStyle"]>
            value={appearance.navStyle}
            onChange={(navStyle) => update({ navStyle })}
            options={[
              { value: "labeled", label: "带文字" },
              { value: "compact", label: "纯图标" },
            ]}
          />
        </SettingRow>
      </Card>

      {/* 危险操作单独分区：不混进普通设置行 */}
      <div className="span-2 settings-danger">
        <SectionHeader
          title="危险操作"
          subtitle="以下操作会覆盖当前配置，无法撤销；实例与账户不受影响。"
        />
        <Card>
          <SettingRow
            label="重置全部外观项"
            description="主题色、背景、字体、圆角、密度与动效一起回到出厂值。"
          >
            <Button variant="outlined" icon="refresh" onClick={confirmReset}>
              恢复默认外观
            </Button>
          </SettingRow>
        </Card>
      </div>
    </div>
  );
}

// ---------------------------------------------------------------------------
//  通用 / 下载
// ---------------------------------------------------------------------------

/**
 * 新实例默认值。
 *
 * 默认值只在**创建实例那一刻**抄进实例里，之后改设置不会回头改已有实例——
 * 这条要说清楚，否则用户会以为"调大默认内存"能救已经 OOM 的存档。
 */
function InstanceDefaultsSettings() {
  const notify = useSnackbar();
  const [defaults, setDefaults] = useState<InstanceDefaults | null>(null);
  const [memory, setMemory] = useState(2048);
  const [isolation, setIsolation] = useState<"isolated" | "shared">("isolated");
  const [width, setWidth] = useState("854");
  const [height, setHeight] = useState("480");
  const [jvmArgs, setJvmArgs] = useState("");
  const [gameArgs, setGameArgs] = useState("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    let alive = true;
    void getInstanceDefaults()
      .then((value) => {
        if (!alive) return;
        setDefaults(value);
        setMemory(value.maxMemoryMb);
        setIsolation(value.isolation === "shared" ? "shared" : "isolated");
        setWidth(String(value.windowWidth));
        setHeight(String(value.windowHeight));
        setJvmArgs(value.extraJvmArgs.join("\n"));
        setGameArgs(value.extraGameArgs.join("\n"));
      })
      .catch((reason) => {
        if (alive) setError(String(reason));
      });
    return () => {
      alive = false;
    };
  }, []);

  const save = async () => {
    setSaving(true);
    setError("");
    try {
      const effective = await updateInstanceDefaults({
        maxMemoryMb: memory,
        isolation,
        windowWidth: Number(width) || 0,
        windowHeight: Number(height) || 0,
        extraJvmArgs: splitLines(jvmArgs),
        extraGameArgs: splitLines(gameArgs),
      });
      setDefaults(effective);
      // 用「生效值」回填：Core 可能把 99999 收敛成 65536，界面必须跟着走
      setMemory(effective.maxMemoryMb);
      setIsolation(effective.isolation === "shared" ? "shared" : "isolated");
      setWidth(String(effective.windowWidth));
      setHeight(String(effective.windowHeight));
      setJvmArgs(effective.extraJvmArgs.join("\n"));
      setGameArgs(effective.extraGameArgs.join("\n"));
      notify("新实例默认值已保存");
    } catch (reason) {
      setError(String(reason));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="grid">新实例默认值</CardTitle>
        <p className="settings-help">
          只在<strong>创建实例那一刻</strong>抄进实例；之后改这里不会影响已有实例——
          改已有实例请到实例详情。
        </p>
        <Slider
          label="默认内存 (MB)"
          min={512}
          max={32768}
          step={256}
          value={memory}
          onChange={setMemory}
          format={(value) => `${value} MB`}
        />
        <SettingRow label="隔离策略" description="独立目录让多实例互不干扰；共享则共用游戏根目录">
          <Segmented<"isolated" | "shared">
            value={isolation}
            onChange={setIsolation}
            options={[
              { value: "isolated", label: "独立" },
              { value: "shared", label: "共享" },
            ]}
          />
        </SettingRow>
        <div className="field-pair">
          <TextField
            label="默认窗口宽"
            value={width}
            onChange={(event) => setWidth(event.target.value)}
            placeholder="854"
          />
          <TextField
            label="默认窗口高"
            value={height}
            onChange={(event) => setHeight(event.target.value)}
            placeholder="480"
          />
        </div>
        <TextField
          label="默认额外 JVM 参数（每行一条）"
          value={jvmArgs}
          onChange={(event) => setJvmArgs(event.target.value)}
          multiline
          placeholder="-XX:+UseG1GC"
        />
        <TextField
          label="默认额外游戏参数（每行一条）"
          value={gameArgs}
          onChange={(event) => setGameArgs(event.target.value)}
          multiline
        />
        {error && (
          <p className="setting-error">
            <Icon name="error" size={16} />
            {error}
          </p>
        )}
        <div className="settings-actions">
          <Button variant="outlined" icon="check" loading={saving} onClick={() => void save()}>
            保存默认值
          </Button>
          {defaults && (
            <span className="settings-help settings-help-inline">
              当前生效：<span className="mono tabular">{defaults.maxMemoryMb} MB</span> ·{" "}
              {defaults.isolation === "shared" ? "共享" : "独立"} ·{" "}
              <span className="mono tabular">
                {defaults.windowWidth}×{defaults.windowHeight}
              </span>
            </span>
          )}
        </div>
      </Card>
    </div>
  );
}

/** 每行一条；忽略空行与首尾空白。 */
function splitLines(text: string): string[] {
  return text
    .split("\n")
    .map((line) => line.trim())
    .filter((line) => line.length > 0);
}

/**
 * 多游戏目录管理（对标 HMCL 的 GameDirectoryManager）。
 *
 * 一个启动器可以认识多个 `.minecraft`：官方的、整合包专用的、移动硬盘上的。
 * 同一时刻只有**一个生效**——切换要重启 Core 才真的换掉（GameDirectory 在启动时注入给所有服务），
 * 所以切换动作由外壳串成「改配置 → 重启 → 取新清单」，用户只点一次。
 */
function GameDirectoriesCard() {
  const notify = useSnackbar();
  const { reloadInstances } = useStore();
  const [list, setList] = useState<GameDirectoryList | null>(null);
  const [busyPath, setBusyPath] = useState("");
  const [error, setError] = useState("");

  const load = () => {
    void listGameDirectories()
      .then(setList)
      .catch((reason) => setError(String(reason)));
  };

  useEffect(() => {
    load();
  }, []);

  const add = async () => {
    const path = await pickFolder("选择游戏目录（.minecraft）");
    if (!path) return;
    setError("");
    setBusyPath(path);
    try {
      setList(await addGameDirectory(path));
      notify("已加入游戏目录清单");
    } catch (reason) {
      setError(String(reason));
    } finally {
      setBusyPath("");
    }
  };

  const remove = async (path: string) => {
    setError("");
    setBusyPath(path);
    try {
      setList(await removeGameDirectory(path));
      notify("已从清单移除");
    } catch (reason) {
      setError(String(reason));
    } finally {
      setBusyPath("");
    }
  };

  const activate = async (path: string) => {
    setError("");
    setBusyPath(path);
    try {
      setList(await setActiveGameDirectory(path));
      notify("已切换游戏目录，Core 已重启");
      // 实例列表按新目录重新对齐（旧实例可能显示「版本缺失」）
      void reloadInstances();
    } catch (reason) {
      setError(String(reason));
    } finally {
      setBusyPath("");
    }
  };

  return (
    <>
      <p className="settings-help">
        同时只有一个目录生效；切换会<strong>重启 Core</strong>（游戏在跑时不允许切换）。
        只想复用某个现成的 <code className="mono">.minecraft</code> 时，直接把它加进来切过去即可。
      </p>
      {list === null ? (
        <p className="muted">读取中…</p>
      ) : (
        <ul className="dir-list">
          {list.directories.map((dir) => (
            <li key={dir.path} className={`dir-item${dir.isActive ? " active" : ""}`}>
              <div className="dir-main">
                <code className="dir-path selectable">{dir.path}</code>
                <div className="dir-chips">
                  {dir.isActive && <span className="chip chip-primary">生效</span>}
                  {dir.isPlatformDefault && <span className="chip">平台默认</span>}
                  <span className="chip tabular">{dir.versionCount} 个版本</span>
                  {!dir.exists && <span className="chip chip-warning">目录不存在</span>}
                </div>
              </div>
              <div className="dir-actions">
                {!dir.isActive && (
                  <Button
                    variant="text"
                    icon="check"
                    loading={busyPath === dir.path}
                    disabled={!dir.exists}
                    onClick={() => void activate(dir.path)}
                  >
                    切换
                  </Button>
                )}
                {!dir.isActive && (
                  <Button
                    variant="text"
                    icon="trash"
                    loading={busyPath === dir.path}
                    onClick={() => void remove(dir.path)}
                  >
                    移除
                  </Button>
                )}
              </div>
            </li>
          ))}
        </ul>
      )}
      {error && (
        <p className="setting-error">
          <Icon name="error" size={16} />
          {error}
        </p>
      )}
      <div className="settings-actions">
        <Button variant="outlined" icon="plus" loading={busyPath !== ""} onClick={() => void add()}>
          添加目录…
        </Button>
      </div>
      <ExternalLauncherImport
        onImported={(next) => {
          setList(next);
          notify("已加入游戏目录清单");
          void reloadInstances();
        }}
      />
    </>
  );
}

/**
 * 从其它启动器导入游戏目录。
 *
 * **只读取目录结构**：HMCL 的 `instances/<名>/.minecraft`、Prism 的 `instances/<名>/minecraft`、
 * 官方启动器的 `.minecraft`。不解析它们的配置文件、更不碰它们的账号令牌——
 * 那些格式随版本变，猜错比不做更糟。导入动作就是「把这些目录加进我们自己的清单」。
 */
function ExternalLauncherImport({
  onImported,
}: {
  onImported: (list: GameDirectoryList) => void;
}) {
  const [launchers, setLaunchers] = useState<ExternalLauncher[] | null>(null);
  const [busy, setBusy] = useState("");
  const [error, setError] = useState("");

  useEffect(() => {
    let alive = true;
    void detectExternalLaunchers()
      .then((value) => {
        if (alive) setLaunchers(value);
      })
      .catch((reason) => {
        if (alive) setError(String(reason));
      });
    return () => {
      alive = false;
    };
  }, []);

  const importDirectory = async (path: string) => {
    setError("");
    setBusy(path);
    try {
      onImported(await addGameDirectory(path));
    } catch (reason) {
      setError(String(reason));
    } finally {
      setBusy("");
    }
  };

  const label = (kind: string) =>
    kind === "hmcl" ? "HMCL" : kind === "prism" ? "Prism / MultiMC" : "官方启动器";

  const visible = (launchers ?? []).filter((launcher) => launcher.exists);

  return (
    <div className="import-block">
      <div className="import-title">从其它启动器导入</div>
      <p className="settings-help">
        只扫描它们的目录结构，用来把现成的 <code className="mono">.minecraft</code> 加进上面的清单；
        <strong>不会读取或导入它们的账号与令牌</strong>。
      </p>
      {launchers === null ? (
        <p className="muted">扫描中…</p>
      ) : visible.length === 0 ? (
        <p className="muted">这台机器上没找到其它启动器的数据目录。</p>
      ) : (
        <ul className="dir-list">
          {visible.map((launcher) => (
            <li key={launcher.root} className="dir-item">
              <div className="dir-main">
                <span className="dir-title">
                  {label(launcher.kind)}
                  <span className="chip tabular">{launcher.instanceCount} 个实例</span>
                </span>
                <code className="dir-path selectable">{launcher.root}</code>
                <div className="dir-chips">
                  {launcher.gameDirectories.length === 0 ? (
                    <span className="chip chip-warning">没找到可用游戏目录</span>
                  ) : (
                    launcher.gameDirectories.map((dir) => (
                      <button
                        key={dir}
                        type="button"
                        className="chip chip-action"
                        disabled={busy !== ""}
                        onClick={() => void importDirectory(dir)}
                      >
                        加入清单：{dir}
                      </button>
                    ))
                  )}
                </div>
              </div>
            </li>
          ))}
        </ul>
      )}
      {error && (
        <p className="setting-error">
          <Icon name="error" size={16} />
          {error}
        </p>
      )}
    </div>
  );
}

function General() {
  const { core, coreError } = useStore();

  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="power">核心进程</CardTitle>
        {core ? (
          <>
            <SettingRow label="运行状态" description={`Core ${core.coreVersion} · 协议 ${core.protocol}`}>
              <span className="badge badge-success">
                已连接 · PID {core.pid} · :{core.port}
              </span>
            </SettingRow>
            <SettingRow label="数据锁" description="同一配置目录同时只允许一个 Core 运行">
              <span className="badge">{core.dataLockAcquired ? "已持有" : "未持有"}</span>
            </SettingRow>
            <SettingRow label="能力" description="Core 自报的功能标签，可用来判断某项功能是否可用">
              <div className="chip-wrap chip-wrap-right">
                {core.capabilities.map((capability) => (
                  <span key={capability} className="chip">
                    {capability}
                  </span>
                ))}
              </div>
            </SettingRow>
          </>
        ) : (
          <p className="settings-help">
            {coreError ? `Core 未连接：${coreError}。可在标题栏点击状态胶囊重试。` : "正在连接 Core…"}
          </p>
        )}
      </Card>

      <Card className="span-2">
        <CardTitle icon="folder">游戏目录</CardTitle>
        <GameDirectoriesCard />
      </Card>

      <Card>
        <CardTitle icon="server">配置目录</CardTitle>
        <div className="kv-table">
          <Kv label="位置" value={core?.configRoot ?? "—"} mono />
          <Kv label="便携模式" value="在程序目录放 portable.txt 即启用" />
        </div>
        <p className="settings-help">账号、实例、日志与数据锁都在这里，与游戏文件完全分离。</p>
      </Card>

      <ExitReportCard />
    </div>
  );
}

/**
 * 「游戏意外退出」提醒开关。
 *
 * 关掉之后不再自动弹排查面板，但主页的崩溃横幅与崩溃诊断页照旧
 * （关的是"打扰"，不是"能力"）。
 */
function ExitReportCard() {
  const [prefs, update] = useExitReportPrefs();

  return (
    <Card>
      <CardTitle icon="warning">游戏意外退出</CardTitle>
      <Switch
        checked={prefs.autoOpen}
        onChange={(autoOpen) => update({ autoOpen })}
        label="退出时自动弹出排查面板"
        description="识别到异常退出后，把崩溃报告、日志、Java、内存与模组检查一次给全"
      />
      <p className="settings-help">
        正常退出（退出码 0）与你自己点「停止游戏」不会弹。关掉提醒不影响崩溃诊断页。
      </p>
    </Card>
  );
}

function DownloadSettings() {
  const { core } = useStore();
  const [settings, setSettings] = useState<LauncherSettings | null>(null);
  const [showSourceDetails, setShowSourceDetails] = useState(false);

  useEffect(() => {
    let alive = true;
    void getLauncherSettings()
      .then((value) => {
        if (alive) setSettings(value);
      })
      .catch(() => {
        // 拿不到就退回静态说明，不挡设置页
      });
    return () => {
      alive = false;
    };
  }, []);

  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="download">下载源策略</CardTitle>
        {settings ? (
          <>
            <ul className="source-list">
              {settings.downloadSources.map((line) => (
                <li key={line}>{line}</li>
              ))}
            </ul>
            {/* 几十条 host→镜像 映射铺开会把整页撑爆：默认折叠，要看再展开 */}
            {settings.downloadSourceDetails.length > 0 && (
              <>
                <button
                  type="button"
                  className="chip chip-action"
                  aria-expanded={showSourceDetails}
                  onClick={() => setShowSourceDetails((value) => !value)}
                >
                  {showSourceDetails
                    ? "收起镜像映射明细"
                    : `展开镜像映射明细（${settings.downloadSourceDetails.length} 条）`}
                </button>
                {showSourceDetails && (
                  <div className="source-details scrollbar-slim">
                    {settings.downloadSourceDetails.map((line) => (
                      <code key={line}>{line}</code>
                    ))}
                  </div>
                )}
              </>
            )}
          </>
        ) : (
          <p className="muted">读取中…</p>
        )}
        <SettingRow label="下载引擎" description="每个文件独立校验，失败可续传">
          <span className="settings-help settings-help-inline">
            多线程分块 · 断点续传 · SHA1 校验
          </span>
        </SettingRow>
        <p className="settings-help">
          这张表按 Core 里真实的镜像规则表生成，不是宣传文案。目前<strong>只读</strong>——
          镜像顺序由候选回退决定，界面还不能改。想用 CurseForge 官方接口（内容更新更及时）时，
          把 API Key 放在环境变量 <code className="mono">DENDRITE_CURSEFORGE_KEY</code> 里，
          或写进配置文件的 <code className="mono">curseforgeApiKey</code> 字段，重启启动器生效。
        </p>
      </Card>

      {core && core.capabilities.length > 0 && (
        <Card className="span-2">
          <CardTitle icon="zap">运行时能力</CardTitle>
          <div className="chip-wrap">
            {core.capabilities.map((capability) => (
              <span key={capability} className="chip">
                {capability}
              </span>
            ))}
          </div>
        </Card>
      )}
    </div>
  );
}

/** 代理来源的人话版本：用户需要知道"我填的值到底生效没有"。 */
function describeProxySource(settings: LauncherSettings): string {
  const suffix = settings.httpProxyExplicitDirect ? "（显式关闭代理）" : "";
  switch (settings.httpProxySource) {
    case "system-property":
      return `启动参数 -Ddendrite.httpProxy${suffix}`;
    case "config":
      return `本页配置${suffix}`;
    case "none":
      return "未配置";
    default:
      return settings.httpProxySource.startsWith("env:")
        ? `环境变量 ${settings.httpProxySource.slice(4)}${suffix}`
        : settings.httpProxySource + suffix;
  }
}

/**
 * 出站代理设置。
 *
 * 这里显示的「实际生效」与「本页配置」是两回事：系统属性 / 环境变量的优先级更高，
 * 只显示配置值会让用户在排障时被误导。所以两边都列出来，来源也写明。
 */
function NetworkSettings() {
  const notify = useSnackbar();
  const [settings, setSettings] = useState<LauncherSettings | null>(null);
  const [draft, setDraft] = useState("");
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    let alive = true;
    void getLauncherSettings()
      .then((value) => {
        if (!alive) return;
        setSettings(value);
        setDraft(value.httpProxy);
      })
      .catch((reason) => {
        if (alive) setError(String(reason));
      });
    return () => {
      alive = false;
    };
  }, []);

  const save = async (value: string) => {
    setSaving(true);
    setError("");
    try {
      // 整笔提交：client id 传当前值，否则会被 Core 当成"清空"
      const next = await updateLauncherSettings({
        httpProxy: value,
        microsoftClientId: settings?.microsoftClientId ?? "",
      });
      setSettings(next);
      setDraft(next.httpProxy);
      notify(value.trim() === "" ? "已清除代理配置" : "代理设置已保存");
    } catch (reason) {
      setError(String(reason));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="globe">出站代理</CardTitle>
        <SettingRow
          label="代理地址"
          description="host:port · http://host:port · socks5://host:port；留空 = 直连，none = 显式关闭"
        >
          <div className="settings-actions">
            <TextField
              label=""
              value={draft}
              placeholder="http://127.0.0.1:7890"
              onChange={(event) => setDraft(event.target.value)}
            />
            <Button
              variant="outlined"
              icon="check"
              loading={saving}
              onClick={() => void save(draft.trim())}
            >
              保存
            </Button>
            <Button
              variant="text"
              icon="refresh"
              disabled={saving}
              onClick={() => void save("")}
            >
              清除
            </Button>
          </div>
        </SettingRow>

        <SettingRow label="实际生效" description="Core 里此刻真正在用的策略">
          <span className="settings-help settings-help-inline proxy-effective">
            {settings === null
              ? error
                ? "读取失败"
                : "读取中…"
              : settings.httpProxyEffective === ""
                ? "直连"
                : settings.httpProxyEffective}
          </span>
        </SettingRow>
        {settings && (
          <SettingRow label="来源" description="优先级：启动参数 > 环境变量 > 本页配置">
            <span className="settings-help settings-help-inline">{describeProxySource(settings)}</span>
          </SettingRow>
        )}

        {error && (
          <p className="setting-error">
            <Icon name="error" size={16} />
            {error}
          </p>
        )}

        <p className="settings-help">
          保存后<strong>新建</strong>的连接立即使用新代理；已经建好的连接沿用旧策略，重启启动器后全部生效。
          回环地址（<code className="mono">127.0.0.1</code>）永远直连，本地服务不会被代理带出圈；
          不支持带用户名密码的代理。
        </p>
      </Card>
    </div>
  );
}

function Kv({ label, value, mono }: { label: string; value: string; mono?: boolean }) {
  return (
    <div className="kv-row">
      <span className="kv-label">{label}</span>
      <span className={`kv-value${mono ? " mono selectable tabular" : ""}`} title={value}>{value}</span>
    </div>
  );
}

// ---------------------------------------------------------------------------
//  账户 · 微软登录（自建 Azure 应用）
// ---------------------------------------------------------------------------

/**
 * 微软登录的 Azure 应用 ID。
 *
 * 为什么要用户自己注册：微软已经拦停「借别家启动器 client id + 手动粘贴授权码」
 * 的旧做法（授权后会停在警告页）。标准 OAuth 需要应用自己的 client id，
 * 把别人的 id 内置进产品既不稳定也不合规。所以这里给一个可填的框 + 注册指引，
 * 并在没配置时明确说明"微软登录暂时不可用"，而不是让用户点了才发现登不上。
 */
function AccountSettings() {
  const notify = useSnackbar();
  const [settings, setSettings] = useState<LauncherSettings | null>(null);
  const [draft, setDraft] = useState("");
  const [error, setError] = useState("");
  const [saving, setSaving] = useState(false);
  const [showGuide, setShowGuide] = useState(false);

  useEffect(() => {
    let alive = true;
    void getLauncherSettings()
      .then((value) => {
        if (!alive) return;
        setSettings(value);
        setDraft(value.microsoftClientId);
      })
      .catch((reason) => {
        if (alive) setError(String(reason));
      });
    return () => {
      alive = false;
    };
  }, []);

  const save = async () => {
    setSaving(true);
    setError("");
    try {
      // 整笔提交：代理传当前值，避免只改 client id 把代理清掉
      const next = await updateLauncherSettings({
        httpProxy: settings?.httpProxy ?? "",
        microsoftClientId: draft.trim(),
      });
      setSettings(next);
      setDraft(next.microsoftClientId);
      notify(
        next.microsoftClientConfigured
          ? "Azure 应用 ID 已保存，现在可以在账户页登录微软账号"
          : "已清除 Azure 应用 ID",
      );
    } catch (reason) {
      setError(String(reason));
    } finally {
      setSaving(false);
    }
  };

  const configured = settings?.microsoftClientConfigured ?? false;

  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="key">微软正版登录（Azure 应用 ID）</CardTitle>
        <SettingRow
          label="应用程序(客户端) ID"
          description="在 Azure 门户注册的公共客户端应用；形如 xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
        >
          <div className="settings-actions">
            <TextField
              label=""
              value={draft}
              placeholder="00000000-0000-0000-0000-000000000000"
              onChange={(event) => setDraft(event.target.value)}
              icon="key"
            />
            <Button variant="outlined" icon="check" loading={saving} onClick={() => void save()}>
              保存
            </Button>
          </div>
        </SettingRow>

        <div className="kv-table">
          <Kv
            label="状态"
            value={
              configured
                ? `已配置（来源 ${settings?.microsoftClientSource ?? "—"}）`
                : "未配置：微软登录在账户页会显示配置指引"
            }
          />
        </div>

        {error && (
          <div className="banner banner-error">
            <Icon name="error" size={16} />
            <span>{error}</span>
          </div>
        )}

        <button
          type="button"
          className="chip chip-action"
          aria-expanded={showGuide}
          onClick={() => setShowGuide((value) => !value)}
        >
          {showGuide ? "收起注册步骤" : "怎么注册一个？（免费，但有两个前提）"}
        </button>

        {showGuide && (
          <>
            <div className="banner banner-warning">
              <Icon name="warning" size={16} />
              <span>
                <strong>第二条前提不是随便能过的</strong>：Minecraft 服务只承认在
                <strong> Xbox 开发者计划（ID@Xbox）</strong>里获批的应用。自己注册的 Azure 应用即使配置全对，
                登录到最后一步也会被拒（<code>403 Invalid app registration</code>）。
                这一条我们无法代劳，也绕不过去。
              </span>
            </div>
            <ol className="msa-steps">
              <li>
                打开 <code className="selectable">portal.azure.com</code>，进
                「Microsoft Entra ID」→「应用注册」→「新注册」。
              </li>
              <li>
                支持的账户类型选最后一个：<strong>「仅个人 Microsoft 账户」</strong>
                （选成"组织目录"会拿不到 Xbox 身份）。
              </li>
              <li>
                重定向 URI 平台选 <strong>「移动和桌面应用程序」</strong>，值填
                <code className="selectable"> http://localhost </code>。
              </li>
              <li>
                「身份验证」页勾上 <strong>「允许公共客户端流」</strong>，否则会回
                AADSTS7000218。
              </li>
              <li>
                复制「应用程序(客户端) ID」填到上面的输入框。
              </li>
              <li>
                <strong>申请 Xbox 开发者计划并通过</strong>（这一步才是真正的门槛）：到
                「Xbox 开发者计划」注册，签署 NDA、准备一个可用于提交的游戏条目，获批后
                <code>XboxLive.signin</code> 才会对你的应用生效。
              </li>
            </ol>
            <div className="settings-actions">
              <Button
                variant="text"
                icon="external"
                onClick={() => void openExternalUrl("https://developer.microsoft.com/games/publish")}
              >
                Xbox 开发者计划
              </Button>
              <Button
                variant="text"
                icon="external"
                onClick={() => void openExternalUrl("https://aka.ms/AppRegInfo")}
              >
                应用注册说明（AppRegInfo）
              </Button>
              <Button
                variant="text"
                icon="external"
                onClick={() => void openExternalUrl("https://portal.azure.com")}
              >
                Azure 门户
              </Button>
            </div>
          </>
        )}

        <p className="settings-help">
          旧的「借官方启动器 client id + 手动粘贴授权码」方案已被微软拦停（授权后会停在
          「你已进入一个通常不会显示的页面」警告页），所以现在只支持自建应用的标准 OAuth。
          也支持环境变量 <code className="mono">DENDRITE_MS_CLIENT_ID</code>，优先级低于这里的配置。
          <br />
          <strong>在 Xbox 开发者计划获批之前</strong>，请用账户页的「离线账户」或「外置认证服务器」
          （LittleSkin 等）—— 存档与联机都不受影响，只是没有正版皮肤。
        </p>
      </Card>
    </div>
  );
}
