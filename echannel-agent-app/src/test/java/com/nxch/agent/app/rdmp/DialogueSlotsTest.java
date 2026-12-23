package com.nxch.agent.app.rdmp;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DialogueSlotsTest {

    @Test
    void jsonRoundTripPreservesToolFieldsSourcesAndMissing() {
        DialogueSlots slots = DialogueSlots.empty()
                .withTool("rdmp_requirement_create")
                .withField("title", "登录失败重试", DialogueSlots.SOURCE_USER)
                .withField("priority", "P1", DialogueSlots.SOURCE_SYSTEM)
                .withMissingFields(List.of("description"));

        DialogueSlots restored = DialogueSlots.fromJson(slots.toJson());

        assertThat(restored.tool()).isEqualTo("rdmp_requirement_create");
        assertThat(restored.value("title")).isEqualTo("登录失败重试");
        assertThat(restored.value("priority")).isEqualTo("P1");
        assertThat(restored.source("priority")).isEqualTo(DialogueSlots.SOURCE_SYSTEM);
        assertThat(restored.missingFields()).containsExactly("description");
    }

    @Test
    void userValueOverridesOldValueAndSystemValueDoesNotOverrideUserValue() {
        DialogueSlots slots = DialogueSlots.empty()
                .withField("title", "登录失败", DialogueSlots.SOURCE_USER)
                .withField("title", "登录失败重试", DialogueSlots.SOURCE_USER)
                .withField("title", "系统标题", DialogueSlots.SOURCE_SYSTEM);

        assertThat(slots.value("title")).isEqualTo("登录失败重试");
        assertThat(slots.source("title")).isEqualTo(DialogueSlots.SOURCE_USER);
    }

    @Test
    void sessionsAreIsolatedByOwningTheirOwnSnapshot() {
        DialogueSlots sessionA = DialogueSlots.empty().withField("title", "登录失败重试", DialogueSlots.SOURCE_USER);
        DialogueSlots sessionB = DialogueSlots.fromJson(sessionA.toJson());
        DialogueSlots changed = sessionB.withField("title", "另一个需求", DialogueSlots.SOURCE_USER);

        assertThat(sessionA.value("title")).isEqualTo("登录失败重试");
        assertThat(changed.value("title")).isEqualTo("另一个需求");
        assertThat(DialogueSlots.fromJson(null)).isEqualTo(DialogueSlots.empty());
        assertThat(DialogueSlots.fromJson("not json")).isEqualTo(DialogueSlots.empty());
    }
}
