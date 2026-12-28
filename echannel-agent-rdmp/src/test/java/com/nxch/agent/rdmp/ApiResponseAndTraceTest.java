package com.nxch.agent.rdmp;

import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.common.trace.TraceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** 响应包装与 Trace 上下文单测（自持实现，ADR-20261213-01）。 */
class ApiResponseAndTraceTest {

    @AfterEach
    void cleanup() {
        TraceContext.clear();
    }

    @Test
    void ok与fail携带traceId() {
        TraceContext.set("t-1", null, "alice");
        ApiResponse<String> ok = ApiResponse.ok("pong");
        assertThat(ok.code()).isZero();
        assertThat(ok.message()).isEqualTo("ok");
        assertThat(ok.data()).isEqualTo("pong");
        assertThat(ok.traceId()).isEqualTo("t-1");

        ApiResponse<Void> fail = ApiResponse.fail(1005, "需求已被他人修改，请刷新后重试");
        assertThat(fail.code()).isEqualTo(1005);
        assertThat(fail.data()).isNull();
        assertThat(fail.traceId()).isEqualTo("t-1");
    }

    @Test
    void 无上下文时回退占位符() {
        assertThat(ApiResponse.ok(null).traceId()).isEqualTo("-");
    }

    @Test
    void userId缺省与透传() {
        assertThat(TraceContext.userIdOr("anonymous")).isEqualTo("anonymous");
        TraceContext.set("t-2", null, "bob");
        assertThat(TraceContext.userIdOr("anonymous")).isEqualTo("bob");
        assertThat(TraceContext.traceIdOr("-")).isEqualTo("t-2");
    }

    @Test
    void clear清理线程上下文() {
        TraceContext.set("t-3", null, "carol");
        TraceContext.clear();
        assertThat(TraceContext.traceId()).isEmpty();
        assertThat(TraceContext.userIdOr("anonymous")).isEqualTo("anonymous");
    }
}
