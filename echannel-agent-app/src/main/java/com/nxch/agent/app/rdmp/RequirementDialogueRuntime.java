package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.config.AgentProperties;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.Action;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.RiskLevel;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionMessage;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.tool.ToolResult;
import com.nxch.agent.model.ModelMessage;
import com.nxch.agent.model.ModelResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 对话式 RDMP 工具运行时：会读取会话历史与槽位，按「规划 → 校验 → 反馈 → 再规划」循环收敛，
 * 所有工具调用必经大模型输出结构化 JSON，并保留目录白名单与显式授权边界。
 */
@Component
@Primary
public class RequirementDialogueRuntime implements AgentRuntime {

    private final ToolRegistry toolRegistry;
    private final LlmToolCallPlanner toolCallPlanner;
    private final SessionStore sessionStore;
    private final AgentProperties properties;

    /** 兼容直接构造的调用方（如单测）：使用空会话与默认配置。 */
    public RequirementDialogueRuntime(ToolRegistry toolRegistry, LlmToolCallPlanner toolCallPlanner) {
        this(toolRegistry, toolCallPlanner, new InMemorySessionStore(120), new AgentProperties());
    }

    @Autowired
    public RequirementDialogueRuntime(ToolRegistry toolRegistry,
                                      LlmToolCallPlanner toolCallPlanner,
                                      SessionStore sessionStore,
                                      AgentProperties properties) {
        this.toolRegistry = toolRegistry;
        this.toolCallPlanner = toolCallPlanner;
        this.sessionStore = sessionStore;
        this.properties = properties;
    }

    @Override
    public AgentReply invoke(AgentRequest request, ToolContext context) {
        String taskId = TraceContext.taskId().orElseGet(() -> UUID.randomUUID().toString());
        SessionData session = sessionStore.load(request.sessionId()).orElse(null);
        List<ModelMessage> history = historyOf(session);
        DialogueExchange exchange = exchangeOf(request);
        DialogueSlots initialSlots = exchange == null
                ? DialogueSlots.fromJson(session == null ? null : session.attributes().get(DialogueSlots.SESSION_ATTRIBUTE))
                : exchange.slots();
        DialogueSlots slots = initialSlots;

        int maxRounds = Math.min(request.maxRounds(), AgentRequest.HARD_MAX_ROUNDS);
        int historyLimit = properties.getDialogue().getHistoryRounds();
        List<String> feedback = new ArrayList<>();
        Map<String, String> derived = new LinkedHashMap<>();
        initialSlots.sources().forEach((field, source) -> {
            if (DialogueSlots.SOURCE_SYSTEM.equals(source)) {
                derived.put(field, initialSlots.value(field));
            }
        });

        Usage usage = Usage.unavailable();
        int roundsUsed = 0;
        int executions = 0;
        String reason = null;
        String usedContext = null;
        List<String> pending = List.of();
        String termination = null;

        for (int round = 1; round <= maxRounds; round++) {
            roundsUsed = round;
            LlmToolCallPlanner.PlanResult planned;
            try {
                planned = toolCallPlanner.planWithUsage(request.input(), history, slots,
                        feedback.isEmpty() ? null : String.join("；", feedback), historyLimit);
            } catch (ToolNotAllowedException e) {
                return degraded(taskId, "需求操作未授权：" + e.getMessage(), "ToolNotAllowed / 授权", usage, roundsUsed);
            } catch (ToolException e) {
                return degraded(taskId, "工具调用规划失败：" + rootMessage(e), "ToolCallInvalid / 参数", usage, roundsUsed);
            }
            usage = accumulate(usage, planned.response());
            LlmToolCallPlanner.ToolCallPlan plan = planned.plan();

            if (plan.tool() != null) {
                slots = slots.withTool(plan.tool());
            }
            // 即使本轮未选工具，模型从自然语言中抽出的字段也要保留，供后续轮次继承
            for (Map.Entry<String, Object> arg : plan.arguments().entrySet()) {
                if (arg.getValue() != null && !FieldDerivation.isGenerationValue(arg.getValue())) {
                    slots = slots.withField(arg.getKey(), String.valueOf(arg.getValue()), DialogueSlots.SOURCE_USER);
                }
            }

            Map<String, String> generated = FieldDerivation.derive(
                    plan.tool() != null ? plan.tool() : slots.tool(),
                    request.input(), feedback.isEmpty() ? null : String.join("；", feedback),
                    slots, plan.arguments());
            if (!generated.isEmpty()) {
                for (Map.Entry<String, String> field : generated.entrySet()) {
                    slots = slots.withField(field.getKey(), field.getValue(), DialogueSlots.SOURCE_SYSTEM);
                    derived.put(field.getKey(), field.getValue());
                }
                feedback.add("系统已生成 " + String.join(", ", generated.keySet()));
                if (round == maxRounds) {
                    termination = "达到最大推理轮次 " + maxRounds;
                    break;
                }
                continue;
            }

            if (plan.tool() == null) {
                reason = plan.reason();
                usedContext = plan.usedContext();
                pending = mergeMissing(plan.missingFields(), ToolFieldPolicy.missingUserFields(slots.tool(), slots));
                termination = pending.isEmpty()
                        ? (reason == null || reason.isBlank() ? "模型未生成工具调用" : reason)
                        : "缺少必填字段：" + String.join("、", pending);
                break;
            }

            AgentTool<?, ?> tool;
            Map<String, Object> arguments;
            Object input;
            try {
                tool = authorize(plan.tool(), request);
                arguments = argumentsOf(slots, plan.arguments());
                input = LlmToolCallPlanner.bindInput(tool, arguments);
            } catch (ToolNotAllowedException e) {
                return degraded(taskId, "需求操作未授权：" + e.getMessage(), "ToolNotAllowed / 授权", usage, roundsUsed);
            } catch (ToolException e) {
                return degraded(taskId, "工具调用参数错误：" + rootMessage(e), "ToolCallInvalid / 参数", usage, roundsUsed);
            }

            executions++;
            try {
                Object result = toolRegistry.invoke(plan.tool(), input, context);
                publishSlots(exchange, slots);
                return executed(taskId, result, plan.tool(), tool, context, derived, roundsUsed, usage, slots);
            } catch (ToolNotAllowedException e) {
                return degraded(taskId, "需求操作未授权：" + e.getMessage(), "ToolNotAllowed / 授权", usage, roundsUsed);
            } catch (ToolException e) {
                if (executions == 1 && FieldDerivation.isRetryableDuplicate(e)
                        && DialogueSlots.SOURCE_SYSTEM.equals(slots.source("projectCode"))) {
                    String fresh = FieldDerivation.generateProjectCode(slots.value("projectCode"));
                    slots = slots.withField("projectCode", fresh, DialogueSlots.SOURCE_SYSTEM);
                    derived.put("projectCode", fresh);
                    feedback.add("上游 " + rootMessage(e) + "，系统已重新生成 projectCode=" + fresh);
                    if (round == maxRounds) {
                        termination = "达到最大推理轮次 " + maxRounds;
                        break;
                    }
                    continue;
                }
                return degraded(taskId, "需求平台调用失败，未执行任何写操作。", rootMessage(e), usage, roundsUsed);
            } catch (RuntimeException e) {
                return degraded(taskId, "需求平台调用失败，未执行任何写操作。", rootMessage(e), usage, roundsUsed);
            }
        }

        publishSlots(exchange, slots);
        return clarified(taskId, reason, termination, pending, derived,
                usedContext == null || usedContext.isBlank() ? usedContextOf(slots, history) : usedContext,
                roundsUsed, usage, slots);
    }

    private static List<ModelMessage> historyOf(SessionData session) {
        if (session == null) {
            return List.of();
        }
        List<ModelMessage> messages = new ArrayList<>();
        for (SessionMessage message : session.messages()) {
            messages.add(new ModelMessage(message.role(), message.content()));
        }
        return List.copyOf(messages);
    }

    private static DialogueExchange exchangeOf(AgentRequest request) {
        Object raw = request.variables().get(DialogueExchange.VARIABLE_KEY);
        return raw instanceof DialogueExchange exchange ? exchange : null;
    }

    private static void publishSlots(DialogueExchange exchange, DialogueSlots slots) {
        if (exchange != null) {
            exchange.updateSlots(slots);
        }
    }

    private static List<String> mergeMissing(List<String> fromModel, List<String> fromPolicy) {
        Set<String> merged = new LinkedHashSet<>(fromModel == null ? List.of() : fromModel);
        merged.addAll(fromPolicy == null ? List.of() : fromPolicy);
        return List.copyOf(merged);
    }

    private static Map<String, Object> argumentsOf(DialogueSlots slots, Map<String, Object> planArguments) {
        Map<String, Object> args = new LinkedHashMap<>();
        planArguments.forEach((key, value) -> {
            if (value != null && !FieldDerivation.isGenerationValue(value)) {
                args.put(key, value);
            }
        });
        slots.fields().forEach((key, value) -> args.putIfAbsent(key, value));
        return args;
    }

    private static String usedContextOf(DialogueSlots slots, List<ModelMessage> history) {
        if (slots.fields().isEmpty()) {
            return history.isEmpty() ? "无历史上下文" : "已读取 " + history.size() + " 条会话消息";
        }
        List<String> parts = new ArrayList<>();
        slots.fields().forEach((key, value) -> parts.add(key + "=" + value));
        return "已收集 " + String.join(", ", parts);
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

    private static AgentReply executed(String taskId, Object result, String toolName, AgentTool<?, ?> tool,
                                       ToolContext context, Map<String, String> derived, int rounds,
                                       Usage usage, DialogueSlots slots) {
        String summary = result instanceof ToolResult tr && tr.summary() != null
                ? tr.summary() : String.valueOf(result);
        String text = ("结论：%s。\n证据：模型输出工具调用 JSON，经白名单授权后执行 `%s`；操作人 %s（X-User-Id）。\n"
                + "建议：写操作结果以需求平台当前数据为准；新建后需提交评审才能审批。\n"
                + "已用上下文：%s。\n推导字段：%s。\n待确认字段：%s。\n思考轮次：%d。\n置信度：medium。")
                .formatted(summary, toolName, context.userId(), usedContextOf(slots, List.of()),
                        derived.isEmpty() ? "无" : describe(derived), "无", rounds);
        RiskLevel risk = tool.permission() == Permission.READ_ONLY ? RiskLevel.LOW : RiskLevel.MEDIUM;
        return new AgentReply(taskId, text,
                List.of(new Evidence(toolName, 0L, Instant.now().toString(), summary, false)),
                Confidence.MEDIUM,
                List.of(new Action("大模型规划并调用 " + toolName + "（" + tool.permission() + "）", risk, false)),
                usage, false, null);
    }

    private static AgentReply clarified(String taskId, String reason, String termination, List<String> pending,
                                        Map<String, String> derived, String usedContext, int rounds,
                                        Usage usage, DialogueSlots slots) {
        List<String> parts = new ArrayList<>();
        if (reason != null && !reason.isBlank()) {
            parts.add(reason);
        }
        if (termination != null && !termination.isBlank()) {
            parts.add("终止原因：" + termination);
        }
        String text = ("结论：%s。\n已用上下文：%s。\n推导字段：%s。\n待确认字段：%s。\n思考轮次：%d。\n置信度：low。")
                .formatted(String.join("；", parts), usedContext,
                        derived.isEmpty() ? "无" : describe(derived),
                        pending.isEmpty() ? "无" : String.join("、", pending), rounds);
        return new AgentReply(taskId, text, List.of(), Confidence.LOW, List.of(), usage, false, null);
    }

    private static AgentReply degraded(String taskId, String text, String reason, Usage usage, int rounds) {
        String visible = text + "（" + reason + "；思考轮次 " + rounds + "）";
        return new AgentReply(taskId, visible,
                List.of(new Evidence("rdmp_dialogue", 0L, Instant.now().toString(), reason, false)),
                Confidence.LOW, List.of(), usage, true, reason);
    }

    private static AgentReply degraded(String taskId, String text, String reason) {
        return degraded(taskId, text, reason, Usage.unavailable(), 0);
    }

    private static String describe(Map<String, String> derived) {
        List<String> parts = new ArrayList<>();
        derived.forEach((field, value) -> parts.add(field + "=" + value + "（system-generated）"));
        return String.join(", ", parts);
    }

    private static Usage accumulate(Usage total, ModelResponse response) {
        if (response == null) {
            return total;
        }
        String model = response.model() != null ? response.model() : total.model();
        return new Usage(total.promptTokens() + response.promptTokens(),
                total.completionTokens() + response.completionTokens(), total.latencyMs(), model);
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
