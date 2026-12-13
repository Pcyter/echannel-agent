# 接口契约：RDMP 平台底座（BE-01 范围）

| 字段 | 值 |
|---|---|
| 域前缀 | `/api/v1`（业务域 BE-02+ 冻结；本卡仅底座探针） |
| 后端 Provider | `com.nxch.agent.rdmp.RdmpApplication` + `rdmp.web.PingController` |
| 数据存储 | 无（脚手架阶段不建表；数据源懒加载） |
| 前端文件 | 网关预置 `/api/rdmp/**` → 8084（G01，FE-02 接入） |

## 端点清单

| 方法 | 路径 | 用途 | 请求 | 响应 | 鉴权/加密 |
|---|---|---|---|---|---|
| GET | `/api/v1/ping` | 底座探针（统一响应体验证） | 无 | `ApiResponse<String>`：`{code:0,message:"ok",data:"pong",traceId}` | 无（内网软约束） |
| GET | `/actuator/health` | 网关 30s 探活（G03） | 无 | actuator 原生格式 | 无 |

## 字段与口径

| 字段 | 类型 | 查询条件 | 约束 |
|---|---|---|---|
| code | int | — | 0 成功；1001-1010 业务码 BE-02+ 启用 |
| traceId | string | — | 取 `X-Trace-Id` 头，缺省 UUID；同时回写响应头 |
| data | T | — | 泛型 |

## 高风险口径（逐条核对，写"不适用"也要写）

- [x] **相似实体区分**：不适用（无表）
- [x] **查询条件白名单**：不适用（无查询）
- [x] **格式口径**：时间统一 DATETIME(3) 序列化 `yyyy-MM-dd HH:mm:ss.SSS`（BE-02 起生效，本卡配好 Jackson 时区 Asia/Shanghai）
- [x] **脱敏字段**：不适用
- [x] **写入语义**：不适用（只读探针）
- [x] **幂等与重试**：不适用
- [x] **主键来源**：不适用
- [x] **响应包装**：`ApiResponse` record，前端网关 G05 统一解包

## 未迁移能力（旧实现有，新实现不支持）

| 能力 | 原因 | 前端/调用方处理 |
|---|---|---|
| app 侧 `/api/agent/**` 各端点 | 属 app 模块，与 rdmp 无关 | 网关路由不变 |

## 调用样例

```bash
curl -H "X-Trace-Id: t-001" http://localhost:8084/api/v1/ping
# {"code":0,"message":"ok","data":"pong","traceId":"t-001"}
```
