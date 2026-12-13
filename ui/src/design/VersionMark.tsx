/**
 * VersionMark —— 版本列表行的 32px 语义图标（R8 P0-3 / 报告 P1-6 的 32 图标列）。
 *
 * 为什么不用 SVG / 图片：我们没有 Mojang 的方块贴图（版权），也不该伪造加载器 Logo。
 * 这里用**纯 CSS 像素块**（同一色相的低饱和底 + 8px 棋盘格纹理 + 顶部一条亮带）
 * 给「正式版 / 快照 / 旧版 / 已失传」四类一个一眼可分的色块语言——它是分类编码，
 * 不是品牌素材，不复制 HMCL 的 grass.png / command_block.png。
 *
 * 尺寸固定 32（列表行前导图标），内部纹理用 8px 网格（32 的整数分之一），
 * 深/浅两套都从 --ds-* 令牌派生，不新增色值。
 */
export type VersionTone = "release" | "snapshot" | "legacy" | "lost";

export function versionToneOf(version: {
  lost?: boolean;
  era?: string;
  kind?: string;
}): VersionTone {
  if (version.lost) return "lost";
  if (version.era !== undefined && version.era !== "") return "legacy";
  if (version.kind === "release") return "release";
  if (version.kind === "snapshot") return "snapshot";
  return "legacy";
}

export function VersionMark({
  tone,
  size = 32,
  title,
}: {
  tone: VersionTone;
  /** 边长：列表行 32；不传则用 CSS 默认 32 */
  size?: number;
  title?: string;
}) {
  return (
    <span
      className={`version-mark tone-${tone}`}
      style={size !== 32 ? { width: size, height: size } : undefined}
      title={title}
      aria-hidden="true"
    />
  );
}
