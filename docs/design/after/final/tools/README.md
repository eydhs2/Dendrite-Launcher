# M8 最终截图 / 渲染检测工具

`docs/design/after/final/` 的 40 张截图与 `docs/design/REVIEW-M8.md` 的渲染态 `impeccable detect` 都是对**生产构建**（`ui/dist`）拍的；本目录是复现工具。

## 1. 构建 + 三个静态服务

```powershell
cd ui; npx vite build; cd ..

# 有状态副本（引导已完成 + 条款已同意 + 深/浅外观）
node docs/design/after/final/tools/state-copy.mjs
# → %TEMP%\dendrite-m8-detect\{dark,light}

node scripts/serve-dist.mjs "$env:TEMP\dendrite-m8-detect\dark" 4230   # 深色
node scripts/serve-dist.mjs "$env:TEMP\dendrite-m8-detect\light" 4231  # 浅色
node scripts/serve-dist.mjs ui/dist 4232                               # pristine：首次启动（引导）
```

## 2. 截图（40 张，1080×700）

```powershell
$env:SHOT_DARK_BASE="http://localhost:4230"
$env:SHOT_LIGHT_BASE="http://localhost:4231"
$env:SHOT_PRISTINE_BASE="http://localhost:4232"
$env:SHOT_PORT="9531"
node docs/design/after/final/tools/capture.mjs docs/design/after/final
```

- `capture.mjs`：Edge headless + CDP（零第三方依赖），按页深链接导航；交互态（实例抽屉、下载详情、彩蛋面板、引导三步）用页面内脚本点击。
- 输出命名：`zh-dark-*` / `en-dark-*` / `zh-light-*` / `en-light-*` / `zh-dark-18..21-onboarding-*`。

## 3. 渲染态 detect（26 个状态，`REVIEW-M8.md` §2）

```powershell
$exe = "C:\Users\zyr\.impeccable\bin\0.1.35\impeccable.exe"
& $exe detect --json --viewport 1080x700 "http://localhost:4230/?page=home&lang=zh-CN"
& $exe detect --json --viewport 1080x700 "http://localhost:4232/?page=home&lang=zh-CN"  # 首次引导
```

状态清单与结果见 `docs/design/REVIEW-M8.md` §2.1（深色中文 14 / 深色英文 6 / 浅色 5 / 引导 1 = **0 命中**）。

> 提示：`impeccable.cmd` 在 Windows 下会把 URL 里的 `&` 交给 cmd 解析；脚本里直接调用 `%USERPROFILE%\.impeccable\bin\<version>\impeccable.exe` 可避免转义问题（版本目录见 `.dsh/skills/impeccable/scripts/VERSION` 对应缓存）。
