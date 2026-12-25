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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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

/**
 * 需求审批工作流的状态图：需求提交 → 需求分析 → 审批意见生成 → 落库。
 *
 * <p>落库前在 {@code persist} 节点上设置人工中断点：流程生成审批意见后暂停并保存 checkpoint，
 * 审批人批准、修改或驳回后从中断点继续，已完成的提交与分析阶段不重跑。</p>
 */
public class RequirementApprovalGraph {

    public static final String NODE_SUBMIT = "submit";
    public static final String NODE_ANALYZE = "analyze";
    public static final String NODE_APPROVAL_OPINION = "approval_opinion";
    public static final String NODE_PERSIST = "persist";

    private static final Logger log = LoggerFactory.getLogger(RequirementApprovalGraph.class);

    private static final String ROUTE_CONTINUE = "continue";
    private static final String ROUTE_NEEDS_INPUT = "needs_input";
    private static final String ROUTE_FAILED = "failed";

    private final CompiledGraph compiled;
    private final NodeToolPermissions permissions;

    public RequirementApprovalGraph(RequirementWorkflowTools tools, BaseCheckpointSaver saver)
            throws GraphStateException {
        this(tools, saver, NodeToolPermissions.defaults());
    }

    public RequirementApprovalGraph(RequirementWorkflowTools tools, BaseCheckpointSaver saver,
                                    NodeToolPermissions permissions)
            throws GraphStateException {
        this.permissions = permissions == null ? NodeToolPermissions.defaults() : permissions;
        KeyStrategyFactory keyStrategyFactory = () -> {
            Map<String, KeyStrategy> strategies = new HashMap<>();
            for (String key : List.of(
                    RequirementWorkflowState.WORKFLOW_ID, TITLE, DESCRIPTION, PRIORITY, ANALYSIS,
                    APPROVAL_OPINION, DECISION, DECIDED_OPINION, REQUIREMENT_ID, TRACE_ID,
                    STATUS, FAILURE)) {
                strategies.put(key, new ReplaceStrategy());
            }
            strategies.put(MISSING_FIELDS, new ReplaceStrategy());
            return strategies;
        };

        StateGraph graph = new StateGraph(keyStrategyFactory)
                .addNode(NODE_SUBMIT, AsyncNodeAction.node_async(state -> submit(state)))
                .addNode(NODE_ANALYZE, AsyncNodeAction.node_async(state -> analyze(state, tools, permissions)))
                .addNode(NODE_APPROVAL_OPINION,
                        AsyncNodeAction.node_async(state -> approvalOpinion(state)))
                .addNode(NODE_PERSIST, AsyncNodeAction.node_async(state -> persist(state, tools, permissions)))
                .addEdge(StateGraph.START, NODE_SUBMIT)
                .addConditionalEdges(NODE_SUBMIT, route(state -> {
                    if (STATUS_FAILED.equals(text(state, STATUS))) {
                        return ROUTE_FAILED;
                    }
                    return STATUS_NEEDS_INPUT.equals(text(state, STATUS)) ? ROUTE_NEEDS_INPUT : ROUTE_CONTINUE;
                }), Map.of(ROUTE_CONTINUE, NODE_ANALYZE, ROUTE_NEEDS_INPUT, StateGraph.END,
                        ROUTE_FAILED, StateGraph.END))
                .addConditionalEdges(NODE_ANALYZE, route(state ->
                        STATUS_FAILED.equals(text(state, STATUS)) ? ROUTE_FAILED : ROUTE_CONTINUE),
                        Map.of(ROUTE_CONTINUE, NODE_APPROVAL_OPINION, ROUTE_FAILED, StateGraph.END))
                .addEdge(NODE_APPROVAL_OPINION, NODE_PERSIST)
                .addEdge(NODE_PERSIST, StateGraph.END);

        this.compiled = graph.compile(CompileConfig.builder()
                .saverConfig(SaverConfig.builder().register(saver).build())
                .interruptBefore(NODE_PERSIST)
                .build());
    }

    /** 已编译的状态图。 */
    public CompiledGraph compiled() {
        return compiled;
    }

    private static AsyncEdgeAction route(java.util.function.Function<OverAllState, String> selector) {
        return AsyncEdgeAction.edge_async(selector::apply);
    }

    /** 需求提交：校验必填字段，缺失时停在提交阶段并给出待补充字段。 */
    private static Map<String, Object> submit(OverAllState state) {
        List<String> missing = new ArrayList<>();
        if (text(state, TITLE).isBlank()) {
            missing.add("需求标题");
        }
        if (text(state, DESCRIPTION).isBlank()) {
            missing.add("需求描述");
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

    /** 需求分析：只读查询可参考的历史需求。 */
    private static Map<String, Object> analyze(OverAllState state,
                                               RequirementWorkflowTools tools,
                                               NodeToolPermissions permissions) {
        if (!permissions.allows(NODE_ANALYZE, NodeToolPermissions.TOOL_QUERY)) {
            return failed("需求分析所需的查询工具未被授权，请检查节点工具许可清单");
        }
        String title = text(state, TITLE);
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
            log.warn("需求分析阶段查询历史需求失败 traceId={}", text(state, TRACE_ID), e);
            return failed("需求分析所需的查询暂不可用，请稍后重试");
        }
    }

    /** 审批意见生成：产出待人工确认的审批意见。 */
    private static Map<String, Object> approvalOpinion(OverAllState state) {
        Map<String, Object> update = new LinkedHashMap<>();
        update.put(APPROVAL_OPINION, "同意立项。" + text(state, ANALYSIS));
        update.put(STATUS, STATUS_AWAITING_APPROVAL);
        return update;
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
            Map<String, Object> update = new LinkedHashMap<>();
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
                            text(state, TRACE_ID)));
            Map<String, Object> update = new LinkedHashMap<>();
            update.put(APPROVAL_OPINION, opinion);
            update.put(REQUIREMENT_ID, persisted == null ? "" : persisted.requirementId());
            update.put(STATUS, STATUS_PERSISTED);
            return update;
        } catch (RuntimeException e) {
            log.warn("需求落库失败 traceId={}", text(state, TRACE_ID), e);
            return failed("需求落库未成功，请稍后重试");
        }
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
