package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelResponse;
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
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务 5.1/5.3：Docker 后端不可达时诚实降级，不回退宿主 shell，也不调用模型假装执行。
 */
class HarnessSandboxUnavailableTest {

    @BeforeEach
    void forceUnavailable() {
        DockerSandboxProbe.override(false);
        TraceContext.set("trace-sandbox-down", "task-sandbox-down", "u1");
    }

    @AfterEach
    void reset() {
        DockerSandboxProbe.override(null);
        TraceContext.clear();
    }

    @Test
    void returnsChineseDegradationWithTraceAndNeverCallsModel(@TempDir Path temp) {
        AtomicInteger modelCalls = new AtomicInteger();
        ModelGateway gateway = (messages, options) -> {
            modelCalls.incrementAndGet();
            return ModelResponse.ok("{\"tool\":null,\"answer\":\"不应到达\"}", 1, 1, "mock");
        };

        AgentProperties base = AgentProperties.testDefaults();
        AgentProperties.Harness h = base.harness();
        AgentProperties props = new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                base.dialogue(), base.decomposition(),
                new AgentProperties.Harness(h.mode(), temp.toString(), h.planModeEnabled(),
                        h.taskListEnabled(), h.compactionTriggerMessages(), h.compactionKeepMessages(),
                        h.toolResultEvictionChars(), h.sandboxImage(), h.sandboxIsolationScope(),
                        h.sandboxTimeoutSeconds(), h.stateKeyPrefix(), h.snapshotKeyPrefix(),
                        h.executionGuardKeyPrefix(), true, h.memoryHooksEnabled(), false));

        AgentScopeDialogueRuntime runtime = new AgentScopeDialogueRuntime(
                gateway, new ToolRegistry(List.of()), new InMemorySessionStore(120), props);
        ToolContext context = new ToolContext(
                "u1", "nxch", List.of("operator"), "test", "s1", "task-sandbox-down",
                "trace-sandbox-down");

        AgentReply reply = runtime.invoke(
                new AgentRequest("s1", "帮我在沙箱里执行 ls", List.of(), Map.of(), 6), context);

        assertThat(reply.status()).isEqualTo(TurnStatus.DEGRADED);
        assertThat(reply.degraded()).isTrue();
        assertThat(reply.text()).contains("执行环境暂不可用", "没有执行任何命令", "trace-sandbox-down");
        assertThat(modelCalls.get()).as("agent 装配阶段就应失败，不产生模型调用").isZero();
    }
}
