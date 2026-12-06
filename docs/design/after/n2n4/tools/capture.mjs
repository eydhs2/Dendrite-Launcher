// =============================================================================
//  N2/N3/N4 · 实例页 / 下载页 / 主页 截图（docs/design/after/n2n4/）
//
//  对 **生产构建**（有状态副本，见同目录 state-copy.mjs）拍摄：
//    实例页：深/浅 1080×700、识别问题抽屉、右键菜单、空态、960×620
//    下载页：4 个页签（游戏/模组/整合包/材质包）、缓存标识、考古视图、就地安装配置、
//            深/浅 1080×700、960×620
//    主页：深/浅 1080×700、实例切换菜单、启动右键菜单、960×620
//
//  前置：
//    cd ui && npx vite build
//    node docs/design/after/n2n4/tools/state-copy.mjs
//    node scripts/serve-dist.mjs "$env:TEMP\dendrite-n2n4-shots\dark" 4230
//    node scripts/serve-dist.mjs "$env:TEMP\dendrite-n2n4-shots\light" 4231
//
//  运行：
//    node docs/design/after/n2n4/tools/capture.mjs docs/design/after/n2n4
//  可选环境变量：SHOT_PORT / SHOT_DARK_BASE / SHOT_LIGHT_BASE / SHOT_WIDTH / SHOT_HEIGHT
//
//  零第三方依赖：CDP（Edge headless）+ Node 内置 WebSocket。
// =============================================================================

import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { mkdir, rm, writeFile } from "node:fs/promises";
import path from "node:path";
import process from "node:process";

const PORT = Number(process.env.SHOT_PORT || 9539);
const DARK = process.env.SHOT_DARK_BASE || "http://localhost:4230";
const LIGHT = process.env.SHOT_LIGHT_BASE || "http://localhost:4231";
const OUT = process.argv[2] || "docs/design/after/n2n4";
const WIDTH = Number(process.env.SHOT_WIDTH || 1080);
const HEIGHT = Number(process.env.SHOT_HEIGHT || 700);
// 只拍前 N 张（0 = 全部）：给「清理逻辑自测」用（跑一张就收尾，再核对是否残留进程/profile）。
const SHOT_LIMIT = Number(process.env.SHOT_LIMIT || 0);

const EDGE_CANDIDATES = [
  "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
];

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

// ---------------------------------------------------------------------------
//  浏览器清理：只结束「本次运行自己启动的那棵进程树」，绝不按进程名全局杀。
//
//  为什么不能只 child.kill()：Windows 上 Node 的 child.kill() 只 TerminateProcess
//  直接子进程（browser 主进程），renderer / gpu / crashpad-handler 会变成孤儿继续跑，
//  并且一直占着本次的 --user-data-dir —— 临时 profile 越积越多（曾累计 218 个 / 33 GB
//  写满磁盘），孤儿浏览器还会占着 CDP 端口，下一轮可能连到旧 profile。
//  正确顺序：先请浏览器自己 Browser.close 退出 → 仍存活才 taskkill /PID <记录的PID> /T /F
//  → 等进程树消失 → 删除本次的临时 profile。
//
//  ⚠️ 绝不要写 `taskkill /F /IM msedge.exe` 或 `Stop-Process -Name msedge -Force`：
//  那会把用户正在用的 Edge 一起杀掉（详见 docs/design/EDGE-STABILITY.md）。
// ---------------------------------------------------------------------------
const CHILD = { current: null };
const PROFILE = { path: null };

function killBrowserTree(child) {
  if (!child || !child.pid || child.exitCode !== null) return Promise.resolve();
  if (process.platform !== "win32") {
    try {
      child.kill("SIGTERM");
    } catch {
      /* 已退出 */
    }
    return Promise.resolve();
  }
  return new Promise((resolve) => {
    // 只按**记录的 PID** 杀它自己的进程树；不写 /IM，不可能碰到用户 Edge。
    const killer = spawn("taskkill", ["/PID", String(child.pid), "/T", "/F"], { stdio: "ignore" });
    killer.on("exit", resolve);
    killer.on("error", resolve);
  });
}

async function removeProfile(profile) {
  if (!profile) return;
  // 等进程树真正退出，否则 Windows 会以文件占用拒绝删除。
  for (let attempt = 0; attempt < 25; attempt += 1) {
    try {
      await rm(profile, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
      if (!existsSync(profile)) return;
    } catch {
      /* 再等一拍重试 */
    }
    await sleep(200);
  }
  console.warn(`  ! 临时 profile 未能完全删除（可稍后用 scripts/clean-edge-sessions.ps1 清理）：${profile}`);
}

async function cleanupBrowser() {
  await killBrowserTree(CHILD.current);
  await removeProfile(PROFILE.path);
}

// Ctrl+C / 任务中止时也尽量收尾（进程被强杀时做不到，所以还有 clean-edge-sessions.ps1 兜底）。
for (const signal of ["SIGINT", "SIGTERM"]) {
  process.on(signal, async () => {
    await cleanupBrowser();
    process.exit(130);
  });
}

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
      awaitPromise: true,
      returnByValue: true,
    });
    if (result.exceptionDetails) {
      throw new Error(`页面脚本出错：${result.exceptionDetails.text}`);
    }
    return result.result?.value;
  }
}

/** 点击页面里文本等于 label 的分段项（页签 / 视图切换）。 */
const clickSegment = (label) =>
  `(() => {
    const item = [...document.querySelectorAll('.segment')]
      .find((button) => (button.textContent ?? '').trim() === ${JSON.stringify(label)});
    if (item) item.click();
    return Boolean(item);
  })()`;

/** 截图清单：query 是 `?` 后的深链接参数；viewport 覆盖窗口尺寸；action 在截图前执行。 */
const SHOTS = [
  // ---------------------------------------------------------------- 实例页
  { file: "dark-instances-1080x700.png", base: DARK, query: "page=instances&lang=zh-CN" },
  {
    file: "dark-instances-scan-issues-1080x700.png",
    base: DARK,
    query: "page=instances&lang=zh-CN&scanDrawer=1",
  },
  {
    file: "dark-instances-context-menu-1080x700.png",
    base: DARK,
    query: "page=instances&lang=zh-CN&instMenu=1",
  },
  {
    file: "dark-instances-empty-1080x700.png",
    base: DARK,
    query: "page=instances&lang=zh-CN&instances=0",
  },
  { file: "light-instances-1080x700.png", base: LIGHT, query: "page=instances&lang=zh-CN" },
  {
    file: "dark-instances-960x620.png",
    base: DARK,
    query: "page=instances&lang=zh-CN",
    viewport: [960, 620],
  },
  // ---------------------------------------------------------------- 下载页
  { file: "dark-download-game-1080x700.png", base: DARK, query: "page=download&lang=zh-CN" },
  {
    file: "dark-download-archaeology-1080x700.png",
    base: DARK,
    query: "page=download&lang=zh-CN",
    action: clickSegment("考古版本"),
  },
  {
    file: "dark-download-mod-1080x700.png",
    base: DARK,
    query: "page=download&lang=zh-CN",
    action: clickSegment("模组"),
  },
  {
    file: "dark-download-modpack-1080x700.png",
    base: DARK,
    query: "page=download&lang=zh-CN",
    action: clickSegment("整合包"),
  },
  {
    file: "dark-download-resourcepack-1080x700.png",
    base: DARK,
    query: "page=download&lang=zh-CN",
    action: clickSegment("材质包"),
  },
  {
    file: "dark-download-cache-1080x700.png",
    base: DARK,
    query: "page=download&lang=zh-CN&versionsCache=1",
  },
  { file: "light-download-game-1080x700.png", base: LIGHT, query: "page=download&lang=zh-CN" },
  {
    file: "dark-download-960x620.png",
    base: DARK,
    query: "page=download&lang=zh-CN",
    viewport: [960, 620],
  },
  // ---------------------------------------------------------------- 主页
  { file: "dark-home-1080x700.png", base: DARK, query: "page=home&lang=zh-CN" },
  {
    file: "dark-home-switch-instance-1080x700.png",
    base: DARK,
    query: "page=home&lang=zh-CN&homeSwitch=1",
  },
  {
    file: "dark-home-launch-menu-1080x700.png",
    base: DARK,
    query: "page=home&lang=zh-CN&launchMenu=1",
  },
  { file: "light-home-1080x700.png", base: LIGHT, query: "page=home&lang=zh-CN" },
  {
    file: "dark-home-960x620.png",
    base: DARK,
    query: "page=home&lang=zh-CN",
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
  const profile = path.join(process.env.TEMP || ".", `dendrite-n2n4-shots-${Date.now()}`);
  PROFILE.path = profile;
  const child = spawn(
    browser,
    [
      "--headless=new",
      "--disable-gpu",
      "--no-sandbox",
      "--hide-scrollbars",
      // 稳定性 flags：避免首次启动弹窗/后台网络/组件更新拖慢或改变渲染结果。
      "--disable-dev-shm-usage",
      "--no-first-run",
      "--no-default-browser-check",
      "--disable-background-networking",
      "--disable-component-update",
      "--disable-breakpad",
      "--disable-features=CalculateNativeWinOcclusion",
      "--disable-backgrounding-occluded-windows",
      "--disable-renderer-backgrounding",
      "--disable-background-timer-throttling",
      "--force-device-scale-factor=1",
      `--remote-debugging-port=${PORT}`,
      `--user-data-dir=${profile}`,
      `--window-size=${WIDTH},${HEIGHT}`,
      "about:blank",
    ],
    { stdio: "ignore" },
  );
  CHILD.current = child;

  try {
    await waitForDevTools();
    const target = await waitForPageTarget();
    const session = await Session.open(target.webSocketDebuggerUrl);
    await session.send("Page.enable");
    await session.send("Runtime.enable");
    await setViewport(session, WIDTH, HEIGHT);

    const shots = SHOT_LIMIT > 0 ? SHOTS.slice(0, SHOT_LIMIT) : SHOTS;
    for (const shot of shots) {
      const [width, height] = shot.viewport ?? [WIDTH, HEIGHT];
      await setViewport(session, width, height);
      await session.send("Page.navigate", { url: `${shot.base}/?${shot.query}` });
      // 首屏（Core 模拟连接 + 清单缓存 + 弹层触发）稳定下来再拍
      await sleep(2000);
      if (shot.action) {
        await session.evaluate(shot.action);
        await sleep(1200);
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
    // 已发 Browser.close；仍存活则只结束本次启动的进程树，并删掉临时 profile。
    await cleanupBrowser();
  }
  const taken = SHOT_LIMIT > 0 ? Math.min(SHOT_LIMIT, SHOTS.length) : SHOTS.length;
  console.log(`\n共 ${taken} 张截图 → ${OUT}（临时 profile 已清理，无进程残留）`);
}

main().catch((error) => {
  console.error(`截图失败：${error.message}`);
  process.exit(1);
});
