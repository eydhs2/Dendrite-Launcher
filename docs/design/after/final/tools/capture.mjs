// =============================================================================
//  M8 · 最终截图（docs/design/after/final/）
//
//  对 **生产构建** 拍摄：1080×700，深/浅 × 中/英 × 主要页面 + 交互态。
//
//  前置：
//    cd ui && npx vite build
//    # 有状态副本（已注入「条款已同意 + 引导已完成 + 外观 scheme」，
//    #  与 detect 用的是同一套副本；见 docs/design/after/final/tools/README.md）
//    SHOT_DARK_BASE=http://localhost:4230
//    SHOT_LIGHT_BASE=http://localhost:4231
//    SHOT_PRISTINE_BASE=http://localhost:4232   # ui/dist，首次启动（引导）
//
//  运行：
//    node docs/design/after/final/tools/capture.mjs [输出目录]
//
//  零第三方依赖：CDP（Edge headless）+ Node 内置 WebSocket。
// =============================================================================

import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { mkdir, rm, writeFile } from "node:fs/promises";
import path from "node:path";
import process from "node:process";

const PORT = Number(process.env.SHOT_PORT || 9531);
const DARK = process.env.SHOT_DARK_BASE || "http://localhost:4230";
const LIGHT = process.env.SHOT_LIGHT_BASE || "http://localhost:4231";
const PRISTINE = process.env.SHOT_PRISTINE_BASE || "http://localhost:4232";
const OUT = process.argv[2] || "docs/design/after/final";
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

async function capture(session, file) {
  const { data } = await session.send("Page.captureScreenshot", { format: "png", fromSurface: true });
  await writeFile(path.join(OUT, file), Buffer.from(data, "base64"));
  console.log(`saved ${file}`);
}

async function navigate(session, base, query, waitMs) {
  await session.send("Page.navigate", { url: `${base}/?${query}` });
  await sleep(waitMs);
}

/** 在页面里点击某元素的快捷脚本（带等待）。 */
const clickScript = (selector, waitMs = 700) => `
  const el = document.querySelector(${JSON.stringify(selector)});
  if (!el) return "missing: " + ${JSON.stringify(selector)};
  el.click();
  await new Promise((resolve) => setTimeout(resolve, ${waitMs}));
  return "clicked: " + ${JSON.stringify(selector)};
`;

const clickTextScript = (selector, text, waitMs = 700) => `
  const el = [...document.querySelectorAll(${JSON.stringify(selector)})]
    .find((item) => (item.textContent || "").trim().includes(${JSON.stringify(text)}));
  if (!el) return "missing: " + ${JSON.stringify(text)};
  el.click();
  await new Promise((resolve) => setTimeout(resolve, ${waitMs}));
  return "clicked: " + ${JSON.stringify(text)};
`;

const clickLogoSixTimes = `
  const brand = document.querySelector(".title-bar .brand");
  if (!brand) return "missing: logo";
  for (let index = 0; index < 5; index += 1) {
    brand.click();
    await new Promise((resolve) => setTimeout(resolve, 70));
  }
  await new Promise((resolve) => setTimeout(resolve, 2400));
  return "clicked: logo x5";
`;

/**
 * 截图清单。
 *
 * `query` 用 `page=&lang=` 深链接；`prep` 是依次在页面里执行的脚本（交互态）。
 * `skipNavigate` = 不重新导航，沿用上一张的页面（用于引导流程连续截图）。
 */
const SHOTS = [
  // ---- 深色 · 中文：全部一级页面 ----
  { file: "zh-dark-01-home.png", base: DARK, query: "page=home&lang=zh-CN" },
  { file: "zh-dark-02-instances.png", base: DARK, query: "page=instances&lang=zh-CN" },
  {
    file: "zh-dark-03-instance-drawer.png",
    base: DARK,
    query: "page=instances&lang=zh-CN",
    prep: [clickScript(".instance-card-head", 900)],
  },
  { file: "zh-dark-04-download.png", base: DARK, query: "page=download&lang=zh-CN" },
  {
    file: "zh-dark-05-download-detail.png",
    base: DARK,
    query: "page=download&lang=zh-CN",
    prep: [clickTextScript(".download-tabs .segment", "模组", 1200), clickScript(".content-card", 1000)],
  },
  { file: "zh-dark-06-install.png", base: DARK, query: "page=install&lang=zh-CN" },
  { file: "zh-dark-07-settings-look.png", base: DARK, query: "page=settings&anchor=look&lang=zh-CN" },
  { file: "zh-dark-08-settings-launch.png", base: DARK, query: "page=settings&anchor=launch&lang=zh-CN" },
  { file: "zh-dark-09-settings-network.png", base: DARK, query: "page=settings&anchor=network&lang=zh-CN" },
  { file: "zh-dark-10-settings-account.png", base: DARK, query: "page=settings&anchor=account&lang=zh-CN" },
  { file: "zh-dark-11-settings-java.png", base: DARK, query: "page=settings&anchor=java&lang=zh-CN" },
  { file: "zh-dark-12-settings-about.png", base: DARK, query: "page=settings&anchor=about&lang=zh-CN" },
  { file: "zh-dark-13-accounts.png", base: DARK, query: "page=accounts&lang=zh-CN" },
  { file: "zh-dark-14-crash.png", base: DARK, query: "page=crash&lang=zh-CN" },
  { file: "zh-dark-15-terms.png", base: DARK, query: "page=terms&lang=zh-CN" },
  { file: "zh-dark-16-about.png", base: DARK, query: "page=about&lang=zh-CN" },
  {
    file: "zh-dark-17-logo-easter-egg.png",
    base: DARK,
    query: "page=home&lang=zh-CN",
    prep: [clickLogoSixTimes],
  },

  // ---- 深色 · 英文 ----
  { file: "en-dark-01-home.png", base: DARK, query: "page=home&lang=en-US" },
  { file: "en-dark-02-instances.png", base: DARK, query: "page=instances&lang=en-US" },
  { file: "en-dark-03-download.png", base: DARK, query: "page=download&lang=en-US" },
  { file: "en-dark-04-settings-look.png", base: DARK, query: "page=settings&anchor=look&lang=en-US" },
  { file: "en-dark-05-settings-java.png", base: DARK, query: "page=settings&anchor=java&lang=en-US" },
  { file: "en-dark-06-about.png", base: DARK, query: "page=about&lang=en-US" },
  { file: "en-dark-07-accounts.png", base: DARK, query: "page=accounts&lang=en-US" },
  {
    file: "en-dark-08-logo-easter-egg.png",
    base: DARK,
    query: "page=home&lang=en-US",
    prep: [clickLogoSixTimes],
  },

  // ---- 浅色 · 中文 ----
  { file: "zh-light-01-home.png", base: LIGHT, query: "page=home&lang=zh-CN" },
  { file: "zh-light-02-instances.png", base: LIGHT, query: "page=instances&lang=zh-CN" },
  { file: "zh-light-03-download.png", base: LIGHT, query: "page=download&lang=zh-CN" },
  { file: "zh-light-04-settings-look.png", base: LIGHT, query: "page=settings&anchor=look&lang=zh-CN" },
  { file: "zh-light-05-about.png", base: LIGHT, query: "page=about&lang=zh-CN" },
  { file: "zh-light-06-crash.png", base: LIGHT, query: "page=crash&lang=zh-CN" },
  { file: "zh-light-07-accounts.png", base: LIGHT, query: "page=accounts&lang=zh-CN" },

  // ---- 浅色 · 英文 ----
  { file: "en-light-01-home.png", base: LIGHT, query: "page=home&lang=en-US" },
  { file: "en-light-02-download.png", base: LIGHT, query: "page=download&lang=en-US" },
  { file: "en-light-03-settings-look.png", base: LIGHT, query: "page=settings&anchor=look&lang=en-US" },
  { file: "en-light-04-about.png", base: LIGHT, query: "page=about&lang=en-US" },

  // ---- 首次引导（pristine：全新浏览器 profile → first-run 三步）----
  {
    file: "zh-dark-18-onboarding-welcome.png",
    base: PRISTINE,
    query: "page=home&lang=zh-CN",
    wait: 2200,
  },
  {
    file: "zh-dark-19-onboarding-terms-locked.png",
    base: PRISTINE,
    query: "page=home&lang=zh-CN",
    skipNavigate: true,
    prep: [clickTextScript(".onboarding-welcome button", "开始", 800)],
  },
  {
    file: "zh-dark-20-onboarding-terms-read.png",
    base: PRISTINE,
    query: "page=home&lang=zh-CN",
    skipNavigate: true,
    prep: [clickScript(".onboarding-scroll-bottom", 900)],
  },
  {
    file: "zh-dark-21-onboarding-selfcheck.png",
    base: PRISTINE,
    query: "page=home&lang=zh-CN",
    skipNavigate: true,
    prep: [clickScript(".onboarding-agree", 1600)],
  },
];

async function main() {
  await mkdir(OUT, { recursive: true });
  const browser = findBrowser();
  const profile = path.join(process.env.TEMP || ".", `dendrite-m8-final-${Date.now()}`);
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
    await session.send("Emulation.setDeviceMetricsOverride", {
      width: WIDTH,
      height: HEIGHT,
      deviceScaleFactor: 1,
      mobile: false,
    });

    const shots = SHOT_LIMIT > 0 ? SHOTS.slice(0, SHOT_LIMIT) : SHOTS;
    for (const shot of shots) {
      if (!shot.skipNavigate) {
        await navigate(session, shot.base, shot.query, shot.wait ?? 1700);
      } else {
        await sleep(300);
      }
      for (const prep of shot.prep ?? []) {
        const result = await session.evaluate(prep);
        if (typeof result === "string" && result.startsWith("missing")) {
          console.warn(`  ! ${shot.file}: ${result}`);
        }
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
