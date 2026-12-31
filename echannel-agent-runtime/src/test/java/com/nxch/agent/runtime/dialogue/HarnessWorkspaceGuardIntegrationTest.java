package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.guard.AuditEvent;
import com.nxch.agent.core.guard.AuditLogger;
import com.nxch.agent.core.guard.DefaultDataClassifier;
import com.nxch.agent.core.guard.DefaultGatekeeper;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.model.GuardedModelGateway;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelMessage;
import com.nxch.agent.core.model.ModelResponse;
import com.nxch.agent.core.model.RawModelGateway;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.runtime.config.AgentProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务 4.1 验收：工作区注入（AGENTS.md / knowledge / 计划与子 Agent 上下文）
 * 只能作为模型消息的一部分经 {@link GuardedModelGateway} 出网，不允许框架直连模型。
 */
class HarnessWorkspaceGuardIntegrationTest {

    private static final String TRACE_ID = "trace-ws-guard";

    @BeforeEach
    void setTrace() {
        TraceContext.set(TRACE_ID, "task-ws-guard", "u1");
    }

    @AfterEach
    void clearTrace() {
        TraceContext.clear();
    }

    @Test
    void workspacePromptFlowsThroughGuardAndAuditKeepsTrace(@TempDir Path temp) {
        List<AuditEvent> audits = new CopyOnWriteArrayList<>();
        List<List<ModelMessage>> rawCalls = new CopyOnWriteArrayList<>();

        RawModelGateway raw = new RawModelGateway() {
            @Override
            public ModelResponse chat(List<ModelMessage> messages,
                                      com.nxch.agent.core.model.ModelOptions options) {
                rawCalls.add(List.copyOf(messages));
                return ModelResponse.ok(
                        "{\"tool\":null,\"answer\":\"工作区守门测试完成\"}", 12, 6, "mock");
            }

            @Override
            public String provider() {
                return "mock";
            }
        };
        ModelGateway guarded = new GuardedModelGateway(raw,
                new DefaultGatekeeper(new DefaultDataClassifier("L1"), new DefaultMasker(), 32768),
                (AuditLogger) audits::add);

        AgentProperties base = AgentProperties.testDefaults();
        AgentProperties.Harness h = base.harness();
        AgentProperties props = new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                base.dialogue(), base.decomposition(),
                new AgentProperties.Harness(h.mode(), temp.toString(), h.planModeEnabled(),
                        h.taskListEnabled(), h.compactionTriggerMessages(), h.compactionKeepMessages(),
                        h.toolResultEvictionChars(), h.sandboxImage(), h.sandboxIsolationScope(),
                        h.sandboxTimeoutSeconds(), h.stateKeyPrefix(), h.snapshotKeyPrefix(),
                        h.executionGuardKeyPrefix(), false, h.memoryHooksEnabled(), h.distributedEnabled()));

        InMemorySessionStore sessionStore = new InMemorySessionStore(120);
        AgentScopeDialogueRuntime runtime = new AgentScopeDialogueRuntime(
                guarded, new ToolRegistry(List.of()), sessionStore, props);
        ToolContext context = new ToolContext(
                "u1", "nxch", List.of("operator"), "test", "s1", "task-ws-guard", TRACE_ID);

        AgentReply reply = runtime.invoke(
                new AgentRequest("s1", "你好", List.of(), Map.of(), 6), context);

        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(rawCalls).isNotEmpty();
        // 工作区种子内容被注入到模型消息中，且只有经守门裁剪后的消息才到达 raw 网关
        String allPrompt = rawCalls.stream()
                .flatMap(List::stream)
                .map(ModelMessage::content)
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(allPrompt).contains("电渠需求对话工作区");
        // 每次 raw 调用前都有对应 ALLOW 审计，且沿用同一 traceId
        assertThat(audits).isNotEmpty();
        assertThat(audits).allSatisfy(event -> {
            assertThat(event.action()).startsWith("model.chat");
            assertThat(event.decision()).isIn("ALLOW", "ERROR");
        });
        assertThat(audits).anyMatch(event -> TRACE_ID.equals(event.traceId())
                && "ALLOW".equals(event.decision()));
    }
}
