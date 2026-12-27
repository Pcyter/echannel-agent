package com.nxch.agent.graph.workflow;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内的需求工具实现，仅用于让流程在 MCP 工具面接入前可独立跑通。
 *
 * <p>生产实现由 {@code echannel-agent-rdmp} 暴露的受控 MCP 工具面提供（按节点绑定工具集、
 * 写操作默认拒绝）；接入真实数据面时以 {@code agent.workflow-tools.mode=rdmp} 显式切换到
 * {@code RdmpRequirementWorkflowTools}，不可依赖 {@code @ConditionalOnMissingBean}，
 * 否则组件扫描顺序会导致默认实现未注册。</p>
 */
@Component
@ConditionalOnProperty(name = "agent.workflow-tools.mode", havingValue = "local", matchIfMissing = true)
@Slf4j
public class LocalRequirementWorkflowTools implements RequirementWorkflowTools {

    private final Map<String, PersistedRequirement> persisted = new ConcurrentHashMap<>();
    private final Map<String, TransitionResult> transitions = new ConcurrentHashMap<>();

    @Override
    public ExistingRequirement precheckExisting(PrecheckCommand command) {
        log.info("本地工具：既有需求预检 id={} reqCode={}", command.requirementId(), command.reqCode());
        String id = command.requirementId() == null || command.requirementId().isBlank()
                ? command.reqCode() : command.requirementId();
        return new ExistingRequirement(id, command.reqCode(), "REVIEWING", 1);
    }

    @Override
    public TransitionResult transitionExisting(TransitionCommand command) {
        TransitionResult existing = transitions.get(command.workflowId());
        if (existing != null) {
            log.info("本地工具：命中流转幂等键，跳过重复流转 workflowId={}", command.workflowId());
            return existing;
        }
        String status = "reject".equals(command.action()) ? "REJECTED" : "SCHEDULED";
        TransitionResult result = new TransitionResult(command.requirementId(), command.reqCode(),
                status, command.expectedVersion() + 1);
        transitions.put(command.workflowId(), result);
        log.info("本地工具：既有需求已流转 workflowId={} id={} status={}",
                command.workflowId(), command.requirementId(), status);
        return result;
    }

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
