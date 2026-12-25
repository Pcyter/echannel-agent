package com.nxch.agent.graph.workflow;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内的需求工具实现，仅用于让流程在 MCP 工具面接入前可独立跑通。
 *
 * <p>生产实现由 {@code echannel-agent-rdmp} 暴露的受控 MCP 工具面提供（按节点绑定工具集、
 * 写操作默认拒绝）；接入真实 MCP 工具适配器时须通过配置条件替换本默认 Bean，
 * 不可依赖 {@code @ConditionalOnMissingBean}，否则组件扫描顺序会导致默认实现未注册。</p>
 */
@Component
public class LocalRequirementWorkflowTools implements RequirementWorkflowTools {

    private static final Logger log = LoggerFactory.getLogger(LocalRequirementWorkflowTools.class);

    private final Map<String, PersistedRequirement> persisted = new ConcurrentHashMap<>();

    @Override
    public List<String> findSimilarRequirements(String title) {
        log.info("本地工具：查询可参考的历史需求 title={}", title);
        return List.of();
    }

    @Override
    public PersistedRequirement persistRequirement(PersistCommand command) {
        PersistedRequirement existing = persisted.get(command.workflowId());
        if (existing != null) {
            log.info("本地工具：命中幂等键，跳过重复落库 workflowId={}", command.workflowId());
            return existing;
        }
        PersistedRequirement created = new PersistedRequirement("REQ-" + UUID.randomUUID());
        persisted.put(command.workflowId(), created);
        log.info("本地工具：需求已落库 workflowId={} requirementId={}",
                command.workflowId(), created.requirementId());
        return created;
    }
}
