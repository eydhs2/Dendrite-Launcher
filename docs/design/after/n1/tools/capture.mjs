// =============================================================================
//  N1 · 侧栏账户 / 2D 头像 截图（docs/design/after/n1/）
//
//  对 **生产构建**（有状态副本，见同目录 state-copy.mjs）拍摄：
//    1. 深色 1080×700：账户卡在侧栏第一项（40×40 2D 头像 + 名字 + 登录类型）
//    2. 浅色 1080×700：同上（浅色下头像只保留 1px/2px 轻阴影）
//    3. 960×620 折叠态：侧栏 64，账户卡只留头像
//    4. 右键快速切换菜单（?accountMenu=1 由 dev-browser 垫片代按右键）
//    5. 未登录态（?accounts=none：默认 Steve 皮肤 +「未登录 / 点击添加账户」）
//    6. 账户页：列表行头像 32×32（对照侧栏 40）
//
//  前置：
//    cd ui && npx vite build              # 或 npx vite build --outDir dist-n1
//    node docs/design/after/n1/tools/state-copy.mjs
//    node scripts/serve-dist.mjs "$env:TEMP\dendrite-n1-shots\dark" 4217
//    node scripts/serve-dist.mjs "$env:TEMP\dendrite-n1-shots\light" 4218
//
//  运行：
//    node docs/design/after/n1/tools/capture.mjs docs/design/after/n1
//  可选环境变量：SHOT_PORT / SHOT_DARK_BASE / SHOT_LIGHT_BASE / SHOT_WIDTH / SHOT_HEIGHT
//
//  零第三方依赖：CDP（Edge headless）+ Node 内置 WebSocket。
// =============================================================================

import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";
import process from "node:process";

const PORT = Number(process.env.SHOT_PORT || 9533);
const DARK = process.env.SHOT_DARK_BASE || "http://localhost:4217";
const LIGHT = process.env.SHOT_LIGHT_BASE || "http://localhost:4218";
const OUT = process.argv[2] || "docs/design/after/n1";
const WIDTH = Number(process.env.SHOT_WIDTH || 1080);
const HEIGHT = Number(process.env.SHOT_HEIGHT || 700);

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
  throw new Error("等不到页面 target");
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
}

/** 截图清单：query 是 `?` 后的深链接参数；viewport 覆盖窗口尺寸（折叠态用）。 */
const SHOTS = [
  {
    file: "dark-sidebar-account-1080x700.png",
    base: DARK,
    query: "page=home&lang=zh-CN",
  },
  {
    file: "light-sidebar-account-1080x700.png",
    base: LIGHT,
    query: "page=home&lang=zh-CN",
  },
  {
    file: "collapsed-960x620.png",
    base: DARK,
    query: "page=home&lang=zh-CN",
    viewport: [960, 620],
  },
  {
    file: "account-context-menu.png",
    base: DARK,
    query: "page=home&lang=zh-CN&accountMenu=1",
  },
  {
    file: "sidebar-account-empty.png",
    base: DARK,
    query: "page=home&lang=zh-CN&accounts=none",
  },
  {
    file: "accounts-page-avatar-32.png",
    base: DARK,
    query: "page=accounts&lang=zh-CN",
  },
];

async function capture(session, file) {
  const { data } = await session.send("Page.captureScreenshot", { format: "png", fromSurface: true });
  await writeFile(path.join(OUT, file), Buffer.from(data, "base64"));
  console.log(`saved ${file}`);
}

async function setViewport(session, width, height) {
  await session.send("Emulation.setDeviceMetricsOverride", {
    width,
    height,
    deviceScaleFactor: 1,
    mobile: false,
  });
}

async function main() {
  await mkdir(OUT, { recursive: true });
  const browser = findBrowser();
  const profile = path.join(process.env.TEMP || ".", `dendrite-n1-shots-${Date.now()}`);
  const child = spawn(
    browser,
    [
      "--headless=new",
      "--disable-gpu",
      "--no-sandbox",
      "--hide-scrollbars",
      "--force-device-scale-factor=1",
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
    await setViewport(session, WIDTH, HEIGHT);

    for (const shot of SHOTS) {
      const [width, height] = shot.viewport ?? [WIDTH, HEIGHT];
      await setViewport(session, width, height);
      await session.send("Page.navigate", { url: `${shot.base}/?${shot.query}` });
      // ?accountMenu=1 由 dev-browser 垫片在 300ms 后派发右键；多等一拍保证弹层稳定
      await sleep(2000);
      await capture(session, shot.file);
    }

    try {
      await session.send("Browser.close");
    } catch {
      /* 可能已退出 */
    }
    session.socket.close();
  } finally {
    child.kill();
    await sleep(300);
  }
  console.log(`\n共 ${SHOTS.length} 张截图 → ${OUT}`);
}

main().catch((error) => {
  console.error(`截图失败：${error.message}`);
  process.exit(1);
});
