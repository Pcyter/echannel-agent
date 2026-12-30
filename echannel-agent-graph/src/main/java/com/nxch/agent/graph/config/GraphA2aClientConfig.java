package com.nxch.agent.graph.config;

import com.nxch.agent.core.a2a.A2aClient;
import com.nxch.agent.core.a2a.HttpJsonRpcA2aClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Graph 侧 A2A 客户端装配：业务侧只依赖 {@link A2aClient} 端口，
 * 后续替换官方 SDK 时只改本配置类。
 *
 * <p>模块化单体中由 app 装配进程内 A2aClient，只有独立启动 graph 时才创建 HTTP 客户端。</p>
 */
@Configuration
@ConditionalOnProperty(name = "agent.graph.standalone", havingValue = "true", matchIfMissing = true)
@EnableConfigurationProperties(GraphA2aProperties.class)
public class GraphA2aClientConfig {

    @Bean
    public A2aClient runtimeA2aClient(GraphA2aProperties properties) {
        return new HttpJsonRpcA2aClient(properties.runtimeUrl(),
                Duration.ofMillis(properties.connectTimeoutMs()),
                Duration.ofMillis(properties.delegateTimeoutMs()));
    }
}
