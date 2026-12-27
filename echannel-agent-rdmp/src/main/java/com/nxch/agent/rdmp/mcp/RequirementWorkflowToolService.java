package com.nxch.agent.rdmp.mcp;

import com.nxch.agent.rdmp.entity.ReqComment;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.mapper.ReqCommentMapper;
import com.nxch.agent.rdmp.mapper.ReqRequirementMapper;
import com.nxch.agent.rdmp.service.CodeSeqGenerator;
import com.nxch.agent.rdmp.service.RequirementService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 受控 MCP 工具面的业务实现：需求查询、审批意见写入与需求落库。
 *
 * <p>三件事同时成立：① 每个入口先做授权判定（默认拒绝）；② 落库以流程实例标识为幂等键，
 * 重复调用只写一条需求与一条审批记录；③ 失败路径不产生半条记录——需求与审批意见在同一事务内写入。</p>
 */
@Service
@Slf4j
public class RequirementWorkflowToolService {

    /** 查询工具名。 */
    public static final String TOOL_QUERY = "rdmp_requirement_search";
    /** 按需求编号精准查询工具名。 */
    public static final String TOOL_QUERY_BY_CODE = "rdmp_requirement_query_by_code";
    /** 审批意见写入工具名。 */
    public static final String TOOL_WRITE_OPINION = "rdmp_requirement_write_opinion";
    /** 需求落库工具名。 */
    public static final String TOOL_PERSIST = "rdmp_requirement_persist";

    private final RequirementService requirementService;
    private final ReqRequirementMapper requirementMapper;
    private final ReqCommentMapper commentMapper;
    private final CodeSeqGenerator codeSeqGenerator;
    private final McpPersistIdempotency idempotency;
    private final McpToolAuthorization.Registry registry = new McpToolAuthorization.Registry();

    public RequirementWorkflowToolService(RequirementService requirementService,
                                          ReqRequirementMapper requirementMapper,
                                          ReqCommentMapper commentMapper,
                                          CodeSeqGenerator codeSeqGenerator,
                                          McpPersistIdempotency idempotency) {
        this.requirementService = requirementService;
        this.requirementMapper = requirementMapper;
        this.commentMapper = commentMapper;
        this.codeSeqGenerator = codeSeqGenerator;
        this.idempotency = idempotency;
        this.registry
                .register(new McpToolAuthorization.ToolDescriptor(TOOL_QUERY,
                        McpToolAuthorization.PERMISSION_READ_ONLY,
                        "按关键词查询历史需求标题，供需求分析阶段参考。只读。"))
                .register(new McpToolAuthorization.ToolDescriptor(TOOL_QUERY_BY_CODE,
                        McpToolAuthorization.PERMISSION_READ_ONLY,
                        "按需求编号精准查询需求只读详情。只读。"))
                .register(new McpToolAuthorization.ToolDescriptor(TOOL_WRITE_OPINION,
                        McpToolAuthorization.PERMISSION_WRITE,
                        "写入审批意见到指定需求。写操作，须显式授权。"))
                .register(new McpToolAuthorization.ToolDescriptor(TOOL_PERSIST,
                        McpToolAuthorization.PERMISSION_WRITE,
                        "创建需求并写入审批意见。写操作，须显式授权；以流程实例标识幂等。"));
    }

    /** 工具清单。 */
    public McpToolAuthorization.Registry registry() {
        return registry;
    }

    /**
     * 查询历史需求标题（只读）。
     *
     * @param keyword  标题关键词；为空时返回最近的若干条
     * @param userId   调用方用户标识
     * @param traceId  链路追踪标识
     */
    public List<String> searchSimilarTitles(String keyword, String userId, String traceId) {
        McpToolAuthorization.ToolDescriptor descriptor = registry.require(TOOL_QUERY);
        McpToolAuthorization.authorize(descriptor, Set.of(), userId, traceId);
        List<String> titles = new ArrayList<>();
        requirementService.page(null, null, null, keyword, 1, 10).getRecords()
                .forEach(r -> titles.add(r.getTitle()));
        log.info("MCP 工具调用 {} traceId={} 命中 {} 条", TOOL_QUERY, traceId, titles.size());
        return titles;
    }

    /**
     * 按需求编号精准查询需求只读详情（只读，零写入）。
     *
     * <p>命中返回编号、标题、当前状态与版本号；未命中返回 {@code found=false} 与入参编号，
     * 不抛"详情不存在"类错误。缺 {@code userId}/{@code traceId} 时按默认拒绝口径抛异常。</p>
     *
     * @param reqCode 需求编号（精确匹配）
     * @param userId  调用方用户标识
     * @param traceId 链路追踪标识
     */
    public Map<String, Object> queryByReqCode(String reqCode, String userId, String traceId) {
        McpToolAuthorization.ToolDescriptor descriptor = registry.require(TOOL_QUERY_BY_CODE);
        McpToolAuthorization.authorize(descriptor, Set.of(), userId, traceId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reqCode", reqCode);
        List<ReqRequirement> records = requirementService.page(null, null, null, null, reqCode, 1, 1).getRecords();
        if (records.isEmpty()) {
            data.put("found", false);
            log.info("MCP 工具调用 {} reqCode={} traceId={} 未命中", TOOL_QUERY_BY_CODE, reqCode, traceId);
            return data;
        }
        ReqRequirement r = records.get(0);
        data.put("title", r.getTitle());
        data.put("status", r.getStatus());
        data.put("version", r.getVersion());
        data.put("found", true);
        log.info("MCP 工具调用 {} reqCode={} traceId={} 命中", TOOL_QUERY_BY_CODE, reqCode, traceId);
        return data;
    }

    /**
     * 写入审批意见（写）。
     *
     * @param requirementId 需求标识
     * @param opinion       审批意见正文
     * @param userId        调用方用户标识
     * @param traceId       链路追踪标识
     * @param allowedTools  调用方显式授权的工具清单
     */
    public Map<String, Object> writeOpinion(long requirementId, String opinion,
                                            String userId, String traceId, Set<String> allowedTools) {
        McpToolAuthorization.ToolDescriptor descriptor = registry.require(TOOL_WRITE_OPINION);
        McpToolAuthorization.authorize(descriptor, allowedTools, userId, traceId);
        if (opinion == null || opinion.isBlank()) {
            throw new IllegalArgumentException("审批意见不能为空");
        }
        requirementService.get(requirementId);
        ReqComment comment = new ReqComment();
        comment.setRequirementId(requirementId);
        comment.setContent(opinion);
        comment.setAuthor(userId);
        commentMapper.insert(comment);
        log.info("MCP 工具调用 {} requirementId={} traceId={}", TOOL_WRITE_OPINION, requirementId, traceId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("requirementId", requirementId);
        data.put("opinion", opinion);
        return data;
    }

    /**
     * 落库需求与审批意见（写，幂等）。
     *
     * <p>需求与审批意见在同一事务内写入：任一失败整体回滚，不留半条记录。
     * 幂等键为流程实例标识，重复调用复用首次结果。</p>
     *
     * @param workflowId   流程实例标识（幂等键）
     * @param title        需求标题
     * @param description  需求描述
     * @param priority     优先级
     * @param analysis     需求分析结论
     * @param opinion      审批意见
     * @param userId       调用方用户标识
     * @param traceId      链路追踪标识
     * @param allowedTools 调用方显式授权的工具清单
     */
    @Transactional
    public Map<String, Object> persistRequirement(String workflowId, String title, String description,
                                                  String priority, String analysis, String opinion,
                                                  String userId, String traceId, Set<String> allowedTools) {
        McpToolAuthorization.ToolDescriptor descriptor = registry.require(TOOL_PERSIST);
        McpToolAuthorization.authorize(descriptor, allowedTools, userId, traceId);
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("需求标题不能为空");
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("需求描述不能为空");
        }

        McpPersistIdempotency.Record existing = idempotency.find(workflowId);
        if (existing != null) {
            log.info("MCP 工具调用 {} 命中幂等键 workflowId={} traceId={}", TOOL_PERSIST, workflowId, traceId);
            return persistResult(existing, true);
        }

        ReqRequirement requirement = requirementService.create(
                title.trim(), description.trim(), null, priority, userId, userId, null);

        if (opinion != null && !opinion.isBlank()) {
            ReqComment comment = new ReqComment();
            comment.setRequirementId(requirement.getId());
            comment.setContent(analysis == null || analysis.isBlank()
                    ? opinion
                    : analysis + "\n审批意见：" + opinion);
            comment.setAuthor(userId);
            commentMapper.insert(comment);
        }

        McpPersistIdempotency.Record record = new McpPersistIdempotency.Record(
                String.valueOf(requirement.getId()), requirement.getReqCode(), requirement.getStatus());
        McpPersistIdempotency.Record first = idempotency.putIfAbsent(workflowId, record);
        log.info("MCP 工具调用 {} workflowId={} reqCode={} traceId={}",
                TOOL_PERSIST, workflowId, requirement.getReqCode(), traceId);
        return persistResult(first == null ? record : first, false);
    }

    private Map<String, Object> persistResult(McpPersistIdempotency.Record record, boolean reused) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("requirementId", record.requirementId());
        data.put("reqCode", record.reqCode());
        data.put("status", record.status());
        data.put("reused", reused);
        return data;
    }

    /** 需求编号生成器，仅用于测试装配检查。 */
    CodeSeqGenerator codeSeqGenerator() {
        return codeSeqGenerator;
    }

    /** 需求表访问器，仅用于测试装配检查。 */
    ReqRequirementMapper requirementMapper() {
        return requirementMapper;
    }
}
