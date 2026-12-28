package com.nxch.agent.graph.controller;

import com.nxch.agent.graph.dto.WorkflowDtos.DecisionRequest;
import com.nxch.agent.graph.dto.WorkflowDtos.SubmitRequest;
import com.nxch.agent.graph.dto.WorkflowDtos.WorkflowView;
import com.nxch.agent.graph.workflow.ApprovalDecision;
import com.nxch.agent.graph.workflow.ApprovalWorkflowService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * 需求审批工作流的 HTTP 入口。
 *
 * <p>提交后流程推进到人工中断点并返回待确认的审批意见；审批人提交决策后从中断点恢复。</p>
 */
@RestController
@RequestMapping("/api/v1/workflows/requirements")
@Slf4j
@RequiredArgsConstructor
public class RequirementWorkflowController {

    private final ApprovalWorkflowService service;


    /**
     * POST {@code /api/v1/workflows/requirements}：提交需求并推进至人工审批中断点。
     * 前置条件：请求体含工作流标识、非空标题与非空描述；{@code X-Trace-Id} 可空，缺省以 {@code "-"} 透传。
     * 写操作，返回 {@code code=0} 与待确认的 {@link WorkflowView}（不落库，落库发生在审批通过后）；
     * 标题/描述原文不写入日志。
     */
    /**
     * POST {@code /api/v1/workflows/requirements}：提交需求并推进至人工审批中断点。
     * 前置条件：新建模式需非空标题与非空描述；既有需求评审模式（{@code mode=existing}）需
     * {@code requirementId} 或 {@code reqCode}；{@code X-Trace-Id} 可空，缺省以 {@code "-"} 透传。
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
        ApprovalWorkflowService.SubmitCommand command = new ApprovalWorkflowService.SubmitCommand(
                request.workflowId(), request.title(), request.description(),
                request.priority(), traceId, userId, request.reviewer());
        ApprovalWorkflowService.ReviewTarget target = reviewTarget(request);
        if (target == null) {
            request.requireNewRequirementFields();
        }
        WorkflowView view = target == null ? service.submit(command) : service.submit(command, target);
        log.info("workflow.submit traceId={} workflowId={} mode={} status={}",
                traceId == null ? "-" : traceId, view.workflowId(), view.reviewMode(), view.status());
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
     * 调用方身份由 {@code X-User-Id} 携带，缺失或与流程登记的审批人不一致时拒绝且不恢复流程。
     * 非法决策直接返回 400 与 {@code INVALID_DECISION} 反馈且不恢复流程；审批意见全文不写入日志。
     * 写操作，合法决策返回 {@code code=0} 与推进后的 {@link WorkflowView}。
     */
    @PostMapping("/{workflowId}/decision")
    public ResponseEntity<WorkflowView> decide(@PathVariable String workflowId,
                                               @Valid @RequestBody DecisionRequest request,
                                               @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
                                               @RequestHeader(value = "X-User-Id", required = false) String userId) {
        String effectiveTrace = traceId == null ? "-" : traceId;
        ApprovalDecision decision = ApprovalDecision.parse(request.decision());
        if (decision == null) {
            log.warn("workflow.decision.invalid traceId={} workflowId={} decision={} decisionLength={}",
                    effectiveTrace, workflowId, "UNKNOWN",
                    request.decision() == null ? 0 : request.decision().length());
            return ResponseEntity.badRequest().body(new WorkflowView(workflowId, "INVALID_DECISION",
                    List.of(), "", "", "", "审批决策需为 APPROVE、MODIFY 或 REJECT", traceId));
        }
        WorkflowView view = service.decide(workflowId, decision, request.opinion(), traceId, userId);
        log.info("workflow.decide traceId={} workflowId={} decision={} status={}",
                effectiveTrace, view.workflowId(), decision.name(), view.status());
        return ResponseEntity.ok(view);
    }

    /** 兼容既有三参调用（内部与测试）；不带身份即按缺身份拒绝，不绕过校验。 */
    public ResponseEntity<WorkflowView> decide(String workflowId, DecisionRequest request, String traceId) {
        return decide(workflowId, request, traceId, null);
    }


    /** 既有需求评审的定位目标；新建模式返回 null（自 dto 迁回，避免 dto 依赖服务类）。 */
    private static ApprovalWorkflowService.ReviewTarget reviewTarget(SubmitRequest request) {
        if (!request.existingReview()) {
            return null;
        }
        if (isBlank(request.requirementId()) && isBlank(request.reqCode())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "既有需求评审需要提供 requirementId 或 reqCode");
        }
        return new ApprovalWorkflowService.ReviewTarget(
                isBlank(request.requirementId()) ? null : request.requirementId().trim(),
                isBlank(request.reqCode()) ? null : request.reqCode().trim(),
                request.version());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /** 便于前端与冒烟脚本使用的最小错误响应。 */
    @SuppressWarnings("unused")
    private static Map<String, Object> errorBody(String message, String traceId) {
        return Map.of("message", message, "traceId", traceId == null ? "" : traceId);
    }
}
