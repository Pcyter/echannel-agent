package com.nxch.agent.core.model;

import com.nxch.agent.core.guard.AuditEvent;
import com.nxch.agent.core.guard.AuditLogger;
import com.nxch.agent.core.guard.DefaultDataClassifier;
import com.nxch.agent.core.guard.DefaultGatekeeper;
import com.nxch.agent.core.guard.DefaultMasker;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 守门网关对多模态内容块的处理：文本块脱敏、附件体积计入口径、超限拒绝。 */
class GuardedModelGatewayMultimodalTest {

    @Test
    void textBlockIsMaskedAndImageBlockIsPreserved() {
        List<ModelMessage> delegateSaw = new ArrayList<>();
        GuardedModelGateway guarded = new GuardedModelGateway(
                new RecordingGateway(delegateSaw),
                new DefaultGatekeeper(new DefaultDataClassifier("L1"), new DefaultMasker(), 1024),
                auditLogger());

        ModelMessage user = ModelMessage.withBlocks("user", "我的手机号 13800138000", List.of(
                ModelContentBlock.text("我的手机号 13800138000"),
                ModelContentBlock.imageUrl("data:image/png;base64,AAAA")));
        guarded.chat(List.of(user), ModelOptions.defaults());

        ModelMessage forwarded = delegateSaw.get(0);
        assertThat(forwarded.hasContentBlocks()).isTrue();
        assertThat(forwarded.contentBlocks())
                .filteredOn(ModelContentBlock::isText)
                .allSatisfy(block -> assertThat(block.value()).doesNotContain("13800138000").contains("138****8000"));
        assertThat(forwarded.contentBlocks())
                .filteredOn(ModelContentBlock::isImage)
                .extracting(ModelContentBlock::value)
                .containsExactly("data:image/png;base64,AAAA");
    }

    @Test
    void oversizedAttachmentIsRejectedByMaxPayloadBytes() {
        List<ModelMessage> delegateSaw = new ArrayList<>();
        GuardedModelGateway guarded = new GuardedModelGateway(
                new RecordingGateway(delegateSaw),
                new DefaultGatekeeper(new DefaultDataClassifier("L1"), new DefaultMasker(), 128),
                auditLogger());

        String bigImage = "data:image/png;base64," + "A".repeat(600);
        ModelMessage user = ModelMessage.withBlocks("user", "看图", List.of(
                ModelContentBlock.text("看图"),
                ModelContentBlock.imageUrl(bigImage)));

        assertThatThrownBy(() -> guarded.chat(List.of(user), ModelOptions.defaults()))
                .isInstanceOf(ModelAccessDeniedException.class);
        assertThat(delegateSaw).isEmpty();
    }

    @Test
    void textBlockWithL2SecretIsRejected() {
        List<ModelMessage> delegateSaw = new ArrayList<>();
        GuardedModelGateway guarded = new GuardedModelGateway(
                new RecordingGateway(delegateSaw),
                new DefaultGatekeeper(new DefaultDataClassifier("L1"), new DefaultMasker(), 4096),
                auditLogger());

        ModelMessage user = ModelMessage.withBlocks("user", "-----BEGIN RSA PRIVATE KEY-----abc", List.of(
                ModelContentBlock.text("-----BEGIN RSA PRIVATE KEY-----abc"),
                ModelContentBlock.imageUrl("data:image/png;base64,AAAA")));

        assertThatThrownBy(() -> guarded.chat(List.of(user), ModelOptions.defaults()))
                .isInstanceOf(ModelAccessDeniedException.class);
        assertThat(delegateSaw).isEmpty();
    }

    @Test
    void openAiCompatibleGatewayBehindGuardMasksTextAndAuditsConfiguredProvider() {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (java.io.InputStream in = exchange.getRequestBody()) {
                    capturedBody.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                }
                byte[] bytes = """
                        {"choices":[{"message":{"content":"已收到"}}],"usage":{"prompt_tokens":3,"completion_tokens":2}}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            List<AuditEvent> events = new ArrayList<>();
            GuardedModelGateway guarded = new GuardedModelGateway(
                    new OpenAiCompatibleRawModelGateway("zhipu-vision", base, "sk-test", "glm-4.6v-flash",
                            true, 3000L, 60000L),
                    new DefaultGatekeeper(new DefaultDataClassifier("L1"), new DefaultMasker(), 4096),
                    events::add);

            ModelMessage user = ModelMessage.withBlocks("user", "联系 13800138000", List.of(
                    ModelContentBlock.text("联系 13800138000"),
                    ModelContentBlock.imageUrl("data:image/png;base64,AAAA")));
            ModelResponse response = guarded.chat(List.of(user), ModelOptions.defaults());

            assertThat(response.content()).isEqualTo("已收到");
            assertThat(capturedBody.get()).contains("138****8000").doesNotContain("13800138000")
                    .contains("data:image/png;base64,AAAA");
            assertThat(events).hasSize(1);
            assertThat(events.get(0).model()).isEqualTo("zhipu-vision");
            assertThat(events.get(0).tool()).isEqualTo("zhipu-vision");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static AuditLogger auditLogger() {
        return event -> { };
    }

    private static final class RecordingGateway implements RawModelGateway {
        private final List<ModelMessage> delegateSaw;

        private RecordingGateway(List<ModelMessage> delegateSaw) {
            this.delegateSaw = delegateSaw;
        }

        @Override
        public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
            delegateSaw.addAll(messages);
            return ModelResponse.ok("ok", 1, 1, "stub");
        }

        @Override
        public String provider() {
            return "stub";
        }
    }
}
