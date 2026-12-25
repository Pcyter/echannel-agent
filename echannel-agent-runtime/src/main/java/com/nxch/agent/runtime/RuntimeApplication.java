package com.nxch.agent.runtime;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.ComponentScan;

/**
 * 独立 AgentScope 问答服务入口（:8082）。
 *
 * <p>只装配运行时职责（对话运行时、工具执行、会话与历史存储、追踪与配置），
 * 不装配 app 的 Web 编排层；包路径保持与迁移前一致，使共享配置与既有契约不变。</p>
 */
@SpringBootApplication(scanBasePackages = {
        "com.nxch.agent.app.dialogue",
        "com.nxch.agent.app.rdmp",
        "com.nxch.agent.app.session",
        "com.nxch.agent.app.conversation",
        "com.nxch.agent.app.config",
        "com.nxch.agent.runtime",
        "com.nxch.agent.core",
        "com.nxch.agent.model",
        "com.nxch.agent.tools"
})
@ConfigurationPropertiesScan(basePackages = {
        "com.nxch.agent.app.config",
        "com.nxch.agent.runtime"
})
public class RuntimeApplication {

    public static void main(String[] args) {
        SpringApplication.run(RuntimeApplication.class, args);
    }
}
