package com.nxch.agent.app.rdmp;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FieldDerivationTest {

    @Test
    void noGenerableFieldsAfterProjectRemoval() {
        assertThat(ToolFieldPolicy.generableTools()).isEmpty();
        assertThat(FieldDerivation.derive(
                "rdmp_requirement_create", "标题你来生成", null, DialogueSlots.empty(), Map.of()))
                .isEmpty();
    }

    @Test
    void doesNotDeriveProjectFieldsEvenIfToolNameReappears() {
        Map<String, String> derived = FieldDerivation.derive(
                "rdmp_project_create", "项目编码你来生成", null,
                DialogueSlots.empty().withField("name", "测试项目", DialogueSlots.SOURCE_USER), Map.of());
        assertThat(derived).isEmpty();
    }

    @Test
    void neverInfersBusinessFields() {
        Map<String, String> derived = FieldDerivation.derive(
                "rdmp_requirement_create", "名称和描述你来生成", null, DialogueSlots.empty(), Map.of());
        assertThat(derived).doesNotContainKeys("title", "name", "description", "owner");
    }

    @Test
    void generationIntentAndSentinelStillWork() {
        assertThat(FieldDerivation.hasGenerationIntent("编码你来生成")).isTrue();
        assertThat(FieldDerivation.hasGenerationIntent("随便写个标题")).isFalse();
        assertThat(FieldDerivation.isGenerationValue(FieldDerivation.GENERATE_SENTINEL)).isTrue();
        assertThat(FieldDerivation.isGenerationValue("真实标题")).isFalse();
    }
}
