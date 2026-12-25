package com.nxch.agent.graph.controller;

import com.nxch.agent.graph.workflow.ApprovalDecision;
import com.nxch.agent.graph.workflow.ApprovalWorkflowService;
import com.nxch.agent.graph.workflow.WorkflowView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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
public class RequirementWorkflowController {

    private final ApprovalWorkflowService service;

    public RequirementWorkflowController(ApprovalWorkflowService service) {
        this.service = service;
    }

    /** 提交需求并推进流程。 */
    @PostMapping
    public WorkflowView submit(@Valid @RequestBody SubmitRequest request,
                               @RequestHeader(value = "X-Trace-Id", required = false) String traceId) {
        return service.submit(new ApprovalWorkflowService.SubmitCommand(
                request.workflowId(), request.title(), request.description(),
                request.priority(), traceId));
    }

    /** 查询流程当前状态。 */
    @GetMapping("/{workflowId}")
    public WorkflowView view(@PathVariable String workflowId) {
        return service.view(workflowId);
    }

    /** 提交人工审批决策并从中断点恢复。 */
    @PostMapping("/{workflowId}/decision")
    public ResponseEntity<WorkflowView> decide(@PathVariable String workflowId,
                                               @Valid @RequestBody DecisionRequest request,
                                               @RequestHeader(value = "X-Trace-Id", required = false) String traceId) {
        ApprovalDecision decision = ApprovalDecision.parse(request.decision());
        if (decision == null) {
            return ResponseEntity.badRequest().body(new WorkflowView(workflowId, "INVALID_DECISION",
                    java.util.List.of(), "", "", "", "审批决策需为 APPROVE、MODIFY 或 REJECT", traceId));
        }
        return ResponseEntity.ok(service.decide(workflowId, decision, request.opinion(), traceId));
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
