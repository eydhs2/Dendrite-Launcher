// =============================================================================
//  M4 · i18n 截图采集（中 / 英各 4 页，1080×700）
//
//  用法（先起静态服务）：
//    node scripts/serve-dist.mjs ui/dist 4196
//    $env:SHOT_BASE="http://localhost:4196"; $env:SHOT_PORT="9460"
//    node docs/design/after/m4/capture.mjs
//
//  语言用 `?lang=zh-CN|en-US` 固定（与 ui-check 同一套深链参数），
//  不依赖 headless 浏览器的 navigator.language。
// =============================================================================

import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";
import process from "node:process";

const PORT = Number(process.env.SHOT_PORT || 9460);
const BASE = process.env.SHOT_BASE || "http://localhost:4196";
const OUT = path.resolve(process.env.SHOT_OUT || "docs/design/after/m4");
const WIDTH = 1080;
const HEIGHT = 700;

const EDGE_CANDIDATES = [
  "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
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

  close() {
    this.socket.close();
  }
}

async function main() {
  await mkdir(OUT, { recursive: true });
  const browser = findBrowser();
  const profile = path.join(process.env.TEMP || ".", `dendrite-m4-${Date.now()}`);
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

  const shots = [];
  try {
    await waitForDevTools();
    const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
    const target = list.find((item) => item.type === "page");
    const session = await Session.open(target.webSocketDebuggerUrl);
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

    const navigate = async (page, lang, wait = 2000) => {
      await session.send("Page.navigate", { url: `${BASE}/?page=${page}&lang=${lang}` });
      await sleep(wait);
    };
    const shot = async (name) => {
      const png = await session.send("Page.captureScreenshot", { format: "png" });
      const file = path.join(OUT, `${name}.png`);
      await writeFile(file, Buffer.from(png.data, "base64"));
      shots.push(path.basename(file));
      console.log(`已截图 ${file}`);
    };

    /** 设置页：把「语言」卡片滚到视口中间，让截图能直接看到切换器。 */
    const revealLanguage = async () => {
      await session.evaluate(`
        const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
        const scroller = document.querySelector('.settings-page');
        const cards = [...document.querySelectorAll('.settings-content .ds-card')];
        const label = document.querySelector('.settings-section[data-anchor="look"]');
        if (label) label.scrollIntoView({ block: 'start' });
        await sleep(200);
        const target = cards[3] ?? cards[1];
        if (target && scroller) {
          scroller.scrollTop = Math.max(0, target.offsetTop - 120);
        }
        await sleep(400);
      `);
    };

    for (const lang of ["zh-CN", "en-US"]) {
      const suffix = lang === "zh-CN" ? "zh" : "en";
      await navigate("home", lang, 2400);
      await shot(`home-${suffix}`);

      await navigate("settings", lang, 2400);
      await revealLanguage();
      await shot(`settings-${suffix}`);

      await navigate("download", lang, 2600);
      await shot(`download-${suffix}`);

      await navigate("accounts", lang, 2400);
      await shot(`accounts-${suffix}`);
    }

    session.close();
    console.log(`\n截图 ${shots.length} 张：${shots.join("、")}`);
  } finally {
    child.kill();
    await sleep(300);
  }
}

main().catch((error) => {
  console.error(`采集失败：${error.message}`);
  process.exit(1);
});
