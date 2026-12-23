package com.nxch.agent.app.web;

import com.nxch.agent.app.config.AgentProperties;
import com.nxch.agent.app.rdmp.DialogueExchange;
import com.nxch.agent.app.rdmp.DialogueSlots;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Clarification;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

class ChatControllerTest {

    @Test
    void writesSlotSnapshotBackToSessionAfterRuntimeUpdatesExchange() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        SessionStore sessionStore = Mockito.mock(SessionStore.class);
        Mockito.when(sessionStore.load("s1")).thenReturn(Optional.empty());
        Mockito.doAnswer(invocation -> {
            AgentRequest request = invocation.getArgument(0);
            DialogueExchange exchange = (DialogueExchange) request.variables().get(DialogueExchange.VARIABLE_KEY);
            exchange.updateSlots(exchange.slots()
                    .withTool("rdmp_requirement_create")
                    .withField("title", "登录失败重试", DialogueSlots.SOURCE_USER));
            return new AgentReply("t1", "已记录标题", List.of(), Confidence.LOW, List.of(),
                    Usage.unavailable(), false, null);
        }).when(runtime).invoke(any(AgentRequest.class), any(ToolContext.class));

        ChatController controller = new ChatController(runtime, sessionStore, new AgentProperties());
        ApiResponse<ChatResponse> response = controller.chat(
                new ChatRequest("s1", "新建一个需求，标题：登录失败重试", List.of(), 8));

        assertThat(response.code()).isZero();
        ArgumentCaptor<SessionData> saved = ArgumentCaptor.forClass(SessionData.class);
        Mockito.verify(sessionStore).save(saved.capture());
        DialogueSlots slots = DialogueSlots.fromJson(saved.getValue().attributes().get(DialogueSlots.SESSION_ATTRIBUTE));
        assertThat(slots.tool()).isEqualTo("rdmp_requirement_create");
        assertThat(slots.value("title")).isEqualTo("登录失败重试");
        assertThat(saved.getValue().messages()).extracting(m -> m.role()).containsExactly("user", "assistant");
        Mockito.verify(runtime, Mockito.times(1)).invoke(any(AgentRequest.class), any(ToolContext.class));
    }

    @Test
    void unexpectedErrorReturnsReadableMessageWithTraceId() {        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        org.springframework.http.ResponseEntity<ApiResponse<Void>> response =
                handler.handleUnexpected(new IllegalStateException("NullPointerException at Foo.bar"));

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).contains("稍后重试").doesNotContain("Exception", "IllegalState");
        assertThat(response.getBody().traceId()).isNotNull();
    }

    @Test
    void toolDeniedReturnsAuthorizationHintWithoutInternalCode() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        org.springframework.http.ResponseEntity<ApiResponse<Void>> response = handler.handleToolDenied(
                new com.nxch.agent.core.tool.ToolNotAllowedException("rdmp_requirement_create", "写操作须显式授权"));

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getBody().message()).contains("需要先授权").doesNotContain("ToolNotAllowed", "rdmp_");
    }

    private ChatResponse chatWith(AgentReply reply) {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        SessionStore sessionStore = Mockito.mock(SessionStore.class);
        Mockito.when(sessionStore.load(any())).thenReturn(Optional.empty());
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class))).thenReturn(reply);
        ChatController controller = new ChatController(runtime, sessionStore, new AgentProperties());
        return controller.chat(new ChatRequest("s1", "帮我建一条需求", List.of(), 8)).data();
    }

    @Test
    void clarificationPhaseIsPassedThrough() {
        AgentReply reply = new AgentReply("t1", "还需要你确认：需求标题。", List.of(), Confidence.LOW, List.of(),
                Usage.unavailable(), false, null, TurnStatus.NEEDS_CLARIFICATION,
                List.of("理解你的需求", "需要确认需求标题"),
                new Clarification(List.of("需求标题"), "请补充需求标题，我再继续。"));

        ChatResponse response = chatWith(reply);

        assertThat(response.status()).isEqualTo(TurnStatus.NEEDS_CLARIFICATION);
        assertThat(response.steps()).containsExactly("理解你的需求", "需要确认需求标题");
        assertThat(response.clarification().fields()).containsExactly("需求标题");
        assertThat(response.degraded()).isFalse();
        assertThat(response.sessionId()).isEqualTo("s1");
    }

    @Test
    void legacyFieldsKeepTheirMeaningAndNewFieldsMayBeAbsent() {
        AgentReply reply = new AgentReply("t1", "已执行查询。", List.of(), Confidence.MEDIUM, List.of(),
                Usage.unavailable(), false, null);

        ChatResponse response = chatWith(reply);

        assertThat(response.taskId()).isEqualTo("t1");
        assertThat(response.text()).isEqualTo("已执行查询。");
        assertThat(response.confidence()).isEqualTo(Confidence.MEDIUM);
        assertThat(response.usage()).isEqualTo(Usage.unavailable());
        assertThat(response.degradeReason()).isNull();
        assertThat(response.status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(response.steps()).isEmpty();
        assertThat(response.clarification()).isNull();
    }

    @Test
    void degradedReplyMapsToDegradedStatus() {
        AgentReply reply = new AgentReply("t1", "助手暂时无法连接模型服务，请稍后重试。", List.of(), Confidence.LOW,
                List.of(), Usage.unavailable(), true, "模型服务不可用");

        ChatResponse response = chatWith(reply);

        assertThat(response.degraded()).isTrue();
        assertThat(response.status()).isEqualTo(TurnStatus.DEGRADED);
        assertThat(response.degradeReason()).isEqualTo("模型服务不可用");
    }
}
