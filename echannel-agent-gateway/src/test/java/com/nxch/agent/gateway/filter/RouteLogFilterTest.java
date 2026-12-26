package com.nxch.agent.gateway.filter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.gateway.support.GatewayRouteResolver;
import com.nxch.agent.gateway.support.GatewayRouteResolver.RouteMatch;
import jakarta.servlet.http.HttpServletResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * 路由日志单测（ops-observability：路由转发逐请求留痕 / 路由未命中须留痕）。
 * 覆盖：一请求一条、级别随状态、未命中只打 miss、预检/运维接口/非 /api 不落日志、异步标注 stream。
 */
class RouteLogFilterTest {

    private ListAppender<ILoggingEvent> appender;
    private RouteLogFilter filter;

    @BeforeEach
    void setUp() {
        Map<String, RouteMatch> routes = new LinkedHashMap<>();
        routes.put("/api/rdmp/**", new RouteMatch("rdmp", "http://localhost:8084"));
        routes.put("/api/agent/**", new RouteMatch("agent", "http://localhost:8081"));
        filter = new RouteLogFilter(GatewayRouteResolver.of(routes));

        appender = new ListAppender<>();
        appender.start();
        logger().addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger().detachAppender(appender);
    }

    // 例外说明（add-gateway-observability）：断言日志内容需 logback 具体 Logger 挂 ListAppender，
    // @Slf4j 生成的 SLF4J 门面无法 addAppender，故此处保留 LoggerFactory。
    private static Logger logger() {
        return (Logger) LoggerFactory.getLogger(RouteLogFilter.class);
    }

    private MockHttpServletResponse run(String method, String uri, int status) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setRequestURI(uri);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response,
                (req, res) -> ((HttpServletResponse) res).setStatus(status));
        return response;
    }

    @Test
    void chainFailureIsLoggedAsServerError() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/graph/api/v1/workflows");
        request.setRequestURI("/api/graph/api/v1/workflows");
        Map<String, RouteMatch> routes = new LinkedHashMap<>();
        routes.put("/api/graph/**", new RouteMatch("graph", "http://localhost:8085"));
        RouteLogFilter failingFilter = new RouteLogFilter(GatewayRouteResolver.of(routes));
        MockHttpServletResponse response = new MockHttpServletResponse();

        // 模拟上游不可达：chain 抛异常，容器此时还没把状态改成 500（仍是默认 200）
        try {
            failingFilter.doFilter(request, response, (req, res) -> {
                throw new IllegalStateException("Connection refused");
            });
        } catch (IllegalStateException expected) {
            // 异常必须继续上抛，日志只是旁路
        }

        assertEquals(1, appender.list.size());
        ILoggingEvent event = appender.list.get(0);
        assertEquals(Level.ERROR, event.getLevel(), "上游异常必须记 ERROR");
        String message = event.getFormattedMessage();
        assertTrue(message.contains("route=graph"), message);
        assertTrue(message.contains("status=500"), "异常未被容器改写前也要按 500 记，实际: " + message);
    }

    @Test
    void forwardedRequestLeavesExactlyOneRouteLine() throws Exception {
        run("GET", "/api/rdmp/api/v1/requirements", 200);

        assertEquals(1, appender.list.size(), "一个请求只允许一条路由日志");
        ILoggingEvent event = appender.list.get(0);
        assertEquals(Level.INFO, event.getLevel());
        String message = event.getFormattedMessage();
        assertTrue(message.startsWith("gateway.route "), "事件名应为 gateway.route，实际: " + message);
        assertTrue(message.contains("route=rdmp"), message);
        assertTrue(message.contains("upstream=http://localhost:8084"), message);
        assertTrue(message.contains("method=GET"), message);
        assertTrue(message.contains("path=/api/rdmp/api/v1/requirements"), message);
        assertTrue(message.contains("status=200"), message);
        assertTrue(message.matches(".*costMs=\\d+.*"), message);
        assertTrue(message.contains("stream=false"), message);
    }

    @Test
    void levelFollowsResponseStatus() throws Exception {
        run("GET", "/api/rdmp/api/v1/requirements", 400);
        assertEquals(Level.WARN, appender.list.get(appender.list.size() - 1).getLevel());

        run("GET", "/api/rdmp/api/v1/requirements", 500);
        ILoggingEvent error = appender.list.get(appender.list.size() - 1);
        assertEquals(Level.ERROR, error.getLevel());
        assertTrue(error.getFormattedMessage().contains("status=500"), error.getFormattedMessage());
    }

    @Test
    void unmatchedApiPathLogsMissOnly() throws Exception {
        MockHttpServletResponse response = run("GET", "/api/unknown/api/v1/x", 404);

        assertEquals(404, response.getStatus(), "不得改写状态码");
        assertEquals(1, appender.list.size());
        ILoggingEvent event = appender.list.get(0);
        assertEquals(Level.WARN, event.getLevel());
        String message = event.getFormattedMessage();
        assertTrue(message.startsWith("gateway.route.miss "), message);
        assertTrue(message.contains("method=GET"), message);
        assertTrue(message.contains("path=/api/unknown/api/v1/x"), message);
        assertTrue(appender.list.stream()
                        .noneMatch(e -> e.getFormattedMessage().startsWith("gateway.route ")),
                "未命中请求不得产生转发日志");
    }

    @Test
    void preflightActuatorAndNonApiAreSilent() throws Exception {
        run("OPTIONS", "/api/agent/api/v1/chat", 200);
        run("GET", "/actuator/health", 200);
        run("GET", "/favicon.ico", 404);

        assertTrue(appender.list.isEmpty(), "预检/运维/非 /api 不应产生路由日志");
    }

    @Test
    void asyncRequestIsMarkedAsStream() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/agent/api/v1/chat");
        request.setRequestURI("/api/agent/api/v1/chat");
        request.setAsyncSupported(true);
        request.startAsync();
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response,
                (req, res) -> ((HttpServletResponse) res).setStatus(200));

        String message = appender.list.get(0).getFormattedMessage();
        assertTrue(message.contains("stream=true"), message);
    }

    /** `@Slf4j` 生成的 logger 名必须是类名，否则 logback 的按包级别配置会失效。 */
    @Test
    void loggerNameIsClassBased() {
        assertEquals(RouteLogFilter.class.getName(), logger().getName());
    }
}
