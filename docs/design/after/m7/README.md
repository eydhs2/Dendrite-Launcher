# M7 · 品牌母题 + 彩蛋 + 品牌资产 ARR 许可（截图索引）

> Project: Refined Matrix · M7（REFINED-MATRIX §6.8）
> 全部截图对 `ui/dist` 生产构建拍摄（`node scripts/serve-dist.mjs ui/dist 4206`，1080×700，中文默认 / `?lang=en-US` 英文）。
> 复现命令：`npx vite build` + 上述静态服务 + `SHOT_BASE=http://localhost:4206 SHOT_PORT=9485 node scripts/ui-check.mjs`。

## 截图

| 文件 | 内容 | 证明了什么 |
| --- | --- | --- |
| `01-logo-egg-zh.png` | 连点标题栏 Logo 5 次 → 彩蛋面板（完整体） | 枝杈 2s 生长结束态 + Dendrite 名字由来的文案 + 面板结构 |
| `02-logo-egg-en.png` | 同上 · 英文 | 彩蛋文案中英成对 |
| `03-build-egg-zh.png` | 关于页长按版本号 3s → 构建彩蛋面板 | 版本 / 构建 / 核心 / 协议 +「树突会记住每一次连接」；背景可见「品牌资产」许可行 |
| `04-build-egg-en.png` | 同上 · 英文 | EN 面板与「Brand assets」许可行 |
| `05-about-license-zh.png` | 关于页 → 开源许可卡 | 「代码 AGPL-3.0；品牌资产 All Rights Reserved（见 BRAND.md）」+ BRAND.md 下载链接 |
| `06-about-license-en.png` | 同上 · 英文 | 同上（EN） |
| `07-settings-egg-switch-zh.png` | 设置 → 外观 → 品牌特效卡 | 「彩蛋与幽默效果」开关，默认开 |
| `08-settings-egg-switch-en.png` | 同上 · 英文 | "Easter eggs & humor" 开启 |
| `09-about-brand-motif-zh.png` | 关于页品牌主卡 | 品牌母题三态：连接（全亮）/ 加载（逐段点亮）/ 空态（低对比线稿） |
| `10-about-brand-motif-en.png` | 同上 · 英文 | Connection / Loading / Empty state |
| `11-logo-egg-growth-mid-zh.png` | 彩蛋面板打开约 0.9s | 枝杈生长进行中（不是完成态 → 2s 生长是真实动画） |
| `12-install-progress-zh.png` | 安装页进度 65% | 加载/进度态：进度条 + 标题栏树突信号按进度点亮中支 |
| `13-home-brand-signal-zh.png` | 主页 | Core 连接态：标题栏树突信号常驻（静帧） |
| `14-titlebar-signal-connection-detail.png` | 标题栏 4× 细节 | 连接态静帧：三条枝全暗线 + 强调色主干，无动画 |
| `15-titlebar-signal-loading-detail.png` | 标题栏 4× 细节 | 加载态：中支按 65% 进度点亮，信号沿分支传递 |

## 彩蛋一览（全部默认开，设置 → 外观 → 彩蛋与幽默效果 可关）

| 彩蛋 | 触发方式 | 实现 |
| --- | --- | --- |
| Dendrite 由来 | 连点标题栏 Logo 5 次（1.5s 内） | `ui/src/assets/brand/easter-eggs.tsx` `useLogoEasterEgg` + `LogoEasterEggContent`；2s 枝杈生长 = `DendriteMotif.tsx` `DendriteGrowth`（stroke-dashoffset，非 Canvas） |
| 构建彩蛋 | 关于页长按版本号 3s | `useLongPress` + `BuildEasterEggContent`（构建信息 + 品牌签名） |
| 进度 100% 闪一次 | 安装/下载进度到 100% | 复用 M6a `<DendriteSignal>`（`celebrate` 受彩蛋开关控制；光带 600ms） |
| 控制台签名 | 控制台首次出现 `dendrite` 关键字 | `installConsoleSignature`，**仅 debug 构建**（生产包已确认整段被消除） |

## 许可声明落点（三处一致）

1. `BRAND.md`：品牌资产（名称 / Logo / 视觉母题 / 彩蛋文案 / 品牌定义）All Rights Reserved；fork 必须替换；与 AGPL-3.0 不冲突。
2. `TRADEMARKS.md`：名称与标识使用政策（允许描述性引用 / 原样分发；禁止衍生版冒用与暗示背书）。
3. `README.md` §许可 + 关于页「开源许可」卡片（i18n：`about.brandAssetsLicense`），并附 `BRAND.md` 下载链接。
4. `LICENSE` 本体未改动（仍是 AGPL-3.0 全文；由 `ui-check` 的静态断言守护）。

## 验证

- `ui-check`：**149 条全 PASS / 0 FAIL**（M7 新增 6 条：品牌许可静态、彩蛋开关、连点 Logo、关于页 ARR、长按版本号、进度 100% 闪一次）。
- `impeccable detect --json`：`[]`（0 命中）。
- debug 控制台签名实测：vite dev 下打印一次；生产 bundle 中 `%cDendrite Launcher` 与签名样式字符串 0 处。
