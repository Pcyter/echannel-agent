package com.nxch.agent.core.tool;

import java.util.List;

/**
 * 工具调用上下文。所有工具必须依赖该上下文做越权判定与审计，禁止从全局静态变量取用户信息。
 */
public record ToolContext(
        String userId,
        String tenantId,
        List<String> roles,
        String env,
        String sessionId,
        String taskId,
        String traceId
) {

    public ToolContext {
        roles = roles == null ? List.of() : List.copyOf(roles);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }

    public boolean isProd() {
        return "prod".equalsIgnoreCase(env);
    }
}
