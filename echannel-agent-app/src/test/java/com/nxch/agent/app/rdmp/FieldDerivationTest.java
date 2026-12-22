package com.nxch.agent.app.rdmp;

import com.nxch.agent.core.tool.ToolException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FieldDerivationTest {

    @Test
    void generatesCodeMatchingProjectCreatePatternWhenUserAuthorizes() {
        Map<String, String> derived = FieldDerivation.derive(
                "rdmp_project_create", "项目编码你来生成", null,
                DialogueSlots.empty().withField("name", "测试项目", DialogueSlots.SOURCE_USER), Map.of());

        assertThat(derived).containsKey("projectCode");
        assertThat(derived.get("projectCode")).matches("^[A-Z0-9_-]{1,32}$");
        assertThat(derived.get("projectCode")).startsWith("PROJ");
        assertThat(derived.get("projectCode")).hasSize(22);
    }

    @Test
    void doesNotGenerateWithoutAuthorizationOrWhenUserSuppliedCode() {
        assertThat(FieldDerivation.derive("rdmp_project_create", "创建项目", null, DialogueSlots.empty(), Map.of()))
                .isEmpty();

        DialogueSlots userCode = DialogueSlots.empty()
                .withField("projectCode", "TEST_PROJ_001", DialogueSlots.SOURCE_USER);
        assertThat(FieldDerivation.derive("rdmp_project_create", "项目编码你来生成", null, userCode, Map.of()))
                .isEmpty();
    }

    @Test
    void neverInfersBusinessFields() {
        Map<String, String> derived = FieldDerivation.derive(
                "rdmp_project_create", "名称和描述你来生成", null, DialogueSlots.empty(), Map.of());
        assertThat(derived).doesNotContainKeys("name", "description", "owner");
    }

    @Test
    void retryGeneratesDifferentCodeAndRecognizesDuplicateError() {
        String first = FieldDerivation.generateProjectCode(null);
        String second = FieldDerivation.generateProjectCode(first);

        assertThat(second).isNotEqualTo(first);
        assertThat(FieldDerivation.validCode(second)).isTrue();
        assertThat(FieldDerivation.isRetryableDuplicate(
                new ToolException("rdmp_project_create", "RDMP code=1004 项目编码重复"))).isTrue();
        assertThat(FieldDerivation.isRetryableDuplicate(
                new ToolException("rdmp_project_create", "RDMP code=1008 无权限"))).isFalse();
    }
}
