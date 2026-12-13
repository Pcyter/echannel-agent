package com.nxch.agent.rdmp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * RDMP 需求平台管理：独立启动入口（方案 C，默认端口 8084）。
 * 不依赖 echannel-agent-app/core/tools/model 任何类（ADR-20261213-01）。
 */
@SpringBootApplication
public class RdmpApplication {

    public static void main(String[] args) {
        SpringApplication.run(RdmpApplication.class, args);
    }
}
