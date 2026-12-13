import { useEffect, useMemo, useState } from "react";
import {
  listLoaderVersions,
  listLoaders,
  peekLoaderVersions,
  type LoaderDescriptor,
  type LoaderVersion,
} from "./api";
import { peek } from "./cache";
import { Icon } from "./icons";
import { Select, Skeleton } from "./ui";
import { t } from "./i18n";

/** 一个加载器在当前 MC 版本下的可用性。 */
interface Availability {
  /** 这份结果是哪个 MC 版本探测出来的（切换版本后旧结果不能冒充新结果） */
  checkedFor: string;
  /** 可用版本（空 = 这个 MC 版本没有它的版本） */
  versions: LoaderVersion[];
  /** 探测失败原因（网络问题等），仅用于展示 */
  error?: string;
}

/**
 * 加载器清单 + 每个加载器对当前 MC 版本的可用性。
 *
 * 只探测 `installImplemented` 的加载器：没实现的那些（OptiFine / LiteLoader / Forbric / Morrow）
 * 探也没用——它们的版本不是从官方 meta 拿的，界面上如实显示"已收录，暂不支持自动安装"。
 */
export function useLoaderAvailability(minecraftVersion: string) {
  const [catalog, setCatalog] = useState<LoaderDescriptor[] | null>(
    peek<LoaderDescriptor[]>("loaders") ?? null,
  );
  const [availability, setAvailability] = useState<Record<string, Availability>>({});
  /** 手动重试计数：每次 +1 就绕过缓存重新探测一遍（网络抖动后不用重启界面）。 */
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    if (catalog) return;
    let alive = true;
    void listLoaders()
      .then((value) => {
        if (alive) setCatalog(value);
      })
      .catch(() => {
        if (alive) setCatalog([]);
      });
    return () => {
      alive = false;
    };
  }, [catalog]);

  useEffect(() => {
    if (!catalog || !minecraftVersion) return;
    let alive = true;
    const probe = catalog.filter((loader) => loader.installImplemented && loader.id !== "vanilla");
    // 「每次进页面都重新识别」的解药：内存缓存先同步铺上（peek），再让后台请求刷新。
    // 没有缓存也不清空已有列表——继续显示「检测中…」，不会整块白屏。
    setAvailability((current) => {
      const next = { ...current };
      for (const loader of probe) {
        const cached = peekLoaderVersions(minecraftVersion, loader.id);
        if (cached) next[loader.id] = { checkedFor: minecraftVersion, versions: cached };
      }
      return next;
    });
    for (const loader of probe) {
      void listLoaderVersions(minecraftVersion, loader.id, attempt > 0)
        .then((versions) => {
          if (!alive) return;
          setAvailability((current) => ({
            ...current,
            [loader.id]: { checkedFor: minecraftVersion, versions },
          }));
        })
        .catch((error) => {
          if (!alive) return;
          setAvailability((current) => ({
            ...current,
            [loader.id]: { checkedFor: minecraftVersion, versions: [], error: String(error) },
          }));
        });
    }
    return () => {
      alive = false;
    };
  }, [catalog, minecraftVersion, attempt]);

  /** 「原版」永远可选；其余按"这个 MC 版本有没有版本"决定。 */
  const options = useMemo(() => {
    if (!catalog) return [];
    return catalog.map((loader) => {
      const isVanilla = loader.id === "vanilla";
      const state = availability[loader.id];
      // 只认「当前 MC 版本」的结果；否则用内存缓存垫着（同步、不触发请求）
      const fresh = state?.checkedFor === minecraftVersion ? state : undefined;
      const cached = minecraftVersion ? peekLoaderVersions(minecraftVersion, loader.id) : undefined;
      const versions = fresh?.versions ?? cached ?? [];
      const checked = isVanilla || Boolean(fresh) || cached !== undefined;
      const supported = isVanilla || (checked && versions.length > 0);
      return {
        descriptor: loader,
        versions,
        checked,
        supported,
        error: fresh?.error,
        /** 不能选的原因（直接展示给用户） */
        reason: isVanilla
          ? ""
          : !loader.installImplemented
            ? t("loader.listedButAutomaticInstallIsn")
            : fresh?.error
              ? t("loader.checkFailed", { error: fresh.error })
              : checked && versions.length === 0
                ? t("loader.hasNoBuildsForThis", { displayName: loader.displayName })
                : "",
      };
    });
  }, [catalog, availability, minecraftVersion]);

  const retry = () => {
    setAvailability({});
    setAttempt((value) => value + 1);
  };

  return { catalog, options, retry };
}

/**
 * 加载器选择器：原版 + 全部已收录加载器。
 *
 * 已收录但不可用的（版权/停更/未实现）**照样列出来**，只用灰态 + 原因说明——
 * 用户至少知道"这东西我们认，但现在不能用"，而不是在列表里找不到、以为启动器不认识。
 */
export function LoaderPicker({
  minecraftVersion,
  value,
  version,
  onChange,
}: {
  minecraftVersion: string;
  value: string;
  version: string;
  onChange: (loaderId: string, loaderVersion: string) => void;
}) {
  const { options, retry } = useLoaderAvailability(minecraftVersion);
  const [expanded, setExpanded] = useState(true);

  if (options.length === 0) {
    return <Skeleton height={72} />;
  }

  const current = options.find((option) => option.descriptor.id === value) ?? options[0];
  const selectable = options.filter((option) => option.supported && !option.reason);

  return (
    <div className="loader-picker">
      <div className="loader-picker-head">
        <span className="setting-label">{t("loader.gameLoader")}</span>
        <div className="chip-wrap">
          <button
            type="button"
            className="chip chip-action"
            onClick={() => setExpanded((value) => !value)}
          >
            {expanded ? t("loader.collapseSupportedLoaders") : t("loader.loadersSupported", { length: options.length })}
          </button>
          <button type="button" className="chip chip-action" onClick={retry} title={t("loader.reCheckAvailableVersionsBypasses")}>
            {t("loader.reCheck")}
          </button>
        </div>
      </div>

      {expanded ? (
        <div className="loader-grid">
          {options.map((option) => {
            const disabled = !option.supported || Boolean(option.reason);
            const selected = option.descriptor.id === value;
            return (
              <button
                key={option.descriptor.id}
                type="button"
                className={`loader-option${selected ? " selected" : ""}${disabled ? " disabled" : ""}`}
                disabled={disabled}
                title={option.descriptor.caveats.join(t("common.punctSemicolon")) || option.descriptor.installNotes}
                onClick={() => {
                  const first = option.versions[0]?.version ?? "";
                  onChange(option.descriptor.id, first);
                }}
              >
                <span className="loader-option-name">{option.descriptor.displayName}</span>
                <span className="loader-option-state">
                  {option.reason
                    ? option.reason
                    : option.descriptor.id === "vanilla"
                      // 原版（Minecraft）没有"加载器版本"这个维度：游戏版本本身就在左边选，
                      // 之前这里落到 versions.length 会显示成「0 个版本」，用户看到会以为坏了。
                      ? t("loader.bundledWithGameVersion")
                      : option.checked
                        ? t("loader.versions", { length: option.versions.length })
                        : t("loader.checking")}
                </span>
                {selected && <Icon name="check" size={14} />}
              </button>
            );
          })}
        </div>
      ) : (
        <div className="chip-wrap">
          {selectable.map((option) => (
            <button
              key={option.descriptor.id}
              type="button"
              className={`chip${option.descriptor.id === value ? " chip-primary" : " chip-action"}`}
              onClick={() => onChange(option.descriptor.id, option.versions[0]?.version ?? "")}
            >
              {option.descriptor.displayName}
            </button>
          ))}
        </div>
      )}

      {value !== "vanilla" && current.versions.length > 0 && (
        <Select
          label={t("loader.version", { displayName: current.descriptor.displayName })}
          value={version || current.versions[0].version}
          onChange={(event) => onChange(value, event.target.value)}
        >
          {current.versions.map((item) => (
            <option key={item.version} value={item.version}>
              {item.version}
              {item.isRecommended ? t("loader.recommended") : ""}
              {item.note ? ` · ${item.note}` : ""}
            </option>
          ))}
        </Select>
      )}

      {value !== "vanilla" && current.descriptor.caveats.length > 0 && (
        <p className="muted loader-caveats">
          {current.descriptor.caveats.map((caveat) => (
            <span key={caveat}>· {caveat}</span>
          ))}
        </p>
      )}
    </div>
  );
}
