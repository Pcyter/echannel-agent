Feature: RDMP BE-01 模块脚手架独立启动

  Background:
    Given Maven 多模块工程根目录可执行 mvn 构建
    And MySQL 是否可用不影响应用启动（Hikari 懒加载）

  Scenario: S1 模块纳入构建且编译通过
    When 在仓库根执行 mvn -q -DskipTests compile
    Then 构建退出码为 0
    And echannel-agent-rdmp/target/classes 下存在 RdmpApplication.class

  Scenario: S2 独立启动于 8084
    When 以 profile 启动 RdmpApplication（本地默认配置）
    Then 进程存活且监听 8084
    And 应用不依赖 echannel-agent-app/core/tools/model 任何类（依赖树无 com.nxch.agent 其他模块）

  Scenario: S3 健康端点可达
    When GET /actuator/health
    Then HTTP 200，body 含 "status"

  Scenario: S4 统一响应体与 Trace 透传
    When GET /api/v1/ping 带 X-Trace-Id: t-e2e-001
    Then HTTP 200
    And body 为 {"code":0,"message":"ok","data":"pong","traceId":"t-e2e-001"}
    And 响应头 X-Trace-Id 为 t-e2e-001
    When GET /api/v1/ping 不带 X-Trace-Id
    Then body 的 traceId 为非空 UUID 且响应头回写同值

  Scenario: S5 CORS 兜底生效
    When OPTIONS /api/v1/ping 带 Origin: http://localhost:5173 与 Access-Control-Request-Method: GET
    Then 响应头含 Access-Control-Allow-Origin
