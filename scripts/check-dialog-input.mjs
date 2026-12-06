#!/usr/bin/env node
/**
 * 对话框输入框回归：验证"假受控"（value 固定 + onChange 只改可变对象）导致输入被吞。
 *
 * 背景（2026-12 用户报告，高危）：账号页「添加离线账户」对话框里打字，字不显示，
 * 但点"添加"能成功——因为 value 在创建 JSX 元素时就固定成 ""，每次重渲染把输入框重置，
 * 而 onChange 改的可变对象确实记下了值。
 *
 * 用法：起一个静态服务后
 *   node scripts/check-dialog-input.mjs http://localhost:4186 9402
 * 退出码 0 = 输入能保持；1 = 被重置。
 */
const BASE = process.argv[2] || "http://localhost:4186";
const PORT = Number(process.argv[3] || 9402);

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

  async eval(expression) {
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

async function findTarget() {
  const deadline = Date.now() + 15000;
  while (Date.now() < deadline) {
    try {
      const list = await (await fetch(`http://127.0.0.1:${PORT}/json/list`)).json();
      const page = list.find((t) => t.type === "page" && t.webSocketDebuggerUrl);
      if (page) return page;
    } catch {
      /* not up yet */
    }
    await new Promise((r) => setTimeout(r, 250));
  }
  throw new Error("等不到浏览器调试端口");
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const problems = [];
const report = (ok, label, detail) => {
  console.log(`${ok ? "[PASS]" : "[FAIL]"} ${label}${detail ? "：" + detail : ""}`);
  if (!ok) problems.push(label + (detail ? "：" + detail : ""));
};

const session = await Session.open((await findTarget()).webSocketDebuggerUrl);
try {
  await session.send("Page.enable");
  await session.send("Runtime.enable");
  await session.send("Page.navigate", { url: `${BASE}/?page=accounts` });
  await sleep(1600);

  // 打开「添加离线账户」对话框
  const opened = await session.eval(`(() => {
    const btn = [...document.querySelectorAll('button')]
      .find((b) => (b.textContent ?? '').includes('添加离线账户'));
    if (!btn) return false;
    btn.click();
    return true;
  })()`);
  report(opened === true, "找到并打开「添加离线账户」对话框");
  await sleep(600);

  const hasDialogInput = await session.eval(`!!document.querySelector('.dialog input, .dialog textarea')`);
  report(hasDialogInput === true, "对话框里有输入框");

  if (hasDialogInput) {
    // 模拟真实键入：逐键派发 keydown + 用原生 setter 写值，再派发 input
    const typed = await session.eval(`(() => {
      const input = document.querySelector('.dialog input, .dialog textarea');
      input.focus();
      const proto = input.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
      const setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
      let value = '';
      for (const ch of 'TestUser') {
        value += ch;
        const before = new Event('keydown', { bubbles: true, cancelable: true });
        input.dispatchEvent(before);
        setter.call(input, value);
        input.dispatchEvent(new Event('input', { bubbles: true }));
      }
      return input.value;
    })()`);
    report(typed === "TestUser", "键入后输入框立即显示文字", `value=${JSON.stringify(typed)}`);

    // 触发一次重渲染（模拟"输入时对话框/父级状态变化"）——假受控会在这里把 value 重置成 ""
    await session.eval(`(() => {
      const dialog = document.querySelector('.dialog');
      const probe = document.createElement('div');
      probe.className = 'rerender-probe';
      dialog?.append(probe);
      return true;
    })()`);
    await sleep(350);
    const after = await session.eval(`document.querySelector('.dialog input, .dialog textarea')?.value`);
    report(after === "TestUser", "重渲染后输入内容仍在（不是假受控）", `value=${JSON.stringify(after)}`);

    // 提交路径：state 里应该记下了值（添加按钮不应报"用户名不能为空"）
    const submitWorks = await session.eval(`(() => {
      const add = [...document.querySelectorAll('.dialog button')]
        .find((b) => (b.textContent ?? '').trim() === '添加');
      if (!add) return 'no-button';
      add.click();
      return 'clicked';
    })()`);
    await sleep(500);
    const toastOrClosed = await session.eval(
      `({ dialogOpen: !!document.querySelector('.dialog'), body: document.body.textContent?.includes('用户名不能为空') })`,
    );
    report(
      submitWorks === "clicked" && toastOrClosed.dialogOpen === false,
      "提交时能读到已输入的值（对话框关闭 = 添加成功路径）",
      `result=${JSON.stringify(toastOrClosed)}`,
    );
  }
} finally {
  session.close();
}

if (problems.length > 0) {
  console.log(`\n对话框输入检查失败 ${problems.length} 项：`);
  problems.forEach((p) => console.log("  - " + p));
  process.exit(1);
}
console.log("\n对话框输入检查全部通过 ✔");
