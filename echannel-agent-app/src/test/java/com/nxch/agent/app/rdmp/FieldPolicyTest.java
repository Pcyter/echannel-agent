package com.nxch.agent.app.rdmp;

import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FieldPolicyTest {

    @Test
    void projectCreateDeclaresGenerableCodeAndUserSuppliedName() {
        assertThat(ToolFieldPolicy.kind("rdmp_project_create", "projectCode"))
                .isEqualTo(ToolFieldPolicy.Kind.GENERABLE);
        assertThat(ToolFieldPolicy.kind("rdmp_project_create", "name"))
                .isEqualTo(ToolFieldPolicy.Kind.REQUIRED_USER);
        assertThat(ToolFieldPolicy.kind("rdmp_project_create", "description"))
                .isEqualTo(ToolFieldPolicy.Kind.OPTIONAL);
        assertThat(ToolFieldPolicy.generableFields("rdmp_project_create")).containsExactly("projectCode");
    }

    @Test
    void missingUserFieldsOnlyReportsRequiredUserFieldsNotYetCollected() {
        DialogueSlots slots = DialogueSlots.empty()
                .withTool("rdmp_project_create")
                .withField("name", "测试项目", DialogueSlots.SOURCE_USER);

        assertThat(ToolFieldPolicy.missingUserFields("rdmp_project_create", slots)).isEmpty();
        assertThat(ToolFieldPolicy.missingUserFields("rdmp_project_create", DialogueSlots.empty()))
                .contains("name");
        assertThat(ToolFieldPolicy.missingUserFields("rdmp_requirement_create", DialogueSlots.empty()))
                .containsExactly("title");
    }

    @Test
    void projectCreateToolStillEnforcesItsOwnValidation() {
        ProjectCreateTool tool = new ProjectCreateTool(Mockito.mock(RdmpClient.class));
        ToolContext ctx = new ToolContext("alice", "nxch", List.of(), "local", "s", "t", "tr");

        assertThatThrownBy(() -> tool.invoke(new ProjectCreateTool.Input("bad code", "x", null, null), ctx))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("projectCode 必填");
        assertThatThrownBy(() -> tool.invoke(new ProjectCreateTool.Input("GOOD_1", " ", null, null), ctx))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("name 必填");
    }
}
