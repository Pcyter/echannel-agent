package com.nxch.agent.rdmp.mcp;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 受控 MCP 工具面的装配。
 */
@Configuration
public class McpToolConfig {

    /**
     * 落库幂等登记表。
     *
     * <p>演示环境用进程内存储；生产可替换为与 RDMP 业务库同源的持久化实现，
     * 接口不变，不影响调用方。</p>
     */
    @Bean
    public McpPersistIdempotency mcpPersistIdempotency() {
        return new McpPersistIdempotency();
    }
}
