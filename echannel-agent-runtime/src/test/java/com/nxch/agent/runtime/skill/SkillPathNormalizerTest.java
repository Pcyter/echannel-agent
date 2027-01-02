package com.nxch.agent.runtime.skill;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 任务 1.3：userId/技能名归一覆盖穿越输入、碰撞与匿名兜底。 */
class SkillPathNormalizerTest {

    @ParameterizedTest
    @ValueSource(strings = {"../etc", "..", ".", "a/b", "a\\b", "C:\\temp", "/", "\\x", "..\\..\\x"})
    void traversalInputsAreEncodedToSafeSegments(String input) {
        String segment = SkillPathNormalizer.safeUserId(input);
        assertThat(segment).doesNotContain("/").doesNotContain("\\")
                .isNotEqualTo(".").isNotEqualTo("..").doesNotContain(" ");
        assertThat(segment).matches("[A-Za-z0-9_-]+");
    }

    @Test
    void blankAndNullUserIdFallBackToAnonymous() {
        assertThat(SkillPathNormalizer.safeUserId(null)).isEqualTo(SkillPathNormalizer.safeUserId("anonymous"));
        assertThat(SkillPathNormalizer.safeUserId("  ")).isEqualTo(SkillPathNormalizer.safeUserId("anonymous"));
        assertThat(SkillPathNormalizer.isAnonymous(null)).isTrue();
        assertThat(SkillPathNormalizer.isAnonymous("")).isTrue();
        assertThat(SkillPathNormalizer.isAnonymous("u-001")).isFalse();
    }

    @ParameterizedTest
    @CsvSource(value = {"u-001,u-002", "u-001,anonymous", "a..b,ab", "x/y,xz"}, delimiter = ',')
    void distinctUserIdsProduceDistinctSegments(String a, String b) {
        assertThat(SkillPathNormalizer.safeUserId(a)).isNotEqualTo(SkillPathNormalizer.safeUserId(b));
    }

    @Test
    void longUserIdFallsBackToSha256Digest() {
        String longId = "u".repeat(512);
        String segment = SkillPathNormalizer.safeUserId(longId);
        assertThat(segment).hasSize(64).matches("[0-9a-f]+");
    }

    @ParameterizedTest
    @ValueSource(strings = {"../x", "SKILL.md", "a/b", "UPPER", "", " "})
    void illegalSkillNamesAreRejected(String name) {
        assertThatThrownBy(() -> SkillPathNormalizer.safeSkillName(name))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"deploy-nginx", "a", "skill_2", "x-y-z-123", "v2.1"})
    void legalSkillNamesAreEncoded(String name) {
        // 白名单已保证路径安全，归一直接返回可读原名（含点），便于审计，不再 Base64 编码
        String segment = SkillPathNormalizer.safeSkillName(name);
        assertThat(segment).matches("[a-z0-9_.-]+").doesNotContain("/").doesNotContain("\\")
                .isNotEqualTo(".").isNotEqualTo("..");
        assertThat(SkillPathNormalizer.isLegalSkillName(name)).isTrue();
    }

    @Test
    void differentLegalNamesProduceDifferentSegments() {
        assertThat(SkillPathNormalizer.safeSkillName("deploy-nginx"))
                .isNotEqualTo(SkillPathNormalizer.safeSkillName("deploy-apache"));
    }
}
