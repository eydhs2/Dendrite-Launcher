/**
 * 独立 Canvas 伪 3D 头像：正面、玩家自身左侧（画面右边）、顶部。
 * 仅参考本地 HMCL 的视觉约定，没有复制 Java/JavaFX 业务实现：
 * TexturesLoader.java:250–268：双层与最近邻；SkinCanvas.java:34：外层 9/8；
 * SkinMultipleCubes.java:117–151：纹理面布局。
 * 注意：HMCL 二维 Avatar 仅绘正脸；本文件的仿射投影是独立实现。
 */
import { useEffect, useRef } from "react";
import steveTexture from "./assets/skins/steve.png";
import { t } from "./i18n";

type HeadFace = "top" | "left" | "front";
export const HEAD_UV = {
  base: { front: [8, 8], left: [16, 8], top: [8, 0] },
  overlay: { front: [40, 8], left: [48, 8], top: [40, 0] },
} as const;
const FACE_ORDER: HeadFace[] = ["top", "left", "front"];
const SHADE = { front: 0, top: 0.06, left: 0.24 } as const;
// 正交相机：Y轴30°、X轴20°。正脸自身也倾斜，不再是正方形平贴。
const YAW = Math.PI / 6;
const PITCH = Math.PI / 9;
const AXIS_X = [Math.cos(YAW), Math.sin(YAW) * Math.sin(PITCH)] as const;
const AXIS_Y = [0, Math.cos(PITCH)] as const;
const AXIS_Z = [Math.sin(YAW), -Math.cos(YAW) * Math.sin(PITCH)] as const;

/** 支持标准、旧式和整数倍高清皮肤；头部 UV 都按宽度/64缩放。 */
export function isValidHeadSkin(width: number, height: number): boolean {
  return Number.isInteger(width / 64) && width >= 64 &&
    (height === width || height === width / 2);
}

let cachedSkin: HTMLCanvasElement | null = null;
function defaultSkin(): HTMLCanvasElement {
  if (cachedSkin) return cachedSkin;
  const skin = document.createElement("canvas");
  skin.width = skin.height = 64;
  const g = skin.getContext("2d")!;
  const hair = "#3b2a1a", face = "#c8996c";
  for (const x of [0, 8, 16, 24]) {
    g.fillStyle = face;
    g.fillRect(x, 8, 8, 8);
    g.fillStyle = hair;
    g.fillRect(x, 8, 8, x === 8 ? 2 : 3);
  }
  g.fillStyle = hair;
  g.fillRect(8, 0, 8, 8);
  g.fillStyle = "#fff";
  g.fillRect(9, 12, 1, 1);
  g.fillRect(14, 12, 1, 1);
  g.fillStyle = "#4a3f8f";
  g.fillRect(10, 12, 1, 1);
  g.fillRect(13, 12, 1, 1);
  g.fillStyle = "#8a5a3e";
  g.fillRect(11, 13, 2, 1);
  g.fillStyle = "#5a3825";
  g.fillRect(11, 14, 2, 1);
  // 自绘默认外层，透明脸颊和额前发饰可看出内外层厚度。
  g.fillStyle = hair;
  g.fillRect(40, 0, 8, 8);
  g.fillRect(40, 8, 8, 1);
  g.fillRect(40, 9, 1, 3);
  g.fillRect(47, 9, 1, 3);
  g.fillRect(48, 8, 8, 2);
  cachedSkin = skin;
  return skin;
}

/**
 * 画布已按 DPR 建好，本函数使用物理像素尺寸。外层宽9、内层宽8。
 * 同一中心下，将立方体三个轴按 yaw=30° / pitch=20° 投影。
 * 正面横边向右下，纵边竖直，顶面与侧面互相接缝：不是正脸加阴影。
 * 顶面V轴从后到前，侧面U轴从前到后；配饰坐标统一+32X。
 * 预留6%安全边距，避免帽子越界；膨胀只在几何投影中做一次。
 */
export function renderHead(
  ctx: CanvasRenderingContext2D,
  skin: CanvasImageSource,
  sourceWidth: number,
  size: number,
  overlay = true,
): void {
  const sourceScale = sourceWidth / 64;
  const extentX = AXIS_X[0] + AXIS_Z[0];
  const extentY = AXIS_X[1] + AXIS_Y[1] - AXIS_Z[1];
  const unit = size * 0.88 / (9 * Math.max(extentX, extentY));
  ctx.save();
  ctx.setTransform(1, 0, 0, 1, 0, 0);
  ctx.clearRect(0, 0, size, size);
  ctx.imageSmoothingEnabled = false;
  const tile = document.createElement("canvas");
  tile.width = tile.height = 8 * sourceScale;
  const tileCtx = tile.getContext("2d")!;

  for (const layer of overlay ? ["base", "overlay"] as const : ["base"] as const) {
    const span = layer === "base" ? 8 : 9;
    const pixel = unit * span / tile.width;
    const half = unit * span / 2;
    for (const face of FACE_ORDER) {
      const [x, y] = HEAD_UV[layer][face];
      tileCtx.clearRect(0, 0, tile.width, tile.height);
      tileCtx.globalCompositeOperation = "source-over";
      tileCtx.imageSmoothingEnabled = false;
      tileCtx.drawImage(skin, x * sourceScale, y * sourceScale,
        tile.width, tile.height, 0, 0, tile.width, tile.height);
      // 在裁出的面上 source-atop 明暗，透明/半透明配饰不变成实色方块。
      tileCtx.globalCompositeOperation = "source-atop";
      tileCtx.fillStyle = `rgba(0,0,0,${SHADE[face]})`;
      tileCtx.fillRect(0, 0, tile.width, tile.height);
      tileCtx.globalCompositeOperation = "source-over";

      const project = (x: number, y: number, z: number) => [
        size / 2 + half * (AXIS_X[0] * x + AXIS_Z[0] * z),
        size / 2 + half * (AXIS_X[1] * x + AXIS_Y[1] * y + AXIS_Z[1] * z),
      ] as const;
      if (face === "front") {
        const [tx, ty] = project(-1, -1, -1);
        ctx.setTransform(pixel * AXIS_X[0], pixel * AXIS_X[1],
          0, pixel * AXIS_Y[1], tx, ty);
      } else if (face === "left") {
        const [tx, ty] = project(1, -1, -1);
        ctx.setTransform(pixel * AXIS_Z[0], pixel * AXIS_Z[1],
          0, pixel * AXIS_Y[1], tx, ty);
      } else {
        const [tx, ty] = project(-1, -1, 1);
        ctx.setTransform(pixel * AXIS_X[0], pixel * AXIS_X[1],
          -pixel * AXIS_Z[0], -pixel * AXIS_Z[1], tx, ty);
      }
      ctx.drawImage(tile, 0, 0);
    }
  }
  ctx.restore();
}

interface PlayerHeadProps {
  size?: number;
  className?: string;
  /** 完整皮肤 PNG，支持64×64 / 64×32及整数倍高清；不是已裁剪头像。 */
  skinUrl?: string;
  overlay?: boolean;
}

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
    image.onload = draw;
    // 真实皮肤失败/尺寸非法时再尝试本地Steve材质；加载期间保持占位。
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

  return <canvas ref={canvasRef} className={className}
    style={{ width: size, height: size, display: "block" }}
    role="img" aria-label={t("common.playerAvatar")} />;
}
