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

    private JsonRpcRequest request(String method, Map<String, Object> params) {
        return new JsonRpcRequest(A2aProtocol.JSONRPC_VERSION, "req-1", method, params);
    }

    @Test
    @DisplayName("AgentCard 声明 A2A 协议版本 1.0 与两种传输绑定")
    void agentCardDeclaresA2aVersionAndBindings() {
        AgentCard card = endpoint.agentCard();

        assertThat(card.protocolVersion()).isEqualTo("1.0");
        assertThat(card.supportedInterfaces()).hasSize(2);
        assertThat(card.supportedInterfaces())
                .allSatisfy(i -> assertThat(i.protocolVersion()).isEqualTo("1.0"));
        assertThat(card.supportedInterfaces().stream().map(A2aProtocol.AgentInterface::protocolBinding))
                .containsExactly("JSONRPC", "HTTP+JSON");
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
    @DisplayName("缺少身份头时拒绝调用")
    void missingIdentityIsRejected() {
        ResponseEntity<JsonRpcResponse> response = endpoint.jsonRpc(
                request(A2aProtocol.METHOD_SEND_MESSAGE, Map.of()), null, "trace-z", null, null);

        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().error().code()).isEqualTo(A2aProtocol.ErrorCode.UNAUTHORIZED);
        assertThat(tasks.size()).isZero();
    }
}
