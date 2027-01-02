package com.nxch.agent.runtime.skill;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 任务 2.4：只读模型对外不泄露绝对路径与其他用户字段。 */
class SkillModelsTest {

    @Test
    void summaryAndDetailJsonContainNoAbsolutePaths() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        SkillModels.UserSkillSummary summary = new SkillModels.UserSkillSummary(
                "deploy-nginx", "部署说明", "1.2", true, 1767000000000L,
                List.of("scripts/run.sh", "references/notes.md"), SkillModels.Source.GLOBAL);
        SkillModels.UserSkillDetail detail = new SkillModels.UserSkillDetail(
                "deploy-nginx", "部署说明", "1.2", true, 1767000000000L,
                "# 指令正文", List.of("scripts/run.sh"), SkillModels.Source.PERSONAL);

        String summaryJson = mapper.writeValueAsString(summary);
        String detailJson = mapper.writeValueAsString(detail);

        // 不含服务器目录特征与绝对路径痕迹
        assertThat(summaryJson).doesNotContain("user-skills", "skills-global", "data/", "E:", "C:");
        assertThat(detailJson).doesNotContain("user-skills", "skills-global", "data/", "originDir");
        // 字段齐全
        assertThat(summaryJson).contains("\"name\":\"deploy-nginx\"", "\"source\":\"GLOBAL\"", "\"enabled\":true");
        assertThat(detailJson).contains("\"content\":\"# 指令正文\"");
        // 无 userId 字段
        assertThat(summaryJson).doesNotContain("userId");
        assertThat(detailJson).doesNotContain("userId");
    }
}
