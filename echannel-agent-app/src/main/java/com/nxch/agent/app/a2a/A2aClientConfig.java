package com.nxch.agent.app.a2a;

import com.nxch.agent.core.a2a.A2aClient;
import com.nxch.agent.core.a2a.HttpJsonRpcA2aClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * app 侧 HTTP A2A 客户端装配。业务侧只依赖 {@link A2aClient} 接口，
 * 后续替换为 `spring-ai-agent` 实现时只改本配置类。
 *
 * <p>单体默认 {@code agent.monolith.inprocess=true} 使用进程内客户端；
 * 置为 false 时回退 HTTP 客户端（工作流分析委托与 {@code agent.runtime.mode=a2a} 共用）。</p>
 */
@Configuration
@ConditionalOnProperty(name = "agent.monolith.inprocess", havingValue = "false", matchIfMissing = true)
public class A2aClientConfig {

    @Bean
    public A2aClient a2aClient(
            @Value("${agent.a2a.runtime-url:http://localhost:8082}") String runtimeUrl,
            @Value("${agent.a2a.timeout-seconds:30}") long timeoutSeconds) {
        return new HttpJsonRpcA2aClient(runtimeUrl, Duration.ofSeconds(timeoutSeconds));
    }
}
