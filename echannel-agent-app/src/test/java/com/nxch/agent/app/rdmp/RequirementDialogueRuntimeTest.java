package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.rdmp.RdmpDtos.ApiResponse;
import com.nxch.agent.app.rdmp.RdmpDtos.PageResult;
import com.nxch.agent.app.rdmp.RdmpDtos.RequirementDetail;
import com.nxch.agent.app.rdmp.RdmpDtos.RequirementView;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.model.DefaultAgentRuntime;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;

class RequirementDialogueRuntimeTest {

    private static ToolContext ctx(String user) {
        return new ToolContext(user, "nxch", List.of("operator"), "local", "s1", "t1", "tr1");
    }

    private static RequirementView view(long id, String reqCode, String status, int version) {
        return new RequirementView(id, reqCode, 1L, "t", null, "FEATURE", "P2", status,
                "alice", "alice", "alice", LocalDate.now(), null, version, "alice", "alice", "-", "-");
    }

    private static RequirementDialogueRuntime runtime(RdmpClient client, DefaultAgentRuntime delegate,
                                                       ToolRegistry registry) {
        RequirementQueryTool q = new RequirementQueryTool(client);
        RequirementCreateTool c = new RequirementCreateTool(client);
        RequirementApproveTool a = new RequirementApproveTool(client);
        return new RequirementDialogueRuntime(new RequirementIntentRouter(), registry, q, c, a, client, delegate);
    }

    private static ToolRegistry registry() {
        RdmpClient dummy = Mockito.mock(RdmpClient.class);
        return new ToolRegistry(List.of(
                new RequirementQueryTool(dummy), new RequirementCreateTool(dummy), new RequirementApproveTool(dummy)));
    }

    @Test
    void queryIsAllowedWithoutExplicitAuthAndReportsTotal() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(any(), isNull(), isNull(), isNull(), isNull(), anyInt(), anyInt()))
                .thenReturn(new PageResult<>(18, 1, 20, List.of(
                        view(1, "REQ-1", "DRAFT", 1), view(2, "REQ-2", "REVIEWING", 1))));
        DefaultAgentRuntime delegate = Mockito.mock(DefaultAgentRuntime.class);
        AgentReply reply = runtime(client, delegate, registry()).invoke(
                new AgentRequest("s", "查询需求", List.of(), java.util.Map.of(), 8), ctx("alice"));

        assertThat(reply.degraded()).isFalse();
        assertThat(reply.text()).contains("共 18 条", "DRAFT", "REVIEWING");
        assertThat(reply.evidence()).hasSize(1);
        assertThat(reply.evidence().get(0).source()).isEqualTo("rdmp_requirement_query");
        Mockito.verify(client).page(any(), isNull(), isNull(), isNull(), isNull(), eq(1), eq(20));
        Mockito.verifyNoInteractions(delegate);
    }

    @Test
    void writeToolRejectedWhenNotAuthorized() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        AgentReply reply = runtime(client, Mockito.mock(DefaultAgentRuntime.class), registry()).invoke(
                new AgentRequest("s", "新增需求 项目=1 标题:x", List.of(), java.util.Map.of(), 8), ctx("alice"));

        assertThat(reply.degraded()).isTrue();
        assertThat(reply.degradeReason()).contains("授权");
        Mockito.verifyNoInteractions(client);
    }

    @Test
    void createCallsUpstreamWithAuthorizedTool() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.create(any(), eq("alice"))).thenReturn(view(9, "REQ-C-0001", "DRAFT", 1));
        AgentReply reply = runtime(client, Mockito.mock(DefaultAgentRuntime.class), registry()).invoke(
                new AgentRequest("s", "新增需求 项目=1 标题:登录失败重试 优先级=P1",
                        List.of("rdmp_requirement_create"), java.util.Map.of(), 8), ctx("alice"));

        assertThat(reply.degraded()).isFalse();
        assertThat(reply.text()).contains("REQ-C-0001", "DRAFT");
        Mockito.verify(client).create(any(), eq("alice"));
    }

    @Test
    void approveFetchesVersionThenTransitions() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.detail(3L)).thenReturn(new RequirementDetail(
                view(3, "REQ-3", "REVIEWING", 4), null, null, null));
        Mockito.when(client.transition(eq(3L), any(), eq("alice")))
                .thenReturn(view(3, "REQ-3", "SCHEDULED", 5));
        AgentReply reply = runtime(client, Mockito.mock(DefaultAgentRuntime.class), registry()).invoke(
                new AgentRequest("s", "审批需求 3 备注:同意",
                        List.of("rdmp_requirement_approve"), java.util.Map.of(), 8), ctx("alice"));

        assertThat(reply.degraded()).isFalse();
        assertThat(reply.text()).contains("SCHEDULED", "REQ-3");
        Mockito.verify(client).detail(3L);
        Mockito.verify(client).transition(eq(3L), any(), eq("alice"));
    }

    @Test
    void upstreamErrorCodeDegradesWithEvidence() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.detail(3L)).thenReturn(new RequirementDetail(
                view(3, "REQ-3", "REVIEWING", 4), null, null, null));
        Mockito.when(client.transition(anyLong(), any(), anyString()))
                .thenThrow(new com.nxch.agent.core.tool.ToolException("rdmp_requirement_approve",
                        "RDMP code=1008 仅审批人可执行 traceId=tr1"));
        AgentReply reply = runtime(client, Mockito.mock(DefaultAgentRuntime.class), registry()).invoke(
                new AgentRequest("s", "审批需求 3",
                        List.of("rdmp_requirement_approve"), java.util.Map.of(), 8), ctx("bob"));

        assertThat(reply.degraded()).isTrue();
        assertThat(reply.text()).contains("1008");
        assertThat(reply.evidence().get(0).snippet()).contains("1008");
    }

    @Test
    void nonRequirementIntentDelegates() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        DefaultAgentRuntime delegate = Mockito.mock(DefaultAgentRuntime.class);
        AgentRequest request = new AgentRequest("s", "分析最近10分钟认证失败的原因",
                List.of(), java.util.Map.of(), 8);
        runtime(client, delegate, registry()).invoke(request, ctx("alice"));

        Mockito.verify(delegate).invoke(request, ctx("alice"));
        Mockito.verifyNoInteractions(client);
    }
}
