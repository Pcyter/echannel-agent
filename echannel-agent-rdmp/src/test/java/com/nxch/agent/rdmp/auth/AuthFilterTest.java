package com.nxch.agent.rdmp.auth;

import com.nxch.agent.rdmp.config.AuthProperties;
import com.nxch.agent.rdmp.service.AuthService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthFilterTest {

    private final AuthService authService = mock(AuthService.class);
    private final AuthProperties properties = new AuthProperties();
    private final AuthFilter filter = new AuthFilter(authService, properties);

    @AfterEach
    void clear() {
        AuthContext.clear();
    }

    @Test
    void 登录与健康检查放行() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(req, res, chain);
        verify(chain).doFilter(req, res);
        assertThat(AuthContext.get()).isNull();
    }

    @Test
    void 无凭证返回401统一信封() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/requirements");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(req, res, chain);
        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(res.getContentAsString()).contains("\"code\":1013", "\"traceId\":");
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void 仅传XUserId且无内部凭证仍被拒() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/requirements");
        req.addHeader("X-User-Id", "alice");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(req, res, chain);
        assertThat(res.getStatus()).isEqualTo(401);
        verify(chain, never()).doFilter(any(), any());
    }

    @Test
    void 内部凭证有效时透传终端用户身份() throws Exception {
        properties.setInternalToken("secret-internal");
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/requirements");
        req.addHeader("X-Internal-Token", "secret-internal");
        req.addHeader("X-User-Id", "alice");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = (request, response) -> {
            assertThat(AuthContext.operator()).isEqualTo("alice");
            assertThat(AuthContext.get().trustedInternal()).isTrue();
        };
        filter.doFilter(req, res, chain);
        assertThat(res.getStatus()).isEqualTo(200);
    }

    @Test
    void 用户令牌优先且忽略伪造头() throws Exception {
        AuthContext.Principal principal = new AuthContext.Principal(2L, 3L, "bob", "USER", false, false);
        when(authService.authenticateBearer(eq("valid-token"), eq(false))).thenReturn(principal);
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/requirements");
        req.addHeader("Authorization", "Bearer valid-token");
        req.addHeader("X-User-Id", "alice");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = (request, response) -> assertThat(AuthContext.operator()).isEqualTo("bob");
        filter.doFilter(req, res, chain);
        assertThat(res.getStatus()).isEqualTo(200);
    }

    @Test
    void 已撤销令牌仅允许重复退出() throws Exception {
        AuthContext.Principal principal = new AuthContext.Principal(2L, 3L, "bob", "USER", false, false);
        when(authService.authenticateBearer(eq("revoked-token"), eq(true))).thenReturn(principal);
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/auth/logout");
        req.addHeader("Authorization", "Bearer revoked-token");
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(req, res, chain);
        assertThat(res.getStatus()).isEqualTo(200);
        verify(chain).doFilter(req, res);
    }
}
