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

    /**
     * 既有需求评审预检：桩实现不具备真实读取能力，直接拒绝而不是返回编造的状态与版本。
     *
     * <p>桩只能自造 {@code REVIEWING + version 1} 这类常量：一旦参与真实评审，版本乐观锁会
     * 把正确的新版本误判成「已被他人修改」，状态校验也会拿假状态放行真实的驳回。让配置问题
     * 以明确原因暴露在界面上，比返回假数据更安全。</p>
     */
    @Override
    public ExistingRequirement precheckExisting(PrecheckCommand command) {
        log.warn("本地工具：拒绝既有需求预检 id={} reqCode={}，当前为进程内桩实现，需切换 agent.workflow-tools.mode=rdmp",
                command.requirementId(), command.reqCode());
        throw new WorkflowToolUnavailableException(
                "当前服务使用进程内演示工具（agent.workflow-tools.mode=local），读不到需求平台的真实状态与版本，"
                        + "无法执行既有需求评审；请把该服务切换为 mode=rdmp 并确认 RDMP_URL 指向需求平台后重试");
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
