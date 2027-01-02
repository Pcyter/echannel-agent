package com.nxch.agent.graph.workflow;

import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.KeyStrategy;
import com.alibaba.cloud.ai.graph.KeyStrategyFactory;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.action.AsyncEdgeAction;
import com.alibaba.cloud.ai.graph.action.AsyncNodeAction;
import com.alibaba.cloud.ai.graph.checkpoint.BaseCheckpointSaver;
import com.alibaba.cloud.ai.graph.checkpoint.config.SaverConfig;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.alibaba.cloud.ai.graph.state.strategy.ReplaceStrategy;
import com.nxch.agent.core.a2a.A2aProtocol.RequirementAnalysis;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static com.nxch.agent.graph.workflow.RequirementWorkflowState.ANALYSIS;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.APPROVAL_OPINION;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.DECIDED_OPINION;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.DECISION;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.DESCRIPTION;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.FAILURE;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.MISSING_FIELDS;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.PRIORITY;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.REQUIREMENT_ID;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.STATUS;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.STATUS_AWAITING_APPROVAL;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.STATUS_FAILED;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.STATUS_NEEDS_INPUT;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.STATUS_PERSISTED;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.STATUS_REJECTED;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.TITLE;
import static com.nxch.agent.graph.workflow.RequirementWorkflowState.TRACE_ID;
import lombok.extern.slf4j.Slf4j;

/**
 * 需求审批工作流的状态图：需求提交 → 需求分析 → 审批意见生成 → 落库。
 *
 * <p>落库前在 {@code persist} 节点上设置人工中断点：流程生成审批意见后暂停并保存 checkpoint，
 * 审批人批准、修改或驳回后从中断点继续，已完成的提交与分析阶段不重跑。</p>
 */
@Slf4j
public class RequirementApprovalGraph {

    public static final String NODE_SUBMIT = "submit";
    public static final String NODE_ANALYZE = "analyze";
    public static final String NODE_REVIEW_PRECHECK = "review_precheck";
    public static final String NODE_APPROVAL_OPINION = "approval_opinion";
    public static final String NODE_PERSIST = "persist";
    public static final String NODE_REVIEW_PERSIST = "review_persist";

    private static final String ROUTE_CONTINUE = "continue";
    private static final String ROUTE_NEEDS_INPUT = "needs_input";
    private static final String ROUTE_FAILED = "failed";
    private static final String ROUTE_NEW = "new";
    private static final String ROUTE_EXISTING = "existing";

    private final CompiledGraph compiled;
    private final NodeToolPermissions permissions;
    private final RequirementAnalysisDelegator delegator;

    public RequirementApprovalGraph(RequirementWorkflowTools tools, BaseCheckpointSaver saver)
            throws GraphStateException {
        this(tools, saver, NodeToolPermissions.defaults(), RequirementAnalysisDelegator.disabled());
    }

    public RequirementApprovalGraph(RequirementWorkflowTools tools, BaseCheckpointSaver saver,
                                    NodeToolPermissions permissions)
            throws GraphStateException {
        this(tools, saver, permissions, RequirementAnalysisDelegator.disabled());
    }

    public RequirementApprovalGraph(RequirementWorkflowTools tools, BaseCheckpointSaver saver,
                                    NodeToolPermissions permissions,
                                    RequirementAnalysisDelegator delegator)
            throws GraphStateException {
        this.permissions = permissions == null ? NodeToolPermissions.defaults() : permissions;
        this.delegator = delegator == null ? RequirementAnalysisDelegator.disabled() : delegator;
        KeyStrategyFactory keyStrategyFactory = () -> {
            Map<String, KeyStrategy> strategies = new HashMap<>();
            for (String key : List.of(
                    RequirementWorkflowState.WORKFLOW_ID, TITLE, DESCRIPTION, PRIORITY, ANALYSIS,
                    RequirementWorkflowState.ANALYSIS_SUMMARY, RequirementWorkflowState.DELEGATED_TASK_ID,
                    RequirementWorkflowState.USER_ID, RequirementWorkflowState.REVIEWER,
                    APPROVAL_OPINION, DECISION, DECIDED_OPINION, REQUIREMENT_ID, TRACE_ID,
                    STATUS, FAILURE, RequirementWorkflowState.TARGET_REQUIREMENT_ID,
                    RequirementWorkflowState.TARGET_REQ_CODE, RequirementWorkflowState.REVIEW_MODE,
                    RequirementWorkflowState.TARGET_STATUS, RequirementWorkflowState.TARGET_VERSION,
                    RequirementWorkflowState.EXPECTED_VERSION)) {
                strategies.put(key, new ReplaceStrategy());
            }
            strategies.put(MISSING_FIELDS, new ReplaceStrategy());
            return strategies;
        };

        StateGraph graph = new StateGraph(keyStrategyFactory)
                .addNode(NODE_SUBMIT, AsyncNodeAction.node_async(state -> submit(state)))
                .addNode(NODE_ANALYZE,
                        AsyncNodeAction.node_async(state -> analyze(state, tools, permissions, delegator)))
                .addNode(NODE_REVIEW_PRECHECK,
                        AsyncNodeAction.node_async(state ->
                                reviewPrecheck(state, tools, permissions, delegator)))
                .addNode(NODE_APPROVAL_OPINION,
                        AsyncNodeAction.node_async(state -> approvalOpinion(state)))
                .addNode(NODE_PERSIST, AsyncNodeAction.node_async(state -> persist(state, tools, permissions)))
                .addNode(NODE_REVIEW_PERSIST,
                        AsyncNodeAction.node_async(state -> reviewPersist(state, tools, permissions)))
                .addEdge(StateGraph.START, NODE_SUBMIT)
                .addConditionalEdges(NODE_SUBMIT, route(state -> {
                    if (STATUS_FAILED.equals(text(state, STATUS))) {
                        return ROUTE_FAILED;
                    }
                    if (STATUS_NEEDS_INPUT.equals(text(state, STATUS))) {
                        return ROUTE_NEEDS_INPUT;
                    }
                    return RequirementWorkflowState.MODE_EXISTING.equals(text(state, RequirementWorkflowState.REVIEW_MODE))
                            ? ROUTE_EXISTING : ROUTE_NEW;
                }), Map.of(ROUTE_NEW, NODE_ANALYZE, ROUTE_EXISTING, NODE_REVIEW_PRECHECK,
                        ROUTE_NEEDS_INPUT, StateGraph.END,
                        ROUTE_FAILED, StateGraph.END))
                .addConditionalEdges(NODE_ANALYZE, route(state ->
                        STATUS_FAILED.equals(text(state, STATUS)) ? ROUTE_FAILED : ROUTE_CONTINUE),
                        Map.of(ROUTE_CONTINUE, NODE_APPROVAL_OPINION, ROUTE_FAILED, StateGraph.END))
                .addConditionalEdges(NODE_REVIEW_PRECHECK, route(state ->
                        STATUS_FAILED.equals(text(state, STATUS)) ? ROUTE_FAILED : ROUTE_CONTINUE),
                        Map.of(ROUTE_CONTINUE, NODE_APPROVAL_OPINION, ROUTE_FAILED, StateGraph.END))
                // 意见生成后按入口模式分流：新建走 persist，既有评审走 review_persist
                .addConditionalEdges(NODE_APPROVAL_OPINION, route(state ->
                        STATUS_FAILED.equals(text(state, STATUS)) ? ROUTE_FAILED
                                : (RequirementWorkflowState.MODE_EXISTING
                                .equals(text(state, RequirementWorkflowState.REVIEW_MODE))
                                ? ROUTE_EXISTING : ROUTE_NEW)),
                        Map.of(ROUTE_NEW, NODE_PERSIST, ROUTE_EXISTING, NODE_REVIEW_PERSIST,
                                ROUTE_FAILED, StateGraph.END))
                .addEdge(NODE_PERSIST, StateGraph.END)
                .addEdge(NODE_REVIEW_PERSIST, StateGraph.END);

        this.compiled = graph.compile(CompileConfig.builder()
                .saverConfig(SaverConfig.builder().register(saver).build())
                // varargs 是覆盖式赋值：两个中断节点必须一次传入
                .interruptBefore(NODE_PERSIST, NODE_REVIEW_PERSIST)
                .build());
    }

    /** 已编译的状态图。 */
    public CompiledGraph compiled() {
        return compiled;
    }

    private static AsyncEdgeAction route(Function<OverAllState, String> selector) {
        return AsyncEdgeAction.edge_async(selector::apply);
    }

    /** 需求提交：校验必填字段，缺失时停在提交阶段并给出待补充字段。 */
    private static Map<String, Object> submit(OverAllState state) {
        boolean existing = RequirementWorkflowState.MODE_EXISTING
                .equals(text(state, RequirementWorkflowState.REVIEW_MODE));
        List<String> missing = new ArrayList<>();
        if (existing) {
            if (text(state, RequirementWorkflowState.TARGET_REQUIREMENT_ID).isBlank()
                    && text(state, RequirementWorkflowState.TARGET_REQ_CODE).isBlank()) {
                missing.add("需求编号");
            }
        } else {
            if (text(state, TITLE).isBlank()) {
                missing.add("需求标题");
            }
            if (text(state, DESCRIPTION).isBlank()) {
                missing.add("需求描述");
            }
        }
        Map<String, Object> update = new LinkedHashMap<>();
        if (!missing.isEmpty()) {
            update.put(MISSING_FIELDS, List.copyOf(missing));
            update.put(STATUS, STATUS_NEEDS_INPUT);
            return update;
        }
        update.put(STATUS, RequirementWorkflowState.STATUS_SUBMITTED);
        return update;
    }

    /**
     * 既有需求评审预检：只读取当前状态与版本；不在评审中或版本过期则失败停留。
     *
     * <p>预检通过后与新建链路同口径委托一次只读分析（design D3）：委托未启用时沿用
     * 预检结论，委托失败则诚实降级并保留任务标识，不在评审分支另建需求记录。</p>
     */
    private static Map<String, Object> reviewPrecheck(OverAllState state,
                                                      RequirementWorkflowTools tools,
                                                      NodeToolPermissions permissions,
                                                      RequirementAnalysisDelegator delegator) {
        if (!permissions.allows(NODE_REVIEW_PRECHECK, NodeToolPermissions.TOOL_PRECHECK_EXISTING)) {
            return failed("既有需求评审预检工具未被授权，请检查节点工具许可清单");
        }
        try {
            RequirementWorkflowTools.ExistingRequirement existing = tools.precheckExisting(
                    new RequirementWorkflowTools.PrecheckCommand(
                            text(state, RequirementWorkflowState.TARGET_REQUIREMENT_ID),
                            text(state, RequirementWorkflowState.TARGET_REQ_CODE),
                            text(state, TRACE_ID),
                            text(state, RequirementWorkflowState.USER_ID)));
            if (existing == null) {
                return failed("没有找到这条需求，请核对需求编号后重新提交");
            }
            if (!"REVIEWING".equals(existing.status())) {
                return failed("该需求当前状态是「" + existing.status() + "」，不在评审中，无法执行评审流转");
            }
            // 版本乐观锁：界面停留期间需求已被他人修改时，按旧版本提交的评审必须被拦下（design D9）
            int expected = expectedVersionOf(state);
            if (expected > 0 && expected != existing.version()) {
                return failed("该需求已被他人修改（当前版本 " + existing.version()
                        + "），请复核最新内容后重新提交评审");
            }
            Map<String, Object> update = new LinkedHashMap<>();
            update.put(RequirementWorkflowState.TARGET_REQUIREMENT_ID, existing.requirementId());
            update.put(RequirementWorkflowState.TARGET_REQ_CODE, existing.reqCode());
            update.put(RequirementWorkflowState.TARGET_STATUS, existing.status());
            update.put(RequirementWorkflowState.TARGET_VERSION, existing.version());
            String base = "既有需求评审：目标 " + existing.reqCode()
                    + "，当前状态 " + existing.status() + "，版本 " + existing.version() + "。";
            boolean delegationAllowed = permissions.allows(
                    NODE_REVIEW_PRECHECK, NodeToolPermissions.TOOL_AGENT_ANALYZE);
            if (delegationAllowed && delegator != null) {
                try {
                    RequirementAnalysis analysis = delegator.analyze(
                            new RequirementAnalysisDelegator.AnalysisCommand(
                                    text(state, RequirementWorkflowState.WORKFLOW_ID),
                                    "既有需求评审 " + safe(existing.reqCode()),
                                    base + "请给出评审关注点、风险点与处理建议。",
                                    "",
                                    safe(existing.reqCode()),
                                    text(state, TRACE_ID),
                                    text(state, RequirementWorkflowState.USER_ID)));
                    if (analysis != null) {
                        update.put(RequirementWorkflowState.DELEGATED_TASK_ID, safe(analysis.taskId()));
                        update.put(RequirementWorkflowState.ANALYSIS_SUMMARY, safe(analysis.summary()));
                        update.put(ANALYSIS, delegatedAnalysisText(analysis)
                                + "\n\n### 评审对象\n"
                                + "- 需求编号：" + safe(existing.reqCode()) + "\n"
                                + "- 当前状态：" + safe(existing.status()) + "\n"
                                + "- 版本：" + existing.version() + "\n");
                        update.put(STATUS, RequirementWorkflowState.STATUS_ANALYZED);
                        return update;
                    }
                } catch (A2aDelegationException e) {
                    log.warn("既有需求评审委托失败 traceId={} workflowId={} taskId={} reason={}",
                            text(state, TRACE_ID), text(state, RequirementWorkflowState.WORKFLOW_ID),
                            e.taskId(), e.getMessage());
                    Map<String, Object> failure = failed(e.getMessage());
                    failure.put(RequirementWorkflowState.DELEGATED_TASK_ID, e.taskId());
                    return failure;
                } catch (RuntimeException e) {
                    log.warn("既有需求评审委托异常 traceId={}", text(state, TRACE_ID), e);
                    return failed("需求分析暂不可用，请稍后重试");
                }
            }
            update.put(ANALYSIS, base);
            update.put(STATUS, RequirementWorkflowState.STATUS_ANALYZED);
            return update;
        } catch (WorkflowToolUnavailableException e) {
            // 工具与部署形态不匹配（如桩模式做真实评审）：原因原样带到界面，别被兜底文案盖掉
            log.warn("既有需求预检工具不可用 traceId={} reason={}",
                    text(state, TRACE_ID), e.getMessage());
            return failed(e.getMessage());
        } catch (RuntimeException e) {
            log.warn("既有需求预检失败 traceId={} err={}", text(state, TRACE_ID), e.getMessage(), e);
            String authFailure = rdmpAuthFailureMessage(e);
            if (authFailure != null) {
                return failed(authFailure);
            }
            return failed("需求状态核对暂不可用，请稍后重试");
        }
    }

    /**
     * 需求分析：校验节点许可后优先经 A2A 委托问答服务产出结构化分析结论；
     * 委托未启用或返回空时回退本地只读查询。
     */
    private static Map<String, Object> analyze(OverAllState state,
                                               RequirementWorkflowTools tools,
                                               NodeToolPermissions permissions,
                                               RequirementAnalysisDelegator delegator) {
        boolean delegationAllowed = permissions.allows(NODE_ANALYZE, NodeToolPermissions.TOOL_AGENT_ANALYZE);
        boolean localAllowed = permissions.allows(NODE_ANALYZE, NodeToolPermissions.TOOL_QUERY);
        if (!delegationAllowed && !localAllowed) {
            return failed("需求分析所需的工具未被授权，请检查节点工具许可清单");
        }
        String title = text(state, TITLE);
        String workflowId = text(state, RequirementWorkflowState.WORKFLOW_ID);
        String traceId = text(state, TRACE_ID);
        if (delegationAllowed && delegator != null) {
            try {
                RequirementAnalysis analysis = delegator.analyze(
                        new RequirementAnalysisDelegator.AnalysisCommand(
                                workflowId, title, text(state, DESCRIPTION), text(state, PRIORITY),
                                traceId, text(state, RequirementWorkflowState.USER_ID)));
                if (analysis != null) {
                    Map<String, Object> update = new LinkedHashMap<>();
                    update.put(RequirementWorkflowState.DELEGATED_TASK_ID, safe(analysis.taskId()));
                    update.put(RequirementWorkflowState.ANALYSIS_SUMMARY, safe(analysis.summary()));
                    update.put(ANALYSIS, delegatedAnalysisText(analysis)
                            + localSupplement(tools, localAllowed, title, traceId));
                    update.put(STATUS, RequirementWorkflowState.STATUS_ANALYZED);
                    return update;
                }
            } catch (A2aDelegationException e) {
                log.warn("需求分析委托失败 traceId={} workflowId={} taskId={} reason={}",
                        traceId, workflowId, e.taskId(), e.getMessage());
                Map<String, Object> update = failed(e.getMessage());
                update.put(RequirementWorkflowState.DELEGATED_TASK_ID, e.taskId());
                return update;
            } catch (RuntimeException e) {
                log.warn("需求分析委托异常 traceId={} workflowId={}", traceId, workflowId, e);
                return failed("需求分析暂不可用，请稍后重试");
            }
        }
        if (!localAllowed) {
            return failed("需求分析所需的查询工具未被授权，请检查节点工具许可清单");
        }
        try {
            List<String> similar = tools.findSimilarRequirements(title);
            Map<String, Object> update = new LinkedHashMap<>();
            if (similar == null || similar.isEmpty()) {
                update.put(ANALYSIS, "未找到可参考的历史需求，按新需求立项。");
            } else {
                update.put(ANALYSIS, "已参考 " + similar.size() + " 条历史需求：" + String.join("、", similar));
            }
            update.put(STATUS, RequirementWorkflowState.STATUS_ANALYZED);
            return update;
        } catch (RuntimeException e) {
            log.warn("需求分析阶段查询历史需求失败 traceId={}", traceId, e);
            String authFailure = rdmpAuthFailureMessage(e);
            if (authFailure != null) {
                return failed(authFailure);
            }
            return failed("需求分析所需的查询暂不可用，请稍后重试");
        }
    }

    /**
     * 本地只读补充：委托成功后仍把历史需求参考拼进分析结论，避免委托结论脱离既有需求脉络。
     *
     * <p>只读辅助，失败不影响主链路，降级为一句说明。</p>
     */
    private static String localSupplement(RequirementWorkflowTools tools, boolean localAllowed,
                                          String title, String traceId) {
        if (!localAllowed) {
            return "";
        }
        try {
            List<String> similar = tools.findSimilarRequirements(title);
            if (similar == null || similar.isEmpty()) {
                return "\n\n### 历史需求参考\n未匹配到可参考的历史需求。";
            }
            return "\n\n### 历史需求参考\n参考历史需求：" + String.join("、", similar) + "。";
        } catch (RuntimeException e) {
            log.warn("委托成功后补充历史需求失败 traceId={}", traceId, e);
            return "\n\n### 历史需求参考\n历史需求查询暂不可用。";
        }
    }

    /** 将结构化分析产物整理为 Markdown 分析结论，供界面展示与审批意见引用。 */
    private static String delegatedAnalysisText(RequirementAnalysis analysis) {
        StringBuilder md = new StringBuilder("### 分析摘要\n")
                .append(safe(analysis.summary()).strip()).append('\n');
        if (!analysis.risks().isEmpty()) {
            md.append("\n### 风险点\n");
            for (String risk : analysis.risks()) {
                md.append("- ").append(bullet(risk)).append('\n');
            }
        }
        if (!analysis.suggestions().isEmpty()) {
            md.append("\n### 建议\n");
            for (String suggestion : analysis.suggestions()) {
                md.append("- ").append(bullet(suggestion)).append('\n');
            }
        }
        return md.toString().stripTrailing();
    }

    private static String bullet(String value) {
        return safe(value).strip().replace('\n', ' ');
    }

    /** 证据不足或低置信度时，不得生成「同意立项」这类肯定性审批建议。 */
    private static final List<String> LOW_CONFIDENCE_MARKERS = List.of(
            "置信度低", "置信度：低", "置信度:低", "查询结果为 0 条", "查询结果为0条",
            "未查到需求", "未找到需求", "查不到", "未命中", "无法校验",
            "暂不能形成", "信息不足", "数据不足", "信息补齐前",
            "暂无可展示的中文摘要", "无有效数据");

    /** 审批意见生成：基于分析摘要产出待人工确认的审批意见；证据不足时明确不给出通过建议。 */
    private static Map<String, Object> approvalOpinion(OverAllState state) {
        String basis = text(state, RequirementWorkflowState.ANALYSIS_SUMMARY);
        if (basis.isBlank()) {
            basis = text(state, ANALYSIS);
        }
        basis = basis.strip();
        String prefix = insufficientEvidence(basis)
                ? "信息不足，暂不形成审批结论（不建议直接批准）；"
                : "同意立项。";
        Map<String, Object> update = new LinkedHashMap<>();
        update.put(APPROVAL_OPINION, prefix + basis);
        update.put(STATUS, STATUS_AWAITING_APPROVAL);
        return update;
    }

    private static boolean insufficientEvidence(String basis) {
        if (basis.isBlank()) {
            return true;
        }
        for (String marker : LOW_CONFIDENCE_MARKERS) {
            if (basis.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    /** 落库：按人工决策写入需求与审批意见；驳回不写入。 */
    private static Map<String, Object> persist(OverAllState state,
                                               RequirementWorkflowTools tools,
                                               NodeToolPermissions permissions) {
        ApprovalDecision decision = ApprovalDecision.parse(text(state, DECISION));
        if (decision == null) {
            return failed("未收到有效的审批结论，流程已暂停，请重新提交审批决策");
        }
        if (decision == ApprovalDecision.REJECT) {
            // 8.2：驳回分支写入人工意见与 STATUS_REJECTED，需求不落库
            Map<String, Object> update = new LinkedHashMap<>();
            update.put(APPROVAL_OPINION, text(state, DECIDED_OPINION));
            update.put(STATUS, STATUS_REJECTED);
            return update;
        }
        String opinion = decision == ApprovalDecision.MODIFY
                ? text(state, DECIDED_OPINION)
                : text(state, APPROVAL_OPINION);
        if (opinion.isBlank()) {
            return failed("修改后的审批意见为空，流程已暂停，请重新提交审批决策");
        }
        if (!permissions.allows(NODE_PERSIST, NodeToolPermissions.TOOL_PERSIST)) {
            return failed("落库工具未被授权，流程未写入需求，请检查节点工具许可清单");
        }
        try {
            RequirementWorkflowTools.PersistedRequirement persisted = tools.persistRequirement(
                    new RequirementWorkflowTools.PersistCommand(
                            text(state, RequirementWorkflowState.WORKFLOW_ID),
                            text(state, TITLE),
                            text(state, DESCRIPTION),
                            text(state, PRIORITY),
                            text(state, ANALYSIS),
                            opinion,
                            text(state, TRACE_ID),
                            text(state, RequirementWorkflowState.USER_ID),
                            text(state, RequirementWorkflowState.REVIEWER)));
            Map<String, Object> update = new LinkedHashMap<>();
            update.put(APPROVAL_OPINION, opinion);
            update.put(REQUIREMENT_ID, persisted == null ? "" : persisted.requirementId());
            update.put(STATUS, STATUS_PERSISTED);
            return update;
        } catch (RuntimeException e) {
            log.warn("需求落库失败 traceId={}", text(state, TRACE_ID), e);
            String authFailure = rdmpAuthFailureMessage(e);
            if (authFailure != null) {
                return failed(authFailure);
            }
            return failed("需求落库未成功：" + reasonOf(e));
        }
    }

    /** 既有需求评审落库节点：按决策执行流转（approve/reject），驳回必须带意见。 */
    private static Map<String, Object> reviewPersist(OverAllState state,
                                                     RequirementWorkflowTools tools,
                                                     NodeToolPermissions permissions) {
        ApprovalDecision decision = ApprovalDecision.parse(text(state, DECISION));
        if (decision == null) {
            return failed("未收到有效的评审结论，流程已暂停，请重新提交评审决策");
        }
        String opinion = switch (decision) {
            case MODIFY, REJECT -> text(state, DECIDED_OPINION);
            default -> text(state, APPROVAL_OPINION);
        };
        if (opinion.isBlank()) {
            String hint = decision == ApprovalDecision.REJECT
                    ? "驳回意见为空，流程已暂停；请填写驳回原因后重新提交评审决策"
                    : "评审意见为空，流程已暂停，请重新提交评审决策";
            return failed(hint);
        }
        if (!permissions.allows(NODE_REVIEW_PERSIST, NodeToolPermissions.TOOL_TRANSITION)) {
            return failed("评审流转工具未被授权，需求未流转，请检查节点工具许可清单");
        }
        String action = decision == ApprovalDecision.REJECT ? "reject" : "approve";
        try {
            RequirementWorkflowTools.TransitionResult result = tools.transitionExisting(
                    new RequirementWorkflowTools.TransitionCommand(
                            text(state, RequirementWorkflowState.WORKFLOW_ID),
                            text(state, RequirementWorkflowState.TARGET_REQUIREMENT_ID),
                            text(state, RequirementWorkflowState.TARGET_REQ_CODE),
                            action,
                            opinion,
                            versionOf(state),
                            text(state, TRACE_ID),
                            text(state, RequirementWorkflowState.USER_ID)));
            Map<String, Object> update = new LinkedHashMap<>();
            update.put(APPROVAL_OPINION, opinion);
            update.put(REQUIREMENT_ID, result == null ? "" : result.requirementId());
            update.put(RequirementWorkflowState.TARGET_STATUS, result == null ? "" : result.status());
            update.put(RequirementWorkflowState.TARGET_VERSION, result == null ? 0 : result.version());
            update.put(STATUS, decision == ApprovalDecision.REJECT
                    ? STATUS_REJECTED : STATUS_PERSISTED);
            return update;
        } catch (RuntimeException e) {
            log.warn("既有需求流转失败 traceId={}", text(state, TRACE_ID), e);
            String authFailure = rdmpAuthFailureMessage(e);
            if (authFailure != null) {
                return failed(authFailure);
            }
            return failed("需求流转未成功：" + reasonOf(e));
        }
    }

    /**
     * RDMP 认证/授权失败（1013/1015/1016）的可读原因；非该类失败返回 {@code null}。
     * 与「平台不可达/数据不存在」区分，并提示管理员核对服务凭证，不泄露任何凭证内容。
     */
    static String rdmpAuthFailureMessage(Throwable e) {
        RdmpRequirementWorkflowTools.RdmpBusinessException auth = null;
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof RdmpRequirementWorkflowTools.RdmpBusinessException business
                    && RdmpRequirementWorkflowTools.isAuthCode(business.code())) {
                auth = business;
                break;
            }
        }
        if (auth == null) {
            return null;
        }
        String base = switch (auth.code()) {
            case 1013 -> "需求平台访问授权未就绪：Agent 服务凭证缺失或不一致，本次未写入任何需求。"
                    + "请联系管理员核对 RDMP 与 Graph 的内部凭证配置后重试";
            case 1015 -> "需求平台访问授权尚未就绪：服务身份仍需完成初始密码修改，本次未写入任何需求。"
                    + "请联系管理员处理后再重试";
            default -> "当前身份在需求平台无权执行该操作，本次未写入任何需求。"
                    + "请联系管理员调整角色或审批人配置后再试";
        };
        if (auth.traceId() != null && !auth.traceId().isBlank()) {
            return base + "（追踪号：" + auth.traceId() + "）";
        }
        return base;
    }

    /** 取可给用户看的原因：仅透出中文业务提示，其余统一为稍后重试，避免泄露内部细节（主机、类名等）。 */
    private static String reasonOf(RuntimeException e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            return "请稍后重试";
        }
        // 「已创建但未进评审」这类事实必须让用户看到，不能退化成「稍后重试」
        if (message.startsWith("需求已创建") && message.length() <= 120) {
            return message;
        }
        if (message.length() > 40) {
            return "请稍后重试";
        }
        if (!message.matches("^[\\u4e00-\\u9fa5，。、：；！？（）()0-9A-Za-z\\-— ]+$")) {
            return "请稍后重试";
        }
        if (message.chars().noneMatch(c -> c >= 0x4e00 && c <= 0x9fa5)) {
            return "请稍后重试";
        }
        return message;
    }

    private static int versionOf(OverAllState state) {
        return state.value(RequirementWorkflowState.TARGET_VERSION)
                .map(String::valueOf)
                .filter(s -> s.matches("\\d+"))
                .map(Integer::parseInt)
                .orElse(0);
    }

    /** 调用方携带的版本；未携带（0）表示不参与版本比对。 */
    private static int expectedVersionOf(OverAllState state) {
        return state.value(RequirementWorkflowState.EXPECTED_VERSION)
                .map(String::valueOf)
                .filter(s -> s.matches("\\d+"))
                .map(Integer::parseInt)
                .orElse(0);
    }

    private static Map<String, Object> failed(String message) {
        Map<String, Object> update = new LinkedHashMap<>();
        update.put(STATUS, STATUS_FAILED);
        update.put(FAILURE, message);
        return update;
    }

    private static String text(OverAllState state, String key) {
        return state.value(key).map(String::valueOf).orElse("");
    }
}
