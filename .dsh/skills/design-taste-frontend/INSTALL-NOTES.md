# 安装说明（裁剪版）

来源：https://github.com/Leonxlnx/taste-skill （tasteskill 2.5.1，MIT）

本目录是从上游 `skills/taste-skill/` 裁剪安装的：

| 上游内容 | 是否安装 | 原因 |
| --- | --- | --- |
| `SKILL.md` | 是 | 审美纪律正文（反模板化 / 反 AI slop） |
| `references/` | 是 | 各主题细则（layout / system / motion / cards …） |
| `library/` | 是 | 参考片段库 |
| `assets/`（33 MB） | 否 | 营销站的 HTML/CSS 组件与照片素材；本仓库是 React + Tauri 桌面应用，用不上 |
| `scripts/`（1.5 MB） | 否 | `gate.mjs` / `consistency.mjs` 是面向静态营销页的 Claude Stop-hook 检查器；frontmatter 的 `hooks` 是 Claude 专用，DSH 不执行 |

**使用边界（重要）**：tasteskill 面向 Persuade 模式（落地页、公司站、作品集），
它的铁律是"一屏一节 / hero 入场 / 每页一个 dealt moment"，**不适用于桌面工具类 UI**。
本项目的界面属于 Impeccable 定义的 **Operate 模式**（用户来完成任务：扫读性、一致性、原生预期优先，
品牌只活在细节里）。所以只取以下部分：

- 反模板化：拒绝"每个标题上方一个圆角方形图标 + 紫蓝渐变 + 卡片套卡片"这类默认解
- 真实感：屏幕上要出现真实的东西（真实图标、真实皮肤/头像、真实数据），不要占位灰块
- 细节微交互：hover 抬 2px、按下下沉、下划线画出来、焦点环可见——克制但存在
- 排版与边缘：左右内容边缘对齐、字号阶梯少而准、数字等宽
- 文案：先写清"这是什么"，不要广告腔

**不要**把 hero / 一屏一节 / 照片章节那套搬进启动器。