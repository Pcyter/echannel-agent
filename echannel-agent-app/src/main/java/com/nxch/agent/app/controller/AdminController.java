package com.nxch.agent.app.controller;

import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.ToolRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端 HTTP 入口（前缀 {@code /api/v1/admin}），只读。
 *
 * <p>提供工具清单与健康摘要两个查询端点；写操作一律不在此层，审批走图工作流的中断点。
 * 依赖 {@link ToolRegistry}、{@link SessionStore} 与 {@link AgentProperties}，本类不改任何存储。</p>
 */
@RestController
@RequestMapping("/api/v1/admin")
@RequiredArgsConstructor
public class AdminController {

    private final ToolRegistry toolRegistry;
    private final SessionStore sessionStore;
    private final AgentProperties properties;

    /**
     * GET {@code /api/v1/admin/tools}：列出已注册工具的名称、权限、超时、结果上限与描述。
     * 只读，无前置条件；返回 {@code code=0} 与工具清单，不暴露工具实现细节。
     */
    @GetMapping("/tools")
    public ApiResponse<List<Map<String, Object>>> tools() {
        List<Map<String, Object>> data = toolRegistry.names().stream()
                .map(name -> {
                    AgentTool<?, ?> tool = toolRegistry.require(name);
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("name", tool.name());
                    item.put("permission", tool.permission().name());
                    item.put("timeoutSeconds", tool.timeout().toSeconds());
                    item.put("maxResultBytes", tool.maxResultBytes());
                    item.put("description", tool.description());
                    return item;
                })
                .toList();
        return ApiResponse.ok(data);
    }

    /**
     * GET {@code /api/v1/admin/health/summary}：返回环境、模型提供方、会话存储、工具数与默认守卫级别。
     * 只读，无前置条件；用于管理端概览展示，不返回口令或内部地址。
     */
    @GetMapping("/health/summary")
    public ApiResponse<Map<String, Object>> summary() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("env", properties.env());
        data.put("modelProvider", properties.model().provider());
        data.put("sessionStore", sessionStore.type());
        data.put("toolCount", toolRegistry.size());
        data.put("guardDefaultClass", properties.guard().defaultClass());
        return ApiResponse.ok(data);
    }
}
