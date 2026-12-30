package com.nxch.agent.app.monolith;

import com.nxch.agent.graph.config.RequirementWorkflowToolsProperties;
import com.nxch.agent.graph.workflow.RdmpRequirementWorkflowTools;
import com.nxch.agent.graph.workflow.RequirementWorkflowTools;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * 模块化单体回退装配：{@code agent.monolith.inprocess=false} 时，
 * 进程内工作流工具关闭并回退为走需求平台 HTTP 接口的实现（需要独立服务在运行）。
 */
@Configuration
@ConditionalOnProperty(name = "agent.monolith.inprocess", havingValue = "false", matchIfMissing = true)
public class MonolithHttpFallbackConfig {

    @Bean
    @ConditionalOnProperty(name = "agent.workflow-tools.mode", havingValue = "inprocess")
    public RequirementWorkflowTools monolithHttpRequirementWorkflowTools(
            RequirementWorkflowToolsProperties properties) {
        return new RdmpRequirementWorkflowTools(properties.rdmpUrl(),
                Duration.ofMillis(properties.timeoutMs()), properties.defaultUserId(),
                properties.afterPersist());
    }
}
