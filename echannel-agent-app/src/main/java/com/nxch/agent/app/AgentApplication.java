package com.nxch.agent.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.ComponentScan;

/**
 * 模块化单体唯一入口：进程内装配 common/core/runtime/graph/rdmp 全部能力，默认监听 8080。
 */
@SpringBootApplication
@ConfigurationPropertiesScan("com.nxch.agent")
@ComponentScan("com.nxch.agent")
@MapperScan("com.nxch.agent.rdmp.mapper")
public class AgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(AgentApplication.class, args);
    }
}
