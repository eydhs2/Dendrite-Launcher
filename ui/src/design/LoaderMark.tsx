/**
 * LoaderMark —— 加载器选项的 32px 语义章（R8 P0-6 卡片图标位）。
 *
 * 我们没有、也不应该伪造各加载器的官方 Logo（品牌素材版权）。这里用
 * 「首字母章 + 加载器语义色相」做可辨识的编码：Vanilla/Fabric/Forge/NeoForge/
 * Quilt/LegacyFabric/LiteLoader/OptiFine 各有固定色相与 1–2 字母，配合卡片里的
 * 完整名称与状态句，做到「图标先说话、文字再确认」。
 *
 * 颜色只从 --ds-* 语义令牌派生（同色相低饱和底 + 边框），不新增色值。
 */
export const LOADER_TONES: Record<string, string> = {
  vanilla: "grass",
  fabric: "fabric",
  forge: "forge",
  neoforge: "neoforge",
  quilt: "quilt",
  legacyfabric: "legacy",
  liteloader: "chicken",
  optifine: "optifine",
};

/** 固定缩写：按加载器 id 映射，避免 Fabric/Forge 都变成 "F"。 */
const LOADER_MONOGRAMS: Record<string, string> = {
  vanilla: "MC",
  fabric: "Fa",
  forge: "Fo",
  neoforge: "NF",
  quilt: "Qu",
  legacyfabric: "LF",
  liteloader: "LL",
  optifine: "OF",
};

export function loaderMonogram(loaderId: string, fallback = "?"): string {
  return LOADER_MONOGRAMS[loaderId] ?? fallback.slice(0, 2).toUpperCase();
}

export function loaderTone(loaderId: string): string {
  return LOADER_TONES[loaderId] ?? "other";
}

export function LoaderMark({
  loaderId,
  displayName,
  size = 32,
}: {
  loaderId: string;
  displayName: string;
  size?: number;
}) {
  return (
    <span
      className={`loader-mark tone-${loaderTone(loaderId)}`}
      style={size !== 32 ? { width: size, height: size } : undefined}
      aria-hidden="true"
    >
      {loaderMonogram(loaderId, displayName)}
    </span>
  );
}
