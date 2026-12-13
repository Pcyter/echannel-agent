# 接口契约：前端网关与统一 API 层（G01-G05）

| 字段 | 值 |
|---|---|
| 域前缀 | 前端内部模块（无后端新端点） |
| 后端 Provider | 目标：`http://localhost:8081`（agent，app 模块）/ `http://localhost:8084`（rdmp，CORS 已开） |
| 数据存储 | localStorage（路由表，G04） |
| 前端文件 | `src/gateway/*`（路由/探活）、`src/api/http.ts`（透传+解包）、`src/views/GatewayView.vue`（管理页） |

## 端点清单（网关转发目标，非新建后端）

| 方法 | 目标路径 | 用途 | 请求 | 响应 | 鉴权/加密 |
|---|---|---|---|---|---|
| GET | `<target>/actuator/health` | 30s 探活（G03） | 无 | actuator 原生 | 无 |
| * | `<target>/api/v1/**` | 业务转发（G01/G05） | 透传 + 注入头 | `{code,message,data,traceId}` | 无 |

## 字段与口径

| 字段 | 类型 | 查询条件 | 约束 |
|---|---|---|---|
| prefix | string | 最长前缀匹配 | 如 `/api/rdmp`；不可与预置重复删除 |
| target | string | — | 绝对地址 `http://host:port` |
| builtin | bool | — | 预置 true：不可删，仅地址可改 |
| X-Trace-Id | header | — | 有则透传，无则生成 UUID（G05） |
| X-User-Id | header | — | 缺省 anonymous |
| 解包 | — | — | code==0 → 返回 data；code!=0 → 抛 `{code,message}` 供 UI 提示 |

## 高风险口径

- [x] **相似实体区分**：网关层不碰业务实体
- [x] **查询条件白名单**：不适用
- [x] **格式口径**：traceId 字符串；health 解析 `status` 字段
- [x] **脱敏字段**：无
- [x] **写入语义**：路由表整表写 localStorage，键 `rdmp.gateway.routes`
- [x] **幂等与重试**：探活失败不重试（30s 自然周期）；业务请求不自动重试
- [x] **主键来源**：前端生成路由 id（nanoid/自增）
- [x] **响应包装**：G05 统一解包归一化

## 未迁移能力

| 能力 | 原因 | 处理 |
|---|---|---|
| 现有 ChatPanel 的 vite 代理请求 | 属既有功能 | 不动 |

## 调用样例

```ts
import { http } from '@/api/http'
const pong = await http.get<string>('/api/rdmp/api/v1/ping')
// → 'pong'（已解包；经路由表命中 http://localhost:8084）
```
