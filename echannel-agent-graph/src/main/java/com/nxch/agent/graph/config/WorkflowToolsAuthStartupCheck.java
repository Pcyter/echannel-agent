package com.nxch.agent.graph.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Graph 启动自检：缺少 RDMP 内部服务凭证时明确告警，说明需求工作流将无法通过认证。
 * 日志不输出凭证值。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WorkflowToolsAuthStartupCheck implements ApplicationRunner {

    static final String CONFIG_KEY =
            "WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN / agent.workflow-tools.rdmp-internal-token";

    private final RequirementWorkflowToolsProperties properties;

    @Override
    public void run(ApplicationArguments args) {
        if (properties.rdmpInternalToken().isBlank()) {
            log.warn("需求工作流内部服务凭证未配置（{} 为空）：Graph 需求工作流访问 RDMP 时将缺少服务凭证（1013）。"
                    + "请与 RDMP、Runtime 使用相同的内部凭证配置。", CONFIG_KEY);
        } else {
            log.info("需求工作流内部服务凭证已配置（{}）。", CONFIG_KEY);
        }
    }
}
