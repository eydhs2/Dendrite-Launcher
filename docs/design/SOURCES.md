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