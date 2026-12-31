package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.guard.AuditEvent;
import com.nxch.agent.core.guard.AuditLogger;
import com.nxch.agent.core.guard.DefaultDataClassifier;
import com.nxch.agent.core.guard.DefaultGatekeeper;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.model.AgnesRawModelGateway;
import com.nxch.agent.core.model.GuardedModelGateway;
import com.nxch.agent.core.model.ModelGateway;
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
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * 端到端通道验证：真实 Agnes 通道产出 JSON + 中文解读，守门审计连续且零写入；
 * 模拟通道降级时仅保留原始查询结论。
 */
class RequirementDecompositionLiveChannelTest {

    private static final String TRACE_ID = "trace-live-decomposition";

    private final ToolContext context = new ToolContext(
            "u1", "nxch", List.of("operator"), "test", "s1", "task-live-decomposition", TRACE_ID);

    @BeforeEach
    void setTrace() {
        TraceContext.set(TRACE_ID, "task-live-decomposition", "u1");
    }

    @AfterEach
    void clearTrace() {
        TraceContext.clear();
    }

    private static AgentProperties properties(boolean decompositionEnabled) {
        AgentProperties base = AgentProperties.testDefaults();
        return new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                new AgentProperties.Dialogue(10, 180, null, null),
                new AgentProperties.Decomposition(decompositionEnabled, 10, 60, 4096), base.harness());
    }

    private static RdmpClient client() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new PageResult<>(1L, 1, 20, List.of(new RequirementView(
                        8L, "REQ-20261223-0001", "登录失败重试", "优化登录失败后的自动重试与提示",
                        "FEATURE", "P2", "DRAFT", "alice", "anonymous", null, null, null,
                        1, "anonymous", "anonymous", LocalDateTime.of(2026, 12, 23, 10, 0),
                        LocalDateTime.of(2026, 12, 23, 10, 0)))));
        return client;
    }

    private static ModelGateway guarded(com.nxch.agent.core.model.RawModelGateway rawGateway,
                                        List<AuditEvent> auditEvents) {
        return new GuardedModelGateway(rawGateway,
                new DefaultGatekeeper(new DefaultDataClassifier("L1"), new DefaultMasker(), 32768),
                (AuditLogger) auditEvents::add);
    }

    private AgentReply query(RdmpClient client, ModelGateway gateway, AgentProperties properties) {
        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client),
                new RequirementApproveTool(client)));
        AgentScopeDialogueRuntime runtime = new AgentScopeDialogueRuntime(
                gateway, registry, new InMemorySessionStore(120), properties,
                new RequirementDecompositionService(gateway, properties));
        return runtime.invoke(new AgentRequest("s1", "有哪些需求", List.of(),
                Map.of(DialogueExchange.VARIABLE_KEY, new DialogueExchange(DialogueSlots.empty())), 8), context);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "AGNES_API_KEY", matches = ".+")
    void realChannelProducesStructuredDecompositionWithContinuousAuditAndZeroWrites() throws Exception {
        List<AuditEvent> events = new CopyOnWriteArrayList<>();
        Object raw = new AgnesRawModelGateway(
                "https://api.agnes-ai.cn/v1", System.getenv("AGNES_API_KEY"),
                "agnes-3.0-flash", "2023-06-01", 3000, 60000);
        RdmpClient client = client();

        AgentReply reply = query(client, guarded((com.nxch.agent.core.model.RawModelGateway) raw, events),
                properties(true));

        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(reply.degraded()).isFalse();
        assertThat(reply.text()).startsWith("结论：");
        assertThat(reply.text()).contains("结构化拆解（由大模型生成，仅供参考）", "解读：");
        // 输出为 Markdown 表格：含表头与真实需求行，不再输出 ```json 代码块
        assertThat(reply.text()).contains("| 需求编号 |", "REQ-20261223-0001", "登录失败重试");
        assertThat(reply.text()).doesNotContain("```json");
        assertThat(reply.usage().promptTokens() + reply.usage().completionTokens()).isGreaterThan(0);
        assertThat(reply.steps()).anyMatch(step -> step.length() <= 20 && !step.contains("rdmp_"));
        for (String term : DialoguePersona.forbiddenTerms()) {
            assertThat(reply.text()).doesNotContain(term);
        }
        assertThat(events).anyMatch(e -> e.action().startsWith("model.chat")
                && TRACE_ID.equals(e.traceId()) && "ALLOW".equals(e.decision()));
        Mockito.verify(client, Mockito.never()).create(any(), anyString());
        Mockito.verify(client, Mockito.never()).transition(Mockito.anyLong(), any(), anyString());
    }

    @Test
    void mockDecompositionTextDegradesToOriginalQueryConclusion() {
        List<AuditEvent> events = new CopyOnWriteArrayList<>();
        AtomicInteger dialogueCalls = new AtomicInteger();
        com.nxch.agent.core.model.RawModelGateway raw = new com.nxch.agent.core.model.RawModelGateway() {
            @Override
            public ModelResponse chat(List<com.nxch.agent.core.model.ModelMessage> messages,
                                      com.nxch.agent.core.model.ModelOptions options) {
                String system = messages.isEmpty() ? "" : messages.getFirst().content();
                if (system.contains("你是需求拆解助手")) {
                    return ModelResponse.ok("[MOCK] 模型通道为本地模拟，未调用真实大模型。", 1, 1, "mock");
                }
                return dialogueCalls.getAndIncrement() == 0
                        ? ModelResponse.ok("{\"tool\":\"rdmp_requirement_query\",\"arguments\":{\"size\":20}}",
                                10, 8, "mock")
                        : ModelResponse.ok("{\"tool\":null,\"answer\":\"查询已完成\"}", 10, 4, "mock");
            }

            @Override
            public String provider() {
                return "mock";
            }
        };
        RdmpClient client = client();

        AgentReply reply = query(client, guarded(raw, events), properties(true));

        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(reply.degraded()).isFalse();
        assertThat(reply.text()).startsWith("结论：");
        assertThat(reply.text()).contains("结构化拆解这次没能生成", "追踪号：" + TRACE_ID);
        assertThat(reply.text()).doesNotContain("[MOCK]", "```json", "Exception");
        assertThat(events).anyMatch(e -> e.action().startsWith("model.chat") && TRACE_ID.equals(e.traceId()));
        Mockito.verify(client, Mockito.never()).create(any(), anyString());
        Mockito.verify(client, Mockito.never()).transition(Mockito.anyLong(), any(), anyString());
    }
}
