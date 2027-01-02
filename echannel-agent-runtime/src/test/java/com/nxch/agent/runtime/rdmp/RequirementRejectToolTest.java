package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.runtime.dto.RdmpDtos;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolResult;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;

/** 驳回工具：缺意见不流转、带意见流转到 REJECTED、version 缺省走详情。 */
class RequirementRejectToolTest {

    private final ToolContext context = new ToolContext(
            "u1", "nxch", List.of("operator"), "test", "s1", "task-1", "trace-1");

    private static RequirementView view(String status, int version) {
        return new RequirementView(8L, "REQ-20261223-0001", "登录失败重试", null, "FEATURE", "P2", status,
                "alice", "anonymous", null, null, null, version, "anonymous", "anonymous", LocalDateTime.of(2026, 12, 23, 10, 0), LocalDateTime.of(2026, 12, 23, 10, 0));
    }

    @Test
    void blankRemarkThrowsChineseMessageWithoutUpstreamCall() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        RequirementRejectTool tool = new RequirementRejectTool(client);

        assertThatThrownBy(() -> tool.invoke(new RequirementRejectTool.Input(8L, null, "  ", 1), context))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("驳回需求必须填写评审意见");
        assertThatThrownBy(() -> tool.invoke(new RequirementRejectTool.Input(8L, null, null, 1), context))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("评审意见");
        Mockito.verify(client, Mockito.never()).transition(anyLong(), any(), anyString());
        Mockito.verifyNoInteractions(client);
    }

    @Test
    void missingIdThrowsWithoutUpstreamCall() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        RequirementRejectTool tool = new RequirementRejectTool(client);

        assertThatThrownBy(() -> tool.invoke(new RequirementRejectTool.Input(null, null, "需求不明确", 1), context))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("id 必填");
        Mockito.verifyNoInteractions(client);
    }

    @Test
    void rejectWithRemarkTransitionsToRejected() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.transition(Mockito.eq(8L), any(), anyString()))
                .thenReturn(view("REJECTED", 2));
        RequirementRejectTool tool = new RequirementRejectTool(client);

        ToolResult result = tool.invoke(
                new RequirementRejectTool.Input(8L, "REQ-20261223-0001", " 需求描述不完整，缺少验收标准 ", 1), context);

        assertThat(result.summary()).contains("已驳回需求 REQ-20261223-0001", "→REJECTED", "驳回意见：需求描述不完整，缺少验收标准");
        Assertions.assertInstanceOf(ToolResult.class, result);
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) result.data();
        assertThat(data).containsEntry("status", "REJECTED").containsEntry("reqCode", "REQ-20261223-0001");
        Mockito.verify(client).transition(Mockito.eq(8L), Mockito.argThat(t ->
                "reject".equals(t.action()) && t.remark().contains("缺少验收标准")), anyString());
    }

    @Test
    void serviceAuthFailureOnTransitionPropagatesAs1013() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.transition(Mockito.eq(8L), any(), Mockito.eq("u1")))
                .thenThrow(new ToolException("rdmp_requirement_reject",
                        "RDMP code=1013 请先登录 traceId=tr-reject-auth"));
        RequirementRejectTool tool = new RequirementRejectTool(client);

        assertThatThrownBy(() -> tool.invoke(
                new RequirementRejectTool.Input(8L, null, "范围不清晰", 1), context))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1013");
    }

    @Test
    void missingVersionFallsBackToDetailLookup() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.detail(8L)).thenReturn(new RdmpDtos.RequirementDetail(
                view("REVIEWING", 3), null, null, null));
        Mockito.when(client.transition(Mockito.eq(8L), any(), anyString()))
                .thenReturn(view("REJECTED", 4));
        RequirementRejectTool tool = new RequirementRejectTool(client);

        ToolResult result = tool.invoke(
                new RequirementRejectTool.Input(8L, null, "范围不清晰", null), context);

        assertThat(result.summary()).contains("REVIEWING→REJECTED");
        Mockito.verify(client).detail(8L);
        Mockito.verify(client).transition(Mockito.eq(8L), Mockito.argThat(t -> t.version() == 3), anyString());
    }
}
