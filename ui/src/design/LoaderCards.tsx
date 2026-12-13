import { IconButton, Select, Skeleton } from "../ui";
import { useLoaderAvailability } from "../LoaderPicker";
import { LoaderMark } from "./LoaderMark";
import { OptionCard } from "./OptionCard";
import { t } from "../i18n";

/**
 * LoaderCards —— 加载器选择的卡片网格（R8 P0-6）。
 *
 * 数据来自 `useLoaderAvailability`（LoaderPicker.tsx 的 hook）：加载器目录 +
 * 当前 MC 版本下每个加载器的可用版本；这里只负责**卡片形态**：
 *   宽容器（安装页右栏）：180×126 卡片、auto-fill 网格、gap 16；
 *   窄容器（下载页右栏）：容器 CSS 收成 3×2 / 2×3 紧凑卡，仍是同一语言。
 *
 * 状态写在卡片里（未安装 / N 个版本 / 该加载器没有此 MC 版本的发布 / 检测中…）；
 * 互斥选择 = 选中一张卡（accent 边框 + soft 底 + 勾），安装永远只有 dock 一个主按钮。
 */
export function LoaderCards({
  minecraftVersion,
  value,
  version,
  onChange,
  header = true,
}: {
  minecraftVersion: string;
  value: string;
  version: string;
  onChange: (loaderId: string, loaderVersion: string) => void;
  /** 是否渲染「游戏加载器 + 重新检测」标题行（下载页右栏已有分区标签，可关） */
  header?: boolean;
}) {
  const { options, retry } = useLoaderAvailability(minecraftVersion);

  if (options.length === 0) {
    return (
      <div className="loader-picker">
        <Skeleton height={126} />
      </div>
    );
  }

  const current = options.find((option) => option.descriptor.id === value) ?? options[0];

  return (
    <div className="loader-picker">
      {header && (
        <div className="loader-picker-head">
          <span className="loader-picker-title">{t("loader.gameLoader")}</span>
          <IconButton
            icon="refresh"
            label={t("loader.reCheckAvailableVersionsBypasses")}
            size={16}
            onClick={retry}
          />
        </div>
      )}

      <div className="loader-grid" role="group" aria-label={t("loader.gameLoader")}>
        {options.map((option) => {
          const disabled = !option.supported || Boolean(option.reason);
          const selected = option.descriptor.id === value;
          const state = option.reason
            ? option.reason
            : option.descriptor.id === "vanilla"
              ? // 原版没有「加载器版本」这一维度：游戏版本本身就在左侧/上方选
                t("loader.bundledWithGameVersion")
              : option.checked
                ? t("loader.versions", { length: option.versions.length })
                : t("loader.checking");
          return (
            <OptionCard
              key={option.descriptor.id}
              className="loader-option"
              icon={
                <LoaderMark
                  loaderId={option.descriptor.id}
                  displayName={option.descriptor.displayName}
                />
              }
              label={option.descriptor.displayName}
              state={state}
              selected={selected}
              disabled={disabled}
              title={
                option.descriptor.caveats.join(t("common.punctSemicolon")) ||
                option.descriptor.installNotes ||
                undefined
              }
              onClick={() => onChange(option.descriptor.id, option.versions[0]?.version ?? "")}
            />
          );
        })}
      </div>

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
    </div>
  );
}
