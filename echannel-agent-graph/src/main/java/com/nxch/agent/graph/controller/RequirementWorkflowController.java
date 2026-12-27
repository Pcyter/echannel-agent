package com.nxch.agent.graph.controller;

import com.nxch.agent.graph.workflow.ApprovalDecision;
import com.nxch.agent.graph.workflow.ApprovalWorkflowService;
import com.nxch.agent.graph.workflow.WorkflowView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 需求审批工作流的 HTTP 入口。
 *
 * <p>提交后流程推进到人工中断点并返回待确认的审批意见；审批人提交决策后从中断点恢复。</p>
 */
@RestController
@RequestMapping("/api/v1/workflows/requirements")
@Slf4j
public class RequirementWorkflowController {

    private final ApprovalWorkflowService service;

    public RequirementWorkflowController(ApprovalWorkflowService service) {
        this.service = service;
    }

    /**
     * POST {@code /api/v1/workflows/requirements}：提交需求并推进至人工审批中断点。
     * 前置条件：请求体含工作流标识、非空标题与非空描述；{@code X-Trace-Id} 可空，缺省以 {@code "-"} 透传。
     * 写操作，返回 {@code code=0} 与待确认的 {@link WorkflowView}（不落库，落库发生在审批通过后）；
     * 标题/描述原文不写入日志。
     */
    /** 兼容既有两参调用（测试与内部调用）；HTTP 入口走下方三参重载以透传用户标识。 */
    public WorkflowView submit(@Valid @RequestBody SubmitRequest request,
                               @RequestHeader(value = "X-Trace-Id", required = false) String traceId) {
        return submit(request, traceId, null);
    }

    @PostMapping
    public WorkflowView submit(@Valid @RequestBody SubmitRequest request,
                               @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
                               @RequestHeader(value = "X-User-Id", required = false) String userId) {
        WorkflowView view = service.submit(new ApprovalWorkflowService.SubmitCommand(
                request.workflowId(), request.title(), request.description(),
                request.priority(), traceId, userId));
        log.info("workflow.submit traceId={} workflowId={} status={}",
                traceId == null ? "-" : traceId, view.workflowId(), view.status());
        return view;
    }

    /**
     * GET {@code /api/v1/workflows/requirements/{workflowId}}：查询工作流当前状态与轨迹。
     * 只读，未知实例返回空视图；不推进流程，不写检查点。
     */
    @GetMapping("/{workflowId}")
    public WorkflowView view(@PathVariable String workflowId) {
        return service.view(workflowId);
    }

    /**
     * POST {@code /api/v1/workflows/requirements/{workflowId}/decision}：提交人工审批决策并从中断点恢复。
     * 前置条件：{@code decision} 须为 {@code APPROVE}/{@code MODIFY}/{@code REJECT}（大小写与前后空格不敏感）；
     * 非法决策直接返回 400 与 {@code INVALID_DECISION} 反馈且不恢复流程；审批意见全文不写入日志。
     * 写操作，合法决策返回 {@code code=0} 与推进后的 {@link WorkflowView}。
     */
    @PostMapping("/{workflowId}/decision")
    public ResponseEntity<WorkflowView> decide(@PathVariable String workflowId,
                                               @Valid @RequestBody DecisionRequest request,
                                               @RequestHeader(value = "X-Trace-Id", required = false) String traceId) {
        String effectiveTrace = traceId == null ? "-" : traceId;
        ApprovalDecision decision = ApprovalDecision.parse(request.decision());
        if (decision == null) {
            log.warn("workflow.decision.invalid traceId={} workflowId={} decision={} decisionLength={}",
                    effectiveTrace, workflowId, "UNKNOWN",
                    request.decision() == null ? 0 : request.decision().length());
            return ResponseEntity.badRequest().body(new WorkflowView(workflowId, "INVALID_DECISION",
                    java.util.List.of(), "", "", "", "审批决策需为 APPROVE、MODIFY 或 REJECT", traceId));
        }
        WorkflowView view = service.decide(workflowId, decision, request.opinion(), traceId);
        log.info("workflow.decide traceId={} workflowId={} decision={} status={}",
                effectiveTrace, view.workflowId(), decision.name(), view.status());
        return ResponseEntity.ok(view);
    }

    /** 提交需求入参。 */
    public record SubmitRequest(
            String workflowId,
            @NotBlank(message = "需求标题不能为空") String title,
            @NotBlank(message = "需求描述不能为空") String description,
            String priority) {
    }

    /** 审批决策入参。 */
    public record DecisionRequest(String decision, String opinion) {
    }

    /** 便于前端与冒烟脚本使用的最小错误响应。 */
    @SuppressWarnings("unused")
    private static Map<String, Object> errorBody(String message, String traceId) {
        return Map.of("message", message, "traceId", traceId == null ? "" : traceId);
    }
}
