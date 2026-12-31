package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelMessage;
import com.nxch.agent.core.model.ModelResponse;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionMessage;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.tool.ToolResult;
import com.nxch.agent.runtime.config.AgentProperties;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.AgentStateStore;
import com.nxch.agent.runtime.session.SessionBackedAgentStateStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务 3.2/3.3 验收：AgentState 生命期、压缩恢复与 legacy 回滚分支。
 *
 * <p>harness 模式下历史不随消息重放，由 {@link SessionBackedAgentStateStore} 落
 * {@code SessionData.attributes}；压缩阈值调小后触发压缩，压缩后的新轮仍能召回关键业务事实。
 * 这里用同名只读 stub 工具固定回传 {@code REQ-20261223-0001}，避免耦合 RDMP 工具的摘要渲染。</p>
 */
class HarnessCompactionIntegrationTest {

    private static final String REQ_CODE = "REQ-20261223-0001";
    private static final String QUERY_TOOL = "rdmp_requirement_query";

    private final SessionStore sessionStore = new InMemorySessionStore(120);
    private final AgentStateStore stateStore = new SessionBackedAgentStateStore(sessionStore);
    private final ToolContext context = new ToolContext(
            "u1", "nxch", List.of("operator"), "test", "s1", "task-1", "trace-1");

    @BeforeEach
    void setTrace() {
        com.nxch.agent.common.trace.TraceContext.set("trace-1", "task-1", "u1");
    }

    @AfterEach
    void clearTrace() {
        com.nxch.agent.common.trace.TraceContext.clear();
    }

    /** 关闭实体解析/待续跑编排：本测试只验证 AgentState/压缩/回滚，避免强转 RDMP 专用查询工具。 */
    private static AgentProperties.Dialogue dialogueWithoutRdmp() {
        AgentProperties.Dialogue d = AgentProperties.testDefaults().dialogue();
        return new AgentProperties.Dialogue(d.historyRounds(), d.timeoutSeconds(), false, false);
    }

    /** 小阈值 harness 配置：3 条触发压缩、保留 2 条。 */
    private static AgentProperties harnessProps(int trigger, int keep) {
        AgentProperties base = AgentProperties.testDefaults();
        AgentProperties.Harness h = base.harness();
        return new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                dialogueWithoutRdmp(), base.decomposition(),
                new AgentProperties.Harness(h.mode(), h.workspace(), h.planModeEnabled(),
                        h.taskListEnabled(), trigger, keep, h.toolResultEvictionChars(),
                        h.sandboxImage(), h.sandboxIsolationScope(), h.sandboxTimeoutSeconds(),
                        h.stateKeyPrefix(), h.snapshotKeyPrefix(), h.executionGuardKeyPrefix(),
                        h.sandboxEnabled(), h.memoryHooksEnabled(), h.distributedEnabled()));
    }

    private static AgentProperties legacyProps(AgentProperties base) {
        AgentProperties.Harness h = base.harness();
        return new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                dialogueWithoutRdmp(), base.decomposition(),
                new AgentProperties.Harness("legacy", h.workspace(), h.planModeEnabled(),
                        h.taskListEnabled(), h.compactionTriggerMessages(), h.compactionKeepMessages(),
                        h.toolResultEvictionChars(), h.sandboxImage(), h.sandboxIsolationScope(),
                        h.sandboxTimeoutSeconds(), h.stateKeyPrefix(), h.snapshotKeyPrefix(),
                        h.executionGuardKeyPrefix(), h.sandboxEnabled(), h.memoryHooksEnabled(),
                        h.distributedEnabled()));
    }

    /**
     * 脚本网关：正常对话中，消息没有工具结果时发查询 tool_call，有工具结果时给最终回答；
     * 压缩器走同一模型，识别摘要请求后返回含 REQ 编号的摘要。每次正常调用都快照消息列表。
     */
    private static ModelGateway scriptedGateway(List<List<ModelMessage>> inputs) {
        return new ModelGateway() {
            @Override
            public ModelResponse chat(List<ModelMessage> messages,
                                      com.nxch.agent.core.model.ModelOptions options) {
                boolean summarizing = messages.stream()
                        .anyMatch(m -> m.content() != null && m.content().contains("Context Extraction Assistant"));
                if (summarizing) {
                    return ModelResponse.ok(
                            "## SUMMARY\n已查询需求 " + REQ_CODE + "（登录失败重试），状态 DRAFT。",
                            40, 20, "mock");
                }
                inputs.add(List.copyOf(messages));
                boolean hasToolResult = messages.stream()
                        .anyMatch(m -> m.content() != null && m.content().contains("工具结果"));
                if (!hasToolResult) {
                    return ModelResponse.ok(
                            "{\"tool\":\"" + QUERY_TOOL + "\",\"arguments\":{\"size\":20}}",
                            10, 5, "mock");
                }
                return ModelResponse.ok(
                        "{\"tool\":null,\"answer\":\"结论：共 1 条需求 " + REQ_CODE + "（登录失败重试），状态 DRAFT。\"}",
                        30, 10, "mock");
            }
        };
    }

    /** 最终进入模型的上下文（系统提示 + 恢复历史 + 本轮输入 + 工具结果/摘要）必须含关键事实。 */
    private static void assertContextContains(List<List<ModelMessage>> inputs, String fragment) {
        List<ModelMessage> last = inputs.get(inputs.size() - 1);
        String all = last.stream().map(ModelMessage::content)
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(all).contains(fragment);
    }

    /** 测试工具入参：必须是 record，授权包装器据此生成 JSON schema。 */
    public record QueryInput(int page, int size) {
    }

    private ToolRegistry registryWithStubQueryTool() {
        AgentTool<QueryInput, ToolResult> tool = new AgentTool<>() {
            @Override
            public String name() {
                return QUERY_TOOL;
            }

            @Override
            public String description() {
                return "只读查询需求列表（测试桩）。";
            }

            @Override
            public Class<QueryInput> inputType() {
                return QueryInput.class;
            }

            @Override
            public Permission permission() {
                return Permission.READ_ONLY;
            }

            @Override
            public ToolResult invoke(QueryInput input, ToolContext ctx) {
                return new ToolResult(java.util.Map.of("reqCodes", List.of(REQ_CODE)), false,
                        "查询到需求共 1 条：" + REQ_CODE + "（登录失败重试），状态 DRAFT。");
            }
        };
        return new ToolRegistry(List.of(tool));
    }

    @Test
    void agentStatePersistsAcrossTurnsInHarnessMode() {
        List<List<ModelMessage>> inputs = new ArrayList<>();
        AgentScopeDialogueRuntime runtime = new AgentScopeDialogueRuntime(
                scriptedGateway(inputs), registryWithStubQueryTool(), sessionStore, harnessProps(20, 10));

        AgentReply first = runtime.invoke(new AgentRequest("s1", "有哪些需求", List.of(), java.util.Map.of(), 8), context);
        assertThat(first.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(first.text()).contains(REQ_CODE);
        assertContextContains(inputs, REQ_CODE);

        // 第二轮只传本轮输入：AgentState 恢复的工具结果里仍有 REQ 编号，模型能召回
        AgentReply second = runtime.invoke(
                new AgentRequest("s1", "刚才那条需求的状态是什么", List.of(), java.util.Map.of(), 8), context);
        assertThat(second.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(second.text()).contains(REQ_CODE);
        assertContextContains(inputs, "刚才那条需求的状态是什么");
        assertContextContains(inputs, REQ_CODE);

        String state = sessionStore.load("u1", "s1")
                .map(s -> s.attributes().get("harness.agent_state.agent_state"))
                .orElse(null);
        assertThat(state).isNotNull();
        assertThat(AgentState.fromJsonString(state).getContext().size()).isPositive();
    }

    @Test
    void compactionKeepsRecentContextAndSlotRecall() {
        List<List<ModelMessage>> inputs = new ArrayList<>();
        // 3 条触发压缩、保留 2 条：多轮之后旧轮被摘要收敛，关键业务事实仍在
        AgentScopeDialogueRuntime runtime = new AgentScopeDialogueRuntime(
                scriptedGateway(inputs), registryWithStubQueryTool(), sessionStore, harnessProps(3, 2));

        for (int i = 1; i <= 5; i++) {
            AgentReply reply = runtime.invoke(
                    new AgentRequest("s1", "第" + i + "轮：有哪些需求", List.of(), java.util.Map.of(), 8), context);
            assertThat(reply.status()).as("第 %d 轮不应降级", i).isEqualTo(TurnStatus.COMPLETED);
        }
        AgentReply recall = runtime.invoke(
                new AgentRequest("s1", "刚才那条需求的状态是什么", List.of(), java.util.Map.of(), 8), context);
        assertThat(recall.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(recall.text()).contains(REQ_CODE);
        assertContextContains(inputs, REQ_CODE);
        // 压缩确实发生过：持久化 AgentState 的上下文条数应明显少于未压缩的原始消息总量
        String stateJson = sessionStore.load("u1", "s1")
                .map(s -> s.attributes().get("harness.agent_state.agent_state"))
                .orElseThrow();
        AgentState state = AgentState.fromJsonString(stateJson);
        String stateText = state.getContext().stream()
                .map(m -> m.getTextContent() == null ? "" : m.getTextContent())
                .reduce("", (a, b) -> a + "\n" + b);
        assertThat(stateText).contains(REQ_CODE);
        assertThat(state.getContext().size())
                .as("3 条即触发压缩，7 轮对话后上下文应被收敛")
                .isLessThan(20);
    }

    @Test
    void legacyModeFallsBackToReActAgentAssembly() {
        List<List<ModelMessage>> inputs = new ArrayList<>();
        AgentProperties legacy = legacyProps(AgentProperties.testDefaults());
        // 预置一段既有会话历史，验证回滚分支仍能读取旧会话消息
        SessionData existing = SessionData.empty("s1")
                .append(new SessionMessage("user", "旧会话：登录失败如何处理", java.time.Instant.now()))
                .append(new SessionMessage("assistant", "可先检查认证日志与重试策略。", java.time.Instant.now()));
        sessionStore.save("u1", existing);
        AgentScopeDialogueRuntime runtime = new AgentScopeDialogueRuntime(
                scriptedGateway(inputs), registryWithStubQueryTool(), sessionStore, legacy);

        AgentReply first = runtime.invoke(new AgentRequest("s1", "有哪些需求", List.of(), java.util.Map.of(), 8), context);
        assertThat(first.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(first.text()).contains(REQ_CODE);
        // legacy 分支不走 AgentState 落盘
        assertThat(sessionStore.load("u1", "s1")
                .map(s -> s.attributes().containsKey("harness.agent_state.agent_state"))
                .orElse(false)).isFalse();
        // toMessages 重放既有会话历史
        assertContextContains(inputs, "旧会话：登录失败如何处理");

        AgentReply second = runtime.invoke(
                new AgentRequest("s1", "刚才那条需求的状态是什么", List.of(), java.util.Map.of(), 8), context);
        assertThat(second.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(second.text()).contains(REQ_CODE);
        assertContextContains(inputs, "刚才那条需求的状态是什么");
        assertContextContains(inputs, REQ_CODE);
    }

    @Test
    void largeToolResultIsEvictedInsteadOfKeptInContext() {
        // 大结果卸载：超过 maxResultChars 的工具结果只保留预览与 read_file 恢复指引。
        // 测试配置把卸载阈值显式压到 2,000 字符，工具结果约 20k 必触发。
        String filler = "X".repeat(20_000);
        String bigResult = "查询到需求共 1 条：" + REQ_CODE + "，明细：" + filler;
        AgentTool<QueryInput, ToolResult> bigTool = new AgentTool<>() {
            @Override
            public String name() {
                return QUERY_TOOL;
            }

            @Override
            public String description() {
                return "只读查询需求列表（测试桩，返回大结果）。";
            }

            @Override
            public Class<QueryInput> inputType() {
                return QueryInput.class;
            }

            @Override
            public Permission permission() {
                return Permission.READ_ONLY;
            }

            @Override
            public ToolResult invoke(QueryInput input, ToolContext ctx) {
                return new ToolResult(java.util.Map.of("reqCodes", List.of(REQ_CODE)), false, bigResult);
            }
        };
        List<List<ModelMessage>> inputs = new ArrayList<>();
        AgentProperties base = AgentProperties.testDefaults();
        AgentProperties.Harness h = base.harness();
        AgentProperties smallEviction = new AgentProperties(base.env(), base.guard(), base.model(),
                base.session(), dialogueWithoutRdmp(), base.decomposition(),
                new AgentProperties.Harness(h.mode(), h.workspace(), h.planModeEnabled(),
                        h.taskListEnabled(), 20, 10, 2_000,
                        h.sandboxImage(), h.sandboxIsolationScope(), h.sandboxTimeoutSeconds(),
                        h.stateKeyPrefix(), h.snapshotKeyPrefix(), h.executionGuardKeyPrefix(),
                        h.sandboxEnabled(), h.memoryHooksEnabled(), h.distributedEnabled()));
        AgentScopeDialogueRuntime runtime = new AgentScopeDialogueRuntime(
                scriptedGateway(inputs), new ToolRegistry(List.of(bigTool)), sessionStore, smallEviction);

        AgentReply reply = runtime.invoke(new AgentRequest("s1", "有哪些需求", List.of(), java.util.Map.of(), 8), context);
        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);

        String all = inputs.get(inputs.size() - 1).stream().map(ModelMessage::content)
                .reduce("", (a, b) -> a + "\n" + b);
        // 全量结果不应进入模型上下文
        assertThat(all).doesNotContain(filler);
        // 卸载提示与恢复指引应出现（AgentScope 英文原文片段）
        assertThat(all).containsAnyOf("Tool output was too large", "has been saved to");
    }
}
