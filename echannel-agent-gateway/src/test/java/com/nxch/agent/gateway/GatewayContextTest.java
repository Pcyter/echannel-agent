package com.nxch.agent.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.nxch.agent.gateway.filter.RateLimitFilter;
import com.nxch.agent.gateway.filter.RouteLogFilter;
import com.nxch.agent.gateway.support.GatewayRouteResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 容器装配自检：三个网关组件都是多构造器/带依赖的类，单测用 new 构造，
 * 装配问题（如双构造器导致 "No default constructor found"）只能在真实上下文里暴露。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayContextTest {

    @Autowired
    private GatewayRouteResolver resolver;

    @Autowired
    private RouteLogFilter routeLogFilter;

    @Autowired
    private RateLimitFilter rateLimitFilter;

    @Test
    @DisplayName("网关启动时三件套可被容器装配（防双构造器启动失败）")
    void filtersAndResolverAreWired() {
        assertThat(resolver).isNotNull();
        assertThat(routeLogFilter).isNotNull();
        assertThat(rateLimitFilter).isNotNull();
    }
}
