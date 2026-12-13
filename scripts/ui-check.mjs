// =============================================================================
//  UI 自检（断言式视觉/布局冒烟）
//
//  为什么不截图人工看：
//   1. 本环境的视觉模型不稳定，截图常常读不出来；
//   2. "看起来对不对"没法进 CI，而"两列网格真的是两列""头像画布真的有三块明暗"
//      这类**可断言的布局与像素事实**是可以的。
//
//  做法：headless 浏览器 + CDP，在页面里跑 Runtime.evaluate，
//  把断言结果以 JSON 带回来。零第三方依赖。
//
//  用法（推荐：对**生产构建**检查，避免 HMR 造成的假报错）：
//    pnpm --dir ui build
//    node scripts/serve-dist.mjs ui/dist 4173      # 另开终端
//    $env:SHOT_BASE="http://localhost:4173"; node scripts/ui-check.mjs
//
//  也可以直接对着 vite dev（默认 http://localhost:1420），但要注意：
//  连续改动多个模块后 HMR 可能让 Context 出现两份，报出
//  "useStore 必须在 StoreProvider 内使用" 这类**开发期假错**。
// =============================================================================

import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { readdir, readFile, rm, stat } from "node:fs/promises";
import ts from "../ui/node_modules/typescript/lib/typescript.js";

// 测试真实渲染函数，不要求向生产页面暴露内部接口。
const headSource = await readFile(new URL("../ui/src/PlayerHead.tsx", import.meta.url), "utf8");
const headRuntime = ts.transpileModule(
  headSource.split("interface PlayerHeadProps")[0].replace(/^import .*;$/gm, "").replace(/export /g, ""),
  { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.None } },
).outputText;
import path from "node:path";
import process from "node:process";

const PORT = Number(process.env.SHOT_PORT || 9334);
const BASE = process.env.SHOT_BASE || "http://localhost:1420";
const WIDTH = 1280;
const HEIGHT = 860;

// ---------------------------------------------------------------------------
//  i18n（M4）：自检的默认语言固定中文（界面默认跟随系统，headless 浏览器是 en-US）。
//  EN 用例通过 ?lang=en-US 显式切换；两种语言共用同一套页面。
// ---------------------------------------------------------------------------
const DEFAULT_LANG = "zh-CN";
const EN_LANG = "en-US";

/**
 * 「EN 模式无中文残留」白名单：只放**不属于界面文案**的内容。
 *
 * 目前为空——浏览器预览的演示数据（实例名/说明/日志/错误原文）在 EN 模式下由
 * `ui/src/i18n/mock.ts` 本地化，真实 Core 的原始文案则由「未映射错误显示原文」负责，
 * 不在本断言的 UI 文案范围内。真要放，只放游戏名/作者名/路径这类数据。
 */
const EN_CJK_WHITELIST = [];

/** 生成「EN 无中文残留」检查：正文 + 可访问性属性 + 占位符。 */
function enResidueCheck(pageName) {
  return `
    const whitelist = ${JSON.stringify(EN_CJK_WHITELIST)};
    const strip = (text) => {
      let out = text;
      for (const word of whitelist) out = out.split(word).join("");
      return out;
    };
    const CJK = /[\\u3000-\\u303f\\u3400-\\u9fff\\uff00-\\uffef]+/g;
    const collect = (text) => (strip(text).match(CJK) ?? []);
    const bodyHits = collect(document.body.innerText || document.body.textContent || "");
    const attrHits = [];
    for (const el of document.querySelectorAll("[aria-label],[title],[placeholder],[alt]")) {
      for (const name of ["aria-label", "title", "placeholder", "alt"]) {
        const value = el.getAttribute(name);
        if (!value) continue;
        for (const hit of collect(value)) attrHits.push(name + "=" + hit);
      }
    }
    const hits = [...bodyHits, ...attrHits];
    return {
      ok: hits.length === 0,
      detail: hits.length === 0
        ? "${pageName}：英文模式下正文与 aria/title/placeholder/alt 均无 CJK"
        : "${pageName} 英文模式仍有 " + hits.length + " 处中文：" + hits.slice(0, 8).join(" / "),
    };
  `;
}

/**
 * 语言切换即时生效（不重启、不跳页）：
 * 设置页切 English → 侧栏变 Home 且仍在设置页 → 再切回简体中文 → 侧栏变回「主页」。
 */
const LANGUAGE_SWITCH_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const clickText = (selector, text) => {
    const el = [...document.querySelectorAll(selector)]
      .find((item) => (item.textContent ?? "").trim() === text);
    if (el) el.click();
    return Boolean(el);
  };
  const navLabel = () => {
    const home = document.querySelector('.nav-item .nav-label');
    return (home?.textContent ?? "").trim();
  };
  if (navLabel() !== "主页") problems.push("初始语言不是中文：" + navLabel());
  if (!clickText('.segmented button', "English")) problems.push("找不到语言选项 English");
  await sleep(1200);
  if (navLabel() !== "Home") problems.push("切到英文后侧栏没有变 Home：" + navLabel());
  if (!location.search.includes("page=settings")) problems.push("切换语言后页面跳走了：" + location.search);
  if (!document.querySelector('.settings-page')) problems.push("切换语言后没有停留在设置页");
  if (!document.documentElement.lang.startsWith("en")) problems.push("document.lang 没有更新：" + document.documentElement.lang);
  if (!clickText('.segmented button', "Chinese (Simplified)")) problems.push("找不到语言选项 Chinese (Simplified)");
  await sleep(1200);
  if (navLabel() !== "主页") problems.push("切回中文后侧栏没有恢复：" + navLabel());
  return {
    ok: problems.length === 0,
    detail: problems.join("；") || "中英切换即时生效，页面与语言状态保持一致",
  };
`;

// 关于页展示的版本号必须与 package.json 一致（`:core:checkVersion` 保证它等于 gradle.properties）
const EXPECTED_VERSION = JSON.parse(
  await readFile(new URL("../ui/package.json", import.meta.url), "utf8"),
).version;

/**
 * 关于页展示的 AGPL 全文是 `ui/src/assets/licenses/AGPL-3.0.txt` 的副本。
 * 前端不能跨 Vite root 导入仓库根的 LICENSE（dev 下会被 /@fs 拦），所以只能复制；
 * 这条检查保证副本没有和根 LICENSE 漂移。
 */
async function licenseDriftProblems() {
  const pairs = [["../LICENSE", "../ui/src/assets/licenses/AGPL-3.0.txt"]];
  const problems = [];
  for (const [rootPath, bundledPath] of pairs) {
    const [rootText, bundledText] = await Promise.all([
      readFile(new URL(rootPath, import.meta.url), "utf8"),
      readFile(new URL(bundledPath, import.meta.url), "utf8"),
    ]);
    if (rootText.replace(/\r\n/g, "\n") !== bundledText.replace(/\r\n/g, "\n")) {
      problems.push(`${bundledPath.replace("../", "")} 与 ${rootPath.replace("../", "")} 内容不一致`);
    }
  }
  return problems;
}

/**
 * M7 · 品牌许可落地（静态，不依赖浏览器）。
 *
 * 三处声明必须同时成立且互相一致：
 *   1. 根 `BRAND.md` / `TRADEMARKS.md` 与 `ui/src/assets/brand/**` 的应用内副本逐字一致
 *      （关于页的「品牌资产政策」下载链接取的是应用内副本，漂移就等于用户看到旧政策）；
 *   2. 根 `LICENSE` 仍是 AGPL-3.0 全文——ARR 只覆盖品牌资产，**不得撤回已发布的代码授权**；
 *   3. README 与 BRAND.md 同时写明「代码 AGPL-3.0；品牌资产 All Rights Reserved」。
 */
async function brandLicenseProblems() {
  const problems = [];
  const read = (relative) => readFile(new URL(relative, import.meta.url), "utf8");
  const normalize = (text) => text.replace(/\r\n/g, "\n");

  const [brand, trademarks, readme, license] = await Promise.all([
    read("../BRAND.md"),
    read("../TRADEMARKS.md"),
    read("../README.md"),
    read("../LICENSE"),
  ]);

  // 1) 应用内副本与根文档一致
  for (const [rootText, bundledPath, name] of [
    [brand, "../ui/src/assets/brand/BRAND.md", "BRAND.md"],
    [trademarks, "../ui/src/assets/brand/TRADEMARKS.md", "TRADEMARKS.md"],
  ]) {
    try {
      const bundled = await read(bundledPath);
      if (normalize(bundled) !== normalize(rootText)) {
        problems.push(`ui/src/assets/brand/${name} 与根 ${name} 内容不一致（应用内政策副本漂移）`);
      }
    } catch {
      problems.push(`缺少应用内副本 ui/src/assets/brand/${name}`);
    }
  }

  // 2) LICENSE 本体不得被替换：必须仍是 AGPL-3.0 全文
  if (!license.includes("GNU AFFERO GENERAL PUBLIC LICENSE")) {
    problems.push("根 LICENSE 不再是 GNU Affero General Public License 全文（ARR 不应改动代码许可）");
  }
  if (!license.includes("Version 3, 19 November 2007")) {
    problems.push("根 LICENSE 不是 AGPL-3.0 的标准文本");
  }

  // 3) 三处声明：代码 AGPL-3.0 + 品牌 ARR（见 BRAND.md）
  for (const [label, text] of [
    ["BRAND.md", brand],
    ["TRADEMARKS.md", trademarks],
  ]) {
    if (!text.includes("All Rights Reserved")) problems.push(`${label} 缺少 All Rights Reserved 声明`);
    if (!text.includes("AGPL-3.0")) problems.push(`${label} 没有说明代码仍是 AGPL-3.0`);
  }
  if (!brand.includes("BRAND.md") || !trademarks.includes("BRAND.md")) {
    problems.push("BRAND.md / TRADEMARKS.md 之间缺少互相引用");
  }
  if (!readme.includes("All Rights Reserved") || !readme.includes("BRAND.md")) {
    problems.push("README 缺少「代码 AGPL-3.0；品牌资产 All Rights Reserved（见 BRAND.md）」声明");
  }
  return problems;
}

/**
 * 旧设计系统的令牌必须零残留：全站只认 `--ds-*`。
 *
 * 重构前的根因就是 `--md-*`（M3 运行时角色）与 `--ui-*`（别名层）两套令牌
 * 互相覆盖（见 docs/design/UI-DIAGNOSIS.md R2）。这条静态断言防止它们
 * 以"兼容选择器"为名悄悄回到 CSS 里。
 */
async function legacyTokenProblems() {
  const styleDir = new URL("../ui/src/styles/", import.meta.url);
  const files = [
    new URL("../ui/src/index.css", import.meta.url),
    new URL("../ui/src/styles.css", import.meta.url),
    ...(await readdir(styleDir))
      .filter((name) => name.endsWith(".css"))
      .map((name) => new URL(name, styleDir)),
  ];
  const problems = [];
  for (const file of files) {
    const text = await readFile(file, "utf8");
    const hits = text.match(/var\(--(?:md|ui|gap|text|shape|surface|on-surface)-[a-z0-9-]+\)/g) ?? [];
    if (hits.length > 0) {
      problems.push(`${file.pathname.split("/").pop()} 仍有 ${hits.length} 处旧令牌引用（${[...new Set(hits)].slice(0, 3).join("、")}）`);
    }
  }
  return problems;
}

/**
 * 外观资源包 schema（M5 · 静态）：把 `ui/src/themes/manifest.ts` 在 Node 里 transpile
 * 后直接跑非法清单用例。
 *
 * 为什么静态跑而不是只靠浏览器：zip 解压/CRC/路径穿越/大小上限的**权威校验在 Rust**
 * （ui/src-tauri/src/lib.rs 的 `theme_pack_tests` 覆盖），而「theme.json 结构、变量白名单、
 * schemaVersion、资源缺失」同一套规则还有一份前端实现（浏览器预览也要能判）；
 * 这条断言保证前端那份规则**真的会拒绝非法包且给出具体原因**。
 */
async function themeManifestProblems() {
  const source = await readFile(new URL("../ui/src/themes/manifest.ts", import.meta.url), "utf8");
  const runtime = ts.transpileModule(
    source.replace(/^import .*;$/gm, "").replace(/export /g, ""),
    { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.None } },
  ).outputText;
  const api = new Function(
    `${runtime}; return { validateThemeManifest, contrastRatio, parseHexColor };`,
  )();
  const problems = [];
  const base = {
    schemaVersion: 1,
    name: "Aurora Glass",
    author: "tester",
    version: "1.0.0",
    vars: { "--ds-accent": "#7FD1C7" },
    assets: [],
    capabilities: [],
  };

  const expectError = (label, raw, code, options, detailNeedle) => {
    const result = api.validateThemeManifest(raw, options);
    if (result.ok) {
      problems.push(`${label}：应被拒绝却通过了`);
      return;
    }
    if (result.error.code !== code) {
      problems.push(`${label}：期望 code=${code}，实际 ${result.error.code}`);
      return;
    }
    const detail = [result.error.field, result.error.detail].filter(Boolean).join(" ");
    if (!detail) problems.push(`${label}：拒绝原因没有 field/detail（提示不具体）`);
    else if (detailNeedle && !detail.includes(detailNeedle)) {
      problems.push(`${label}：原因里没有「${detailNeedle}」（实际 "${detail}"）`);
    }
  };

  if (!api.validateThemeManifest(base).ok) problems.push("合法清单被误拒");
  expectError("缺 name", { ...base, name: undefined }, "missing-field", {}, "name");
  expectError("schemaVersion 2", { ...base, schemaVersion: 2 }, "unsupported-schema", {}, "2");
  expectError(
    "变量不在白名单",
    { ...base, vars: { "--ds-bg-image": 'url("https://evil.example/a.png")' } },
    "var-not-allowed",
    {},
    "--ds-bg-image",
  );
  expectError(
    "颜色值不合法",
    { ...base, vars: { "--ds-accent": "blue" } },
    "var-value-invalid",
    {},
    "--ds-accent",
  );
  expectError(
    "资源路径穿越",
    { ...base, assets: ["assets/../evil.js"] },
    "path-traversal",
    {},
    "..",
  );
  expectError(
    "资源类型不允许",
    { ...base, assets: ["assets/payload.exe"] },
    "asset-type-not-allowed",
    {},
    "exe",
  );
  expectError(
    "清单引用不存在的资源",
    { ...base, assets: ["assets/background.png"] },
    "asset-missing",
    { availableEntries: [] },
    "assets/background.png",
  );
  expectError(
    "name 超长",
    { ...base, name: "x".repeat(65) },
    "invalid-field",
    {},
    "name",
  );
  const withAsset = api.validateThemeManifest(
    { ...base, assets: ["assets/background.png"] },
    { availableEntries: ["theme.json", "assets/background.png"] },
  );
  if (!withAsset.ok) problems.push("合法资源引用被误拒");

  const white = api.parseHexColor("#ffffff");
  const canvas = api.parseHexColor("#141414");
  const ratio = white && canvas ? api.contrastRatio(white, canvas) : 0;
  if (!(ratio > 15)) problems.push("对比度计算异常：白/石墨 = " + ratio.toFixed(2));
  return problems;
}

/**
 * 内置背景（M5 · 静态）：6 张全部 CSS/SVG 生成，单张 ≤2 KB，不含外部图片 URL。
 * 同一份 `ui/src/themes/backgrounds.ts` 也被运行时使用（设置页缩略图 + `.app-bg`），
 * 所以这条断言同时保护"不偷偷引第三方图片"与"体积预算"。
 */
async function themeBackgroundProblems() {
  const source = await readFile(new URL("../ui/src/themes/backgrounds.ts", import.meta.url), "utf8");
  const runtime = ts.transpileModule(
    source.replace(/^import .*;$/gm, "").replace(/export /g, ""),
    { compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.None } },
  ).outputText;
  const api = new Function(
    `${runtime}; return { BUILTIN_BACKGROUNDS, buildBuiltinBackground, BUILTIN_BACKGROUND_MAX_BYTES };`,
  )();
  const problems = [];
  if (api.BUILTIN_BACKGROUNDS.length !== 6) {
    problems.push(`内置背景应为 6 张，实际 ${api.BUILTIN_BACKGROUNDS.length}`);
  }
  const ids = new Set();
  for (const background of api.BUILTIN_BACKGROUNDS) {
    if (ids.has(background.id)) problems.push("内置背景 id 重复：" + background.id);
    ids.add(background.id);
    if (typeof background.labelKey !== "string" || !background.labelKey.startsWith("theme.")) {
      problems.push("内置背景缺少文案 key：" + background.id);
    }
    for (const scheme of ["dark", "light"]) {
      const accent = scheme === "dark" ? "#479EF5" : "#0F6CBD";
      const render = api.buildBuiltinBackground(background.id, scheme, accent);
      if (!render || !render.image || render.image === "none") {
        problems.push(`内置背景 ${background.id}/${scheme} 没有渲染结果`);
        continue;
      }
      if (render.image.length > api.BUILTIN_BACKGROUND_MAX_BYTES) {
        problems.push(
          `内置背景 ${background.id}/${scheme} 超过 2 KB（${render.image.length} 字节）`,
        );
      }
      if (/url\(("|')?https?:/i.test(render.image)) {
        problems.push(`内置背景 ${background.id}/${scheme} 含外部图片 URL（必须 CSS/SVG 生成）`);
      }
    }
  }
  return problems;
}

/**
 * N5 · 缩放轴移除（静态源码检查）：用户确认「信息密度 / 字号 / 圆角」三档退役。
 * 这条断言不看渲染结果，而是盯住源码里三处会发生回归的地方：
 *   1. `theme.tsx` 的 Appearance 覆盖轴与运行时写入；
 *   2. `Settings.tsx` 外观分区里不再渲染这些控件；
 *   3. i18n 里的退役文案 key 已清理，令牌默认值仍为 1（删控件不删令牌）。
 * 只测 DOM 的话，控件被换个 class 加回来或令牌被删都能溜过去。
 */
async function n5ScaleAxisProblems() {
  const problems = [];
  const theme = await readFile(new URL("../ui/src/theme.tsx", import.meta.url), "utf8");
  const interfaceStart = theme.indexOf("export interface Appearance");
  const interfaceEnd = theme.indexOf("\n}", interfaceStart);
  const appearanceInterface = theme.slice(interfaceStart, interfaceEnd);
  for (const field of ["fontScale", "density", "shapeScale"]) {
    if (new RegExp(`^\\s*${field}\\??:`, "m").test(appearanceInterface)) {
      problems.push(`Appearance 覆盖轴仍声明 ${field}`);
    }
  }
  const applyStart = theme.indexOf("function applyAppearance");
  const applyEnd = theme.indexOf("\n}\n", applyStart);
  const applyBody = theme.slice(applyStart, applyEnd);
  for (const name of ["--ds-font-scale", "--ds-density", "--ds-radius-scale"]) {
    if (applyBody.includes(`setVar(root, "${name}"`)) {
      problems.push(`applyAppearance 仍在写 ${name}`);
    }
  }
  if (!theme.includes('"dendrite.appearance.v5"') || !theme.includes('"dendrite.appearance.v4"')) {
    problems.push("theme.tsx 存储未迁移到 v5 或未兼容 v4 旧键");
  }

  const settings = await readFile(new URL("../ui/src/pages/Settings.tsx", import.meta.url), "utf8");
  for (const key of [
    "settings.density",
    "settings.fontScale",
    "settings.cornerStyle",
    "settings.cornerSharp",
  ]) {
    if (settings.includes(`t("${key}`)) problems.push(`设置页仍渲染已退役控件 ${key}`);
  }

  const zh = await readFile(new URL("../ui/src/i18n/zh-CN.ts", import.meta.url), "utf8");
  for (const key of ['"density":', '"densityDesc":', '"fontScale":', '"cornerStyle":']) {
    if (zh.includes(key)) problems.push(`zh-CN 仍残留已退役文案 key ${key}`);
  }

  const tokens = await readFile(
    new URL("../ui/src/styles/tokens.css", import.meta.url),
    "utf8",
  );
  for (const name of ["--ds-font-scale", "--ds-density", "--ds-radius-scale"]) {
    if (!new RegExp(`${name}:\\s*1;`).test(tokens)) {
      problems.push(`tokens.css 缺少 ${name} 默认值 1（删控件不能删令牌）`);
    }
  }
  return problems;
}

/**
 * N5 · 字体选择（静态）：安全字重是**写死的三档**，字体值必须过字符白名单，
 * 系统枚举走 Rust 命令而不是前端伪造列表。
 */
async function fontCommandProblems() {
  const problems = [];
  const fonts = await readFile(new URL("../ui/src/themes/fonts.ts", import.meta.url), "utf8");
  if (!/SAFE_UI_WEIGHTS\s*=\s*\[400,\s*500,\s*600\]/.test(fonts)) {
    problems.push("themes/fonts.ts 未锁定安全字重 400/500/600");
  }
  if (!fonts.includes("FONT_VALUE_PATTERN") || !fonts.includes("sanitizeFontFamily")) {
    problems.push("themes/fonts.ts 缺少字体值白名单校验（sanitizeFontFamily）");
  }
  if (!fonts.includes("detectCommonFonts")) {
    problems.push("themes/fonts.ts 缺少枚举失败时的降级检测");
  }
  const api = await readFile(new URL("../ui/src/api.ts", import.meta.url), "utf8");
  if (!api.includes('invoke<SystemFontsDto>("list_system_fonts")')) {
    problems.push("api.ts 未封装 list_system_fonts 命令");
  }
  const rust = await readFile(new URL("../ui/src-tauri/src/lib.rs", import.meta.url), "utf8");
  if (!rust.includes("fn list_system_fonts")) problems.push("Rust 未实现 list_system_fonts 命令");
  if (!rust.includes("list_system_fonts,")) {
    problems.push("generate_handler 未注册 list_system_fonts");
  }
  if (!rust.includes('"reg"') || !rust.includes("CurrentVersion\\Fonts")) {
    problems.push("字体枚举没有读系统注册表（reg query ...\\Fonts）");
  }
  return problems;
}

const EDGE_CANDIDATES = [
  "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
];

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function findBrowser() {
  for (const candidate of EDGE_CANDIDATES) if (existsSync(candidate)) return candidate;
  throw new Error("找不到 Edge / Chrome");
}

async function waitForDevTools(timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      if ((await fetch(`http://127.0.0.1:${PORT}/json/version`)).ok) return;
    } catch {
      /* 继续等 */
    }
    await sleep(200);
  }
  throw new Error("等不到 DevTools 端口");
}

/**
 * 等一个真实可用的页面 target。
 *
 * DevTools 端口先就绪、about:blank 页面后出现是常态（冷启动时会差几百毫秒）；
 * 另一方面 Windows 上残留的 headless 浏览器也会占着调试端口 —— 那种情况
 * `/json/list` 可能返回空列表。两种都靠轮询解决，别在第一次 fetch 上赌。
 */
async function waitForPageTarget(timeoutMs = 10000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
      const target = list.find((item) => item.type === "page");
      if (target) return target;
    } catch {
      /* 继续等 */
    }
    await sleep(200);
  }
  throw new Error("等不到可用的页面 target（可能有残留 headless 浏览器占着调试端口）");
}

class Session {
  constructor(socket) {
    this.socket = socket;
    this.nextId = 1;
    this.pending = new Map();
    this.consoleErrors = [];
    /** 静态资源加载失败（HTTP >= 400）的响应，用于"无 404"断言。 */
    this.networkErrors = [];
    socket.addEventListener("message", (event) => {
      const message = JSON.parse(event.data);
      if (message.method === "Runtime.consoleAPICalled" && message.params.type === "error") {
        this.consoleErrors.push(
          message.params.args.map((arg) => arg.value ?? arg.description ?? "").join(" "),
        );
      }
      if (message.method === "Runtime.exceptionThrown") {
        const details = message.params.exceptionDetails ?? {};
        const text =
          details.exception?.description ??
          details.exception?.value ??
          details.text ??
          "未捕获异常";
        const where = details.url ? ` @ ${details.url}:${details.lineNumber}:${details.columnNumber}` : "";
        this.consoleErrors.push(`${text}${where}`);
      }
      if (message.method === "Network.responseReceived") {
        const { response, type } = message.params;
        if (response.status >= 400) {
          this.networkErrors.push({ url: response.url, status: response.status, type });
        }
      }
      if (message.id && this.pending.has(message.id)) {
        const { resolve, reject } = this.pending.get(message.id);
        this.pending.delete(message.id);
        if (message.error) reject(new Error(message.error.message));
        else resolve(message.result);
      }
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
    const id = this.nextId++;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      this.socket.send(JSON.stringify({ id, method, params }));
      setTimeout(() => {
        if (this.pending.has(id)) {
          this.pending.delete(id);
          reject(new Error(`CDP 超时：${method}`));
        }
      }, 30000);
    });
  }

  /** 在页面里求值，返回 JSON 结果。 */
  async evaluate(expression) {
    const result = await this.send("Runtime.evaluate", {
      // 包成 async：检查里可以 await（例如点击标签后等 React 重渲染）
      expression: `(async () => { ${expression} })()`,
      returnByValue: true,
      awaitPromise: true,
    });
    if (result.exceptionDetails) {
      throw new Error(
        result.exceptionDetails.exception?.description ?? result.exceptionDetails.text,
      );
    }
    return result.result.value;
  }
}

// ---------------------------------------------------------------------------
//  页面内执行的检查
// ---------------------------------------------------------------------------

/** 通用：无横向溢出 + 无报错。 */
const COMMON = `
  const noOverflow = document.documentElement.scrollWidth <= window.innerWidth + 2;
  return {
    ok: noOverflow,
    detail: noOverflow
      ? "无横向溢出"
      : "页面出现横向溢出：" + document.documentElement.scrollWidth + " > " + window.innerWidth,
  };
`;

/**
 * 设置页（M2 · IA）：单页长滚动 + 左侧 6 个锚点分区，滚动定位真的生效。
 * 旧断言找的是「3 组 / 5 页签 / 两列网格」，页签已取消，整条按新 IA 重写。
 */
const SETTINGS_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const expected = [
    ['look', '外观'],
    ['launch', '启动'],
    ['network', '下载与网络'],
    ['account', '账户'],
    ['java', 'Java'],
    ['about', '关于'],
  ];

  const items = [...document.querySelectorAll('.settings-nav-item')];
  if (items.length !== expected.length) problems.push('设置锚点应为 6 个，实际 ' + items.length);
  for (const [id, label] of expected) {
    const item = items.find((el) => (el.textContent ?? '').trim() === label);
    if (!item) problems.push('缺少「' + label + '」锚点');
    const section = document.querySelector('.settings-section[data-anchor="' + id + '"]');
    if (!section) problems.push('缺少分区 data-anchor=' + id);
  }

  const tabs = document.querySelectorAll('.settings-content [role="tab"], .settings-content .tabs');
  if (tabs.length > 0) problems.push('设置页仍有页签（应改锚点）');

  const navJava = [...document.querySelectorAll('.nav-item')]
    .filter((item) => (item.textContent ?? '').includes('Java'));
  if (navJava.length > 0) problems.push('侧栏仍有一级「Java」入口（应并入设置）');

  // 锚点滚动定位：点「Java」→ 该分区应进入视口顶部附近，且滚动容器真的动过
  const scroller = document.querySelector('.settings-page');
  const javaItem = items.find((el) => (el.textContent ?? '').trim() === 'Java');
  if (scroller && javaItem) {
    javaItem.click();
    // 长页锚点滚动是平滑动画，轮询等到落点稳定（短等会读到动画中间位置）
    const javaSection = document.querySelector('.settings-section[data-anchor="java"]');
    let offset = null;
    for (let i = 0; i < 25; i += 1) {
      const box = javaSection?.getBoundingClientRect();
      offset = box ? Math.round(box.top - scroller.getBoundingClientRect().top) : null;
      if (offset !== null && offset >= -24 && offset <= 220) break;
      await sleep(120);
    }
    if (scroller.scrollTop <= 0) problems.push('点击 Java 锚点后设置页没有滚动');
    if (offset === null || offset < -24 || offset > 220) {
      problems.push('点击 Java 锚点后分区没有滚到视口顶部附近（offset=' + offset + '）');
    }
    // 落点到位后滚动事件可能还在处理最后一帧，等一拍再读高亮
    await sleep(350);
    const active = items.find((el) => el.classList.contains('active'));
    if (!active || (active.textContent ?? '').trim() !== 'Java') problems.push('锚点高亮没有跟随到 Java');
    // 回到页首，避免影响同页后续「卡片规格 / 字号 / 图标」断言
    items[0].click();
    await sleep(900);
  } else {
    problems.push('缺少设置页滚动容器或 Java 锚点，无法验证滚动定位');
  }

  const grid = document.querySelector('.settings-grid');
  if (!grid) problems.push('缺少 .settings-grid 两列网格');
  else {
    const tracks = getComputedStyle(grid).gridTemplateColumns.split(' ').filter(Boolean);
    if (tracks.length !== 2) problems.push('设置页卡片网格应为两列，实际 ' + tracks.length + ' 列');
  }

  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '设置单页：6 个锚点分区（外观/启动/下载与网络/账户/Java/关于），点击锚点滚动定位与高亮跟随均生效，无页签',
  };
`;

/**
 * 设置 Java 分区（M3 重做）：
 *   一屏 = 一张卡。默认 Java 下拉（一步切换全局默认 / 恢复自动选择）+ 一行规则说明
 *   + 「已安装 N 个」折叠
 *   （行内版本/来源/路径/删除）+ 「下载 Java…」一层抽屉（版本/大小/安装/进度）。
 *   旧的候选列表常驻、适配评分、扫描耗时、搜索框、来源位置列表必须不再出现。
 */
const JAVA_TAB_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(700);

  const anchor = [...document.querySelectorAll('.settings-nav-item')]
    .find((item) => (item.textContent ?? '').trim().startsWith('Java'));
  if (!anchor) return { ok: false, detail: '设置页没有 Java 锚点' };
  anchor.click();
  await sleep(1600);

  const page = document.querySelector('.java-settings');
  if (!page) return { ok: false, detail: '点击 Java 锚点后没有渲染 .java-settings' };
  const section = document.querySelector('.settings-section[data-anchor="java"]');
  const scroller = document.querySelector('.settings-page');
  let offset = null;
  for (let i = 0; i < 60; i += 1) {
    if (section && scroller) {
      offset = Math.round(section.getBoundingClientRect().top - scroller.getBoundingClientRect().top);
      if (offset >= -24 && offset <= 220) break;
    }
    await sleep(100);
  }
  if (offset === null || offset < -24 || offset > 220) {
    problems.push('Java 锚点没有把分区滚到视口顶部附近（offset=' + offset + '）');
  }

  // 一屏一张卡；页签 / 搜索 / 旧结构必须清掉
  const cards = [...page.querySelectorAll('.ui-card, .ds-card')];
  if (cards.length !== 1) problems.push('Java 分区应只有 1 张卡，实际 ' + cards.length);
  if (page.querySelector('.segmented, [role="tab"], .java-search, .java-toolbar')) {
    problems.push('Java 分区里仍有页签 / 搜索 / 旧工具栏');
  }
  for (const gone of ['.java-stats', '.java-locations', '.java-candidate', '.settings-help']) {
    if (page.querySelector(gone)) problems.push('Java 分区仍保留旧结构：' + gone);
  }
  if (section && section.getBoundingClientRect().height > window.innerHeight) {
    problems.push('Java 分区收起态超出一屏：' + Math.round(section.getBoundingClientRect().height) + 'px');
  }

  // 默认 Java：一个下拉，一步切换全局默认；能选具体运行时、也能恢复自动选择
  const defaultRow = [...page.querySelectorAll('.setting-row')]
    .find((row) => (row.textContent ?? '').includes('默认 Java'));
  const defaultBlock = defaultRow?.closest('.java-default-block') ?? defaultRow;
  if (!defaultRow) {
    problems.push('缺少「默认 Java」行');
  } else {
    if (!(defaultBlock.textContent ?? '').includes('按目标游戏版本匹配')) {
      problems.push('缺少说明：自动选择 = 按目标游戏版本匹配');
    }
    if (!(defaultBlock.textContent ?? '').includes('实例单独指定时以实例为准')) {
      problems.push('缺少实例优先级提示');
    }
    const select = defaultRow.querySelector('select');
    if (!select) {
      problems.push('缺少「默认 Java」下拉');
    } else {
      const options = [...select.options];
      if (options.length < 2) problems.push('默认 Java 下拉没有列出运行时');
      if (!options.some((option) => (option.textContent ?? '').includes('自动选择'))) {
        problems.push('默认 Java 下拉缺少「自动选择（推荐）」');
      }
      if (select.value !== '') problems.push('默认 Java 初始应为自动选择，实际 ' + select.value);
      const runtimeOption = options.find((option) => option.value !== '');
      if (!runtimeOption) {
        problems.push('默认 Java 下拉没有可选的运行时');
      } else {
        // 原生 setter + change 事件：驱动 React 受控 select（等价真实用户选择）
        const setValue = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value').set;
        setValue.call(select, runtimeOption.value);
        select.dispatchEvent(new Event('change', { bubbles: true }));
        await sleep(600);
        const after = defaultRow.querySelector('select');
        if (!after || after.value !== runtimeOption.value) {
          problems.push('选择运行时后默认 Java 没有生效（value=' + (after ? after.value : '?') + '）');
        }
        const current = after || select;
        setValue.call(current, '');
        current.dispatchEvent(new Event('change', { bubbles: true }));
        await sleep(600);
        const restored = defaultRow.querySelector('select');
        if (!restored || restored.value !== '') {
          problems.push('恢复自动选择失败（value=' + (restored ? restored.value : '?') + '）');
        }
      }
    }
  }

  // 已安装 N 个：默认收起 → 展开后每行有版本 / 路径 / 来源 / 删除
  const toggle = page.querySelector('.java-installed-toggle');
  if (!toggle) {
    problems.push('缺少「已安装 N 个」折叠入口');
  } else {
    if (!/已安装\\s*\\d+\\s*个/.test(toggle.textContent ?? '')) {
      problems.push('折叠入口没有显示「已安装 N 个」：' + (toggle.textContent ?? '').trim().slice(0, 24));
    }
    if (page.querySelector('.java-runtime-row')) problems.push('已安装列表默认应收起');
    toggle.click();
    await sleep(300);
    const rows = [...page.querySelectorAll('.java-runtime-row')];
    if (rows.length < 3) problems.push('展开后已安装运行时过少：' + rows.length);
    const paths = rows.filter((row) => (row.querySelector('.java-runtime-path')?.textContent ?? '').trim() !== '');
    if (paths.length !== rows.length) problems.push('部分运行时行没有显示路径');
    const sourced = rows.filter((row) => (row.querySelector('.java-runtime-source')?.textContent ?? '').trim() !== '');
    if (sourced.length !== rows.length) problems.push('部分运行时行没有显示来源');
    const deletes = rows.filter((row) =>
      [...row.querySelectorAll('button')].some((b) => (b.getAttribute('aria-label') ?? '').includes('删除')));
    if (deletes.length === 0) problems.push('启动器安装的运行时没有删除入口');
    toggle.click();
    await sleep(200);
  }

  // 下载 Java…：一层抽屉 = 版本 + 大小 + 安装；安装要有真实进度
  const downloadButton = [...page.querySelectorAll('button')]
    .find((button) => (button.textContent ?? '').includes('下载 Java'));
  if (!downloadButton) {
    problems.push('缺少「下载 Java…」入口');
  } else {
    downloadButton.click();
    await sleep(800);
    const drawer = document.querySelector('.drawer');
    if (!drawer) {
      problems.push('点「下载 Java…」没有打开抽屉');
    } else {
      const candidates = [...drawer.querySelectorAll('.java-candidate')];
      if (candidates.length < 3) problems.push('下载抽屉里的版本过少：' + candidates.length);
      const sized = candidates.filter((row) =>
        /(KB|MB|GB)/.test(row.querySelector('.java-candidate-size')?.textContent ?? ''));
      if (sized.length !== candidates.length) problems.push('下载抽屉没有给出版本大小');
      const install = [...drawer.querySelectorAll('button')]
        .find((button) => (button.textContent ?? '').includes('安装'));
      if (!install) {
        problems.push('下载抽屉没有安装按钮');
      } else {
        install.click();
        await sleep(320);
        if (!drawer.querySelector('.java-install-progress .progress')) {
          problems.push('点安装后没有出现进度条');
        }
        await sleep(1400);
      }
      const close = drawer.querySelector('.drawer-head .icon-btn');
      if (close) close.click();
      await sleep(300);
    }
  }

  // 清理：回到页首，避免影响同页后续「卡片规格 / 字号 / 图标」断言
  const navItems = [...document.querySelectorAll('.settings-nav-item')];
  if (navItems[0]) {
    navItems[0].click();
    await sleep(900);
  }

  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      'Java 分区一屏一张卡：默认 Java 下拉一步切换（选运行时生效 / 恢复自动选择清空）+ 一行规则 + 已安装折叠（版本/路径/来源/删除）+ 下载抽屉（版本/大小/安装/进度）',
  };
`;

/**
 * 文案密度（M3「不话多」标准）：一屏解释性文字 ≤3 行。
 *   · 页面 / 分区副标题 ≤1 行（subtitle 只回答“这页能做什么”）；
 *   · 段落级说明每段 ≤3 行、单卡合计 ≤3 行；
 *   · 不许出现 120 字以上的「设计说明」式长文；
 *   · Java 分区只允许一行解释：自动选择 = 按目标游戏版本匹配。
 */
const COPY_DENSITY_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(700);
  const lines = (el) => {
    const style = getComputedStyle(el);
    const lh = parseFloat(style.lineHeight) || 16;
    return Math.max(1, Math.round(el.getBoundingClientRect().height / lh));
  };
  const clip = (el) => (el.textContent || '').trim().replace(/\\s+/g, ' ').slice(0, 22);

  const pageSubtitle = document.querySelector('.ds-page-subtitle');
  if (pageSubtitle && lines(pageSubtitle) > 1) problems.push('页面副标题超过 1 行');
  for (const el of [...document.querySelectorAll('.settings-section > .ds-section-header .ds-section-subtitle')]) {
    const n = lines(el);
    if (n > 1) problems.push('分区副标题超过 1 行（' + n + '）：' + clip(el));
  }

  const cards = [...document.querySelectorAll('.settings-grid > .ui-card, .settings-grid > .ds-card')];
  for (const card of cards) {
    const paragraphs = [...card.querySelectorAll('p')]
      .filter((el) => !el.closest('.ds-error, .ds-page') && (el.textContent || '').trim().length > 6);
    let total = 0;
    for (const paragraph of paragraphs) {
      const n = lines(paragraph);
      total += n;
      if (n > 3) problems.push('一段说明超过 3 行（' + n + '）：' + clip(paragraph));
    }
    if (total > 3) problems.push('一张卡的段落说明合计 ' + total + ' 行（上限 3）：' + clip(card));
  }

  const long = [...document.querySelectorAll('.settings-section p, .settings-section .settings-help')]
    .filter((el) => (el.textContent || '').trim().length > 120);
  if (long.length > 0) {
    problems.push('超过 120 字的说明段落 ' + long.length + ' 处：' + long.map(clip).slice(0, 3).join(' / '));
  }

  const java = document.querySelector('.java-settings');
  if (!java) {
    problems.push('缺少 Java 分区');
  } else {
    const text = java.textContent || '';
    if (!text.includes('自动选择 = 按目标游戏版本匹配')) {
      problems.push('Java 分区缺少唯一允许的说明「自动选择 = 按目标游戏版本匹配」');
    }
    const helpLines = [...java.querySelectorAll('p')]
      .filter((el) => (el.textContent || '').trim().length > 6)
      .reduce((sum, el) => sum + lines(el), 0);
    if (helpLines > 1) problems.push('Java 分区解释性段落 ' + helpLines + ' 行（上限 1 行）');
  }

  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '文案密度达标：页面/分区副标题各 1 行、每段说明 ≤3 行、单卡说明合计 ≤3 行、Java 分区只有一行规则说明',
  };
`;


/**
 * 一级导航（M2 · IA）：恰好 4 项（主页 / 实例 / 下载 / 设置）。
 * REFINED-MATRIX §3.2 硬规则：一级页面 ≤4；账户、崩溃诊断、关于、条款不再占一级入口。
 */
const NAV_IA_CHECK = `
  const problems = [];
  const items = [...document.querySelectorAll('.nav-item')];
  const labels = items.map((item) => (item.textContent ?? '').trim());
  const expected = ['主页', '实例', '下载', '设置'];
  if (items.length !== 4) problems.push('一级导航应为 4 项，实际 ' + items.length + '（' + labels.join(' / ') + '）');
  for (const label of expected) {
    if (!labels.includes(label)) problems.push('缺少一级入口「' + label + '」');
  }
  for (const gone of ['账户', '崩溃诊断', '关于', '服务条款', 'Java']) {
    if (labels.includes(gone)) problems.push('「' + gone + '」仍是一级入口（应收进设置/主页入口）');
  }
  const active = [...document.querySelectorAll('.nav-item[aria-current="page"]')];
  if (active.length !== 1) problems.push('一级导航选中项应恰好 1 个，实际 ' + active.length);
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '一级导航 4 项（主页 / 实例 / 下载 / 设置），账户/诊断/关于/条款不再占一级入口，选中项唯一',
  };
`;

/** 设置页「关于」分区：关于入口只有这一个，且 1 次点击能进关于页。 */
const ABOUT_ENTRY_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const anchors = [...document.querySelectorAll('.settings-nav-item')]
    .filter((item) => (item.textContent ?? '').trim() === '关于');
  if (anchors.length !== 1) problems.push('设置页「关于」锚点应为 1 个，实际 ' + anchors.length);
  if (anchors.length === 1) {
    anchors[0].click();
    await sleep(600);
    const links = [...document.querySelectorAll('.settings-section[data-anchor="about"] button')]
      .filter((button) => (button.textContent ?? '').includes('完整关于'));
    if (links.length !== 1) {
      problems.push('关于分区应有 1 个「完整关于与许可」入口，实际 ' + links.length);
    } else {
      links[0].click();
      await sleep(600);
      if (!document.querySelector('.about-page')) problems.push('点「完整关于与许可」没有进入关于页');
      if (!document.querySelector('.nav-item[aria-current="page"]')) problems.push('关于页没有高亮所属一级导航');
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '「关于」入口唯一：设置→关于锚点→完整关于与许可（1 次点击进关于页）',
  };
`;

/**
 * M8 · 代表性路径点击深度 ≤2（IA-AUDIT §3 的可执行抽查）。
 *
 * 只数「导航点击」：侧栏、设置锚点、行内入口、标题栏胶囊；最后一步执行动作不计
 * （与 docs/design/IA-AUDIT.md 的判定口径一致）。六条路径覆盖 M2 定的常用操作：
 * 账户 / 看日志 / 下载 Java / 实例抽屉 / 版本安装 / 重新查看引导。
 */
const CLICK_DEPTH_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const norm = (value) => String(value || "").replace(/[\\s\\u00a0]+/g, " ").trim();
  const measure = (name, clicks, ok, hint) => {
    if (!ok) problems.push(name + " 不可达（" + hint + "）");
    else if (clicks > 2) problems.push(name + " 需要 " + clicks + " 次导航点击（>2）");
  };
  const navTo = async (label) => {
    const item = [...document.querySelectorAll(".nav-item")]
      .find((el) => norm(el.textContent) === label);
    if (!item) { problems.push("侧栏缺少「" + label + "」"); return false; }
    item.click();
    await sleep(1100);
    return true;
  };
  const waitFor = async (selector, timeout = 3000) => {
    const started = Date.now();
    while (Date.now() - started < timeout) {
      const found = document.querySelector(selector);
      if (found) return found;
      await sleep(100);
    }
    return null;
  };
  await sleep(900);

  // A. 账户：侧栏账户卡 1 次点击 → 账户页（标题栏胶囊已按用户要求移除）
  const accountCard = document.querySelector(".nav-rail .nav-account");
  if (!accountCard) problems.push("侧栏缺少账户卡");
  else {
    accountCard.click();
    await sleep(1100);
    const title = document.querySelector(".title-bar-page");
    measure("账户管理（侧栏账户卡）", 1, Boolean(title) && norm(title.textContent) === "账户",
      "侧栏账户卡没有 1 次点击到账户页");
  }

  // B. 主页最近实例行内「日志」：1 次点击直接展开控制台
  await navTo("主页");
  const logButton = [...document.querySelectorAll(".home-inst-actions button")]
    .find((button) => String(button.getAttribute("aria-label") || "").includes("日志"));
  if (!logButton) problems.push("主页最近实例行内缺少「日志」入口");
  else {
    logButton.click();
    await sleep(700);
    measure("查看游戏日志（主页行内）", 1, Boolean(document.querySelector(".console")),
      "行内日志按钮没有展开控制台");
  }

  // C. Java 下载：设置（1）+ Java 锚点（2）→ 分区内的下载抽屉
  if (await navTo("设置")) {
    const anchor = [...document.querySelectorAll(".settings-nav-item")]
      .find((item) => norm(item.textContent).startsWith("Java"));
    if (!anchor) problems.push("设置页缺少 Java 锚点");
    else {
      anchor.click();
      await sleep(1600);
      const java = document.querySelector(".java-settings");
      if (!java) problems.push("Java 锚点没有渲染 Java 分区");
      else {
        const download = [...java.querySelectorAll("button")]
          .find((button) => norm(button.textContent).includes("下载 Java"));
        if (!download) problems.push("Java 分区缺少「下载 Java」入口");
        else {
          download.click();
          const drawer = await waitFor(".java-drawer");
          measure("下载 Java（设置→Java 锚点）", 2, Boolean(drawer), "下载入口没有打开下载抽屉");
          const close = drawer ? drawer.querySelector(".drawer-head .icon-btn") : null;
          if (close) { close.click(); await sleep(300); }
        }
      }
    }
  }

  // D. 实例抽屉：实例页（1）+ 点行（2）
  if (await navTo("实例")) {
    const row = await waitFor(".instance-card-head");
    if (!row) problems.push("实例页没有实例行");
    else {
      row.click();
      await sleep(800);
      measure("实例详情抽屉（实例页→行）", 2, Boolean(document.querySelector(".drawer")),
        "点实例行没有打开抽屉");
      const close = document.querySelector(".drawer .drawer-head .icon-btn");
      if (close) { close.click(); await sleep(300); }
    }
  }

  // E. 安装版本：下载（1）+ 点版本行（2）→ 右侧就地安装配置（R8 P0-5：行内不再有
  //    「安装」按钮，点整行 = 选中；主操作永远是右栏 dock 的唯一按钮）
  if (await navTo("下载")) {
    const row = await waitFor(".version-table-row");
    if (!row) problems.push("下载页版本表没有版本行");
    else {
      row.click();
      await sleep(1000);
      const inlineSelected = document.querySelector(".download-install-summary-title");
      const jumped = Boolean(document.querySelector(".install-page"));
      measure("安装游戏版本（下载→点版本行→就地配置）", 2,
        Boolean(inlineSelected) && !jumped,
        jumped ? "点版本行跳到了独立安装页（应就地配置）" : "点版本行没有在右侧 dock 显示所选版本");
    }
  }

  // F. 重新查看引导：设置（1）+ 关于锚点（2）→ 关于分区入口
  if (await navTo("设置")) {
    const anchor = [...document.querySelectorAll(".settings-nav-item")]
      .find((item) => norm(item.textContent) === "关于");
    if (!anchor) problems.push("设置页缺少关于锚点");
    else {
      anchor.click();
      await sleep(1300);
      const entry = [...document.querySelectorAll("button")]
        .find((button) => norm(button.textContent) === "重新查看引导");
      measure("重新查看引导（设置→关于锚点）", 2, Boolean(entry), "关于分区没有「重新查看引导」入口");
    }
  }

  return {
    ok: problems.length === 0,
    detail: problems.join("；") ||
      "代表性路径均 ≤2 次导航点击：侧栏账户卡 1 / 主页行内日志 1 / Java 下载 2 / 实例抽屉 2 / 版本安装 2 / 重新查看引导 2",
  };
`;

/** 关于页内容：版本、AGPL 许可、HMCL 素材来源必须都在，且无历史品牌残留。 */
const ABOUT_CHECK = `
  const problems = [];
  const page = document.querySelector('.about-page');
  if (!page) return { ok: false, detail: '找不到 .about-page' };
  const text = page.textContent ?? '';
  const hits = ['xycraft', 'XYCraft'].filter((word) => text.includes(word));
  if (hits.length) problems.push('关于页仍残留：' + hits.join(', '));
  if (!text.includes('Dendrite Launcher')) problems.push('缺少应用名称');
  if (!text.includes('v${EXPECTED_VERSION}')) problems.push('缺少当前版本号 v${EXPECTED_VERSION}');
  if (!text.includes('Affero')) problems.push('缺少应用许可（AGPL）');
  if (!text.includes('Copyright (C) huangyuhui and contributors')) problems.push('缺少 HMCL 素材版权声明');
  if (!text.includes('GPL v3')) problems.push('缺少素材许可说明');
  const links = [...document.querySelectorAll('.about-links a')].map((a) => a.getAttribute('href') ?? '');
  if (links.length !== 2 || links.some((href) => !href)) problems.push('素材许可 / 来源下载链接缺失');
  // 卡片顺序即阅读顺序，缺一张就说明某段说明被误删了（曾经整段删过素材版权声明）
  const expected = [
    '版本与运行环境', '数据目录', '数据与隐私', '技术构成',
    '开源许可', '素材来源与致谢', '免责声明', '遇到问题时',
  ];
  const titles = [...document.querySelectorAll('.about-page .card-title')]
    .map((el) => (el.textContent ?? '').trim());
  const missing = expected.filter((title) => !titles.includes(title));
  if (missing.length) problems.push('缺少卡片：' + missing.join('、'));
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '关于页含版本、AGPL 许可、HMCL 素材来源与两份下载链接，且无历史残留',
  };
`;

/**
 * 页面内通用探针：令牌 → 计算色 → 对比度 / 可见性。
 * 各断言只用 tokens.css 的语义令牌算值，不信任硬编码色值。
 */
const DS_HELPERS = `
  const rootStyle = getComputedStyle(document.documentElement);
  const token = (name) => {
    const probe = document.createElement("div");
    probe.style.color = "var(" + name + ")";
    document.body.append(probe);
    const value = getComputedStyle(probe).color;
    probe.remove();
    return value;
  };
  const rgbOf = (value) => {
    const match = String(value).match(/[\\d.]+/g);
    if (!match) return null;
    const nums = match.slice(0, 3).map(Number);
    if (match.length >= 4 && Number(match[3]) === 0) return null;
    return nums.some((n) => Number.isNaN(n)) ? null : nums;
  };
  const linear = (v) => {
    const n = v / 255;
    return n <= 0.04045 ? n / 12.92 : Math.pow((n + 0.055) / 1.055, 2.4);
  };
  const luminance = (color) => 0.2126 * linear(color[0]) + 0.7152 * linear(color[1]) + 0.0722 * linear(color[2]);
  const contrastRatio = (a, b) => {
    if (!a || !b) return 0;
    const x = luminance(a);
    const y = luminance(b);
    return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
  };
  const sameColor = (a, b) => {
    const ca = rgbOf(a);
    const cb = rgbOf(b);
    return Boolean(ca && cb && ca.join(",") === cb.join(","));
  };
  const visible = (el) => {
    const rect = el.getBoundingClientRect();
    return rect.width > 0 && rect.height > 0;
  };
  const px = (value) => Math.round(parseFloat(value) * 100) / 100;
  const pushProblem = (list, message) => {
    if (!list.includes(message)) list.push(message);
  };
`;

/**
 * 关于页外观（保护新设计系统）：
 * 卡片 = --ds-surface-1 + 1px 刻线 + 圆角 8 + 内距 16 + 零阴影；两列网格。
 * 旧断言要求 16px 圆角 / 24px 内距（内容平台时代），已按 DESIGN.md 改写。
 */
const ABOUT_TOKEN_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const cards = [...document.querySelectorAll('.about-page .ds-card, .about-page .ui-card')].filter(visible);
  if (cards.length < 6) problems.push('关于页卡片数量异常：' + cards.length);
  const surface1 = token('--ds-surface-1');
  for (const card of cards) {
    const style = getComputedStyle(card);
    if (px(style.borderRadius) !== 8) problems.push('卡片圆角不是 8px：' + style.borderRadius);
    if (px(style.paddingTop) !== 16 || px(style.paddingLeft) !== 16) {
      problems.push('卡片内距不是 16px：' + style.paddingTop + ' / ' + style.paddingLeft);
    }
    if (px(style.borderTopWidth) !== 1) problems.push('卡片缺少 1px 描边：' + style.borderTopWidth);
    if (style.boxShadow !== 'none') problems.push('卡片出现阴影（应为 none）：' + style.boxShadow);
    if (!sameColor(style.backgroundColor, surface1)) {
      problems.push('卡片底色不是 --ds-surface-1：' + style.backgroundColor);
    }
  }
  const grid = document.querySelector('.about-page .about-grid');
  if (!grid) problems.push('缺少 .about-grid');
  else {
    const tracks = getComputedStyle(grid).gridTemplateColumns.split(' ').filter(Boolean);
    if (tracks.length !== 2) problems.push('关于页应为两列网格，实际 ' + tracks.length + ' 列');
  }
  if (!document.querySelector('.about-page .about-row-value.mono')) problems.push('缺少等宽取值行');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('关于页 ' + cards.length + ' 张卡片均为 --ds-surface-1 底色 / 圆角 8 / 内距 16 / 1px 描边 / 零阴影，两列网格'),
  };
`;

/**
 * 设计令牌一致（保护新设计系统 · 石墨仪器 × Fluent）：
 *   · 默认深色出厂；
 *   · 卡片 = --ds-surface-1（= --ds-layer-1）+ 1px 刻线 + 圆角 8 + 内距 16 + 零阴影；
 *   · 主按钮 = --ds-accent-solid（= --ds-accent-fill）底 + --ds-on-accent 字、
 *     32 高 / 圆角 4（Fluent 控件档）/ 14-500；
 *   · 同屏恰好一个填充主按钮；
 *   · 表面阶梯 canvas < surface-1 < surface-2 < surface-3（逐级变亮）；
 *   · 旧 --md-* / --ui-* 令牌零残留。
 *
 * 旧断言找的是 `.hero-card / .ui-input / .launch-btn`（内容平台时代的选择器与
 * Google Blue 主色），两套令牌已退役，故整条重写；旧规则去向见 docs/design/REVIEW.md。
 */
const TOKEN_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const page = document.querySelector('.ds-page');
  if (!page) return { ok: false, detail: '找不到 .ds-page（页面骨架不是 PageShell）' };

  if (document.documentElement.getAttribute('data-scheme') !== 'dark') {
    problems.push('默认外观不是深色：' + document.documentElement.getAttribute('data-scheme'));
  }

  const card = [...page.querySelectorAll('.ds-card')].filter(visible)[0];
  if (!card) problems.push('主页没有 .ds-card（启动区应为 Card）');
  else {
    const style = getComputedStyle(card);
    if (px(style.borderRadius) !== 8) problems.push('卡片圆角不是 8px：' + style.borderRadius);
    if (px(style.paddingTop) !== 16 || px(style.paddingLeft) !== 16) {
      problems.push('卡片内距不是 16px：' + style.paddingTop + ' / ' + style.paddingLeft);
    }
    if (px(style.borderTopWidth) !== 1) problems.push('卡片缺少 1px 描边：' + style.borderTopWidth);
    if (style.boxShadow !== 'none') problems.push('中性卡片出现阴影（应为 none）：' + style.boxShadow);
    if (!sameColor(style.backgroundColor, token('--ds-surface-1'))) {
      problems.push('卡片底色不是 --ds-surface-1：' + style.backgroundColor);
    }
  }

  const filled = [...page.querySelectorAll('.btn-filled, .ui-button-primary')].filter(visible);
  if (filled.length !== 1) {
    problems.push('主页填充主按钮应恰好 1 个，实际 ' + filled.length + ' 个'
      + (filled.length ? '（' + filled.map((el) => (el.textContent || '').trim()).join(' / ') + '）' : ''));
  }
  const primary = filled[0];
  if (primary) {
    const style = getComputedStyle(primary);
    if (!sameColor(style.backgroundColor, token('--ds-accent-solid'))) {
      problems.push('主按钮底色不是 --ds-accent-solid：' + style.backgroundColor);
    }
    if (!sameColor(style.color, token('--ds-on-accent'))) {
      problems.push('主按钮文字色不是 --ds-on-accent：' + style.color);
    }
    // 大号场景（DESIGN.md 控件高 32/36）：主页「启动游戏」是 36 大号按钮；
    // 其余主按钮仍必须 32。N4 起启动按钮刻意用 36 档并保持唯一.
    const expectedHeight = primary.classList.contains('is-large') ? 36 : 32;
    if (Math.round(primary.getBoundingClientRect().height) !== expectedHeight) {
      problems.push('主按钮高度不是 ' + expectedHeight + '：' + primary.getBoundingClientRect().height);
    }
    if (px(style.borderRadius) !== 4) problems.push('主按钮圆角不是 4px：' + style.borderRadius);
    if (Math.round(px(style.fontSize)) !== 14 || style.fontWeight !== '500') {
      problems.push('主按钮文字不是 14/500：' + style.fontSize + '/' + style.fontWeight);
    }
  }

  // 表面阶梯：深色下必须逐级变亮（卡片比页面暗是旧 P0）
  const ladder = ['--ds-canvas', '--ds-surface-1', '--ds-surface-2', '--ds-surface-3']
    .map((name) => luminance(rgbOf(token(name))));
  if (!(ladder[0] < ladder[1] && ladder[1] < ladder[2] && ladder[2] < ladder[3])) {
    problems.push('表面阶梯没有逐级变亮（canvas < surface-1 < surface-2 < surface-3）：' + ladder.map((v) => v.toFixed(4)).join(' / '));
  }

  for (const legacy of ['--md-primary', '--md-surface', '--ui-card', '--ui-background']) {
    if (rootStyle.getPropertyValue(legacy).trim() !== '') problems.push('旧令牌仍在定义：' + legacy);
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '主页真实样式：Card = --ds-surface-1 + 1px + 圆角 8 + 内距 16 + 零阴影；唯一填充主按钮 = --ds-accent-solid（32 / 大号 36 高 / 圆角 4 / 14-500）；表面逐级变亮；旧 --md-* / --ui-* 令牌零残留',
  };
`;

/**
 * 页面骨架：标题栏 40 / 侧栏 216 / 一级导航 4 项 / 标题栏里的页面名 h1（14/600）/
 * 内容区；同屏填充主按钮 ≤ 1。所有一级页面共用一条断言。
 *
 * R8 P0-1 同步：页面标题从内容区（24/600 PageShell h1 + 副标题）移进 40px 标题栏
 * （14/600，HMCL 口径）。旧断言要求「h1 在 .ds-page 内、24/600」——那层页面 chrome
 * 已删除，改为断言：全页唯一 h1 在标题栏、字号 14/600、内容区不再有页面 h1。
 */
const SHELL_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const titlebar = document.querySelector('.title-bar');
  if (!titlebar) problems.push('缺少标题栏 .title-bar');
  else {
    const height = Math.round(titlebar.getBoundingClientRect().height);
    if (height !== 40) problems.push('标题栏高度不是 40：' + height);
  }
  const nav = document.querySelector('.nav-rail');
  if (!nav) problems.push('缺少侧栏 .nav-rail');
  else if (!nav.classList.contains('nav-compact')) {
    const width = Math.round(nav.getBoundingClientRect().width);
      if (width !== 216) problems.push('侧栏宽度不是 216：' + width);
  }
  const navItems = [...document.querySelectorAll('.nav-rail .nav-item')];
  if (navItems.length !== 4) problems.push('一级导航应为 4 项，实际 ' + navItems.length);
  const pages = [...document.querySelectorAll('.ds-page')].filter(visible);
  if (pages.length !== 1) problems.push('PageShell 的 .ds-page 应恰好 1 个，实际 ' + pages.length);
  const h1s = [...document.querySelectorAll('h1')].filter(visible);
  if (h1s.length !== 1) problems.push('页面 h1 应恰好 1 个，实际 ' + h1s.length);
  else {
    const h1 = h1s[0];
    if (!h1.closest('.title-bar')) problems.push('页面 h1 不在标题栏内（R8 P0-1：标题应进标题栏）');
    if (h1.closest('.ds-page')) problems.push('内容区仍有页面 h1（应进标题栏）');
    if (!h1.classList.contains('title-bar-page')) problems.push('标题栏 h1 缺少 .title-bar-page');
    const style = getComputedStyle(h1);
    if (Math.round(px(style.fontSize)) !== 14 || style.fontWeight !== '600') {
      problems.push('标题栏页面名不是 14/600：' + style.fontSize + '/' + style.fontWeight);
    }
    if (!(h1.textContent || '').trim()) problems.push('页面标题为空');
  }
  if (document.querySelector('.ds-page-subtitle, .ds-page-head')) {
    problems.push('内容区仍有页面级副标题/页头（R8 P0-1 已删除）');
  }
  if (!document.querySelector('.ds-page .ds-page-body')) problems.push('PageShell 缺少内容区 .ds-page-body');
  const inner = document.querySelector('.ds-page-inner');
  if (inner) {
    const maxWidth = getComputedStyle(inner).maxWidth;
    if (maxWidth !== '1120px' && maxWidth !== 'none') problems.push('内容最大宽不是 1120：' + maxWidth);
  }
  const filled = [...document.querySelectorAll('.ds-page .btn-filled, .ds-page .ui-button-primary')].filter(visible);
  if (filled.length > 1) {
    problems.push('同屏填充主按钮超过 1 个：' + filled.map((el) => (el.textContent || '').trim()).join(' / '));
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('骨架统一：标题栏 40（页面名 h1 14/600）+ 侧栏 216 + 一级导航 4 项 + 内容区无页级 chrome；填充主按钮 ' + filled.length + ' 个'),
  };
`;

/**
 * 卡片规格：--ds-surface-1 + 1px 刻线 + 圆角 8 + 内距 16 + 零阴影；不嵌套卡片。
 * 允许两种受控变体：is-compact（内距 12）、is-inset（surface-2 卡内分组）。
 */
const CARD_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const cards = [...document.querySelectorAll('.ds-card, .ui-card')].filter(visible);
  if (cards.length === 0) return { ok: false, detail: '当前页没有卡片可校验' };
  const surface1 = token('--ds-surface-1');
  const surface2 = token('--ds-surface-2');
  for (const card of cards) {
    const style = getComputedStyle(card);
    const inset = card.classList.contains('is-inset');
    const compact = card.classList.contains('is-compact') || card.classList.contains('ui-card-compact');
    if (px(style.borderRadius) !== 8) problems.push('卡片圆角不是 8px：' + style.borderRadius);
    if (px(style.borderTopWidth) !== 1) problems.push('卡片缺少 1px 描边：' + style.borderTopWidth);
    if (style.boxShadow !== 'none') problems.push('卡片出现阴影（应为 none）：' + style.boxShadow);
    if (inset) {
      if (!sameColor(style.backgroundColor, surface2)) problems.push('卡内分组底色不是 surface-2：' + style.backgroundColor);
    } else {
      const padding = compact ? 12 : 16;
      if (px(style.paddingTop) !== padding || px(style.paddingLeft) !== padding) {
        problems.push('卡片内距不是 ' + padding + 'px：' + style.paddingTop + ' / ' + style.paddingLeft);
      }
      if (!sameColor(style.backgroundColor, surface1)) problems.push('卡片底色不是 --ds-surface-1：' + style.backgroundColor);
    }
  }
  const nested = [...document.querySelectorAll('.ds-card .ds-card, .ds-card .ui-card, .ui-card .ds-card, .ui-card .ui-card')]
    .filter((el) => visible(el) && !el.classList.contains('is-flat'));
  if (nested.length > 0) problems.push('出现嵌套卡片：' + nested.length + ' 张');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('卡片 ' + cards.length + ' 张：radius 8 / padding 16 / 1px 描边 / 零阴影 / surface-1，无嵌套'),
  };
`;

/**
 * 圆角封闭集合（REFINED-MATRIX §4.3）：卡片与浮层 8、控件/chip/徽标 4。
 * 状态点、开关、滑块这些「圆」形控件用 50%/999px 的已知例外；无 ≥12 与药丸按钮。
 */
const RADIUS_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const rules = [
    ['.ds-page .ds-card', [8], '卡片'],
    ['.ds-page .btn', [4], '按钮'],
    ['.ds-page .icon-btn', [4], '图标按钮'],
    ['.ds-page .chip:not(.chip-action)', [4], 'chip'],
    ['.ds-page .chip-action', [4], '可点 chip'],
    ['.ds-page .badge', [4], '徽标'],
    ['.ds-page .segmented', [4], '分段容器'],
    ['.ds-page .segment', [4], '分段项'],
    ['.ds-page .text-field, .ds-page .content-search', [4], '输入框'],
  ];
  for (const [selector, allowed, name] of rules) {
    for (const el of [...document.querySelectorAll(selector)].filter(visible)) {
      const radius = px(getComputedStyle(el).borderRadius);
      if (!allowed.includes(radius)) {
        pushProblem(problems, name + '圆角不在阶梯 ' + allowed.join('/') + '：' + radius + 'px');
      }
    }
  }
  for (const el of [...document.querySelectorAll('*')].filter(visible)) {
    const radius = parseFloat(getComputedStyle(el).borderRadius);
    if (Number.isNaN(radius) || radius <= 10) continue;
    const rect = el.getBoundingClientRect();
    const isCircle = Math.abs(rect.width - rect.height) < 1 && rect.width <= 32;
    if (isCircle || el.classList.contains('switch')) continue;
    pushProblem(problems, '出现 12px 以上/药丸圆角：' + radius + 'px（'
      + el.tagName.toLowerCase() + '.' + String(el.className).slice(0, 36) + '）');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '圆角封闭集合成立：卡片与浮层 8 / 控件与 chip 4（状态点 50% 为例外），无 ≥12px 与药丸按钮',
  };
`;

/**
 * 对比度令牌（Fluent 深色出厂 + Fluent 浅色可选）：
 *   正文 / 次文字 / muted ≥4.5:1（深色 muted #ADADAD：canvas 8.21:1 / layer-1 7.34:1）；
 *   边框 ≥1.2:1，上限 2.2（Fluent stroke2 #525252 对 layer-1 实测 2.11:1——
 *   上限比旧世界的 2.0 放宽 0.2，否则「Fluent 权威色值」本身会被判成白线）；
 *   浅色主题同一标准（muted #616161：canvas 5.68:1、白底 6.19:1）。
 */
const CONTRAST_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const ratios = {};
  const assertPair = (label, fgToken, bgToken, min, max) => {
    const ratio = contrastRatio(rgbOf(token(fgToken)), rgbOf(token(bgToken)));
    ratios[label] = Math.round(ratio * 100) / 100;
    if (ratio < min) problems.push(label + ' 对比度 ' + ratio.toFixed(2) + ':1 低于 ' + min + ':1');
    if (max && ratio > max) problems.push(label + ' 对比度 ' + ratio.toFixed(2) + ':1 过高（刻线会变成白线）');
  };
  assertPair('正文/画布', '--ds-text', '--ds-canvas', 4.5);
  assertPair('次文字/画布', '--ds-text-secondary', '--ds-canvas', 4.5);
  assertPair('次文字/卡片', '--ds-text-secondary', '--ds-surface-1', 4.5);
  assertPair('muted/画布', '--ds-text-muted', '--ds-canvas', 4.5);
  assertPair('muted/卡片', '--ds-text-muted', '--ds-surface-1', 4.5);
  assertPair('边框/卡片', '--ds-border', '--ds-surface-1', 1.2, 1.8);
  assertPair('重边框/卡片', '--ds-border-strong', '--ds-surface-1', 1.2, 2.2);
  // M8：文字形态的强调色服务「链接 / 导航当前项」，深色下落在选中行底 layer-3 上。
  // 旧值 brand[100] #479ef5 对 layer-3 只有 4.49:1 → 换成 brand[90] #62abf5（5.21:1）。
  assertPair('强调文字/选中行', '--ds-accent-text', '--ds-layer-3', 4.5);
  // 浅色主题：同一标准（正文 / 辅助 / muted ≥4.5，边框 1.2–2.0）
  const previousScheme = document.documentElement.getAttribute('data-scheme');
  document.documentElement.setAttribute('data-scheme', 'light');
  void document.body.offsetHeight;
  const light = {
    text: contrastRatio(rgbOf(token('--ds-text')), rgbOf(token('--ds-canvas'))),
    secondary: contrastRatio(rgbOf(token('--ds-text-secondary')), rgbOf(token('--ds-surface-1'))),
    muted: contrastRatio(rgbOf(token('--ds-text-muted')), rgbOf(token('--ds-canvas'))),
    mutedOnCard: contrastRatio(rgbOf(token('--ds-text-muted')), rgbOf(token('--ds-surface-1'))),
    border: contrastRatio(rgbOf(token('--ds-border')), rgbOf(token('--ds-surface-1'))),
    accentText: contrastRatio(rgbOf(token('--ds-accent-text')), rgbOf(token('--ds-layer-3'))),
  };
  if (previousScheme) document.documentElement.setAttribute('data-scheme', previousScheme);
  else document.documentElement.removeAttribute('data-scheme');
  ratios['浅色正文'] = Math.round(light.text * 100) / 100;
  ratios['浅色边框'] = Math.round(light.border * 100) / 100;
  if (light.text < 4.5) problems.push('浅色正文对比度 ' + light.text.toFixed(2) + ':1 低于 4.5:1');
  if (light.secondary < 4.5) problems.push('浅色次文字对比度 ' + light.secondary.toFixed(2) + ':1 低于 4.5:1');
  if (light.muted < 4.5) problems.push('浅色 muted/画布对比度 ' + light.muted.toFixed(2) + ':1 低于 4.5:1');
  if (light.mutedOnCard < 4.5) problems.push('浅色 muted/卡片对比度 ' + light.mutedOnCard.toFixed(2) + ':1 低于 4.5:1');
  if (light.border < 1.2 || light.border > 2.0) problems.push('浅色边框对比度 ' + light.border.toFixed(2) + ':1 不在 1.2–2.0');
  if (light.accentText < 4.5) problems.push('浅色强调文字/选中行对比度 ' + light.accentText.toFixed(2) + ':1 低于 4.5:1');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('对比度达标：正文 ' + ratios['正文/画布'] + ':1 / 次文字 ' + ratios['次文字/画布'] + ':1 / muted '
        + ratios['muted/画布'] + ':1（对卡片 ' + ratios['muted/卡片'] + ':1）/ 边框 ' + ratios['边框/卡片']
        + ':1 / 强调文字 ' + ratios['强调文字/选中行'] + ':1；浅色正文 ' + ratios['浅色正文'] + ':1、muted '
        + Math.round(light.muted * 100) / 100 + ':1、强调文字 ' + Math.round(light.accentText * 100) / 100 + ':1'),
  };
`;

/** 间距 4 基数 + 固定高度（标题栏 40 / 导航行 36 / 列表行 40 / 控件 32·36，28 档退役）。 */
const SPACING_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const checkMultipleOf4 = (label, value) => {
    const n = px(value);
    if (!Number.isInteger(n)) return;
    if (n % 4 !== 0) problems.push(label + ' 不是 4 的倍数：' + n + 'px');
  };
  const read = (selector, props) => {
    const el = document.querySelector(selector);
    if (!el) return null;
    const style = getComputedStyle(el);
    const out = { element: el };
    for (const prop of props) out[prop] = style[prop];
    return out;
  };
  const inner = read('.ds-page-inner', ['paddingTop', 'paddingRight', 'paddingBottom', 'paddingLeft', 'gap']);
  if (!inner) problems.push('缺少 .ds-page-inner');
  else {
    for (const prop of ['paddingTop', 'paddingRight', 'paddingBottom', 'paddingLeft', 'gap']) {
      checkMultipleOf4('.ds-page-inner ' + prop, inner[prop]);
    }
    // R8 P0-1：标题进标题栏后页面上边距 24 → 16（左右/下仍是 24）
    if (px(inner.paddingTop) !== 16) problems.push('页面上边距不是 16：' + inner.paddingTop);
  }
  const body = read('.ds-page-body', ['gap']);
  if (body) checkMultipleOf4('.ds-page-body gap', body.gap);
  const card = read('.ds-page .ds-card', ['paddingTop', 'paddingLeft', 'gap']);
  if (card) {
    checkMultipleOf4('卡片 paddingTop', card.paddingTop);
    checkMultipleOf4('卡片 paddingLeft', card.paddingLeft);
    checkMultipleOf4('卡片 gap', card.gap);
    if (px(card.paddingTop) !== 16) problems.push('卡片内距不是 16：' + card.paddingTop);
  }
  for (const el of [...document.querySelectorAll('.ds-page .ds-card, .ds-page .btn, .ds-page .chip')].filter(visible)) {
    const style = getComputedStyle(el);
    for (const prop of ['paddingTop', 'paddingRight', 'paddingBottom', 'paddingLeft']) {
      const n = px(style[prop]);
      if (Number.isInteger(n) && n % 4 !== 0) {
        pushProblem(problems, '元素内距不是 4 的倍数：' + prop + '=' + n + 'px（'
          + el.tagName.toLowerCase() + '.' + String(el.className).slice(0, 30) + '）');
      }
    }
    const gap = px(style.gap);
    if (Number.isInteger(gap) && gap % 4 !== 0) {
      pushProblem(problems, '元素 gap 不是 4 的倍数：' + gap + 'px（' + String(el.className).slice(0, 30) + '）');
    }
  }
  const fixedHeights = [
    ['.title-bar', 40, '标题栏'],
    ['.nav-item', 36, '导航行'],
    // R8 P0-3：列表行 40→48（实例/版本两行列表行 52：32 图标 + 标题 15 + 副题 12）
    ['.home-inst-row', 48, '列表行'],
    ['.instance-card', 52, '实例列表行'],
    // 大号场景（DESIGN.md：控件 32 / 36）：「启动游戏」是 36 的大号主按钮
    ['.ds-page .btn-filled:not(.is-large)', 32, '主按钮'],
    ['.ds-page .btn-filled.is-large', 36, '大号主按钮'],
    ['.ds-page .btn-text', 32, '文本按钮'],
  ];
  for (const [selector, expected, name] of fixedHeights) {
    const el = document.querySelector(selector);
    if (!el) continue;
    const height = Math.round(el.getBoundingClientRect().height);
    if (height !== expected) problems.push(name + '高度不是 ' + expected + '：' + height);
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '间距全部落在 4 的倍数：页面上边距 16 / 卡片内距 16；标题栏 40 / 导航行 36 / 列表行 48 / 实例行 52 / 主按钮 32 / 文本按钮 32（28 档退役）',
  };
`;

/** 字号七级封闭集合 + 三档字重；层级不靠 700 硬撑。 */
const FONT_STEPS_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  // REFINED-MATRIX §4.4：页面标题 24 加入阶梯；26 仍保留给设备码等大号读数
  // R8 P0-3：新增 15 档（列表行标题 15/500，HMCL 两行列表 15/12）
  const allowedSizes = [11, 12, 13, 14, 15, 16, 20, 24, 26];
  const allowedWeights = ['400', '500', '600'];
  const roots = ['.ds-page', '.title-bar', '.nav-rail']
    .map((selector) => document.querySelector(selector))
    .filter(Boolean);
  for (const root of roots) {
    for (const el of [...root.querySelectorAll('*')].filter(visible)) {
      if (el.closest('svg, .logo-svg')) continue;
      if (el.childElementCount > 0) continue;
      if (!(el.textContent || '').trim()) continue;
      const style = getComputedStyle(el);
      const size = Math.round(px(style.fontSize));
      if (!allowedSizes.includes(size)) {
        pushProblem(problems, '字号越级：' + style.fontSize + '（'
          + el.tagName.toLowerCase() + '.' + String(el.className).slice(0, 30)
          + ' "' + (el.textContent || '').trim().slice(0, 14) + '"）');
      }
      if (!allowedWeights.includes(style.fontWeight)) {
        pushProblem(problems, '字重越级：' + style.fontWeight + '（只允许 400/500/600）');
      }
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '字号只出现 11/12/13/14/15/16/20/24/26，字重只出现 400/500/600',
  };
`;

/** 数字等宽：.tabular / .num 与所有纯数字文本都必须 tabular-nums。 */
const TABULAR_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const units = [...document.querySelectorAll('.tabular, .num')].filter(visible);
  for (const el of units) {
    if (!getComputedStyle(el).fontVariantNumeric.includes('tabular-nums')) {
      pushProblem(problems, '数字容器缺少 tabular-nums：' + (el.textContent || '').trim().slice(0, 16));
    }
  }
  const numeric = /^[\\d][\\d\\s.:%/·,+-]*$/;
  let numericCount = 0;
  for (const el of [...document.querySelectorAll('.ds-page *')].filter(visible)) {
    if (el.childElementCount > 0) continue;
    const text = (el.textContent || '').trim();
    if (!text || !numeric.test(text)) continue;
    if (getComputedStyle(el).fontVariantNumeric.includes('tabular-nums')) {
      numericCount++;
      continue;
    }
    pushProblem(problems, '纯数字文本未等宽：' + text.slice(0, 18) + '（'
      + el.tagName.toLowerCase() + '.' + String(el.className).slice(0, 24) + '）');
  }
  if (numericCount + units.length < 3) {
    problems.push('页面等宽数字样本过少：' + (numericCount + units.length));
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('等宽数字成立：' + units.length + ' 个 .tabular/.num 容器 + ' + numericCount + ' 处纯数字文本均为 tabular-nums'),
  };
`;

/** 图标：24 网格 + 1.5 描边 + 14/16/20/24 尺寸；品牌标记（.logo-svg）整数倍白名单。 */
const ICON_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const allowedSizes = [14, 16, 20, 24];
  const icons = [...document.querySelectorAll('svg')]
    .filter((svg) => visible(svg) && !svg.closest('.logo-svg') && !svg.closest('[data-brand-motif]'));
  if (icons.length === 0) problems.push('页面没有任何图标 svg');
  for (const svg of icons) {
    const rect = svg.getBoundingClientRect();
    const width = Math.round(rect.width);
    const height = Math.round(rect.height);
    const name = svg.getAttribute('data-icon') || '未登记图标';
    if (width !== height) problems.push('图标不是正方形：' + width + '×' + height + '（' + name + '）');
    if (!allowedSizes.includes(width)) problems.push('图标尺寸不在 14/16/20/24：' + width + 'px（' + name + '）');
    if (svg.getAttribute('viewBox') !== '0 0 24 24') problems.push('图标不是 24 网格：' + svg.getAttribute('viewBox') + '（' + name + '）');
    const strokeWidth = parseFloat(svg.getAttribute('stroke-width') ?? '0');
    if (strokeWidth !== 1.5 && strokeWidth !== 0) problems.push('图标描边不是 1.5：' + strokeWidth + '（' + name + '）');
    if (!svg.hasAttribute('data-icon')) problems.push('出现图标系统之外的 svg');
    if (svg.getAttribute('aria-hidden') !== 'true') problems.push('图标缺少 aria-hidden（' + name + '）');
  }
  const brand = document.querySelector('.title-bar .brand-mark .logo-svg');
  if (!brand) problems.push('标题栏缺少品牌标记 .brand-mark .logo-svg');
  const brandSize = brand ? Math.round(brand.getBoundingClientRect().width) : 0;
  if (brand && ![16, 24, 32].includes(brandSize)) {
    problems.push('品牌标记不是整数倍尺寸（16/24/32）：' + brandSize + 'px');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('图标统一：' + icons.length + ' 个 svg 均为 14/16/20/24 + 24 网格 + 1.5 描边；品牌标记 ' + brandSize + 'px'),
  };
`;

/**
 * 动效时长集合（REFINED-MATRIX §4.5 / §6.7）：过渡只允许
 * 0 / 100（exit）/ 150（fast）/ 200（normal）/ 250（slow）ms + Fluent 官方曲线；
 * 动画只允许已登记的功能性动画（浮层 250 / 骨架 1.2s / 未知进度 1.2s / 小 spinner 0.8s）。
 */
const MOTION_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const allowedDurations = ['0s', '0.1s', '0.15s', '0.2s', '0.25s'];
  const allowedEasings = new Set([
    'cubic-bezier(0.33, 0, 0.67, 1)', // curveEasyEase：颜色 / 透明度
    'cubic-bezier(0.1, 0.9, 0.2, 1)', // curveDecelerateMax：进入
    'cubic-bezier(0.8, 0, 0.78, 1)', // curveAccelerateMin：退出
  ]);
  const allowedAnimations = new Set(['overlay-in', 'dialog-in', 'drawer-in', 'skeleton-pulse', 'progress-slide', 'spin']);
  const allowedAnimationDurations = ['0.25s', '1.2s', '0.8s'];
  for (const el of document.querySelectorAll('*')) {
    const style = getComputedStyle(el);
    if (style.transitionDuration && style.transitionDuration !== '0s') {
      for (const duration of style.transitionDuration.split(',').map((part) => part.trim())) {
        if (!allowedDurations.includes(duration)) {
          pushProblem(problems, '过渡时长不在 0/100/150/200/250：' + duration + '（'
            + el.tagName.toLowerCase() + '.' + String(el.className).slice(0, 30) + '）');
        }
      }
      for (const easing of style.transitionTimingFunction.split(/,(?![^()]*\\))/).map((part) => part.trim())) {
        if (!allowedEasings.has(easing)) {
          pushProblem(problems, '缓动曲线不是 Fluent 官方曲线：' + easing);
        }
      }
    }
    if (style.animationName && style.animationName !== 'none') {
      if (!allowedAnimations.has(style.animationName)) {
        pushProblem(problems, '出现未登记的动画：' + style.animationName);
      } else if (!allowedAnimationDurations.includes(style.animationDuration)) {
        pushProblem(problems, '动画时长异常：' + style.animationName + ' ' + style.animationDuration);
      }
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '动效时长封闭：过渡 0/100/150/200/250ms + Fluent 曲线（enter/exit/standard）；动画仅浮层/骨架/进度/spinner',
  };
`;

/** prefers-reduced-motion: reduce 下所有过渡与动画必须归零。 */
const REDUCED_MOTION_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const motionVar = getComputedStyle(document.documentElement).getPropertyValue('--ds-motion').trim();
  if (motionVar !== '0') problems.push('reduce 下 --ds-motion 不是 0：' + motionVar);
  for (const el of document.querySelectorAll('*')) {
    const style = getComputedStyle(el);
    if (style.transitionDuration && style.transitionDuration !== '0s') {
      for (const duration of style.transitionDuration.split(',').map((part) => part.trim())) {
        const ms = duration.endsWith('ms') ? parseFloat(duration) : parseFloat(duration) * 1000;
        if (ms > 0.001) pushProblem(problems, 'reduce 下仍有过渡：' + duration + '（' + el.tagName.toLowerCase() + '）');
      }
    }
    if (style.animationName && style.animationName !== 'none') {
      const ms = style.animationDuration.endsWith('ms')
        ? parseFloat(style.animationDuration)
        : parseFloat(style.animationDuration) * 1000;
      if (ms > 0.001) pushProblem(problems, 'reduce 下仍有动画：' + style.animationName + ' ' + style.animationDuration);
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || 'prefers-reduced-motion: reduce → --ds-motion 0，全部过渡/动画归零',
  };
`;

/**
 * 对话框规格：圆角 8（Fluent 浮层档）+ Acrylic 底（layer-2 88% 半透明 +
 * blur(30px) saturate(1.4)）+ 1px 描边 + e3 阴影；主操作 ≤1。
 */
const DIALOG_CHECK = `
  ${DS_HELPERS}
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const problems = [];
  const trigger = [...document.querySelectorAll('button')]
    .find((button) => (button.textContent || '').includes('微软正版登录'));
  if (!trigger) return { ok: false, detail: '账户页没有微软登录入口，无法校验对话框' };
  trigger.click();
  await sleep(700);
  const dialog = document.querySelector('.dialog');
  if (!dialog) return { ok: false, detail: '点击微软登录后没有打开对话框' };
  const style = getComputedStyle(dialog);
  if (px(style.borderRadius) !== 8) problems.push('对话框圆角不是 8：' + style.borderRadius);
  if (px(style.borderTopWidth) !== 1) problems.push('对话框缺少 1px 描边：' + style.borderTopWidth);
  if (!rgbOf(style.backgroundColor)) problems.push('对话框底色没有解析出颜色（浮层必须有 Acrylic 底）');
  if (!sameColor(style.backgroundColor, token('--ds-acrylic-layer-2'))
    && !sameColor(style.backgroundColor, token('--ds-surface-overlay'))) {
    problems.push('对话框底色不是 Acrylic layer-2（--ds-acrylic-layer-2）：' + style.backgroundColor);
  }
  if (style.boxShadow === 'none') problems.push('对话框缺少浮层阴影（浮层允许且应有一层软阴影）');
  if (!String(style.backdropFilter || '').includes('blur')) {
    problems.push('对话框缺少 Acrylic 背景模糊（backdrop-filter）：' + style.backdropFilter);
  }
  const primary = [...dialog.querySelectorAll('.btn-filled, .ui-button-primary')].filter(visible);
  if (primary.length > 1) problems.push('对话框内填充主按钮超过 1 个：' + primary.length);
  const close = [...dialog.querySelectorAll('button')].find((button) => (button.textContent || '').includes('关闭'));
  if (close) close.click();
  await sleep(200);
  if (document.querySelector('.dialog')) problems.push('关闭按钮没有关闭对话框');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '对话框规格成立：圆角 8 + Acrylic layer-2（88% + blur 30/saturate 1.4）+ 1px 描边 + e3 阴影，主操作 ≤1',
  };
`;

/** 输入控件规格：32 高 / 圆角 4（Fluent 控件档）/ layer-2 底 / 1px 描边 / accent 焦点环。 */
const INPUT_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const shell = [...document.querySelectorAll('.content-search, .text-field, .search-field')].filter(visible)[0];
  if (!shell) problems.push('找不到输入控件外壳');
  else {
    const style = getComputedStyle(shell);
    const height = Math.round(shell.getBoundingClientRect().height);
    if (height !== 32) problems.push('输入框高度不是 32：' + height);
    if (px(style.borderRadius) !== 4) problems.push('输入框圆角不是 4：' + style.borderRadius);
    if (px(style.borderTopWidth) !== 1) problems.push('输入框缺少 1px 描边：' + style.borderTopWidth);
    if (!sameColor(style.backgroundColor, token('--ds-surface-2'))) {
      problems.push('输入框底色不是 --ds-surface-2：' + style.backgroundColor);
    }
    const input = shell.querySelector('input');
    if (input) {
      input.focus();
      await new Promise((resolve) => setTimeout(resolve, 300));
      const focused = getComputedStyle(shell);
      if (!sameColor(focused.borderTopColor, token('--ds-accent-solid'))) {
        problems.push('聚焦后边框不是 accent-solid：' + focused.borderTopColor);
      }
      if (focused.boxShadow === 'none') problems.push('聚焦后缺少 2px accent-soft 焦点环');
      input.blur();
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '输入框规格成立：32 高 + 圆角 4 + layer-2 底 + 1px 描边 + accent 焦点环',
  };
`;


/** 许可全文：按需加载（独立 chunk），展开后可在卡内滚动阅读。 */
const ABOUT_LICENSE_CHECK = `
  const toggle = [...document.querySelectorAll('.about-page button')]
    .find((button) => (button.textContent ?? '').includes('阅读完整许可文本'));
  if (!toggle) return { ok: false, detail: '找不到「阅读完整许可文本」按钮' };
  toggle.click();
  await new Promise((resolve) => setTimeout(resolve, 900));
  const pre = document.querySelector('.about-license-text');
  if (!pre) return { ok: false, detail: '展开后没有渲染许可正文' };
  const text = pre.textContent ?? '';
  const problems = [];
  if (!text.includes('GNU AFFERO GENERAL PUBLIC LICENSE')) problems.push('正文不是 AGPL-3.0');
  if (text.length < 20000) problems.push('正文长度异常：' + text.length);
  if (getComputedStyle(pre).maxHeight === 'none') problems.push('正文未限制高度（会撑爆卡片）');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || ('许可全文按需加载成功：' + text.length + ' 字符，卡内滚动'),
  };
`;

/** 实例页：每个实例有自己的图标，且不同加载器底色不同。 */
const INSTANCES_CHECK = `
  const icons = [...document.querySelectorAll('.instance-icon')];
  const blocks = [...document.querySelectorAll('.instance-icon-version')];
  if (icons.length + blocks.length === 0) {
    return { ok: false, detail: '实例页既没有真实图标也没有版本色块' };
  }
  const problems = [];
  if (icons.filter((el) => el.getBoundingClientRect().width < 20).length > 0) {
    problems.push('真实图标尺寸异常（<20px）');
  }
  const images = icons.map(el => el.querySelector('img'));
  if (images.some(img => !img || !img.complete || !img.naturalWidth)) {
    problems.push('真实图标不是成功解码的图片');
  }
  if (images.some(img => !(img?.src ?? '').startsWith('data:image/png;base64,'))) {
    problems.push('浏览器演示的真实图标未使用 PNG Base64 接口字段');
  }
  const distinct = new Set(images.map(img => img?.src)).size;
  if (icons.length >= 2 && distinct < 2) problems.push('加载器图标未区分');
  // 版本色块（iconSource=version 的诚实降级）：只能出现在该来源的条目里，且必须画首字母
  const strayBlocks = blocks.filter(
    (el) => el.closest('[data-icon-source]')?.getAttribute('data-icon-source') !== 'version'
  );
  if (strayBlocks.length > 0) problems.push(strayBlocks.length + ' 个版本色块出现在 iconSource≠version 的条目上');
  if (blocks.some((el) => !(el.textContent ?? '').trim())) problems.push('版本色块缺少首字母');
  if (blocks.some((el) => el.querySelector('img'))) problems.push('版本色块里混入了图片（拿 grass 冒充真实图标）');
  const versionRows = document.querySelectorAll('[data-icon-source="version"] .instance-card-head').length;
  if (versionRows !== blocks.length) {
    problems.push('iconSource=version 的条目没有画版本色块：' + versionRows + ' vs ' + blocks.length);
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || ('实例图标 ' + icons.length + ' 个真实 PNG Base64 材质（' + distinct
      + ' 种）+ ' + blocks.length + ' 个版本色块（iconSource=version 的诚实降级）'),
  };
`;

/**
 * 头像（用户规格：二维平面 + 轻微阴影）：读画布像素证明是「正脸铺满」的
 * 最近邻像素头像，而不是旧的伪 3D 三面投影。
 *   · 画布四角不透明（伪 3D 有透明斜边/三角）；
 *   · 同一皮肤像素块内相邻像素颜色完全一致（最近邻放大，没有插值灰边）；
 *   · 画布 CSS 尺寸只允许 24/32/40。
 */
const AVATAR_CHECK = `
  const problems = [];
  const canvases = [...document.querySelectorAll('canvas[aria-label="玩家头像"]')];
  if (canvases.length === 0) return { ok: false, detail: '页面上没有找到玩家头像画布' };
  const allowedSizes = [24, 32, 40];
  for (const canvas of canvases.slice(0, 4)) {
    const ctx = canvas.getContext('2d');
    if (!ctx) { problems.push('头像画布不是 2D 上下文'); continue; }
    const w = canvas.width, h = canvas.height;
    if (w !== h) problems.push('头像画布不是正方形：' + w + 'x' + h);
    const cssSize = Math.round(canvas.getBoundingClientRect().width);
    if (!allowedSizes.includes(cssSize)) problems.push('头像 CSS 尺寸不在 24/32/40：' + cssSize);
    const pixel = (x, y) => [...ctx.getImageData(x, y, 1, 1).data];
    // 2D 正脸铺满画布：四角与边中点必须不透明（伪 3D 投影会留透明区域）
    const corners = [[0, 0], [w - 1, 0], [0, h - 1], [w - 1, h - 1]];
    if (corners.some(([x, y]) => pixel(x, y)[3] !== 255)) problems.push('头像画布四角透明（仍是伪 3D 投影？）');
    if (pixel(Math.round(w / 2), 0)[3] !== 255 || pixel(0, Math.round(h / 2))[3] !== 255) {
      problems.push('头像画布边缘不透明区域不完整');
    }
    // 最近邻：8×8 皮肤块内取两点颜色必须完全一致；插值放大在这里会出现渐变
    if (w % 8 === 0) {
      const step = w / 8;
      const midY = Math.round(4 * step + Math.floor(step / 2));
      for (let block = 0; block < 8; block += 1) {
        const a = pixel(Math.round(block * step + 1), midY);
        const b = pixel(Math.round(block * step + step - 2), midY);
        if (a.join(',') !== b.join(',')) {
          problems.push('皮肤块内出现插值渐变（不是最近邻放大）：块 ' + block);
        }
      }
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('2D 平面头像：' + canvases.length + ' 个画布均为正脸铺满（四角不透明）、8×8 皮肤块最近邻硬切，尺寸 24/32/40'),
  };
`;

/** 账户入口只有一个：侧栏账户卡（N1 起标题栏胶囊已移除，主页迷你卡不再存在）。 */
const ACCOUNT_CAPSULE_CHECK = `
  const counts = {
    titlebar: document.querySelectorAll('.title-bar .title-account').length,
    sidebar: document.querySelectorAll('.nav-rail .nav-account').length,
    homeCard: document.querySelectorAll('.account-mini').length,
  };
  const total = counts.titlebar + counts.sidebar + counts.homeCard;
  return {
    ok: counts.titlebar === 0 && counts.sidebar === 1 && total === 1,
    detail: '账户入口：标题栏 ' + counts.titlebar + ' / 侧栏账户卡 ' + counts.sidebar
      + ' / 主页卡 ' + counts.homeCard + '（应为 0 / 1 / 0）',
  };
`;

/**
 * 头部渲染函数回归（2D 平面版）：
 *   · 头部 8×8 正脸放大后四象限颜色精确对应，且铺满画布（无透明边）；
 *   · 帽子层 8×8 叠在正脸上（半透明正常混合）；overlay=false 时只剩基础层；
 *   · 64×32 / 高清整数倍皮肤按宽度缩放 UV；非法尺寸被拒绝。
 */
const SKIN_RENDER_CHECK = `
  ${headRuntime}
  const problems = [];
  const skin = document.createElement('canvas'); skin.width = skin.height = 64;
  const s = skin.getContext('2d');
  // 头部 8×8 = 四个 4×4 象限（红/绿/蓝/白）；帽子层 8×8（UV 40,8）= 半透明黄
  for (const [color, x, y] of [['#ff0000',8,8], ['#00ff00',12,8], ['#0000ff',8,12], ['#ffffff',12,12]]) {
    s.fillStyle = color; s.fillRect(x, y, 4, 4);
  }
  const out = document.createElement('canvas'); out.width = out.height = 128;
  const g = out.getContext('2d');
  const pixel = (x, y) => [...g.getImageData(x, y, 1, 1).data];
  const expectColor = (x, y, rgb, label) => {
    const got = pixel(x, y);
    if (got[0] !== rgb[0] || got[1] !== rgb[1] || got[2] !== rgb[2]) {
      problems.push(label + ' 取样 ' + got.slice(0, 3).join(',') + ' ≠ ' + rgb.join(','));
    }
  };
  renderHead(g, skin, 64, 128);
  // 每个 4×4 象限放大成 64×64 硬块
  expectColor(32, 32, [255, 0, 0], '左上象限');
  expectColor(96, 32, [0, 255, 0], '右上象限');
  expectColor(32, 96, [0, 0, 255], '左下象限');
  expectColor(96, 96, [255, 255, 255], '右下象限');
  // 象限边界硬切：x=63 与 x=64 必须是不同颜色（最近邻，不是插值糊开）
  if (pixel(63, 32).join(',') === pixel(64, 32).join(',')) {
    problems.push('象限边界没有硬切（2D 放大出现了插值）');
  }
  // 画布四角铺满（没有伪 3D 的透明安全边距）
  for (const [x, y] of [[0, 0], [127, 0], [0, 127], [127, 127]]) {
    if (pixel(x, y)[3] !== 255) { problems.push('2D 头像画布四角透明'); break; }
  }
  // overlay=false：不画帽子层；默认：半透明黄正常叠在红脸上
  renderHead(g, skin, 64, 128, false);
  expectColor(32, 32, [255, 0, 0], 'overlay=false');
  s.fillStyle = 'rgba(255,255,0,0.5)';
  s.fillRect(40, 8, 8, 8);
  renderHead(g, skin, 64, 128);
  const hat = pixel(32, 32);
  if (hat[0] !== 255 || hat[1] < 120 || hat[1] > 135 || hat[2] !== 0) {
    problems.push('帽子层半透明叠加错误：' + hat.slice(0, 4).join(','));
  }
  // 64×32（旧版）/ 64×64 / 128 高清：UV 按宽度缩放
  for (const [w, h] of [[64,32],[64,64],[128,64],[128,128]]) {
    if (!isValidHeadSkin(w, h)) problems.push('拒绝合法皮肤尺寸 ' + w + 'x' + h);
    const hd = document.createElement('canvas'); hd.width = w; hd.height = h;
    const hdg = hd.getContext('2d'); hdg.imageSmoothingEnabled = false;
    hdg.drawImage(skin, 0, 0, 64, 64, 0, 0, w, w);
    // 尺寸循环只验证基础层 UV 缩放：帽子层已在上面写过半透明黄，这里用 overlay=false
    renderHead(g, hd, w, 128, false);
    expectColor(32, 32, [255, 0, 0], '皮肤 ' + w + 'x' + h + ' 左上象限');
    expectColor(96, 96, [255, 255, 255], '皮肤 ' + w + 'x' + h + ' 右下象限');
  }
  for (const [w, h] of [[32,32],[65,65],[64,48],[96,96]]) {
    if (isValidHeadSkin(w, h)) problems.push('接受非法皮肤尺寸 ' + w + 'x' + h);
  }
  return { ok: !problems.length, detail: problems.join('；') ||
    '2D 头像渲染函数通过：正脸 UV 四象限、帽子层叠加、overlay 开关、64/128 与旧版皮肤、画布铺满、非法尺寸拒绝' };
`;

/**
 * 标题栏（N1）：账户胶囊已移除，只留品牌标记 + Core 状态 + 3 个窗口控制。
 */
const TITLEBAR_NO_ACCOUNT_CHECK = `
  const bar = document.querySelector('.title-bar');
  if (!bar) return { ok: false, detail: '缺少标题栏 .title-bar' };
  const problems = [];
  if (bar.querySelector('.title-account, .title-account-avatar, .title-account-name')) {
    problems.push('标题栏仍有账户胶囊');
  }
  if (bar.querySelector('.account-avatar, canvas[aria-label="玩家头像"]')) {
    problems.push('标题栏仍渲染账户头像');
  }
  if (!bar.querySelector('.brand-mark')) problems.push('标题栏缺少品牌标记');
  if (!bar.querySelector('.core-pill')) problems.push('标题栏缺少 Core 状态胶囊');
  const windows = bar.querySelectorAll('.window-controls .window-btn');
  if (windows.length !== 3) problems.push('标题栏窗口控制应为 3 个，实际 ' + windows.length);
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '标题栏只有品牌标记 + Core 状态胶囊 + 3 个窗口控制，无账户胶囊/头像',
  };
`;

/**
 * 侧栏账户卡（N1）：一级导航之前的第一项，40×40 二维头像（圆角 8 + 轻微阴影 +
 * 像素最近邻），账户名 + 登录类型，aria-label 含账户名与类型。
 */
const SIDEBAR_ACCOUNT_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const rail = document.querySelector('.nav-rail');
  if (!rail) return { ok: false, detail: '缺少侧栏 .nav-rail' };
  const card = rail.querySelector('.nav-account');
  if (!card) return { ok: false, detail: '侧栏缺少账户卡 .nav-account（应在侧栏第一项）' };
  const nav = rail.querySelector('.nav-group');
  if (nav && !(card.compareDocumentPosition(nav) & Node.DOCUMENT_POSITION_FOLLOWING)) {
    problems.push('账户卡没有排在一级导航之前');
  }
  if (!rail.querySelector('.nav-group-title')) problems.push('缺少账户分类标题');
  const avatar = card.querySelector('.account-avatar');
  if (!avatar) problems.push('账户卡缺少头像容器 .account-avatar');
  else {
    const rect = avatar.getBoundingClientRect();
    if (Math.round(rect.width) !== 40 || Math.round(rect.height) !== 40) {
      problems.push('侧栏头像不是 40×40：' + Math.round(rect.width) + '×' + Math.round(rect.height));
    }
    const style = getComputedStyle(avatar);
    if (px(style.borderRadius) !== 8) problems.push('头像圆角不是 8：' + style.borderRadius);
    const shadow = style.boxShadow;
    if (shadow === 'none' || !/1px/.test(shadow) || !/2px/.test(shadow)) {
      problems.push('头像缺少轻微阴影：' + shadow);
    }
    const canvas = avatar.querySelector('canvas');
    if (!canvas) problems.push('账户卡头像不是 PlayerHead 画布');
    else if (getComputedStyle(canvas).imageRendering !== 'pixelated') {
      problems.push('头像没有像素最近邻放大（image-rendering=' + getComputedStyle(canvas).imageRendering + '）');
    }
  }
  const name = card.querySelector('.nav-account-name');
  const kind = card.querySelector('.nav-account-kind');
  const nameText = (name?.textContent || '').trim();
  const kindText = (kind?.textContent || '').trim();
  if (!nameText) problems.push('账户卡缺少账户名');
  if (!kindText) problems.push('账户卡缺少登录类型');
  const aria = card.getAttribute('aria-label') || '';
  if (!aria.includes(nameText) || !aria.includes(kindText.split(' · ')[0])) {
    problems.push('aria-label 未包含账户名 + 登录类型：' + aria);
  }
  if (!(card.getAttribute('title') || '').trim()) problems.push('账户卡缺少 title（折叠态悬停显示名字）');
  const height = Math.round(card.getBoundingClientRect().height);
  if (height % 4 !== 0) problems.push('账户卡高度不是 4 的倍数：' + height);
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('侧栏账户卡：一级导航之前 / 头像 40×40 圆角 8 + 轻微阴影 + 最近邻 / 名称「'
        + nameText + '」类型「' + kindText + '」/ aria-label 完整'),
  };
`;

/**
 * 右键快速切换：账户卡上派发 contextmenu → 弹层列出各账户头像 + 名字 +
 * 当前账户唯一勾选 + 管理入口；Esc 关闭。
 */
const SIDEBAR_ACCOUNT_MENU_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const card = document.querySelector('.nav-rail .nav-account');
  if (!card) return { ok: false, detail: '侧栏缺少账户卡，无法验证右键切换' };
  const rect = card.getBoundingClientRect();
  card.dispatchEvent(new MouseEvent('contextmenu', {
    bubbles: true, cancelable: true, button: 2,
    clientX: Math.round(rect.right), clientY: Math.round(rect.top + rect.height / 2),
  }));
  await sleep(150);
  const menu = document.querySelector('.account-menu');
  if (!menu) return { ok: false, detail: '右键账户卡没有出现切换菜单 .account-menu' };
  if (menu.getAttribute('role') !== 'menu') problems.push('切换菜单缺少 role=menu');
  if (!(menu.getAttribute('aria-label') || '').includes('切换')) problems.push('切换菜单缺少 aria-label');
  const items = [...menu.querySelectorAll('[role="menuitemradio"]')];
  if (items.length < 1) problems.push('切换菜单没有列出任何账户');
  for (const item of items) {
    if (!item.querySelector('.account-avatar canvas')) problems.push('切换菜单账户行缺少头像');
    if (!(item.querySelector('.account-menu-name')?.textContent || '').trim()) {
      problems.push('切换菜单账户行缺少名字');
    }
  }
  const checked = [...menu.querySelectorAll('[aria-checked="true"]')];
  if (checked.length !== 1) problems.push('切换菜单里当前账户没有唯一勾选（' + checked.length + '）');
  if (!menu.querySelector('.account-menu-item[role="menuitem"]')) problems.push('切换菜单缺少「管理账户」入口');
  document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  await sleep(150);
  if (document.querySelector('.account-menu')) problems.push('Escape 没有关闭切换菜单');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('右键快速切换：' + items.length + ' 个账户行（头像 + 名字 + 当前账户唯一勾选）+ 管理账户入口，Esc 可关'),
  };
`;

/** 点击账户卡 → 账户页，且账户卡显示选中态（与一级导航同一套选中语言）。 */
const SIDEBAR_ACCOUNT_CLICK_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const card = document.querySelector('.nav-rail .nav-account');
  if (!card) return { ok: false, detail: '侧栏缺少账户卡' };
  card.click();
  await sleep(1100);
  const title = document.querySelector('.title-bar-page');
  if (!title || (title.textContent || '').trim() !== '账户') {
    problems.push('点击账户卡没有进入账户页（标题=' + (title?.textContent || '') + '）');
  }
  const active = document.querySelector('.nav-rail .nav-account.active');
  if (!active) problems.push('账户页上账户卡没有选中态');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '点击侧栏账户卡 1 次进入账户页，账户卡显示选中态',
  };
`;

/**
 * 未登录态（浏览器演示 ?accounts=none）：默认皮肤 +「未登录」+「点击添加账户」，
 * 点击直达账户页（登录/添加入口）。
 */
const SIDEBAR_ACCOUNT_EMPTY_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const card = document.querySelector('.nav-rail .nav-account');
  if (!card) return { ok: false, detail: '侧栏缺少账户卡' };
  const name = (card.querySelector('.nav-account-name')?.textContent || '').trim();
  const kind = (card.querySelector('.nav-account-kind')?.textContent || '').trim();
  if (name !== '未登录') problems.push('未登录态主文案不是「未登录」：' + name);
  if (kind !== '点击添加账户') problems.push('未登录态副文案不是「点击添加账户」：' + kind);
  const canvas = card.querySelector('.account-avatar canvas');
  if (!canvas) problems.push('未登录态没有默认皮肤头像');
  else {
    const ctx = canvas.getContext('2d');
    const w = canvas.width, h = canvas.height;
    if (ctx) {
      const d = ctx.getImageData(Math.round(w / 2), Math.round(h / 2), 1, 1).data;
      if (d[3] !== 255) problems.push('未登录态默认皮肤头像中心是透明的（没有画出默认皮肤）');
    }
  }
  const aria = card.getAttribute('aria-label') || '';
  if (!aria.includes('未登录')) problems.push('未登录态 aria-label 不完整：' + aria);
  card.click();
  await sleep(1100);
  if (!document.querySelector('.accounts-layout')) {
    problems.push('未登录时点击账户卡没有直达账户页（登录/添加入口）');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '未登录态：默认 Steve 皮肤 +「未登录 / 点击添加账户」，点击 1 次进入账户页',
  };
`;

/**
 * 窄窗口（960×620）折叠：侧栏 64、账户卡只留 40×40 头像（DOM 不渲染文字）、
 * 一级导航只留图标、悬停名字走 title 属性。
 */
const SIDEBAR_COLLAPSE_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const rail = document.querySelector('.nav-rail');
  if (!rail) return { ok: false, detail: '缺少侧栏 .nav-rail' };
  if (!rail.classList.contains('nav-compact')) problems.push('窄窗口侧栏没有折叠（缺 nav-compact）');
  const width = Math.round(rail.getBoundingClientRect().width);
  if (width !== 64) problems.push('折叠态侧栏宽度不是 64：' + width);
  const card = rail.querySelector('.nav-account');
  if (!card) problems.push('折叠态缺少账户卡');
  else {
    const avatar = card.querySelector('.account-avatar');
    const rect = avatar?.getBoundingClientRect();
    if (!rect || Math.round(rect.width) !== 40) problems.push('折叠态头像不是 40×40：' + (rect ? rect.width : '?'));
    if (card.querySelector('.nav-account-text')) problems.push('折叠态仍渲染账户文字（应只留头像）');
    const title = card.getAttribute('title') || '';
    if (!title.trim()) problems.push('折叠态账户卡没有 title（悬停无法看到名字）');
    const cardRect = card.getBoundingClientRect();
    if (cardRect.right > width + 1) problems.push('折叠态账户卡溢出侧栏');
  }
  if (rail.querySelector('.nav-label')) problems.push('折叠态仍渲染一级导航文字');
  const groupTitle = rail.querySelector('.nav-group-title');
  if (groupTitle && getComputedStyle(groupTitle).display !== 'none') problems.push('折叠态仍显示账户分类标题');
  if (document.documentElement.scrollWidth > window.innerWidth + 2) problems.push('960×620 出现横向溢出');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '窄窗口折叠：侧栏 64 / 账户卡只留 40×40 头像 + 名字走 title 悬停 / 一级导航只留图标 / 分类标题隐藏',
  };
`;

/** 下载页考古视图：分级徽标、[已失传] 行与介绍必须都在，且失传行不许出现安装按钮。 */
const ARCHAEOLOGY_CHECK = `
  const problems = [];
  const segments = [...document.querySelectorAll('.download-toolbar .segment')];
  const legacyButton = segments.find((button) => (button.textContent ?? '').includes('考古版本'));
  if (!legacyButton) return { ok: false, detail: '下载页没有「考古版本」视图切换' };
  legacyButton.click();
  await new Promise((resolve) => setTimeout(resolve, 900));
  const rows = [...document.querySelectorAll('.version-table-row')];
  if (rows.length === 0) return { ok: false, detail: '考古视图没有任何版本行' };
  const eraBadges = document.querySelectorAll('.version-kind.kind-legacy').length;
  const lostRows = document.querySelectorAll('.version-table-row.version-lost').length;
  const lostBadges = document.querySelectorAll('.version-kind.kind-lost').length;
  const lostWithInstall = [...document.querySelectorAll('.version-table-row.version-lost')]
    .filter((row) => [...row.querySelectorAll('button')]
      .some((button) => (button.textContent ?? '').includes('安装'))).length;
  const lostNotes = document.querySelectorAll('.version-table-row.version-lost .version-notes').length;
  const javaChips = document.querySelectorAll('.version-java').length;
  const epochDates = rows.filter((row) => (row.textContent ?? '').includes('1970')).length;
  if (eraBadges === 0) problems.push('考古条目没有分级徽标');
  if (lostRows === 0) problems.push('没有 [已失传] 行（浏览器演示数据应包含 2 条）');
  if (lostBadges !== lostRows) problems.push('[已失传] 徽标数与行数不一致：' + lostBadges + ' vs ' + lostRows);
  if (lostWithInstall > 0) problems.push(lostWithInstall + ' 个失传行仍渲染了安装按钮');
  if (lostNotes !== lostRows) problems.push('失传行缺少介绍文本');
  if (javaChips === 0) problems.push('缺少需要 Java 8 的标柱');
  if (epochDates > 0) problems.push('失传行把缺失日期渲染成了 1970');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('考古视图 ' + rows.length + ' 行：分级徽标 ' + eraBadges + '，[已失传] ' + lostRows
        + ' 行（均无安装按钮、均有介绍），Java 标柱 ' + javaChips),
  };
`;

/** 实例页导出整合包：抽屉里点「导出整合包」→ 填名称/版本 → 另存为 → 必须回报结果与警告。 */
const EXPORT_MODPACK_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const head = document.querySelector('.instance-card-head');
  if (!head) return { ok: false, detail: '实例页没有卡片，无法打开抽屉' };
  head.click();
  await sleep(400);
  const drawer = document.querySelector('.drawer');
  if (!drawer) return { ok: false, detail: '点击卡片后没有打开详情抽屉' };
  const exportBtn = [...drawer.querySelectorAll('.drawer-actions button')]
    .find((button) => (button.textContent ?? '').includes('导出整合包'));
  if (!exportBtn) return { ok: false, detail: '抽屉动作区没有「导出整合包」按钮' };
  exportBtn.click();
  await sleep(400);

  const form = document.querySelector('.dialog');
  if (!form) return { ok: false, detail: '点击后没有弹出导出表单' };
  const formText = form.textContent ?? '';
  if (!formText.includes('整合包名称')) problems.push('表单缺少整合包名称');
  if (!formText.includes('整合包版本号')) problems.push('表单缺少版本号');
  if (!form.querySelector('.switch')) problems.push('表单缺少「包含存档」开关');
  if (!formText.includes('overrides')) problems.push('没有说明打包去向（overrides/）');

  const save = [...form.querySelectorAll('button')]
    .find((button) => (button.textContent ?? '').includes('另存为'));
  if (!save) {
    const labels = [...form.querySelectorAll('button')].map((b) => (b.textContent ?? '').trim()).join(' / ');
    return { ok: false, detail: '导出表单没有「另存为…」按钮，现有按钮：' + labels };
  }
  save.click();
  await sleep(900);

  const snack = document.querySelector('.snackbar');
  const snackText = snack?.textContent ?? '';
  if (!snackText.includes('已导出')) problems.push('导出后没有结果提示');
  if (!snackText.includes('.mrpack')) problems.push('结果提示里没有导出文件路径');

  const warn = [...document.querySelectorAll('.dialog')]
    .find((dialog) => (dialog.textContent ?? '').includes('导出完成'));
  if (!warn) {
    problems.push('有警告却没有弹出说明');
  } else if (!(warn.textContent ?? '').includes('64 MB')) {
    problems.push('警告弹窗没有列出具体条目');
  }
  for (const dialog of [...document.querySelectorAll('.dialog')]) {
    const close = [...dialog.querySelectorAll('button')]
      .find((button) => ['知道了', '关闭', '取消'].some((label) => (button.textContent ?? '').includes(label)));
    if (close) close.click();
  }
  await sleep(200);
  const drawerClose = drawer.querySelector('.drawer-head .icon-btn');
  if (drawerClose) drawerClose.click();
  await sleep(200);

  return {
    ok: problems.length === 0,
    detail: problems.join('；') || ('导出流程：表单校验 + 结果提示「' + snackText.slice(0, 24) + '…」+ 警告说明齐全'),
  };
`;

/** 下载页内容浏览：左侧筛选 + 卡片网格 + 详情弹窗（内容平台式布局，不含品牌元素）。 */
const CONTENT_BROWSER_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

  const modTab = [...document.querySelectorAll('.download-tabs .segment')]
    .find((button) => (button.textContent ?? '').trim() === '模组');
  if (!modTab) return { ok: false, detail: '下载页没有「模组」页签' };
  modTab.click();
  await sleep(900);

  const browser = document.querySelector('.content-browser');
  if (!browser) return { ok: false, detail: '模组页没有 .content-browser 布局' };
  const tracks = getComputedStyle(browser).gridTemplateColumns.split(' ').filter(Boolean);
  if (tracks.length !== 2) problems.push('内容浏览应为「筛选 + 主体」两列，实际 ' + tracks.length + ' 列');

  const filters = browser.querySelector('.content-filters');
  if (!filters) problems.push('缺少左侧筛选栏');
  else {
    const chips = filters.querySelectorAll('.content-filter-chip');
    if (chips.length < 8) problems.push('筛选条件过少：' + chips.length + ' 个');
    const sources = filters.querySelectorAll('.content-source');
    if (sources.length !== 2) problems.push('内容源应为 2 个，实际 ' + sources.length);
  }

  const cards = [...browser.querySelectorAll('.content-card')];
  if (cards.length < 4) problems.push('内容卡片过少：' + cards.length);
  const withStats = cards.filter((card) => card.querySelector('.content-card-stats'));
  if (withStats.length !== cards.length) problems.push('有卡片缺少下载量/关注数');
  const withIcon = cards.filter((card) => card.querySelector('.content-card-icon'));
  if (withIcon.length !== cards.length) problems.push('有卡片缺少图标位');
  const withTags = cards.filter((card) => card.querySelector('.content-card-tags .chip'));
  if (withTags.length === 0) problems.push('卡片没有分类标签');

  // 品牌元素红线：页面文本里不得出现品牌 slogan，也不得加载它们的品牌图
  const text = document.body.textContent ?? '';
  for (const word of ['Modrinth 绿', 'CurseForge 橙', 'Powered by Modrinth', 'Powered by CurseForge']) {
    if (text.includes(word)) problems.push('页面出现品牌宣传语：' + word);
  }
  const brandImages = [...document.images].filter((img) => /modrinth|curseforge|ftbcdn/i.test(img.src));
  if (brandImages.length > 0) problems.push('页面加载了品牌图片资源');

  // 点卡片 → 详情弹窗（含版本列表与安装按钮）
  cards[0].click();
  await sleep(700);
  const dialog = document.querySelector('.dialog');
  if (!dialog) {
    problems.push('点卡片没有打开详情');
  } else {
    if (!dialog.querySelector('.project-hero')) problems.push('详情缺少头部信息区');
    if (!dialog.querySelector('.project-version-row')) problems.push('详情没有版本行');
    if (![...dialog.querySelectorAll('button')].some((b) => (b.textContent ?? '').includes('安装'))) {
      problems.push('详情里没有安装按钮');
    }
    const close = [...dialog.querySelectorAll('button')].find((b) => (b.textContent ?? '').includes('关闭'));
    if (close) close.click();
    await sleep(200);
  }

  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('内容浏览：两列布局 + 筛选 ' + (filters ? filters.querySelectorAll('.content-filter-chip').length : 0)
        + ' 项 / ' + (filters ? filters.querySelectorAll('.content-source').length : 0)
        + ' 个内容源，卡片 ' + cards.length + ' 张（均有图标/分类/数据），详情弹窗含版本与安装按钮，无品牌元素'),
  };
`;

/** 游戏意外退出 → 排查面板：必须真的弹出来，并且携带可用结论与可点动作。 */
const EXIT_REPORT_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(500);

  const launch = document.querySelector('.launch-btn');
  if (!launch) return { ok: false, detail: '主页没有启动按钮，无法演示意外退出' };
  launch.click();
  // 等排查面板出现（崩溃流会比启动失败多几帧）
  for (let i = 0; i < 45; i += 1) {
    await sleep(120);
    if (document.querySelector(".exit-report")) break;
  }

  const dialog = document.querySelector('.dialog');
  if (!dialog) return { ok: false, detail: '游戏异常退出后没有弹出排查面板' };
  const dialogText = dialog.textContent ?? '';
  if (!dialogText.includes('游戏意外退出')) problems.push('弹窗标题不是「游戏意外退出」');

  const report = dialog.querySelector('.exit-report');
  if (!report) return { ok: false, detail: '弹窗里没有 .exit-report 内容区' };

  const facts = report.querySelectorAll('.exit-fact');
  if (facts.length < 4) problems.push('事实区过少：' + facts.length + ' 项（应含退出码/时长/版本/内存）');

  const finding = report.querySelector('.exit-finding');
  if (!finding) problems.push('没有给出崩溃结论区');
  else if (!(finding.textContent ?? '').includes('前置')) {
    problems.push('结论区没有显示主结论文案（预期含「前置」）');
  }

  const actions = [...report.querySelectorAll('.exit-action')];
  if (actions.length < 8) problems.push('排查动作过少：' + actions.length + ' 个（应 ≥ 8）');
  for (const name of ['崩溃诊断', '看游戏日志', '检查 Java', '检查模组冲突', '调大内存', '复制排查摘要']) {
    if (!actions.some((action) => (action.textContent ?? '').includes(name))) {
      problems.push('缺少排查动作：' + name);
    }
  }
  const disabledLog = actions.find((action) => (action.textContent ?? '').includes('打开日志文件'));
  if (disabledLog && disabledLog.disabled) problems.push('有日志路径却把「打开日志文件」禁用了');

  // 点「检查模组冲突」→ 结果就地展开
  const scanAction = actions.find((action) => (action.textContent ?? '').includes('检查模组冲突'));
  if (scanAction) {
    scanAction.click();
    await sleep(500);
    const result = report.querySelector('.exit-scan-result');
    if (!result) problems.push('点「检查模组冲突」后没有展开结果');
    else if (!(result.textContent ?? '').includes('FATAL')) problems.push('模组检查结果没有列出问题级别');
  }

  // 「以后不再自动弹出」开关必须能勾
  const pref = report.querySelector('.exit-pref input[type=checkbox]');
  if (!pref) problems.push('缺少「以后不再自动弹出」开关');

  const close = [...dialog.querySelectorAll('button')].find((b) => (b.textContent ?? '').includes('知道了'));
  if (close) close.click();
  await sleep(200);
  if (document.querySelector('.exit-report')) problems.push('点「知道了」后弹窗没有关闭');

  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('意外退出面板：' + facts.length + ' 项事实 + 崩溃结论 + ' + actions.length + ' 个可执行动作（模组检查就地展开），关闭正常'),
  };
`;

/** 安装页（独立窗口）：版本列表 + 加载器 + 目标 + 安装按钮。 */
const INSTALL_PAGE_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(700);
  const page = document.querySelector('.install-page');
  if (!page) return { ok: false, detail: '没有 .install-page（安装页应独立成页而不是对话框）' };

  const rows = [...page.querySelectorAll('.install-version-row')];
  if (rows.length < 5) problems.push('版本行过少：' + rows.length);
  // 默认选中 / 点一行 → 右侧加载器区出现
  rows[0].click();
  await sleep(500);

  const picker = page.querySelector('.loader-picker');
  if (!picker) problems.push('选了版本后没有加载器选择区');
  else {
    const options = picker.querySelectorAll('.loader-option, .loader-card, button');
    if (options.length < 3) problems.push('加载器选项过少：' + options.length);
  }

  const installBtn = [...page.querySelectorAll('button')]
    .find((button) => (button.textContent ?? '').trim() === '开始安装');
  if (!installBtn) problems.push('缺少「开始安装」按钮');
  else if (installBtn.disabled) problems.push('选了版本后「开始安装」仍禁用');

  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('安装页：版本 ' + rows.length + ' 行可选，加载器选择区与「开始安装」就绪（独立页面，不是弹窗）'),
  };
`;

/** 账户页微软登录：必须给出「本机回调 / 设备码」两种标准流程，不再让人粘贴授权码。 */
const ACCOUNTS_MSA_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(400);

  const trigger = [...document.querySelectorAll('button')]
    .find((button) => (button.textContent ?? '').includes('微软正版登录'));
  if (!trigger) return { ok: false, detail: '账户页没有「微软正版登录」入口' };
  trigger.click();
  await sleep(700);

  const dialog = document.querySelector('.dialog');
  if (!dialog) return { ok: false, detail: '点微软登录后没有打开向导' };
  const text = dialog.textContent ?? '';
  if (text.includes('把地址栏里的整段网址粘贴回来')) {
    problems.push('向导还在要求粘贴回调地址（旧方案已被微软拦停）');
  }
  if (!text.includes('本机自动回调')) problems.push('缺少「本机自动回调」流程');
  if (!text.includes('设备码')) problems.push('缺少「设备码」流程');
  const flows = dialog.querySelectorAll('.msa-flow');
  if (flows.length < 2) problems.push('登录方式选项不足：' + flows.length);

  const start = [...dialog.querySelectorAll('button')]
    .find((button) => (button.textContent ?? '').includes('开始登录'));
  if (!start) problems.push('缺少「开始登录」按钮');
  else {
    start.click();
    await sleep(900);
    const running = dialog.querySelector('.msa-running') || dialog.querySelector('.msa-code');
    if (!running) problems.push('点开始登录后没有进入等待态');
  }
  const statusText = dialog.textContent ?? '';
  if (/login\\.live\\.com\\/oauth20_desktop\\.srf/.test(statusText)) {
    problems.push('仍然指向已停用的 login.live.com 授权页');
  }

  const close = [...dialog.querySelectorAll('button')].find((b) => (b.textContent ?? '').includes('关闭'));
  if (close) close.click();

  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '微软登录向导：两种标准流程（本机回调 / 设备码）+ 开始后进入等待态，不再要求粘贴授权码',
  };
`;

/**
 * 微软登录前置条件 ①：内置 AppID 已获 Mojang 批准，向导里**不能**再出现
 * 「注册 Azure 应用 / 填应用 ID / 去设置配置」这类阻塞步骤。
 */
const ACCOUNTS_MSA_BUILTIN_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(500);
  const trigger = [...document.querySelectorAll('button')]
    .find((button) => (button.textContent || '').includes('微软正版登录'));
  if (!trigger) return { ok: false, detail: '账户页没有「微软正版登录」入口' };
  trigger.click();
  await sleep(700);
  const dialog = document.querySelector('.dialog');
  if (!dialog) return { ok: false, detail: '点微软登录后没有打开向导' };
  const text = dialog.textContent || '';
  if (!text.includes('已获 Mojang AppID allow list 批准')) {
    problems.push('没有写明内置客户端已获 Mojang AppID allow list 批准');
  }
  if (!text.includes('无需自行配置')) problems.push('没有说明无需自行配置 Azure 应用');
  for (const legacy of ['注册一个 Azure 应用', 'Azure 应用 ID', 'portal.azure.com', '应用注册']) {
    if (text.includes(legacy)) problems.push('仍在要求自建 Azure 应用：' + legacy);
  }
  if (dialog.querySelector('.banner-warning')) problems.push('登录前仍有「需要配置」警告横幅');
  const blocking = [...dialog.querySelectorAll('button')]
    .find((button) => (button.textContent || '').includes('去设置里填写'));
  if (blocking) problems.push('仍有「去设置里填写」阻塞按钮');
  const close = [...dialog.querySelectorAll('button')].find((b) => (b.textContent || '').includes('关闭'));
  if (close) close.click();
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '微软登录向导：内置官方 AppID 已获 Mojang 批准，无自建 Azure 步骤 / 警告 / 阻塞按钮',
  };
`;

/** 微软登录前置条件 ②：自定义客户端 ID 是**折叠的高级项**，默认收起、展开可用。 */
const ACCOUNTS_MSA_CUSTOM_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(450);
  const trigger = [...document.querySelectorAll('button')]
    .find((button) => (button.textContent || '').includes('微软正版登录'));
  if (!trigger) return { ok: false, detail: '账户页没有「微软正版登录」入口' };
  trigger.click();
  await sleep(650);
  const dialog = document.querySelector('.dialog');
  if (!dialog) return { ok: false, detail: '点微软登录后没有打开向导' };
  const chip = [...dialog.querySelectorAll('button')]
    .find((button) => (button.textContent || '').includes('使用自定义客户端 ID'));
  if (!chip) problems.push('缺少「使用自定义客户端 ID」折叠项');
  else {
    if (chip.getAttribute('aria-expanded') !== 'false') {
      problems.push('自定义客户端 ID 默认不是折叠状态');
    }
    if (dialog.querySelector('.msa-advanced')) problems.push('自定义客户端 ID 面板默认就展开了');
    chip.click();
    await sleep(300);
    const panel = dialog.querySelector('.msa-advanced');
    if (!panel) problems.push('展开后没有自定义客户端 ID 面板');
    else {
      const input = panel.querySelector('input');
      if (!input) problems.push('自定义客户端 ID 面板缺少输入框');
      else {
        if (!(input.placeholder || '').includes('00000000-0000-0000-0000')) {
          problems.push('自定义 ID 输入框占位不是 GUID 示例');
        }
        const setValue = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
        setValue.call(input, '00000000-1111-2222-3333-444444444444');
        input.dispatchEvent(new Event('input', { bubbles: true }));
        await sleep(150);
        if (input.value !== '00000000-1111-2222-3333-444444444444') {
          problems.push('自定义客户端 ID 输入框不能输入');
        }
      }
      if (!(panel.textContent || '').includes('留空则用启动器当前生效的客户端')) {
        problems.push('缺少「留空回内置」的说明');
      }
    }
  }
  const close = [...dialog.querySelectorAll('button')].find((b) => (b.textContent || '').includes('关闭'));
  if (close) close.click();
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '微软登录向导：自定义客户端 ID 收在折叠高级项里（默认收起、可展开输入、留空回内置）',
  };
`;

/** 微软登录前置条件 ③：未做任何配置就能直接点「开始登录」，且点击后真的进入等待态。 */
const ACCOUNTS_MSA_START_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(450);
  const trigger = [...document.querySelectorAll('button')]
    .find((button) => (button.textContent || '').includes('微软正版登录'));
  if (!trigger) return { ok: false, detail: '账户页没有「微软正版登录」入口' };
  trigger.click();
  await sleep(650);
  const dialog = document.querySelector('.dialog');
  if (!dialog) return { ok: false, detail: '点微软登录后没有打开向导' };
  const start = [...dialog.querySelectorAll('button')]
    .find((button) => (button.textContent || '').includes('开始登录'));
  if (!start) problems.push('缺少「开始登录」按钮');
  else {
    if (start.disabled) problems.push('未做任何配置就把「开始登录」禁用了');
    start.click();
    await sleep(1000);
    if (!(dialog.querySelector('.msa-running') || dialog.querySelector('.msa-code'))) {
      problems.push('点「开始登录」后没有进入等待态');
    }
    const stateText = dialog.textContent || '';
    if (stateText.includes('还没有配置')) problems.push('开始登录时仍提示未配置客户端 ID');
    if (dialog.querySelector('.banner-warning')) problems.push('登录过程中出现「需要配置」警告横幅');
  }
  const close = [...dialog.querySelectorAll('button')].find((b) => (b.textContent || '').includes('关闭'));
  if (close) close.click();
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '微软登录向导：无需任何配置即可开始登录，点击后立即进入等待态',
  };
`;

/** 微软登录前置条件 ④：设备码流程仍可用（短码 + 验证地址），前置条件放宽后没被破坏。 */
const ACCOUNTS_MSA_DEVICECODE_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(450);
  const trigger = [...document.querySelectorAll('button')]
    .find((button) => (button.textContent || '').includes('微软正版登录'));
  if (!trigger) return { ok: false, detail: '账户页没有「微软正版登录」入口' };
  trigger.click();
  await sleep(650);
  const dialog = document.querySelector('.dialog');
  if (!dialog) return { ok: false, detail: '点微软登录后没有打开向导' };
  const flow = [...dialog.querySelectorAll('.msa-flow')]
    .find((button) => (button.textContent || '').includes('设备码'));
  if (!flow) problems.push('缺少设备码流程');
  else {
    flow.click();
    await sleep(250);
    const start = [...dialog.querySelectorAll('button')]
      .find((button) => (button.textContent || '').includes('开始登录'));
    if (!start) problems.push('设备码流程缺少「开始登录」按钮');
    else {
      start.click();
      await sleep(1300);
      const code = dialog.querySelector('.msa-code-value');
      if (!code) problems.push('设备码流程没有显示短码');
      else {
        const value = (code.textContent || '').trim();
        if (!/^[A-Z0-9]{4}-[A-Z0-9]{4}$/.test(value)) problems.push('设备码短码形态异常：' + value);
      }
      if (!(dialog.textContent || '').includes('microsoft.com/link')) {
        problems.push('设备码没有给出可打开的验证地址');
      }
    }
  }
  const close = [...dialog.querySelectorAll('button')].find((b) => (b.textContent || '').includes('关闭'));
  if (close) close.click();
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '微软登录向导：设备码流程仍可用（短码大字 + 验证地址），前置条件放宽没有破坏它',
  };
`;

/** 启动失败 ≠ 崩溃：环境问题只在主页提示，不弹崩溃排查面板。 */
const LAUNCH_FAILED_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(500);

  const launch = document.querySelector('.launch-btn');
  if (!launch) return { ok: false, detail: '主页没有启动按钮' };
  launch.click();
  // 等"启动失败"横幅出现（异步流 + IPC，固定 sleep 会抖）
  for (let i = 0; i < 40; i += 1) {
    await sleep(120);
    if (document.querySelector(".home-crash-banner")) break;
  }

  const dialog = document.querySelector('.dialog');
  if (dialog && (dialog.textContent ?? '').includes('游戏意外退出')) {
    problems.push('启动阶段失败竟然弹了崩溃排查面板');
  }
  const banner = document.querySelector('.home-crash-banner');
  if (!banner) problems.push('主页没有给出「启动失败」提示');
  else {
    const text = banner.textContent ?? '';
    if (!text.includes('启动失败')) problems.push('横幅文案不是「启动失败」：' + text.slice(0, 40));
    if (!text.includes('退出码')) problems.push('横幅没有写明退出码');
  }
  const consoleTitle = document.querySelector('.console-head');
  if (consoleTitle) {
    const t = consoleTitle.textContent ?? '';
    if (t.includes('崩溃退出')) problems.push('控制台把启动失败标成了崩溃');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '启动失败走的是「启动失败」提示（不弹崩溃面板、控制台不标崩溃）',
  };
`;
/** 下载页版本列表必须能滚（曾经的 bug：overflow:hidden 把行裁掉且页面也滚不到）。 */
const VERSION_SCROLL_CHECK = `  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(600);
  // 本用例排在「考古视图」之后：考古视图只有 7 行（一屏放得下，本来就不该滚）。
  // 先切回正式版（22 行）再验证滚动。
  const releases = [...document.querySelectorAll('.download-toolbar .segment')]
    .find((button) => (button.textContent ?? '').trim() === '正式版');
  if (releases) {
    releases.click();
    await sleep(900);
  }
  const table = document.querySelector('.version-table');
  if (!table) return { ok: false, detail: '找不到 .version-table' };
  const style = getComputedStyle(table);
  if (!['auto', 'scroll'].includes(style.overflowY)) {
    problems.push('.version-table 的 overflow-y 应为 auto/scroll，实际 ' + style.overflowY);
  }
  const rows = table.querySelectorAll('.version-table-row').length;
  if (rows < 5) problems.push('版本行太少，无法验证滚动（' + rows + ' 行）');
  if (table.scrollHeight <= table.clientHeight) {
    problems.push('内容没有溢出，滚动无法验证（scrollHeight ' + table.scrollHeight + ' <= clientHeight ' + table.clientHeight + '）');
  }
  // 真的滚一下，确认能改变 scrollTop
  table.scrollTop = 120;
  await sleep(120);
  if (table.scrollTop === 0) problems.push('设置 scrollTop 后没有滚动');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || ('版本列表可滚动：' + rows + ' 行，scrollHeight ' + table.scrollHeight + ' > clientHeight ' + table.clientHeight + '，scrollTop 生效'),
  };
`;

/**
 * 字号放大到 130% 后不得横向溢出。
 *
 * 守的是「缩放显示问题」：写死 px 的字号与宽度在放大后会互相挤压、溢出。
 * 直接改 `--ds-font-scale`（theme.tsx 用的就是这条），不重载页面——
 * 否则 evaluate 的上下文会被销毁。
 */
const FONT_SCALE_CHECK = `
  const problems = [];
  const root = document.documentElement;
  const previous = root.style.getPropertyValue('--ds-font-scale');
  root.style.setProperty('--ds-font-scale', '1.3');
  await new Promise((resolve) => setTimeout(resolve, 350));

  const doc = document.documentElement;
  if (doc.scrollWidth > doc.clientWidth + 1) {
    problems.push('130% 字号下横向溢出 ' + (doc.scrollWidth - doc.clientWidth) + 'px');
  }
  const page = document.querySelector('.page');
  if (page && page.scrollWidth > page.clientWidth + 1) {
    problems.push('页面内容区溢出 ' + (page.scrollWidth - page.clientWidth) + 'px');
  }
  // 恢复原值，避免污染后续断言
  if (previous) root.style.setProperty('--ds-font-scale', previous);
  else root.style.removeProperty('--ds-font-scale');
  await new Promise((resolve) => setTimeout(resolve, 120));

  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '130% 字号下无横向溢出（内容区与文档均未超出）',
  };
`;

/** 实例页模组检查：点「检查模组」后必须列出 FATAL 级发现，并带文件名证据。 */
const MOD_SCAN_CHECK = `
  const problems = [];
  const buttons = [...document.querySelectorAll('.instance-card-actions .icon-btn')];
  const scan = buttons.find((button) => (button.getAttribute("aria-label") ?? "").includes("检查模组"));
  if (!scan) return { ok: false, detail: '实例卡片上没有「检查模组」按钮' };
  scan.click();
  await new Promise((resolve) => setTimeout(resolve, 700));
  const dialog = document.querySelector('.dialog');
  if (!dialog) return { ok: false, detail: '点击后没有弹出检查报告' };
  const fatal = dialog.querySelectorAll('.modscan-issue.severity-fatal').length;
  const files = dialog.querySelectorAll('.modscan-files code').length;
  const text = dialog.textContent ?? '';
  if (fatal === 0) problems.push('没有显示致命级发现');
  if (files === 0) problems.push('发现里没有文件名证据');
  if (!text.includes('缺前置')) problems.push('报告里没有"缺前置"结论');
  if (!text.includes('加载器')) problems.push('报告里没有跨加载器结论');
  const close = [...dialog.querySelectorAll("button")].find((button) => (button.textContent ?? "").includes("关闭"));
  if (close) close.click();
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || ('模组检查报告：致命 ' + fatal + ' 条，证据文件 ' + files + ' 个'),
  };
`;

/** 设置页出站代理：回显 → 非法输入被拒 → 合法值保存生效；同页下载源列表非空。 */
const PROXY_SETTINGS_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const tab = [...document.querySelectorAll('.settings-nav-item')]
    .find((item) => (item.textContent ?? '').includes('下载'));
  if (!tab) return { ok: false, detail: '设置页没有「下载」标签' };
  tab.click();
  await sleep(500);

  const card = [...document.querySelectorAll('.card')]
    .find((item) => (item.textContent ?? '').includes('出站代理'));
  if (!card) return { ok: false, detail: '下载标签里没有「出站代理」卡片' };
  const input = card.querySelector('input');
  if (!input) return { ok: false, detail: '代理卡片没有输入框' };
  if (!(input.value ?? '').includes('127.0.0.1')) {
    problems.push('输入框没有回显已配置的代理：' + JSON.stringify(input.value));
  }
  const text = card.textContent ?? '';
  if (!text.includes('实际生效')) problems.push('没有显示「实际生效」');
  if (!text.includes('来源')) problems.push('没有显示代理来源');

  // 下载源策略：摘要列表非空，且明细默认折叠
  const sourceCard = [...document.querySelectorAll('.card')]
    .find((item) => (item.textContent ?? '').includes('下载源策略'));
  const sourceItems = sourceCard ? sourceCard.querySelectorAll('.source-list li').length : 0;
  if (sourceItems < 2) problems.push('下载源策略列表为空或未接线，条目 ' + sourceItems);
  const detailsBefore = document.querySelectorAll('.source-details').length;
  if (detailsBefore !== 0) problems.push('镜像明细应默认折叠，实际已展开');
  const expand = sourceCard
    ? [...sourceCard.querySelectorAll('button')].find((b) => (b.textContent ?? '').includes('展开镜像映射明细'))
    : null;
  if (expand) {
    expand.click();
    await sleep(200);
    const detailsAfter = document.querySelectorAll('.source-details code').length;
    if (detailsAfter === 0) problems.push('展开后没有出现镜像明细条目');
    const collapse = [...sourceCard.querySelectorAll('button')]
      .find((b) => (b.textContent ?? '').includes('收起镜像映射明细'));
    if (collapse) collapse.click();
  } else {
    problems.push('没有「展开镜像映射明细」按钮');
  }

  const buttons = [...card.querySelectorAll('button')];
  const saveBtn = buttons.find((button) => (button.textContent ?? '').trim() === '保存');
  if (!saveBtn) return { ok: false, detail: '代理卡片没有「保存」按钮' };

  const setValue = (value) => {
    const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
    setter.call(input, value);
    input.dispatchEvent(new Event('input', { bubbles: true }));
  };
  setValue('127.0.0.1');
  await sleep(120);
  saveBtn.click();
  await sleep(600);
  const error = card.querySelector('.setting-error');
  if (!error) problems.push('非法代理没有报错提示');
  else if (!(error.textContent ?? '').includes('host:port')) problems.push('报错没说清正确格式');

  setValue('socks5://127.0.0.1:1080');
  await sleep(120);
  saveBtn.click();
  await sleep(700);
  const snackOk = [...document.querySelectorAll('.snackbar')]
    .some((item) => (item.textContent ?? '').includes('代理设置已保存'));
  if (!snackOk) problems.push('保存合法代理后没有成功提示');
  const effective = card.querySelector('.proxy-effective');
  if (!(effective?.textContent ?? '').includes('socks5://127.0.0.1:1080')) {
    problems.push('保存后「实际生效」没有更新：' + (effective?.textContent ?? '空'));
  }

  return {
    ok: problems.length === 0,
    detail: problems.join('；') || ('代理：回显 + 非法值被拒 + 取值生效；下载源 ' + sourceItems + ' 条且明细可展开'),
  };
`;

/** 设置页新实例默认值：回显 → 越界值被 Core 收敛并回填。 */
const INSTANCE_DEFAULTS_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const tab = [...document.querySelectorAll('.settings-nav-item')]
    .find((item) => (item.textContent ?? '').trim() === '启动');
  if (!tab) return { ok: false, detail: '设置页没有「启动」锚点' };
  tab.click();
  await sleep(500);

  const card = [...document.querySelectorAll('.card')]
    .find((item) => (item.textContent ?? '').includes('新实例默认值'));
  if (!card) return { ok: false, detail: '启动分区里没有「新实例默认值」卡片' };
  const text = card.textContent ?? '';
  if (!text.includes('只在')) problems.push('没有说明默认值只在创建时生效');
  if (!text.includes('隔离策略')) problems.push('缺少隔离策略设置');
  if (!text.includes('当前生效')) problems.push('没有显示当前生效值');

  const inputs = [...card.querySelectorAll('input')];
  if (inputs.length < 2) problems.push('缺少窗口尺寸输入框，实际 input ' + inputs.length);
  const saveBtn = [...card.querySelectorAll('button')]
    .find((button) => (button.textContent ?? '').includes('保存默认值'));
  if (!saveBtn) return { ok: false, detail: '默认值卡片没有「保存默认值」按钮' };

  const setValue = (input, value) => {
    const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
    setter.call(input, value);
    input.dispatchEvent(new Event('input', { bubbles: true }));
  };
  const widthInput = inputs[inputs.length - 2];
  const heightInput = inputs[inputs.length - 1];
  setValue(widthInput, '10');
  setValue(heightInput, '99999');
  await sleep(120);
  saveBtn.click();
  await sleep(800);

  const snackOk = [...document.querySelectorAll('.snackbar')]
    .some((item) => (item.textContent ?? '').includes('默认值已保存'));
  if (!snackOk) problems.push('保存后没有成功提示');
  const after = card.textContent ?? '';
  if (!after.includes('320×7680')) problems.push('越界窗口没有被收敛回填');
  const sharedBtn = [...card.querySelectorAll('button')]
    .find((button) => (button.textContent ?? '').trim() === '共享');
  if (!sharedBtn) problems.push('缺少「共享」隔离选项');

  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '新实例默认值：回显 + 越界收敛回填（320×7680）+ 保存提示齐全',
  };
`;

/** 设置页多游戏目录：清单 → 生效标记唯一 → 切换转移 → 其它启动器导入区块。 */
const GAME_DIRS_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const tab = [...document.querySelectorAll('.settings-nav-item')]
    .find((item) => (item.textContent ?? '').trim() === '启动');
  if (!tab) return { ok: false, detail: '设置页没有「启动」锚点' };
  tab.click();
  await sleep(500);

  const card = [...document.querySelectorAll('.card')]
    .find((item) => (item.textContent ?? '').includes('游戏目录'));
  if (!card) return { ok: false, detail: '启动分区里没有「游戏目录」卡片' };
  const items = [...card.querySelectorAll('.dir-item')];
  if (items.length < 2) return { ok: false, detail: '游戏目录清单至少应演示 2 条，实际 ' + items.length };
  const activeItems = items.filter((item) => item.classList.contains('active'));
  if (activeItems.length !== 1) problems.push('生效目录应恰好 1 个，实际 ' + activeItems.length);
  const text = card.textContent ?? '';
  if (!text.includes('个版本')) problems.push('没有显示版本数量');
  if (!text.includes('平台默认')) problems.push('没有标注平台默认目录');
  if (!text.includes('重启')) problems.push('没有说明切换需要重启 Core');

  if (!text.includes('从其它启动器导入')) problems.push('没有「从其它启动器导入」区块');
  if (!text.includes('不会读取或导入')) problems.push('没有说明不会导入账号与令牌');
  if (!text.includes('HMCL')) problems.push('探测结果里没有 HMCL 条目');
  const importChip = [...card.querySelectorAll('.chip-action')].find((item) =>
    (item.textContent ?? '').includes('加入清单'));
  if (!importChip) problems.push('没有「加入清单」按钮（HMCL 演示数据应带一个游戏目录）');

  const other = items.find((item) => !item.classList.contains('active'));
  const switchBtn = [...(other?.querySelectorAll('button') ?? [])]
    .find((button) => (button.textContent ?? '').includes('切换'));
  if (!switchBtn) return { ok: false, detail: '非生效目录上没有「切换」按钮' };
  switchBtn.click();
  await sleep(900);
  const afterItems = [...card.querySelectorAll('.dir-item')];
  const afterActive = afterItems.filter((item) => item.classList.contains('active'));
  if (afterActive.length !== 1) {
    problems.push('切换后生效目录数异常：' + afterActive.length);
  } else if (afterActive[0].textContent === activeItems[0].textContent) {
    problems.push('切换后生效标记没有转移');
  }
  if (afterItems.length < 2) problems.push('切换后原目录从清单里消失了');

  return {
    ok: problems.length === 0,
    detail: problems.join('；') || ('游戏目录 ' + afterItems.length + ' 条：生效唯一、含版本数与平台默认、切换后标记转移、导入区块齐全'),
  };
`;

/** Home / Java 管理的根元素不是 .page，历史上会被裁掉且滚不动（缩放时最明显）。 */
const ROOT_SCROLL_CHECK = `
  const problems = [];
  const root = document.querySelector('.app-content > :not(.page)');
  if (!root) {
    return { ok: true, detail: '本页根元素就是 .page（自带滚动），无需兜底' };
  }
  const style = getComputedStyle(root);
  if (!["auto", "scroll"].includes(style.overflowY)) {
    problems.push('非 .page 页面根的 overflow-y 应为 auto/scroll，实际 ' + style.overflowY);
  }
  if (style.minHeight !== '0px' && style.minHeight !== 'auto') {
    // 仅提示，不作为失败项：不同浏览器计算值不同
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || ('页面根已可滚动（' + style.overflowY + '）'),
  };
`;

/** 服务条款页：必须有 EULA 边界、第三方责任、底线与"同意"入口。 */
const TERMS_CHECK = `
  const problems = [];
  const text = document.body.textContent ?? "";
  if (!text.includes("Dendrite Launcher 服务条款")) problems.push("没有条款页标题");
  if (!text.includes("EULA")) problems.push("没有提到 EULA 边界");
  if (!text.includes("非官方")) problems.push("没有声明非官方身份");
  if (!text.includes("不分发") && !text.includes("不提供、不分发")) problems.push("没有声明不提供游戏本体");
  if (!text.includes("模组")) problems.push("没有第三方内容责任条款");
  if (!text.includes("无担保") && !text.includes("不附带任何")) problems.push("没有无担保声明");
  if (!text.includes("底线")) problems.push("没有底线声明小节");
  if (!text.includes("盗版")) problems.push("底线里没有明确禁止盗版");
  if (!text.includes("Affero General Public License")) problems.push("没有许可证说明");
  // 同意流程已前移到"首次启动门槛"（首页断言覆盖），这里只要求能读到同意状态
  const accepted = document.body.textContent.includes("已同意") || document.body.textContent.includes("尚未记录同意状态");
  if (!accepted) problems.push("没有显示同意状态");
  return {
    ok: problems.length === 0,
    detail: problems.join("；") || ("服务条款页齐全：非官方/EULA/第三方责任/无担保/底线/AGPL，" + (accepted ? "已记录同意" : "可点同意")),
  };
`;

/** 崩溃诊断：结论要能"一键去改"（动作按钮可点击并跳转到对应页面）。 */
const CRASH_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(400);
  // 该页要用户先喂日志：点一个示例样本 → 开始分析，才有结论可验
  if (document.querySelectorAll(".finding-card").length === 0) {
    const sample = document.querySelector(".sample-chip");
    if (!sample) return { ok: false, detail: "没有示例样本按钮，无法驱动分析" };
    sample.click();
    await sleep(200);
    const runBtn = [...document.querySelectorAll("button")]
      .find((b) => (b.textContent ?? "").includes("开始分析"));
    if (!runBtn) return { ok: false, detail: "没有「开始分析」按钮" };
    runBtn.click();
    // 分析是异步的（Core 决策树 + IPC）：轮询等结论出现，固定 sleep 在慢机器上会抖
    for (let i = 0; i < 30; i += 1) {
      await sleep(120);
      if (document.querySelectorAll(".finding-card").length > 0) break;
    }
  }
  const cards = [...document.querySelectorAll(".finding-card")];
  if (cards.length === 0) return { ok: false, detail: "分析后仍没有渲染出诊断结论" };
  const actions = [...document.querySelectorAll(".finding-action")];
  if (actions.length === 0) problems.push("结论里没有可点击的动作按钮");
  const path = document.querySelector(".decision-path");
  if (!path || (path.textContent ?? "").trim().length === 0) problems.push("没有展示判定路径");
  const evidence = document.querySelector(".evidence");
  if (!evidence) problems.push("没有展示日志证据摘录");
  // 动作必须带"人话"提示（title），否则用户只看到一串短码
  const withoutHint = actions.filter((btn) => !(btn.getAttribute("title") ?? "").trim());
  if (withoutHint.length > 0) problems.push(withoutHint.length + " 个动作没有文字说明");

  // 至少要有"能去改"的动作，并且带落点说明
  const actionable = actions.filter((btn) =>
    /Java|内存|模组|重装|加载器/.test((btn.getAttribute("title") ?? "") + (btn.textContent ?? "")),
  );
  if (actionable.length === 0) problems.push("没有指向 Java/内存/模组/重装的修复动作");
  return {
    ok: problems.length === 0,
    detail: problems.join("；") || ("诊断结论 " + cards.length + " 条：动作可点击并跳转、判定路径与日志证据齐全"),
  };
`;

// =============================================================================
//  M6b · 首次引导（3 步：欢迎 → 条款 → 环境自检）
//
//  旧断言（TERMS_GATE_CHECK）只覆盖"条款门槛：未滚到底不能勾选"；M6b 换成 3 步引导后
//  拆成下面 5 条，**旧断言的核心语义全部保留**：
//    · 未完成引导时主界面被锁（inert）——条款没走完进不了主界面；
//    · 条款未滚动到底时同意按钮 disabled，且按钮文字/常驻提示写明原因；
//    · 条款面板不透明度 ≥0.9，章节与 § 编号齐全；
//    · 提供「一键滚到底」，滚到底后按钮可点；
//    · 引导三步可达，完成后落盘。
//  另外两条补 M6b 新增能力：「重新查看引导」入口、EN 模式文案无中文残留。
// =============================================================================

/** 第 1 条：首次启动出现欢迎步；引导打开期间主界面 inert（合规）。 */
const ONBOARDING_WELCOME_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const gate = document.querySelector(".onboarding-gate");
  if (!gate) return { ok: false, detail: "首次启动没有出现引导层" };
  if (gate.getAttribute("data-onboarding-mode") !== "first-run") {
    problems.push("首次启动不是 first-run 模式：" + gate.getAttribute("data-onboarding-mode"));
  }
  if (gate.getAttribute("data-onboarding-step") !== "welcome") {
    problems.push("引导没有从欢迎步开始：" + gate.getAttribute("data-onboarding-step"));
  }
  if (gate.getAttribute("aria-modal") !== "true") problems.push("引导层不是模态对话框（aria-modal）");
  // 合规：条款没走完不能进主界面 → 引导打开时 .app-frame 必须 inert 且对辅助技术隐藏
  const frame = document.querySelector(".app-frame");
  if (!frame || !frame.hasAttribute("inert")) {
    problems.push("引导打开时主界面没有 inert——条款未完成仍能点进主界面");
  }
  if (frame && frame.getAttribute("aria-hidden") !== "true") {
    problems.push("引导打开时主界面没有对辅助技术隐藏（aria-hidden）");
  }
  // 欢迎步：品牌标记 + 一句话 + 开始
  const welcome = gate.querySelector(".onboarding-welcome");
  if (!welcome) problems.push("缺少欢迎步 .onboarding-welcome");
  if (!gate.querySelector(".onboarding-brand .logo-svg")) problems.push("欢迎步缺少品牌标记");
  const tagline = gate.querySelector(".onboarding-welcome-tagline");
  if (!tagline || !(tagline.textContent ?? "").trim()) problems.push("欢迎步缺少一句话文案");
  // 品牌动画复用 M6a 的树突信号，且只播一次（无第二套 Canvas / 无循环动画）
  if (!gate.querySelector("[data-dendrite-signal]")) problems.push("欢迎步没有复用树突信号品牌动画");
  if (!gate.querySelector('[data-onboarding-brand="once"]')) problems.push("欢迎步没有标记品牌动画只播一次");
  const start = [...gate.querySelectorAll("button")].find((b) => (b.textContent ?? "").trim() === "开始");
  if (!start) return { ok: false, detail: "欢迎步没有「开始」按钮" };
  start.click();
  await sleep(400);
  if (!document.querySelector(".onboarding-terms")) problems.push("点「开始」后没有进入条款步");
  return {
    ok: problems.length === 0,
    detail: problems.join("；") ||
      "首次引导从欢迎步开始：品牌标记 + 一句话 + 开始；引导期间主界面 inert（条款未完成进不了主界面）",
  };
`;

/** 第 2 条：条款步未滚动时——同意按钮 disabled + 文字写明原因 + 常驻提示 + 右侧进度条。 */
const ONBOARDING_TERMS_LOCKED_CHECK = `
  const problems = [];
  const gate = document.querySelector(".onboarding-gate");
  if (!gate) return { ok: false, detail: "条款步没有引导层" };
  if (gate.getAttribute("data-onboarding-step") !== "terms") {
    problems.push("当前不是条款步：" + gate.getAttribute("data-onboarding-step"));
  }
  const terms = gate.querySelector(".onboarding-terms");
  if (!terms) return { ok: false, detail: "缺少条款步 .onboarding-terms" };
  if (!gate.querySelector("[data-terms-scroll]")) problems.push("缺少条款正文滚动区");
  if (!gate.querySelector("[data-terms-progress-track]")) problems.push("缺少右侧滚动进度条轨道");
  if (!gate.querySelector("[data-terms-progress-fill]")) problems.push("缺少右侧滚动进度条填充");
  const percentText = gate.querySelector(".onboarding-terms-percent");
  if (!percentText || !/已阅读\\s*\\d+%/.test(percentText.textContent ?? "")) {
    problems.push("没有「已阅读 N%」文案");
  }
  // 面板必须读得清：不透明度 ≥0.9 + 有 Acrylic 模糊（旧门槛断言的核心语义，保留）
  const panel = gate.querySelector(".onboarding-panel");
  let panelAlpha = 1;
  if (!panel) {
    problems.push("缺少条款面板 .onboarding-panel");
  } else {
    const panelStyle = getComputedStyle(panel);
    const bg = panelStyle.backgroundColor;
    // color-mix() 在 Chromium 里求值成 color(srgb r g b / a)，不是 rgba(...)：两种都解析
    const rgba = bg.match(/rgba?\\(([^)]+)\\)/);
    const slashAlpha = bg.match(/\\/\\s*([\\d.]+)\\s*\\)/);
    panelAlpha = rgba
      ? Number((rgba[1].split(",")[3] ?? "1").trim())
      : slashAlpha
        ? Number(slashAlpha[1])
        : 1;
    if (!(panelAlpha >= 0.9)) problems.push("条款面板背景不透明度只有 " + panelAlpha + "（" + bg + "），会看不清字");
    const blur = String(panelStyle.backdropFilter || panelStyle.webkitBackdropFilter || "");
    if (!blur.includes("blur")) problems.push("条款面板缺少 Acrylic 背景模糊（backdrop-filter）：" + blur);
  }
  // 条款正文完整（章节 + § 编号），保留旧门槛断言的语义
  const headings = [...gate.querySelectorAll(".terms-doc h2")].map((h) => h.textContent ?? "");
  if (headings.length < 5) problems.push("条款章节过少：" + headings.length);
  if (!headings.every((h) => h.includes("§"))) problems.push("章节编号没有统一用 §：" + headings.join(" / "));
  // 未滚动到底：同意按钮禁用 + 按钮文字本身写明原因
  const agree = gate.querySelector(".onboarding-agree");
  if (!agree) return { ok: false, detail: "条款步没有同意按钮" };
  if (!agree.disabled) problems.push("未滚动到底时同意按钮竟然可用");
  if (!/滑到底部|滑到条款底部/.test(agree.textContent ?? "")) {
    problems.push("未滚动到底时按钮文字没有写明原因：" + (agree.textContent ?? "").trim());
  }
  // 底部常驻提示 + 一键滚到底
  const hint = gate.querySelector(".onboarding-terms-hint");
  if (!hint || !/滑到底部/.test(hint.textContent ?? "")) problems.push("底部没有常驻「滑到底部」提示");
  if (!gate.querySelector(".onboarding-scroll-bottom")) problems.push("没有「一键滚到底」入口");
  const progress = Number(terms.getAttribute("data-read-progress"));
  if (!(progress < 100)) problems.push("未滚动时进度不应是 100：" + progress);
  return {
    ok: problems.length === 0,
    detail: problems.join("；") ||
      ("条款未滚动：" + "已阅读 " + progress + "%，同意按钮 disabled 且文字写明原因，底部常驻提示 + 右侧进度条齐全（面板不透明 " + panelAlpha + "）"),
  };
`;

/** 第 3 条：点「一键滚到底」→ 进度 100% + 提示切换 + 同意按钮可点 → 进入自检步。 */
const ONBOARDING_SCROLL_ACCEPT_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const gate = document.querySelector(".onboarding-gate");
  if (!gate) return { ok: false, detail: "条款步没有引导层" };
  const scrollButton = gate.querySelector(".onboarding-scroll-bottom");
  if (!scrollButton) return { ok: false, detail: "没有「一键滚到底」按钮" };
  scrollButton.click();
  // 平滑滚动 + React 重渲染：轮询等到底（最多约 3.6s）
  let terms = gate.querySelector(".onboarding-terms");
  for (let i = 0; i < 30; i += 1) {
    await sleep(120);
    terms = gate.querySelector(".onboarding-terms");
    if (Number(terms?.getAttribute("data-read-progress")) >= 100) break;
  }
  const progress = Number(terms?.getAttribute("data-read-progress"));
  if (progress !== 100) problems.push("点击一键滚到底后进度不是 100%：" + progress);
  if (terms?.getAttribute("data-scroll-hint") !== "bottom") {
    problems.push("到底后底部提示没有切换：" + terms?.getAttribute("data-scroll-hint"));
  }
  const percentText = gate.querySelector(".onboarding-terms-percent");
  if (!/已阅读\\s*100%/.test(percentText?.textContent ?? "")) {
    problems.push("已阅读百分比没有到 100%：" + (percentText?.textContent ?? ""));
  }
  const agree = gate.querySelector(".onboarding-agree");
  if (!agree) return { ok: false, detail: "到底后没有同意按钮" };
  if (agree.disabled) problems.push("到底后同意按钮仍然禁用");
  if (!/同意并继续/.test(agree.textContent ?? "")) problems.push("到底后按钮文字没有变成「同意并继续」");
  if (gate.querySelector(".onboarding-scroll-bottom")) problems.push("到底后「一键滚到底」仍然显示");
  agree.click();
  await sleep(450);
  if (!document.querySelector(".onboarding-selfcheck")) problems.push("同意后没有进入环境自检步");
  return {
    ok: problems.length === 0,
    detail: problems.join("；") ||
      "一键滚到底：进度 100%、提示切换为「已到达底部」、同意按钮点亮且文案变为「同意并继续」，点击后进入自检步",
  };
`;

/** 第 4 条：自检步三项结果齐全（Java / 默认游戏目录 / 内存建议）+ 完成后落盘。 */
const ONBOARDING_SELFCHECK_FINISH_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const gate = document.querySelector(".onboarding-gate");
  if (!gate) return { ok: false, detail: "自检步没有引导层" };
  if (gate.getAttribute("data-onboarding-step") !== "selfcheck") {
    problems.push("当前不是自检步：" + gate.getAttribute("data-onboarding-step"));
  }
  const selfcheck = gate.querySelector(".onboarding-selfcheck");
  if (!selfcheck) problems.push("缺少自检步 .onboarding-selfcheck");
  for (const item of ["java", "gameDirectory", "memory"]) {
    if (!gate.querySelector('[data-check-item="' + item + '"]')) problems.push("自检缺少 " + item + " 结果行");
  }
  const text = selfcheck ? (selfcheck.textContent ?? "") : "";
  if (!/Java/.test(text)) problems.push("自检没有 Java 检测结果");
  if (!/默认游戏目录/.test(text)) problems.push("自检没有默认游戏目录");
  if (!/内存建议/.test(text)) problems.push("自检没有内存建议");
  const skip = [...gate.querySelectorAll("button")].find((b) => (b.textContent ?? "").includes("跳过自检"));
  if (!skip) problems.push("自检没有「跳过自检」");
  const finish = [...gate.querySelectorAll("button")].find((b) => (b.textContent ?? "").trim() === "进入启动器");
  if (!finish) return { ok: false, detail: "自检没有「进入启动器」按钮" };
  // 等 Java / 系统信息异步落定（浏览器演示数据是异步返回的）
  for (let i = 0; i < 25; i += 1) {
    await sleep(120);
    const value = document.querySelector('[data-check-item="java"] .onboarding-check-value');
    if (value && value.textContent && !/检测中|Checking/.test(value.textContent)) break;
  }
  finish.click();
  await sleep(500);
  if (document.querySelector(".onboarding-gate")) problems.push("完成后引导层没有关闭");
  const frame = document.querySelector(".app-frame");
  if (!frame || frame.hasAttribute("inert")) problems.push("完成后主界面仍然 inert");
  if (!document.querySelector(".nav-rail")) problems.push("完成后主界面导航没有出现");
  const record = localStorage.getItem("dendrite.onboarding.v1");
  if (!record) problems.push("引导完成状态没有落盘（dendrite.onboarding.v1）");
  else {
    try {
      const parsed = JSON.parse(record);
      if (parsed.selfCheck !== "done") problems.push("落盘的自检状态不是 done：" + parsed.selfCheck);
      if (!parsed.termsVersion) problems.push("落盘记录没有条款版本");
    } catch (error) {
      problems.push("引导落盘记录无法解析：" + error.message);
    }
  }
  if (!localStorage.getItem("dendrite.terms.accepted")) problems.push("条款同意记录没有落盘");
  return {
    ok: problems.length === 0,
    detail: problems.join("；") ||
      "环境自检三项齐全（Java / 默认游戏目录 / 内存建议）且可跳过；完成后引导关闭、主界面解除 inert、完成状态与条款同意均落盘",
  };
`;

/** 设置 → 关于 →「重新查看引导」：以 replay 模式打开（可关闭、不改条款记录）。 */
const ONBOARDING_REPLAY_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(400);
  const entry = [...document.querySelectorAll("button")]
    .find((b) => (b.textContent ?? "").trim() === "重新查看引导");
  if (!entry) return { ok: false, detail: "设置 → 关于 没有「重新查看引导」入口" };
  if (document.querySelector(".onboarding-gate")) problems.push("设置页残留引导层");
  entry.click();
  await sleep(500);
  const gate = document.querySelector(".onboarding-gate");
  if (!gate) return { ok: false, detail: "点「重新查看引导」没有打开引导" };
  if (gate.getAttribute("data-onboarding-mode") !== "replay") {
    problems.push("重新查看不是 replay 模式：" + gate.getAttribute("data-onboarding-mode"));
  }
  if (gate.getAttribute("data-onboarding-step") !== "welcome") {
    problems.push("重新查看没有从欢迎步开始：" + gate.getAttribute("data-onboarding-step"));
  }
  const close = gate.querySelector(".onboarding-close");
  if (!close) problems.push("重新查看没有关闭按钮（replay 必须可关）");
  if (close) close.click();
  await sleep(500);
  if (document.querySelector(".onboarding-gate")) problems.push("关闭后引导层没有消失");
  if (!localStorage.getItem("dendrite.terms.accepted")) problems.push("重新查看后条款同意记录被清掉了");
  return {
    ok: problems.length === 0,
    detail: problems.join("；") ||
      "设置 → 关于 →「重新查看引导」以 replay 模式打开欢迎步，可关闭且不影响已落盘的条款同意记录",
  };
`;

/** EN 模式引导：强制打开（已完成状态 → replay），正文/按钮不得残留中文。 */
const ONBOARDING_EN_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  // 引导层是 lazy chunk + portal：导航后可能晚于固定 sleep 就绪，这里主动等最多 4s
  let gate = document.querySelector(".onboarding-gate");
  for (let i = 0; i < 20 && !gate; i += 1) {
    await sleep(200);
    gate = document.querySelector(".onboarding-gate");
  }
  if (!gate) return { ok: false, detail: "EN 模式强制打开引导失败（?onboarding=1：" + location.href + "）" };
  const text = gate.innerText || gate.textContent || "";
  const cjk = text.match(/[\\u3400-\\u9fff]/g);
  if (cjk) problems.push("EN 引导仍残留中文 " + cjk.length + " 处");
  if (!/Welcome to Dendrite Launcher/.test(text)) problems.push("EN 引导没有英文欢迎标题");
  const start = [...gate.querySelectorAll("button")].find((b) => (b.textContent ?? "").trim() === "Start");
  if (!start) problems.push("EN 引导没有英文「Start」按钮");
  if (!/Step 1 of 3/.test(text)) problems.push("EN 引导没有英文步骤计数");
  const close = gate.querySelector(".onboarding-close");
  if (!close) problems.push("EN 重新查看没有关闭按钮");
  if (close) close.click();
  await sleep(500);
  if (document.querySelector(".onboarding-gate")) problems.push("EN 引导关闭失败");
  return {
    ok: problems.length === 0,
    detail: problems.join("；") || "EN 模式引导文案完整（欢迎步），无中文残留",
  };
`;

/**
 * 输入框可聚焦、可输入（P0 回归）。
 *
 * 守的是「键盘输入被组件吞掉」这类问题：受控组件如果 onChange 没接上、
 * 或 input 被只读/禁用/遮挡，用户打字就没反应。只测组件层，
 * 真实窗口的焦点路由由 scripts/check-keyboard-uia.ps1 手工探针覆盖。
 */
const INPUT_WORKING_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(400);
  // 只挑「文本类」输入框：range（滑杆）把 value 写成字符串会被浏览器夹到中点，
  // 会把字号缩放这类滑杆改成 105%，污染后续所有字号断言。
  const input = [...document.querySelectorAll('input:not([type=checkbox]):not([type=radio]):not([type=range]):not([type=color]):not([type=file]):not([disabled]), textarea:not([disabled])')]
    .find((el) => el.offsetParent !== null && !el.readOnly);
  if (!input) problems.push('本页没有可编辑输入框');
  else {
    input.focus();
    if (document.activeElement !== input) problems.push('focus() 后焦点没落在输入框上');
    // 用原生 setter + input 事件模拟真实键入（React 受控组件会收到）
    const setter = Object.getOwnPropertyDescriptor(
      input.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype,
      'value').set;
    setter.call(input, 'kbd-check');
    input.dispatchEvent(new Event('input', { bubbles: true }));
    await sleep(150);
    if (input.value !== 'kbd-check') problems.push('input 事件后 value 没变成预期值：' + input.value);
    // 清理
    setter.call(input, '');
    input.dispatchEvent(new Event('input', { bubbles: true }));
    input.blur();
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '输入框可聚焦、可编辑，onChange 链路正常',
  };
`;
/**
 * 对话框输入框：键入必须可见、重渲染后不能丢。
 *
 * 守的是 2026-12 的真实 P0：账号页「添加离线账户」对话框用了假受控
 * （value 在创建 JSX 时固定成 ""，onChange 只改可变对象），
 * 结果打字不显示但提交能成功——用户描述成"输入被吞"。
 * 这条断言要求：键入后 value 立刻可见，且触发一次重渲染后仍保留。
 */
const DIALOG_INPUT_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(300);
  const trigger = [...document.querySelectorAll('button')]
    .find((b) => (b.textContent ?? '').includes('添加离线账户'));
  if (!trigger) return { ok: false, detail: '找不到「添加离线账户」入口，无法验证对话框输入' };
  trigger.click();
  await sleep(500);
  const input = document.querySelector('.dialog input, .dialog textarea');
  if (!input) return { ok: false, detail: '对话框里没有输入框' };
  input.focus();
  const proto = input.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  const setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
  let value = '';
  for (const ch of 'TestUser') {
    value += ch;
    input.dispatchEvent(new Event('keydown', { bubbles: true, cancelable: true }));
    setter.call(input, value);
    input.dispatchEvent(new Event('input', { bubbles: true }));
  }
  if (input.value !== 'TestUser') problems.push('键入后输入框没有显示文字（' + input.value + '）');
  // 触发一次重渲染：假受控会在这里把 value 重置回 ""
  const probe = document.createElement('div');
  document.querySelector('.dialog')?.append(probe);
  await sleep(350);
  const after = document.querySelector('.dialog input, .dialog textarea')?.value;
  if (after !== 'TestUser') problems.push('重渲染后输入内容被重置：' + JSON.stringify(after));
  // 清理：取消对话框，避免污染后续断言
  const cancel = [...document.querySelectorAll('.dialog button')]
    .find((b) => (b.textContent ?? '').trim() === '取消');
  if (cancel) cancel.click();
  await sleep(200);
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '对话框输入：键入可见、重渲染后仍保留（非假受控）',
  };
`;
/**
 * 主页最近实例：行内动作 启动 / 日志 / 设置（M2 · IA「主页行内操作」）。
 * 点行内「设置」必须直接打开该实例的抽屉（1 次点击从主页到实例设置），不再先跳实例页。
 */
const HOME_ROW_ACTIONS_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const rows = [...document.querySelectorAll('.home-inst-row')];
  if (rows.length === 0) return { ok: false, detail: '主页「最近实例」没有行' };
  const first = rows[0];
  const actions = [...first.querySelectorAll('.home-inst-actions button')];
  const labels = actions.map((button) => button.getAttribute('aria-label') ?? '');
  for (const key of ['启动', '日志', '设置']) {
    if (!labels.some((label) => label.includes(key))) problems.push('行内缺少「' + key + '」动作');
  }
  if (actions.length < 3) problems.push('行内动作少于 3 个，实际 ' + actions.length);

  const name = (first.querySelector('.home-inst-name')?.textContent ?? '').trim();
  const settingsButton = actions.find((button) =>
    (button.getAttribute('aria-label') ?? '').includes('设置'));
  if (settingsButton) {
    settingsButton.click();
    await sleep(800);
    const drawer = document.querySelector('.drawer');
    if (!drawer) {
      problems.push('点行内「设置」没有打开实例抽屉');
    } else {
      if (name && !(drawer.textContent ?? '').includes(name)) {
        problems.push('抽屉没有对应被点击的实例「' + name + '」');
      }
      const close = drawer.querySelector('.drawer-head .icon-btn');
      if (close) {
        close.click();
        await sleep(200);
      }
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('最近实例行内动作齐全（' + labels.join(' / ') + '），点「设置」直接打开实例抽屉：主页 → 实例设置 1 次点击'),
  };
`;

/**
 * 实例抽屉（M2 · IA「实例详情改抽屉」）：一张长滚动承载全部实例设置，无分段页签。
 */
const INSTANCE_DRAWER_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const head = document.querySelector('.instance-card-head');
  if (!head) return { ok: false, detail: '实例页没有实例行，无法打开抽屉' };
  head.click();
  await sleep(500);
  const drawer = document.querySelector('.drawer');
  if (!drawer) return { ok: false, detail: '点击实例行后没有打开详情抽屉' };

  const titles = [...drawer.querySelectorAll('.drawer-section-title')]
    .map((el) => (el.textContent ?? '').trim());
  if (titles.length < 3) problems.push('抽屉分区应 ≥3（游戏与性能 / Java / 高级参数），实际 ' + titles.length);
  if (drawer.querySelector('.segmented, [role="tab"]')) {
    problems.push('抽屉里仍有分段页签（全部设置应在一张长滚动里）');
  }
  const text = drawer.textContent ?? '';
  for (const key of ['版本与加载器', '实例名称', '最大内存', 'Java', '额外 JVM 参数', '启动账户']) {
    if (!text.includes(key)) problems.push('抽屉缺少「' + key + '」设置项');
  }
  if (!drawer.querySelector('.java-picker')) problems.push('Java 运行时没有直接渲染在抽屉里（需要再点一次）');
  if (!drawer.querySelector('.drawer-foot')) problems.push('抽屉缺少保存/取消动作区');

  const close = drawer.querySelector('.drawer-head .icon-btn');
  if (close) {
    close.click();
    await sleep(200);
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('实例抽屉单页：' + titles.join(' / ') + ' 三段全部直接可见（版本/内存/Java/参数/账户），无页签，保存区固定底部'),
  };
`;

/**
 * 设置旧深链兼容（M2）：`?page=settings&tab=java` 必须仍能直达 Java 分区。
 * 旧调用点（崩溃结论 / 退出面板 / 账户页「设置」）传的 tab 值保持不变。
 */
const SETTINGS_DEEPLINK_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(500);
  const scroller = document.querySelector('.settings-page');
  const section = document.querySelector('.settings-section[data-anchor="java"]');
  if (!scroller) problems.push('缺少设置页滚动容器 .settings-page');
  if (!section) problems.push('缺少 Java 分区');
  if (scroller && section) {
    // 深链落点会被上方分区的异步数据推后：轮询等稳定落点
    let offset = null;
    for (let i = 0; i < 25; i += 1) {
      offset = section.getBoundingClientRect().top - scroller.getBoundingClientRect().top;
      if (offset >= -24 && offset <= 220) break;
      await sleep(120);
    }
    if (scroller.scrollTop <= 0) problems.push('旧深链 ?tab=java 没有滚到 Java 分区');
    if (offset < -24 || offset > 220) problems.push('深链落点不在 Java 分区顶部附近（offset=' + Math.round(offset) + '）');
  }
  const active = [...document.querySelectorAll('.settings-nav-item')]
    .find((item) => item.classList.contains('active'));
  if (!active || (active.textContent ?? '').trim() !== 'Java') {
    problems.push('深链打开后左侧锚点没有高亮 Java');
  }
  if (!document.querySelector('.java-settings')) problems.push('深链落点没有渲染 Java 设置');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '深链兼容：?page=settings&tab=java 滚到 Java 分区并高亮锚点（旧页签 id → 新锚点映射生效）',
  };
`;

/**
 * 外观个性化（M5）：设置 → 外观分区里的全部个性化维度都在，且 6 张内置背景
 * 是 CSS/SVG 生成（无外链图片）；8 个强调色预设 + 自定义取色器；
 * 密度/动效/圆角各 3 档；品牌特效 2 档；材质强度 4 项；外观包列表（预览/启用/删除/导入/导出）。
 */
const APPEARANCE_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(800);
  const segmentOf = (text) => [...document.querySelectorAll('.segmented .segment')]
    .find((el) => (el.textContent ?? '').trim() === text);
  const allLabels = [...document.querySelectorAll('.setting-label')]
    .map((el) => (el.textContent ?? '').trim());

  // 1) 强调色：Fluent 蓝默认 + 8 预设 + 自定义取色
  const seeds = [...document.querySelectorAll('.seed-swatch')];
  if (seeds.length !== 8) problems.push('主题色预设应为 8 个，实际 ' + seeds.length);
  const customSegment = segmentOf('自定义');
  if (!customSegment) problems.push('缺少强调色的「自定义」分段');
  else {
    customSegment.click();
    await sleep(300);
    if (!document.querySelector('input[type="color"]')) problems.push('自定义强调色缺少取色器');
    const presetSegment = segmentOf('预设');
    if (presetSegment) { presetSegment.click(); await sleep(250); }
  }

  // 2) 背景：无 / 内置 / 本地图片 / 本地视频；内置 6 张 CSS/SVG 生成、无外链
  for (const label of ['无', '内置', '本地图片', '本地视频']) {
    if (!segmentOf(label)) problems.push('背景来源缺少「' + label + '」选项');
  }
  const builtinSegment = segmentOf('内置');
  if (builtinSegment) {
    builtinSegment.click();
    await sleep(400);
    const swatches = [...document.querySelectorAll('.bg-swatch')];
    if (swatches.length !== 6) problems.push('内置背景应为 6 张，实际 ' + swatches.length);
    const seen = new Set();
    for (const swatch of swatches) {
      const image = getComputedStyle(swatch).backgroundImage;
      if (!image || image === 'none') {
        problems.push('内置背景缩略图为空：' + (swatch.textContent ?? '').trim());
      } else {
        seen.add(image);
        if (/url\\(("|')?https?:/i.test(image)) {
          problems.push('内置背景出现外部图片 URL：' + (swatch.textContent ?? '').trim());
        }
      }
    }
    if (seen.size !== swatches.length) {
      problems.push('内置背景存在重复画面（' + seen.size + '/' + swatches.length + '）');
    }
    if (swatches[0]) {
      swatches[0].click();
      await sleep(350);
      if (document.documentElement.dataset.hasBackground !== 'true') {
        problems.push('选择内置背景后 data-has-background 没有置 true');
      }
    }
  }

  // 3) 材质强度：Mica 模糊 / 遮暗 / Acrylic / elevation / 性能模式
  //    背景遮暗只在「有背景」时出现，所以等上面选了内置背景后再查
  const labelsNow = [...document.querySelectorAll('.setting-label')]
    .map((el) => (el.textContent ?? '').trim());
  for (const label of ['Mica 模糊', '背景遮暗', 'Acrylic 浮层', '浮层阴影', '性能模式']) {
    if (!labelsNow.includes(label)) problems.push('材质强度缺少「' + label + '」');
  }
  const switches = [...document.querySelectorAll('[role="switch"]')]
    .map((el) => el.getAttribute('aria-label') ?? '');
  if (!switches.some((label) => label.includes('性能模式'))) problems.push('缺少「性能模式」开关');

  // 4) 动效 / 品牌特效（N5 起缩放轴「信息密度 / 字号 / 圆角」三档已移除，
  //    由 N5_SCALE_AXIS_REMOVED_CHECK 专门断言"不存在 + 令牌默认值"）
  for (const label of ['动效', '品牌特效']) {
    if (!allLabels.includes(label)) problems.push('缺少「' + label + '」设置行');
  }
  const allSegments = [...document.querySelectorAll('.segmented .segment')]
    .map((el) => (el.textContent ?? '').trim());
  for (const option of ['完整', '精简', '关闭', '树突信号', '无']) {
    if (!allSegments.includes(option)) problems.push('缺少个性化选项「' + option + '」');
  }

  // 5) 外观资源包：4 内置（不可删）+ 预览 + 启用 + 导入/导出
  const rows = [...document.querySelectorAll('.theme-pack-row')];
  if (rows.length < 4) problems.push('外观资源包列表少于 4 个内置包，实际 ' + rows.length);
  const builtinRows = rows.filter((row) => row.dataset.source === 'builtin');
  if (builtinRows.length !== 4) problems.push('内置外观包应为 4 个，实际 ' + builtinRows.length);
  for (const row of rows) {
    if (!row.querySelector('.theme-pack-preview')) {
      problems.push('外观包行缺少缩略图：' + (row.dataset.packId ?? '?'));
    }
    if (![...row.querySelectorAll('button')].some((el) => (el.textContent ?? '').trim() === '启用'
      || (el.textContent ?? '').trim() === '已启用')) {
      problems.push('外观包行缺少「启用」按钮：' + (row.dataset.packId ?? '?'));
    }
  }
  const importedRows = rows.filter((row) => row.dataset.source === 'imported');
  const deleteCount = [...document.querySelectorAll('.theme-pack-actions button')]
    .filter((el) => (el.textContent ?? '').trim() === '删除').length;
  if (deleteCount !== importedRows.length) {
    problems.push('只有导入包可以删除：期望 ' + importedRows.length + ' 个删除按钮，实际 ' + deleteCount);
  }
  const actionText = [...document.querySelectorAll('.settings-actions button')]
    .map((el) => (el.textContent ?? '').trim());
  if (!actionText.some((text) => text.includes('导入 .dendrite-theme'))) problems.push('缺少导入外观包按钮');
  if (!actionText.some((text) => text.includes('导出当前外观'))) problems.push('缺少导出当前外观按钮');

  // 复位，避免影响后续用例（恢复到出厂外观）
  const dangerButton = [...document.querySelectorAll('.settings-danger button')]
    .find((el) => (el.textContent ?? '').includes('恢复'));
  if (dangerButton) {
    dangerButton.click();
    await sleep(450);
    const confirm = [...document.querySelectorAll('.dialog button')]
      .find((el) => (el.textContent ?? '').includes('恢复'));
    if (confirm) {
      confirm.click();
      await sleep(600);
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('外观个性化齐备：8 个强调色预设 + 自定义取色；背景 4 类来源 / 内置 6 张 CSS/SVG（无外链、无重复）；'
        + '材质强度 5 项；动效 3 档 + 品牌特效 2 档（缩放轴三档已退役）；'
        + '外观包 4 内置（1 个演示导入）+ 预览/启用/删除/导入/导出'),
  };
`;

/**
 * 非法外观包：导入失败必须给出**具体原因**（这里用浏览器预览的固定失败场景：
 * schemaVersion=2 的 theme.json），而不是"导入失败"四个字。
 * 真实环境的 zip 级拒绝（路径穿越/超大/CRC）在 Rust 单测与前端静态用例里覆盖。
 */
const THEME_PACK_REJECT_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(800);
  const rowsBefore = document.querySelectorAll('.theme-pack-row').length;
  const importButton = [...document.querySelectorAll('.settings-actions button')]
    .find((el) => (el.textContent ?? '').includes('导入 .dendrite-theme'));
  if (!importButton) return { ok: false, detail: '找不到导入外观包按钮' };
  importButton.click();
  await sleep(900);
  const banner = document.querySelector('.theme-pack-error');
  if (!banner) {
    problems.push('非法外观包没有显示失败提示');
  } else {
    if (banner.getAttribute('role') !== 'alert') problems.push('失败提示缺少 role=alert');
    const text = (banner.textContent ?? '').trim();
    if (!text.includes('外观包导入失败')) problems.push('失败提示缺少标题');
    if (!text.includes('schemaVersion')) problems.push('失败提示没有指出是 schemaVersion 问题（不具体）');
    if (!text.includes('不受支持')) problems.push('失败提示没有说明"不受支持"');
    if (!text.includes('2 (supported: 1)')) problems.push('失败提示没有给出具体版本号与支持范围');
    if (text.length < 20) problems.push('失败提示过短（' + text.length + ' 字符）');
  }
  if (document.querySelectorAll('.theme-pack-row').length !== rowsBefore) {
    problems.push('非法包被加入了外观列表');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '非法外观包被拒绝，横幅给出具体原因（schemaVersion 2 不受支持，当前支持 1），且没有进列表',
  };
`;

/**
 * 换背景 + 换主题后对比度仍达标：选「噪点」内置背景 → 启用「高对比度」外观包 →
 * 用实际计算样式量 正文/次文字/muted（≥4.5:1）与描边（≥1.2:1）→ 复位。
 */
const THEME_CONTRAST_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(800);
  const segmentOf = (text) => [...document.querySelectorAll('.segmented .segment')]
    .find((el) => (el.textContent ?? '').trim() === text);

  const builtinSegment = segmentOf('内置');
  if (builtinSegment) {
    builtinSegment.click();
    await sleep(400);
  } else {
    problems.push('背景来源缺少「内置」');
  }
  const swatches = [...document.querySelectorAll('.bg-swatch')];
  if (swatches.length !== 6) problems.push('内置背景不是 6 张，无法验证换背景');
  else {
    swatches[2].click();
    await sleep(400);
  }
  if (document.documentElement.dataset.hasBackground !== 'true') {
    problems.push('选择内置背景后 data-has-background 不是 true');
  }

  const packRow = [...document.querySelectorAll('.theme-pack-row')]
    .find((el) => (el.textContent ?? '').includes('高对比度'));
  if (!packRow) {
    problems.push('外观包列表缺少「高对比度」');
  } else {
    const enable = [...packRow.querySelectorAll('button')]
      .find((el) => (el.textContent ?? '').trim() === '启用');
    if (!enable) problems.push('「高对比度」包没有启用按钮');
    else {
      enable.click();
      await sleep(900);
    }
  }
  const banner = document.querySelector('.theme-pack-error');
  if (banner) problems.push('启用高对比度包后出现错误：' + (banner.textContent ?? '').trim().slice(0, 80));

  const pairs = [
    ['正文/画布', '--ds-text', '--ds-canvas', 4.5],
    ['次文字/卡片', '--ds-text-secondary', '--ds-surface-1', 4.5],
    ['辅助文字/卡片', '--ds-text-muted', '--ds-surface-1', 4.5],
    ['强调文字/选中行', '--ds-accent-text', '--ds-layer-3', 4.5],
    ['描边/卡片', '--ds-border', '--ds-surface-1', 1.2],
  ];
  const ratios = [];
  for (const [label, foreground, background, min] of pairs) {
    const ratio = contrastRatio(rgbOf(token(foreground)), rgbOf(token(background)));
    ratios.push(label + ' ' + ratio.toFixed(2) + ':1');
    if (ratio < min) {
      problems.push('换背景+主题后 ' + label + ' 对比度 ' + ratio.toFixed(2) + ':1 低于 ' + min + ':1');
    }
  }
  if (document.documentElement.getAttribute('data-scheme') !== 'dark') {
    problems.push('高对比度包意外切换了明暗：' + document.documentElement.getAttribute('data-scheme'));
  }

  // 复位
  const dangerButton = [...document.querySelectorAll('.settings-danger button')]
    .find((el) => (el.textContent ?? '').includes('恢复'));
  if (dangerButton) {
    dangerButton.click();
    await sleep(450);
    const confirm = [...document.querySelectorAll('.dialog button')]
      .find((el) => (el.textContent ?? '').includes('恢复'));
    if (confirm) {
      confirm.click();
      await sleep(700);
    }
  }
  if (document.documentElement.dataset.hasBackground !== 'false') {
    problems.push('复位后背景没有恢复为「无」');
  }
  if (document.documentElement.style.getPropertyValue('--ds-text-secondary') !== '') {
    problems.push('复位后外观包变量仍有残留：--ds-text-secondary=' + document.documentElement.style.getPropertyValue('--ds-text-secondary'));
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('换背景（噪点）+ 启用高对比度包后对比度仍达标：' + ratios.join(' / ') + '；复位后无残留'),
  };
`;

/**
 * 性能模式：一键关闭 Mica/玻璃/壁纸模糊、Acrylic、elevation 与动效（--ds-motion 0，
 * 所有过渡时长归零）；关闭后恢复。这是"弱机优先"的硬承诺，必须有断言护着。
 */
const PERFORMANCE_MODE_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(800);
  const perfSwitch = [...document.querySelectorAll('[role="switch"]')]
    .find((el) => (el.getAttribute('aria-label') ?? '').includes('性能模式'));
  if (!perfSwitch) return { ok: false, detail: '找不到「性能模式」开关' };
  perfSwitch.click();
  await sleep(700);
  const readVar = (name) => getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  const expected = [
    ['--ds-mica-blur', '0px'],
    ['--ds-glass-blur', '0px'],
    ['--ds-acrylic-filter', 'none'],
    ['--ds-elevation-1', 'none'],
    ['--ds-elevation-2', 'none'],
    ['--ds-elevation-3', 'none'],
    ['--ds-motion', '0'],
  ];
  for (const [name, value] of expected) {
    if (readVar(name) !== value) {
      problems.push('性能模式下 ' + name + ' 应为 ' + value + '，实际 "' + readVar(name) + '"');
    }
  }
  if (document.documentElement.dataset.performance !== 'true') {
    problems.push('性能模式没有写 dataset.performance=true');
  }
  let nonzero = 0;
  for (const el of document.querySelectorAll('*')) {
    const style = getComputedStyle(el);
    const durations = (style.transitionDuration || '0s').split(',').map((part) => part.trim());
    if (durations.some((duration) => duration !== '0s' && duration !== '0ms')) nonzero += 1;
  }
  if (nonzero > 0) problems.push('性能模式下仍有 ' + nonzero + ' 个元素带过渡');

  // 关闭性能模式：模糊与动效恢复
  perfSwitch.click();
  await sleep(700);
  if (document.documentElement.dataset.performance !== 'false') {
    problems.push('关闭性能模式后 dataset.performance 不是 false');
  }
  if (!(parseFloat(readVar('--ds-mica-blur')) > 0)) {
    problems.push('关闭性能模式后 Mica 模糊没有恢复：' + readVar('--ds-mica-blur'));
  }
  if (readVar('--ds-motion') !== '1') {
    problems.push('关闭性能模式后 --ds-motion 没有恢复为 1：' + readVar('--ds-motion'));
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '性能模式：Mica/玻璃/壁纸模糊归零、Acrylic 关、elevation 全关、--ds-motion 0、无过渡；关闭后恢复',
  };
`;

// ---------------------------------------------------------------------------
//  M7 · 彩蛋（可关）+ 品牌母题 + 品牌 ARR 许可
// ---------------------------------------------------------------------------

/**
 * 彩蛋开关：外观分区的「彩蛋与幽默效果」默认开、可关；
 * **关掉后连点标题栏 Logo 5 次不触发**，重新打开后 DOM 契约恢复 on。
 */
const EASTER_EGG_SWITCH_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(900);
  const switchEl = [...document.querySelectorAll('[role="switch"]')]
    .find((el) => (el.getAttribute('aria-label') ?? '').includes('彩蛋与幽默效果'));
  if (!switchEl) return { ok: false, detail: '外观分区缺少「彩蛋与幽默效果」开关' };
  const section = switchEl.closest('[data-anchor="look"]');
  if (!section) problems.push('彩蛋开关不在外观（look）分区里');
  if (switchEl.getAttribute('aria-checked') !== 'true') problems.push('彩蛋开关默认不是开启');
  if (document.documentElement.dataset.easterEggs !== 'on') {
    problems.push('默认没有写 data-easter-eggs=on：' + document.documentElement.dataset.easterEggs);
  }

  // 关闭 → 连点 Logo 不应触发任何彩蛋面板
  switchEl.click();
  await sleep(500);
  if (switchEl.getAttribute('aria-checked') !== 'false') problems.push('点关闭后开关状态不是 off');
  if (document.documentElement.dataset.easterEggs !== 'off') {
    problems.push('关闭后 data-easter-eggs 不是 off');
  }
  const brand = document.querySelector('.title-bar .brand');
  if (!brand) return { ok: false, detail: '找不到标题栏品牌区' };
  for (let index = 0; index < 5; index += 1) {
    brand.click();
    await sleep(70);
  }
  await sleep(500);
  if (document.querySelector('[data-easter-egg]')) {
    problems.push('彩蛋关闭后连点 Logo 仍弹出了面板');
  }

  // 重新打开：DOM 契约恢复
  switchEl.click();
  await sleep(500);
  if (switchEl.getAttribute('aria-checked') !== 'true') problems.push('重新打开后开关状态不是 on');
  if (document.documentElement.dataset.easterEggs !== 'on') {
    problems.push('重新打开后 data-easter-eggs 不是 on');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '彩蛋开关在外观分区、默认开；关闭后连点 Logo 5 次不触发，重新打开后恢复',
  };
`;

/**
 * 连点标题栏 Logo 5 次 → 枝杈生长（2s）+ Dendrite 由来文案。
 * 断言：面板存在、生长动画总时长约 2000ms、生长用 stroke-dashoffset 过渡、关闭后不留 DOM。
 */
const LOGO_EASTER_EGG_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const msOf = (value) => {
    const text = String(value).trim();
    if (!text || text === 'none') return 0;
    return text.endsWith('ms') ? parseFloat(text) : parseFloat(text) * 1000;
  };
  await sleep(1000);
  const brand = document.querySelector('.title-bar .brand');
  if (!brand) return { ok: false, detail: '找不到标题栏品牌区' };
  for (let index = 0; index < 5; index += 1) {
    brand.click();
    await sleep(70);
  }
  await sleep(300);
  const panel = document.querySelector('[data-easter-egg="logo"]');
  if (!panel) return { ok: false, detail: '连点 Logo 5 次后没有出现彩蛋面板' };
  const dialog = panel.closest('.dialog');
  if (!dialog) problems.push('彩蛋面板不在对话框内（自定义面板应复用 Dialog 体系）');
  const dialogText = dialog ? (dialog.textContent ?? '') : '';
  if (!dialogText.includes('树突')) problems.push('彩蛋面板缺少 Dendrite 名字由来的文案');
  const growth = panel.querySelector('[data-brand-growth]');
  if (!growth) {
    problems.push('缺少枝杈生长动画 SVG');
  } else {
    const paths = [...growth.querySelectorAll('path')];
    if (paths.length < 5) problems.push('生长动画的枝杈段数过少：' + paths.length);
    let total = 0;
    let dashTransitions = 0;
    for (const path of paths) {
      const style = getComputedStyle(path);
      const duration = msOf(style.transitionDuration.split(',')[0]);
      const delay = msOf(style.transitionDelay.split(',')[0]);
      total = Math.max(total, duration + delay);
      if (style.transitionProperty.includes('stroke-dashoffset')) dashTransitions += 1;
    }
    if (total < 1800 || total > 2200) problems.push('枝杈生长总时长不是约 2s：' + Math.round(total) + 'ms');
    if (dashTransitions !== paths.length) {
      problems.push('生长动画不是逐段 stroke-dashoffset 过渡：' + dashTransitions + '/' + paths.length);
    }
  }
  // 关闭面板，确认不残留
  const closeButton = dialog ? [...dialog.querySelectorAll('.dialog-actions button')][0] : null;
  if (closeButton) closeButton.click();
  await sleep(500);
  if (document.querySelector('[data-easter-egg]')) problems.push('关闭后彩蛋面板仍有残留');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '连点 Logo 5 次出现彩蛋面板：2s 枝杈生长（stroke-dashoffset 逐段）+ Dendrite 名字由来的文案',
  };
`;

/**
 * M8 · 彩蛋面板的 EN 文案（M7 遗留）：英文模式下连点 Logo 5 次，
 * 面板标题/说明/按钮必须全部为英文（无 CJK 残留），且保留 Dendrite 名字由来的文案。
 */
const LOGO_EASTER_EGG_EN_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(1000);
  const brand = document.querySelector('.title-bar .brand');
  if (!brand) return { ok: false, detail: '找不到标题栏品牌区' };
  for (let index = 0; index < 5; index += 1) {
    brand.click();
    await sleep(70);
  }
  await sleep(400);
  const panel = document.querySelector('[data-easter-egg="logo"]');
  if (!panel) return { ok: false, detail: 'EN 模式连点 Logo 5 次没有出现彩蛋面板' };
  const dialog = panel.closest('.dialog') || panel;
  const text = dialog.textContent || '';
  const cjk = text.match(/[\\u3400-\\u9fff]+/g) || [];
  if (cjk.length) problems.push('彩蛋面板 EN 文案残留中文 ' + cjk.length + ' 处：' + cjk.slice(0, 5).join(' / '));
  if (!/Dendrite/i.test(text)) problems.push('EN 彩蛋面板缺少 Dendrite 名字由来的英文文案');
  const closeButton = dialog.querySelector
    ? [...dialog.querySelectorAll('.dialog-actions button')][0]
    : null;
  if (closeButton) closeButton.click();
  await sleep(400);
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || 'EN 彩蛋面板：英文标题/说明/关闭按钮，无中文残留',
  };
`;

/** 关于页 · 品牌 ARR 许可声明 + 品牌母题三态。 */
const ABOUT_BRAND_LICENSE_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(700);
  const page = document.querySelector('.about-page');
  if (!page) return { ok: false, detail: '找不到 .about-page' };
  const text = page.textContent ?? '';
  if (!text.includes('All Rights Reserved')) problems.push('关于页缺少「品牌资产 All Rights Reserved」声明');
  if (!text.includes('AGPL-3.0')) problems.push('关于页许可声明没有提到代码 AGPL-3.0');
  if (!text.includes('BRAND.md')) problems.push('关于页许可声明没有指向 BRAND.md');
  const brandLink = [...page.querySelectorAll('a')]
    .find((link) => (link.textContent ?? '').includes('BRAND.md')
      || (link.getAttribute('href') ?? '').toLowerCase().includes('brand'));
  if (!brandLink) problems.push('缺少 BRAND.md 政策下载链接');
  const showcase = page.querySelector('[data-brand-motif-showcase]');
  if (!showcase) problems.push('关于页缺少品牌母题展示');
  else {
    const modes = [...showcase.querySelectorAll('[data-brand-motif]')]
      .map((svg) => svg.getAttribute('data-brand-motif'));
    for (const mode of ['connection', 'loading', 'empty']) {
      if (!modes.includes(mode)) problems.push('品牌母题缺少「' + mode + '」状态');
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '关于页可见「代码 AGPL-3.0；品牌资产 All Rights Reserved（见 BRAND.md）」+ 品牌母题三态（连接/加载/空态）',
  };
`;

/**
 * 关于页长按版本号 3 秒 → 构建彩蛋面板（构建信息 + "树突会记住每一次连接"）。
 * 同样断言短按不触发（避免把普通点击误判成彩蛋）。
 */
const ABOUT_BUILD_EASTER_EGG_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(800);
  const target = document.querySelector('[data-about-version]');
  if (!target) return { ok: false, detail: '找不到关于页版本号的长按目标' };
  const press = (type) => target.dispatchEvent(new PointerEvent(type, {
    bubbles: true, cancelable: true, pointerType: 'mouse', button: 0, isPrimary: true,
  }));

  // 短按（600ms）不应触发
  press('pointerdown');
  await sleep(600);
  press('pointerup');
  await sleep(300);
  if (document.querySelector('[data-easter-egg="build"]')) problems.push('短按版本号就触发了彩蛋面板');

  // 长按 3 秒 → 面板
  press('pointerdown');
  await sleep(3300);
  press('pointerup');
  const panel = document.querySelector('[data-easter-egg="build"]');
  if (!panel) return { ok: false, detail: '长按版本号 3 秒后没有出现构建彩蛋面板' };
  const dialog = panel.closest('.dialog');
  const dialogText = dialog ? (dialog.textContent ?? '') : '';
  if (!dialogText.includes('树突会记住每一次连接')) {
    problems.push('构建彩蛋面板缺少签名句「树突会记住每一次连接」');
  }
  for (const label of ['版本', '构建', '核心', '协议']) {
    if (!dialogText.includes(label)) problems.push('构建彩蛋面板缺少「' + label + '」信息');
  }
  const closeButton = dialog ? [...dialog.querySelectorAll('.dialog-actions button')][0] : null;
  if (closeButton) closeButton.click();
  await sleep(500);
  if (document.querySelector('[data-easter-egg="build"]')) problems.push('关闭后构建彩蛋面板仍有残留');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '长按版本号 3 秒出现构建彩蛋面板（版本/构建/核心/协议 +「树突会记住每一次连接」），短按不触发',
  };
`;

/**
 * 进度 100% → 分支闪一次（600ms，复用 M6a 的 DendriteSignal，不是第二套 Canvas）。
 *
 * 注入一条符合全站进度语言（`.progress > .progress-fill[style=width:N%]`）的进度条，
 * 让真实的 useProgressSignal → DendriteSignal 链路跑完：先 92% 静置，再 100% 触发
 * `data-signal-state="pulsing"`，600ms 后收束回 idle；全程只有一个品牌信号 Canvas。
 */
const PROGRESS_FLASH_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(800);
  const signal = document.querySelector('.title-bar [data-dendrite-signal]');
  if (!signal) return { ok: false, detail: '标题栏没有树突信号（品牌特效可能被关）' };
  if (!signal.dataset.coreState) problems.push('树突信号缺少 Core 连接状态的 data-core-state');
  const canvases = [...document.querySelectorAll('.dendrite-signal canvas')];
  if (canvases.length !== 1) problems.push('品牌信号 Canvas 不唯一（应复用 M6a 的实现）：' + canvases.length);

  const bar = document.createElement('div');
  bar.className = 'progress';
  bar.style.cssText = 'position:fixed;left:8px;top:64px;width:220px;height:4px;z-index:2147483000';
  const fill = document.createElement('div');
  fill.className = 'progress-fill';
  fill.style.width = '92%';
  bar.append(fill);
  document.body.append(bar);

  // 进度出现会先闪一次（状态变化）；等它收束后再验证「100% 完成闪」
  await sleep(900);
  if (signal.dataset.signalState !== 'idle') problems.push('进度 92% 静置后信号没有回到 idle');
  fill.style.width = '100%';
  let pulsed = false;
  for (let index = 0; index < 40; index += 1) {
    await sleep(50);
    if (signal.dataset.signalState === 'pulsing') {
      pulsed = true;
      break;
    }
  }
  if (!pulsed) problems.push('进度到 100% 后树突信号没有闪一次');
  else {
    if (signal.dataset.signalLevel !== '1.000') {
      problems.push('100% 时 signal-level 不是 1.000：' + signal.dataset.signalLevel);
    }
    // 600ms（允许一帧误差）后必须收束回静帧，不能常驻动画
    await sleep(1100);
    if (signal.dataset.signalState !== 'idle') problems.push('完成闪没有在 600ms 后收束');
  }
  bar.remove();
  await sleep(900);
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '进度 100% 时沿分支闪一次（600ms）后收束：复用唯一一套 DendriteSignal Canvas，Core 状态语义同步',
  };
`;

/**
 * 设置页不再有「能力」「运行时能力」两个展示框（用户反馈：窄窗口下最碍事）。
 *
 * 用户原话：「设置 → 外观子选项，标题为启动的下面有一个叫能力的展示框，去掉吧，
 * 缩放窗口时对它影响最大」。启动分区的 Core 能力标签流与下载与网络分区的
 * 运行时能力卡都删了；关于页的诊断用途标签保留（不在设置页断言范围）。
 */
const SETTINGS_CAPABILITY_REMOVED_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(300);
  const page = document.querySelector('.settings-page');
  if (!page) return { ok: false, detail: '没有 .settings-page' };
  const text = page.textContent ?? '';
  if (text.includes('运行时能力')) problems.push('「运行时能力」展示框仍在（下载与网络分区）');
  if (text.includes('能力')) problems.push('「能力」展示框仍在（启动分区）');
  // 被删掉的是"chip 形式的 Core 内部能力标签流"：即使换词也不该再渲染
  const capabilityLike = [...page.querySelectorAll('.chip')].filter((chip) =>
    /fabric-install|modrinth|curseforge/i.test(chip.textContent ?? ''),
  );
  if (capabilityLike.length > 0) problems.push('仍渲染了 Core 能力标签：' + capabilityLike.length + ' 个');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '设置页已无「能力」「运行时能力」展示框（启动 / 下载与网络两个分区都不再渲染 Core 能力标签流）',
  };
`;

/**
 * 下载页 · 缓存命中可见（配合 Core 磁盘缓存）：
 *   fetched_from === "cache" → 标题旁「缓存 · N 分钟前」+ 刷新按钮；
 *   点刷新 = force 穿透 Core 缓存 → 来源回到镜像/官方、缓存标记消失。
 */
const DOWNLOAD_CACHE_MARKER_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(400);
  const meta = document.querySelector('.download-list-meta');
  if (!meta) return { ok: false, detail: '版本清单标题旁没有缓存/刷新区' };
  const badge = meta.querySelector('.download-cache-badge');
  if (!badge) problems.push('fetched_from=cache 时标题旁没有「缓存」标记');
  else if (!(badge.textContent ?? '').includes('缓存')) {
    problems.push('缓存标记文案不对：' + badge.textContent);
  } else if (!/分钟前|小时前|刚刚|缓存/.test(badge.textContent ?? '')) {
    problems.push('缓存标记缺少「多久之前」：' + badge.textContent);
  }
  const rows = document.querySelectorAll('.version-table-row').length;
  if (rows < 5) problems.push('缓存命中时应直接有版本表，实际 ' + rows + ' 行');

  const refresh = [...meta.querySelectorAll('button')]
    .find((button) => (button.textContent ?? '').includes('刷新清单'));
  if (!refresh) problems.push('缓存标记旁没有刷新按钮');
  else if (!refresh.disabled) {
    const beforeTitle = refresh.getAttribute('title') ?? '';
    if (!beforeTitle.includes('清单来源')) {
      problems.push('刷新按钮 tooltip 没有「清单来源」读数（R8 P0-2：来源收进 tooltip）');
    }
    refresh.click();
    await sleep(1200);
    if (document.querySelector('.download-cache-badge')) {
      problems.push('点刷新后仍显示缓存标记：force 没有穿透 Core 缓存');
    }
    // 刷新后 React 会重建按钮：重新取 tooltip（清单来源从标题旁移到了刷新的 tooltip）
    const after = [...document.querySelectorAll('.download-list-meta button')]
      .find((button) => (button.textContent ?? '').includes('刷新清单'));
    const sourceText = after?.getAttribute('title') ?? '';
    if (!sourceText.includes('清单来源')) problems.push('刷新后清单来源读数缺失');
    if (sourceText.includes('缓存')) problems.push('刷新后来源仍是缓存：force 没有生效');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '缓存命中：工具栏「缓存 · N 分钟前」+ 刷新按钮（tooltip 里是清单来源）；点刷新（force）后来源回到镜像/官方，缓存标记撤掉',
  };
`;

/**
 * 下载页 · 失败可操作（不是一行红字）：
 *   重试 / 切换下载源（镜像·官方）/ 打开日志；切到官方源后自动重拉并恢复列表。
 */
const DOWNLOAD_ERROR_ACTIONS_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(500);
  const error = document.querySelector('.ds-error');
  if (!error) return { ok: false, detail: '清单失败时没有渲染可操作的错误态' };
  const buttons = [...error.querySelectorAll('button')];
  const byText = (text) => buttons.find((button) => (button.textContent ?? '').includes(text));
  if (!byText('重新读取') && !byText('重试')) problems.push('错误态缺少「重试」动作');
  if (!byText('打开日志')) problems.push('错误态缺少「打开日志」动作');
  const recovery = error.querySelector('.download-recovery');
  if (!recovery) problems.push('错误态缺少「切换下载源」动作组');
  const official = buttons.find((button) => (button.textContent ?? '').trim() === '官方');
  const mirror = buttons.find((button) => (button.textContent ?? '').trim() === '镜像');
  if (!official || !mirror) problems.push('切换下载源应同时给「镜像 / 官方」两个选项');
  if (official) {
    official.click();
    await sleep(1500);
    if (document.querySelector('.ds-error')) problems.push('切到官方源后仍停在错误态（重试没有真正重拉）');
    const rows = document.querySelectorAll('.version-table-row').length;
    if (rows < 5) problems.push('切到官方源后没有恢复版本列表，实际 ' + rows + ' 行');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '失败可操作：重试 / 切换下载源（镜像·官方）/ 打开日志；切到官方源后自动重拉并恢复列表',
  };
`;

/**
 * 下载页 · 分级加载提示（假延迟 mock：?versionsSlow=12000）：
 *   >1.2s 「正在从镜像/官方获取…首次较慢，之后会走缓存」
 *   >8s   「仍在尝试另一条线路…」
 * 期间保持骨架屏，不假装空列表。
 */
const DOWNLOAD_LOADING_TIERS_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const label = () => (document.querySelector('.ds-loading-label')?.textContent ?? '').trim();
  if (!document.querySelector('.ds-loading')) problems.push('加载中应显示骨架屏');

  // ui-check 已等 1.5s，再等 1s 跨过 1.2s 阈值
  await sleep(1000);
  const slowHint = label();
  if (!slowHint.includes('首次较慢')) {
    problems.push('超过 1.2s 没有分级提示（当前：' + (slowHint || '无加载文案') + '）');
  }

  // 跨过 8s 阈值
  await sleep(8000);
  const fallbackHint = label();
  if (!fallbackHint.includes('仍在尝试另一条线路')) {
    problems.push('超过 8s 没有「仍在尝试另一条线路」提示（当前：' + (fallbackHint || '无加载文案') + '）');
  }
  if (document.querySelector('.version-table')) problems.push('清单还没返回时就渲染了表格');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '分级加载：>1.2s「正在从镜像/官方获取…首次较慢，之后会走缓存」→ >8s「仍在尝试另一条线路…」，期间保持骨架屏',
  };
`;

/**
 * 安装页 · 加载器空列表（?loadersEmpty=1）：
 *   「该加载器没有此 MC 版本的发布」而不是留白 / 永远「检测中…」。
 */
const INSTALL_LOADER_EMPTY_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(700);
  const rows = [...document.querySelectorAll('.install-version-row')];
  if (rows.length === 0) return { ok: false, detail: '安装页没有版本列表' };
  rows[0].click();
  await sleep(1000);
  const picker = document.querySelector('.loader-picker');
  if (!picker) return { ok: false, detail: '选了版本后没有加载器选择区' };
  const text = picker.textContent ?? '';
  if (!text.includes('该加载器没有此 MC 版本的发布')) {
    problems.push('空列表没有给「该加载器没有此 MC 版本的发布」');
  }
  if (text.includes('检测中')) problems.push('空列表场景仍停在「检测中…」（应先拿结果再说明没有发布）');
  const fabric = [...picker.querySelectorAll('.loader-option')]
    .find((option) => (option.textContent ?? '').includes('Fabric'));
  if (!fabric) problems.push('加载器区缺少 Fabric 选项');
  else if (!fabric.disabled) problems.push('没有该 MC 版本发布的加载器应处于禁用态');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '加载器空列表：说明「该加载器没有此 MC 版本的发布」并禁用该选项，不留空白 / 检测中',
  };
`;

// =============================================================================
//  N2 / N3 / N4 · 实例页（游戏目录 / 行内操作 / 识别问题 / 缺失 / 虚拟化）+
//                下载页（4 页签 / 就地安装 / 已安装行启动）+
//                主页（当前实例卡 64px / 实例切换 / 大号启动按钮右键菜单）
// =============================================================================

/** 实例页 · 左「游戏目录」列：切换后右侧列表真的换掉（不是假选中）。 */
const INSTANCE_DIRS_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const dirs = [...document.querySelectorAll('.inst-dir')];
  if (dirs.length < 2) return { ok: false, detail: '游戏目录列少于 2 个：' + dirs.length };
  const active = dirs.find((dir) => dir.classList.contains('is-active'));
  if (!active) problems.push('没有标记当前生效的游戏目录');
  if (dirs.some((dir) => !(dir.textContent ?? '').includes('个版本'))) {
    problems.push('目录行缺少版本数读数');
  }
  const before = [...document.querySelectorAll('.inst-name')].map((el) => (el.textContent ?? '').trim());
  if (before.length === 0) problems.push('当前目录没有实例行');
  const target = dirs.find((dir) => !dir.classList.contains('is-active'));
  target.click();
  await sleep(1300);
  const after = [...document.querySelectorAll('.inst-name')].map((el) => (el.textContent ?? '').trim());
  const activeAfter = [...document.querySelectorAll('.inst-dir')].find((dir) =>
    dir.classList.contains('is-active'));
  if (!activeAfter || activeAfter === active) problems.push('切换目录后选中态没有变化');
  if (before.join('|') === after.join('|')) problems.push('切换目录后实例列表没有变化');
  if (after.length === 0) problems.push('切换后的目录没有实例行');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('游戏目录切换：' + dirs.length + ' 个目录，切换后列表 ' + before.length + ' → '
        + after.length + ' 条（首条：' + (after[0] ?? '—') + '）'),
  };
`;

/** 实例页 · 行内动作 + 单选当前实例（不点进抽屉就能启动/看日志/检查模组）。 */
const INSTANCE_ROW_ACTIONS_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const rows = [...document.querySelectorAll('.instance-card')];
  if (rows.length < 2) return { ok: false, detail: '实例行少于 2 条：' + rows.length };
  const first = rows[0];
  const labels = [...first.querySelectorAll('.instance-card-actions .icon-btn')]
    .map((button) => button.getAttribute('aria-label') ?? '');
  for (const key of ['启动', '日志', '检查模组', '更多']) {
    if (!labels.some((label) => label.includes(key))) problems.push('行内缺少「' + key + '」动作');
  }
  const radio = first.querySelector('.inst-current-btn');
  if (!radio) problems.push('行内缺少单选当前实例按钮');
  const second = rows[1];
  const secondId = second.getAttribute('data-instance-id');
  const secondRadio = second.querySelector('.inst-current-btn');
  if (secondRadio) {
    secondRadio.click();
    await sleep(350);
    const refreshed = document.querySelector('[data-instance-id="' + secondId + '"]');
    const currents = [...document.querySelectorAll('.instance-card.is-current')];
    if (!refreshed || !refreshed.classList.contains('is-current')) {
      problems.push('点击单选后该行没有成为当前实例');
    }
    if (currents.length !== 1) problems.push('当前实例应恰好 1 个，实际 ' + currents.length);
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('实例行内动作齐全（' + labels.join(' / ') + '）；单选当前实例恰好 1 个'),
  };
`;

/** 实例页 · 空态整块可点（安装第一个版本 / 扫描已有实例 / 导入整合包）。 */
const INSTANCE_EMPTY_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(500);
  const empty = document.querySelector('.inst-empty');
  if (!empty) return { ok: false, detail: '空目录没有渲染整块空态 .inst-empty' };
  const text = empty.textContent ?? '';
  for (const key of ['安装第一个版本', '扫描已有实例', '导入整合包']) {
    if (!text.includes(key)) problems.push('空态缺少动作：' + key);
  }
  empty.click();
  await sleep(1000);
  const title = (document.querySelector('.title-bar-page')?.textContent ?? '').trim();
  if (title !== '资源下载') problems.push('点空态整块没有跳到下载页（当前标题：' + title + '）');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '空态整块可点：点击后进入「资源下载」；同时给出安装/扫描/导入三个明确出口',
  };
`;

/** 实例页 · 识别问题抽屉：kind 本地化 + 阻断/非阻断 + 查看原因 + 扫描统计。 */
const INSTANCE_SCAN_DRAWER_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const button = document.querySelector('[data-scan-issues-button]');
  if (!button) return { ok: false, detail: '实例页没有「识别问题」入口' };
  const badge = button.querySelector('.inst-issue-count');
  if (!badge || Number(badge.textContent) < 1) problems.push('识别问题入口没有数量徽标');
  button.click();
  await sleep(700);
  const drawer = document.querySelector('.inst-scan-drawer');
  if (!drawer) return { ok: false, detail: '点「识别问题」没有打开抽屉' };
  const text = drawer.textContent ?? '';
  if (!text.includes('已扫描')) {
    problems.push('抽屉缺少扫描统计（已扫描 N 个目录 · 耗时 X ms · 缓存命中 M）');
  }
  const issues = drawer.querySelectorAll('.inst-issue');
  if (issues.length < 3) problems.push('问题条目过少：' + issues.length);
  const kinds = [...drawer.querySelectorAll('.inst-issue-kind')].map((el) =>
    (el.textContent ?? '').trim());
  if (kinds.some((kind) => kind === '' || /^[a-zA-Z]+$/.test(kind))) {
    problems.push('kind 没有本地化：' + kinds.join(' / '));
  }
  if (drawer.querySelectorAll('.inst-issue.is-blocking').length === 0) {
    problems.push('没有标出阻断性问题（左 2px danger 条）');
  }
  const toggle = drawer.querySelector('.inst-issue-toggle');
  if (!toggle) problems.push('缺少「查看原因」入口');
  else {
    toggle.click();
    await sleep(250);
    if (!drawer.querySelector('.inst-issue-detail')) problems.push('展开「查看原因」后没有 detail');
  }
  const close = drawer.querySelector('.drawer-head .icon-btn');
  if (close) close.click();
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('识别问题抽屉：统计读数 + ' + issues.length + ' 条问题（kind 本地化、阻断标记、detail 可展开）'),
  };
`;

/** 实例页 · 缺失条目：显示「缺失」、不给启动、右键只给移除配置。 */
const INSTANCE_MISSING_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const missing = document.querySelector('.instance-card.is-missing');
  if (!missing) return { ok: false, detail: '没有渲染 availability=missing 的实例行' };
  if (!(missing.textContent ?? '').includes('缺失')) problems.push('缺失条目没有「缺失」标记');
  const actions = [...missing.querySelectorAll('.instance-card-actions .icon-btn')]
    .map((button) => button.getAttribute('aria-label') ?? '');
  if (actions.some((label) => label.includes('启动') || label.includes('停止'))) {
    problems.push('缺失条目仍给了启动/停止按钮');
  }
  missing.dispatchEvent(new MouseEvent('contextmenu', {
    bubbles: true, cancelable: true, clientX: 420, clientY: 320,
  }));
  await sleep(350);
  const menu = document.querySelector('.inst-context');
  if (!menu) problems.push('右键缺失条目没有出现菜单');
  else {
    const items = [...menu.querySelectorAll('.inst-menu-item')].map((item) =>
      (item.textContent ?? '').trim());
    if (!items.some((item) => item.includes('移除配置'))) {
      problems.push('缺失条目菜单缺少「移除配置」');
    }
    if (items.some((item) => item.includes('删除实例'))) {
      problems.push('缺失条目菜单出现了破坏性「删除实例」');
    }
    document.body.dispatchEvent(new MouseEvent('mousedown', { bubbles: true }));
    await sleep(150);
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '缺失条目：显示「缺失」、不给启动按钮、右键只给「移除配置」',
  };
`;

/** 实例页 · 1000 条虚拟化：只渲染视口 + overscan，滚动后可视行真的换。 */
const INSTANCE_VIRTUALIZATION_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(1100);
  const list = document.querySelector('.inst-list');
  if (!list) return { ok: false, detail: '1000 条实例列表没有渲染 .inst-list' };
  const rendered = document.querySelectorAll('.instance-card').length;
  if (rendered > 80) problems.push('1000 条列表一次渲染了 ' + rendered + ' 行（虚拟化失效）');
  const inner = document.querySelector('.inst-list-inner');
  const height = inner ? Math.round(inner.getBoundingClientRect().height) : 0;
  if (height < 40000) problems.push('虚拟列表总高度不足：' + height + 'px');
  const firstId = document.querySelector('.instance-card')?.getAttribute('data-instance-id') ?? '';
  list.scrollTop = 5000;
  await sleep(400);
  const firstIdAfter = document.querySelector('.instance-card')?.getAttribute('data-instance-id') ?? '';
  if (firstIdAfter === '' || firstIdAfter === firstId) {
    problems.push('滚动后可视行没有变化（虚拟化未生效）');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('1000 条实例只渲染 ' + rendered + ' 行（虚拟高度 ' + height + 'px），scrollTop 5000 后首行 '
        + firstId + ' → ' + firstIdAfter),
  };
`;

/** 实例页 · 右键菜单：启动 / 日志 / 检查模组 / 编辑 / 危险动作，Esc 可关。 */
const INSTANCE_CONTEXT_MENU_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const row = document.querySelector('.instance-card');
  if (!row) return { ok: false, detail: '实例页没有实例行' };
  row.dispatchEvent(new MouseEvent('contextmenu', {
    bubbles: true, cancelable: true, clientX: 500, clientY: 300,
  }));
  await sleep(350);
  const menu = document.querySelector('.inst-context');
  if (!menu) return { ok: false, detail: '右键实例行没有出现上下文菜单' };
  const items = [...menu.querySelectorAll('.inst-menu-item')].map((item) =>
    (item.textContent ?? '').trim());
  for (const key of ['启动', '打开日志', '检查模组', '编辑实例']) {
    if (!items.some((item) => item.includes(key))) problems.push('右键菜单缺少「' + key + '」');
  }
  const rect = menu.getBoundingClientRect();
  if (rect.right > window.innerWidth + 2 || rect.bottom > window.innerHeight + 2) {
    problems.push('右键菜单超出视口（应做边界收敛）');
  }
  document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  await sleep(200);
  if (document.querySelector('.inst-context')) problems.push('Esc 没有关闭右键菜单');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('右键菜单：' + items.join(' / ') + '，边界收敛且 Esc 可关'),
  };
`;

/** 实例页 · 双击启动：双击行后启动会话开始（行内动作变成「停止游戏」）。 */
const INSTANCE_DOUBLE_CLICK_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const row = document.querySelector('.instance-card');
  if (!row) return { ok: false, detail: '实例页没有实例行' };
  row.dispatchEvent(new MouseEvent('dblclick', { bubbles: true, cancelable: true }));
  let running = false;
  for (let i = 0; i < 20; i += 1) {
    await sleep(120);
    const labels = [...document.querySelectorAll('.instance-card-actions .icon-btn')]
      .map((button) => button.getAttribute('aria-label') ?? '');
    if (labels.some((label) => label.includes('停止游戏'))) { running = true; break; }
  }
  if (!running) problems.push('双击实例行没有启动（行内没有出现「停止游戏」）');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '双击实例行直接启动：启动会话开始后行内动作变为「停止游戏」',
  };
`;

/** 实例页 · 纯扫描条目「转为独立实例」：抽屉里给出入口并真的创建。 */
const INSTANCE_CONVERT_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(500);
  const scanRow = document.querySelector('.instance-card[data-overlay="scan"]');
  if (!scanRow) return { ok: false, detail: '没有纯扫描条目（hasOverlay=false）可测' };
  const scanName = (scanRow.querySelector('.inst-name')?.textContent ?? '').trim();
  const scanVersion = (scanRow.querySelector('.inst-sub-version')?.textContent ?? '').trim();
  const scanId = scanRow.dataset.instanceId ?? '';
  scanRow.querySelector('.instance-card-head').click();
  await sleep(700);
  const drawer = document.querySelector('.drawer');
  if (!drawer) return { ok: false, detail: '点扫描条目没有打开详情抽屉' };
  if (!(drawer.textContent ?? '').includes('纯扫描条目')) {
    problems.push('抽屉没有说明「纯扫描条目（改设置时懒建叠加层）」');
  }
  const convert = [...drawer.querySelectorAll('.drawer-actions button')]
    .find((button) => (button.textContent ?? '').includes('转为独立实例'));
  if (!convert) {
    problems.push('纯扫描条目的抽屉里没有「转为独立实例」入口');
  } else {
    convert.click();
    let done = false;
    for (let i = 0; i < 20; i += 1) {
      await sleep(150);
      const snacks = [...document.querySelectorAll('.snackbar')]
        .map((item) => item.textContent ?? '').join('|');
      if (snacks.includes('已转为独立实例')) { done = true; break; }
    }
    if (!done) problems.push('点「转为独立实例」后没有成功提示');

    // 合并语义（真实 Core 契约：InstanceServiceImpl.merge 用 versionId 认领扫描条目）：
    // 转换后同版本只能剩**一条**（叠加层赢），不允许「扫描条目 + 新叠加层」两条目并存。
    await sleep(1400);
    const allCards = [...document.querySelectorAll('.instance-card')];
    const sameName = allCards.filter(
      (card) => ((card.querySelector('.inst-name')?.textContent ?? '').trim()) === scanName,
    );
    if (sameName.length !== 1) {
      problems.push(
        '转为独立实例后同版本条目应合并为 1 条（叠加层认领扫描条目），实际 ' + sameName.length + ' 条：'
        + sameName.map((card) => card.dataset.instanceId + '/' + card.dataset.overlay).join(' + '),
      );
    } else {
      const merged = sameName[0];
      if (merged.dataset.overlay !== 'overlay') {
        problems.push('合并后的条目仍标记为扫描条目（应为叠加层）：' + merged.dataset.overlay);
      }
      if (merged.dataset.instanceId === scanId) {
        problems.push('合并后的条目还是原扫描 entry（instanceId 未换成新建的叠加层）');
      }
      const mergedVersion = (merged.querySelector('.inst-sub-version')?.textContent ?? '').trim();
      if (scanVersion && mergedVersion !== scanVersion) {
        problems.push('合并条目版本号漂移：' + mergedVersion + ' ≠ ' + scanVersion);
      }
    }
    // 抽屉应切到新建的叠加层实例（详情页），而不是停在纯扫描条目上
    const afterDrawer = document.querySelector('.drawer');
    if (afterDrawer && (afterDrawer.textContent ?? '').includes('纯扫描条目')) {
      problems.push('转换后抽屉仍显示「纯扫描条目」，没有切到新实例');
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('纯扫描条目：抽屉说明叠加层语义，提供「转为独立实例」（create_instance isolation=true）；'
        + '转换后同版本合并为一条叠加层（' + scanName + '），抽屉切到新实例'),
  };
`;

/** 下载页 · 页签第一层：游戏 / 模组 / 整合包 / 材质包（光影后置）。 */
const DOWNLOAD_TABS_CHECK = `
  const problems = [];
  const tabs = [...document.querySelectorAll('.download-tabs .segment')];
  if (tabs.length !== 4) {
    problems.push('下载页页签应为 4 个（游戏/模组/整合包/材质包），实际 ' + tabs.length);
  }
  const labels = tabs.map((tab) => (tab.textContent ?? '').trim());
  for (const expected of ['游戏', '模组', '整合包', '材质包']) {
    if (!labels.includes(expected)) problems.push('缺少页签：' + expected);
  }
  if (labels.includes('光影')) problems.push('光影不应出现在本轮页签（后置）');
  const game = tabs.find((tab) => (tab.textContent ?? '').trim() === '游戏');
  if (game && !game.classList.contains('selected')) problems.push('默认没有停在「游戏」页签');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || ('下载页页签：' + labels.join(' / ') + '；默认「游戏」，光影后置'),
  };
`;

/** 下载页 · 游戏页就地安装：左版本列表 + 右配置同屏，点「安装」不跳页。 */
const DOWNLOAD_INLINE_INSTALL_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(700);
  const layout = document.querySelector('.download-game-layout');
  if (!layout) return { ok: false, detail: '游戏页没有 .download-game-layout 两栏布局' };
  const tracks = getComputedStyle(layout).gridTemplateColumns.split(' ').filter(Boolean);
  if (tracks.length !== 2) problems.push('游戏页应为「版本列表 + 安装配置」两栏，实际 ' + tracks.length + ' 列');
  const rows = [...document.querySelectorAll('.version-table-row')];
  if (rows.length < 5) problems.push('版本行过少：' + rows.length);
  // R8 P0-5：行内「安装」按钮全部删除——点整行 = 选中（左侧 2px accent），
  // 右栏 dock 是唯一主操作；行内只保留「已安装 → 启动」图标。
  const candidate = rows.find((row) => !row.classList.contains('version-lost'));
  if (!candidate) problems.push('没有可选的版本行');
  else {
    const id = (candidate.querySelector('.version-table-name')?.textContent ?? '').trim();
    candidate.click();
    await sleep(500);
    if (!candidate.classList.contains('is-selected')) problems.push('点版本行后没有选中态');
    const selected = (document.querySelector('.download-install-summary-title')?.textContent ?? '').trim();
    if (selected !== id) {
      problems.push('点版本行后右侧没有显示所选版本：' + (selected || '空') + ' ≠ ' + id);
    }
    if ([...candidate.querySelectorAll('.version-table-actions .btn-text')].length > 0) {
      problems.push('版本行仍有内联文字按钮（行内只允许图标动作）');
    }
  }
  if (!document.querySelector('.download-install .loader-picker')) {
    problems.push('安装配置里没有加载器选择区');
  }
  const startButton = [...document.querySelectorAll('.download-install-dock button')]
    .find((button) => (button.textContent ?? '').includes('开始安装'));
  if (!startButton) problems.push('安装配置里没有「开始安装」按钮');
  if (document.querySelector('.install-page')) {
    problems.push('点安装后跳到了独立安装页（应就地安装）');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('就地安装：两栏（版本 ' + rows.length + ' 行 + 安装配置），点整行选中并在右侧显示版本、加载器与唯一「开始安装」，行内无安装按钮，不跳页'),
  };
`;

/** 下载页 · 已安装行给「启动」：点击后真的发起启动。 */
const DOWNLOAD_INSTALLED_LAUNCH_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(800);
  const rows = [...document.querySelectorAll('.version-table-row')];
  // R8 P0-5：已安装行只留一个「启动」图标按钮（aria-label 启动），不再有 chip 双标
  // 与文字按钮。这里按 aria-label 找启动入口，点它应直接发起启动并给成功提示。
  const installedRow = rows.find((row) =>
    [...row.querySelectorAll('.version-table-actions .icon-btn')]
      .some((button) => (button.getAttribute('aria-label') ?? '').includes('启动')));
  if (!installedRow) return { ok: false, detail: '没有「已安装 + 启动图标」的版本行' };
  const launch = [...installedRow.querySelectorAll('.version-table-actions .icon-btn')]
    .find((button) => (button.getAttribute('aria-label') ?? '').includes('启动'));
  launch.click();
  let started = false;
  for (let i = 0; i < 25; i += 1) {
    await sleep(150);
    const snacks = [...document.querySelectorAll('.snackbar')]
      .map((item) => item.textContent ?? '').join('|');
    if (snacks.includes('已启动')) { started = true; break; }
  }
  if (!started) problems.push('点已安装行的「启动」后没有启动成功提示');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '已安装版本行只留「启动」图标：点击后直接发起启动并提示已启动',
  };
`;

/** 主页 · 当前实例卡：64px 图标 + 名称 + 版本/加载器/Java/最近游玩读数 + 切换入口。 */
const HOME_CURRENT_CARD_CHECK = `
  const problems = [];
  const card = document.querySelector('.home-launch');
  if (!card) return { ok: false, detail: '主页没有当前实例卡 .home-launch' };
  const mark = card.querySelector('.instance-icon, .instance-icon-version');
  if (!mark) {
    problems.push('当前实例卡没有图标（真实图或版本色块）');
  } else {
    const size = Math.round(mark.getBoundingClientRect().width);
    if (size !== 64) problems.push('当前实例图标不是 64px：' + size);
  }
  const name = (document.querySelector('.home-instance-name')?.textContent ?? '').trim();
  if (name === '') problems.push('当前实例名为空');
  // R8 P0-4：5 列读数条已删除，读数收进 hero 的一行 meta（版本 · 加载器 · Java ·
  // 内存 · 上次游玩）。这里断言那行 meta 还在、而且真的包含这些读数。
  const meta = document.querySelector('[data-home-meta]');
  if (!meta) {
    problems.push('当前实例卡缺少一行 meta（[data-home-meta]）');
  } else {
    const text = (meta.textContent ?? '').replace(/\\s+/g, ' ').trim();
    const mark = card.querySelector('.instance-icon, .instance-icon-version');
    const gameVersion = (card.querySelector('[data-home-meta] .tabular')?.textContent ?? '').trim();
    if (gameVersion === '') problems.push('meta 行没有版本读数');
    for (const key of ['Java', 'MB']) {
      if (!text.includes(key)) problems.push('meta 行缺少读数：' + key);
    }
    const size = Math.round(parseFloat(getComputedStyle(meta).fontSize));
    if (size !== 12) problems.push('meta 行字号不是 12：' + size);
    if (!mark) problems.push('当前实例卡没有图标');
  }
  if (document.querySelector('.home-specs')) problems.push('5 列读数条应已删除（R8 P0-4）');
  if (!document.querySelector('.home-switch-trigger')) problems.push('缺少实例切换入口');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('当前实例卡：64px 图标 + 「' + name + '」+ 一行 meta（版本/加载器/Java/内存/上次游玩）+ 切换入口'),
  };
`;

/** 主页 · 点当前实例卡切换实例：弹层列出实例，点一条即切换。 */
const HOME_SWITCH_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(500);
  const trigger = document.querySelector('.home-switch-trigger');
  if (!trigger) return { ok: false, detail: '主页没有实例切换入口' };
  const before = (document.querySelector('.home-instance-name')?.textContent ?? '').trim();
  trigger.click();
  await sleep(400);
  const menu = document.querySelector('.home-switch-menu');
  if (!menu) return { ok: false, detail: '点当前实例卡没有弹出实例切换菜单' };
  const items = [...menu.querySelectorAll('.home-switch-item')];
  if (items.length < 2) problems.push('切换菜单里实例过少：' + items.length);
  const other = items.find((item) => !item.classList.contains('is-current'));
  if (!other) {
    problems.push('切换菜单里没有其它实例');
  } else {
    const targetName = (other.querySelector('.home-switch-name')?.textContent ?? '').trim();
    other.click();
    await sleep(600);
    const after = (document.querySelector('.home-instance-name')?.textContent ?? '').trim();
    if (after !== targetName) problems.push('切换后当前实例没有变化：' + after + ' ≠ ' + targetName);
    if (document.querySelector('.home-switch-menu')) problems.push('切换后菜单没有关闭');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('实例切换：' + before + ' → ' + (document.querySelector('.home-instance-name')?.textContent ?? '').trim()
        + '（弹层 ' + items.length + ' 项，点一条即切换）'),
  };
`;

/** 主页 · 大号启动按钮（36 高）+ 右键出「启动 / 快速启动」菜单。 */
const HOME_LAUNCH_MENU_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(600);
  const button = document.querySelector('.launch-btn');
  if (!button) return { ok: false, detail: '主页没有启动按钮 .launch-btn' };
  const rect = button.getBoundingClientRect();
  if (Math.round(rect.height) !== 36) problems.push('大号启动按钮高度不是 36：' + rect.height);
  if (Math.round(rect.width) < 176) problems.push('启动按钮宽度不足：' + Math.round(rect.width));
  button.dispatchEvent(new MouseEvent('contextmenu', {
    bubbles: true, cancelable: true, clientX: Math.round(rect.left + 40), clientY: Math.round(rect.top + 18),
  }));
  await sleep(400);
  const menu = document.querySelector('.home-launch-menu');
  if (!menu) {
    problems.push('右键启动按钮没有弹出「启动 / 快速启动」菜单');
  } else {
    const items = [...menu.querySelectorAll('.inst-menu-item')]
      .map((item) => (item.textContent ?? '').trim());
    if (!items.some((item) => item.includes('启动'))) problems.push('启动菜单缺少「启动」');
    if (!items.some((item) => item.includes('快速启动'))) problems.push('启动菜单缺少「快速启动」');
    const quick = [...menu.querySelectorAll('.inst-menu-item')]
      .find((item) => (item.textContent ?? '').includes('快速启动'));
    if (quick) {
      quick.click();
      await sleep(500);
      if (document.querySelector('.home-launch-menu')) problems.push('选「快速启动」后菜单没有关闭');
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('大号启动按钮 ' + Math.round(rect.width) + '×' + Math.round(rect.height)
        + '；右键出启动/快速启动菜单，选择后菜单关闭并开始启动'),
  };
`;

/**
 * N5 · 缩放轴移除（用户确认）：信息密度 / 字号 / 圆角三档控件不存在，
 * 令牌 `--ds-font-scale / --ds-density / --ds-radius-scale` 保持默认值 1，
 * 存储 v5 里不再出现 fontScale / density / shapeScale。
 *
 * 这条断言同时守两件事：
 *   1. 不会有人"顺手"把控件加回来（控件一回来，960–1080 的布局稳定就没了）；
 *   2. 删控件没有删令牌——所有 calc() 依赖的令牌默认值必须是 1，否则样式炸。
 */
const N5_SCALE_AXIS_REMOVED_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(700);

  const labels = [...document.querySelectorAll('.setting-label')]
    .map((el) => (el.textContent ?? '').trim());
  for (const label of ['信息密度', '密度', '字号缩放', '圆角']) {
    if (labels.includes(label)) problems.push('缩放轴控件仍然存在：「' + label + '」');
  }
  const segments = [...document.querySelectorAll('.segmented .segment')]
    .map((el) => (el.textContent ?? '').trim());
  for (const value of ['紧凑', '舒适', '锐利', '圆润']) {
    if (segments.includes(value)) problems.push('缩放轴选项仍然存在：「' + value + '」');
  }

  // 字号缩放滑杆已移除：页面上唯一的 range 应该是材质（Mica 模糊）
  const rangeLabels = [...document.querySelectorAll('input[type="range"]')]
    .map((el) => el.getAttribute('aria-label')
      ?? (el.closest('.setting-row')?.textContent ?? ''));
  if (rangeLabels.some((label) => String(label).includes('字号'))) {
    problems.push('仍存在字号缩放滑杆');
  }

  // 令牌默认值必须是 1（删控件不删令牌）
  const rootStyle = getComputedStyle(document.documentElement);
  for (const name of ['--ds-font-scale', '--ds-density', '--ds-radius-scale']) {
    const value = rootStyle.getPropertyValue(name).trim();
    if (value !== '1') {
      problems.push(name + ' 应保持令牌默认值 1，实际 "' + value + '"');
    }
  }

  // 存储 v5：已写盘且不含退役字段（v4 迁移丢弃后不再写回）
  const raw = localStorage.getItem('dendrite.appearance.v5');
  if (!raw) {
    problems.push('没有写入 v5 外观存储（dendrite.appearance.v5）');
  } else {
    let stored = null;
    try {
      stored = JSON.parse(raw);
    } catch {
      problems.push('v5 外观存储不是合法 JSON');
    }
    if (stored) {
      for (const field of ['fontScale', 'density', 'shapeScale']) {
        if (Object.prototype.hasOwnProperty.call(stored, field)) {
          problems.push('v5 存储仍包含已退役字段：' + field);
        }
      }
      if (stored.fontFamily !== '') {
        problems.push('字体默认值应为世界默认栈（空串），实际 "' + stored.fontFamily + '"');
      }
    }
  }

  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('缩放轴三控件（信息密度 / 字号 / 圆角）已移除；令牌 --ds-font-scale / --ds-density / --ds-radius-scale 保持默认 1；'
        + 'v5 存储不含 fontScale/density/shapeScale，字体默认世界栈'),
  };
`;

/**
 * N5 · 主题包管理（对标 HMCL ThemePackManagementPage）：
 * 列表 = 4 内置 + 已导入包（预览图/色板 + 名称 + 作者·版本 + 启用/删除），
 * 底部 = 「导入 .dendrite-theme」「导出当前外观」。
 */
const N5_THEME_PACK_MANAGEMENT_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(900);
  const rows = [...document.querySelectorAll('.theme-pack-row')];
  if (rows.length < 5) {
    problems.push('外观包列表应含 4 内置 + 1 个演示导入，实际 ' + rows.length);
  }
  const builtinRows = rows.filter((row) => row.dataset.source === 'builtin');
  const importedRows = rows.filter((row) => row.dataset.source === 'imported');
  if (builtinRows.length !== 4) problems.push('内置外观包应为 4 个，实际 ' + builtinRows.length);
  if (importedRows.length < 1) problems.push('缺少「已导入」外观包（演示包）');

  for (const row of rows) {
    const id = row.dataset.packId ?? '?';
    const name = (row.querySelector('.theme-pack-name')?.textContent ?? '').trim();
    const author = (row.querySelector('.theme-pack-author')?.textContent ?? '').trim();
    if (!name) problems.push('外观包行缺少名称：' + id);
    if (!author || !/·\\s*v\\d/.test(author)) {
      problems.push('外观包行缺少作者·版本：' + id);
    }
    if (author && !author.includes(row.dataset.author ?? '')) {
      problems.push('外观包作者显示与数据不一致：' + id);
    }
    const preview = row.querySelector('.theme-pack-preview');
    if (!preview) {
      problems.push('外观包行缺少预览图/色板：' + id);
    } else {
      const style = getComputedStyle(preview);
      const hasImage = Boolean(preview.querySelector('img')) || /^url\\(/.test(style.backgroundImage);
      const hasPalette = style.backgroundColor !== 'rgba(0, 0, 0, 0)'
        && style.boxShadow !== 'none';
      if (!hasImage && !hasPalette) problems.push('外观包预览既无预览图也无合成色板：' + id);
    }
    const buttons = [...row.querySelectorAll('button')].map((el) => (el.textContent ?? '').trim());
    if (!buttons.some((text) => text === '启用' || text === '已启用')) {
      problems.push('外观包行缺少启用按钮：' + id);
    }
    const deletable = buttons.some((text) => text === '删除');
    if (row.dataset.source === 'imported' && !deletable) problems.push('导入包缺少删除按钮：' + id);
    if (row.dataset.source === 'builtin' && deletable) problems.push('内置包不应可删除：' + id);
  }
  const activeRows = rows.filter((row) => row.querySelector('.chip-primary'));
  if (activeRows.length !== 1) problems.push('「当前启用」标记应恰好 1 个，实际 ' + activeRows.length);

  const actions = [...document.querySelectorAll('.settings-actions button')]
    .map((el) => (el.textContent ?? '').trim());
  if (!actions.some((text) => text.includes('导入 .dendrite-theme'))) {
    problems.push('缺少「导入 .dendrite-theme」按钮');
  }
  if (!actions.some((text) => text.includes('导出当前外观'))) {
    problems.push('缺少「导出当前外观」按钮');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('主题包管理：4 内置 + ' + importedRows.length + ' 个导入包；每行有预览/名称/作者·版本/启用，'
        + '仅导入包可删除；导入与导出按钮齐备；当前启用标记唯一'),
  };
`;

/**
 * N5 · 旧 `.dendrite-theme` 包里的**退役缩放轴**不能被静默忽略：
 * 启用成功（不报错、不判非法），但要给一条非阻断说明「包里 N 项缩放轴已退役并忽略」，
 * 且布局轴仍固定标准档（令牌 = 1、无内联覆盖）。包里的颜色变量必须照常生效
 * （证明只是丢弃缩放轴，不是整个包没启用）。
 */
const N5_RETIRED_AXIS_NOTICE_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(900);
  const readVar = (name) => getComputedStyle(document.documentElement).getPropertyValue(name).trim();
  const inlineVar = (name) => document.documentElement.style.getPropertyValue(name).trim();
  const importedRow = [...document.querySelectorAll('.theme-pack-row')]
    .find((row) => row.dataset.source === 'imported');
  if (!importedRow) return { ok: false, detail: '缺少「已导入」外观包（旧包兼容用例）' };
  const enable = [...importedRow.querySelectorAll('button')]
    .find((el) => (el.textContent ?? '').trim() === '启用');
  if (!enable) return { ok: false, detail: '导入包没有「启用」按钮' };

  enable.click();
  let notice = '';
  for (let i = 0; i < 26; i += 1) {
    await sleep(150);
    const host = document.querySelector('.snackbar-host')?.textContent ?? '';
    if (host.includes('已启用')) { notice = host; break; }
  }
  if (!notice) {
    problems.push('启用旧包后没有「已启用」提示（说明可能被判成非法包或启用失败）');
  } else if (!notice.includes('缩放轴')) {
    problems.push('旧包的缩放轴被静默忽略：启用提示缺少非阻断说明（应说明已退役并忽略）');
  } else if (!/3\\s*项/.test(notice)) {
    problems.push('说明没有给出被忽略的缩放轴项数：' + notice.slice(0, 90));
  }
  if (document.querySelector('.theme-pack-error')) {
    problems.push('旧包启用后出现阻断错误（兼容包不应报错）：'
      + (document.querySelector('.theme-pack-error')?.textContent ?? '').trim().slice(0, 80));
  }

  // 布局轴必须仍是标准档：令牌默认 1，且没有写内联覆盖
  for (const name of ['--ds-font-scale', '--ds-density', '--ds-radius-scale']) {
    const value = readVar(name);
    if (value !== '1') problems.push(name + ' 启用旧包后被改写成 ' + value + '（应保持标准档 1）');
    const inline = inlineVar(name);
    if (inline !== '') problems.push(name + ' 被旧包写成了内联覆盖：' + inline);
  }
  // 非缩放轴变量照常生效（证明：忽略的只有退役轴）
  const inlineCanvas = inlineVar('--ds-canvas');
  if (!/^#11161d$/i.test(inlineCanvas)) {
    problems.push('旧包的 --ds-canvas 没有生效（应写入 #11161D）：' + (inlineCanvas || '空'));
  }
  const activeRow = [...document.querySelectorAll('.theme-pack-row')]
    .find((row) => row.querySelector('.chip-primary'));
  if (!activeRow || activeRow.dataset.source !== 'imported') {
    problems.push('启用旧包后「当前启用」标记没有落在该导入包上');
  }

  // 复位到默认石墨包，避免污染后续断言
  const graphite = [...document.querySelectorAll('.theme-pack-row')]
    .find((row) => row.dataset.packId === 'graphite');
  const restore = graphite
    ? [...graphite.querySelectorAll('button')].find((el) => (el.textContent ?? '').trim() === '启用')
    : null;
  if (restore) {
    restore.click();
    await sleep(900);
  }
  if (inlineVar('--ds-canvas') !== '') {
    problems.push('复位到石墨后仍残留外观包变量：--ds-canvas=' + inlineVar('--ds-canvas'));
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('旧 .dendrite-theme：启用成功且给出非阻断说明（3 项退役缩放轴已忽略）；'
        + '布局令牌仍为 1、无内联覆盖；--ds-canvas=#11161D 照常生效；复位石墨无残留'),
  };
`;

/**
 * N5 · 导出当前外观的清单内容：点击「导出当前外观」后前端调用 export_theme_pack，
 * 用一次 invoke 拦截拿到 manifestJson，断言**不再包含已退役的缩放轴变量**，
 * 且保留材质强度与 schema 版本（缩放轴退役不能顺手把材质导出也删了）。
 */
const N5_THEME_PACK_EXPORT_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(600);
  const internals = window.__TAURI_INTERNALS__;
  if (!internals || typeof internals.invoke !== 'function') {
    return { ok: false, detail: '浏览器预览缺少 __TAURI_INTERNALS__，无法拦截导出命令' };
  }
  const original = internals.invoke;
  let captured = null;
  internals.invoke = async (cmd, args, options) => {
    if (cmd === 'export_theme_pack') captured = args;
    return original(cmd, args, options);
  };
  const button = [...document.querySelectorAll('.settings-actions button')]
    .find((el) => (el.textContent ?? '').includes('导出当前外观'));
  if (!button) {
    internals.invoke = original;
    return { ok: false, detail: '找不到「导出当前外观」按钮' };
  }
  button.click();
  await sleep(1000);
  internals.invoke = original;
  if (!captured) {
    return { ok: false, detail: '点击导出后没有调用 export_theme_pack 命令' };
  }
  let manifest = null;
  try {
    manifest = JSON.parse(captured.manifestJson);
  } catch {
    problems.push('导出的 theme.json 不是合法 JSON');
  }
  if (manifest) {
    if (manifest.schemaVersion !== 1) problems.push('导出清单 schemaVersion 不是 1：' + manifest.schemaVersion);
    const vars = manifest.vars ?? {};
    for (const name of ['--ds-radius-scale', '--ds-density', '--ds-font-scale']) {
      if (Object.prototype.hasOwnProperty.call(vars, name)) {
        problems.push('导出清单仍包含已退役缩放轴变量：' + name);
      }
    }
    if (!Object.prototype.hasOwnProperty.call(vars, '--ds-mica-blur')) {
      problems.push('导出清单缺少材质强度变量 --ds-mica-blur');
    }
    for (const name of Object.keys(vars)) {
      if (!name.startsWith('--ds-')) problems.push('导出清单出现非 --ds-* 变量：' + name);
    }
  }
  const snackbar = document.querySelector('.snackbar-host')?.textContent ?? '';
  if (!snackbar.includes('已导出')) problems.push('导出成功后没有「已导出」提示');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('导出当前外观：theme.json schemaVersion 1、含 --ds-mica-blur、'
        + '不含 --ds-radius-scale/--ds-density/--ds-font-scale，保存后提示「已导出」'),
  };
`;

/**
 * N5 · 字体选择：下拉里是「系统默认 + 系统字体（或降级检测到的常见字体）」，
 * 预览区按 400/500/600 三档安全字重显示，选中后写 `--ds-font-ui` 且预览即时生效。
 *
 * 浏览器预览没有 Tauri 命令 → 走「常见字体检测」降级；这条断言同时验证
 * **降级不阻塞**：状态行必须说明来源，绝不弹错。
 */
const N5_FONT_SELECTION_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(800);
  const card = document.querySelector('.font-card');
  if (!card) return { ok: false, detail: '外观分区缺少字体卡片 .font-card' };
  const select = card.querySelector('select');
  if (!select) return { ok: false, detail: '字体卡片里没有下拉选择器' };

  const options = [...select.options];
  if (options.length < 2) {
    problems.push('字体下拉只有 ' + options.length + ' 项（应含系统默认 + 枚举/检测到的字体）');
  }
  if ((options[0]?.textContent ?? '').trim() !== '系统默认') {
    problems.push('字体下拉第一项不是「系统默认」：' + (options[0]?.textContent ?? '').trim());
  }

  // 预览：三档安全字重，每行都有文字
  const rows = [...card.querySelectorAll('.font-preview-row')];
  if (rows.length !== 3) problems.push('字体预览应为 3 行（400/500/600），实际 ' + rows.length);
  const weights = [...card.querySelectorAll('.font-preview-text')]
    .map((el) => getComputedStyle(el).fontWeight);
  for (const weight of ['400', '500', '600']) {
    if (!weights.includes(weight)) problems.push('字体预览缺少字重 ' + weight + '（安全字重 400/500/600）');
  }
  const previewTexts = [...card.querySelectorAll('.font-preview-text')]
    .map((el) => (el.textContent ?? '').trim());
  if (previewTexts.some((text) => !text)) problems.push('字体预览有空白行');

  // 状态行：说明枚举来源（真机 = 已枚举；浏览器预览 = 已检测常见字体）
  const status = (card.querySelector('.font-meta [role="status"]')?.textContent ?? '').trim();
  if (!/(枚举|检测|系统默认)/.test(status)) {
    problems.push('字体状态行没有说明枚举/降级来源：' + status);
  }
  if (card.textContent && !card.textContent.includes('400')) {
    problems.push('字体卡片缺少安全字重说明（400 / 500 / 600）');
  }

  // 选中第二项 → 写 --ds-font-ui + 预览即时换字体
  if (options.length >= 2) {
    const target = options[1];
    const family = target.value;
    select.value = family;
    select.dispatchEvent(new Event('change', { bubbles: true }));
    await sleep(400);
    const applied = document.documentElement.style.getPropertyValue('--ds-font-ui').trim();
    if (!applied) {
      problems.push('选择字体后没有写入 --ds-font-ui');
    } else {
      const wanted = family.match(/^"([^"]+)"/)?.[1] ?? family;
      if (!applied.includes(wanted)) {
        problems.push('--ds-font-ui 与所选字体不一致：' + applied);
      }
      const previewFont = getComputedStyle(card.querySelector('.font-preview-text')).fontFamily;
      if (!previewFont.includes(wanted)) {
        problems.push('预览区没有即时应用所选字体：' + previewFont);
      }
    }
    // 复位到系统默认，避免污染后续断言
    select.value = '';
    select.dispatchEvent(new Event('change', { bubbles: true }));
    await sleep(250);
    if (document.documentElement.style.getPropertyValue('--ds-font-ui').trim() !== '') {
      problems.push('复位到系统默认后 --ds-font-ui 仍有内联覆盖');
    }
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('字体选择：下拉 ' + options.length + ' 项（首项系统默认 / 演示 3 行安全字重 400·500·600）；'
        + '选择后写 --ds-font-ui 且预览即时生效，复位后无残留；状态行 = ' + status),
  };
`;

/**
 * N5 · 窄窗 960×620：设置页外观分区（缩放轴移除后）必须无横向溢出。
 * 直接按元素右边界量，避免 `overflow: hidden` 把溢出藏起来。
 */
const N5_SETTINGS_NARROW_CHECK = `
  const problems = [];
  const root = document.documentElement;
  if (root.scrollWidth > root.clientWidth + 1) {
    problems.push('960×620 下文档横向溢出 ' + (root.scrollWidth - root.clientWidth) + 'px');
  }
  const page = document.querySelector('.ds-page');
  if (page && page.scrollWidth > page.clientWidth + 1) {
    problems.push('设置页滚动区横向溢出 ' + (page.scrollWidth - page.clientWidth) + 'px');
  }
  const grid = document.querySelector('.settings-grid');
  if (grid && grid.scrollWidth > grid.clientWidth + 1) {
    problems.push('设置卡网格横向溢出 ' + (grid.scrollWidth - grid.clientWidth) + 'px');
  }
  const limit = (page ?? root).getBoundingClientRect().right + 1;
  for (const card of document.querySelectorAll('.settings-grid > *')) {
    const rect = card.getBoundingClientRect();
    if (rect.width > 0 && rect.right > limit) {
      problems.push('960×620 下卡片超出内容区：' + String(card.className).slice(0, 40));
    }
  }
  for (const row of document.querySelectorAll('.theme-pack-row')) {
    if (row.scrollWidth > row.clientWidth + 1) {
      problems.push('主题包行横向溢出 ' + (row.scrollWidth - row.clientWidth) + 'px：' + (row.dataset.packId ?? '?'));
    }
  }
  const fontCard = document.querySelector('.font-card');
  if (fontCard && fontCard.scrollWidth > fontCard.clientWidth + 1) {
    problems.push('字体卡片横向溢出 ' + (fontCard.scrollWidth - fontCard.clientWidth) + 'px');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '960×620 设置页外观分区无横向溢出：文档 / 滚动区 / 卡片网格 / 主题包行 / 字体卡片均在内容区内',
  };
`;

/**
 * N5 · 字体卡片英文态：预览样例、字重标签都必须是英文文案（不得硬编码中文），
 * 字体名本身是专有名词不算残留。这是对 `enResidueCheck` 的**针对性加强**：
 * 英文残留断言只扫整页，这里把新增的 N5 卡片单独钉住，定位更直接。
 */
const N5_FONT_EN_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(800);
  const card = document.querySelector('.font-card');
  if (!card) return { ok: false, detail: 'EN 模式缺少字体卡片 .font-card' };
  const CJK = /[\\u3000-\\u303f\\u3400-\\u9fff\\uff00-\\uffef]+/;
  const samples = [...card.querySelectorAll('.font-preview-text')]
    .map((el) => (el.textContent ?? '').trim());
  if (samples.length !== 3) problems.push('EN 字体预览应为 3 行，实际 ' + samples.length);
  for (const sample of samples) {
    if (CJK.test(sample)) problems.push('EN 字体预览样例仍是中文：' + sample.slice(0, 20));
  }
  const tags = [...card.querySelectorAll('.font-preview-tag')]
    .map((el) => (el.textContent ?? '').trim());
  for (const tag of tags) {
    if (CJK.test(tag)) problems.push('EN 字重标签仍是中文：' + tag.slice(0, 20));
  }
  const select = card.querySelector('select');
  if (!select) problems.push('EN 字体卡片缺少下拉');
  else if ((select.options[0]?.textContent ?? '').trim() !== 'System default') {
    problems.push('EN 字体下拉首项不是 System default：' + (select.options[0]?.textContent ?? '').trim());
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('EN 字体卡片：三行预览样例/字重标签全英文，下拉首项 System default，无硬编码中文'),
  };
`;

const CASES = [
  // -------------------------------------------------------------------------
  //  M6b · 首次引导（必须放最前：浏览器 profile 全新 → 首次启动必然出现引导；
  //  走完三步后完成状态落盘，后续页面的功能断言不再被引导层挡住）
  // -------------------------------------------------------------------------
  {
    page: "home",
    name: "首次引导（欢迎 → 条款 → 自检）",
    checks: [
      { label: "引导欢迎步与主界面锁定", script: ONBOARDING_WELCOME_CHECK },
      { label: "条款未滚动：禁用 + 原因 + 提示 + 进度条", script: ONBOARDING_TERMS_LOCKED_CHECK },
      { label: "一键滚到底后可同意", script: ONBOARDING_SCROLL_ACCEPT_CHECK },
      { label: "环境自检可达且完成落盘", script: ONBOARDING_SELFCHECK_FINISH_CHECK },
    ],
  },
  {
    page: "instances",
    name: "实例页",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "实例图标", script: INSTANCES_CHECK },
      { label: "行内操作与单选当前", script: INSTANCE_ROW_ACTIONS_CHECK },
      { label: "实例抽屉", script: INSTANCE_DRAWER_CHECK },
      { label: "模组检查", script: MOD_SCAN_CHECK },
      { label: "导出整合包", script: EXPORT_MODPACK_CHECK },
      { label: "右键操作菜单", script: INSTANCE_CONTEXT_MENU_CHECK },
      { label: "游戏目录切换", script: INSTANCE_DIRS_CHECK },
      { label: "双击启动", script: INSTANCE_DOUBLE_CLICK_CHECK },
      { label: "页面骨架", script: SHELL_CHECK },
      { label: "图标尺寸", script: ICON_CHECK },
    ],
  },
  {
    page: "instances",
    name: "实例页 · 识别问题",
    checks: [{ label: "识别问题徽标与抽屉", script: INSTANCE_SCAN_DRAWER_CHECK }],
  },
  {
    page: "instances",
    name: "实例页 · 缺失与独立实例",
    checks: [
      { label: "缺失标记与移除配置", script: INSTANCE_MISSING_CHECK },
      { label: "纯扫描条目转独立实例", script: INSTANCE_CONVERT_CHECK },
    ],
  },
  {
    page: "instances",
    query: "instances=0",
    name: "实例页 · 空态",
    checks: [{ label: "空态整块可点", script: INSTANCE_EMPTY_CHECK }],
  },
  {
    page: "instances",
    query: "instances=1000",
    name: "实例页 · 1000 条虚拟化",
    checks: [{ label: "1000 条只渲染视口", script: INSTANCE_VIRTUALIZATION_CHECK }],
  },
  {
    page: "accounts",
    name: "账户页",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "2D 平面头像", script: AVATAR_CHECK },
      { label: "微软登录向导", script: ACCOUNTS_MSA_CHECK },
      { label: "微软登录：内置已批准 AppID（无自建步骤）", script: ACCOUNTS_MSA_BUILTIN_CHECK },
      { label: "微软登录：自定义客户端 ID 折叠高级项", script: ACCOUNTS_MSA_CUSTOM_CHECK },
      { label: "微软登录：无需配置即可开始", script: ACCOUNTS_MSA_START_CHECK },
      { label: "微软登录：设备码流程保持可用", script: ACCOUNTS_MSA_DEVICECODE_CHECK },
      { label: "对话框输入", script: DIALOG_INPUT_CHECK },
      { label: "页面骨架", script: SHELL_CHECK },
      { label: "卡片规格", script: CARD_CHECK },
      { label: "对话框规格", script: DIALOG_CHECK },
      { label: "图标尺寸", script: ICON_CHECK },
    ],
  },
  {
    page: "install",
    name: "安装页",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "安装页结构", script: INSTALL_PAGE_CHECK },
      { label: "页面骨架", script: SHELL_CHECK },
      { label: "卡片规格", script: CARD_CHECK },
      { label: "图标尺寸", script: ICON_CHECK },
    ],
  },
  {
    page: "download",
    name: "下载页",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "4 个页签（光影后置）", script: DOWNLOAD_TABS_CHECK },
      { label: "游戏页就地安装配置", script: DOWNLOAD_INLINE_INSTALL_CHECK },
      { label: "考古视图", script: ARCHAEOLOGY_CHECK },
      { label: "版本列表滚动", script: VERSION_SCROLL_CHECK },
      { label: "内容浏览", script: CONTENT_BROWSER_CHECK },
      { label: "输入框规格", script: INPUT_CHECK },
      { label: "130% 字号不溢出", script: FONT_SCALE_CHECK },
      { label: "页面骨架", script: SHELL_CHECK },
      { label: "字号阶梯", script: FONT_STEPS_CHECK },
      { label: "数字等宽", script: TABULAR_CHECK },
      { label: "图标尺寸", script: ICON_CHECK },
    ],
  },
  {
    page: "download",
    name: "下载页 · 已安装行启动",
    checks: [{ label: "已安装版本行给启动", script: DOWNLOAD_INSTALLED_LAUNCH_CHECK }],
  },
  // -------------------------------------------------------------------------
  //  下载清单的加载体验（task-20）：慢网络分级提示 / 失败可操作 / 缓存命中可见
  // -------------------------------------------------------------------------
  {
    page: "download",
    query: "versionsCache=1",
    name: "下载清单 · 缓存命中",
    checks: [{ label: "缓存标记与刷新按钮（force 生效）", script: DOWNLOAD_CACHE_MARKER_CHECK }],
  },
  {
    page: "download",
    query: "versionsFail=1",
    name: "下载清单 · 失败可操作",
    checks: [{ label: "错误态含重试/切换源/打开日志", script: DOWNLOAD_ERROR_ACTIONS_CHECK }],
  },
  {
    page: "download",
    query: "versionsSlow=12000",
    name: "下载清单 · 分级加载提示",
    checks: [{ label: ">1.2s / >8s 分级加载提示", script: DOWNLOAD_LOADING_TIERS_CHECK }],
  },
  {
    page: "install",
    query: "loadersEmpty=1",
    name: "安装页 · 加载器空列表",
    checks: [{ label: "空列表文案与禁用态", script: INSTALL_LOADER_EMPTY_CHECK }],
  },
  {
    page: "settings",
    name: "设置页",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "能力展示框已移除", script: SETTINGS_CAPABILITY_REMOVED_CHECK },
      { label: "选项布局", script: SETTINGS_CHECK },
      { label: "新实例默认值", script: INSTANCE_DEFAULTS_CHECK },
      { label: "游戏目录", script: GAME_DIRS_CHECK },
      { label: "出站代理", script: PROXY_SETTINGS_CHECK },
      { label: "Java 运行时", script: JAVA_TAB_CHECK },
      { label: "文案密度", script: COPY_DENSITY_CHECK },
      { label: "输入框可输入", script: INPUT_WORKING_CHECK },
      { label: "页面骨架", script: SHELL_CHECK },
      { label: "卡片规格", script: CARD_CHECK },
      { label: "圆角集合", script: RADIUS_CHECK },
      { label: "字号阶梯", script: FONT_STEPS_CHECK },
      { label: "图标尺寸", script: ICON_CHECK },
      { label: "关于入口唯一", script: ABOUT_ENTRY_CHECK },
    ],
  },
  {
    page: "settings",
    query: "tab=java",
    name: "设置深链",
    checks: [{ label: "旧深链兼容", script: SETTINGS_DEEPLINK_CHECK }],
  },
  {
    page: "home",
    name: "主页布局",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "2D 平面头像", script: AVATAR_CHECK },
      { label: "账户入口唯一", script: ACCOUNT_CAPSULE_CHECK },
      { label: "标题栏无账户胶囊", script: TITLEBAR_NO_ACCOUNT_CHECK },
      { label: "侧栏账户卡", script: SIDEBAR_ACCOUNT_CHECK },
      { label: "右键账户切换菜单", script: SIDEBAR_ACCOUNT_MENU_CHECK },
      { label: "皮肤渲染回归", script: SKIN_RENDER_CHECK },
      { label: "设计令牌一致", script: TOKEN_CHECK },
      { label: "页面骨架", script: SHELL_CHECK },
      { label: "卡片规格", script: CARD_CHECK },
      { label: "圆角集合", script: RADIUS_CHECK },
      { label: "对比度令牌", script: CONTRAST_CHECK },
      { label: "间距 4 倍数", script: SPACING_CHECK },
      { label: "数字等宽", script: TABULAR_CHECK },
      { label: "图标尺寸", script: ICON_CHECK },
      { label: "一级导航 4 项", script: NAV_IA_CHECK },
      { label: "当前实例卡 64px", script: HOME_CURRENT_CARD_CHECK },
      // 注意：「行内操作」会点「设置」跳到实例页并开抽屉，必须放在本页只读断言之后
      { label: "行内操作", script: HOME_ROW_ACTIONS_CHECK },
      { label: "账户卡点击进账户页", script: SIDEBAR_ACCOUNT_CLICK_CHECK },
    ],
  },
  {
    page: "home",
    name: "主页 · 实例切换",
    checks: [{ label: "点当前实例卡切换实例", script: HOME_SWITCH_CHECK }],
  },
  {
    page: "home",
    name: "主页 · 启动右键菜单",
    checks: [{ label: "大号启动按钮 + 右键启动/快速启动", script: HOME_LAUNCH_MENU_CHECK }],
  },
  {
    page: "home",
    query: "accounts=none",
    name: "侧栏 · 未登录",
    checks: [
      { label: "未登录账户卡", script: SIDEBAR_ACCOUNT_EMPTY_CHECK },
    ],
  },
  {
    page: "home",
    name: "代表性路径点击深度",
    checks: [{ label: "代表性路径点击深度 ≤2", script: CLICK_DEPTH_CHECK }],
  },
  {
    page: "home",
    query: "crash=1",
    name: "游戏意外退出",
    checks: [{ label: "排查面板", script: EXIT_REPORT_CHECK }],
  },
  {
    page: "home",
    query: "fail=1",
    name: "启动失败（不弹崩溃面板）",
    checks: [{ label: "启动失败提示", script: LAUNCH_FAILED_CHECK }],
  },
  {
    page: "crash",
    name: "崩溃诊断页",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "结论可执行", script: CRASH_CHECK },
      { label: "页面骨架", script: SHELL_CHECK },
    ],
  },
  {
    page: "terms",
    name: "服务条款页",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "条款内容", script: TERMS_CHECK },
      { label: "页面骨架", script: SHELL_CHECK },
    ],
  },
  {
    page: "about",
    name: "关于页",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "关于页内容", script: ABOUT_CHECK },
      { label: "卡片令牌", script: ABOUT_TOKEN_CHECK },
      { label: "许可全文", script: ABOUT_LICENSE_CHECK },
      { label: "页面骨架", script: SHELL_CHECK },
      { label: "卡片规格", script: CARD_CHECK },
      { label: "图标尺寸", script: ICON_CHECK },
    ],
  },
  {
    page: "settings",
    query: "anchor=about",
    name: "重新查看引导入口",
    checks: [{ label: "设置→关于可重新查看引导", script: ONBOARDING_REPLAY_CHECK }],
  },
  {
    page: "settings",
    name: "语言切换（中 → 英 → 中）",
    checks: [{ label: "语言切换即时生效", script: LANGUAGE_SWITCH_CHECK }],
  },
  // -------------------------------------------------------------------------
  //  EN 模式：同一套页面切到英文后，正文 + 可访问性属性里不得残留中文（M4）
  // -------------------------------------------------------------------------
  ...[
    ["home", "主页"],
    ["instances", "实例页"],
    ["download", "下载页"],
    ["install", "安装页"],
    ["settings", "设置页"],
    ["accounts", "账户页"],
    ["crash", "崩溃诊断页"],
    ["terms", "服务条款页"],
    ["about", "关于页"],
    ].map(([page, name]) => ({
      page,
      name: `${name} · EN`,
      lang: EN_LANG,
      checks: [
        { label: "EN 无中文残留", script: enResidueCheck(name) },
        { label: "无横向溢出", script: COMMON },
      ],
    })),
  // M6b · 引导的英文文案（已完成状态下用 ?onboarding=1 打开 replay 欢迎步）
  {
    page: "home",
    query: "onboarding=1",
    lang: EN_LANG,
    name: "首次引导 · EN",
    checks: [{ label: "EN 引导文案无中文残留", script: ONBOARDING_EN_CHECK }],
  },
  {
    page: "home",
    lang: EN_LANG,
    name: "连点 Logo 彩蛋 · EN",
    checks: [{ label: "彩蛋面板 EN 文案无中文残留", script: LOGO_EASTER_EGG_EN_CHECK }],
  },
  // -------------------------------------------------------------------------
  //  M5 · 个性化与外观资源包（放在最后：会改外观设置，且自己负责复位）
  // -------------------------------------------------------------------------
  {
    page: "settings",
    query: "anchor=look",
    lang: EN_LANG,
    name: "外观 · N5 字体（EN）",
    checks: [{ label: "EN 字体卡片文案与预览样例", script: N5_FONT_EN_CHECK }],
  },
  {
    page: "settings",
    query: "anchor=look",
    name: "外观个性化 · N5 收敛",
    checks: [
      { label: "外观设置项", script: APPEARANCE_CHECK },
      { label: "缩放轴三控件已移除", script: N5_SCALE_AXIS_REMOVED_CHECK },
      { label: "主题包管理（预览/作者/启用/删除/导入/导出）", script: N5_THEME_PACK_MANAGEMENT_CHECK },
      { label: "导出当前外观不含缩放轴", script: N5_THEME_PACK_EXPORT_CHECK },
      { label: "字体选择（系统枚举/降级 + 安全字重预览）", script: N5_FONT_SELECTION_CHECK },
    ],
  },
  {
    page: "settings",
    query: "anchor=look",
    name: "外观包 · 旧包退役缩放轴兼容",
    checks: [
      { label: "旧包缩放轴被忽略但非静默（启用结果给说明）", script: N5_RETIRED_AXIS_NOTICE_CHECK },
    ],
  },
  {
    page: "settings",
    query: "themePack=invalid",
    name: "外观包非法导入",
    checks: [{ label: "非法包被拒且提示具体原因", script: THEME_PACK_REJECT_CHECK }],
  },
  {
    page: "settings",
    query: "anchor=look",
    name: "换背景换主题后的对比度",
    checks: [{ label: "换背景/主题后对比度达标", script: THEME_CONTRAST_CHECK }],
  },
  {
    page: "settings",
    query: "anchor=look",
    name: "性能模式",
    checks: [{ label: "性能模式关闭模糊与动效", script: PERFORMANCE_MODE_CHECK }],
  },
  // -------------------------------------------------------------------------
  //  M7 · 彩蛋（可关）与品牌许可（放在最后：会短暂改彩蛋开关，自己负责恢复）
  // -------------------------------------------------------------------------
  {
    page: "settings",
    query: "anchor=look",
    name: "彩蛋开关",
    checks: [{ label: "彩蛋开关存在且可关（关后连点 Logo 不触发）", script: EASTER_EGG_SWITCH_CHECK }],
  },
  {
    page: "home",
    name: "连点 Logo 彩蛋",
    checks: [{ label: "连点 Logo 5 次出现枝杈生长彩蛋", script: LOGO_EASTER_EGG_CHECK }],
  },
  {
    page: "about",
    name: "品牌许可与彩蛋",
    checks: [
      { label: "关于页品牌 ARR 声明可见", script: ABOUT_BRAND_LICENSE_CHECK },
      { label: "长按版本号 3 秒出现构建彩蛋", script: ABOUT_BUILD_EASTER_EGG_CHECK },
      { label: "进度 100% 分支闪一次（复用 DendriteSignal）", script: PROGRESS_FLASH_CHECK },
    ],
  },
];

async function main() {
  let failures = 0;
  let assertions = 0;

  const report = (label, ok, detail) => {
    assertions++;
    if (ok) {
      console.log(`[PASS] ${label}：${detail}`);
    } else {
      failures++;
      console.log(`[FAIL] ${label}：${detail}`);
    }
  };

  const runCheck = async (session, label, script) => {
    try {
      const result = await session.evaluate(script);
      report(label, Boolean(result?.ok), result?.detail ?? "无返回");
    } catch (error) {
      report(label, false, `执行出错 ${error.message}`);
    }
  };

  // ---------------------------------------------------------------------------
  //  静态断言（不依赖浏览器）
  // ---------------------------------------------------------------------------
  const driftProblems = await licenseDriftProblems();
  report("许可文本副本", driftProblems.length === 0,
    driftProblems.join("；") || "ui/src/assets/licenses/AGPL-3.0.txt 与根 LICENSE 一致");

  const legacyProblems = await legacyTokenProblems();
  report("旧令牌零残留", legacyProblems.length === 0,
    legacyProblems.join("；") || "index.css 与 styles/** 中 --md-* / --ui-* / --gap-* / --shape-* 引用为 0（全站只认 --ds-*）");

  // M5：外观包 schema（前端规则）与内置背景预算 —— 静态可复现，不依赖浏览器
  const themeManifestIssues = await themeManifestProblems();
  report("外观包 schema 校验（静态）", themeManifestIssues.length === 0,
    themeManifestIssues.join("；") ||
    "theme.json 校验：合法清单通过；缺字段/schemaVersion/变量白名单/颜色值/路径穿越/资源类型/资源缺失/超长 name 各自给出具体 code 与原因");

  const themeBackgroundIssues = await themeBackgroundProblems();
  report("内置背景 CSS/SVG 生成（静态）", themeBackgroundIssues.length === 0,
    themeBackgroundIssues.join("；") ||
    "6 张内置背景全部由 CSS/SVG 生成：深浅两套均可渲染、单张 < 2 KB、无外部图片 URL");

  // M7：品牌 ARR 许可三处一致 + LICENSE 本体未被改动 + 应用内政策副本无漂移
  const brandLicenseIssues = await brandLicenseProblems();
  report("品牌许可落地（静态）", brandLicenseIssues.length === 0,
    brandLicenseIssues.join("；") ||
    "BRAND.md / TRADEMARKS.md / README 一致声明「代码 AGPL-3.0；品牌资产 All Rights Reserved」；LICENSE 仍是 AGPL-3.0 全文；ui/src/assets/brand 内副本无漂移");

  // N5：缩放轴退役（源码层）+ 系统字体枚举的安全边界
  const scaleAxisIssues = await n5ScaleAxisProblems();
  report("缩放轴移除（静态）", scaleAxisIssues.length === 0,
    scaleAxisIssues.join("；") ||
    "Appearance 覆盖轴 / applyAppearance / Settings 外观分区 / i18n 均不含 fontScale·density·shapeScale；存储迁移 v4→v5；tokens.css 三条缩放令牌默认值仍为 1");

  const fontCommandIssues = await fontCommandProblems();
  report("字体枚举与安全字重（静态）", fontCommandIssues.length === 0,
    fontCommandIssues.join("；") ||
    "themes/fonts.ts 锁定安全字重 400/500/600 + 字体值白名单 + 常见字体降级；api.ts 封装 list_system_fonts；Rust 命令读注册表并已注册");

  // ---------------------------------------------------------------------------
  //  浏览器断言：11 个页面状态 × 功能断言 + 新设计系统断言
  // ---------------------------------------------------------------------------
  // 只结束本次自检自己启动的浏览器进程树，并删除本次临时 profile。
  // ⚠️ 绝不要用 `Get-Process msedge | Stop-Process -Force` / `taskkill /F /IM msedge.exe`：
  //    那会把用户正在用的 Edge 一起杀掉（事故取证见 docs/design/EDGE-STABILITY.md）。
  async function killOwnBrowser(target) {
    if (!target?.pid || target.exitCode !== null) return;
    await new Promise((resolve) => {
      const killer = spawn("taskkill", ["/PID", String(target.pid), "/T", "/F"], { stdio: "ignore" });
      killer.on("exit", resolve);
      killer.on("error", resolve);
    });
    for (let i = 0; i < 25 && target.exitCode === null; i += 1) await sleep(150);
  }
  async function removeOwnProfile(dir) {
    for (let i = 0; i < 25; i += 1) {
      try {
        await rm(dir, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
      } catch {
        /* 文件锁未释放，稍后重试 */
      }
      const exists = await stat(dir).then(() => true).catch(() => false);
      if (!exists) return;
      await sleep(200);
    }
    console.warn(
      `[ui-check] 临时 profile 未完全删除，可运行 scripts/clean-edge-sessions.ps1 清理：${dir}`,
    );
  }

  const browser = findBrowser();
  const profile = path.join(process.env.TEMP || ".", `dendrite-check-${Date.now()}`);
  const child = spawn(
    browser,
    [
      "--headless=new",
      "--disable-gpu",
      "--no-sandbox",
      "--hide-scrollbars",
      // 稳定性：少起子进程、不联网自检、不写崩溃转储（避免残留与随机退出）
      "--disable-dev-shm-usage",
      "--no-first-run",
      "--no-default-browser-check",
      "--disable-background-networking",
      "--disable-component-update",
      "--disable-breakpad",
      // 时序类断言（下载分级提示 / 抽屉与引导的退出态 / 进度信号）依赖 rAF 与
      // 页面定时器。Windows 上浏览器窗若被判定「被遮挡/后台」，Chromium 会把
      // 页面标成 hidden（rAF 停、定时器节流），这些断言会假失败——真实 UI 不受影响。
      // 这里关掉遮挡计算与后台化，保证自检可复现。
      "--disable-features=CalculateNativeWinOcclusion",
      "--disable-backgrounding-occluded-windows",
      "--disable-renderer-backgrounding",
      "--disable-background-timer-throttling",
      `--remote-debugging-port=${PORT}`,
      `--user-data-dir=${profile}`,
      `--window-size=${WIDTH},${HEIGHT}`,
      "about:blank",
    ],
    { stdio: "ignore" },
  );

  try {
    await waitForDevTools();
    const target = await waitForPageTarget();
    const session = await Session.open(target.webSocketDebuggerUrl);
    await session.send("Page.enable");
    await session.send("Runtime.enable");
    await session.send("Network.enable");
    // 无头窗口没有真实焦点：显式模拟「页面聚焦」，:focus / 输入框断言才稳定。
    await session.send("Emulation.setFocusEmulationEnabled", { enabled: true });
    await session.send("Page.bringToFront");
    await session.send("Emulation.setDeviceMetricsOverride", {
      width: WIDTH,
      height: HEIGHT,
      deviceScaleFactor: 1,
      mobile: false,
    });

    for (const item of CASES) {
      const consoleBase = session.consoleErrors.length;
      const lang = item.lang ?? DEFAULT_LANG;
      const query = item.query ? `&${item.query}` : "";
      await session.send("Page.bringToFront");
      await session.send("Page.navigate", { url: `${BASE}/?page=${item.page}${query}&lang=${lang}` });
      await sleep(1500);
      console.log(`\n[${item.name}] ?page=${item.page}${query}&lang=${lang}`);
      for (const check of item.checks) await runCheck(session, check.label, check.script);

      // 每页单独看控制台：新页面加载 + 交互过程中不得出现 console.error / 未捕获异常
      const pageErrors = session.consoleErrors.slice(consoleBase);
      report("无控制台错误", pageErrors.length === 0,
        pageErrors.length === 0
          ? "本页无 console.error / 未捕获异常"
          : `${pageErrors.length} 条：` + pageErrors
            .map((line) => String(line).split("\n")[0])
            .slice(0, 3)
            .join(" | "));
    }

    // -------------------------------------------------------------------------
    //  动效：默认时长集合 + prefers-reduced-motion 归零
    // -------------------------------------------------------------------------
    console.log("\n[动效] ?page=home");
    await session.send("Page.navigate", { url: `${BASE}/?page=home&lang=${DEFAULT_LANG}` });
    await sleep(1500);
    await runCheck(session, "动效时长集合", MOTION_CHECK);
    await session.send("Emulation.setEmulatedMedia", {
      features: [{ name: "prefers-reduced-motion", value: "reduce" }],
    });
    await sleep(400);
    await runCheck(session, "减少动效归零", REDUCED_MOTION_CHECK);
    await session.send("Emulation.setEmulatedMedia", { features: [] });

    // -------------------------------------------------------------------------
    //  窄窗口（960×620）折叠：侧栏 64，账户卡只留 40×40 头像
    //  窗口尺寸变化走真实 matchMedia 监听（App 的 useNarrowWindow），不是 CSS 假折叠。
    // -------------------------------------------------------------------------
    console.log("\n[窄窗折叠] ?page=home 960×620");
    await session.send("Emulation.setDeviceMetricsOverride", {
      width: 960,
      height: 620,
      deviceScaleFactor: 1,
      mobile: false,
    });
    await session.send("Page.navigate", { url: `${BASE}/?page=home&lang=${DEFAULT_LANG}` });
    await sleep(1800);
    await runCheck(session, "960×620 折叠侧栏只留头像", SIDEBAR_COLLAPSE_CHECK);
    // N5：缩放轴移除后，设置页外观分区在 960×620 也不得横向溢出
    console.log("\n[窄窗 · 设置外观] ?page=settings&anchor=look 960×620");
    await session.send("Page.navigate", {
      url: `${BASE}/?page=settings&anchor=look&lang=${DEFAULT_LANG}`,
    });
    await sleep(1800);
    await runCheck(session, "960×620 设置外观无横向溢出", N5_SETTINGS_NARROW_CHECK);
    // 恢复标准视口，避免影响后续「全站控制台 / 404」的收尾读数
    await session.send("Emulation.setDeviceMetricsOverride", {
      width: WIDTH,
      height: HEIGHT,
      deviceScaleFactor: 1,
      mobile: false,
    });

    // -------------------------------------------------------------------------
    //  N5 · v4 → v5 存储迁移：在导航前注入一份**带退役缩放轴字段**的 v4 数据，
    //  并清掉 v5（否则 loadAppearance 会先读 v5）。迁移必须：
    //    · 保留 scheme / seed / motion / acrylic（其它字段照常）；
    //    · 丢弃 fontScale / density / shapeScale（不报错、不写回）；
    //    · 令牌 --ds-font-scale 等仍是 1，字体迁移到新栈（空串默认）。
    // -------------------------------------------------------------------------
    console.log("\n[v4 → v5 外观存储迁移] ?page=settings&anchor=look");
    const seedLegacy = `
      try {
        localStorage.removeItem('dendrite.appearance.v5');
        localStorage.setItem('dendrite.appearance.v4', JSON.stringify({
          scheme: 'light',
          seed: '#7F85F5',
          backgroundType: 'none',
          micaBlur: 12,
          acrylic: false,
          elevation: false,
          motion: 'reduced',
          navStyle: 'compact',
          brandEffect: 'none',
          easterEggs: 'off',
          fontFamily: '"Microsoft YaHei UI", "Microsoft YaHei", sans-serif',
          fontScale: 1.2,
          density: 'compact',
          shapeScale: 1.5,
          legacyGarbage: { whatever: true }
        }));
      } catch (error) {}
    `;
    const seedScript = await session.send("Page.addScriptToEvaluateOnNewDocument", {
      source: seedLegacy,
    });
    await session.send("Page.navigate", {
      url: `${BASE}/?page=settings&anchor=look&lang=${DEFAULT_LANG}`,
    });
    await sleep(2000);
    await runCheck(session, "v4 旧配置迁移到 v5（缩放轴字段丢弃、其它保留）", `
      const problems = [];
      const raw = localStorage.getItem('dendrite.appearance.v5');
      if (!raw) return { ok: false, detail: '迁移后没有写入 v5 存储' };
      let stored = null;
      try { stored = JSON.parse(raw); } catch { return { ok: false, detail: 'v5 存储不是合法 JSON' }; }
      for (const field of ['fontScale', 'density', 'shapeScale', 'legacyGarbage']) {
        if (Object.prototype.hasOwnProperty.call(stored, field)) {
          problems.push('迁移后仍保留字段：' + field);
        }
      }
      if (stored.scheme !== 'light') problems.push('明暗没有保留：' + stored.scheme);
      if (stored.seed !== '#7F85F5') problems.push('强调色种子没有保留：' + stored.seed);
      if (stored.motion !== 'reduced') problems.push('动效档位没有保留：' + stored.motion);
      if (stored.acrylic !== false) problems.push('Acrylic 开关没有保留：' + stored.acrylic);
      if (stored.navStyle !== 'compact') problems.push('导航样式没有保留：' + stored.navStyle);
      if (stored.easterEggs !== 'off') problems.push('彩蛋开关没有保留：' + stored.easterEggs);
      if (!String(stored.fontFamily ?? '').includes('Microsoft YaHei UI')) {
        problems.push('v4 字体栈没有归一化保留：' + stored.fontFamily);
      }
      const rootStyle = getComputedStyle(document.documentElement);
      for (const name of ['--ds-font-scale', '--ds-density', '--ds-radius-scale']) {
        const value = rootStyle.getPropertyValue(name).trim();
        if (value !== '1') problems.push(name + ' 迁移后不是令牌默认值 1：' + value);
      }
      if (document.documentElement.getAttribute('data-scheme') !== 'light') {
        problems.push('迁移后 data-scheme 不是 light：' + document.documentElement.getAttribute('data-scheme'));
      }
      return {
        ok: problems.length === 0,
        detail: problems.join('；') ||
          'v4 → v5：scheme/seed/motion/acrylic/navStyle/彩蛋 与字体栈均保留；fontScale/density/shapeScale 与未知字段被丢弃；三条缩放令牌仍为默认 1'
      };
    `);
    await session.send("Page.removeScriptToEvaluateOnNewDocument", {
      identifier: seedScript.identifier,
    });
    // 迁移用例改了外观（浅色 / compact 导航），清掉存储让后续控制台收尾从默认外观起步
    await session.evaluate(`
      try {
        localStorage.removeItem('dendrite.appearance.v5');
        localStorage.removeItem('dendrite.appearance.v4');
      } catch (error) {}
    `).catch(() => {});

    // -------------------------------------------------------------------------
    //  全站控制台 + 静态资源 404
    // -------------------------------------------------------------------------
    if (session.consoleErrors.length > 0) {
      failures++;
      assertions++;
      console.log(`\n[FAIL] 全站控制台报错 ${session.consoleErrors.length} 条：`);
      for (const line of session.consoleErrors.slice(0, 6)) {
        const flat = String(line).split("\n").slice(0, 3).join(" | ");
        console.log(`  · ${flat}`);
      }
    } else {
      report("全站控制台无报错", true, "11 个页面状态均无 console.error / 未捕获异常");
    }

    const httpErrors = session.networkErrors.filter((item) => item.status >= 400);
    report("静态资源无 404", httpErrors.length === 0,
      httpErrors.length === 0
        ? "全部脚本/样式/图片/字体请求均 2xx（Network.responseReceived 无 >=400）"
        : httpErrors.slice(0, 5).map((item) => `${item.status} ${item.type} ${item.url}`).join("；"));

    // 先请浏览器自己退出：Windows 上 child.kill() 杀不掉 Edge 的整棵进程树，
    // 残留的 headless 浏览器会继续占着调试端口，下一轮可能误连到**旧 profile**。
    try {
      await session.send("Browser.close");
    } catch {
      /* 浏览器可能已退出 */
    }
    session.socket.close();
  } finally {
    // 已发 Browser.close；仍存活才按记录的 PID 结束整树，随后删除本次 profile。
    await killOwnBrowser(child);
    await removeOwnProfile(profile);
  }

  console.log(
    failures === 0
      ? `\n=== UI 自检全部通过 ✔（断言 ${assertions} 条） ===`
      : `\n=== UI 自检失败项：${failures} / 断言 ${assertions} 条 ===`,
  );
  process.exit(failures === 0 ? 0 : 1);
}

main().catch((error) => {
  console.error(`UI 自检失败：${error.message}`);
  process.exit(1);
});
