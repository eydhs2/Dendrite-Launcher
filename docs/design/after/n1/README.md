# N1 · 侧栏账户 + 2D 平面头像 + 右键切换（task-22）

本目录是 task-22 的截图证据与复现说明。截图跑在**生产构建**的「有状态副本」上
（条款已同意 + 引导已完成 + 深/浅外观），见 `tools/state-copy.mjs`。

## 目标形态（用户确认）

侧栏从上到下：**账户**（分类标题）→ **账户卡** → 主页 / 实例 / 下载 / 设置。
账户卡 = 40×40 二维头像 + 账户名 + 登录类型；点击进账户页；右键快速切换；
侧栏折叠（窄窗口 / 紧凑外观）只留头像，名字走 `title` 悬停提示。
**标题栏的账户胶囊已移除**：标题栏只留品牌标记 + Core 状态 + 窗口控制。

## 截图清单

| 文件 | 场景 | 复现参数（`?page=...`） |
| --- | --- | --- |
| `dark-sidebar-account-1080x700.png` | 深色 1080×700：账户卡在侧栏第一项（账户分类标题 + 40 头像 + Steve / 离线账户） | `home&lang=zh-CN`（state-copy 的 dark 副本） |
| `light-sidebar-account-1080x700.png` | 浅色 1080×700：同一结构，浅色下头像只保留 `0 1px 2px rgb(0 0 0/.12)` 轻阴影 | `home&lang=zh-CN`（light 副本） |
| `collapsed-960x620.png` | 960×620 折叠态：侧栏 64，账户卡只留 40×40 头像（名字走 title 悬停） | `home&lang=zh-CN`，`Emulation.setDeviceMetricsOverride 960×620` |
| `account-context-menu.png` | 右键快速切换弹层：各账户头像 32 + 名字 + 登录类型 + 当前账户勾选 + 管理账户入口 | `home&lang=zh-CN&accountMenu=1`（垫片代按右键，见下） |
| `sidebar-account-empty.png` | 未登录态：默认 Steve 皮肤 +「未登录 / 点击添加账户」 | `home&lang=zh-CN&accounts=none` |
| `accounts-page-avatar-32.png` | 账户页：列表行头像 32×32（对照侧栏 40）；侧栏账户卡在账户页显示选中态 | `accounts&lang=zh-CN` |

## 复现命令

```powershell
cd ui; npx vite build; cd ..

# 1) 有状态副本（%TEMP%\dendrite-n1-shots\{dark,light}）
node docs/design/after/n1/tools/state-copy.mjs

# 2) 两个静态服务
node scripts/serve-dist.mjs "$env:TEMP\dendrite-n1-shots\dark"  4217
node scripts/serve-dist.mjs "$env:TEMP\dendrite-n1-shots\light" 4218

# 3) 截图（1080×700 + 960×620 折叠 + 右键菜单 + 未登录，共 6 张）
$env:SHOT_DARK_BASE="http://localhost:4217"; $env:SHOT_LIGHT_BASE="http://localhost:4218"
node docs/design/after/n1/tools/capture.mjs docs/design/after/n1

# 4) 断言（含 N1 新增 6 条）
node scripts/serve-dist.mjs ui/dist 4217   # 或复用上面的 dark 副本
$env:SHOT_BASE="http://localhost:4217"; $env:SHOT_PORT="9497"; node scripts/ui-check.mjs
```

## 浏览器预览垫片（`ui/src/dev-browser.ts`）

| 参数 | 行为 |
| --- | --- |
| `?accounts=none` | 清空演示账户 → 未登录态（默认皮肤 +「未登录 / 点击添加账户」） |
| `?accountMenu=1` | 首帧后自动在账户卡上派发 `contextmenu`（截图用，等价用户按右键） |
| `?nav=compact` | 强制折叠外观（等价用户在外观设置里选「紧凑」） |

## 2D 头像规格（`ui/src/PlayerHead.tsx`）

- 来源：皮肤 64×64 的头部**正脸** 8×8（UV `8,8`）+ 帽子层 8×8（UV `40,8`）；
  旧版 64×32 与整数倍高清皮肤按宽度/64 缩放 UV。
- 渲染：Canvas `imageSmoothingEnabled=false` + CSS `image-rendering: pixelated`，
  最近邻放大成 40 / 32 / 24 三档（不画顶面/侧面，不是伪 3D）。
- 容器：圆角 8；深色 `0 1px 2px rgb(0 0 0/.35), 0 0 0 1px var(--ds-border)`、
  浅色 `0 1px 2px rgb(0 0 0/.12)`；登录/刷新/切换中叠 2px 环形进度；
  离线账户右下角 8px 灰点；`aria-label` = 账户名 · 登录类型。
- 未登录 / 皮肤加载失败：内置 64×64 默认皮肤（同步绘制，不闪空白），
  再回退到 `assets/skins/steve.png`。

## 与任务书验收的对应

| 验收项 | 证据 |
| --- | --- |
| 侧栏账户卡是第一项（40×40 头像、阴影、未登录文案） | `dark-sidebar-account-1080x700.png` / `sidebar-account-empty.png`；`ui-check`「侧栏账户卡」「未登录账户卡」 |
| 标题栏无账户胶囊 | `ui-check`「标题栏无账户胶囊」「账户入口唯一」 |
| 点击进账户页 | `accounts-page-avatar-32.png`；`ui-check`「账户卡点击进账户页」 |
| 右键出现切换菜单 | `account-context-menu.png`；`ui-check`「右键账户切换菜单」 |
| 960×620 折叠只留头像 | `collapsed-960x620.png`；`ui-check`「960×620 折叠侧栏只留头像」 |
| 2D 头像（像素放大 + 帽子层） | `ui-check`「2D 平面头像」「皮肤渲染回归」逐像素断言 |

> 说明：折叠态「悬停显示名字」用的是原生 `title`（webview 原生 tooltip），
> 无法在单帧截图里出图；`ui-check` 断言账户卡 `title` 非空，且折叠后 DOM 中
> 不再渲染文字（`.nav-account-text` 不存在）。
