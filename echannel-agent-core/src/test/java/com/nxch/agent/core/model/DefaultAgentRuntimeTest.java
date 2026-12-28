package com.nxch.agent.core.model;

import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

class DefaultAgentRuntimeTest {

    private static ToolContext ctx() {
        return new ToolContext("alice", "nxch", List.of("operator"), "local", "s1", "t1", "tr1");
    }

    private static AgentRequest request(String input) {
        return new AgentRequest("s1", input, List.of(), Map.of(), 8);
    }

    @Test
    void systemPromptCarriesPlatformPositioningInsteadOfTroubleshootingTemplate() {
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(gateway.chat(any(), any()))
                .thenReturn(ModelResponse.ok("我是电子渠道 Agent 能力底座演示助手。", 10, 8, "test"));
        DefaultAgentRuntime runtime = new DefaultAgentRuntime(gateway, new ToolRegistry(List.of()));

        AgentReply reply = runtime.invoke(request("你能做什么？"), ctx());

        assertThat(reply.text()).contains("能力底座");
        ArgumentCaptor<List<ModelMessage>> captor = ArgumentCaptor.forClass(List.class);
        Mockito.verify(gateway).chat(captor.capture(), any());
        String system = captor.getValue().get(0).content();
        assertThat(system).contains("能力底座", "先给结论");
        assertThat(system).doesNotContain("排障", "四部分", "根因");
    }

    @Test
    void degradationTextIsUserFacingWithoutInternalChannelWording() {
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(gateway.chat(any(), any())).thenThrow(new IllegalStateException("connection refused"));
        DefaultAgentRuntime runtime = new DefaultAgentRuntime(gateway, new ToolRegistry(List.of()));

        AgentReply reply = runtime.invoke(request("查询需求"), ctx());

        assertThat(reply.degraded()).isTrue();
        assertThat(reply.text()).contains("稍后重试");
        assertThat(reply.text()).doesNotContain("守门层", "本地模型通道", "ModelGateway");
    }
}
