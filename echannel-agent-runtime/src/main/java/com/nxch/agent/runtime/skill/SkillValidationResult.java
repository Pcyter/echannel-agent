package com.nxch.agent.runtime.skill;

import java.util.List;
import java.util.Map;

/**
 * 任务 2.1-2.3 校验产物：技能包校验结果（2.1/2.2/2.3 共用）。
 *
 * <p>校验通过携带解析出的技能名与文件集；失败携带中文错误码与原因（不含正文全文与绝对路径）。
 * 校验器只读，不产生任何写副作用——真正的原子落盘由 {@link AbstractSkillStore#saveAtomic} 完成。
 */
public final class SkillValidationResult {

    private final boolean valid;
    private final String errorCode;
    private final String message;
    private final String skillName;
    private final String description;
    /** 解析出的文件集：相对路径（已 containment 校验）→ 字节。仅 valid 时非空。 */
    private final Map<String, byte[]> files;
    /** SKILL.md 正文（不含 frontmatter 的 Markdown 指令部分），供 2.4 摘要/详情与审计使用。 */
    private final String content;

    private SkillValidationResult(boolean valid, String errorCode, String message,
                                 String skillName, String description,
                                 Map<String, byte[]> files, String content) {
        this.valid = valid;
        this.errorCode = errorCode;
        this.message = message;
        this.skillName = skillName;
        this.description = description;
        this.files = files;
        this.content = content;
    }

    /** 校验通过：携带技能名、描述、解析文件集与正文。 */
    public static SkillValidationResult ok(String name, String description,
                                           Map<String, byte[]> files, String content) {
        return new SkillValidationResult(true, null, null, name, description, files, content);
    }

    /** 校验失败：携带中文错误码（如 SKILL_NAME_INVALID）与面向用户的简短原因。 */
    public static SkillValidationResult reject(String errorCode, String message) {
        return new SkillValidationResult(false, errorCode, message, null, null, null, null);
    }

    public boolean isValid() {
        return valid;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getMessage() {
        return message;
    }

    /** 校验通过的规范技能名（目录名），非法时为 null。 */
    public String getSkillName() {
        return skillName;
    }

    public String getDescription() {
        return description;
    }

    public Map<String, byte[]> getFiles() {
        return files;
    }

    public String getContent() {
        return content;
    }

    /** 仅资源文件清单（相对路径），供 2.4 摘要展示，不含正文。 */
    public List<String> getResourcePaths() {
        return files == null ? List.of() : List.copyOf(files.keySet());
    }
}
