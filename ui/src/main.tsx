import React from "react";
import ReactDOM from "react-dom/client";
import App from "./App";
// 顺序很重要：先 Tailwind（含 preflight，位于 @layer base），
// 再 styles.css（无 layer，因此优先级更高，保留给三个沿用旧组件类的页面）。
import "./index.css";
import "./styles.css";

const root = ReactDOM.createRoot(document.getElementById("root") as HTMLElement);

const render = () =>
  root.render(
    <React.StrictMode>
      <App />
    </React.StrictMode>,
  );

// 浏览器预览垫片（约 66 KB 演示数据）只在非 Tauri 环境需要：
// 动态 import → 单独 chunk；Tauri 生产包首屏不加载它（也避免主 chunk 白背这段代码）。
if ("__TAURI_INTERNALS__" in window) {
  render();
} else {
  void import("./dev-browser").then(render);
}
