package com.nxch.agent.app.dialogue;

import com.nxch.agent.app.config.AgentProperties;
import com.nxch.agent.app.rdmp.DialogueExchange;
import com.nxch.agent.app.rdmp.DialogueSlots;
import com.nxch.agent.app.rdmp.RdmpClient;
import com.nxch.agent.app.rdmp.RdmpDtos;
import com.nxch.agent.app.rdmp.RequirementApproveTool;
import com.nxch.agent.app.rdmp.RequirementCreateTool;
import com.nxch.agent.app.rdmp.RequirementQueryTool;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.DialoguePersona;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.model.ModelGateway;
import com.nxch.agent.model.ModelOutputIncompleteException;
import com.nxch.agent.model.ModelResponse;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/** 四条出口与「不泄露内部术语」的回归：自然回答 / 需要补充 / 需要授权 / 降级。 */
class AgentScopeDialogueRuntimeTest {

    private final ToolContext context = new ToolContext(
            "u1", "nxch", List.of("operator"), "test", "s1", "task-1", "trace-1");

    private static RdmpClient queryClient() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(any(), any(), any(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new RdmpDtos.PageResult<>(1L, 1, 20, List.of(new RdmpDtos.RequirementView(
                        8L, "REQ-20261223-0001", "登录失败重试", null, "FEATURE", "P2", "DRAFT",
                        "alice", "anonymous", null, null, null, 1, "anonymous", "anonymous", "-", "-"))));
        return client;
    }

    private AgentScopeDialogueRuntime runtime(RdmpClient client, ModelGateway gateway) {
        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client), new RequirementApproveTool(client)));
        return new AgentScopeDialogueRuntime(gateway, registry, new InMemorySessionStore(120), AgentProperties.defaults());
    }

    private static AgentRequest request(String input, List<String> allowed) {
        return new AgentRequest("s1", input, allowed, Map.of(DialogueExchange.VARIABLE_KEY,
                new DialogueExchange(DialogueSlots.empty())), 8);
    }

    private static void assertNoInternalTerms(AgentReply reply) {
        for (String term : DialoguePersona.forbiddenTerms()) {
            assertThat(reply.text()).doesNotContain(term);
        }
        reply.steps().forEach(step -> assertThat(step.length()).isLessThanOrEqualTo(20));
        assertThat(reply.steps()).hasSizeLessThanOrEqualTo(5);
    }

    @Test
    void plainTextChannelAnswersNaturally() {
        ModelGateway gateway = (messages, options) ->
                ModelResponse.ok("{\"tool\":null,\"answer\":\"我可以帮你查需求、建需求。\"}", 10, 8, "mock");

        AgentReply reply = runtime(queryClient(), gateway).invoke(request("你能做什么？", List.of()), context);

        assertThat(reply.degraded()).isFalse();
        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(reply.text()).isEqualTo("我可以帮你查需求、建需求。");
        assertThat(reply.clarification()).isNull();
        assertThat(reply.steps()).isNotEmpty();
        assertNoInternalTerms(reply);
    }

    @Test
    void writeWithoutAuthorizationReturnsAuthorizationHint() {
        RdmpClient client = queryClient();
        ModelGateway gateway = (messages, options) ->
                ModelResponse.ok("{\"tool\":\"rdmp_requirement_create\",\"arguments\":{\"title\":\"登录失败重试\"}}", 10, 8, "mock");

        AgentReply reply = runtime(client, gateway).invoke(request("帮我建一条需求，标题：登录失败重试", List.of()), context);

        assertThat(reply.degraded()).isTrue();
        assertThat(reply.status()).isEqualTo(TurnStatus.DEGRADED);
        assertThat(reply.degradeReason()).isEqualTo("需要授权");
        assertThat(reply.text()).contains("需要先授权");
        assertThat(reply.actions()).isEmpty();
        Mockito.verify(client, Mockito.never()).create(any(), anyString());
        assertNoInternalTerms(reply);
    }

    @Test
    void authorizedQueryReturnsStructuredConclusion() {
        ModelGateway gateway = (messages, options) ->
                ModelResponse.ok("{\"tool\":\"rdmp_requirement_query\",\"arguments\":{\"size\":20}}", 10, 8, "mock");

        AgentReply reply = runtime(queryClient(), gateway).invoke(request("有哪些需求", List.of()), context);

        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(reply.text()).contains("结论：", "查询需求");
        assertThat(reply.evidence()).isNotEmpty();
        assertThat(reply.actions()).hasSize(1);
        assertNoInternalTerms(reply);
    }

    @Test
    void missingTitleEndsWithClarificationInsteadOfWrite() {
        RdmpClient client = queryClient();
        ModelGateway gateway = (messages, options) ->
                ModelResponse.ok("{\"tool\":\"rdmp_requirement_create\",\"arguments\":{\"priority\":\"P2\"}}", 10, 8, "mock");

        AgentReply reply = runtime(client, gateway).invoke(request("帮我建一条需求", List.of("rdmp_requirement_create")), context);

        assertThat(reply.status()).isEqualTo(TurnStatus.NEEDS_CLARIFICATION);
        assertThat(reply.clarification()).isNotNull();
        assertThat(reply.clarification().fields()).containsExactly("需求标题");
        assertThat(reply.clarification().prompt()).contains("需求标题");
        assertThat(reply.text()).contains("本次未执行任何写入");
        Mockito.verify(client, Mockito.never()).create(any(), anyString());
        assertNoInternalTerms(reply);
    }

    @Test
    void channelFailureDegradesWithoutLeakingExceptionNames() {
        ModelGateway gateway = (messages, options) -> {
            throw new IllegalStateException("connect timed out to 10.0.0.1");
        };

        AgentReply reply = runtime(queryClient(), gateway).invoke(request("你能做什么？", List.of()), context);

        assertThat(reply.degraded()).isTrue();
        assertThat(reply.status()).isEqualTo(TurnStatus.DEGRADED);
        assertThat(reply.text()).contains("稍后重试").doesNotContain("Exception", "10.0.0.1");
        assertNoInternalTerms(reply);
    }

    @Test
    void emptyAnswerDegrades() {
        ModelGateway gateway = (messages, options) -> ModelResponse.ok("", 1, 0, "mock");

        AgentReply reply = runtime(queryClient(), gateway).invoke(request("你能做什么？", List.of()), context);

        assertThat(reply.degraded()).isTrue();
        assertThat(reply.status()).isEqualTo(TurnStatus.DEGRADED);
    }

    @Test
    void incompleteOutputDegradesWithTruncationReason() {
        ModelGateway gateway = (messages, options) -> {
            throw new ModelOutputIncompleteException("newland", ModelOutputIncompleteException.Reason.TRUNCATED,
                    "max_tokens", List.of("thinking", "text"), 903, 9216);
        };

        com.nxch.agent.core.guard.TraceContext.set("trace-1", "task-1", "u1");
        try {
            AgentReply reply = runtime(queryClient(), gateway)
                    .invoke(request("完成本周开发需求的交付任务报告计划", List.of()), context);

            assertThat(reply.degraded()).isTrue();
            assertThat(reply.status()).isEqualTo(TurnStatus.DEGRADED);
            assertThat(reply.degradeReason()).isEqualTo("回答被截断");
            assertThat(reply.text()).contains("长度限制", "追踪号：trace-1");
            assertThat(reply.text()).doesNotContain("max_tokens", "ModelOutputIncomplete", "Exception");
            assertNoInternalTerms(reply);
        } finally {
            com.nxch.agent.core.guard.TraceContext.clear();
        }
    }
}

