#!/usr/bin/env node
// =============================================================================
//  Dendrite Launcher 品牌图标构建
//
//  唯一矢量源：ui/src/assets/brand/dendrite-mark.svg（16×16 栅格上画的标志）
//  产物：
//    ui/src-tauri/icons/icon.ico      多尺寸 ICO（16/24/32/48/64/128/256，内嵌 PNG 数据块）
//    ui/src-tauri/icons/icon.png      1024×1024 应用图标（圆角底板 + 标志）
//    docs/design/icon/*.png           单尺寸导出，便于逐个核对
//    docs/design/icon-preview.png     深/浅底并排预览（256 / 48 / 16 等大并排 + 16px 实际大小）
//
//  为什么用浏览器 CDP 而不是 sharp/resvg：
//    本机没有 sharp；ffmpeg 的构建没有编 librsvg（svg_pipe 只能读动画帧，不能栅格化），
//    所以用本机 Edge/Chrome 的 headless + CDP 按目标像素直接栅格化矢量。
//    每个尺寸都从矢量重新渲染，不做「大图缩小子图」——小尺寸因此不会因二次缩放发糊；
//    渲染时不缩放 DPR、不加后处理，SVG 坐标全部落在整数像素上，16px 是硬像素。
//    ICO 容器按 ICONDIR / ICONDIRENTRY 规范手写（Vista+ 支持内嵌 PNG 数据块）。
//  零第三方依赖：只用 Node 内置模块（fetch / WebSocket / crypto）。
//
//  用法：
//    node scripts/build-icons.mjs                       全量构建（幂等，可反复重跑）
//    node scripts/build-icons.mjs verify                校验产物：PNG 尺寸 / ICO 条目 / SHA-256
//    node scripts/build-icons.mjs render-svg  <svg> <像素> <out.png>
//    node scripts/build-icons.mjs render-html <html> <宽> <高> <out.png>
//    node scripts/build-icons.mjs sheet                只重建预览图（调试用）
// =============================================================================

import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { existsSync } from "node:fs";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import net from "node:net";
import os from "node:os";
import path from "node:path";
import process from "node:process";
import { fileURLToPath, pathToFileURL } from "node:url";

// -----------------------------------------------------------------------------
//  路径与规格
// -----------------------------------------------------------------------------

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const BRAND_DIR = path.join(ROOT, "ui", "src", "assets", "brand");
const TAURI_ICON_DIR = path.join(ROOT, "ui", "src-tauri", "icons");
const EXPORT_DIR = path.join(ROOT, "docs", "design", "icon");
const PREVIEW_PNG = path.join(ROOT, "docs", "design", "icon-preview.png");

const MARK_SVG = path.join(BRAND_DIR, "dendrite-mark.svg");
const MONO_SVG = path.join(BRAND_DIR, "dendrite-mark-mono.svg");
const ICON_ICO = path.join(TAURI_ICON_DIR, "icon.ico");
const ICON_PNG = path.join(TAURI_ICON_DIR, "icon.png");

/** ICO 里放哪些尺寸。16/24/32 是 Windows 任务栏与资源管理器的小图标，48/64 是中等，256 是大图标。 */
const ICO_SIZES = [16, 24, 32, 48, 64, 128, 256];
/** 单尺寸导出（docs/design/icon/），多给 512 方便检查中间尺度。 */
const EXPORT_SIZES = [...ICO_SIZES, 512, 1024];

/**
 * 品牌色。与 ui/src/assets/brand/dendrite-mark.svg 头部注释保持一致；
 * 预览图底部的色卡也从这里取，改色只改这一处 + SVG。
 */
const BRAND = {
  grass: "#63B33E", // 草方块绿：方块本体 / 品牌主色
  grassTop: "#77C94A", // 顶面绿：方块顶面高光
  ink: "#12301F", // 深板岩墨：方块上的树突
  signal: "#F2FFF8", // 信号白：深色底上的树突（单色版继承 currentColor）
  diamond: "#4FDCC0", // 钻石青：UI 次级强调色，不进入标志本体
};

const PREVIEW = { width: 1600, height: 770 };

// -----------------------------------------------------------------------------
//  浏览器（Edge/Chrome）发现与 CDP 会话
// -----------------------------------------------------------------------------

const BROWSER_CANDIDATES = [
  "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
  "/usr/bin/microsoft-edge",
  "/usr/bin/google-chrome",
  "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
  "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
];

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function findBrowser() {
  const explicit = process.env.DENDRITE_BROWSER || process.env.SHOT_BROWSER;
  if (explicit) {
    if (!existsSync(explicit)) throw new Error(`DENDRITE_BROWSER 指向的文件不存在：${explicit}`);
    return explicit;
  }
  for (const candidate of BROWSER_CANDIDATES) if (existsSync(candidate)) return candidate;
  throw new Error(
    "找不到 Edge/Chrome。可设环境变量 DENDRITE_BROWSER 指向浏览器可执行文件。",
  );
}

/** 随机挑一个空闲端口：可能和本机其它截图/调试进程并存，不要写死端口。 */
async function pickPort() {
  for (let attempt = 0; attempt < 40; attempt += 1) {
    const port = 9410 + Math.floor(Math.random() * 580);
    const usable = await new Promise((resolve) => {
      const server = net.createServer();
      server.once("error", () => resolve(false));
      server.listen(port, "127.0.0.1", () => server.close(() => resolve(true)));
    });
    if (usable) return port;
  }
  throw new Error("找不到空闲的调试端口");
}

/** 极简 CDP 会话：id → resolve 的请求/响应配对。 */
class Session {
  constructor(socket) {
    this.socket = socket;
    this.nextId = 1;
    this.pending = new Map();
    socket.addEventListener("message", (event) => {
      const message = JSON.parse(event.data);
      if (!message.id || !this.pending.has(message.id)) return;
      const { resolve, reject } = this.pending.get(message.id);
      this.pending.delete(message.id);
      if (message.error) reject(new Error(`CDP 错误：${message.error.message}`));
      else resolve(message.result);
    });
  }

  static async open(url) {
    const socket = new WebSocket(url);
    await new Promise((resolve, reject) => {
      socket.addEventListener("open", resolve, { once: true });
      socket.addEventListener("error", () => reject(new Error("CDP 连接失败")), { once: true });
    });
    return new Session(socket);
  }

  send(method, params = {}) {
    const id = this.nextId;
    this.nextId += 1;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      this.socket.send(JSON.stringify({ id, method, params }));
      setTimeout(() => {
        if (!this.pending.has(id)) return;
        this.pending.delete(id);
        reject(new Error(`CDP 超时：${method}`));
      }, 30000);
    });
  }

  close() {
    this.socket.close();
  }
}

/**
 * 一个 headless 浏览器实例，把本地 HTML（内联 SVG）按精确像素截成 PNG。
 *
 * 关键点：
 *  - `force-device-scale-factor=1` + `deviceScaleFactor: 1`：截图就是 CSS 像素，不跟系统缩放走；
 *  - `setDefaultBackgroundColorOverride` 带 alpha=0：透明的角落保持透明（圆角底板要靠它）；
 *  - 每次导航前先设视口，导航后用 `<meta name="dendrite-render">` 认页，
 *    再等字体/图片就绪 + 两帧 rAF，确保截到的是画完的那一帧。
 */
class Rasterizer {
  constructor(child, session, workDir, port) {
    this.child = child;
    this.session = session;
    this.workDir = workDir;
    this.port = port;
    this.renderId = 0;
  }

  static async launch() {
    const browser = findBrowser();
    const port = await pickPort();
    const workDir = await mkdtemp(path.join(os.tmpdir(), "dendrite-icons-"));
    const profileDir = path.join(workDir, "chrome-profile");
    const child = spawn(
      browser,
      [
        "--headless=new",
        "--disable-gpu",
        "--no-sandbox",
        "--hide-scrollbars",
        "--force-device-scale-factor=1",
        "--disable-background-networking",
        "--disable-component-update",
        "--no-first-run",
        "--user-data-dir=" + profileDir,
        `--remote-debugging-port=${port}`,
        "--window-size=1024,1024",
        "about:blank",
      ],
      { stdio: "ignore" },
    );

    const deadline = Date.now() + 20000;
    let list = null;
    while (Date.now() < deadline) {
      try {
        const response = await fetch(`http://127.0.0.1:${port}/json/list`);
        if (response.ok) {
          const targets = await response.json();
          list = targets.find((item) => item.type === "page");
          if (list) break;
        }
      } catch {
        // 还没起来
      }
      await sleep(150);
    }
    if (!list) {
      try {
        child.kill();
      } catch {
        // 忽略
      }
      throw new Error("等不到 headless 浏览器的调试端口");
    }
    const session = await Session.open(list.webSocketDebuggerUrl);
    await session.send("Page.enable");
    await session.send("Runtime.enable");
    return new Rasterizer(child, session, workDir, port);
  }

  async close() {
    try {
      this.session.close();
    } catch {
      // 忽略
    }
    // Edge 会派生多个子进程，按进程树结束，否则临时 profile 删不掉
    await new Promise((resolve) => {
      const killer = spawn("taskkill", ["/pid", String(this.child.pid), "/T", "/F"], {
        stdio: "ignore",
      });
      killer.once("exit", resolve);
      killer.once("error", resolve);
      setTimeout(resolve, 3000);
    });
    await sleep(200);
    await rm(this.workDir, { recursive: true, force: true }).catch(() => {});
  }

  async writePage(html) {
    this.renderId += 1;
    const id = `render-${this.renderId}`;
    // 给页面打上本次渲染的唯一标记；导航是否落地就靠它认，不靠时间猜
    const tagged = /<meta\s+name="dendrite-render"/i.test(html)
      ? html.replace(
          /(<meta\s+name="dendrite-render"[^>]*?content=")[^"]*(")/i,
          `$1${id}$2`,
        )
      : html.replace(/<!doctype html[^>]*>/i, (markup) => `${markup}<meta name="dendrite-render" content="${id}">`);
    const file = path.join(this.workDir, `page-${this.renderId}.html`);
    await writeFile(file, tagged, "utf8");
    return { file, url: pathToFileURL(file).href, id };
  }

  /** 把一个 HTML 字符串按精确像素截成 PNG，返回 Buffer。transparent 决定有透明底还是画布白。 */
  async renderHtml(html, width, height, transparent = false) {
    const { file, url, id } = await this.writePage(html);
    await this.session.send("Emulation.setDeviceMetricsOverride", {
      width,
      height,
      deviceScaleFactor: 1,
      mobile: false,
    });
    await this.session.send("Emulation.setDefaultBackgroundColorOverride", {
      color: transparent ? { r: 0, g: 0, b: 0, a: 0 } : { r: 255, g: 255, b: 255, a: 1 },
    });
    const navigation = await this.session.send("Page.navigate", { url });
    if (navigation.errorText) throw new Error(`导航失败：${navigation.errorText}`);

    // 认页：避免导航还没落地就截到上一张
    const debug = process.env.DENDRITE_ICONS_DEBUG === "1";
    const deadline = Date.now() + 15000;
    let lastProbe = null;
    for (;;) {
      const probe = await this.session.send("Runtime.evaluate", {
        expression:
          `JSON.stringify({ href: location.href, state: document.readyState,
            mark: (document.querySelector('meta[name="dendrite-render"]')||{}).content || "" })`,
        returnByValue: true,
      });
      const value = JSON.parse(probe.result.value || "{}");
      lastProbe = value;
      if (debug) console.log("     probe:", value.state, value.mark, value.href.slice(0, 90));
      if (value.mark === id) break;
      if (Date.now() > deadline) {
        throw new Error(`页面没有加载完成：${file}（最后状态 ${JSON.stringify(lastProbe)}）`);
      }
      await sleep(40);
    }
    // 等字体与内嵌图片解码完，再等两帧，确保 paint 已提交
    await this.session.send("Runtime.evaluate", {
      expression: `(async () => {
        await document.fonts.ready;
        await Promise.all([...document.images].map((image) => image.decode().catch(() => {})));
        await new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve)));
        return true;
      })()`,
      awaitPromise: true,
      returnByValue: true,
    });

    const shot = await this.session.send("Page.captureScreenshot", { format: "png" });
    const buffer = Buffer.from(shot.data, "base64");
    const info = readPngInfo(buffer);
    if (info.width !== width || info.height !== height) {
      throw new Error(`截图尺寸不对：期望 ${width}×${height}，实际 ${info.width}×${info.height}`);
    }
    return buffer;
  }

  /** 把一个 SVG 文件的内容按 size×size 栅格化成 PNG（透明底）。 */
  async renderSvg(svgText, size) {
    return this.renderHtml(svgPage(svgText, size), size, size, true);
  }
}

// -----------------------------------------------------------------------------
//  SVG / HTML 拼装
// -----------------------------------------------------------------------------

function svgPage(svgText, size) {
  const body = svgText.trim();
  // 用 CSS 覆盖 SVG 自带的 width/height，让矢量按目标像素重新栅格化（不是缩放位图）
  return `<!doctype html><meta name="dendrite-render" content="pending">
<style>html,body{margin:0;padding:0;background:transparent;overflow:hidden}
svg{display:block;width:${size}px;height:${size}px}</style>${body}`;
}

/** 把 currentColor 换成具体颜色：预览图要在深浅两种底色上各渲染一次单色标志。 */
function tintSvg(svgText, color) {
  return svgText.replace(/currentColor/g, color);
}

// -----------------------------------------------------------------------------
//  PNG / ICO 校验与封装
// -----------------------------------------------------------------------------

function readPngInfo(buffer) {
  const signature = buffer.subarray(0, 8).toString("hex");
  if (signature !== "89504e470d0a1a0a") throw new Error("不是合法的 PNG");
  return {
    width: buffer.readUInt32BE(16),
    height: buffer.readUInt32BE(20),
    bitDepth: buffer[24],
    colorType: buffer[25], // 6 = RGBA，说明是带透明通道的
    bytes: buffer.length,
  };
}

/**
 * ICO 容器：ICONDIR(6) + N × ICONDIRENTRY(16) + N 段图像数据。
 * 宽高字节为 0 表示 256（字段只有 8 bit）。Vista 起允许条目直接放 PNG 数据块。
 */
function packIco(images) {
  const header = Buffer.alloc(6);
  header.writeUInt16LE(0, 0); // reserved
  header.writeUInt16LE(1, 2); // type = 1 (icon)
  header.writeUInt16LE(images.length, 4);

  const entries = [];
  let offset = 6 + images.length * 16;
  for (const { size, buffer } of images) {
    const entry = Buffer.alloc(16);
    entry.writeUInt8(size >= 256 ? 0 : size, 0); // width
    entry.writeUInt8(size >= 256 ? 0 : size, 1); // height
    entry.writeUInt8(0, 2); // 调色板颜色数
    entry.writeUInt8(0, 3); // reserved
    entry.writeUInt16LE(1, 4); // color planes
    entry.writeUInt16LE(32, 6); // bits per pixel
    entry.writeUInt32LE(buffer.length, 8);
    entry.writeUInt32LE(offset, 12);
    offset += buffer.length;
    entries.push(entry);
  }
  return Buffer.concat([header, ...entries, ...images.map((image) => image.buffer)]);
}

/** 读 ICO 头，返回每个条目的宽高与数据偏移，verify 里用。 */
function readIco(buffer) {
  if (buffer.readUInt16LE(0) !== 0 || buffer.readUInt16LE(2) !== 1) {
    throw new Error("不是合法的 ICO 文件头");
  }
  const count = buffer.readUInt16LE(4);
  const entries = [];
  for (let index = 0; index < count; index += 1) {
    const base = 6 + index * 16;
    const width = buffer.readUInt8(base) || 256;
    const height = buffer.readUInt8(base + 1) || 256;
    const bytes = buffer.readUInt32LE(base + 8);
    const offset = buffer.readUInt32LE(base + 12);
    const payload = buffer.subarray(offset, offset + bytes);
    const png = payload.subarray(0, 8).toString("hex") === "89504e470d0a1a0a";
    entries.push({
      width,
      height,
      bytes,
      offset,
      format: png ? "PNG" : "BMP",
      ...(png ? { pngWidth: payload.readUInt32BE(16), pngHeight: payload.readUInt32BE(20) } : {}),
    });
  }
  return { bytes: buffer.length, entries };
}

// -----------------------------------------------------------------------------
//  预览图（docs/design/icon-preview.png）
// -----------------------------------------------------------------------------

const PREVIEW_COLORS = {
  ink: "#F2F7F4",
  muted: "rgba(242,247,244,0.46)",
  dark: "#0B1210",
  light: "#F4F6F1",
  line: "rgba(255,255,255,0.12)",
  lineDark: "rgba(0,0,0,0.12)",
};

/**
 * 预览图不是海报，是量具：大尺寸看气质、中尺寸看结构、16px 看识别度，深浅两底并排；
 * 16px 旁边给 8 倍最近邻放大，用来证明每条边都压在整像素上（放大后仍是硬边）。
 * 底部色卡 + 一行构建说明，让它同时当品牌规格页用。
 */
function buildPreviewHtml({ iconPngs, monoPngs }) {
  const dataUri = (buffer) => `data:image/png;base64,${buffer.toString("base64")}`;
  const icon = (size) => dataUri(iconPngs.get(size));

  const panel = (tone) => {
    const dark = tone === "dark";
    return `
    <section class="panel ${tone}">
      <div class="panel-head">
        <span class="panel-name">${dark ? "深色背景 · Windows 11 深色任务栏 / 深色资源管理器" : "浅色背景 · Windows 11 浅色资源管理器 / 浅色网页"}</span>
        <span class="panel-note">${dark ? "#0B1210" : "#F4F6F1"}</span>
      </div>
      <div class="stage">
        <figure class="hero">
          <img src="${icon(256)}" width="256" height="256" alt="256px 应用图标">
          <figcaption><b>256</b><span>应用图标：方块底板 + 树突</span></figcaption>
        </figure>
        <div class="sizes">
          ${[128, 64, 48, 32]
            .map(
              (size) => `<figure class="cell">
              <img src="${icon(size)}" width="${size}" height="${size}" alt="${size}px">
              <figcaption><b>${size}</b></figcaption></figure>`,
            )
            .join("")}
        </div>
      </div>
      <div class="actual">
        <figure class="cell">
          <img class="one-to-one" src="${icon(16)}" width="16" height="16" alt="16px 1:1">
          <figcaption><b>16</b><span>1:1 实际大小</span></figcaption>
        </figure>
        <figure class="cell">
          <img class="zoom" src="${icon(16)}" width="128" height="128" alt="16px 放大 8 倍">
          <figcaption><b>16 × 8</b><span>最近邻放大：整像素、无灰边</span></figcaption>
        </figure>
        <figure class="cell">
          <img src="${dataUri(monoPngs.get(tone))}" width="48" height="48" alt="单色 48px">
          <figcaption><b>单色 48</b><span>currentColor 版，用于标题栏 / 水印</span></figcaption>
        </figure>
      </div>
    </section>`;
  };

  return `<!doctype html><meta name="dendrite-render" content="preview">
<style>
  html, body { margin: 0; width: ${PREVIEW.width}px; height: ${PREVIEW.height}px; overflow: hidden; }
  body {
    background: #14100F; color: ${PREVIEW_COLORS.ink}; display: flex; flex-direction: column;
    font-family: "Segoe UI Variable Display", "Segoe UI", "Microsoft YaHei", system-ui, sans-serif;
  }
  header { display: flex; align-items: baseline; justify-content: space-between; padding: 30px 40px 20px; }
  h1 { font-size: 27px; font-weight: 600; letter-spacing: -0.012em; margin: 0; }
  header .meta { font: 500 12px/1 "Cascadia Code", Consolas, monospace; color: ${PREVIEW_COLORS.muted}; letter-spacing: 0.03em; }
  main { flex: 1; display: grid; grid-template-columns: 1fr 1fr; gap: 1px; background: ${PREVIEW_COLORS.line}; border-top: 1px solid ${PREVIEW_COLORS.line}; border-bottom: 1px solid ${PREVIEW_COLORS.line}; }
  .panel { display: flex; flex-direction: column; padding: 24px 40px 26px; }
  .panel.dark { background: ${PREVIEW_COLORS.dark}; }
  .panel.light { background: ${PREVIEW_COLORS.light}; color: #111614; }
  .panel-head { display: flex; align-items: baseline; justify-content: space-between; gap: 16px; }
  .panel-name { font-size: 13px; font-weight: 600; }
  .panel-note { font: 500 11px/1 "Cascadia Code", Consolas, monospace; opacity: 0.5; }
  .stage { display: flex; align-items: flex-end; gap: 34px; margin-top: 22px; }
  figure { margin: 0; display: flex; flex-direction: column; gap: 9px; }
  figcaption { display: flex; align-items: baseline; gap: 8px; font: 500 11px/1.2 "Cascadia Code", Consolas, monospace; opacity: 0.6; }
  figcaption b { font-size: 12px; opacity: 1; font-weight: 600; }
  figcaption span { font-family: "Segoe UI", "Microsoft YaHei", sans-serif; font-size: 11px; }
  .hero img { display: block; filter: drop-shadow(0 14px 24px rgba(0,0,0,0.5)); }
  .light .hero img { filter: drop-shadow(0 14px 24px rgba(20,30,24,0.22)); }
  .sizes { display: flex; align-items: flex-end; gap: 20px; padding-bottom: 4px; }
  .sizes img { display: block; filter: drop-shadow(0 5px 10px rgba(0,0,0,0.34)); }
  .light .sizes img { filter: drop-shadow(0 5px 10px rgba(20,30,24,0.18)); }
  .actual { margin-top: auto; padding-top: 24px; border-top: 1px solid ${PREVIEW_COLORS.line}; display: flex; align-items: flex-end; gap: 42px; }
  .light .actual { border-top-color: ${PREVIEW_COLORS.lineDark}; }
  .actual img { display: block; }
  .actual .zoom { image-rendering: pixelated; }
  .actual .one-to-one { outline: 1px dashed rgba(127,127,127,0.55); outline-offset: 3px; margin: 2px 0 4px; }
  footer { display: flex; align-items: center; gap: 34px; padding: 18px 40px 22px; }
  .swatch { display: flex; align-items: center; gap: 9px; }
  .swatch i { width: 16px; height: 16px; border-radius: 3px; display: block; box-shadow: inset 0 0 0 1px rgba(255,255,255,0.16); }
  .swatch span { font: 500 11px/1.3 "Cascadia Code", Consolas, monospace; }
  .swatch em { font: 400 11px/1.3 "Segoe UI", "Microsoft YaHei", sans-serif; font-style: normal; opacity: 0.6; }
  footer .path { margin-left: auto; font: 500 11px/1.5 "Cascadia Code", Consolas, monospace; color: ${PREVIEW_COLORS.muted}; text-align: right; }
</style>
<header>
  <h1>Dendrite Launcher · 品牌图标族</h1>
  <div class="meta">16-UNIT GRID · ICO 16 / 24 / 32 / 48 / 64 / 128 / 256 · PNG 1024</div>
</header>
<main>${panel("dark")}${panel("light")}</main>
<footer>
  ${[
    ["草方块绿", BRAND.grass],
    ["顶面绿", BRAND.grassTop],
    ["深板岩墨", BRAND.ink],
    ["信号白", BRAND.signal],
    ["钻石青 · UI", BRAND.diamond],
  ]
    .map(
      ([name, value]) =>
        `<div class="swatch"><i style="background:${value}"></i><span>${value}<br><em>${name}</em></span></div>`,
    )
    .join("")}
  <div class="path">源文件 ui/src/assets/brand/dendrite-mark.svg<br>重建 node scripts/build-icons.mjs</div>
</footer>`;
}

// -----------------------------------------------------------------------------
//  构建
// -----------------------------------------------------------------------------

async function sha256(buffer) {
  return createHash("sha256").update(buffer).digest("hex");
}

async function renderNeeded(rasterizer, svgText, sizes, cache) {
  for (const size of sizes) {
    if (cache.has(size)) continue;
    cache.set(size, await rasterizer.renderSvg(svgText, size));
  }
  return cache;
}

async function buildPreview(rasterizer, monoPngs) {
  const iconPngs = new Map();
  for (const size of [16, 32, 48, 64, 128, 256]) {
    const file = path.join(EXPORT_DIR, `icon-${size}.png`);
    iconPngs.set(size, await readFile(file));
  }
  const html = buildPreviewHtml({ iconPngs, monoPngs });
  const buffer = await rasterizer.renderHtml(html, PREVIEW.width, PREVIEW.height, false);
  await writeFile(PREVIEW_PNG, buffer);
  return buffer;
}

async function build() {
  console.log("Dendrite Launcher · 图标构建");
  console.log("  源文件：" + path.relative(ROOT, MARK_SVG));

  await mkdir(TAURI_ICON_DIR, { recursive: true });
  await mkdir(EXPORT_DIR, { recursive: true });

  const markSvg = await readFile(MARK_SVG, "utf8");
  const monoText = existsSync(MONO_SVG) ? await readFile(MONO_SVG, "utf8") : null;

  const rasterizer = await Rasterizer.launch();
  const written = [];
  try {
    // 应用图标：1024 + ICO 全尺寸
    const iconCache = new Map();
    await renderNeeded(rasterizer, markSvg, EXPORT_SIZES, iconCache);

    // 预览里的单色标志：深浅两种底色各渲一次（currentColor → 具体色）
    const monoPngs = new Map();
    if (monoText) {
      monoPngs.set("dark", await rasterizer.renderSvg(tintSvg(monoText, BRAND.signal), 48));
      monoPngs.set("light", await rasterizer.renderSvg(tintSvg(monoText, BRAND.ink), 48));
    }

    await writeFile(ICON_PNG, iconCache.get(1024));
    written.push([ICON_PNG, iconCache.get(1024)]);
    console.log(`  ✓ icon.png ${iconCache.get(1024).length} B`);

    const icoBuffer = packIco(ICO_SIZES.map((size) => ({ size, buffer: iconCache.get(size) })));
    await writeFile(ICON_ICO, icoBuffer);
    written.push([ICON_ICO, icoBuffer]);
    console.log(`  ✓ icon.ico ${icoBuffer.length} B（${ICO_SIZES.join(" / ")}）`);

    for (const size of EXPORT_SIZES) {
      const buffer = iconCache.get(size);
      const file = path.join(EXPORT_DIR, `icon-${size}.png`);
      await writeFile(file, buffer);
      written.push([file, buffer]);
    }
    console.log(`  ✓ docs/design/icon/icon-*.png（${EXPORT_SIZES.length} 个尺寸）`);

    const preview = await buildPreview(rasterizer, monoPngs);
    written.push([PREVIEW_PNG, preview]);
    console.log(`  ✓ icon-preview.png ${preview.length} B`);
  } finally {
    await rasterizer.close();
  }

  const manifest = [];
  for (const [file, buffer] of written) {
    manifest.push({ file: path.relative(ROOT, file).replace(/\\/g, "/"), bytes: buffer.length, sha256: await sha256(buffer) });
  }
  await writeFile(path.join(EXPORT_DIR, "hashes.json"), JSON.stringify(manifest, null, 2) + "\n");
  console.log("  产物哈希已写入 docs/design/icon/hashes.json");
  return manifest;
}

// -----------------------------------------------------------------------------
//  校验
// -----------------------------------------------------------------------------

async function verify() {
  const problems = [];
  const manifest = JSON.parse(await readFile(path.join(EXPORT_DIR, "hashes.json"), "utf8"));
  console.log("文件                                                 字节      尺寸 / 条目");
  for (const item of manifest) {
    const file = path.join(ROOT, item.file);
    if (!existsSync(file)) {
      problems.push(`缺文件：${item.file}`);
      continue;
    }
    const buffer = await readFile(file);
    if (buffer.length !== item.bytes) problems.push(`${item.file} 字节数变了：${buffer.length}`);
    const digest = await sha256(buffer);
    if (digest !== item.sha256) problems.push(`${item.file} 哈希变了，构建不幂等`);
    let detail = "";
    if (item.file.endsWith(".ico")) {
      const ico = readIco(buffer);
      detail = `${ico.entries.length} 条：` + ico.entries.map((entry) => `${entry.width}(${entry.format})`).join(" ");
      if (ico.entries.length < 5) problems.push("ICO 尺寸少于 5 个");
    } else if (item.file.endsWith(".png")) {
      const info = readPngInfo(buffer);
      detail = `${info.width}×${info.height} ${info.colorType === 6 ? "RGBA" : "colorType=" + info.colorType}`;
    }
    console.log(`${item.file.padEnd(52)} ${String(buffer.length).padStart(7)}  ${detail}`);
  }
  if (problems.length > 0) {
    console.error("\n校验失败：");
    for (const problem of problems) console.error("  ✗ " + problem);
    process.exitCode = 1;
    return;
  }
  console.log("\n校验通过：产物与 hashes.json 一致，ICO 条目合法。");
}

// -----------------------------------------------------------------------------
//  CLI
// -----------------------------------------------------------------------------

async function main() {
  const [command = "build", ...args] = process.argv.slice(2);
  if (command === "build") return void (await build());
  if (command === "verify") return void (await verify());
  if (command === "sheet") {
    const rasterizer = await Rasterizer.launch();
    try {
      const monoText = existsSync(MONO_SVG) ? await readFile(MONO_SVG, "utf8") : null;
      const monoPngs = new Map();
      if (monoText) {
        monoPngs.set("dark", await rasterizer.renderSvg(tintSvg(monoText, BRAND.signal), 48));
        monoPngs.set("light", await rasterizer.renderSvg(tintSvg(monoText, BRAND.ink), 48));
      }
      const buffer = await buildPreview(rasterizer, monoPngs);
      console.log(`  ✓ icon-preview.png ${buffer.length} B`);
    } finally {
      await rasterizer.close();
    }
    return;
  }
  if (command === "render-svg" || command === "render-html") {
    const [input, second, third, fourth] = args;
    const fromSvg = command === "render-svg";
    const output = (fromSvg ? third : fourth)?.trim();
    if (!input || !second || !output) {
      console.error("用法：node scripts/build-icons.mjs render-svg <svg> <像素> <out.png>");
      console.error("      node scripts/build-icons.mjs render-html <html> <宽> <高> <out.png>");
      process.exitCode = 2;
      return;
    }
    const width = Number(second);
    const height = fromSvg ? width : Number(third);
    if (!Number.isInteger(width) || !Number.isInteger(height) || width <= 0 || height <= 0) {
      console.error("尺寸必须是正整数");
      process.exitCode = 2;
      return;
    }
    const rasterizer = await Rasterizer.launch();
    try {
      const buffer = fromSvg
        ? await rasterizer.renderSvg(await readFile(input, "utf8"), width)
        : await rasterizer.renderHtml(await readFile(input, "utf8"), width, height, false);
      await mkdir(path.dirname(path.resolve(output)), { recursive: true });
      await writeFile(output, buffer);
      const info = readPngInfo(buffer);
      console.log(
        `已渲染 ${path.relative(ROOT, path.resolve(output))}（${info.width}×${info.height}，${buffer.length} B）`,
      );
    } finally {
      await rasterizer.close();
    }
    return;
  }
  console.log("未知子命令：" + command);
  console.log("可用：build / verify / sheet / render-svg / render-html");
  process.exitCode = 2;
}

main().catch((error) => {
  console.error("构建失败：" + error.message);
  process.exitCode = 1;
});
