package com.nxch.agent.core.model;

import com.nxch.agent.common.trace.TraceContext;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ModelHttpClientPolicy} 的契约测试：读取超时真的生效、出站带链路标识、非正超时回落缺省。
 *
 * <p>对应 ops-observability「出站调用须携带链路标识」与 model-channel-output-integrity
 * 「通道调用必须设连接与读取超时」。</p>
 */
class ModelHttpClientPolicyTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        TraceContext.clear();
        if (server != null) {
            server.stop(0);
        }
    }

    private String startServer(long delayMs, AtomicReference<String> capturedTraceId) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange exchange) -> {
            if (capturedTraceId != null) {
                capturedTraceId.set(exchange.getRequestHeaders().getFirst(ModelHttpClientPolicy.TRACE_HEADER));
            }
            try {
                if (delayMs > 0) {
                    Thread.sleep(delayMs);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
            try {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            } catch (IOException ignored) {
                // 客户端已因读超时断开，写响应失败属预期，不影响断言
            } finally {
                exchange.close();
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void readTimeoutFailsInsteadOfHanging() throws IOException {
        String baseUrl = startServer(5_000L, null);
        RestClient client = ModelHttpClientPolicy.restClient(baseUrl, 1_000L, 300L);

        long startedAt = System.nanoTime();
        assertThatThrownBy(() -> client.get().uri("/slow").retrieve().toBodilessEntity())
                .isInstanceOf(ResourceAccessException.class);
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;

        assertThat(elapsedMs)
                .as("读取超时应在 300ms 量级生效，而不是等到上游 5s 后才返回")
                .isLessThan(2_000L);
    }

    @Test
    void outboundCarriesTraceIdFromContext() throws IOException {
        AtomicReference<String> captured = new AtomicReference<>();
        String baseUrl = startServer(0L, captured);
        TraceContext.set("trace-abc-123", null, null);

        ModelHttpClientPolicy.restClient(baseUrl, 1_000L, 2_000L)
                .get().uri("/probe").retrieve().toBodilessEntity();

        assertThat(captured.get()).isEqualTo("trace-abc-123");
    }

    @Test
    void missingTraceIdFallsBackToDash() throws IOException {
        AtomicReference<String> captured = new AtomicReference<>();
        String baseUrl = startServer(0L, captured);
        TraceContext.clear();

        ModelHttpClientPolicy.restClient(baseUrl, 1_000L, 2_000L)
                .get().uri("/probe").retrieve().toBodilessEntity();

        assertThat(captured.get()).as("无 traceId 时仍要带头，取占位值").isEqualTo("-");
    }

    @Test
    void nonPositiveTimeoutsFallBackToDefaults() throws IOException {
        AtomicReference<String> captured = new AtomicReference<>();
        String baseUrl = startServer(0L, captured);

        ModelHttpClientPolicy.restClient(baseUrl, 0L, -1L)
                .get().uri("/probe").retrieve().toBodilessEntity();

        assertThat(ModelHttpClientPolicy.DEFAULT_CONNECT_TIMEOUT_MS).isEqualTo(3_000);
        assertThat(ModelHttpClientPolicy.DEFAULT_READ_TIMEOUT_MS).isEqualTo(60_000);
        assertThat(captured.get()).isEqualTo("-");
    }
}
