package com.nxch.agent.graph;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

import java.util.Map;

/**
 * 需求审批工作流服务。
 *
 * <p>承载「需求提交 → 需求分析 → 审批意见生成 → 落库」的状态图，与独立问答运行时服务
 * 通过 A2A 协议互联。</p>
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class GraphApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(GraphApplication.class);
        application.setDefaultProperties(Map.of(
                "spring.application.name", "echannel-agent-graph",
                "server.port", "8085",
                "spring.config.import", "classpath:config/logging.yml,classpath:config/graph.yml",
                "agent.workflow-tools.mode", "rdmp",
                "agent.a2a.base-url", "http://localhost:8085",
                "agent.graph.standalone", "true",
                "agent.graph.a2a.endpoint-prefix", ""
        ));
        application.run(args);
    }
}
