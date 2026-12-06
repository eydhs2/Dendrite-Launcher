// =============================================================================
//  M6b · 3 步首次引导 + 条款滚动进度截图采集（1080×700）
//
//  用法（先起静态服务）：
//    node scripts/serve-dist.mjs ui/dist 4205
//    $env:SHOT_BASE="http://localhost:4205"; $env:SHOT_PORT="9480"
//    node docs/design/after/m6b/capture.mjs
//
//  覆盖（中英各一套关键帧）：
//    01 欢迎（品牌标记 + 一句话 + 开始，树突信号只播一次）
//    02 条款起点（0%：同意禁用、按钮写明原因、底部常驻提示、右侧进度条）
//    03 条款中段（已阅读 42%：进度条填充、按钮仍禁用）
//    04 条款到底（100%：提示切换、同意点亮；一键滚到底已消失）
//    05 环境自检（Java / 默认游戏目录 / 内存建议 + 跳过）
//    06 重新查看入口（设置 → 关于 的「重新查看引导」）
//    07 重新查看打开（replay 模式，可关闭、不改条款记录）
//    08-10 英文欢迎 / 条款未滚到底 / 自检
//    11 英文重新查看入口
//
//  注意：这一步必须用**全新 profile**（首次启动才会出现引导）；脚本自己负责
//  在每个 state 前清掉 localStorage，并在结束时 taskkill 整个浏览器进程树
//  （Windows 上 child.kill 只杀父进程，残留会占调试端口）。
// =============================================================================

import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { mkdir, writeFile } from "node:fs/promises";
import { createServer } from "node:net";
import path from "node:path";
import process from "node:process";

const PORT_BASE = Number(process.env.SHOT_PORT || 9480);
const BASE = process.env.SHOT_BASE || "http://localhost:4205";
const OUT = path.resolve(process.env.SHOT_OUT || "docs/design/after/m6b");
const WIDTH = 1080;
const HEIGHT = 700;

const EDGE_CANDIDATES = [
  "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
];

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/** 选一个真的空闲的调试端口（避免误连上一轮残留的旧 profile）。 */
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

/** 页面内通用工具。 */
const PAGE_HELPERS = `
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const buttonByText = (text) => [...document.querySelectorAll('button')]
    .find((el) => (el.textContent ?? '').trim() === text);
  const buttonContaining = (text) => [...document.querySelectorAll('button')]
    .find((el) => (el.textContent ?? '').includes(text));
  const scrollToProgress = async (ratio) => {
    const body = document.querySelector('[data-terms-scroll]');
    if (!body) return false;
    const max = body.scrollHeight - body.clientHeight;
    body.scrollTop = Math.max(0, Math.round(max * ratio));
    body.dispatchEvent(new Event('scroll', { bubbles: true }));
    await sleep(420);
    return true;
  };
  const waitReadProgress = async (target, timeout = 4000) => {
    const startedAt = Date.now();
    while (Date.now() - startedAt < timeout) {
      const terms = document.querySelector('.onboarding-terms');
      if (Number(terms?.getAttribute('data-read-progress')) >= target) return true;
      await sleep(120);
    }
    return false;
  };
`;

async function main() {
  await mkdir(OUT, { recursive: true });
  const browser = findBrowser();
  let child = null;
  let session = null;
  for (let attempt = 0; attempt < 3 && !session; attempt += 1) {
    const port = await pickFreePort(PORT_BASE + attempt * 11);
    const profile = path.join(process.env.TEMP || ".", `dendrite-m6b-${Date.now()}-${attempt}`);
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
    await session.send("Emulation.setDeviceMetricsOverride", {
      width: WIDTH,
      height: HEIGHT,
      deviceScaleFactor: 1,
      mobile: false,
    });

    const run = (expression) => session.evaluate(`${PAGE_HELPERS}${expression}`);
    const navigate = async (page, query = "", lang = "zh-CN", wait = 2200) => {
      await session.send("Page.navigate", {
        url: `${BASE}/?page=${page}${query ? `&${query}` : ""}&lang=${lang}`,
      });
      await sleep(wait);
    };
    /** 清掉引导/条款记录后重新加载：每次要"首次启动"状态都走它。 */
    const restartFirstRun = async (page, lang = "zh-CN", wait = 2200) => {
      // 先加载一次拿到同源上下文 → 清 localStorage → 再导航一次（新文档即"首次启动"）
      await navigate(page, "", lang, 1200);
      await run(`try { localStorage.clear(); } catch (error) { /* 隐私模式 */ }`);
      await navigate(page, "", lang, wait);
    };
    const shot = async (name) => {
      const png = await session.send("Page.captureScreenshot", { format: "png" });
      const file = path.join(OUT, `${name}.png`);
      await writeFile(file, Buffer.from(png.data, "base64"));
      shots.push(path.basename(file));
      console.log(`已截图 ${file}`);
    };

    // -------------------------------------------------------------------------
    //  中文：首次启动 → 欢迎 → 条款（0% / 42% / 100%）→ 自检 → 重新查看
    // -------------------------------------------------------------------------
    await restartFirstRun("home");
    await shot("01-onboarding-welcome");

    await run(`buttonByText('开始')?.click(); await sleep(700);`);
    await shot("02-onboarding-terms-locked-top");

    await run(`await scrollToProgress(0.42);`);
    await shot("03-onboarding-terms-mid");

    await run(`
      buttonContaining('一键滚到底')?.click();
      await waitReadProgress(100);
      await sleep(500);
    `);
    await shot("04-onboarding-terms-bottom");

    await run(`
      buttonContaining('同意并继续')?.click();
      await sleep(1200);
    `);
    await shot("05-onboarding-selfcheck");

    await run(`
      buttonByText('进入启动器')?.click();
      await sleep(700);
    `);
    await navigate("settings", "anchor=about", "zh-CN", 2400);
    await run(`
      const entry = buttonByText('重新查看引导');
      if (entry) entry.scrollIntoView({ block: 'center' });
      await sleep(600);
    `);
    await shot("06-onboarding-replay-entry");

    await run(`buttonByText('重新查看引导')?.click(); await sleep(700);`);
    await shot("07-onboarding-replay-welcome");
    await run(`document.querySelector('.onboarding-close')?.click(); await sleep(500);`);

    // -------------------------------------------------------------------------
    //  英文：同一套关键帧（首次启动 / 条款未滚到底 / 自检 / 重新查看入口）
    // -------------------------------------------------------------------------
    await restartFirstRun("home", "en-US", 2400);
    await shot("08-onboarding-welcome-en");

    await run(`buttonByText('Start')?.click(); await sleep(700);`);
    await shot("09-onboarding-terms-locked-en");

    await run(`
      buttonContaining('Scroll to the end')?.click();
      await waitReadProgress(100);
      await sleep(400);
      buttonContaining('Agree and continue')?.click();
      await sleep(1200);
    `);
    await shot("10-onboarding-selfcheck-en");

    await run(`
      buttonByText('Enter the launcher')?.click();
      await sleep(700);
    `);
    await navigate("settings", "anchor=about", "en-US", 2400);
    await run(`
      const entry = buttonByText('Review onboarding');
      if (entry) entry.scrollIntoView({ block: 'center' });
      await sleep(600);
    `);
    await shot("11-onboarding-replay-entry-en");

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
