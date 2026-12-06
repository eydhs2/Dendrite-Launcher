/**
 * 由 `dev-browser-zh-en.json` 生成 `ui/src/i18n/mock.ts`。
 *
 * 浏览器预览的演示数据字典是手写的（zh→en 子串表）；运行时代码是生成物，
 * 不要直接改 `ui/src/i18n/mock.ts`——改 JSON 后重跑本脚本：
 *   node docs/design/after/m4/tools/gen-mock-dict.mjs
 */
import { readFileSync, writeFileSync } from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const dict = JSON.parse(readFileSync(path.join(HERE, "dev-browser-zh-en.json"), "utf8"));
const target = path.resolve(HERE, "../../../../../ui/src/i18n/mock.ts");

const lines = [];
lines.push("/**");
lines.push(" * 浏览器预览垫片（dev-browser.ts）的双语演示数据字典。");
lines.push(" *");
lines.push(" * 为什么不是 i18n key：这些是**模拟 Core 返回的数据**（实例名/说明/日志/错误原文），");
lines.push(" * 不是界面文案；真实 Tauri 环境里它们来自 Core，前端不做翻译。浏览器预览为了");
lines.push(" * 「EN 模式无中文残留」断言与英文截图，才在 mock 返回值上做一次本地化。");
lines.push(" *");
lines.push(" * 本文件由 docs/design/after/m4/tools/gen-mock-dict.mjs 生成，不要手改；");
lines.push(" * 字典源：docs/design/after/m4/tools/dev-browser-zh-en.json。");
lines.push(" *");
lines.push(" * 规则：按 key 长度从长到短做子串替换，因此完整句子优先于其碎片；");
lines.push(" * 所有 mock 返回对象都会被**深拷贝**后再替换，不会污染模块级演示数据。");
lines.push(" */");
lines.push('import { isEnglish } from "./index";');
lines.push("");
lines.push("export const MOCK_ZH_EN: Record<string, string> = {");
for (const [zh, en] of Object.entries(dict)) {
  lines.push(`  ${JSON.stringify(zh)}: ${JSON.stringify(en)},`);
}
lines.push("};");
lines.push("");
lines.push("/** 长 key 优先，避免「版本」先于「版本清单」命中。 */");
lines.push("const ORDERED_MOCK_DICT = Object.entries(MOCK_ZH_EN).sort((a, b) => b[0].length - a[0].length);");
lines.push("");
lines.push("function localizeString(value: string): string {");
lines.push("  let out = value;");
lines.push("  for (const [zh, en] of ORDERED_MOCK_DICT) {");
lines.push("    if (out.includes(zh)) out = out.split(zh).join(en);");
lines.push("  }");
lines.push("  return out;");
lines.push("}");
lines.push("");
lines.push("/** 深拷贝 + 本地化 mock 返回数据（EN 模式）；中文模式原样返回。 */");
lines.push("export function localizeMock<T>(value: T): T {");
lines.push('  if (!isEnglish()) return value;');
lines.push('  if (typeof value === "string") return localizeString(value) as T;');
lines.push('  if (Array.isArray(value)) return value.map((item) => localizeMock(item)) as T;');
lines.push('  if (value && typeof value === "object") {');
lines.push("    const copy: Record<string, unknown> = {};");
lines.push("    for (const [key, item] of Object.entries(value as Record<string, unknown>)) {");
lines.push("      copy[key] = localizeMock(item);");
lines.push("    }");
lines.push("    return copy as T;");
lines.push("  }");
lines.push("  return value;");
lines.push("}");
lines.push("");
lines.push("/**");
lines.push(" * 包一层事件参数：mock 用 args.onEvent.onmessage 直接推流，");
lines.push(" * 这里在回调前把事件帧本地化（安装进度 / 启动日志 / 微软登录帧都走同一条路）。");
lines.push(" */");
lines.push("export function localizeMockArgs<T>(args: T): T {");
lines.push('  if (!args || typeof args !== "object") return args;');
lines.push('  const record = args as Record<string, unknown>;');
lines.push('  const channel = record.onEvent as { onmessage?: (event: unknown) => void } | undefined;');
lines.push('  if (!channel || typeof channel.onmessage !== "function") return args;');
lines.push("  const original = channel.onmessage.bind(channel);");
lines.push("  return {");
lines.push("    ...record,");
lines.push("    onEvent: { onmessage: (event: unknown) => original(localizeMock(event)) },");
lines.push("  } as T;");
lines.push("}");
lines.push("");

writeFileSync(target, lines.join("\n"), "utf8");
console.log(`wrote ${path.relative(process.cwd(), target)} with ${Object.keys(dict).length} entries`);
