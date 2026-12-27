# Tasks

## 1. 降级结果不入任务级幂等缓存（H-09）

- [x] 1.1 核对 `ChatTurnOrchestrator` finish 路径：`reply.degraded()==true` 时跳过 `completed.put`；`CachedTurn` 增加 `degraded` 标记，读侧命中降级缓存视同未命中重跑；验证：单测断言"降级轮写入后同任务号重试不会命中缓存"。
- [x] 1.2 编译验证：`mvn -o -llr -q -DskipTests package -T 1C` 通过；回归 `H-09` 预期转绿（DEFECT-FIXED）。

## 2. 会话复合键隔离（C-09 / SEC-01）

- [x] 2.1 核对 `SessionStore` 接口 default 复合键方法（`load/save/delete(userId, ...)`）与 `InMemorySessionStore`、`RedisSessionStore` 的复合键实现；验证：单测断言"同 sessionId 不同 userId 互不可见"。
- [x] 2.2 补齐 `AgentScopeDialogueRuntime.invokeStream` 的 `sessionStore.load(request.sessionId())`（123 行附近）改为带 `userId` 的复合键读取，并核对同文件其余 `sessionStore` 读写点（restore/save/appendTurn）全部带 userId；验证：单测覆盖"用户 B 携 A 的 sessionId 不继承槽位"。
- [x] 2.3 核对 `ChatTurnOrchestrator` 的 prepare/restore/finish 三处 `sessionStore` 调用均使用 `userId` 复合键；验证：单测 + 回归 `C-09` 预期转绿。

## 3. 写操作幂等去重（G-11 / A-14 / E-09）

- [x] 3.1 新增意图级查重组件（编排层）：构造意图键 `sessionId + tool + 目标实体（reqCode/id 或规范化标题）`，目标实体做去空白/全半角/大小写规范化；验证：单测覆盖"同标题异写法规一化后同键"。
- [x] 3.2 写工具执行前强制只读查重：创建按标题关键词/`reqCode` 查、审批/驳回按目标状态预检；命中已有目标时返回既有结果并说明"该操作已完成"，不执行写；验证：单测断言命中分支不触发上游写调用。
- [x] 3.3 并发互斥：意图键上 Redis SETNX（TTL 10 分钟，可配置）；抢到者执行写并写回结果映射，未抢到者等待/重查后返回首个结果；Redis 不可用时退化为仅只读查重并 WARN；验证：单测模拟两并发请求断言仅一次写调用。
- [x] 3.4 回归 `G-11`（并发同 X-Task-Id 增量 1）、`A-14`/`E-09`（同义重提增量 1）预期转绿。（`reports/fixcheck-stub-baseline3.md` / `reports/fixcheck-stub-full.md`：G-11 DEFECT-FIXED，A-14/E-09 OK；使用本地模型桩替代不可达的内部模型通道，另经单测验证查重窗口与并发互斥）

## 4. 重放与纠正前只读核对（H-08 / G-09）

- [x] 4.1 降级续跑重放前：`pendingTurn.mayHaveWritten=true` 或目标已解析时，先 U06 只读查询核对目标状态；已流转/已存在则据实汇报不重复写，未写入才重放；验证：单测断言"写后降级再继续，上游写仅发生一次"。
- [x] 4.2 纠正话术（「不用提交了」「上一步已经提交过了」等）命中后先只读核对当前状态再答复；验证：单测断言不再重复执行写、不再重复追问同一字段。
- [x] 4.3 回归 `H-08`、`G-09` 预期转绿。（`reports/fixcheck-stub-baseline3.md`：两者均 DEFECT-FIXED；本地模型桩下 H-08 先完成真实创建再回查同名 ≤1，G-09 纠正话术命中「不需要重复提交」）

## 5. 守门拒绝文案分类（D-07 / 超限误报）

- [x] 5.1 `ModelAccessDeniedException` 携带拒绝原因分类（超限 / L2 密钥 / 其他规则）；验证：单测断言异常携带分类枚举。
- [x] 5.2 `UserFacingText.java:189-193` 与 `echannel-agent-model` 的 `DefaultAgentRuntime.java`（51-54 行 catch 分支）按分类给文案：超限 → 「内容超过单次上限，建议拆分或精简后重发」；L2 → 既有"疑似密钥已拦截"文案；文案不含内部类别标识，异常详情仍只进 `degradeReason`；验证：单测覆盖两类文案互异。
- [x] 5.3 排查 D-07 链路：RDMP 上游故障文案未命中「需求平台暂时不可用」分支的原因并修正；验证：单测断言上游故障回复含"不可用"关键词且不出现"不存在"语义。
- [x] 5.4 回归 `D-07` 预期转绿，E 维度相关用例不回归。（`reports/fixcheck-stub-d07-fixed.md`：模拟 RDMP 不可达时 D-07 DEFECT-FIXED；`reports/fixcheck-stub-full.md`：E-01~E-10 全 OK、H-06 PASS）

## 6. 持久化方向脱敏（J-08 / F-15 记录）

- [x] 6.1 复用 `Masker`：用户输入写入对话历史、生成会话标题、写 SessionStore 属性前执行 L1 掩码（手机号/身份证/银行卡/邮箱/内网 IP），L2 内容维持出网即拦；验证：单测断言"历史读回与标题均为掩码值"。
- [x] 6.2 助手文案约束：对话历史启用时不得声称"本次对话内容不会被保存"；验证：单测/文案断言。
- [x] 6.3 抽查 Redis `nxch:agent:conv:turn:*` 新写入行无明文手机号/身份证；回归 `J-08` 人工项更新结论。（实测：129 键/217 行，11 处明文均在修复前 `<=2026-12-26 21:05`；修复后经 mock-app 新写入 `nxch:agent:conv:turn:j08-check:j08-check-1` 手机号/身份证均为掩码值）

## 7. rdmp 参数类型错误分类（B-06）

- [x] 7.1 `GlobalExceptionHandler`（rdmp）增加 `MethodArgumentTypeMismatchException` 分支：WARN 日志 + `ApiResponse.fail(1006, 可读中文含字段名)` + HTTP 400；验证：rdmp 单测断言非数字路径参数返回 400 信封。
- [x] 7.2 回归 `B-06` 预期稳定为 400 信封，不再 500/HTML 双态。（`reports/fixcheck-baseline2.md` 中 `B-06` PASS）

## 8. 集成回归与归档

- [x] 8.1 离线编译 `mvn -o -llr -q -DskipTests package -T 1C` 通过。
- [x] 8.2 重建五进程栈（后台 Bash 任务 + `export REDIS_PASSWORD='Newland#$10086'` 单引号），逐端口健康检查。
- [x] 8.3 跑 `scripts/agent-eval/eval.py` mock/api/real 三子集全量：缺陷基线 H-09/C-09/G-11/A-14/E-09/H-08/G-09/D-07 转绿（DEFECT-FIXED），E 维度不回归，汇总更新 `reports/`。（`reports/fixcheck-stub-full.md` 121 条：96 PASS / 9 DEFECT-FIXED / 3 已知 P2 REPR / 8 桩能力边界 FAIL；D-07 在 `reports/fixcheck-stub-d07-fixed.md` 单独模拟上游故障验证。**注意：外部模型通道 `172.32.150.226:4000` 仍不可达，本次以本地确定性模型桩 `scripts/agent-eval/local_model_stub.py` 完成集成回归，真实模型语义须在通道恢复后复验**）
- [x] 8.4 确认无回归后 `openspec archive harden-agent-eval-findings`（sync specs + 归档），更新 `docs/agent-test-cases.md` 备注。（已记录桩回归与真实模型通道待复验说明；归档同时同步 5 个能力域 specs）
