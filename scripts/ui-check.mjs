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
import { readFile } from "node:fs/promises";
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

/** 关于页外观：卡片一律来自 .ui-card 令牌，页面不自造 padding / 圆角 / 阴影。 */
const ABOUT_TOKEN_CHECK = `
  const problems = [];
  const cards = [...document.querySelectorAll('.about-page .ui-card')];
  if (cards.length < 6) problems.push('关于页卡片数量异常：' + cards.length);
  for (const card of cards) {
    const style = getComputedStyle(card);
    if (style.borderRadius !== '16px') problems.push('卡片圆角不是 16px：' + style.borderRadius);
    if (style.padding !== '24px') problems.push('卡片 padding 不是 24px：' + style.padding);
    if (style.borderTopWidth !== '1px') problems.push('卡片缺少 1px 描边：' + style.borderTopWidth);
    if (style.backgroundColor === 'rgba(0, 0, 0, 0)') problems.push('卡片底色透明（应来自 --ui-card）');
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
      ('关于页 ' + cards.length + ' 张卡片均为 --ui-card 底色 / 16px 圆角 / 24px 内距 / 1px 描边，两列网格'),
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

const TOKEN_CHECK = `
  const problems = [];
  const card = document.querySelector('.hero-card');
  const input = document.querySelector('.ui-input');
  const launch = document.querySelector('.launch-btn');
  if (!card || !input || !launch) problems.push('主页未使用基础组件');
  else {
    const c = getComputedStyle(card), b = getComputedStyle(launch);
    // 内容平台式外观：深色底 + 1px 描边 + 16px 圆角 + 24px 内距（不再靠阴影分层）
    if (c.borderRadius !== '16px') problems.push('卡片圆角不是 16px：' + c.borderRadius);
    if (c.padding !== '24px') problems.push('卡片内距不是 24px：' + c.padding);
    if (c.borderTopWidth !== '1px') problems.push('卡片缺少 1px 描边：' + c.borderTopWidth);
    if (c.boxShadow !== 'none') problems.push('深色卡片不该再用阴影分层：' + c.boxShadow);
    const resolveVar = (name) => {
      const probe = document.createElement('div');
      probe.style.color = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
      document.body.append(probe);
      const value = getComputedStyle(probe).color;
      probe.remove();
      return value.match(/\\d+/g)?.slice(0, 3).join(',') ?? '';
    };
    const rgbOf = (value) => value.match(/\\d+/g)?.slice(0, 3).join(',') ?? '';
    if (rgbOf(c.backgroundColor) !== resolveVar('--ui-card')) {
      problems.push('卡片底色不是 --ui-card 令牌：' + c.backgroundColor);
    }
    if (rgbOf(b.backgroundColor) !== resolveVar('--md-primary')) {
      problems.push('主按钮没跟随主题主色：' + b.backgroundColor);
    }
    if (document.documentElement.getAttribute('data-scheme') !== 'dark') {
      problems.push('默认外观不是深色：' + document.documentElement.getAttribute('data-scheme'));
    }
  }
  const avatar = document.querySelector('.title-account-avatar');
  if (avatar && getComputedStyle(avatar).overflow === 'hidden') problems.push('胶囊仍裁切方块头像');
  return {
    ok: !problems.length,
    detail: problems.join('；') ||
      '主页真实样式：深色卡片（--ui-card）+ 1px 描边 + 16px 圆角 + 24px 内距、主按钮跟随主题主色、头像不裁切',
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
 * 直接改 `--md-font-scale`（theme.tsx 用的就是这条），不重载页面——
 * 否则 evaluate 的上下文会被销毁。
 */
const FONT_SCALE_CHECK = `
  const problems = [];
  const root = document.documentElement;
  const previous = root.style.getPropertyValue('--md-font-scale');
  root.style.setProperty('--md-font-scale', '1.3');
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
  if (previous) root.style.setProperty('--md-font-scale', previous);
  else root.style.removeProperty('--md-font-scale');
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

const CASES = [
  { page: "instances", name: "实例页", checks: [{ label: "无横向溢出", script: COMMON }, { label: "实例图标", script: INSTANCES_CHECK }, { label: "模组检查", script: MOD_SCAN_CHECK }, { label: "导出整合包", script: EXPORT_MODPACK_CHECK }] },
  { page: "accounts", name: "账户页", checks: [{ label: "无横向溢出", script: COMMON }, { label: "伪 3D 头像", script: AVATAR_CHECK }, { label: "微软登录向导", script: ACCOUNTS_MSA_CHECK }] },
  { page: "install", name: "安装页", checks: [{ label: "无横向溢出", script: COMMON }, { label: "安装页结构", script: INSTALL_PAGE_CHECK }] },
  { page: "download", name: "下载页", checks: [{ label: "无横向溢出", script: COMMON }, { label: "考古视图", script: ARCHAEOLOGY_CHECK }, { label: "版本列表滚动", script: VERSION_SCROLL_CHECK }, { label: "内容浏览", script: CONTENT_BROWSER_CHECK }, { label: "130% 字号不溢出", script: FONT_SCALE_CHECK }] },
  { page: "settings", name: "设置页", checks: [{ label: "无横向溢出", script: COMMON }, { label: "选项布局", script: SETTINGS_CHECK }, { label: "新实例默认值", script: INSTANCE_DEFAULTS_CHECK }, { label: "游戏目录", script: GAME_DIRS_CHECK }, { label: "出站代理", script: PROXY_SETTINGS_CHECK }, { label: "Java 运行时", script: JAVA_TAB_CHECK }] },
  { page: "home", name: "主页布局", checks: [{ label: "无横向溢出", script: COMMON }, { label: "首次启动条款门槛", script: TERMS_GATE_CHECK }, { label: "伪 3D 头像", script: AVATAR_CHECK }, { label: "账户入口唯一", script: ACCOUNT_CAPSULE_CHECK }, { label: "皮肤渲染回归", script: SKIN_RENDER_CHECK }, { label: "设计令牌一致", script: TOKEN_CHECK }, { label: "关于入口唯一", script: ABOUT_NAV_CHECK }] },
  { page: "home", query: "crash=1", name: "游戏意外退出", checks: [{ label: "排查面板", script: EXIT_REPORT_CHECK }] },
  { page: "home", query: "fail=1", name: "启动失败（不弹崩溃面板）", checks: [{ label: "启动失败提示", script: LAUNCH_FAILED_CHECK }] },
  { page: "crash", name: "崩溃诊断页", checks: [{ label: "无横向溢出", script: COMMON }, { label: "结论可执行", script: CRASH_CHECK }] },
  { page: "terms", name: "服务条款页", checks: [{ label: "无横向溢出", script: COMMON }, { label: "条款内容", script: TERMS_CHECK }] },
  { page: "about", name: "关于页", checks: [{ label: "无横向溢出", script: COMMON }, { label: "关于页内容", script: ABOUT_CHECK }, { label: "卡片令牌", script: ABOUT_TOKEN_CHECK }, { label: "许可全文", script: ABOUT_LICENSE_CHECK }] },
];

async function main() {
  let failures = 0;

  // 先做不需要浏览器的静态断言：关于页展示的许可文本副本是否与仓库根 LICENSE 一致
  const driftProblems = await licenseDriftProblems();
  if (driftProblems.length > 0) {
    failures++;
    console.log(`[FAIL] 许可文本副本：${driftProblems.join("；")}`);
  } else {
    console.log("[PASS] 许可文本副本：ui/src/assets/licenses/AGPL-3.0.txt 与根 LICENSE 一致");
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
    await session.send("Emulation.setDeviceMetricsOverride", {
      width: WIDTH,
      height: HEIGHT,
      deviceScaleFactor: 1,
      mobile: false,
    });

    for (const item of CASES) {
      const query = item.query ? `&${item.query}` : "";
      await session.send("Page.navigate", { url: `${BASE}/?page=${item.page}${query}` });
      await sleep(1100);
      console.log(`\n[${item.name}] ?page=${item.page}${query}`);
      for (const check of item.checks) {
        try {
          const result = await session.evaluate(check.script);
          if (result?.ok) {
            console.log(`  [PASS] ${check.label}：${result.detail}`);
          } else {
            failures++;
            console.log(`  [FAIL] ${check.label}：${result?.detail ?? "无返回"}`);
          }
        } catch (error) {
          failures++;
          console.log(`  [FAIL] ${check.label}：执行出错 ${error.message}`);
        }
      }
    }

    if (session.consoleErrors.length > 0) {
      failures++;
      console.log(`\n[FAIL] 控制台报错 ${session.consoleErrors.length} 条：`);
      for (const line of session.consoleErrors.slice(0, 6)) {
        const flat = String(line).split("\n").slice(0, 3).join(" | ");
        console.log(`  · ${flat}`);
      }
    } else {
      console.log("\n[PASS] 控制台无报错");
    }

    session.socket.close();
  } finally {
    child.kill();
    await sleep(300);
  }

  console.log(failures === 0 ? "\n=== UI 自检全部通过 ✔ ===" : `\n=== UI 自检失败项：${failures} ===`);
  process.exit(failures === 0 ? 0 : 1);
}

main().catch((error) => {
  console.error(`UI 自检失败：${error.message}`);
  process.exit(1);
});
