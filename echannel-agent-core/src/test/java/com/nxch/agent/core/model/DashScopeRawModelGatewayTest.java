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

class DashScopeRawModelGatewayTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String startServer(String responseBody, AtomicReference<String> capturedBody) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange exchange) -> {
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
              "choices": [{"message": {"content": "已理解图片"}}],
              "usage": {"prompt_tokens": 10, "completion_tokens": 4}
            }
            """;

    @Test
    void multimodalMessageSerializesTextAndImageUrlBlocks() throws IOException {
        AtomicReference<String> body = new AtomicReference<>();
        String base = startServer(OK_RESPONSE, body);
        DashScopeRawModelGateway gateway = new DashScopeRawModelGateway(
                base, "test-key", "qwen-vl-plus", 3000L, 60000L);

        ModelMessage user = ModelMessage.withBlocks("user", "这张图里的报错原因是什么", List.of(
                ModelContentBlock.text("这张图里的报错原因是什么"),
                ModelContentBlock.imageUrl("data:image/png;base64,AAAA")));
        gateway.chat(List.of(ModelMessage.system("助手"), user), ModelOptions.defaults());

        assertThat(body.get())
                .contains("\"type\":\"text\"")
                .contains("\"type\":\"image_url\"")
                .contains("\"url\":\"data:image/png;base64,AAAA\"")
                .contains("\"role\":\"user\"");
    }

    @Test
    void plainTextMessageKeepsStringContentPath() throws IOException {
        AtomicReference<String> body = new AtomicReference<>();
        String base = startServer(OK_RESPONSE, body);
        DashScopeRawModelGateway gateway = new DashScopeRawModelGateway(
                base, "test-key", "qwen-plus", 3000L, 60000L);

        gateway.chat(List.of(ModelMessage.user("你好")), ModelOptions.defaults());

        assertThat(body.get())
                .contains("\"content\":\"你好\"")
                .doesNotContain("image_url");
    }

    @Test
    void supportsMultimodalFollowsConfiguredModel() {
        DashScopeRawModelGateway vl = new DashScopeRawModelGateway(
                "http://127.0.0.1:1", "k", "qwen-vl-plus", 1000L, 1000L);
        DashScopeRawModelGateway text = new DashScopeRawModelGateway(
                "http://127.0.0.1:1", "k", "qwen-plus", 1000L, 1000L);

        assertThat(vl.supportsMultimodal()).isTrue();
        assertThat(text.supportsMultimodal()).isFalse();
    }
}
