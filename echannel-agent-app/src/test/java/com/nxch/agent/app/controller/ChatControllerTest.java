package com.nxch.agent.app.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.app.dto.ChatRequest;
import com.nxch.agent.app.dto.ChatResponse;
import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.rdmp.DialogueExchange;
import com.nxch.agent.runtime.rdmp.DialogueSlots;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.conversation.ConversationTurn;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Clarification;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionMessage;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.slf4j.LoggerFactory;

import org.springframework.http.ResponseEntity;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

class ChatControllerTest {

    // 例外说明（add-gateway-observability）：断言日志内容需 logback 具体 Logger 挂 ListAppender
    private final Logger controllerLogger = (Logger) LoggerFactory.getLogger(ChatController.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    /** 同步入口只依赖编排器：测试先装配不需要 Spring 的编排器再交给入口。 */
    private static ChatController controllerOf(AgentRuntime runtime, SessionStore sessionStore,
                                              ConversationHistoryStore history) {
        return new ChatController(new ChatTurnOrchestrator(runtime, sessionStore,
                AgentProperties.defaults(), history, new DefaultMasker()));
    }

    @AfterEach
    void tearDown() {
        controllerLogger.detachAppender(appender);
        appender.stop();
        TraceContext.clear();
    }

    @Test
    void 同步入口留下含traceId与幂等标志的INFO且响应不变() {
        appender.start();
        controllerLogger.addAppender(appender);
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        SessionStore sessionStore = Mockito.mock(SessionStore.class);
        Mockito.when(sessionStore.load(any())).thenReturn(Optional.empty());
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class)))
                .thenReturn(new AgentReply("t1", "已执行查询。", List.of(), Confidence.MEDIUM, List.of(),
                        Usage.unavailable(), false, null));
        ChatController controller = controllerOf(runtime, sessionStore,
                Mockito.mock(ConversationHistoryStore.class));

        TraceContext.set("trace-1", "task-1", "web-console");
        ApiResponse<ChatResponse> response = controller.chat(
                new ChatRequest("s1", "帮我查一下最近的需求", List.of(), 8), "task-1");

        assertThat(response.code()).isZero();
        assertThat(response.data().text()).isEqualTo("已执行查询。");
        List<ILoggingEvent> hits = appender.list.stream()
                .filter(e -> e.getLevel() == Level.INFO && e.getFormattedMessage().startsWith("chat.sync"))
                .toList();
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).getFormattedMessage())
                .contains("traceId=trace-1", "sessionId=s1", "idempotent=true", "status=COMPLETED", "costMs=")
                .doesNotContain("帮我查一下最近的需求");
    }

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
                    .withField("rdmp_requirement_create", "title", "登录失败重试", DialogueSlots.SOURCE_USER));
            return new AgentReply("t1", "已记录标题", List.of(), Confidence.LOW, List.of(),
                    Usage.unavailable(), false, null);
        }).when(runtime).invoke(any(AgentRequest.class), any(ToolContext.class));

        ChatController controller = controllerOf(runtime, sessionStore,
                Mockito.mock(ConversationHistoryStore.class));
        ApiResponse<ChatResponse> response = controller.chat(
                new ChatRequest("s1", "新建一个需求，标题：登录失败重试", List.of(), 8));

        assertThat(response.code()).isZero();
        ArgumentCaptor<SessionData> saved = ArgumentCaptor.forClass(SessionData.class);
        Mockito.verify(sessionStore).save(Mockito.anyString(), saved.capture());
        DialogueSlots slots = DialogueSlots.fromJson(saved.getValue().attributes().get(DialogueSlots.SESSION_ATTRIBUTE));
        assertThat(slots.activeTool()).isEqualTo("rdmp_requirement_create");
        assertThat(slots.value("rdmp_requirement_create", "title")).isEqualTo("登录失败重试");
        assertThat(saved.getValue().messages()).extracting(m -> m.role()).containsExactly("user", "assistant");
        Mockito.verify(runtime, Mockito.times(1)).invoke(any(AgentRequest.class), any(ToolContext.class));
    }

    @Test
    void unexpectedErrorReturnsReadableMessageWithTraceId() {        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<ApiResponse<Void>> response =
                handler.handleUnexpected(new IllegalStateException("NullPointerException at Foo.bar"));

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().message()).contains("稍后重试").doesNotContain("Exception", "IllegalState");
        assertThat(response.getBody().traceId()).isNotNull();
    }

    @Test
    void toolDeniedReturnsAuthorizationHintWithoutInternalCode() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();

        ResponseEntity<ApiResponse<Void>> response = handler.handleToolDenied(
                new ToolNotAllowedException("rdmp_requirement_create", "写操作须显式授权"));

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getBody().message()).contains("需要先授权").doesNotContain("ToolNotAllowed", "rdmp_");
    }

    private ChatResponse chatWith(AgentReply reply) {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        SessionStore sessionStore = Mockito.mock(SessionStore.class);
        Mockito.when(sessionStore.load(any())).thenReturn(Optional.empty());
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class))).thenReturn(reply);
        ChatController controller = controllerOf(runtime, sessionStore,
                Mockito.mock(ConversationHistoryStore.class));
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

    @Test
    void historyWriteFailureDoesNotChangeChatResponse() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        SessionStore sessionStore = Mockito.mock(SessionStore.class);
        ConversationHistoryStore history = Mockito.mock(ConversationHistoryStore.class);
        Mockito.when(sessionStore.load("s1")).thenReturn(Optional.empty());
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class)))
                .thenReturn(new AgentReply("t1", "已执行查询。", List.of(), Confidence.MEDIUM, List.of(),
                        Usage.unavailable(), false, null));
        Mockito.doThrow(new IllegalStateException("历史存储不可用"))
                .when(history).appendTurn(any(), any(), any());

        ChatController controller = controllerOf(runtime, sessionStore, history);
        ApiResponse<ChatResponse> response = controller.chat(
                new ChatRequest("s1", "帮我查一下最近的需求", List.of(), 8));

        assertThat(response.code()).isZero();
        assertThat(response.data().text()).isEqualTo("已执行查询。");
        assertThat(response.data().sessionId()).isEqualTo("s1");
    }

    @Test
    void expiredSessionIsRestoredFromHistoryBeforeRuntime() {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        SessionStore sessionStore = Mockito.mock(SessionStore.class);
        ConversationHistoryStore history = Mockito.mock(ConversationHistoryStore.class);
        Mockito.when(sessionStore.load("s2")).thenReturn(Optional.empty());
        Mockito.when(history.recentMessages("web-console", "s2", 20)).thenReturn(List.of(
                SessionMessage.of("user", "上一问：最近的需求"),
                SessionMessage.of("assistant", "上一答：共 2 条")));
        Mockito.when(history.recentSlots("web-console", "s2"))
                .thenReturn(Optional.of("{\"tool\":\"rdmp_requirement_query\"}"));
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class)))
                .thenReturn(new AgentReply("t1", "第二条是登录重试。", List.of(), Confidence.MEDIUM, List.of(),
                        Usage.unavailable(), false, null));

        ChatController controller = controllerOf(runtime, sessionStore, history);
        TraceContext.set("trace-1", "task-1", "web-console");
        ApiResponse<ChatResponse> response;
        try {
            response = controller.chat(new ChatRequest("s2", "那第二条呢", List.of(), 8));
        } finally {
            TraceContext.clear();
        }

        assertThat(response.code()).isZero();
        ArgumentCaptor<SessionData> saved = ArgumentCaptor.forClass(SessionData.class);
        Mockito.verify(sessionStore, Mockito.times(2)).save(Mockito.anyString(), saved.capture());

        SessionData restored = saved.getAllValues().get(0);
        assertThat(restored.sessionId()).isEqualTo("s2");
        assertThat(restored.messages()).extracting(SessionMessage::content)
                .containsExactly("上一问：最近的需求", "上一答：共 2 条");
        assertThat(restored.attributes())
                .containsEntry(DialogueSlots.SESSION_ATTRIBUTE, "{\"tool\":\"rdmp_requirement_query\"}");

        SessionData afterTurn = saved.getAllValues().get(1);
        assertThat(afterTurn.messages()).extracting(SessionMessage::content)
                .containsExactly("上一问：最近的需求", "上一答：共 2 条", "那第二条呢", "第二条是登录重试。");

        ArgumentCaptor<ConversationTurn> turn = ArgumentCaptor.forClass(ConversationTurn.class);
        Mockito.verify(history).appendTurn(Mockito.eq("web-console"), Mockito.eq("s2"), turn.capture());
        assertThat(turn.getValue().user()).isEqualTo("那第二条呢");
        assertThat(turn.getValue().assistant().text()).isEqualTo("第二条是登录重试。");
    }
}
