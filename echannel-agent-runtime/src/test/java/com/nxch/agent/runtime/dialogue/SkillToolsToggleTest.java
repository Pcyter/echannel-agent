package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.runtime.config.AgentProperties.UserSkills;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 任务 3.6：user-skills 开关关闭时技能工具退出工具面（模型不可见即不可路由）。 */
class SkillToolsToggleTest {

    private static final List<String> RDMP_TOOLS = List.of(
            "rdmp_requirement_create", "rdmp_requirement_query",
            "rdmp_requirement_approve", "rdmp_requirement_reject");

    @Test
    void skillToolsRegisteredWhenEnabled() {
        List<String> names = AgentScopeDialogueRuntime.effectiveToolNames(new UserSkills());
        assertThat(names).containsAll(RDMP_TOOLS)
                .contains("user_skill_query", "user_skill_manage");
    }

    @Test
    void skillToolsDroppedWhenDisabled() {
        UserSkills disabled = new UserSkills(false, null, false, null, 0, 0, 0, 0, 0, 0, 0, 0, null, null);
        List<String> names = AgentScopeDialogueRuntime.effectiveToolNames(disabled);
        assertThat(names).containsExactlyInAnyOrderElementsOf(RDMP_TOOLS);
        // 全局开关关闭不影响个人工具面的判定口径（个人 enabled=false 即整体关闭技能工具）
        assertThat(AgentScopeDialogueRuntime.effectiveToolNames(null))
                .contains("user_skill_query");
    }
}
