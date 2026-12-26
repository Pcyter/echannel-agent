package com.nxch.agent.gateway.filter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.gateway.config.GatewayProps;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 限流拒绝日志单测（ops-observability：限流拒绝逐次留痕 / 每秒闸门 / 被拒请求不产生转发日志）。
 *
 * <p>用固定秒级时钟 + 关掉后台汇总线程，保证"同一秒 50 次拒绝"这类断言可重复；
 * 汇总行由用例显式调用 {@link RateLimitFilter#flushIfWindowRolled()} 触发。</p>
 */
class RateLimitLogTest {

    private static final String TRACE_ID = "trace-ratelimit-456";
    private static final String RUNTIME_PATH = "/api/runtime/agui";

    private final AtomicLong clock = new AtomicLong(100L);
    private ListAppender<ILoggingEvent> rejectAppender;
    private ListAppender<ILoggingEvent> routeAppender;

    @BeforeEach
    void setUp() {
        MDC.put("traceId", TRACE_ID);
        rejectAppender = attach(RateLimitFilter.class);
        routeAppender = attach(RouteLogFilter.class);
    }

    @AfterEach
    void tearDown() {
        logger(RateLimitFilter.class).detachAppender(rejectAppender);
        logger(RouteLogFilter.class).detachAppender(routeAppender);
        MDC.clear();
    }

    private static ListAppender<ILoggingEvent> attach(Class<?> type) {
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger(type).addAppender(appender);
        return appender;
    }

    // 例外说明（add-gateway-observability）：按 logger 名取 logback 具体类型挂 ListAppender，
    // @Slf4j 生成的 SLF4J 门面无法 addAppender，故此处保留 LoggerFactory。
    private static Logger logger(Class<?> type) {
        return (Logger) LoggerFactory.getLogger(type);
    }

    private RateLimitFilter filter(int capacity, int logMaxPerSecond) {
        GatewayProps props = new GatewayProps(new GatewayProps.RateLimit(capacity, 0.0001, logMaxPerSecond));
        RateLimitFilter filter = new RateLimitFilter(props, clock::get, false);
        filter.initBucket();
        return filter;
    }

    private boolean request(RateLimitFilter filter, String uri) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", uri);
        request.setRequestURI(uri);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean();
        filter.doFilter(request, response, (req, res) -> chained.set(true));
        return chained.get();
    }

    private List<String> rejectedMessages() {
        return rejectAppender.list.stream()
                .filter(e -> e.getFormattedMessage().startsWith("gateway.rate-limit.rejected "))
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.toList());
    }

    private List<String> summaryMessages() {
        return rejectAppender.list.stream()
                .filter(e -> e.getFormattedMessage().startsWith("gateway.rate-limit.rejected.summary "))
                .map(ILoggingEvent::getFormattedMessage)
                .collect(Collectors.toList());
    }

    @Test
    void singleRejectionLeavesTraceableLine() throws Exception {
        RateLimitFilter filter = filter(1, 20);
        assertTrue(request(filter, RUNTIME_PATH), "容量内首个请求应转发");

        MockHttpServletRequest request = new MockHttpServletRequest("POST", RUNTIME_PATH);
        request.setRequestURI(RUNTIME_PATH);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());

        assertEquals(429, response.getStatus());
        String body = response.getContentAsString(StandardCharsets.UTF_8);
        assertTrue(body.contains("\"code\":4290"), body);
        assertTrue(body.contains(TRACE_ID), "响应体 traceId 应与 MDC 一致");

        assertEquals(1, rejectedMessages().size(), "一次拒绝只允许一条记录");
        ILoggingEvent event = rejectAppender.list.get(0);
        assertEquals(Level.WARN, event.getLevel());
        String message = event.getFormattedMessage();
        assertTrue(message.contains("rule=rate-limit"), message);
        assertTrue(message.contains("key=/api/runtime"), message);
        assertTrue(message.contains("clientIp=127.0.0.1"), message);
        assertTrue(message.contains("method=POST"), message);
        assertTrue(message.contains("path=" + RUNTIME_PATH), message);
        assertTrue(message.contains("status=429"), message);
        assertTrue(message.contains("code=4290"), message);
    }

    @Test
    void perSecondGateSuppressesOverflowAndReportsSummary() throws Exception {
        RateLimitFilter filter = filter(1, 20);
        request(filter, RUNTIME_PATH);
        for (int i = 0; i < 50; i++) {
            request(filter, RUNTIME_PATH);
        }

        assertEquals(20, rejectedMessages().size(), "同一秒内逐次记录不得超过上限");
        assertTrue(summaryMessages().isEmpty(), "秒未结束前不应有汇总行");

        clock.incrementAndGet();
        request(filter, RUNTIME_PATH);

        List<String> summaries = summaryMessages();
        assertEquals(1, summaries.size(), "跨秒后应补一条汇总行");
        assertTrue(summaries.get(0).contains("suppressed=30"), summaries.get(0));
        assertTrue(summaries.get(0).contains("count=50"), summaries.get(0));
        assertEquals(21, rejectedMessages().size(), "跨秒后的新拒绝重新计数");
    }

    @Test
    void zeroMeansUnlimited() throws Exception {
        RateLimitFilter filter = filter(1, 0);
        request(filter, RUNTIME_PATH);
        for (int i = 0; i < 50; i++) {
            request(filter, RUNTIME_PATH);
        }

        assertEquals(50, rejectedMessages().size(), "上限为 0 时逐条落，不做抑制");
        clock.incrementAndGet();
        filter.flushIfWindowRolled();
        assertTrue(summaryMessages().isEmpty(), "无抑制时不得产生汇总行");
    }

    /**
     * 对应 ops-observability「被拒请求逐次留痕」里的"被拒请求不产生转发日志"：
     * 限流在 HIGHEST_PRECEDENCE+1 提前 return，RouteLogFilter 进不到，路由日志必然为空。
     */
    @Test
    void rejectedRequestProducesNoRouteLog() throws Exception {
        RateLimitFilter filter = filter(1, 20);
        request(filter, RUNTIME_PATH);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", RUNTIME_PATH);
        request.setRequestURI(RUNTIME_PATH);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean();
        filter.doFilter(request, response, (req, res) -> chained.set(true));

        assertFalse(chained.get(), "被拒请求不得进入下游过滤器链");
        assertTrue(routeAppender.list.isEmpty(), "被拒请求不得产生 gateway.route");
        assertEquals(1, rejectedMessages().size());
    }

    /** 非限流前缀与非 OPTIONS 的语义不受新增日志影响。 */
    @Test
    void nonLimitedPathsAreUntouched() throws Exception {
        RateLimitFilter filter = filter(1, 20);
        request(filter, "/api/agent/api/v1/chat");
        request(filter, "/api/agent/api/v1/chat");

        assertTrue(request(filter, "/api/rdmp/api/v1/requirements"), "rdmp 不受限流影响");
        assertTrue(request(filter, "/actuator/health"), "运维接口不受限流影响");
        assertEquals(1, rejectedMessages().size(), "只有 agent 的第二次请求被拒");
    }
}
