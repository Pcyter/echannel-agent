package com.nxch.agent.core.model;

import com.nxch.agent.core.guard.AuditLogger;
import com.nxch.agent.core.guard.Gatekeeper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 模型装配。业务只注入 ModelGateway（带守门），RawModelGateway 不对外暴露为主 Bean。
 */
@Configuration
public class ModelGatewayConfig {

    @Bean
    @Primary
    public ModelGateway modelGateway(RawModelGateway rawModelGateway,
                                     Gatekeeper gatekeeper,
                                     AuditLogger auditLogger) {
        return new GuardedModelGateway(rawModelGateway, gatekeeper, auditLogger);
    }
}
