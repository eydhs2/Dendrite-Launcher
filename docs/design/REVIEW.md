# Dendrite Launcher · 收口评审（Phase 3）

> ⚠️ DEGRADED: single-context（委托子智能体运行；本会话在 delegation depth 1，不能再派生 A/B 两个子代理）
> Method: A（设计/结构审查，内联执行）+ B（`impeccable detect` 确定性检测器 + Edge headless 截图/计算样式探针）。
> 评分依据：`reference/critique-rubric.md`（Nielsen 十项 + 认知负荷 + persona）与 `reference/audit.md`（a11y/perf/theming/responsive/integrity）。
> `Questions skipped: delegated run`（委托只读收口，不向用户提问；待 root 决定的事项见 §10）。
> 评审对象：`ui/src/**` 最终代码 + `ui/dist` 生产构建（1080×700 深色为出厂）。
> 前置报告：`docs/design/UI-DIAGNOSIS.md`（重构前诊断，43 条检测命中 / 20 分）、`docs/design/WORLD-BRIEF.md`、`/DESIGN.md`。

---

## 0. 结论先行

**重构后的界面从「AI 味的通用深色仪表盘」变成了「有产品结构的石墨仪器」：**

1. **结构性问题清零**：检测器 5 类规则（nested-cards / side-tab / undersized-ui-text / bounce-easing / 误报型 low-contrast）全部归零；源码扫描 3 → **0**。
2. **骨架与令牌唯一**：所有一级页面 `PageShell` 唯一 h1 26/600 + 标题栏 40 + 侧栏 216 + 内容 max 1120；`--md-*` / `--ui-*` / `--gap-*` / `--shape-*` 引用 **0**；卡片只有一种表面（surface-1 + 1px + 圆角 8 + 内距 16 + 零阴影）。
3. **可断言化**：`scripts/ui-check.mjs` 断言 **39 → 85 条全部 PASS**，新增对比度/圆角/卡片/间距/字号/动效/骨架/图标/等宽/404 等 11 组设计系统断言。
4. **WCAG 对比度全绿（task-8 · C13）**：`text-muted` 抬色为 深色 `#78828C`（canvas 4.98:1 / surface-1 4.69:1）、浅色 `#67707A`（canvas 4.69:1 / 白底 5.03:1）；`impeccable detect` 的 27 条 `low-contrast` **全部消失 → 0 命中**（13 个渲染状态 + 源码扫描）。
5. **评分**：critique **20/40（Acceptable）→ 32/40（Good）**；audit **16/20 → 18/20（Excellent）**，P0 = 0、P1 = 0。About 页已迁到 design Card（C14：几何逐像素一致），只剩 3 项"只记录不做"的下期事项（§10）。

---

## 1. 验证结果（全绿）

| 项 | 命令 | 结果 |
| --- | --- | --- |
| TypeScript | `npx tsc --noEmit`（`ui/`） | ✅ 通过 |
| 生产构建 | `pnpm --dir ui build` | ✅ 通过（`dist/index.html` + assets；主 chunk 523.68 kB） |
| UI 自检 | `node scripts/serve-dist.mjs ui/dist 4181` + `SHOT_BASE=… SHOT_PORT=9385 node scripts/ui-check.mjs` | ✅ **85/85 PASS**（重构前 39 条，其中 2 条旧令牌断言失败；task-7/task-8 各复跑一次均全绿） |
| Rust 外壳 | `cargo build --manifest-path ui/src-tauri/Cargo.toml` | ✅ exit 0（`Finished dev profile`；task-7 已验证，task-8 仅 UI 改动未重跑） |
| Java Core | `./gradlew.bat :core:build`（已清 `DENDRITE_HOME` / `DENDRITE_GAME_DIR`） | ✅ `BUILD SUCCESSFUL in 11s`（task-7 验证；task-8 未动 Core） |
| 对比度 / 检测（C13） | `detect --json`（源码 + 13 个渲染状态，有状态副本） | ✅ **0 命中**（27 → 0） |
| About 视觉回归（C14） | 迁移前后 DOM 几何探针（10 张卡片 + 全部子元素 rect + scrollHeight） | ✅ **逐像素一致**（10 张卡、全部子元素、页面高 2772px 完全相同） |
| 最终截图（C15） | 25 张 1080×700 重拍（stateful dist，条款已同意） | ✅ `docs/design/after/` 全量更新 |

---

## 2. Design Health Score（Nielsen 十项，Operate 模式，满分 40）

| # | Heuristic | 重构前 | **重构后** | 依据 / 下一分怎么拿 |
| --- | --- | --- | --- | --- |
| 1 | Visibility of System Status | 3 | **3** | Core 状态胶囊常驻、启动阶段步进、安装进度（4px 条 + 等宽 % + 剩余时间 + 当前文件）、诊断结论带置信度。扣分：安装进度 dock 在 1080×700 需滚动一屏才能看全（`install-progress.png` 是滚动后状态）。 |
| 2 | Match System / Real World | 2 | **3** | 领域词保留但给出人话解释（崩溃结论 = 结论 + 置信度 + 判定路径；退出码/路径等宽）。扣分：排障面板仍有 `fabric-missing-required-mod` 规则 id 与主题名并排，需要用户读两遍才建立映射。 |
| 3 | User Control and Freedom | 3 | **3** | 所有对话框可关闭/可 Esc、安装可取消、危险操作有确认；条款门槛是唯一强制门（产品要求）。扣分：抽屉/对话框无"撤销上一次保存"。 |
| 4 | Consistency and Standards | 1 | **4** | 一套骨架、一套卡片、一套按钮/圆角/字号/图标阶梯；85 条断言把"一致性"变成可回归事实（骨架/圆角/字号/图标全页扫描通过）。 |
| 5 | Error Prevention | 2 | **3** | 边界值由 Core 收敛回填（320×7680）、代理格式校验、删除确认、每行动作降级为幽灵按钮（不再每行一个主按钮）。扣分：设置项没有"恢复默认"的逐项入口。 |
| 6 | Recognition Rather Than Recall | 2 | **3** | 侧栏文字标签 + 分组、空态给下一步、列表固定槽位（图标/名称/版本/加载器/上次游玩/状态）、工具栏筛选可见。扣分：Java 页的运行时适配分数需要读"适配"角标才知道含义。 |
| 7 | Flexibility and Efficiency | 2 | **2** | 深链接（`?page=` / `?tab=`）、页内快捷入口、控制台就地刷新；**仍无键盘快捷键/批量操作**（未在本期范围）。 |
| 8 | Aesthetic and Minimalist Design | 1 | **4** | 问候/eyebrow/指标卡/等大快捷卡/渐变发光 CTA 全部移除；强调色面积降到「每页 ≤1 个填充按钮」并断言化；零阴影 + 1px 刻线 + 数字等宽。 |
| 9 | Error Recognition & Recovery | 2 | **4** | 崩溃/退出排查改为「一个结论 + 一个首要动作（重新启动）+ 次级动作列表」；错误态统一"什么失败了 + 为什么 + 怎么恢复"；模组检查就地展开结果。 |
| 10 | Help and Documentation | 2 | **3** | 关于页集中版本/数据边界/技术构成/许可；设置项有 12px 帮助文字；空态有引导。扣分：仍无搜索式帮助/快捷键面板。 |
| **合计** | | **20/40（Acceptable 下沿）** | **32/40（Good）** | 36–40 Excellent / 28–35 Good / 20–27 Acceptable。 |

### 2.1 认知负荷（critique-rubric 8 项）

| 项 | 重构前 | 重构后 |
| --- | --- | --- |
| 单一焦点 | ❌ 同屏 hero + 4 等大快捷卡 + 巨型 CTA | ✅ 主页首屏只有「当前实例读数 + 启动」 |
| 分组 | ✅ | ✅ 侧栏分组、设置 3 组 5 页签、卡片内 `border-soft` 分组 |
| 视觉层级 | ❌ 卡片/12px 灰字/1px 描边全部同权重 | ✅ 26 标题 → 16 区块 → 13 正文 → 12 辅助；一层 accent 只给信号 |
| 一次一件事 | ✅ | ⚠️ 安装页仍同屏 4 组决定（版本/加载器/目标/内存）——任务本身要求，靠左列可滚 + 右列配置分区缓解，未做分步向导 |
| 最少选项 | ❌ 账户页 3 个同权重主按钮 | ✅ 每页 ≤1 填充主按钮（9 个一级页面的骨架断言覆盖） |
| 工作记忆 | ✅ | ✅ 选择版本后目标/实例名自动回填并显示"共 N 个版本" |
| 渐进披露 | ❌ 镜像映射/条款全文平铺 | ✅ 镜像明细默认折叠、许可全文按需加载（独立 chunk） |
| 可识别性 | ✅ | ✅ 图标全带标签/aria-label，行动作有 title |

**结论：4 项失败（高负荷）→ 1 项失败（低负荷）。** 安装页的 4 组决定是唯一遗留的"任务固有复杂度"，建议下个迭代用 2 步向导或"高级选项"折叠处理（P2，未阻塞）。

### 2.2 设计专属性判定

**重构前：Category-interchangeable。** 去掉草方块与 Steve，界面可以是任意 SaaS 控制台。

**重构后：Authored for this product（领域结构 + 世界一致）。**

- 「版本—加载器—实例—账户」进入信息结构：主页启动区固定 5 槽读数（版本/加载器/Java/上次游玩/总时长）、实例表固定列、安装页左版本右配置、下载页版本表 40 高行 + 等宽读数。
- 「失败恢复」成为产品语言：崩溃诊断的判定路径用等宽文字 + 细连接线；退出排查 = 4 项事实 + 结论 + 动作分组，不整块红。
- 世界集中在**表面阶梯 + 1px 刻线 + 一根青绿信号 + 等宽数字**，Minecraft 只通过草方块绿标记与像素几何进入；没有 HUD、没有官方美术。

---

## 3. 机械检测（Assessment B）

### 3.1 前后对比

| 扫描 | 重构前（UI-DIAGNOSIS） | 重构后（task-8 最终） |
| --- | --- | --- |
| 扫描次数 | 15（1 次源码 + 14 个渲染状态） | 14（1 次源码 + 13 个渲染状态） |
| 命中总数 | **43** | **0** |
| 源码扫描 | 3（side-tab ×2、bounce-easing ×1） | **0** |
| 渲染扫描 | 40（low-contrast 33：30 误报 + 3 真；另有 undersized-ui-text 4、nested-cards 3） | **0** |
| 规则种类 | 5 类（low-contrast / undersized-ui-text / nested-cards / side-tab / bounce-easing） | **0 类** |
| 结构性真阳性 | 13（嵌套卡 3、侧条 2、10px 文字 4、回弹 1、其余） | **0** |

### 3.2 最终命中与残余例外

**最终扫描（task-8 · C13 抬色后）：13 个渲染状态 + `ui/src` 源码 = 0 命中（0 warning / 0 advisory）。**

- **27 条 low-contrast 全部消失**：`--ds-text-muted` 深色 `#6F7881 → #78828C`（canvas **4.98:1** / surface-1 **4.69:1**），浅色 `#77818B → #67707A`（canvas **4.69:1** / white **5.03:1**）。原先被报的 pd-page-subtitle、nav-group-title、setting-desc、install-versions-foot、account-row-meta、tabular 读数现在都 ≥4.5:1。
- 历史结构性命中（嵌套卡 3、侧条 2、10px 功能文字 4、回弹缓动 1、占位符 3、透明输入面 4）在重构阶段归零，本轮无复发。

**检测器扫描不到的残余例外（如实记录，不阻塞）**：浮层（对话框 / 抽屉 / 菜单，底色 `surface-2`）内部的 muted 小标注实测 **4.43:1**（`.dialog-subtitle`、`.exit-fact-label`、`.exit-section-title`、`.msa-flow-hint`、`.msa-note`，11–12px 非正文短标签）。`detect` 只扫页面、不打开浮层，因此仍是 0 命中；若要 WCAG AA 全绿，可把这约 5 条选择器的 muted 换成 `text-secondary`（浮层样式不在本任务写作用域，记录为下期 1 行改动）。

**已修复的检测命中（重构后归零）**：嵌套卡片 3、侧条（side-tab）2、10px 功能性文字 4、回弹缓动 1、占位符 4.2:1 3 条、输入面透明 4 条。

**检测器漏掉但由其它断言补上的**：卡片/边框 1.26:1 的"可读边界"（`ui-check` 的对比度断言 + 像素级截图对比）、`prefers-reduced-motion` 归零（CDP 媒体模拟断言）、130% 字号溢出、404/控制台错误。

### 3.3 复现命令

```powershell
# UI 自检（全部 PASS，task-8 用 9385）
node scripts/serve-dist.mjs ui/dist 4181
$env:SHOT_BASE="http://localhost:4181"; $env:SHOT_PORT="9385"; node scripts/ui-check.mjs

# 源码检测（0 条）
.dsh/skills/impeccable/scripts/impeccable.cmd detect --json ui/src

# 渲染检测（有状态副本 .workbuddy-ai/final/dist-stateful，注入"条款已同意"，与诊断同一方法）
node scripts/serve-dist.mjs .workbuddy-ai/final/dist-stateful 4182
.dsh/skills/impeccable/scripts/impeccable.cmd detect --json --viewport 1080x700 "http://127.0.0.1:4182/?page=home"
```

---

## 4. Audit（a11y / perf / theming / responsive / integrity）

| # | 维度 | 分数 | 关键发现 |
| --- | --- | --- | --- |
| 1 | Accessibility | **4/4** | 正文 16.25:1、次文字 8.36:1、muted 4.98:1（canvas）/ 4.69:1（卡片）、边框 1.26:1 全部达标；焦点环 2px accent + 2px offset、图标 `aria-hidden`、按钮有 aria-label、对话框 role=dialog、`prefers-reduced-motion` 归零、130% 字号不溢出。残余：浮层内 muted 短标签 4.43:1（§3.2，检测器不扫浮层）。 |
| 2 | Performance | **3/4** | 无布局抖动；动效只动 background/border/color/transform(≤4px)；核验过渡仅 120/160/180ms；骨架/进度是唯一循环。扣分：主 chunk 523.68 kB（>500 kB 警告，可在下期按页面拆包）。 |
| 3 | Theming | **4/4** | 单一令牌源 `tokens.css`；深/浅主题同源；`--md-*`/`--ui-*` 引用 0（静态断言）；旧运行时 undefined 角色链路已废；个性化覆盖轴（字号/密度/圆角/动效/字体/壁纸）都写回 `--ds-*`。 |
| 4 | Responsive Design | **3/4** | 桌面窗口 1080×700 与最小 960×620 均无横向溢出；130% 字号通过；窄窗只重排（设置导航横排/单列）不缩字号。说明：产品是 Windows 桌面应用，未做移动端（非目标）。 |
| 5 | Implementation Integrity | **4/4** | 检测器结构性命中 0、源码 0；一套 PageShell/Card/Button 体系；About 已迁到 design Card（C14）不再有旧 Card 包装；有状态截图与 dev-browser mock 一致。残余只有兼容选择器与少量死代码（P3）。 |
| **合计** | | **18/20** | **Excellent**（18–20 Excellent / 14–17 Good / 10–13 Acceptable） |

### 遗留 P0 / P1

- **P0：0 条。**
- **P1：0 条。**（task-8 把唯一候选 muted 4.1:1 抬到 ≥4.5:1，正文/辅助的 WCAG AA 全部达标；浮层 muted 4.43 见 §3.2 残余例外。）
- P2：1 条（下载/安装版本表缺「大小」列——需 Core proto 新增字段；按 root 决定只记录不改）。
- P3：4 条（主 chunk 523.68 kB 拆分 / 浮层 muted 4.43 短标签 / 兼容选择器与死代码 / 安装页 4 组决定无分步）。

### A11y 逐项证据

| 项 | 结果 |
| --- | --- |
| 正文/辅助对比度 | ✅ 16.25:1 / 8.36:1 / muted 4.98:1（canvas）、4.69:1（卡片）；浅色 muted 4.69 / 5.03（浮层内 muted 4.43 见 §3.2 残余例外） |
| 边框对比度 | ✅ 1.26:1（阈值 ≥1.2:1，WORLD-BRIEF 已从 1.6 下调，避免刻线变白线） |
| 键盘可达 | ✅ 全部可点元素 native `button`/`a` + `:focus-visible` 2px accent 环；对话框可 Esc |
| 语义结构 | ✅ 每页唯一 h1（26/600）、区块 h2、nav 有 aria-label、图标 aria-hidden |
| 动效敏感 | ✅ `prefers-reduced-motion: reduce` → `--ds-motion: 0` 且过渡/动画 0s（CDP 断言） |
| 缩放 130% | ✅ 无横向溢出（断言） |
| 表单 | ✅ 所有输入有 label/aria-label；错误用 `.setting-error` 就地提示 |

---

## 5. 12 条禁止项残留检查（WORLD-BRIEF 末节）

| # | 禁止项 | 命中 | 证据 |
| --- | --- | --- | --- |
| 1 | 紫→蓝渐变 / 玻璃拟态 / 霓虹发光 / 彩色阴影 | **0** | 样式层 `linear-gradient` 仅 1 处（滑块轨道填充，功能性）；`box-shadow` 只剩浮层阴影、focus ring、选中环；`backdrop-filter` 只服务用户壁纸层（默认关闭） |
| 2 | 卡片套卡片 / 描边+阴影 | **0** | 全部页面 `CARD_CHECK`：嵌套卡 0、卡片 `box-shadow: none` |
| 3 | 大圆角（16+）/ 药丸按钮 | **0** | `RADIUS_CHECK`：圆角只出现 4/6/8/10，按钮 6、chip 4、分段 4–6 |
| 4 | 每个标题上方圆角方块 icon tile | **0** | 卡片标题只允许 16px 线性图标；无 icon tile 类规则 |
| 5 | 同一角色两种颜色（两套令牌） | **0** | 静态断言：`--md-*`/`--ui-*`/`--gap-*`/`--shape-*` 引用 0；`:root` 旧变量取值为空 |
| 6 | 700 字重 / 字号超 7 级 | **0** | `FONT_STEPS_CHECK`（下载页 + 设置页全量扫描）：字号 ⊆ {11,12,13,14,16,20,26}，字重 ⊆ {400,500,600} |
| 7 | 间距不守 4 基数 | **0** | `SPACING_CHECK`：页面/卡片/按钮/chip 的 padding·gap 全为 4 倍数；固定高 40/36/32/28 成立 |
| 8 | 页面骨架不一致 | **0** | 9 个一级页面 `SHELL_CHECK`：标题栏 40 + 侧栏 216 + 唯一 h1 26/600 + max 1120 + ≤1 填充主按钮 |
| 9 | 无意义入场 / stagger / 无限循环 | **0** | `MOTION_CHECK`：动画白名单仅 overlay/dialog/drawer/骨架/进度/spinner；`REDUCED_MOTION_CHECK` 归零 |
| 10 | 图标线宽/尺寸不统一、色块占位 | **0** | `ICON_CHECK`：每个可见 svg 均 24 网格 + 1.5 描边 + 14/16/20/24；品牌标记 16px 整数倍白名单 |
| 11 | emoji 当图标 / 装饰插画堆叠 | **0** | 全站图标只来自 `icons.tsx`；`ICON_CHECK` 拒绝图标系统外的 svg；无 emoji 字形 |
| 12 | 空态只有"暂无数据"没有下一步 | **0** | `EmptyState` 全站 7 处调用均带 `action`（Home/Instances/Download×3/InstallGame/Accounts/Crash） |

---

## 6. 断言改造：39 → 85（每条旧断言的去向）

**结论：原 39 条断言中 37 条原样保留并通过，2 条按新设计系统整条重写；另新增 46 条。**

| 旧断言 | 去向 | 说明 |
| --- | --- | --- |
| 许可文本副本 | ✅ 原样保留 | — |
| 无横向溢出 ×11 页面状态 | ✅ 原样保留（11 条） | 新骨架下仍通过 |
| 实例图标 / 模组检查 / 导出整合包 | ✅ 原样保留 | — |
| 伪 3D 头像 / 微软登录向导 | ✅ 原样保留 | — |
| 安装页结构 | ✅ 原样保留 | dev-browser mock 已补 `list_loader_versions`，加载器行不再显示假"探测失败" |
| 考古视图 / 版本列表滚动 / 内容浏览 / 130% 字号 | ✅ 原样保留 | — |
| 选项布局 / 新实例默认值 / 游戏目录 / 出站代理 / Java 运行时 | ✅ 原样保留 | Java 页安装/扫描按钮改为 outline 变体，功能断言不受影响 |
| 首次启动条款门槛 / 账户入口唯一 / 皮肤渲染回归 / 关于入口唯一 | ✅ 原样保留 | — |
| 排查面板 / 启动失败提示 / 结论可执行 / 条款内容 / 关于页内容 / 许可全文 | ✅ 原样保留 | — |
| **设计令牌一致** | 🔁 **整条重写** | 旧断言找 `.hero-card` / `.ui-input` / `.launch-btn`（内容平台时代选择器）+ `--ui-card` / `--md-primary` 两套已退役令牌 + 16px 圆角/24px 内距。新断言：卡片 = `--ds-surface-1` + 1px + 圆角 8 + 内距 16 + 零阴影；主按钮 = `--ds-accent-solid` + `--ds-on-accent`（32 高/圆角 6/14-500）；同屏恰好 1 个填充主按钮；表面阶梯逐级变亮；默认深色；旧令牌零残留。 |
| **卡片令牌** | 🔁 **整条重写** | 旧断言要求 `.about-page .ui-card` 的 16px 圆角 / 24px 内距；新断言要求 `--ds-surface-1` / 圆角 8 / 内距 16 / 1px / 零阴影 / 两列网格。 |
| 控制台无报错（全局） | ✅ 保留 + 强化 | 保留全局一条，同时**每页新增**「无控制台错误」断言（11 条） |
| （原文件中的 `ROOT_SCROLL_CHECK`） | ⚠️ 说明 | 该常量在原 `ui-check.mjs` 中**从未被任何 case 引用**（定义但未执行）；新骨架统一 `.ds-page` 滚动后其职责由「页面骨架 + 无横向溢出」覆盖。常量保留未删，避免"静默删除旧检查"。 |

### 新增断言（46 条）

| 组 | 条数 | 覆盖 |
| --- | --- | --- |
| 旧令牌零残留（静态扫 `index.css` + `styles/**`） | 1 | `--md-*` / `--ui-*` / `--gap-*` / `--text-*` / `--shape-*` 引用数必须为 0 |
| 页面骨架 | 9 | 9 个一级页面：标题栏 40 / 侧栏 216 / 唯一 h1 26/600 / `.ds-page-body` / max 1120 / 填充主按钮 ≤1 |
| 无控制台错误（逐页） | 11 | 每个页面状态加载 + 交互过程 0 条 console.error / 未捕获异常 |
| 图标尺寸 | 7 | 每个可见 svg：14/16/20/24 + 24 网格 + 1.5 描边 + aria-hidden；品牌标记 16px 整数倍 |
| 卡片规格 | 5 | 每张卡：radius 8 / padding 16 / 1px / 无阴影 / surface-1；嵌套卡 0 |
| 圆角集合 | 2 | 卡片 8 / 按钮 6 / chip 4 / 分段 4–6；全站无 ≥12px 与药丸按钮（圆形控件白名单） |
| 对比度令牌 | 1 | 正文 16.25:1 / 次文字 8.36:1 / muted 4.98:1（卡片 4.69）/ 边框 1.26 / 重边框 1.48；浅色 muted 4.69 / 5.03；双主题同标准 |
| 间距 4 倍数 | 1 | 页面/卡片/按钮/chip 的 padding·gap + 固定高 |
| 字号阶梯 | 2 | 下载页 + 设置页全量：7 级字号、3 档字重 |
| 数字等宽 | 2 | 主页 + 下载页：`.tabular/.num` 与全部纯数字文本 |
| 动效时长 / 减少动效 | 2 | 过渡 ⊆ {0,120,160,180}ms + 世界曲线；动画白名单；reduce 下 0s |
| 对话框规格 | 1 | 圆角 10 + 不透明 surface-2 + 1px + 浮层阴影 + 主操作 ≤1 |
| 输入框规格 | 1 | 32 高 + 圆角 6 + surface-2 + 1px + accent 焦点环 |
| 全站控制台 / 静态资源 404 | 1（+1 保留强化） | 全局"控制台无报错"沿用旧断言并逐页强化；新增 `Network.responseReceived` 无 ≥400 |

> 合计净新增 **46** 条（39 → 85）：上表 1+9+11+7+5+2+1+1+2+2+2+1+1+1 = 46。

---

## 7. 本轮修复清单（评审发现的 P0/P1/P2）

> C1–C12 为 task-7 收口修复，C13–C15 为 task-8 最终收尾；每条都已重新构建并跑过 85 条断言。

| # | 级别 | 问题 | 修复 |
| --- | --- | --- | --- |
| C1 | P1 | `.btn-text` 基类用 accent 色 → 主页快捷动作行 4 个图标全青绿，强调色面积超 3% | 文本按钮默认继承 `text-secondary`，hover 升 `text-primary`；accent 只留给"当前/可操作主路径"（`components.css`） |
| C2 | P2 | `.version-kind` 跨页类定义在 `pages-home.css`，下载/安装页也在用 | 唯一实现迁到 `pages-library.css`（下载/安装/实例创建共用），删除 home 里的一套外观与语义色漂移（旧版不再染红/染青） |
| C3 | P1 | `dev-browser.ts` 缺 `list_loader_versions` mock → 安装页加载器行显示"探测失败"（预览假象） | 补 mock（与 `list_loaders` 的 installImplemented 一致），截图与自检反映真实状态 |
| C4 | P2 | `.brand-mark` 20×20（16 栅格 ×1.25）导致方块边不落整像素、标题栏略糊 | 品牌标记改 **16×16** 整数倍（1:1），`layout.css` + `App.tsx` + 注释同步；`shape-rendering: crispEdges` 保留为防御 |
| C5 | P2 | Java 设置页行内按钮的 filled 降级靠 `.java-settings .btn-filled` CSS 覆盖（写法脏） | `JavaSettings.tsx` 的「重新扫描 / 安装」改用 `variant="outlined"`，删除整段 CSS 覆盖 |
| C6 | — | `GameVersion` 缺文件大小字段 → 版本表无「大小」列 | **只记录不改后端**（需 Core 协议新增字段，见 §10） |
| C7 | P2 | `PageShell` 副标题 13px + muted = 4.1:1，违反"muted 只允许 ≤12px" | 副标题改 **12px muted**（`layout.css`），DESIGN.md 三处同步为 12/muted |
| C8 | P2 | 输入框 placeholder 用浏览器默认 `#757575`（3.8:1）或 muted；`.content-search` 显式 muted | `.text-field/.search-field/.ui-input/.content-search` 的 placeholder 统一 `text-secondary`（≥4.5:1），DESIGN.md 同步 |
| C9 | P2 | 选中行（surface-2 底）上的 muted 只有 3.9:1 | `.home-inst-row.is-current` 与 `.account-row.active` 的副行信息改 `text-secondary` |
| C10 | P2 | `prefers-reduced-motion` 用 `0.01ms`（不是 0），且会覆盖 `--ds-motion: 0` | `base.css` reduced-motion 改 `0s`（无 transitionend/animationend 依赖，安全） |
| C11 | P2 | 下载页筛选 chip 的版本号、主页启动区版本号未等宽 | `.content-filter-chip` 加 `tabular-nums`；`Home.tsx` 版本 span 加 `.tabular` |
| C12 | P2 | 首屏条款门槛的免责文字 4.1:1 | `.terms-gate-meta` 改 `text-secondary` |
| C13 | P2 | `text-muted` 在深色 4.1–4.3:1 / 浅色 3.68:1（27 条检测命中，低于 WCAG AA） | 深色 `#78828C`（canvas **4.98** / surface-1 **4.69**）、浅色 `#67707A`（canvas **4.69** / white **5.03**）；`tokens.css` + `DESIGN.md` + `WORLD-BRIEF.md` + ui-check 断言同步；detect **27 → 0** |
| C14 | P3 | 关于页仍从 `../ui` import 旧 Card 包装（结构债） | 改 `import { Card } from "../design"`，About 页 CSS 间距改挂 `.ds-card > .ds-card-body`；迁移前后 DOM 几何探针 **逐像素一致**（10 卡 / 全部子元素 / scrollHeight 2772），ABOUT_TOKEN_CHECK 与 CARD_CHECK 仍全绿 |
| C15 | — | 上述改动的重跑 + 重拍 + 记录 | tsc ✅ / build ✅ / ui-check **85/85 PASS** / detect **0** / `docs/design/after/` 25 张重拍 / 本文档数据更新 |

### 评审中确认、但本期不修（记录）

| # | 级别 | 发现 | 原因 |
| --- | --- | --- | --- |
| 1 | P2 | 下载/安装版本表没有「大小」列 | `GameVersion` 协议无文件大小字段；root 决定只记录不改后端（需 Core proto 变更） |
| 2 | P3 | 浮层内 muted 短标签 4.43:1（`.dialog-subtitle` / `.exit-fact-label` / `.exit-section-title` / `.msa-flow-hint` / `.msa-note`） | 检测器只扫页面、不打开浮层（0 命中）；仅 11–12px 非正文标签；浮层样式不在本任务写作用域，下期约 5 条 CSS 换 `text-secondary` 即可 AA 全绿 |
| 3 | P3 | 主 chunk 523.68 kB（构建警告 >500 kB） | 已列入 `docs/OPTIMIZATION-GOALS.md` 的代码分割项，下期处理 |
| 4 | P3 | 安装页同屏 4 组决定 | root 决定下期做「基础/高级」折叠 |
| 5 | P3 | 死代码：`ui.tsx` 的 `SteveAvatar`（无引用）、`ui-check.mjs` 的 `ROOT_SCROLL_CHECK`（无 case 引用）、`.ui-card/.card/.panel` 兼容选择器 | 兼容选择器是有意的迁移窗口；死代码删除建议下期统一清理 |

---

## 8. 截图索引（`docs/design/after/`，1080×700 · 深色出厂）

> C13 抬色后 25 张截图已全部重拍（stateful dist，条款已同意；about 页显示 v1.0.0-preview.4）。

| 文件 | 内容 | 与诊断截图对照 |
| --- | --- | --- |
| `home/home.png` | 主页（启动区 5 项读数 + 唯一主操作 + 快捷动作行 + 最近实例） | `diagnosis/01-home.png` |
| `home/home-960x620.png` | 最小窗口主页 | `diagnosis/20-home-min-window-960x620.png` |
| `home/home-light.png` | 浅色主题主页 | `diagnosis/22-home-light-scheme.png` |
| `home/home-launch-failed.png` | 启动失败提示条（非崩溃面板） | — |
| `home/instances.png` / `instances-960x620.png` | 实例管理（行表 + 固定列 + 行动作） | `diagnosis/02-instances.png` |
| `home/instances-drawer.png` / `instances-menu.png` | 实例设置抽屉 / 每行操作菜单 | — |
| `library/download.png` | 资源下载（视图切换 + 版本表） | `diagnosis/03-download.png` |
| `library/download-content.png` | 内容浏览（筛选 + 卡片网格，真实图标/数据） | `diagnosis/03-*` |
| `library/install.png` | 安装游戏（左版本列表 + 右配置卡） | `diagnosis/04-install.png` |
| `library/install-progress.png` | 安装进度态（4px 条 + 等宽 % + 剩余时间 + 当前文件） | `diagnosis/18c/18d` |
| `system/settings-personalization.png` … `settings-java.png` | 设置 5 页签（3 组导航） | `diagnosis/05–09` |
| `system/accounts.png` | 账户（1 个填充主按钮 + 列表行 + 外置认证服务器） | `diagnosis/10` |
| `system/msa-wizard-open.png` | 微软登录向导弹窗（不透明浮层） | `diagnosis/15/16`（重构前透明叠字） |
| `system/crash.png` / `crash-analysis.png` | 崩溃诊断初始态 / 分析结果（结论 + 置信度 + 判定路径 + 证据） | `diagnosis/11/19` |
| `system/exit-report.png` | 游戏意外退出排查面板（4 项事实 + 结论 + 8 动作 + 一个首要动作） | `diagnosis/17*`（重构前不可读） |
| `system/about.png` | 关于（版本/数据边界/技术构成/许可） | `diagnosis/13` |
| `system/terms.png` | 服务条款（PageShell 内阅读排版） | `diagnosis/12` |
| `system/shell.png` | 外壳（标题栏 40 + 侧栏 216 + 内容区） | — |

---

## 9. Persona 红线（Operate：Alex / Sam + 项目用户）

**Alex（不耐烦的 power user）**：主页一键启动、实例行 hover 出动作、安装进度就地可见、控制台可收起——主任务 ≤3 次点击。红线只剩「没有键盘快捷键/批量操作」（P2，已记录）。

**Sam（键盘/低视力用户）**：全站可 Tab、焦点 2px accent 环可见、对话框 Esc 可关、图标有 aria、唯一 h1、130% 字号不溢出；muted 辅助文字在 C13 后 ≥4.5:1（深色 canvas 4.98），不再有正文级 WCAG 缺口。浮层内 muted 小标签 4.43 属已知微小例外（§3.2）。

**项目 persona「周」——多实例/多加载器重度玩家**：一屏能扫出「当前实例是哪个、版本/加载器/Java/上次游玩是什么、能不能启动」；实例表固定列可直接比较；崩溃/退出排查给结论与可执行动作。红线：Java 页适配分数需要读角标（P3 文案）。

---

## 10. root 已拍板事项与「只记录不做」

**task-8 已按 root 决定落地：**

1. **muted 抬色（C13）**：✅ 深色 `#78828C`（canvas 4.98 / surface-1 4.69）、浅色 `#67707A`（canvas 4.69 / white 5.03）；正文/辅助 WCAG AA 达标，`detect` 27 → **0**。
2. **About 迁 design Card（C14）**：✅ 已迁移，DOM 几何逐像素一致（视觉不变）。
3. **重跑 / 重拍 / 记录（C15）**：✅ tsc / build / ui-check **85/85 PASS**；25 张截图重拍；本文档更新。

**只记录不做（root 拍板留到下期）：**

1. `GameVersion` 缺文件大小字段（需 Core proto 变更）→ 下载/安装版本表「大小」列下期。
2. 主 chunk 523.68 kB 超 500 kB 警告 → 已列入 `docs/OPTIMIZATION-GOALS.md` 的代码分割项。
3. 安装页同屏 4 组决定 → 下期做「基础/高级」折叠。

**本轮新增的残余例外（不阻塞，供 root 知晓）**：浮层内 muted 短标签 4.43:1（§3.2）；检测器不扫浮层，若要求 AA 全绿可在下期把约 5 条浮层选择器换成 `text-secondary`。

---

## 11. M8（Refined Matrix 收口）追加

> 完整报告见 **[`docs/design/REVIEW-M8.md`](REVIEW-M8.md)**（M1–M7 全部完成后、对 preview.7 的独立评审与收口）。
> 本节只记录「相对本文件（M1 重构前基线）」的变化，避免两份评审各自演化。

| 项 | 本文件（M1 前，preview.4） | M8（preview.7） | 说明 |
| --- | --- | --- | --- |
| UI 自检 | 85 条全 PASS | **153 条全 PASS** | M1–M7 各阶段新增 + M8 新增「代表性路径点击深度 ≤2」「彩蛋面板 EN 文案」 |
| detect | 源码 0 / 渲染 0（13 状态） | **源码 0 / 渲染 0（26 状态：深/浅 × 中/英 + 首次引导）** | M8 首次把渲染态纳入常规扫描，暴露并修复 5 类问题（见 REVIEW-M8 §2.2） |
| critique | 32/40 Good | **38/40 Excellent** | 认知负荷失败 0（本文件 §2.1 当时的 1 项已随 M2/M3/M6b 解决） |
| audit | 18/20 Excellent | **19/20 Excellent**（P0/P1 = 0） | 唯一扣分：最小窗口 960×620 未单独断言（P3） |
| 主 chunk | 523.68 kB（>500 警告） | **469.90 kB（gzip 158.78）** | §10「只记录不做 2」已在本阶段完成 |
| 语言 | 仅中文 | 中文 + 英文（EN 9 页无 CJK 残留） | M4 |
| 版本 | 1.0.0-preview.4 | **1.0.0-preview.7**（四端一致，`:core:checkVersion` 通过） | — |

**本文件 §3.2 的「浮层内 muted 4.43:1」残余例外已在 M1 令牌上调后消失**：M8 复扫时浮层 muted 实际为 6.48:1（layer-2 `#292929` + muted `#ADADAD`），无需再做选择器替换。
