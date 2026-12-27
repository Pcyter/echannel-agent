package com.nxch.agent.graph.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Graph 服务的 A2A 互联配置：自身 AgentCard 地址与问答运行时委托参数。
 *
 * @param baseUrl           本服务 AgentCard 声明的外部基地址
 * @param runtimeUrl        独立 AgentScope 问答运行时的 A2A 基地址
 * @param delegateTimeoutMs 单次委托往返与轮询总超时（毫秒）
 * @param delegateEnabled   是否启用委托分析；关闭时退回本地只读实现
 */
@ConfigurationProperties(prefix = "agent.a2a")
public record GraphA2aProperties(
        String baseUrl,
        String runtimeUrl,
        long delegateTimeoutMs,
        Boolean delegateEnabled) {

    public GraphA2aProperties {
        baseUrl = (baseUrl == null || baseUrl.isBlank()) ? "http://localhost:8085" : baseUrl.trim();
        runtimeUrl = (runtimeUrl == null || runtimeUrl.isBlank()) ? "http://localhost:8082" : runtimeUrl.trim();
        delegateTimeoutMs = delegateTimeoutMs <= 0 ? 15000L : delegateTimeoutMs;
        delegateEnabled = delegateEnabled == null || delegateEnabled;
    }
}
