# N5 · 个性化收敛：去掉缩放轴 + 主题包管理 + 系统字体选择（task-24）

> 执行：`theme-converge`｜前置：N1 侧栏账户（task-22，已完成）
> 本目录是 task-24 的截图证据与复现说明。截图跑在**生产构建的有状态副本**上
> （条款已同意 + 引导已完成 + 深/浅外观），见同目录 `tools/state-copy.mjs`。

## 1. 一句话结论

外观分区按用户确认**去掉缩放轴**（信息密度 / 字号 / 圆角三档），默认固定为标准档、
存储 v4→v5 静默迁移；新增**主题包管理**（4 内置 + 已导入包的预览/名称/作者·版本/启用/删除 +
导入 .dendrite-theme / 导出当前外观）与**系统字体选择**（Tauri 命令枚举 → 失败降级常见字体检测、
400/500/600 安全字重预览）。**ui-check 191 → 201 条全 PASS，impeccable detect 0 命中。**

## 2. 去掉了什么 + 存储迁移（用户确认的决定）

| 退役控件 | 原来的作用 | 现在的行为 |
| --- | --- | --- |
| 信息密度（紧凑/标准/舒适三档） | `--ds-density` = 0.9 / 1 / 1.1，缩放全部间距 | 控件移除；令牌保持默认 **1** |
| 字号缩放（90%–120% 滑杆） | `--ds-font-scale` 乘到 11–26 全部字号 | 控件移除；令牌保持默认 **1** |
| 圆角（锐利/标准/圆润三档） | `--ds-radius-scale` = 0 / 1 / 1.5 | 控件移除；令牌保持默认 **1** |

**为什么删控件不删令牌**：`tokens.css` 里所有 `calc(px * var(--ds-font-scale))` 都依赖它，
删令牌会让整套样式失去计量单位；控件移除 + 默认值 1 已经等于"只保留标准档"。

**存储迁移（`ui/src/theme.tsx`）**：

- 存储键 `dendrite.appearance.v4` → **`v5`**；`v4/v3/v2/v1` 全部作为 legacy 键读取。
- `migrateAppearance()` 逐字段白名单读取：`scheme / seed / backgroundType / builtinBackground /
  backgroundDim / micaBlur / acrylic / elevation / performanceMode / fontFamily / motion /
  navStyle / brandEffect / easterEggs / themePackId / themePackVars / themePackScheme` 照常保留；
  `fontScale / density / shapeScale` 与任何未知字段**丢弃且不报错**（下次写入只写 v5）。
- 字体栈归一化：v4 的 `"Microsoft YaHei UI", "Microsoft YaHei", sans-serif` 等旧值 → 新格式
  `"<家族>", <世界默认栈>`；被手动改坏的非法值（含 `;{}`/`url(`）回退到世界默认栈。
- **迁移有真实断言**（ui-check）：在导航前注入一份带 `fontScale/density/shapeScale/legacyGarbage`
  的 v4 数据 + 清空 v5，断言迁移后 scheme/seed/motion/acrylic/navStyle/彩蛋/字体栈全部保留、
  退役字段被丢弃、三条缩放令牌仍为 1。

## 3. 保留项（用户清单）

主题（深/浅/跟随）、强调色（8 预设 + 自定义 + 跟随系统）、背景（无/内置 6 张 CSS·SVG/本地图片/
本地视频 + 遮暗）、材质强度（Mica 模糊 / Acrylic / elevation / 性能模式）、动效三档、品牌特效
（树突信号 / 无）、彩蛋开关。另外保留**侧栏样式**（带文字/纯图标）——它不是缩放轴，属于导航偏好。

卡片结构从「信息密度与动效」「形状与导航」两卡收敛为：

```
外观
  ├ 主题色（8 预设 + 自定义 + 跟随系统）
  ├ 明暗模式
  ├ 语言
  ├ 动效与导航（动效 3 档 + 侧栏样式）   ← 原「密度+动效」卡，密度行删除
  ├ 背景壁纸
  ├ 字体（系统字体下拉 + 400/500/600 预览 + 状态行）← 原「字体」卡，字号滑杆删除
  ├ 材质强度
  ├ 品牌特效 + 彩蛋开关
  ├ 外观资源包（主题包管理）
  └ 危险操作（恢复默认外观）
```

## 4. 主题包管理（对标 HMCL `ThemePackManagementPage`）

列表 = **4 个内置包**（石墨 / Fluent 浅色 / 高对比度 / 性能，不可删）+ **已导入包**（按安装时间倒序）：

- **预览**：导入包若带 `preview.png`（Rust 解压到配置目录）显示真实预览图；否则用包声明的
  `--ds-layer-1/--ds-canvas/--ds-accent` 合成一块"迷你界面"色板（纯色，无渐变）。
- **名称 + 来源 chip**（内置/已导入）+ 当前启用 chip。
- **作者 · v版本**（新增行）+ 包描述（ellipsis 截断）。
- **启用**（内置与导入都有；启用后跑对比度闸门，不达标整体回退）/ **删除**（仅导入包）。
- 底部：「导入 .dendrite-theme…」「导出当前外观…」；导入非法包时给出具体原因（schemaVersion /
  变量白名单 / 路径穿越 / 资源类型等，M5 的校验原样保留：只接受声明式 `--ds-*` 变量，不执行 CSS/JS）。
- 已有导入包为空时显示 `themes.empty` 说明。

**导出当前外观**（`themes/library.ts` 的 `buildExportManifest`）在 N5 同步收敛：

- 不再写 `--ds-radius-scale / --ds-density / --ds-font-scale`（缩放轴退役）；
- 保留强调色家族（仅非默认蓝时）、`--ds-mica-blur`、`--ds-glass-blur`、`scheme` 建议值；
- ui-check 用 **invoke 拦截**断言导出的 `theme.json`：`schemaVersion=1`、含 `--ds-mica-blur`、
  不含三条缩放变量、全部变量以 `--ds-*` 开头、保存后出现「已导出」提示。

**旧包兼容**：`manifest.ts` 白名单里仍保留三条缩放变量（M5 导出的旧包会带），但
`splitPackVars()` 把它们放进 `RETIRED_AXIS_VARS` **丢弃不应用**，不会改布局。

## 5. 系统字体选择

### 枚举方式（`ui/src-tauri/src/lib.rs` 的 `list_system_fonts` 命令）

- 走 `reg query "HKLM\SOFTWARE\Microsoft\Windows NT\CurrentVersion\Fonts" /s` 与 HKCU 同一路径，
  **零新增依赖**（与 `get_accent_color` 同一取舍：项目刻意保持最小供应链面）。
- 解析 `REG_SZ` 值行 → 从值名提取家族名：去掉 ` (TrueType)/(OpenType)` 后缀、按 `&` 拆多家族、
  去掉 `@` 竖排前缀；只保留 `字母/数字/空格/._-` 且 ≤64 字符的家族名（拒绝 `;{}()` 等注入字符）。
- 去重（机器级优先）+ 按字母序 + 上限 400（`truncated` 标记）；失败返回空列表 + `detail`，不抛 IPC 错误。
- Rust 单测：值名 → 家族名（含 `&` 多家族 / `@` 前缀 / 注入字符拒绝）、`reg` 输出解析只认 `REG_SZ`。

### 降级（`ui/src/themes/fonts.ts`）

- Tauri 命令失败 / 非 Windows / 浏览器预览：用 canvas 宽度差**真实检测** 18 个常见字体候选
  （Segoe UI、微软雅黑、宋体、黑体、楷体、Noto、Consolas…），只列出本机真的装了的；
- 一个都检测不到 → 只剩「系统默认」，状态行写明"已降级为系统默认（不阻塞使用）"；
- 状态行区分三种来源：`已枚举 N 个系统字体` / `无法枚举系统字体，已检测本机 N 个常见字体` /
  `已降级为系统默认`。**任何失败都不弹错、不阻塞设置页。**

### 安全字重与预览

- 下拉第一项固定「系统默认」（空串 = 世界默认栈 `Segoe UI Variable Text / Segoe UI / Inter`）；
- 选中的家族拼成 `"<家族>", <世界默认栈>` 写进 `--ds-font-ui`，缺字自动回退到世界默认；
- 预览区三行 = **400 / 500 / 600 三档安全字重**（`SAFE_UI_WEIGHTS` 写死），不提供任意字重；
  字体缺字重时由系统合成，说明文字常驻；
- 字体值过 `sanitizeFontFamily`（Unicode 字母数字 + 空格 `" ' . , _ -`，拒绝 `;{}()<>`/`url(`/超长），
  localStorage 被手动改坏也写不进 CSS。

## 6. 断言：191 → 201（全 PASS）

```
cd ui; npx tsc --noEmit; npx vite build; cd ..
cargo build --manifest-path ui/src-tauri/Cargo.toml   # cargo test：17 passed（含 2 条字体解析单测）
node scripts/serve-dist.mjs ui/dist 4225
$env:SHOT_BASE="http://localhost:4225"; $env:SHOT_PORT="9533"; node scripts/ui-check.mjs
→ === UI 自检全部通过 ✔（断言 201 条） ===
```

新增/同步断言（`scripts/ui-check.mjs`）：

| 类别 | 断言 |
| --- | --- |
| 缩放轴移除（DOM） | 信息密度/字号缩放/圆角标签不存在；紧凑/舒适/锐利/圆润选项不存在；无字号滑杆；`--ds-font-scale/--ds-density/--ds-radius-scale` = 1；v5 存储无退役字段 |
| 缩放轴移除（静态） | `Appearance` 覆盖轴不再声明三字段；`applyAppearance` 不再写三条令牌；`Settings.tsx` 不渲染退役控件；zh-CN 无退役文案 key；`tokens.css` 三条令牌默认值仍为 1；存储键已迁 v5 |
| 存储迁移（浏览器） | 注入 v4（含退役字段 + 未知字段）→ v5：scheme/seed/motion/acrylic/navStyle/彩蛋/字体栈保留，退役字段丢弃，令牌仍为 1 |
| 主题包管理 | 4 内置 + 1 演示导入；每行有预览（图或色板）/名称/作者·版本/启用；仅导入包可删除；导入+导出按钮；当前标记唯一 |
| 导出当前外观 | 拦截 `export_theme_pack`：`schemaVersion=1`、含 `--ds-mica-blur`、不含三条缩放变量、保存后「已导出」提示 |
| 字体选择 | 下拉 ≥2 项且首项系统默认；3 行 400/500/600 预览；状态行说明枚举/降级来源；选中后写 `--ds-font-ui` 且预览即时生效，复位无残留；安全字重说明可见 |
| 字体（EN） | 字体卡片三行样例/字重标签全英文、下拉首项 `System default`（补强 EN 无中文残留） |
| 窄窗 | 960×620 设置页外观分区：文档/滚动区/卡片网格/主题包行/字体卡片均无横向溢出 |
| 同步旧断言 | `APPEARANCE_CHECK` 去掉密度/圆角 6 个选项要求，改为「动效 3 档 + 品牌特效 2 档」；其余 191 条全部保持 PASS |

## 7. 截图（10 张，1080×700 / 960×620）

| 文件 | 场景 |
| --- | --- |
| `dark-appearance-1080x700.png` | 深色外观分区顶部（主题色/明暗/语言；无缩放轴） |
| `light-appearance-1080x700.png` | 浅色同结构 |
| `dark-motion-navigation-1080x700.png` | 「动效与导航」卡：只剩动效 3 档 + 侧栏样式（密度/圆角已去） |
| `light-motion-navigation-1080x700.png` | 浅色同卡 |
| `dark-theme-packs-1080x700.png` | 主题包管理：4 内置 + 1 导入（预览/作者·版本/启用/删除/导入/导出） |
| `light-theme-packs-1080x700.png` | 浅色同区 |
| `dark-font-selection-1080x700.png` | 字体选择：下拉 + 400/500/600 预览 + 降级状态行 + 重新枚举 |
| `light-font-selection-1080x700.png` | 浅色同卡 |
| `dark-theme-pack-export-1080x700.png` | 「导出当前外观」成功提示（snackbar 已导出到 …） |
| `dark-appearance-960x620.png` | 960×620：侧栏折叠 64 + 单列卡片，无横向溢出 |

### 复现

```powershell
cd ui; npx vite build; cd ..

# 1) 有状态副本（%TEMP%\dendrite-n5-shots\{dark,light}，写 v5 外观）
node docs/design/after/n5/tools/state-copy.mjs

# 2) 两个静态服务
node scripts/serve-dist.mjs "$env:TEMP\dendrite-n5-shots\dark"  4235
node scripts/serve-dist.mjs "$env:TEMP\dendrite-n5-shots\light" 4236

# 3) 截图（自动起 headless 浏览器、只清本次 profile）
$env:SHOT_DARK_BASE="http://localhost:4235"; $env:SHOT_LIGHT_BASE="http://localhost:4236"
node docs/design/after/n5/tools/capture.mjs docs/design/after/n5
```

## 8. detect / 构建

| 项 | 结果 |
| --- | --- |
| `npx tsc --noEmit` | 通过 |
| `npx vite build` | 通过（主 chunk 491.71 kB，未新增依赖/字体文件） |
| `cargo test --manifest-path ui/src-tauri/Cargo.toml` | 17 passed（含 2 条字体解析单测） |
| `cargo build` | 通过 |
| `node scripts/ui-check.mjs` | **201 条全 PASS** |
| `impeccable detect --json ui/src` | **0 命中** |

## 9. 遗留（交给 N6 收口）

1. **字体枚举只覆盖 Windows 注册表**：非 Windows 平台走常见字体检测降级；若以后要跨平台，
   在 `list_system_fonts` 里按平台补实现即可（前端接口已平台无关）。
2. **字体包不随外观包导出**：`.dendrite-theme` 本轮不带字体文件（M5 遗留 + 导出清单只含声明式
   `--ds-*` 变量），跨机器导入不会自动带字体；需要时在 N6 决定是否扩展 `assets/` 字体资源。
3. **主题包「编辑元信息」未做**：用户确认清单里是「预览/名称/作者/启用/删除」，本次按此实现；
   重命名/改作者/换预览图需要 Rust 侧重写 theme.json + 目录，成本高，留在 N6 决策。
4. **导入包的真实 `preview.png` 只在 Tauri 内显示**：浏览器预览没有文件系统，仍是合成色板
   （`resolveFileUrl` 在浏览器返回空）。
5. **设置页左锚点高亮与外观卡片顺序**：外观分区变短（少 2 张卡），锚点滚动跟随已由 ui-check
   覆盖，未见异常；N6 若重排卡片顺序，请同步 `N5_*` 断言的滚动选择器（`.motion-card` / `.font-card` /
   `.theme-packs-card`）。
6. **旧 `.dendrite-theme` 包里的缩放轴变量被静默丢弃**（不报错、不生效）；这是兼容性取舍，
   如果 N6 想给用户提示，可在启用结果里加一条"包内缩放轴变量已忽略"的非阻断说明。
