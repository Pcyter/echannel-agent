package com.nxch.agent.gateway.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.nxch.agent.gateway.support.GatewayRouteResolver.RouteMatch;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.server.mvc.config.GatewayMvcProperties;
import org.springframework.cloud.gateway.server.mvc.config.PredicateProperties;
import org.springframework.cloud.gateway.server.mvc.config.RouteProperties;

/**
 * 路由解析单测：验证路径归属只依赖 yml 的 Path 谓词，且长前缀优先。
 * 直接构造对象，不启动 Spring 上下文（与 RateLimitFilterTest 的风格一致）。
 */
class GatewayRouteResolverTest {

    private static final Map<String, RouteMatch> ROUTES = new LinkedHashMap<>();

    static {
        ROUTES.put("/api/rdmp/**", new RouteMatch("rdmp", "http://localhost:8084"));
        ROUTES.put("/api/agent/**", new RouteMatch("agent", "http://localhost:8081"));
        ROUTES.put("/api/graph/**", new RouteMatch("graph", "http://localhost:8085"));
        ROUTES.put("/api/runtime/**", new RouteMatch("runtime", "http://localhost:8082"));
    }

    private final GatewayRouteResolver resolver = GatewayRouteResolver.of(ROUTES);

    @Test
    void resolvesEachConfiguredRoute() {
        assertEquals("rdmp", resolver.resolve("/api/rdmp/api/v1/requirements").routeId());
        assertEquals("http://localhost:8084", resolver.resolve("/api/rdmp/api/v1/requirements").upstream());
        assertEquals("agent", resolver.resolve("/api/agent/api/v1/chat").routeId());
        assertEquals("graph", resolver.resolve("/api/graph/api/v1/workflows/requirements").routeId());
        assertEquals("runtime", resolver.resolve("/api/runtime/agui").routeId());
    }

    @Test
    void unmatchedPathReturnsNull() {
        assertNull(resolver.resolve("/api/unknown/api/v1/x"));
        assertNull(resolver.resolve("/actuator/health"));
        assertNull(resolver.resolve("/favicon.ico"));
    }

    @Test
    void prefixBoundaryIsRespected() {
        // 等于前缀本身算命中；/api/agentx 不能被当成 agent
        assertEquals("agent", resolver.resolve("/api/agent").routeId());
        assertNull(resolver.resolve("/api/agentx/api/v1/chat"));
    }

    @Test
    void longestPrefixWins() {
        Map<String, RouteMatch> patterns = new LinkedHashMap<>();
        patterns.put("/api/**", new RouteMatch("api", "http://localhost:9000"));
        patterns.put("/api/agent/**", new RouteMatch("agent", "http://localhost:8081"));

        GatewayRouteResolver longest = GatewayRouteResolver.of(patterns);

        assertEquals("agent", longest.resolve("/api/agent/api/v1/chat").routeId());
        assertEquals("api", longest.resolve("/api/rdmp/api/v1/requirements").routeId());
    }

    @Test
    void readsPathPredicateFromYmlShape() {
        // yml 短写 - Path=/api/agent/** 会绑成 _genkey_0 这类键，长写是 patterns（值可为逗号分隔）
        GatewayMvcProperties properties = new GatewayMvcProperties();
        properties.setRoutes(List.of(
                route("agent", "http://localhost:8081", "Path", Map.of("_genkey_0", "/api/agent/**")),
                route("rdmp", "http://localhost:8084", "Path", Map.of("patterns", "/api/rdmp/**,/api/rdmp2/**")),
                route("ignored", "http://localhost:9999", "Host", Map.of("_genkey_0", "example.com"))));

        GatewayRouteResolver fromYml = new GatewayRouteResolver(properties);

        assertEquals("agent", fromYml.resolve("/api/agent/api/v1/chat").routeId());
        assertEquals("rdmp", fromYml.resolve("/api/rdmp2/api/v1/x").routeId());
        assertNull(fromYml.resolve("/api/unknown/api/v1/x"));
    }

    private static RouteProperties route(String id, String uri, String predicate, Map<String, String> args) {
        RouteProperties route = new RouteProperties();
        route.setId(id);
        route.setUri(URI.create(uri));
        PredicateProperties path = new PredicateProperties();
        path.setName(predicate);
        path.setArgs(new LinkedHashMap<>(args));
        route.setPredicates(List.of(path));
        return route;
    }
}
