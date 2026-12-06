/**
 * 2D 平面头像（用户规格：二维平面 + 轻微阴影）。
 * ---------------------------------------------------------------------------
 * 来源：皮肤 64×64 头部的**正脸** 8×8 区域 + 帽子层（overlay）8×8，最近邻放大。
 * 不做任何 3D / 透视投影：上一版是「正脸 + 顶面 + 侧面」的伪立体头，用户在
 * 「账户移入侧栏」时明确要 HMCL 式二维头像（平面、像素块、轻微阴影由外层容器给）。
 *
 * 只把本地 HMCL 的二维视觉约定当作行为参照（头部 UV、帽子层叠在头上），
 * 没有复制其 Java/JavaFX 代码或美术资源（HMCL 为 GPL-3.0）。
 */
import { useEffect, useRef } from "react";
import steveTexture from "./assets/skins/steve.png";
import { t } from "./i18n";

/**
 * 头部 UV（64×64 标准皮肤布局）：基础层正脸在 (8,8)，帽子层正脸在 (40,8)。
 * 旧版 64×32 皮肤沿用同一组 UV（头部区块在两个版本里位置一致）。
 */
export const HEAD_UV = {
  base: { front: [8, 8] },
  overlay: { front: [40, 8] },
} as const;

/** 支持标准 64×64、旧式 64×32 与整数倍高清皮肤（UV 按宽度/64 缩放）。 */
export function isValidHeadSkin(width: number, height: number): boolean {
  return Number.isInteger(width / 64) && width >= 64 &&
    (height === width || height === width / 2);
}

/**
 * 无皮肤 URL 时的内置默认皮肤：手绘 64×64 的 Steve 风正脸 + 帽子层。
 * 不依赖网络；未登录、切换账户、错误地址时也不会闪空白。
 */
let cachedSkin: HTMLCanvasElement | null = null;
function defaultSkin(): HTMLCanvasElement {
  if (cachedSkin) return cachedSkin;
  const skin = document.createElement("canvas");
  skin.width = skin.height = 64;
  const g = skin.getContext("2d")!;
  const hair = "#3b2a1a", face = "#c8996c";
  // 基础层正脸 8×8：脸 + 头发 + 眼睛 + 鼻子/嘴（局部坐标 → 头部 UV (8,8)）
  g.fillStyle = face;
  g.fillRect(8, 8, 8, 8);
  g.fillStyle = hair;
  g.fillRect(8, 8, 8, 2);
  g.fillRect(8, 8, 1, 3);
  g.fillRect(15, 8, 1, 3);
  g.fillStyle = "#ffffff";
  g.fillRect(9, 12, 1, 1);
  g.fillRect(14, 12, 1, 1);
  g.fillStyle = "#4a3f8f";
  g.fillRect(10, 12, 1, 1);
  g.fillRect(13, 12, 1, 1);
  g.fillStyle = "#8a5a3e";
  g.fillRect(11, 13, 2, 1);
  g.fillStyle = "#5a3825";
  g.fillRect(11, 14, 2, 1);
  // 帽子层正脸 8×8（UV (40,8)）：刘海 + 两侧碎发，其余透明露出下面的脸。
  g.fillStyle = hair;
  g.fillRect(40, 8, 8, 2);
  g.fillRect(40, 10, 1, 2);
  g.fillRect(47, 10, 1, 2);
  cachedSkin = skin;
  return skin;
}

/**
 * 把皮肤的头部正脸画成 2D 平面头像（物理像素尺寸）。
 *
 * - 基础层 8×8 → 画布铺满；帽子层 8×8 叠在同一个矩形上（透明像素不遮挡）；
 * - `imageSmoothingEnabled = false` 做最近邻放大：40px 头像 = 每个皮肤像素 5px，
 *   不产生灰边（对应 CSS 的 image-rendering: pixelated）；
 * - 旧实现会把三个面按 30°/20° 投影，这里只画正脸——画布四角不透明、没有斜边。
 */
export function renderHead(
  ctx: CanvasRenderingContext2D,
  skin: CanvasImageSource,
  sourceWidth: number,
  size: number,
  overlay = true,
): void {
  const scale = sourceWidth / 64;
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.clearRect(0, 0, size, size);
  ctx.imageSmoothingEnabled = false;
  for (const layer of overlay ? ["base", "overlay"] as const : ["base"] as const) {
    const [u, v] = HEAD_UV[layer].front;
    ctx.drawImage(
      skin,
      u * scale,
      v * scale,
      8 * scale,
      8 * scale,
      0,
      0,
      size,
      size,
    );
  }
  ctx.restore();
}

interface PlayerHeadProps {
  size?: number;
  className?: string;
  /** 完整皮肤 PNG，支持 64×64 / 64×32 及整数倍高清；不是已裁剪头像。 */
  skinUrl?: string;
  overlay?: boolean;
}

/**
 * 头像画布（二维平面，40/32/24 三档都用同一实现）。
 * 外层容器负责圆角与阴影（见 design/AccountCard）；这里只保证像素干净。
 */
export function PlayerHead({ size = 40, className, skinUrl, overlay = true }: PlayerHeadProps) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const dpr = Math.min(window.devicePixelRatio || 1, 3);
    const px = Math.max(1, Math.round(size * dpr));
    canvas.width = canvas.height = px;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;
    // 网络加载前即绘制默认头像：切换账户、错误地址都不会闪空白。
    renderHead(ctx, defaultSkin(), 64, px, overlay);
    let cancelled = false;
    const image = new Image();
    image.crossOrigin = "anonymous";
    const draw = () => {
      if (!cancelled && isValidHeadSkin(image.naturalWidth, image.naturalHeight)) {
        renderHead(ctx, image, image.naturalWidth, px, overlay);
      }
    };
    // 真实皮肤失败/尺寸非法时再尝试本地 Steve 材质；加载期间保持占位。
    let fallback = !skinUrl;
    const loadFallback = () => {
      if (cancelled || fallback) return;
      fallback = true;
      image.src = steveTexture;
    };
    image.onload = () => {
      if (isValidHeadSkin(image.naturalWidth, image.naturalHeight)) draw();
      else loadFallback();
    };
    image.onerror = loadFallback;
    image.src = skinUrl || steveTexture;
    return () => { cancelled = true; };
  }, [size, skinUrl, overlay]);

  return (
    <canvas
      ref={canvasRef}
      className={className}
      style={{ width: size, height: size, display: "block", imageRendering: "pixelated" }}
      role="img"
      aria-label={t("common.playerAvatar")}
    />
  );
}
