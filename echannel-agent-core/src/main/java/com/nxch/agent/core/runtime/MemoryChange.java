package com.nxch.agent.core.runtime;

/**
 * 本轮长期记忆变更摘要。
 *
 * <p>{@code action} 取值：SAVED / UPDATED / DELETED / CLEARED；{@code field} 为规范化字段名，
 * 清空全部时为 null；{@code label} 是可直接展示的中文标签。删除与清空不回传旧值，
 * 避免已删除的隐私内容继续出现在界面或历史响应中。</p>
 */
public record MemoryChange(String action, String field, String label, String newValue) {

    public static final String SAVED = "SAVED";
    public static final String UPDATED = "UPDATED";
    public static final String DELETED = "DELETED";
    public static final String CLEARED = "CLEARED";

    public MemoryChange {
        action = action == null ? SAVED : action;
        label = label == null || label.isBlank() ? "长期记忆" : label;
        newValue = newValue == null || newValue.isBlank() ? null : newValue;
    }
}
