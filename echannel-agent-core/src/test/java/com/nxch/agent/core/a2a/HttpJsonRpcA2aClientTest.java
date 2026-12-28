package com.nxch.agent.core.a2a;

import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HTTP JSON-RPC 客户端：连接与请求超时分离、异常按原因分类。
 */
class HttpJsonRpcA2aClientTest {

    private static HttpServer server(int status, String body, long delayMs) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/a2a", exchange -> {
            try {
                if (delayMs > 0) {
                    Thread.sleep(delayMs);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] response = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static String url(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    @DisplayName("单次 HTTP 请求超时分类为 TIMEOUT 而非不可达")
    void requestTimeoutIsClassifiedAsTimeout() throws IOException {
        HttpServer server = server(200, "{}", 1200);
        try {
            HttpJsonRpcA2aClient client = new HttpJsonRpcA2aClient(url(server),
                    Duration.ofMillis(500), Duration.ofMillis(150));

            assertThatThrownBy(() -> client.getTask("task-1", null))
                    .isInstanceOf(A2aTransportException.class)
                    .satisfies(e -> {
                        A2aTransportException ex = (A2aTransportException) e;
                        assertThat(ex.kind()).isEqualTo(A2aTransportException.Kind.TIMEOUT);
                        assertThat(ex.statusCode()).isZero();
                    });
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("非 200 状态码分类为 UNREACHABLE 并保留状态码")
    void non200CarriesStatusCode() throws IOException {
        HttpServer server = server(503, "{\"error\":\"unavailable\"}", 0);
        try {
            HttpJsonRpcA2aClient client = new HttpJsonRpcA2aClient(url(server),
                    Duration.ofMillis(500), Duration.ofMillis(500));

            assertThatThrownBy(() -> client.sendMessage("你好", Map.of(), null))
                    .isInstanceOf(A2aTransportException.class)
                    .hasMessageContaining("503")
                    .satisfies(e -> {
                        A2aTransportException ex = (A2aTransportException) e;
                        assertThat(ex.kind()).isEqualTo(A2aTransportException.Kind.UNREACHABLE);
                        assertThat(ex.statusCode()).isEqualTo(503);
                    });
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("连接失败分类为 UNREACHABLE")
    void connectFailureIsUnreachable() {
        HttpJsonRpcA2aClient client = new HttpJsonRpcA2aClient("http://127.0.0.1:1",
                Duration.ofMillis(300), Duration.ofMillis(500));

        assertThatThrownBy(() -> client.getTask("task-1", null))
                .isInstanceOf(A2aTransportException.class)
                .satisfies(e -> assertThat(((A2aTransportException) e).kind())
                        .isEqualTo(A2aTransportException.Kind.UNREACHABLE));
    }

    @Test
    @DisplayName("不可解析响应分类为 UNAVAILABLE")
    void invalidJsonIsUnavailable() throws IOException {
        HttpServer server = server(200, "not-json", 0);
        try {
            HttpJsonRpcA2aClient client = new HttpJsonRpcA2aClient(url(server),
                    Duration.ofMillis(500), Duration.ofMillis(500));

            assertThatThrownBy(() -> client.getTask("task-1", null))
                    .isInstanceOf(A2aTransportException.class)
                    .satisfies(e -> assertThat(((A2aTransportException) e).kind())
                            .isEqualTo(A2aTransportException.Kind.UNAVAILABLE));
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("JSON-RPC 错误作为响应返回，不误判为传输异常")
    void jsonRpcErrorReturnedAsResponse() throws IOException {
        HttpServer server = server(200,
                "{\"jsonrpc\":\"2.0\",\"id\":\"1\",\"error\":{\"code\":-32603,\"message\":\"内部错误\"}}", 0);
        try {
            HttpJsonRpcA2aClient client = new HttpJsonRpcA2aClient(url(server),
                    Duration.ofMillis(500), Duration.ofMillis(500));

            JsonRpcResponse response = client.getTask("task-1", null);
            assertThat(response.error()).isNotNull();
            assertThat(response.error().code()).isEqualTo(-32603);
            assertThat(response.error().message()).isEqualTo("内部错误");
        } finally {
            server.stop(0);
        }
    }
}
