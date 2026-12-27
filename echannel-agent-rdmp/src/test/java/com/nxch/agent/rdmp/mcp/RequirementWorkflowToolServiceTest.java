package com.nxch.agent.rdmp.mcp;

import com.mybatisflex.core.paginate.Page;
import com.nxch.agent.rdmp.entity.ReqComment;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.mapper.ReqCommentMapper;
import com.nxch.agent.rdmp.mapper.ReqRequirementMapper;
import com.nxch.agent.rdmp.service.CodeSeqGenerator;
import com.nxch.agent.rdmp.service.RequirementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;

/**
 * 受控 MCP 工具面的授权与幂等契约。
 */
class RequirementWorkflowToolServiceTest {

    private RequirementService requirementService;
    private ReqRequirementMapper requirementMapper;
    private ReqCommentMapper commentMapper;
    private McpPersistIdempotency idempotency;
    private RequirementWorkflowToolService service;

    @BeforeEach
    void setUp() {
        requirementService = Mockito.mock(RequirementService.class);
        requirementMapper = Mockito.mock(ReqRequirementMapper.class);
        commentMapper = Mockito.mock(ReqCommentMapper.class);
        CodeSeqGenerator codeSeqGenerator = Mockito.mock(CodeSeqGenerator.class);
        idempotency = new McpPersistIdempotency();
        service = new RequirementWorkflowToolService(requirementService, requirementMapper,
                commentMapper, codeSeqGenerator, idempotency);
        // 工具清单登记已移出构造器（容器在 @PostConstruct 阶段调用），单测手工补这一步。
        service.registerToolCatalog();
    }

    /** 模拟一条已创建的需求。 */
    private ReqRequirement stubCreated(long id, String reqCode) {
        ReqRequirement r = new ReqRequirement();
        r.setId(id);
        r.setReqCode(reqCode);
        r.setStatus("DRAFT");
        Mockito.when(requirementService.create(anyString(), anyString(), isNull(), anyString(),
                anyString(), anyString(), isNull())).thenReturn(r);
        return r;
    }

    @Test
    @DisplayName("只读查询工具：携带身份与追踪标识可调用，且零写入")
    void readOnlyToolRunsWithoutWriteAuthorization() {
        Page<ReqRequirement> page = new Page<>();
        ReqRequirement r = new ReqRequirement();
        r.setTitle("历史需求A");
        page.setRecords(List.of(r));
        Mockito.when(requirementService.page(isNull(), isNull(), isNull(), eq("登录"), eq(1), eq(10)))
                .thenReturn(page);

        List<String> titles = service.searchSimilarTitles("登录", "tester", "trace-1");

        assertThat(titles).containsExactly("历史需求A");
        Mockito.verify(commentMapper, Mockito.never()).insert(any(ReqComment.class));
        Mockito.verify(requirementService, Mockito.never()).create(anyString(), anyString(),
                any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("只读查询工具：缺少身份标识时默认拒绝")
    void readOnlyToolRejectsMissingIdentity() {
        assertThatThrownBy(() -> service.searchSimilarTitles("登录", "", "trace-1"))
                .isInstanceOf(ToolNotAuthorizedException.class)
                .hasMessageContaining("身份");
        Mockito.verifyNoInteractions(requirementService);
    }

    @Test
    @DisplayName("写工具未授权被拒且零写入")
    void writeToolDeniedByDefault() {
        assertThatThrownBy(() -> service.persistRequirement("wf-1", "标题", "描述", "P1",
                "分析结论", "同意立项", "tester", "trace-1", Set.of()))
                .isInstanceOf(ToolNotAuthorizedException.class)
                .hasMessageContaining("显式授权");

        Mockito.verify(requirementService, Mockito.never()).create(anyString(), anyString(),
                any(), any(), any(), any(), any());
        Mockito.verifyNoInteractions(commentMapper);
        assertThat(idempotency.size()).isZero();
    }

    @Test
    @DisplayName("审批意见写工具未授权被拒且零写入")
    void opinionWriteToolDeniedByDefault() {
        assertThatThrownBy(() -> service.writeOpinion(1L, "同意", "tester", "trace-1",
                Set.of(RequirementWorkflowToolService.TOOL_PERSIST)))
                .isInstanceOf(ToolNotAuthorizedException.class)
                .hasMessageContaining("显式授权");

        Mockito.verifyNoInteractions(commentMapper);
    }

    @Test
    @DisplayName("显式授权写工具后：落库一条需求与一条审批意见记录")
    void authorizedWritePersistsRequirementAndOpinion() {
        stubCreated(101L, "REQ-20261224-0001");

        Map<String, Object> result = service.persistRequirement("wf-ok", "标题", "描述", "P1",
                "分析结论", "同意立项", "tester", "trace-1",
                Set.of(RequirementWorkflowToolService.TOOL_PERSIST));

        assertThat(result).containsEntry("requirementId", "101")
                .containsEntry("reqCode", "REQ-20261224-0001")
                .containsEntry("reused", false);
        Mockito.verify(requirementService, Mockito.times(1)).create(anyString(), anyString(),
                any(), any(), any(), any(), any());
        ArgumentCaptor<ReqComment> captor = ArgumentCaptor.forClass(ReqComment.class);
        Mockito.verify(commentMapper, Mockito.times(1)).insert(captor.capture());
        assertThat(captor.getValue().getRequirementId()).isEqualTo(101L);
        assertThat(captor.getValue().getContent()).contains("分析结论").contains("同意立项");
    }

    @Test
    @DisplayName("重复落库幂等：同一流程实例只写一次需求与一次审批意见")
    void repeatedPersistIsIdempotent() {
        stubCreated(101L, "REQ-20261224-0001");
        Set<String> allowed = Set.of(RequirementWorkflowToolService.TOOL_PERSIST);

        Map<String, Object> first = service.persistRequirement("wf-idem", "标题", "描述", "P1",
                "分析结论", "同意立项", "tester", "trace-1", allowed);
        Map<String, Object> second = service.persistRequirement("wf-idem", "标题", "描述", "P1",
                "分析结论", "同意立项", "tester", "trace-2", allowed);

        assertThat(first).containsEntry("requirementId", "101");
        assertThat(second).containsEntry("requirementId", "101").containsEntry("reused", true);
        assertThat(idempotency.size()).isEqualTo(1);
        Mockito.verify(requirementService, Mockito.times(1)).create(anyString(), anyString(),
                any(), any(), any(), any(), any());
        Mockito.verify(commentMapper, Mockito.times(1)).insert(any(ReqComment.class));
    }

    @Test
    @DisplayName("工具清单：四类工具权限声明完整")
    void toolCatalogDeclaresPermissions() {
        assertThat(service.registry().require(RequirementWorkflowToolService.TOOL_QUERY).isWrite()).isFalse();
        assertThat(service.registry().require(RequirementWorkflowToolService.TOOL_QUERY_BY_CODE).isWrite()).isFalse();
        assertThat(service.registry().require(RequirementWorkflowToolService.TOOL_WRITE_OPINION).isWrite()).isTrue();
        assertThat(service.registry().require(RequirementWorkflowToolService.TOOL_PERSIST).isWrite()).isTrue();
        assertThat(service.registry().names()).containsExactlyInAnyOrder(
                RequirementWorkflowToolService.TOOL_QUERY,
                RequirementWorkflowToolService.TOOL_QUERY_BY_CODE,
                RequirementWorkflowToolService.TOOL_WRITE_OPINION,
                RequirementWorkflowToolService.TOOL_PERSIST);
    }

    @Test
    @DisplayName("按编号精准查询：命中返回详情且零写入")
    void queryByReqCodeReturnsDetailWithoutWrite() {
        Page<ReqRequirement> page = new Page<>();
        ReqRequirement r = new ReqRequirement();
        r.setReqCode("REQ-20261224-0001");
        r.setTitle("登录改造");
        r.setStatus("DRAFT");
        r.setVersion(1);
        page.setRecords(List.of(r));
        Mockito.when(requirementService.page(isNull(), isNull(), isNull(), isNull(),
                eq("REQ-20261224-0001"), eq(1), eq(1))).thenReturn(page);

        Map<String, Object> result = service.queryByReqCode("REQ-20261224-0001", "tester", "trace-1");

        assertThat(result).containsEntry("reqCode", "REQ-20261224-0001")
                .containsEntry("title", "登录改造")
                .containsEntry("status", "DRAFT")
                .containsEntry("version", 1)
                .containsEntry("found", true);
        Mockito.verifyNoInteractions(commentMapper);
        Mockito.verify(requirementService, Mockito.never()).create(anyString(), anyString(),
                any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("按编号精准查询：未命中返回 found=false 且不报错")
    void queryByReqCodeMissReturnsNotFound() {
        Page<ReqRequirement> page = new Page<>();
        page.setRecords(List.of());
        Mockito.when(requirementService.page(isNull(), isNull(), isNull(), isNull(),
                eq("REQ-NOPE"), eq(1), eq(1))).thenReturn(page);

        Map<String, Object> result = service.queryByReqCode("REQ-NOPE", "tester", "trace-1");

        assertThat(result).containsEntry("reqCode", "REQ-NOPE").containsEntry("found", false);
        Mockito.verifyNoInteractions(commentMapper);
    }

    @Test
    @DisplayName("按编号精准查询：缺少身份标识时默认拒绝且不触达服务")
    void queryByReqCodeRejectsMissingIdentity() {
        assertThatThrownBy(() -> service.queryByReqCode("REQ-20261224-0001", "", "trace-1"))
                .isInstanceOf(ToolNotAuthorizedException.class)
                .hasMessageContaining("身份");
        Mockito.verifyNoInteractions(requirementService);
    }

}
