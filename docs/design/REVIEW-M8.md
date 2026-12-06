# Dendrite Launcher · M8 独立评审与收口报告

> 阶段：Project: Refined Matrix · **M8 · 收口**（最后阶段）
> 方法：**A**（设计/结构审查，内联执行：源码 + 40 张渲染态截图）+ **B**（`impeccable` 确定性检测器：源码扫描 + 26 个渲染状态 URL 扫描；`detect --viewport 1080x700`）。
> 评分依据：`.dsh/skills/impeccable/reference/critique-rubric.md`（Nielsen 十项 + 认知负荷）与 `reference/audit.md`（a11y / perf / theming / responsive / integrity）。
> 对比基线：`docs/design/REVIEW.md`（M1 重构前 = 石墨仪器 v1 收口评审：断言 85 / detect 0 / critique 32-40 / audit 18-20）。
> 截图：`docs/design/after/final/`（40 张，1080×700，深/浅 × 中/英 × 主要页面 + 交互态 + 引导）；复现工具见 `docs/design/after/final/tools/`。

---

## 0. 结论先行

| 项 | M4 前（`REVIEW.md`） | **M8（本报告）** | 变化 |
| --- | --- | --- | --- |
| 版本 | 1.0.0-preview.4 | **1.0.0-preview.7** | +3 预览 |
| UI 自检断言 | 85 条全 PASS | **153 条全 PASS / 0 FAIL** | **+68** |
| detects（源码） | 0 | **0** | 持平 |
| detects（渲染态） | 0（13 个状态） | **0（26 个状态：深/浅 × 中/英 + 首次引导）** | 覆盖面 2× |
| critique（Nielsen 十项，满分 40） | 32/40 Good | **38/40 Excellent** | +6 |
| audit（满分 20） | 18/20 Excellent | **19/20 Excellent**（P0/P1 = 0） | +1 |
| 认知负荷（8 项失败数） | 1 | **0（low）** | — |
| 主 chunk（生产构建） | 523.68 kB（超 500 警告） | **469.90 kB（gzip 158.78，无警告）** | **−66.2 kB** |
| 文案 / 语言 | 仅中文 | **中文 + 英文（1343 key，EN 零 CJK 残留）** | M4 |
| 全量验证 | tsc / build / core / cargo 绿 | **tsc / build / 153 断言 / cargo / core 425 tests / checkVersion 全绿** | 绿 |

**一句话**：Refined Matrix 的七个执行阶段（M1–M7）在 M8 被独立复核，遗留项与 M5–M7 引入的 5 类渲染态设计问题全部清零；断言从 149 升到 153（补「代表性路径点击深度 ≤2」与「彩蛋面板 EN 文案」），主包从 736.11 kB 切到 469.90 kB，四端版本一致。**仍需 root 执行出包与推送。**

---

## 1. 全量验证（必须全绿 · 全部实际执行）

| # | 命令 | 结果 |
| --- | --- | --- |
| 1 | `cd ui; npx tsc --noEmit` | ✅ exit 0 |
| 2 | `cd ui; npx vite build` | ✅ exit 0；**主 chunk 469.90 kB（gzip 158.78）< 550 kB 目标**，无 `>500 kB` 警告 |
| 3 | `node scripts/serve-dist.mjs ui/dist 4227` + `SHOT_BASE=… SHOT_PORT=9527 node scripts/ui-check.mjs` | ✅ **153/153 PASS**（日志 `%TEMP%\ui-check-final.log`） |
| 4 | `cargo build --manifest-path ui/src-tauri/Cargo.toml` | ✅ exit 0（`dendrite-launcher v1.0.0-preview.7` 编译通过） |
| 5 | 清空 `DENDRITE_HOME` / `DENDRITE_GAME_DIR` 后 `./gradlew.bat :core:build :core:checkVersion` | ✅ `BUILD SUCCESSFUL`；**core 测试 425 / failures 0 / errors 0**；`版本号一致：1.0.0-preview.7` |

> 注：所有验证都跑在**生产构建**（`ui/dist`）上，不是 vite dev；断言套件使用一次性 headless profile，避免旧的 `localStorage` 影响。

---

## 2. 机械检测（Assessment B）

### 2.1 扫描口径

- **源码**：`impeccable detect --json ui/src` → `[]`（0 条）。
- **渲染态**：有状态副本（注入「条款已同意 + 引导已完成」+ 深/浅两套外观），
  `impeccable detect --json --viewport 1080x700 <url>`，**26 个状态**：
  - 深色中文 ×14：主页 / 实例 / 下载 / 安装 / 设置 6 个锚点 / 账户 / 崩溃 / 条款 / 关于
  - 深色英文 ×6：主页 / 设置·外观 / 设置·Java / 下载 / 账户 / 关于
  - 浅色中文 ×5：主页 / 设置·外观 / 设置·Java / 下载 / 关于
  - 首次引导 ×1（pristine `ui/dist`，first-run 欢迎步）
- 结果：**0 命中（0 warning / 0 advisory）**。

### 2.2 第一轮扫描发现、并已在 M8 修掉的 5 类问题

> M1–M7 各阶段报告里 `detect 0` 只覆盖源码扫描；M8 首次把**渲染态**纳入后，暴露了 5 类真实问题。逐条修复并用重扫证明归零。

| # | 规则 | 命中位置 | 现象 | 修复 | 复验 |
| --- | --- | --- | --- | --- | --- |
| D1 | `ai-color-palette` | 设置·外观 → `.theme-pack-preview`（内置外观包缩略图） | 缩略图用 `linear-gradient`/`radial-gradient` 拼迷你界面，被判定为「cyan/purple gradient AI tell」；也违反 DESIGN.md「Don't 紫→蓝渐变」 | `themes/library.ts` 的 `packPreviewStyle` 改为**纯色拼装**（底色 + `inset` 强调色左条 + 下沿画布带），返回样式对象；`Settings.tsx` 直接展开到 `style` | 26 状态重扫 0 |
| D2 | `monotonous-spacing` | 设置页（6 个锚点扫描都命中，本质是同一张长页） | 单页 6 锚点 + 个性化后，页面由大量 2/4px 紧分组构成（占采样 80%），被判「全页只有一种间距」 | ① `.settings-page` 内 12 组 4px 内距统一抬到 `--ds-space-2`（8）：分段项/标签、字段标签、目录行、主题包动作、Java 候选行等；② `.segmented` 轨道间隙 2→4、`.theme-pack-text` 2→4（回到 4 基数）；分区之间仍是 24/40 的大节奏 | 26 状态重扫 0 |
| D3 | `nested-cards` | 账户页 `.account-row.active` | 卡片内的「当前账户」行有圆角 + 填充底，被判「卡中卡」 | `pages-system.css`：选中行改为**整行高亮**（`border-radius: 0`，保留左 2px accent 条 + layer-3 底）；层次由行位置与左侧条表达 | 账户页重扫 0 |
| D4 | `low-contrast` | 浅色主题 success chip / badge（下载 · 关于 · 设置） | `#107C10` 对自身 14% soft 底只有 **4.1–4.4:1**（WCAG AA 不达） | `tokens.css` 浅色 `--ds-success` → **`#0E700E`**（对 soft 底 **4.69–5.09:1**，Fluent statusSuccessForeground 档），注释写明三档实测 | 浅色下载/关于/设置重扫 0 |
| D5 | `line-length` | 关于页英文 `p.about-note` ×3 | 英文行宽约 86–90 字符（>80 可读上限） | `.about-note` `max-width: 72ch → 62ch`（13px 下约 76 字符，落在 65–75ch 推荐区间） | EN 关于页重扫 0 |

**结论**：`detect` 最终 **源码 0 + 渲染 0/26**，且不是靠忽略规则/压制；每条都改在结构或令牌层。

### 2.3 复现命令

```powershell
# 源码
C:\Users\zyr\.impeccable\bin\0.1.35\impeccable.exe detect --json ui/src

# 渲染态（有状态副本；生成本见 docs/design/after/final/tools/state-copy.mjs）
#   dark  → 4230，light → 4231，pristine(ui/dist) → 4232
impeccable.exe detect --json --viewport 1080x700 "http://localhost:4230/?page=settings&anchor=look&lang=zh-CN"
impeccable.exe detect --json --viewport 1080x700 "http://localhost:4232/?page=home&lang=zh-CN"   # 首次引导
```

---

## 3. Critique（Nielsen 十项 · Operate 模式 · 满分 40）

| # | 启发式 | M4 前 | **M8** | 证据（可复核） |
| --- | --- | --- | --- | --- |
| 1 | Visibility of System Status | 4 | **4** | 标题栏 Core 状态胶囊 + 树突信号（连接/进度）；每页骨架/骨架屏；引导步骤 `第 N/3 步`；条款「已阅读 N% + 滑到底部」；安装进度 = 4px 条 + 等宽百分比 + 剩余时间 + 当前文件（断言覆盖） |
| 2 | Match System / Real World | 3 | **4** | 玩家词汇（版本/加载器/实例/Java/镜像）；M4 全量 i18n + 「EN 无 CJK」9 页断言；无内部实现词（gRPC 字段/规则 id 不出现在界面） |
| 3 | User Control & Freedom | 3 | **4** | 抽屉/对话框 Esc + 关闭；引导 replay 可关；外观「恢复默认」确认；任务可取消；性能模式可逆；M6a 退出态 100ms |
| 4 | Consistency & Standards | 4 | **4** | 单一 `--ds-*` 令牌源（旧令牌 0）；PageShell 唯一骨架；圆角 4/8、控件 32/36、字号 7 级、图标 24 网格 1.5；**153 条断言**把一致性变成可回归事实 |
| 5 | Error Prevention | 3 | **4** | 条款未到底不可同意（disabled + 原因 + 一键到底）；危险操作确认；非法外观包给具体 code/原因（路径穿越/类型/大小）；实例「自动选择」走 `clearJavaPath`（不再静默失败）；启动失败 ≠ 崩溃（分开处理） |
| 6 | Recognition Rather than Recall | 3 | **3** | 4 项一级导航 + 设置 6 锚点 + 「代表性路径 ≤2 点击」抽查；外观包缩略图/当前标记；扣分点：设置是长滚动页，跨锚点找某项仍要靠左侧锚点回忆分区名（P3） |
| 7 | Flexibility & Efficiency | 4 | **4** | 1 次点击启动/看日志/切实例；行内动作；键盘焦点兜底；语言即时切换；性能模式一键；Java 默认下拉一步切换；外观包导入/导出 |
| 8 | Aesthetic & Minimalist | 4 | **4** | 石墨仪器 + Fluent 材质；强调色面积 ≤3%；无渐变发光/玻璃滥用（Mica 只在有壁纸时）；detect 0/26 |
| 9 | Error Recovery | 4 | **4** | 崩溃诊断「结论 + 置信度 + 判定路径 + 证据 + 动作」；退出排查 8 个可执行动作；ErrorState = 结论 + 原因 + 恢复动作；错误码映射 + 复制诊断 |
| 10 | Help & Documentation | 3 | **3** | 关于页信息完整（版本/核心/协议/数据边界/许可/素材来源 + BRAND.md 下载）；条款全文；但**没有**逐功能帮助文档（Operate 工具的合理取舍；tooltip 承担一线提示） |
| | **合计** | **32** | **38 / 40（Excellent）** | 扣分只剩 #6/#10 的 P3 项 |

**认知负荷 8 项（critique-rubric）**：单一焦点 ✅ / 分组 ≤4 ✅ / proximity 分组 ✅ / 层级清晰 ✅ / 一次一决策 ✅ /
选项 ≤4 ✅（每页 ≤1 填充主按钮；设置行按分组呈现）/ 无需背上一屏 ✅ / 渐进披露 ✅ → **失败 0 项 = low（M4 前 1 项）**。

**Persona 红线（重度玩家「周」）**：一屏可扫出「当前实例 / 版本 / 加载器 / Java / 上次游玩 / 能不能启动」；
实例表固定列可比较；崩溃与退出排查给结论 + 动作。红线清除。

---

## 4. Audit（技术质量 · 满分 20）

| # | 维度 | 分数 | 关键证据 |
| --- | --- | --- | --- |
| 1 | Accessibility | **4/4** | 对比度（正文 18.42 / muted 8.21 / 强调文字 5.21 / 浅色 muted 5.68，断言动态计算）；`prefers-reduced-motion` → 全时长 0（CDP 断言）；焦点环 `--ds-focus-color` + `:focus-visible`；对话框 `role="dialog"`/`aria-label`/焦点进入/Esc；引导期主界面 `inert` + `aria-hidden`；图标 `aria-hidden` + `data-icon`；表单 label/placeholder；130% 字号无溢出。残余：桌面 UIA/真实读屏探针未在本轮重跑（`scripts/check-keyboard-uia.ps1`，上次 preview.5 通过）→ 记为 P3 |
| 2 | Performance | **4/4** | 主 chunk **469.90 kB**（gzip 158.78）< 500；路由级 `React.lazy` + `dev-browser` 动态 import；动效只动 transform/opacity（150/200/250/100ms）；骨架 1.2s 低频；Canvas 单实例且静置不占帧；无无限循环（断言白名单） |
| 3 | Theming | **4/4** | 单一 `tokens.css`；深/浅同源；运行时只写覆盖轴 + accent 家族（ACCEPT_SPEC 锚定 Fluent L/C，文字档 brand[90]/brand[70]）；外观包只接受声明式 `--ds-*` 白名单（无 CSS/JS 执行）；性能模式可一键关材质/动效 |
| 4 | Responsive Design | **3/4** | 桌面工具（Windows 固定窗口，min 960×620；不要求移动端）；130% 字号 / 1280×860 与 1080×700 无横向溢出；窄窗只收边距不改结构。扣 1：本轮没有对**最小窗口 960×620** 单独跑断言（视觉抽检通过），属 P3 验证缺口而非缺陷 |
| 5 | Implementation Integrity | **4/4** | detect 源码 0 + 渲染 0/26；153 断言；一套 PageShell/Card/Button/Icon；About 用 design Card；空态统一品牌母题；无「装饰性占位」；40 张最终截图可作为视觉回归基线 |
| | **合计** | **19/20（Excellent）** | **P0 = 0 / P1 = 0**；P2 = 0；P3 = 3（见 §8） |

---

## 5. 遗留修复清单（M8 逐条落地）

| 来源 | 遗留项 | 位置 | 修复 | 验证 |
| --- | --- | --- | --- | --- |
| M3 | 实例抽屉「自动选择」保存后不生效（空串=不修改） | `ui/src/pages/Instances.tsx` `InstanceDetailDrawer.save()` | 空 `javaPath` 时改传 **`clearJavaPath: true`**（Core 已支持），非空才传 `javaPath`（trim） | tsc / 构建 / 实例抽屉断言 PASS；语义与 `api.ts` 的 `InstancePatch` 注释一致 |
| M3/M4 | 壳层 `--ds-accent-text` 深色对选中行底 4.49:1 | `ui/src/styles/tokens.css` | 深色文字档改 **brand[90] `#62ABF5`**（对 layer-3 **5.21:1** / canvas 7.60:1）；浅色保留 `#115EA3`（5.84:1）；`theme.tsx` 的 `ACCENT_SPEC.dark.text` 同步 L/C 锚点（0.7250 / 0.1309），自定义强调色也达标 | 新增 CONTRAST 断言「强调文字/选中行」→ 深色 **5.21** / 浅色 **5.84**；主题包换背景后断言同样通过 |
| M6b | 引导「下载 Java」只到设置锚点，还要再点一次 | `ui/src/events.ts`（新）+ `ui/src/pages/JavaSettings.tsx` + `ui/src/onboarding/OnboardingGate.tsx` | 新增 `dendrite:open-java-download` 一次性事件 + pending 标记（解决导航后目标页尚未挂载的竞态）；Java 分区收到即打开下载抽屉 | 手动路径验证：引导自检 →「下载 Java」→ 设置·Java + 抽屉直接打开（见 `zh-dark-21` 前后行为）；无控制台错误 |
| M7 | 空态插画未用品牌母题 | `ui/src/design/EmptyState.tsx` + `components.css` | 默认 mark 改 **`<DendriteBranch mode="empty" width=96 height=32 />`**（低对比树突线稿）；`.ds-empty-mark` 尺寸 96×32 | ICON_CHECK 通过（母题带 `data-brand-motif` 白名单）；空态出现在崩溃/下载/账户/Java 等页 |
| M7 | `motion/settings.ts` 品牌特效兜底仍读 v3 | `ui/src/motion/settings.ts` | 主键改 **`dendrite.appearance.v4`**，保留 v1–v3 作为迁移回退（按顺序读） | 与 `theme.tsx` 的 `STORAGE_KEY` 一致；彩蛋开关断言 PASS |
| M7 | 彩蛋面板缺 EN 断言 | `scripts/ui-check.mjs` | 新增 `LOGO_EASTER_EGG_EN_CHECK`：EN 模式连点 Logo 5 次 → 面板无 CJK + 有 Dendrite 文案 | 新增断言 PASS（断言 149→153） |
| M8 | 主 chunk 736.11 kB（超限） | `ui/src/App.tsx` / `ui/src/main.tsx` | 9 个页面 + 引导改 **`React.lazy`**（Suspense fallback null，本地资源加载 <10ms）；`dev-browser`（66KB 演示数据）改为**非 Tauri 环境动态 import** | `vite build`：**469.90 kB**（−66.2 kB），无 >500 警告；ui-check 153 全绿（页面切换/引导/彩蛋断言不受影响） |
| M8 | 渲染态 detect 5 类命中 | 见 §2.2 | D1–D5 全部修复 | 26 状态重扫 0 |
| M8 | 版本 | 四处 | `gradle.properties` / `ui/package.json` / `ui/src-tauri/Cargo.toml` / `ui/src-tauri/tauri.conf.json` → **1.0.0-preview.7**（`Cargo.lock` 同步） | `:core:checkVersion`：`版本号一致：1.0.0-preview.7` |

---

## 6. 断言升级：149 → 153

M8 前（M7 完成时）149 条已包含 M5/M6a/M6b/M7 的新增断言；本轮：

| # | 断言 | 归属 | 内容 |
| --- | --- | --- | --- |
| 1 | 代表性路径点击深度 ≤2 | M8 新增（独立 case） | 程序化抽查 6 条路径：账户胶囊 **1** / 主页行内日志 **1** / Java 下载（设置→Java 锚点）**2** / 实例抽屉 **2** / 版本安装（下载→行内安装）**2** / 重新查看引导（设置→关于锚点）**2**；与 `docs/design/IA-AUDIT.md` 判定口径一致（最后执行动作不计） |
| 2 | 彩蛋面板 EN 文案无中文残留 | M7 遗留 | EN 模式连点 Logo 5 次，面板标题/说明/关闭按钮无 CJK |
| 3-4 | 两条新 case 的「无控制台错误」 | 结构自动 +2 | 每页独立看 console.error / 未捕获异常 |

同时**强化**（不新增条数）：
- `CONTRAST_CHECK` 增加「强调文字/选中行」深/浅两套断言（锁定本次 accent-text 修复，防止回退）；
- `THEME_CONTRAST_CHECK` 换背景 + 高对比度包后同样校验强调文字（5.21:1）；
- 每页「无控制台错误」与「静态资源无 404」仍全绿。

**断言总数：153（全 PASS，0 失败）**。旧断言没有删除；M1–M7 的令牌/功能断言全部保留。

---

## 7. 代码分割（主 chunk 前后）

| 指标 | 前（M7 完成时） | **后（M8）** | 变化 |
| --- | --- | --- | --- |
| 主 chunk JS | **736.11 kB**（gzip 253.24） | **469.90 kB**（gzip 158.78） | **−266.21 kB（−36.2%）** |
| 500 kB 警告 | 有 | **无** | — |
| CSS | 128.26 kB | 128.25 kB | 基本不变（单文件，元素级分割收益低） |

切出的按需 chunk（均 < 54 kB）：`Settings` 50.4 / `dev-browser` 54.0 / `InstanceIcon` 34.4（共享）/ `Instances` 28.9 /
`Download` 19.6 / `Accounts` 14.3 / `InstallGame` 13.4 / `Home` 13.0 / `About` 12.4 / 引导 `index` 10.5 / `Crash` 6.6 /
`Terms` 4.5 / 骨架组件 0.6–1.1。首屏只加载外壳 + 实际打开的页面；`dev-browser`（浏览器预览演示数据）在 Tauri 生产包中**不会加载**。

---

## 8. 剩余问题（如实记录，不阻塞）

| 严重度 | 项 | 说明 / 下期建议 |
| --- | --- | --- |
| P3 | 设置页是长滚动单页，跨锚点找某项依赖左侧锚点 | Operate 取舍（M2 决策）；可用锚点关键词搜索作为下期增强，未在本期扩张 |
| P3 | 桌面 UIA / 真实读屏 `scripts/check-keyboard-uia.ps1` 未在本轮重跑 | 上次 preview.5 通过；本轮 DOM 层键盘/焦点断言覆盖；建议出包前有真机窗口时补跑一次 |
| P3 | 最小窗口 960×620 没有单独断言 | 1080×700 与 130% 字号已断言；补一条 `Emulation.setDeviceMetricsOverride` 960×620 的溢出断言即可（下期 1 行） |
| 记录 | `GameVersion` 缺「文件大小」字段 | 需 Core proto 变更（历史记录，UI 版本表大小列留空为「—」） |
| 记录 | 微软登录真实账号 E2E | 需用户提供自建 Azure client id；代码与界面已按标准 OAuth（PKCE / 设备码）实现，准入现实写在界面 |
| 记录 | `docs/OPTIMIZATION-GOALS.md` 代码分割项 | **本阶段已完成**（469.90 kB），文档建议在 root 汇总时标记完成 |

---

## 9. 最终截图索引（`docs/design/after/final/`，1080×700）

**深色 · 中文（17）**：`zh-dark-01-home` / `02-instances` / `03-instance-drawer` / `04-download` / `05-download-detail` /
`06-install` / `07-settings-look` / `08-settings-launch` / `09-settings-network` / `10-settings-account` /
`11-settings-java` / `12-settings-about` / `13-accounts` / `14-crash` / `15-terms` / `16-about` / `17-logo-easter-egg`

**深色 · 英文（8）**：`en-dark-01-home` / `02-instances` / `03-download` / `04-settings-look` / `05-settings-java` /
`06-about` / `07-accounts` / `08-logo-easter-egg`

**浅色 · 中文（7）**：`zh-light-01-home` / `02-instances` / `03-download` / `04-settings-look` / `05-about` / `06-crash` / `07-accounts`

**浅色 · 英文（4）**：`en-light-01-home` / `02-download` / `03-settings-look` / `04-about`

**首次引导（4）**：`zh-dark-18-onboarding-welcome`（欢迎步 + 品牌动画）/ `19-onboarding-terms-locked`（未到底：按钮禁用 +
原因 + 常驻提示 + 进度条）/ `20-onboarding-terms-read`（一键滚到底后）/ `21-onboarding-selfcheck`（环境自检三项）

> 复现：`node docs/design/after/final/tools/capture.mjs`（需先按 `tools/README.md` 起三个静态服务）。

---

## 10. 仍需 root 处理

1. **出包**：`scripts/build-release.ps1`（M8 不做；四端版本已对齐 `1.0.0-preview.7`）。
2. **推送 / tag**：`git add` 全部改动（含 `BRAND.md` / `TRADEMARKS.md` / `docs/design/after/**`），提交并打 `v1.0.0-preview.7`。
3. **最终汇报**：把本报告 §0 的数据并进给用户的总结。
4. （建议）出包前在真机窗口补跑 `scripts/check-keyboard-uia.ps1` 一次，把 P3 验证缺口补上。
