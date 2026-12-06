# M4 · i18n 骨架 + 全量文案抽取（中英双语）· 收口报告

> 阶段：Project: Refined Matrix · **M4**。依据：`docs/design/REFINED-MATRIX.md` §6。
> 前置：M1（Fluent 令牌/材质）、M2（IA：4 项导航 / 设置单页锚点 / 抽屉）、
> M3（Java 重做 + 全站文案定稿，93 断言全 PASS）。
> **结论：M4 完成。** `tsc` / `pnpm --dir ui build` / `ui-check 122/122 PASS`
> （其中原有 93 条在中文下全部保持 PASS，新增 29 条 EN / 语言切换断言）；
> 渲染扫描 zh 仅剩 M3 已记录的 1 条/页侧栏对比度 advisory，源码 `impeccable detect` 0 命中。

---

## 1. i18n 架构（轻量自研，零新依赖）

```
ui/src/i18n/
  index.tsx   I18nProvider / useT() / useI18n() / t(key, params) / 语言偏好与落盘 /
              Intl 格式化（formatNumber / formatDate / formatDateTime）
  zh-CN.ts    语言目录 —— **唯一真相**：key 形状由它推导（20 个命名空间 / 1212 条）
  en-US.ts    Localized<typeof zhCN>：少一个 key / 多一个 key 都编译报错
  types.ts    Localized<T>（把 zh 的字面量放宽成 string 的映射类型）
  errors.tsx  Core ErrorCode → 文案映射 + CoreErrorMessage + 「复制诊断」
  mock.ts     浏览器预览演示数据的 zh→en 字典（见 §4.3）
```

### 1.1 key 组织（禁止运行时拼接）

- 两层扁平 key：`<命名空间>.<语义>`，命名空间按页面/职责：
  `common / nav / app / theme / api / loader / launch / crashActions / home /
   instances / download / install / settings / settingsJava / accounts / crash /
   exitReport / terms / about / errors`。
- `MessageKey` 由 `zh-CN.ts` 的 key 形状推导为模板字面量联合类型（`"home.someKey"`），
  `t()` 只接受 `MessageKey`：写错 key 编译期报错，运行时没有"查不到就显示 key"的机会
  （只有在开发期目录不一致时才回退返回 key 本身）。
- 插值仅 `{name}`：`t("settings.java.installed", { count })`；复数用显式 key
  （`…one` / `…many`），不做 ICU。
- 模块级常量（导航、主题预设、阶段表、崩溃动作、下载页签、设置分区…）**只存 key**
  （`labelKey` / `labelKey` 字段或 `Record<string, MessageKey>`），渲染期再 `t(key)`。
  原因：模块级常量在语言切换时不会重新求值，存已取好的文案会"冻在旧语言"。

### 1.2 切换机制（不重启、不丢当前页）

- 偏好 `dendrite.language.v1`：`"system" | "zh-CN" | "en-US"`，默认 `"system"`
  → `navigator.language` 以 `zh` 开头给中文，其余（含非中文系统）给英文。
- 设置 → **外观** → **语言**（跟随系统 / 简体中文 / English），切换立即生效。
- 实现：`I18nProvider` 持语言状态（最外层，不重挂）；其下 `AppRoot` 以
  `key={locale}` 重挂整棵界面 → 所有模块级 `t()` 重新求值、Store/Mock 重新取数，
  再配合切换前 `cache.clearAll()` 清 API 内存缓存，避免"界面英文、数据中文"。
- Shell 的当前页面 / 设置锚点记在模块级变量里（`lastPage` / `lastSettingsAnchor`），
  重挂后仍停在原页（语言切换不会把用户弹回主页）。
- 深链 `?lang=zh-CN|en-US`：截图与自检用固定语言；写入偏好，便于分享"英文界面链接"。
- `useT()` 是订阅语言的官方 hook（设置语言行真实使用）；页面不逐组件订阅，
  依赖上面的"按 locale 重挂"机制——两者互补，避免 100+ 组件各写一遍 hook。

### 1.3 类型保障（验收点）

`en-US.ts` 声明为 `Localized<typeof zhCN>`：新增一条中文、忘写英文 → `tsc` 直接报
`Property 'xxx' is missing`；反向多写 key 也会报。语义占位的完整性由抽取工具在生成期校验
（中英 `{param}` 集合必须一致）。

---

## 2. 全量抽取（1117 处 / 1212 条）

| 项 | 数字 |
| --- | --- |
| 抽取的源码位置（字符串/模板/JSX 文本/aria-label/title/placeholder） | **1117 处** |
| 去重后的文案 key | **1212 条**（含手写 key：语言、错误码、模块级数据表等） |
| 命名空间 | 20 |
| 覆盖文件 | 30+：外壳/导航、主页、实例、下载、安装、设置、Java、账户、崩溃、退出面板、条款、关于、组件库、api 展示层、启动阶段、崩溃动作映射 |
| 浏览器预览演示数据（另行本地化） | 116 条 zh→en 字典 |

- 顺序按任务要求：外壳/导航 → 主页/实例 → 设置（含 Java）→ 下载/安装 →
  账户/崩溃/条款/关于；每一批都先 `tsc` 再继续。
- 中文措辞**未改动**（M3 定稿），抽取是"原文 → 同 key 的 en"；因此原 93 条依赖
  中文文案的断言全部保持 PASS。
- `aria-label` / `title` / `placeholder` / `alt` / toast / 空态 / 错误态 / 对话框
  / 空列表 / 折叠入口 / 进度提示全部走 key（EN 断言同时扫描正文与这些属性）。

### 2.1 明确不翻译

- 游戏/加载器/Mod 名称与专名（Minecraft、Fabric、Forge、NeoForge、OptiFine、
  Modrinth、CurseForge、HMCL…），加载器 id → 展示名的映射表里只有 `原版/未知`
  两条是 key。
- 路径、文件名、日志原文、协议名（gRPC、authlib-injector、Yggdrasil、OAuth）、
  `ErrorCode` 原文、代码/正则/URL、命令行参数。
- 开发期错误（`useStore 必须在 StoreProvider 内使用` 等 4 条，只在 console 出现）。
- 崩溃动作映射里的中文动作名（`打开 Java 管理` 等 2 条）：它们是 Core/演示数据
  透传的"协议短码"，只作为查表键，不渲染。

### 2.2 工具（可复现，产物入库）

`docs/design/after/m4/tools/`：

- `i18n-codemod.mjs`：AST 抽取/落地工具。
  `inventory` 生成清单 + `unit-map.json`；`apply` 把中文替换成 `t("key")` 并补
  import；`dict` 只重生成语言目录；`check` 校验翻译完整性/占位符。
- `inventory.md` / `inventory.json` / `unit-map.json`：1212 条来源与出现位置。
- `translations/*.json`：按命名空间分片的英文译文（人工写，评审友好）；
  `i18n-extras.json`：手写 key（语言、错误码、数据表）。
- `scan-residual.mjs`：残留中文扫描（只扫字符串/模板/JSX 文本，不扫注释）。
- `dev-browser-zh-en.json`：预览演示数据字典；`mock.ts` 由它生成。

---

## 3. Core 错误映射（25 / 25 已定义错误码）

`ui/src/i18n/errors.tsx`：

- 错误码镜像 `proto/launcher.proto · ErrorCode`（26 个字符串名，前端不重复定义数值；
  新增码补一条映射即可）。
- `describeCoreError(code)`：已映射 → 当前语言文案（"是什么 + 怎么办"）；
  **未映射 / UNSPECIFIED → 返回 null，调用方显示 Core 原文**。
- `CoreErrorMessage`：已映射显示本地化文案，未映射显示原始 message；
  `CopyDiagnosticsButton`：「复制诊断」把 `ERROR_CODE_XXX: <Core 原文>` 复制到剪贴板
  （未映射时诊断信息一定可达）。
- 覆盖：通用（8）、Java/版本/加载器/实例（7）、下载（4）、认证（3）、游戏进程（3）
  = **25 个**；`ERROR_CODE_UNSPECIFIED` 走通用兜底（`errors.unknown`）。
- 接线点：`pages/InstallDialog.tsx`（流式安装错误横幅）、`pages/InstallGame.tsx`
  （安装失败区，保留 Core 原文用于复制）。其它错误入口（微软登录、Java 下载）
  Core 只给 message 不给 code，按要求显示原文，不强行套映射。

---

## 4. 「EN 模式无中文残留」断言 + 数据本地化

### 4.1 ui-check 新增（`scripts/ui-check.mjs`）

- 所有既有用例固定 `lang=zh-CN`（headless 浏览器 `navigator.language` 是 en-US，
  不让默认系统语言影响中文断言）。
- 新增 9 个 EN 用例（home / instances / download / install / settings / accounts /
  crash / terms / about）各 2 条断言：**EN 无中文残留 + 无横向溢出**（另各带 1 条
  "无控制台错误"），扫描范围 = `document.body.innerText` +
  `[aria-label] / [title] / [placeholder] / [alt]` 属性，正则覆盖
  CJK 统一表意文字 + 中日韩标点 + 全角标点。
- **白名单为空**：EN 模式正文与可访问性属性必须 0 处 CJK（不留"演示数据"后门）。
- 新增 1 个用例：语言切换中 → 英 → 中，断言侧栏文案即时变化、`document.lang` 更新、
  页面不跳走（不重启生效）。
- 断言数：**93 → 122**（原 93 条一条未删；新增 = 9 页 × 2 条 EN 断言 + 语言切换
  1 条 + 上述 10 个用例各自的"无控制台错误"断言）。

### 4.2 EN 模式的数据文案

真实 Tauri 环境里，实例名/日志/崩溃分析等来自 Core，前端不翻译（Core 原文显示）。
浏览器预览（ui-check / 英文截图跑在 mock 上）为了断言与截图，在
`ui/src/dev-browser.ts` 的 **invoke 返回点与事件帧** 上做一次本地化：
`ui/src/i18n/mock.ts` 的 116 条 zh→en 字典 + 深拷贝替换（长 key 优先），
不污染模块级演示数据，也不改变 mock 的逻辑；中文模式原样返回。Core 提供的
原始数据在真实环境仍保持原文——这是 i18n 边界，不是残留。

### 4.3 语言切换与数据一致性

切换语言前 `cache.clearAll()`；`AppRoot` 按 locale 重挂 StoreProvider/LaunchProvider
与页面 → 预览数据按新语言重新生成、真实 Core 数据重新拉取。

---

## 5. 日期 / 数字（Intl + tabular）

- `i18n/index.tsx`：`formatNumber`（Intl.NumberFormat）、`formatDate` /
  `formatDateTime`（Intl.DateTimeFormat，跟随当前语言）。
- 接线：`api.ts` 的 `formatBytes`（数量级 + 小数位）、`formatRelativeTime` 的日期
  兜底、`formatPlayTime` / `formatEta`（显式 key + 数字）、主页"上次游玩" tooltip、
  实例页版本发布日期、安装页版本日期、下载页版本日期、下载/关注数（Intl compact：
  zh「580万」/ en「5.8M」）、崩溃页字符数。
- 数值列仍全部 `tabular-nums`（`ui-check` 的「数字等宽」断言 PASS）。

---

## 6. 验证（可复现）

```powershell
# 类型 + 构建
cd ui; npx tsc --noEmit                       # exit 0
cd ..; pnpm --dir ui build                    # exit 0（主 chunk 669.93 kB，>500 kB 警告为既有记录项）

# UI 自检（最终构建产物）
node scripts/serve-dist.mjs ui/dist 4202      # 后台
$env:SHOT_BASE="http://localhost:4202"; $env:SHOT_PORT="9463"
node scripts/ui-check.mjs                     # === UI 自检全部通过 ✔（断言 122 条） ===

# 截图（中/英 × 4 页）
$env:SHOT_BASE="http://localhost:4202"; $env:SHOT_PORT="9464"
node docs/design/after/m4/capture.mjs         # 8 张→ docs/design/after/m4/

# 源码检测（两种语言目录都在 ui/src 内）
.dsh/skills/impeccable/scripts/impeccable.cmd detect --json ui/src   # []
```

### 6.1 断言数前后

| | 断言数 | 结果 |
| --- | --- | --- |
| M3 收口 | 93 | 全 PASS |
| M4 收口 | **122** | **全 PASS**（原有 93 条 + 新增 29 条：9 页 EN 各 2 条 + 语言切换 2 条 + 10 个新用例的"无控制台错误"） |

> 中文下 93 条原断言全部保留、未改判定文本；EN 用例只新增不替换。

### 6.2 `impeccable detect`（源码 / 渲染）

| 扫描 | 命中 | 说明 |
| --- | --- | --- |
| `detect --json ui/src`（含中英两套目录） | **0** | 源码检测 0 命中 |
| 渲染 zh（9 页，1080×700，`dist` + 注入条款已同意） | 9 条 **advisory** | 每页 1 条 `button.nav-item.active > span.nav-label`：`#479ef5 on #333333 = 4.49:1`（需 4.5）——M3 README §7 已记录的侧栏选中态令牌问题，属 M1 tokens，不在 M4 写作用域 |
| 渲染 en（9 页） | 9 条同上 advisory + 8 条 `line-length`（7 warning + 1 advisory）+ 2 条 `straggler` advisory + 1 条 `nested-cards` warning | 全部集中在**长文页**（terms / about）：英文字符密度高于中文，72ch 正文容器在英文下约 88 字符/行（检测器阈值 80）；`nested-cards` 是 accounts 账户行的既有组件结构（M2），非 i18n 引入 |

原始 JSON：`docs/design/after/m4/detect/detect-{zh,en,source}.json`。
上述渲染项都不是 i18n 文案问题，也不是本轮引入的结构变化；修法归属后续样式/令牌任务：
- 侧栏选中态：`--ds-accent-text` 深色改 Fluent `brand[90] #62ABF5`（M3 §7 建议）；
- 英文长文行宽：`.terms-doc` / `.about-note` 的 `max-width: 72ch` 在 `:lang(en)` 下
  收到 68ch 左右（或按 68 字符测）；
- `nested-cards`：账户行改用 `variant="inset"` 或列表行（M2 组件债）。

### 6.3 截图（1080×700，`docs/design/after/m4/`）

| 文件 | 内容 |
| --- | --- |
| `home-zh.png` / `home-en.png` | 主页：中文 / 英文（实例读数为预览演示数据，已本地化） |
| `settings-zh.png` / `settings-en.png` | 设置 → 外观：**语言选择器可见**（跟随系统 / 简体中文 / English；EN 下为 Follow system / Chinese (Simplified) / English） |
| `download-zh.png` / `download-en.png` | 下载页：页签、版本表、日期列（中文 2026/12/6 · 英文 12/06/2026） |
| `accounts-zh.png` / `accounts-en.png` | 账户页：账户列表、外置认证服务器 |

采集脚本：`docs/design/after/m4/capture.mjs`（用 `?lang=` 固定语言，不依赖系统语言）。

---

## 7. 改动文件

| 范围 | 文件 | 说明 |
| --- | --- | --- |
| 新建 i18n | `ui/src/i18n/{index.tsx,zh-CN.ts,en-US.ts,types.ts,errors.tsx,mock.ts}` | 骨架 / 目录 / 类型 / 错误映射 / 预览数据字典 |
| 外壳 | `ui/src/App.tsx`、`ui/src/nav.ts` | Provider + 按 locale 重挂 + 页面态记忆；导航/PAGE_TITLES 改 key |
| 页面（仅字符串与 import） | `pages/{Home,Instances,Download,InstallGame,InstallDialog,Settings,JavaSettings,Accounts,Crash,ExitReport,Terms,About}.tsx` | 全部文案 → `t()`；模块级数据表改 key；语言选择器；Core 错误映射接线；Intl 日期/数字 |
| 共享展示层 | `ui/src/api.ts`、`ui/src/crash-actions.ts`、`ui/src/state/launch.tsx` | 展示标签/阶段/动作映射改 key 查表（**未改类型与函数名**） |
| 组件 | `ui/src/ui.tsx`、`design/ErrorState.tsx`、`InstanceIcon.tsx`、`LoaderPicker.tsx`、`PlayerHead.tsx`、`theme.tsx` | 默认文案/aria/占位符走 t；theme 仅把预设 `label` 改 `labelKey`（令牌与运行时逻辑零改动） |
| 预览垫片 | `ui/src/dev-browser.ts` | 只在 invoke 返回点/事件帧加一层本地化（mock 逻辑未改） |
| 自检 | `scripts/ui-check.mjs` | 固定中文、9 页 EN 断言、语言切换断言、白名单（空） |
| 文档 | `docs/design/after/m4/**` | 本报告 + 8 张截图 + 采集脚本 + 抽取工具/清单/译文 + detect JSON |

**未改**：`ui/src/styles/**`（零改动）、`tokens/base/components.css`、`ui/src-tauri/**`、
`core/**`、`proto/**`（错误码只镜像字符串名，未改协议）。

---

## 8. 给后续任务的遗留与约定

### 8.1 M5 / M6b / M7 新增文案（必须各补 key）

1. 在 `ui/src/i18n/zh-CN.ts` 加中英成对条目（`en-US.ts` 缺 key 会编译报错）；
   新命名空间沿用两层结构，不要运行时拼 key。
2. 组件里 `import { t } from "../i18n"`；模块级常量（预设数组/映射表）存 `labelKey`，
   渲染期再 `t()`——直接存中文会冻在初始语言。
3. 浏览器预览演示数据：若新增中文 mock 文案，补到
   `docs/design/after/m4/tools/dev-browser-zh-en.json`，再跑
   `node docs/design/after/m4/tools/gen-mock-dict.mjs` 重新生成
   `ui/src/i18n/mock.ts`（生成物，不要手改），否则 EN 断言会命中。
4. 新增设置项文案放 `settings.*`；新增页面放自己的命名空间；错误码放 `errors.*`
   并在 `i18n/errors.tsx` 补映射。
5. EN 断言是"正文 + aria/title/placeholder/alt 的 CJK 零残留"，不设白名单；
   新增 mock 数据必须本地化或保持英文/专名。

### 8.2 留给样式/令牌任务（非 M4 写作用域）

- 侧栏选中态对比度 4.49:1（M3 §7 已记录，建议 `--ds-accent-text` 深色 → `#62ABF5`）；
- 英文长文页 72ch 容器在英文下约 88 字符/行（terms/about），可在 `:lang(en)` 下
  收紧 prose 宽度；`nested-cards`（accounts 账户行）为 M2 组件结构债。

### 8.3 已知但接受

- 语言切换会重挂界面：正在编辑的对话框/抽屉输入会丢失（切换语言是低频、显式操作，
  换来的是零订阅的简单机制）；当前页与设置锚点保留。
- Core 只给 message 不给 code 的入口（微软登录、Java 下载失败）显示 Core 原文，
  不强行套错误码文案。
