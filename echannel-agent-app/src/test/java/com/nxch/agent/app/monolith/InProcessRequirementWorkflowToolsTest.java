package com.nxch.agent.app.monolith;

import com.mybatisflex.core.paginate.Page;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.graph.config.RequirementWorkflowToolsProperties;
import com.nxch.agent.graph.workflow.RdmpRequirementWorkflowTools.RdmpBusinessException;
import com.nxch.agent.graph.workflow.RequirementWorkflowTools;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.service.BizException;
import com.nxch.agent.rdmp.service.CommentService;
import com.nxch.agent.rdmp.service.RequirementService;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单体进程内工作流工具：预检/流转/落库复用需求平台服务层并保持错误语义。
 */
class InProcessRequirementWorkflowToolsTest {

    private RequirementService requirementService;
    private CommentService commentService;
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @BeforeEach
    void setUp() {
        TraceContext.clear();
        requirementService = mock(RequirementService.class);
        commentService = mock(CommentService.class);
    }

    @AfterEach
    void tearDown() {
        TraceContext.clear();
    }

    private static RequirementWorkflowToolsProperties props(String afterPersist) {
        return new RequirementWorkflowToolsProperties("inprocess", "http://localhost:8084",
                5000L, "workflow-agent", afterPersist);
    }

    private InProcessRequirementWorkflowTools tools(String afterPersist) {
        return new InProcessRequirementWorkflowTools(requirementService, commentService,
                props(afterPersist), validator);
    }

    private static ReqRequirement requirement(long id, String code, String status, int version) {
        ReqRequirement r = new ReqRequirement();
        r.setId(id);
        r.setReqCode(code);
        r.setTitle("标题");
        r.setStatus(status);
        r.setVersion(version);
        return r;
    }

    @Test
    @DisplayName("历史相似需求：只读分页取标题，异常时返回空列表")
    void findSimilarRequirements() {
        when(requirementService.page(any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new Page<>(List.of(requirement(1L, "REQ-1", "DRAFT", 1)), 1, 5, 1));

        List<String> titles = tools("submit-review").findSimilarRequirements(" 标题 ");
        assertThat(titles).containsExactly("标题");
        verify(requirementService).page(null, null, null, "标题", null, 1, 5);

        when(requirementService.page(any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenThrow(new IllegalStateException("db down"));
        assertThat(tools("submit-review").findSimilarRequirements("标题")).isEmpty();
    }

    @Test
    @DisplayName("既有需求预检：按数字标识或编码定位，未命中返回 null")
    void precheckExistingByIdOrCode() {
        when(requirementService.get(5L)).thenReturn(requirement(5L, "REQ-20261230-0001", "REVIEWING", 2));
        RequirementWorkflowTools.ExistingRequirement byId = tools("submit-review").precheckExisting(
                new RequirementWorkflowTools.PrecheckCommand("5", null, "trace-1", "u1"));
        assertThat(byId.requirementId()).isEqualTo("5");
        assertThat(byId.status()).isEqualTo("REVIEWING");
        assertThat(byId.version()).isEqualTo(2);

        when(requirementService.get(99L)).thenThrow(new BizException(1001, "需求不存在"));
        when(requirementService.page(any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new Page<>(List.of(requirement(6L, "REQ-20261230-0002", "REVIEWING", 3)), 1, 5, 1));
        RequirementWorkflowTools.ExistingRequirement byCode = tools("submit-review").precheckExisting(
                new RequirementWorkflowTools.PrecheckCommand("99", "REQ-20261230-0002", "trace-2", "u1"));
        assertThat(byCode.requirementId()).isEqualTo("6");
        assertThat(byCode.version()).isEqualTo(3);

        when(requirementService.page(any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new Page<>(List.of(), 1, 5, 0));
        assertThat(tools("submit-review").precheckExisting(
                new RequirementWorkflowTools.PrecheckCommand(null, "REQ-NONE", "trace-3", "u1"))).isNull();
    }

    @Test
    @DisplayName("新建落库：写意见并按 after-persist=submit-review 交回评审，操作人兜底")
    void persistRequirementSubmitsReview() {
        AtomicReference<String> operator = new AtomicReference<>();
        when(requirementService.create(any(), any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            operator.set(TraceContext.userIdOr(null));
            return requirement(10L, "REQ-20261230-0003", "DRAFT", 1);
        });
        when(requirementService.transition(eq(10L), eq("submit_review"), any(), eq(1)))
                .thenReturn(requirement(10L, "REQ-20261230-0003", "REVIEWING", 2));

        RequirementWorkflowTools.PersistedRequirement result = tools("submit-review").persistRequirement(
                new RequirementWorkflowTools.PersistCommand("wf-1", "标题", "描述", "P1", null,
                        "同意", "trace-1", null, "reviewer"));

        assertThat(result.requirementId()).isEqualTo("REQ-20261230-0003");
        assertThat(operator.get()).isEqualTo("workflow-agent");
        verify(commentService).create(10L, "同意");
        verify(requirementService).transition(10L, "submit_review", "流程审批通过，转入需求评审", 1);
    }

    @Test
    @DisplayName("after-persist=none 时保持 DRAFT 不流转")
    void persistRequirementNoneKeepsDraft() {
        when(requirementService.create(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(requirement(11L, "REQ-20261230-0004", "DRAFT", 1));

        tools("none").persistRequirement(new RequirementWorkflowTools.PersistCommand(
                "wf-2", "标题", "描述", "P1", null, null, "trace-2", "u1", "reviewer"));

        verify(requirementService, never()).transition(anyLong(), any(), any(), any());
    }

    @Test
    @DisplayName("既有需求流转成功与业务错误码透传")
    void transitionExistingKeepsBusinessError() {
        when(requirementService.transition(5L, "reject", "原因", 2))
                .thenReturn(requirement(5L, "REQ-1", "REJECTED", 3));
        RequirementWorkflowTools.TransitionResult result = tools("submit-review").transitionExisting(
                new RequirementWorkflowTools.TransitionCommand("wf-3", "5", "REQ-1", "reject", "原因",
                        2, "trace-3", "reviewer"));
        assertThat(result.status()).isEqualTo("REJECTED");
        assertThat(result.version()).isEqualTo(3);

        when(requirementService.transition(6L, "approve", null, 1))
                .thenThrow(new BizException(1008, "仅审批人可执行"));
        assertThatThrownBy(() -> tools("submit-review").transitionExisting(
                new RequirementWorkflowTools.TransitionCommand("wf-4", "6", "REQ-2", "approve", null,
                        1, "trace-4", "intruder")))
                .isInstanceOf(RdmpBusinessException.class)
                .hasMessageContaining("仅审批人可执行")
                .extracting(e -> ((RdmpBusinessException) e).code())
                .isEqualTo(1008);
    }

    @Test
    @DisplayName("落库参数不合法在调用服务层前返回 code=1006")
    void persistValidatesBeforeServiceCall() {
        assertThatThrownBy(() -> tools("submit-review").persistRequirement(
                new RequirementWorkflowTools.PersistCommand("wf-5", " ", "描述", null, null,
                        null, "trace-5", "u1", "reviewer")))
                .isInstanceOf(RdmpBusinessException.class)
                .hasMessageContaining("标题不能为空")
                .extracting(e -> ((RdmpBusinessException) e).code())
                .isEqualTo(1006);
        verify(requirementService, never()).create(any(), any(), any(), any(), any(), any(), any());
    }
}
