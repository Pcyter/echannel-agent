package com.nxch.agent.graph.config;

import com.nxch.agent.graph.workflow.RdmpRequirementWorkflowTools;
import com.nxch.agent.graph.workflow.RequirementWorkflowTools;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * 需求工作流工具的数据面装配。
 *
 * <p>按 {@code agent.workflow-tools.mode} 显式二选一：默认 {@code local}（进程内实现，供单测与
 * 无业务库场景），{@code rdmp} 时注册走需求平台真实接口的实现。两个实现都用显式条件声明，
 * 不使用 {@code @ConditionalOnMissingBean}，避免组件扫描顺序导致默认实现未注册或双注册。</p>
 */
@Configuration
@EnableConfigurationProperties(RequirementWorkflowToolsProperties.class)
public class RequirementWorkflowToolsConfig {

    @Bean
    @ConditionalOnProperty(name = "agent.workflow-tools.mode", havingValue = "rdmp")
    public RequirementWorkflowTools rdmpRequirementWorkflowTools(RequirementWorkflowToolsProperties properties) {
        return new RdmpRequirementWorkflowTools(properties.rdmpUrl(),
                Duration.ofMillis(properties.timeoutMs()), properties.defaultUserId(),
                properties.afterPersist(), properties.rdmpInternalToken());
    }
}
