import { useCallback, useEffect, useLayoutEffect, useRef, useState } from "react";
import {
  BUILTIN_BACKGROUNDS,
  SEED_PRESETS,
  resolveAccentPreview,
  resolveFileUrl,
  useTheme,
  type Appearance,
  type BackgroundType,
  type BrandEffect,
  type ColorSource,
  type MotionLevel,
  type Scheme,
} from "../theme";
import {
  buildBuiltinBackground,
  buildFontChoices,
  describeThemeError,
  importedPackPreviewPath,
  normalizeFontValue,
  useSystemFonts,
  useThemePacks,
} from "../themes";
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
import { navigate, type SettingsAnchorId } from "../nav";
import { openOnboarding } from "../onboarding";
import { useExitReportPrefs } from "../prefs";
import { useStore } from "../state/store";
import { ErrorState, LoadingState, PageShell, SectionHeader } from "../design";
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
import { APP_VERSION } from "../build-info";
import { t, useI18n, useT, type LanguagePreference, type MessageKey } from "../i18n";

interface SettingsSectionDef {
  id: SettingsAnchorId;
  /** 文案 key：模块级常量不能存已经取好的文案（切语言时要重新取） */
  labelKey: MessageKey;
  icon: IconName;
  hintKey: MessageKey;
  subtitleKey: MessageKey;
}

/**
 * 设置页的 6 个锚点分区（REFINED-MATRIX §3.2）。
 *
 * 顺序就是长滚动的阅读顺序，也是左侧锚点的顺序；不再有「组 → 页签」两层。
 * 账户与关于是**设置页内的分区**，所以一级导航可以只留 4 项；
 * 它们背后的独立页面（?page=accounts / ?page=about）仍然存在，用于深链与完整内容。
 */
const SETTINGS_SECTIONS: SettingsSectionDef[] = [
  {
    id: "look",
    labelKey: "settings.sectionLook",
    icon: "palette",
    hintKey: "settings.sectionLookHint",
    subtitleKey: "settings.sectionLookSubtitle",
  },
  {
    id: "launch",
    labelKey: "settings.sectionLaunch",
    icon: "power",
    hintKey: "settings.sectionLaunchHint",
    subtitleKey: "settings.sectionLaunchSubtitle",
  },
  {
    id: "network",
    labelKey: "settings.sectionNetwork",
    icon: "download",
    hintKey: "settings.sectionNetworkHint",
    subtitleKey: "settings.sectionNetworkSubtitle",
  },
  {
    id: "account",
    labelKey: "settings.sectionAccount",
    icon: "user",
    hintKey: "settings.sectionAccountHint",
    subtitleKey: "settings.sectionAccountSubtitle",
  },
  {
    id: "java",
    labelKey: "settings.sectionJava",
    icon: "coffee",
    hintKey: "settings.sectionJavaHint",
    subtitleKey: "settings.sectionJavaSubtitle",
  },
  {
    id: "about",
    labelKey: "settings.sectionAbout",
    icon: "info",
    hintKey: "settings.sectionAboutHint",
    subtitleKey: "settings.sectionAboutSubtitle",
  },
];

/**
 * 启动器设置（M2：单页长滚动 + 左侧锚点，取消 5 页签）。
 *
 * - 锚点是**页内定位**，不算一级/二级菜单：任何设置从侧栏「设置」1 次点击即可进入。
 * - 深链 `?page=settings&tab=java`（旧）与 `?page=settings&anchor=java`（新）都会滚到对应分区。
 * - 滚动容器是 PageShell 的 `.ds-page`；左侧锚点 sticky，滚动时高亮跟随。
 */
export default function Settings({
  anchor,
  onAnchorChange,
}: {
  anchor: SettingsAnchorId;
  onAnchorChange?: (anchor: SettingsAnchorId) => void;
}) {
  const contentRef = useRef<HTMLDivElement | null>(null);
  const sectionRefs = useRef<Partial<Record<SettingsAnchorId, HTMLElement | null>>>({});
  /** 点击锚点触发的 prop 变化：滚动已在 goTo 里做过（smooth），不要再跳一次 */
  const clickedRef = useRef<SettingsAnchorId | null>(null);
  /** 深链落点锁定：上方分区异步加载把内容撑高时，保持目标分区还在视口顶部 */
  const stickRef = useRef<SettingsAnchorId | null>(null);
  /**
   * 显式选中的分区：点锚点 / 深链进入后，高亮钉在选择上，直到用户自己滚动。
   * 没有它会有一个坑：Java 分区（或任何倒数第二个分区）收起后比视口矮，
   * 滚到它时页面已经到底，「滚到底 → 高亮最后分区」的兜底会把「关于」点亮。
   */
  const pinnedRef = useRef<SettingsAnchorId | null>(null);
  const [active, setActive] = useState<SettingsAnchorId>(anchor);

  const scrollContainer = () =>
    contentRef.current?.closest<HTMLElement>(".ds-page") ?? null;

  /** 把某个分区滚到滚动区顶部（留 8px 呼吸位）。 */
  const scrollToSection = useCallback(
    (id: SettingsAnchorId, behavior: ScrollBehavior) => {
      const target = sectionRefs.current[id];
      const container = scrollContainer();
      if (!target || !container) return;
      const top =
        target.getBoundingClientRect().top -
        container.getBoundingClientRect().top +
        container.scrollTop -
        8;
      container.scrollTo({ top: Math.max(0, top), behavior });
      setActive(id);
    },
    [],
  );

  // 深链 / 其它页「直接跳到某分区」：Shell 把锚点传进来，这里负责滚动。
  // 用 layout effect 而不是 rAF：深链首屏必须在第一次绘制前就落到分区，
  // 否则会先闪一下页首；落点锁定交给下面的 ResizeObserver（异步数据撑高时补滚）。
  useLayoutEffect(() => {
    if (clickedRef.current === anchor) {
      clickedRef.current = null;
      return;
    }
    stickRef.current = anchor;
    pinnedRef.current = anchor;
    scrollToSection(anchor, "auto");
    // 最多锁 4 秒：之后即使数据还在来，也不该和用户抢滚动条
    const release = window.setTimeout(() => {
      stickRef.current = null;
    }, 4000);
    return () => window.clearTimeout(release);
  }, [anchor, scrollToSection]);

  // 深链落点锁定：游戏目录/代理/Java 这些分区的内容是异步来的，加载完会把
  // 目标分区往下推。ResizeObserver 在内容高度变化时重对齐，用户一动滚动条就解锁。
  useEffect(() => {
    const content = contentRef.current;
    const scroller = scrollContainer();
    if (!content || !scroller) return;
    const observer = new ResizeObserver(() => {
      const target = stickRef.current;
      if (target) scrollToSection(target, "auto");
    });
    observer.observe(content);
    const release = () => {
      stickRef.current = null;
      pinnedRef.current = null;
    };
    scroller.addEventListener("wheel", release, { passive: true });
    scroller.addEventListener("pointerdown", release, { passive: true });
    scroller.addEventListener("touchstart", release, { passive: true });
    return () => {
      observer.disconnect();
      scroller.removeEventListener("wheel", release);
      scroller.removeEventListener("pointerdown", release);
      scroller.removeEventListener("touchstart", release);
    };
  }, [scrollToSection]);

  // 滚动跟随：视口顶部往下 96px 是判定线，越过它的最后一个分区即当前分区
  useEffect(() => {
    const container = scrollContainer();
    if (!container) return;
    const pick = () => {
      // 用户显式选中的分区优先：滚动到底的兜底规则不能把它抢走
      if (pinnedRef.current) {
        setActive(pinnedRef.current);
        return;
      }
      const limit = container.getBoundingClientRect().top + 96;
      let next: SettingsAnchorId = "look";
      for (const section of SETTINGS_SECTIONS) {
        const el = sectionRefs.current[section.id];
        if (el && el.getBoundingClientRect().top <= limit) next = section.id;
      }
      // 最后一个分区往往比视口矮：滚到底也无法把它顶到顶部。
      // 这时高亮必须落在最后一个分区，否则用户点了「关于」却看到「Java」亮着。
      if (container.scrollTop + container.clientHeight >= container.scrollHeight - 4) {
        next = SETTINGS_SECTIONS[SETTINGS_SECTIONS.length - 1].id;
      }
      setActive((current) => (current === next ? current : next));
    };
    container.addEventListener("scroll", pick, { passive: true });
    pick();
    return () => container.removeEventListener("scroll", pick);
  }, []);

  const goTo = (id: SettingsAnchorId) => {
    // 用户主动点锚点 = 最高优先级：立刻解除深链落点锁定，否则异步内容撑高时
    // 观察器会把页面拉回原来的深链分区，和用户的操作打架。
    stickRef.current = null;
    pinnedRef.current = id;
    clickedRef.current = id;
    // 即时定位，不做平滑滚动：设置页是工具界面，锚点要的是"立刻到"；
    // 4600px 的平滑滚动实测要 1s+，反而像卡住（REFINED-MATRIX §6.7 的动效清单
    // 也只登记页面切换 / 浮层 / hover / 按压，不含长距离锚点滚动）。
    scrollToSection(id, "auto");
    onAnchorChange?.(id);
  };

  return (
    <PageShell
      className="settings-page"
      title={t("settings.settings")}
      subtitle={t("settings.changesApplyInstantlyAndAre")}
    >
      <div className="settings-layout">
        <nav className="settings-nav" aria-label={t("settings.settingsSections")}>
          {SETTINGS_SECTIONS.map((section) => (
            <button
              key={section.id}
              type="button"
              className={`settings-nav-item${active === section.id ? " active" : ""}`}
              aria-current={active === section.id ? "true" : undefined}
              title={t(section.hintKey)}
              onClick={() => goTo(section.id)}
            >
              <Icon name={section.icon} size={16} />
              <span>{t(section.labelKey)}</span>
            </button>
          ))}
        </nav>

        <div className="settings-content" ref={contentRef}>
          {SETTINGS_SECTIONS.map((section) => (
            <section
              key={section.id}
              id={`settings-${section.id}`}
              data-anchor={section.id}
              className="settings-section"
              aria-labelledby={`settings-${section.id}-title`}
              ref={(element) => {
                sectionRefs.current[section.id] = element;
              }}
            >
              <SectionHeader
                id={`settings-${section.id}-title`}
                title={t(section.labelKey)}
                subtitle={t(section.subtitleKey)}
              />
              {section.id === "look" && <Personalization />}
              {section.id === "launch" && (
                <>
                  <General />
                  <InstanceDefaultsSettings />
                  <DiagnosticsSettings />
                </>
              )}
              {section.id === "network" && (
                <>
                  <DownloadSettings />
                  <NetworkSettings />
                </>
              )}
              {section.id === "account" && (
                <>
                  <AccountOverview />
                  <AccountSettings />
                </>
              )}
              {section.id === "java" && <JavaSettings />}
              {section.id === "about" && <AboutSettings />}
            </section>
          ))}
        </div>
      </div>
    </PageShell>
  );
}

// ---------------------------------------------------------------------------
//  个性化
// ---------------------------------------------------------------------------

function Personalization() {
  const { appearance, update, reset, systemAccent, resolvedScheme } = useTheme();
  const dialog = useDialog();
  const notify = useSnackbar();
  const packs = useThemePacks();
  // N5 · 系统字体：Tauri 命令枚举；失败自动降级为「常见字体检测」，不阻塞设置页。
  const systemFonts = useSystemFonts();

  // 字体下拉：系统字体（或降级检测结果）+ 当前已保存值（v4 旧栈 / 字体被卸载）。
  const savedFont = normalizeFontValue(appearance.fontFamily);
  const fontChoices = buildFontChoices({
    systemFonts: systemFonts.fonts,
    fromSystem: systemFonts.mode === "system",
    translate: t,
    current: appearance.fontFamily,
  });
  const fontCount = fontChoices.filter((choice) => choice.source !== "default").length;
  const fontStatus = systemFonts.loading
    ? t("settings.loading")
    : systemFonts.mode === "system"
      ? t("settings.fontSystemCount", { count: fontCount })
      : systemFonts.mode === "detected"
        ? t("settings.fontFallbackCount", { count: fontCount })
        : t("settings.fontFallbackNone");

  const confirmReset = () => {
    void dialog
      .confirm({
        title: t("settings.resetAppearanceToDefaults"),
        message: t("settings.resetAppearanceDescription"),
        confirmLabel: t("settings.resetAppearance"),
        danger: true,
      })
      .then((yes) => {
        if (yes) reset();
      });
  };

  const enablePack = (pack: (typeof packs.packs)[number]) => {
    void packs.enable(pack).then((result) => {
      if (!result.ok) return;
      // N5：旧包里的缩放轴变量已退役 —— 启用成功，但给一条非阻断说明（不静默丢弃）
      if (result.ignoredRetiredVars.length > 0) {
        notify(
          t("themes.enabledRetiredAxesIgnored", { count: result.ignoredRetiredVars.length }),
        );
      } else {
        notify(t("themes.enabled"));
      }
    });
  };

  const importPack = () => {
    void packs.importFromFile().then((pack) => {
      if (pack) notify(t("themes.importSucceeded", { name: pack.name }));
    });
  };

  const exportAppearance = () => {
    void packs.exportCurrent().then((path) => {
      if (path) notify(t("themes.exportSaved", { path }));
      else if (!packs.error) notify(t("themes.exportCanceled"));
    });
  };

  const deletePack = (pack: (typeof packs.packs)[number]) => {
    void dialog
      .confirm({
        title: t("themes.deleteTitle"),
        message: t("themes.deleteMessage", { name: pack.name }),
        confirmLabel: t("themes.delete"),
        danger: true,
      })
      .then((yes) => {
        if (!yes) return;
        void packs.remove(pack).then((removed) => {
          if (removed) notify(t("themes.deleted"));
        });
      });
  };

  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="palette">{t("settings.accentColor")}</CardTitle>
        <p className="settings-help">{t("settings.affectsAccentsOnlyPrimaryButtons")}</p>
        <SettingRow label={t("settings.colorSource")} description={t("settings.presetOrCustomColor")}>
          <Segmented<ColorSource>
            value={appearance.colorSource}
            onChange={(colorSource) => update({ colorSource })}
            options={[
              { value: "preset", label: t("settings.preset") },
              { value: "custom", label: t("settings.custom") },
              { value: "system", label: t("settings.followSystem"), disabled: !systemAccent },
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
                title={t(preset.labelKey)}
                aria-pressed={appearance.seed === preset.seed}
                onClick={() => update({ seed: preset.seed, colorSource: "preset" })}
              >
                <span className="seed-dot" />
                <span className="seed-name">{t(preset.labelKey)}</span>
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
              aria-label={t("settings.customAccentColor")}
            />
            <TextField
              label={t("settings.hexColorValue")}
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
            {t("settings.usingTheSystemAccentColor")}
            {systemAccent && <code className="mono selectable"> {systemAccent}</code>}
            {t("settings.windowsOnlyOtherPlatformsFall")}
          </p>
        )}
      </Card>

      <Card>
        <CardTitle icon="sun">{t("settings.lightOrDark")}</CardTitle>
        <SettingRow label={t("settings.colorScheme")} description={t("settings.followsTheSystemAppearanceIn")}>
          <Segmented<Scheme>
            value={appearance.scheme}
            onChange={(scheme) => update({ scheme })}
            options={[
              { value: "light", label: t("settings.light"), icon: "sun" },
              { value: "dark", label: t("settings.dark"), icon: "moon" },
              { value: "system", label: t("settings.system"), icon: "system" },
            ]}
          />
        </SettingRow>
      </Card>

      {/* 语言：跟随系统 / 简体中文 / English。切换会立即重挂界面，不需要重启。 */}
      <Card>
        <CardTitle icon="globe">{t("settings.languageTitle")}</CardTitle>
        <LanguageSettingRow />
      </Card>

      <Card className="motion-card">
        <CardTitle icon="sliders">{t("settings.motionNavigation")}</CardTitle>
        {/* N5：缩放轴（信息密度三档）已移除；这里只保留动效与导航两条非缩放设置。 */}
        <SettingRow label={t("settings.motionLevel")} description={t("settings.motionLevelDesc")}>
          <Segmented<MotionLevel>
            value={appearance.motion}
            onChange={(motion) => update({ motion })}
            options={[
              { value: "full", label: t("settings.motionFull") },
              { value: "reduced", label: t("settings.motionReduced") },
              { value: "off", label: t("settings.motionOff") },
            ]}
          />
        </SettingRow>
        <SettingRow label={t("settings.sidebarStyle")} description={t("settings.compactShowsIconsOnly")}>
          <Segmented<Appearance["navStyle"]>
            value={appearance.navStyle}
            onChange={(navStyle) => update({ navStyle })}
            options={[
              { value: "labeled", label: t("settings.withLabels") },
              { value: "compact", label: t("settings.iconsOnly") },
            ]}
          />
        </SettingRow>
      </Card>

      <Card className="span-2">
        <CardTitle icon="image">{t("settings.background")}</CardTitle>
        <SettingRow label={t("settings.backgroundSource")} description={t("settings.visibleOnlyInTheGaps")}>
          <Segmented<BackgroundType>
            value={appearance.backgroundType}
            onChange={(backgroundType) => update({ backgroundType })}
            options={[
              { value: "none", label: t("settings.none") },
              { value: "builtin", label: t("settings.builtIn") },
              { value: "image", label: t("settings.localImage") },
              { value: "video", label: t("settings.localVideo") },
            ]}
          />
        </SettingRow>

        {appearance.backgroundType === "builtin" && (
          <div className="bg-grid" role="group" aria-label={t("settings.builtinBackground")}>
            {BUILTIN_BACKGROUNDS.map((preset) => {
              // 缩略图直接复用运行时那套 CSS/SVG 生成参数（跟随强调色与深浅）
              const render = buildBuiltinBackground(
                preset.id,
                resolvedScheme,
                resolveAccentPreview(appearance, resolvedScheme),
              );
              return (
                <button
                  key={preset.id}
                  type="button"
                  className={`bg-swatch${appearance.builtinBackground === preset.id ? " selected" : ""}`}
                  style={{
                    backgroundImage: render?.image ?? undefined,
                    backgroundSize: render?.size,
                    backgroundRepeat: render?.repeat,
                    backgroundPosition: render?.position,
                  }}
                  aria-pressed={appearance.builtinBackground === preset.id}
                  onClick={() => update({ builtinBackground: preset.id })}
                >
                  <span className="bg-swatch-label">{t(preset.labelKey)}</span>
                  {appearance.builtinBackground === preset.id && (
                    <span className="bg-check">
                      <Icon name="check" size={14} />
                    </span>
                  )}
                </button>
              );
            })}
          </div>
        )}

        {appearance.backgroundType === "image" && (
          <div className="bg-custom-row">
            <TextField
              label={t("settings.imagePath")}
              value={appearance.customImagePath}
              placeholder={t("settings.clickTheButtonOnThe")}
              readOnly
              className="grow"
            />
            <Button
              variant="outlined"
              icon="folder"
              className="bg-pick"
              onClick={async () => {
                const path = await pickFile(t("settings.chooseBackgroundImage"), ["jpg", "jpeg", "png", "webp", "bmp", "gif"]);
                if (path) update({ customImagePath: path });
              }}
            >
              {t("settings.chooseImage")}
            </Button>
            {appearance.customImagePath && resolveFileUrl(appearance.customImagePath) && (
              <div
                className="bg-preview"
                style={{ backgroundImage: `url("${resolveFileUrl(appearance.customImagePath)}")` }}
              />
            )}
          </div>
        )}

        {appearance.backgroundType === "video" && (
          <div className="bg-custom-row">
            <TextField
              label={t("settings.videoPath")}
              value={appearance.customVideoPath}
              placeholder={t("settings.videoHint")}
              readOnly
              className="grow"
            />
            <Button
              variant="outlined"
              icon="folder"
              className="bg-pick"
              onClick={async () => {
                const path = await pickFile(t("settings.chooseVideo"), ["mp4", "webm", "ogv", "mov", "m4v"]);
                if (path) update({ customVideoPath: path });
              }}
            >
              {t("settings.chooseVideo")}
            </Button>
            <p className="settings-help">{t("settings.videoHint")}</p>
          </div>
        )}

        {appearance.backgroundType !== "none" && (
          <div className="bg-tune">
            <Slider
              label={t("settings.backgroundDim")}
              min={0}
              max={0.8}
              step={0.05}
              value={appearance.backgroundDim}
              onChange={(backgroundDim) => update({ backgroundDim })}
              format={(value) => `${Math.round(value * 100)}%`}
            />
          </div>
        )}
      </Card>

      {/* N5 · 字体：系统字体枚举 + 预览 + 安全字重说明。
          缩放轴（字号缩放滑杆）已移除——令牌 --ds-font-scale 固定为 1。 */}
      <Card className="font-card">
        <CardTitle icon="pen">{t("settings.font")}</CardTitle>
        <SettingRow label={t("settings.uiFont")} description={t("settings.fontSafeWeightsHint")}>
          <Select
            aria-label={t("settings.uiFont")}
            className="font-select"
            value={savedFont}
            onChange={(event) => update({ fontFamily: event.target.value })}
          >
            {fontChoices.map((choice) => (
              <option key={choice.id} value={choice.value}>
                {choice.label}
              </option>
            ))}
          </Select>
        </SettingRow>

        {/* 预览：三档安全字重各一行，选中字体即时生效（空 = 世界默认栈） */}
        <div className="font-preview" aria-label={t("settings.fontPreview")} role="group">
          {(
            [
              ["settings.fontWeightRegular", 400, "settings.fontSampleRegular"],
              ["settings.fontWeightMedium", 500, "settings.fontSampleMedium"],
              ["settings.fontWeightSemibold", 600, "settings.fontSampleSemibold"],
            ] as [MessageKey, number, MessageKey][]
          ).map(([labelKey, weight, sampleKey]) => (
            <span className="font-preview-row" key={labelKey}>
              <span className="font-preview-tag">{t(labelKey)}</span>
              <span
                className="font-preview-text"
                style={{ fontFamily: savedFont || undefined, fontWeight: weight }}
              >
                {t(sampleKey)}
              </span>
            </span>
          ))}
        </div>

        <div className="font-meta">
          <span className="settings-help-inline" role="status">
            {fontStatus}
          </span>
          <Button
            variant="text"
            icon="refresh"
            disabled={systemFonts.loading}
            onClick={systemFonts.reload}
          >
            {t("settings.fontReload")}
          </Button>
        </div>
      </Card>

      <Card className="span-2">
        <CardTitle icon="layers">{t("settings.material")}</CardTitle>
        <p className="settings-help">{t("settings.materialDesc")}</p>
        <Switch
          label={t("settings.performanceMode")}
          description={t("settings.performanceModeDesc")}
          checked={appearance.performanceMode}
          onChange={(performanceMode) => update({ performanceMode })}
        />
        <Slider
          label={t("settings.micaBlur")}
          min={0}
          max={40}
          step={1}
          value={appearance.performanceMode ? 0 : appearance.micaBlur}
          onChange={(micaBlur) => update({ micaBlur })}
          disabled={appearance.performanceMode}
          format={(value) => `${value} px`}
        />
        {!appearance.performanceMode && (
          <>
            <Switch
              label={t("settings.acrylic")}
              description={t("settings.acrylicDesc")}
              checked={appearance.acrylic}
              onChange={(acrylic) => update({ acrylic })}
            />
            <Switch
              label={t("settings.elevation")}
              description={t("settings.elevationDesc")}
              checked={appearance.elevation}
              onChange={(elevation) => update({ elevation })}
            />
          </>
        )}
      </Card>

      <Card>
        <CardTitle icon="sparkle">{t("settings.brandEffect")}</CardTitle>
        <SettingRow label={t("settings.brandEffect")} description={t("settings.brandEffectDesc")}>
          <Segmented<BrandEffect>
            value={appearance.brandEffect}
            onChange={(brandEffect) => update({ brandEffect })}
            options={[
              { value: "dendrite", label: t("settings.brandEffectDendrite") },
              { value: "none", label: t("settings.brandEffectNone") },
            ]}
          />
        </SettingRow>
        {/* M7：彩蛋总开关（默认开）；只在这一张卡里加这 1 个开关 */}
        <Switch
          label={t("settings.easterEggs")}
          description={t("settings.easterEggsDesc")}
          checked={appearance.easterEggs === "on"}
          onChange={(on) => update({ easterEggs: on ? "on" : "off" })}
        />
      </Card>

      <Card className="span-2 theme-packs-card">
        <CardTitle icon="package">{t("themes.title")}</CardTitle>
        <p className="settings-help">{t("themes.desc")}</p>
        {packs.loading && packs.packs.length === 0 ? (
          <p className="muted">{t("themes.loading")}</p>
        ) : (
          <div className="theme-pack-list" role="list">
            {packs.packs.map((pack) => {
              const active = pack.id === packs.activePackId;
              // 导入包如果带 preview.png（Rust 解压到配置目录），优先显示真实预览图；
              // 浏览器预览 / 没有预览图时退回「包声明颜色合成的迷你界面」色板。
              const previewPath = importedPackPreviewPath(pack);
              const previewUrl = previewPath ? resolveFileUrl(previewPath) : "";
              return (
                <div
                  key={pack.id}
                  className={`theme-pack-row${active ? " active" : ""}`}
                  data-pack-id={pack.id}
                  data-source={pack.source}
                  data-author={pack.author}
                  role="listitem"
                >
                  <span
                    className="theme-pack-preview"
                    style={previewUrl ? undefined : packs.previewStyle(pack, resolvedScheme)}
                    aria-hidden="true"
                  >
                    {previewUrl && (
                      <img
                        className="theme-pack-preview-img"
                        src={previewUrl}
                        alt={t("themes.previewAlt", { name: pack.name })}
                        loading="lazy"
                      />
                    )}
                  </span>
                  <span className="theme-pack-text">
                    <span className="theme-pack-name">
                      {pack.name}
                      <span className="chip">
                        {pack.source === "builtin" ? t("themes.builtin") : t("themes.imported")}
                      </span>
                      {active && <span className="chip chip-primary">{t("themes.current")}</span>}
                    </span>
                    <span className="theme-pack-meta">
                      <span className="theme-pack-author">
                        {t("themes.authorVersion", {
                          author: pack.author,
                          version: pack.version,
                        })}
                      </span>
                      {pack.description && (
                        <>
                          <span className="theme-pack-sep" aria-hidden="true">
                            ·
                          </span>
                          <span className="theme-pack-desc">{pack.description}</span>
                        </>
                      )}
                    </span>
                  </span>
                  <span className="theme-pack-actions">
                    <Button
                      variant={active ? "text" : "outlined"}
                      icon="check"
                      disabled={active || packs.busy}
                      onClick={() => enablePack(pack)}
                    >
                      {active ? t("themes.enabled") : t("themes.enable")}
                    </Button>
                    {pack.source === "imported" && (
                      <Button
                        variant="text"
                        icon="trash"
                        disabled={packs.busy}
                        onClick={() => deletePack(pack)}
                      >
                        {t("themes.delete")}
                      </Button>
                    )}
                  </span>
                </div>
              );
            })}
          </div>
        )}
        {/* 导入包为空时给一行说明（内置 4 个仍然在列表里，所以这里只说"导入"） */}
        {!packs.loading && !packs.packs.some((pack) => pack.source === "imported") && (
          <p className="settings-help-inline">{t("themes.empty")}</p>
        )}
        <div className="settings-actions">
          <Button variant="outlined" icon="download" disabled={packs.busy} onClick={importPack}>
            {t("themes.import")}
          </Button>
          <Button variant="outlined" icon="package" disabled={packs.busy} onClick={exportAppearance}>
            {t("themes.export")}
          </Button>
        </div>
        {packs.error && (
          <div className="theme-pack-error" role="alert">
            <Icon name="error" size={16} />
            <span className="theme-pack-error-text">
              <strong>{t("themes.importFailed")}</strong>
              <span>{describeThemeError(packs.error)}</span>
            </span>
          </div>
        )}
      </Card>

      {/* 危险操作单独分区：不混进普通设置行 */}
      <div className="span-2 settings-danger">
        <SectionHeader
          title={t("settings.dangerZone")}
          subtitle={t("settings.overwritesTheCurrentAppearanceAnd")}
        />
        <Card>
          <SettingRow
            label={t("settings.resetAllAppearanceSettings")}
            description={t("settings.resetAppearanceDescriptionShort")}
          >
            <Button variant="outlined" icon="refresh" onClick={confirmReset}>
              {t("settings.resetAppearance")}
            </Button>
          </SettingRow>
        </Card>
      </div>
    </div>
  );
}

/**
 * 语言选择（设置 → 外观 → 语言）。
 *
 * 切换后 AppRoot 按 locale 重挂整棵界面：所有文案即时换成新语言，不需要重启。
 * 「跟随系统」= 用 navigator.language，非中文系统回退英文。
 */
function LanguageSettingRow() {
  const { preference, setPreference } = useI18n();
  // 用 useT() 拿 t：这是「订阅语言变化」的官方入口（其余页面靠 AppRoot 按 locale 重挂，
  // 不需要逐组件订阅；这里保留一个真实使用点，避免 hook 成为死代码）。
  const tr = useT();
  return (
    <SettingRow label={tr("settings.languageTitle")} description={tr("settings.languageDesc")}>
      <Segmented<LanguagePreference>
        value={preference}
        onChange={setPreference}
        options={[
          { value: "system", label: tr("settings.languageSystem"), icon: "system" },
          { value: "zh-CN", label: tr("settings.languageZh") },
          { value: "en-US", label: tr("settings.languageEn") },
        ]}
      />
    </SettingRow>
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
      notify(t("settings.newInstanceDefaultsSaved"));
    } catch (reason) {
      setError(String(reason));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="grid">{t("settings.newInstanceDefaults")}</CardTitle>
        <p className="settings-help">{t("settings.appliedOnlyWhenCreatingAn")}</p>
        <Slider
          label={t("settings.defaultMemoryMb")}
          min={512}
          max={32768}
          step={256}
          value={memory}
          onChange={setMemory}
          format={(value) => `${value} MB`}
        />
        <SettingRow label={t("settings.isolation")} description={t("settings.isolatedKeepsInstancesSeparateShared")}>
          <Segmented<"isolated" | "shared">
            value={isolation}
            onChange={setIsolation}
            options={[
              { value: "isolated", label: t("settings.isolated") },
              { value: "shared", label: t("settings.shared") },
            ]}
          />
        </SettingRow>
        <div className="field-pair">
          <TextField
            label={t("settings.defaultWindowWidth")}
            value={width}
            onChange={(event) => setWidth(event.target.value)}
            placeholder="854"
          />
          <TextField
            label={t("settings.defaultWindowHeight")}
            value={height}
            onChange={(event) => setHeight(event.target.value)}
            placeholder="480"
          />
        </div>
        <TextField
          label={t("settings.defaultExtraJvmArgumentsOne")}
          value={jvmArgs}
          onChange={(event) => setJvmArgs(event.target.value)}
          multiline
          placeholder="-XX:+UseG1GC"
        />
        <TextField
          label={t("settings.defaultExtraGameArgumentsOne")}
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
            {t("settings.saveDefaults")}
          </Button>
          {defaults && (
            <span className="settings-help settings-help-inline">
              {t("settings.currentlyActive")}<span className="mono tabular">{defaults.maxMemoryMb} MB</span> ·{" "}
              {defaults.isolation === "shared" ? t("settings.shared") : t("settings.isolated")} ·{" "}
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
    const path = await pickFolder(t("settings.chooseGameDirectoryMinecraft"));
    if (!path) return;
    setError("");
    setBusyPath(path);
    try {
      setList(await addGameDirectory(path));
      notify(t("settings.addedToTheGameDirectory"));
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
      notify(t("settings.removedFromTheList"));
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
      notify(t("settings.gameDirectorySwitchedCoreRestarted"));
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
        {t("settings.onlyOneDirectoryIsActive")}<strong>{t("settings.restartsCore")}</strong>{t("settings.notAllowedWhileTheGame")}
      </p>
      {list === null ? (
        <p className="muted">{t("settings.loading")}</p>
      ) : (
        <ul className="dir-list">
          {list.directories.map((dir) => (
            <li key={dir.path} className={`dir-item${dir.isActive ? " active" : ""}`}>
              <div className="dir-main">
                <code className="dir-path selectable">{dir.path}</code>
                <div className="dir-chips">
                  {dir.isActive && <span className="chip chip-primary">{t("settings.active")}</span>}
                  {dir.isPlatformDefault && <span className="chip">{t("settings.platformDefault")}</span>}
                  <span className="chip tabular">{t("settings.versions", { versionCount: dir.versionCount })}</span>
                  {!dir.exists && <span className="chip chip-warning">{t("settings.directoryMissing")}</span>}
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
                    {t("settings.switch")}
                  </Button>
                )}
                {!dir.isActive && (
                  <Button
                    variant="text"
                    icon="trash"
                    loading={busyPath === dir.path}
                    onClick={() => void remove(dir.path)}
                  >
                    {t("settings.remove")}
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
          {t("settings.addDirectory")}
        </Button>
      </div>
      <ExternalLauncherImport
        onImported={(next) => {
          setList(next);
          notify(t("settings.addedToTheGameDirectory"));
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
    kind === "hmcl" ? "HMCL" : kind === "prism" ? "Prism / MultiMC" : t("settings.officialLauncher");

  const visible = (launchers ?? []).filter((launcher) => launcher.exists);

  return (
    <div className="import-block">
      <div className="import-title">{t("settings.importFromOtherLaunchers")}</div>
      <p className="settings-help">
        {t("settings.readsOnlyTheDirectoryStructure")}<strong>{t("settings.neverReadsOrImportsAccounts")}</strong>{t("common.punctPeriod")}
      </p>
      {launchers === null ? (
        <p className="muted">{t("settings.scanning")}</p>
      ) : visible.length === 0 ? (
        <p className="muted">{t("settings.noDataDirectoriesFromOther")}</p>
      ) : (
        <ul className="dir-list">
          {visible.map((launcher) => (
            <li key={launcher.root} className="dir-item">
              <div className="dir-main">
                <span className="dir-title">
                  {label(launcher.kind)}
                  <span className="chip tabular">{t("settings.instances", { instanceCount: launcher.instanceCount })}</span>
                </span>
                <code className="dir-path selectable">{launcher.root}</code>
                <div className="dir-chips">
                  {launcher.gameDirectories.length === 0 ? (
                    <span className="chip chip-warning">{t("settings.noUsableGameDirectoryFound")}</span>
                  ) : (
                    launcher.gameDirectories.map((dir) => (
                      <button
                        key={dir}
                        type="button"
                        className="chip chip-action"
                        disabled={busy !== ""}
                        onClick={() => void importDirectory(dir)}
                      >
                        {t("settings.addToList", { dir: dir })}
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
  const { core, coreError, reconnect } = useStore();

  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="power">{t("settings.coreProcess")}</CardTitle>
        {core ? (
          <>
            <SettingRow label={t("settings.status")} description={t("settings.coreProtocol", { coreVersion: core.coreVersion, protocol: core.protocol })}>
              <span className="badge badge-success">
                {t("settings.connectedPid", { pid: core.pid, port: core.port })}
              </span>
            </SettingRow>
            <SettingRow label={t("settings.dataLock")} description={t("settings.onlyOneCoreMayRun")}>
              <span className="badge">{core.dataLockAcquired ? t("settings.held") : t("settings.notHeld")}</span>
            </SettingRow>
          </>
        ) : coreError ? (
          <ErrorState
            title={t("settings.coreDisconnected")}
            message={t("settings.settingsAreUnavailableForNow")}
            detail={coreError}
            onRetry={() => void reconnect()}
          />
        ) : (
          <LoadingState label={t("settings.connectingToCore")} rows={2} />
        )}
      </Card>

      <Card className="span-2">
        <CardTitle icon="folder">{t("settings.gameDirectory")}</CardTitle>
        <GameDirectoriesCard />
      </Card>

      <Card>
        <CardTitle icon="server">{t("settings.configDirectory")}</CardTitle>
        <div className="kv-table">
          <Kv label={t("settings.location")} value={core?.configRoot ?? "—"} mono />
          <Kv label={t("settings.portableMode")} value={t("settings.enabledByPlacingPortableTxt")} />
        </div>
        <p className="settings-help">{t("settings.accountsInstancesLogsAndThe")}</p>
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
      <CardTitle icon="warning">{t("settings.unexpectedGameExit")}</CardTitle>
      <Switch
        checked={prefs.autoOpen}
        onChange={(autoOpen) => update({ autoOpen })}
        label={t("settings.openTheTroubleshootingPanelAutomatically")}
        description={t("settings.afterAnAbnormalExitShows")}
      />
      <p className="settings-help">{t("settings.normalExitsAndManualStops")}</p>
    </Card>
  );
}

function DownloadSettings() {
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
        <CardTitle icon="download">{t("settings.downloadSources")}</CardTitle>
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
                    ? t("settings.hideMirrorMappingDetails")
                    : t("settings.showMirrorMappingDetails", { length: settings.downloadSourceDetails.length })}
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
          <p className="muted">{t("settings.loading")}</p>
        )}
        <SettingRow label={t("settings.downloadEngine")} description={t("settings.eachFileVerifiedIndividuallyFailed")}>
          <span className="settings-help settings-help-inline">{t("settings.multiThreadedResumableSha1")}</span>
        </SettingRow>
        <p className="settings-help">
          {t("settings.mirrorOrderIsDeterminedBy", { value: " " })}
          <code className="mono">DENDRITE_CURSEFORGE_KEY</code> {t("settings.orConfigKey", { value: " " })}
          <code className="mono">curseforgeApiKey</code>{t("settings.restartToApply")}
        </p>
      </Card>

    </div>
  );
}

/** 代理来源的人话版本：用户需要知道"我填的值到底生效没有"。 */
function describeProxySource(settings: LauncherSettings): string {
  const suffix = settings.httpProxyExplicitDirect ? t("settings.explicitlyDisablesTheProxy") : "";
  switch (settings.httpProxySource) {
    case "system-property":
      return t("settings.launchArgumentDdendriteHttpproxy", { suffix: suffix });
    case "config":
      return t("settings.thisPageSSetting", { suffix: suffix });
    case "none":
      return t("settings.notConfigured");
    default:
      return settings.httpProxySource.startsWith("env:")
        ? t("settings.environmentVariable", { value: settings.httpProxySource.slice(4), suffix: suffix })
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
      notify(value.trim() === "" ? t("settings.proxySettingsCleared") : t("settings.proxySettingsSaved"));
    } catch (reason) {
      setError(String(reason));
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="globe">{t("settings.outboundProxy")}</CardTitle>
        <SettingRow
          label={t("settings.proxyAddress")}
          description={t("settings.hostPortHttpHostPort")}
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
              {t("settings.save")}
            </Button>
            <Button
              variant="text"
              icon="refresh"
              disabled={saving}
              onClick={() => void save("")}
            >
              {t("settings.clear")}
            </Button>
          </div>
        </SettingRow>

        <SettingRow label={t("settings.inEffect")} description={t("settings.whatCoreIsActuallyUsing")}>
          <span className="settings-help settings-help-inline proxy-effective">
            {settings === null
              ? error
                ? t("settings.readFailed")
                : t("settings.loading")
              : settings.httpProxyEffective === ""
                ? t("settings.direct")
                : settings.httpProxyEffective}
          </span>
        </SettingRow>
        {settings && (
          <SettingRow label={t("settings.source")} description={t("settings.priorityLaunchArgumentEnvironmentVariable")}>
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
          {t("settings.newConnectionsUseItImmediately")}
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
//  诊断（崩溃诊断入口；诊断页本身仍可深链直达）
// ---------------------------------------------------------------------------

function DiagnosticsSettings() {
  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="bug">{t("settings.diagnosis")}</CardTitle>
        <SettingRow
          label={t("settings.crashDiagnosis")}
          description={t("settings.diagnoseCrashCausesFromA")}
        >
          <Button variant="outlined" icon="bug" onClick={() => navigate("crash")}>
            {t("settings.openCrashDiagnosis")}
          </Button>
        </SettingRow>
      </Card>
    </div>
  );
}

// ---------------------------------------------------------------------------
//  账户概览（账户管理页的入口；登录细节与微软应用 ID 在下面两张卡）
// ---------------------------------------------------------------------------

function AccountOverview() {
  const { accounts, activeAccount } = useStore();

  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="user">{t("settings.account")}</CardTitle>
        <SettingRow
          label={t("settings.currentAccount")}
          description={
            accounts.length > 0
              ? t("settings.accountsTotalTokensAreKept", { length: accounts.length })
              : t("settings.noAccountsYetAddOffline")
          }
        >
          <div className="settings-actions">
            <span className="settings-help settings-help-inline">
              {activeAccount ? activeAccount.username : t("settings.notSignedIn")}
            </span>
            <Button variant="outlined" icon="user" onClick={() => navigate("accounts")}>
              {t("settings.manageAccounts")}
            </Button>
          </div>
        </SettingRow>
      </Card>
    </div>
  );
}

// ---------------------------------------------------------------------------
//  关于（说明性内容的入口；完整版权、数据边界与免责声明在关于页）
// ---------------------------------------------------------------------------

function AboutSettings() {
  const { core } = useStore();

  return (
    <div className="settings-grid">
      <Card className="span-2">
        <CardTitle icon="info">{t("settings.versionLicense")}</CardTitle>
        <div className="kv-table">
          <Kv label={t("settings.launcherVersion")} value={`v${APP_VERSION}`} mono />
          <Kv
            label="Core"
            value={
              core
                ? t("settings.protocolPid", { coreVersion: core.coreVersion, protocol: core.protocol, pid: core.pid })
                : t("settings.disconnectedRetryFromTheTitle")
            }
            mono={Boolean(core)}
          />
          <Kv label={t("settings.applicationLicense")} value={t("settings.agpl30OnlyUnofficial")} />
          <Kv
            label={t("settings.thirdPartyAssets")}
            value={t("settings.loaderIconsAndTheDefault")}
          />
        </div>
        <div className="settings-actions">
          <Button variant="outlined" icon="external" onClick={() => navigate("about")}>
            {t("settings.fullAboutLicense")}
          </Button>
          <Button variant="text" icon="shield" onClick={() => navigate("terms")}>
            {t("settings.termsOfService")}
          </Button>
          {/* M6b：重新查看首次引导（不改已同意的条款记录） */}
          <Button variant="text" icon="refresh" onClick={() => openOnboarding()}>
            {t("settings.reviewOnboarding")}
          </Button>
        </div>
      </Card>
    </div>
  );
}

// ---------------------------------------------------------------------------
//  账户 · 微软登录（官方内置客户端 + 可选自定义）
// ---------------------------------------------------------------------------

/**
 * 微软登录使用的客户端 ID。
 *
 * Dendrite 的 AppID 已获 Mojang API allow list 批准，**默认使用官方内置客户端，
 * 开箱即可登录**；这里只是给需要调试/自建应用的人一个可选覆盖入口。
 * 留空即使用内置客户端；填写后优先使用填写的 GUID。
 *
 * 若内置客户端返回 AADSTS70002（应用未标记为公共客户端），需要在 Azure 门户
 * 应用注册里勾选「允许公共客户端流」，见下方折叠说明。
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
          ? t("settings.azureApplicationIdSaved")
          : t("settings.azureApplicationIdCleared"),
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
        <CardTitle icon="key">{t("settings.microsoftSignInAzureApplication")}</CardTitle>
        <SettingRow
          label={t("settings.applicationClientId")}
          description={t("settings.publicClientAppRegisteredIn")}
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
              {t("settings.save")}
            </Button>
          </div>
        </SettingRow>

        <div className="kv-table">
          <Kv
            label={t("settings.status2")}
            value={configured ? t("settings.configuredSource", { value: settings?.microsoftClientSource ?? "—" }) : t("settings.usingBuiltInClient")}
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
          {showGuide ? t("settings.hideRegistrationSteps") : t("settings.howToRegister")}
        </button>

        {showGuide && (
          <>
            <div className="banner banner-info">
              <Icon name="info" size={16} />
              <span>{t("settings.builtInClientApprovedBanner")}</span>
            </div>
            <div className="banner banner-warning">
              <Icon name="warning" size={16} />
              <span>
                <strong>{t("settings.theSecondRequirementIsHard")}</strong>{t("settings.minecraftServicesOnlyAcceptApps")}
                <strong> {t("settings.xboxDeveloperProgramIdXbox")}</strong>{t("settings.aSelfRegisteredAppIs")}<code>403 Invalid app registration</code>{t("common.punctCloseParenPeriod")}
              </span>
            </div>
            <ol className="msa-steps">
              <li>
                {t("settings.open")} <code className="selectable">portal.azure.com</code>{t("settings.thenGoToMicrosoftEntra")}
              </li>
              <li>
                {t("settings.forSupportedAccountTypesChoose")}<strong>{t("settings.personalMicrosoftAccountsOnly")}</strong>
                {t("settings.choosingAnOrganizationalDirectoryYields")}
              </li>
              <li>
                {t("settings.forTheRedirectUriPlatform")} <strong>{t("settings.mobileAndDesktopApplications")}</strong>{t("settings.andSetTheValueTo")}
                <code className="selectable"> http://localhost </code>{t("common.punctPeriod")}
              </li>
              <li>
                {t("settings.onTheAuthenticationPageEnable")} <strong>{t("settings.allowPublicClientFlows")}</strong>{t("settings.otherwiseYouLlGetAadsts7000218")}
              </li>
              <li>
                {t("settings.copyTheApplicationClientId")}
              </li>
              <li>
                <strong>{t("settings.applyForAndPassThe")}</strong>{t("settings.thisIsTheRealGate")}
                <code>XboxLive.signin</code> {t("settings.willItApplyToYour")}
              </li>
            </ol>
            <div className="settings-actions">
              <Button
                variant="text"
                icon="external"
                onClick={() => void openExternalUrl("https://developer.microsoft.com/games/publish")}
              >
                {t("settings.xboxDeveloperProgram")}
              </Button>
              <Button
                variant="text"
                icon="external"
                onClick={() => void openExternalUrl("https://aka.ms/AppRegInfo")}
              >
                {t("settings.appRegistrationHelpAppreginfo")}
              </Button>
              <Button
                variant="text"
                icon="external"
                onClick={() => void openExternalUrl("https://portal.azure.com")}
              >
                {t("settings.azurePortal")}
              </Button>
            </div>
          </>
        )}

        <p className="settings-help">
          {t("settings.theOldApproachWasBlocked", { value: " " })}
          <code className="mono">DENDRITE_MS_CLIENT_ID</code>{t("common.punctPeriod")}
        </p>
      </Card>
    </div>
  );
}
