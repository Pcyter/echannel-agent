package com.nxch.agent.core.model;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgnesRawModelGatewayTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String startServer(int status, String responseBody,
                               AtomicReference<String> capturedPath,
                               AtomicReference<Map<String, String>> capturedHeaders,
                               AtomicReference<String> capturedBody) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange exchange) -> {
            capturedPath.set(exchange.getRequestURI().getPath());
            capturedHeaders.set(exchange.getRequestHeaders().entrySet().stream()
                    .filter(e -> !e.getValue().isEmpty())
                    .collect(Collectors.toMap(
                            Map.Entry::getKey, e -> String.join(",", e.getValue()))));
            try (InputStream in = exchange.getRequestBody()) {
                capturedBody.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            byte[] bytes = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void chatShouldFollowAnthropicMessagesProtocol() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        String base = startServer(200, """
                {
                  "content": [
                    { "type": "text", "text": "结论：连接池耗尽" },
                    { "type": "text", "text": "建议：扩容" }
                  ],
                  "usage": { "input_tokens": 11, "output_tokens": 7 }
                }
                """, path, headers, body);

        AgnesRawModelGateway gateway = new AgnesRawModelGateway(
                base, "test-key", "agnes-3.0-flash", "2023-06-01", 3000L, 60000L);

        ModelResponse response = gateway.chat(
                List.of(ModelMessage.system("能力底座助手"), ModelMessage.user("登录失败原因")),
                ModelOptions.defaults());

        assertThat(path.get()).isEqualTo("/messages");
        assertThat(headers.get())
                .containsEntry("X-api-key", "test-key")
                .containsEntry("Anthropic-version", "2023-06-01");
        assertThat(body.get())
                .contains("\"system\":\"能力底座助手\"")
                .contains("\"model\":\"agnes-3.0-flash\"")
                .doesNotContain("\"role\":\"system\"");
        assertThat(response.content()).isEqualTo("结论：连接池耗尽\n建议：扩容");
        assertThat(response.promptTokens()).isEqualTo(11);
        assertThat(response.completionTokens()).isEqualTo(7);
        assertThat(response.model()).isEqualTo("agnes-3.0-flash");
        assertThat(response.degraded()).isFalse();
    }

    @Test
    void imageBlocksAreDroppedAndTextIsKept() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        String base = startServer(200, """
                {"content":[{"type":"text","text":"ok"}],"usage":{"input_tokens":1,"output_tokens":1}}
                """, path, headers, body);

        AgnesRawModelGateway gateway = new AgnesRawModelGateway(
                base, "test-key", "agnes-3.0-flash", "2023-06-01", 3000L, 60000L);
        ModelMessage user = ModelMessage.withBlocks("user", "图里是什么", List.of(
                ModelContentBlock.text("图里是什么"),
                ModelContentBlock.imageUrl("data:image/png;base64,AAAA")));

        ModelResponse response = gateway.chat(List.of(user), ModelOptions.defaults());

        assertThat(response.content()).isEqualTo("ok");
        assertThat(body.get())
                .contains("\"content\":\"图里是什么\"")
                .doesNotContain("image_url")
                .doesNotContain("base64");
    }

    @Test
    void blankApiKeyShouldFailFast() throws IOException {
        AgnesRawModelGateway gateway = new AgnesRawModelGateway(
                "http://127.0.0.1:1", " ", "agnes-3.0-flash", "2023-06-01", 3000L, 60000L);

        assertThatThrownBy(() -> gateway.chat(
                List.of(ModelMessage.user("hi")), ModelOptions.defaults()))
                .isInstanceOf(ModelInvocationException.class)
                .hasMessageContaining("AGNES_API_KEY")
                .extracting(e -> ((ModelInvocationException) e).getProvider())
                .isEqualTo("agnes");
    }

    @Test
    void httpErrorShouldWrapAsInvocationException() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        String base = startServer(500, "{\"error\":\"boom\"}", path, headers, body);

        AgnesRawModelGateway gateway = new AgnesRawModelGateway(
                base, "test-key", "agnes-3.0-flash", "2023-06-01", 3000L, 60000L);

        assertThatThrownBy(() -> gateway.chat(
                List.of(ModelMessage.user("hi")), ModelOptions.defaults()))
                .isInstanceOf(ModelInvocationException.class)
                .hasMessageContaining("agnes 调用失败");
    }
}
