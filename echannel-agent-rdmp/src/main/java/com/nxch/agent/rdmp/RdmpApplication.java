package com.nxch.agent.rdmp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * RDMP 需求平台管理：独立启动入口（方案 C，默认端口 8084）。
 *
 * <p>编译期不依赖 echannel-agent-app/core/tools/model 任何类（ADR-20261213-01）。
 * V1.3 FR-03-06：启用 OpenFeign 做审批通过后的<b>单向运行时 HTTP 回调</b>，
 * Feign DTO 在 rdmp 内自定义同构实现，不引入 core 依赖；失败降级不阻塞审批。</p>
 */
@SpringBootApplication
@EnableFeignClients
public class RdmpApplication {

    public static void main(String[] args) {
        SpringApplication.run(RdmpApplication.class, args);
    }
}
