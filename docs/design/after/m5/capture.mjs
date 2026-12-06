// =============================================================================
//  M5 · 个性化与外观资源包截图采集（1080×700）
//
//  用法（先起静态服务）：
//    node scripts/serve-dist.mjs ui/dist 4203
//    $env:SHOT_BASE="http://localhost:4203"; $env:SHOT_PORT="9470"
//    node docs/design/after/m5/capture.mjs
//
//  覆盖：外观分区（主题色/背景选项/材质强度/资源包列表/非法包失败提示/性能模式/
//  深浅两套/英文）+ 应用「树突线稿」背景后的主页。
// =============================================================================

import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { mkdir, writeFile } from "node:fs/promises";
import { createServer } from "node:net";
import path from "node:path";
import process from "node:process";

const PORT_BASE = Number(process.env.SHOT_PORT || 9470);
const BASE = process.env.SHOT_BASE || "http://localhost:4203";
const OUT = path.resolve(process.env.SHOT_OUT || "docs/design/after/m5");
const LANG = "zh-CN";
const WIDTH = 1080;
const HEIGHT = 700;

const EDGE_CANDIDATES = [
  "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
];

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * 选一个真的空闲的调试端口。
 *
 * 血泪教训：headless Edge 的 `child.kill()` 在 Windows 上杀不掉整个进程树，
 * 上一轮截图留下的浏览器会继续占着固定端口；下一次运行 `waitForDevTools`
 * 会误连到那个**旧 profile 的旧浏览器**，于是 localStorage 里全是上一轮最后的
 * 外观状态（比如「树突线稿」背景），截图内容与脚本步骤对不上。
 * 现在：端口先探测空闲 + 结束时 taskkill /T 杀树。
 */
async function pickFreePort(start) {
  for (let port = start; port < start + 50; port += 1) {
    const inUse = await new Promise((resolve) => {
      const server = createServer();
      server.once("error", () => resolve(true));
      server.once("listening", () => server.close(() => resolve(false)));
      server.listen(port, "127.0.0.1");
    });
    if (!inUse) return port;
  }
  throw new Error(`找不到空闲调试端口（从 ${start} 起试了 50 个）`);
}

/** 杀整个进程树（Windows 上 child.kill 只杀父进程，Edge 会把渲染进程留在后台）。 */
function killTree(pid) {
  if (!pid) return;
  if (process.platform === "win32") {
    spawn("taskkill", ["/PID", String(pid), "/T", "/F"], { stdio: "ignore" });
  } else {
    try {
      process.kill(-pid);
    } catch {
      /* 已退出 */
    }
  }
}

function findBrowser() {
  for (const candidate of EDGE_CANDIDATES) if (existsSync(candidate)) return candidate;
  throw new Error("找不到 Edge / Chrome");
}

async function waitForDevTools(port, timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      if ((await fetch(`http://127.0.0.1:${port}/json/version`)).ok) return;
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
    socket.addEventListener("message", (event) => {
      const message = JSON.parse(event.data);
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

  async evaluate(expression) {
    const result = await this.send("Runtime.evaluate", {
      expression: `(async () => { ${expression} })()`,
      returnByValue: true,
      awaitPromise: true,
    });
    if (result.exceptionDetails) {
      throw new Error(result.exceptionDetails.exception?.description ?? result.exceptionDetails.text);
    }
    return result.result.value;
  }
}

/** 页面内通用工具：等一拍 / 点分段 / 点开关 / 滚到卡片。 */
const PAGE_HELPERS = `
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const segment = (text) => [...document.querySelectorAll('.segmented .segment')]
    .find((el) => (el.textContent ?? '').trim() === text);
  const switchByLabel = (text) => [...document.querySelectorAll('[role="switch"]')]
    .find((el) => (el.getAttribute('aria-label') ?? '').includes(text));
  const scrollCard = async (text) => {
    const card = [...document.querySelectorAll('.settings-content .ds-card, .settings-content .ui-card')]
      .find((el) => (el.textContent ?? '').includes(text));
    if (!card) return;
    // 找最近的真正可滚动祖先（设置页滚动容器是 PageShell 的 .settings-page / .ds-page）
    let container = card.parentElement;
    while (container && container !== document.documentElement) {
      const style = getComputedStyle(container);
      const scrollable = /(auto|scroll)/.test(style.overflowY)
        && container.scrollHeight > container.clientHeight + 4;
      if (scrollable) break;
      container = container.parentElement;
    }
    if (!container || container === document.body) container = document.scrollingElement;
    if (container) {
      const top = card.getBoundingClientRect().top - container.getBoundingClientRect().top
        + container.scrollTop - 12;
      container.scrollTop = Math.max(0, top);
    }
    await sleep(500);
  };
  /** 滚回设置页顶部（标题 + 分区头可见）。 */
  const scrollTop = async () => {
    let container = document.querySelector('.settings-content');
    while (container && container !== document.documentElement) {
      const style = getComputedStyle(container);
      const scrollable = /(auto|scroll)/.test(style.overflowY)
        && container.scrollHeight > container.clientHeight + 4;
      if (scrollable) break;
      container = container.parentElement;
    }
    if (container && container !== document.documentElement) container.scrollTop = 0;
    await sleep(400);
  };
`;

async function main() {
  await mkdir(OUT, { recursive: true });
  const browser = findBrowser();
  // 启动 + 等 DevTools 可能失败（端口被别的 agent 的浏览器抢走）：换端口重试 3 次，
  // 每次都用**全新 profile**，保证截到的是这一轮脚本的状态。
  let child = null;
  let session = null;
  for (let attempt = 0; attempt < 3 && !session; attempt += 1) {
    const port = await pickFreePort(PORT_BASE + attempt * 11);
    const profile = path.join(
      process.env.TEMP || ".",
      `dendrite-m5-${Date.now()}-${attempt}`,
    );
    child = spawn(
      browser,
      [
        "--headless=new",
        "--disable-gpu",
        "--no-sandbox",
        "--hide-scrollbars",
        `--remote-debugging-port=${port}`,
        `--user-data-dir=${profile}`,
        `--window-size=${WIDTH},${HEIGHT}`,
        "about:blank",
      ],
      { stdio: "ignore" },
    );
    try {
      await waitForDevTools(port, 10000);
      console.log(`调试端口 ${port}`);
      const list = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
      const target = list.find((item) => item.type === "page");
      session = await Session.open(target.webSocketDebuggerUrl);
    } catch (error) {
      console.warn(`第 ${attempt + 1} 次启动浏览器失败（${error.message}），重试…`);
      killTree(child.pid);
      child = null;
      await sleep(500);
    }
  }
  if (!child || !session) throw new Error("三次尝试都启动不了 headless 浏览器");
  const shots = [];
  try {
    await session.send("Page.enable");
    await session.send("Runtime.enable");
    await session.send("Page.addScriptToEvaluateOnNewDocument", {
      source:
        "try{localStorage.setItem('dendrite.terms.accepted','2026-11-01@2026-12-01 00:00:00')}catch(e){}",
    });
    await session.send("Emulation.setDeviceMetricsOverride", {
      width: WIDTH,
      height: HEIGHT,
      deviceScaleFactor: 1,
      mobile: false,
    });

    const navigate = async (page, query = "", lang = LANG, wait = 2400) => {
      const suffix = query ? `&${query}` : "";
      await session.send("Page.navigate", { url: `${BASE}/?page=${page}${suffix}&lang=${lang}` });
      await sleep(wait);
    };
    const run = async (expression) => session.evaluate(`${PAGE_HELPERS}${expression}`);
    const shot = async (name) => {
      const png = await session.send("Page.captureScreenshot", { format: "png" });
      const file = path.join(OUT, `${name}.png`);
      await writeFile(file, Buffer.from(png.data, "base64"));
      shots.push(path.basename(file));
      console.log(`已截图 ${file}`);
    };

    // 1) 外观分区（深色）：主题色 8 预设 + 明暗 + 语言
    await navigate("settings", "anchor=look");
    await shot("appearance-look-dark");

    // 2) 背景选项：4 类来源 + 6 张 CSS/SVG 生成的内置背景
    await run(`
      const builtin = segment('内置');
      if (builtin) builtin.click();
      await sleep(600);
      await scrollCard('背景壁纸');
    `);
    await shot("appearance-backgrounds-dark");

    // 3) 材质强度（Mica 模糊 / 遮暗 / Acrylic / elevation / 性能模式）
    await run(`await scrollCard('材质强度');`);
    await shot("appearance-material-dark");

    // 4) 外观资源包列表（预览 / 启用 / 删除 / 导入 / 导出）
    await run(`await scrollCard('外观资源包');`);
    await shot("appearance-packs-dark");

    // 5) 非法外观包：导入失败提示给出具体原因（?themePack=invalid 的浏览器预览场景）
    await navigate("settings", "themePack=invalid");
    await run(`
      const importButton = [...document.querySelectorAll('.settings-actions button')]
        .find((el) => (el.textContent ?? '').includes('导入 .dendrite-theme'));
      if (importButton) importButton.click();
      await sleep(1000);
      await scrollCard('外观资源包');
    `);
    await shot("appearance-import-error");

    // 6) 性能模式：模糊/阴影/动效全关（打开后截图，再关掉避免污染后续）
    await navigate("settings", "anchor=look");
    await run(`
      const perf = switchByLabel('性能模式');
      if (perf) perf.click();
      await sleep(800);
      await scrollCard('材质强度');
    `);
    await shot("appearance-performance-dark");
    await run(`
      const perf = switchByLabel('性能模式');
      if (perf) perf.click();
      await sleep(600);
    `);

    // 7) 浅色主题下的外观分区
    await navigate("settings", "anchor=look");
    await run(`
      // 回到无背景，浅色截图只讲"明暗一套"，不混入壁纸
      const bgCard = [...document.querySelectorAll('.settings-content .ui-card, .settings-content .ds-card')]
        .find((el) => (el.textContent ?? '').includes('背景壁纸'));
      const none = bgCard ? [...bgCard.querySelectorAll('.segment')]
        .find((el) => (el.textContent ?? '').trim() === '无') : null;
      if (none) none.click();
      await sleep(500);
      const light = segment('浅色');
      if (light) light.click();
      await sleep(700);
      await scrollTop();
    `);
    await shot("appearance-light");
    await run(`
      const dark = segment('深色');
      if (dark) dark.click();
      await sleep(500);
    `);

    // 8) 英文界面下的外观分区（EN 无中文残留的视觉证据）
    await navigate("settings", "anchor=look", "en-US", 2600);
    await shot("appearance-en");

    // 9) 应用「树突线稿」内置背景后的主页（Mica 只在内容区空隙透出）
    await navigate("settings", "anchor=look");
    await run(`
      const builtin = segment('内置');
      if (builtin) builtin.click();
      await sleep(600);
      const swatches = [...document.querySelectorAll('.bg-swatch')];
      if (swatches[5]) swatches[5].click();
      await sleep(600);
    `);
    await navigate("home", "", LANG, 2600);
    await shot("background-dendrite-home");

    session.socket.close();
    console.log(`\n截图 ${shots.length} 张：${shots.join("、")}`);
  } finally {
    killTree(child.pid);
    await sleep(300);
  }
}

main().catch((error) => {
  console.error(`采集失败：${error.message}`);
  process.exit(1);
});
