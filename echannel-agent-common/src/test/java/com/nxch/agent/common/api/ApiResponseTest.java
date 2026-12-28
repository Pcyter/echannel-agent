package com.nxch.agent.common.api;

import com.nxch.agent.common.trace.TraceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 统一信封与分页单测：覆盖各重载的 traceId 取值与回落规则。
 */
class ApiResponseTest {

    @AfterEach
    void reset() {
        TraceContext.clear();
    }

    @Test
    @DisplayName("ok(data) 取当前链路的 traceId")
    void okUsesCurrentTrace() {
        TraceContext.set("trace-1", null, null);

        ApiResponse<String> response = ApiResponse.ok("data");

        assertThat(response.code()).isZero();
        assertThat(response.message()).isEqualTo("ok");
        assertThat(response.data()).isEqualTo("data");
        assertThat(response.traceId()).isEqualTo("trace-1");
    }

    @Test
    @DisplayName("无链路时 traceId 回落到 -")
    void okFallsBackToDash() {
        assertThat(ApiResponse.ok("data").traceId()).isEqualTo("-");
        assertThat(ApiResponse.ok().traceId()).isEqualTo("-");
        assertThat(ApiResponse.ok().data()).isNull();
        assertThat(ApiResponse.fail(1001, "需求不存在").traceId()).isEqualTo("-");
    }

    @Test
    @DisplayName("显式 traceId 优先于链路上下文")
    void explicitTraceIdWins() {
        TraceContext.set("trace-mdc", null, null);

        assertThat(ApiResponse.ok("data", "trace-header").traceId()).isEqualTo("trace-header");
        assertThat(ApiResponse.fail(1011, "只读查询", "trace-header").traceId()).isEqualTo("trace-header");
    }

    @Test
    @DisplayName("显式 traceId 为空时回落链路上下文，链路也没有则回落 -")
    void blankExplicitTraceIdFallsBack() {
        TraceContext.set("trace-mdc", null, null);
        assertThat(ApiResponse.ok("data", "  ").traceId()).isEqualTo("trace-mdc");
        assertThat(ApiResponse.fail(400, "参数非法", null).traceId()).isEqualTo("trace-mdc");

        TraceContext.clear();
        assertThat(ApiResponse.ok("data", null).traceId()).isEqualTo("-");
    }

    @Test
    @DisplayName("fail 的 code 与 message 原样透出，data 为 null")
    void failCarriesCode() {
        ApiResponse<Object> response = ApiResponse.fail(1005, "版本冲突");

        assertThat(response.code()).isEqualTo(1005);
        assertThat(response.message()).isEqualTo("版本冲突");
        assertThat(response.data()).isNull();
    }

    @Test
    @DisplayName("分页结果按 total/page/size/records 组装")
    void pageResultShape() {
        PageResult<String> page = new PageResult<>(2L, 1, 20, List.of("a", "b"));

        assertThat(page.total()).isEqualTo(2L);
        assertThat(page.page()).isEqualTo(1);
        assertThat(page.size()).isEqualTo(20);
        assertThat(page.records()).containsExactly("a", "b");
    }
}
