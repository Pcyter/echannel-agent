# Proposal

## Why

`add-comments-and-logging` 在 2026-12-26 归档时，它的两个 delta 规格没有同步进主规格：

- `ops-observability`：整份能力缺失——`openspec/specs/` 下 15 个能力里没有它，但归档目录里躺着 6 条要求 / 13 个场景
- `rdmp-requirement-management`：缺一条要求「编辑需求须校验字典编码」（3 个场景），主规格现有 13 条要求里没有它

`openspec validate --all` 仍是全过，因为归档目录不在校验范围——校验通过掩盖了主规格不完整。后果是：这两个能力的契约只存在于归档里，后续变更引用不到，AI 与评审都看不到"日志该做到什么程度"。

## What Changes

- 新建 `ops-observability` 主规格：从归档 delta 原样迁入 6 条要求 / 13 个场景（Purpose 一并带入）
- `rdmp-requirement-management` 主规格补 1 条要求 / 3 个场景
- **不修改任何代码**；不调整任何要求的措辞（原样搬运，避免二次编辑引入偏差）

## Capabilities

### New Capabilities

- `ops-observability`: 运行期业务日志的行为契约——关键节点留痕、可串成一次业务全链、级别口径、脱敏、旁路不改变业务结果、异常日志足以判断故障

### Modified Capabilities

- `rdmp-requirement-management`: 新增「编辑需求须校验字典编码」——只校验发生变更的 `type`/`priority`，非法值返回 1006 且不落库

## Impact

- `openspec/specs/ops-observability/spec.md`（新建）
- `openspec/specs/rdmp-requirement-management/spec.md`（新增一条要求）
- 无代码、无构建、无部署影响

## 已知实现缺口（不在本变更内修复，需另立变更）

同步前按代码核对过每条要求的落点，以下三项在主规格里会成为"契约已定、代码未做"的欠账，本变更只如实登记、不删要求、也不弱化措辞：

| 要求 | 锚点核对结果 |
| --- | --- |
| 网关限流拦截 / 路由转发留痕 | `echannel-agent-gateway` 全模块 `Logger`/`log.` 命中 **0**，`RateLimitFilter` 无任何日志 |
| 对话的模型调用留痕（通道、耗时、token 数） | `app`/`runtime` 有工具拒绝、A2A 失败、对话历史降级日志，未见模型调用成功的通道/耗时/token 记录 |
| 其余要求 | 已有落点：rdmp 业务节点日志（`RequirementService`/`CommentService`/`DictService`/`GlobalExceptionHandler`）、`logback-common.xml` 输出 `[%X{traceId}]` 与 `%mask`、`LogMasker`/`MaskingMessageConverter` |
