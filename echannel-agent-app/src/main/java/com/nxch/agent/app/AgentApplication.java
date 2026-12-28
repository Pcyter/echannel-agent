package com.nxch.agent;

import com.nxch.agent.common.startup.StartupReportAutoConfiguration;
import com.nxch.agent.runtime.RuntimeApplication;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;

@SpringBootConfiguration
@EnableAutoConfiguration
@AutoConfigurationPackage
// 排除两项，避免与自动配置/独立入口重复注册：
// RuntimeApplication —— runtime 有自己的启动入口，不能在本进程里当配置类；
// StartupReportAutoConfiguration —— common 的自动配置已由清单导入，组件扫描再扫一次会重复注册同名 bean。
@ComponentScan(basePackages = "com.nxch.agent",
        excludeFilters = @ComponentScan.Filter(type = FilterType.ASSIGNABLE_TYPE,
                classes = {RuntimeApplication.class, StartupReportAutoConfiguration.class}))
@ConfigurationPropertiesScan
public class AgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(AgentApplication.class, args);
    }
}
