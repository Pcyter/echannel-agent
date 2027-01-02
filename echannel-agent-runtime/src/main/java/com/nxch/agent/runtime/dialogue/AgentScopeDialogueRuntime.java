package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.rdmp.DialogueExchange;
import com.nxch.agent.runtime.rdmp.DialogueIntent;
import com.nxch.agent.runtime.rdmp.DialogueSlots;
import com.nxch.agent.runtime.rdmp.PendingTurn;
import com.nxch.agent.runtime.rdmp.RequirementQueryTool;
import com.nxch.agent.runtime.rdmp.RequirementReferenceResolver;
import com.nxch.agent.runtime.rdmp.RequirementReviewFlow;
import com.nxch.agent.runtime.rdmp.ResolvedReference;
import com.nxch.agent.runtime.dto.RdmpDtos;
import com.nxch.agent.runtime.rdmp.RdmpClient;
import com.nxch.agent.runtime.rdmp.RdmpUnavailableException;
import com.nxch.agent.runtime.rdmp.ToolFieldPolicy;
import com.nxch.agent.runtime.rdmp.UserInputFacts;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.runtime.Action;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.runtime.Clarification;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.DialoguePersona;
import com.nxch.agent.core.runtime.AnswerStream;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.InterjectionState;
import com.nxch.agent.core.runtime.InterjectionUpdate;
import com.nxch.agent.core.runtime.MemoryChange;
import com.nxch.agent.core.runtime.RiskLevel;
import com.nxch.agent.core.runtime.ThinkingEvent;
import com.nxch.agent.core.runtime.TurnControl;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.runtime.Usage;
import com.nxch.agent.core.guard.DefaultDataClassifier;
import com.nxch.agent.core.guard.DefaultGatekeeper;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.guard.GateDecision;
import com.nxch.agent.core.guard.Gatekeeper;
import com.nxch.agent.core.session.SessionData;
import com.nxch.agent.core.session.SessionMessage;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.model.ModelAccessDeniedException;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelOutputIncompleteException;
import com.nxch.agent.runtime.profile.ProfileMemoryService;
import com.nxch.agent.runtime.profile.ProfileUserKeys;
import com.nxch.agent.runtime.profile.ProfilePromptRenderer;
import com.nxch.agent.runtime.profile.UserProfileMemory;
import com.nxch.agent.runtime.session.SessionBackedAgentStateStore;
import com.nxch.agent.core.attachment.ResolvedAttachment;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.URLSource;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.AgentStartEvent;
import io.agentscope.core.event.ModelCallStartEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.ThinkingBlockStartEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import lombok.extern.slf4j.Slf4j;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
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
@Slf4j
public class AgentScopeDialogueRuntime implements AgentRuntime {

    /** 对话运行时挂四件事（查询/创建/审批/驳回），目录白名单在注册阶段就固定。 */
    static final List<String> DIALOGUE_TOOLS = List.of(
            "rdmp_requirement_create", "rdmp_requirement_query",
            "rdmp_requirement_approve", "rdmp_requirement_reject");

    /**
     * 技能管理工具（任务 3.3）：只读查询默认注册进工具面；写工具同样注册但受
     * {@code AuthorizingAgentTool} + 权限策略双重拦截（本轮 allowedTools 须显式含该工具）。
     * {@code agent.user-skills.enabled=false} 时两个工具都不注册（任务 3.6 降级：模型不可见即不可路由）。
     */
    static final List<String> SKILL_TOOLS = List.of("user_skill_query", "user_skill_manage");

    /** 本轮注册进 Toolkit 的工具名（任务 3.6：技能开关关闭时技能工具不进工具面，模型不可路由）。 */
    static List<String> effectiveToolNames(AgentProperties.UserSkills userSkills) {
        java.util.List<String> names = new java.util.ArrayList<>(DIALOGUE_TOOLS);
        if (userSkills == null || userSkills.isEnabled()) {
            names.addAll(SKILL_TOOLS);
        }
        return java.util.List.copyOf(names);
    }

    private final ModelGateway modelGateway;
    private final ToolRegistry toolRegistry;
    private final SessionStore sessionStore;
    private final AgentProperties properties;
    private final RequirementDecompositionService decompositionService;
    private final HarnessAgentFactory harnessAgentFactory;
    private final ProfileMemoryService profileMemory;
    private final ProfilePromptRenderer profilePromptRenderer;
    private final String modelName;
    /** 单轮整体超时：带思维链的通道单次调用就几十秒，ReAct 一轮还可能多次调模型，不写死 90 秒。 */
    private final Duration timeout;

    @Autowired
    public AgentScopeDialogueRuntime(ModelGateway modelGateway, ToolRegistry toolRegistry,
                                     SessionStore sessionStore, AgentProperties properties,
                                     RequirementDecompositionService decompositionService,
                                     HarnessAgentFactory harnessAgentFactory,
                                     ProfileMemoryService profileMemory,
                                     ProfilePromptRenderer profilePromptRenderer) {
        this.modelGateway = modelGateway;
        this.toolRegistry = toolRegistry;
        this.sessionStore = sessionStore;
        this.properties = properties;
        this.decompositionService = decompositionService;
        this.harnessAgentFactory = harnessAgentFactory;
        this.profileMemory = profileMemory;
        this.profilePromptRenderer = profilePromptRenderer;
        this.modelName = properties.model().provider();
        this.timeout = Duration.ofSeconds(properties.dialogue().effectiveTimeoutSeconds());
    }

    /** 兼容既有测试/装配：不启用画像预处理（生产容器使用完整构造器）。 */
    public AgentScopeDialogueRuntime(ModelGateway modelGateway, ToolRegistry toolRegistry,
                                     SessionStore sessionStore, AgentProperties properties,
                                     RequirementDecompositionService decompositionService,
                                     HarnessAgentFactory harnessAgentFactory) {
        this(modelGateway, toolRegistry, sessionStore, properties, decompositionService,
                harnessAgentFactory, null, null);
    }

    /** 画像专项测试：沿用默认 Harness 工厂，只注入画像服务与渲染器。 */
    public AgentScopeDialogueRuntime(ModelGateway modelGateway, ToolRegistry toolRegistry,
                                     SessionStore sessionStore, AgentProperties properties,
                                     RequirementDecompositionService decompositionService,
                                     ProfileMemoryService profileMemory,
                                     ProfilePromptRenderer profilePromptRenderer) {
        this(modelGateway, toolRegistry, sessionStore, properties, decompositionService,
                new HarnessAgentFactory(properties, new SessionBackedAgentStateStore(sessionStore),
                        new HarnessWorkspaceSeed(properties)), profileMemory, profilePromptRenderer);
    }

    /** 供既有测试构造：注入自定义解构服务，其余按默认 Harness 工厂装配。 */
    public AgentScopeDialogueRuntime(ModelGateway modelGateway, ToolRegistry toolRegistry,
                                     SessionStore sessionStore, AgentProperties properties,
                                     RequirementDecompositionService decompositionService) {
        this(modelGateway, toolRegistry, sessionStore, properties, decompositionService,
                new HarnessAgentFactory(properties, new SessionBackedAgentStateStore(sessionStore),
                        new HarnessWorkspaceSeed(properties)));
    }

    /** 供既有测试构造：默认按同一通道装配解构服务与 Harness 工厂。 */
    public AgentScopeDialogueRuntime(ModelGateway modelGateway, ToolRegistry toolRegistry,
                                     SessionStore sessionStore, AgentProperties properties) {
        this(modelGateway, toolRegistry, sessionStore, properties,
                new RequirementDecompositionService(modelGateway, properties));
    }

    /**
     * 单轮有界超时：harness 启用沙箱时再把 {@code agent.harness.sandbox-timeout-seconds}
     * 作为上限参与取整（框架 2.0.5 的 DockerFilesystemSpec 无实例级超时 API），
     * 保证沙箱执行时间不会超过运维配置的实例预算。
     */
    Duration effectiveTurnTimeout() {
        AgentProperties.Harness h = properties.harness();
        if (h.isHarnessMode() && h.isSandboxEnabled() && h.sandboxTimeoutSeconds() > 0) {
            Duration sandbox = Duration.ofSeconds(h.sandboxTimeoutSeconds());
            if (sandbox.compareTo(timeout) < 0) {
                return sandbox;
            }
        }
        return timeout;
    }

    /** 需求平台访问入口：实体解析与只读核对用；测试可注入 mock。 */
    private RdmpClient rdmpClient() {
        return toolRegistry.find("rdmp_requirement_query")
                .map(t -> ((RequirementQueryTool) t).rdmpClient())
                .orElse(null);
    }

    @Override
    public AgentReply invoke(AgentRequest request, ToolContext context) {
        return invokeStream(request, context, null);
    }

    /**
     * <b>[5] 链路位置</b>：一轮对话的运行时入口，同步 {@link #invoke} 也走这里。来源
     * {@code ChatTurnOrchestrator#streamReply}；去向 {@link #buildAgent} 装配 agent，随后进入 ReAct
     * 循环（见 [7]）。正常信号：会话按 {@code (userId, sessionId)} 复合键命中、续跑请求重放原输入、
     * {@code maxIters} 被夹在 {@code [1, HARD_MAX_ROUNDS]}。失败分界：模型输出截断、出网内容被拦截、
     * 通道异常都在本方法内降级为可读回复，不向上抛。
     */
    @Override
    public AgentReply invokeStream(AgentRequest request, ToolContext context,
                                   Consumer<ThinkingEvent> progress) {
        return invokeStream(request, context, progress, AnswerStream.NONE);
    }

    /**
     * 流式入口（含正文增量）：除阶段进展外，把主 Agent 最终正文片段经 {@code answer} 实时回调，
     * 同轮已输出文本后转为工具调用时回调 {@link AnswerStream#reset()} 丢弃过渡文本。
     */
    @Override
    public AgentReply invokeStream(AgentRequest request, ToolContext context,
                                   Consumer<ThinkingEvent> progress, AnswerStream answer) {
        return invokeStream(request, context, progress, answer, TurnControl.disabled(), null);
    }

    @Override
    public AgentReply invokeStream(AgentRequest request, ToolContext context,
                                   Consumer<ThinkingEvent> progress, TurnControl control,
                                   Consumer<InterjectionUpdate> interjectionSink) {
        return invokeStream(request, context, progress, AnswerStream.NONE, control, interjectionSink);
    }

    @Override
    public AgentReply invokeStream(AgentRequest request, ToolContext context,
                                   Consumer<ThinkingEvent> progress, AnswerStream answer,
                                   TurnControl control, Consumer<InterjectionUpdate> interjectionSink) {
        TurnControl turnControl = control == null ? TurnControl.disabled() : control;
        if (interjectionSink != null) {
            turnControl.setListener(interjectionSink);
        }
        AtomicReference<List<MemoryChange>> memoryChanges = new AtomicReference<>(List.of());
        try {
            AgentReply reply = doInvokeStream(request, context, progress, answer, turnControl, memoryChanges);
            return reply.withMemoryChanges(memoryChanges.get());
        } finally {
            // 本轮收口（正常/降级/取消/异常）后不再接受插话，残留队列标记未并入
            turnControl.close();
        }
    }

    private AgentReply doInvokeStream(AgentRequest request, ToolContext context,
                                      Consumer<ThinkingEvent> progress, AnswerStream answer,
                                      TurnControl turnControl,
                                      AtomicReference<List<MemoryChange>> memoryChanges) {
        long startedAt = System.nanoTime();
        String taskId = TraceContext.taskId().orElseGet(() -> UUID.randomUUID().toString());
        DialogueExchange exchange = exchangeOf(request);
        // 会话按 (userId, sessionId) 复合键隔离（SEC-01）：不同用户共用同一 sessionId 时互不可见槽位
        String sessionUserId = context == null || context.userId() == null || context.userId().isBlank()
                ? "anonymous" : context.userId();
        SessionData session = sessionStore.load(sessionUserId, request.sessionId()).orElse(null);
        DialogueSlots slots = exchange != null
                ? exchange.slots()
                : DialogueSlots.fromJson(session == null ? null : session.attributes().get(DialogueSlots.SESSION_ATTRIBUTE));
        DialogueIntent intent = exchange != null && exchange.intent() != null
                ? exchange.intent()
                : DialogueIntent.fromJson(session == null ? null : session.attributes().get(DialogueIntent.SESSION_ATTRIBUTE));
        PendingTurn pendingTurn = exchange != null && exchange.pendingTurn() != null
                ? exchange.pendingTurn()
                : PendingTurn.fromJson(session == null ? null : session.attributes().get(PendingTurn.SESSION_ATTRIBUTE));
        boolean entityResolutionEnabled = properties.dialogue().isEntityResolutionEnabled();
        boolean pendingTurnEnabled = properties.dialogue().isPendingTurnEnabled();

        // 续跑请求：重放降级轮的原始输入（写前核对在执行编排里做）
        String effectiveInput = request.input();
        boolean isResume = pendingTurnEnabled && UserInputFacts.isResumeRequest(effectiveInput);
        if (isResume && pendingTurn == null) {
            // 6.2：没有待续操作时直接说明，不重放、不猜测
            ThinkingRecorder thinking = new ThinkingRecorder(progress);
            publishState(exchange, slots, intent, null);
            return new AgentReply(taskId, UserFacingText.noPendingTurn(), List.of(), Confidence.HIGH,
                    List.of(), Usage.unavailable(), false, null, TurnStatus.COMPLETED,
                    thinking.finish("当前没有待继续操作"), null);
        }
        if (isResume && pendingTurn != null) {
            effectiveInput = pendingTurn.input() == null ? effectiveInput : pendingTurn.input();
        }

        String currentIntent = UserInputFacts.detectIntent(effectiveInput);
        boolean correction = UserInputFacts.isCorrection(effectiveInput);
        List<String> recentUserMessages = recentUserMessages(session, effectiveInput);

        // 长期画像（persist-user-profile-memory D3/D4）：在构建系统提示前先执行本轮显式记忆命令，
        // 删除/清空先提交，再按最新快照构建本轮上下文；混合句不截断业务输入，继续原 Agent 流程
        ProfileMemoryService.TurnResult memoryResult = ProfileMemoryService.TurnResult.none();
        if (profileMemory != null) {
            memoryResult = profileMemory.handleTurn(sessionUserId, effectiveInput);
        }
        memoryChanges.set(memoryResult.changes());
        if (memoryResult.pureCommand() && memoryResult.handled()) {
            // 纯画像管理句：确定性中文回执，不调用模型，避免无谓成本与误写
            return new AgentReply(taskId, memoryResult.replyText(), List.of(), Confidence.HIGH, List.of(),
                    Usage.unavailable(), false, null, TurnStatus.COMPLETED,
                    List.of("处理长期记忆"), null, memoryResult.changes());
        }

        // 意图延续：本轮没有新的需求动作时，沿用上一轮的待办意图（缺参时意图不丢）
        if (DialogueIntent.ANSWER.equals(currentIntent) && intent.active()) {
            currentIntent = intent.kind();
        }

        int maxIters = Math.max(1, Math.min(request.maxRounds(), AgentRequest.HARD_MAX_ROUNDS));
        ToolRunRecorder recorder = new ToolRunRecorder();
        DialogueRunContext runContext = new DialogueRunContext(
                Set.copyOf(request.allowedTools()), context, recorder,
                sessionUserId, request.sessionId(), taskId);
        // 6.2：同步流式链路使用 force_sync 并把子 Agent 超时约束在本轮预算内，
        // 避免后台子 Agent 转异步后 SSE 连接悬挂；长任务仍由 PendingTurn 承接续跑。
        int subagentTimeoutSeconds = Math.max(1, Math.min(
                properties.dialogue().timeoutSeconds(), 120));
        RuntimeContext runtimeContext = RuntimeContext.builder()
                .userId(sessionUserId)
                .sessionId(request.sessionId())
                .put(DialogueRunContext.class, runContext)
                .put("X-Task-Id", taskId)
                .put(io.agentscope.harness.agent.tool.AgentSpawnTool.CTX_FORCE_SYNC, Boolean.TRUE)
                .put(io.agentscope.harness.agent.tool.AgentSpawnTool.CTX_FORCE_SYNC_TIMEOUT_SECONDS,
                        subagentTimeoutSeconds)
                .build();
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter(modelGateway, modelName,
                properties.model().maxTokens());
        // 装配本轮 agent：harness 模式由 HarnessAgent 承载工作区/计划/子 Agent/沙箱，
        // legacy 模式保留裸 ReActAgent 作为紧急回滚分支
        EventStream agent;
        try {
            agent = buildAgent(adapter, recorder, request, context, maxIters, sessionUserId,
                    profileSection(sessionUserId, memoryResult));
        } catch (SandboxUnavailableException e) {
            log.warn("沙箱后端不可达，诚实降级 taskId={}: {}", taskId, e.getMessage());
            return degradeTurn(taskId, "工作区沙箱暂不可用，请稍后重试", Usage.unavailable(),
                    request.input(), intent.withKind(currentIntent), recorder,
                    new ThinkingRecorder(progress), exchange, pendingTurnEnabled);
        }
        ThinkingRecorder thinking = new ThinkingRecorder(progress, answer);

        // 用户原话事实抽取：只有这些值才允许以 user 来源落槽
        Map<String, String> userFacts = new UserInputFacts().extract(effectiveInput);

        // [7] ReAct 循环本体：来源是 [6] 装配好的 agent；去向是循环内反复「想 → 调工具 → 看结果」；
        // 正常信号是 thinking.result() 取到最终 reply（随后继续实体解析与审批编排）；maxIters 到顶收敛，
        // 整个循环共用一个整体超时，输出截断与出网拦截在下面的 catch 降级，其它通道异常走兜底 catch。
        // [8] 工具调用出口：来源是模型产出的 tool_call，去向是 [9] 的授权闸门（Toolkit 按名字路由）；
        // 正常信号是工具结果回灌模型、进入下一轮；失败分界是工具名不在 [6] 注册集合（路由不到）、
        // 参数不合法（schema 不声明 required，必填由工具自身校验并给中文提示）。
        Msg reply = null;
        final StringBuilder partialText = new StringBuilder();
        final AtomicReference<Disposable> subscriptionRef = new AtomicReference<>();
        final AtomicReference<CountDownLatch> latchRef = new AtomicReference<>();
        turnControl.bindCancelAction(() -> {
            Disposable subscription = subscriptionRef.get();
            if (subscription != null) {
                subscription.dispose();
            }
            CountDownLatch latch = latchRef.get();
            if (latch != null) {
                latch.countDown();
            }
            try {
                agent.interrupt();
            } catch (RuntimeException ignored) {
                // 原生中断失败仅影响收敛速度，取消标志仍会阻断后续迭代
            }
        });
        // 插话不打断进行中的模型/工具步骤（规格：不得强行改写单次请求输入）；
        // 运行时在模型步骤结束后的安全检查点排空队列并重入 streamEvents，无需绑定中断动作。
        try {
            // ReAct / Harness 循环本体：harness 模式只传本轮输入，历史由 AgentState 自动恢复
            List<Msg> baseMessages = properties.harness().isHarnessMode()
                    ? List.of(userMsg(effectiveInput, request.attachments()))
                    : toMessages(session, request, effectiveInput);
            Duration turnTimeout = effectiveTurnTimeout();
            List<Msg> appliedExtras = new ArrayList<>();
            boolean cancelled = false;
            int iterations = 0;
            while (true) {
                if (turnControl.isCancelled()) {
                    cancelled = true;
                    break;
                }
                if (++iterations > AgentRequest.HARD_MAX_ROUNDS + 4) {
                    break;
                }
                // 安全检查点：下一次模型调用前排空插话队列并按提交顺序合并进上下文
                boolean mergedThisIteration = false;
                List<InterjectionUpdate> drained = turnControl.isInterjectionEnabled()
                        ? turnControl.drainPending() : List.of();
                List<Msg> appliedBatch = new ArrayList<>();
                List<InterjectionUpdate> accepted = new ArrayList<>();
                for (InterjectionUpdate update : drained) {
                    GateDecision decision = interjectionGate().inspect(update.input());
                    if (!decision.allow()) {
                        turnControl.reject(update.seq(), update.input(),
                                "补充内容未通过安全校验：" + decision.reason());
                        continue;
                    }
                    String masked = decision.payload() == null ? update.input() : decision.payload().content();
                    appliedBatch.add(Msg.builderForRole(MsgRole.USER).textContent(masked).build());
                    accepted.add(update);
                }
                if (!accepted.isEmpty()) {
                    mergedThisIteration = true;
                    appliedExtras.addAll(appliedBatch);
                    turnControl.markApplied(accepted, "MODEL_CALL_BOUNDARY");
                    thinking.addAppliedSupplement(appliedBatch.size());
                    thinking.clearResult();
                    reply = null;
                }
                if (reply != null) {
                    break;
                }
                // 上一轮流已收口且本轮没有新并入的补充：不再重复调用模型
                if (iterations > 1 && !mergedThisIteration) {
                    break;
                }
                List<Msg> streamMessages;
                if (properties.harness().isHarnessMode()) {
                    if (iterations == 1) {
                        // 首次调用：本轮输入 + 检查点已并入的补充一起送入模型
                        List<Msg> all = new ArrayList<>(baseMessages);
                        all.addAll(appliedBatch);
                        streamMessages = all;
                    } else {
                        // 重入调用：历史由 AgentState 承接，只追加新并入的补充
                        streamMessages = appliedBatch.isEmpty() ? baseMessages : List.copyOf(appliedBatch);
                    }
                } else if (appliedExtras.isEmpty()) {
                    streamMessages = baseMessages;
                } else {
                    List<Msg> all = new ArrayList<>(baseMessages);
                    all.addAll(appliedExtras);
                    streamMessages = all;
                }
                AtomicReference<Throwable> failure = new AtomicReference<>();
                CountDownLatch latch = new CountDownLatch(1);
                Disposable subscription = agent.streamEvents(streamMessages, runtimeContext)
                        .subscribeOn(Schedulers.boundedElastic())
                        .timeout(turnTimeout)
                        .doOnNext(event -> {
                            if (turnControl.isCancelled()) {
                                return;
                            }
                            thinking.accept(event);
                            boolean delegated = event.getSource() != null && !event.getSource().isBlank();
                            if (!delegated && event instanceof TextBlockDeltaEvent delta
                                    && delta.getDelta() != null) {
                                partialText.append(delta.getDelta());
                            }
                        })
                        .subscribe(ignored -> { }, error -> {
                            failure.set(error);
                            latch.countDown();
                        }, latch::countDown);
                subscriptionRef.set(subscription);
                latchRef.set(latch);
                boolean completed;
                try {
                    completed = latch.await(turnTimeout.toMillis() + 1000L, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    subscription.dispose();
                    if (turnControl.isCancelled()) {
                        cancelled = true;
                        break;
                    }
                    failure.compareAndSet(null, e);
                    completed = true;
                }
                if (turnControl.isCancelled()) {
                    subscription.dispose();
                    cancelled = true;
                    break;
                }
                if (!completed) {
                    subscription.dispose();
                    failure.compareAndSet(null, new TimeoutException("对话超时"));
                }
                Throwable error = failure.get();
                if (error != null) {
                    if (error instanceof RuntimeException runtimeException) {
                        throw runtimeException;
                    }
                    throw new RuntimeException(error);
                }
                reply = thinking.result();
                if (!turnControl.hasPending()) {
                    break;
                }
                if (!properties.dialogue().isInterjectionEnabled() || !turnControl.isInterjectionEnabled()) {
                    break;
                }
                // 仍有待合并插话：回到循环顶部检查点排空合并后重入 streamEvents
            }
            if (cancelled) {
                if (recorder.lastWrite().isPresent()) {
                    turnControl.markWriteOccurred();
                }
                turnControl.markUnmerged();
                return cancelledReply(taskId, partialText.toString(), thinking, usageOf(adapter));
            }
            if (recorder.lastWrite().isPresent()) {
                turnControl.markWriteOccurred();
            }
            if (reply == null) {
                reply = thinking.result();
            }
        } catch (ModelOutputIncompleteException e) {
            turnControl.markUnmerged();
            return degradeTurn(taskId, "输出截断 / ModelOutputIncomplete", spentUsage(adapter, e),
                    request.input(), intent.withKind(currentIntent), recorder, thinking, exchange, pendingTurnEnabled);
        } catch (ModelAccessDeniedException e) {
            turnControl.markUnmerged();
            return degradeTurn(taskId, "出网内容被安全策略拦截：" + e.getMessage(), usageOf(adapter),
                    request.input(), intent.withKind(currentIntent), recorder, thinking, exchange, pendingTurnEnabled);
        } catch (RuntimeException e) {
            turnControl.markUnmerged();
            // 框架可能把异常包进自己的错误类型，按 cause 链再认一次「输出不完整」
            ModelOutputIncompleteException incomplete = causeOf(e, ModelOutputIncompleteException.class);
            if (incomplete != null) {
                return degradeTurn(taskId, "输出截断 / ModelOutputIncomplete", spentUsage(adapter, incomplete),
                        request.input(), intent.withKind(currentIntent), recorder, thinking, exchange, pendingTurnEnabled);
            }
            log.warn("对话运行时异常 taskId={}", taskId, e);
            return degradeTurn(taskId, "模型通道异常：" + rootMessage(e), usageOf(adapter),
                    request.input(), intent.withKind(currentIntent), recorder, thinking, exchange, pendingTurnEnabled);
        }
        //TODO Graph 委托的只读分析：绕过对话意图路由与追问编排，直接把 ReActAgent 的最终回答作为分析产物
        if (A2aProtocol.SKILL_REQUIREMENT_ANALYSIS.equals(
                String.valueOf(request.variables().getOrDefault(
                        A2aProtocol.PARAM_ANALYSIS_MODE, "")))) {
            if (recorder.anyDenied()) {
                return degradeWithUserText(taskId, "ToolNotAllowed / 授权", usageOf(adapter), thinking);
            }
            String analysis = AssistantTextResolver.lastAssistantText(
                    reply == null ? List.of() : List.of(reply)).orElse("");
            publishState(exchange, slots, intent.withKind(DialogueIntent.ANSWER), null);
            if (analysis.isBlank()) {
                return degradeWithUserText(taskId, "空回答", usageOf(adapter), thinking);
            }
            return new AgentReply(taskId, analysis, List.of(), Confidence.MEDIUM, List.of(),
                    usageOf(adapter), false, null, TurnStatus.COMPLETED,
                    thinking.finish("整理分析结论"), null);
        }
        // 实体解析与审批编排：上游不可达必须据实降级，不得吞成「编号不存在」或机械追问编号（D-07）
        try {
            Duration remainingBudget = timeout.minus(Duration.ofNanos(System.nanoTime() - startedAt));
            return resolveAndReview(taskId, request, context, session, slots, intent, pendingTurn,
                    currentIntent, effectiveInput, recentUserMessages, isResume, entityResolutionEnabled,
                    pendingTurnEnabled, adapter, recorder, thinking, exchange, usageOf(adapter), reply, correction,
                    remainingBudget);
        } catch (RdmpUnavailableException e) {
            return degradeTurn(taskId, e.getMessage(), usageOf(adapter),
                    request.input(), intent.withKind(currentIntent), recorder, thinking, exchange, pendingTurnEnabled);
        }
    }

    private AgentReply resolveAndReview(String taskId, AgentRequest request, ToolContext context,
                                        SessionData session, DialogueSlots slots, DialogueIntent intent,
                                        PendingTurn pendingTurn, String currentIntent, String effectiveInput,
                                        List<String> recentUserMessages, boolean isResume,
                                        boolean entityResolutionEnabled, boolean pendingTurnEnabled,
                                        AgentScopeModelAdapter adapter,
                                        ToolRunRecorder recorder, ThinkingRecorder thinking,
                                        DialogueExchange exchange, Usage usage, Msg reply, boolean correction,
                                        Duration remainingBudget) {
        DialogueIntent nextIntent = intent.withKind(currentIntent);
        Map<String, String> userFacts = new UserInputFacts().extract(effectiveInput);
        // 实体解析：本轮输入/历史/工具结果中的编码与数字标识统一为 ResolvedReference
        ResolvedReference resolved = entityResolutionEnabled
                ? resolveTarget(effectiveInput, recentUserMessages, recorder, rdmpClient())
                : null;
        if (resolved != null) {
            nextIntent = nextIntent.withTarget(resolved);
        } else if (intent.targetId() == null && pendingTurn != null && pendingTurn.targetId() != null) {
            nextIntent = nextIntent.withTarget(new ResolvedReference(pendingTurn.targetId(),
                    pendingTurn.reqCode(), null, null, "resolved"));
        }
        for (Map.Entry<String, String> fact : userFacts.entrySet()) {
            nextIntent = nextIntent.withField(fact.getKey(), fact.getValue());
        }

        // 槽位吸收：工具入参进 lastCall 快照；用户原话事实与解析结果才进域字段
        // 以延续后的 nextIntent 判定字段归属，避免纯补充字段轮（无「创建」字样）把 title 落到查询域
        slots = absorbSlots(slots, recorder, request, resolved, userFacts, recentUserMessages, nextIntent);

        // 被拒优先：无论模型后来怎么说，只要发生了未授权写操作，就按「需要授权」回答
        if (recorder.anyDenied()) {
            log.info("写操作未授权 taskId={} tools={}", taskId, recorder.deniedTools());
            nextIntent = nextIntent.withKind(currentIntent);
            publishState(exchange, slots, nextIntent, pendingTurnEnabled ? pendingTurn : null);
            return degradeWithUserText(taskId, "ToolNotAllowed / 授权", usage, thinking);
        }

        // 意图驱动的审批/驳回编排：解析 → 预检 → 执行 → 汇报，预检查询不作为最终答复
        boolean wantsReview = DialogueIntent.APPROVE.equals(nextIntent.kind())
                || DialogueIntent.REJECT.equals(nextIntent.kind());
        // 6.3：续跑且中断前可能已写入 → 先只读核对，已流转则据实汇报，不重复执行写操作
        if (wantsReview && isResume && pendingTurn != null && pendingTurn.mayHaveWritten()
                && pendingTurn.targetId() != null && entityResolutionEnabled) {
            ResolvedReference fresh = refreshTargetStatus(new ResolvedReference(pendingTurn.targetId(),
                    pendingTurn.reqCode(), null, null, "resolved"), rdmpClient());
            if (fresh != null && fresh.status() != null && !"REVIEWING".equals(fresh.status())) {
                nextIntent = nextIntent.withKind(currentIntent).withTarget(fresh);
                publishState(exchange, slots, nextIntent, null);
                return correctionReply(taskId, fresh, usage, thinking);
            }
        }
        if (wantsReview && entityResolutionEnabled) {
            // 2.4：解析不到唯一目标时给核对/候选回复，不再机械追问"需求编号"
            RequirementReferenceResolver.Result resolution = resolveResult(effectiveInput,
                    recentUserMessages(session, effectiveInput), recorder, rdmpClient());
            if (resolution instanceof RequirementReferenceResolver.NotFound
                    || resolution instanceof RequirementReferenceResolver.Ambiguous
                    || resolution instanceof RequirementReferenceResolver.Conflict) {
                nextIntent = nextIntent.withClarification("需求编号");
                publishState(exchange, slots, nextIntent, pendingTurnEnabled ? pendingTurn : null);
                AgentReply resolutionReply = resolutionClarification(taskId, resolution, usage, thinking);
                if (resolutionReply != null) {
                    return resolutionReply;
                }
            }
            AgentReply reviewReply = reviewFlowReply(taskId, nextIntent, request, context, recorder,
                    slots, usage, thinking, session, effectiveInput, correction);
            if (reviewReply != null) {
                publishState(exchange, slots, nextIntent, null);
                return reviewReply;
            }
        }

        ToolRunRecorder.Run lastRun = recorder.last().orElse(null);
        // 仅审批/驳回编排中的预检查询不得作为最终答复；普通查询轮仍按查询结果收口
        boolean suppressQueryConclusion = wantsReview && lastRun != null && isPrecheckQuery(recorder, lastRun);
        if (lastRun != null && lastRun.ok() && !suppressQueryConclusion) {
            DialogueIntent doneIntent = nextIntent.withClarificationCleared();
            if (!"rdmp_requirement_query".equals(lastRun.tool())) {
                doneIntent = doneIntent.withKind(DialogueIntent.ANSWER);
            }
            publishState(exchange, slots, doneIntent, null);
            RequirementDecompositionService.DecompositionOutcome outcome =
                    decomposeIfApplicable(lastRun, recorder, nextIntent, remainingBudget);
            return executed(taskId, lastRun, usage, slots, thinking, outcome);
        }

        // 缺必填字段优先于模型解释：把「还差什么」结构化地告诉用户，而不是让模型自由发挥
        List<String> pending = pendingFields(slots, recorder, nextIntent);
        if (!pending.isEmpty()) {
            String pendingTool = pendingTool(slots, recorder, nextIntent);
            nextIntent = nextIntent.withKind(kindOfTool(pendingTool, nextIntent.kind()))
                    .withClarification(pending.get(0));
            publishState(exchange, slots, nextIntent, pendingTurnEnabled ? pendingTurn : null);
            return clarified(taskId, pending, slots, nextIntent, usage, thinking, resolved);
        }

        Optional<String> answer = AssistantTextResolver.lastAssistantText(
                reply == null ? List.of() : List.of(reply));
        publishState(exchange, slots, nextIntent.withClarificationCleared(), null);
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
    static final class ThinkingRecorder {

        private static final int MAX_STEPS = 5;

        private final Consumer<ThinkingEvent> sink;
        private final AnswerStream answer;
        private final long startedAt = System.nanoTime();
        private final List<ThinkingEvent> events = new ArrayList<>();
        private Msg result;
        private int modelCalls;
        private boolean delegatedSummaryEmitted;
        /** 当前模型轮已实时外发过正文增量（若随后出现工具调用需发 reset）。 */
        private boolean streamedTextInRound;

        ThinkingRecorder(Consumer<ThinkingEvent> sink) {
            this(sink, AnswerStream.NONE);
        }

        ThinkingRecorder(Consumer<ThinkingEvent> sink, AnswerStream answer) {
            this.sink = sink;
            this.answer = answer == null ? AnswerStream.NONE : answer;
        }

        Msg result() {
            return result;
        }

        /** 插话重入前清掉上一段被中断的临时结果，避免旧 AgentResultEvent 覆盖新结果。 */
        void clearResult() {
            this.result = null;
        }

        /** 已并入插话时在思考步骤中留一条面向用户的摘要。 */
        void addAppliedSupplement(int count) {
            if (count > 0) {
                emit("PLAN", "已并入补充说明");
            }
        }

        void accept(AgentEvent event) {
            // 6.1 / design D8：子 Agent、Plan Mode 与沙箱转发的事件带非空 source
            // （格式 parentSessionId/agentId/subagentSessionId），分级过滤：
            // 只向用户呈现一条中文动作摘要，屏蔽工具名、子 Agent 标识、shell 命令、沙箱路径与计划文件名；
            // 子 Agent 的 AgentResultEvent 不得覆盖主 Agent 的最终回复。
            boolean delegated = event.getSource() != null && !event.getSource().isBlank();
            if (event instanceof AgentResultEvent agentResult) {
                if (!delegated) {
                    result = agentResult.getResult();
                }
                return;
            }
            if (delegated) {
                if (!delegatedSummaryEmitted) {
                    delegatedSummaryEmitted = true;
                    emit("ACT", "正在核对需求信息");
                }
                return;
            }
            if (event instanceof AgentStartEvent || event instanceof ModelCallStartEvent) {
                if (streamedTextInRound) {
                    streamedTextInRound = false;
                    answer.reset();
                }
                if (modelCalls++ == 0) {
                    emit("UNDERSTAND", "理解你的需求");
                } else {
                    emit("PLAN", "正在梳理处理步骤");
                }
            } else if (event instanceof TextBlockDeltaEvent textDelta) {
                // 只外发主 Agent 的正文增量（子 Agent 已在上方按 delegated 过滤）
                String delta = textDelta.getDelta();
                if (delta != null && !delta.isEmpty()) {
                    streamedTextInRound = true;
                    answer.delta(delta);
                }
            } else if (event instanceof ThinkingBlockStartEvent) {
                emit("PLAN", "正在梳理处理步骤");
            } else if (event instanceof ToolCallStartEvent toolCall) {
                if (streamedTextInRound) {
                    // 同轮已输出的文字属于工具前过渡话术，丢弃以免与最终正文混杂
                    streamedTextInRound = false;
                    answer.reset();
                }
                emit("ACT", UserFacingText.actionName(toolCall.getToolCallName()));
            } else if (event instanceof ToolResultStartEvent) {
                emit("OBSERVE", "已获取结果，正在整理");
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

    /** 插话与普通输入共用同一守门：L2 拦截、体积上限与脱敏。 */
    private Gatekeeper interjectionGate() {
        return new DefaultGatekeeper(new DefaultDataClassifier(properties.guard().defaultClass()),
                new DefaultMasker(), properties.guard().maxPayloadBytes());
    }

    private static AgentReply cancelledReply(String taskId, String partialText,
                                             ThinkingRecorder thinking, Usage usage) {
        return new AgentReply(taskId, partialText == null ? "" : partialText, List.of(), Confidence.LOW,
                List.of(), usage == null ? Usage.unavailable() : usage, false, null,
                TurnStatus.CANCELLED, thinking == null ? List.of() : thinking.steps(), null);
    }

    /**
     * <b>[6] 装配本轮 agent</b>：{@code Toolkit} 只注册 {@code DIALOGUE_TOOLS} 里的 4 个工具（需求创建 /
     * 查询 / 审批 / 驳回），每个都包一层
     * {@link AuthorizingAgentTool}。模型能看到的工具面由这里决定——注册表里没有的工具，模型就算产出
     * 同名 tool_call 也路由不到。每轮调用都重建 agent，因此写授权清单按轮独立，不会被上一轮放大。
     */
    private interface EventStream {
        Flux<AgentEvent> streamEvents(List<Msg> messages, RuntimeContext runtimeContext);

        /** 协作式中断当前模型/工具步骤（用于用户停止与插话打断）。 */
        void interrupt();

        /** 带用户消息的中断（AgentScope 原生语义，作为后续用户输入）。 */
        void interrupt(Msg message);
    }

    private EventStream buildAgent(AgentScopeModelAdapter adapter, ToolRunRecorder recorder,
                                   AgentRequest request, ToolContext context, int maxIters,
                                   String sessionUserId, String profileSection) {
        Toolkit toolkit = new Toolkit();
        // 任务 3.3/3.6：技能工具按 user-skills 开关注册；注册表里没有的工具模型不可路由
        for (String name : effectiveToolNames(properties.userSkills())) {
            AgentTool<?, ?> tool = toolRegistry.find(name).orElse(null);
            if (tool == null) {
                continue;
            }
            toolkit.registerAgentTool(new AuthorizingAgentTool(tool));
        }
        String sysPrompt = DialoguePersona.systemPrompt(CapabilityCatalog.toolHint(toolRegistry),
                profileSection);
        if (properties.harness().isHarnessMode()) {
            HarnessAgent harness = harnessAgentFactory.create(
                    adapter, toolkit, sysPrompt, request.allowedTools(), maxIters,
                    sessionUserId, request.sessionId());
            return new EventStream() {
                @Override
                public Flux<AgentEvent> streamEvents(List<Msg> messages, RuntimeContext runtimeContext) {
                    return harness.streamEvents(messages, runtimeContext);
                }

                @Override
                public void interrupt() {
                    harness.interrupt();
                }

                @Override
                public void interrupt(Msg message) {
                    harness.interrupt(message);
                }
            };
        }
        ReActAgent legacy = ReActAgent.builder()
                .name(HarnessAgentFactory.AGENT_ID)
                .description(DialoguePersona.POSITIONING)
                .sysPrompt(sysPrompt)
                .model(adapter)
                .toolkit(toolkit)
                .maxIters(maxIters)
                .permissionContext(HarnessPermissionPolicy.forAllowedTools(
                        request.allowedTools(), false))
                .enableMetaTool(false)
                .enableTaskList(false)
                .build();
        return new EventStream() {
            @Override
            public Flux<AgentEvent> streamEvents(List<Msg> messages, RuntimeContext runtimeContext) {
                return legacy.streamEvents(messages, runtimeContext);
            }

            @Override
            public void interrupt() {
                legacy.interrupt();
            }

            @Override
            public void interrupt(Msg message) {
                legacy.interrupt(message);
            }
        };
    }

    /**
     * 构建本轮系统提示中的画像段。命令已先提交，因此这里读到的是纠正/删除后的最新快照；
     * 混合命令的回执作为本轮操作结果附加，但原始用户输入不做任何截断。
     */
    private String profileSection(String sessionUserId, ProfileMemoryService.TurnResult memoryResult) {
        if (profileMemory == null || profilePromptRenderer == null) {
            return "";
        }
        try {
            UserProfileMemory latest = profileMemory.loadForRead(sessionUserId);
            if (memoryResult != null && memoryResult.handled() && !memoryResult.pureCommand()) {
                return profilePromptRenderer.renderTurnNote(memoryResult, latest);
            }
            return profilePromptRenderer.render(latest);
        } catch (RuntimeException e) {
            // 画像读取/渲染是附加能力：任何异常都按无画像继续，不阻断问答
            log.warn("画像提示渲染失败，按无画像继续 userIdHash={} reason={}",
                    ProfileUserKeys.redisSuffix(sessionUserId), e.getClass().getSimpleName());
            return "";
        }
    }

    /** 会话历史折成 AgentScope 消息；末尾若还没有本轮输入则补上（续跑时用重放后的输入）。 */
    private List<Msg> toMessages(SessionData session, AgentRequest request, String effectiveInput) {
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
        if (messages.isEmpty() || !isSameInput(messages.get(messages.size() - 1), effectiveInput)) {
            messages.add(userMsg(effectiveInput, request.attachments()));
        } else if (!request.attachments().isEmpty()) {
            // 末条已是本轮输入：把附件块补挂到该条，避免重复追加用户消息
            messages.set(messages.size() - 1, userMsg(effectiveInput, request.attachments()));
        }
        return messages;
    }

    /**
     * 构建用户消息：文档附件文本并入正文；图片附件转为 {@code ImageBlock}（Data URI 解析为
     * Base64Source，URL 使用 URLSource）。无附件时与既有纯文本消息完全一致。
     */
    private static Msg userMsg(String input, List<ResolvedAttachment> attachments) {
        String baseText = input == null ? "" : input;
        if (attachments == null || attachments.isEmpty()) {
            return Msg.builderForRole(MsgRole.USER).textContent(baseText).build();
        }
        StringBuilder text = new StringBuilder(baseText);
        List<ContentBlock> blocks = new ArrayList<>();
        for (ResolvedAttachment attachment : attachments) {
            if (attachment.isDocument()) {
                text.append("\n\n【文档附件：").append(attachment.fileName()).append("】\n")
                        .append(attachment.content());
            }
        }
        String finalText = text.toString();
        if (finalText.isBlank()) {
            finalText = "请描述并分析附件内容。";
        }
        blocks.add(TextBlock.builder().text(finalText).build());
        for (ResolvedAttachment attachment : attachments) {
            if (attachment.isImage()) {
                ImageBlock image = imageBlock(attachment.content());
                if (image != null) {
                    blocks.add(image);
                }
            }
        }
        return Msg.builderForRole(MsgRole.USER).content(blocks).build();
    }

    private static ImageBlock imageBlock(String dataUriOrUrl) {
        if (dataUriOrUrl == null || dataUriOrUrl.isBlank()) {
            return null;
        }
        String value = dataUriOrUrl.trim();
        if (value.startsWith("data:")) {
            int comma = value.indexOf(',');
            if (comma <= 0) {
                return null;
            }
            String header = value.substring(5, comma);
            String data = value.substring(comma + 1);
            String mediaType = header.contains(";") ? header.substring(0, header.indexOf(';')) : header;
            return ImageBlock.builder()
                    .source(Base64Source.builder()
                            .mediaType(mediaType.isBlank() ? "image/png" : mediaType)
                            .data(data)
                            .build())
                    .build();
        }
        if (value.startsWith("http://") || value.startsWith("https://")) {
            return ImageBlock.builder().source(new URLSource(value)).build();
        }
        return null;
    }

    /** 近 N 轮用户消息（含本轮），供自由文本依据校验与实体解析。 */
    private List<String> recentUserMessages(SessionData session, String currentInput) {
        List<String> out = new ArrayList<>();
        if (session != null) {
            int keep = Math.max(2, properties.dialogue().historyRounds());
            List<SessionMessage> history = session.messages();
            List<SessionMessage> tail = history.size() > keep
                    ? history.subList(history.size() - keep, history.size())
                    : history;
            for (SessionMessage message : tail) {
                if ("user".equalsIgnoreCase(message.role())) {
                    out.add(message.content() == null ? "" : message.content());
                }
            }
        }
        if (currentInput != null && (out.isEmpty() || !out.get(out.size() - 1).trim().equals(currentInput.trim()))) {
            out.add(currentInput);
        }
        return out;
    }

    /**
     * 槽位吸收（v2）：工具入参只进 lastCall 快照；
     * 用户原话抽取值（user 来源）与实体解析结果（resolved 来源）才写入对应工具域；
     * 模型自由文本无依据不落槽，内部参数由 DialogueSlots 白名单拦截。
     */
    private static DialogueSlots absorbSlots(DialogueSlots slots, ToolRunRecorder recorder,
                                              AgentRequest request, ResolvedReference resolved,
                                              Map<String, String> userFacts,
                                              List<String> recentUserMessages,
                                              DialogueIntent intent) {
        DialogueSlots next = slots;
        for (ToolRunRecorder.Run run : recorder.runs()) {
            next = next.withLastCall(run.tool(), run.arguments());
            // 模型给的业务字段：有原话依据才以 user 落槽，否则不落（不标 inferred 的自由文本直接丢）
            for (Map.Entry<String, Object> arg : run.arguments().entrySet()) {
                if (arg.getValue() == null || "id".equals(arg.getKey()) || "version".equals(arg.getKey())) {
                    continue;
                }
                String value = String.valueOf(arg.getValue());
                if (!value.isBlank() && UserInputFacts.hasTextualBasis(value, request.input(), recentUserMessages)) {
                    next = next.withField(run.tool(), arg.getKey(), value, DialogueSlots.SOURCE_USER);
                }
            }
        }
        // 用户原话事实：按延续后的意图分域落槽（纯补充字段轮不依赖本轮出现「创建」字样）
        String intentTool = intentToolOf(intent);
        for (Map.Entry<String, String> fact : userFacts.entrySet()) {
            String tool = factToolOwner(fact.getKey(), intentTool);
            if (tool != null) {
                next = next.withField(tool, fact.getKey(), fact.getValue(), DialogueSlots.SOURCE_USER);
            }
        }
        // 解析结果：审批/驳回域登记目标实体
        if (resolved != null) {
            for (String tool : List.of("rdmp_requirement_approve", "rdmp_requirement_reject")) {
                next = next.withField(tool, "reqCode", resolved.reqCode(), DialogueSlots.SOURCE_RESOLVED);
            }
        }
        return next;
    }

    /** 意图 → 工具域映射：事实字段归属。create 专属字段不依赖本轮意图，避免纯补充标题落到查询域。 */
    private static String factToolOwner(String field, String intentTool) {
        if (intentTool != null && ("remark".equals(field) || "id".equals(field) || "reqCode".equals(field))) {
            return intentTool;
        }
        if (List.of("title", "description", "type", "priority", "owner", "reviewer", "expectDate").contains(field)) {
            return "rdmp_requirement_create";
        }
        if ("keyword".equals(field)) {
            return "rdmp_requirement_query";
        }
        return intentTool == null ? "rdmp_requirement_query" : intentTool;
    }

    /** 解析本轮目标：输入与历史中的编码/数字标识 → ResolvedReference；查不到返回 null。 */
    private static ResolvedReference resolveTarget(String input, List<String> recentUserMessages,
                                                   ToolRunRecorder recorder, RdmpClient client) {
        RequirementReferenceResolver.Result result = resolveResult(input, recentUserMessages, recorder, client);
        if (result instanceof RequirementReferenceResolver.Resolved resolved) {
            return resolved.reference();
        }
        return null;
    }

    /** 实体解析完整结果：供 NotFound/Ambiguous/Conflict 分支生成核对文案。 */
    private static RequirementReferenceResolver.Result resolveResult(String input, List<String> recentUserMessages,
                                                                     ToolRunRecorder recorder, RdmpClient client) {
        if (client == null) {
            return new RequirementReferenceResolver.NoTarget();
        }
        List<String> toolTexts = recorder.resultData().stream()
                .map(data -> String.valueOf(data.getOrDefault("reqCode", "")))
                .filter(s -> !s.isBlank())
                .toList();
        return new RequirementReferenceResolver(client).resolve(input, recentUserMessages, toolTexts);
    }

    /**
     * 解析不唯一/不存在/冲突时的用户可读核对回复：只列候选与可操作指引，不执行任何写操作。
     * 候选最多 5 条（解析器已截断）。
     */
    private AgentReply resolutionClarification(String taskId, RequirementReferenceResolver.Result result,
                                               Usage usage, ThinkingRecorder thinking) {
        String text;
        String prompt;
        List<String> labels = List.of("需求编号");
        switch (result) {
            case RequirementReferenceResolver.NotFound nf -> {
                text = "结论：需求平台没有查到编号 " + nf.reqCode() + "，我不会凭编号猜测或自造需求。\n"
                        + "下一步：请核对编号是否输入有误（格式 REQ-YYYYMMDD-NNNN），或直接回复需求标题关键词，我帮你查询候选。\n"
                        + "本次未执行任何写入。";
                prompt = "请核对需求编号，或回复标题关键词查询候选。";
            }
            case RequirementReferenceResolver.Ambiguous amb -> {
                StringBuilder sb = new StringBuilder();
                sb.append("结论：编号匹配到 ").append(amb.candidates().size()).append(" 条候选，请确认要操作哪一条：\n");
                int i = 1;
                for (var v : amb.candidates()) {
                    sb.append(i++).append(". ").append(v.reqCode())
                            .append("｜").append(v.title() == null ? "(无标题)" : v.title())
                            .append("｜状态：").append(UserFacingText.statusLabel(v.status())).append('\n');
                }
                sb.append("下一步：直接回复候选前的序号，或回复完整需求编号。本次未执行任何写入。");
                text = sb.toString();
                prompt = "请回复候选序号或完整需求编号。";
            }
            case RequirementReferenceResolver.Conflict conflict -> {
                text = "结论：你同时给出了需求编码 " + conflict.reqCode() + " 和数字标识 " + conflict.id()
                        + "，两者在需求平台指向不同需求，为避免误操作我先停下核对。\n"
                        + "下一步：请确认以编码 " + conflict.reqCode() + " 还是数字标识 " + conflict.id() + " 为准。\n"
                        + "本次未执行任何写入。";
                prompt = "编码与数字标识冲突，请确认以哪个为准。";
            }
            default -> {
                return null;
            }
        }
        Clarification clarification = new Clarification(labels, prompt);
        return new AgentReply(taskId, text, List.of(), Confidence.LOW, List.of(), usage, false, null,
                TurnStatus.NEEDS_CLARIFICATION, thinking.finish("核对需求编号"), clarification);
    }

    /** 纠正/写前核对：用 U07 详情刷新目标的 status/version；上游不可用时返回 null 沿用旧值。 */
    private static ResolvedReference refreshTargetStatus(ResolvedReference target, RdmpClient client) {
        if (target == null || target.id() == null || client == null) {
            return null;
        }
        try {
            RdmpDtos.RequirementDetail detail = client.detail(target.id());
            if (detail != null && detail.requirement() != null) {
                RdmpDtos.RequirementView v = detail.requirement();
                return new ResolvedReference(v.id(), v.reqCode(), v.status(), v.version(), "resolved");
            }
        } catch (RuntimeException ignored) {
            // 只读核对失败时沿用解析值，不阻断答复
        }
        return null;
    }

    /**
     * 审批/驳回编排（resolve → precheck → execute → report）。
     * 目标已解析且状态满足（REVIEWING）时由运行时代替模型补一次写调用；
     * 预检不满足或未授权时返回可读答复。返回 null 表示本轮无审批/驳回意图，走默认链路。
     */
    private AgentReply reviewFlowReply(String taskId, DialogueIntent intent, AgentRequest request,
                                        ToolContext context, ToolRunRecorder recorder, DialogueSlots slots,
                                        Usage usage, ThinkingRecorder thinking, SessionData session,
                                        String effectiveInput, boolean correction) {
        String writeTool = DialogueIntent.REJECT.equals(intent.kind())
                ? "rdmp_requirement_reject" : "rdmp_requirement_approve";
        // 目标实体：解析结果优先，其次历史工具结果
        ResolvedReference target = resolveTarget(effectiveInput,
                recentUserMessages(session, effectiveInput), recorder, rdmpClient());
        if (target == null && intent.targetId() != null) {
            target = new ResolvedReference(intent.targetId(), intent.reqCode(), intent.status(), intent.version(), "resolved");
        }
        // 无目标：交给缺参链路去追问（带追问抑制）
        if (target == null) {
            return null;
        }
        // 未授权：明确说明需要授权，不执行
        if (!request.allowedTools().contains(writeTool)) {
            return degradeWithUserText(taskId, "ToolNotAllowed / 授权", usage, thinking);
        }
        // 意见校验：驳回必须带意见
        String remark = intent.field("remark");
        if (DialogueIntent.REJECT.equals(intent.kind()) && (remark == null || remark.isBlank())) {
            List<String> pending = List.of("remark");
            DialogueIntent nextIntent = intent.withClarification("remark");
            publishState(exchangeOf(request), slots, nextIntent, null);
            return clarifiedWithRemark(taskId, pending, slots, nextIntent, usage, thinking, target);
        }
        // 纠正话术优先：「上一步已经提交过了」先只读核对后据实答复（多数是已流转），再谈状态预检
        if (correction) {
            ResolvedReference fresh = refreshTargetStatus(target, rdmpClient());
            if (fresh != null) {
                target = fresh;
            }
            publishState(exchangeOf(request), slots, intent.withTarget(target), null);
            return correctionReply(taskId, target, usage, thinking);
        }
        // 状态预检：非 REVIEWING 不执行，说明现状与可行动作
        if (target.status() != null && !"REVIEWING".equals(target.status())) {
            publishState(exchangeOf(request), slots, intent, null);
            return precheckFailedReply(taskId, target, usage, thinking);
        }
        // 幂等：本轮已执行过同一写操作则直接汇报
        Optional<ToolRunRecorder.Run> written = recorder.lastWrite();
        if (written.isPresent() && written.get().ok()
                && String.valueOf(target.id()).equals(String.valueOf(written.get().arguments().get("id")))) {
            publishState(exchangeOf(request), slots, intent, null);
            return executed(taskId, written.get(), usage, slots, thinking);
        }
        // 执行流转（D4 编排组件：状态/版本预检 + 一次写入）
        RequirementReviewFlow flow = new RequirementReviewFlow(rdmpClient(), toolRegistry);
        RequirementReviewFlow.Outcome outcome = flow.execute(
                !DialogueIntent.REJECT.equals(intent.kind()), target, remark, context);
        if (outcome.executed()) {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("id", target.id());
            if (remark != null && !remark.isBlank()) {
                args.put("remark", remark);
            }
            if (target.version() != null) {
                args.put("version", target.version());
            }
            ToolRunRecorder.Run run = new ToolRunRecorder.Run(writeTool, args, true, outcome.summary());
            recorder.recordOk(writeTool, args, outcome.summary());
            if (!outcome.data().isEmpty()) {
                recorder.recordData(outcome.data());
            }
            publishState(exchangeOf(request), slots, intent.withTarget(outcome.target()), null);
            return executed(taskId, run, usage, slots, thinking);
        }
        // 版本过期：重新取版本/状态并请用户确认后再试，本轮不自动重试写入
        if (outcome.status() == RequirementReviewFlow.Status.VERSION_CONFLICT) {
            ResolvedReference fresh = outcome.target();
            DialogueIntent refreshed = intent.withTarget(fresh);
            publishState(exchangeOf(request), slots, refreshed, null);
            return versionConflictReply(taskId, fresh, usage, thinking);
        }
        if (outcome.status() == RequirementReviewFlow.Status.NOT_REVIEWING) {
            publishState(exchangeOf(request), slots, intent.withTarget(outcome.target()), null);
            return precheckFailedReply(taskId, outcome.target(), usage, thinking);
        }
        log.warn("审批编排执行失败 taskId={} tool={} id={} reason={}", taskId, writeTool, target.id(), outcome.error());
        publishState(exchangeOf(request), slots, intent, null);
        return degradeWithUserText(taskId, outcome.error(), usage, thinking);
    }

    /** 版本过期：说明已刷新到的最新状态/版本，请用户确认后重试。 */
    private static AgentReply versionConflictReply(String taskId, ResolvedReference target, Usage usage,
                                                   ThinkingRecorder thinking) {
        String code = target == null || target.reqCode() == null ? "该需求" : target.reqCode();
        String status = target == null ? "未知" : UserFacingText.statusLabel(target.status());
        String version = target == null || target.version() == null ? "未知" : String.valueOf(target.version());
        String text = "结论：" + code + " 刚刚被别人更新过，我已重新读取最新版本（状态：" + status
                + "，版本号：" + version + "），为避免覆盖他人修改，本轮没有执行流转。\n"
                + "下一步：请确认是否按最新版本继续；回复「确认继续」我再执行一次，或先核对需求内容。\n"
                + "本次未执行任何写入。";
        Clarification clarification = new Clarification(List.of("版本确认"), "请确认是否按最新版本继续。");
        return new AgentReply(taskId, text, List.of(), Confidence.MEDIUM, List.of(), usage, false, null,
                TurnStatus.NEEDS_CLARIFICATION, thinking.finish("版本已更新，等待确认"), clarification);
    }

    /** 预检查询不作为最终答复：ReAct 循环里只跑了查询且没有写动作时视为预检，不按查询口径收口。 */
    private static boolean isPrecheckQuery(ToolRunRecorder recorder, ToolRunRecorder.Run lastRun) {
        return "rdmp_requirement_query".equals(lastRun.tool())
                && recorder.runs().size() == 1
                && recorder.lastWrite().isEmpty();
    }

    private static AgentReply precheckFailedReply(String taskId, ResolvedReference target, Usage usage,
                                                  ThinkingRecorder thinking) {
        String text = "结论：该需求当前状态是「" + UserFacingText.statusLabel(target.status())
                + "」，不在评审中，不能执行审批或驳回。\n"
                + "依据：已按需求编码 " + target.reqCode() + " 在需求平台核对过当前状态。\n"
                + "下一步：如需变更，请先让需求回到评审中，或告诉我你想执行的其他操作。\n"
                + "本次未执行任何写入。\n"
                + "置信度：高（状态以需求平台实时数据为准）。";
        return new AgentReply(taskId, text, List.of(), Confidence.HIGH, List.of(), usage, false, null,
                TurnStatus.COMPLETED, thinking.finish("已核对当前状态"), null);
    }

    /** 纠正话术命中：先只读核对，据实说明现状，不重复上一轮追问。 */
    private static AgentReply correctionReply(String taskId, ResolvedReference target, Usage usage,
                                              ThinkingRecorder thinking) {
        String text = "结论：已按需求平台当前数据核对，" + target.reqCode()
                + " 的状态是「" + UserFacingText.statusLabel(target.status()) + "」"
                + ("SCHEDULED".equals(target.status())
                ? "，说明上一步的审批已经生效，不需要重复提交。"
                : ("REJECTED".equals(target.status())
                ? "，这条需求已被驳回，如需再次提交评审请先修改需求说明。"
                : "，本次没有再执行任何写入。"))
                + "\n依据：以需求平台实时状态为准。\n"
                + "下一步：如需其他操作，直接告诉我。\n"
                + "置信度：高（状态以需求平台实时数据为准）。";
        return new AgentReply(taskId, text, List.of(), Confidence.HIGH, List.of(), usage, false, null,
                TurnStatus.COMPLETED, thinking.finish("已核对当前状态"), null);
    }

    /** 驳回缺意见：追问一次，附目标实体，不执行任何写入。 */
    private static AgentReply clarifiedWithRemark(String taskId, List<String> pending, DialogueSlots slots,
                                                  DialogueIntent intent, Usage usage, ThinkingRecorder thinking,
                                                  ResolvedReference target) {
        String text = "结论：要驳回 " + target.reqCode() + "，需要你写明驳回原因。\n"
                + "依据：驳回必须附评审意见，这是需求平台的要求。\n"
                + "下一步：请回复「驳回意见：<原因>」，例如「驳回意见：需求描述不完整，缺少验收标准」。\n"
                + "本次未执行任何写入。\n"
                + "置信度：高（目标需求已确认，仅缺驳回意见）。";
        Clarification clarification = new Clarification(List.of("驳回意见"),
                "请补充驳回意见，我再继续。");
        return new AgentReply(taskId, text, List.of(), Confidence.HIGH, List.of(), usage, false, null,
                TurnStatus.NEEDS_CLARIFICATION, thinking.finish("需要确认驳回意见"), clarification);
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

    private static List<String> pendingFields(DialogueSlots slots, ToolRunRecorder recorder,
                                              DialogueIntent intent) {
        Set<String> pending = new LinkedHashSet<>();
        String tool = pendingTool(slots, recorder, intent);
        if (tool != null) {
            boolean targetResolved = intent != null && (intent.targetId() != null || intent.reqCode() != null);
            for (String name : ToolFieldPolicy.missingUserFields(tool, slots)) {
                // 意图里已记录的用户事实与已解析目标同样视为已满足，避免纯字段补充轮重复追问
                if (intent != null && intent.field(name) != null && !intent.field(name).isBlank()) {
                    continue;
                }
                if ("id".equals(name) && targetResolved) {
                    continue;
                }
                pending.add(name);
            }
        }
        return List.copyOf(pending);
    }

    private static String pendingTool(DialogueSlots slots, ToolRunRecorder recorder, DialogueIntent intent) {
        String tool = intentToolOf(intent);
        if (tool == null) {
            tool = slots.activeTool();
        }
        if (tool == null) {
            tool = recorder.last().map(ToolRunRecorder.Run::tool).orElse(null);
        }
        return tool;
    }

    private static String kindOfTool(String tool, String fallback) {
        if (fallback != null && !DialogueIntent.ANSWER.equals(fallback)) {
            return fallback;
        }
        if (tool == null) {
            return fallback;
        }
        return switch (tool) {
            case "rdmp_requirement_create" -> DialogueIntent.CREATE;
            case "rdmp_requirement_query" -> DialogueIntent.QUERY;
            case "rdmp_requirement_approve" -> DialogueIntent.APPROVE;
            case "rdmp_requirement_reject" -> DialogueIntent.REJECT;
            default -> fallback;
        };
    }

    private static String intentToolOf(DialogueIntent intent) {
        if (intent == null || intent.kind() == null) {
            return null;
        }
        return switch (intent.kind()) {
            case DialogueIntent.APPROVE -> "rdmp_requirement_approve";
            case DialogueIntent.REJECT -> "rdmp_requirement_reject";
            case DialogueIntent.CREATE -> "rdmp_requirement_create";
            case DialogueIntent.QUERY -> "rdmp_requirement_query";
            default -> null;
        };
    }

    private static AgentReply executed(String taskId, ToolRunRecorder.Run run,
                                       Usage usage, DialogueSlots slots, ThinkingRecorder thinking) {
        return executed(taskId, run, usage, slots, thinking, null);
    }

    private static AgentReply executed(String taskId, ToolRunRecorder.Run run,
                                       Usage usage, DialogueSlots slots, ThinkingRecorder thinking,
                                       RequirementDecompositionService.DecompositionOutcome outcome) {
        String action = UserFacingText.actionName(run.tool());
        StringBuilder text = new StringBuilder();
        text.append("结论：").append(run.summary()).append('\n');
        text.append("依据：本次通过「").append(action).append("」完成操作，结果以需求平台当前数据为准。\n");
        text.append("下一步：").append(nextStepOf(run.tool())).append('\n');
        String facts = factsOf(slots, run.tool());
        if (!facts.isBlank()) {
            text.append("已记下的信息：").append(facts).append("。\n");
        }
        text.append("置信度：中（操作已执行成功，结果以上游平台数据为准）。");
        if (outcome != null) {
            appendDecomposition(text, outcome);
        }
        RiskLevel risk = isReadOnly(run.tool()) ? RiskLevel.LOW : RiskLevel.MEDIUM;
        Usage mergedUsage = mergeUsage(usage, outcome);
        String finalStep = outcome != null && outcome.succeeded() ? "拆解查询结果" : "整理结果";
        return new AgentReply(taskId, text.toString(),
                List.of(new Evidence(action, 0L, Instant.now().toString(), run.summary(), false)),
                Confidence.MEDIUM,
                List.of(new Action("已执行「" + action + "」", risk, false)),
                mergedUsage, false, null, TurnStatus.COMPLETED,
                thinking.finish(finalStep), null);
    }

    /** 仅在纯查询成功轮触发解构；所有不满足条件的情况返回 null，保持原有查询口径。 */
    private RequirementDecompositionService.DecompositionOutcome decomposeIfApplicable(
            ToolRunRecorder.Run lastRun, ToolRunRecorder recorder, DialogueIntent intent, Duration remainingBudget) {
        if (!properties.decomposition().isEnabled()
                || !"rdmp_requirement_query".equals(lastRun.tool())
                || recorder.anyWriteAttempted()
                || !DialogueIntent.QUERY.equals(intent.kind())
                || recorder.lastResultTruncated()) {
            return null;
        }
        List<?> records = queryRecordsOf(recorder);
        if (records == null || records.isEmpty()) {
            records = fetchQueryRecords(lastRun);
        }
        if (records == null || records.isEmpty()) {
            return null;
        }
        Duration configured = Duration.ofSeconds(properties.decomposition().timeoutSeconds());
        Duration budget = remainingBudget == null || remainingBudget.compareTo(configured) <= 0
                ? remainingBudget : configured;
        return decompositionService.decompose(records, recorder.lastResultTruncated(), budget);
    }

    /** 查询工具结果只含分布统计时，按本轮相同条件只读回查当前页需求明细，不改动工具契约。 */
    private List<?> fetchQueryRecords(ToolRunRecorder.Run lastRun) {
        RdmpClient rdmp = rdmpClient();
        if (rdmp == null) {
            return null;
        }
        Map<String, Object> args = lastRun.arguments();
        String status = str(args.get("status"));
        String priority = str(args.get("priority"));
        String type = str(args.get("type"));
        String keyword = str(args.get("keyword"));
        String reqCode = str(args.get("reqCode"));
        int page = num(args.get("page"), 1);
        int size = num(args.get("size"), 20);
        try {
            List<?> records = reqCode == null || reqCode.isBlank()
                    ? rdmp.page(status, priority, type, keyword, page, size).records()
                    : rdmp.page(status, priority, type, keyword, reqCode, page, size).records();
            return records;
        } catch (RdmpUnavailableException e) {
            log.warn("解构前回查需求明细失败 taskId={}", TraceContext.taskIdOr("-"), e);
            return null;
        }
    }

    private static String str(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static int num(Object value, int fallback) {
        if (value instanceof Number number) {
            return Math.max(1, number.intValue());
        }
        if (value instanceof String s && !s.isBlank()) {
            try {
                return Math.max(1, Integer.parseInt(s.trim()));
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    /** 从查询工具的业务数据中取当前页需求列表（只认带 total/data 的结果集）。 */
    private static List<?> queryRecordsOf(ToolRunRecorder recorder) {
        List<?> records = null;
        for (Map<String, Object> data : recorder.resultData()) {
            if (data.containsKey("total") && data.get("data") instanceof List<?> list) {
                records = list;
            }
        }
        return records;
    }

    private static void appendDecomposition(StringBuilder text,
                                            RequirementDecompositionService.DecompositionOutcome outcome) {
        if (!outcome.succeeded()) {
            appendSkipNote(text);
            return;
        }
        StringBuilder block = new StringBuilder("\n")
                .append(toMarkdown(outcome))
                .append("\n解读：").append(interpretation(outcome));
        if (outcome.decomposedCount() < outcome.totalCount()) {
            block.append("\n本次只解构前 ").append(outcome.decomposedCount()).append(" 条，其余可指定条件再查。");
        }
        for (String term : DialoguePersona.forbiddenTerms()) {
            if (block.toString().contains(term)) {
                appendSkipNote(text);
                return;
            }
        }
        text.append(block);
    }

    private static void appendSkipNote(StringBuilder text) {
        text.append("\n结构化拆解这次没能生成，可以继续按上面的查询结果处理，"
                + "或缩小范围后重试（追踪号：").append(TraceContext.traceIdOr("-")).append("）。");
    }

    /** 把解构结果渲染为 Markdown（标题 + 表格 + 跨需求视角），供前端渲染。 */
    private static String toMarkdown(RequirementDecompositionService.DecompositionOutcome outcome) {
        RequirementDecompositionService.RequirementDecomposition d = outcome.decomposition();
        StringBuilder md = new StringBuilder();
        md.append("## 结构化拆解（由大模型生成，仅供参考）\n\n");
        String summary = d.summary() == null ? "" : d.summary().strip();
        if (!summary.isEmpty()) {
            md.append("> ").append(summary).append("\n\n");
        }
        List<RequirementDecompositionService.RequirementDecomposition.Item> items =
                d.items() == null ? List.of() : d.items();
        if (!items.isEmpty()) {
            md.append("| 需求编号 | 标题 | 目标 | 子任务 | 验收标准 | 风险 | 影响范围 |\n")
                    .append("| --- | --- | --- | --- | --- | --- | --- |\n");
            for (RequirementDecompositionService.RequirementDecomposition.Item item : items) {
                md.append("| ").append(cell(item.reqCode()))
                        .append(" | ").append(cell(item.title()))
                        .append(" | ").append(cell(item.objective()))
                        .append(" | ").append(cells(item.subtasks()))
                        .append(" | ").append(cells(item.acceptanceCriteria()))
                        .append(" | ").append(cells(item.risks()))
                        .append(" | ").append(cells(item.impactScope()))
                        .append(" |\n");
            }
            md.append('\n');
        }
        RequirementDecompositionService.RequirementDecomposition.CrossCutting cross = d.crossCutting();
        if (cross != null) {
            appendMarkdownList(md, "主题", cross.themes());
            appendMarkdownList(md, "依赖关系", cross.dependencies());
            appendMarkdownList(md, "建议下一步", cross.suggestedNextSteps());
        }
        return md.toString();
    }

    private static void appendMarkdownList(StringBuilder md, String label, List<String> values) {
        if (values == null || values.isEmpty()) {
            return;
        }
        md.append("**").append(label).append("**：");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                md.append("；");
            }
            md.append(values.get(i));
        }
        md.append("\n\n");
    }

    /** 单列单元格：换行与竖线做转义，保留原文可读性。 */
    private static String cell(String value) {
        return value == null || value.isBlank() ? "—" : value.replace("|", "\\|").replace('\n', ' ');
    }

    /** 多值单元格：以「；」连接，逐条做转义。 */
    private static String cells(List<String> values) {
        if (values == null || values.isEmpty()) {
            return "—";
        }
        String joined = String.join("；", values);
        return cell(joined);
    }

    private static String interpretation(RequirementDecompositionService.DecompositionOutcome outcome) {
        RequirementDecompositionService.RequirementDecomposition decomposition = outcome.decomposition();
        StringBuilder sb = new StringBuilder();
        String summary = decomposition.summary() == null ? "" : decomposition.summary().strip();
        sb.append("本页共拆解 ").append(outcome.decomposedCount()).append(" 条需求。");
        if (!summary.isEmpty()) {
            sb.append(summary.endsWith("。") || summary.endsWith("！") ? summary : summary + "。");
        }
        RequirementDecompositionService.RequirementDecomposition.CrossCutting cross = decomposition.crossCutting();
        if (cross != null && !cross.suggestedNextSteps().isEmpty()) {
            sb.append("建议下一步：").append(String.join("；", cross.suggestedNextSteps())).append("。");
        }
        return sb.toString();
    }

    private static Usage mergeUsage(Usage base, RequirementDecompositionService.DecompositionOutcome outcome) {
        if (outcome == null || outcome.usage() == null
                || (outcome.usage().promptTokens() == 0 && outcome.usage().completionTokens() == 0)) {
            return base;
        }
        return new Usage(base.promptTokens() + outcome.usage().promptTokens(),
                base.completionTokens() + outcome.usage().completionTokens(),
                base.latencyMs() + outcome.usage().latencyMs(),
                outcome.usage().model() == null || "n/a".equals(outcome.usage().model())
                        ? base.model() : outcome.usage().model());
    }

    private static boolean isReadOnly(String tool) {
        return "rdmp_requirement_query".equals(tool);
    }

    private static AgentReply clarified(String taskId, List<String> pending, DialogueSlots slots,
                                        DialogueIntent intent, Usage usage, ThinkingRecorder thinking,
                                        ResolvedReference resolved) {
        String pendingText = UserFacingText.pending(pending);
        int askedBefore = intent == null ? 0 : intent.clarificationCount();
        String missing = pending.isEmpty() ? null : pending.get(0);
        StringBuilder text = new StringBuilder();
        // 重复追问抑制：同一字段第二次追问必须换策略（候选/示例/只读定位），不得重复同一句
        if (askedBefore >= 2 && missing != null) {
            text.append("结论：这次想确认「").append(UserFacingText.fieldLabel(missing))
                    .append("」。我换个方式帮你整理，不再重复追问同一句。\n");
            String facts = factsOf(slots, intentToolOf(intent));
            if (!facts.isBlank()) {
                text.append("已记下的信息：").append(facts).append("。\n");
            }
            if ("id".equals(missing) || "reqCode".equals(missing) || "需求编号".equals(missing)) {
                text.append("可直接复制的格式示例：REQ-20261226-0006（或直接回复「帮我查这条需求的状态」自动定位）。\n");
            } else if ("title".equals(missing)) {
                text.append("可直接复制的格式示例：需求标题：引进OCR签证识别，实现线上预售功能。\n");
            } else if ("remark".equals(missing)) {
                text.append("可直接复制的格式示例：驳回意见：需求描述不完整，缺少验收标准。\n");
            } else {
                text.append("可直接复制的格式示例：").append(UserFacingText.fieldLabel(missing))
                        .append("：填写具体内容。\n");
            }
            text.append("本次未执行任何写入。\n");
            text.append("置信度：低（还缺少必要信息，暂时无法判断与执行）。");
            List<String> labels = pending.stream().map(UserFacingText::fieldLabel).toList();
            Clarification clarification = new Clarification(labels,
                    "请补充" + pendingText + "，也可以直接回复示例内容。");
            return new AgentReply(taskId, text.toString(), List.of(), Confidence.LOW, List.of(), usage, false, null,
                    TurnStatus.NEEDS_CLARIFICATION,
                    thinking.finish("换个方式确认" + pendingText), clarification);
        }
        text.append("结论：还需要你确认：").append(pendingText).append("。补充后我就能继续。\n");
        String facts = factsOf(slots, intentToolOf(intent));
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

    /** 降级轮统一出口：记录 pendingTurn（开关开启时），意图保留待续跑。 */
    private static AgentReply degradeTurn(String taskId, String reason, Usage usage, String input,
                                          DialogueIntent intent, ToolRunRecorder recorder,
                                          ThinkingRecorder thinking, DialogueExchange exchange,
                                          boolean pendingTurnEnabled) {
        log.warn("对话降级 taskId={} reason={}", taskId, reason);
        if (pendingTurnEnabled && exchange != null) {
            exchange.updatePendingTurn(PendingTurn.of(input, intent, recorder.anyWriteAttempted()));
        }
        if (exchange != null) {
            exchange.updateIntent(intent);
        }
        return new AgentReply(taskId, UserFacingText.reason(reason, TraceContext.traceIdOr("-")),
                List.of(), Confidence.LOW, List.of(), usage, true, UserFacingText.category(reason),
                TurnStatus.DEGRADED, thinking.finish("未能完成，已给出可操作提示"), null);
    }

    /** 截断降级：把中断轮已消耗的 token 并入用量。 */
    private static Usage spentUsage(AgentScopeModelAdapter adapter, ModelOutputIncompleteException e) {
        Usage usage = usageOf(adapter);
        return new Usage(usage.promptTokens() + e.getInputTokens(),
                usage.completionTokens() + e.getOutputTokens(), usage.latencyMs(), usage.model());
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

    /** 状态回写入口：槽位/意图/待续跑轮次经 exchange 由控制器统一持久化。 */
    private static void publishState(DialogueExchange exchange, DialogueSlots slots,
                                     DialogueIntent intent, PendingTurn pendingTurn) {
        if (exchange != null) {
            exchange.updateSlots(slots);
            exchange.updateIntent(intent);
            exchange.updatePendingTurn(pendingTurn);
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

    /** 已收集信息的用户可读摘要：只输出该工具域的业务字段（内部参数已在槽位层拦截），最多 4 项。 */
    private static String factsOf(DialogueSlots slots, String tool) {
        if (slots == null || tool == null) {
            return "";
        }
        List<String> parts = slots.factTexts(tool).stream()
                .map(raw -> {
                    int eq = raw.indexOf('=');
                    String field = eq > 0 ? raw.substring(0, eq) : raw;
                    String rest = eq > 0 ? raw.substring(eq + 1) : "";
                    boolean inferred = rest.endsWith("（我理解的，如需修改请直接说）");
                    String value = inferred ? rest.substring(0, rest.length() - "（我理解的，如需修改请直接说）".length()) : rest;
                    String label = UserFacingText.fieldLabel(field);
                    return inferred ? label + "=我理解为「" + value + "」" : label + "=" + value;
                })
                .toList();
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
