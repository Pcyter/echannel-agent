package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.rdmp.DialogueExchange;
import com.nxch.agent.runtime.rdmp.DialogueSlots;
import com.nxch.agent.runtime.rdmp.RdmpClient;
import com.nxch.agent.runtime.dto.RdmpDtos;
import com.nxch.agent.runtime.rdmp.RequirementApproveTool;
import com.nxch.agent.runtime.rdmp.RequirementCreateTool;
import com.nxch.agent.runtime.rdmp.RequirementQueryTool;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AnswerStream;
import com.nxch.agent.core.runtime.DialoguePersona;
import com.nxch.agent.core.runtime.ThinkingEvent;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelMessage;
import com.nxch.agent.core.model.ModelOptions;
import com.nxch.agent.core.model.ModelOutputIncompleteException;
import com.nxch.agent.core.model.ModelResponse;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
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
                .thenReturn(new PageResult<>(1L, 1, 20, List.of(new RdmpDtos.RequirementView(
                        8L, "REQ-20261223-0001", "登录失败重试", null, "FEATURE", "P2", "DRAFT",
                        "alice", "anonymous", null, null, null, 1, "anonymous", "anonymous", LocalDateTime.of(2026, 12, 23, 10, 0), LocalDateTime.of(2026, 12, 23, 10, 0)))));
        return client;
    }

    private AgentScopeDialogueRuntime runtime(RdmpClient client, ModelGateway gateway) {
        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client), new RequirementApproveTool(client)));
        return new AgentScopeDialogueRuntime(gateway, registry, new InMemorySessionStore(120), AgentProperties.testDefaults());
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
    void unknownCodeDuringApprovalGivesCheckHintWithoutWrite() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(any(), any(), any(), any(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(0L, 1, 20, List.of()));
        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client), new RequirementApproveTool(client)));
        AgentScopeDialogueRuntime runtime = new AgentScopeDialogueRuntime(
                (messages, options) -> ModelResponse.ok(
                        "{\"tool\":\"rdmp_requirement_query\",\"arguments\":{\"reqCode\":\"REQ-20261225-0003\"}}",
                        10, 8, "mock"),
                registry, new InMemorySessionStore(120), AgentProperties.testDefaults());

        AgentReply reply = runtime.invoke(request(
                "审批 REQ-20261225-0003", List.of("rdmp_requirement_query", "rdmp_requirement_approve")), context);

        assertThat(reply.status()).isEqualTo(TurnStatus.NEEDS_CLARIFICATION);
        assertThat(reply.text()).contains("没有查到编号", "REQ-20261225-0003", "未执行任何写入");
        Mockito.verify(client, Mockito.never()).transition(Mockito.anyLong(), any(), anyString());
    }

    @Test
    void approvalIntentWithPrecheckQueryReportsTransitionNotQueryCount() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        RdmpDtos.RequirementView reviewing = new RdmpDtos.RequirementView(
                8L, "REQ-20261223-0001", "登录失败重试", null, "FEATURE", "P2", "REVIEWING",
                "alice", "anonymous", null, null, null, 3, "anonymous", "anonymous", LocalDateTime.of(2026, 12, 23, 10, 0), LocalDateTime.of(2026, 12, 23, 10, 0));
        Mockito.when(client.page(any(), any(), any(), any(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(1L, 1, 20, List.of(reviewing)));
        Mockito.when(client.transition(Mockito.eq(8L), any(), anyString()))
                .thenReturn(new RdmpDtos.RequirementView(
                        8L, "REQ-20261223-0001", "登录失败重试", null, "FEATURE", "P2", "SCHEDULED",
                        "alice", "anonymous", null, null, null, 4, "anonymous", "anonymous", LocalDateTime.of(2026, 12, 23, 10, 0), LocalDateTime.of(2026, 12, 23, 10, 0)));
        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client), new RequirementApproveTool(client)));
        AgentScopeDialogueRuntime runtime = new AgentScopeDialogueRuntime(
                (messages, options) -> ModelResponse.ok(
                        "{\"tool\":\"rdmp_requirement_query\",\"arguments\":{\"reqCode\":\"REQ-20261223-0001\"}}",
                        10, 8, "mock"),
                registry, new InMemorySessionStore(120), AgentProperties.testDefaults());

        AgentReply reply = runtime.invoke(request(
                "审批 REQ-20261223-0001", List.of("rdmp_requirement_query", "rdmp_requirement_approve")), context);

        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(reply.text()).contains("已审批需求");
        assertThat(reply.text()).doesNotContain("查询到需求共 1 条", "查询需求");
        Mockito.verify(client).transition(Mockito.eq(8L), any(), anyString());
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
    void streamEventsMatchStepsAndStayUserFacing() {
        ModelGateway gateway = (messages, options) ->
                ModelResponse.ok("{\"tool\":\"rdmp_requirement_query\",\"arguments\":{\"size\":20}}", 10, 8, "mock");
        AgentScopeDialogueRuntime runtime = runtime(queryClient(), gateway);
        List<ThinkingEvent> events = new ArrayList<>();

        AgentReply streamed = runtime.invokeStream(
                request("有哪些需求？内部口令 SECRET-123", List.of()), context, events::add);

        assertThat(events).isNotEmpty();
        assertThat(events).extracting(ThinkingEvent::phase)
                .contains("UNDERSTAND", "ACT", "OBSERVE", "ANSWER");
        for (int i = 0; i < events.size(); i++) {
            assertThat(events.get(i).seq()).isEqualTo(i + 1);
            if (i > 0) {
                assertThat(events.get(i).elapsedMs()).isGreaterThanOrEqualTo(events.get(i - 1).elapsedMs());
            }
        }
        assertThat(events).extracting(ThinkingEvent::summary).containsExactlyElementsOf(streamed.steps());
        for (ThinkingEvent event : events) {
            assertThat(event.summary().length()).isLessThanOrEqualTo(20);
            assertThat(event.summary()).doesNotContain("rdmp_", "allowedTools", "Exception", "SECRET-123");
            for (String term : DialoguePersona.forbiddenTerms()) {
                assertThat(event.summary()).doesNotContain(term);
            }
        }
    }

    @Test
    void streamReplyStreamsAnswerDeltasThroughProtocolJsonChunks() {
        String answer = "我可以帮你查需求、建需求。";
        ModelGateway gateway = new ModelGateway() {
            @Override
            public ModelResponse chat(java.util.List<ModelMessage> messages, ModelOptions options) {
                throw new AssertionError("流式链路应走 streamChat");
            }

            @Override
            public ModelResponse streamChat(java.util.List<ModelMessage> messages, ModelOptions options,
                                            java.util.function.Consumer<String> onDelta) {
                String json = "{\"tool\":null,\"answer\":\"" + answer + "\"}";
                for (int i = 0; i < json.length(); i += 7) {
                    onDelta.accept(json.substring(i, Math.min(json.length(), i + 7)));
                }
                return ModelResponse.ok(json, 10, 8, "mock");
            }
        };
        AgentScopeDialogueRuntime runtime = runtime(queryClient(), gateway);
        List<ThinkingEvent> thinking = new ArrayList<>();
        List<String> deltas = new ArrayList<>();
        AnswerStream answerStream = new AnswerStream() {
            @Override
            public void delta(String text) {
                deltas.add(text);
            }

            @Override
            public void reset() {
                deltas.add("<RESET>");
            }
        };

        AgentReply reply = runtime.invokeStream(
                request("你能做什么？", List.of()), context, thinking::add, answerStream);

        assertThat(reply.text()).isEqualTo(answer);
        assertThat(deltas).doesNotContain("<RESET>");
        assertThat(deltas.size()).isGreaterThan(1);
        assertThat(String.join("", deltas)).isEqualTo(answer);
        assertThat(thinking).isNotEmpty();
    }

    @Test
    void streamAndSyncProduceIdenticalSteps() {
        ModelGateway gateway = (messages, options) ->
                ModelResponse.ok("{\"tool\":null,\"answer\":\"我可以帮你查需求、建需求。\"}", 10, 8, "mock");
        AgentScopeDialogueRuntime runtime = runtime(queryClient(), gateway);
        List<ThinkingEvent> events = new ArrayList<>();

        AgentReply sync = runtime.invoke(request("你能做什么？", List.of()), context);
        AgentReply streamed = runtime.invokeStream(request("你能做什么？", List.of()), context, events::add);

        assertThat(streamed.steps()).isEqualTo(sync.steps());
        assertThat(events).extracting(ThinkingEvent::summary).containsExactlyElementsOf(sync.steps());
    }

    @Test
    void incompleteOutputDegradesWithTruncationReason() {
        ModelGateway gateway = (messages, options) -> {
            throw new ModelOutputIncompleteException("newland", ModelOutputIncompleteException.Reason.TRUNCATED,
                    "max_tokens", List.of("thinking", "text"), 903, 9216);
        };

        TraceContext.set("trace-1", "task-1", "u1");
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
            TraceContext.clear();
        }
    }
}

