package com.nxch.agent.gateway.support;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.server.mvc.config.GatewayMvcProperties;
import org.springframework.cloud.gateway.server.mvc.config.PredicateProperties;
import org.springframework.cloud.gateway.server.mvc.config.RouteProperties;
import org.springframework.stereotype.Component;

/**
 * 请求路径 → 命中的 yml 路由（route id + 上游地址）。
 *
 * <p>路由表只有一份真相：{@code application.yml} 的
 * {@code spring.cloud.gateway.server.webmvc.routes}，由网关自身绑成
 * {@link GatewayMvcProperties}。这里不做第二份前缀映射（历史上
 * {@code gateway.rate-limit} 规格与实现"两份真相"已漂移过一次），
 * 只把每条路由的 {@code Path} 谓词 pattern 折成前缀做最长匹配。</p>
 *
 * <p>只认 {@code Path} 谓词：当前 4 条路由（rdmp/agent/graph/runtime）全部使用它。
 * 将来某条路由改用 Host/Header 等谓词时，该路由无法按路径归属，{@link #resolve} 会
 * 返回 {@code null}，由调用方按"未命中"处理；不抛异常、不影响转发。</p>
 */
@Component
@ConditionalOnProperty(name = "agent.gateway.standalone", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public class GatewayRouteResolver {

    private static final String PATH_PREDICATE = "Path";
    private static final String UNKNOWN_UPSTREAM = "unknown";

    private final List<Mapping> mappings;

    /** 生产构造器：类里另有生成的私有构造器供 {@link #of(Map)} 使用，故显式标注注入点。 */
    @Autowired
    public GatewayRouteResolver(GatewayMvcProperties properties) {
        this(toMappings(properties));
    }

    /** 简单构造入口：以"前缀 pattern → 命中结果"直接装配（单测与手工装配用，不读 Spring 配置）。 */
    public static GatewayRouteResolver of(Map<String, RouteMatch> routesByPattern) {
        List<Mapping> list = new ArrayList<>();
        routesByPattern.forEach((pattern, match) -> list.add(new Mapping(normalize(pattern), match)));
        return new GatewayRouteResolver(sorted(list));
    }

    /**
     * 解析请求路径命中的路由。
     *
     * @param path 网关收到的原始 URI（未 StripPrefix 前，如 {@code /api/agent/api/v1/chat}）
     * @return 命中的路由；未命中返回 {@code null}
     */
    public RouteMatch resolve(String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        for (Mapping mapping : mappings) {
            if (matches(mapping.prefix(), path)) {
                return mapping.match();
            }
        }
        return null;
    }

    /** 前缀匹配：等于前缀或以"前缀/"开头，避免 {@code /api/agentx} 被误判为 agent。 */
    private static boolean matches(String prefix, String path) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    /** {@code /api/agent/**} → {@code /api/agent}；已无通配符的 pattern 原样返回。 */
    private static String normalize(String pattern) {
        String p = pattern.trim();
        if (p.endsWith("/**")) {
            p = p.substring(0, p.length() - 3);
        } else if (p.endsWith("*")) {
            p = p.substring(0, p.length() - 1);
        }
        return p.isEmpty() ? "/" : p;
    }

    private static List<Mapping> toMappings(GatewayMvcProperties properties) {
        if (properties == null) {
            return List.of();
        }
        List<Mapping> list = new ArrayList<>();
        Map<String, RouteProperties> routes = properties.getRoutesMap();
        if (routes != null && !routes.isEmpty()) {
            routes.forEach((id, route) -> collect(id, route, list));
        } else if (properties.getRoutes() != null) {
            for (RouteProperties route : properties.getRoutes()) {
                collect(null, route, list);
            }
        }
        return sorted(list);
    }

    private static void collect(String mapKey, RouteProperties route, List<Mapping> out) {
        if (route == null) {
            return;
        }
        String routeId = route.getId() != null ? route.getId() : mapKey;
        String upstream = route.getUri() != null ? route.getUri().toString() : UNKNOWN_UPSTREAM;
        RouteMatch match = new RouteMatch(routeId, upstream);
        for (String pattern : pathPatterns(route)) {
            out.add(new Mapping(normalize(pattern), match));
        }
    }

    /**
     * 取路由的 {@code Path} 谓词 pattern。yml 短写（{@code - Path=/api/agent/**}）会被绑成
     * {@code _genkey_0} 这类键，长写是 {@code patterns}，两种都按"遍历所有 args 值、按逗号拆"处理。
     */
    private static List<String> pathPatterns(RouteProperties route) {
        if (route.getPredicates() == null) {
            return List.of();
        }
        List<String> patterns = new ArrayList<>();
        for (PredicateProperties predicate : route.getPredicates()) {
            if (predicate == null || !PATH_PREDICATE.equalsIgnoreCase(predicate.getName())
                    || predicate.getArgs() == null) {
                continue;
            }
            for (String value : predicate.getArgs().values()) {
                if (value == null) {
                    continue;
                }
                for (String part : value.split(",")) {
                    if (!part.isBlank()) {
                        patterns.add(part.trim());
                    }
                }
            }
        }
        return patterns;
    }

    /** 最长前缀优先：{@code /api/agent/**} 与 {@code /api/**} 并存时前者胜出。 */
    private static List<Mapping> sorted(List<Mapping> list) {
        List<Mapping> copy = new ArrayList<>(list);
        copy.sort(Comparator.comparingInt((Mapping m) -> m.prefix().length()).reversed());
        return List.copyOf(copy);
    }

    private record Mapping(String prefix, RouteMatch match) {}

    /** 命中的路由：{@code routeId} 取自 yml 的 {@code id}，{@code upstream} 为其 {@code uri}。 */
    public record RouteMatch(String routeId, String upstream) {}
}
