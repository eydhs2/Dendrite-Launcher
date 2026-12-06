# 第三方来源与许可（设计技能与参考）

本目录下的技能与参考文档均来自上游开源项目，仅作本地设计工作使用。

## .dsh/skills/impeccable

- 来源：https://github.com/pbakaus/impeccable
- commit：`fd00b34`（clone --depth 1）
- 版本：SKILL.md 声明 4.13.1
- 许可证：Apache 2.0（上游 LICENSE 文件）
- 安装方式：完整复制上游 `.dsh/skills/impeccable`（该仓库明确支持 DeepSeek Harness）
- 说明：`scripts/impeccable` 是启动器，首次运行会下载自包含引擎（需要网络；受限网络下设置 `HTTPS_PROXY`）

## .dsh/skills/design-taste-frontend

- 来源：https://github.com/Leonxlnx/taste-skill
- commit：`952435f`（clone --depth 1）
- 版本：tasteskill 2.5.1
- 许可证：MIT
- 安装方式：裁剪安装（只保留 SKILL.md / references / library），见该目录 `INSTALL-NOTES.md`

## .tools/design-refs/open-design（**不入库**）

- 来源：https://github.com/nexu-io/open-design
- commit：`de4359c`（clone --depth 1）
- 许可证：Apache 2.0
- 用途：设计系统参考库（`design-systems/` 133 套 + `skills/`）。`.tools/` 在 .gitignore 中，
  因此**采纳的结论必须摘录进 `docs/design/REFERENCES.md`**，不要只留本地路径。

## 重新获取

```powershell
git clone --depth 1 https://github.com/pbakaus/impeccable.git .tools/design-refs/impeccable
git clone --depth 1 https://github.com/Leonxlnx/taste-skill.git .tools/design-refs/taste-skill
git clone --depth 1 https://github.com/nexu-io/open-design.git .tools/design-refs/open-design
Copy-Item -Recurse .tools/design-refs/impeccable/.dsh/skills/impeccable .dsh/skills/impeccable
```
## Microsoft Fluent 2（Refined Matrix M1 的令牌依据）

- 来源：https://github.com/microsoft/fluentui （tokens 包）
- 下载的文件（`.tools/fluent-refs/`，不入库）：
  - `global-brandColors.ts` —— brandWeb ramp（brand[70]=#115EA3 / brand[80]=#0F6CBD / brand[100]=#479EF5）
  - `alias-darkColor.ts` / `alias-lightColor.ts` —— 深/浅主题 alias（background1/2/3、stroke1/2、foreground1/2/3、brandBackground）
  - `global-curves.ts` —— 动效曲线（curveDecelerateMax = cubic-bezier(0.1,0.9,0.2,1) 等）
  - `global-durations.ts` —— 50/100/150/200/250/300/400/500ms
  - `global-borderRadius.ts` —— 2/4/6/8/12/16/24…
  - `global-spacings.ts` —— 2/4/6/8/10/12/16/20/24/32
- 许可证：MIT（fluentui）
- 重新获取：
```powershell
$proxy = "http://127.0.0.1:7897"   # 受限网络下
$base = "https://raw.githubusercontent.com/microsoft/fluentui/master/packages/tokens/src"
$out = ".tools/fluent-refs"
New-Item -ItemType Directory -Force $out | Out-Null
foreach ($f in @(
  @('global/colors.ts','global-colors.ts'), @('global/brandColors.ts','global-brandColors.ts'),
  @('alias/darkColor.ts','alias-darkColor.ts'), @('alias/lightColor.ts','alias-lightColor.ts'),
  @('global/curves.ts','global-curves.ts'), @('global/durations.ts','global-durations.ts'),
  @('global/borderRadius.ts','global-borderRadius.ts'), @('global/spacings.ts','global-spacings.ts')
)) { Invoke-WebRequest -Uri "$base/$($f[0])" -Proxy $proxy -OutFile (Join-Path $out $f[1]) }
```

## 素材策略（背景/纹理/插画）

**全部用 CSS/SVG 生成，不引入第三方图片素材。** 原因：
1. 版权：内置背景要能随安装包分发，第三方图库的授权条款各不相同；
2. 包体：一张 4K 背景就 1–3 MB，而 CSS 渐变 + SVG 噪点 < 2 KB；
3. 主题化：CSS 生成的背景能跟随强调色/深浅/密度变化，第三方图片不能。

内置 6 张背景的实现方式：径向渐变 / 线性网格 / SVG feTurbulence 噪点 / 像素点阵 / 等高线 / "树突"分支线稿。
（如需真实照片素材，只允许用户**本地导入**，不随包分发。）