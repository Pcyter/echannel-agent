package com.nxch.agent.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * V1.3 G06 后端网关启动入口（方案 12，决策 D1/D4）。
 *
 * <p>独立进程监听 8080，前端只配一个出口；路由 yml 配置，预置路由只读。</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
