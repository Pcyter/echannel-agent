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
import java.util.concurrent.atomic.AtomicInteger;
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
                               List<String> capturedBodies) throws IOException {
        return startServer(status, List.of(responseBody), capturedPath, capturedHeaders,
                capturedBodies, new AtomicInteger());
    }

    /** 按调用次数依次返回不同响应体，用于验证重试行为。 */
    private String startServer(int status, List<String> responseBodies,
                               AtomicReference<String> capturedPath,
                               AtomicReference<Map<String, String>> capturedHeaders,
                               List<String> capturedBodies,
                               AtomicInteger callCounter) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange exchange) -> {
            capturedPath.set(exchange.getRequestURI().getPath());
            capturedHeaders.set(exchange.getRequestHeaders().entrySet().stream()
                    .filter(e -> !e.getValue().isEmpty())
                    .collect(Collectors.toMap(
                            Map.Entry::getKey, e -> String.join(",", e.getValue()))));
            try (InputStream in = exchange.getRequestBody()) {
                capturedBodies.add(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            int index = Math.min(callCounter.getAndIncrement(), responseBodies.size() - 1);
            byte[] bytes = responseBodies.get(index).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static String truncatedBody(int outputTokens) {
        return """
                {
                  "content": [
                    { "type": "thinking", "thinking": "先分析需求再组织计划……" },
                    { "type": "text", "text": "" }
                  ],
                  "stop_reason": "max_tokens",
                  "usage": { "input_tokens": 903, "output_tokens": %d }
                }
                """.formatted(outputTokens);
    }

    private static String answeredBody(String text, int inputTokens, int outputTokens) {
        return """
                {
                  "content": [
                    { "type": "thinking", "thinking": "思考……" },
                    { "type": "text", "text": "%s" }
                  ],
                  "stop_reason": "end_turn",
                  "usage": { "input_tokens": %d, "output_tokens": %d }
                }
                """.formatted(text, inputTokens, outputTokens);
    }

    @Test
    void chatShouldUseBearerAuthAndV1MessagesPath() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        List<String> bodies = new ArrayList<>();
        String base = startServer(200, """
                {
                  "content": [
                    { "type": "text", "text": "结论：认证服务故障" }
                  ],
                  "usage": { "input_tokens": 33, "output_tokens": 12 }
                }
                """, path, headers, bodies);

        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                base, "internal-token", "newland-coding", "2023-06-01", 60_000L, 8192, 90_000L);

        ModelResponse response = gateway.chat(
                List.of(ModelMessage.system("能力底座助手"), ModelMessage.user("登录失败原因")),
                ModelOptions.defaults());

        assertThat(path.get()).isEqualTo("/v1/messages");
        assertThat(headers.get())
                .containsEntry("Authorization", "Bearer internal-token")
                .containsEntry("Anthropic-version", "2023-06-01");
        assertThat(bodies.get(0))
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
    void imageBlocksAreDroppedAndTextIsKept() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        List<String> bodies = new ArrayList<>();
        String base = startServer(200, answeredBody("ok", 1, 1), path, headers, bodies);

        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                base, "internal-token", "newland-coding", "2023-06-01", 60_000L, 8192, 90_000L);
        ModelMessage user = ModelMessage.withBlocks("user", "图里是什么", List.of(
                ModelContentBlock.text("图里是什么"),
                ModelContentBlock.imageUrl("data:image/png;base64,AAAA")));

        ModelResponse response = gateway.chat(List.of(user), ModelOptions.defaults());

        assertThat(response.content()).isEqualTo("ok");
        assertThat(bodies.get(0))
                .contains("\"content\":\"图里是什么\"")
                .doesNotContain("image_url")
                .doesNotContain("base64");
    }

    @Test
    void blankTokenShouldFailFast() {
        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                "http://127.0.0.1:1", " ", "newland-coding", "2023-06-01", 60_000L, 8192, 90_000L);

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
        String base = startServer(502, "{\"error\":\"bad gateway\"}", path, headers, new ArrayList<>());

        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                base, "internal-token", "newland-coding", "2023-06-01", 60_000L, 8192, 90_000L);

        assertThatThrownBy(() -> gateway.chat(
                List.of(ModelMessage.user("hi")), ModelOptions.defaults()))
                .isInstanceOf(ModelInvocationException.class)
                .hasMessageContaining("newland 调用失败");
    }

    @Test
    void truncatedResponseRetriesOnceWithLargerBudgetAndSumsUsage() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        List<String> bodies = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        String base = startServer(200, List.of(truncatedBody(1024), answeredBody("本周交付汇报计划：……", 903, 1600)),
                path, headers, bodies, calls);

        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                base, "internal-token", "newland-coding", "2023-06-01", 60_000L, 8192, 90_000L);

        ModelResponse response = gateway.chat(
                List.of(ModelMessage.user("完成本周开发需求的交付任务报告计划，本周五，形式ppt汇报")),
                new ModelOptions(1024, 0.2));

        assertThat(calls.get()).isEqualTo(2);
        assertThat(bodies.get(0)).contains("\"max_tokens\":1024");
        assertThat(bodies.get(1)).contains("\"max_tokens\":8192");
        assertThat(response.content()).contains("本周交付汇报计划");
        assertThat(response.promptTokens()).isEqualTo(1806);
        assertThat(response.completionTokens()).isEqualTo(2624);
    }

    @Test
    void stillTruncatedAfterRetryFailsWithTruncatedReason() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        List<String> bodies = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        String base = startServer(200, List.of(truncatedBody(1024), truncatedBody(8192)),
                path, headers, bodies, calls);

        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                base, "internal-token", "newland-coding", "2023-06-01", 60_000L, 8192, 90_000L);

        assertThatThrownBy(() -> gateway.chat(
                List.of(ModelMessage.user("hi")), new ModelOptions(1024, 0.2)))
                .isInstanceOf(ModelOutputIncompleteException.class)
                .satisfies(e -> {
                    ModelOutputIncompleteException incomplete = (ModelOutputIncompleteException) e;
                    assertThat(incomplete.getReason()).isEqualTo(ModelOutputIncompleteException.Reason.TRUNCATED);
                    assertThat(incomplete.getStopReason()).isEqualTo("max_tokens");
                    assertThat(incomplete.getBlockTypes()).containsExactly("thinking", "text");
                    assertThat(incomplete.getOutputTokens()).isEqualTo(9216);
                });

        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void emptyContentWithoutTruncationFailsWithEmptyReason() throws IOException {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        List<String> bodies = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        String base = startServer(200, List.of("""
                {
                  "content": [ { "type": "thinking", "thinking": "只有思考，没有正文" } ],
                  "stop_reason": "end_turn",
                  "usage": { "input_tokens": 21, "output_tokens": 300 }
                }
                """), path, headers, bodies, calls);

        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                base, "internal-token", "newland-coding", "2023-06-01", 60_000L, 8192, 90_000L);

        assertThatThrownBy(() -> gateway.chat(
                List.of(ModelMessage.user("hi")), new ModelOptions(1024, 0.2)))
                .isInstanceOf(ModelOutputIncompleteException.class)
                .satisfies(e -> assertThat(((ModelOutputIncompleteException) e).getReason())
                        .isEqualTo(ModelOutputIncompleteException.Reason.EMPTY));

        assertThat(calls.get()).isEqualTo(1);
        assertThat(bodies.get(0)).contains("\"max_tokens\":1024");
    }

    @Test
    void slowFirstAttemptSkipsRetryToProtectTurnTimeout() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        List<String> bodies = new ArrayList<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange exchange) -> {
            try (InputStream in = exchange.getRequestBody()) {
                bodies.add(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            calls.incrementAndGet();
            try {
                Thread.sleep(80);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = truncatedBody(4096).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();

        // 重试预算 10ms：首次已耗时 80ms，应直接判截断而不发起第二次调用
        NewlandRawModelGateway gateway = new NewlandRawModelGateway(
                base, "internal-token", "newland-coding", "2023-06-01", 60_000L, 8192, 10L);

        assertThatThrownBy(() -> gateway.chat(
                List.of(ModelMessage.user("hi")), new ModelOptions(4096, 0.2)))
                .isInstanceOf(ModelOutputIncompleteException.class)
                .satisfies(e -> assertThat(((ModelOutputIncompleteException) e).getReason())
                        .isEqualTo(ModelOutputIncompleteException.Reason.TRUNCATED));

        assertThat(calls.get()).isEqualTo(1);
    }
}
