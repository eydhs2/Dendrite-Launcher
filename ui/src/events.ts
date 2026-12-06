/**
 * 跨组件的一次性意图事件（不新增 Provider，也不把页面耦合到引导模块）。
 *
 * 目前只有一条：M6b 引导环境自检里的「下载 Java」——引导完成落盘后跳到
 * 设置 → Java 分区，同时请求 Java 分区**直接打开下载抽屉**（一步到可操作界面）。
 *
 * 为什么不是纯 `window.dispatchEvent`：导航触发的 React 重渲染是异步的，
 * 目标页面在事件派发时可能还没挂载（监听器错过）。所以用事件 + 一次性 pending 标记：
 * 已挂载的页面收到事件立即响应；尚未挂载的页面在 mount 时 consume 到请求。
 */

export const OPEN_JAVA_DOWNLOAD_EVENT = "dendrite:open-java-download";

let javaDownloadRequested = false;

/** 请求打开 Java 下载抽屉（事件 + 标记，双保险）。 */
export function requestJavaDownload(): void {
  javaDownloadRequested = true;
  if (typeof window !== "undefined") {
    window.dispatchEvent(new Event(OPEN_JAVA_DOWNLOAD_EVENT));
  }
}

/** 读取并清除请求；返回 true 表示调用方应该打开抽屉。 */
export function consumeJavaDownloadRequest(): boolean {
  const requested = javaDownloadRequested;
  javaDownloadRequested = false;
  return requested;
}
