package com.nxch.agent.app.dto;

import com.nxch.agent.runtime.skill.SkillEntry;
import com.nxch.agent.runtime.skill.SkillModels;

import java.util.List;

/**
 * 技能接口的前后端交互类型（P4-6 集中 dto）。
 * 装配点把 runtime 内部模型 {@link SkillEntry}（含服务器绝对路径）转为对外形态——
 * 不含绝对路径、不含 userId 等他人字段（A6 红线 6、任务 2.4）。
 */
public final class SkillDtos {

    private SkillDtos() {
    }

    /** 技能摘要（列表项）。 */
    public record SkillSummaryView(String name, String description, String version, boolean enabled,
                                   long updatedAt, List<String> resourcePaths, String source) {

        public static SkillSummaryView from(SkillModels.UserSkillSummary summary) {
            return new SkillSummaryView(summary.name(), summary.description(), summary.version(),
                    summary.enabled(), summary.updatedAt(), summary.resourcePaths(),
                    summary.source().name());
        }
    }

    /** 技能详情（含正文，无绝对路径）。 */
    public record SkillDetailView(String name, String description, String version, boolean enabled,
                                  long updatedAt, String content, List<String> resourcePaths,
                                  String source) {

        public static SkillDetailView from(SkillModels.UserSkillDetail detail) {
            return new SkillDetailView(detail.name(), detail.description(), detail.version(),
                    detail.enabled(), detail.updatedAt(), detail.content(),
                    detail.resourcePaths(), detail.source().name());
        }
    }

    /** 启停请求体。 */
    public record SetEnabledRequest(boolean enabled) {
    }

    /** 上传回执。 */
    public record UploadView(String name, String description, boolean overwritten, String source) {
    }

    /** fork 回执。 */
    public record ForkView(String name, String message) {
    }
}
