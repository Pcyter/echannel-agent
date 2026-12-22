package com.nxch.agent.app.rdmp;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DialogueSlotsTest {

    @Test
    void jsonRoundTripPreservesToolFieldsSourcesAndMissing() {
        DialogueSlots slots = DialogueSlots.empty()
                .withTool("rdmp_project_create")
                .withField("name", "测试项目", DialogueSlots.SOURCE_USER)
                .withField("projectCode", "PROJ20261222120000A1B2", DialogueSlots.SOURCE_SYSTEM)
                .withMissingFields(List.of("description"));

        DialogueSlots restored = DialogueSlots.fromJson(slots.toJson());

        assertThat(restored.tool()).isEqualTo("rdmp_project_create");
        assertThat(restored.value("name")).isEqualTo("测试项目");
        assertThat(restored.value("projectCode")).isEqualTo("PROJ20261222120000A1B2");
        assertThat(restored.source("projectCode")).isEqualTo(DialogueSlots.SOURCE_SYSTEM);
        assertThat(restored.missingFields()).containsExactly("description");
    }

    @Test
    void userValueOverridesOldValueAndSystemValueDoesNotOverrideUserValue() {
        DialogueSlots slots = DialogueSlots.empty()
                .withField("name", "测试项目", DialogueSlots.SOURCE_USER)
                .withField("name", "演示项目", DialogueSlots.SOURCE_USER)
                .withField("name", "PROJ_NAME", DialogueSlots.SOURCE_SYSTEM);

        assertThat(slots.value("name")).isEqualTo("演示项目");
        assertThat(slots.source("name")).isEqualTo(DialogueSlots.SOURCE_USER);
    }

    @Test
    void sessionsAreIsolatedByOwningTheirOwnSnapshot() {
        DialogueSlots sessionA = DialogueSlots.empty().withField("name", "测试项目", DialogueSlots.SOURCE_USER);
        DialogueSlots sessionB = DialogueSlots.fromJson(sessionA.toJson());
        DialogueSlots changed = sessionB.withField("name", "另一个项目", DialogueSlots.SOURCE_USER);

        assertThat(sessionA.value("name")).isEqualTo("测试项目");
        assertThat(changed.value("name")).isEqualTo("另一个项目");
        assertThat(DialogueSlots.fromJson(null)).isEqualTo(DialogueSlots.empty());
        assertThat(DialogueSlots.fromJson("not json")).isEqualTo(DialogueSlots.empty());
    }
}
