package com.nxch.agent.app.controller;

import com.nxch.agent.app.attachment.AttachmentService;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.attachment.AttachmentRef;
import com.nxch.agent.core.conversation.AssistantSnapshot;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.conversation.ConversationSummary;
import com.nxch.agent.core.conversation.ConversationTurn;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.TurnStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 历史详情还原附件引用：可用附件返回 url，过期附件只返回占位信息（available=false）。 */
class ConversationAttachmentViewTest {

    private ConversationHistoryStore history;
    private AttachmentService attachmentService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        history = Mockito.mock(ConversationHistoryStore.class);
        attachmentService = Mockito.mock(AttachmentService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new ConversationController(history, attachmentService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        TraceContext.set("trace-1", "task-1", "web-console");
    }

    @AfterEach
    void tearDown() {
        TraceContext.clear();
    }

    @Test
    void detailMarksExpiredAttachmentAsUnavailablePlaceholder() throws Exception {
        AttachmentRef valid = new AttachmentRef("att-valid", "shot.png", "image/png");
        AttachmentRef expired = new AttachmentRef("att-expired", "old.pdf", "application/pdf");
        when(history.summary("web-console", "s1")).thenReturn(Optional.of(
                new ConversationSummary("s1", "附件会话", 1000L, 2000L, 1, "已识别")));
        when(history.load("web-console", "s1")).thenReturn(List.of(new ConversationTurn(1500L, "看图",
                new AssistantSnapshot("已识别", TurnStatus.COMPLETED, Confidence.MEDIUM,
                        List.of(), List.of(), List.of(), null, false, null),
                null, List.of(valid, expired))));
        when(attachmentService.exists("web-console", "att-valid")).thenReturn(true);
        when(attachmentService.exists("web-console", "att-expired")).thenReturn(false);

        mockMvc.perform(get("/api/v1/conversations/s1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.turns[0].attachments[0].attachmentId").value("att-valid"))
                .andExpect(jsonPath("$.data.turns[0].attachments[0].available").value(true))
                .andExpect(jsonPath("$.data.turns[0].attachments[0].url")
                        .value("/api/v1/chat/attachments/att-valid"))
                .andExpect(jsonPath("$.data.turns[0].attachments[1].attachmentId").value("att-expired"))
                .andExpect(jsonPath("$.data.turns[0].attachments[1].available").value(false))
                .andExpect(jsonPath("$.data.turns[0].attachments[1].url").doesNotExist());
    }
}
