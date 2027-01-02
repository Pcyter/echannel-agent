package com.nxch.agent.app.controller;

import com.nxch.agent.app.attachment.AttachmentContent;
import com.nxch.agent.app.attachment.AttachmentService;
import com.nxch.agent.app.attachment.LocalAttachmentService;
import com.nxch.agent.app.dto.ChatRequest;
import com.nxch.agent.app.dto.ChatResponse;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.attachment.AttachmentRef;
import com.nxch.agent.core.attachment.ResolvedAttachment;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.conversation.ConversationTurn;
import com.nxch.agent.core.guard.DefaultDataClassifier;
import com.nxch.agent.core.guard.DefaultGatekeeper;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.runtime.config.AgentProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;

/** 附件链路：解析注入、多模态降级、同会话重注入、过期与超限提示、历史引用。 */
class ChatTurnOrchestratorAttachmentTest {

    private static final AgentReply REPLY = new AgentReply("t1", "已理解附件。", List.of(),
            Confidence.MEDIUM, List.of(), Usage.unavailable(), false, null);

    @TempDir
    Path tempDir;

    @AfterEach
    void tearDown() {
        TraceContext.clear();
    }

    private record Harness(AgentRuntime runtime, LocalAttachmentService service,
                           InMemorySessionStore sessions, ConversationHistoryStore history,
                           ModelGateway modelGateway, ChatTurnOrchestrator orchestrator) {
    }

    private Harness harness(boolean multimodal, int maxPayloadBytes) {
        return harness(multimodal, maxPayloadBytes, null);
    }

    private Harness harness(boolean multimodal, int maxPayloadBytes, AttachmentService serviceOverride) {
        AgentRuntime runtime = Mockito.mock(AgentRuntime.class);
        Mockito.when(runtime.invoke(any(AgentRequest.class), any(ToolContext.class))).thenReturn(REPLY);
        LocalAttachmentService localService = serviceOverride == null
                ? new LocalAttachmentService(tempDir, 60_000L) : null;
        AttachmentService service = serviceOverride != null ? serviceOverride : localService;
        InMemorySessionStore sessions = new InMemorySessionStore(120);
        ConversationHistoryStore history = Mockito.mock(ConversationHistoryStore.class);
        ModelGateway modelGateway = Mockito.mock(ModelGateway.class);
        Mockito.when(modelGateway.supportsMultimodal()).thenReturn(multimodal);
        AgentProperties base = AgentProperties.testDefaults();
        AgentProperties props = new AgentProperties(base.env(),
                new AgentProperties.Guard("L1", maxPayloadBytes), base.model(), base.session(),
                base.dialogue(), base.decomposition(), base.harness(), base.userSkills());
        ChatTurnOrchestrator orchestrator = new ChatTurnOrchestrator(runtime, sessions, props, history,
                new DefaultMasker(),
                new DefaultGatekeeper(new DefaultDataClassifier("L1"), new DefaultMasker(), maxPayloadBytes),
                service, modelGateway);
        return new Harness(runtime, localService, sessions, history, modelGateway, orchestrator);
    }

    private AttachmentRef storeImage(LocalAttachmentService service) {
        return service.store("web-console", "shot.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47});
    }

    private List<AgentRequest> capturedAgentRequests(AgentRuntime runtime, int expectedCalls) {
        ArgumentCaptor<AgentRequest> captor = ArgumentCaptor.forClass(AgentRequest.class);
        Mockito.verify(runtime, Mockito.times(expectedCalls))
                .invoke(captor.capture(), any(ToolContext.class));
        return captor.getAllValues();
    }

    @Test
    void currentImageAttachmentIsResolvedIntoImageContentBlock() {
        Harness h = harness(true, 32768);
        AttachmentRef ref = storeImage(h.service());
        TraceContext.set("trace-1", "task-1", "web-console");

        ChatResponse response = h.orchestrator().invokeSync(
                new ChatRequest("s1", "这张图里的报错原因是什么", List.of(), 8, List.of(ref)), false);

        assertThat(response.text()).isEqualTo("已理解附件。");
        List<AgentRequest> requests = capturedAgentRequests(h.runtime(), 1);
        assertThat(requests.get(0).attachments()).hasSize(1);
        ResolvedAttachment attachment = requests.get(0).attachments().get(0);
        assertThat(attachment.kind()).isEqualTo(ResolvedAttachment.Kind.IMAGE);
        assertThat(attachment.content()).startsWith("data:image/png;base64,");
    }

    @Test
    void attachmentOnlyRequestWithoutTextIsAccepted() {
        Harness h = harness(true, 32768);
        AttachmentRef ref = storeImage(h.service());
        TraceContext.set("trace-1", "task-1", "web-console");

        ChatResponse response = h.orchestrator().invokeSync(
                new ChatRequest("s1", "", List.of(), 8, List.of(ref)), false);

        assertThat(response.text()).isEqualTo("已理解附件。");
        List<AgentRequest> requests = capturedAgentRequests(h.runtime(), 1);
        assertThat(requests.get(0).input()).isEmpty();
        assertThat(requests.get(0).attachments()).hasSize(1);
    }

    @Test
    void documentAttachmentIsExtractedAsTextBlock() {
        Harness h = harness(true, 32768);
        AttachmentRef ref = h.service().store("web-console", "spec.txt", "text/plain",
                "第 3 节：重试策略说明".getBytes(StandardCharsets.UTF_8));
        TraceContext.set("trace-1", "task-1", "web-console");

        h.orchestrator().invokeSync(
                new ChatRequest("s1", "文档第 3 节说了什么", List.of(), 8, List.of(ref)), false);

        List<AgentRequest> requests = capturedAgentRequests(h.runtime(), 1);
        ResolvedAttachment attachment = requests.get(0).attachments().get(0);
        assertThat(attachment.kind()).isEqualTo(ResolvedAttachment.Kind.DOCUMENT);
        assertThat(attachment.content()).contains("第 3 节：重试策略说明");
    }

    @Test
    void unsupportedChannelDropsImageAndAppendsReadableNote() {
        Harness h = harness(false, 32768);
        AttachmentRef ref = storeImage(h.service());
        TraceContext.set("trace-1", "task-1", "web-console");

        ChatResponse response = h.orchestrator().invokeSync(
                new ChatRequest("s1", "看图", List.of(), 8, List.of(ref)), false);

        List<AgentRequest> requests = capturedAgentRequests(h.runtime(), 1);
        assertThat(requests.get(0).attachments()).isEmpty();
        assertThat(response.text()).contains("已理解附件。").contains("附件内容未参与本轮理解");
    }

    @Test
    void followUpTurnReinjectsPreviousAttachmentWithoutReupload() {
        Harness h = harness(true, 32768);
        AttachmentRef ref = storeImage(h.service());
        TraceContext.set("trace-1", "task-1", "web-console");

        h.orchestrator().invokeSync(
                new ChatRequest("s1", "这张图里有什么", List.of(), 8, List.of(ref)), false);
        h.orchestrator().invokeSync(
                new ChatRequest("s1", "图里第二个按钮是什么", List.of(), 8), false);

        List<AgentRequest> requests = capturedAgentRequests(h.runtime(), 2);
        assertThat(requests.get(1).attachments()).hasSize(1);
        assertThat(requests.get(1).attachments().get(0).kind()).isEqualTo(ResolvedAttachment.Kind.IMAGE);

        ArgumentCaptor<ConversationTurn> turns = ArgumentCaptor.forClass(ConversationTurn.class);
        Mockito.verify(h.history(), Mockito.times(2))
                .appendTurn(Mockito.eq("web-console"), Mockito.eq("s1"), turns.capture());
        assertThat(turns.getAllValues().get(0).attachments()).containsExactly(ref);
        assertThat(turns.getAllValues().get(1).attachments()).isEmpty();
    }

    @Test
    void expiredPreviousAttachmentIsSkippedWithReadableNote() {
        LocalAttachmentService delegate = new LocalAttachmentService(tempDir, 60_000L);
        AtomicExpiringService expiring = new AtomicExpiringService(delegate);
        Harness h = harness(true, 32768, expiring);
        AttachmentRef ref = expiring.store("web-console", "shot.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47});
        TraceContext.set("trace-1", "task-1", "web-console");

        h.orchestrator().invokeSync(
                new ChatRequest("s1", "这张图里有什么", List.of(), 8, List.of(ref)), false);
        expiring.expired = true;
        ChatResponse second = h.orchestrator().invokeSync(
                new ChatRequest("s1", "图里第二个按钮是什么", List.of(), 8), false);

        List<AgentRequest> requests = capturedAgentRequests(h.runtime(), 2);
        assertThat(requests.get(1).attachments()).isEmpty();
        assertThat(second.text()).contains("此前的附件已过期，如需继续分析请重新上传");
    }

    @Test
    void oversizedReinjectionIsTruncatedWithReadableNote() {
        // 载荷上限 10 字节：图片 Data URI 必然超限，被丢弃并提示精简
        Harness h = harness(true, 10);
        AttachmentRef ref = storeImage(h.service());
        TraceContext.set("trace-1", "task-1", "web-console");

        ChatResponse response = h.orchestrator().invokeSync(
                new ChatRequest("s1", "看图", List.of(), 8, List.of(ref)), false);

        List<AgentRequest> requests = capturedAgentRequests(h.runtime(), 1);
        assertThat(requests.get(0).attachments()).isEmpty();
        assertThat(response.text()).contains("超过单轮上限").contains("精简");
    }

    /** 可切换过期状态的附件服务：首次可读、置 expired 后按已过期返回空。 */
    private static final class AtomicExpiringService implements AttachmentService {
        private final LocalAttachmentService delegate;
        private volatile boolean expired;

        private AtomicExpiringService(LocalAttachmentService delegate) {
            this.delegate = delegate;
        }

        @Override
        public AttachmentRef store(String userId, String fileName, String contentType, byte[] content) {
            return delegate.store(userId, fileName, contentType, content);
        }

        @Override
        public Optional<AttachmentContent> load(String userId, String attachmentId) {
            return expired ? Optional.empty() : delegate.load(userId, attachmentId);
        }

        @Override
        public boolean exists(String userId, String attachmentId) {
            return !expired && delegate.exists(userId, attachmentId);
        }

        @Override
        public void purgeExpired() {
            delegate.purgeExpired();
        }
    }
}
