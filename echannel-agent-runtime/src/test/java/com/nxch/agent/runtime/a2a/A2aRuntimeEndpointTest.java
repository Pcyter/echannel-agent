package com.nxch.agent.runtime.a2a;

import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.core.a2a.A2aProtocol.AgentCard;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcRequest;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A2A 1.0 服务端契约：AgentCard、SendMessage / GetTask 与错误口径。
 */
class A2aRuntimeEndpointTest {

    private A2aRuntimeEndpoint endpoint;
    private A2aTaskStore tasks;

    @BeforeEach
    void setUp() {
        tasks = new A2aTaskStore();
        endpoint = new A2aRuntimeEndpoint(new AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                return new AgentReply("t-1", "已收到：" + request.input(), List.of(),
                        Confidence.HIGH, List.of(),
                        Usage.unavailable(), false, null,
                        TurnStatus.COMPLETED, List.of(), null);
            }
        }, tasks, "http://localhost:8082");
    }

    private A2aRuntimeEndpoint endpointWith(AgentRuntime runtime) {
        return new A2aRuntimeEndpoint(runtime, tasks, "http://localhost:8082");
    }

    private JsonRpcRequest request(String method, Map<String, Object> params) {
        return new JsonRpcRequest(A2aProtocol.JSONRPC_VERSION, "req-1", method, params);
    }

    private Map<String, Object> delegationParams(String taskId) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put(A2aProtocol.PARAM_ANALYSIS_MODE, A2aProtocol.SKILL_REQUIREMENT_ANALYSIS);
        params.put("taskId", taskId);
        params.put("message", Map.of("role", "user", "parts", List.of(Map.of("kind", "text", "text", "需求分析"))));
        return params;
    }

    private A2aTask awaitTerminal(A2aRuntimeEndpoint target, String taskId,
                                  String userId, String traceId) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        A2aTask last = null;
        while (System.currentTimeMillis() < deadline) {
            JsonRpcResponse fetched = target.jsonRpc(request(A2aProtocol.METHOD_GET_TASK,
                    Map.of("id", taskId)), userId, traceId, null, null).getBody();
            if (fetched != null && fetched.error() == null) {
                last = (A2aTask) fetched.result();
                if (!A2aProtocol.TASK_STATE_WORKING.equals(last.status().state())) {
                    return last;
                }
            }
            Thread.sleep(20);
        }
        return last;
    }

    @Test
    @DisplayName("AgentCard 声明 A2A 协议版本 1.0、已实现的传输绑定与委托技能")
    void agentCardDeclaresA2aVersionAndBindings() {
        AgentCard card = endpoint.agentCard();

        assertThat(card.protocolVersion()).isEqualTo("1.0");
        // 仅 JSONRPC 绑定已实现；声明必须与实际可用端点一致（未实现的 HTTP+JSON 端点不得声明）
        assertThat(card.supportedInterfaces()).hasSize(1);
        assertThat(card.supportedInterfaces())
                .allSatisfy(i -> assertThat(i.protocolVersion()).isEqualTo("1.0"));
        assertThat(card.supportedInterfaces().get(0).protocolBinding()).isEqualTo("JSONRPC");
        assertThat(card.supportedInterfaces().get(0).url()).isEqualTo("http://localhost:8082/a2a");
        assertThat(card.skills()).extracting(A2aProtocol.AgentSkill::id)
                .contains("dialogue_qa", "requirement_analysis");
    }

    @Test
    @DisplayName("对话链路 SendMessage 保持同步：可用 GetTask 查到同一任务，重复发送不重复执行")
    void sendMessageAndGetTask() {
        Map<String, Object> params = Map.of(
                "message", Map.of("role", "user", "parts", List.of(Map.of("kind", "text", "text", "你好"))),
                "taskId", "task-1",
                "sessionId", "session-1");

        JsonRpcResponse sent = endpoint.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE, params),
                "user-1", "trace-1", "task-1", null).getBody();
        assertThat(sent).isNotNull();
        assertThat(sent.error()).isNull();
        A2aTask task = (A2aTask) sent.result();
        assertThat(task.status().state()).isEqualTo("completed");
        assertThat(task.status().message().text()).contains("已收到：你好");

        JsonRpcResponse fetched = endpoint.jsonRpc(request(A2aProtocol.METHOD_GET_TASK,
                Map.of("id", "task-1")), "user-1", "trace-2", null, null).getBody();
        assertThat(fetched).isNotNull();
        assertThat(fetched.error()).isNull();
        assertThat(((A2aTask) fetched.result()).id()).isEqualTo("task-1");
        assertThat(tasks.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("未知方法与不支持协议版本返回明确错误且含追踪标识")
    void unsupportedMethodAndVersionReturnExplicitErrors() {
        JsonRpcResponse unknown = endpoint.jsonRpc(request("UnknownMethod", Map.of()),
                "user-1", "trace-x", null, null).getBody();
        assertThat(unknown).isNotNull();
        assertThat(unknown.error().code()).isEqualTo(A2aProtocol.ErrorCode.METHOD_NOT_FOUND);
        assertThat(unknown.error().traceId()).isEqualTo("trace-x");
        assertThat(unknown.error().message()).doesNotContain("Exception");

        JsonRpcResponse badVersion = endpoint.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE,
                Map.of("protocolVersion", "0.3")), "user-1", "trace-y", null, null).getBody();
        assertThat(badVersion).isNotNull();
        assertThat(badVersion.error().code()).isEqualTo(A2aProtocol.ErrorCode.UNSUPPORTED_PROTOCOL_VERSION);
        assertThat(badVersion.error().message()).contains("1.0");
    }

    @Test
    @DisplayName("需求分析委托异步执行：先返回 working，轮询取回结构化产物，空写授权并复用完成 task")
    void delegationReturnsStructuredAnalysisAndDeniesWrites() throws Exception {
        List<AgentRequest> received = new ArrayList<>();
        A2aRuntimeEndpoint delegating = endpointWith(new AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                received.add(request);
                return new AgentReply("t-1",
                        "摘要：渠道酬金对账需求建议补充对账周期\n"
                                + "风险点：口径不齐\n- 对账周期未定义\n"
                                + "建议：明确字段口径；补充灰度方案", List.of(),
                        Confidence.HIGH, List.of(),
                        Usage.unavailable(), false, null,
                        TurnStatus.COMPLETED, List.of(), null);
            }
        });
        Map<String, Object> params = new LinkedHashMap<>();
        params.put(A2aProtocol.PARAM_ANALYSIS_MODE, A2aProtocol.SKILL_REQUIREMENT_ANALYSIS);
        params.put(A2aProtocol.PARAM_REQUIREMENT_TITLE, "渠道酬金对账");
        params.put(A2aProtocol.PARAM_REQUIREMENT_DESCRIPTION, "新增对账审批流程");
        params.put(A2aProtocol.PARAM_REQUIREMENT_PRIORITY, "P1");
        params.put("taskId", "a2a-analyze-wf-1");
        params.put("sessionId", "wf-1");
        params.put("message", Map.of("role", "user", "parts", List.of(Map.of("kind", "text", "text", "需求分析"))));

        JsonRpcResponse first = delegating.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE, params),
                "user-1", "trace-1", "a2a-analyze-wf-1", "rdmp_requirement_create").getBody();
        assertThat(first.error()).isNull();
        A2aTask accepted = (A2aTask) first.result();
        assertThat(accepted.status().state()).isEqualTo(A2aProtocol.TASK_STATE_WORKING);
        assertThat(accepted.id()).isEqualTo("a2a-analyze-wf-1");

        A2aTask task = awaitTerminal(delegating, "a2a-analyze-wf-1", "user-1", "trace-1");
        assertThat(task).isNotNull();
        assertThat(task.status().state()).isEqualTo(A2aProtocol.TASK_STATE_COMPLETED);
        assertThat(received).hasSize(1);
        assertThat(received.get(0).allowedTools()).isEmpty();
        assertThat(received.get(0).variables())
                .containsEntry(A2aProtocol.PARAM_ANALYSIS_MODE, A2aProtocol.SKILL_REQUIREMENT_ANALYSIS);
        assertThat(received.get(0).input()).contains("渠道酬金对账", "新增对账审批流程", "只读需求分析");

        A2aProtocol.RequirementAnalysis analysis =
                A2aProtocol.analysisFromMetadata(task.metadata());
        assertThat(analysis).isNotNull();
        assertThat(analysis.status()).isEqualTo("COMPLETED");
        assertThat(analysis.summary()).isEqualTo("渠道酬金对账需求建议补充对账周期");
        // 真解析：小标题下的两条风险与两条建议都要带出来，不再恒为空
        assertThat(analysis.risks()).containsExactly("口径不齐", "对账周期未定义");
        assertThat(analysis.suggestions()).containsExactly("明确字段口径", "补充灰度方案");
        assertThat(analysis.taskId()).isEqualTo("a2a-analyze-wf-1");

        JsonRpcResponse repeated = delegating.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE, params),
                "user-1", "trace-2", "a2a-analyze-wf-1", "rdmp_requirement_create").getBody();
        assertThat(repeated.error()).isNull();
        assertThat(((A2aTask) repeated.result()).status().state()).isEqualTo(A2aProtocol.TASK_STATE_COMPLETED);
        assertThat(received).hasSize(1);
    }

    @Test
    @DisplayName("委托携带需求编号并要求按编号精确查证，Markdown 输出解析为结构化产物")
    void delegationCarriesReqCodeAndParsesMarkdown() throws Exception {
        AtomicReference<String> receivedInput = new AtomicReference<>("");
        A2aRuntimeEndpoint delegating = endpointWith(new AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                receivedInput.set(request.input());
                return new AgentReply("t-1",
                        "## 摘要\n置信度低；未查到需求 REQ-20261229-0002\n"
                                + "## 风险点\n- 状态与版本无法校验\n"
                                + "## 建议\n- 按需求编号精确查询", List.of(),
                        Confidence.LOW, List.of(),
                        Usage.unavailable(), false, null,
                        TurnStatus.COMPLETED, List.of(), null);
            }
        });
        Map<String, Object> params = delegationParams("a2a-analyze-wf-code");
        params.put(A2aProtocol.PARAM_REQUIREMENT_CODE, "REQ-20261229-0002");
        params.put(A2aProtocol.PARAM_REQUIREMENT_TITLE, "既有需求评审 REQ-20261229-0002");
        params.put(A2aProtocol.PARAM_REQUIREMENT_DESCRIPTION, "既有需求评审：目标 REQ-20261229-0002，当前状态 REVIEWING，版本 2。");

        delegating.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE, params),
                "user-1", "trace-code", "a2a-analyze-wf-code", null).getBody();
        A2aTask task = awaitTerminal(delegating, "a2a-analyze-wf-code", "user-1", "trace-code");

        assertThat(receivedInput.get()).contains("需求编号：REQ-20261229-0002")
                .contains("精确查询").contains("## 摘要");
        A2aProtocol.RequirementAnalysis analysis = A2aProtocol.analysisFromMetadata(task.metadata());
        assertThat(analysis.summary()).contains("置信度低");
        assertThat(analysis.risks()).containsExactly("状态与版本无法校验");
        assertThat(analysis.suggestions()).containsExactly("按需求编号精确查询");
    }

    @Test
    @DisplayName("委托产物不暴露异常类名、内部地址与系统提示词")
    void delegationSummaryExcludesInternalDetails() throws Exception {
        A2aRuntimeEndpoint delegating = endpointWith(new AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                return new AgentReply("t-1",
                        "java.lang.IllegalStateException: connection failed at http://10.0.0.1:8082 "
                                + "system prompt: you are a helper; 建议补充对账周期", List.of(),
                        Confidence.HIGH, List.of(),
                        Usage.unavailable(), false, null,
                        TurnStatus.COMPLETED, List.of(), null);
            }
        });

        delegating.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE,
                        delegationParams("a2a-analyze-wf-2")),
                "user-1", "trace-1", "a2a-analyze-wf-2", null);
        A2aTask task = awaitTerminal(delegating, "a2a-analyze-wf-2", "user-1", "trace-1");
        A2aProtocol.RequirementAnalysis analysis = A2aProtocol.analysisFromMetadata(task.metadata());

        assertThat(analysis).isNotNull();
        assertThat(analysis.summary()).contains("建议补充对账周期")
                .doesNotContain("IllegalStateException", "http://10.0.0.1", "system prompt");
    }

    @Test
    @DisplayName("写工具被守门拒绝时单独返回 auth-required 与需授权结论，不产生业务写入")
    void delegationWriteDeniedReturnsAuthRequired() throws Exception {
        A2aRuntimeEndpoint delegating = endpointWith(new AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                return AgentReply.degraded("t-1", "这项操作会修改数据，需要先授权。本次未执行任何写入。",
                        "ToolNotAllowed: rdmp_requirement_create");
            }
        });
        Map<String, Object> params = new LinkedHashMap<>();
        params.put(A2aProtocol.PARAM_ANALYSIS_MODE, A2aProtocol.SKILL_REQUIREMENT_ANALYSIS);
        params.put(A2aProtocol.PARAM_REQUIREMENT_TITLE, "渠道酬金对账");
        params.put("taskId", "a2a-analyze-wf-auth");
        params.put("message", Map.of("role", "user", "parts", List.of(Map.of("kind", "text", "text", "需求分析"))));

        delegating.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE, params),
                "user-1", "trace-auth", "a2a-analyze-wf-auth", null);
        A2aTask task = awaitTerminal(delegating, "a2a-analyze-wf-auth", "user-1", "trace-auth");

        assertThat(task.status().state()).isEqualTo(A2aProtocol.TASK_STATE_AUTH_REQUIRED);
        A2aProtocol.RequirementAnalysis analysis = A2aProtocol.analysisFromMetadata(task.metadata());
        assertThat(analysis).isNotNull();
        assertThat(analysis.status()).isEqualTo(A2aProtocol.ANALYSIS_AUTHORIZATION_REQUIRED);
        assertThat(analysis.summary()).contains("授权");
    }

    @Test
    @DisplayName("同一委托任务并发 SendMessage 只发起一次分析并返回进行中状态")
    void concurrentDelegationIsDeduplicated() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger invocations = new AtomicInteger();
        A2aRuntimeEndpoint delegating = endpointWith(new AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                invocations.incrementAndGet();
                started.countDown();
                try {
                    release.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return new AgentReply("t-1", "摘要：并发分析完成\n风险点：无\n建议：无", List.of(),
                        Confidence.HIGH, List.of(), Usage.unavailable(), false, null,
                        TurnStatus.COMPLETED, List.of(), null);
            }
        });
        Map<String, Object> params = delegationParams("a2a-analyze-wf-concurrent");

        A2aTask first = (A2aTask) delegating.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE, params),
                "user-1", "trace-1", "a2a-analyze-wf-concurrent", null).getBody().result();
        assertThat(first.status().state()).isEqualTo(A2aProtocol.TASK_STATE_WORKING);
        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();

        A2aTask second = (A2aTask) delegating.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE, params),
                "user-1", "trace-2", "a2a-analyze-wf-concurrent", null).getBody().result();
        assertThat(second.status().state()).isEqualTo(A2aProtocol.TASK_STATE_WORKING);
        assertThat(invocations.get()).isEqualTo(1);

        release.countDown();
        A2aTask done = awaitTerminal(delegating, "a2a-analyze-wf-concurrent", "user-1", "trace-1");
        assertThat(done.status().state()).isEqualTo(A2aProtocol.TASK_STATE_COMPLETED);
        assertThat(invocations.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("委托后台任务重建 TraceContext：用户、追踪与任务标识与请求一致")
    void delegationBackgroundCarriesTraceContext() throws Exception {
        AtomicReference<String> trace = new AtomicReference<>();
        AtomicReference<String> task = new AtomicReference<>();
        AtomicReference<String> user = new AtomicReference<>();
        A2aRuntimeEndpoint delegating = endpointWith(new AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                trace.set(TraceContext.traceId().orElse(""));
                task.set(TraceContext.taskId().orElse(""));
                user.set(TraceContext.userId().orElse(""));
                return new AgentReply("t-1", "摘要：完成\n风险点：无\n建议：无", List.of(),
                        Confidence.HIGH, List.of(), Usage.unavailable(), false, null,
                        TurnStatus.COMPLETED, List.of(), null);
            }
        });

        delegating.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE,
                        delegationParams("a2a-analyze-wf-trace")),
                "user-bg", "trace-bg", "a2a-analyze-wf-trace", null);
        A2aTask done = awaitTerminal(delegating, "a2a-analyze-wf-trace", "user-bg", "trace-bg");

        assertThat(done.status().state()).isEqualTo(A2aProtocol.TASK_STATE_COMPLETED);
        assertThat(trace.get()).isEqualTo("trace-bg");
        assertThat(task.get()).isEqualTo("a2a-analyze-wf-trace");
        assertThat(user.get()).isEqualTo("user-bg");
    }

    @Test
    @DisplayName("委托后台执行异常时任务落为 failed 终态，不永久停在 working")
    void delegationFailureWritesFailedTerminalState() throws Exception {
        A2aRuntimeEndpoint delegating = endpointWith(new AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                throw new IllegalStateException("boom");
            }
        });

        delegating.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE,
                        delegationParams("a2a-analyze-wf-failed")),
                "user-1", "trace-failed", "a2a-analyze-wf-failed", null);
        A2aTask failed = awaitTerminal(delegating, "a2a-analyze-wf-failed", "user-1", "trace-failed");

        assertThat(failed.status().state()).isEqualTo(A2aProtocol.TASK_STATE_FAILED);
        assertThat(failed.status().message().text()).contains("暂不可用");
        A2aProtocol.RequirementAnalysis analysis = A2aProtocol.analysisFromMetadata(failed.metadata());
        assertThat(analysis).isNotNull();
        assertThat(analysis.status()).isEqualTo(A2aProtocol.ANALYSIS_DEGRADED);
    }

    @Test
    @DisplayName("缺少身份头时拒绝调用")
    void missingIdentityIsRejected() {
        ResponseEntity<JsonRpcResponse> response = endpoint.jsonRpc(
                request(A2aProtocol.METHOD_SEND_MESSAGE, Map.of()), null, "trace-z", null, null);

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().error().code()).isEqualTo(A2aProtocol.ErrorCode.UNAUTHORIZED);
        assertThat(tasks.size()).isZero();
    }

    @Test
    @DisplayName("可选方法 interject 把补充并入活动委托任务，任务结束后返回无活动轮结果")
    @SuppressWarnings("unchecked")
    void interjectControlsActiveTask() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        AtomicReference<String> merged = new AtomicReference<>("");
        A2aRuntimeEndpoint target = endpointWith(new AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                return new AgentReply("t-1", "同步调用", List.of(), Confidence.HIGH, List.of(),
                        Usage.unavailable(), false, null, TurnStatus.COMPLETED, List.of(), null);
            }

            @Override
            public AgentReply invokeStream(AgentRequest request, ToolContext context,
                                           java.util.function.Consumer<com.nxch.agent.core.runtime.ThinkingEvent> progress,
                                           com.nxch.agent.core.runtime.AnswerStream answer,
                                           com.nxch.agent.core.runtime.TurnControl control,
                                           java.util.function.Consumer<com.nxch.agent.core.runtime.InterjectionUpdate> sink) {
                started.countDown();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (!control.isCancelled() && !control.hasPending() && System.nanoTime() < deadline) {
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                if (control.isCancelled()) {
                    return new AgentReply("t-1", "", List.of(), Confidence.LOW, List.of(),
                            Usage.unavailable(), false, null, TurnStatus.CANCELLED, List.of(), null);
                }
                List<com.nxch.agent.core.runtime.InterjectionUpdate> drained = control.drainPending();
                control.markApplied(drained, "MODEL_CALL_BOUNDARY");
                merged.set(drained.stream()
                        .map(com.nxch.agent.core.runtime.InterjectionUpdate::input)
                        .collect(java.util.stream.Collectors.joining(",")));
                return new AgentReply("t-1", "已并入补充", List.of(), Confidence.HIGH, List.of(),
                        Usage.unavailable(), false, null, TurnStatus.COMPLETED, List.of(), null);
            }
        });
        Map<String, Object> params = delegationParams("a2a-ctl-1");
        params.put("sessionId", "a2a-ctl-1");
        target.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE, params),
                "user-1", "trace-1", "a2a-ctl-1", null);
        assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();

        Map<String, Object> interjectParams = new LinkedHashMap<>();
        interjectParams.put("taskId", "a2a-ctl-1");
        interjectParams.put("sessionId", "a2a-ctl-1");
        interjectParams.put("input", "只看评审中的需求");
        JsonRpcResponse interjected = target.jsonRpc(
                request(A2aProtocol.METHOD_INTERJECT, interjectParams),
                "user-1", "trace-2", "a2a-ctl-1", null).getBody();
        assertThat(interjected).isNotNull();
        assertThat(interjected.error()).isNull();
        Map<String, Object> data = (Map<String, Object>) interjected.result();
        assertThat(data.get("accepted")).isEqualTo(true);
        assertThat(data.get("status")).isEqualTo("QUEUED");

        A2aTask task = awaitTerminal(target, "a2a-ctl-1", "user-1", "trace-1");
        assertThat(task.status().state()).isEqualTo(A2aProtocol.TASK_STATE_COMPLETED);
        assertThat(merged.get()).isEqualTo("只看评审中的需求");

        Map<String, Object> cancelParams = new LinkedHashMap<>();
        cancelParams.put("taskId", "a2a-ctl-1");
        cancelParams.put("sessionId", "a2a-ctl-1");
        JsonRpcResponse afterDone = target.jsonRpc(
                request(A2aProtocol.METHOD_CANCEL, cancelParams),
                "user-1", "trace-3", "a2a-ctl-1", null).getBody();
        Map<String, Object> cancelData = (Map<String, Object>) afterDone.result();
        assertThat(cancelData.get("cancelled")).isEqualTo(false);
        assertThat(cancelData.get("reason")).isEqualTo("NO_ACTIVE_TURN");
    }

    @Test
    @DisplayName("可选方法 cancel 停止活动任务：跨用户隔离，任务终态为 canceled 且输出已停止")
    @SuppressWarnings("unchecked")
    void cancelStopsActiveTaskWithUserIsolation() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        A2aRuntimeEndpoint target = endpointWith(new AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                return new AgentReply("t-1", "同步调用", List.of(), Confidence.HIGH, List.of(),
                        Usage.unavailable(), false, null, TurnStatus.COMPLETED, List.of(), null);
            }

            @Override
            public AgentReply invokeStream(AgentRequest request, ToolContext context,
                                           java.util.function.Consumer<com.nxch.agent.core.runtime.ThinkingEvent> progress,
                                           com.nxch.agent.core.runtime.AnswerStream answer,
                                           com.nxch.agent.core.runtime.TurnControl control,
                                           java.util.function.Consumer<com.nxch.agent.core.runtime.InterjectionUpdate> sink) {
                started.countDown();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (!control.isCancelled() && System.nanoTime() < deadline) {
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return new AgentReply("t-1", "", List.of(), Confidence.LOW, List.of(),
                        Usage.unavailable(), false, null,
                        control.isCancelled() ? TurnStatus.CANCELLED : TurnStatus.COMPLETED, List.of(), null);
            }
        });
        Map<String, Object> params = delegationParams("a2a-ctl-2");
        params.put("sessionId", "a2a-ctl-2");
        target.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE, params),
                "user-1", "trace-1", "a2a-ctl-2", null);
        assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();

        Map<String, Object> cancelParams = new LinkedHashMap<>();
        cancelParams.put("taskId", "a2a-ctl-2");
        cancelParams.put("sessionId", "a2a-ctl-2");
        JsonRpcResponse crossUser = target.jsonRpc(
                request(A2aProtocol.METHOD_CANCEL, cancelParams),
                "user-2", "trace-2", "a2a-ctl-2", null).getBody();
        Map<String, Object> crossData = (Map<String, Object>) crossUser.result();
        assertThat(crossData.get("cancelled")).isEqualTo(false);
        assertThat(crossData.get("reason")).isEqualTo("NO_ACTIVE_TURN");

        JsonRpcResponse cancelled = target.jsonRpc(
                request(A2aProtocol.METHOD_CANCEL, cancelParams),
                "user-1", "trace-3", "a2a-ctl-2", null).getBody();
        Map<String, Object> cancelData = (Map<String, Object>) cancelled.result();
        assertThat(cancelData.get("cancelled")).isEqualTo(true);
        assertThat(cancelData.get("reason")).isEqualTo("USER_STOPPED");

        A2aTask task = awaitTerminal(target, "a2a-ctl-2", "user-1", "trace-1");
        assertThat(task.status().state()).isEqualTo(A2aProtocol.TASK_STATE_CANCELLED);
        assertThat(task.status().message().text()).isEqualTo("已停止");
    }
}
