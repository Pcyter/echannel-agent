# Tasks

## 1. 迁移前比对（确认 delta 与归档原文一致）

- [x] 1.1 逐条比对本变更的两份 delta 与归档原文（`archive/2026-12-26-add-comments-and-logging/specs/**`）：要求标题、场景标题、正文一致。验证：`ops-observability` 6 条要求 / 13 个场景、`rdmp-requirement-management` 1 条要求 / 3 个场景，与归档文件的 `### Requirement:`、`#### Scenario:` 计数相等

## 2. 主规格落地前的实现锚点核对（只核对，不改代码）

- [x] 2.1 核对"关键业务节点留痕"的代码落点：rdmp 四类服务有日志（`RequirementService`/`CommentService`/`DictService`/`GlobalExceptionHandler`），网关 `echannel-agent-gateway` 全模块无日志。验证：`Select-String` 计数——rdmp `log.` 命中 > 0、gateway `Logger|log.` 命中 = 0，缺口写进提交信息
- [x] 2.2 核对"可串成一次业务全链"与"脱敏"的落点：`config/logback-common.xml` 输出含 `[%X{traceId}]` 与 `%mask`，`config/log/LogMasker`、`MaskingMessageConverter` 存在。验证：三处文件路径均存在，pattern 行含这两个占位符
- [x] 2.3 核对"编辑需求须校验字典编码"已实现：`RequirementService` 对**变更后**的 `type`/`priority` 调 `ensureDictCode`，非法值走 1006。验证：`RequirementService.java` 中存在 `!Objects.equals(...)` 与 `ensureDictCode` 同行调用（现为第 145–146 行）

## 3. 校验

- [x] 3.1 `openspec validate --changes --strict` 通过，且 `openspec validate --all` 为 0 failed。验证：两条命令输出均为 0 failed
- [x] 3.2 归档同步后主规格结构自查：`ops-observability` 主规格 6 条要求 / 13 个场景、`rdmp-requirement-management` 14 条要求 / 31 个场景；两份主规格内 delta 节头（`## ADDED/MODIFIED/REMOVED/RENAMED Requirements`）残留为 0；`### Requirement:` 前均有空行。验证：按上述计数逐项比对

## Workflow follow-up

- 归档本变更时把两份 delta 同步进主规格（`ops-observability` 由 ADDED 新建，Purpose 一并带入；`rdmp-requirement-management` 追加要求），同步后按 3.2 复核。
- 提交信息里写明"网关限流/路由日志、模型调用日志仍未实现"，避免主规格被当成已完成。
- 后续如需补齐实现，另立变更（`add-gateway-observability` 或类似），不在本变更内扩范围。
