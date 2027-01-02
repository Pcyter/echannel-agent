package com.nxch.agent.rdmp.auth;

import com.nxch.agent.common.auth.AuthContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AuthContextTest {

    @AfterEach
    void clear() {
        AuthContext.clear();
    }

    @Test
    void 认证身份优先于匿名缺省() {
        AuthContext.set(new AuthContext.Principal(1L, 2L, "bob", "USER", false, false));
        assertThat(AuthContext.operator()).isEqualTo("bob");
    }

    @Test
    void 无上下文回落anonymous() {
        assertThat(AuthContext.operator()).isEqualTo("anonymous");
    }
}
