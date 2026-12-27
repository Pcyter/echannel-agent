package com.nxch.agent.graph.workflow;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 进程内桩实现的行为边界：能力只覆盖「把流程跑通」，不具备真实读写。
 *
 * <p>重点锁定既有需求预检必须显式拒绝，而不是返回自造的状态与版本。</p>
 */
class LocalRequirementWorkflowToolsTest {

    private final LocalRequirementWorkflowTools tools = new LocalRequirementWorkflowTools();

    @Test
    @DisplayName("既有需求预检：桩实现直接拒绝并给出切换指引，不返回编造的状态与版本")
    void precheckExistingIsRejectedWithSwitchHint() {
        assertThatThrownBy(() -> tools.precheckExisting(
                new RequirementWorkflowTools.PrecheckCommand(
                        "282", "REQ-20261227-0085", "trace-1", "web-console")))
                .isInstanceOf(WorkflowToolUnavailableException.class)
                // 提示必须带上配置键，运维看到就能直接改，不必翻代码
                .hasMessageContaining("agent.workflow-tools.mode=local")
                .hasMessageContaining("RDMP_URL");
    }

    @Test
    @DisplayName("新建需求落库：桩实现仍按 workflowId 幂等返同一需求标识")
    void persistRequirementStaysIdempotentInMemory() {
        RequirementWorkflowTools.PersistCommand command = new RequirementWorkflowTools.PersistCommand(
                "wf-1", "标题", "描述", "P1", "分析", "同意", "trace-1", "web-console", "reviewer-1");

        String first = tools.persistRequirement(command).requirementId();
        String second = tools.persistRequirement(command).requirementId();

        assertThat(first).startsWith("REQ-");
        assertThat(second).isEqualTo(first);
    }
}
