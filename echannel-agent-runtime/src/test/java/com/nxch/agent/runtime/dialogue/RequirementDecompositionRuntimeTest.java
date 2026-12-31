package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelMessage;
import com.nxch.agent.core.model.ModelOptions;
import com.nxch.agent.core.model.ModelResponse;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.DialoguePersona;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import com.nxch.agent.runtime.rdmp.DialogueExchange;
import com.nxch.agent.runtime.rdmp.DialogueSlots;
import com.nxch.agent.runtime.rdmp.RdmpClient;
import com.nxch.agent.runtime.rdmp.RequirementApproveTool;
import com.nxch.agent.runtime.rdmp.RequirementCreateTool;
import com.nxch.agent.runtime.rdmp.RequirementQueryTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;

/** 运行时解构钩子：触发条件、混合输出、降级保留查询结论与真实用量。 */
class RequirementDecompositionRuntimeTest {

    private static final String DECOMPOSITION_JSON = """
            {
              "summary": "两条需求聚焦登录稳定性",
              "items": [
                {"reqCode":"REQ-20261223-0001","title":"登录失败重试","objective":"提高登录成功率",
                 "subtasks":["增加重试策略"],"acceptanceCriteria":["失败3次内可恢复"],
                 "risks":["重试风暴"],"impactScope":["认证服务"]}
              ],
              "crossCutting": {"themes":["登录稳定性"],"dependencies":["限流配置"],
                               "suggestedNextSteps":["先确认限流阈值"]}
            }
            """;

    private final ToolContext context = new ToolContext(
            "u1", "nxch", List.of("operator"), "test", "s1", "task-1", "trace-1");

    @BeforeEach
    void setTrace() {
        TraceContext.set("trace-1", "task-1", "u1");
    }

    @AfterEach
    void clearTrace() {
        TraceContext.clear();
    }

    private static AgentProperties props(boolean enabled, int maxItems) {
        AgentProperties base = AgentProperties.testDefaults();
        return new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                base.dialogue(), new AgentProperties.Decomposition(enabled, maxItems, 20, 4096),
                base.harness());
    }

    private static RequirementView view(String code, String title) {
        return new RequirementView(8L, code, title, "描述", "FEATURE", "P2", "DRAFT",
                "alice", "anonymous", null, null, null, 1, "anonymous", "anonymous",
                LocalDateTime.of(2026, 12, 23, 10, 0), LocalDateTime.of(2026, 12, 23, 10, 0));
    }

    private static RdmpClient client(RequirementView... views) {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResult<>((long) views.length, 1, 20, List.of(views)));
        return client;
    }

    private static AgentRequest request(String input, Map<String, Object> variables) {
        return new AgentRequest("s1", input, List.of(), variables, 8);
    }

    private static AgentRequest queryRequest() {
        return request("有哪些需求", Map.of(DialogueExchange.VARIABLE_KEY,
                new DialogueExchange(DialogueSlots.empty())));
    }

    private static ModelGateway routingGateway(AtomicInteger decompositionCalls, String decompositionReply) {
        AtomicInteger dialogueCalls = new AtomicInteger();
        return (List<ModelMessage> messages, ModelOptions options) -> {
            String system = messages.isEmpty() ? "" : messages.getFirst().content();
            if (system.contains("你是需求拆解助手")) {
                decompositionCalls.incrementAndGet();
                return ModelResponse.ok(decompositionReply, 30, 20, "qwen-plus");
            }
            if (dialogueCalls.getAndIncrement() > 0) {
                return ModelResponse.ok("{\"tool\":null,\"answer\":\"查询已完成\"}", 10, 4, "mock");
            }
            return ModelResponse.ok("{\"tool\":\"rdmp_requirement_query\",\"arguments\":{\"size\":20}}",
                    10, 8, "mock");
        };
    }

    private AgentScopeDialogueRuntime runtime(RdmpClient rdmpClient, ModelGateway gateway,
                                              AgentProperties properties) {
        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(rdmpClient), new RequirementCreateTool(rdmpClient),
                new RequirementApproveTool(rdmpClient)));
        RequirementDecompositionService decomposition = new RequirementDecompositionService(gateway, properties);
        return new AgentScopeDialogueRuntime(gateway, registry, new InMemorySessionStore(120),
                properties, decomposition);
    }

    private static void assertNoInternalTerms(AgentReply reply) {
        for (String term : DialoguePersona.forbiddenTerms()) {
            assertThat(reply.text()).doesNotContain(term);
        }
        reply.steps().forEach(step -> assertThat(step.length()).isLessThanOrEqualTo(20));
        assertThat(reply.steps()).hasSizeLessThanOrEqualTo(5);
    }

    @Test
    void querySuccessAppendsValidJsonAndInterpretationWithMergedUsage() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        ModelGateway gateway = routingGateway(calls, DECOMPOSITION_JSON);
        AgentProperties properties = props(true, 10);

        AgentReply reply = runtime(client(view("REQ-20261223-0001", "登录失败重试")), gateway, properties)
                .invoke(queryRequest(), context);

        assertThat(calls.get()).isEqualTo(1);
        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(reply.degraded()).isFalse();
        assertThat(reply.text()).startsWith("结论：");
        assertThat(reply.text()).contains("结构化拆解（由大模型生成，仅供参考）", "解读：", "先确认限流阈值");
        // 输出为 Markdown 表格：含表头与需求行，不再输出 ```json 代码块
        assertThat(reply.text()).contains("| 需求编号 |", "REQ-20261223-0001", "登录失败重试", "失败3次内可恢复");
        assertThat(reply.text()).doesNotContain("```json");
        assertThat(reply.usage().promptTokens()).isEqualTo(50);
        assertThat(reply.usage().completionTokens()).isEqualTo(32);
        assertThat(reply.steps()).contains("拆解查询结果");
        assertThat(reply.evidence()).hasSize(1);
        assertThat(reply.actions()).hasSize(1);
        assertNoInternalTerms(reply);
    }

    @Test
    void emptyQueryDoesNotTriggerDecomposition() {
        AtomicInteger calls = new AtomicInteger();
        ModelGateway gateway = routingGateway(calls, DECOMPOSITION_JSON);

        AgentReply reply = runtime(client(), gateway, props(true, 10)).invoke(queryRequest(), context);

        assertThat(calls.get()).isZero();
        assertThat(reply.text()).doesNotContain("结构化拆解");
        assertThat(reply.usage().promptTokens()).isEqualTo(20);
        assertThat(reply.usage().completionTokens()).isEqualTo(12);
        assertNoInternalTerms(reply);
    }

    @Test
    void disabledSwitchKeepsOriginalQueryReply() {
        AtomicInteger calls = new AtomicInteger();
        ModelGateway gateway = routingGateway(calls, DECOMPOSITION_JSON);

        AgentReply reply = runtime(client(view("REQ-20261223-0001", "登录失败重试")),
                gateway, props(false, 10)).invoke(queryRequest(), context);

        assertThat(calls.get()).isZero();
        assertThat(reply.text()).doesNotContain("结构化拆解");
        assertThat(reply.text()).contains("结论：", "查询需求");
        assertNoInternalTerms(reply);
    }

    @Test
    void nonJsonDecompositionKeepsQueryConclusionAndShowsReadableNote() {
        AtomicInteger calls = new AtomicInteger();
        ModelGateway gateway = routingGateway(calls, "[MOCK] 模型通道为本地模拟，未调用真实大模型。");

        AgentReply reply = runtime(client(view("REQ-20261223-0001", "登录失败重试")),
                gateway, props(true, 10)).invoke(queryRequest(), context);

        assertThat(calls.get()).isEqualTo(1);
        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(reply.degraded()).isFalse();
        assertThat(reply.text()).startsWith("结论：");
        assertThat(reply.text()).contains("结构化拆解这次没能生成", "追踪号：trace-1");
        assertThat(reply.text()).doesNotContain("[MOCK]", "Model", "Exception", "```json");
        assertThat(reply.usage().promptTokens()).isEqualTo(50);
        assertThat(reply.usage().completionTokens()).isEqualTo(32);
        assertNoInternalTerms(reply);
    }

    @Test
    void maxItemsLimitIsExplainedInReply() {
        AtomicInteger calls = new AtomicInteger();
        ModelGateway gateway = routingGateway(calls, DECOMPOSITION_JSON);
        AgentProperties properties = props(true, 1);

        AgentReply reply = runtime(client(
                view("REQ-20261223-0001", "登录失败重试"), view("REQ-20261223-0002", "手厅登录")),
                gateway, properties).invoke(queryRequest(), context);

        assertThat(calls.get()).isEqualTo(1);
        assertThat(reply.text()).contains("本次只解构前 1 条", "其余可指定条件再查");
        assertNoInternalTerms(reply);
    }

    @Test
    void a2aAnalysisModeDoesNotTriggerDecomposition() {
        AtomicInteger calls = new AtomicInteger();
        ModelGateway gateway = (messages, options) -> {
            String system = messages.isEmpty() ? "" : messages.getFirst().content();
            if (system.contains("你是需求拆解助手")) {
                calls.incrementAndGet();
            }
            return ModelResponse.ok("{\"tool\":null,\"answer\":\"只读分析结论\"}", 10, 8, "mock");
        };
        AgentRequest analysisRequest = request("分析需求", Map.of(
                A2aProtocol.PARAM_ANALYSIS_MODE, A2aProtocol.SKILL_REQUIREMENT_ANALYSIS));

        AgentReply reply = runtime(client(view("REQ-20261223-0001", "登录失败重试")),
                gateway, props(true, 10)).invoke(analysisRequest, context);

        assertThat(calls.get()).isZero();
        assertThat(reply.text()).isEqualTo("只读分析结论");
        assertNoInternalTerms(reply);
    }

    @Test
    void unauthorizedWriteDoesNotTriggerDecomposition() {
        AtomicInteger calls = new AtomicInteger();
        ModelGateway gateway = routingGateway(calls, DECOMPOSITION_JSON);
        ModelGateway writeGateway = (messages, options) -> {
            String system = messages.isEmpty() ? "" : messages.getFirst().content();
            if (system.contains("你是需求拆解助手")) {
                calls.incrementAndGet();
            }
            return ModelResponse.ok(
                    "{\"tool\":\"rdmp_requirement_create\",\"arguments\":{\"title\":\"登录失败重试\"}}",
                    10, 8, "mock");
        };

        AgentReply reply = runtime(client(view("REQ-20261223-0001", "登录失败重试")),
                writeGateway, props(true, 10)).invoke(
                request("帮我建一条需求，标题：登录失败重试", Map.of(DialogueExchange.VARIABLE_KEY,
                        new DialogueExchange(DialogueSlots.empty()))), context);

        assertThat(calls.get()).isZero();
        assertThat(reply.degraded()).isTrue();
        assertThat(reply.text()).contains("需要先授权");
        assertNoInternalTerms(reply);
    }

    @Test
    void truncatedQueryResultSkipsDecomposition() {
        AtomicInteger calls = new AtomicInteger();
        ModelGateway gateway = routingGateway(calls, DECOMPOSITION_JSON);
        List<RequirementView> many = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            many.add(view("REQ-20261223-" + String.format("%04d", i), "需求标题" + i));
        }
        // 构造超过工具结果上限的摘要分布，使 RequirementQueryTool 标记 truncated=true
        RdmpClient bigClient = Mockito.mock(RdmpClient.class);
        Mockito.when(bigClient.page(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResult<>(30L, 1, 20, many));
        RequirementQueryTool truncatingTool = new RequirementQueryTool(bigClient) {
            @Override
            public int maxResultBytes() {
                return 1;
            }
        };
        ToolRegistry registry = new ToolRegistry(List.of(truncatingTool));
        AgentProperties properties = props(true, 10);
        AgentScopeDialogueRuntime runtime = new AgentScopeDialogueRuntime(
                gateway, registry, new InMemorySessionStore(120), properties,
                new RequirementDecompositionService(gateway, properties));

        AgentReply reply = runtime.invoke(queryRequest(), context);

        assertThat(calls.get()).isZero();
        assertThat(reply.text()).contains("结论：");
        assertThat(reply.text()).doesNotContain("结构化拆解");
    }
}
