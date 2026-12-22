package com.nxch.agent.app.rdmp;

import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.Action;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.RiskLevel;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.tool.ToolResult;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 对话式 RDMP 工具运行时：所有工具调用必经大模型输出结构化 JSON，
 * 经目录白名单、会话授权与强类型绑定后，由 ToolRegistry 执行。
 */
@Component
@Primary
public class RequirementDialogueRuntime implements AgentRuntime {

    private final ToolRegistry toolRegistry;
    private final LlmToolCallPlanner toolCallPlanner;

    public RequirementDialogueRuntime(ToolRegistry toolRegistry, LlmToolCallPlanner toolCallPlanner) {
        this.toolRegistry = toolRegistry;
        this.toolCallPlanner = toolCallPlanner;
    }

    @Override
    public AgentReply invoke(AgentRequest request, ToolContext context) {
        String taskId = TraceContext.taskId().orElseGet(() -> UUID.randomUUID().toString());
        LlmToolCallPlanner.ToolCallPlan plan;
        try {
            plan = toolCallPlanner.plan(request.input());
        } catch (ToolNotAllowedException e) {
            return degraded(taskId, "需求操作未授权：" + e.getMessage(), "ToolNotAllowed / 授权");
        } catch (ToolException e) {
            return degraded(taskId, "工具调用规划失败：" + rootMessage(e), "ToolCallInvalid / 参数");
        }
        if (plan.tool() == null) {
            return clarify(taskId, "模型未生成工具调用：" + plan.reason());
        }
        AgentTool<?, ?> tool;
        Object input;
        try {
            tool = authorize(plan.tool(), request);
            input = LlmToolCallPlanner.bindInput(tool, plan.arguments());
        } catch (ToolNotAllowedException e) {
            return degraded(taskId, "需求操作未授权：" + e.getMessage(), "ToolNotAllowed / 授权");
        } catch (ToolException e) {
            return degraded(taskId, "工具调用参数错误：" + rootMessage(e), "ToolCallInvalid / 参数");
        }
        try {
            Object result = toolRegistry.invoke(plan.tool(), input, context);
            String summary = result instanceof ToolResult tr && tr.summary() != null
                    ? tr.summary() : String.valueOf(result);
            String text = ("结论：%s。\n证据：模型输出工具调用 JSON，经白名单授权后执行 `%s`；操作人 %s（X-User-Id）。\n"
                    + "建议：写操作结果以需求平台当前数据为准；新建后需提交评审才能审批。\n置信度：medium（工具执行结果确定，规划由模型生成）。")
                    .formatted(summary, plan.tool(), context.userId());
            RiskLevel risk = tool.permission() == Permission.READ_ONLY ? RiskLevel.LOW : RiskLevel.MEDIUM;
            return new AgentReply(taskId, text,
                    List.of(new Evidence(plan.tool(), 0L, Instant.now().toString(), summary, false)),
                    Confidence.MEDIUM,
                    List.of(new Action("大模型规划并调用 " + plan.tool() + "（" + tool.permission() + "）", risk, false)),
                    Usage.unavailable(), false, null);
        } catch (ToolNotAllowedException e) {
            return degraded(taskId, "需求操作未授权：" + e.getMessage(), "ToolNotAllowed / 授权");
        } catch (RuntimeException e) {
            return degraded(taskId, "需求平台调用失败，未执行任何写操作。", rootMessage(e));
        }
    }

    /** 默认拒绝：READ_ONLY 默认放行；WRITE/EXTERNAL 必须在 allowedTools 显式列出。 */
    private AgentTool<?, ?> authorize(String toolName, AgentRequest request) {
        AgentTool<?, ?> tool = toolRegistry.require(toolName);
        Permission p = tool.permission();
        if (p == Permission.READ_ONLY) {
            return tool;
        }
        List<String> allowed = request.allowedTools();
        if (allowed.isEmpty() || !allowed.contains(toolName)) {
            throw new ToolNotAllowedException(toolName, "写操作须在 allowedTools 显式授权");
        }
        toolRegistry.require(toolName, Set.copyOf(allowed), java.util.EnumSet.allOf(Permission.class));
        return tool;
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
}
