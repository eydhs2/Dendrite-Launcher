// =============================================================================
//  静态托管 ui/dist（用于对**生产构建**跑 UI 自检）
//
//  为什么需要它：
//    `pnpm dev` 的 HMR 在连续改动多个模块后，可能让同一个 Context 出现两份实例，
//    表现为 "useStore 必须在 StoreProvider 内使用" 这类**假报错**。
//    要判断"到底是不是真 bug"，最靠谱的办法是对构建产物跑一遍。
//
//  用法：
//    pnpm --dir ui build
//    node scripts/serve-dist.mjs ui/dist 4173     # 另开一个终端
//    SHOT_BASE=http://localhost:4173 node scripts/ui-check.mjs
// =============================================================================

import { createServer } from "node:http";
import { readFile } from "node:fs/promises";
import { extname, join, normalize } from "node:path";
import process from "node:process";

const root = process.argv[2] ?? "ui/dist";
const port = Number(process.argv[3] ?? 4173);

const TYPES = {
  ".html": "text/html; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".svg": "image/svg+xml",
  ".png": "image/png",
  ".jpg": "image/jpeg",
  ".webp": "image/webp",
  ".json": "application/json",
  ".ico": "image/x-icon",
};

/** 挡住 `..` 穿越：只允许 root 之内的文件。 */
function resolveSafe(pathname) {
  const relative = pathname === "/" ? "index.html" : pathname.replace(/^\/+/, "");
  const resolved = normalize(join(root, relative));
  return resolved.startsWith(normalize(root)) ? resolved : null;
}

createServer(async (request, response) => {
  const url = new URL(request.url ?? "/", "http://localhost");
  const file = resolveSafe(url.pathname);
  try {
    if (!file) throw new Error("outside root");
    const body = await readFile(file);
    response.writeHead(200, {
      "content-type": TYPES[extname(file)] ?? "application/octet-stream",
    });
    response.end(body);
  } catch {
    // SPA 回退：未知路径一律交给 index.html（深链接 ?page=… 也能打开）
    try {
      const body = await readFile(join(root, "index.html"));
      response.writeHead(200, { "content-type": TYPES[".html"] });
      response.end(body);
    } catch {
      response.writeHead(404).end("ui/dist 不存在，先执行 pnpm build");
    }
  }
}).listen(port, "127.0.0.1", () => {
  console.log(`serving ${root} on http://localhost:${port}`);
});
