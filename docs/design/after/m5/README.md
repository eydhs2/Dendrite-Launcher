# M5 · 个性化与外观资源包 · 收口报告

> 阶段：Project: Refined Matrix · **M5**。依据：`docs/design/REFINED-MATRIX.md` §6.5。
> 前置：M4（i18n 1212 条中英成对，122 条 UI 断言全 PASS）。
> **结论：M5 完成。** `tsc` / `vite build` / `cargo build` / `cargo test`
> 全绿；`ui-check **132/132 PASS**`（M4 的 122 条一条未删，新增 10 条；
> 源码 `impeccable detect` 0 命中）。

---

## 1. 交付一览

| 能力 | 落地 |
| --- | --- |
| 主题深/浅/跟随 | 既有能力保留（`?page=settings&anchor=look` → 明暗模式） |
| 强调色 | Fluent 蓝默认 + 8 预设 + 自定义取色（只改 accent 家族，L/C 锁 Fluent 蓝锚点） |
| 背景 | 无 / **内置 6 张（CSS·SVG 生成）** / 本地图片 / **本地视频（循环·静音）** |
| 材质强度 | Mica 模糊 0–40px、遮暗 0–80%、Acrylic 开关、elevation 开关、**性能模式**一键全关 |
| 密度 | 紧凑 90% / 标准 100% / 舒适 110% |
| 字号 | 90–120%（覆盖轴 `--ds-font-scale`） |
| 圆角 | 锐利 0 / 标准 1 / 圆润 1.5（`--ds-radius-scale`） |
| 动效 | 完整 / 精简（大动效关，颜色过渡 150ms）/ 关闭（`--ds-motion=0`） |
| 品牌特效 | 无 / **树突信号**（默认开；M6a 只读 `data-brand-effect`） |
| 外观资源包 | `*.dendrite-theme` 导入/列表/预览/启用/删除 + 导出当前外观 + 4 个内置包 |

代码位置：

```
ui/src/themes/                    新建（外观平台）
  manifest.ts                     theme.json 类型 / 变量白名单 / 结构+对比度校验（零 import，可被 Node 静态测试）
  backgrounds.ts                  6 张 CSS/SVG 内置背景（零外链，单张 < 2KB）
  builtin.ts                      4 个内置外观包（Graphite / Fluent Light / High Contrast / Performance）
  library.ts                      包变量拆分（轴 vs 运行时）/ 缩略图 / 导出清单构建
  error-text.ts                   错误 code → i18n key + 具体原因拼接
  use-theme-packs.ts              列表/导入/启用/删除/导出 + 启用后对比度闸门
  types.ts / index.ts             共享类型 / 对外出口
ui/src/theme.tsx                  覆盖轴扩展（背景层、材质、三档动效、品牌特效、包变量）
ui/src/pages/Settings.tsx         外观分区（强调色/背景/材质/密度/动效/圆角/品牌特效/资源包）
ui/src/styles/pages-settings.css  资源包列表行与失败横幅样式
ui/src/api.ts                     4 个 Tauri 命令的 TS 封装与 DTO 类型
ui/src-tauri/src/lib.rs           自实现 zip 读取 + 安全解压 + 4 个命令 + 12 条单元测试
ui/src/i18n/{zh-CN,en-US}.ts      新增 themes 命名空间（62 条）+ settings 个性化条目（36 条），中英成对
ui/src/dev-browser.ts             浏览器预览的包 mock（含 ?themePack=invalid 失败场景）
scripts/ui-check.mjs              6 条 M5 断言 + 4 条新用例的"无控制台错误"
docs/design/after/m5/             capture.mjs + 9 张截图 + detect/source.json + 本报告
```

---

## 2. 内置背景：6 张全部 CSS/SVG 生成

| id | 名称 | 实现 |
| --- | --- | --- |
| `radial` | 径向渐变 | 2 层 `radial-gradient` 强调色光晕 + 基础 `linear-gradient` |
| `grid` | 网格 | 2 层 `repeating-linear-gradient` 40px 细网格 + 强调色径向光 + 基础渐变 |
| `noise` | 噪点 | SVG `feTurbulence`（240×240 `stitchTiles="stitch"`）+ `feColorMatrix` 白/黑噪点，平铺 |
| `pixels` | 像素点阵 | SVG 单条 `path` 画 8×8 离散方块，32px 平铺（Minecraft 方块语言） |
| `contour` | 等高线 | SVG 4 条 C 曲线（仪器刻度感），强调色描边 |
| `dendrite` | 树突线稿 | SVG 分叉线条 + 3 个强调色节点（品牌母题"信号沿分支传递"的静态形态） |

- 深浅两套：`buildBuiltinBackground(id, scheme, accentHex)` 按明暗选底色/墨色。
- **跟随强调色**：调用方传入解析后的强调色 HEX（`deriveAccent` 或世界值），拼进
  CSS/SVG data URI（data URI 内不能用 `var()`，所以用实际色值重建；切色/切深浅时
  `theme.tsx` 会重建字符串）。
- **零外链**：不使用任何第三方图片；单张编码后 < 2 KB（静态断言保护）。
- 渲染：`theme.tsx` 把 `{image,size,repeat,position}` 写到 `.app-bg` 的 inline style；
  视频模式则向 `.app-bg` 插入 `<video muted loop autoplay playsinline>`。

> 为什么背景层由 `theme.tsx` 以命令方式挂到 `.app-bg`：M5 与 M6a 并行，`App.tsx`
> 是 M6a 的写作用域（页面切换动画钩子）。`.app-bg` 是纯装饰空节点（`aria-hidden`），
> 由 `ThemeProvider` 负责它的背景与视频子节点，边界清晰、零冲突。

---

## 3. `.dendrite-theme` schema 与校验清单

### 3.1 包结构（zip）

```
theme.json          必填：声明式清单（见 §3.2）
preview.png         可选：列表预览（PNG，≤8192²）
assets/**           可选：png/jpg/jpeg/webp/svg/woff2/ogg（只允许这些扩展名）
```

**只接受声明式变量覆盖，不执行 CSS/JS**，不写可执行文件——这是安全边界，不是"以后再补"。

### 3.2 theme.json

```jsonc
{
  "schemaVersion": 1,            // 必填，当前只支持 1
  "name": "Aurora Glass",        // 必填，1–64 字符
  "author": "tester",            // 必填，1–64 字符
  "version": "1.0.0",            // 必填，1–32 字符（semver-ish）
  "description": "…",            // 可选，≤140 字符
  "scheme": "dark",              // 可选：light/dark，启用时建议切换明暗
  "vars": {                      // 必填对象，≤64 条，键必须在白名单内
    "--ds-accent": "#7FD1C7",
    "--ds-mica-blur": "12px"
  },
  "assets": [],                  // 可选，≤64 条；只能引用包内真实存在的文件
  "capabilities": ["background-image"]  // 可选，≤16 条：background-image/font/sound
}
```

### 3.3 变量白名单（前端 `themes/manifest.ts` 与 Rust `theme_var_spec` 双实现）

| 类别 | 允许的令牌 | 值校验 |
| --- | --- | --- |
| 层级色 | `--ds-canvas` `--ds-layer-1/2/3` `--ds-layer-hover` | `#RGB/#RGBA/#RRGGBB/#RRGGBBAA` |
| 刻线 | `--ds-border` `--ds-border-strong` | 同上 |
| 文字 | `--ds-text` `--ds-text-secondary` `--ds-text-muted` | 同上 |
| 强调色家族 | `--ds-accent` `-fill` `-hover` `-pressed` `-text` `--ds-on-accent` | 同上 |
| 语义 | `--ds-success` `--ds-warning` `--ds-danger` | 同上 |
| 材质强度 | `--ds-mica-blur` `--ds-glass-blur` `--ds-bg-blur` | 整数/小数 px，0–40 |
| 缩放轴 | `--ds-radius-scale` 0–1.5 / `--ds-density` 0.85–1.15 / `--ds-font-scale` 0.9–1.2 | 数值 |

**明确拒绝**：`--ds-bg-image`（能引入 URL）、`--ds-acrylic-filter`（滤镜）、
`--ds-elevation-*`（复合阴影）、任何 `url()/var()/expression/javascript:` 片段、
`;{}<>"'\` 等 CSS 逃逸字符。

> 缩放轴与 `--ds-mica-blur` 在「启用包」时**迁移成 Appearance 覆盖轴**
> （`splitPackVars`）：界面控件与包声明只有一份真相，不会出现"包说圆角 1.5 /
> 控件显示标准"。

### 3.4 校验清单（失败给具体原因）

| 层 | 校验 | 失败 code（→ 中英文案） |
| --- | --- | --- |
| 文件 | 文件可读、≤20 MB、非空、zip 签名/EOCD | `unreadable` / `zip-too-large` / `zip-invalid` |
| zip 结构 | 条目 ≤128、单条解压 ≤16 MB、解压总计 ≤20 MB | `zip-too-many-entries` / `zip-too-large` |
| zip 结构 | 只允许 store/deflate；拒绝加密位；拒绝 ZIP64/多卷 | `zip-unsupported` |
| zip 结构 | 拒绝重复条目（大小写不敏感）、拒绝非 UTF-8 条目名 | `duplicate-entry` / `zip-invalid` |
| zip 结构 | 逐条 CRC32 校验、解压后长度必须与中央目录一致 | `zip-invalid` |
| 路径 | 拒绝 `\`、绝对路径、盘符、控制字符、`.`/`..` 段 | `path-traversal` / `asset-path-invalid` |
| 路径 | 只允许 `theme.json` / `preview.png` / `assets/**` 白名单扩展名 | `unsupported-file` / `asset-type-not-allowed` |
| 清单 | 顶层对象、`schemaVersion===1`、必填字段、长度/控制字符、version 格式、scheme 枚举 | `invalid-root` / `unsupported-schema` / `missing-field` / `invalid-field` |
| 清单 | vars 是对象且 ≤64 条、每条的键/值过白名单 | `too-many-vars` / `var-not-allowed` / `var-value-invalid` |
| 清单 | assets 引用必须真实存在于包内、不重复、≤64 条 | `asset-missing` / `asset-duplicate` / `too-many-assets` |
| 清单 | capabilities 枚举白名单、≤16 条 | `invalid-capability` / `too-many-capabilities` |
| 图片 | PNG/JPEG/WebP/SVG 读文件头尺寸，宽高 ≤8192 | `image-too-large` / `unsupported-file` |
| 预览 | preview.png 必须是合法 PNG（列表要用它做预览） | `unsupported-file` |
| 运行时 | 启用后实测关键令牌对比度（正文/卡片/辅助 ≥4.5:1、描边 ≥1.2:1），不达标整体回退 | `contrast-too-low` |

**双实现**：zip 级安全边界在 Rust（权威，12 条单元测试）；清单结构/变量白名单
前端另有一份（浏览器预览没有 Rust，且启用前要能给出本地化原因），由
`ui-check` 的 Node 静态用例覆盖。两份白名单必须一起改（各自有测试）。

### 3.5 内置包（4 个）

| id | 名称 | 行为 |
| --- | --- | --- |
| `graphite` | 石墨（默认） | 不覆盖变量；启用时把材质/动效/轴恢复出厂 |
| `fluent-light` | Fluent 浅色 | 建议切浅色（Fluent 官方浅色层级与强调蓝） |
| `high-contrast` | 高对比度 | 深/浅两套变量抬升正文与描边对比度；不强制明暗 |
| `performance` | 性能 | 3 个模糊强度变量归零 + 性能模式（关 Acrylic/elevation/动效） |

---

## 4. Rust 新命令（不动 gRPC / proto）

`ui/src-tauri/src/lib.rs`（新增约 1200 行 + 12 条单元测试；只新增 Tauri command，
`grpc_client.rs` 零改动）：

| 命令 | 作用 |
| --- | --- |
| `list_theme_packs` | 扫描 `<app_config_dir>/themes/*/theme.json` → `ThemePackDto[]`（按安装时间倒序） |
| `import_theme_pack(path)` | 读文件 → 安全解压校验 → staging → 原子 rename 到 `themes/<slug-hash>` → `{ok, pack, error}` |
| `delete_theme_pack(id)` | id 白名单 + canonicalize 越界检查 + 删目录（只允许删除导入包目录） |
| `export_theme_pack(manifestJson, previewSource)` | 校验清单 → 原生「另存为」→ 写 store 模式 zip（theme.json + 可选 preview.png）|

- **自实现 zip 读取**（store + deflate，`flate2` 已在 tauri 依赖树里）而不是引 `zip`
  crate：依赖面更小，且能把「拒绝加密 / 拒绝 ZIP64 / 拒绝路径穿越 / CRC 校验 /
  解压炸弹上限」逐条解释清楚。导出用自实现 store zip 写入。
- 存储目录：`<app_config_dir>/themes/<slug>-<fnv1a>`（同包重复导入覆盖，不堆积）。
- 失败**不抛 IPC 错误**：`ThemeImportOutcomeDto { ok:false, error:{code,field,detail} }`，
  前端把 code 映射成本地化文案，detail 给出具体原因。

单元测试（`cargo test` 全绿）：合法包导入+列表、zip 往返/CRC、路径穿越、
缺 theme.json、schemaVersion、变量白名单、资源扩展名、超大图片、CRC 损坏、
ZIP64/加密、清单规则、包 id 稳定性。

---

## 5. theme.tsx 覆盖轴扩展方式

`applyAppearance(appearance, effectiveSeed)` 的写入顺序（后者覆盖前者）：

1. **外观包变量**（`applyPackVars`）：先清上一包写入的变量，再按白名单写新值；
   缩放轴/材质轴已在启用时迁移成设置值，这里跳过，避免双写。
2. **个性化覆盖轴**：`--ds-font-scale` / `--ds-density`（0.9/1/1.1）/
   `--ds-radius-scale` / `--ds-font-ui` / `--ds-motion`（三档）。
3. **材质强度**：`--ds-mica-blur`（性能模式 0）、性能模式强制
   `--ds-glass-blur/--ds-bg-blur=0px`、`--ds-acrylic-filter=none` +
   `--ds-acrylic-layer-2=var(--ds-layer-2)`（关 Acrylic）、`--ds-elevation-1/2/3=none`。
4. **背景遮暗**：`--ds-bg-dim`（无背景时 0，不为空图层付合成成本）。
5. **强调色家族**：默认 Fluent 蓝不写覆盖；换色时按种子色相重算 6 个变量，
   清空时全部 remove（避免浅色主题残留深色值）。
6. **背景层**：`.app-bg` 的 inline `background-image/size/repeat/position` +
   `<video class="app-bg-video">` 生命周期。
7. **DOM 契约**（供 M6a 与后续 CSS 只读）：
   - `documentElement.dataset.scheme = "light" | "dark"`
   - `dataset.hasBackground = "true" | "false"`
   - `dataset.performance = "true" | "false"`
   - `dataset.brandEffect = "none" | "dendrite"`（缺省 `dendrite`）
   - `dataset.motionLevel = "full" | "reduced" | "off"`（性能模式时 `off`）

存储升级：`dendrite.appearance.v4`（旧 v1–v3 自动迁移：boolean 动效 → 三档、
旧 `comfortable`（数值 100%）→ `standard`、`custom` 背景 → `image`、
旧外链 `network` 背景退役、旧背景模糊并入 Mica 模糊、退役的青绿默认种子 → Fluent 蓝）。

---

## 6. i18n 新增 key（中英成对，`zh-CN.ts` 唯一真相）

- 新命名空间 **`themes`**（62 条）：资源包列表/导入/导出/删除/启用文案、4 个内置包
  名称与描述、26 条校验错误 code 文案（`themes.error*`）。
- `settings` 新增 36 条：`material*`（材质强度）、`micaBlur*`、`acrylic*`、`elevation*`、
  `performanceMode*`、`density*`、`motion*`、`corner*`、`brandEffect*`、
  `localVideo/chooseVideo/videoPath/videoHint`、`builtinBackground`。
- `theme` 命名空间新增 6 条内置背景名（`bgRadial/bgGrid/bgNoise/bgPixels/bgContour/bgDendrite`）。
- 模块级常量（4 个内置包、6 张背景）只存 `labelKey/nameKey`，渲染期 `t()`；
  没有新增中文 mock 数据（浏览器预览的演示包名/描述是英文），因此
  `dev-browser-zh-en.json` 无需改动。

---

## 7. ui-check 断言（122 → 132，原有 122 条一条未删）

新增 6 条断言 + 4 条新用例的"无控制台错误"：

| # | 断言 | 类型 | 守护什么 |
| --- | --- | --- | --- |
| 1 | 外观包 schema 校验（静态） | Node | `manifest.ts` 真会拒绝：缺字段/schemaVersion/变量白名单/颜色值/路径穿越/资源类型/资源缺失/超长 name，且每条给出具体 code+原因；合法清单不被误拒 |
| 2 | 内置背景 CSS/SVG 生成（静态） | Node | 恰好 6 张、深浅两套可渲染、单张 < 2 KB、无外部图片 URL |
| 3 | 外观设置项 | 浏览器 | 8 强调色预设 + 自定义取色器；背景 4 类来源；内置 6 张（无外链、无重复）；材质 5 项；密度/动效/圆角各 3 档；品牌特效 2 档；4 内置包 + 1 演示导入包（预览/启用/删除/导入/导出） |
| 4 | 非法包被拒且提示具体原因 | 浏览器 | 导入失败横幅 `role=alert`、含 `schemaVersion`、"不受支持"、"2 (supported: 1)"；非法包没有进列表 |
| 5 | 换背景/主题后对比度达标 | 浏览器 | 选「噪点」内置背景 + 启用「高对比度」包后实测：正文 18.42:1 / 次文字 16.48:1 / muted 13.21:1 / 描边 5.10:1；复位后无变量残留、背景回「无」 |
| 6 | 性能模式关闭模糊与动效 | 浏览器 | Mica/玻璃/壁纸模糊 = 0px、Acrylic=none、elevation 全 none、`--ds-motion=0`、无任何过渡；关闭后恢复 |

新用例排在 CASES 末尾（会改外观设置），各自负责复位，不影响前面的 122 条。

---

## 8. 验证（可复现）

```powershell
cd ui; npx tsc --noEmit; npx vite build; cd ..      # 均 0 退出（主 chunk 713.55 kB，>500 kB 为既有记录项）
cargo build --manifest-path ui/src-tauri/Cargo.toml  # 0 退出
cargo test --manifest-path ui/src-tauri/Cargo.toml   # 12 条 theme_pack_tests + 既有 3 条全绿
node scripts/serve-dist.mjs ui/dist 4203
$env:SHOT_BASE="http://localhost:4203"; $env:SHOT_PORT="9470"; node scripts/ui-check.mjs
#   === UI 自检全部通过 ✔（断言 132 条） ===
$env:SHOT_BASE="http://localhost:4203"; $env:SHOT_PORT="9470"; node docs/design/after/m5/capture.mjs
.dsh/skills/impeccable/scripts/impeccable.cmd detect --json ui/src   # []
```

截图（1080×700，`docs/design/after/m5/`）：

| 文件 | 内容 |
| --- | --- |
| `appearance-look-dark.png` | 外观分区顶部：主题色 8 预设 + 明暗模式 + 语言 |
| `appearance-backgrounds-dark.png` | 背景来源 4 类 + 6 张内置背景网格 |
| `appearance-material-dark.png` | 材质强度（Mica/遮暗/Acrylic/elevation/性能模式）+ 密度/动效/圆角/字体 |
| `appearance-packs-dark.png` | 外观资源包列表（4 内置 + 1 演示导入；预览/启用/删除/导入/导出） |
| `appearance-import-error.png` | 非法包导入失败：横幅给出具体原因（schemaVersion 2 不受支持） |
| `appearance-performance-dark.png` | 性能模式打开：模糊/阴影/动效全关 |
| `appearance-light.png` | 浅色主题下的外观分区 |
| `appearance-en.png` | 英文界面下的外观分区（EN 无中文残留的视觉证据） |
| `background-dendrite-home.png` | 应用「树突线稿」内置背景后的主页（Mica 只在内容区空隙透出） |

---

## 9. 遗留（给 M6a / M8 / 下期）

1. **外观包的 assets 本轮只做校验与预览，不做应用**（`capabilities` 字段已进 schema）：
   包里的背景图片/字体/音效要等 v2 的 `capabilities` 实际消费方。导出也只导出
   声明式变量（不含本地背景图），报告里已写明原因（避免把"我的本地文件路径"
   写进别人的包）。
2. **视频背景无法在 headless 预览里截到动帧**：截图只验证了设置项与 `<video>`
   数据契约；真实 Tauri 下需要本地视频文件（`pickFile` 选 mp4/webm/ogv/mov/m4v）。
3. **`export_theme_pack` 的预览图**：若当前没有导入包可借用 preview.png，导出的
   zip 只有 theme.json（schema 允许预览缺失，列表会退回用包变量合成的色板）。
4. **性能模式**当前一并把"动效"压到关闭（`--ds-motion=0`）；「精简」档仍保留
   颜色过渡（150ms），由 M6a 在 `dataset.motionLevel` 上做页面切换/Canvas 的减法。
5. M8 合并断言时注意：M5 的 4 条浏览器用例在 CASES 末尾且会改外观设置，合并
   其它阶段的末尾用例时要保证复位逻辑仍被执行。

