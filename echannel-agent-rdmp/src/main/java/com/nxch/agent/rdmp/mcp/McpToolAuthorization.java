package com.nxch.agent.rdmp.mcp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 受控 MCP 工具面的授权口径。
 *
 * <p>默认拒绝：工具必须显式声明 {@link Permission}，调用方必须携带
 * {@code X-User-Id} 与 {@code X-Trace-Id}，写工具还必须在 {@code X-Allowed-Tools}
 * 中显式列出工具名。只读工具无需额外授权，但仍需通过调用方身份校验。</p>
 *
 * <p>该口径与既有 {@code ToolRegistry.require} / {@code AuthorizingAgentTool}
 * 的 default-deny 语义一致：来自内部服务的调用不因「来自对端」而放宽。</p>
 */
public final class McpToolAuthorization {

    /** 只读工具：查询类，调用方身份校验后放行。 */
    public static final String PERMISSION_READ_ONLY = "read_only";

    /** 写工具：落库类，必须在 allowedTools 中显式授权。 */
    public static final String PERMISSION_WRITE = "write";

    /** 工具声明：名称、权限与面向调用方的说明。 */
    public record ToolDescriptor(String name, String permission, String description) {

        public ToolDescriptor {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("工具名不能为空");
            }
            if (!PERMISSION_READ_ONLY.equals(permission) && !PERMISSION_WRITE.equals(permission)) {
                throw new IllegalArgumentException("未知工具权限级别: " + permission);
            }
        }

        public boolean isWrite() {
            return PERMISSION_WRITE.equals(permission);
        }
    }

    /** 工具清单：名称 → 声明。 */
    public static final class Registry {

        private final Map<String, ToolDescriptor> tools = new LinkedHashMap<>();

        public Registry register(ToolDescriptor descriptor) {
            if (tools.containsKey(descriptor.name())) {
                throw new IllegalStateException("工具名重复: " + descriptor.name());
            }
            tools.put(descriptor.name(), descriptor);
            return this;
        }

        public ToolDescriptor require(String name) {
            ToolDescriptor descriptor = tools.get(name);
            if (descriptor == null) {
                throw new ToolNotAuthorizedException(name, "工具未注册");
            }
            return descriptor;
        }

        public Set<String> names() {
            return Set.copyOf(tools.keySet());
        }

        public List<ToolDescriptor> all() {
            return List.copyOf(tools.values());
        }
    }

    /**
     * 授权判定：默认拒绝。
     *
     * @param descriptor      被调工具声明
     * @param allowedTools    调用方显式授权的工具名清单；为空表示未授权任何写工具
     * @param userId          调用方用户标识，必须非空
     * @param traceId         链路追踪标识，必须非空
     */
    public static void authorize(ToolDescriptor descriptor,
                                 Set<String> allowedTools,
                                 String userId,
                                 String traceId) {
        if (userId == null || userId.isBlank()) {
            throw new ToolNotAuthorizedException(descriptor.name(), "缺少调用方身份");
        }
        if (traceId == null || traceId.isBlank()) {
            throw new ToolNotAuthorizedException(descriptor.name(), "缺少链路追踪标识");
        }
        if (descriptor.isWrite() && (allowedTools == null || !allowedTools.contains(descriptor.name()))) {
            throw new ToolNotAuthorizedException(descriptor.name(), "写操作须显式授权");
        }
    }

    private McpToolAuthorization() {
    }
}
