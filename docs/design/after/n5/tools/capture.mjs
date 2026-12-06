// =============================================================================
//  N5 · 个性化收敛截图（docs/design/after/n5/）
//
//  对 **生产构建**（有状态副本，见同目录 state-copy.mjs）拍摄：
//    1. 深色 1080×700：外观分区顶部（缩放轴三档已去：动效与导航卡替代密度/圆角卡）
//    2. 浅色 1080×700：同结构
//    3. 深色 1080×700：主题包管理（4 内置 + 1 导入；预览/名称/作者·版本/启用/删除）
//    4. 浅色 1080×700：同结构
//    5. 深色 1080×700：字体选择（系统字体下拉 + 400/500/600 安全字重预览 + 降级状态行）
//    6. 深色 1080×700：导出当前外观成功提示（snackbar「已导出到 …」）
//    7. 深色 960×620：窄窗外观分区（侧栏 64 + 单列卡片，无横向溢出）
//
//  前置：
//    cd ui && npx vite build
//    node docs/design/after/n5/tools/state-copy.mjs
//    node scripts/serve-dist.mjs "$env:TEMP\dendrite-n5-shots\dark" 4235
//    node scripts/serve-dist.mjs "$env:TEMP\dendrite-n5-shots\light" 4236
//
//  运行：
//    node docs/design/after/n5/tools/capture.mjs docs/design/after/n5
//  可选环境变量：SHOT_PORT / SHOT_DARK_BASE / SHOT_LIGHT_BASE
//
//  零第三方依赖：CDP（Edge headless）+ Node 内置 WebSocket。
// =============================================================================

import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";
import process from "node:process";

const PORT = Number(process.env.SHOT_PORT || 9541);
const DARK = process.env.SHOT_DARK_BASE || "http://localhost:4235";
const LIGHT = process.env.SHOT_LIGHT_BASE || "http://localhost:4236";
const OUT = process.argv[2] || "docs/design/after/n5";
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

  async evaluate(expression) {
    const result = await this.send("Runtime.evaluate", {
      expression,
      returnByValue: true,
      awaitPromise: true,
    });
    if (result.exceptionDetails) {
      throw new Error(result.exceptionDetails.exception?.description ?? result.exceptionDetails.text);
    }
    return result.result.value;
  }
}

/** 截图清单：query 是 `?` 后的深链接参数；viewport 覆盖窗口尺寸；scroll 先滚到元素。 */
const SHOTS = [
  {
    file: "dark-appearance-1080x700.png",
    base: DARK,
    query: "page=settings&anchor=look&lang=zh-CN",
  },
  {
    file: "light-appearance-1080x700.png",
    base: LIGHT,
    query: "page=settings&anchor=look&lang=zh-CN",
  },
  {
    file: "dark-theme-packs-1080x700.png",
    base: DARK,
    query: "page=settings&anchor=look&lang=zh-CN",
    scroll: ".theme-packs-card",
  },
  {
    file: "light-theme-packs-1080x700.png",
    base: LIGHT,
    query: "page=settings&anchor=look&lang=zh-CN",
    scroll: ".theme-packs-card",
  },
  {
    file: "dark-font-selection-1080x700.png",
    base: DARK,
    query: "page=settings&anchor=look&lang=zh-CN",
    scroll: ".font-card",
  },
  {
    file: "light-font-selection-1080x700.png",
    base: LIGHT,
    query: "page=settings&anchor=look&lang=zh-CN",
    scroll: ".font-card",
  },
  {
    file: "dark-motion-navigation-1080x700.png",
    base: DARK,
    query: "page=settings&anchor=look&lang=zh-CN",
    scroll: ".motion-card",
  },
  {
    file: "light-motion-navigation-1080x700.png",
    base: LIGHT,
    query: "page=settings&anchor=look&lang=zh-CN",
    scroll: ".motion-card",
  },
  {
    file: "dark-theme-pack-export-1080x700.png",
    base: DARK,
    query: "page=settings&anchor=look&lang=zh-CN",
    scroll: ".theme-packs-card",
    click: ".settings-actions button",
    clickText: "导出当前外观",
  },
  {
    file: "dark-appearance-960x620.png",
    base: DARK,
    query: "page=settings&anchor=look&lang=zh-CN",
    viewport: [960, 620],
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
  const profile = path.join(process.env.TEMP || ".", `dendrite-n5-shots-${Date.now()}`);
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
      await sleep(1800);
      if (shot.scroll) {
        await session.evaluate(
          `(() => { const el = document.querySelector(${JSON.stringify(shot.scroll)}); if (el) el.scrollIntoView({ block: "center" }); return Boolean(el); })()`,
        );
        await sleep(500);
      }
      if (shot.click) {
        await session.evaluate(
          `(() => { const els = [...document.querySelectorAll(${JSON.stringify(shot.click)})]; const el = els.find((item) => (item.textContent ?? "").includes(${JSON.stringify(shot.clickText ?? "")})); if (el) el.click(); return Boolean(el); })()`,
        );
        await sleep(650);
      }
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
