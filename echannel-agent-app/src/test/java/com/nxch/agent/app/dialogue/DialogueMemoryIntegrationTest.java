package com.nxch.agent.app.dialogue;

import com.nxch.agent.app.dto.ChatRequest;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.dialogue.AgentScopeDialogueRuntime;
import com.nxch.agent.runtime.rdmp.RdmpClient;
import com.nxch.agent.runtime.dto.RdmpDtos;
import com.nxch.agent.runtime.rdmp.RequirementApproveTool;
import com.nxch.agent.runtime.rdmp.RequirementCreateTool;
import com.nxch.agent.runtime.rdmp.RequirementQueryTool;
import com.nxch.agent.app.controller.ChatController;
import com.nxch.agent.app.controller.ChatTurnOrchestrator;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelMessage;
import com.nxch.agent.core.model.ModelResponse;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/**
 * 三轮对话：只追问必需字段 → 授权后创建 → 追问上一轮结果。
 * 断言的是用户可见行为（自然回答、只问标题、写操作需授权、无模板措辞），不绑定内部实现。
 */
class DialogueMemoryIntegrationTest {

    private static RdmpDtos.RequirementView requirement(String code) {
        return new RdmpDtos.RequirementView(8L, code, "登录失败重试", null, "FEATURE", "P2", "DRAFT",
                "alice", "anonymous", null, null, null, 1, "anonymous", "anonymous", LocalDateTime.of(2026, 12, 23, 10, 0), LocalDateTime.of(2026, 12, 23, 10, 0));
    }

    @Test
    void threeTurnDialogueAsksOnlyTitleThenCreatesThenRecallsResult() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(client.create(any(), anyString())).thenReturn(requirement("REQ-20261223-0001"));

        Mockito.when(gateway.chat(any(), any())).thenAnswer(invocation -> {
            List<ModelMessage> messages = invocation.getArgument(0);
            String lastUser = messages.stream()
                    .filter(m -> "user".equals(m.role()))
                    .reduce((a, b) -> b)
                    .map(ModelMessage::content)
                    .orElse("");
            if (lastUser.contains("帮我建一条需求")) {
                // 用户只说「建一条需求」：模型先调创建工具但没给标题 -> 工具报错 -> 只追问标题
                return ModelResponse.ok("""
                        {"tool":"rdmp_requirement_create","arguments":{"description":"登录相关问题"},"reason":"用户要建需求"}
                        """, 60, 20, "test");
            }
            if (lastUser.contains("标题")) {
                return ModelResponse.ok("""
                        {"tool":"rdmp_requirement_create","arguments":{"title":"登录失败重试","description":"登录相关问题"},"reason":"用户给了标题"}
                        """, 70, 25, "test");
            }
            return ModelResponse.ok("""
                    {"tool":null,"answer":"刚才新增的是 REQ-20261223-0001，当前状态是 DRAFT。"}
                    """, 40, 10, "test");
        });
        Mockito.when(gateway.streamChat(any(), any(), any()))
                .thenAnswer(inv -> gateway.chat(inv.getArgument(0), inv.getArgument(1)));

        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client), new RequirementApproveTool(client)));
        InMemorySessionStore store = new InMemorySessionStore(120);
        AgentRuntime runtime = new AgentScopeDialogueRuntime(gateway, registry, store, AgentProperties.testDefaults());
        ChatController controller = new ChatController(new ChatTurnOrchestrator(runtime, store,
                AgentProperties.testDefaults(),
                Mockito.mock(ConversationHistoryStore.class),
                new DefaultMasker()));

        var turn1 = controller.chat(new ChatRequest("s", "帮我建一条需求",
                List.of("rdmp_requirement_create"), 8)).data();
        assertThat(turn1.text()).contains("需求标题", "本次未执行任何写入")
                .doesNotContain("title", "ToolException", "必填字段:");
        assertThat(turn1.status()).isEqualTo(TurnStatus.NEEDS_CLARIFICATION);
        assertThat(turn1.clarification().fields()).contains("需求标题");
        Mockito.verify(client, Mockito.never()).create(any(), anyString());

        var turn2 = controller.chat(new ChatRequest("s", "标题：登录失败重试",
                List.of("rdmp_requirement_create"), 8)).data();
        assertThat(turn2.text()).contains("结论：", "REQ-20261223-0001");
        assertThat(turn2.status()).isEqualTo(TurnStatus.COMPLETED);
        Mockito.verify(client, Mockito.times(1)).create(any(), anyString());

        var turn3 = controller.chat(new ChatRequest("s", "刚才那个需求提交过了吗",
                List.of("rdmp_requirement_create"), 8)).data();
        assertThat(turn3.text()).contains("REQ-20261223-0001")
                .doesNotContain("无法判断意图", "思考轮次");
        assertThat(turn3.degraded()).isFalse();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ModelMessage>> captor = ArgumentCaptor.forClass(List.class);
        Mockito.verify(gateway, Mockito.atLeast(3)).chat(captor.capture(), any());
        // Harness 模式下历史由 AgentState 恢复，且压缩/维护调用也会经过同一网关；
        // 在全部模型调用中确认创建结果（标题/编号）曾进入上下文即可。
        assertThat(captor.getAllValues().stream()
                .flatMap(List::stream)
                .map(ModelMessage::content)
                .toList())
                .anySatisfy(content -> assertThat(content).contains("登录失败重试"))
                .anySatisfy(content -> assertThat(content).contains("REQ-20261223-0001"));
    }

    @Test
    void titleWithCommasAndDelegatedDescriptionCreatesWithoutReaskingTitle() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        String title = "引进OCR签证识别，实现线上预售功能";
        Mockito.when(client.create(any(), anyString())).thenReturn(requirement("REQ-20261231-0020"));

        Mockito.when(gateway.chat(any(), any())).thenAnswer(invocation -> {
            List<ModelMessage> messages = invocation.getArgument(0);
            String lastUser = messages.stream()
                    .filter(m -> "user".equals(m.role()))
                    .reduce((a, b) -> b)
                    .map(ModelMessage::content)
                    .orElse("");
            if (lastUser.contains("帮我建一条需求")) {
                return ModelResponse.ok("""
                        {"tool":"rdmp_requirement_create","arguments":{},"reason":"用户要建需求"}
                        """, 60, 20, "test");
            }
            if (lastUser.contains("引进OCR")) {
                // 用户说「描述你来写」：模型只传标题，描述由工具侧/模型兜底生成，不得再追问标题或描述
                return ModelResponse.ok("""
                        {"tool":"rdmp_requirement_create","arguments":{"title":"引进OCR签证识别，实现线上预售功能"},"reason":"用户给了标题"}
                        """, 70, 25, "test");
            }
            return ModelResponse.ok("""
                    {"tool":null,"answer":"刚才新增的是 REQ-20261231-0020，当前状态是 DRAFT。"}
                    """, 40, 10, "test");
        });
        Mockito.when(gateway.streamChat(any(), any(), any()))
                .thenAnswer(inv -> gateway.chat(inv.getArgument(0), inv.getArgument(1)));

        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client), new RequirementApproveTool(client)));
        InMemorySessionStore store = new InMemorySessionStore(120);
        AgentRuntime runtime = new AgentScopeDialogueRuntime(gateway, registry, store, AgentProperties.testDefaults());
        ChatController controller = new ChatController(new ChatTurnOrchestrator(runtime, store,
                AgentProperties.testDefaults(),
                Mockito.mock(ConversationHistoryStore.class),
                new DefaultMasker()));

        var turn1 = controller.chat(new ChatRequest("s2", "帮我建一条需求",
                List.of("rdmp_requirement_create"), 8)).data();
        assertThat(turn1.status()).isEqualTo(TurnStatus.NEEDS_CLARIFICATION);
        assertThat(turn1.clarification().fields()).contains("需求标题");
        Mockito.verify(client, Mockito.never()).create(any(), anyString());

        var turn2 = controller.chat(new ChatRequest("s2",
                "需求标题：引进OCR签证识别，实现线上预售功能，描述你来写",
                List.of("rdmp_requirement_create"), 8)).data();
        assertThat(turn2.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(turn2.text()).contains("REQ-20261231-0020", "需求标题=引进OCR签证识别，实现线上预售功能")
                .doesNotContain("还需要你确认", "还是要确认", "需求描述");

        ArgumentCaptor<RdmpDtos.CreateRequirementRequest> body =
                ArgumentCaptor.forClass(RdmpDtos.CreateRequirementRequest.class);
        Mockito.verify(client, Mockito.times(1)).create(body.capture(), anyString());
        assertThat(body.getValue().title()).isEqualTo(title);
        assertThat(body.getValue().description()).isNotBlank();

        var turn3 = controller.chat(new ChatRequest("s2", "刚才那个需求提交过了吗",
                List.of("rdmp_requirement_create"), 8)).data();
        assertThat(turn3.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(turn3.text()).contains("REQ-20261231-0020")
                .doesNotContain("需求标题", "还是要确认");
    }
}

