# M1 · 令牌与材质（Fluent）截图证据

> 阶段：Project: Refined Matrix · M1。方案：`docs/design/REFINED-MATRIX.md` §4 / §6.7。
> 截图环境：生产构建（`npx vite build`）+ `node scripts/serve-dist.mjs ui/dist 4187`，
> headless Edge（CDP），视口 **1080×700**，默认外观（无壁纸）除材质证据外。
> 外观通过 `localStorage["dendrite.appearance.v3"]` 注入；首次启动条款门槛已写入
> `dendrite.terms.accepted`，不遮挡主界面。

## 文件

| 文件 | 内容 |
| --- | --- |
| `dark-home.png` / `dark-settings.png` / `dark-download.png` | Fluent 深色（出厂）：canvas `#141414`、卡片 `#1F1F1F`、Fluent 蓝 `#115EA3` 填充 |
| `light-home.png` / `light-settings.png` / `light-download.png` | Fluent 浅色：canvas `#F5F5F5`、卡片 `#FFFFFF`、信号/填充 `#0F6CBD` |
| `mica-dark-home.png` | 材质证据：窗口 Mica（内置壁纸「暮色」+ blur 20px）+ 首层卡片 92% 半透明 + blur(20px) |
| `acrylic-dark-dialog.png` | 材质证据：浮层 Acrylic（layer-2 88% + blur(30px) saturate(1.4) + e3），账户页微软登录对话框 |

## 已知限界（留给后续阶段）

- **浅色 + 深色内置壁纸**：内置壁纸都是为深色设计的；浅色主题按 §4.7 只加 12%
  白蒙版，深色壁纸上的正文/辅助文字对比度不足。需要在 M5（个性化与外观资源包）
  提供主题感知壁纸或更强的浅色材质蒙版，M1 不越界改壁纸资源。
- 页面级浮层仍是旧材质：`.inst-menu`（实例行菜单，`pages-home.css`）、
  `.terms-gate-panel`（首次启动条款门槛，`pages-system.css`）仍是实色 + e3，
  未接 Acrylic/e2；M2/M6 处理。基础组件层（`.dialog` / `.drawer` / `.snackbar`）
  已是 Acrylic。
- 页面 CSS 的 hover/选中仍用 `--ds-surface-2/3`（= 新 layer-2/3），外壳组件已迁到
  `--ds-layer-hover`；M2 统一。
