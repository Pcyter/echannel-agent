package com.nxch.agent.app.rdmp;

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
    void projectToolsAreNoLongerDeclared() {
        assertThat(ToolFieldPolicy.requiredUserFields("rdmp_project_create")).isEmpty();
        assertThat(ToolFieldPolicy.generableFields("rdmp_project_create")).isEmpty();
        assertThat(ToolFieldPolicy.kind("rdmp_project_create", "projectCode"))
                .isEqualTo(ToolFieldPolicy.Kind.OPTIONAL);
        assertThat(ToolFieldPolicy.missingUserFields("rdmp_project_create", DialogueSlots.empty())).isEmpty();
        assertThat(ToolFieldPolicy.generableTools()).isEmpty();
    }

    @Test
    void missingUserFieldsOnlyReportsRequiredUserFieldsNotYetCollected() {
        DialogueSlots slots = DialogueSlots.empty()
                .withTool("rdmp_requirement_create")
                .withField("title", "登录失败重试", DialogueSlots.SOURCE_USER);

        assertThat(ToolFieldPolicy.missingUserFields("rdmp_requirement_create", slots)).isEmpty();
        assertThat(ToolFieldPolicy.missingUserFields("rdmp_requirement_create", DialogueSlots.empty()))
                .containsExactly("title");
        assertThat(ToolFieldPolicy.missingUserFields("rdmp_requirement_approve", DialogueSlots.empty()))
                .containsExactly("id");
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
