# Tasks

## 1. 批 0：修复被注释吞掉的字典校验（行为变更，独立 commit）

- [x] 1.1 恢复 `RequirementService.update` 中失效的 `REQ_TYPE` 校验：把第 136 行被行注释吞掉的 `if (notBlank(type) && !Objects.equals(type, r.getType())) ensureDictCode("REQ_TYPE", type);` 拆回注释 + 独立语句行；验证：编辑请求把 `type` 改为 `REQ_TYPE` 下不存在的编码时返回 1006（此前返回 0）
- [x] 1.2 补 3 个回归用例（`RequirementApiContractTest` 或新建 `RequirementDictValidationTest`）：非法 type → 1006 且 `req_requirement` 行与 `version` 不变、无 `UPDATE` 历史；停用项不阻断改标题；合法变更 → `version` 递增且历史新增 `field=type` 的 `UPDATE`；验证：`mvn -o -q -pl echannel-agent-rdmp test` 全绿且新用例出现在 surefire 报告中
- [x] 1.3 提交为独立 commit（不带任何日志改动）；验证：`git show --stat` 只含 `RequirementService` 与测试文件

## 2. 批 1：rdmp 领域层业务日志

- [ ] 2.1 `RequirementService` 补 5 个动作的 INFO：`requirement.create`（reqCode、取号重试次数）、`requirement.update`（reqCode、变更字段数、乐观锁失败）、`requirement.transition`（reqCode、action、from、to、operator、costMs）、`requirement.get` 未命中（WARN，含 id）；字段顺序按 `design.md` D2；验证：`RequirementService` 内不再出现"只抛异常不打日志"的失败分支（1005/1007 由入口层统一打 WARN）
- [ ] 2.2 `DictService` 与 `CommentService` 补 INFO：字典增/改/删（dictType、itemCode、operator）、评论新增（requirementId、operator、长度）；验证：三个动作各有对应事件名，`grep 'dict\.\|comment\.add' logs/*.log` 可命中
- [ ] 2.3 在 `RequirementServiceTest`（或新增 `RequirementLogTest`）用 logback `ListAppender` 断言流转日志含 `reqCode/from/to`；验证：该用例断言失败时（故意改字段名）能红，恢复后绿
- [ ] 2.4 rdmp 入口层：`GlobalExceptionHandler` 对 `BizException` 补 WARN（code、path、operator），保留现有未预期异常的 ERROR；验证：连续触发 1001/1006/1008 各一次，日志各出现一条带 code 的 WARN 且响应体不变

## 3. 批 2：gateway 运行日志（含限流窗口聚合）

- [ ] 3.1 `GatewayProps.RateLimit` 增加 `logWindowMs`（缺省 `10000`，`-1` 关闭），yml 补注释说明；验证：`mvn -o -q -pl echannel-agent-gateway -am test` 全绿，启动日志中配置项打印值与 yml 一致
- [ ] 3.2 `RateLimitFilter` 实现窗口聚合：窗口内累计被拒次数与最近一次 uri/traceId，窗口结束打一条 `gateway.rate-limit.rejected count=.. windowMs=.. uri=.. lastTraceId=..`；验证：新增单测以窗口 200ms 连续触发 5 次 429，断言一条日志且 `count=5`
- [ ] 3.3 `RateLimitFilter` 补 DEBUG 放行日志（前缀、是否预检、剩余令牌可选），`TraceHeaderFilter` 补 DEBUG（生成/透传 traceId、注入 X-User-Id 是否为空）；验证：`com.nxch.agent.gateway=DEBUG` 下发起一次 `/api/agent/*` 与一次 `/api/rdmp/*`，前者有放行 DEBUG、后者无限流相关日志
- [ ] 3.4 路由转发日志：对 `/api/rdmp/**`、`/api/agent/**`、`/api/graph/**`、`/api/runtime/**` 各打一条 INFO（前缀、目标、状态码、costMs），只在非 2xx 或路由未命中时打 INFO，正常 2xx 归 DEBUG；验证：故意请求一个未配置前缀，日志出现 `gateway.route.miss` 且响应仍为 404 信封

## 4. 批 3：app 与 model 出口层日志

- [ ] 4.1 `AnthropicMessagesGateway` 补统一 INFO（provider、status、promptTokens/completionTokens、costMs）与 WARN（空内容、截断 `stop_reason`、非 2xx 状态码），不打印提示词与响应正文；验证：`NewlandRawModelGatewayTest`、`AgnesRawModelGatewayTest` 既存用例全绿，新增一条 ListAppender 断言"空内容时打 WARN 且消息不含正文"
- [ ] 4.2 `AgentScopeDialogueRuntime` 工具调用补 INFO（tool、tenant/user、结果条数或写入标识、costMs）与 DEBUG（参数摘要，按 `design.md` D5 只写字段名与长度）；验证：`AgentScopeDialogueRuntimeTest` 全绿，新增断言校验工具名与结果字段存在
- [ ] 4.3 `RdmpClient` 补出口日志：非 2xx 与反序列化失败打 WARN（path、status、code），成功打 DEBUG（path、costMs）；验证：`RdmpClientTest` 全绿，新增断言"上游 500 时打一条 WARN 且含 status=500"
- [ ] 4.4 会话历史与 Redis 降级补齐：`RedisConversationHistoryStore` 读取/写入失败与 `ChatTurnOrchestrator` 的降级分支统一 WARN（traceId、sessionId、动作），确认同一请求不产生 ERROR；验证：以不可达 Redis 端口启动 app 并发起一轮对话，响应正常且日志只有 WARN

## 5. 批 4：公共契约层注释

- [ ] 5.1 rdmp：`controller/*`（7 个）与 `service/RequirementService`、`DictService`、`CommentService`、`StatsService` 补类级职责 + 公共方法 Javadoc（前置条件、错误码集合、事务边界）；验证：`grep -c '/\*\*'` 显示每个文件至少 1 个类级块，且 1001/1002/1005/1006/1007/1008 在对应方法注释中被点名
- [ ] 5.2 app/model/core：`ChatController`、`ChatStreamController`、`AgentScopeDialogueRuntime`、`AnthropicMessagesGateway` 与两个通道子类、core 的 `AgentRuntime`/`ModelGateway`/`AgentTool` 端口补类级与方法级注释（讲清契约而非实现）；验证：逐文件人工对照"注释描述与实际行为一致"，把不一致处改到一致
- [ ] 5.3 config 与 gateway：`AgentProperties`（7 个嵌套 record）、`GatewayProps`、`RateLimitFilter`、`TraceHeaderFilter` 补类级注释，配置类注明"配置键不变"与缺省值来源；验证：`application*.yml` 零改动下启动成功，`StartupInfoPrinter` 输出与改前一致
- [ ] 5.4 entity/mapper 只补类级一行职责；验证：`entity/`、`mapper/` 下无方法级 Javadoc 噪音（`grep` 抽查）
- [ ] 5.5 逐文件核对注释与代码一致（重点：本轮涉及的所有文件），发现不一致以代码为准改注释；验证：产出核对清单，列明核对文件数与修正处数

## 6. 批 5：检索指引与集成回归

- [ ] 6.1 产出 `openspec/changes/add-comments-and-logging/log-retrieval.md`：日志位置（`logs/`、`LOG_DIR`）、按 `traceId`/`reqCode`/事件名检索的命令示例、级别切换方法、429 聚合窗口说明、脱敏边界（DEBUG 不脱敏）；验证：按文档命令能在真实日志文件中检索出一次完整需求流转链路
- [ ] 6.2 全量单测与打包：`mvn -o clean test`、`mvn -o -q -DskipTests package`；验证：全绿，用例数不少于 174 且新增用例均被统计
- [ ] 6.3 端到端：`scripts/e2e-smoke.ps1` 与 `scripts/smoke-rdmp.sh`；验证：e2e 7 段全通过、smoke `PASS=19 FAIL=0`
- [ ] 6.4 脱敏实测：用含手机号、姓名、身份证的样例请求跑一轮（需求创建 + 对话），人工核对日志文件；验证：INFO 及以上检索不到明文号码与姓名，DEBUG 开启时明细不含原文
- [ ] 6.5 三进程与前端：`scripts/demo-up.ps1 -WithWeb` 起 8080/8081/8084，`npm run build` 通过；验证：三个 `/actuator/health` 均 200，构建零告警

## Workflow follow-up

- 评审通过后执行 `openspec archive add-comments-and-logging`，确认 `openspec/specs/` 下新增 `ops-observability` 且 `rdmp-requirement-management` 增量已同步。
- 有效代码行会因日志回升（预计 +160~200），归档时在变更记录中说明，不回改 slim-code-30 的结论。
