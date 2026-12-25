package com.nxch.agent.runtime.a2a;

import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.A2aMessage;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.core.a2a.A2aProtocol.AgentCard;
import com.nxch.agent.core.a2a.A2aProtocol.AgentInterface;
import com.nxch.agent.core.a2a.A2aProtocol.AgentSkill;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcRequest;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.tool.ToolContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 独立问答运行时的 A2A 1.0 服务端：发布 AgentCard 并提供 SendMessage / GetTask。
 *
 * <p>调用方身份与追踪头（{@code X-User-Id}、{@code X-Trace-Id}、{@code X-Task-Id}）
 * 由网关透传，运行时在自身守门链路重新校验；不把「来自内部服务」视为已授权。</p>
 */
@RestController
@RequestMapping
public class A2aRuntimeEndpoint {

    private static final Logger log = LoggerFactory.getLogger(A2aRuntimeEndpoint.class);

    private final AgentRuntime runtime;
    private final A2aTaskStore tasks;
    private final String baseUrl;

    public A2aRuntimeEndpoint(AgentRuntime runtime,
                              A2aTaskStore tasks,
                              @Value("${agent.a2a.base-url:http://localhost:8082}") String baseUrl) {
        this.runtime = runtime;
        this.tasks = tasks;
        this.baseUrl = baseUrl;
    }

    /** A2A 1.0 AgentCard。 */
    @GetMapping("/.well-known/agent-card.json")
    public AgentCard agentCard() {
        String rpcUrl = baseUrl + "/a2a";
        return new AgentCard(
                "echannel-agent-runtime",
                "独立 AgentScope 多轮问答运行时，承接多轮思考、多工具调用与长会话记忆",
                rpcUrl,
                "1.0.0",
                A2aProtocol.PROTOCOL_VERSION,
                "JSONRPC",
                List.of(
                        new AgentInterface("JSONRPC", A2aProtocol.PROTOCOL_VERSION, rpcUrl),
                        new AgentInterface("HTTP+JSON", A2aProtocol.PROTOCOL_VERSION,
                                baseUrl + "/a2a/v1/message:send")),
                Map.of("streaming", true, "stateTransitionHistory", true),
                List.of(new AgentSkill("dialogue_qa", "多轮记忆问答",
                        "基于会话槽位与历史的多轮思考问答；写操作需显式授权",
                        List.of("dialogue", "reasoning", "tools"))),
                List.of("text/plain"),
                List.of("text/plain"));
    }

    /** JSON-RPC 2.0 端点，方法为 A2A 1.0 的 SendMessage / GetTask。 */
    @PostMapping("/a2a")
    public ResponseEntity<JsonRpcResponse> jsonRpc(
            @RequestBody(required = false) JsonRpcRequest request,
            @RequestHeader(value = "X-User-Id", required = false) String userId,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @RequestHeader(value = "X-Task-Id", required = false) String taskId,
            @RequestHeader(value = "X-Allowed-Tools", required = false) String allowedTools) {
        String trace = traceId == null || traceId.isBlank() ? UUID.randomUUID().toString() : traceId;
        String id = request == null ? null : request.id();
        if (request == null || !A2aProtocol.JSONRPC_VERSION.equals(request.jsonrpc())
                || request.method() == null) {
            return ResponseEntity.ok(JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.INVALID_REQUEST,
                    "请求格式不符合 JSON-RPC 2.0", trace));
        }
        Map<String, Object> params = request.params() == null ? Map.of() : request.params();
        Object version = params.get("protocolVersion");
        if (version != null && !A2aProtocol.PROTOCOL_VERSION.equals(String.valueOf(version))) {
            return ResponseEntity.ok(JsonRpcResponse.fail(id,
                    A2aProtocol.ErrorCode.UNSUPPORTED_PROTOCOL_VERSION,
                    "仅支持 A2A 协议版本 1.0", trace));
        }
        if (userId == null || userId.isBlank()) {
            return ResponseEntity.ok(JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.UNAUTHORIZED,
                    "缺少调用方身份标识 X-User-Id", trace));
        }

        TraceContext.set(trace, taskId, userId);
        try {
            return switch (request.method()) {
                case A2aProtocol.METHOD_SEND_MESSAGE -> ResponseEntity.ok(
                        sendMessage(id, params, userId, trace, allowedTools));
                case A2aProtocol.METHOD_GET_TASK -> ResponseEntity.ok(getTask(id, params, trace));
                default -> ResponseEntity.ok(JsonRpcResponse.fail(id,
                        A2aProtocol.ErrorCode.METHOD_NOT_FOUND,
                        "不支持的 A2A 方法：" + request.method(), trace));
            };
        } catch (RuntimeException e) {
            log.warn("A2A 请求处理失败 method={} traceId={}", request.method(), trace, e);
            return ResponseEntity.ok(JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.INTERNAL_ERROR,
                    "问答服务暂不可用，请稍后重试", trace));
        } finally {
            TraceContext.clear();
        }
    }

    private JsonRpcResponse sendMessage(String id, Map<String, Object> params,
                                        String userId, String traceId, String allowedTools) {
        Object messageObj = params.get("message");
        if (!(messageObj instanceof Map<?, ?> raw)) {
            return JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.INVALID_PARAMS,
                    "缺少 message 参数", traceId);
        }
        String text = extractText(raw.get("parts"));
        if (text.isBlank()) {
            return JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.INVALID_PARAMS,
                    "message.parts 中没有可处理的文本内容", traceId);
        }
        String sessionId = firstText(params.get("sessionId"), firstText(raw.get("contextId"), ""));
        String resolvedTaskId = firstText(params.get("taskId"),
                TraceContext.taskId().orElse("a2a-" + UUID.randomUUID()));
        A2aTask existing = tasks.findCompleted(resolvedTaskId).orElse(null);
        if (existing != null) {
            return JsonRpcResponse.ok(id, existing);
        }

        List<String> allowed = allowedTools == null || allowedTools.isBlank()
                ? List.of()
                : List.of(allowedTools.split(",")).stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        AgentRequest agentRequest = new AgentRequest(
                sessionId == null || sessionId.isBlank() ? resolvedTaskId : sessionId,
                text, allowed, Map.of("traceId", traceId, "taskId", resolvedTaskId),
                AgentRequest.DEFAULT_MAX_ROUNDS);
        ToolContext toolContext = new ToolContext(userId, "nxch", List.of(), "local",
                agentRequest.sessionId(), resolvedTaskId, traceId);

        AgentReply reply = runtime.invoke(agentRequest, toolContext);
        String state = switch (reply.status()) {
            case NEEDS_CLARIFICATION -> "input-required";
            case DEGRADED -> "failed";
            default -> "completed";
        };
        String output = reply.text() == null ? "" : reply.text();
        if (reply.degraded() && (output.isBlank() || "failed".equals(state))) {
            output = "问答服务暂不可用，请稍后重试";
        }
        A2aTask task = A2aTask.of(resolvedTaskId, agentRequest.sessionId(), state, output,
                A2aTaskStore.currentMetadata());
        tasks.save(resolvedTaskId, task);
        return JsonRpcResponse.ok(id, task);
    }

    private JsonRpcResponse getTask(String id, Map<String, Object> params, String traceId) {
        Object taskIdObj = params.get("id");
        if (taskIdObj == null || String.valueOf(taskIdObj).isBlank()) {
            return JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.INVALID_PARAMS,
                    "缺少任务标识 id", traceId);
        }
        String taskId = String.valueOf(taskIdObj);
        return tasks.find(taskId)
                .map(task -> JsonRpcResponse.ok(id, task))
                .orElseGet(() -> JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.INVALID_PARAMS,
                        "任务不存在：" + taskId, traceId));
    }

    private static String extractText(Object partsObj) {
        if (!(partsObj instanceof List<?> parts)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Object part : parts) {
            if (part instanceof Map<?, ?> m) {
                Object text = m.get("text");
                if (text != null) {
                    sb.append(text);
                }
            }
        }
        return sb.toString();
    }

    private static String firstText(Object primary, String fallback) {
        if (primary != null && !String.valueOf(primary).isBlank()) {
            return String.valueOf(primary);
        }
        return fallback;
    }
}
