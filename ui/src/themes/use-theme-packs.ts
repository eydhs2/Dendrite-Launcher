/**
 * 外观资源包的界面状态（列表 / 导入 / 启用 / 删除 / 导出）。
 * ---------------------------------------------------------------------------
 * 职责边界：
 *   · Rust 负责「选择文件 + 安全解压 + 写配置目录 + 导出 zip」；
 *   · 前端负责「声明式清单校验 + 启用后对比度闸门 + 列表状态」。
 *
 * 启用一个包的顺序很重要：
 *   1. 把包变量拆成「设置轴补丁」（圆角/密度/字号/Mica 模糊）与「运行时变量」；
 *   2. 一次性写进 Appearance（内置包附带推荐设置：Fluent Light 切浅色、
 *      Performance 开性能模式）；
 *   3. **等两帧让 CSS 变量与 data-scheme 落地**，再量一次实际对比度；
 *      不达标就整体回退并给出具体原因（正文/卡片多少:1）。
 * 这样「换主题后对比度仍达标」是运行时保证，而不只是设计时的承诺。
 */

import { useCallback, useEffect, useMemo, useState } from "react";
import {
  deleteThemePack,
  exportThemePack,
  importThemePack,
  listThemePacks,
  pickFile,
} from "../api";
import { t } from "../i18n";
import {
  DEFAULT_SEED,
  deriveAccent,
  useTheme,
  type Appearance,
} from "../theme";
import { builtinPackModels, DEFAULT_THEME_PACK_ID } from "./builtin";
import { buildExportManifest, packPreviewStyle, splitPackVars } from "./library";
import {
  checkAssetPath,
  checkContrastPairs,
  checkThemeVar,
  type ThemeError,
} from "./manifest";
import { fromThemePackDto, type ThemePackModel } from "./types";

/** 启用后必须满足的对令牌对比度（与 ui-check 的 CONTRAST_CHECK 同阈值）。 */
function measureAppliedContrast(): ThemeError | null {
  const style = getComputedStyle(document.documentElement);
  const read = (name: string) => style.getPropertyValue(name).trim();
  return checkContrastPairs([
    { label: "正文/画布", foreground: read("--ds-text"), background: read("--ds-canvas"), min: 4.5 },
    {
      label: "次文字/卡片",
      foreground: read("--ds-text-secondary"),
      background: read("--ds-layer-1"),
      min: 4.5,
    },
    {
      label: "辅助文字/卡片",
      foreground: read("--ds-text-muted"),
      background: read("--ds-layer-1"),
      min: 4.5,
    },
    { label: "描边/卡片", foreground: read("--ds-border"), background: read("--ds-layer-1"), min: 1.2 },
  ]);
}

/** 等两帧：React 写入 → CSS 变量/属性生效 → 再读计算样式。 */
function nextFrames(): Promise<void> {
  return new Promise((resolve) => {
    requestAnimationFrame(() => requestAnimationFrame(() => resolve()));
  });
}

/** 纵深防御：Rust 已校验过，这里再按白名单/路径规则过一遍（浏览器预览没有 Rust）。 */
function validateImportedPack(pack: ThemePackModel): ThemeError | null {
  for (const [name, value] of Object.entries(pack.vars)) {
    const problem = checkThemeVar(name, value);
    if (problem) return problem;
  }
  for (const asset of pack.assets) {
    const problem = checkAssetPath(asset);
    if (problem) return problem;
  }
  return null;
}

export interface ThemePackEnableResult {
  /** 是否启用成功（对比度不足会整体回退） */
  ok: boolean;
  /**
   * 旧包里被忽略的退役缩放轴变量（N5）。非空时调用方要额外给一条非阻断说明：
   * "已启用，但包里的缩放轴变量已退役、未应用"——不阻止启用，也不静默。
   */
  ignoredRetiredVars: string[];
}

export interface ThemePacksApi {
  /** 内置 4 个 + 已导入包（按内置在前、导入按安装时间倒序） */
  packs: ThemePackModel[];
  loading: boolean;
  busy: boolean;
  error: ThemeError | null;
  activePackId: string;
  clearError: () => void;
  reload: () => void;
  /** 启用：返回是否成功（对比度不足会回退）与旧包被忽略的退役轴 */
  enable: (pack: ThemePackModel) => Promise<ThemePackEnableResult>;
  remove: (pack: ThemePackModel) => Promise<boolean>;
  /** 选择并导入文件；成功返回包模型，取消返回 null，失败时 error 有值 */
  importFromFile: () => Promise<ThemePackModel | null>;
  /** 导出当前外观；返回保存路径，取消返回 null */
  exportCurrent: () => Promise<string | null>;
  /** 列表缩略图样式（按包声明颜色合成） */
  previewStyle: (
    pack: ThemePackModel,
    scheme: "light" | "dark",
  ) => { backgroundColor: string; boxShadow: string };
}

export function useThemePacks(): ThemePacksApi {
  const { appearance, update, resolvedScheme } = useTheme();
  const [imported, setImported] = useState<ThemePackModel[]>([]);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ThemeError | null>(null);

  const reload = useCallback(() => {
    setLoading(true);
    void listThemePacks()
      .then((list) => {
        setImported(list.map(fromThemePackDto));
      })
      .catch((reason) => {
        // 读不到已导入包不影响内置包与本地外观
        setError({ code: "unreadable", detail: String(reason) });
      })
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => {
    reload();
  }, [reload]);

  const packs = useMemo<ThemePackModel[]>(() => {
    const builtins = builtinPackModels(resolvedScheme, t);
    return [...builtins, ...imported];
  }, [imported, resolvedScheme]);

  const activePackId = appearance.themePackId || DEFAULT_THEME_PACK_ID;

  const enable = useCallback(
    async (pack: ThemePackModel): Promise<ThemePackEnableResult> => {
      const { appearance: packSettings, rest, ignoredRetiredVars } = splitPackVars(pack.vars);
      const previous: Appearance = appearance;
      const scheme = pack.scheme ?? pack.appearance?.scheme;
      const next: Partial<Appearance> = {
        themePackId: pack.id,
        // 内置包的变量按「当前明暗」即时求值（High Contrast 两套色），不存快照；
        // 导入包才会把清单变量存下来。
        themePackVars: pack.source === "imported" ? rest : {},
        themePackScheme: pack.scheme ?? null,
        ...packSettings,
        ...(pack.appearance ?? {}),
      };
      if (scheme) next.scheme = scheme;
      update(next);
      setBusy(true);
      try {
        await nextFrames();
        const contrast = measureAppliedContrast();
        if (contrast) {
          update(previous);
          setError(contrast);
          return { ok: false, ignoredRetiredVars };
        }
        setError(null);
        return { ok: true, ignoredRetiredVars };
      } finally {
        setBusy(false);
      }
    },
    [appearance, update],
  );

  const remove = useCallback(
    async (pack: ThemePackModel): Promise<boolean> => {
      if (pack.source === "builtin") return false;
      setBusy(true);
      setError(null);
      try {
        await deleteThemePack(pack.id);
        // 删除的是当前启用的包 → 回到默认 Graphite，避免界面停在"已删除的包"
        if (pack.id === appearance.themePackId) {
          update({
            themePackId: DEFAULT_THEME_PACK_ID,
            themePackVars: {},
            themePackScheme: null,
          });
        }
        reload();
        return true;
      } catch (reason) {
        setError({ code: "unreadable", detail: String(reason) });
        return false;
      } finally {
        setBusy(false);
      }
    },
    [appearance.themePackId, reload, update],
  );

  const importFromFile = useCallback(async (): Promise<ThemePackModel | null> => {
    setError(null);
    const path = await pickFile(t("themes.importTitle"), ["dendrite-theme"]);
    if (!path) return null;
    setBusy(true);
    try {
      const outcome = await importThemePack(path);
      if (!outcome.ok || !outcome.pack) {
        setError({
          // Rust 的 code 是 ThemeErrorCode 字符串；未知码在 error-text 里兜底
          code: (outcome.error?.code ?? "unreadable") as ThemeError["code"],
          field: outcome.error?.field ?? undefined,
          detail: outcome.error?.detail ?? path,
        });
        return null;
      }
      const pack = fromThemePackDto(outcome.pack);
      const problem = validateImportedPack(pack);
      if (problem) {
        setError(problem);
        return null;
      }
      reload();
      return pack;
    } catch (reason) {
      setError({ code: "unreadable", detail: String(reason) });
      return null;
    } finally {
      setBusy(false);
    }
  }, [reload]);

  const exportCurrent = useCallback(async (): Promise<string | null> => {
    setError(null);
    setBusy(true);
    try {
      const scheme = resolvedScheme;
      const accent =
        appearance.colorSource === "system" ||
        appearance.seed.toLowerCase() === DEFAULT_SEED.toLowerCase()
          ? null
          : deriveAccent(appearance.seed, scheme);
      const manifest = buildExportManifest({
        scheme,
        seed: appearance.seed,
        defaultSeed: DEFAULT_SEED,
        accent: accent
          ? {
              "--ds-accent": accent.accent,
              "--ds-accent-fill": accent.accentFill,
              "--ds-accent-hover": accent.accentHover,
              "--ds-accent-pressed": accent.accentPressed,
              "--ds-accent-text": accent.accentText,
              "--ds-on-accent": accent.onAccent,
            }
          : null,
        micaBlur: appearance.micaBlur,
        acrylic: appearance.acrylic,
        elevation: appearance.elevation,
        performanceMode: appearance.performanceMode,
      });
      const active = imported.find((item) => item.id === appearance.themePackId);
      const saved = await exportThemePack(
        JSON.stringify(manifest, null, 2),
        active?.previewPath ?? null,
      );
      return saved;
    } catch (reason) {
      setError({ code: "unreadable", detail: String(reason) });
      return null;
    } finally {
      setBusy(false);
    }
  }, [appearance, imported, resolvedScheme]);

  const previewStyle = useCallback(
    (pack: ThemePackModel, scheme: "light" | "dark") => packPreviewStyle(pack, scheme),
    [],
  );

  return {
    packs,
    loading,
    busy,
    error,
    activePackId,
    clearError: () => setError(null),
    reload,
    enable,
    remove,
    importFromFile,
    exportCurrent,
    previewStyle,
  };
}
