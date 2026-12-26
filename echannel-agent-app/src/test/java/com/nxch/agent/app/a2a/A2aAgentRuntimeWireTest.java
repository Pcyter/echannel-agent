package com.nxch.agent.app.a2a;

import com.nxch.agent.runtime.rdmp.DialogueExchange;
import com.nxch.agent.runtime.rdmp.DialogueSlots;
import com.nxch.agent.core.a2a.HttpJsonRpcA2aClient;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.tool.ToolContext;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A2A 真实 HTTP 序列化回归：请求体必须是纯 JSON-RPC 2.0 负载，
 * 不可把 Java 内部槽位交换对象（DialogueExchange）写入跨进程报文。
 */
class A2aAgentRuntimeWireTest {

    @Test
    @DisplayName("携带 DialogueExchange 的请求可序列化并经 HTTP A2A 正常返回")
    void wirePayloadIsJsonSerializable() throws IOException {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/a2a", exchange -> {
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = ("{\"jsonrpc\":\"2.0\",\"id\":\"req-1\",\"result\":{"
                    + "\"kind\":\"task\",\"id\":\"task-1\",\"contextId\":\"session-1\","
                    + "\"status\":{\"state\":\"completed\",\"message\":{\"text\":\"已收到：你好\"}},"
                    + "\"artifacts\":[],\"metadata\":{}}}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            A2aAgentRuntime runtime = new A2aAgentRuntime(
                    new HttpJsonRpcA2aClient("http://127.0.0.1:" + port, Duration.ofSeconds(5)));
            ToolContext context = new ToolContext(
                    "user-1", "nxch", List.of(), "local", "session-1", "task-1", "trace-1");
            AgentRequest request = new AgentRequest(
                    "session-1", "你好", List.of(),
                    Map.of("dialogueExchange", new DialogueExchange(DialogueSlots.empty())),
                    AgentRequest.DEFAULT_MAX_ROUNDS);

            AgentReply reply = runtime.invoke(request, context);

            assertThat(reply.degraded()).isFalse();
            assertThat(reply.status()).isEqualTo(TurnStatus.COMPLETED);
            assertThat(reply.text()).isEqualTo("已收到：你好");
            assertThat(capturedBody.get())
                    .contains("\"jsonrpc\":\"2.0\"")
                    .contains("\"sessionId\":\"session-1\"")
                    .contains("\"taskId\":\"task-1\"")
                    .contains("\"text\":\"你好\"")
                    .doesNotContain("dialogueExchange");
        } finally {
            server.stop(0);
        }
    }
}
