package com.nxch.agent.graph.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Locale;

/**
 * 流程检查点（checkpoint）存储配置。
 *
 * @param type   存储类型：{@code memory}（进程内，重启丢失）或 {@code file}（文件目录，重启可恢复）
 * @param folder {@code file} 模式下的检查点目录
 */
@ConfigurationProperties(prefix = "graph.checkpoint")
public record WorkflowCheckpointProperties(String type, String folder) {

    public WorkflowCheckpointProperties {
        type = (type == null || type.isBlank()) ? "file" : type.trim().toLowerCase(Locale.ROOT);
        folder = (folder == null || folder.isBlank())
                ? "./data/graph-checkpoints"
                : folder.trim();
    }
}
