package com.nxch.agent.app.dialogue;

import com.nxch.agent.app.config.AgentProperties;
import com.nxch.agent.app.rdmp.DialogueExchange;
import com.nxch.agent.app.rdmp.DialogueSlots;
import com.nxch.agent.app.rdmp.ToolFieldPolicy;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.runtime.Action;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Clarification;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.DialoguePersona;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.RiskLevel;
import com.nxch.agent.core.runtime.ThinkingEvent;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionMessage;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.model.ModelAccessDeniedException;
import com.nxch.agent.model.ModelGateway;
import com.nxch.agent.model.ModelOutputIncompleteException;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.AgentStartEvent;
import io.agentscope.core.event.ModelCallStartEvent;
import io.agentscope.core.event.ThinkingBlockStartEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.tool.Toolkit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 基于 AgentScope 的对话运行时：由 {@link ReActAgent} 承载「理解—决策—执行—复核」循环，
 * 本项目只保留守门、授权、会话与文案四件事（design.md D3）。
 *
 * <p>同步与流式共用 {@link #invokeStream}：消费 {@code streamEvents} 把 AgentScope 事件映射为
 * 面向用户的中文阶段进展，阶段摘要与最终 {@code AgentReply.steps()} 同源，避免两套口径漂移。</p>
 *
 * <p>四条出口全部走 {@link UserFacingText}：自然回答、需要补充、需要授权、降级；
 * 不把工具内部名、协议字段或异常类名带到用户面前。</p>
 */
@Component
@Primary
@ConditionalOnProperty(name = "agent.runtime.mode", havingValue = "embedded", matchIfMissing = true)
public class AgentScopeDialogueRuntime implements AgentRuntime {

    private static final Logger log = LoggerFactory.getLogger(AgentScopeDialogueRuntime.class);

    /** 对话运行时只挂这三件事，目录白名单在注册阶段就固定。 */
    static final List<String> DIALOGUE_TOOLS = List.of(
            "rdmp_requirement_create", "rdmp_requirement_query", "rdmp_requirement_approve");

    private final ModelGateway modelGateway;
    private final ToolRegistry toolRegistry;
    private final SessionStore sessionStore;
    private final AgentProperties properties;
    private final String modelName;
    /** 单轮整体超时：带思维链的通道单次调用就几十秒，ReAct 一轮还可能多次调模型，不写死 90 秒。 */
    private final Duration timeout;

    public AgentScopeDialogueRuntime(ModelGateway modelGateway, ToolRegistry toolRegistry,
                                     SessionStore sessionStore, AgentProperties properties) {
        this.modelGateway = modelGateway;
        this.toolRegistry = toolRegistry;
        this.sessionStore = sessionStore;
        this.properties = properties;
        this.modelName = properties.model().provider();
        this.timeout = Duration.ofSeconds(properties.dialogue().effectiveTimeoutSeconds());
    }

    @Override
    public AgentReply invoke(AgentRequest request, ToolContext context) {
        return invokeStream(request, context, null);
    }

    @Override
    public AgentReply invokeStream(AgentRequest request, ToolContext context,
                                   Consumer<ThinkingEvent> progress) {
        String taskId = TraceContext.taskId().orElseGet(() -> UUID.randomUUID().toString());
        DialogueExchange exchange = exchangeOf(request);
        SessionData session = sessionStore.load(request.sessionId()).orElse(null);
        DialogueSlots slots = exchange != null
                ? exchange.slots()
                : DialogueSlots.fromJson(session == null ? null : session.attributes().get(DialogueSlots.SESSION_ATTRIBUTE));

        int maxIters = Math.max(1, Math.min(request.maxRounds(), AgentRequest.HARD_MAX_ROUNDS));
        ToolRunRecorder recorder = new ToolRunRecorder();
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter(modelGateway, modelName,
                properties.model().maxTokens());
        ReActAgent agent = buildAgent(adapter, recorder, request, context, maxIters);
        ThinkingRecorder thinking = new ThinkingRecorder(progress);

        Msg reply;
        try {
            agent.streamEvents(toMessages(session, request), RuntimeContext.empty())
                    .timeout(timeout)
                    .doOnNext(thinking::accept)
                    .blockLast(timeout);
            reply = thinking.result();
        } catch (ModelOutputIncompleteException e) {
            return degradeIncomplete(taskId, e, usageOf(adapter), thinking);
        } catch (ModelAccessDeniedException e) {
            return degradeWithUserText(taskId, "出网内容被安全策略拦截：" + e.getMessage(), usageOf(adapter), thinking);
        } catch (RuntimeException e) {
            // 框架可能把异常包进自己的错误类型，按 cause 链再认一次「输出不完整」
            ModelOutputIncompleteException incomplete = causeOf(e, ModelOutputIncompleteException.class);
            if (incomplete != null) {
                return degradeIncomplete(taskId, incomplete, usageOf(adapter), thinking);
            }
            log.warn("对话运行时异常 taskId={}", taskId, e);
            return degradeWithUserText(taskId, "模型通道异常：" + rootMessage(e), usageOf(adapter), thinking);
        }
        Usage usage = usageOf(adapter);

        // 被拒优先：无论模型后来怎么说，只要发生了未授权写操作，就按「需要授权」回答
        if (recorder.anyDenied()) {
            log.info("写操作未授权 taskId={} tools={}", taskId, recorder.deniedTools());
            return degradeWithUserText(taskId, "ToolNotAllowed / 授权", usage, thinking);
        }

        ToolRunRecorder.Run lastRun = recorder.last().orElse(null);
        if (lastRun != null) {
            slots = absorbArguments(slots, recorder);
            publishSlots(exchange, slots);
            if (lastRun.ok()) {
                return executed(taskId, lastRun, usage, slots, thinking);
            }
        }

        // 缺必填字段优先于模型解释：把「还差什么」结构化地告诉用户，而不是让模型自由发挥
        List<String> pending = pendingFields(slots, recorder);
        if (!pending.isEmpty()) {
            publishSlots(exchange, slots);
            return clarified(taskId, pending, slots, usage, thinking);
        }

        Optional<String> answer = AssistantTextResolver.lastAssistantText(
                reply == null ? List.of() : List.of(reply));
        publishSlots(exchange, slots);
        if (answer.isPresent()) {
            return new AgentReply(taskId, answer.get(), List.of(), Confidence.MEDIUM, List.of(),
                    usage, false, null, TurnStatus.COMPLETED,
                    thinking.finish("组织回答"), null);
        }
        if (lastRun != null) {
            return degradeWithUserText(taskId, "ToolCallInvalid / 参数", usage, thinking);
        }
        return degradeWithUserText(taskId, "空回答", usage, thinking);
    }

    /**
     * 把 AgentScope 事件收敛成面向用户的阶段摘要；只读取事件类型与安全字段，
     * 不读取增量文本（原始思维链、工具入参原文本都不进入 SSE）。
     */
    private static final class ThinkingRecorder {

        private static final int MAX_STEPS = 5;

        private final Consumer<ThinkingEvent> sink;
        private final long startedAt = System.nanoTime();
        private final List<ThinkingEvent> events = new ArrayList<>();
        private Msg result;
        private int modelCalls;

        private ThinkingRecorder(Consumer<ThinkingEvent> sink) {
            this.sink = sink;
        }

        Msg result() {
            return result;
        }

        void accept(AgentEvent event) {
            if (event instanceof AgentStartEvent || event instanceof ModelCallStartEvent) {
                if (modelCalls++ == 0) {
                    emit("UNDERSTAND", "理解你的需求");
                } else {
                    emit("PLAN", "正在梳理处理步骤");
                }
            } else if (event instanceof ThinkingBlockStartEvent) {
                emit("PLAN", "正在梳理处理步骤");
            } else if (event instanceof ToolCallStartEvent toolCall) {
                emit("ACT", UserFacingText.actionName(toolCall.getToolCallName()));
            } else if (event instanceof ToolResultStartEvent) {
                emit("OBSERVE", "已获取结果，正在整理");
            } else if (event instanceof AgentResultEvent agentResult) {
                result = agentResult.getResult();
            }
        }

        /** 追加最终结果前的收口阶段：为本轮步骤留出最后一条，不占用流式推送中的名额。 */
        List<String> finish(String summary) {
            emit("ANSWER", summary);
            return steps();
        }

        List<String> steps() {
            return events.stream().map(ThinkingEvent::summary).toList();
        }

        private void emit(String phase, String raw) {
            if (events.size() >= (sink == null ? MAX_STEPS : MAX_STEPS - 1) && !"ANSWER".equals(phase)) {
                return;
            }
            String summary = limit(raw);
            if (summary.isBlank()) {
                return;
            }
            if (events.stream().anyMatch(e -> e.summary().equals(summary))) {
                return;
            }
            long elapsedMs = Math.max(0L, (System.nanoTime() - startedAt) / 1_000_000L);
            long lastElapsed = events.isEmpty() ? 0L : events.get(events.size() - 1).elapsedMs();
            ThinkingEvent event = new ThinkingEvent(events.size() + 1, phase, summary,
                    Math.max(lastElapsed, elapsedMs));
            events.add(event);
            if (sink != null) {
                sink.accept(event);
            }
        }

        private static String limit(String raw) {
            if (raw == null) {
                return "";
            }
            String trimmed = raw.strip();
            return trimmed.length() > 20 ? trimmed.substring(0, 20) : trimmed;
        }
    }

    private ReActAgent buildAgent(AgentScopeModelAdapter adapter, ToolRunRecorder recorder,
                                  AgentRequest request, ToolContext context, int maxIters) {
        Toolkit toolkit = new Toolkit();
        for (String name : DIALOGUE_TOOLS) {
            AgentTool<?, ?> tool = toolRegistry.find(name).orElse(null);
            if (tool == null) {
                continue;
            }
            toolkit.registerAgentTool(new AuthorizingAgentTool(tool, Set.copyOf(request.allowedTools()), context, recorder));
        }
        return ReActAgent.builder()
                .name("echannel-dialogue")
                .description(DialoguePersona.POSITIONING)
                .sysPrompt(DialoguePersona.systemPrompt(String.join(", ", DIALOGUE_TOOLS)))
                .model(adapter)
                .toolkit(toolkit)
                .maxIters(maxIters)
                .enableMetaTool(false)
                .enableTaskList(false)
                .build();
    }

    /** 会话历史折成 AgentScope 消息；末尾若还没有本轮输入则补上。 */
    private List<Msg> toMessages(SessionData session, AgentRequest request) {
        List<Msg> messages = new ArrayList<>();
        if (session != null) {
            int keep = Math.max(2, properties.dialogue().historyRounds() * 2);
            List<SessionMessage> history = session.messages();
            List<SessionMessage> tail = history.size() > keep
                    ? history.subList(history.size() - keep, history.size())
                    : history;
            for (SessionMessage message : tail) {
                messages.add(toMsg(message));
            }
        }
        if (messages.isEmpty() || !isSameInput(messages.get(messages.size() - 1), request.input())) {
            messages.add(Msg.builderForRole(MsgRole.USER).textContent(request.input()).build());
        }
        return messages;
    }

    private static Msg toMsg(SessionMessage message) {
        MsgRole role = "assistant".equalsIgnoreCase(message.role()) ? MsgRole.ASSISTANT : MsgRole.USER;
        return Msg.builderForRole(role).textContent(message.content() == null ? "" : message.content()).build();
    }

    private static boolean isSameInput(Msg message, String input) {
        return message.getRole() == MsgRole.USER
                && message.getTextContent() != null
                && message.getTextContent().trim().equals(input.trim());
    }

    /** 把工具实际用过的入参记进槽位：跨轮继承「刚才的标题」靠它。 */
    private static DialogueSlots absorbArguments(DialogueSlots slots, ToolRunRecorder recorder) {
        DialogueSlots next = slots;
        for (ToolRunRecorder.Run run : recorder.runs()) {
            next = next.withTool(run.tool());
            for (Map.Entry<String, Object> arg : run.arguments().entrySet()) {
                if (arg.getValue() == null) {
                    continue;
                }
                String value = String.valueOf(arg.getValue());
                if (value.isBlank()) {
                    continue;
                }
                next = next.withField(arg.getKey(), value, DialogueSlots.SOURCE_USER);
            }
        }
        List<String> missing = next.tool() == null ? List.of() : ToolFieldPolicy.missingUserFields(next.tool(), next);
        return next.withMissingFields(missing);
    }

    private static List<String> pendingFields(DialogueSlots slots, ToolRunRecorder recorder) {
        Set<String> pending = new LinkedHashSet<>();
        String tool = slots.tool();
        if (tool == null) {
            tool = recorder.last().map(ToolRunRecorder.Run::tool).orElse(null);
        }
        if (tool != null) {
            pending.addAll(ToolFieldPolicy.missingUserFields(tool, slots));
        }
        return List.copyOf(pending);
    }

    private static AgentReply executed(String taskId, ToolRunRecorder.Run run,
                                       Usage usage, DialogueSlots slots, ThinkingRecorder thinking) {
        String action = UserFacingText.actionName(run.tool());
        StringBuilder text = new StringBuilder();
        text.append("结论：").append(run.summary()).append('\n');
        text.append("依据：本次通过「").append(action).append("」完成操作，结果以需求平台当前数据为准。\n");
        text.append("下一步：").append(nextStepOf(run.tool())).append('\n');
        String facts = factsOf(slots);
        if (!facts.isBlank()) {
            text.append("已记下的信息：").append(facts).append("。\n");
        }
        text.append("置信度：中（操作已执行成功，结果以上游平台数据为准）。");
        RiskLevel risk = isReadOnly(run.tool()) ? RiskLevel.LOW : RiskLevel.MEDIUM;
        return new AgentReply(taskId, text.toString(),
                List.of(new Evidence(action, 0L, Instant.now().toString(), run.summary(), false)),
                Confidence.MEDIUM,
                List.of(new Action("已执行「" + action + "」", risk, false)),
                usage, false, null, TurnStatus.COMPLETED,
                thinking.finish("整理结果"), null);
    }

    private static boolean isReadOnly(String tool) {
        return "rdmp_requirement_query".equals(tool);
    }

    private static AgentReply clarified(String taskId, List<String> pending, DialogueSlots slots,
                                        Usage usage, ThinkingRecorder thinking) {
        String pendingText = UserFacingText.pending(pending);
        StringBuilder text = new StringBuilder();
        text.append("还需要你确认：").append(pendingText).append("。补充后我就能继续。\n");
        String facts = factsOf(slots);
        if (!facts.isBlank()) {
            text.append("已记下的信息：").append(facts).append("。\n");
        }
        text.append(UserFacingText.notExecuted()).append('\n');
        text.append("置信度：低（还缺少必要信息，暂时无法判断与执行）。");
        List<String> labels = pending.stream().map(UserFacingText::fieldLabel).toList();
        Clarification clarification = new Clarification(labels, "请补充" + pendingText + "，我再继续。");
        return new AgentReply(taskId, text.toString(), List.of(), Confidence.LOW, List.of(), usage, false, null,
                TurnStatus.NEEDS_CLARIFICATION,
                thinking.finish("需要确认" + pendingText), clarification);
    }

    private static AgentReply degradeWithUserText(String taskId, String reason, Usage usage,
                                                  ThinkingRecorder thinking) {
        log.warn("对话降级 taskId={} reason={}", taskId, reason);
        return new AgentReply(taskId, UserFacingText.reason(reason, TraceContext.traceIdOr("-")),
                List.of(), Confidence.LOW, List.of(), usage, true, UserFacingText.category(reason),
                TurnStatus.DEGRADED, thinking.finish("未能完成，已给出可操作提示"), null);
    }

    /** 输出不完整（截断/空内容）：用户看到可操作原因，内部原因写日志，用量不能因为失败就丢。 */
    private static AgentReply degradeIncomplete(String taskId, ModelOutputIncompleteException e, Usage usage,
                                                ThinkingRecorder thinking) {
        log.warn("对话降级 taskId={} reason={} stopReason={} blocks={} in={} out={}",
                taskId, e.getReason(), e.getStopReason(), String.join("+", e.getBlockTypes()),
                e.getInputTokens(), e.getOutputTokens());
        Usage spent = new Usage(usage.promptTokens() + e.getInputTokens(),
                usage.completionTokens() + e.getOutputTokens(), usage.latencyMs(), usage.model());
        return degradeWithUserText(taskId, "输出截断 / ModelOutputIncomplete", spent, thinking);
    }

    private static <T extends Throwable> T causeOf(Throwable error, Class<T> type) {
        Throwable current = error;
        int guard = 0;
        while (current != null && guard++ < 16) {
            if (type.isInstance(current)) {
                return type.cast(current);
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return null;
    }

    private static Usage usageOf(AgentScopeModelAdapter adapter) {
        return new Usage(adapter.promptTokens(), adapter.completionTokens(), 0L, adapter.lastModel());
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

    private static String nextStepOf(String tool) {
        if (tool == null) {
            return "如需继续，告诉我下一步即可。";
        }
        return switch (tool) {
            case "rdmp_requirement_create" -> "新建的需求需要提交评审后才会进入审批；如需继续，可以让我提交或审批。";
            case "rdmp_requirement_approve" -> "审批已完成，可在需求详情查看最新状态。";
            case "rdmp_requirement_query" -> "如需查看某条需求的详情，把需求编号告诉我即可。";
            default -> "如需继续，告诉我下一步即可。";
        };
    }

    /** 已收集信息的用户可读摘要，最多 4 项。 */
    private static String factsOf(DialogueSlots slots) {
        if (slots == null || slots.fields().isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        Map<String, String> ordered = new LinkedHashMap<>(slots.fields());
        ordered.forEach((field, value) -> {
            if (parts.size() < 4) {
                parts.add(UserFacingText.fieldLabel(field) + "=" + value);
            }
        });
        return String.join("、", parts);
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
