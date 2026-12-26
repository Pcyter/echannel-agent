# Proposal

## Why

主规格 `openspec/specs/dev-standards/spec.md` 有两处与规约正文（v1.0.4）对不上：编号体系只写了 `A`、`P` 两支，漏掉本次新增的 `B` 段；Lombok 的核对依据仍写着"本项目当前未引入该依赖"。主规格自己的要求是"条款须锚定可核对的代码事实"，这两处恰好违反了它——评审人按主规格会得出"没有 B 段""项目不用 Lombok"的错误结论。

## What Changes

- 编号体系补 `B<序>`＝技术选型边界，并新增场景断言 A/P/B 三支齐全、B 段条款可被按编号定位
- "栈事实有出处"场景改为现行事实：依赖由父 pom 统一提供（`lombok.version=1.18.46`、`dependencyManagement` 中 `scope=provided`）、模块内不写版本；删除对外部项目名与外部规约版本的引用
- "不照搬不存在的技术"示例由"Feign 接口必须带版本号"改为"声明式 RPC 客户端接口必须带版本号"；"不适用"清单中的"Feign 契约"改为"声明式 RPC 客户端契约版本"，避免指向正文里已不存在的章节
- 规约正文同步：`## 怎么用` 的编号说明补 `B<序>`，版本升 v1.0.5 并写变更日志

## Capabilities

### New Capabilities

（无）

### Modified Capabilities

- `dev-standards`: 条款编号体系与"栈事实出处"两条要求随正文 v1.0.5 对齐

## Impact

- `openspec/specs/dev-standards/spec.md`（本变更归档时同步）
- `.claude/skills/dev-standards/SKILL.md`（编号说明一行 + 版本号 + 变更日志）
- 无代码、无构建、无外部依赖变化
