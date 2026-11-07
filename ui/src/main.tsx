import React from "react";
import ReactDOM from "react-dom/client";
import App from "./App";
// 顺序很重要：先 Tailwind（含 preflight，位于 @layer base），
// 再 styles.css（无 layer，因此优先级更高，保留给三个沿用旧组件类的页面）。
import "./index.css";
import "./styles.css";
// 浏览器预览垫片：只在非 Tauri 环境（vite dev 直开浏览器）下安装 mock，
// 避免 @tauri-apps/api 因缺少 __TAURI_INTERNALS__ 而白屏；Tauri 内是 no-op。
import "./dev-browser";

ReactDOM.createRoot(document.getElementById("root") as HTMLElement).render(
  <React.StrictMode>
    <App />
  </React.StrictMode>,
);
