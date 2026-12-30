package com.nxch.agent.runtime;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

import java.util.Map;

/**
 * 独立 AgentScope 问答服务入口（:8082）。
 *
 * <p>只装配运行时职责（对话运行时、工具执行、会话与历史存储、追踪与配置），
 * 不装配 app 的 Web 编排层。本服务的类一律位于 {@code com.nxch.agent.runtime.*}，
 * 不再借用 app 的包名（B1 包边界，remediate-dev-standards-violations）。</p>
 */
@SpringBootApplication(scanBasePackages = {
        "com.nxch.agent.runtime",
        "com.nxch.agent.core"
})
@ConfigurationPropertiesScan(basePackages = "com.nxch.agent.runtime")
public class RuntimeApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(RuntimeApplication.class);
        application.setDefaultProperties(Map.of(
                "spring.application.name", "echannel-agent-runtime",
                "server.port", "8082",
                "spring.profiles.active", "newland",
                "spring.config.import",
                "classpath:config/logging.yml,classpath:config/redis.yml,classpath:config/runtime.yml",
                "agent.runtime.standalone", "true",
                "agent.runtime.a2a.endpoint-prefix", ""
        ));
        application.run(args);
    }
}
