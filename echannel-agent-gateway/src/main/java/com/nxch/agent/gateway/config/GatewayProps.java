package com.nxch.agent.gateway.config;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 探活目标与周期配置（G03），绑定 gateway.* 配置前缀。 */
@Component
@ConfigurationProperties(prefix = "gateway")
public class GatewayProps {

    private List<Probe> probes = new ArrayList<>();
    private Health health = new Health();
    private RateLimit rateLimit = new RateLimit();

    public List<Probe> getProbes() {
        return probes;
    }

    public void setProbes(List<Probe> probes) {
        this.probes = probes;
    }

    public Health getHealth() {
        return health;
    }

    public void setHealth(Health health) {
        this.health = health;
    }

    public RateLimit getRateLimit() {
        return rateLimit;
    }

    public void setRateLimit(RateLimit rateLimit) {
        this.rateLimit = rateLimit;
    }

    /** 单个探活目标。 */
    public static class Probe {
        private String id;
        private String name;
        private String uri;
        private String prefix;

        public String getId() {
            return id;
        }

        public void setId(String id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getUri() {
            return uri;
        }

        public void setUri(String uri) {
            this.uri = uri;
        }

        public String getPrefix() {
            return prefix;
        }

        public void setPrefix(String prefix) {
            this.prefix = prefix;
        }
    }

    /** 探活调度参数。 */
    public static class Health {
        private int intervalMs = 30000;
        private int timeoutMs = 2000;

        public int getIntervalMs() {
            return intervalMs;
        }

        public void setIntervalMs(int intervalMs) {
            this.intervalMs = intervalMs;
        }

        public int getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(int timeoutMs) {
            this.timeoutMs = timeoutMs;
        }
    }

    /**
     * Agent 路由全局限流参数（TASK-20261220-gateway-cleanup-ratelimit）。
     * 单机令牌桶：容量 burst，按 refillPerSecond 补充；详见 ADR-20261220-03。
     */
    public static class RateLimit {
        /** 桶容量（突发上限），默认 10。 */
        private int capacity = 10;
        /** 每秒补充令牌数，默认 5。 */
        private double refillPerSecond = 5;

        public int getCapacity() {
            return capacity;
        }

        public void setCapacity(int capacity) {
            this.capacity = capacity;
        }

        public double getRefillPerSecond() {
            return refillPerSecond;
        }

        public void setRefillPerSecond(double refillPerSecond) {
            this.refillPerSecond = refillPerSecond;
        }
    }
}
