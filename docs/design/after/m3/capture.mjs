// =============================================================================
//  M3 · Java 分区截图 + 全站文案密度审计（一次性采集脚本，产物随文档入库）
//
//  为什么单独写一个：scripts/screenshot.mjs 只支持「打开页面 → 静态截图」，
//  而 M3 的验收需要真实交互后的状态（已安装展开 / 下载抽屉 / 安装进度 /
//  默认 Java 切换 / 无 Java 空态）。这里复用同样的 CDP 做法，多做了几步：
//    1. 页面内点击与受控表单操作；
//    2. 空态用 CDP 垫片：在 home 页把 __TAURI_INTERNALS__.invoke 的
//       get_java_env 改成返回空清单，再 SPA 切到设置 → Java；
//    3. 逐页滚动，量「每屏解释性文字行数」，输出 copy-audit.json。
//
//  前置：node scripts/serve-dist.mjs ui/dist 4195（后台）
//  用法：
//    $env:SHOT_BASE="http://localhost:4195"; $env:SHOT_PORT="9460"
//    node docs/design/after/m3/capture.mjs
// =============================================================================

import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { mkdir, writeFile } from "node:fs/promises";
import path from "node:path";
import process from "node:process";

const PORT = Number(process.env.SHOT_PORT || 9460);
const BASE = process.env.SHOT_BASE || "http://localhost:4195";
const OUT = path.resolve(process.env.SHOT_OUT || "docs/design/after/m3");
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
  throw new Error("找不到 Edge / Chrome；可用 SHOT_BROWSER 指定");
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

/** 页面内小工具：等元素/轮询 + 点击包含某段文字的按钮。 */
const HELPERS = `
  const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
  const waitFor = async (selector, timeout = 6000) => {
    const deadline = Date.now() + timeout;
    while (Date.now() < deadline) {
      const el = document.querySelector(selector);
      if (el) return el;
      await sleep(100);
    }
    return null;
  };
  const clickByText = (selector, text) => {
    const el = [...document.querySelectorAll(selector)]
      .find((item) => (item.textContent ?? '').includes(text));
    if (el) el.click();
    return Boolean(el);
  };
`;

/** 文案密度：逐屏统计「段落级解释性文字」的渲染行数。 */
const COPY_DENSITY = `
  ${HELPERS}
  const scroller = document.querySelector('.ds-page');
  if (!scroller) return { error: 'no .ds-page' };
  const selector = [
    'p', '.ds-empty-desc', '.ds-error-message', '.dialog-help',
    '.finding-advice', '.exit-finding-advice', '.banner > span',
  ].join(',');
  const excluded = [
    'button', '.btn', '.chip', '.segmented', '.setting-row', '.exit-action',
    '.finding-action', '.install-action', 'label', '.content-card', '.version-table',
    'table', 'pre', 'code', '.dialog', '.drawer', '.snackbar', '.mono', '.terms-gate',
  ].join(',');
  const measure = () => {
    const vh = window.innerHeight;
    const items = [];
    for (const el of document.querySelectorAll(selector)) {
      if (el.closest(excluded)) continue;
      const text = (el.textContent || '').trim().replace(/\\s+/g, ' ');
      if (text.length < 8) continue;
      const rect = el.getBoundingClientRect();
      const top = Math.max(rect.top, 0);
      const bottom = Math.min(rect.bottom, vh);
      if (bottom - top < 6) continue;
      const style = getComputedStyle(el);
      const lh = parseFloat(style.lineHeight) || 16;
      const lines = Math.max(1, Math.round((bottom - top) / lh));
      items.push({ lines, text: text.slice(0, 46) });
    }
    return {
      scrollTop: Math.round(scroller.scrollTop),
      lines: items.reduce((sum, item) => sum + item.lines, 0),
      items,
    };
  };
  const viewports = [];
  const step = Math.max(240, window.innerHeight - 120);
  scroller.scrollTop = 0;
  await sleep(200);
  for (let top = 0; top <= scroller.scrollHeight + step && viewports.length < 40; top += step) {
    scroller.scrollTop = top;
    await sleep(140);
    viewports.push(measure());
  }
  scroller.scrollTop = 0;
  const worst = viewports.reduce((best, item) => (item.lines > best.lines ? item : best), viewports[0]);
  return { url: location.search, viewports, worst };
`;

async function main() {
  await mkdir(OUT, { recursive: true });
  const browser = process.env.SHOT_BROWSER || findBrowser();
  const profile = path.join(process.env.TEMP || ".", `dendrite-m3-${Date.now()}`);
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
    // 截图/审计前先写一次「条款已同意」：否则首启门槛会盖住整页（M2 截图同款做法）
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

    const navigate = async (query, wait = 1800) => {
      await session.send("Page.navigate", { url: `${BASE}/?page=${query}` });
      await sleep(wait);
    };
    const shot = async (name) => {
      const png = await session.send("Page.captureScreenshot", { format: "png" });
      const file = path.join(OUT, `${name}.png`);
      await writeFile(file, Buffer.from(png.data, "base64"));
      shots.push(path.relative(process.cwd(), file));
      console.log(`已截图 ${file}`);
    };

    // ---- Java 分区：有 Java（默认收起） --------------------------------
    await navigate("settings&tab=java", 2400);
    await shot("01-java-section");

    // ---- 已安装 N 个展开 ------------------------------------------------
    await session.evaluate(`${HELPERS}
      clickByText('.java-installed-toggle', '已安装');
      await sleep(400);
    `);
    await shot("02-java-installed-expanded");

    // ---- 默认 Java：一步切换（下拉选具体运行时） ----------------------
    await session.evaluate(`${HELPERS}
      clickByText('.java-installed-toggle', '已安装');
      await sleep(300);
    `);
    await session.evaluate(`${HELPERS}
      const select = [...document.querySelectorAll('.java-settings select')]
        .find((item) => [...item.options].some((option) => (option.textContent ?? '').includes('自动选择')));
      if (!select) throw new Error('默认 Java 下拉没有渲染');
      const option = [...select.options].find((item) => item.value !== '');
      const setter = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value').set;
      setter.call(select, option.value);
      select.dispatchEvent(new Event('change', { bubbles: true }));
      await sleep(700);
    `);
    await shot("03-java-default-switch");
    await session.evaluate(`${HELPERS}
      const select = [...document.querySelectorAll('.java-settings select')]
        .find((item) => [...item.options].some((option) => (option.textContent ?? '').includes('自动选择')));
      const setter = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value').set;
      setter.call(select, '');
      select.dispatchEvent(new Event('change', { bubbles: true }));
      // 等 toast 自己消失，别让下一张抽屉截图叠着「已恢复自动选择」
      await sleep(4600);
    `);

    // ---- 下载 Java 抽屉（版本 + 大小 + 安装） --------------------------
    await session.evaluate(`${HELPERS}
      clickByText('.java-settings button', '下载 Java');
      const drawer = await waitFor('.drawer');
      if (!drawer) throw new Error('下载抽屉没有打开');
      await sleep(700);
    `);
    await shot("04-java-download-drawer");

    // ---- 安装进度（抽屉内） --------------------------------------------
    await session.evaluate(`${HELPERS}
      const install = [...document.querySelectorAll('.drawer .java-candidate button')]
        .find((button) => (button.textContent ?? '').includes('安装'));
      if (!install) throw new Error('抽屉里没有安装按钮');
      install.click();
      await sleep(360);
    `);
    await shot("05-java-installing");
    await session.evaluate(`${HELPERS}
      await sleep(1500);
      const close = document.querySelector('.drawer-head .icon-btn');
      if (close) close.click();
      await sleep(400);
    `);

    // ---- 无 Java 空态：垫片 get_java_env → 空清单，再 SPA 切到设置 -----
    await navigate("home", 1800);
    const patched = await session.evaluate(`${HELPERS}
      const internals = window.__TAURI_INTERNALS__;
      if (!internals || typeof internals.invoke !== 'function') return false;
      const original = internals.invoke.bind(internals);
      internals.invoke = (cmd, args, options) => {
        if (cmd === 'get_java_env') {
          return Promise.resolve({
            runtimes: [],
            recommendedIndex: -1,
            scanDurationMs: 12,
            warnings: [],
            scannedLocations: [],
          });
        }
        return original(cmd, args, options);
      };
      await sleep(200);
      // SPA 切页：不刷新文档，垫片才会继续生效
      const settings = [...document.querySelectorAll('.nav-item')]
        .find((item) => (item.textContent ?? '').includes('设置'));
      if (!settings) return false;
      settings.click();
      await sleep(900);
      clickByText('.settings-nav-item', 'Java');
      await sleep(1400);
      return Boolean(document.querySelector('.java-settings'));
    `);
    if (!patched) throw new Error("空态垫片没有生效（.java-settings 未渲染）");
    await shot("06-java-empty");

    // ---- 全站文案密度审计（7 个页面） ----------------------------------
    const audit = { viewport: `${WIDTH}x${HEIGHT}`, pages: {} };
    for (const page of ["home", "instances", "download", "install", "settings", "accounts", "crash"]) {
      await navigate(page, 2000);
      // 设置页滚到 Java 分区也测一遍
      const result = await session.evaluate(COPY_DENSITY);
      audit.pages[page] = result;
      console.log(
        `${page}: 每屏解释性文字最多 ${result.worst?.lines ?? 0} 行` +
          (result.worst?.lines > 3 ? `（scrollTop=${result.worst.scrollTop}）` : ""),
      );
    }
    await writeFile(path.join(OUT, "copy-audit.json"), JSON.stringify(audit, null, 2));
    console.log(`已写入 ${path.join(OUT, "copy-audit.json")}`);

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
