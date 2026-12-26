# Proposal: 规约保留 Lombok

## Why

v1.0.0 把 Lombok 整体判为"本项目不适用"并禁止使用（A2-2），依据是当时全仓 `import lombok` 实测 0 处。但这条不是技术结论，只是现状快照：Lombok 仍是团队熟悉的写法，`echannel-cloud` 的规约 v2.0 第 8.2 节也对它有硬约束（继承类禁 `@Data`、`@EqualsAndHashCode(callSuper = true)`、统一 `@Slf4j`）。继续禁会把"能用但要有规矩"变成"一律不许"，后续谁想用都得先推翻规约。

因此本变更把 Lombok 从"禁用"改为"允许但约束"，并同步修掉主规格里把 Lombok 归入"不适用项"的措辞。

## What Changes

- `SKILL.md` 升 v1.0.1：
  - A2-1 保持 `record` 优先（不可变契约），可变 POJO 明确可用 Lombok `@Getter`/`@Setter`/`@Builder`。
  - A2-2 由"禁 Lombok"改为"允许 Lombok + 三条硬约束"：继承类禁 `@Data`；继承场景 `@EqualsAndHashCode(callSuper = true)`；可序列化类显式 `serialVersionUID`。
  - A6 日志声明：新代码优先 `@Slf4j`；存量 `LoggerFactory` 不强制改造（避免一次性大改）。
  - "与 echannel-cloud 规约的差异"小节：Lombok 从"删除"移入"保留"，并写明例外。
- 主规格 `dev-standards`：MODIFIED "项目条款须锚定可核对的代码事实"——把 Lombok 从"不适用项"改为"允许但有约束项"，并区分"不适用项"（`serialVersionUID` 用于 record 场景、Feign 契约、Fastjson 禁令）。
- 不动任何代码，存量 0 处 Lombok 无需迁移。

## Capabilities

### New Capabilities

- 无。

### Modified Capabilities

- `dev-standards`: "项目条款须锚定可核对的代码事实"——允许项与不适用项需分别标注；Lombok 属"允许但有约束"，不再作为不适用项。

## Impact

- 文档：`.claude/skills/dev-standards/SKILL.md`（v1.0.0 → v1.0.1）、`openspec/specs/dev-standards/spec.md`（一条要求）。
- 代码与依赖：无改动；`pom.xml` 不新增 Lombok 依赖（用则各自模块加，属人工确认范围 P6-3）。
- 影响面：后续新代码可用 Lombok，但必须遵守 A2-2 三条硬约束；评审据此判定。
