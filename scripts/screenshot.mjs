// =============================================================================
//  UI 截图冒烟（视觉回归用）
//
//  背景：Edge/Chromium 新版本已经不再支持 `--screenshot` 参数（跑完不落文件），
//  所以这里用 CDP（Chrome DevTools Protocol）直接驱动：
//    1. 启动 headless Edge 并开 --remote-debugging-port；
//    2. 用 Node 内置 fetch 取 /json/list 拿到页面的 WebSocket 地址；
//    3. 用 Node 内置 WebSocket 发 Page.navigate / Page.captureScreenshot。
//  零第三方依赖（不需要 puppeteer / playwright）。
//
//  用法：
//    pnpm dev            # 另开一个终端，起 vite
//    node scripts/screenshot.mjs <输出目录> <页面...>
//
//  示例：
//    node scripts/screenshot.mjs ../shots home instances settings
//    node scripts/screenshot.mjs ../shots "settings?tab=about"
//
//  说明：页面路径走 `?page=<id>` 深链接；设置页的二级标签走 `?tab=<id>`。
// =============================================================================

import { spawn } from "node:child_process";
import { mkdir, writeFile, readFile } from "node:fs/promises";
import ts from "../ui/node_modules/typescript/lib/typescript.js";

async function referenceBoard() {
  const source = await readFile(new URL('../ui/src/PlayerHead.tsx', import.meta.url), 'utf8');
  const runtime = ts.transpileModule(source.split('interface PlayerHeadProps')[0]
    .replace(/^import .*;$/gm, '').replace(/export /g, ''),
    {compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.None}}).outputText;
  const root = new URL('../hmcl_reference/', import.meta.url);
  const image = async name => 'data:image/png;base64,' + (await readFile(new URL(name, root))).toString('base64');
  const steve = await image('HMCLCore/src/main/resources/assets/img/skin/wide/steve.png');
  const icons = await Promise.all(['grass','forge','fabric'].map(name => image('HMCL/src/main/resources/assets/img/'+name+'.png')));
  return `(async()=>{
    ${runtime}
    const texture=new Image(); texture.src=${JSON.stringify(steve)}; await texture.decode();
    document.body.innerHTML='<main style="padding:40px;background:#F8F9FA;color:#202124;font:16px Segoe UI,Microsoft YaHei,sans-serif;height:100vh"><h1 style="font-size:28px">本地 HMCL 原始素材 · 渲染对照</h1><p style="color:#5F6368">同一张原始 Steve 皮肤；右侧独立 Canvas 三面投影，不复制 Java 业务代码。</p><section id="heads" style="display:flex;gap:28px;margin-top:32px"></section><h2 style="margin-top:36px">真实默认图标（原始 PNG，不是文字色块）</h2><section id="logos" style="display:flex;gap:28px"></section><p style="color:#5F6368;margin-top:24px">二维对照依据 TexturesLoader:250–268 重现；配饰为测试添加的半透明金色头盔，非玩家实际皮肤。</p><p style="color:#5F6368">图片来源：HMCL · Copyright (C) huangyuhui and contributors · GPLv3 及上游附加条款</p></main>';
    const card=(label,parent)=>{const d=document.createElement('div');d.style='background:#fff;border-radius:16px;padding:24px;min-width:230px;box-shadow:0 1px 3px #0001'; const c=document.createElement('canvas');c.width=c.height=160;c.style='display:block;margin:0 auto 18px';d.append(c);const p=document.createElement('div');p.textContent=label;d.append(p);document.querySelector(parent).append(d);return c.getContext('2d');};
    let g=card('HMCL 二维 Avatar（逻辑重现）','#heads');g.imageSmoothingEnabled=false;g.drawImage(texture,8,8,8,8,9,9,142,142);g.drawImage(texture,40,8,8,8,0,0,160,160);
    g=card('本次：Y 30° / X 20° 三面头像','#heads');renderHead(g,texture,64,160);
    const helmet=document.createElement('canvas');helmet.width=helmet.height=64;const h=helmet.getContext('2d');h.drawImage(texture,0,0);h.clearRect(32,0,32,16);h.fillStyle='rgba(244,180,0,0.78)';h.fillRect(40,0,8,8);h.fillRect(40,8,8,2);h.fillRect(48,8,8,5);h.fillRect(40,10,1,3);h.fillRect(47,10,1,3);
    g=card('本次：半透明头盔 / 外层 9÷8','#heads');renderHead(g,helmet,64,160);
    for(const [i,label] of ['原版 · 草方块','Forge · 铁砧','Fabric · 羊皮纸'].entries()){const g=card(label,'#logos');const img=new Image();img.src=${JSON.stringify(icons)}[i];await img.decode();g.imageSmoothingEnabled=false;g.drawImage(img,16,16,128,128);}
  })()`;
}
import { existsSync } from "node:fs";
import path from "node:path";
import process from "node:process";

const PORT = Number(process.env.SHOT_PORT || 9333);
const BASE = process.env.SHOT_BASE || "http://localhost:1420";
const WIDTH = Number(process.env.SHOT_WIDTH || 1280);
const HEIGHT = Number(process.env.SHOT_HEIGHT || 860);
const SETTLE_MS = Number(process.env.SHOT_SETTLE_MS || 900);

const EDGE_CANDIDATES = [
  "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe",
  "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
  "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
];

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function findBrowser() {
  for (const candidate of EDGE_CANDIDATES) {
    if (existsSync(candidate)) return candidate;
  }
  throw new Error("找不到 Edge / Chrome 可执行文件，可用 SHOT_BROWSER 指定");
}

async function waitForDevTools(timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const response = await fetch(`http://127.0.0.1:${PORT}/json/version`);
      if (response.ok) return;
    } catch {
      // 还没起来，继续等
    }
    await sleep(200);
  }
  throw new Error("等不到 DevTools 端口，浏览器可能没起来");
}

/** CDP 会话：id → resolve 的简易请求/响应配对。 */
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

  close() {
    this.socket.close();
  }
}

async function main() {
  const [outDirArg, ...pages] = process.argv.slice(2);
  if (!outDirArg) {
    console.error("用法：node scripts/screenshot.mjs <输出目录> <页面...>");
    process.exit(2);
  }
  const outDir = path.resolve(outDirArg);
  await mkdir(outDir, { recursive: true });

  const browser = process.env.SHOT_BROWSER || findBrowser();
  const profile = path.join(
    process.env.TEMP || process.env.TMP || ".",
    `dendrite-shot-profile-${Date.now()}`,
  );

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
    const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
    const target = list.find((item) => item.type === "page");
    if (!target) throw new Error("没有可用的页面 target");

    const session = await Session.open(target.webSocketDebuggerUrl);
    await session.send("Page.enable");
    await session.send("Runtime.enable");
    await session.send("Emulation.setDeviceMetricsOverride", {
      width: WIDTH,
      height: HEIGHT,
      deviceScaleFactor: 1,
      mobile: false,
    });

    for (const page of pages) {
      const url = page.startsWith("http") ? page : `${BASE}/?page=${page}`;
      const name = page.replace(/[^\w.-]+/g, "_");
      await session.send("Page.navigate", { url });
      // SPA 首屏由 React 渲染，导航事件本身不保证像素已就绪，固定等一小段
      await sleep(SETTLE_MS);
      const shot = await session.send("Page.captureScreenshot", { format: "png" });
      const file = path.join(outDir, `${name}.png`);
      await writeFile(file, Buffer.from(shot.data, "base64"));
      console.log(`已截图 ${file}`);
      if (process.env.SHOT_AVATAR_DETAIL === "1" && page === "home") {
        const rect = await session.send("Runtime.evaluate", {
          expression: "(() => { const r=document.querySelector('.title-account').getBoundingClientRect(); return {x:r.x-4,y:Math.max(0,r.y-2),width:r.width+8,height:r.height+4,scale:4}; })()",
          returnByValue: true,
        });
        const detail = await session.send("Page.captureScreenshot", {
          format: "png", clip: rect.result.value,
        });
        await writeFile(path.join(outDir, "avatar-detail.png"), Buffer.from(detail.data, "base64"));
        console.log("已截图头像胶囊4倍细节");
      }
      if (process.env.SHOT_REFERENCE_BOARD === "1" && page === "home") {
        const evaluated = await session.send('Runtime.evaluate', {
          expression: await referenceBoard(), awaitPromise: true, returnByValue: true,
        });
        if (evaluated.exceptionDetails) throw new Error(evaluated.exceptionDetails.text);
        const reference = await session.send('Page.captureScreenshot', {format:'png'});
        await writeFile(path.join(outDir, 'hmcl-reference-comparison.png'), Buffer.from(reference.data,'base64'));
        console.log('已截图本地HMCL原始素材与三面配饰对照');
      }
    }

    session.close();
  } finally {
    child.kill();
    await sleep(300);
  }
}

main().catch((error) => {
  console.error(`截图失败：${error.message}`);
  process.exit(1);
});
