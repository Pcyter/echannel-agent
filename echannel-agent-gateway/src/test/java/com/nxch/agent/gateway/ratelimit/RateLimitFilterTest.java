package com.nxch.agent.gateway.ratelimit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.nxch.agent.gateway.config.GatewayProps;
import com.nxch.agent.gateway.filter.RateLimitFilter;
import jakarta.servlet.ServletException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * TASK-20261220-gateway-cleanup-ratelimit：限流过滤器行为单测（S3/S4/S6）。
 * 不依赖 MockMvc（Boot 4 无 AutoConfigureMockMvc），直接用 spring-test 的 Mock 请求对象。
 */
class RateLimitFilterTest {

    private static final String TRACE_ID = "trace-test-123";

    @BeforeEach
    void setUp() {
        MDC.put("traceId", TRACE_ID);
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
    }

    private RateLimitFilter filter(int capacity, double refillPerSecond) {
        GatewayProps props = new GatewayProps(new GatewayProps.RateLimit(capacity, refillPerSecond));
        // 关掉后台汇总线程：本用例只验限流行为，日志闸门由 RateLimitLogTest 覆盖
        RateLimitFilter filter = new RateLimitFilter(props, () -> System.currentTimeMillis() / 1000L, false);
        filter.initBucket();
        return filter;
    }

    private record Result(int status, String body, boolean chained) {}

    private Result run(RateLimitFilter filter, String method, String uri)
            throws ServletException, IOException {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRequestURI(uri);
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return new Result(response.getStatus(),
                response.getContentAsString(StandardCharsets.UTF_8),
                chain.getRequest() != null);
    }

    @Test
    void withinCapacityForwardsToChain() throws Exception {
        RateLimitFilter filter = filter(2, 0.0001);
        for (int i = 0; i < 2; i++) {
            Result r = run(filter, "POST", "/api/agent/api/v1/chat");
            assertTrue(r.chained(), "容量内请求应转发到下游");
            assertEquals(200, r.status);
        }
    }

    @Test
    void overflowRejectedWithStructured429() throws Exception {
        RateLimitFilter filter = filter(1, 0.0001);
        assertTrue(run(filter, "POST", "/api/agent/api/v1/chat").chained());
        Result rejected = run(filter, "POST", "/api/agent/api/v1/chat");

        assertEquals(429, rejected.status);
        assertTrue(rejected.body.contains("\"code\":4290"), "响应体应含 code=4290，实际: " + rejected.body);
        assertTrue(rejected.body.contains("请求过于频繁"), "响应体应含可读中文提示");
        assertTrue(rejected.body.contains(TRACE_ID), "响应体 traceId 应与 MDC 一致");
        assertTrue(!rejected.chained(), "被拒请求不得转发下游");
    }

    @Test
    void rdmpAndGatewayPathsNotLimited() throws Exception {
        RateLimitFilter filter = filter(1, 0.0001);
        // 耗尽 agent 桶
        assertTrue(run(filter, "POST", "/api/agent/api/v1/chat").chained());
        assertTrue(!run(filter, "POST", "/api/agent/api/v1/chat").chained());

        // rdmp 与其它路径照常转发（S6）
        assertTrue(run(filter, "GET", "/api/rdmp/api/v1/requirements").chained());
        assertTrue(run(filter, "GET", "/actuator/health").chained());
    }

    @Test
    void graphAndRuntimePathsAreLimitedToo() throws Exception {
        RateLimitFilter filter = filter(1, 0.0001);
        assertTrue(run(filter, "POST", "/api/agent/api/v1/chat").chained());
        assertTrue(!run(filter, "POST", "/api/graph/api/v1/workflows/requirements").chained());
        assertTrue(!run(filter, "POST", "/api/runtime/agui").chained());
        assertTrue(run(filter, "GET", "/api/rdmp/api/v1/requirements").chained());
    }

    @Test
    void optionsPreflightNotLimited() throws Exception {
        RateLimitFilter filter = filter(1, 0.0001);
        // 耗尽 agent 桶
        assertTrue(run(filter, "POST", "/api/agent/api/v1/chat").chained());
        assertTrue(!run(filter, "POST", "/api/agent/api/v1/chat").chained());

        // CORS 预检不消耗令牌（D2）
        assertTrue(run(filter, "OPTIONS", "/api/agent/api/v1/chat").chained());
        assertTrue(run(filter, "OPTIONS", "/api/agent/api/v1/chat").chained());
    }
}
