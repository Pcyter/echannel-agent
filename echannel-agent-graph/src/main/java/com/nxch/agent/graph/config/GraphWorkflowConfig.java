package com.nxch.agent.graph.config;

import com.alibaba.cloud.ai.graph.checkpoint.BaseCheckpointSaver;
import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.alibaba.cloud.ai.graph.checkpoint.savers.file.FileSystemSaver;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import com.nxch.agent.graph.workflow.NodeToolPermissions;
import com.nxch.agent.graph.workflow.RequirementAnalysisDelegator;
import com.nxch.agent.graph.workflow.RequirementApprovalGraph;
import com.nxch.agent.graph.workflow.RequirementWorkflowTools;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 工作流运行时装配：检查点存储与状态图 Bean。
 */
@Configuration
@Slf4j
public class GraphWorkflowConfig {

    /**
     * 检查点存储：默认落文件目录，使流程在服务重启后仍可从中断点恢复。
     */
    @Bean
    public BaseCheckpointSaver graphCheckpointSaver(WorkflowCheckpointProperties properties)
            throws Exception {
        if ("memory".equals(properties.type())) {
            log.info("流程检查点使用内存存储，重启后不可恢复");
            return MemorySaver.builder().build();
        }
        Path folder = Path.of(properties.folder());
        Files.createDirectories(folder);
        log.info("流程检查点使用文件存储 folder={}", folder.toAbsolutePath());
        return FileSystemSaver.builder().targetFolder(folder).build();
    }

    /** 需求审批状态图。 */
    @Bean
    public RequirementApprovalGraph requirementApprovalGraph(
            RequirementWorkflowTools tools,
            BaseCheckpointSaver saver,
            RequirementAnalysisDelegator delegator) throws GraphStateException {
        return new RequirementApprovalGraph(tools, saver, NodeToolPermissions.defaults(), delegator);
    }
}
