package com.nxch.agent.runtime.skill;

import java.util.List;

/**
 * 任务 2.4 技能只读模型：列表摘要与详情。
 * 不携带服务器绝对路径（路径仅用于内部路由，不向外泄露）；
 * 来源字段区分 global / personal / effective（effective = 同名时实际生效版）。
 */
public final class SkillModels {

    private SkillModels() {
    }

    /** 来源枚举：个人层 / 全局层 / 生效版（覆盖后实际被匹配到的层）。 */
    public enum Source {
        /** 仅存在于个人目录。 */
        PERSONAL,
        /** 仅存在于全局目录。 */
        GLOBAL,
        /** 同名在两层均存在，以个人版生效（规格「同名个人覆盖全局」）。 */
        EFFECTIVE
    }

    /** 技能列表摘要（GET /skills、GET /skills?scope=global 等）。 */
    public record UserSkillSummary(
            String name,
            String description,
            String version,       // 可选，frontmatter version 字段
            boolean enabled,
            long updatedAt,       // 毫秒时间戳，0 表示未知
            List<String> resourcePaths,
            Source source) {

        /** 便捷构造：无 version、无资源。 */
        public UserSkillSummary(String name, String description, boolean enabled,
                                long updatedAt, Source source) {
            this(name, description, null, enabled, updatedAt, List.of(), source);
        }
    }

    /** 技能详情（GET /skills/{name}，含正文与资源文件清单）。 */
    public record UserSkillDetail(
            String name,
            String description,
            String version,
            boolean enabled,
            long updatedAt,
            String content,               // SKILL.md 正文（不含 frontmatter）
            List<String> resourcePaths,   // 资源文件相对路径清单（不含绝对路径）
            Source source) {

        public UserSkillDetail(String name, String description, boolean enabled,
                               long updatedAt, String content,
                               List<String> resourcePaths, Source source) {
            this(name, description, null, enabled, updatedAt, content, resourcePaths, source);
        }
    }
}
