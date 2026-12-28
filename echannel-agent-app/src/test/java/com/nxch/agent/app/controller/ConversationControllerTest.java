package com.nxch.agent.app.controller;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.core.conversation.AssistantSnapshot;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.conversation.ConversationNotFoundException;
import com.nxch.agent.core.conversation.ConversationPage;
import com.nxch.agent.core.conversation.ConversationSummary;
import com.nxch.agent.core.conversation.ConversationTurn;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.runtime.Clarification;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.TurnStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ConversationControllerTest {

    private ConversationHistoryStore history;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        history = Mockito.mock(ConversationHistoryStore.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new ConversationController(history))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        TraceContext.set("trace-1", "task-1", "web-console");
    }

    @AfterEach
    void tearDown() {
        TraceContext.clear();
    }

    @Test
    void listReturnsSummariesInOrder() throws Exception {
        when(history.page("web-console", 20, null)).thenReturn(new ConversationPage(List.of(
                new ConversationSummary("s1", "渠道酬金对账", 1000L, 2000L, 3, "结论：已核对")), true, 2000L));

        mockMvc.perform(get("/api/v1/conversations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.available").value(true))
                .andExpect(jsonPath("$.data.items[0].sessionId").value("s1"))
                .andExpect(jsonPath("$.data.items[0].title").value("渠道酬金对账"))
                .andExpect(jsonPath("$.data.items[0].turnCount").value(3))
                .andExpect(jsonPath("$.data.nextBefore").value(2000));
    }

    @Test
    void listDegradesToUnavailableWithoutError() throws Exception {
        when(history.page("web-console", 20, null)).thenReturn(ConversationPage.unavailable());

        mockMvc.perform(get("/api/v1/conversations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.available").value(false))
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    void detailRestoresStructuredAssistantFields() throws Exception {
        when(history.summary("web-console", "s1")).thenReturn(Optional.of(
                new ConversationSummary("s1", "渠道酬金对账", 1000L, 2000L, 1, "还需要确认")));
        when(history.load("web-console", "s1")).thenReturn(List.of(new ConversationTurn(1500L, "帮我建一条需求",
                new AssistantSnapshot("还需要你确认：需求标题。", TurnStatus.NEEDS_CLARIFICATION, Confidence.LOW,
                        List.of("理解你的需求", "需要确认需求标题"), List.of(), List.of(),
                        new Clarification(List.of("需求标题"), "请补充需求标题，我再继续。"), false, null),
                "{\"tool\":\"rdmp_requirement_create\"}")));

        mockMvc.perform(get("/api/v1/conversations/s1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("渠道酬金对账"))
                .andExpect(jsonPath("$.data.turns[0].user").value("帮我建一条需求"))
                .andExpect(jsonPath("$.data.turns[0].assistant.status").value("NEEDS_CLARIFICATION"))
                .andExpect(jsonPath("$.data.turns[0].assistant.confidence").value("LOW"))
                .andExpect(jsonPath("$.data.turns[0].assistant.steps[1]").value("需要确认需求标题"))
                .andExpect(jsonPath("$.data.turns[0].assistant.clarification.fields[0]").value("需求标题"))
                .andExpect(jsonPath("$.data.turns[0].slots").doesNotExist());
    }

    @Test
    void missingSessionReturnsReadableNotFound() throws Exception {
        when(history.summary("web-console", "gone")).thenReturn(Optional.empty());

        mockMvc.perform(get("/api/v1/conversations/gone"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.message").value(containsString("会话不存在")))
                .andExpect(content().string(not(containsString("ConversationNotFoundException"))))
                .andExpect(content().string(not(containsString("nxch:agent"))));
    }

    @Test
    void renameReturnsUpdatedTitle() throws Exception {
        when(history.rename("web-console", "s1", "渠道酬金对账")).thenReturn(
                new ConversationSummary("s1", "渠道酬金对账", 1000L, 2000L, 3, "结论：已核对"));

        mockMvc.perform(patch("/api/v1/conversations/s1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"渠道酬金对账\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("渠道酬金对账"));
    }

    @Test
    void blankTitleIsRejectedWithReadableMessage() throws Exception {
        when(history.rename(eq("web-console"), eq("s1"), any()))
                .thenThrow(new IllegalArgumentException("标题不能为空"));

        mockMvc.perform(patch("/api/v1/conversations/s1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("标题不能为空"));
    }

    @Test
    void 空标题400留下含会话标识的WARN且响应不变() throws Exception {
        when(history.rename(eq("web-console"), eq("s1"), any()))
                .thenThrow(new IllegalArgumentException("标题不能为空"));
        // 例外说明（add-gateway-observability）：断言日志内容需 logback 具体 Logger 挂 ListAppender
        Logger controllerLogger = (Logger) LoggerFactory.getLogger(ConversationController.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        controllerLogger.addAppender(appender);
        try {
            mockMvc.perform(patch("/api/v1/conversations/s1")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"   \"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("标题不能为空"));

            List<ILoggingEvent> hits = appender.list.stream()
                    .filter(e -> e.getLevel() == Level.WARN && e.getFormattedMessage().startsWith("conversation.rename.invalid"))
                    .toList();
            assertThat(hits).hasSize(1);
            assertThat(hits.get(0).getFormattedMessage())
                    .contains("traceId=trace-1", "sessionId=s1", "userId=web-console", "reason=标题不能为空");
        } finally {
            controllerLogger.detachAppender(appender);
            appender.stop();
        }
    }

    @Test
    void deleteIsIdempotentAndReportsDeleted() throws Exception {
        mockMvc.perform(delete("/api/v1/conversations/s1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deleted").value(true));

        Mockito.verify(history).delete("web-console", "s1");
    }

    @Test
    void storageFailureReturnsServiceUnavailableWithoutInternals() throws Exception {
        when(history.summary("web-console", "s1"))
                .thenThrow(new RedisConnectionFailureException("Unable to connect to Redis at nxch:agent"));

        mockMvc.perform(get("/api/v1/conversations/s1"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value(503))
                .andExpect(jsonPath("$.message").value(containsString("历史对话暂时无法加载")))
                .andExpect(content().string(not(containsString("RedisConnectionFailureException"))))
                .andExpect(content().string(not(containsString("nxch:agent"))));
    }

    @Test
    void detailForExpiredSessionUsesSameNotFoundContract() throws Exception {
        when(history.summary("web-console", "old")).thenThrow(new ConversationNotFoundException());

        mockMvc.perform(get("/api/v1/conversations/old"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value(containsString("可能已过期")));
    }
}
