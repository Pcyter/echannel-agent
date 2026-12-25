# ADR：RDMP 响应包装与 TraceContext 自持（不依赖 core）

| 字段 | 值 |
|---|---|
| 编号 | ADR-20261213-01 |
| 状态 | 已接受 |
| 关联任务 | TASK-20261213-rdmp-be01 |
| 决策人 | Opus |

## 背景

技术设计 §1（方案 C）要求 rdmp 独立启动且"响应包装与 TraceContext 在 rdmp 内自持同构实现，不依赖 app 任何类，避免循环依赖"。现有 `com.nxch.agent.core.guard.TraceContext` 与 `com.nxch.agent.app.controller.ApiResponse` 属于 app/core 链路。

## 决策

在 `com.nxch.agent.rdmp.controller` / `com.nxch.agent.rdmp.trace` 包内新写同构实现（ApiResponse record、TraceContext ThreadLocal、TraceIdFilter），字段语义与 app 侧一致（`{code,message,data,traceId}`、`X-Trace-Id`/`X-User-Id`），代码不共享、依赖不引用。

## 理由

1. rdmp 不依赖 app/core 是方案 C 的硬边界，保 starter 可选装配能力
2. 同构而非抽公共模块：避免为两处 record/filter 建第三个模块，且两侧演进节奏不同（rdmp 错误码 1001-1010，app 侧 400/403/500 口径不同）

## 被否决的方案

| 方案 | 否决原因 |
|---|---|
| 抽 echannel-agent-common 公共模块 | 引入新模块与版本联动，违背"零依赖自持"口径；两端口径本就不同 |
| rdmp 直接依赖 core 的 TraceContext | 循环依赖风险 + 违背方案 C 边界 |

## 后果

- 正面：边界干净，rdmp 可单独构建发布
- 负面 / 风险：trace 语义若将来要统一，需二次收敛（记入技术债）
- 需要人工复核的点：无
