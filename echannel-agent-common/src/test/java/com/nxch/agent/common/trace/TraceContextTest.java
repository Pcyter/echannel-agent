package com.nxch.agent.common.trace;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 链路上下文单测：确认 ThreadLocal 与 MDC 同步写入、清理后均不残留。
 */
class TraceContextTest {

    @AfterEach
    void reset() {
        TraceContext.clear();
    }

    @Test
    @DisplayName("set 后 ThreadLocal 与 MDC 同时可取到 traceId")
    void setWritesBothThreadLocalAndMdc() {
        TraceContext.set("trace-abc", "task-1", "alice");

        assertThat(TraceContext.traceId()).contains("trace-abc");
        assertThat(TraceContext.taskId()).contains("task-1");
        assertThat(TraceContext.userId()).contains("alice");
        assertThat(MDC.get("traceId")).isEqualTo("trace-abc");
    }

    @Test
    @DisplayName("traceId 为空时清掉 MDC，避免线程复用串号")
    void blankTraceIdClearsMdc() {
        TraceContext.set("trace-1", null, null);
        assertThat(MDC.get("traceId")).isEqualTo("trace-1");

        TraceContext.set("  ", "task-2", "bob");

        assertThat(MDC.get("traceId")).isNull();
        assertThat(TraceContext.traceIdOr("-")).isEqualTo("  ");
        assertThat(TraceContext.taskId()).contains("task-2");
        assertThat(TraceContext.userId()).contains("bob");
    }

    @Test
    @DisplayName("clear 后 ThreadLocal 与 MDC 均为空")
    void clearRemovesEverything() {
        TraceContext.set("trace-2", "task-2", "carol");

        TraceContext.clear();

        assertThat(TraceContext.traceId()).isEmpty();
        assertThat(TraceContext.taskId()).isEmpty();
        assertThat(TraceContext.userId()).isEmpty();
        assertThat(MDC.get("traceId")).isNull();
    }

    @Test
    @DisplayName("xxxOr 在缺值时回落调用方给的默认值")
    void orFallbacks() {
        assertThat(TraceContext.traceIdOr("-")).isEqualTo("-");
        assertThat(TraceContext.taskIdOr("none")).isEqualTo("none");
        assertThat(TraceContext.userIdOr("anonymous")).isEqualTo("anonymous");
    }
}
