#!/usr/bin/env node
/**
 * 键盘输入回归：连上正在运行的 Tauri 窗口（WebView2 远程调试端口），
 * 检查「输入框能否获得焦点、按键能否真正改变 value」。
 *
 * 为什么需要它：UI 自检（scripts/ui-check.mjs）只在静态页面里跑断言，
 * 从来没有验证过**真实窗口里的键盘输入**。键盘输入完全失效这种 P0 级 bug
 * 靠肉眼点一下才发现，必须在 CI 之外有一个可重复的探针。
 *
 * 用法：
 *   1) 启动应用时给 WebView2 开调试端口：
 *      $env:WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS="--remote-debugging-port=9333"
 *      dist\Dendrite-Launcher-<ver>-portable-x64\dendrite-launcher.exe
 *   2) node scripts/check-keyboard.mjs [port] [page]
 *      默认 9333，默认 page=home（会先导航到该页）。
 *
 * 退出码：0 = 键盘输入正常；1 = 有问题（输出哪一步失败）。
 */

const PORT = Number(process.argv[2] || 9333);
const PAGE = process.argv[3] || "home";
const TARGET_URL = process.argv[4] || "";
const BASE = `http://127.0.0.1:${PORT}`;

class Session {
  constructor(socket) {
    this.socket = socket;
    this.pending = new Map();
    this.nextId = 1;
    socket.addEventListener("message", (event) => {
      let message;
      try {
        message = JSON.parse(event.data);
      } catch {
        return;
      }
      const entry = this.pending.get(message.id);
      if (!entry) return;
      this.pending.delete(message.id);
      if (message.error) entry.reject(new Error(message.error.message));
      else entry.resolve(message.result);
    });
  }

  static async open(url) {
    const socket = new WebSocket(url);
    await new Promise((resolve, reject) => {
      socket.addEventListener("open", resolve, { once: true });
      socket.addEventListener("error", () => reject(new Error("WebSocket 连接失败")), { once: true });
    });
    return new Session(socket);
  }

  send(method, params = {}) {
    const id = this.nextId++;
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject });
      this.socket.send(JSON.stringify({ id, method, params }));
    });
  }

  async evaluate(expression) {
    const result = await this.send("Runtime.evaluate", {
      expression,
      awaitPromise: true,
      returnByValue: true,
      userGesture: true,
    });
    if (result.exceptionDetails) {
      throw new Error(result.exceptionDetails.exception?.description || "页面脚本异常");
    }
    return result.result.value;
  }

  close() {
    try {
      this.socket.close();
    } catch {
      /* ignore */
    }
  }
}

async function waitForTarget(timeoutMs = 15000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const response = await fetch(`${BASE}/json/list`);
      const targets = await response.json();
      const page = targets.find((target) => target.type === "page" && target.webSocketDebuggerUrl);
      if (page) return page;
    } catch {
      /* 还没起来 */
    }
    await new Promise((resolve) => setTimeout(resolve, 300));
  }
  throw new Error(`在 ${timeoutMs}ms 内没等到 ${BASE}/json/list（应用是否带调试端口启动？）`);
}

const problems = [];
const report = (ok, label, detail) => {
  console.log(`${ok ? "[PASS]" : "[FAIL]"} ${label}${detail ? "：" + detail : ""}`);
  if (!ok) problems.push(`${label}${detail ? "：" + detail : ""}`);
};

const session = await Session.open((await waitForTarget()).webSocketDebuggerUrl);
try {
  await session.send("Page.enable");
  await session.send("Runtime.enable");

  // 导航到目标页：能直接给 URL（浏览器预览）就 Page.navigate，否则改查询参数后 reload
  if (TARGET_URL) {
    await session.send("Page.navigate", { url: TARGET_URL });
    await new Promise((resolve) => setTimeout(resolve, 1500));
  } else {
    await session.evaluate(
      `(() => { const url = new URL(location.href); url.searchParams.set("page", ${JSON.stringify(PAGE)}); history.replaceState(null, "", url); location.reload(); return true; })()`,
    ).catch(() => {});
    await new Promise((resolve) => setTimeout(resolve, 1500));
  }

  const state = await session.evaluate(`({
    focus: document.hasFocus(),
    url: location.href,
    inputs: document.querySelectorAll("input,textarea,select").length,
    active: document.activeElement ? (document.activeElement.tagName + (document.activeElement.className ? "." + document.activeElement.className : "")) : null,
    webdriver: navigator.webdriver,
  })`);
  console.log("页面状态：", JSON.stringify(state));

  report(state.inputs > 0, "页面存在可编辑控件", `找到 ${state.inputs} 个 input/textarea/select`);
  report(state.focus === true, "文档拥有焦点", `document.hasFocus()=${state.focus}`);

  // 找一个可见的 input，点它（真实点击）→ 应该获得焦点
  const pick = await session.evaluate(`(() => {
    const list = [...document.querySelectorAll("input:not([type=checkbox]):not([type=radio]):not([disabled]), textarea:not([disabled])")]
      .filter((el) => el.offsetParent !== null);
    if (!list.length) return null;
    const el = list[0];
    el.setAttribute("data-kbd-probe", "1");
    const rect = el.getBoundingClientRect();
    return { x: rect.x + rect.width / 2, y: rect.y + rect.height / 2, cls: el.className, type: el.type || el.tagName };
  })()`);
  report(!!pick, "找到可见输入框", pick ? `${pick.type} ${pick.cls}` : "无");
  if (pick) {
    // 诊断：中心点实际命中了谁？输入框是否被遮挡 / pointer-events 异常？
    const diag = await session.evaluate(`(() => {
      const el = document.querySelector('[data-kbd-probe="1"]');
      const r = el.getBoundingClientRect();
      const cx = r.x + r.width / 2, cy = r.y + r.height / 2;
      const hit = document.elementFromPoint(cx, cy);
      const cs = getComputedStyle(el);
      const parent = el.parentElement;
      const pcs = parent ? getComputedStyle(parent) : null;
      return {
        rect: { x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height) },
        hit: hit ? (hit.tagName + (hit.className ? "." + String(hit.className).split(" ").join(".") : "")) : null,
        hitIsSelf: hit === el, hitInsideSelf: hit ? el.contains(hit) : false,
        pointerEvents: cs.pointerEvents, opacity: cs.opacity, visibility: cs.visibility,
        disabled: el.disabled, readOnly: el.readOnly,
        parentPointerEvents: pcs ? pcs.pointerEvents : null,
      };
    })()`);
    console.log("输入框诊断：", JSON.stringify(diag));

    // 诊断 2：程序化 focus 是否有效（排除"点击被拦截"与"焦点系统坏了"）
    const programmatic = await session.evaluate(`(() => {
      const el = document.querySelector('[data-kbd-probe="1"]');
      el.focus();
      return { activeIsSelf: document.activeElement === el, tag: document.activeElement ? document.activeElement.tagName : null };
    })()`);
    console.log("程序化 focus：", JSON.stringify(programmatic));
    if (programmatic.activeIsSelf) {
      await session.send("Input.insertText", { text: "prog-123" });
      await new Promise((resolve) => setTimeout(resolve, 150));
      const progValue = await session.evaluate(`document.querySelector('[data-kbd-probe="1"]').value`);
      console.log("程序化 focus 后 insertText：", JSON.stringify(progValue));
      await session.evaluate(`(() => { const el = document.querySelector('[data-kbd-probe="1"]'); el.value = ""; el.dispatchEvent(new Event("input", { bubbles: true })); return true; })()`);
    }
    for (const type of ["mousePressed", "mouseReleased"]) {
      await session.send("Input.dispatchMouseEvent", {
        type,
        x: pick.x,
        y: pick.y,
        button: "left",
        clickCount: 1,
      });
    }
    await new Promise((resolve) => setTimeout(resolve, 120));
    const focused = await session.evaluate(
      `document.activeElement === document.querySelector('[data-kbd-probe="1"]')`,
    );
    report(focused === true, "点击输入框后获得焦点", `activeElement 匹配=${focused}`);

    // 真实按键：先清空，再逐字符输入
    await session.evaluate(
      `(() => { const el = document.querySelector('[data-kbd-probe="1"]'); el.value = ""; el.dispatchEvent(new Event("input", { bubbles: true })); return true; })()`,
    );
    await session.send("Input.insertText", { text: "kbd-probe-123" });
    await new Promise((resolve) => setTimeout(resolve, 150));
    const value = await session.evaluate(
      `document.querySelector('[data-kbd-probe="1"]').value`,
    );
    report(value === "kbd-probe-123", "按键输入能改变输入框 value", `value=${JSON.stringify(value)}`);

    // 逐键 dispatch（insertText 走的是 IME 通道，这里再验一次原始 keydown/keypress 路径）
    await session.evaluate(
      `(() => { const el = document.querySelector('[data-kbd-probe="1"]'); el.value = ""; el.dispatchEvent(new Event("input", { bubbles: true })); return true; })()`,
    );
    const keyInfo = await session.evaluate(
      `new Promise((resolve) => {
        const el = document.querySelector('[data-kbd-probe="1"]');
        let sawKeydown = false;
        el.addEventListener("keydown", () => { sawKeydown = true; }, { once: true });
        setTimeout(() => resolve({ sawKeydown }), 400);
      })`,
    );
    for (const char of "abc") {
      await session.send("Input.dispatchKeyEvent", {
        type: "keyDown",
        key: char,
        text: char,
        unmodifiedText: char,
      });
      await session.send("Input.dispatchKeyEvent", { type: "keyUp", key: char });
    }
    await new Promise((resolve) => setTimeout(resolve, 120));
    const typed = await session.evaluate(
      `document.querySelector('[data-kbd-probe="1"]').value`,
    );
    const sawKeydown = await session.evaluate(
      `window.__kbdSawKeydown === true`,
    ).catch(() => undefined);
    report(typed === "abc", "逐键 dispatch 能改变 value", `value=${JSON.stringify(typed)}`);
    void keyInfo;
    void sawKeydown;

    // 清理探针
    await session.evaluate(
      `(() => { const el = document.querySelector('[data-kbd-probe="1"]'); if (el) { el.removeAttribute("data-kbd-probe"); } return true; })()`,
    );
  }

  // 全局 keydown 是否被吞（在 body 上挂一次监听，按一个键看是否收到）
  const globalSeen = await session.evaluate(
    `new Promise((resolve) => {
      let seen = false;
      const handler = () => { seen = true; };
      window.addEventListener("keydown", handler);
      setTimeout(() => { window.removeEventListener("keydown", handler); resolve(seen); }, 400);
    })`,
  );
  await session.send("Input.dispatchKeyEvent", { type: "keyDown", key: "F10", text: "" });
  await session.send("Input.dispatchKeyEvent", { type: "keyUp", key: "F10" });
  await new Promise((resolve) => setTimeout(resolve, 300));
  const globalAfter = await session.evaluate(
    `(() => { let seen = false; window.__probeSeen = false; return true; })()`,
  );
  void globalSeen;
  void globalAfter;
} finally {
  session.close();
}

if (problems.length > 0) {
  console.log(`\n键盘输入检查失败 ${problems.length} 项：`);
  for (const problem of problems) console.log("  - " + problem);
  process.exit(1);
}
console.log("\n键盘输入检查全部通过 ✔");
