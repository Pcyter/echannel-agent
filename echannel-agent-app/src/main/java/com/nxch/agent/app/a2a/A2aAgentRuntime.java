package com.nxch.agent.app.a2a;

import com.nxch.agent.core.a2a.A2aClient;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.AnswerStream;
import com.nxch.agent.core.runtime.InterjectionUpdate;
import com.nxch.agent.core.runtime.MemoryChange;
import com.nxch.agent.core.runtime.TurnControl;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.tool.ToolContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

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
@Slf4j
@RequiredArgsConstructor
public class A2aAgentRuntime implements AgentRuntime {

    private final A2aClient client;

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
                    turnStatus, List.of(), null, memoryChangesOf(response.result()));
        } catch (RuntimeException e) {
            log.warn("A2A 问答对端不可达 traceId={}", callContext.traceId(), e);
            return AgentReply.degraded(taskId, "问答服务暂不可用，请稍后重试", "A2A 对端不可达");
        }
    }

    @Override
    public AgentReply invokeStream(AgentRequest request, ToolContext context,
                                   Consumer<com.nxch.agent.core.runtime.ThinkingEvent> progress,
                                   AnswerStream answer, TurnControl control,
                                   Consumer<InterjectionUpdate> interjectionSink) {
        if (control == null) {
            return invokeStream(request, context, progress, answer);
        }
        if (interjectionSink != null) {
            control.setListener(interjectionSink);
        }
        String taskId = context.taskId() == null || context.taskId().isBlank()
                ? "a2a-" + UUID.randomUUID()
                : context.taskId();
        A2aClient.A2aCallContext callContext = new A2aClient.A2aCallContext(
                context.userId(), TraceContext.traceId().orElse(context.traceId()), taskId,
                request.sessionId(), String.join(",", request.allowedTools()));
        control.bindCancelAction(() -> {
            try {
                JsonRpcResponse response = client.cancel(request.sessionId(), taskId, "USER_STOPPED", callContext);
                if (response != null && response.error() != null) {
                    log.info("A2A 停止控制返回错误，已由本端终态收口 code={}", response.error().code());
                }
            } catch (RuntimeException e) {
                log.warn("A2A 停止控制转发失败，已由本端终态收口 traceId={}", callContext.traceId());
            }
        });
        control.bindInterruptAction(text -> {
            JsonRpcResponse response = client.interject(request.sessionId(), taskId, text, callContext);
            if (response == null || response.error() != null) {
                String reason = response == null || response.error() == null
                        ? "当前运行模式暂不支持补充"
                        : "当前运行模式暂不支持补充：" + response.error().message();
                throw new IllegalStateException(reason);
            }
        });
        AgentReply reply = invoke(request, context);
        if (control.isCancelled()) {
            return new AgentReply(taskId, reply.text() == null ? "" : reply.text(), List.of(),
                    Confidence.LOW, List.of(), reply.usage(), false, null, TurnStatus.CANCELLED,
                    reply.steps(), null, reply.memoryChanges());
        }
        return reply;
    }

    @Override
    public AgentReply invokeStream(AgentRequest request, ToolContext context,
                                   Consumer<com.nxch.agent.core.runtime.ThinkingEvent> progress,
                                   TurnControl control,
                                   Consumer<InterjectionUpdate> interjectionSink) {
        return invokeStream(request, context, progress, AnswerStream.NONE, control, interjectionSink);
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

    /**
     * A2A 任务 metadata.memoryChanges 是本变更的可选扩展；旧对端没有该字段时返回空列表，
     * 不虚构变更。跨进程反序列化后条目为 Map，这里只保留白名单字段。
     */
    private static List<MemoryChange> memoryChangesOf(Object result) {
        Object raw = null;
        if (result instanceof A2aTask task && task.metadata() != null) {
            raw = task.metadata().get("memoryChanges");
        } else if (result instanceof Map<?, ?> map && map.get("metadata") instanceof Map<?, ?> metadata) {
            raw = metadata.get("memoryChanges");
        }
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            return List.of();
        }
        ArrayList<MemoryChange> changes = new ArrayList<>();
        for (Object item : list) {
            if (item instanceof MemoryChange change) {
                changes.add(change);
            } else if (item instanceof Map<?, ?> map) {
                Object action = map.get("action");
                Object field = map.get("field");
                Object label = map.get("label");
                Object newValue = map.get("newValue");
                if (action != null && label != null) {
                    changes.add(new MemoryChange(
                            String.valueOf(action),
                            field == null ? null : String.valueOf(field),
                            String.valueOf(label),
                            newValue == null ? null : String.valueOf(newValue)));
                }
            }
        }
        return List.copyOf(changes);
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
