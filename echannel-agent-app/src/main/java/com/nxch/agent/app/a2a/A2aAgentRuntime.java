package com.nxch.agent.app.a2a;

import com.nxch.agent.core.a2a.A2aClient;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.tool.ToolContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * app 侧的 A2A 运行时适配：把统一 {@link AgentRuntime} 端口桥接到独立问答服务。
 *
 * <p>仅在 {@code agent.runtime.mode=a2a} 时生效。此时 app 不再构建 ReActAgent、
 * 不再执行工具，只保留 {@code ChatController} 契约与共享编排；回滚时切回
 * {@code embedded} 即可恢复内嵌运行时。</p>
 */
@Component
@Primary
@ConditionalOnProperty(name = "agent.runtime.mode", havingValue = "a2a")
public class A2aAgentRuntime implements AgentRuntime {

    private static final Logger log = LoggerFactory.getLogger(A2aAgentRuntime.class);

    private final A2aClient client;

    public A2aAgentRuntime(A2aClient client) {
        this.client = client;
    }

    @Override
    public AgentReply invoke(AgentRequest request, ToolContext context) {
        String taskId = context.taskId() == null || context.taskId().isBlank()
                ? "a2a-" + UUID.randomUUID()
                : context.taskId();
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("sessionId", request.sessionId());
        params.put("taskId", taskId);
        params.put("maxRounds", request.maxRounds());

        A2aClient.A2aCallContext callContext = new A2aClient.A2aCallContext(
                context.userId(),
                TraceContext.traceId().orElse(context.traceId()),
                taskId,
                request.sessionId(),
                String.join(",", request.allowedTools()));

        try {
            JsonRpcResponse response = client.sendMessage(request.input(), params, callContext);
            if (response.error() != null) {
                log.warn("A2A 问答调用失败 code={} traceId={}", response.error().code(), callContext.traceId());
                return AgentReply.degraded(taskId, "问答服务暂不可用，请稍后重试", response.error().message());
            }
            String state = stateOf(response.result());
            String text = textOf(response.result());
            boolean failed = "failed".equals(state);
            TurnStatus turnStatus = "input-required".equals(state)
                    ? TurnStatus.NEEDS_CLARIFICATION
                    : failed ? TurnStatus.DEGRADED : TurnStatus.COMPLETED;
            return new AgentReply(taskId, failed ? "问答服务暂不可用，请稍后重试" : text,
                    List.of(), failed ? Confidence.LOW : Confidence.HIGH, List.of(),
                    Usage.unavailable(), failed, failed ? "A2A 对端任务失败" : null,
                    turnStatus, List.of(), null);
        } catch (RuntimeException e) {
            log.warn("A2A 问答对端不可达 traceId={}", callContext.traceId(), e);
            return AgentReply.degraded(taskId, "问答服务暂不可用，请稍后重试", "A2A 对端不可达");
        }
    }

    private static String stateOf(Object result) {
        if (result instanceof A2aTask task && task.status() != null) {
            return task.status().state() == null ? "completed" : task.status().state();
        }
        if (result instanceof Map<?, ?> raw && raw.get("status") instanceof Map<?, ?> status) {
            return status.get("state") == null ? "completed" : String.valueOf(status.get("state"));
        }
        return "completed";
    }

    private static String textOf(Object result) {
        if (result instanceof A2aTask task && task.status() != null && task.status().message() != null) {
            return task.status().message().text();
        }
        if (result instanceof Map<?, ?> raw && raw.get("status") instanceof Map<?, ?> status
                && status.get("message") instanceof Map<?, ?> message) {
            if (message.get("text") != null) {
                return String.valueOf(message.get("text"));
            }
            if (message.get("parts") instanceof List<?> parts) {
                StringBuilder sb = new StringBuilder();
                for (Object part : parts) {
                    if (part instanceof Map<?, ?> p && p.get("text") != null) {
                        sb.append(p.get("text"));
                    }
                }
                return sb.toString();
            }
        }
        return "";
    }
}
