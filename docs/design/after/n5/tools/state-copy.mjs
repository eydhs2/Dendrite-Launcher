/**
 * N5 截图用的「有状态副本」（docs/design/after/n5/）。
 *
 * 为什么需要：首次启动会被 M6b 引导层挡住；深/浅外观来自 localStorage。
 * 这里复制一份生产构建（默认 `ui/dist`，可用 N5_SOURCE 指向其它构建目录），在
 * index.html 的 <head> 最前面注入同步脚本，在应用脚本执行前写好：
 *   - dendrite.terms.accepted   条款已同意（当前 TERMS_VERSION）
 *   - dendrite.onboarding.v1    引导已完成（selfCheck=done）
 *   - dendrite.appearance.v5    scheme = dark / light（其余取默认外观）
 *
 * 注意：存储键是 **v5**（N5 起 v4→v5，缩放轴字段已退役）。v4 旧键仍会被
 * theme.tsx 读取并迁移，但截图要的是"迁移之后"的稳定状态，所以直接写 v5。
 *
 * 用法（仓库根目录）：
 *   node docs/design/after/n5/tools/state-copy.mjs
 *   node scripts/serve-dist.mjs "$env:TEMP\dendrite-n5-shots\dark" 4235
 *   node scripts/serve-dist.mjs "$env:TEMP\dendrite-n5-shots\light" 4236
 */

import { cp, readFile, writeFile } from "node:fs/promises";
import { join } from "node:path";

const TERMS_VERSION = "2026-11-01";
const root = join(process.env.TEMP || ".", "dendrite-n5-shots");
const source = process.env.N5_SOURCE || join(process.cwd(), "ui", "dist");

/**
 * 与 ui/src/theme.tsx 的 DEFAULT_APPEARANCE 保持同形（v5：没有
 * fontScale / density / shapeScale 三个退役字段）；只改 scheme。
 */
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
    "localStorage.removeItem('dendrite.appearance.v4');" +
    "localStorage.setItem('dendrite.appearance.v5',JSON.stringify(" +
    JSON.stringify(appearance) +
    "));" +
    "}catch(e){}</script>";
  const htmlPath = join(dir, "index.html");
  const html = await readFile(htmlPath, "utf8");
  await writeFile(htmlPath, html.replace("<head>", "<head>" + injection), "utf8");
  console.log("stateful copy:", dir);
}
