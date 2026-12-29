package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 查询工具按需求编号精确命中：避免编号存在却以标题关键词查询得到 0 条。
 */
class RequirementQueryToolTest {

    private static final String CODE = "REQ-20261229-0002";

    private final RdmpClient client = mock(RdmpClient.class);
    private final RequirementQueryTool tool = new RequirementQueryTool(client);
    private final ToolContext context = new ToolContext("user-1", "nxch", List.of(),
            "local", "session-1", "task-1", "trace-1");

    private PageResult<RequirementView> oneRecord() {
        RequirementView view = new RequirementView(1L, CODE, "四季度安全考试系统改造",
                "描述", "需求", "P2", "REVIEWING", "owner", "reporter", "reviewer",
                null, null, 2, "web-console", "web-console", null, null);
        return new PageResult<>(1, 1, 20, List.of(view));
    }

    @Test
    @DisplayName("传入 reqCode 时按编号精确查询，不与标题关键词叠加")
    void queriesByReqCodeExactly() {
        when(client.page(isNull(), isNull(), isNull(), isNull(), eq(CODE), eq(1), eq(20)))
                .thenReturn(oneRecord());

        var result = tool.invoke(new RequirementQueryTool.Input(null, null, null, null, CODE, 1, 20), context);

        assertThat(result.summary()).contains("查询到需求共 1 条");
        verify(client).page(isNull(), isNull(), isNull(), isNull(), eq(CODE), eq(1), eq(20));
    }

    @Test
    @DisplayName("需求编号误传进 keyword 时自动转为按编号精确查询")
    void routesCodeInKeywordToExactQuery() {
        when(client.page(isNull(), isNull(), isNull(), isNull(), eq(CODE), eq(1), eq(20)))
                .thenReturn(oneRecord());

        tool.invoke(new RequirementQueryTool.Input(null, null, null, "请查 " + CODE, null, 1, 20), context);

        verify(client).page(isNull(), isNull(), isNull(), isNull(), eq(CODE), eq(1), eq(20));
    }

    @Test
    @DisplayName("普通标题关键词仍按标题模糊匹配")
    void keepsTitleKeywordBehavior() {
        when(client.page(isNull(), isNull(), isNull(), eq("安全考试"), eq(1), eq(20)))
                .thenReturn(oneRecord());

        tool.invoke(new RequirementQueryTool.Input(null, null, null, "安全考试", null, 1, 20), context);

        verify(client).page(isNull(), isNull(), isNull(), eq("安全考试"), eq(1), eq(20));
    }
}
