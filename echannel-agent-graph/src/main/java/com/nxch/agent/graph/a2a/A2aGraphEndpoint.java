package com.nxch.agent.graph.a2a;

import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.core.a2a.A2aProtocol.AgentCard;
import com.nxch.agent.core.a2a.A2aProtocol.AgentInterface;
import com.nxch.agent.core.a2a.A2aProtocol.AgentSkill;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcRequest;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.graph.workflow.ApprovalDecision;
import com.nxch.agent.graph.workflow.ApprovalWorkflowService;
import com.nxch.agent.graph.workflow.RequirementWorkflowState;
import com.nxch.agent.graph.dto.WorkflowDtos.WorkflowView;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Graph 需求审批工作流的 A2A 1.0 服务端：发布 AgentCard 并通过 SendMessage / GetTask
 * 暴露「提交 → 中断待审批 → 决策恢复」的跨进程 HITL 能力。
 */
@RestController
@RequestMapping("${agent.graph.a2a.endpoint-prefix:/graph}")
@Slf4j
public class A2aGraphEndpoint {

    private final ApprovalWorkflowService service;
    private final String rpcUrl;

    @Autowired
    public A2aGraphEndpoint(ApprovalWorkflowService service,
                            @Value("${agent.a2a.base-url:http://localhost:8085}") String baseUrl,
                            @Value("${agent.monolith.public-base-url:}") String publicBaseUrl) {
        this.service = service;
        this.rpcUrl = resolveRpcUrl(baseUrl, publicBaseUrl);
    }

    /** 兼容独立启动与既有单测的两参构造。 */
    public A2aGraphEndpoint(ApprovalWorkflowService service, String baseUrl) {
        this(service, baseUrl, "");
    }

    private static String resolveRpcUrl(String baseUrl, String publicBaseUrl) {
        if (publicBaseUrl != null && !publicBaseUrl.isBlank()) {
            String base = publicBaseUrl.endsWith("/")
                    ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1) : publicBaseUrl;
            return base + "/api/graph/a2a";
        }
        String base = baseUrl == null || baseUrl.isBlank() ? "http://localhost:8085" : baseUrl;
        return (base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + "/a2a";
    }

    /**
     * A2A 1.0 AgentCard。
     *
     * <p>仅声明已实现的 JSONRPC 绑定；调用方按声明选择传输，不得尝试未实现的端点。</p>
     */
    @GetMapping("/.well-known/agent-card.json")
    public AgentCard agentCard() {
        return new AgentCard(
                "echannel-agent-graph",
                "需求审批工作流：提交 → 分析 → 审批意见 → 人工中断 → 落库",
                rpcUrl,
                "1.0.0",
                A2aProtocol.PROTOCOL_VERSION,
                "JSONRPC",
                List.of(
                        new AgentInterface("JSONRPC", A2aProtocol.PROTOCOL_VERSION, rpcUrl)),
                Map.of("streaming", false, "stateTransitionHistory", true),
                List.of(new AgentSkill("requirement_approval_workflow", "需求审批工作流",
                        "确定性四阶段审批流程，审批意见生成后暂停等待人工批准/修改/驳回",
                        List.of("workflow", "approval", "hitl"))),
                List.of("text/plain", "application/json"),
                List.of("application/json"));
    }

    /** JSON-RPC 2.0 端点。 */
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
                        sendMessage(id, params, trace, userId, allowedTools));
                case A2aProtocol.METHOD_GET_TASK -> ResponseEntity.ok(getTask(id, params, trace));
                default -> ResponseEntity.ok(JsonRpcResponse.fail(id,
                        A2aProtocol.ErrorCode.METHOD_NOT_FOUND,
                        "不支持的 A2A 方法：" + request.method(), trace));
            };
        } catch (RuntimeException e) {
            log.warn("A2A 工作流请求处理失败 method={} traceId={}", request.method(), trace, e);
            return ResponseEntity.ok(JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.INTERNAL_ERROR,
                    "工作流服务暂不可用，请稍后重试", trace));
        } finally {
            TraceContext.clear();
        }
    }

    private JsonRpcResponse sendMessage(String id, Map<String, Object> params,
                                        String traceId, String userId, String allowedTools) {
        String action = text(params.get("action"));
        String workflowId = text(params.get("workflowId"));
        if (workflowId.isBlank()) {
            workflowId = text(params.get("taskId"));
        }
        if (workflowId.isBlank()) {
            workflowId = "wf-" + UUID.randomUUID();
        }

        WorkflowView view;
        if ("decide".equalsIgnoreCase(action)) {
            ApprovalDecision decision = ApprovalDecision.parse(text(params.get("decision")));
            if (decision == null) {
                return JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.INVALID_PARAMS,
                        "审批决策需为 APPROVE、MODIFY 或 REJECT", traceId);
            }
            if (!isAllowedForDecision(decision, allowedTools)) {
                return JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.UNAUTHORIZED,
                        "未执行：该审批决策需要显式授权", traceId);
            }
            // 跨服务决策复用本地身份校验：调用方身份直接透传，不因「来自内部服务」而放宽（design D3）
            view = service.decide(workflowId, decision, text(params.get("opinion")), traceId, userId);
        } else {
            String title = text(params.get("title"));
            String description = text(params.get("description"));
            // 既有需求评审：显式 mode=existing 时才走评审分支，未声明 mode 的报文保持新建语义。
            if ("existing".equalsIgnoreCase(text(params.get("mode")))) {
                String requirementId = text(params.get("requirementId"));
                String reqCode = text(params.get("reqCode"));
                if (requirementId.isBlank() && reqCode.isBlank()) {
                    return JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.INVALID_PARAMS,
                            "既有需求评审需要提供 requirementId 或 reqCode", traceId);
                }
                view = service.submit(new ApprovalWorkflowService.SubmitCommand(
                                workflowId, title, description, text(params.get("priority")), traceId, userId),
                        new ApprovalWorkflowService.ReviewTarget(
                                requirementId.isBlank() ? null : requirementId,
                                reqCode.isBlank() ? null : reqCode,
                                intOrNull(params.get("version"))));
                return JsonRpcResponse.ok(id, toTask(view));
            }
            if (title.isBlank()) {
                Object message = params.get("message");
                if (message instanceof Map<?, ?> m && m.get("parts") instanceof List<?> parts) {
                    StringBuilder sb = new StringBuilder();
                    for (Object part : parts) {
                        if (part instanceof Map<?, ?> p && p.get("text") != null) {
                            sb.append(p.get("text"));
                        }
                    }
                    title = sb.toString().trim();
                    if (description.isBlank()) {
                        description = title;
                    }
                }
            }
            view = service.submit(new ApprovalWorkflowService.SubmitCommand(
                    workflowId, title, description, text(params.get("priority")), traceId, userId,
                    text(params.get("reviewer"))));
        }
        return JsonRpcResponse.ok(id, toTask(view));
    }

    /** WRITE 默认拒绝：批准或修改需显式授权；驳回不写业务库，无需写工具授权。 */
    private boolean isAllowedForDecision(ApprovalDecision decision, String allowedTools) {
        if (decision == ApprovalDecision.REJECT) {
            return true;
        }
        if (allowedTools == null || allowedTools.isBlank()) {
            return false;
        }
        return Arrays.stream(allowedTools.split(","))
                .map(String::trim)
                .anyMatch("rdmp_requirement_persist"::equals);
    }

    private JsonRpcResponse getTask(String id, Map<String, Object> params, String traceId) {
        String taskId = text(params.get("id"));
        if (taskId.isBlank()) {
            return JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.INVALID_PARAMS,
                    "缺少任务标识 id", traceId);
        }
        WorkflowView view = service.view(taskId);
        if (view.status().isBlank()) {
            return JsonRpcResponse.fail(id, A2aProtocol.ErrorCode.INVALID_PARAMS,
                    "任务不存在：" + taskId, traceId);
        }
        return JsonRpcResponse.ok(id, toTask(view));
    }

    private A2aTask toTask(WorkflowView view) {
        String state = switch (view.status()) {
            case RequirementWorkflowState.STATUS_PERSISTED,
                 RequirementWorkflowState.STATUS_REJECTED -> "completed";
            case RequirementWorkflowState.STATUS_FAILED -> "failed";
            default -> "input-required";
        };
        String summary = switch (view.status()) {
            case RequirementWorkflowState.STATUS_AWAITING_APPROVAL ->
                    "审批意见已生成，等待人工确认：" + view.approvalOpinion();
            case RequirementWorkflowState.STATUS_PERSISTED ->
                    "需求已落库：" + view.requirementId();
            case RequirementWorkflowState.STATUS_REJECTED -> "审批已驳回，未写入需求";
            case RequirementWorkflowState.STATUS_NEEDS_INPUT ->
                    "需求信息不完整，请补充：" + String.join("、", view.missingFields());
            case RequirementWorkflowState.STATUS_FAILED ->
                    view.failure().isBlank() ? "流程暂不可用，请稍后重试" : view.failure();
            default -> "流程处理中";
        };
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("workflowId", view.workflowId());
        metadata.put("status", view.status());
        metadata.put("reviewMode", view.reviewMode());
        metadata.put("targetRequirementId", view.targetRequirementId());
        metadata.put("targetReqCode", view.targetReqCode());
        metadata.put("requirementId", view.requirementId());
        metadata.put("approvalOpinion", view.approvalOpinion());
        metadata.put("failure", view.failure());
        metadata.put("traceId", view.traceId());
        TraceContext.traceId().ifPresent(t -> metadata.put("traceId", t));
        return A2aTask.of(view.workflowId(), view.workflowId(), state, summary, metadata);
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    /** 解析可选的版本号；非法或缺失按“未携带”处理，不参与版本比对。 */
    private static Integer intOrNull(Object value) {
        String raw = text(value);
        if (!raw.matches("\\d+")) {
            return null;
        }
        try {
            return Integer.valueOf(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
