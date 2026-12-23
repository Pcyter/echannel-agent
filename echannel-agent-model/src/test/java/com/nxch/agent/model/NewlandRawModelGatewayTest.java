package com.nxch.agent.model;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NewlandRawModelGatewayTest {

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
    void chatShouldUseBearerAuthAndV1MessagesPath() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        String base = startServer(200, """
                {
                  "content": [
                    { "type": "text", "text": "结论：认证服务故障" }
                  ],
                  "usage": { "input_tokens": 33, "output_tokens": 12 }
                }
                """, path, headers, body);

        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                base, "internal-token", "newland-coding", "2023-06-01", 60_000L);

        ModelResponse response = gateway.chat(
                List.of(ModelMessage.system("能力底座助手"), ModelMessage.user("登录失败原因")),
                ModelOptions.defaults());

        assertThat(path.get()).isEqualTo("/v1/messages");
        assertThat(headers.get())
                .containsEntry("Authorization", "Bearer internal-token")
                .containsEntry("Anthropic-version", "2023-06-01");
        assertThat(body.get())
                .contains("\"system\":\"能力底座助手\"")
                .contains("\"model\":\"newland-coding\"")
                .doesNotContain("\"role\":\"system\"");
        assertThat(response.content()).isEqualTo("结论：认证服务故障");
        assertThat(response.promptTokens()).isEqualTo(33);
        assertThat(response.completionTokens()).isEqualTo(12);
        assertThat(response.model()).isEqualTo("newland-coding");
        assertThat(response.degraded()).isFalse();
        assertThat(gateway.provider()).isEqualTo("newland");
    }

    @Test
    void blankTokenShouldFailFast() {
        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                "http://127.0.0.1:1", " ", "newland-coding", "2023-06-01", 60_000L);

        assertThatThrownBy(() -> gateway.chat(
                List.of(ModelMessage.user("hi")), ModelOptions.defaults()))
                .isInstanceOf(ModelInvocationException.class)
                .hasMessageContaining("NEWLAND_AUTH_TOKEN")
                .extracting(e -> ((ModelInvocationException) e).getProvider())
                .isEqualTo("newland");
    }

    @Test
    void httpErrorShouldWrapAsInvocationException() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        String base = startServer(502, "{\"error\":\"bad gateway\"}", path, headers, body);

        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                base, "internal-token", "newland-coding", "2023-06-01", 60_000L);

        assertThatThrownBy(() -> gateway.chat(
                List.of(ModelMessage.user("hi")), ModelOptions.defaults()))
                .isInstanceOf(ModelInvocationException.class)
                .hasMessageContaining("newland 调用失败");
    }
}
