package com.nxch.agent.rdmp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.Map;

/**
 * RDMP 需求平台管理：独立启动入口（方案 C，默认端口 8084）。
 *
 * <p>编译期不依赖 echannel-agent-app/core/tools/model 任何类（ADR-20261213-01），
 * 运行期也不向 app 发起任何调用：需求审批只做本地状态流转与历史留痕。</p>
 */
@SpringBootApplication
public class RdmpApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(RdmpApplication.class);
        application.setDefaultProperties(Map.of(
                "spring.application.name", "echannel-agent-rdmp",
                "server.port", "8084",
                "spring.config.import",
                "classpath:config/logging.yml,classpath:config/datasource.yml,classpath:config/rdmp.yml",
                "agent.rdmp.standalone", "true"
        ));
        application.run(args);
    }
}
