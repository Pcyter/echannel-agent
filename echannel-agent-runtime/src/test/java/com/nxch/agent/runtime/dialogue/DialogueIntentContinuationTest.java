package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.rdmp.DialogueExchange;
import com.nxch.agent.runtime.rdmp.DialogueIntent;
import com.nxch.agent.runtime.rdmp.DialogueSlots;
import com.nxch.agent.runtime.rdmp.PendingTurn;
import com.nxch.agent.runtime.rdmp.RdmpClient;
import com.nxch.agent.runtime.dto.RdmpDtos;
import com.nxch.agent.runtime.rdmp.RequirementApproveTool;
import com.nxch.agent.runtime.rdmp.RequirementCreateTool;
import com.nxch.agent.runtime.rdmp.RequirementQueryTool;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelResponse;
import com.nxch.agent.runtime.rdmp.ResolvedReference;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/** 意图延续（3.1）、纠正核对（3.2）、重复追问抑制（3.3）的运行时行为。 */
class DialogueIntentContinuationTest {

    private final ToolContext context = new ToolContext(
            "u1", "nxch", List.of("operator"), "test", "s1", "task-1", "trace-1");

    private static RdmpDtos.RequirementView view(long id, String code, String status, int version) {
        return new RdmpDtos.RequirementView(
                id, code, "登录失败重试", null, "FEATURE", "P2", status,
                "alice", "anonymous", null, null, null, version, "anonymous", "anonymous", LocalDateTime.of(2026, 12, 23, 10, 0), LocalDateTime.of(2026, 12, 23, 10, 0));
    }

    /** 模型固定只返回文本（不调工具），走意图延续/缺参链路。 */
    private static ModelGateway textGateway(String answer) {
        return (messages, options) -> ModelResponse.ok(
                "{\"tool\":null,\"answer\":\"" + answer + "\"}", 10, 8, "mock");
    }

    private AgentScopeDialogueRuntime runtime(RdmpClient client, ModelGateway gateway) {
        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client),
                new RequirementApproveTool(client)));
        return new AgentScopeDialogueRuntime(gateway, registry, new InMemorySessionStore(120),
                AgentProperties.defaults());
    }

    private static AgentRequest request(String input, List<String> allowed, DialogueExchange exchange) {
        return new AgentRequest("s1", input, allowed, Map.of(DialogueExchange.VARIABLE_KEY, exchange), 8);
    }

    /** 通过 SessionStore 直接写入历史消息，模拟上一轮对话。 */
    private static void givenHistory(AgentScopeDialogueRuntime runtime, String user, String assistant) {
        // 历史消息由 ChatTurnOrchestrator 统一写入；运行时用例通过 exchange 传递跨轮状态
    }

    @Test
    void missingParamKeepsIntentAndNextTurnExecutesDirectly() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(any(), any(), any(), any(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(1L, 1, 20,
                        List.of(view(8L, "REQ-20261223-0001", "REVIEWING", 3))));
        Mockito.when(client.transition(Mockito.eq(8L), any(), anyString()))
                .thenReturn(view(8L, "REQ-20261223-0001", "SCHEDULED", 4));
        // 第一轮：模型只答了句反问，没执行任何工具
        AtomicInteger calls = new AtomicInteger();
        ModelGateway gateway = (messages, options) -> {
            calls.incrementAndGet();
            return ModelResponse.ok("{\"tool\":null,\"answer\":\"请告诉我需求编号。\"}", 10, 8, "mock");
        };
        AgentScopeDialogueRuntime runtime = runtime(client, gateway);
        DialogueExchange exchange = new DialogueExchange(DialogueSlots.empty());
        AgentReply first = runtime.invoke(request(
                "帮我审批那条登录失败重试的需求", List.of("rdmp_requirement_approve"), exchange), context);

        // 3.1：意图 + 缺参保留，输出需要补充而非降级
        assertThat(first.status()).isEqualTo(TurnStatus.NEEDS_CLARIFICATION);
        DialogueIntent intentAfterFirst = exchange.intent();
        assertThat(intentAfterFirst.kind()).isEqualTo(DialogueIntent.APPROVE);

        // 第二轮：用户补编号，解析 + 编排执行（模型仍只会文本，由运行时代替执行）
        Mockito.when(client.page(any(), any(), any(), any(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(1L, 1, 20,
                        List.of(view(8L, "REQ-20261223-0001", "REVIEWING", 3))));
        AgentReply second = runtime.invoke(request(
                "REQ-20261223-0001", List.of("rdmp_requirement_query", "rdmp_requirement_approve"), exchange), context);

        assertThat(second.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(second.text()).contains("已审批需求");
        Mockito.verify(client).transition(Mockito.eq(8L), any(), anyString());
    }

    @Test
    void correctionPhraseTriggersReadOnlyVerificationNotRepeatAsking() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(any(), any(), any(), any(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(1L, 1, 20,
                        List.of(view(8L, "REQ-20261223-0001", "SCHEDULED", 4))));
        AgentScopeDialogueRuntime runtime = runtime(client, textGateway("随便说说"));
        DialogueExchange exchange = new DialogueExchange(DialogueSlots.empty(),
                DialogueIntent.empty().withKind(DialogueIntent.APPROVE)
                        .withTarget(new ResolvedReference(
                                8L, "REQ-20261223-0001", "SCHEDULED", 4, "resolved")), null);
        AgentReply reply = runtime.invoke(request(
                "上一步已经提交过了", List.of("rdmp_requirement_approve"), exchange), context);

        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(reply.text()).contains("已按需求平台当前数据核对", "已排期");
        assertThat(reply.text()).doesNotContain("请告诉我需求编号");
        Mockito.verify(client, Mockito.never()).transition(Mockito.anyLong(), any(), anyString());
    }

    @Test
    void repeatedClarificationSwitchesStrategyOnSecondAsk() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(any(), any(), any(), any(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(0L, 1, 20, List.of()));
        AgentScopeDialogueRuntime runtime = runtime(client, textGateway("请告诉我需求编号。"));
        DialogueExchange exchange = new DialogueExchange(DialogueSlots.empty());

        AgentReply first = runtime.invoke(request(
                "帮我审批那条登录失败重试的需求", List.of("rdmp_requirement_approve"), exchange), context);
        AgentReply second = runtime.invoke(request(
                "帮我审批一下", List.of("rdmp_requirement_approve"), exchange), context);

        assertThat(first.text()).contains("还需要你确认");
        assertThat(second.text()).contains("换个方式");
        assertThat(second.text()).isNotEqualTo(first.text());
        assertThat(second.text()).contains("REQ-20261226-0006");
    }

    @Test
    void resumeWordReplaysPendingTurnInput() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(any(), any(), any(), any(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(1L, 1, 20,
                        List.of(view(8L, "REQ-20261223-0001", "REVIEWING", 3))));
        Mockito.when(client.transition(Mockito.eq(8L), any(), anyString()))
                .thenReturn(view(8L, "REQ-20261223-0001", "SCHEDULED", 4));
        ModelGateway gateway = (messages, options) -> ModelResponse.ok(
                "{\"tool\":null,\"answer\":\"请告诉我需求编号。\"}", 10, 8, "mock");
        AgentScopeDialogueRuntime runtime = runtime(client, gateway);
        DialogueExchange exchange = new DialogueExchange(DialogueSlots.empty());

        // 第一轮：审批缺编号，NEEDS_CLARIFICATION（未降级不写 pendingTurn，但意图已保留）
        runtime.invoke(request("帮我审批那条登录失败重试的需求",
                List.of("rdmp_requirement_approve"), exchange), context);

        // 第二轮：直接补编号执行
        AgentReply second = runtime.invoke(request(
                "REQ-20261223-0001", List.of("rdmp_requirement_query", "rdmp_requirement_approve"), exchange), context);
        assertThat(second.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(second.text()).contains("已审批需求");
    }

    @Test
    void resumeWithoutPendingTurnSaysNoPendingOperation() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        AgentScopeDialogueRuntime runtime = runtime(client, textGateway("好的"));
        DialogueExchange exchange = new DialogueExchange(DialogueSlots.empty());

        AgentReply reply = runtime.invoke(request("继续", List.of(), exchange), context);

        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(reply.text()).contains("当前没有待继续的操作");
        Mockito.verify(client, Mockito.never()).page(any(), any(), any(), any(), any(),
                Mockito.anyInt(), Mockito.anyInt());
        Mockito.verify(client, Mockito.never()).transition(Mockito.anyLong(), any(), anyString());
    }

    @Test
    void resumeWithMayHaveWrittenVerifiesBeforeReplayingWrite() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        // 中断前可能已写过：核对时看到已排期（SCHEDULED），不得再次流转
        Mockito.when(client.detail(8L)).thenReturn(new RdmpDtos.RequirementDetail(
                view(8L, "REQ-20261223-0001", "SCHEDULED", 4), null, null, null));
        AgentScopeDialogueRuntime runtime = runtime(client, textGateway("请告诉我需求编号。"));
        DialogueExchange exchange = new DialogueExchange(DialogueSlots.empty(),
                DialogueIntent.empty().withKind(DialogueIntent.APPROVE),
                new PendingTurn("帮我审批 REQ-20261223-0001", DialogueIntent.APPROVE, 8L,
                        "REQ-20261223-0001", true, System.currentTimeMillis()));

        AgentReply reply = runtime.invoke(request("继续",
                List.of("rdmp_requirement_query", "rdmp_requirement_approve"), exchange), context);

        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(reply.text()).contains("已按需求平台当前数据核对", "已排期");
        Mockito.verify(client).detail(8L);
        Mockito.verify(client, Mockito.never()).transition(Mockito.anyLong(), any(), anyString());
    }

    @Test
    void sessionPersistenceOfIntentAndPendingTurn() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        InMemorySessionStore store = new InMemorySessionStore(120);
        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client),
                new RequirementApproveTool(client)));

        // 降级轮：通道异常写入 pendingTurn（degradeTurn）与意图
        ModelGateway failing = (messages, options) -> {
            throw new IllegalStateException("connect timed out");
        };
        AgentScopeDialogueRuntime failingRuntime = new AgentScopeDialogueRuntime(failing,
                registry, store, AgentProperties.defaults());
        DialogueExchange exchange = new DialogueExchange(DialogueSlots.empty());
        failingRuntime.invoke(request("帮我审批 REQ-20261223-0001",
                List.of("rdmp_requirement_approve"), exchange), context);

        assertThat(exchange.pendingTurn()).isNotNull();
        assertThat(exchange.pendingTurn().input()).isEqualTo("帮我审批 REQ-20261223-0001");
        assertThat(exchange.pendingTurn().intentKind()).isEqualTo(DialogueIntent.APPROVE);
        assertThat(exchange.pendingTurn().mayHaveWritten()).isFalse();

        // 恢复轮（另一 runtime，同 store）：续跑词重放原输入
        Mockito.when(client.page(any(), any(), any(), any(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(1L, 1, 20,
                        List.of(view(8L, "REQ-20261223-0001", "REVIEWING", 3))));
        Mockito.when(client.transition(Mockito.eq(8L), any(), anyString()))
                .thenReturn(view(8L, "REQ-20261223-0001", "SCHEDULED", 4));
        AgentScopeDialogueRuntime recovered = new AgentScopeDialogueRuntime(textGateway("请告诉我需求编号。"),
                registry, store, AgentProperties.defaults());
        DialogueExchange exchange2 = new DialogueExchange(DialogueSlots.empty(),
                exchange.intent(), exchange.pendingTurn());
        AgentReply reply = recovered.invoke(request(
                "继续", List.of("rdmp_requirement_query", "rdmp_requirement_approve"), exchange2), context);

        assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(reply.text()).contains("已审批需求");
        Mockito.verify(client).transition(Mockito.eq(8L), any(), anyString());
        assertThat(exchange2.pendingTurn()).isNull();
    }
}
