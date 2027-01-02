package com.nxch.agent.runtime.profile;

import java.util.Arrays;
import java.util.Optional;

/**
 * 首期固定画像字段域。未知字段不允许任意创建 key；明确但暂不分类的稳定背景归入 work_context。
 */
public enum ProfileField {

    OCCUPATION("occupation", "职业"),
    ROLE("role", "岗位/职责"),
    DISPLAY_NAME("display_name", "称呼"),
    TEAM("team", "团队"),
    TECH_STACK("tech_stack", "技术栈"),
    WORK_CONTEXT("work_context", "工作背景");

    private final String code;
    private final String label;

    ProfileField(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public static Optional<ProfileField> fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String normalized = normalizeCode(raw.trim());
        return Arrays.stream(values())
                .filter(field -> field.code.equals(normalized))
                .findFirst();
    }

    /** 兼容驼峰、连字符、中文标签与常见别名。 */
    public static Optional<ProfileField> fromText(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String text = raw.trim();
        Optional<ProfileField> direct = fromCode(text);
        if (direct.isPresent()) {
            return direct;
        }
        return Arrays.stream(values()).filter(field ->
                        field.label.equals(text)
                                || switch (field) {
                                    case OCCUPATION -> text.contains("职业") || text.contains("行业");
                                    case ROLE -> text.contains("岗位") || text.contains("职责")
                                            || text.contains("负责");
                                    case DISPLAY_NAME -> text.contains("称呼") || text.contains("名字")
                                            || text.contains("姓名") || text.contains("叫我");
                                    case TEAM -> text.contains("团队") || text.contains("小组")
                                            || text.contains("部门");
                                    case TECH_STACK -> text.contains("技术栈") || text.contains("技术背景")
                                            || text.contains("技能栈") || text.contains("常用技术");
                                    case WORK_CONTEXT -> text.contains("工作背景") || text.contains("工作内容")
                                            || text.contains("背景") || text.contains("上下文");
                                })
                .findFirst();
    }

    public static String normalizeCode(String raw) {
        String value = raw.trim().toLowerCase().replace('-', '_');
        return switch (value) {
            case "name", "nickname", "displayname", "display_name" -> DISPLAY_NAME.code;
            case "job", "profession", "title" -> OCCUPATION.code;
            case "position", "responsibility" -> ROLE.code;
            case "group", "department", "dept" -> TEAM.code;
            case "tech", "stack", "techstack", "technology_stack" -> TECH_STACK.code;
            case "context", "work" -> WORK_CONTEXT.code;
            default -> value;
        };
    }
}
