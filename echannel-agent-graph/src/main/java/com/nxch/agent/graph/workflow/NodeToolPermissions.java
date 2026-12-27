package com.nxch.agent.graph.workflow;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Graph 节点的 MCP 工具许可清单：按节点最小化绑定，默认拒绝。
 *
 * <p>只读查询工具仅授予分析节点，落库写工具仅授予落库节点；节点未声明的工具不得调用。
 * 与 rdmp 侧 {@code McpToolAuthorization} 的 {@code X-Allowed-Tools} 形成双层校验，
 * 任一层拒绝都不会产生业务写入。</p>
 */
public final class NodeToolPermissions {

    /** rdmp 受控 MCP 工具名（与 rdmp.mcp.RequirementWorkflowToolService 常量一致）。 */
    public static final String TOOL_QUERY = "rdmp_requirement_search";
    public static final String TOOL_WRITE_OPINION = "rdmp_requirement_write_opinion";
    public static final String TOOL_PERSIST = "rdmp_requirement_persist";
    /** 既有需求评审：只读预检与状态流转（流转工具仅授予 review_persist 节点）。 */
    public static final String TOOL_PRECHECK_EXISTING = "rdmp_requirement_precheck_existing";
    public static final String TOOL_TRANSITION = "rdmp_requirement_transition";
    /** 经 A2A 委托问答服务执行只读需求分析的能力许可。 */
    public static final String TOOL_AGENT_ANALYZE = "a2a_requirement_analysis";

    private final Map<String, Set<String>> nodeTools;

    private NodeToolPermissions(Map<String, Set<String>> nodeTools) {
        this.nodeTools = Map.copyOf(nodeTools);
    }

    /** 默认策略：分析/预检节点只读，落库节点仅对应写工具，其余节点无工具。 */
    public static NodeToolPermissions defaults() {
        return new NodeToolPermissions(Map.of(
                RequirementApprovalGraph.NODE_SUBMIT, Set.of(),
                RequirementApprovalGraph.NODE_ANALYZE, Set.of(TOOL_QUERY, TOOL_AGENT_ANALYZE),
                RequirementApprovalGraph.NODE_REVIEW_PRECHECK,
                Set.of(TOOL_PRECHECK_EXISTING, TOOL_AGENT_ANALYZE),
                RequirementApprovalGraph.NODE_APPROVAL_OPINION, Set.of(),
                RequirementApprovalGraph.NODE_PERSIST, Set.of(TOOL_PERSIST),
                RequirementApprovalGraph.NODE_REVIEW_PERSIST, Set.of(TOOL_TRANSITION)));
    }

    /**
     * 复制并覆盖某节点的工具许可清单；用于测试或按需收紧授权。
     */
    public NodeToolPermissions withNodeTools(String node, Set<String> tools) {
        Map<String, Set<String>> copy = new LinkedHashMap<>(nodeTools);
        copy.put(node, tools == null ? Set.of() : Set.copyOf(tools));
        return new NodeToolPermissions(copy);
    }

    /** 节点可用的工具清单；未声明的节点返回空集（默认拒绝）。 */
    public Set<String> toolsFor(String node) {
        return nodeTools.getOrDefault(node, Set.of());
    }

    /** 判断某节点是否获准调用指定工具。 */
    public boolean allows(String node, String tool) {
        return tool != null && toolsFor(node).contains(tool);
    }

    /** 节点工具清单快照，供审计与文档核对。 */
    public Map<String, Set<String>> asMap() {
        return nodeTools;
    }
}
