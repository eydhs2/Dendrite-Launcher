/**
 * 生成 M8 评审/检测用的「有状态副本」（docs/design/after/final/ 的截图与
 * docs/design/REVIEW-M8.md 的渲染态 detect 都用它）。
 *
 * 为什么需要：首次启动会被 M6b 引导层挡住；主题（深/浅）来自 localStorage。
 * 这里复制一份 `ui/dist`，在 index.html 的 <head> 最前面注入一段同步脚本，
 * 在应用脚本执行前写好：
 *   - `dendrite.terms.accepted`       条款已同意（当前 TERMS_VERSION）
 *   - `dendrite.onboarding.v1`        引导已完成（selfCheck=done）
 *   - `dendrite.appearance.v4`        指定 scheme（dark / light）
 *
 * 用法（仓库根目录）：
 *   node docs/design/after/final/tools/state-copy.mjs
 *   # 产物：%TEMP%\dendrite-m8-detect\{dark,light}
 *   node scripts/serve-dist.mjs %TEMP%\dendrite-m8-detect\dark 4230
 *   node scripts/serve-dist.mjs %TEMP%\dendrite-m8-detect\light 4231
 *   node scripts/serve-dist.mjs ui/dist 4232   # pristine：首次启动（引导）
 *
 * 注意：注入脚本每次导航都会重写 localStorage —— 这是刻意的：
 * 评审/截图需要可重复的起始状态，不依赖上一次浏览器里改过什么。
 */

import { cp, readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";

const TERMS_VERSION = "2026-11-01";

const root = join(process.env.TEMP, "dendrite-m8-detect");
const source = join(process.cwd(), "ui", "dist");

/** 与 ui/src/theme.tsx 的 DEFAULT_APPEARANCE 保持同形；只改 scheme。 */
const base = {
  colorSource: "preset",
  seed: "#479ef5",
  backgroundType: "none",
  builtinBackground: "radial",
  customImagePath: "",
  customVideoPath: "",
  backgroundDim: 0.2,
  micaBlur: 20,
  acrylic: true,
  elevation: true,
  performanceMode: false,
  fontFamily: "",
  fontScale: 1,
  density: "standard",
  shapeScale: 1,
  motion: "full",
  navStyle: "labeled",
  brandEffect: "dendrite",
  easterEggs: "on",
  themePackId: "graphite",
  themePackVars: {},
  themePackScheme: null,
};

for (const scheme of ["dark", "light"]) {
  const dir = join(root, scheme);
  await cp(source, dir, { recursive: true });
  const appearance = { ...base, scheme };
  const injection =
    "<script>try{" +
    `localStorage.setItem('dendrite.terms.accepted','${TERMS_VERSION}@2026-12-06 15:00:00');` +
    "localStorage.setItem('dendrite.onboarding.v1',JSON.stringify({schema:1," +
    `termsVersion:'${TERMS_VERSION}',completedAt:'2026-12-06T07:00:00.000Z',selfCheck:'done'}));` +
    "localStorage.setItem('dendrite.appearance.v4',JSON.stringify(" +
    JSON.stringify(appearance) +
    "));" +
    "}catch(e){}</script>";
  const htmlPath = join(dir, "index.html");
  const html = await readFile(htmlPath, "utf8");
  await writeFile(htmlPath, html.replace("<head>", "<head>" + injection), "utf8");
  console.log("stateful copy:", dir);
}
