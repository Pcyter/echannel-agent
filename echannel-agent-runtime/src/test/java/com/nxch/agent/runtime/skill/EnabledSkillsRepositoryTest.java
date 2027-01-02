package com.nxch.agent.runtime.skill;

import io.agentscope.core.skill.repository.FileSystemSkillRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** 任务 4b.4/6.1：停用技能（skill.state.json）不参与装配与匹配，启用后即时恢复。 */
class EnabledSkillsRepositoryTest {

    @TempDir
    Path base;

    private static final String MD = "---\nname: demo\ndescription: 演示技能\n---\n# 正文\n";

    @Test
    void disabledSkillIsFilteredFromFrameworkRepository() throws Exception {
        Path skillDir = Files.createDirectories(base.resolve("demo"));
        Files.writeString(skillDir.resolve("SKILL.md"), MD);

        EnabledSkillsRepository repo = new EnabledSkillsRepository(base);
        repo.setWriteable(false);

        assertThat(repo.getAllSkillNames()).containsExactly("demo");
        assertThat(repo.getSkill("demo")).isNotNull();
        assertThat(repo.skillExists("demo")).isTrue();

        // 停用：独立状态文件，不改写 SKILL.md 正文
        Files.writeString(skillDir.resolve(AbstractSkillStore.STATE_FILE), "{\"enabled\":false}");
        assertThat(repo.getAllSkillNames()).isEmpty();
        assertThat(repo.getAllSkills()).isEmpty();
        assertThat(repo.getSkill("demo")).isNull();
        assertThat(repo.skillExists("demo")).isFalse();
        assertThat(Files.readString(skillDir.resolve("SKILL.md"))).isEqualTo(MD);

        // 恢复启用
        Files.writeString(skillDir.resolve(AbstractSkillStore.STATE_FILE), "");
        assertThat(repo.getAllSkillNames()).containsExactly("demo");
        assertThat(repo.skillExists("demo")).isTrue();
    }
}
