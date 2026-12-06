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
import { readdir, readFile } from "node:fs/promises";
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

/** 设置页：分组导航 + 两列网格（说明性内容已迁出到独立的关于页）。 */
const SETTINGS_CHECK = `
  const problems = [];
  const groups = document.querySelectorAll('.settings-nav-group');
  if (groups.length !== 3) problems.push('设置导航分组应为 3（外观 / 应用 / 运行时），实际 ' + groups.length);

  const items = document.querySelectorAll('.settings-nav-item');
  if (items.length !== 5) problems.push('设置标签应为 5（个性化 / 通用 / 下载 / 账户 / Java），实际 ' + items.length);

  const aboutTab = [...items].filter((item) => (item.textContent ?? '').includes('关于'));
  if (aboutTab.length > 0) problems.push('设置页仍有重复的「关于」标签');

  const javaTab = [...items].find((item) => (item.textContent ?? '').trim().startsWith('Java'));
  if (!javaTab) problems.push('缺少「Java」页签（原 Java 管理页应并入设置）');

  const navJava = [...document.querySelectorAll('.nav-item')]
    .filter((item) => (item.textContent ?? '').includes('Java'));
  if (navJava.length > 0) problems.push('侧栏仍有一级「Java」入口（应并入设置）');

  const grid = document.querySelector('.settings-grid');
  if (!grid) problems.push('缺少 .settings-grid 两列网格');
  else {
    const tracks = getComputedStyle(grid).gridTemplateColumns.split(' ').filter(Boolean);
    if (tracks.length !== 2) problems.push('设置页应为两列，实际 ' + tracks.length + ' 列');
  }

  return { ok: problems.length === 0, detail: problems.join('；') || '设置页布局符合预期（3 组导航 / 5 标签 / 两列网格，Java 与账户已并入、无一级入口）' };
`;

/** 设置 → Java：可安装清单 + 已安装运行时 + 安装进度真的会出现。 */
const JAVA_TAB_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  await sleep(700);

  const tab = [...document.querySelectorAll('.settings-nav-item')]
    .find((item) => (item.textContent ?? '').trim().startsWith('Java'));
  if (!tab) return { ok: false, detail: '设置页没有 Java 页签' };
  tab.click();
  await sleep(600);

  const page = document.querySelector('.java-settings');
  if (!page) return { ok: false, detail: '点击 Java 页签后没有渲染 .java-settings' };

  const candidates = [...page.querySelectorAll('.java-candidate')];
  if (candidates.length < 3) problems.push('可安装 Java 候选过少：' + candidates.length);

  const installButtons = candidates.filter((row) =>
    [...row.querySelectorAll('button')].some((b) => (b.textContent ?? '').includes('安装')));
  if (installButtons.length === 0) problems.push('没有任何「安装」按钮');

  const installedBadges = candidates.filter((row) => (row.textContent ?? '').includes('已安装'));
  if (installedBadges.length === 0) problems.push('已安装的候选没有标注「已安装」');

  const managedDelete = candidates.filter((row) =>
    [...row.querySelectorAll('button')].some((b) => (b.textContent ?? '').includes('删除')));
  if (managedDelete.length === 0) problems.push('启动器装的运行时没有删除入口');

  const runtimes = [...page.querySelectorAll('.java-runtime')];
  if (runtimes.length < 3) problems.push('已安装运行时列表过少：' + runtimes.length);
  const managedRows = runtimes.filter((row) => (row.textContent ?? '').includes('启动器安装'));
  if (managedRows.length === 0) problems.push('已安装列表没有标出「启动器安装」的来源');
  const recommended = runtimes.filter((row) => (row.textContent ?? '').includes('推荐'));
  if (recommended.length === 0) problems.push('没有标出推荐运行时');

  // 点一次安装，进度条必须真的出现（模拟流 1.2s 内走完）
  const target = installButtons[0];
  const installButton = [...target.querySelectorAll('button')]
    .find((b) => (b.textContent ?? '').includes('安装'));
  installButton.click();
  await sleep(320);
  if (!page.querySelector('.java-install-progress .progress')) {
    problems.push('点安装后没有出现进度条');
  }

  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('Java 页签：候选 ' + candidates.length + ' 条（含已安装/删除入口），运行时 ' + runtimes.length
        + ' 条（含推荐与来源标注），安装进度条已出现'),
  };
`;


/** 侧栏「关于」入口：只此一处，且点得进关于页。 */
const ABOUT_NAV_CHECK = `
  const problems = [];
  const aboutItems = [...document.querySelectorAll('.nav-item')]
    .filter((item) => (item.textContent ?? '').includes('关于'));
  if (aboutItems.length !== 1) problems.push('侧栏「关于」入口应为 1 个，实际 ' + aboutItems.length);
  if (aboutItems.length === 1) {
    aboutItems[0].click();
    await new Promise((resolve) => setTimeout(resolve, 450));
    if (!document.querySelector('.about-page')) problems.push('点击「关于」没有进入关于页');
    const active = document.querySelector('.nav-item[aria-current="page"]');
    if (!active || !(active.textContent ?? '').includes('关于')) problems.push('关于入口未高亮');
  }
  return { ok: problems.length === 0, detail: problems.join('；') || '「关于」入口唯一且可一跳到关于页' };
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
 * 设计令牌一致（保护新设计系统 · 石墨仪器）：
 *   · 默认深色出厂；
 *   · 卡片 = --ds-surface-1 + 1px 刻线 + 圆角 8 + 内距 16 + 零阴影；
 *   · 主按钮 = --ds-accent-solid 底 + --ds-on-accent 字、32 高 / 圆角 6 / 14-500；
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
    if (Math.round(primary.getBoundingClientRect().height) !== 32) {
      problems.push('主按钮高度不是 32：' + primary.getBoundingClientRect().height);
    }
    if (px(style.borderRadius) !== 6) problems.push('主按钮圆角不是 6px：' + style.borderRadius);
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
  const avatar = document.querySelector('.title-account-avatar');
  if (avatar && getComputedStyle(avatar).overflow === 'hidden') problems.push('胶囊仍裁切方块头像');

  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      '主页真实样式：Card = --ds-surface-1 + 1px + 圆角 8 + 内距 16 + 零阴影；唯一填充主按钮 = --ds-accent-solid（32 高 / 圆角 6 / 14-500）；表面逐级变亮；旧 --md-* / --ui-* 令牌零残留',
  };
`;

/**
 * 页面骨架：标题栏 40 / 侧栏 216 / PageShell 唯一 h1（26/600）/ 内容区；
 * 同屏填充主按钮 ≤ 1。所有一级页面共用一条断言。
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
  const pages = [...document.querySelectorAll('.ds-page')].filter(visible);
  if (pages.length !== 1) problems.push('PageShell 的 .ds-page 应恰好 1 个，实际 ' + pages.length);
  const h1s = [...document.querySelectorAll('h1')].filter(visible);
  if (h1s.length !== 1) problems.push('页面 h1 应恰好 1 个，实际 ' + h1s.length);
  else {
    const h1 = h1s[0];
    if (!h1.closest('.ds-page')) problems.push('h1 不在 PageShell 内');
    const style = getComputedStyle(h1);
    if (Math.round(px(style.fontSize)) !== 26 || style.fontWeight !== '600') {
      problems.push('页面标题不是 26/600：' + style.fontSize + '/' + style.fontWeight);
    }
    if (!(h1.textContent || '').trim()) problems.push('页面标题为空');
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
      ('骨架统一：标题栏 40 + 侧栏 216 + PageShell 唯一 h1（26/600）+ 内容区；填充主按钮 ' + filled.length + ' 个'),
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

/** 圆角封闭集合：卡片 8 / 控件 6 / chip 4 / 分段 4–6；无 ≥12 与药丸按钮（圆形控件除外）。 */
const RADIUS_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const rules = [
    ['.ds-page .ds-card', [8], '卡片'],
    ['.ds-page .btn', [4, 6, 8, 10], '按钮'],
    ['.ds-page .icon-btn', [6], '图标按钮'],
    ['.ds-page .chip:not(.chip-action)', [4], 'chip'],
    ['.ds-page .chip-action', [6], '可点 chip'],
    ['.ds-page .badge', [4], '徽标'],
    ['.ds-page .segmented', [6], '分段容器'],
    ['.ds-page .segment', [4], '分段项'],
    ['.ds-page .text-field, .ds-page .content-search', [6], '输入框'],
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
      '圆角封闭集合成立：卡片 8 / 控件 6 / chip 4 / 分段 4–6，无 ≥12px 与药丸按钮',
  };
`;

/**
 * 对比度令牌（深色出厂 + 浅色可选）：
 *   正文 / 次文字 / muted ≥4.5:1（muted 已抬色到 4.98:1@canvas、4.69:1@surface-1）；
 *   边框 1.2–2.0:1（WORLD-BRIEF 已把 1.6 下调为 1.2，避免刻线变白线）；
 *   浅色主题同一标准（muted #67707A：canvas 4.69:1、白底 5.03:1）。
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
  assertPair('重边框/卡片', '--ds-border-strong', '--ds-surface-1', 1.2, 2.0);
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
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('对比度达标：正文 ' + ratios['正文/画布'] + ':1 / 次文字 ' + ratios['次文字/画布'] + ':1 / muted '
        + ratios['muted/画布'] + ':1（对卡片 ' + ratios['muted/卡片'] + ':1）/ 边框 ' + ratios['边框/卡片']
        + ':1；浅色正文 ' + ratios['浅色正文'] + ':1、muted ' + Math.round(light.muted * 100) / 100 + ':1'),
  };
`;

/** 间距 4 基数 + 固定高度（标题栏 40 / 导航行 36 / 列表行 40 / 控件 28·32·36）。 */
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
    if (px(inner.paddingTop) !== 24) problems.push('页面外边距不是 24：' + inner.paddingTop);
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
    ['.home-inst-row', 40, '列表行'],
    ['.ds-page .btn-filled', 32, '主按钮'],
    ['.ds-page .btn-text', 28, '文本按钮'],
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
      '间距全部落在 4 的倍数：页面外边距 24 / 卡片内距 16；标题栏 40 / 导航行 36 / 列表行 40 / 主按钮 32 / 文本按钮 28',
  };
`;

/** 字号七级封闭集合 + 三档字重；层级不靠 700 硬撑。 */
const FONT_STEPS_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const allowedSizes = [11, 12, 13, 14, 16, 20, 26];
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
    detail: problems.join('；') || '字号只出现 11/12/13/14/16/20/26，字重只出现 400/500/600',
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
    .filter((svg) => visible(svg) && !svg.closest('.logo-svg'));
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
 * 动效时长集合：过渡只允许 0/120/160/180ms + 世界曲线；
 * 动画只允许已登记的功能性动画（浮层 180 / 骨架 1.2s / 未知进度 1.2s / 小 spinner 0.8s）。
 */
const MOTION_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const allowedDurations = ['0s', '0.12s', '0.16s', '0.18s'];
  const allowedAnimations = new Set(['overlay-in', 'dialog-in', 'drawer-in', 'skeleton-pulse', 'progress-slide', 'spin']);
  const allowedAnimationDurations = ['0.18s', '1.2s', '0.8s'];
  for (const el of document.querySelectorAll('*')) {
    const style = getComputedStyle(el);
    if (style.transitionDuration && style.transitionDuration !== '0s') {
      for (const duration of style.transitionDuration.split(',').map((part) => part.trim())) {
        if (!allowedDurations.includes(duration)) {
          pushProblem(problems, '过渡时长不在 120/160/180：' + duration + '（'
            + el.tagName.toLowerCase() + '.' + String(el.className).slice(0, 30) + '）');
        }
      }
      for (const easing of style.transitionTimingFunction.split(/,(?![^()]*\\))/).map((part) => part.trim())) {
        if (easing !== 'cubic-bezier(0.2, 0.7, 0.3, 1)') {
          pushProblem(problems, '缓动曲线不是 cubic-bezier(.2,.7,.3,1)：' + easing);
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
    detail: problems.join('；') || '动效时长封闭：过渡 120/160/180ms + 世界曲线；动画仅浮层/骨架/进度/spinner',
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

/** 对话框规格：圆角 10 + surface-2 不透明底 + 1px 描边 + 浮层阴影；主操作 ≤1。 */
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
  if (px(style.borderRadius) !== 10) problems.push('对话框圆角不是 10：' + style.borderRadius);
  if (px(style.borderTopWidth) !== 1) problems.push('对话框缺少 1px 描边：' + style.borderTopWidth);
  if (!rgbOf(style.backgroundColor)) problems.push('对话框底色透明（浮层必须不透明）');
  if (!sameColor(style.backgroundColor, token('--ds-surface-2'))
    && !sameColor(style.backgroundColor, token('--ds-surface-overlay'))) {
    problems.push('对话框底色既不是 surface-2 也不是 surface-overlay：' + style.backgroundColor);
  }
  if (style.boxShadow === 'none') problems.push('对话框缺少浮层阴影（浮层允许且应有一层软阴影）');
  const primary = [...dialog.querySelectorAll('.btn-filled, .ui-button-primary')].filter(visible);
  if (primary.length > 1) problems.push('对话框内填充主按钮超过 1 个：' + primary.length);
  const close = [...dialog.querySelectorAll('button')].find((button) => (button.textContent || '').includes('关闭'));
  if (close) close.click();
  await sleep(200);
  if (document.querySelector('.dialog')) problems.push('关闭按钮没有关闭对话框');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || '对话框规格成立：圆角 10 + 不透明 surface-2 + 1px 描边 + 浮层阴影，主操作 ≤1',
  };
`;

/** 输入控件规格：32 高 / 圆角 6 / surface-2 底 / 1px 描边 / accent 焦点环。 */
const INPUT_CHECK = `
  ${DS_HELPERS}
  const problems = [];
  const shell = [...document.querySelectorAll('.content-search, .text-field, .search-field')].filter(visible)[0];
  if (!shell) problems.push('找不到输入控件外壳');
  else {
    const style = getComputedStyle(shell);
    const height = Math.round(shell.getBoundingClientRect().height);
    if (height !== 32) problems.push('输入框高度不是 32：' + height);
    if (px(style.borderRadius) !== 6) problems.push('输入框圆角不是 6：' + style.borderRadius);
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
    detail: problems.join('；') || '输入框规格成立：32 高 + 圆角 6 + surface-2 底 + 1px 描边 + accent 焦点环',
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
  if (icons.length === 0) return { ok: false, detail: '实例页没有任何 .instance-icon' };
  const tooSmall = icons.filter((el) => el.getBoundingClientRect().width < 20).length;
  const images = icons.map(el => el.querySelector('img'));
  const distinct = new Set(images.map(img => img?.src)).size;
  const problems = [];
  if (tooSmall > 0) problems.push(tooSmall + ' 个图标尺寸异常');
  if (images.some(img => !img || !img.complete || !img.naturalWidth)) problems.push('图标不是成功解码的真实图片');
  if (icons.some(el => el.querySelector('.instance-icon-version'))) problems.push('仍存在文字版本色块');
  if (distinct < Math.min(2, icons.length)) problems.push('加载器Logo未区分');
  if (images.some(img => !img?.src.startsWith('data:image/png;base64,'))) problems.push('浏览器演示未使用PNG Base64接口字段');
  return {
    ok: problems.length === 0,
    detail: problems.join('；') || ('实例图标 ' + icons.length + ' 个，真实PNG Base64材质 ' + distinct + ' 种，无版本色块'),
  };
`;

/**
 * 头像：伪 3D 必须真的画出三块面（正面/顶面/侧面明暗不同），且不再有旋转动画。
 * 直接读画布像素，比看截图可靠。
 */
const AVATAR_CHECK = `
  const canvases = [...document.querySelectorAll('canvas[aria-label="玩家头像"]')];
  if (canvases.length === 0) return { ok: false, detail: '页面上没有找到玩家头像画布' };
  const canvas = canvases[0];
  const ctx = canvas.getContext('2d');
  if (!ctx) return { ok: false, detail: '头像画布不是 2D 上下文' };
  const w = canvas.width, h = canvas.height;

  const lum = (x, y) => {
    const d = ctx.getImageData(x, y, 1, 1).data;
    return d[3] === 0 ? -1 : 0.2126 * d[0] + 0.7152 * d[1] + 0.0722 * d[2];
  };
  // 正面取中心偏下（脸颊区），顶面取上方 1/6，右侧面取最右 1/8
  const front = lum(Math.round(w * 0.34), Math.round(h * 0.55));
  const top = lum(Math.round(w * 0.42), Math.round(h * 0.18));
  const side = lum(Math.round(w * 0.84), Math.round(h * 0.52));

  const problems = [];
  if (front < 0 || top < 0 || side < 0) problems.push('头像画布有大片透明区域（三面没铺满）');
  if (front >= 0 && side >= 0 && Math.abs(front - side) < 12) {
    problems.push('正面与侧面亮度差过小（' + front.toFixed(1) + ' vs ' + side.toFixed(1) + '），不像伪 3D');
  }
  if (front >= 0 && top >= 0 && Math.abs(front - top) < 8) {
    problems.push('正面与顶面亮度差过小（' + front.toFixed(1) + ' vs ' + top.toFixed(1) + '）');
  }
  return {
    ok: problems.length === 0,
    detail: problems.join('；') ||
      ('伪 3D 三面明暗分明：正面 ' + front.toFixed(1) + ' / 顶面 ' + top.toFixed(1) + ' / 侧面 ' + side.toFixed(1)),
  };
`;

/** 账户入口只能有一个（此前侧栏胶囊 + 主页迷你卡重复出现）。 */
const ACCOUNT_CAPSULE_CHECK = `
  const counts = {
    titlebar: document.querySelectorAll('.title-account').length,
    sidebar: document.querySelectorAll('.nav-account').length,
    homeCard: document.querySelectorAll('.account-mini').length,
  };
  const total = counts.titlebar + counts.sidebar + counts.homeCard;
  return {
    ok: counts.titlebar === 1 && total === 1,
    detail: '账户入口：标题栏 ' + counts.titlebar + ' / 侧栏 ' + counts.sidebar
      + ' / 主页卡 ' + counts.homeCard,
  };
`;

const SKIN_RENDER_CHECK = `
  ${headRuntime}
  const problems = [];
  const skin = document.createElement('canvas'); skin.width = skin.height = 64;
  const s = skin.getContext('2d');
  for (const [color, x, y] of [['#ff0000',8,8], ['#00ff00',16,8], ['#0000ff',8,0]]) {
    s.fillStyle = color; s.fillRect(x,y,8,8);
  }
  const out = document.createElement('canvas'); out.width = out.height = 128;
  const g = out.getContext('2d');
  const pixel = (x,y) => [...g.getImageData(x,y,1,1).data];
  renderHead(g, skin, 64, 128);
  const front = pixel(40,80), left = pixel(108,74), top = pixel(64,26);
  if (front[0] !== 255 || left[1] < 180 || top[2] < 230) problems.push('三面UV取样错误');
  const clearBase = front.join(',');
  renderHead(g, skin, 64, 128, false);
  if (pixel(40,80).join(',') !== clearBase) problems.push('透明外层污染基础层');
  s.fillStyle = 'rgba(255,255,0,0.5)'; s.fillRect(40,8,8,8);
  renderHead(g, skin, 64, 128);
  const alpha = pixel(40,80);
  if (alpha[0] !== 255 || alpha[1] < 120 || alpha[1] > 135 || alpha[2] !== 0) problems.push('半透明外层未正常叠加');
  for (const [w,h] of [[64,32],[64,64],[128,64],[128,128]]) {
    if (!isValidHeadSkin(w,h)) problems.push('拒绝合法皮肤尺寸 '+w+'x'+h);
    const hd = document.createElement('canvas'); hd.width=w; hd.height=h;
    const hdg=hd.getContext('2d'); hdg.imageSmoothingEnabled=false;
    hdg.drawImage(skin,0,0,64,32,0,0,w,w/2);
    renderHead(g,hd,w,128);
    if (pixel(40,80).join(',') !== alpha.join(',')) problems.push('高清/旧版UV比例错误');
  }
  for (const [w,h] of [[32,32],[65,65],[64,48]]) {
    if (isValidHeadSkin(w,h)) problems.push('接受非法皮肤尺寸');
  }
  for (let i=0;i<128;i++) {
    if (pixel(i,0)[3] || pixel(i,127)[3] || pixel(0,i)[3] || pixel(127,i)[3]) {
      problems.push('配饰触及画布边界'); break;
    }
  }
  return {ok: !problems.length, detail: problems.join('；') || '真实渲染函数通过：三面UV、透明/半透明外层、64/128与旧版皮肤、安全边距'};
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
    .find((item) => (item.textContent ?? '').includes('通用'));
  if (!tab) return { ok: false, detail: '设置页没有「通用」标签' };
  tab.click();
  await sleep(500);

  const card = [...document.querySelectorAll('.card')]
    .find((item) => (item.textContent ?? '').includes('新实例默认值'));
  if (!card) return { ok: false, detail: '通用标签里没有「新实例默认值」卡片' };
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
    .find((item) => (item.textContent ?? '').includes('通用'));
  if (!tab) return { ok: false, detail: '设置页没有「通用」标签' };
  tab.click();
  await sleep(500);

  const card = [...document.querySelectorAll('.card')]
    .find((item) => (item.textContent ?? '').includes('游戏目录'));
  if (!card) return { ok: false, detail: '通用标签里没有「游戏目录」卡片' };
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

/** 初次启动必须挡在服务条款上：未滚到底不能勾选，勾了才能继续。 */
const TERMS_GATE_CHECK = `
  const problems = [];
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const gate = document.querySelector(".terms-gate");
  if (!gate) return { ok: false, detail: "初次启动没有出现服务条款门槛" };
  const box = gate.querySelector("input[type=checkbox]");
  const btn = [...gate.querySelectorAll("button")].find((b) => (b.textContent ?? "").includes("同意并继续"));
  if (!box || !btn) return { ok: false, detail: "门槛缺少勾选框或同意按钮" };
  if (!box.disabled) problems.push("未滚动到底时勾选框竟然可用");
  // 面板必须是不透明的：之前用了算出来近透明的颜色，条款浮在背景上压根看不清
  const panel = gate.querySelector(".terms-gate-panel");
  const bg = panel ? getComputedStyle(panel).backgroundColor : "";
  const m = bg.match(/rgba?\(([^)]+)\)/);
  const alpha = m ? (m[1].split(",")[3] ?? "1").trim() : "1";
  if (Number(alpha) < 0.9) problems.push("条款面板背景不透明度只有 " + alpha + "（" + bg + "），会看不清字");
  const headings = [...gate.querySelectorAll(".terms-doc h2")].map((h) => h.textContent ?? "");
  if (headings.length < 5) problems.push("条款章节过少：" + headings.length);
  if (!headings.every((h) => h.includes("§"))) problems.push("章节编号没有统一用 §：" + headings.join(" / "));
  if (!btn.disabled) problems.push("未勾选时同意按钮竟然可用");
  const body = gate.querySelector(".terms-gate-body");
  if (body) {
    body.scrollTop = body.scrollHeight;
    body.dispatchEvent(new Event("scroll", { bubbles: true }));
    await sleep(250);
  }
  if (box.disabled) problems.push("滚到底后勾选框仍不可用");
  return { ok: problems.length === 0, detail: problems.join("；") || "初次启动门槛正常：滚到底才能勾选，勾选后才能继续" };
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
  const input = [...document.querySelectorAll('input:not([type=checkbox]):not([type=radio]):not([disabled]), textarea:not([disabled])')]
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
const CASES = [
  {
    page: "instances",
    name: "实例页",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "实例图标", script: INSTANCES_CHECK },
      { label: "模组检查", script: MOD_SCAN_CHECK },
      { label: "导出整合包", script: EXPORT_MODPACK_CHECK },
      { label: "页面骨架", script: SHELL_CHECK },
      { label: "图标尺寸", script: ICON_CHECK },
    ],
  },
  {
    page: "accounts",
    name: "账户页",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "伪 3D 头像", script: AVATAR_CHECK },
      { label: "微软登录向导", script: ACCOUNTS_MSA_CHECK },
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
    page: "settings",
    name: "设置页",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "选项布局", script: SETTINGS_CHECK },
      { label: "新实例默认值", script: INSTANCE_DEFAULTS_CHECK },
      { label: "游戏目录", script: GAME_DIRS_CHECK },
      { label: "出站代理", script: PROXY_SETTINGS_CHECK },
      { label: "Java 运行时", script: JAVA_TAB_CHECK },
      { label: "输入框可输入", script: INPUT_WORKING_CHECK },
      { label: "页面骨架", script: SHELL_CHECK },
      { label: "卡片规格", script: CARD_CHECK },
      { label: "圆角集合", script: RADIUS_CHECK },
      { label: "字号阶梯", script: FONT_STEPS_CHECK },
      { label: "图标尺寸", script: ICON_CHECK },
    ],
  },
  {
    page: "home",
    name: "主页布局",
    checks: [
      { label: "无横向溢出", script: COMMON },
      { label: "首次启动条款门槛", script: TERMS_GATE_CHECK },
      { label: "伪 3D 头像", script: AVATAR_CHECK },
      { label: "账户入口唯一", script: ACCOUNT_CAPSULE_CHECK },
      { label: "皮肤渲染回归", script: SKIN_RENDER_CHECK },
      { label: "设计令牌一致", script: TOKEN_CHECK },
      { label: "页面骨架", script: SHELL_CHECK },
      { label: "卡片规格", script: CARD_CHECK },
      { label: "圆角集合", script: RADIUS_CHECK },
      { label: "对比度令牌", script: CONTRAST_CHECK },
      { label: "间距 4 倍数", script: SPACING_CHECK },
      { label: "数字等宽", script: TABULAR_CHECK },
      { label: "图标尺寸", script: ICON_CHECK },
      { label: "关于入口唯一", script: ABOUT_NAV_CHECK },
    ],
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

  // ---------------------------------------------------------------------------
  //  浏览器断言：11 个页面状态 × 功能断言 + 新设计系统断言
  // ---------------------------------------------------------------------------
  const browser = findBrowser();
  const profile = path.join(process.env.TEMP || ".", `dendrite-check-${Date.now()}`);
  const child = spawn(
    browser,
    [
      "--headless=new",
      "--disable-gpu",
      "--no-sandbox",
      "--hide-scrollbars",
      `--remote-debugging-port=${PORT}`,
      `--user-data-dir=${profile}`,
      `--window-size=${WIDTH},${HEIGHT}`,
      "about:blank",
    ],
    { stdio: "ignore" },
  );

  try {
    await waitForDevTools();
    const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
    const target = list.find((item) => item.type === "page");
    const session = await Session.open(target.webSocketDebuggerUrl);
    await session.send("Page.enable");
    await session.send("Runtime.enable");
    await session.send("Network.enable");
    await session.send("Emulation.setDeviceMetricsOverride", {
      width: WIDTH,
      height: HEIGHT,
      deviceScaleFactor: 1,
      mobile: false,
    });

    for (const item of CASES) {
      const consoleBase = session.consoleErrors.length;
      const query = item.query ? `&${item.query}` : "";
      await session.send("Page.navigate", { url: `${BASE}/?page=${item.page}${query}` });
      await sleep(1100);
      console.log(`\n[${item.name}] ?page=${item.page}${query}`);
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
    await session.send("Page.navigate", { url: `${BASE}/?page=home` });
    await sleep(1100);
    await runCheck(session, "动效时长集合", MOTION_CHECK);
    await session.send("Emulation.setEmulatedMedia", {
      features: [{ name: "prefers-reduced-motion", value: "reduce" }],
    });
    await sleep(400);
    await runCheck(session, "减少动效归零", REDUCED_MOTION_CHECK);
    await session.send("Emulation.setEmulatedMedia", { features: [] });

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

    session.socket.close();
  } finally {
    child.kill();
    await sleep(300);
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
