package com.nxch.agent.app.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.app.attachment.LocalAttachmentService;
import com.nxch.agent.common.trace.TraceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AttachmentControllerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempDir;

    private LocalAttachmentService service;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        service = new LocalAttachmentService(tempDir, 60_000L);
        mockMvc = MockMvcBuilders.standaloneSetup(new AttachmentController(service, 1024L))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        TraceContext.set("trace-1", "task-1", "user-a");
    }

    @AfterEach
    void tearDown() {
        TraceContext.clear();
    }

    @Test
    void uploadPngSucceedsAndReturnsAttachmentIdAndUrl() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "shot.png", MediaType.IMAGE_PNG_VALUE, new byte[]{1, 2, 3, 4});

        MvcResult result = mockMvc.perform(multipart("/api/v1/chat/attachments").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.attachmentId").isNotEmpty())
                .andExpect(jsonPath("$.data.fileName").value("shot.png"))
                .andExpect(jsonPath("$.data.contentType").value("image/png"))
                .andExpect(jsonPath("$.data.url").isNotEmpty())
                .andReturn();

        Map<?, ?> body = MAPPER.readValue(result.getResponse().getContentAsString(), Map.class);
        String attachmentId = (String) ((Map<?, ?>) body.get("data")).get("attachmentId");
        assertThat(service.exists("user-a", attachmentId)).isTrue();
    }

    @Test
    void unsupportedTypeIsRejectedWithReadableMessage() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "evil.exe", MediaType.APPLICATION_OCTET_STREAM_VALUE, new byte[]{1, 2});

        mockMvc.perform(multipart("/api/v1/chat/attachments").file(file))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("不支持的文件类型")));
    }

    @Test
    void oversizeFileIsRejectedWithLimitMessage() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "big.png", MediaType.IMAGE_PNG_VALUE, new byte[2048]);

        mockMvc.perform(multipart("/api/v1/chat/attachments").file(file))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("超过大小上限")));
    }

    @Test
    void crossUserDownloadIsRejected() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "shot.png", MediaType.IMAGE_PNG_VALUE, new byte[]{9, 8, 7});
        MvcResult result = mockMvc.perform(multipart("/api/v1/chat/attachments").file(file))
                .andExpect(status().isOk())
                .andReturn();
        Map<?, ?> body = MAPPER.readValue(result.getResponse().getContentAsString(), Map.class);
        String attachmentId = (String) ((Map<?, ?>) body.get("data")).get("attachmentId");

        TraceContext.set("trace-2", "task-2", "user-b");
        mockMvc.perform(get("/api/v1/chat/attachments/" + attachmentId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("附件不存在或已过期")));

        TraceContext.set("trace-3", "task-3", "user-a");
        MvcResult download = mockMvc.perform(get("/api/v1/chat/attachments/" + attachmentId))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(download.getResponse().getContentAsByteArray()).containsExactly(9, 8, 7);
    }
}
