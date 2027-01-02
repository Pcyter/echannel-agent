package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.runtime.dto.RdmpDtos;
import com.nxch.agent.runtime.rdmp.RequirementReviewFlow.Outcome;
import com.nxch.agent.runtime.rdmp.RequirementReviewFlow.Status;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;

/** 5.1/5.2：一次请求内完成流转；非 REVIEWING 不流转；版本过期只读刷新后待确认。 */
class RequirementReviewFlowTest {

    private final ToolContext context = new ToolContext(
            "u1", "nxch", List.of("operator"), "test", "s1", "task-1", "trace-1");

    private static ResolvedReference reviewing(long id, String code) {
        return new ResolvedReference(id, code, "REVIEWING", 3, "resolved");
    }

    @Test
    void approveExecutesTransitionInOnePass() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.transition(Mockito.eq(8L), any(), anyString()))
                .thenReturn(new RdmpDtos.RequirementView(8L, "REQ-20261223-0001", "登录失败重试",
                        null, "FEATURE", "P2", "SCHEDULED", "alice", "anonymous", null, null, null,
                        4, "anonymous", "anonymous", LocalDateTime.of(2026, 12, 23, 10, 0), LocalDateTime.of(2026, 12, 23, 10, 0)));
        RequirementReviewFlow flow = new RequirementReviewFlow(client,
                new ToolRegistry(List.of(new RequirementApproveTool(client))));

        Outcome outcome = flow.execute(true, reviewing(8L, "REQ-20261223-0001"), null, context);

        assertThat(outcome.executed()).isTrue();
        assertThat(outcome.summary()).contains("已审批需求");
        Mockito.verify(client, Mockito.times(1)).transition(Mockito.eq(8L), argThat(t ->
                t.version() == 3 && "approve".equals(t.action())), anyString());
    }

    @Test
    void nonReviewingTargetIsNotTransitioned() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        RequirementApproveTool approveTool = new RequirementApproveTool(client);
        RequirementReviewFlow flow = new RequirementReviewFlow(client,
                new ToolRegistry(List.of(approveTool)));
        ResolvedReference scheduled = new ResolvedReference(8L, "REQ-20261223-0001", "SCHEDULED", 4, "resolved");

        Outcome outcome = flow.execute(true, scheduled, null, context);

        assertThat(outcome.status()).isEqualTo(Status.NOT_REVIEWING);
        Mockito.verifyNoInteractions(client);
    }

    @Test
    void rejectWithoutRemarkIsRejectedWithoutUpstream() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        RequirementRejectTool rejectTool = new RequirementRejectTool(client);
        RequirementReviewFlow flow = new RequirementReviewFlow(client,
                new ToolRegistry(List.of(rejectTool)));

        Outcome outcome = flow.execute(false, reviewing(8L, "REQ-20261223-0001"), " ", context);

        assertThat(outcome.status()).isEqualTo(Status.MISSING_REMARK);
        Mockito.verifyNoInteractions(client);
    }

    @Test
    void versionConflictRefreshesTargetAndWaitsForConfirmation() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.transition(Mockito.eq(8L), any(), anyString()))
                .thenThrow(new RuntimeException("RDMP code=1005 message=需求已被他人修改"));
        // 刷新：详情返回最新 version=5、仍 REVIEWING
        Mockito.when(client.detail(8L)).thenReturn(new RdmpDtos.RequirementDetail(
                new RdmpDtos.RequirementView(8L, "REQ-20261223-0001", "登录失败重试",
                        null, "FEATURE", "P2", "REVIEWING", "alice", "anonymous", null, null, null,
                        5, "anonymous", "anonymous", LocalDateTime.of(2026, 12, 23, 10, 0), LocalDateTime.of(2026, 12, 23, 10, 0)), null, null, null));
        RequirementReviewFlow flow = new RequirementReviewFlow(client,
                new ToolRegistry(List.of(new RequirementApproveTool(client))));

        Outcome outcome = flow.execute(true, reviewing(8L, "REQ-20261223-0001"), null, context);

        assertThat(outcome.status()).isEqualTo(Status.VERSION_CONFLICT);
        assertThat(outcome.target().version()).isEqualTo(5);
        // 上游只被调用一次写 + 一次只读刷新
        Mockito.verify(client, Mockito.times(1)).transition(Mockito.eq(8L), any(), anyString());
        Mockito.verify(client, Mockito.times(1)).detail(8L);
    }

    @Test
    void serviceAuthFailureIsFailedWithCodeAndNoFollowUpWrite() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.transition(Mockito.eq(8L), any(), anyString()))
                .thenThrow(new com.nxch.agent.core.tool.ToolException("rdmp_requirement_approve",
                        "RDMP code=1013 请先登录 traceId=tr-auth-9"));
        RequirementReviewFlow flow = new RequirementReviewFlow(client,
                new ToolRegistry(List.of(new RequirementApproveTool(client))));

        Outcome outcome = flow.execute(true, reviewing(8L, "REQ-20261223-0001"), null, context);

        assertThat(outcome.status()).isEqualTo(Status.FAILED);
        assertThat(outcome.error()).contains("RDMP code=1013");
        Mockito.verify(client, Mockito.times(1)).transition(Mockito.eq(8L), any(), anyString());
        Mockito.verify(client, Mockito.never()).detail(Mockito.anyLong());
    }

    @Test
    void upstreamBusinessErrorSurfacesAsFailed() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.transition(Mockito.eq(8L), any(), anyString()))
                .thenThrow(new RuntimeException("RDMP code=1008 message=当前操作人不是审批人"));
        RequirementReviewFlow flow = new RequirementReviewFlow(client,
                new ToolRegistry(List.of(new RequirementApproveTool(client))));

        Outcome outcome = flow.execute(true, reviewing(8L, "REQ-20261223-0001"), null, context);

        assertThat(outcome.status()).isEqualTo(Status.FAILED);
        assertThat(outcome.error()).contains("1008");
    }
}
