package com.nxch.agent.core.model;

import com.nxch.agent.core.guard.AuditLogger;
import com.nxch.agent.core.guard.Gatekeeper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/**
 * 模型装配。业务只注入 ModelGateway（带守门），RawModelGateway 不对外暴露为主 Bean。
 *
 * <p>{@code agent.model.routing.enabled=false} 时保持原单通道装配；
 * 开启时由运行时注册表构造多通道并发布不可变路由快照，支持管理端热更新。</p>
 */
@Configuration
public class ModelGatewayConfig {

    /** 智谱单通道 profile：复用通用 OpenAI 兼容适配器，无需独立厂商适配类。 */
    @Bean
    @ConditionalOnProperty(name = "agent.model.provider", havingValue = "zhipu")
    public RawModelGateway zhipuRawModelGateway(
            @Value("${agent.model.zhipu.base-url:https://open.bigmodel.cn/api/paas/v4}") String baseUrl,
            @Value("${agent.model.zhipu.api-key:}") String apiKey,
            @Value("${agent.model.zhipu.model:glm-4.7-flash}") String model,
            @Value("${agent.model.zhipu.timeout-ms:3000}") long timeoutMs,
            @Value("${agent.model.zhipu.read-timeout-ms:60000}") long readTimeoutMs) {
        return new OpenAiCompatibleRawModelGateway("zhipu", baseUrl, apiKey, model, false,
                timeoutMs, readTimeoutMs);
    }

    /** 多通道路由开启时暴露注册表，供管理端配置与连通性测试使用。 */
    @Bean
    @ConditionalOnProperty(name = "agent.model.routing.enabled", havingValue = "true")
    public ModelRegistry modelRegistry(Gatekeeper gatekeeper, AuditLogger auditLogger,
                                       @Value("${agent.model.routing.config-file:./data/model-config/model-config.json}") String configFile,
                                       @Value("${agent.model.routing.vision:zhipu-vision}") String vision,
                                       @Value("${agent.model.routing.reasoning:newland}") String reasoning,
                                       @Value("${agent.model.routing.lightweight:zhipu-flash}") String lightweight,
                                       @Value("${agent.model.routing.fallback:zhipu-flash}") String fallback) {
        ModelRegistry registry = new ModelRegistry(
                new ModelConfigStore(configFile), gatekeeper, auditLogger,
                new ModelRegistry.RoutingDefaults(vision, reasoning, lightweight, fallback));
        registry.reload();
        return registry;
    }

    @Bean
    @Primary
    public ModelGateway modelGateway(RawModelGateway rawModelGateway,
                                     Gatekeeper gatekeeper,
                                     AuditLogger auditLogger,
                                     ObjectProvider<ModelRegistry> registryProvider) {
        ModelRegistry registry = registryProvider.getIfAvailable();
        if (registry != null) {
            return new RoutingModelGateway(registry, new RuleBasedModelRouter());
        }
        return new GuardedModelGateway(rawModelGateway, gatekeeper, auditLogger);
    }
}
