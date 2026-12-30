package com.nxch.agent.app.monolith;

import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.a2a.A2aClient;
import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.AgentCard;
import com.nxch.agent.core.a2a.A2aProtocol.AgentInterface;
import com.nxch.agent.core.a2a.A2aProtocol.AgentSkill;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcRequest;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.graph.a2a.A2aRequirementAnalysisDelegator;
import com.nxch.agent.graph.config.GraphA2aProperties;
import com.nxch.agent.graph.workflow.RequirementAnalysisDelegator.AnalysisCommand;
import com.nxch.agent.runtime.a2a.A2aRuntimeEndpoint;
import com.nxch.agent.runtime.a2a.A2aTaskStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单体进程内 A2A 客户端：复用运行时 A2A 端点逻辑，不经过 8082 端口。
 */
class InProcessRuntimeA2aClientTest {

    @AfterEach
    void clearContext() {
        TraceContext.clear();
    }

    private static AgentCard card() {
        return new AgentCard("echannel-agent-runtime", "问答运行时",
                "http://localhost:8080/api/runtime/a2a", "1.0.0", A2aProtocol.PROTOCOL_VERSION,
                "JSONRPC",
                List.of(new AgentInterface("JSONRPC", A2aProtocol.PROTOCOL_VERSION,
                        "http://localhost:8080/api/runtime/a2a")),
                Map.of(), List.of(new AgentSkill("requirement_analysis", "需求分析", "", List.of())),
                List.of("text/plain"), List.of("text/plain"));
    }

    @Test
    @DisplayName("discover/sendMessage/getTask 经端点进程内调用并透传身份与链路上下文")
    void callsRuntimeEndpointInProcess() {
        A2aRuntimeEndpoint endpoint = mock(A2aRuntimeEndpoint.class);
        AgentCard card = card();
        JsonRpcResponse response = new JsonRpcResponse(A2aProtocol.JSONRPC_VERSION, "id-1",
                Map.of("state", "completed"), null);
        AtomicReference<String> userInCall = new AtomicReference<>();
        AtomicReference<String> traceInCall = new AtomicReference<>();
        ArgumentCaptor<JsonRpcRequest> requestCaptor = ArgumentCaptor.forClass(JsonRpcRequest.class);
        when(endpoint.jsonRpc(requestCaptor.capture(), eq("user-1"), eq("trace-1"), eq("task-1"), eq("")))
                .thenAnswer(inv -> {
                    userInCall.set(TraceContext.userIdOr(null));
                    traceInCall.set(TraceContext.traceIdOr(null));
                    return ResponseEntity.ok(response);
                });
        when(endpoint.agentCard()).thenReturn(card);

        InProcessRuntimeA2aClient client = new InProcessRuntimeA2aClient(endpoint);
        A2aClient.A2aCallContext context = new A2aClient.A2aCallContext(
                "user-1", "trace-1", "task-1", "sess-1", "");

        assertThat(client.discover()).isSameAs(card);
        assertThat(client.sendMessage("请分析需求", Map.of("taskId", "task-1", "sessionId", "sess-1"), context))
                .isEqualTo(response);

        JsonRpcRequest sent = requestCaptor.getValue();
        assertThat(sent.method()).isEqualTo(A2aProtocol.METHOD_SEND_MESSAGE);
        assertThat(sent.params()).containsEntry("taskId", "task-1").containsEntry("sessionId", "sess-1");
        Object message = sent.params().get("message");
        assertThat(message).isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> messageMap = (Map<String, Object>) message;
        assertThat(messageMap.get("role")).isEqualTo("user");
        assertThat(String.valueOf(messageMap.get("parts"))).contains("请分析需求");
        assertThat(userInCall.get()).isEqualTo("user-1");
        assertThat(traceInCall.get()).isEqualTo("trace-1");
        assertThat(TraceContext.userId().isPresent()).isFalse();

        assertThat(client.getTask("task-1", context)).isEqualTo(response);
        verify(endpoint, times(2))
                .jsonRpc(any(), eq("user-1"), eq("trace-1"), eq("task-1"), eq(""));
    }

    @Test
    @DisplayName("无 8082 端口时完成需求分析委托，重复委托复用同一任务不重复执行")
    void delegationCompletesWithoutHttpAndReusesTask() {
        AtomicInteger invocations = new AtomicInteger();
        AgentRuntime runtime = (AgentRequest request, ToolContext context) -> {
            invocations.incrementAndGet();
            return new AgentReply("t-1",
                    "## 摘要\n分析结论，置信度高\n## 风险点\n- 风险一\n## 建议\n- 建议一",
                    List.of(), Confidence.HIGH, List.of(), Usage.unavailable(), false, null,
                    TurnStatus.COMPLETED, List.of(), null);
        };
        A2aTaskStore tasks = new A2aTaskStore();
        A2aRuntimeEndpoint endpoint = new A2aRuntimeEndpoint(runtime, tasks,
                "http://localhost:8082", "http://localhost:8080");
        InProcessRuntimeA2aClient client = new InProcessRuntimeA2aClient(endpoint);
        GraphA2aProperties properties = new GraphA2aProperties("http://localhost:8085",
                "http://localhost:8082", 2000L, 30000L, 5000L, true);
        A2aRequirementAnalysisDelegator delegator = new A2aRequirementAnalysisDelegator(client, properties);

        var first = delegator.analyze(new AnalysisCommand("wf-1", "标题", "描述", "P1", "trace-1", "u1"));
        assertThat(first.summary()).contains("分析结论");
        assertThat(first.risks()).containsExactly("风险一");
        assertThat(first.suggestions()).containsExactly("建议一");

        var second = delegator.analyze(new AnalysisCommand("wf-1", "标题", "描述", "P1", "trace-1", "u1"));
        assertThat(second.summary()).isEqualTo(first.summary());
        assertThat(invocations.get()).isEqualTo(1);
    }
}
