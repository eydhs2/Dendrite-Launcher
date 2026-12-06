/**
 * 残留中文扫描（M4）：源码里还有哪些「可见中文」没抽成 key。
 * 只扫字符串/模板/JSX 文本，不扫注释；排除 i18n 目录与 dev-browser（另行处理）。
 */
import { pathToFileURL, fileURLToPath } from "node:url";
import { readFileSync, readdirSync, statSync } from "node:fs";
import path from "node:path";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const ts = (await import(pathToFileURL(path.join(HERE, "../../../../..", "ui/node_modules/typescript/lib/typescript.js")).href)).default;
const ROOT = path.resolve(HERE, "../../../../..");
const SRC = path.join(ROOT, "ui", "src");
const CJK = /[\u2e80-\u9fff\u3000-\u303f\uff00-\uffef]/;

function walk(dir, base = dir, out = []) {
  for (const name of readdirSync(dir)) {
    const full = path.join(dir, name);
    if (name === "i18n" || name === "assets" || name === "styles") continue;
    if (statSync(full).isDirectory()) walk(full, base, out);
    else if (/\.(ts|tsx)$/.test(name)) out.push(path.relative(base, full).replace(/\\/g, "/"));
  }
  return out.sort();
}

let total = 0;
const byFile = {};
const files = process.argv[2] ? [process.argv[2]] : walk(SRC);
for (const rel of files) {
  const full = path.join(SRC, rel);
  const text = readFileSync(full, "utf8");
  const sf = ts.createSourceFile(rel, text, ts.ScriptTarget.Latest, true, rel.endsWith("x") ? ts.ScriptKind.TSX : ts.ScriptKind.TS);
  const hits = [];
  const visit = (node) => {
    let value = null;
    if (ts.isJsxText(node)) value = node.text;
    else if (ts.isStringLiteral(node) || ts.isNoSubstitutionTemplateLiteral(node)) value = node.text;
    else if (ts.isTemplateExpression(node)) value = node.head.text + node.templateSpans.map((s) => s.literal.text).join("");
    if (value !== null && CJK.test(value)) {
      const line = sf.getLineAndCharacterOfPosition(node.getStart(sf)).line + 1;
      const cleaned = value.replace(/\s+/g, " ").trim();
      if (cleaned) hits.push(`${line}: ${cleaned.slice(0, 110)}`);
    }
    ts.forEachChild(node, visit);
  };
  visit(sf);
  if (hits.length) {
    byFile[rel] = hits;
    total += hits.length;
  }
}
for (const [rel, hits] of Object.entries(byFile)) {
  console.log(`\n## ${rel}`);
  for (const h of hits) console.log(`  ${h}`);
}
console.log(`\n== 残留 ${total} 处 ==`);

