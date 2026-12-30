package com.nxch.agent.app.monolith;

import com.nxch.agent.core.a2a.A2aClient;
import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.A2aMessage;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTaskStatus;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcRequest;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.runtime.a2a.A2aRuntimeEndpoint;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 模块化单体的进程内 A2A 客户端：直接复用运行时 A2A 端点的任务登记、去重、
 * GetTask 与只读分析解析逻辑，不经过 8082 端口的 HTTP 往返。
 *
 * <p>工作流分析委托与 app 的 {@code agent.runtime.mode=a2a} 共用本实现；
 * 对外 A2A 端点仍由 {@link A2aRuntimeEndpoint} 经模块前缀提供。</p>
 */
@Component
@ConditionalOnProperty(name = "agent.monolith.inprocess", havingValue = "true")
@Slf4j
@RequiredArgsConstructor
public class InProcessRuntimeA2aClient implements A2aClient {

    private final A2aRuntimeEndpoint endpoint;

    @Override
    public A2aProtocol.AgentCard discover() {
        return endpoint.agentCard();
    }

    @Override
    public JsonRpcResponse sendMessage(String text, Map<String, Object> extraParams, A2aCallContext context) {
        // 与 HTTP JSON 反序列化后的结构保持一致：端点按 Map 解析 message.parts
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "user");
        message.put("messageId", UUID.randomUUID().toString());
        message.put("parts", List.of(Map.of("kind", "text", "text", text == null ? "" : text)));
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
        String userId = context == null ? null : context.userId();
        String traceId = context == null ? null : context.traceId();
        String taskId = context == null ? null : context.taskId();
        String allowedTools = context == null ? null : context.allowedTools();
        JsonRpcRequest request = new JsonRpcRequest(A2aProtocol.JSONRPC_VERSION,
                UUID.randomUUID().toString(), method, params);
        return InProcessContext.call(userId, traceId, taskId, () -> {
            ResponseEntity<JsonRpcResponse> response = endpoint.jsonRpc(request, userId, traceId, taskId, allowedTools);
            if (response == null || response.getBody() == null) {
                throw new IllegalStateException("A2A 运行时无响应");
            }
            JsonRpcResponse body = response.getBody();
            return new JsonRpcResponse(body.jsonrpc(), body.id(), toMapShape(body.result()), body.error());
        });
    }

    /**
     * 进程内端点返回 {@link A2aTask} 对象，HTTP 客户端返回的是 JSON 反序列化后的 Map；
     * 这里转换成同一形状，保证调用方（委托解析、app 运行时适配）按 Map 结构解析一致。
     */
    private static Object toMapShape(Object result) {
        if (!(result instanceof A2aTask task)) {
            return result;
        }
        Map<String, Object> status = new LinkedHashMap<>();
        A2aTaskStatus taskStatus = task.status();
        status.put("state", taskStatus == null ? null : taskStatus.state());
        if (taskStatus != null && taskStatus.message() != null) {
            A2aMessage message = taskStatus.message();
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("role", message.role());
            msg.put("messageId", message.messageId());
            msg.put("parts", message.parts() == null ? List.of() : message.parts().stream()
                    .map(part -> {
                        Map<String, Object> map = new LinkedHashMap<>();
                        map.put("kind", part.kind());
                        map.put("text", part.text());
                        return map;
                    }).toList());
            status.put("message", msg);
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("kind", task.kind());
        map.put("id", task.id());
        map.put("contextId", task.contextId());
        map.put("status", status);
        map.put("history", List.of());
        map.put("metadata", task.metadata() == null ? Map.of() : task.metadata());
        return map;
    }
}
