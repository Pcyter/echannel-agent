# Tasks

## 1. 规约正文对齐（`.claude/skills/dev-standards/SKILL.md`）

- [x] 1.1 `## 怎么用` 的编号说明由 `A<章>-<序>`、`P<域>-<序>` 补为三支（新增 `B<序>`＝技术选型边界）。验证：`Select-String -Pattern 'B<序>'` 在该段落命中，且 A/P/B 三支同时出现
- [x] 1.2 版本升 v1.0.5，三处同步：frontmatter `metadata.version`、`# echannel-agent 开发规约 vX` 标题、`**版本**：` 行。验证：三处读到的版本号一致且为 `1.0.5`
- [x] 1.3 变更日志顶部新增 v1.0.5 条目（日期 + 变更点 + 触发原因 + 来源变更 `align-dev-standards-spec`）。验证：日志首条为 v1.0.5 / 2026-12-26，且写明"编号体系补 B 系列"

## 2. 校验

- [x] 2.1 正文不得再出现外部项目信息与已撤回章节：`Select-String -Pattern 'echannel-cloud'` 命中 0；`Select-String -Pattern 'Feign'` 命中 0。验证：两条命令输出为空
- [x] 2.2 `openspec validate --all` 全部通过（0 failed），且 `openspec validate --change align-dev-standards-spec --strict` 无错误。验证：命令输出的 failed 计数为 0

## Workflow follow-up

- 归档本变更时把 delta 同步进 `openspec/specs/dev-standards/spec.md`，同步后逐场景比对新旧主规格的 `#### Scenario:` 数量与标题，确认 MODIFIED 未丢场景。
- 归档后确认主规格中 `echannel-cloud`、`Feign 契约`、"当前未引入该依赖" 三处字样均已消失。
- 提交时 `git add` 只带本变更相关路径，不夹带并行工作线改动。
