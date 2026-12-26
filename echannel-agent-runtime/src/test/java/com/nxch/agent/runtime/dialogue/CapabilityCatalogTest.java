package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.runtime.rdmp.RdmpClient;
import com.nxch.agent.runtime.rdmp.RequirementApproveTool;
import com.nxch.agent.runtime.rdmp.RequirementCreateTool;
import com.nxch.agent.runtime.rdmp.RequirementQueryTool;
import com.nxch.agent.runtime.rdmp.RequirementRejectTool;
import com.nxch.agent.core.runtime.DialoguePersona;
import com.nxch.agent.core.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 7.1：能力清单含「驳回需求」且不含内部工具名。 */
class CapabilityCatalogTest {

    private static ToolRegistry fullRegistry() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        return new ToolRegistry(List.of(
                new RequirementQueryTool(client),
                new RequirementCreateTool(client),
                new RequirementApproveTool(client),
                new RequirementRejectTool(client)));
    }

    @Test
    void capabilityListIncludesRejectWithoutInternalNames() {
        List<String> caps = CapabilityCatalog.capabilities(fullRegistry());

        assertThat(caps).contains("驳回需求（独立授权，必须填写驳回原因）");
        assertThat(caps).contains("审批需求（需单独授权）", "新增需求（需单独授权）");
        assertThat(caps).contains("查询需求");
        for (String cap : caps) {
            assertThat(cap).doesNotContain("rdmp_", "tool", "Tool");
        }
    }

    @Test
    void toolHintFeedsSystemPromptWithoutInternalToolNames() {
        String hint = CapabilityCatalog.toolHint(fullRegistry());
        String prompt = DialoguePersona.systemPrompt(hint);

        assertThat(prompt).contains("驳回需求", "审批需求");
        assertThat(prompt).doesNotContain("rdmp_requirement");
        for (String term : DialoguePersona.forbiddenTerms()) {
            assertThat(prompt).doesNotContain(term);
        }
    }

    @Test
    void missingRejectToolDropsItFromCatalog() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ToolRegistry withoutReject = new ToolRegistry(List.of(
                new RequirementQueryTool(client),
                new RequirementCreateTool(client),
                new RequirementApproveTool(client)));

        assertThat(CapabilityCatalog.capabilities(withoutReject))
                .containsExactly("查询需求", "新增需求（需单独授权）", "审批需求（需单独授权）");
    }

    @Test
    void emptyRegistryGivesFriendlyFallback() {
        assertThat(CapabilityCatalog.toolHint(new ToolRegistry(List.of())))
                .isEqualTo("当前没有可用的业务工具。");
    }
}
