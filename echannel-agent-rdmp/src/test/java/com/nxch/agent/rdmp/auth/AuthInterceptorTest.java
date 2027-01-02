package com.nxch.agent.rdmp.auth;

import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.common.auth.AuthDeniedException;
import com.nxch.agent.common.auth.RequireRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthInterceptorTest {

    private final AuthInterceptor interceptor = new AuthInterceptor();

    @AfterEach
    void clear() {
        AuthContext.clear();
    }

    @RequireRole("ADMIN")
    static class AdminOnlyHandler {
        public void admin() {
        }
    }

    private static HandlerMethod adminOnlyMethod() throws NoSuchMethodException {
        return new HandlerMethod(new AdminOnlyHandler(),
                AdminOnlyHandler.class.getMethod("admin"));
    }

    @Test
    void internalIdentityIsNotBlockedByBrowserPasswordChangeRule() {
        AuthContext.set(new AuthContext.Principal(null, null, "alice", "INTERNAL", false, true));
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/requirements");

        boolean allowed = interceptor.preHandle(req, new MockHttpServletResponse(), new Object());

        assertThat(allowed).isTrue();
    }

    @Test
    void internalIdentityDoesNotGainAdminRole() throws Exception {
        AuthContext.set(new AuthContext.Principal(null, null, "alice", "INTERNAL", false, true));
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/users");

        assertThatThrownBy(() -> interceptor.preHandle(req, new MockHttpServletResponse(), adminOnlyMethod()))
                .isInstanceOf(AuthDeniedException.class)
                .satisfies(e -> assertThat(((AuthDeniedException) e).getCode()).isEqualTo(1016));
    }

    @Test
    void browserPrincipalMustChangePasswordGets1015() {
        AuthContext.set(new AuthContext.Principal(1L, 2L, "admin", "ADMIN", true, false));
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/requirements");

        assertThatThrownBy(() -> interceptor.preHandle(req, new MockHttpServletResponse(), new Object()))
                .isInstanceOf(AuthDeniedException.class)
                .satisfies(e -> assertThat(((AuthDeniedException) e).getCode()).isEqualTo(1015));
    }

    @Test
    void browserNonAdminOnAdminEndpointGets1016() throws Exception {
        AuthContext.set(new AuthContext.Principal(1L, 2L, "bob", "USER", false, false));
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/users");

        assertThatThrownBy(() -> interceptor.preHandle(req, new MockHttpServletResponse(), adminOnlyMethod()))
                .isInstanceOf(AuthDeniedException.class)
                .satisfies(e -> assertThat(((AuthDeniedException) e).getCode()).isEqualTo(1016));
    }
}

