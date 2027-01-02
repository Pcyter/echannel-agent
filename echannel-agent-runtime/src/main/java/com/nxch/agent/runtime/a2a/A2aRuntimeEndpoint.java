package com.nxch.agent.runtime.a2a;

import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.core.a2a.A2aProtocol.AgentCard;
import com.nxch.agent.core.a2a.A2aProtocol.AgentInterface;
import com.nxch.agent.core.a2a.A2aProtocol.AgentSkill;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcRequest;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.AnswerStream;
import com.nxch.agent.core.runtime.InterjectionState;
import com.nxch.agent.core.runtime.InterjectionUpdate;
import com.nxch.agent.core.runtime.TurnControl;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.runtime.dialogue.UserFacingText;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 独立问答运行时的 A2A 1.0 服务端：发布 AgentCard 并提供 SendMessage / GetTask。
 *
 * <p>调用方身份与追踪头（{@code X-User-Id}、{@code X-Trace-Id}、{@code X-Task-Id}）
 * 由网关透传，运行时在自身守门链路重新校验；不把「来自内部服务」视为已授权。</p>
 *
 * <p>需求分析委托异步执行：SendMessage 登记任务后立即返回 working 状态，
 * 后台线程完成分析并落盘终态，调用方按同一任务标识经 GetTask 轮询取回结果；
 * 同一任务标识已有在跑分析时不重复发起第二轮。对话链路仍保持同步返回。</p>
 */
@RestController
@RequestMapping
@Slf4j
public class A2aRuntimeEndpoint {

    private final AgentRuntime runtime;
    private final A2aTaskStore tasks;
    private final String baseUrl;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    /** 运行时侧活动轮控制：键 userId|sessionId|taskId，供 interject / cancel 控制方法命中。 */
    private final ConcurrentHashMap<String, TurnControl> activeControls = new ConcurrentHashMap<>();

    public A2aRuntimeEndpoint(AgentRuntime runtime,
                              A2aTaskStore tasks,
                              @Value("${agent.a2a.base-url:http://localhost:8082}") String baseUrl) {
        this.runtime = runtime;
        this.tasks = tasks;
        this.baseUrl = baseUrl;
    }

    /**
     * A2A 1.0 AgentCard。
     *
     * <p>仅声明已实现的 JSONRPC 绑定；调用方按声明选择传输，不得尝试未实现的端点。</p>
     */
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
                        new AgentInterface("JSONRPC", A2aProtocol.PROTOCOL_VERSION, rpcUrl)),
                Map.of("streaming", true, "stateTransitionHistory", true),
                List.of(
                        new AgentSkill("dialogue_qa", "多轮记忆问答",
                                "基于会话槽位与历史的多轮思考问答；写操作需显式授权",
                                List.of("dialogue", "reasoning", "tools")),
                        new AgentSkill("requirement_analysis", "需求分析委托",
                                "只读需求分析：多轮推理产出结构化分析结论，写操作需显式授权",
                                List.of("workflow", "analysis", "read-only"))),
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
                case A2aProtocol.METHOD_INTERJECT -> ResponseEntity.ok(interjectTask(id, params, userId, trace));
                case A2aProtocol.METHOD_CANCEL -> ResponseEntity.ok(cancelTask(id, params, userId, trace));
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
        boolean delegation = A2aProtocol.SKILL_REQUIREMENT_ANALYSIS.equals(
                firstText(params.get(A2aProtocol.PARAM_ANALYSIS_MODE), ""));
        String input = delegation ? delegationInput(params, text) : text;
        String sessionId = firstText(params.get("sessionId"), firstText(raw.get("contextId"), ""));
        String resolvedTaskId = firstText(params.get("taskId"),
                TraceContext.taskId().orElse("a2a-" + UUID.randomUUID()));
        if (delegation) {
            return sendDelegationAsync(id, resolvedTaskId, sessionId, input, userId, traceId);
        }

        A2aTask existing = tasks.findCompleted(resolvedTaskId).orElse(null);
        if (existing != null) {
            return JsonRpcResponse.ok(id, existing);
        }
        List<String> allowed = allowedTools == null || allowedTools.isBlank()
                ? List.of()
                : List.of(allowedTools.split(",")).stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        A2aTask task = executeTask(resolvedTaskId, sessionId, input, userId, traceId, allowed, false);
        tasks.save(resolvedTaskId, task);
        return JsonRpcResponse.ok(id, task);
    }

    /**
     * 需求分析委托：登记进行中任务后立即返回 working，后台执行完整分析；
     * 同一任务标识已有非 failed 任务时直接复用，不重复发起分析。
     */
    private JsonRpcResponse sendDelegationAsync(String id, String taskId, String sessionId,
                                                String input, String userId, String traceId) {
        Map<String, Object> workingMetadata = new LinkedHashMap<>(A2aTaskStore.currentMetadata());
        String contextId = sessionId == null || sessionId.isBlank() ? taskId : sessionId;
        A2aTask working = A2aTask.of(taskId, contextId, A2aProtocol.TASK_STATE_WORKING,
                "需求分析进行中", workingMetadata);
        Optional<A2aTask> existing = tasks.beginTask(taskId, working);
        if (existing.isPresent()) {
            log.info("A2A 委托任务复用 taskId={} state={} traceId={}", taskId,
                    existing.get().status() == null ? "" : existing.get().status().state(), traceId);
            return JsonRpcResponse.ok(id, existing.get());
        }
        long startedNanos = System.nanoTime();
        try {
            executor.execute(() -> runDelegation(taskId, sessionId, input, userId, traceId, startedNanos));
        } catch (RuntimeException e) {
            log.warn("A2A 委托任务提交失败 taskId={} traceId={}", taskId, traceId, e);
            A2aTask failed = failedTask(taskId, sessionId, userId, traceId, "问答服务暂不可用，请稍后重试");
            tasks.save(taskId, failed);
            return JsonRpcResponse.ok(id, failed);
        }
        log.info("A2A 委托任务已登记并返回进行中 taskId={} traceId={}", taskId, traceId);
        return JsonRpcResponse.ok(id, working);
    }

    private void runDelegation(String taskId, String sessionId, String input,
                               String userId, String traceId, long startedNanos) {
        TraceContext.set(traceId, taskId, userId);
        try {
            A2aTask task = executeTask(taskId, sessionId, input, userId, traceId, List.of(), true);
            tasks.save(taskId, task);
            log.info("A2A 委托任务完成 taskId={} state={} elapsedMs={}", taskId,
                    task.status() == null ? "" : task.status().state(), elapsedMillis(startedNanos));
        } catch (RuntimeException e) {
            log.warn("A2A 委托任务执行异常 taskId={} elapsedMs={}", taskId,
                    elapsedMillis(startedNanos), e);
            try {
                tasks.save(taskId, failedTask(taskId, sessionId, userId, traceId, "问答服务暂不可用，请稍后重试"));
            } catch (RuntimeException persistError) {
                log.warn("A2A 委托任务失败状态保存失败 taskId={}", taskId, persistError);
            }
        } finally {
            TraceContext.clear();
        }
    }

    private A2aTask executeTask(String resolvedTaskId, String sessionId, String input,
                                String userId, String traceId, List<String> allowed, boolean delegation) {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("traceId", traceId);
        variables.put("taskId", resolvedTaskId);
        if (delegation) {
            variables.put(A2aProtocol.PARAM_ANALYSIS_MODE, A2aProtocol.SKILL_REQUIREMENT_ANALYSIS);
        }
        AgentRequest agentRequest = new AgentRequest(
                sessionId == null || sessionId.isBlank() ? resolvedTaskId : sessionId,
                input, allowed, variables, AgentRequest.DEFAULT_MAX_ROUNDS);
        ToolContext toolContext = new ToolContext(userId, "nxch", List.of(), "local",
                agentRequest.sessionId(), resolvedTaskId, traceId);

        String controlKey = controlKey(userId, agentRequest.sessionId(), resolvedTaskId);
        TurnControl control = new TurnControl(true, TurnControl.DEFAULT_INTERJECTION_CAPACITY);
        activeControls.put(controlKey, control);
        AgentReply reply;
        try {
            reply = runtime.invokeStream(agentRequest, toolContext, null, AnswerStream.NONE, control, null);
        } finally {
            activeControls.remove(controlKey, control);
        }
        boolean denied = authorizationDenied(reply);
        String state = switch (reply.status()) {
            case NEEDS_CLARIFICATION -> A2aProtocol.TASK_STATE_INPUT_REQUIRED;
            case CANCELLED -> A2aProtocol.TASK_STATE_CANCELLED;
            case DEGRADED -> denied ? A2aProtocol.TASK_STATE_AUTH_REQUIRED : A2aProtocol.TASK_STATE_FAILED;
            default -> A2aProtocol.TASK_STATE_COMPLETED;
        };
        String output = reply.text() == null ? "" : reply.text();
        if (reply.status() == TurnStatus.CANCELLED && output.isBlank()) {
            output = "已停止";
        }
        if (reply.degraded() && (output.isBlank() || !A2aProtocol.TASK_STATE_COMPLETED.equals(state))) {
            output = "问答服务暂不可用，请稍后重试";
        }
        Map<String, Object> metadata = new LinkedHashMap<>(A2aTaskStore.currentMetadata());
        if (!reply.memoryChanges().isEmpty()) {
            metadata.put("memoryChanges", reply.memoryChanges());
        }
        if (delegation) {
            RequirementAnalysisParser.Parsed parsed = reply.degraded()
                    ? new RequirementAnalysisParser.Parsed(
                            UserFacingText.reason(reply.degradeReason(), traceId), List.of(), List.of())
                    : RequirementAnalysisParser.parse(output);
            String analysisStatus = switch (state) {
                case A2aProtocol.TASK_STATE_INPUT_REQUIRED -> A2aProtocol.ANALYSIS_NEEDS_CLARIFICATION;
                case A2aProtocol.TASK_STATE_AUTH_REQUIRED -> A2aProtocol.ANALYSIS_AUTHORIZATION_REQUIRED;
                case A2aProtocol.TASK_STATE_FAILED -> A2aProtocol.ANALYSIS_DEGRADED;
                default -> A2aProtocol.ANALYSIS_COMPLETED;
            };
            metadata.putAll(A2aProtocol.analysisMetadata(new A2aProtocol.RequirementAnalysis(
                    analysisStatus, parsed.summary(), parsed.risks(), parsed.suggestions(),
                    resolvedTaskId)));
        }
        return A2aTask.of(resolvedTaskId, agentRequest.sessionId(), state, output, metadata);
    }

    private A2aTask failedTask(String taskId, String sessionId, String userId, String traceId, String message) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("userId", userId == null ? "" : userId);
        metadata.put("traceId", traceId == null ? "" : traceId);
        metadata.put("taskId", taskId);
        metadata.putAll(A2aProtocol.analysisMetadata(new A2aProtocol.RequirementAnalysis(
                A2aProtocol.ANALYSIS_DEGRADED, message, List.of(), List.of(), taskId)));
        String contextId = sessionId == null || sessionId.isBlank() ? taskId : sessionId;
        return A2aTask.of(taskId, contextId, A2aProtocol.TASK_STATE_FAILED, message, metadata);
    }

    /** 写工具未获授权而被守门拒绝：单独成态，调用方据此提示「需授权」而不是笼统失败。 */
    private static boolean authorizationDenied(AgentReply reply) {
        String reason = reply.degradeReason();
        return reply.degraded() && reason != null
                && (reason.contains("ToolNotAllowed") || reason.contains("授权"));
    }

    /** 组装只读需求分析输入；要求固定 Markdown 小标题，便于被调侧解析成结构化产物。 */
    private static String delegationInput(Map<String, Object> params, String fallbackText) {
        String reqCode = firstText(params.get(A2aProtocol.PARAM_REQUIREMENT_CODE), "");
        String title = firstText(params.get(A2aProtocol.PARAM_REQUIREMENT_TITLE), "");
        String description = firstText(params.get(A2aProtocol.PARAM_REQUIREMENT_DESCRIPTION), "");
        String priority = firstText(params.get(A2aProtocol.PARAM_REQUIREMENT_PRIORITY), "");
        String requirement = title.isBlank() && description.isBlank()
                ? "需求内容：\n" + fallbackText
                : "需求编号：" + (reqCode.isBlank() ? "未提供" : reqCode) + "\n"
                + "需求标题：" + title + "\n"
                + "需求描述：" + description + "\n"
                + "优先级：" + (priority.isBlank() ? "未指定" : priority);
        String dataRule = reqCode.isBlank()
                ? ""
                : "提供了需求编号时，必须先按该编号精确查询需求平台数据并以查到的真实记录为依据；"
                        + "未查到时明确说明「未查到需求」和置信度低，不得臆测实际状态、版本或方案。\n";
        return "请仅做只读需求分析（不要修改任何数据）。" + dataRule
                + "严格按下面三个 Markdown 二级标题输出中文内容，每个标题独占一行，风险点与建议用列表：\n"
                + "## 摘要\n一句话结论，注明数据依据与置信度（高/中/低）\n"
                + "## 风险点\n最多 3 条\n"
                + "## 建议\n最多 3 条\n\n"
                + requirement;
    }

    /** 可选控制方法：向本机活动轮追加插话；找不到活动轮时返回可读拒绝结果。 */
    private JsonRpcResponse interjectTask(String id, Map<String, Object> params, String userId, String traceId) {
        String sessionId = firstText(params.get("sessionId"), "");
        String taskId = firstText(params.get("taskId"), TraceContext.taskId().orElse(""));
        String input = firstText(params.get("input"), "");
        TurnControl control = activeControls.get(controlKey(userId, sessionId, taskId));
        Map<String, Object> data = new LinkedHashMap<>();
        if (control == null) {
            data.put("accepted", false);
            data.put("status", "NO_ACTIVE_TURN");
            data.put("message", "当前没有可补充的进行中对话");
            return JsonRpcResponse.ok(id, data);
        }
        InterjectionUpdate update = control.offer(input);
        boolean accepted = update.state() != InterjectionState.REJECTED;
        data.put("accepted", accepted);
        data.put("seq", update.seq());
        data.put("status", update.state().name());
        if (!accepted && update.reason() != null) {
            data.put("message", update.reason());
        }
        return JsonRpcResponse.ok(id, data);
    }

    /** 可选控制方法：停止本机活动轮。 */
    private JsonRpcResponse cancelTask(String id, Map<String, Object> params, String userId, String traceId) {
        String sessionId = firstText(params.get("sessionId"), "");
        String taskId = firstText(params.get("taskId"), TraceContext.taskId().orElse(""));
        String reason = firstText(params.get("reason"), "USER_STOPPED");
        TurnControl control = activeControls.get(controlKey(userId, sessionId, taskId));
        Map<String, Object> data = new LinkedHashMap<>();
        if (control == null) {
            data.put("cancelled", false);
            data.put("reason", "NO_ACTIVE_TURN");
            return JsonRpcResponse.ok(id, data);
        }
        data.put("cancelled", true);
        data.put("reason", control.cancel() ? reason : "ALREADY_CANCELLING");
        return JsonRpcResponse.ok(id, data);
    }

    private static String controlKey(String userId, String sessionId, String taskId) {
        return (userId == null ? "anonymous" : userId) + "|" + (sessionId == null ? "" : sessionId)
                + "|" + (taskId == null ? "" : taskId);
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

    private static long elapsedMillis(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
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
