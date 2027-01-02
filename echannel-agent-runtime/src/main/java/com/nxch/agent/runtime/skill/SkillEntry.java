package com.nxch.agent.runtime.skill;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 技能目录的只读内部模型（store 层产物，含服务器侧 {@code originDir} 绝对路径，仅供装配点转换）。
 * 对外（REST/前端）契约使用 {@code com.nxch.agent.app.dto.SkillDtos}，
 * 由 app 层装配点把本模型转成无绝对路径、无他人字段的形态（A6 红线 6 / P4-6 转换落装配点）。
 */
public record SkillEntry(String name, String description, String version, String content,
                         Map<String, String> resources, List<String> resourcePaths,
                         boolean enabled, long updatedAtMillis, Path originDir) {

    /** 无资源技能的便捷构造（仅 SKILL.md，未解析 version）。 */
    public SkillEntry(String name, String description, String content,
                      boolean enabled, long updatedAtMillis, Path originDir) {
        this(name, description, null, content, Map.of(), List.of(), enabled, updatedAtMillis, originDir);
    }
}
