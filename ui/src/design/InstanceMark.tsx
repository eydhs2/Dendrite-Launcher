import type { Instance } from "../api";
import { InstanceIcon } from "../InstanceIcon";
import { t } from "../i18n";

/**
 * 实例图标位（跨页面复用：实例列表 / 详情抽屉 / 主页当前实例卡 / 最近实例行）。
 *
 * 数据契约（P0-B · task-21）：`iconSource === "version"` 表示**没有真实图标**——
 * 扫描器只是拿旧字段回了个 grass 兼容值。此时必须画「版本色块 + 首字母」，
 * 拿 grass 当图标等于欺骗用户「这是这个实例的图标」。
 *
 * 其余来源（userCustom / directory / loader / 旧 Core 缺省）走 InstanceIcon
 * （真实 PNG Base64；旧 Core 兼容 grass 兜底）。
 */

/** 版本色块的色相：按加载器区分，不伪造加载器图标。 */
const LOADER_TONE: Record<string, string> = {
  vanilla: "grass",
  fabric: "fabric",
  forge: "forge",
  neoforge: "neoforge",
  quilt: "quilt",
  legacyfabric: "legacy",
  optifine: "optifine",
  liteloader: "chicken",
};

/** 版本色块里的首字母：优先版本目录名，其次游戏版本，最后实例名。 */
export function instanceIconInitial(instance: Instance): string {
  const source = instance.versionId || instance.gameVersion || instance.name;
  const match = source.match(/[a-z0-9]/i);
  return (match?.[0] ?? "?").toUpperCase();
}

/** 叠加层引用的版本已不在当前游戏目录（或旧字段版本缺失）。 */
export function instanceIsMissing(instance: Instance): boolean {
  return instance.availability === "missing" || instance.versionInstalled === false;
}

/** 纯扫描条目（没有叠加层配置）：改设置时 Core 懒建叠加层。 */
export function instanceIsScanOnly(instance: Instance): boolean {
  return instance.hasOverlay === false;
}

export interface InstanceMarkProps {
  instance: Instance;
  /** 边长（px）：20 / 32 / 40 / 64 */
  size: number;
}

export function InstanceMark({ instance, size }: InstanceMarkProps) {
  if ((instance.iconSource ?? "unknown") === "version") {
    // 原版（Minecraft）没有真实图标时用经典草方块：草方块是游戏本身的通用图标，
    // 不算"伪造实例图标"（用户明确要求原版默认显示草方块）。其它加载器仍画版本色块，
    // 拿草方块冒充 Fabric/Forge 才是欺骗。
    if (instance.loader === "vanilla") {
      return (
        <InstanceIcon
          loader="vanilla"
          gameVersion={instance.gameVersion}
          iconDataUrl={undefined}
          defaultIconKey="grass"
          seed={instance.instanceId}
          size={size}
        />
      );
    }
    return (
      <span
        className={`instance-icon-version tone-${LOADER_TONE[instance.loader] ?? "other"}`}
        style={{
          width: size,
          height: size,
          fontSize: Math.max(11, Math.round(size * 0.4)),
        }}
        title={t("instances.drawerIconVersion")}
        aria-hidden="true"
      >
        {instanceIconInitial(instance)}
      </span>
    );
  }
  return (
    <InstanceIcon
      loader={instance.loader}
      gameVersion={instance.gameVersion}
      iconDataUrl={instance.iconDataUrl}
      defaultIconKey={instance.defaultIconKey}
      seed={instance.instanceId}
      size={size}
    />
  );
}
