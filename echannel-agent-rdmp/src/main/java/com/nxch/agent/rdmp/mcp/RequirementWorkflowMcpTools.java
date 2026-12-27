package com.nxch.agent.rdmp.mcp;

import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 受控 MCP 工具的协议层暴露。
 *
 * <p>授权上下文来自调用方 HTTP 头（{@code X-User-Id}、{@code X-Trace-Id}、
 * {@code X-Allowed-Tools}），由 {@link McpToolCallContext} 从当前请求解析。
 * 写工具默认拒绝：{@code X-Allowed-Tools} 未列出工具名时调用被拒且零写入。</p>
 */
@Component
public class RequirementWorkflowMcpTools {

    private final RequirementWorkflowToolService service;
    private final McpToolCallContext context;

    public RequirementWorkflowMcpTools(RequirementWorkflowToolService service, McpToolCallContext context) {
        this.service = service;
        this.context = context;
    }

    /** 需求查询（只读）。 */
    @McpTool(name = RequirementWorkflowToolService.TOOL_QUERY,
            description = "按关键词查询历史需求标题，供需求分析阶段参考。只读，不产生写入。")
    public List<String> searchSimilarRequirements(
            @McpToolParam(description = "标题关键词，可为空表示查最近若干条", required = false) String keyword) {
        return service.searchSimilarTitles(keyword, context.userId(), context.traceId());
    }

    /** 按需求编号精准查询（只读）。 */
    @McpTool(name = RequirementWorkflowToolService.TOOL_QUERY_BY_CODE,
            description = "按需求编号精准查询需求详情。只读，不产生写入。")
    public Map<String, Object> queryByReqCode(
            @McpToolParam(description = "需求编号（精确匹配）", required = true) String reqCode) {
        return service.queryByReqCode(reqCode, context.userId(), context.traceId());
    }

    /** 审批意见写入（写）。 */
    @McpTool(name = RequirementWorkflowToolService.TOOL_WRITE_OPINION,
            description = "向指定需求写入审批意见。写操作，须在 X-Allowed-Tools 中显式授权。")
    public Map<String, Object> writeApprovalOpinion(
            @McpToolParam(description = "需求标识", required = true) long requirementId,
            @McpToolParam(description = "审批意见正文", required = true) String opinion) {
        return service.writeOpinion(requirementId, opinion, context.userId(), context.traceId(),
                context.allowedTools());
    }

    /** 需求落库（写，幂等）。 */
    @McpTool(name = RequirementWorkflowToolService.TOOL_PERSIST,
            description = "创建需求并写入审批意见。写操作，须在 X-Allowed-Tools 中显式授权；"
                    + "以流程实例标识作为幂等键，重复调用只写一条需求。")
    public Map<String, Object> persistRequirement(
            @McpToolParam(description = "流程实例标识（幂等键）", required = true) String workflowId,
            @McpToolParam(description = "需求标题", required = true) String title,
            @McpToolParam(description = "需求描述", required = true) String description,
            @McpToolParam(description = "优先级，如 P0/P1/P2", required = false) String priority,
            @McpToolParam(description = "需求分析结论", required = false) String analysis,
            @McpToolParam(description = "审批意见正文", required = false) String opinion) {
        return service.persistRequirement(workflowId, title, description, priority, analysis, opinion,
                context.userId(), context.traceId(), context.allowedTools());
    }

    /** 工具清单快照，供文档与冒烟脚本核对。 */
    public Map<String, String> toolCatalog() {
        Map<String, String> catalog = new LinkedHashMap<>();
        for (McpToolAuthorization.ToolDescriptor descriptor : service.registry().all()) {
            catalog.put(descriptor.name(), descriptor.permission());
        }
        return catalog;
    }

    /** 授权上下文里的工具清单（只读快照）。 */
    Set<String> allowedTools() {
        return context.allowedTools();
    }
}
