package com.nxch.agent.core.tool;

import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 工具注册表。默认拒绝：只有经 Spring 发现的 AgentTool Bean 才可被调用。
 * 未注册的工具一律抛 ToolNotAllowedException，不提供动态注册后门。
 */
@Component
public class ToolRegistry {

    private final Map<String, AgentTool<?, ?>> tools = new LinkedHashMap<>();

    public ToolRegistry(List<AgentTool<?, ?>> discovered) {
        for (AgentTool<?, ?> tool : discovered) {
            register(tool);
        }
    }

    private void register(AgentTool<?, ?> tool) {
        if (tool.name() == null || tool.name().isBlank()) {
            throw new IllegalStateException("工具名不能为空: " + tool.getClass().getName());
        }
        if (!tool.name().matches("[a-z][a-z0-9_]*")) {
            throw new IllegalStateException("工具名必须是 snake_case: " + tool.name());
        }
        if (tools.containsKey(tool.name())) {
            throw new IllegalStateException("工具名重复: " + tool.name());
        }
        tools.put(tool.name(), tool);
    }

    public Optional<AgentTool<?, ?>> find(String name) {
        return Optional.ofNullable(tools.get(name));
    }

    public AgentTool<?, ?> require(String name) {
        return find(name).orElseThrow(() -> new ToolNotAllowedException(name, "工具未注册"));
    }

    /**
     * 越权校验：工具必须在会话白名单内，且权限级别在允许集合内。
     */
    public AgentTool<?, ?> require(String name, Set<String> allowedTools, Set<Permission> allowedPermissions) {
        AgentTool<?, ?> tool = require(name);
        if (allowedTools != null && !allowedTools.isEmpty() && !allowedTools.contains(name)) {
            throw new ToolNotAllowedException(name, "不在当前会话授权清单内");
        }
        if (allowedPermissions != null && !allowedPermissions.contains(tool.permission())) {
            throw new ToolNotAllowedException(name, "权限级别不允许: " + tool.permission());
        }
        return tool;
    }

    @SuppressWarnings("unchecked")
    public Object invoke(String name, Object input, ToolContext ctx) {
        AgentTool<Object, Object> tool = (AgentTool<Object, Object>) require(name);
        return tool.invoke(input, ctx);
    }

    public Set<String> names() {
        return Collections.unmodifiableSet(tools.keySet());
    }

    public int size() {
        return tools.size();
    }
}
