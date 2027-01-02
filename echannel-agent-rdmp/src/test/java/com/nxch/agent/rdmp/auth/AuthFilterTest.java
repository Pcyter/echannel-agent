package com.nxch.agent.rdmp.auth;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.common.auth.BearerInternalAuthFilter;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.rdmp.config.AuthProperties;
import com.nxch.agent.rdmp.service.AuthService;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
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
    // 骨架下沉后日志由父类（common）发出：挂共同父类名下的 logger
    private final Logger logger = (Logger) LoggerFactory.getLogger(BearerInternalAuthFilter.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void attachLogs() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void clear() {
        AuthContext.clear();
        TraceContext.clear();
        logger.detachAppender(appender);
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
    void 认证失败日志区分原因且不泄露凭证() throws Exception {
        TraceContext.set("trace-filter-1", null, "tester");

        // 无任何凭证
        MockHttpServletRequest anonymous = new MockHttpServletRequest("GET", "/api/v1/requirements");
        filter.doFilter(anonymous, new MockHttpServletResponse(), mock(FilterChain.class));
        ILoggingEvent noCredential = appender.list.get(appender.list.size() - 1);
        assertThat(noCredential.getFormattedMessage())
                .contains("/api/v1/requirements")
                .contains("trace-filter-1")
                .contains("未携带认证凭证");

        // 无效 Bearer + 伪造 X-User-Id：忽略伪造头、拒绝访问，日志不回显 Token
        MockHttpServletRequest badBearer = new MockHttpServletRequest("POST", "/api/v1/requirements");
        badBearer.addHeader("Authorization", "Bearer invalid-bearer-value");
        badBearer.addHeader("X-User-Id", "alice");
        MockHttpServletResponse badRes = new MockHttpServletResponse();
        FilterChain badChain = mock(FilterChain.class);
        filter.doFilter(badBearer, badRes, badChain);
        assertThat(badRes.getStatus()).isEqualTo(401);
        verify(badChain, never()).doFilter(any(), any());
        ILoggingEvent bearerEvent = appender.list.get(appender.list.size() - 1);
        assertThat(bearerEvent.getFormattedMessage())
                .contains("Bearer 会话无效、已过期或已撤销")
                .doesNotContain("invalid-bearer-value");

        // 已配置内部凭证但传入不一致的值
        properties.setInternalToken("secret-internal-value");
        MockHttpServletRequest mismatch = new MockHttpServletRequest("POST", "/api/v1/requirements");
        mismatch.addHeader("X-Internal-Token", "wrong-internal-value");
        mismatch.addHeader("X-User-Id", "alice");
        filter.doFilter(mismatch, new MockHttpServletResponse(), mock(FilterChain.class));
        ILoggingEvent mismatchEvent = appender.list.get(appender.list.size() - 1);
        assertThat(mismatchEvent.getFormattedMessage())
                .contains("内部服务凭证不匹配")
                .doesNotContain("wrong-internal-value")
                .doesNotContain("secret-internal-value");

        // 未配置内部凭证但传入任意值
        properties.setInternalToken("");
        MockHttpServletRequest disabled = new MockHttpServletRequest("POST", "/api/v1/requirements");
        disabled.addHeader("X-Internal-Token", "supplied-when-disabled");
        filter.doFilter(disabled, new MockHttpServletResponse(), mock(FilterChain.class));
        ILoggingEvent disabledEvent = appender.list.get(appender.list.size() - 1);
        assertThat(disabledEvent.getFormattedMessage())
                .contains("内部服务凭证未启用")
                .doesNotContain("supplied-when-disabled");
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
