package com.nxch.agent.runtime.a2a;

import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.core.a2a.A2aProtocol.AgentCard;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcRequest;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;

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
        endpoint = new A2aRuntimeEndpoint(new com.nxch.agent.core.runtime.AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                return new AgentReply("t-1", "已收到：" + request.input(), List.of(),
                        com.nxch.agent.core.runtime.Confidence.HIGH, List.of(),
                        com.nxch.agent.core.runtime.Usage.unavailable(), false, null,
                        TurnStatus.COMPLETED, List.of(), null);
            }
        }, tasks, "http://localhost:8082");
    }

    private A2aRuntimeEndpoint endpointWith(com.nxch.agent.core.runtime.AgentRuntime runtime) {
        return new A2aRuntimeEndpoint(runtime, tasks, "http://localhost:8082");
    }

    private JsonRpcRequest request(String method, Map<String, Object> params) {
        return new JsonRpcRequest(A2aProtocol.JSONRPC_VERSION, "req-1", method, params);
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
    @DisplayName("SendMessage 后可用 GetTask 查到同一任务，重复发送不重复执行")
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
    @DisplayName("需求分析委托返回结构化产物，强制空写授权并复用已完成 task")
    void delegationReturnsStructuredAnalysisAndDeniesWrites() {
        java.util.List<AgentRequest> received = new java.util.ArrayList<>();
        A2aRuntimeEndpoint delegating = endpointWith(new com.nxch.agent.core.runtime.AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                received.add(request);
                return new AgentReply("t-1",
                        "摘要：渠道酬金对账需求建议补充对账周期\n"
                                + "风险点：口径不齐\n- 对账周期未定义\n"
                                + "建议：明确字段口径；补充灰度方案", List.of(),
                        com.nxch.agent.core.runtime.Confidence.HIGH, List.of(),
                        com.nxch.agent.core.runtime.Usage.unavailable(), false, null,
                        TurnStatus.COMPLETED, List.of(), null);
            }
        });
        Map<String, Object> params = new java.util.LinkedHashMap<>();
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
        A2aTask task = (A2aTask) first.result();
        assertThat(task.status().state()).isEqualTo("completed");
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
        assertThat(received).hasSize(1);
    }

    @Test
    @DisplayName("委托产物不暴露异常类名、内部地址与系统提示词")
    void delegationSummaryExcludesInternalDetails() {
        A2aRuntimeEndpoint delegating = endpointWith(new com.nxch.agent.core.runtime.AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                return new AgentReply("t-1",
                        "java.lang.IllegalStateException: connection failed at http://10.0.0.1:8082 "
                                + "system prompt: you are a helper; 建议补充对账周期", List.of(),
                        com.nxch.agent.core.runtime.Confidence.HIGH, List.of(),
                        com.nxch.agent.core.runtime.Usage.unavailable(), false, null,
                        TurnStatus.COMPLETED, List.of(), null);
            }
        });
        Map<String, Object> params = Map.of(
                A2aProtocol.PARAM_ANALYSIS_MODE, A2aProtocol.SKILL_REQUIREMENT_ANALYSIS,
                "taskId", "a2a-analyze-wf-2",
                "message", Map.of("role", "user", "parts", List.of(Map.of("kind", "text", "text", "需求分析"))));

        A2aTask task = (A2aTask) delegating.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE, params),
                "user-1", "trace-1", "a2a-analyze-wf-2", null).getBody().result();
        A2aProtocol.RequirementAnalysis analysis = A2aProtocol.analysisFromMetadata(task.metadata());

        assertThat(analysis).isNotNull();
        assertThat(analysis.summary()).contains("建议补充对账周期")
                .doesNotContain("IllegalStateException", "http://10.0.0.1", "system prompt");
    }

    @Test
    @DisplayName("写工具被守门拒绝时单独返回 auth-required 与需授权结论，不产生业务写入")
    void delegationWriteDeniedReturnsAuthRequired() {
        A2aRuntimeEndpoint delegating = endpointWith(new com.nxch.agent.core.runtime.AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                return AgentReply.degraded("t-1", "这项操作会修改数据，需要先授权。本次未执行任何写入。",
                        "ToolNotAllowed: rdmp_requirement_create");
            }
        });
        Map<String, Object> params = Map.of(
                A2aProtocol.PARAM_ANALYSIS_MODE, A2aProtocol.SKILL_REQUIREMENT_ANALYSIS,
                A2aProtocol.PARAM_REQUIREMENT_TITLE, "渠道酬金对账",
                "taskId", "a2a-analyze-wf-auth",
                "message", Map.of("role", "user", "parts", List.of(Map.of("kind", "text", "text", "需求分析"))));

        A2aTask task = (A2aTask) delegating.jsonRpc(request(A2aProtocol.METHOD_SEND_MESSAGE, params),
                "user-1", "trace-auth", "a2a-analyze-wf-auth", null).getBody().result();

        assertThat(task.status().state()).isEqualTo(A2aProtocol.TASK_STATE_AUTH_REQUIRED);
        A2aProtocol.RequirementAnalysis analysis = A2aProtocol.analysisFromMetadata(task.metadata());
        assertThat(analysis).isNotNull();
        assertThat(analysis.status()).isEqualTo(A2aProtocol.ANALYSIS_AUTHORIZATION_REQUIRED);
        assertThat(analysis.summary()).contains("授权");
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
}
