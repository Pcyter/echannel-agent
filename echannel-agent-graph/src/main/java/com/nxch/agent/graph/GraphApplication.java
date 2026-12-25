package com.nxch.agent.graph;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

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
        SpringApplication.run(GraphApplication.class, args);
    }
}
