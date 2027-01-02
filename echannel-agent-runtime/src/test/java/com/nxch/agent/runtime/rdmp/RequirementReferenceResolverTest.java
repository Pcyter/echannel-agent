package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementDetail;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import com.nxch.agent.runtime.rdmp.RequirementReferenceResolver.Result;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;

/** 三种结果 + 冲突 + 无目标：编码与数字标识统一为 ResolvedReference。 */
class RequirementReferenceResolverTest {

    private static RequirementView view(long id, String code, String status, int version) {
        return new RequirementView(id, code, "登录失败重试", null, "FEATURE", "P2", status,
                "alice", "anonymous", null, null, null, version, "anonymous", "anonymous", LocalDateTime.of(2026, 12, 23, 10, 0), LocalDateTime.of(2026, 12, 23, 10, 0));
    }

    /** 按编码查询 mock：7 参 page 中 reqCode 参数。 */
    private static RdmpClient codeClient(Object... behavior) {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        if (behavior.length == 0) {
            Mockito.when(client.page(isNull(), isNull(), isNull(), isNull(), anyString(), Mockito.eq(1), Mockito.eq(20)))
                    .thenReturn(new PageResult<>(1L, 1, 20, List.of(view(8L, "REQ-20261223-0001", "REVIEWING", 3))));
            Mockito.when(client.detail(8L)).thenReturn(new RequirementDetail(
                    view(8L, "REQ-20261223-0001", "REVIEWING", 3), null, null, null));
        }
        return client;
    }

    private static RdmpClient clientReturning(List<RequirementView> views) {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(isNull(), isNull(), isNull(), isNull(), anyString(), Mockito.eq(1), Mockito.eq(20)))
                .thenReturn(new PageResult<>((long) views.size(), 1, 20, views));
        return client;
    }

    @Test
    void codeInCurrentInputResolvesWithStatusAndVersion() {
        RdmpClient client = codeClient();
        Result result = new RequirementReferenceResolver(client)
                .resolve("做审批 REQ-20261223-0001", List.of(), List.of());

        assertThat(result).isInstanceOf(RequirementReferenceResolver.Resolved.class);
        RequirementReferenceResolver.Resolved resolved = (RequirementReferenceResolver.Resolved) result;
        assertThat(resolved.reference().id()).isEqualTo(8L);
        assertThat(resolved.reference().reqCode()).isEqualTo("REQ-20261223-0001");
        assertThat(resolved.reference().status()).isEqualTo("REVIEWING");
        assertThat(resolved.reference().version()).isEqualTo(3);
        assertThat(resolved.reference().source()).isEqualTo("resolved");
    }

    @Test
    void codeFromHistoryMessagesIsUsedWhenCurrentInputHasNone() {
        RdmpClient client = codeClient();
        Result result = new RequirementReferenceResolver(client)
                .resolve("把刚才那条驳回", List.of("做审批 REQ-20261223-0001", "还有别的吗"), List.of());

        assertThat(result).isInstanceOf(RequirementReferenceResolver.Resolved.class);
    }

    @Test
    void codeNotFoundGivesNotFoundInsteadOfAskingAgain() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(isNull(), isNull(), isNull(), isNull(), anyString(), anyInt(), anyInt()))
                .thenReturn(new PageResult<>(0L, 1, 20, List.of()));

        Result result = new RequirementReferenceResolver(client)
                .resolve("REQ-20261225-0003", List.of(), List.of());

        assertThat(result).isInstanceOf(RequirementReferenceResolver.NotFound.class);
        assertThat(((RequirementReferenceResolver.NotFound) result).reqCode()).isEqualTo("REQ-20261225-0003");
    }

    @Test
    void multipleCandidatesGiveAmbiguousCappedAtFive() {
        List<RequirementView> views = List.of(
                view(1L, "REQ-20261223-0001", "REVIEWING", 1),
                view(2L, "REQ-20261223-0001", "REVIEWING", 2),
                view(3L, "REQ-20261223-0001", "REVIEWING", 1),
                view(4L, "REQ-20261223-0001", "REVIEWING", 1),
                view(5L, "REQ-20261223-0001", "REVIEWING", 1),
                view(6L, "REQ-20261223-0001", "REVIEWING", 1));
        Result result = new RequirementReferenceResolver(clientReturning(views))
                .resolve("REQ-20261223-0001", List.of(), List.of());

        assertThat(result).isInstanceOf(RequirementReferenceResolver.Ambiguous.class);
        assertThat(((RequirementReferenceResolver.Ambiguous) result).candidates()).hasSize(5);
    }

    @Test
    void conflictingCodeAndBareIdGivesConflict() {
        RdmpClient client = codeClient(); // 编码命中 id=8，与数字 99 冲突
        Result result = new RequirementReferenceResolver(client)
                .resolve("审批 id 是 99 的 REQ-20261223-0001", List.of(), List.of());

        assertThat(result).isInstanceOf(RequirementReferenceResolver.Conflict.class);
    }

    @Test
    void bareIdOnlyResolvesThroughDetail() {
        RdmpClient client = codeClient();
        Mockito.when(client.detail(8L)).thenReturn(new RequirementDetail(
                view(8L, "REQ-20261223-0001", "REVIEWING", 3), null, null, null));

        Result result = new RequirementReferenceResolver(client)
                .resolve("需求编号是 8 的那个", List.of(), List.of());

        assertThat(result).isInstanceOf(RequirementReferenceResolver.Resolved.class);
    }

    @Test
    void noCodeNoIdGivesNoTarget() {
        Result result = new RequirementReferenceResolver(codeClient())
                .resolve("帮我看看最近的需求", List.of(), List.of());

        assertThat(result).isInstanceOf(RequirementReferenceResolver.NoTarget.class);
    }

    @Test
    void caseInsensitiveCodeIsNormalized() {
        RdmpClient client = codeClient();
        Result result = new RequirementReferenceResolver(client)
                .resolve("审批 req-20261223-0001", List.of(), List.of());

        assertThat(result).isInstanceOf(RequirementReferenceResolver.Resolved.class);
    }

    @Test
    void serviceAuthFailureOnCodeQueryPropagatesInsteadOfNotFound() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(any(), any(), any(), any(), anyString(), anyInt(), anyInt()))
                .thenThrow(new ToolException("rdmp_requirement_query",
                        "RDMP code=1013 请先登录 traceId=tr-auth-1"));

        assertThatThrownBy(() -> new RequirementReferenceResolver(client)
                .resolve("REQ-20261223-0001", List.of(), List.of()))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1013");
    }

    @Test
    void serviceAuthFailureOnBareIdDetailPropagatesInsteadOfNotFound() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.detail(8L))
                .thenThrow(new ToolException("rdmp_requirement_approve",
                        "RDMP code=1016 无权限访问该资源 traceId=tr-auth-2"));

        assertThatThrownBy(() -> new RequirementReferenceResolver(client)
                .resolve("需求编号是 8 的那个", List.of(), List.of()))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("RDMP code=1016");
    }

    @Test
    void upstreamFailureOnCodeQueryIsNotFoundNotCrash() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.page(any(), any(), any(), any(), anyString(), anyInt(), anyInt()))
                .thenThrow(new RuntimeException("connect timed out"));

        Result result = new RequirementReferenceResolver(client)
                .resolve("REQ-20261223-0001", List.of(), List.of());

        assertThat(result).isInstanceOf(RequirementReferenceResolver.NotFound.class);
    }
}
