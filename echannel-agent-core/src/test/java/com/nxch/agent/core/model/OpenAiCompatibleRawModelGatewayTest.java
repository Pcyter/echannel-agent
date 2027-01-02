package com.nxch.agent.core.model;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 通用 OpenAI 兼容通道：同一适配器覆盖智谱、Kimi、MiniMax 等配置实例。 */
class OpenAiCompatibleRawModelGatewayTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String startServer(String responseBody, AtomicReference<String> capturedPath,
                               AtomicReference<String> capturedAuth, AtomicReference<String> capturedBody)
            throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange exchange) -> {
            capturedPath.set(exchange.getRequestURI().getPath());
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            try (InputStream in = exchange.getRequestBody()) {
                capturedBody.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static final String OK_RESPONSE = """
            {
              "choices": [{"message": {"content": "已理解"}}],
              "usage": {"prompt_tokens": 12, "completion_tokens": 3}
            }
            """;

    @Test
    void plainTextSerializationAndBearerAuth() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> auth = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        String base = startServer(OK_RESPONSE, path, auth, body);
        OpenAiCompatibleRawModelGateway gateway = new OpenAiCompatibleRawModelGateway(
                "zhipu-flash", base, "secret-key", "glm-4.7-flash", false, 3000L, 60000L);

        ModelResponse response = gateway.chat(List.of(ModelMessage.user("你好")), ModelOptions.defaults());

        assertThat(path.get()).isEqualTo("/chat/completions");
        assertThat(auth.get()).isEqualTo("Bearer secret-key");
        assertThat(body.get()).contains("\"content\":\"你好\"").contains("\"model\":\"glm-4.7-flash\"")
                .doesNotContain("image_url");
        assertThat(response.content()).isEqualTo("已理解");
        assertThat(response.promptTokens()).isEqualTo(12);
        assertThat(response.completionTokens()).isEqualTo(3);
        assertThat(response.model()).isEqualTo("glm-4.7-flash");
        assertThat(gateway.supportsMultimodal()).isFalse();
    }

    @Test
    void multimodalSerializesTextAndImageUrlBlocks() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> auth = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        String base = startServer(OK_RESPONSE, path, auth, body);
        OpenAiCompatibleRawModelGateway gateway = new OpenAiCompatibleRawModelGateway(
                "zhipu-vision", base + "/v4/chat/completions", "k", "glm-4.6v-flash", true, 3000L, 60000L);

        ModelMessage user = ModelMessage.withBlocks("user", "看图", List.of(
                ModelContentBlock.text("看图"),
                ModelContentBlock.imageUrl("data:image/png;base64,AAAA")));
        gateway.chat(List.of(user), ModelOptions.defaults());

        assertThat(path.get()).isEqualTo("/v4/chat/completions");
        assertThat(body.get()).contains("\"type\":\"text\"").contains("\"type\":\"image_url\"")
                .contains("\"url\":\"data:image/png;base64,AAAA\"");
        assertThat(gateway.supportsMultimodal()).isTrue();
    }

    @Test
    void missingCredentialFailsDiagnosably() {
        OpenAiCompatibleRawModelGateway gateway = new OpenAiCompatibleRawModelGateway(
                "kimi", "http://127.0.0.1:1", "", "kimi-k2", false, 1000L, 1000L);

        assertThatThrownBy(() -> gateway.chat(List.of(ModelMessage.user("hi")), ModelOptions.defaults()))
                .isInstanceOf(ModelInvocationException.class)
                .hasMessageContaining("API Key");
    }

    @Test
    void readTimeoutFailsBounded() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange exchange) -> {
            try {
                Thread.sleep(800);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            exchange.close();
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        OpenAiCompatibleRawModelGateway gateway = new OpenAiCompatibleRawModelGateway(
                "minimax", base, "k", "MiniMax-M1", false, 3000L, 150L);

        assertThatThrownBy(() -> gateway.chat(List.of(ModelMessage.user("hi")), ModelOptions.defaults()))
                .isInstanceOf(ModelInvocationException.class)
                .hasMessageContaining("minimax");
    }

    @Test
    void kimisAndMinimaxAreConfigurationInstances() {
        assertThat(new OpenAiCompatibleRawModelGateway(
                "kimi", "https://api.moonshot.cn/v1", "k", "kimi-k2", false, 1000L, 1000L).provider())
                .isEqualTo("kimi");
        assertThat(new OpenAiCompatibleRawModelGateway(
                "minimax", "https://api.minimax.chat/v1", "k", "MiniMax-M1", false, 1000L, 1000L).provider())
                .isEqualTo("minimax");
        assertThat(OpenAiCompatibleRawModelGateway.normalizeBaseUrl("https://open.bigmodel.cn/api/paas/v4/chat/completions"))
                .isEqualTo("https://open.bigmodel.cn/api/paas/v4");
    }
}
