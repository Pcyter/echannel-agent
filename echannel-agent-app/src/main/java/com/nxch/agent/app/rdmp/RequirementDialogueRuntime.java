package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.rdmp.RdmpDtos.PageResult;
import com.nxch.agent.app.rdmp.RdmpDtos.RequirementView;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.Action;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.RiskLevel;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.model.DefaultAgentRuntime;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 需求管理对话运行时：命中「新增/审批/查询需求」意图时走 AgentTool 调用链，
 * 未命中则委托 {@link DefaultAgentRuntime}，保持既有 mock 对话/守门/审计不回归。
 */
@Component
@Primary
public class RequirementDialogueRuntime implements AgentRuntime {

    private final RequirementIntentRouter router;
    private final ToolRegistry toolRegistry;
    private final RequirementQueryTool queryTool;
    private final RequirementCreateTool createTool;
    private final RequirementApproveTool approveTool;
    private final RdmpClient rdmpClient;
    private final DefaultAgentRuntime delegate;

    public RequirementDialogueRuntime(RequirementIntentRouter router, ToolRegistry toolRegistry,
                                      RequirementQueryTool queryTool, RequirementCreateTool createTool,
                                      RequirementApproveTool approveTool, RdmpClient rdmpClient,
                                      DefaultAgentRuntime delegate) {
        this.router = router;
        this.toolRegistry = toolRegistry;
        this.queryTool = queryTool;
        this.createTool = createTool;
        this.approveTool = approveTool;
        this.rdmpClient = rdmpClient;
        this.delegate = delegate;
    }

    @Override
    public AgentReply invoke(AgentRequest request, ToolContext context) {
        RequirementIntent intent = router.parse(request.input());
        if (intent.kind() == RequirementIntent.Kind.NONE) {
            return delegate.invoke(request, context);
        }
        String taskId = TraceContext.taskId().orElseGet(() -> UUID.randomUUID().toString());
        try {
            return switch (intent.kind()) {
                case QUERY -> handleQuery(intent, request, context, taskId);
                case CREATE -> handleCreate(intent, request, context, taskId);
                case APPROVE -> handleApprove(intent, request, context, taskId);
                case NONE -> delegate.invoke(request, context);
            };
        } catch (ToolNotAllowedException e) {
            return degraded(taskId, "需求操作未授权：" + e.getMessage(), "ToolNotAllowed / 授权");
        } catch (RuntimeException e) {
            return degraded(taskId, "需求平台调用失败，未执行任何写操作。", rootMessage(e));
        }
    }

    private AgentReply handleQuery(RequirementIntent intent, AgentRequest request, ToolContext ctx, String taskId) {
        authorize(RdmpClient.TOOL_QUERY, request);
        RequirementQueryTool.Input input = new RequirementQueryTool.Input(
                parseLong(intent.get("projectId")),
                intent.get("status"),
                intent.get("priority"),
                intent.get("type"),
                intent.get("keyword"),
                parseInt(intent.get("page"), 1),
                parseInt(intent.get("size"), 20));
        var result = queryTool.invoke(input, ctx);
        String text = ("结论：%s。\n建议：如需明细可用 REST `GET /api/v1/requirements` 或需求页查看；"
                + "本答复仅依据需求平台当前数据，仅供参考。\n置信度：high（数据源 RDMP，确定性查询）。")
                .formatted(result.summary());
        return success(taskId, text, result.summary(), RdmpClient.TOOL_QUERY,
                new Action("查询需求平台数据（只读）", RiskLevel.LOW, false));
    }

    private AgentReply handleCreate(RequirementIntent intent, AgentRequest request, ToolContext ctx, String taskId) {
        authorize(RdmpClient.TOOL_CREATE, request);
        String projectId = intent.get("projectId");
        String title = intent.get("title");
        if (projectId == null || title == null) {
            return clarify(taskId, "新增需求缺少必填槽位。请补充：项目ID（如 项目=1）与标题（如 标题=登录失败重试）。");
        }
        RequirementCreateTool.Input input = new RequirementCreateTool.Input(
                parseLong(projectId), title, intent.get("description"), intent.get("type"),
                intent.get("priority"), intent.get("owner"), intent.get("reviewer"), intent.get("expectDate"));
        var result = createTool.invoke(input, ctx);
        String text = ("结论：%s。\n证据：需求平台返回的 reqCode 与状态见下；操作人 %s（X-User-Id）。\n"
                + "建议：新建后需提交评审（submit_review）才能审批，本对话不代替评审动作。\n置信度：high。")
                .formatted(result.summary(), ctx.userId());
        return success(taskId, text, result.summary(), RdmpClient.TOOL_CREATE,
                new Action("新增需求（写操作，已授权）", RiskLevel.MEDIUM, false));
    }

    private AgentReply handleApprove(RequirementIntent intent, AgentRequest request, ToolContext ctx, String taskId) {
        authorize(RdmpClient.TOOL_APPROVE, request);
        Long id = parseLong(intent.get("id"));
        if (id == null) {
            String reqCode = intent.get("reqCode");
            if (reqCode != null) {
                PageResult<RequirementView> found = rdmpClient.page(
                        null, null, null, null, reqCode, 1, 10);
                if (found != null && found.records() != null && !found.records().isEmpty()) {
                    id = found.records().get(0).id();
                }
            }
            if (id == null) {
                return clarify(taskId, "审批需求缺少目标。请给出 id（如 审批需求 id=3）或需求编号（如 需求编号=REQ-20261220-0001）。");
            }
        }
        RequirementApproveTool.Input input = new RequirementApproveTool.Input(
                id, intent.get("remark"), parseInt(intent.get("version"), null));
        var result = approveTool.invoke(input, ctx);
        String text = ("结论：%s。\n证据：需求平台流转结果；审批人 %s（X-User-Id，reviewer 软约束由上游校验）。\n"
                + "建议：审批通过后已异步回调 app 任务包执行；如失败请查需求历史。\n置信度：high。")
                .formatted(result.summary(), ctx.userId());
        return success(taskId, text, result.summary(), RdmpClient.TOOL_APPROVE,
                new Action("审批需求（写操作，已授权）", RiskLevel.MEDIUM, false));
    }

    /** 默认拒绝：READ_ONLY 默认放行；WRITE/EXTERNAL 必须在 allowedTools 显式列出。 */
    private void authorize(String toolName, AgentRequest request) {
        var tool = toolRegistry.require(toolName);
        Permission p = tool.permission();
        if (p == Permission.READ_ONLY) {
            return;
        }
        List<String> allowed = request.allowedTools();
        if (allowed.isEmpty() || !allowed.contains(toolName)) {
            throw new ToolNotAllowedException(toolName, "写操作须在 allowedTools 显式授权");
        }
        toolRegistry.require(toolName, java.util.Set.copyOf(allowed), java.util.EnumSet.allOf(Permission.class));
    }

    private static AgentReply success(String taskId, String text, String evidenceSnippet, String source, Action action) {
        return new AgentReply(taskId, text,
                List.of(new Evidence(source, 0L, Instant.now().toString(), evidenceSnippet, false)),
                Confidence.HIGH, List.of(action), Usage.unavailable(), false, null);
    }

    private static AgentReply clarify(String taskId, String text) {
        return new AgentReply(taskId, text, List.of(), Confidence.LOW, List.of(),
                Usage.unavailable(), false, null);
    }

    private static AgentReply degraded(String taskId, String text, String reason) {
        String visible = text + "（" + reason + "）";
        return new AgentReply(taskId, visible,
                List.of(new Evidence("rdmp_dialogue", 0L, Instant.now().toString(), reason, false)),
                Confidence.LOW, List.of(), Usage.unavailable(), true, reason);
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        String last = e.getMessage();
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
            if (cur.getMessage() != null) {
                last = cur.getMessage();
            }
        }
        return last == null ? e.getClass().getSimpleName() : last;
    }

    private static Long parseLong(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer parseInt(String s, Integer def) {
        if (s == null || s.isBlank()) {
            return def;
        }
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
