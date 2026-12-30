package com.nxch.agent.graph.config;

import com.nxch.agent.core.a2a.A2aClient;
import com.nxch.agent.core.a2a.HttpJsonRpcA2aClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.ConfigurationPropertiesAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Graph 侧 A2A 委托配置绑定与客户端注入。
 */
class GraphA2aClientConfigTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ConfigurationPropertiesAutoConfiguration.class))
            .withPropertyValues("agent.graph.standalone=true")
            .withUserConfiguration(GraphA2aClientConfig.class);

    @Test
    @DisplayName("默认配置绑定并注入指向运行时 8082 的 A2aClient")
    void defaultsBindAndInjectClient() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            GraphA2aProperties properties = context.getBean(GraphA2aProperties.class);
            assertThat(properties.runtimeUrl()).isEqualTo("http://localhost:8082");
            assertThat(properties.connectTimeoutMs()).isEqualTo(2000L);
            assertThat(properties.delegateTimeoutMs()).isEqualTo(30000L);
            assertThat(properties.pollTimeoutMs()).isEqualTo(120000L);
            assertThat(properties.delegateEnabled()).isTrue();
            assertThat(context.getBean(A2aClient.class)).isInstanceOf(HttpJsonRpcA2aClient.class);
        });
    }

    @Test
    @DisplayName("环境变量可覆盖运行时地址、三类超时与开关")
    void overridesTakeEffect() {
        runner.withPropertyValues(
                "agent.a2a.runtime-url=http://localhost:18082",
                "agent.a2a.connect-timeout-ms=1500",
                "agent.a2a.delegate-timeout-ms=3000",
                "agent.a2a.poll-timeout-ms=45000",
                "agent.a2a.delegate-enabled=false"
        ).run(context -> {
            assertThat(context).hasNotFailed();
            GraphA2aProperties properties = context.getBean(GraphA2aProperties.class);
            assertThat(properties.runtimeUrl()).isEqualTo("http://localhost:18082");
            assertThat(properties.connectTimeoutMs()).isEqualTo(1500L);
            assertThat(properties.delegateTimeoutMs()).isEqualTo(3000L);
            assertThat(properties.pollTimeoutMs()).isEqualTo(45000L);
            assertThat(properties.delegateEnabled()).isFalse();
        });
    }
}
