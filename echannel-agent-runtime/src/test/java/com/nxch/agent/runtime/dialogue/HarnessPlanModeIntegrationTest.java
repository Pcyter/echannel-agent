package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelMessage;
import com.nxch.agent.core.model.ModelResponse;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.tool.ToolResult;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.session.SessionBackedAgentStateStore;
import io.agentscope.core.state.AgentState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务 4.2 行为验收：计划模式只读阶段由 PlanModeMiddleware 拦截写工具；
 * 退出计划模式后，未授权业务写仍由权限规则与 {@link AuthorizingAgentTool} 双重拒绝。
 *
 * <p>通过 {@code enterPlanMode} 预置计划态并落盘，再由运行时重建 agent 恢复；
 * 脚本模型只发一次写工具调用，随后给最终文本，便于断言上游写入次数为 0。</p>
 */
class HarnessPlanModeIntegrationTest {

    private static final String CREATE_TOOL = "rdmp_requirement_create";

    public record CreateInput(String title) {
    }

    @Test
    void planPhaseBlocksWriteAndExitDoesNotAuthorizeIt(@TempDir Path temp) {
        InMemorySessionStore sessionStore = new InMemorySessionStore(120);
        SessionBackedAgentStateStore stateStore = new SessionBackedAgentStateStore(sessionStore);
        AgentProperties props = props(temp);
        AtomicInteger writes = new AtomicInteger();

        AgentTool<CreateInput, ToolResult> create = new AgentTool<>() {
            @Override
            public String name() {
                return CREATE_TOOL;
            }

            @Override
            public String description() {
                return "新建需求（测试桩）";
            }

            @Override
            public Class<CreateInput> inputType() {
                return CreateInput.class;
            }

            @Override
            public Permission permission() {
                return Permission.WRITE;
            }

            @Override
            public ToolResult invoke(CreateInput input, ToolContext ctx) {
                writes.incrementAndGet();
                return ToolResult.ok(Map.of("id", "REQ-NEW"), "已新建需求");
            }
        };
        ToolRegistry registry = new ToolRegistry(List.of(create));
        ToolContext context = new ToolContext(
                "u1", "nxch", List.of("operator"), "test", "s1", "task-plan", "trace-plan");

        // 先用同一 store 构建 agent 并进入计划模式，模拟用户上一轮已进入规划
        HarnessWorkspaceSeed seed = new HarnessWorkspaceSeed(props);
        HarnessAgentFactory factory = new HarnessAgentFactory(props, stateStore, seed);
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter(
                (m, o) -> ModelResponse.ok("{}", 0, 0, "stub"), "mock", 1024);
        var preparer = factory.create(adapter, new io.agentscope.core.tool.Toolkit(),
                "sys", Set.of(), 4, "u1", "s1");
        try {
            preparer.enterPlanMode("u1", "s1");
        } finally {
            preparer.close();
        }
        assertThat(loadPlanActive(sessionStore)).isTrue();

        // 运行时重建 agent 后脚本模型立即请求未授权写工具
        AtomicInteger calls = new AtomicInteger();
        ModelGateway gateway = (messages, options) -> {
            if (calls.getAndIncrement() == 0) {
                return ModelResponse.ok(
                        "{\"tool\":\"" + CREATE_TOOL + "\",\"arguments\":{\"title\":\"越权需求\"}}",
                        10, 5, "mock");
            }
            return ModelResponse.ok(
                    "{\"tool\":null,\"answer\":\"当前处于计划模式，不能执行写入。\"}", 10, 5, "mock");
        };
        AgentScopeDialogueRuntime runtime = new AgentScopeDialogueRuntime(
                gateway, registry, sessionStore, props);

        AgentReply planned = runtime.invoke(
                new AgentRequest("s1", "直接新建一个需求", List.of(), Map.of(), 6), context);
        // 业务编排可能因缺标题返回 NEEDS_CLARIFICATION，属正常；关键是没有 DEGRADED/ERROR 且零写入
        assertThat(planned.status()).isNotIn(TurnStatus.DEGRADED);
        assertThat(writes.get()).as("计划阶段的写调用必须被中间件拦截").isZero();

        // 退出计划模式后再次请求同一写工具：仍被拒绝（权限 DENY + 授权闸门）
        var exiter = factory.create(new AgentScopeModelAdapter(
                (m, o) -> ModelResponse.ok("{}", 0, 0, "stub"), "mock", 1024),
                new io.agentscope.core.tool.Toolkit(), "sys", Set.of(), 4, "u1", "s1");
        try {
            exiter.exitPlanMode("u1", "s1");
        } finally {
            exiter.close();
        }
        assertThat(loadPlanActive(sessionStore)).isFalse();

        calls.set(0);
        AgentReply afterExit = runtime.invoke(
                new AgentRequest("s1", "现在帮我新建需求", List.of(), Map.of(), 6), context);
        assertThat(afterExit.status())
                .as("退出后未授权写应走「需要授权」降级，而不是执行")
                .isEqualTo(TurnStatus.DEGRADED);
        assertThat(afterExit.text()).contains("需要先授权", "未执行任何写入");
        assertThat(writes.get()).as("退出计划模式不得隐式授予写权限").isZero();
    }

    private static boolean loadPlanActive(InMemorySessionStore store) {
        String json = store.load("u1", "s1")
                .map(s -> s.attributes().get("harness.agent_state.agent_state"))
                .orElseThrow();
        return AgentState.fromJsonString(json).getPlanModeContext().isPlanActive();
    }

    private static AgentProperties props(Path workspace) {
        AgentProperties base = AgentProperties.testDefaults();
        AgentProperties.Harness h = base.harness();
        AgentProperties.Dialogue d = base.dialogue();
        return new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                new AgentProperties.Dialogue(d.historyRounds(), d.timeoutSeconds(), false, false),
                base.decomposition(),
                new AgentProperties.Harness(h.mode(), workspace.toString(), h.planModeEnabled(),
                        h.taskListEnabled(), h.compactionTriggerMessages(), h.compactionKeepMessages(),
                        h.toolResultEvictionChars(), h.sandboxImage(), h.sandboxIsolationScope(),
                        h.sandboxTimeoutSeconds(), h.stateKeyPrefix(), h.snapshotKeyPrefix(),
                        h.executionGuardKeyPrefix(), false, h.memoryHooksEnabled(), h.distributedEnabled()));
    }
}
