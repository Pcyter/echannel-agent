package com.nxch.agent.core.a2a;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.core.a2a.A2aProtocol.A2aMessage;
import com.nxch.agent.core.a2a.A2aProtocol.AgentCard;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcRequest;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.core.a2a.A2aProtocol.Part;

import java.nio.charset.StandardCharsets;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 基于 JDK HttpClient 的 A2A 1.0 客户端（HTTP+JSON / JSON-RPC 绑定）。
 *
 * <p>长耗时任务不依赖单次 HTTP 超时：SendMessage 返回任务后由 GetTask 轮询状态，
 * 因此读取超时只影响单次往返，不丢失对端已保存的任务结果。</p>
 */
public class HttpJsonRpcA2aClient implements A2aClient {

    private static final Logger log = LoggerFactory.getLogger(HttpJsonRpcA2aClient.class);

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private final String baseUrl;
    private final HttpClient http;
    private final Duration timeout;

    public HttpJsonRpcA2aClient(String baseUrl, Duration timeout) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    @Override
    public AgentCard discover() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + "/.well-known/agent-card.json"))
                    .header("Accept", "application/json")
                    .timeout(timeout)
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new A2aTransportException("A2A AgentCard 获取失败，状态码 " + response.statusCode());
            }
            AgentCard card = MAPPER.readValue(response.body(), AgentCard.class);
            if (!A2aProtocol.PROTOCOL_VERSION.equals(card.protocolVersion())) {
                throw new A2aTransportException("对端 A2A 协议版本不受支持：" + card.protocolVersion());
            }
            return card;
        } catch (A2aTransportException e) {
            throw e;
        } catch (Exception e) {
            throw new A2aTransportException("A2A 服务暂不可达，请稍后重试");
        }
    }

    @Override
    public JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams, A2aCallContext context) {
        A2aMessage message = new A2aMessage("user", UUID.randomUUID().toString(), List.of(Part.text(text)));
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("protocolVersion", A2aProtocol.PROTOCOL_VERSION);
        params.put("message", message);
        if (extraParams != null) {
            params.putAll(extraParams);
        }
        return call(A2aProtocol.METHOD_SEND_MESSAGE, params, context);
    }

    @Override
    public JsonRpcResponse getTask(String taskId, A2aCallContext context) {
        return call(A2aProtocol.METHOD_GET_TASK, Map.of("id", taskId), context);
    }

    private JsonRpcResponse call(String method, Map<String, Object> params, A2aCallContext context) {
        String rpcUrl = baseUrl + "/a2a";
        try {
            String body = MAPPER.writeValueAsString(new JsonRpcRequest(
                    A2aProtocol.JSONRPC_VERSION, UUID.randomUUID().toString(), method, params));
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(rpcUrl))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("Accept", "application/json")
                    .timeout(timeout)
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            if (context != null) {
                headerIfPresent(builder, "X-User-Id", context.userId());
                headerIfPresent(builder, "X-Trace-Id", context.traceId());
                headerIfPresent(builder, "X-Task-Id", context.taskId());
                headerIfPresent(builder, "X-Allowed-Tools", context.allowedTools());
            }
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new A2aTransportException("A2A 调用失败，状态码 " + response.statusCode());
            }
            JsonNode root = MAPPER.readTree(response.body());
            if (root.hasNonNull("error")) {
                JsonNode err = root.get("error");
                int code = err.path("code").asInt(A2aProtocol.ErrorCode.INTERNAL_ERROR);
                String message = err.path("message").asText("对端返回错误");
                return new JsonRpcResponse(A2aProtocol.JSONRPC_VERSION,
                        root.path("id").asText(), null,
                        new A2aProtocol.JsonRpcError(code, message,
                                err.path("traceId").asText(""), null));
            }
            Object result = root.hasNonNull("result") ? MAPPER.treeToValue(root.get("result"), Object.class) : null;
            return new JsonRpcResponse(A2aProtocol.JSONRPC_VERSION, root.path("id").asText(), result, null);
        } catch (A2aTransportException e) {
            throw e;
        } catch (Exception e) {
            log.warn("A2A 调用失败 url={} method={}", rpcUrl, method, e);
            throw new A2aTransportException("A2A 对端暂不可达，请稍后重试");
        }
    }

    private static void headerIfPresent(HttpRequest.Builder builder, String name, String value) {
        if (value != null && !value.isBlank()) {
            builder.header(name, value);
        }
    }
}
