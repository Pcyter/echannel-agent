package com.nxch.agent.app.monolith;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 单体统一入口限流配置，绑定 gateway.rate-limit.* 前缀。
 * 由原 echannel-agent-gateway 模块下沉而来：模块删除后配置键名与默认值不变，
 * 全仓唯一持有方为本类（{@code AgentApplication} 的 {@code @ConfigurationPropertiesScan("com.nxch.agent")} 自动装配）。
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
     * 全局限流参数（原 TASK-20261220-gateway-cleanup-ratelimit / ADR-20261220-03）。
     * 单机令牌桶：容量 burst，按 refillPerSecond 补充。
     *
     * @param logMaxPerSecond 限流拒绝日志每秒上限：缺省 20；显式 {@code 0} 表示不限制。
     */
    public record RateLimit(int capacity, double refillPerSecond, Integer logMaxPerSecond) {

        public RateLimit {
            capacity = capacity == 0 ? 10 : capacity;
            refillPerSecond = refillPerSecond == 0 ? 5 : refillPerSecond;
            logMaxPerSecond = logMaxPerSecond == null || logMaxPerSecond < 0 ? 20 : logMaxPerSecond;
        }

        /** 只关心令牌桶的调用方可省略日志闸门，缺省取 20。 */
        public RateLimit(int capacity, double refillPerSecond) {
            this(capacity, refillPerSecond, null);
        }
    }
}
