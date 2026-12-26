package com.nxch.agent.app.controller;

import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.core.approval.ApprovalRequest;
import com.nxch.agent.core.approval.ApprovalService;
import com.nxch.agent.core.approval.ApprovalState;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.RiskLevel;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.ToolRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端 HTTP 入口（前缀 {@code /api/v1/admin}）。
 *
 * <p>只读查询工具清单、待审批列表与健康摘要；写操作仅提交与决策审批请求。
 * 依赖 {@link ToolRegistry}、{@link ApprovalService}、{@link SessionStore} 与 {@link AgentProperties}，
 * 审批状态机与过期规则由 {@link ApprovalService} 负责，本类不直接改存储。</p>
 */
@RestController
@RequestMapping("/api/v1/admin")
@Slf4j
public class AdminController {

    private final ToolRegistry toolRegistry;
    private final ApprovalService approvalService;
    private final SessionStore sessionStore;
    private final AgentProperties properties;

    public AdminController(ToolRegistry toolRegistry,
                           ApprovalService approvalService,
                           SessionStore sessionStore,
                           AgentProperties properties) {
        this.toolRegistry = toolRegistry;
        this.approvalService = approvalService;
        this.sessionStore = sessionStore;
        this.properties = properties;
    }

    /**
     * GET {@code /api/v1/admin/tools}：列出已注册工具的名称、权限、超时、结果上限与描述。
     * 只读，无前置条件；返回 {@code code=0} 与工具清单，不暴露工具实现细节。
     */
    @GetMapping("/tools")
    public ApiResponse<List<Map<String, Object>>> tools() {
        List<Map<String, Object>> data = toolRegistry.names().stream()
                .map(name -> {
                    AgentTool<?, ?> tool = toolRegistry.require(name);
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("name", tool.name());
                    item.put("permission", tool.permission().name());
                    item.put("timeoutSeconds", tool.timeout().toSeconds());
                    item.put("maxResultBytes", tool.maxResultBytes());
                    item.put("description", tool.description());
                    return item;
                })
                .toList();
        return ApiResponse.ok(data);
    }

    /**
     * GET {@code /api/v1/admin/approvals}：列出待决审批（{@link ApprovalState#PENDING}）。
     * 只读，无前置条件；返回 {@code code=0} 与审批视图列表，空列表不视为错误。
     */
    @GetMapping("/approvals")
    public ApiResponse<List<Map<String, Object>>> pendingApprovals() {
        List<Map<String, Object>> data = approvalService.pending().stream()
                .map(AdminController::toView)
                .toList();
        return ApiResponse.ok(data);
    }

    /**
     * POST {@code /api/v1/admin/approvals}：提交一条审批请求。
     * 前置条件：请求体含任务标识、动作与风险等级；任务标识与操作人取自 {@link TraceContext}，
     * 缺失时分别回落 {@code "-"} 与 {@code "anonymous"}。写操作，返回 {@code code=0} 与新审批视图；
     * 非法参数或状态由全局异常处理器映射为 4xx，不返回异常类名。
     */
    @PostMapping("/approvals")
    public ApiResponse<Map<String, Object>> submitApproval(@RequestBody ApprovalSubmitRequest body) {
        ApprovalRequest request = approvalService.submit(
                body.taskId(),
                TraceContext.taskIdOr("-"),
                TraceContext.userId().orElse("anonymous"),
                body.action(),
                body.risk());
        log.info("admin.approval.submit traceId={} id={} action={} state={} operator={}",
                TraceContext.traceIdOr("-"), request.getId(), request.getAction(),
                request.getState().name(), request.getRequester());
        return ApiResponse.ok(toView(request));
    }

    /**
     * POST {@code /api/v1/admin/approvals/{id}/decide}：对指定审批作出最终决策。
     * 前置条件：{@code id} 为待决审批，目标状态与决策人合法；审批意见全文不写入日志。
     * 写操作，返回 {@code code=0} 与更新后的审批视图；审批不存在或状态冲突由全局异常处理器映射为 4xx。
     */
    @PostMapping("/approvals/{id}/decide")
    public ApiResponse<Map<String, Object>> decide(@PathVariable String id,
                                                   @RequestBody ApprovalDecideRequest body) {
        ApprovalRequest request = approvalService.decide(
                id, body.state(), body.decidedBy(), body.comment());
        log.info("admin.approval.decide traceId={} id={} state={} decidedBy={}",
                TraceContext.traceIdOr("-"), request.getId(),
                request.getState().name(), request.getDecidedBy());
        return ApiResponse.ok(toView(request));
    }

    /**
     * GET {@code /api/v1/admin/health/summary}：返回环境、模型提供方、会话存储、工具数、待审批数与默认守卫级别。
     * 只读，无前置条件；用于管理端概览展示，不返回口令或内部地址。
     */
    @GetMapping("/health/summary")
    public ApiResponse<Map<String, Object>> summary() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("env", properties.env());
        data.put("modelProvider", properties.model().provider());
        data.put("sessionStore", sessionStore.type());
        data.put("toolCount", toolRegistry.size());
        data.put("pendingApprovals", approvalService.pending().size());
        data.put("guardDefaultClass", properties.guard().defaultClass());
        return ApiResponse.ok(data);
    }

    private static Map<String, Object> toView(ApprovalRequest request) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", request.getId());
        item.put("taskId", request.getTaskId());
        item.put("action", request.getAction());
        item.put("risk", request.getRisk() == null ? null : request.getRisk().name());
        item.put("state", request.getState().name());
        item.put("requester", request.getRequester());
        item.put("createdAt", request.getCreatedAt().toString());
        item.put("expireAt", request.getExpireAt().toString());
        item.put("decidedAt", request.getDecidedAt() == null ? null : request.getDecidedAt().toString());
        item.put("decidedBy", request.getDecidedBy());
        item.put("comment", request.getComment());
        return item;
    }

    public record ApprovalSubmitRequest(String taskId, String action, RiskLevel risk) {
    }

    public record ApprovalDecideRequest(ApprovalState state, String decidedBy, String comment) {
    }
}
