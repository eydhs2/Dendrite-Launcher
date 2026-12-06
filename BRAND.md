# Dendrite Launcher · 品牌资产许可

> **一句话：代码是 AGPL-3.0；品牌资产是 All Rights Reserved。**
> 本文件不修改、不替代、也不撤回仓库根目录 [`LICENSE`](LICENSE) 的 GNU AGPL-3.0 授权。

## 1. 适用范围

| 资产 | 许可 |
| --- | --- |
| 源代码（`core/**`、`ui/**`、`proto/**`、`scripts/**`、构建与文档结构） | **GNU AGPL-3.0**（见 [`LICENSE`](LICENSE)） |
| 名称 **"Dendrite Launcher"**（以及在启动器语境下单独使用的 **"Dendrite"**） | **All Rights Reserved** |
| Logo / 图标：`ui/src/assets/brand/*.svg`、`ui/src-tauri/icons/**`、`docs/design/icon-preview.png`、`scripts/build-icons.mjs` 生成的图标族 | **All Rights Reserved** |
| 品牌视觉母题：**「信号沿分支传递」**（树突枝杈图形及其作为品牌识别的用法，见 `ui/src/assets/brand/DendriteMotif.tsx`、`ui/src/motion/DendriteSignal.tsx` 的视觉表达） | **All Rights Reserved** |
| 彩蛋文案：`ui/src/i18n/zh-CN.ts` / `en-US.ts` 中 `easterEggs` 命名空间下的全部文案，以及 `BRAND.md` §4 列出的品牌签名句 | **All Rights Reserved** |
| 品牌定义：`PRODUCT.md` / `DESIGN.md` / `docs/design/REFINED-MATRIX.md` 中的品牌章节、`TRADEMARKS.md` 与 `BRAND.md` 本身 | **All Rights Reserved**（文本随代码分发，但不得拿去给衍生项目当品牌） |

**不属于品牌资产**、仍按 AGPL-3.0 授权的内容：业务逻辑、组件与样式代码、协议定义、测试、构建脚本、通用 UI 文案（`easterEggs` 命名空间之外）。

## 2. 你可以 / 你不可以

**可以直接做（无需单独许可）：**

- 阅读、运行、研究、修改与再分发代码（按 AGPL-3.0 的要求）。
- 在未修改的官方版本中按原样使用品牌名称与图标（例如转载发布、打包分发官方构建）。
- 在文章、视频、评测、教程中**描述性引用** Dendrite Launcher 的截图、名称与 Logo，并注明来源。
- 说自己"基于 Dendrite Launcher 开发/二次开发"，只要主语是衍生项目自己的名字。

**需要事先书面许可（默认不授权）：**

- 发布衍生版时使用 "Dendrite Launcher" / "Dendrite" 作为产品名、副标题或应用名。
- 在衍生版中使用本仓库的 Logo、图标族、枝杈母题或彩蛋文案（包括改写后仍可识别的情况）。
- 把品牌资产用于商业产品、付费服务、域名、社交账号、应用商店条目或广告素材。
- 以任何方式暗示 Mojang Studios / Microsoft / Dendrite Launcher 维护者对衍生项目的背书或隶属关系。

## 3. Fork 者必须替换什么

发布衍生版本之前，**必须**替换下列品牌资产与名称（代码本身可以保留并继续按 AGPL-3.0 分发）：

1. 产品名与窗口标题（`ui/src-tauri/tauri.conf.json` 的 `productName` / `title`、`ui/index.html`、界面中的 "Dendrite Launcher" 字样）。
2. Logo / 图标族：`ui/src/assets/brand/**`、`ui/src-tauri/icons/**`，以及 `docs/design/icon-preview.png` 等品牌预览。
3. 品牌视觉母题：`ui/src/assets/brand/DendriteMotif.tsx` 与 `ui/src/motion/DendriteSignal.tsx` 的图形语言，或至少把作为"品牌标识"使用的部分换成自己的。
4. 彩蛋文案与品牌签名句（见 §4），以及 `easterEggs` 命名空间下的全部 i18n 文案。
5. 应用标识（`tauri.conf.json` 的 `identifier`、包名、更新源）与 README / 关于页中的品牌链接，避免与官方发布混淆。

AGPL-3.0 要求你保留代码的来源声明（原项目链接、许可与修改说明）；这与"换掉品牌资产"是两件事，必须同时做到。如果你只改了代码、保留品牌名发布，**同时违反 AGPL-3.0 的来源声明义务与本文件的品牌政策**。

## 4. 彩蛋文案（Brand Voice · All Rights Reserved）

以下句子、以及 `ui/src/i18n/{zh-CN,en-US}.ts` 里 `easterEggs` 命名空间的全部文案，属于品牌资产：

- 「树突会记住每一次连接。」/ "A dendrite remembers every connection."
- 「信号沿分支传递」/ "The signal travels along the branches."
- 《Dendrite 这个名字》与《构建彩蛋》两个彩蛋面板的标题、副标题与正文。

fork 者可以保留"彩蛋"这个机制与实现方式（代码仍受 AGPL-3.0 授权），但发布衍生版时必须替换这些句子。

## 5. 与 AGPL-3.0 的关系

- **代码授权不可撤回**：已经按 AGPL-3.0 发布的源代码，任何人都可以按该许可继续使用、修改与分发。本文件不改变这一点。
- **品牌不是代码**：AGPL-3.0 的授权范围是程序与对应源码，不包含商标、商品名称与品牌识别资产。本文件把这些资产单独保留权利，这是 Mozilla、Red Hat 等项目通行的"代码开源 + 品牌另算"做法。
- **分发义务仍然成立**：发布衍生版（含以网络服务形式提供）时，AGPL-3.0 要求的完整对应源码与许可声明不会因为"换了品牌"而免除。
- **商标另有规定**：名称与标识的使用政策见 [`TRADEMARKS.md`](TRADEMARKS.md)。

## 6. 获得授权

如需在衍生版中保留品牌名称/图标，或用于商业场景，请通过仓库 Issue 或维护者邮箱联系，说明项目、用途与分发范围。未获书面许可的使用视为不授权。

## 7. English summary

The **source code** of Dendrite Launcher is licensed under **AGPL-3.0** (see `LICENSE`). The **brand assets** — the name "Dendrite Launcher", the logo/icon family, the "signal along the branches" visual motif, the easter-egg copy and the brand definitions in this document — are **All Rights Reserved**. Forks must replace the brand assets and name before publishing a derivative distribution; this does not conflict with AGPL-3.0, which governs code, not branding. See `TRADEMARKS.md` for name and mark usage.

---

_最后更新：1.0.0-preview.6 · 维护者：Dendrite Launcher 项目_
