package com.nxch.agent.graph.a2a;

import com.nxch.agent.core.a2a.A2aClient;
import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.AgentCard;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis;
import com.nxch.agent.graph.config.GraphA2aProperties;
import com.nxch.agent.graph.workflow.A2aDelegationException;
import com.nxch.agent.graph.workflow.RequirementAnalysisDelegator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 经 A2A 1.0 把需求分析委托给独立 AgentScope 问答运行时。
 *
 * <p>只按对端 AgentCard 声明的能力发起只读委托：空写授权、确定性任务标识、GetTask 轮询，
 * 失败统一转为可读中文 {@link A2aDelegationException} 并保留任务标识。</p>
 */
@Component
@Slf4j
public class A2aRequirementAnalysisDelegator implements RequirementAnalysisDelegator {

    private final A2aClient client;
    private final GraphA2aProperties properties;

    public A2aRequirementAnalysisDelegator(A2aClient client, GraphA2aProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    @Override
    public RequirementAnalysis analyze(AnalysisCommand command) {
        if (!properties.delegateEnabled()) {
            return null;
        }
        String delegatedTaskId = delegatedTaskId(command.workflowId());
        String sessionId = "wf-" + command.workflowId();
        A2aClient.A2aCallContext context = new A2aClient.A2aCallContext(
                command.userId() == null || command.userId().isBlank()
                        ? "graph-workflow" : command.userId(),
                command.traceId(), delegatedTaskId, sessionId, "");

        AgentCard card;
        try {
            card = client.discover();
        } catch (RuntimeException e) {
            log.warn("A2A 委托分析：AgentCard 不可达 workflowId={} taskId={}",
                    command.workflowId(), delegatedTaskId);
            throw new A2aDelegationException("需求分析能力暂不可用，请稍后重试", delegatedTaskId);
        }
        if (card.skills() == null || card.skills().stream()
                .noneMatch(skill -> A2aProtocol.SKILL_REQUIREMENT_ANALYSIS.equals(skill.id()))) {
            throw new A2aDelegationException("对端暂不支持需求分析能力，请稍后重试", delegatedTaskId);
        }
        if (card.supportedInterfaces() == null || card.supportedInterfaces().stream().noneMatch(
                iface -> "JSONRPC".equals(iface.protocolBinding())
                        && A2aProtocol.PROTOCOL_VERSION.equals(iface.protocolVersion()))) {
            throw new A2aDelegationException("对端暂不支持所需的 A2A 传输绑定，请稍后重试", delegatedTaskId);
        }

        Map<String, Object> extraParams = new LinkedHashMap<>();
        extraParams.put("taskId", delegatedTaskId);
        extraParams.put("sessionId", sessionId);
        extraParams.put(A2aProtocol.PARAM_ANALYSIS_MODE, A2aProtocol.SKILL_REQUIREMENT_ANALYSIS);
        extraParams.put(A2aProtocol.PARAM_REQUIREMENT_TITLE, safe(command.title()));
        extraParams.put(A2aProtocol.PARAM_REQUIREMENT_DESCRIPTION, safe(command.description()));
        extraParams.put(A2aProtocol.PARAM_REQUIREMENT_PRIORITY, safe(command.priority()));

        // 先按确定性任务标识查一次：对端已完成则直接复用，不重复发起分析（跨重启同样生效）
        Map<?, ?> result = existingTask(delegatedTaskId, context);
        if (result == null) {
            JsonRpcResponse response;
            try {
                response = client.sendMessage(
                        "请对需求进行只读分析，不要修改任何数据，并用中文给出分析摘要、风险点与建议。",
                        extraParams, context);
            } catch (RuntimeException e) {
                log.warn("A2A 委托分析：SendMessage 不可达 workflowId={} taskId={}",
                        command.workflowId(), delegatedTaskId);
                throw new A2aDelegationException("需求分析服务暂不可达，请稍后重试", delegatedTaskId);
            }
            if (response.error() != null) {
                log.warn("A2A 委托分析：SendMessage 返回错误 code={} workflowId={}",
                        response.error().code(), command.workflowId());
                throw new A2aDelegationException("需求分析服务暂不可用，请稍后重试", delegatedTaskId);
            }
            result = asMap(response.result());
        }

        long deadline = System.nanoTime() + Duration.ofMillis(properties.delegateTimeoutMs()).toNanos();
        while (true) {
            String state = stateOf(result);
            if (isTerminal(state)) {
                return handle(state, analysisOf(result), delegatedTaskId);
            }
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new A2aDelegationException("需求分析暂未返回，请稍后重试", delegatedTaskId);
            }
            try {
                Thread.sleep(Math.min(200L, Math.max(10L, Duration.ofNanos(remaining).toMillis())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new A2aDelegationException("需求分析暂未返回，请稍后重试", delegatedTaskId);
            }
            JsonRpcResponse polled;
            try {
                polled = client.getTask(delegatedTaskId, context);
            } catch (RuntimeException e) {
                log.warn("A2A 委托分析：GetTask 不可达 taskId={}", delegatedTaskId);
                throw new A2aDelegationException("需求分析服务暂不可达，请稍后重试", delegatedTaskId);
            }
            if (polled.error() != null) {
                throw new A2aDelegationException("需求分析服务暂不可用，请稍后重试", delegatedTaskId);
            }
            result = asMap(polled.result());
        }
    }

    /**
     * 查对端是否已有同一任务的结果。
     *
     * <p>已完成 / 执行中 / 等待输入 / 需授权的任务直接交给后续轮询处理，不再重复发消息；
     * 查询失败或任务不存在返回 {@code null}，走正常委托；已失败的任务允许重新发起一次分析。</p>
     */
    private Map<?, ?> existingTask(String taskId, A2aClient.A2aCallContext context) {
        JsonRpcResponse existing;
        try {
            existing = client.getTask(taskId, context);
        } catch (RuntimeException e) {
            // 对端不可达由 SendMessage 统一报错，这里不重复判定
            return null;
        }
        if (existing == null || existing.error() != null || existing.result() == null) {
            return null;
        }
        Map<?, ?> task = asMap(existing.result());
        String state = stateOf(task);
        if (state.isBlank() || "failed".equals(state)) {
            return null;
        }
        return task;
    }

    private static boolean isTerminal(String state) {
        return "completed".equals(state) || "input-required".equals(state)
                || "failed".equals(state) || A2aProtocol.TASK_STATE_AUTH_REQUIRED.equals(state);
    }

    /** 终态口径：需授权与信息不足分开报，避免把「缺授权」说成「描述不清」。 */
    private static RequirementAnalysis handle(String state, RequirementAnalysis analysis, String taskId) {
        if (A2aProtocol.TASK_STATE_AUTH_REQUIRED.equals(state)
                || (analysis != null && A2aProtocol.ANALYSIS_AUTHORIZATION_REQUIRED.equals(analysis.status()))) {
            throw new A2aDelegationException("需求分析需要写操作授权，已停止本次委托，请确认只读授权配置后重试", taskId);
        }
        if ("input-required".equals(state)
                || (analysis != null && A2aProtocol.ANALYSIS_NEEDS_CLARIFICATION.equals(analysis.status()))) {
            throw new A2aDelegationException("需求分析信息不足，请补充需求描述后重试", taskId);
        }
        if (analysis == null || analysis.status().isBlank() || analysis.summary().isBlank()) {
            throw new A2aDelegationException("需求分析产物暂不可用，请稍后重试", taskId);
        }
        if ("failed".equals(state) || A2aProtocol.ANALYSIS_DEGRADED.equals(analysis.status())) {
            throw new A2aDelegationException("需求分析未能完成，请稍后重试", taskId);
        }
        if (!A2aProtocol.ANALYSIS_COMPLETED.equals(analysis.status())) {
            throw new A2aDelegationException("需求分析产物暂不可用，请稍后重试", taskId);
        }
        return analysis;
    }

    /** 由 workflowId 确定派生任务标识，保证重试与恢复命中远端同一任务。 */
    static String delegatedTaskId(String workflowId) {
        String id = workflowId == null ? "" : workflowId;
        if (id.length() <= 100) {
            return "a2a-analyze-" + id;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(id.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return "a2a-analyze-" + hex.substring(0, 32);
        } catch (Exception e) {
            return "a2a-analyze-" + id.substring(0, 100);
        }
    }

    @SuppressWarnings("unchecked")
    private static RequirementAnalysis analysisOf(Map<?, ?> task) {
        return A2aProtocol.analysisFromMetadata((Map<String, Object>) asMap(task.get("metadata")));
    }

    private static String stateOf(Map<?, ?> task) {
        Object status = task.get("status");
        return status instanceof Map<?, ?> s ? safe(String.valueOf(s.get("state"))) : "";
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static Map<?, ?> asMap(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }
}
