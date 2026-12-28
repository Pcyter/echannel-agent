package com.nxch.agent.core.a2a;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A2A 异常分类：超时、不可达与不可用可区分，非 200 状态码可透出。
 */
class A2aTransportExceptionTest {

    @Test
    @DisplayName("默认构造分类为不可用且无状态码；显式分类与状态码可读")
    void carriesKindAndStatusCode() {
        A2aTransportException legacy = new A2aTransportException("老消息");
        assertThat(legacy.getMessage()).isEqualTo("老消息");
        assertThat(legacy.kind()).isEqualTo(A2aTransportException.Kind.UNAVAILABLE);
        assertThat(legacy.statusCode()).isZero();

        A2aTransportException timeout = new A2aTransportException("超时",
                A2aTransportException.Kind.TIMEOUT);
        assertThat(timeout.kind()).isEqualTo(A2aTransportException.Kind.TIMEOUT);
        assertThat(timeout.statusCode()).isZero();

        A2aTransportException unreachable = new A2aTransportException("不可达",
                A2aTransportException.Kind.UNREACHABLE, 503);
        assertThat(unreachable.kind()).isEqualTo(A2aTransportException.Kind.UNREACHABLE);
        assertThat(unreachable.statusCode()).isEqualTo(503);

        assertThat(new A2aTransportException("空分类", null).kind())
                .isEqualTo(A2aTransportException.Kind.UNAVAILABLE);
    }
}
