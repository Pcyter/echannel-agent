package com.nxch.agent.core.model;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Anthropic Messages 协议（Newland）真流式：SSE 文本增量、usage 与截断降级。 */
class AnthropicStreamingGatewayTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String startSseServer(String sseBody, List<String> capturedBodies,
                                  AtomicReference<Map<String, String>> capturedHeaders) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange exchange) -> {
            capturedHeaders.set(exchange.getRequestHeaders().entrySet().stream()
                    .filter(e -> !e.getValue().isEmpty())
                    .collect(Collectors.toMap(Map.Entry::getKey, e -> String.join(",", e.getValue()))));
            try (InputStream in = exchange.getRequestBody()) {
                capturedBodies.add(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            byte[] bytes = sseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static String sse(String... events) {
        StringBuilder sb = new StringBuilder();
        for (String event : events) {
            sb.append("data: ").append(event).append("\n\n");
        }
        return sb.toString();
    }

    @Test
    void streamChatEmitsTextDeltasAndUsage() throws IOException {
        List<String> bodies = new ArrayList<>();
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        String body = sse(
                "{\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":21}}}",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"{\\\"tool\\\":null,\\\"answer\\\":\\\"你好\"}}",
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"，世界\\\"}\"}}",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"},\"usage\":{\"output_tokens\":9}}",
                "{\"type\":\"message_stop\"}");
        String base = startSseServer(body, bodies, headers);
        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                base, "internal-token", "newland-coding", "2023-06-01", 60_000L, 8192, 90_000L);
        List<String> deltas = new ArrayList<>();

        ModelResponse response = gateway.streamChat(
                List.of(ModelMessage.user("你好")), ModelOptions.defaults(), deltas::add);

        assertThat(bodies.get(0)).contains("\"stream\":true");
        assertThat(String.join("", deltas)).isEqualTo("{\"tool\":null,\"answer\":\"你好，世界\"}");
        assertThat(deltas).hasSize(2);
        assertThat(response.content()).isEqualTo("{\"tool\":null,\"answer\":\"你好，世界\"}");
        assertThat(response.promptTokens()).isEqualTo(21);
        assertThat(response.completionTokens()).isEqualTo(9);
        assertThat(response.model()).isEqualTo("newland-coding");
    }

    @Test
    void strictStreamTruncatedByMaxTokensFailsAsIncomplete() throws IOException {
        List<String> bodies = new ArrayList<>();
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        String body = sse(
                "{\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"部分输出\"}}",
                "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"max_tokens\"},\"usage\":{\"output_tokens\":4096}}");
        String base = startSseServer(body, bodies, headers);
        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                base, "internal-token", "newland-coding", "2023-06-01", 60_000L, 8192, 90_000L);
        List<String> deltas = new ArrayList<>();

        assertThatThrownBy(() -> gateway.streamChat(
                List.of(ModelMessage.user("写一份长报告")), ModelOptions.defaults(), deltas::add))
                .isInstanceOf(ModelOutputIncompleteException.class);
        assertThat(deltas).containsExactly("部分输出");
    }
}
