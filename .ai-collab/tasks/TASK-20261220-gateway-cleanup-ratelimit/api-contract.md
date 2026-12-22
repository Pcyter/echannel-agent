# 接口契约：网关限流与僵尸接口摘除

| 字段 | 值 |
|---|---|
| 域前缀 | `/api/v1/gateway/**`（网关自有）+ `/api/agent/**`（限流作用域） |
| 后端 Provider | `echannel-agent-gateway`：`GatewayHealthController`（保留）、`GatewayRoutesController`（删除）、`RateLimitFilter`（新增） |
| 数据存储 | 无存储（令牌桶为进程内存态） |
| 前端文件 | `echannel-agent-web/src/api/gateway.ts`、`src/api/http.ts`、`src/api/client.ts`、`src/gateway/config.ts` |

## 端点清单

| 方法 | 路径 | 用途 | 变更 | 请求 | 响应 | 鉴权/加密 |
|---|---|---|---|---|---|---|
| GET | `/api/v1/gateway/routes` | 路由表只读展示 | **删除**（唯一消费者 GatewayView 同步摘除） | - | - | - |
| GET | `/api/v1/gateway/health/{id}` | 单目标状态（旧管理页状态点） | **删除**（消费者 V1.4 已废） | - | - | - |
| GET | `/api/v1/gateway/health` | 聚合健康 | 保留不变 | - | `{code,message,targets,traceId}` | 无 |
| POST | `/api/agent/api/v1/chat` 等全部 agent 路由 | 对话/工具调用 | 新增限流语义：超限时不转发上游，直接返回 429 | 任意 | 正常：上游原样；超限：`{code:4290,message,traceId}` HTTP 429 | 无（X-User-Id 软约束透传） |

**429 超限响应体（新增契约）**

```
HTTP/1.1 429
Content-Type: application/json
X-Trace-Id: <与请求头/生成一致的 traceId>

{
  "code": 4290,
  "message": "请求过于频繁，请稍后再试",
  "traceId": "<同 X-Trace-Id>"
}
```

## 字段与口径

| 字段 | 类型 | 查询条件 | 约束 |
|---|---|---|---|
| `gateway.rate-limit.capacity` | int | - | 令牌桶容量，默认 10，yml 可配 |
| `gateway.rate-limit.refill-per-second` | int | - | 每秒补充令牌数，默认 5，yml 可配 |
| `code`（429 体） | int | - | 固定 4290；rdmp 业务码 1001–1010，独立分段 |
| `traceId`（429 体） | string | - | 取 MDC（TraceHeaderFilter 写入），与响应头 X-Trace-Id 一致 |
| `HttpOptions.timeoutMs`（前端） | number | - | 单请求超时；缺省 60_000；chat 调用 180_000 |

## 高风险口径（逐条核对，写"不适用"也要写）

- [x] **相似实体区分**：不涉及表/集合；仅 `GatewayHealthController`（保留）与 `GatewayRoutesController`（删除）两个同域类，删除时不得误伤前者
- [x] **查询条件白名单**：不适用（无查询接口变更）
- [x] **格式口径**：时间不涉及；`code` 为整数枚举（4290 新增段）；`message` 为中文原文直出前端
- [x] **脱敏字段**：不适用（429 体仅 code/message/traceId，无业务数据）
- [x] **写入语义**：不适用（无落库；令牌桶为内存态，重启即满桶）
- [x] **幂等与重试**：不适用（限流无副作用；令牌消耗不回滚，重试消耗新令牌）
- [x] **主键来源**：不适用
- [x] **响应包装**：429 体沿用 `{code,message,traceId}` 业务信封；前端 `http.ts` 既有 `!ok || code!=0` 分支抛 `ApiError(message)`，无需新分支

## 未迁移能力（旧实现有，新实现不支持）

| 能力 | 原因 | 前端/调用方处理 |
|---|---|---|
| `GET /api/v1/gateway/routes` | 唯一消费者（网关查看页）随本任务摘除 | 不暴露（Tab 已删） |
| `GET /api/v1/gateway/health/{id}` | 消费者（旧管理页状态点）V1.4 已废 | 不暴露 |

## 调用样例

```ts
// 前端 429 超限与超时均经既有 ApiError 通道，调用方无需新代码：
// http.ts 内部：
//   !response.ok || body.code !== 0 -> throw new ApiError(body.code, body.message, body.traceId)
// 超时 -> throw new ApiError(-1, `请求超时（${秒} 秒无响应），请稍后重试`, traceId)
// ChatPanel catch 分支展示 e.message（既有代码，零改动）

// chat 单独放宽超时（api/client.ts）：
api.chat(sessionId, text, { timeoutMs: 180_000 })
```
