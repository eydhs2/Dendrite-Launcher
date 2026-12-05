import { useId } from "react";
import markSvg from "./assets/brand/dendrite-mark.svg?raw";
import markMonoSvg from "./assets/brand/dendrite-mark-mono.svg?raw";

/**
 * 品牌标记（Dendrite Launcher）。
 *
 * 直接内联 `assets/brand/*.svg` 的矢量资产，不在组件里另抄一份几何——
 * 应用图标（ui/src-tauri/icons）也是从同一份 SVG 构建的（scripts/build-icons.mjs），
 * 抄第二份迟早会漂移。
 *
 * 两个变体：
 *  · `color` = dendrite-mark.svg：草方块绿底板 + 深板岩墨树突，用于标题栏 / 关于页 /
 *    空态大图。这是「物品的颜色」，**不要**放在 accent 底色上，也不要改成青绿。
 *  · `mono`  = dendrite-mark-mono.svg：只有树突，`currentColor`，用于必须跟随文字色的
 *    场合（水印、单色印刷、深/浅底自适应）。
 *
 * 尺寸由调用处给（14–64），SVG 本身按 16 单位栅格绘制，缩放任意倍率都锐利。
 */
export type LogoVariant = "color" | "mono";

interface LogoProps {
  /** 外框尺寸（px）。默认 24。 */
  size?: number;
  /** color = 品牌底板；mono = currentColor 单色 */
  variant?: LogoVariant;
  className?: string;
}

/**
 * 清理内联 SVG：
 *  · 去掉 XML 注释（避免每个 Logo 往 DOM 里塞一段说明）；
 *  · 把 clipPath 的 id 变成唯一（同页多个标记不会互相抢定义）；
 *  · 去掉内层 title / aria 关系（语义由外层 span 的 role=img + aria-label 承担）。
 */
function inlineMarkup(raw: string, uid: string): string {
  const clipId = `dendrite-mark-clip-${uid}`;
  return raw
    .replace(/<!--[\s\S]*?-->/g, "")
    .replace(/\s+role="img"/g, "")
    .replace(/aria-labelledby="[^"]*"/g, "")
    .replace(/<title[^>]*>[\s\S]*?<\/title>/g, "")
    .replace(/id="dendrite-mark-clip"/g, `id="${clipId}"`)
    .replace(/url\(#dendrite-mark-clip\)/g, `url(#${clipId})`)
    .replace(/\s+xmlns="http:\/\/www\.w3\.org\/2000\/svg"/g, "");
}

export function Logo({ size = 24, variant = "color", className = "" }: LogoProps) {
  const uid = useId().replace(/[^a-zA-Z0-9_-]/g, "");
  const markup = inlineMarkup(variant === "mono" ? markMonoSvg : markSvg, uid);

  return (
    <span
      role="img"
      aria-label="Dendrite Launcher"
      className={`logo-svg logo-${variant}${className ? ` ${className}` : ""}`}
      style={{ width: size, height: size }}
      dangerouslySetInnerHTML={{ __html: markup }}
    />
  );
}
