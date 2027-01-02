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

class OllamaRawModelGatewayTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void imageBlocksAreDroppedAndTextIsKept() throws IOException {
        AtomicReference<String> captured = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", (HttpExchange exchange) -> {
            try (InputStream in = exchange.getRequestBody()) {
                captured.set(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
            byte[] bytes = "{\"message\":{\"content\":\"ok\"},\"prompt_eval_count\":1,\"eval_count\":1}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        OllamaRawModelGateway gateway = new OllamaRawModelGateway(base, "qwen2.5:7b", 3000L, 60000L);

        ModelMessage user = ModelMessage.withBlocks("user", "图里是什么", List.of(
                ModelContentBlock.text("图里是什么"),
                ModelContentBlock.imageUrl("data:image/png;base64,AAAA")));
        ModelResponse response = gateway.chat(List.of(user), ModelOptions.defaults());

        assertThat(response.content()).isEqualTo("ok");
        assertThat(captured.get())
                .contains("\"content\":\"图里是什么\"")
                .doesNotContain("image_url")
                .doesNotContain("base64");
        assertThat(gateway.supportsMultimodal()).isFalse();
    }
}
