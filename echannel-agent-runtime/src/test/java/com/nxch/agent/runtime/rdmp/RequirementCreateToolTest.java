package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolResult;
import com.nxch.agent.runtime.dialogue.UserFacingText;
import com.nxch.agent.runtime.dto.RdmpDtos.CreateRequirementRequest;
import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

class RequirementCreateToolTest {

    private final RdmpClient client = Mockito.mock(RdmpClient.class);
    private final RequirementCreateTool tool = new RequirementCreateTool(client);
    private final ToolContext ctx = new ToolContext("op1", "nxch", List.of("operator"),
            "local", "s1", "t1", "trace-1");

    private static RequirementView view(long id, String reqCode, String title, String status) {
        return view(id, reqCode, title, status, LocalDateTime.of(2026, 1, 1, 0, 0));
    }

    private static RequirementView view(long id, String reqCode, String title, String status, LocalDateTime createdAt) {
        return new RequirementView(id, reqCode, title, null, null, null, status, null,
                "op1", "op1", null, null, 1, "op1", "op1", createdAt, createdAt);
    }

    @Test
    void duplicateTitleReturnsExistingWithoutUpstreamWrite() {
        Mockito.when(client.page(any(), any(), any(), anyString(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(1L, 1, 20,
                        List.of(view(42L, "REQ-20260101-0001", "登录失败重试", "DRAFT",
                                LocalDateTime.now()))));

        ToolResult result = tool.invoke(new RequirementCreateTool.Input(
                "登录失败重试", "登录失败重试场景描述", null, null, null, null, null), ctx);

        Map<String, Object> data = (Map<String, Object>) result.data();
        assertThat(data).containsEntry("duplicate", true)
                .containsEntry("id", 42L).containsEntry("reqCode", "REQ-20260101-0001");
        Mockito.verify(client, Mockito.never()).create(any(CreateRequirementRequest.class), anyString());
    }

    @Test
    void normalizedTitleVariantsShareTheSameKey() {
        assertThat(RequirementCreateTool.normalizeTitle("  登录失败重试  "))
                .isEqualTo(RequirementCreateTool.normalizeTitle("登录失败重试。"));
        assertThat(RequirementCreateTool.normalizeTitle("登录失败重试，"))
                .isEqualTo(RequirementCreateTool.normalizeTitle("登录失败重试"));
        assertThat(RequirementCreateTool.normalizeTitle("ＬＯＧＩＮ 修复"))
                .isEqualTo(RequirementCreateTool.normalizeTitle("login 修复"));
    }

    @Test
    void noMatchFallsThroughToCreate() {
        Mockito.when(client.page(any(), any(), any(), anyString(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(0L, 1, 20, List.of()));
        Mockito.when(client.create(any(CreateRequirementRequest.class), anyString()))
                .thenReturn(view(43L, "REQ-20260101-0002", "全新需求标题", "DRAFT"));

        ToolResult result = tool.invoke(new RequirementCreateTool.Input(
                "全新需求标题", "全新需求场景描述", null, null, null, null, null), ctx);

        Map<String, Object> data = (Map<String, Object>) result.data();
        assertThat(data).containsEntry("reqCode", "REQ-20260101-0002").doesNotContainKey("duplicate");
        Mockito.verify(client, Mockito.times(1)).create(any(CreateRequirementRequest.class), anyString());
    }

    @Test
    void historicalSameTitleDoesNotBlockNewCreate() {
        Mockito.when(client.page(any(), any(), any(), anyString(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(1L, 1, 20,
                        List.of(view(42L, "REQ-20260101-0001", "登录失败重试", "DRAFT",
                                LocalDateTime.of(2026, 1, 1, 10, 0)))));
        Mockito.when(client.create(any(CreateRequirementRequest.class), anyString()))
                .thenReturn(view(43L, "REQ-20260101-0002", "登录失败重试", "DRAFT", LocalDateTime.of(2026, 1, 1, 10, 5)));

        ToolResult result = tool.invoke(new RequirementCreateTool.Input(
                "登录失败重试", "登录失败重试场景描述", null, null, null, null, null), ctx);

        Map<String, Object> data = (Map<String, Object>) result.data();
        assertThat(data).containsEntry("reqCode", "REQ-20260101-0002").doesNotContainKey("duplicate");
        Mockito.verify(client, Mockito.times(1)).create(any(CreateRequirementRequest.class), anyString());
    }

    @Test
    void recentSameSessionTitleIsDeduplicated() {
        LocalDateTime recent = LocalDateTime.now().minusMinutes(1);
        Mockito.when(client.page(any(), any(), any(), anyString(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(1L, 1, 20,
                        List.of(view(42L, "REQ-20260101-0001", "登录失败重试", "DRAFT", recent))));

        ToolResult result = tool.invoke(new RequirementCreateTool.Input(
                "登录失败重试", "登录失败重试场景描述", null, null, null, null, null), ctx);

        Map<String, Object> data = (Map<String, Object>) result.data();
        assertThat(data).containsEntry("duplicate", true).containsEntry("id", 42L);
        Mockito.verify(client, Mockito.never()).create(any(CreateRequirementRequest.class), anyString());
    }

    @Test
    void secondCreateInSameSessionReusesFirstResult() {
        LocalDateTime recent = LocalDateTime.now();
        Mockito.when(client.page(any(), any(), any(), anyString(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(0L, 1, 20, List.of()));
        Mockito.when(client.create(any(CreateRequirementRequest.class), anyString()))
                .thenReturn(view(43L, "REQ-20260101-0002", "全新需求标题", "DRAFT", recent));

        RequirementCreateTool.Input input = new RequirementCreateTool.Input(
                "全新需求标题", "全新需求场景描述", null, null, null, null, null);
        tool.invoke(input, ctx);
        ToolResult second = tool.invoke(input, ctx);

        Map<String, Object> data = (Map<String, Object>) second.data();
        assertThat(data).containsEntry("duplicate", true).containsEntry("id", 43L);
        Mockito.verify(client, Mockito.times(1)).create(any(CreateRequirementRequest.class), anyString());
    }

    @Test
    void blankDescriptionFallsBackToTitleWithoutRejectingCreate() {
        Mockito.when(client.page(any(), any(), any(), anyString(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(0L, 1, 20, List.of()));
        Mockito.when(client.create(any(CreateRequirementRequest.class), anyString()))
                .thenReturn(view(43L, "REQ-20260101-0002", "引进OCR签证识别，实现线上预售功能", "DRAFT"));

        tool.invoke(new RequirementCreateTool.Input(
                "引进OCR签证识别，实现线上预售功能", null, null, null, null, null, null), ctx);

        ArgumentCaptor<CreateRequirementRequest> captor =
                ArgumentCaptor.forClass(CreateRequirementRequest.class);
        Mockito.verify(client).create(captor.capture(), anyString());
        assertThat(captor.getValue().title()).isEqualTo("引进OCR签证识别，实现线上预售功能");
        assertThat(captor.getValue().description()).isNotBlank();
    }

    @Test
    void reviewerDefaultsToCurrentOperatorWhenNotSpecified() {
        Mockito.when(client.page(any(), any(), any(), anyString(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(0L, 1, 20, List.of()));
        Mockito.when(client.create(any(CreateRequirementRequest.class), anyString()))
                .thenReturn(view(43L, "REQ-20260101-0002", "全新需求标题", "DRAFT"));

        tool.invoke(new RequirementCreateTool.Input(
                "全新需求标题", "全新需求场景描述", null, null, null, null, null), ctx);

        ArgumentCaptor<CreateRequirementRequest> captor =
                ArgumentCaptor.forClass(CreateRequirementRequest.class);
        Mockito.verify(client).create(captor.capture(), anyString());
        assertThat(captor.getValue().reviewer()).isEqualTo("op1");
    }

    @Test
    void createForwardsCurrentUserIdAsOperator() {
        Mockito.when(client.page(any(), any(), any(), anyString(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(0L, 1, 20, List.of()));
        Mockito.when(client.create(any(CreateRequirementRequest.class), Mockito.eq("op1")))
                .thenReturn(view(43L, "REQ-20260101-0002", "全新需求标题", "DRAFT"));

        tool.invoke(new RequirementCreateTool.Input(
                "全新需求标题", "全新需求场景描述", null, null, null, null, null), ctx);

        Mockito.verify(client).create(any(CreateRequirementRequest.class), Mockito.eq("op1"));
    }

    @Test
    void serviceAuthFailureOnCreatePropagatesAndIsClassifiedAsAuthNotNotFound() {
        Mockito.when(client.page(any(), any(), any(), anyString(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(0L, 1, 20, List.of()));
        Mockito.when(client.create(any(CreateRequirementRequest.class), anyString()))
                .thenThrow(new ToolException("rdmp_requirement_create",
                        "RDMP code=1013 请先登录 traceId=tr-create-auth"));

        assertThatThrownBy(() -> tool.invoke(new RequirementCreateTool.Input(
                "全新需求标题", "全新需求场景描述", null, null, null, null, null), ctx))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1013");

        String userText = UserFacingText.reason("RDMP code=1013 请先登录", "tr-create-auth");
        assertThat(userText)
                .contains("Agent 服务尚未获得需求平台访问授权", "追踪号：tr-create-auth")
                .doesNotContain("查不到", "需求不存在");
    }

    @Test
    void explicitReviewerIsNotOverwritten() {
        Mockito.when(client.page(any(), any(), any(), anyString(), any(), Mockito.anyInt(), Mockito.anyInt()))
                .thenReturn(new PageResult<>(0L, 1, 20, List.of()));
        Mockito.when(client.create(any(CreateRequirementRequest.class), anyString()))
                .thenReturn(view(44L, "REQ-20260101-0003", "全新需求标题", "DRAFT"));

        tool.invoke(new RequirementCreateTool.Input(
                "全新需求标题", "全新需求场景描述", null, null, null, "reviewer-x", null), ctx);

        ArgumentCaptor<CreateRequirementRequest> captor =
                ArgumentCaptor.forClass(CreateRequirementRequest.class);
        Mockito.verify(client).create(captor.capture(), anyString());
        assertThat(captor.getValue().reviewer()).isEqualTo("reviewer-x");
    }
}
