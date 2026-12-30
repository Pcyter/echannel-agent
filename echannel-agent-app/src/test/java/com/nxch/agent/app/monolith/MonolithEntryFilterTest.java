package com.nxch.agent.app.monolith;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.gateway.config.GatewayProps;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 单体入口过滤链：旧前缀分发、限流、路由日志与链路头透传。
 */
class MonolithEntryFilterTest {

    private ListAppender<ILoggingEvent> logAppender;
    private Logger logger;

    @BeforeEach
    void attachLogAppender() {
        logger = (Logger) LoggerFactory.getLogger(MonolithEntryFilter.class);
        logAppender = new ListAppender<>();
        logAppender.start();
        logger.addAppender(logAppender);
    }

    @AfterEach
    void detachLogAppender() {
        logger.detachAppender(logAppender);
    }

    private static MonolithEntryFilter filter(int capacity, double refill, int logMaxPerSecond) {
        GatewayProps props = new GatewayProps(new GatewayProps.RateLimit(capacity, refill, logMaxPerSecond));
        MonolithEntryFilter filter = new MonolithEntryFilter(props, () -> 1000L, false);
        filter.initBucket();
        return filter;
    }

    private static List<String> messages(ListAppender<ILoggingEvent> appender) {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @Test
    @DisplayName("四类旧前缀按 StripPrefix 等价规则重写，协议端点走模块路径避免冲突")
    void rewritesOldPrefixesToInternalPaths() throws Exception {
        MonolithEntryFilter filter = filter(20, 5.0, 20);
        String[][] cases = {
                {"/api/agent/api/v1/chat", "/api/v1/chat"},
                {"/api/rdmp/api/v1/requirements", "/api/v1/requirements"},
                {"/api/graph/api/v1/workflows/debug/diagram", "/api/v1/workflows/debug/diagram"},
                {"/api/graph/a2a", "/graph/a2a"},
                {"/api/graph/.well-known/agent-card.json", "/graph/.well-known/agent-card.json"},
                {"/api/runtime/a2a", "/runtime/a2a"},
                {"/api/runtime/agui", "/runtime/agui"},
                {"/api/runtime/.well-known/agent-card.json", "/runtime/.well-known/agent-card.json"}
        };
        for (String[] c : cases) {
            MockHttpServletRequest request = new MockHttpServletRequest();
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicReference<String> seenUri = new AtomicReference<>();
            filter.doFilter(requestWith(request, "GET", c[0]), response, (req, res) -> {
                seenUri.set(((HttpServletRequest) req).getRequestURI());
                ((MockHttpServletResponse) res).setStatus(200);
            });
            assertThat(seenUri.get()).as(c[0]).isEqualTo(c[1]);
            assertThat(response.getHeader("X-Trace-Id")).isNotBlank();
        }
    }

    private static MockHttpServletRequest requestWith(MockHttpServletRequest request, String method, String uri) {
        request.setMethod(method);
        request.setRequestURI(uri);
        return request;
    }

    @Test
    @DisplayName("Trace/User 头透传并贯通 TraceContext，请求结束恢复现场")
    void propagatesTraceAndUserContext() throws Exception {
        MonolithEntryFilter filter = filter(20, 5.0, 20);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Trace-Id", "trace-fixed");
        request.addHeader("X-User-Id", "web-console");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> userId = new AtomicReference<>();
        AtomicReference<String> traceHeader = new AtomicReference<>();
        filter.doFilter(requestWith(request, "GET", "/api/agent/api/v1/admin/tools"), response, (req, res) -> {
            userId.set(TraceContext.userIdOr(null));
            traceHeader.set(((HttpServletRequest) req).getHeader("X-Trace-Id"));
        });

        assertThat(userId.get()).isEqualTo("web-console");
        assertThat(traceHeader.get()).isEqualTo("trace-fixed");
        assertThat(response.getHeader("X-Trace-Id")).isEqualTo("trace-fixed");
        assertThat(TraceContext.userId().isPresent()).isFalse();
    }

    @Test
    @DisplayName("三前缀共用令牌桶：耗尽后返回 429 且不进入业务链，rdmp 与预检豁免")
    void rateLimitsAgentPrefixesOnly() throws Exception {
        MonolithEntryFilter filter = filter(2, 0.001, 20);
        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest();
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicBoolean called = new AtomicBoolean();
            filter.doFilter(requestWith(request, "POST", "/api/agent/api/v1/chat"), response,
                    (req, res) -> called.set(true));
            assertThat(called.get()).isTrue();
            assertThat(response.getStatus()).isEqualTo(200);
        }

        MockHttpServletRequest rejectedRequest = new MockHttpServletRequest();
        MockHttpServletResponse rejected = new MockHttpServletResponse();
        AtomicBoolean rejectedCalled = new AtomicBoolean();
        logAppender.list.clear();
        filter.doFilter(requestWith(rejectedRequest, "POST", "/api/agent/api/v1/chat"), rejected,
                (req, res) -> rejectedCalled.set(true));

        assertThat(rejectedCalled.get()).isFalse();
        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getContentAsString()).contains("\"code\":4290", "\"traceId\":\"");
        assertThat(messages(logAppender)).anyMatch(m -> m.startsWith("gateway.rate-limit.rejected"))
                .noneMatch(m -> m.startsWith("gateway.route "));

        MockHttpServletRequest rdmpRequest = new MockHttpServletRequest();
        MockHttpServletResponse rdmpResponse = new MockHttpServletResponse();
        AtomicBoolean rdmpCalled = new AtomicBoolean();
        filter.doFilter(requestWith(rdmpRequest, "GET", "/api/rdmp/api/v1/requirements"), rdmpResponse,
                (req, res) -> rdmpCalled.set(true));
        assertThat(rdmpCalled.get()).isTrue();

        MockHttpServletRequest preflight = new MockHttpServletRequest();
        MockHttpServletResponse preflightResponse = new MockHttpServletResponse();
        AtomicBoolean preflightCalled = new AtomicBoolean();
        filter.doFilter(requestWith(preflight, "OPTIONS", "/api/agent/api/v1/chat"), preflightResponse,
                (req, res) -> preflightCalled.set(true));
        assertThat(preflightCalled.get()).isTrue();
    }

    @Test
    @DisplayName("路由日志记录 inprocess 目标；未匹配 /api/** 404 记 gateway.route.miss")
    void logsRouteAndMiss() throws Exception {
        MonolithEntryFilter filter = filter(20, 5.0, 20);
        MockHttpServletRequest okRequest = new MockHttpServletRequest();
        MockHttpServletResponse okResponse = new MockHttpServletResponse();
        filter.doFilter(requestWith(okRequest, "GET", "/api/rdmp/api/v1/requirements"), okResponse,
                (req, res) -> ((MockHttpServletResponse) res).setStatus(200));

        assertThat(messages(logAppender)).anyMatch(m -> m.startsWith("gateway.route ")
                && m.contains("route=rdmp")
                && m.contains("upstream=inprocess://rdmp")
                && m.contains("path=/api/rdmp/api/v1/requirements")
                && m.contains("status=200"));

        MockHttpServletRequest missRequest = new MockHttpServletRequest();
        MockHttpServletResponse missResponse = new MockHttpServletResponse();
        AtomicReference<String> missUri = new AtomicReference<>();
        filter.doFilter(requestWith(missRequest, "GET", "/api/unknown/api/v1/x"), missResponse,
                (req, res) -> {
                    missUri.set(((HttpServletRequest) req).getRequestURI());
                    ((MockHttpServletResponse) res).setStatus(404);
                });

        assertThat(missUri.get()).isEqualTo("/api/unknown/api/v1/x");
        assertThat(messages(logAppender)).anyMatch(m -> m.equals(
                "gateway.route.miss method=GET path=/api/unknown/api/v1/x"));
    }
}
