package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolException;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FieldPolicyTest {

    @Test
    void requirementCreateRequiresOnlyTitle() {
        assertThat(ToolFieldPolicy.kind("rdmp_requirement_create", "title"))
                .isEqualTo(ToolFieldPolicy.Kind.REQUIRED_USER);
        assertThat(ToolFieldPolicy.kind("rdmp_requirement_create", "description"))
                .isEqualTo(ToolFieldPolicy.Kind.OPTIONAL);
        assertThat(ToolFieldPolicy.requiredUserFields("rdmp_requirement_create")).containsExactly("title");
    }

    @Test
    void missingUserFieldsOnlyReportsRequiredUserFieldsNotYetCollected() {
        DialogueSlots slots = DialogueSlots.empty()
                .withTool("rdmp_requirement_create")
                .withField("rdmp_requirement_create", "title", "登录失败重试", DialogueSlots.SOURCE_USER);

        assertThat(ToolFieldPolicy.missingUserFields("rdmp_requirement_create", slots)).isEmpty();
        assertThat(ToolFieldPolicy.missingUserFields("rdmp_requirement_create", DialogueSlots.empty()))
                .containsExactly("title");
        assertThat(ToolFieldPolicy.missingUserFields("rdmp_requirement_approve", DialogueSlots.empty()))
                .containsExactly("id");
    }

    @Test
    void resolvedTargetSatisfiesResolvableIdWithoutAskingUser() {
        // 编码已解析（resolved 来源）时不再判 id 缺失（任务 2.3 断言）
        DialogueSlots resolved = DialogueSlots.empty()
                .withField("rdmp_requirement_approve", "reqCode", "REQ-20261213-0006", DialogueSlots.SOURCE_RESOLVED);
        assertThat(ToolFieldPolicy.missingUserFields("rdmp_requirement_approve", resolved)).isEmpty();

        // 用户直接给了 id 也满足
        DialogueSlots given = DialogueSlots.empty()
                .withField("rdmp_requirement_approve", "id", "6", DialogueSlots.SOURCE_USER);
        assertThat(ToolFieldPolicy.missingUserFields("rdmp_requirement_approve", given)).isEmpty();

        // 什么都没有时按缺失处理
        assertThat(ToolFieldPolicy.missingUserFields("rdmp_requirement_approve", DialogueSlots.empty()))
                .containsExactly("id");
    }

    @Test
    void rejectRequiresRemarkAndResolvableTarget() {
        assertThat(ToolFieldPolicy.missingUserFields("rdmp_requirement_reject", DialogueSlots.empty()))
                .containsExactlyInAnyOrder("id", "remark");
        DialogueSlots withRemarkOnly = DialogueSlots.empty()
                .withField("rdmp_requirement_reject", "remark", "需求不明确", DialogueSlots.SOURCE_USER);
        assertThat(ToolFieldPolicy.missingUserFields("rdmp_requirement_reject", withRemarkOnly))
                .containsExactly("id");
        assertThat(ToolFieldPolicy.kind("rdmp_requirement_reject", "remark"))
                .isEqualTo(ToolFieldPolicy.Kind.REQUIRED_USER);
        assertThat(ToolFieldPolicy.kind("rdmp_requirement_approve", "id"))
                .isEqualTo(ToolFieldPolicy.Kind.REQUIRED_RESOLVABLE);
    }

    @Test
    void requirementCreateToolStillEnforcesItsOwnValidation() {
        RequirementCreateTool tool = new RequirementCreateTool(Mockito.mock(RdmpClient.class));
        ToolContext ctx = new ToolContext("alice", "nxch", List.of(), "local", "s", "t", "tr");

        assertThatThrownBy(() -> tool.invoke(new RequirementCreateTool.Input(null, "描述", null, null, null, null, null), ctx))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("title 必填");
        assertThatThrownBy(() -> tool.invoke(new RequirementCreateTool.Input("  ", null, null, null, null, null, null), ctx))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("title 必填");
    }
}
