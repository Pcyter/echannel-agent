package com.nxch.agent.app.monolith;

import com.mybatisflex.core.paginate.Page;
import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.service.BizException;
import com.nxch.agent.rdmp.service.RequirementService;
import com.nxch.agent.runtime.dto.RdmpDtos.CreateRequirementRequest;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementDetail;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import com.nxch.agent.runtime.dto.RdmpDtos.TransitionRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单体进程内 RDMP 客户端：复用服务层、保持错误口径与调用上下文。
 */
class InProcessRdmpClientTest {

    private RequirementService requirementService;
    private InProcessRdmpClient client;
    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @BeforeEach
    void setUp() {
        TraceContext.clear();
        requirementService = mock(RequirementService.class);
        client = new InProcessRdmpClient(requirementService, validator);
    }

    @AfterEach
    void tearDown() {
        TraceContext.clear();
    }

    private static ReqRequirement requirement(long id, String code, String status, int version) {
        ReqRequirement r = new ReqRequirement();
        r.setId(id);
        r.setReqCode(code);
        r.setTitle("标题");
        r.setDescription("描述");
        r.setType("FEATURE");
        r.setPriority("P1");
        r.setStatus(status);
        r.setReporter("alice");
        r.setReviewer("bob");
        r.setVersion(version);
        return r;
    }

    @Test
    @DisplayName("创建需求：调用服务层、按传入身份设定操作人并映射视图")
    void createUsesServiceLayerWithCallerIdentity() {
        AtomicReference<String> operator = new AtomicReference<>();
        AtomicReference<String> trace = new AtomicReference<>();
        when(requirementService.create(any(), any(), any(), any(), any(), any(), any())).thenAnswer(inv -> {
            operator.set(TraceContext.userIdOr(null));
            trace.set(TraceContext.traceIdOr(null));
            return requirement(10L, "REQ-20261230-0001", "DRAFT", 1);
        });
        TraceContext.set("outer-trace", "outer-task", "outer-user");

        RequirementView view = client.create(new CreateRequirementRequest(
                "标题", "描述", null, "P1", null, "bob", null), "alice");

        assertThat(view.id()).isEqualTo(10L);
        assertThat(view.reqCode()).isEqualTo("REQ-20261230-0001");
        assertThat(view.status()).isEqualTo("DRAFT");
        assertThat(operator.get()).isEqualTo("alice");
        assertThat(trace.get()).isEqualTo("outer-trace");
        assertThat(TraceContext.userIdOr(null)).isEqualTo("outer-user");
        assertThat(TraceContext.taskIdOr(null)).isEqualTo("outer-task");
    }

    @Test
    @DisplayName("参数校验：空标题返回 code=1006 且不调用服务层")
    void createValidatesLikeController() {
        assertThatThrownBy(() -> client.create(new CreateRequirementRequest(
                " ", null, null, null, null, null, null), "alice"))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1006")
                .hasMessageContaining("标题不能为空");
        verifyNoInteractions(requirementService);
    }

    @Test
    @DisplayName("业务错误保留错误码与文案；未预期异常降级为 RDMP code=500")
    void mapsBusinessAndUnexpectedErrors() {
        when(requirementService.transition(eq(5L), eq("approve"), any(), eq(2)))
                .thenThrow(new BizException(1008, "仅审批人可执行"));

        assertThatThrownBy(() -> client.transition(5L,
                new TransitionRequest("approve", "同意", 2), "bob"))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1008 仅审批人可执行 traceId=");

        when(requirementService.create(any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("db down"));
        assertThatThrownBy(() -> client.create(new CreateRequirementRequest(
                "标题", "描述", null, null, null, null, null), "alice"))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=500");
    }

    @Test
    @DisplayName("详情与分页：字典缺失回退 code，分页结果结构一致")
    void detailAndPageMapServiceResults() {
        when(requirementService.get(1L)).thenReturn(requirement(1L, "REQ-1", "REVIEWING", 2));
        when(requirementService.dictMap("REQ_TYPE")).thenReturn(Map.of());
        when(requirementService.page(any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenReturn(new Page<>(List.of(requirement(1L, "REQ-1", "REVIEWING", 2)), 1, 20, 1));

        RequirementDetail detail = client.detail(1L);
        assertThat(detail.requirement().version()).isEqualTo(2);
        assertThat(detail.type().label()).isEqualTo("FEATURE");

        PageResult<RequirementView> page = client.page(null, null, null, "标题", null, 1, 20);
        assertThat(page.total()).isEqualTo(1);
        assertThat(page.page()).isEqualTo(1);
        assertThat(page.size()).isEqualTo(20);
        assertThat(page.records()).extracting(RequirementView::reqCode).containsExactly("REQ-1");
    }

    @Test
    @DisplayName("详情不存在返回 code=1001 业务错误")
    void detailNotFoundKeepsCode() {
        when(requirementService.get(404L)).thenThrow(new BizException(1001, "需求不存在"));
        assertThatThrownBy(() -> client.detail(404L))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1001 需求不存在");
        verify(requirementService, never()).create(any(), any(), any(), any(), any(), any(), any());
    }
}
