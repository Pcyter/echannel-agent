package com.nxch.agent.app.a2a;

import com.nxch.agent.core.a2a.A2aClient;
import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.core.a2a.A2aTransportException;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.TurnControl;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

/**
 * app 侧 A2A 运行时适配：保留 ChatController 契约，桥接到独立问答服务。
 */
class A2aAgentRuntimeTest {

    private final ToolContext context = new ToolContext(
            "user-1", "nxch", List.of(), "local", "session-1", "task-1", "trace-1");

    @Test
    @DisplayName("A2A 成功响应映射为 AgentReply 并透传身份与授权上下文")
    void mapsA2aTaskToAgentReply() {
        A2aClient client = Mockito.mock(A2aClient.class);
        A2aTask task = A2aTask.of("task-1", "session-1", "completed", "已收到：你好", Map.of());
        Mockito.when(client.sendMessage(eq("你好"), any(), any()))
                .thenReturn(JsonRpcResponse.ok("req-1", task));

        A2aAgentRuntime runtime = new A2aAgentRuntime(client);
        AgentReply reply = runtime.invoke(AgentRequest.of("session-1", "你好"), context);

        assertThat(reply.text()).isEqualTo("已收到：你好");
        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(reply.taskId()).isEqualTo("task-1");
    }

    @Test
    @DisplayName("A2A 对端不可达时诚实降级，不抛异常类名")
    void transportFailureDegradesHonestly() {
        A2aClient client = Mockito.mock(A2aClient.class);
        Mockito.when(client.sendMessage(eq("你好"), any(), any()))
                .thenThrow(new A2aTransportException("connection refused"));

        A2aAgentRuntime runtime = new A2aAgentRuntime(client);
        AgentReply reply = runtime.invoke(AgentRequest.of("session-1", "你好"), context);

        assertThat(reply.degraded()).isTrue();
        assertThat(reply.text()).contains("暂不可用").contains("请稍后重试");
        assertThat(reply.text()).doesNotContain("Exception").doesNotContain("connection refused");
    }

    @Test
    @DisplayName("A2A 错误响应映射为降级回复")
    void errorResponseDegradesHonestly() {
        A2aClient client = Mockito.mock(A2aClient.class);
        Mockito.when(client.sendMessage(eq("你好"), any(), any()))
                .thenReturn(JsonRpcResponse.fail("req-1", A2aProtocol.ErrorCode.UNAUTHORIZED,
                        "缺少调用方身份", "trace-1"));

        A2aAgentRuntime runtime = new A2aAgentRuntime(client);
        AgentReply reply = runtime.invoke(AgentRequest.of("session-1", "你好"), context);

        assertThat(reply.degraded()).isTrue();
        assertThat(reply.text()).contains("暂不可用");
        assertThat(reply.degradeReason()).isEqualTo("缺少调用方身份");
    }

    @Test
    @DisplayName("a2a 模式转发插话与停止；对端不支持控制方法时给出中文降级")
    void forwardsInterjectionAndCancelAndDegradesWhenUnsupported() {
        A2aClient client = Mockito.mock(A2aClient.class);
        A2aTask task = A2aTask.of("task-1", "session-1", "completed", "已收到：你好", Map.of());
        Mockito.when(client.sendMessage(eq("你好"), any(), any()))
                .thenReturn(JsonRpcResponse.ok("req-1", task));
        Mockito.when(client.interject(eq("session-1"), eq("task-1"), eq("只看评审中的需求"), any()))
                .thenReturn(JsonRpcResponse.ok("req-2", Map.of("accepted", true, "seq", 1, "status", "QUEUED")));
        Mockito.when(client.interject(eq("session-1"), eq("task-1"), eq("不支持的补充"), any()))
                .thenReturn(JsonRpcResponse.fail("req-3", A2aProtocol.ErrorCode.METHOD_NOT_FOUND,
                        "不支持的 A2A 方法：interject", "trace-1"));
        Mockito.when(client.cancel(eq("session-1"), eq("task-1"), any(), any()))
                .thenReturn(JsonRpcResponse.ok("req-4", Map.of("cancelled", true)));

        A2aAgentRuntime runtime = new A2aAgentRuntime(client);
        TurnControl control = new TurnControl(true, 8);
        java.util.List<com.nxch.agent.core.runtime.InterjectionUpdate> updates = new java.util.ArrayList<>();
        runtime.invokeStream(AgentRequest.of("session-1", "你好"), context, null,
                control, updates::add);

        assertThat(control.offer("只看评审中的需求").state())
                .isEqualTo(com.nxch.agent.core.runtime.InterjectionState.QUEUED);
        com.nxch.agent.core.runtime.InterjectionUpdate rejected = control.offer("不支持的补充");
        assertThat(rejected.state()).isEqualTo(com.nxch.agent.core.runtime.InterjectionState.REJECTED);
        assertThat(rejected.reason()).contains("当前运行模式暂不支持补充");
        assertThat(control.cancel()).isTrue();
        Mockito.verify(client).interject(eq("session-1"), eq("task-1"), eq("只看评审中的需求"), any());
        Mockito.verify(client).cancel(eq("session-1"), eq("task-1"), any(), any());
    }
}
