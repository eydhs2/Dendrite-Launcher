import { useState } from "react";
import { resolveFileUrl } from "./theme";
import { t } from "./i18n";
import grass from "./assets/instance-icons/grass.png";
import forge from "./assets/instance-icons/forge.png";
import fabric from "./assets/instance-icons/fabric.png";
import neoforge from "./assets/instance-icons/neoforge.png";
import quilt from "./assets/instance-icons/quilt.png";
import optifine from "./assets/instance-icons/optifine.png";
import legacyfabric from "./assets/instance-icons/legacyfabric.png";
import cleanroom from "./assets/instance-icons/cleanroom.png";
import chicken from "./assets/instance-icons/chicken.png";
import command from "./assets/instance-icons/command.png";
import craftTable from "./assets/instance-icons/craft_table.png";

/** 本地HMCL原始材质资源，来源与许可证保留在 assets/instance-icons 中。
 * Core gRPC提供只读PNG Base64。前端默认资源用于兼容旧Core、坏图和浏览器预览。
 * iconPath仅用于尚未保存的图标选择预览；列表不再依赖asset协议访问本地路径。
 */
export const DEFAULT_INSTANCE_ICONS: Record<string, string> = {
  grass, vanilla: grass, forge, fabric, neoforge, quilt, optifine,
  legacyfabric, cleanroom, liteloader: chicken, chicken,
  command, craft_table: craftTable,
};
const LOADER_LABEL: Record<string, string> = {
  fabric: "F", forge: "FG", neoforge: "NF", quilt: "Q",
  legacyfabric: "LF", liteloader: "LL", optifine: "OF", cleanroom: "CR",
  forbric: "FB", morrow: "MR",
};
export function loaderBadge(loader: string): string {
  if (loader === "vanilla") return t("api.loaderVanilla");
  return LOADER_LABEL[loader] ?? (loader ? loader.slice(0, 2).toUpperCase() : "?");
}
interface InstanceIconProps {
  loader: string;
  gameVersion: string;
  /** 只读：Core已经验证并编码的完整PNG data URL。 */
  iconDataUrl?: string;
  defaultIconKey?: string;
  /** 只用于编辑器的未保存预览，不是列表的图标来源。 */
  iconPath?: string;
  seed?: string;
  size?: number;
  className?: string;
}
export function InstanceIcon({ loader, gameVersion, iconDataUrl, defaultIconKey,
  iconPath, size = 40, className = "" }: InstanceIconProps) {
  const [failedUrls, setFailedUrls] = useState<string[]>([]);
  const preferred = /^data:image\/png;base64,[A-Za-z0-9+/=]+$/.test(iconDataUrl ?? "")
    ? iconDataUrl! : iconPath ? resolveFileUrl(iconPath) : "";
  const fallback = DEFAULT_INSTANCE_ICONS[defaultIconKey || loader] || grass;
  const src = [preferred, fallback, grass].find(url => url && !failedUrls.includes(url)) || grass;
  return <span className={`instance-icon has-image${className ? ` ${className}` : ""}`}
    style={{ width: size, height: size, ["--icon-size" as string]: `${size}px` }}
    title={`${gameVersion}${loader !== "vanilla" ? ` · ${loader}` : ""}`}>
    <img key={src} src={src}
      alt={loader === "vanilla"
        ? t("common.vanillaGrassIcon")
        : t("common.instanceIconAlt", { loader })}
      draggable={false} onError={() => setFailedUrls(urls => urls.includes(src) ? urls : [...urls, src])} />
  </span>;
}
