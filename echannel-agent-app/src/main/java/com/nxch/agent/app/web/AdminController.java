package com.nxch.agent.app.web;

import com.nxch.agent.app.config.AgentProperties;
import com.nxch.agent.core.approval.ApprovalRequest;
import com.nxch.agent.core.approval.ApprovalService;
import com.nxch.agent.core.approval.ApprovalState;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.RiskLevel;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.model.ModelGateway;
import com.nxch.agent.model.ModelMessage;
import com.nxch.agent.model.ModelOptions;
import com.nxch.agent.model.ModelResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {

    private final ModelGateway modelGateway;
    private final ToolRegistry toolRegistry;
    private final ApprovalService approvalService;
    private final SessionStore sessionStore;
    private final AgentProperties properties;

    public AdminController(ModelGateway modelGateway,
                           ToolRegistry toolRegistry,
                           ApprovalService approvalService,
                           SessionStore sessionStore,
                           AgentProperties properties) {
        this.modelGateway = modelGateway;
        this.toolRegistry = toolRegistry;
        this.approvalService = approvalService;
        this.sessionStore = sessionStore;
        this.properties = properties;
    }

    @GetMapping("/model/ping")
    public ApiResponse<Map<String, Object>> ping() {
        long start = System.currentTimeMillis();
        ModelResponse response = modelGateway.chat(
                List.of(ModelMessage.user("ping")), new ModelOptions(16, 0.0));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("model", response.model());
        data.put("degraded", response.degraded());
        data.put("promptTokens", response.promptTokens());
        data.put("completionTokens", response.completionTokens());
        data.put("latencyMs", System.currentTimeMillis() - start);
        return ApiResponse.ok(data);
    }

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

    @GetMapping("/approvals")
    public ApiResponse<List<Map<String, Object>>> pendingApprovals() {
        List<Map<String, Object>> data = approvalService.pending().stream()
                .map(AdminController::toView)
                .toList();
        return ApiResponse.ok(data);
    }

    @PostMapping("/approvals")
    public ApiResponse<Map<String, Object>> submitApproval(@RequestBody ApprovalSubmitRequest body) {
        ApprovalRequest request = approvalService.submit(
                body.taskId(),
                TraceContext.taskIdOr("-"),
                TraceContext.userId().orElse("anonymous"),
                body.action(),
                body.risk());
        return ApiResponse.ok(toView(request));
    }

    @PostMapping("/approvals/{id}/decide")
    public ApiResponse<Map<String, Object>> decide(@PathVariable String id,
                                                   @RequestBody ApprovalDecideRequest body) {
        ApprovalRequest request = approvalService.decide(
                id, body.state(), body.decidedBy(), body.comment());
        return ApiResponse.ok(toView(request));
    }

    @GetMapping("/health/summary")
    public ApiResponse<Map<String, Object>> summary() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("env", properties.getEnv());
        data.put("modelProvider", properties.getModel().getProvider());
        data.put("sessionStore", sessionStore.type());
        data.put("toolCount", toolRegistry.size());
        data.put("pendingApprovals", approvalService.pending().size());
        data.put("guardDefaultClass", properties.getGuard().getDefaultClass());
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
