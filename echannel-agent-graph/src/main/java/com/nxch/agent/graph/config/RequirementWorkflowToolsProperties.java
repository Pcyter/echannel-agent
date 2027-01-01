package com.nxch.agent.graph.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Graph 侧需求工作流工具的数据面选择。
 *
 * <p>{@code mode=local} 使用进程内实现，只够跑通流程、不写业务库；
 * {@code mode=rdmp} 走需求平台受控 REST 接口，预检与流转会真正改变业务库状态。</p>
 *
 * @param mode       数据面实现：{@code local}（默认）或 {@code rdmp}
 * @param rdmpUrl    需求平台基地址
 * @param timeoutMs  单次调用超时（毫秒）
 * @param defaultUserId 调用方未提供身份时的兜底操作人
 * @param afterPersist 新建需求落库后的动作：{@code submit-review}（默认，交回评审队列）或 {@code none}（保持 DRAFT）
 * @param rdmpInternalToken 调用 RDMP 的内部服务凭证（对应请求头 X-Internal-Token）
 */
@ConfigurationProperties(prefix = "agent.workflow-tools")
public record RequirementWorkflowToolsProperties(
        String mode,
        String rdmpUrl,
        long timeoutMs,
        String defaultUserId,
        String afterPersist,
        String rdmpInternalToken) {

    public RequirementWorkflowToolsProperties {
        mode = (mode == null || mode.isBlank()) ? "local" : mode.trim().toLowerCase();
        rdmpUrl = (rdmpUrl == null || rdmpUrl.isBlank()) ? "http://localhost:8084" : rdmpUrl.trim();
        timeoutMs = timeoutMs <= 0 ? 5000L : timeoutMs;
        defaultUserId = (defaultUserId == null || defaultUserId.isBlank())
                ? "workflow-agent" : defaultUserId.trim();
        afterPersist = (afterPersist == null || afterPersist.isBlank())
                ? "submit-review" : afterPersist.trim().toLowerCase();
        rdmpInternalToken = rdmpInternalToken == null ? "" : rdmpInternalToken.trim();
    }

    public boolean rdmp() {
        return "rdmp".equals(mode);
    }
}
