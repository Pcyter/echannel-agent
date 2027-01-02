package com.nxch.agent.runtime.skill;

import com.nxch.agent.runtime.config.AgentProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

/** 任务 2.1-2.3：单 md、zip 安全解压与危险包拒绝。 */
class SkillPackageValidatorTest {

    private final AgentProperties properties = AgentProperties.defaults();
    private final SkillPackageValidator validator = new SkillPackageValidator(properties);

    private static String md(String name, String desc) {
        return "---\nname: " + name + "\ndescription: " + desc + "\n---\n# 指令正文\n";
    }

    private static byte[] zipOf(Map<String, byte[]> entries) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue());
                zos.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    @Test
    void legalSingleMdParsesNameFromFrontmatter() {
        SkillValidationResult r = validator.validateSingleMd("任意文件名.md", md("deploy-nginx", "说明").getBytes());
        assertThat(r.isValid()).isTrue();
        assertThat(r.getSkillName()).isEqualTo("deploy-nginx");
        assertThat(r.getDescription()).isEqualTo("说明");
        assertThat(r.getContent()).contains("# 指令正文");
    }

    @Test
    void singleMdRejectsBadFrontmatter() {
        // 缺 name
        assertThat(validator.validateSingleMd("x.md",
                "---\ndescription: 无名字\n---\n正文".getBytes()).isValid()).isFalse();
        assertThat(validator.validateSingleMd("x.md",
                "---\ndescription: 无名字\n---\n正文".getBytes()).getErrorCode()).contains("SKILL_NAME_MISSING");
        // 大写名 / 穿越名
        assertThat(validator.validateSingleMd("x.md",
                md("UPPER", "描述").getBytes()).getErrorCode()).contains("SKILL_NAME_INVALID");
        assertThat(validator.validateSingleMd("x.md",
                md("a/b", "描述").getBytes()).getErrorCode()).contains("SKILL_NAME_INVALID");
        // 缺 description
        assertThat(validator.validateSingleMd("x.md",
                "---\nname: ok-name\n---\n正文".getBytes()).getErrorCode()).contains("SKILL_DESCRIPTION_MISSING");
        // 空 body
        assertThat(validator.validateSingleMd("x.md", new byte[0]).getErrorCode()).contains("SKILL_EMPTY");
    }

    @Test
    void singleMdRejectsContentOverLimit() {
        StringBuilder body = new StringBuilder("# x\n");
        for (int i = 0; i < 200_000; i++) {
            body.append("a");
        }
        SkillValidationResult r = validator.validateSingleMd("x.md",
                ("---\nname: big\ndescription: 大\n---\n" + body).getBytes());
        assertThat(r.isValid()).isFalse();
        assertThat(r.getErrorCode()).contains("SKILL_CONTENT_TOO_LARGE");
    }

    @Test
    void zipHappyPathWithResources() throws Exception {
        byte[] zip = zipOf(Map.of(
                "SKILL.md", md("sql-lint", "校验 sql").getBytes(),
                "scripts/lint.sh", "echo ok".getBytes(),
                "references/notes.md", "notes".getBytes()));
        SkillValidationResult r = validator.validateZip(zip);
        assertThat(r.isValid()).isTrue();
        assertThat(r.getFiles()).containsKeys("SKILL.md", "scripts/lint.sh", "references/notes.md");
    }

    @ParameterizedTest
    @CsvSource({
            "../escape.md", "root/SKILL.md", "C:\\windows\\evil.bat", "/abs/SKILL.md", "a/../../x.md"
    })
    void zipRejectsPathTraversalEntries(String evilPath) throws Exception {
        byte[] zip = zipOf(Map.of(
                "SKILL.md", md("ok-name", "d").getBytes(),
                evilPath, "x".getBytes()));
        SkillValidationResult r = validator.validateZip(zip);
        assertThat(r.isValid()).isFalse();
        assertThat(r.getErrorCode()).contains("SKILL_ZIP_BAD_PATH");
    }

    @Test
    void zipRejectsBlockedExtension() throws Exception {
        byte[] zip = zipOf(Map.of(
                "SKILL.md", md("ok-name", "d").getBytes(),
                "scripts/payload.exe", "MZ".getBytes()));
        SkillValidationResult r = validator.validateZip(zip);
        assertThat(r.isValid()).isFalse();
        assertThat(r.getErrorCode()).contains("SKILL_ZIP_BLOCKED_EXT");
    }

    @Test
    void zipRejectsMissingRootSkillMd() throws Exception {
        byte[] zip = zipOf(Map.of("references/notes.md", "n".getBytes()));
        SkillValidationResult r = validator.validateZip(zip);
        assertThat(r.isValid()).isFalse();
        assertThat(r.getErrorCode()).contains("SKILL_ZIP_MISSING_SKILL");
    }

    @Test
    void zipRejectsOverArchiveSize() throws Exception {
        AgentProperties props = AgentProperties.defaults();
        // 通过构造自定义 UserSkills 放大上限不易，直接构造超大包触发默认 10MB 上限
        byte[] big = new byte[11 * 1024 * 1024];
        big[0] = 'J'; // 非 zip 头，但大小超限应优先被拒
        SkillValidationResult r = new SkillPackageValidator(props).validateZip(big);
        assertThat(r.isValid()).isFalse();
        assertThat(r.getErrorCode()).contains("SKILL_ZIP_TOO_LARGE");
    }

    @Test
    void zipRejectsTooManyEntries() throws Exception {
        AgentProperties base = AgentProperties.defaults();
        AgentProperties props = new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                base.dialogue(), base.decomposition(), base.harness(),
                new AgentProperties.UserSkills(true, base.userSkills().root(), true, base.userSkills().globalRoot(),
                        0, 0, 0, 0, 2, 0, 0, 0, null, null));
        SkillPackageValidator v = new SkillPackageValidator(props);
        java.util.LinkedHashMap<String, byte[]> entries = new java.util.LinkedHashMap<>();
        entries.put("SKILL.md", md("ok-name", "d").getBytes());
        for (int i = 0; i < 50; i++) {
            entries.put("references/f" + i + ".md", ("r" + i).getBytes());
        }
        SkillValidationResult r = v.validateZip(zipOf(entries));
        assertThat(r.isValid()).isFalse();
        assertThat(r.getErrorCode()).contains("SKILL_ZIP_TOO_MANY_ENTRIES");
    }

    @Test
    void zipRejectsUncompressedBombWithinFileCap() throws Exception {
        // 单文件 1MB 上限：造一个 1.5MB 的 SKILL.md 资源即超限
        byte[] big = new byte[1_500_000];
        java.util.Arrays.fill(big, (byte) 'a');
        AgentProperties base = AgentProperties.defaults();
        AgentProperties props = new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                base.dialogue(), base.decomposition(), base.harness(),
                new AgentProperties.UserSkills(true, base.userSkills().root(), true, base.userSkills().globalRoot(),
                        0, 1_048_576, 0, 0, 0, 0, 0, 0, null, null));
        SkillPackageValidator v = new SkillPackageValidator(props);
        byte[] zip = zipOf(Map.of("SKILL.md", md("ok-name", "d").getBytes(), "assets/big.md", big));
        SkillValidationResult r = v.validateZip(zip);
        assertThat(r.isValid()).isFalse();
        assertThat(r.getErrorCode()).contains("SKILL_ZIP_ENTRY_TOO_LARGE");
    }
}
