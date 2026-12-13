Feature: RDMP 前端底座 FE-01~03（网关/EP/API 层）

  Background:
    Given echannel-agent-web 可 npm install 且 npm run typecheck 通过
    And 后端 8084 可达（CORS 已开），8081 不在线也可展示离线态

  Scenario: S1 Element Plus 集成
    When 查看 package.json 依赖与入口注册
    Then dependencies 含 element-plus；构建无类型错误（vue-tsc 通过）

  Scenario: S2 前缀路由与最长匹配
    When 网关解析 /api/rdmp/api/v1/ping 与 /api/agent/api/chat
    Then 分别命中 rdmp→http://localhost:8084 与 agent→http://localhost:8081 预置路由
    When 管理页新增前缀 /api/rdmp/api/v2（更长前缀）
    Then 该前缀优先命中新地址

  Scenario: S3 配置持久化与预置保护
    When 刷新页面
    Then 自定义路由仍在（localStorage）
    And 预置两条路由不可删除、仅地址可改

  Scenario: S4 健康探活
    When 30s 轮询 /actuator/health（经网关目标地址）
    Then 8084 在线显示 UP；不可达目标显示离线态（"上游离线，请求可能失败"）

  Scenario: S5 请求透传与解包
    When 经网关请求 8084 /api/v1/ping
    Then 请求头自动带 X-Trace-Id（生成/透传）与 X-User-Id（缺省 anonymous）
    And 响应 {code,message,data,traceId} 被解包，业务代码直接拿到 data；code!=0 抛业务错误

  Scenario: S6 顶栏三视图
    When 打开应用
    Then 顶栏可切换 对话 / 状态 / 网关管理（标注"技术配置"），默认对话视图，现有面板不受影响
