package com.nxch.agent.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 网关配置，绑定 gateway.* 前缀。
 * 用 record + 构造绑定：字段不可变，缺省值集中在紧凑构造器，配置键与默认值与原类一致。
 */
@ConfigurationProperties(prefix = "gateway")
public record GatewayProps(RateLimit rateLimit) {

    public GatewayProps {
        rateLimit = rateLimit == null ? new RateLimit(0, 0) : rateLimit;
    }

    /** 全默认值实例（测试与兜底用，等价于"配置里什么都没写"）。 */
    public static GatewayProps defaults() {
        return new GatewayProps(null);
    }

    /**
     * Agent 路由全局限流参数（TASK-20261220-gateway-cleanup-ratelimit）。
     * 单机令牌桶：容量 burst，按 refillPerSecond 补充；详见 ADR-20261220-03。
     */
    public record RateLimit(int capacity, double refillPerSecond) {
        public RateLimit {
            capacity = capacity == 0 ? 10 : capacity;
            refillPerSecond = refillPerSecond == 0 ? 5 : refillPerSecond;
        }
    }
}
