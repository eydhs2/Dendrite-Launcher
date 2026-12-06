/**
 * M4 i18n 抽取/落地工具（一次性脚本，产物在 docs/design/after/m4/tools/）
 * ---------------------------------------------------------------------------
 * 两步：
 *   node i18n-codemod.mjs inventory
 *     · 扫描 ui/src 下所有 .ts/.tsx（跳过 i18n 自身），把「可见中文文案」抽成单元：
 *       - JSX 文本 + 相邻表达式 → 合并成一条带 {name} 占位的消息
 *       - 模板字符串 → {name} 占位
 *       - 普通字符串在 JSX 属性里 → 包成 {t("key")}
 *     · 产出 inventory.md（人读）+ unit-map.json（ns::pattern → uXXXX）
 *     · 模块级字面量（无法在渲染期取最新语言）单独列为 MANUAL
 *   node i18n-codemod.mjs apply
 *     · 读 i18n-translations.json（uXXXX → 英文）与 i18n-extras.json（手写 key）
 *     · 按来源中位文案生成 ui/src/i18n/zh-CN.ts / en-US.ts（en 缺 key 会报错）
 *     · 把源码里的中文替换成 t("key", {…})，并补 import
 *
 * 设计原则：只改字符串与 import，不改结构/样式/props；语法错误直接中止。
 */
import { readFileSync, writeFileSync, readdirSync, statSync, mkdirSync, existsSync } from "node:fs";
import path from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(HERE, "../../../../..");
const SRC = path.join(ROOT, "ui", "src");
const ts = (await import(pathToFileURL(path.join(ROOT, "ui/node_modules/typescript/lib/typescript.js")).href)).default;

const CJK = /[\u4e00-\u9fff]/;
/** 语言目录顺序（也是 key 命名空间的顺序）。 */
const NS_ORDER = [
  "common", "nav", "app", "theme", "api", "loader", "launch", "crashActions",
  "home", "instances", "download", "install", "settings", "settingsJava",
  "accounts", "crash", "exitReport", "terms", "about", "mock", "errors",
];

/** 文件 → 命名空间。 */
const FILE_NS = [
  [/^App\.tsx$/, "app"],
  [/^nav\.ts$/, "nav"],
  [/^theme\.tsx$/, "theme"],
  [/^api\.ts$/, "api"],
  [/^crash-actions\.ts$/, "crashActions"],
  [/^state\/launch\.tsx$/, "launch"],
  [/^LoaderPicker\.tsx$/, "loader"],
  [/^InstanceIcon\.tsx$/, "common"],
  [/^PlayerHead\.tsx$/, "common"],
  [/^ui\.tsx$/, "common"],
  [/^design\//, "common"],
  [/^pages\/Home\.tsx$/, "home"],
  [/^pages\/Instances\.tsx$/, "instances"],
  [/^pages\/Download\.tsx$/, "download"],
  [/^pages\/InstallGame\.tsx$/, "install"],
  [/^pages\/InstallDialog\.tsx$/, "install"],
  [/^pages\/Settings\.tsx$/, "settings"],
  [/^pages\/JavaSettings\.tsx$/, "settingsJava"],
  [/^pages\/Accounts\.tsx$/, "accounts"],
  [/^pages\/Crash\.tsx$/, "crash"],
  [/^pages\/ExitReport\.tsx$/, "exitReport"],
  [/^pages\/Terms\.tsx$/, "terms"],
  [/^pages\/About\.tsx$/, "about"],
  [/^state\/store\.tsx$/, "common"],
];

const SKIP_STRING = [
  /必须在 .*Provider 内使用/, // 开发者错误，不面向用户
];

function nsFor(rel) {
  for (const [re, ns] of FILE_NS) if (re.test(rel)) return ns;
  return "common";
}

function listFiles(dir, base = dir, out = []) {
  for (const name of readdirSync(dir)) {
    const full = path.join(dir, name);
    if (name === "dev-browser.ts") continue;
    if (statSync(full).isDirectory()) {
      if (name === "i18n" || name === "assets" || name === "styles") continue;
      listFiles(full, base, out);
    } else if (/\.(ts|tsx)$/.test(name)) {
      out.push(path.relative(base, full).replace(/\\/g, "/"));
    }
  }
  return out.sort();
}

function parseFile(rel) {
  const full = path.join(SRC, rel);
  const text = readFileSync(full, "utf8");
  const kind = rel.endsWith(".tsx") ? ts.ScriptKind.TSX : ts.ScriptKind.TS;
  return { rel, full, text, sf: ts.createSourceFile(rel, text, ts.ScriptTarget.Latest, true, kind) };
}

// ---------------------------------------------------------------------------
//  文案单元收集
// ---------------------------------------------------------------------------

/** 表达式占位符名：优先取有意义的标识符。 */
function paramNameFor(exprText, used) {
  let base = "value";
  const idMatch = /^([A-Za-z_$][\w$]*)$/.exec(exprText);
  const propMatch = /\.([A-Za-z_$][\w$]*)$/.exec(exprText);
  if (idMatch) base = idMatch[1];
  else if (propMatch) base = propMatch[1];
  else if (/^[A-Za-z_$][\w$]*\(/.test(exprText)) base = "value";
  // eslint-disable-next-line no-control-regex
  base = base.replace(/[^A-Za-z0-9_$]/g, "") || "value";
  let name = base;
  let i = 2;
  while (used.has(name)) name = `${base}${i++}`;
  used.add(name);
  return name;
}

function isJsxish(node) {
  let found = false;
  const visit = (n) => {
    if (found) return;
    if (ts.isJsxElement(n) || ts.isJsxSelfClosingElement(n) || ts.isJsxFragment(n)) {
      found = true;
      return;
    }
    ts.forEachChild(n, visit);
  };
  visit(node);
  return found;
}

function containsCjkString(node) {
  let found = false;
  const visit = (n) => {
    if (found) return;
    if ((ts.isStringLiteral(n) || ts.isNoSubstitutionTemplateLiteral(n)) && CJK.test(n.text)) {
      found = true;
      return;
    }
    if (ts.isTemplateExpression(n)) {
      if (CJK.test(n.head.text) || n.templateSpans.some((s) => CJK.test(s.literal.text) || containsCjkString(s.expression))) {
        found = true;
        return;
      }
    }
    ts.forEachChild(n, visit);
  };
  visit(node);
  return found;
}

function hasFunctionAncestor(node) {
  let cur = node.parent;
  while (cur) {
    if (
      ts.isFunctionDeclaration(cur) ||
      ts.isFunctionExpression(cur) ||
      ts.isArrowFunction(cur) ||
      ts.isMethodDeclaration(cur) ||
      ts.isConstructorDeclaration(cur) ||
      ts.isGetAccessor(cur) ||
      ts.isSetAccessor(cur) ||
      ts.isClassDeclaration(cur)
    ) {
      return true;
    }
    cur = cur.parent;
  }
  return false;
}

/** JSX 文本里的 HTML 实体在渲染时会被解码，抽成字符串时也要还原。 */
function decodeEntities(text) {
  return text
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'")
    .replace(/&amp;/g, "&")
    .replace(/&nbsp;/g, " ");
}

function textLine(sf, node) {
  const pos = node.getStart(sf);
  return sf.getLineAndCharacterOfPosition(pos).line + 1;
}

/** 收集一个文件的文案单元（自动 + 手工）。 */
function collect(rel) {
  const { text, sf } = parseFile(rel);
  const ns = nsFor(rel);
  const items = [];
  const manual = [];
  const consumed = []; // [start,end] JSX 合并区，内部不再单独抽取

  const pushItem = (item) => {
    // JSX 文本在合并时已把空白折成单空格；模板字符串允许保留显式换行（tooltip 多行）
    items.push({ rel, ...item });
  };

  const isManual = (node) => !hasFunctionAncestor(node);

  const addManual = (node, pattern, reason) => {
    manual.push({ file: rel, line: textLine(sf, node), pattern, reason });
  };

  /** JSX 文本节点里截取「去掉首尾空白」的偏移。 */
  function trimRange(node) {
    const start = node.getStart(sf);
    const end = node.getEnd();
    let s = start;
    while (s < end && /\s/.test(text[s])) s += 1;
    let e = end;
    while (e > s && /\s/.test(text[e - 1])) e -= 1;
    return { start: s, end: e };
  }

  function processRun(run) {
    // 组装模式
    const parts = [];
    const params = [];
    const used = new Set();
    for (const child of run) {
      if (ts.isJsxText(child)) {
        const normalized = decodeEntities(child.text).replace(/\s+/g, " ");
        parts.push({ text: normalized });
      } else {
        const expr = child.expression;
        if (!expr) continue;
        const code = expr.getText(sf);
        const name = paramNameFor(code, used);
        parts.push({ placeholder: name, code });
        params.push({ name, code });
      }
    }
    let pattern = parts
      .map((p) => (p.text !== undefined ? p.text : `{${p.placeholder}}`))
      .join("")
      .replace(/ {2,}/g, " ")
      .trim();
    if (!CJK.test(pattern)) return;

    // 计算替换范围
    let start = null;
    let end = null;
    for (const child of run) {
      if (ts.isJsxText(child)) {
        const r = trimRange(child);
        if (r.start === r.end) continue;
        if (start === null) start = r.start;
        end = r.end;
      } else {
        if (start === null) start = child.getStart(sf);
        end = child.getEnd();
      }
    }
    if (start === null || end === null) return;

    // 范围必须真的覆盖到（防御：被别的东西吃掉）
    consumed.push([start, end]);

    if (isManual(run[0])) {
      addManual(run[0], pattern, "module-level-jsx");
      return;
    }
    pushItem({
      kind: "jsx-run",
      ns,
      pattern,
      params,
      start,
      end,
      line: textLine(sf, run[0]),
    });
  }

  function visit(node) {
    // JSX 元素/片段的 children 合并
    if (ts.isJsxElement(node) || ts.isJsxFragment(node)) {
      const children = node.children ?? node.children;
      let i = 0;
      while (i < children.length) {
        const run = [];
        while (i < children.length) {
          const child = children[i];
          if (ts.isJsxText(child)) {
            run.push(child);
            i += 1;
          } else if (
            ts.isJsxExpression(child) &&
            child.expression &&
            !isJsxish(child.expression) &&
            !containsCjkString(child.expression)
          ) {
            run.push(child);
            i += 1;
          } else {
            break;
          }
        }
        if (run.length > 0) processRun(run);
        if (i < children.length) i += 1; // 跳过元素/不合并的表达式
      }
    }

    const inConsumed = consumed.some(([s, e]) => node.getStart(sf) >= s && node.getEnd() <= e);

    // 模板字符串
    if (ts.isTemplateExpression(node) && !inConsumed && !isWithinTemplate(node)) {
      const hasCjk =
        CJK.test(node.head.text) || node.templateSpans.some((s) => CJK.test(s.literal.text));
      if (hasCjk) {
        if (node.templateSpans.some((s) => containsCjkString(s.expression))) {
          addManual(node, node.getText(sf), "nested-cjk-template");
        } else if (isManual(node)) {
          addManual(node, node.getText(sf), "module-level-template");
        } else {
          const used = new Set();
          const params = node.templateSpans.map((s) => {
            const code = s.expression.getText(sf);
            return { name: paramNameFor(code, used), code };
          });
          const parts = [{ text: node.head.text }];
          node.templateSpans.forEach((s, idx) => {
            parts.push({ placeholder: params[idx].name, code: params[idx].code });
            parts.push({ text: s.literal.text });
          });
          // 模板字符串保留原文（包括首尾空格）：它就是最终渲染文本
          const pattern = parts
            .map((p) => (p.text !== undefined ? p.text : `{${p.placeholder}}`))
            .join("");
          if (CJK.test(pattern)) {
            pushItem({
              kind: "template",
              ns,
              pattern,
              params,
              start: node.getStart(sf),
              end: node.getEnd(),
              line: textLine(sf, node),
            });
          }
        }
      }
    }

    // 普通字符串
    if (
      (ts.isStringLiteral(node) || ts.isNoSubstitutionTemplateLiteral(node)) &&
      !inConsumed &&
      !isWithinTemplate(node) &&
      CJK.test(node.text)
    ) {
      if (SKIP_STRING.some((re) => re.test(node.text))) return;
      const isJsxAttr = ts.isJsxAttribute(node.parent);
      if (isManual(node)) {
        addManual(node, node.text, "module-level-string");
        return;
      }
      // JSX 属性里的字符串：中文引号会渲染成字面量，没问题
      pushItem({
        kind: isJsxAttr ? "jsx-attr-string" : "string",
        ns,
        // 普通字符串保留首尾空格（例如 {" · 第 "}），不要改渲染结果
        pattern: node.text,
        params: [],
        start: node.getStart(sf),
        end: node.getEnd(),
        line: textLine(sf, node),
      });
    }

    ts.forEachChild(node, visit);
  }

  // 判断节点是否位于模板表达式（head/spans）内部
  function isWithinTemplate(node) {
    let cur = node.parent;
    while (cur) {
      if (ts.isTemplateExpression(cur) || ts.isNoSubstitutionTemplateLiteral(cur)) return true;
      if (ts.isSourceFile(cur)) return false;
      cur = cur.parent;
    }
    return false;
  }

  visit(sf);

  // 去重 + 排序（按出现位置）
  items.sort((a, b) => a.start - b.start);
  manual.sort((a, b) => a.line - b.line);
  return { rel, ns, items, manual };
}

// ---------------------------------------------------------------------------
//  inventory
// ---------------------------------------------------------------------------

function readJson(name, fallback) {
  const p = path.join(HERE, name);
  if (!existsSync(p)) return fallback;
  return JSON.parse(readFileSync(p, "utf8"));
}

function slugForKey(en) {
  const ascii = en
    .replace(/\{[^}]*\}/g, " ")
    .replace(/[^A-Za-z0-9 ]+/g, " ")
    .trim();
  const words = ascii.split(/\s+/).filter(Boolean).slice(0, 5);
  if (words.length === 0) return "text";
  const camel = words
    .map((w, i) => (i === 0 ? w.toLowerCase() : w[0].toUpperCase() + w.slice(1).toLowerCase()))
    .join("");
  return camel.slice(0, 48);
}

function commandInventory() {
  const files = listFiles(SRC);
  const allItems = [];
  const allManual = [];
  for (const rel of files) {
    const { items, manual } = collect(rel);
    allItems.push(...items);
    allManual.push(...manual);
  }

  // 按 ns::pattern 分组
  const groups = new Map();
  for (const item of allItems) {
    const key = `${item.ns}::${item.pattern}`;
    if (!groups.has(key)) groups.set(key, { ns: item.ns, pattern: item.pattern, params: item.params, occ: [] });
    const g = groups.get(key);
    g.occ.push({ file: item.rel, line: item.line });
  }

  const commonMap = readJson("i18n-common.json", {});
  const ordered = [...groups.values()].sort((a, b) => {
    const ai = NS_ORDER.indexOf(a.ns);
    const bi = NS_ORDER.indexOf(b.ns);
    if (ai !== bi) return ai - bi;
    return a.occ[0].file.localeCompare(b.occ[0].file) || a.occ[0].line - b.occ[0].line;
  });

  const unitMap = {};
  const inventory = [];
  let n = 0;
  for (const g of ordered) {
    const id = `u${String(++n).padStart(4, "0")}`;
    const common = commonMap[g.pattern];
    unitMap[`${g.ns}::${g.pattern}`] = id;
    inventory.push({
      id,
      ns: common ? "common" : g.ns,
      commonKey: common?.key ?? null,
      pattern: g.pattern,
      params: g.params.map((p) => p.name),
      count: g.occ.length,
      occurrences: g.occ.slice(0, 6),
    });
  }

  writeFileSync(path.join(HERE, "unit-map.json"), JSON.stringify(unitMap, null, 1), "utf8");
  writeFileSync(path.join(HERE, "inventory.json"), JSON.stringify(inventory, null, 1), "utf8");

  // 人读清单
  const lines = ["# i18n 抽取清单（M4）", "", `共 ${inventory.length} 条唯一文案，${allItems.length} 处出现。`, ""];
  let lastNs = "";
  for (const u of inventory) {
    if (u.ns !== lastNs) {
      lines.push(`## ${u.ns}`, "");
      lastNs = u.ns;
    }
    const where = u.occurrences.map((o) => `${o.file}:${o.line}`).join(", ");
    lines.push(`- \`${u.id}\` ${u.commonKey ? `[key=${u.commonKey}] ` : ""}${u.pattern}${u.params.length ? `  (params: ${u.params.join(", ")})` : ""}  — ${where}`);
  }
  lines.push("", "## MANUAL（模块级/复杂，需手改）", "");
  for (const m of allManual) lines.push(`- ${m.file}:${m.line} [${m.reason}] ${m.pattern}`);
  writeFileSync(path.join(HERE, "inventory.md"), lines.join("\n"), "utf8");

  console.log(`inventory: ${inventory.length} units / ${allItems.length} occurrences / ${allManual.length} manual`);
  const byNs = {};
  for (const u of inventory) byNs[u.ns] = (byNs[u.ns] ?? 0) + 1;
  console.log(byNs);
}

// ---------------------------------------------------------------------------
//  apply
// ---------------------------------------------------------------------------

function splitParamsInPattern(pattern) {
  const names = [];
  pattern.replace(/\{(\w+)\}/g, (_, name) => {
    names.push(name);
    return "";
  });
  return names;
}

function buildCatalog() {
  const unitMap = readJson("unit-map.json", null);
  if (!unitMap) throw new Error("先跑 inventory");
  const translations = loadTranslations();
  const extras = readJson("i18n-extras.json", {});

  const inventory = readJson("inventory.json", []);
  const byId = new Map(inventory.map((u) => [u.id, u]));

  const catalog = new Map(); // ns -> Map(key -> {zh,en})
  for (const ns of NS_ORDER) catalog.set(ns, new Map());
  const add = (ns, key, zh, en, origin) => {
    if (!catalog.has(ns)) catalog.set(ns, new Map());
    const map = catalog.get(ns);
    if (map.has(key)) throw new Error(`key 冲突：${ns}.${key}（${origin}）`);
    map.set(key, { zh, en });
  };

  // 自动单元
  const usedKeys = new Set();
  const missing = [];
  for (const u of inventory) {
    const tr = translations[u.id];
    if (tr === undefined) {
      missing.push(u.id);
      continue;
    }
    const en = typeof tr === "string" ? tr : tr.en;
    const zh = u.pattern;
    const zhParams = splitParamsInPattern(zh);
    const enParams = splitParamsInPattern(en);
    for (const p of zhParams) if (!enParams.includes(p)) throw new Error(`${u.id} 英文缺占位符 {${p}}：${en}`);
    for (const p of enParams) if (!zhParams.includes(p)) throw new Error(`${u.id} 英文多了占位符 {${p}}：${en}`);
    let ns = u.ns;
    const trObject = typeof tr === "object" ? tr : null;
    let key = u.commonKey ?? trObject?.key ?? slugForKey(en);
    if (typeof tr === "object" && tr.ns) ns = tr.ns;
    let finalKey = key;
    let i = 2;
    while (catalog.get(ns)?.has(finalKey)) finalKey = `${key}${i++}`;
    add(ns, finalKey, zh, en, u.id);
    usedKeys.add(`${ns}.${finalKey}`);
    u.finalKey = `${ns}.${finalKey}`;
  }

  // 手写 extras：{ "ns.key": { zh, en } }
  for (const [full, value] of Object.entries(extras)) {
    const dot = full.indexOf(".");
    const ns = full.slice(0, dot);
    const key = full.slice(dot + 1);
    add(ns, key, value.zh, value.en, `extra:${full}`);
  }

  return { catalog, missing, inventory, translations };
}

/** 合并 translations/ 下所有分片（按命名空间分文件，便于分批编写与评审）。 */
function loadTranslations() {
  const dir = path.join(HERE, "translations");
  if (!existsSync(dir)) return {};
  const merged = {};
  for (const name of readdirSync(dir).filter((n) => n.endsWith(".json")).sort()) {
    const part = JSON.parse(readFileSync(path.join(dir, name), "utf8"));
    for (const [id, value] of Object.entries(part)) {
      if (merged[id] !== undefined) throw new Error(`翻译重复：${id}（${name}）`);
      merged[id] = value;
    }
  }
  return merged;
}

function generateDictionaries({ catalog }) {
  const namespaces = NS_ORDER.filter((ns) => catalog.get(ns)?.size);
  const render = (lang) => {
    const chunks = [];
    chunks.push("// 本文件由 docs/design/after/m4/tools/i18n-codemod.mjs 生成：");
    chunks.push("// key 是唯一真相，en-US.ts 必须逐 key 覆盖（少 key / 多 key 都会编译报错）。");
    chunks.push("// 手写新增文案时：中英两份同步加；插值用 {name}；复数用显式 key。");
    chunks.push("");
    chunks.push("export const zhCN = {");
    for (const ns of namespaces) {
      chunks.push(`  ${ns}: {`);
      const entries = [...catalog.get(ns).entries()].sort(([a], [b]) => a.localeCompare(b));
      for (const [key, value] of entries) {
        const text = lang === "zh" ? value.zh : value.en;
        chunks.push(`    ${JSON.stringify(key)}: ${JSON.stringify(text)},`);
      }
      chunks.push("  },");
    }
    chunks.push("} as const;");
    return chunks.join("\n") + "\n";
  };

  const zhSource = render("zh");
  writeFileSync(path.join(SRC, "i18n", "zh-CN.ts"), zhSource, "utf8");

  // en：类型来自 zh 的形状
  const enSource = render("en")
    .replace("export const zhCN = {", "export const enUS: Localized<typeof zhCN> = {")
    .replace(
      "// 本文件由 docs/design/after/m4/tools/i18n-codemod.mjs 生成：",
      'import type { Localized } from "./types";\nimport type { zhCN } from "./zh-CN";\n\n// 本文件由 docs/design/after/m4/tools/i18n-codemod.mjs 生成：',
    );
  writeFileSync(path.join(SRC, "i18n", "en-US.ts"), enSource, "utf8");

  let zhCount = 0;
  for (const ns of namespaces) zhCount += catalog.get(ns).size;
  console.log(`dictionaries: ${namespaces.length} namespaces / ${zhCount} keys`);
}

function applyEdits(text, edits) {
  edits.sort((a, b) => b.start - a.start);
  let out = text;
  let lastStart = Infinity;
  for (const edit of edits) {
    if (edit.end > lastStart) throw new Error(`编辑区间重叠 @${edit.start}-${edit.end}`);
    out = out.slice(0, edit.start) + edit.text + out.slice(edit.end);
    lastStart = edit.start;
  }
  return out;
}

function importPathFor(rel) {
  const relDir = path.posix.dirname(rel);
  if (relDir === ".") return "./i18n";
  return `${relDir.startsWith("pages") || relDir.startsWith("design") || relDir.startsWith("state") ? ".." : "."}/i18n`;
}

function commandApply() {
  const { catalog, missing, inventory } = buildCatalog();
  if (missing.length) {
    console.log(`缺少 ${missing.length} 条翻译：${missing.slice(0, 20).join(", ")}`);
    process.exit(2);
  }

  const unitMap = readJson("unit-map.json", {});
  const byId = new Map(inventory.map((u) => [u.id, u]));

  // 翻译内容（注入 apply 需要 key）
  const translations = readJson("i18n-translations.json", {});

  const backupDir = path.join(process.env.TEMP || HERE, "dendrite-i18n-backup");
  mkdirSync(backupDir, { recursive: true });

  const files = listFiles(SRC);
  let changedFiles = 0;
  let applied = 0;
  const leftovers = [];

  for (const rel of files) {
    const { text } = parseFile(rel);
    const { items } = collect(rel);
    if (items.length === 0) continue;

    const edits = [];
    for (const item of items) {
      const unitId = unitMap[`${item.ns}::${item.pattern}`];
      if (!unitId) {
        leftovers.push(`${rel}:${item.line} [${item.ns}] ${item.pattern}`);
        continue;
      }
      const unit = byId.get(unitId);
      const key = unit.finalKey;
      if (!key) throw new Error(`unit ${unitId} 没有 finalKey`);
      const args = item.params.length
        ? `, { ${item.params.map((p) => `${p.name}: ${p.code}`).join(", ")} }`
        : "";
      const call = `t(${JSON.stringify(key)}${args})`;
      let replacement;
      if (item.kind === "jsx-run") replacement = `{${call}}`;
      else if (item.kind === "jsx-attr-string") replacement = `{${call}}`;
      else replacement = call;
      edits.push({ start: item.start, end: item.end, text: replacement });
      applied += 1;
    }
    if (edits.length === 0) continue;

    // 备份原件
    const backupPath = path.join(backupDir, rel.replace(/\//g, "__"));
    writeFileSync(backupPath, text, "utf8");

    let out = applyEdits(text, edits);
    // 补 import
    const importLine = `import { t } from ${JSON.stringify(importPathFor(rel))};`;
    if (!out.includes(importLine)) {
      const candidates = [...out.matchAll(/^import .*?;$/gm)];
      const last = candidates[candidates.length - 1];
      if (last) {
        const insertAt = last.index + last[0].length;
        out = out.slice(0, insertAt) + "\n" + importLine + out.slice(insertAt);
      } else {
        out = importLine + "\n" + out;
      }
    }
    writeFileSync(path.join(SRC, rel), out, "utf8");
    changedFiles += 1;
  }

  generateDictionaries({ catalog });

  console.log(`apply: ${changedFiles} files / ${applied} replacements`);
  if (leftovers.length) {
    console.log(`UNMAPPED ${leftovers.length}:`);
    for (const line of leftovers.slice(0, 40)) console.log("  " + line);
  }
  writeFileSync(path.join(HERE, "apply-report.json"), JSON.stringify({ changedFiles, applied, leftovers }, null, 1), "utf8");
}

// ---------------------------------------------------------------------------

const mode = process.argv[2];
if (mode === "inventory") commandInventory();
else if (mode === "apply") commandApply();
else if (mode === "check") {
  const { missing, catalog } = buildCatalog();
  let count = 0;
  for (const entries of catalog.values()) count += entries.size;
  console.log(`catalog ${count} keys; missing translations: ${missing.length}`);
  if (missing.length) {
    console.log(missing.join(", "));
    process.exit(2);
  }
}
else if (mode === "dict") {
  // 只重生成语言目录（不碰源码）：新增了 extras / 手写 key 之后用这个
  const { catalog, missing } = buildCatalog();
  if (missing.length) {
    console.log(`缺少 ${missing.length} 条翻译：${missing.join(", ")}`);
    process.exit(2);
  }
  generateDictionaries({ catalog });
}
else {
  console.log("usage: node i18n-codemod.mjs inventory|apply|check|dict");
  process.exit(1);
}
