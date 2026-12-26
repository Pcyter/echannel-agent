# Design

## Context

两个 delta 规格在 `add-comments-and-logging` 归档时留在归档目录里，没有进主规格。见 proposal.md - Why。当前 `openspec/specs/` 有 15 个能力，`rdmp-requirement-management` 13 条要求 / 28 个场景，`ops-observability` 不存在。

## Goals / Non-Goals

**Goals:**

- 两个 delta 的要求一字不改地进入主规格，能力树恢复完整
- 同步过程中留下可复核的比对证据（要求数、场景数、节头残留）

**Non-Goals:**

- 不补实现代码（网关日志、模型调用日志的实现欠账另立变更）
- 不改 delta 措辞、不拆分或合并要求、不删任何"暂时没实现"的要求

## Decisions

**D1 原样搬运，不做二次编辑。**
这批要求来自已归档变更的评审产物，二次措辞会引入无法追溯的偏差。风险是搬运时手误丢场景——所以任务的验收固定为"主规格场景数 = 归档 delta 场景数"（ops 13、rdmp 3）。

**D2 缺口如实登记在 proposal，不写进规格正文。**
规格是契约（该做到什么），缺口是实现状态（现在做到哪）。把"未实现"写进规格会让契约随实现漂移；写在 proposal 的缺口表里，既能被追踪，又不污染契约。

**D3 不因缺口而弱化要求。**
按 OpenSpec 的规矩，静默收窄就是失真；如果最终决定降低要求，那也应该是一个显式变更，由用户拍板。

## Risks / Trade-offs

- [主规格断言了代码还没做的行为 → 后续评审误判"已完成"] → proposal 的缺口表逐条列明锚点命中数（gateway `log.` 命中 0 等），归档提交信息里同样写一句
- [搬运时漏场景] → 场景计数比对；不等即视为同步失败，不移动目录
- [`rdmp-requirement-management` 是既有能力，用 ADDED 而非 MODIFIED] → 新增要求用 ADDED，符合 delta 语义；若后续要改这条，再走 MODIFIED
