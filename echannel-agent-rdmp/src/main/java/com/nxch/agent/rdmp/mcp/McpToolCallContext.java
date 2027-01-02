package com.nxch.agent.rdmp.mcp;

import com.nxch.agent.common.auth.AuthContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * MCP 工具调用的授权上下文：从当前 HTTP 请求头解析调用方身份与显式授权清单。
 *
 * <p>头约定：{@code X-User-Id}（调用方）、{@code X-Trace-Id}（链路追踪）、
 * {@code X-Allowed-Tools}（逗号分隔的已授权写工具名清单）。
 * 缺头时按未授权处理，写工具调用必被拒绝。</p>
 */
@Component
public class McpToolCallContext {

    public static final String HEADER_USER_ID = "X-User-Id";
    public static final String HEADER_TRACE_ID = "X-Trace-Id";
    public static final String HEADER_ALLOWED_TOOLS = "X-Allowed-Tools";

    /** 调用方用户标识：认证账号优先，仅受信内部通道接受 X-User-Id。 */
    public String userId() {
        String operator = AuthContext.operator();
        return "anonymous".equals(operator) ? header(HEADER_USER_ID) : operator;
    }

    /** 链路追踪标识；无请求上下文时为空。 */
    public String traceId() {
        return header(HEADER_TRACE_ID);
    }

    /** 调用方显式授权的写工具清单；未授权任何写工具时为空集合。 */
    public Set<String> allowedTools() {
        String raw = header(HEADER_ALLOWED_TOOLS);
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        Set<String> tools = new LinkedHashSet<>();
        Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .forEach(tools::add);
        return Set.copyOf(tools);
    }

    private String header(String name) {
        HttpServletRequest request = currentRequest();
        if (request == null) {
            return null;
        }
        String value = request.getHeader(name);
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static HttpServletRequest currentRequest() {
        var attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servletAttributes)) {
            return null;
        }
        return servletAttributes.getRequest();
    }
}
