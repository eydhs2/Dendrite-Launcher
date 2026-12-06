/**
 * N2/N3/N4 截图用的「有状态副本」（docs/design/after/n2n4/）。
 *
 * 为什么需要：首次启动会被 M6b 引导层挡住；深/浅外观来自 localStorage。
 * 这里复制一份生产构建（默认 `ui/dist`，可用 N2N4_SOURCE 指向别的 dist），在
 * index.html 的 <head> 最前面注入同步脚本，在应用脚本执行前写好：
 *   - dendrite.terms.accepted   条款已同意（当前 TERMS_VERSION）
 *   - dendrite.onboarding.v1    引导已完成（selfCheck=done）
 *   - dendrite.appearance.v4    scheme = dark / light（其余取默认外观）
 *
 * 用法（仓库根目录）：
 *   node docs/design/after/n2n4/tools/state-copy.mjs
 *   node scripts/serve-dist.mjs "$env:TEMP\dendrite-n2n4-shots\dark" 4230
 *   node scripts/serve-dist.mjs "$env:TEMP\dendrite-n2n4-shots\light" 4231
 *
 * 注意：注入脚本每次导航都会重写 localStorage —— 刻意为之：截图需要可重复的
 * 起始状态（深/浅、引导已完成），不依赖上一张截图留下的浏览器状态。
 */

import { cp, readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";

const TERMS_VERSION = "2026-11-01";
const root = join(process.env.TEMP || ".", "dendrite-n2n4-shots");
const source = process.env.N2N4_SOURCE || join(process.cwd(), "ui", "dist");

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
    `localStorage.setItem('dendrite.terms.accepted','${TERMS_VERSION}@2026-12-06 22:00:00');` +
    "localStorage.setItem('dendrite.onboarding.v1',JSON.stringify({schema:1," +
    `termsVersion:'${TERMS_VERSION}',completedAt:'2026-12-06T14:00:00.000Z',selfCheck:'done'}));` +
    "localStorage.setItem('dendrite.appearance.v4',JSON.stringify(" +
    JSON.stringify(appearance) +
    "));" +
    "}catch(e){}</script>";
  const htmlPath = join(dir, "index.html");
  const html = await readFile(htmlPath, "utf8");
  await writeFile(htmlPath, html.replace("<head>", "<head>" + injection), "utf8");
  console.log("stateful copy:", dir);
}
