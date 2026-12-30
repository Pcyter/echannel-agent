package com.nxch.agent.app;

import com.nxch.agent.gateway.GatewayApplication;
import com.nxch.agent.graph.GraphApplication;
import com.nxch.agent.rdmp.RdmpApplication;
import com.nxch.agent.runtime.RuntimeApplication;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

@SpringBootApplication
@ConfigurationPropertiesScan("com.nxch.agent")
@MapperScan("com.nxch.agent.rdmp.mapper")
@ComponentScan(basePackages = "com.nxch.agent",
        excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                classes = {RuntimeApplication.class, GraphApplication.class,
                        RdmpApplication.class, GatewayApplication.class}))
public class AgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(AgentApplication.class, args);
    }
}
