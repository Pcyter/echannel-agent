package com.nxch.agent.app.dto;

import com.nxch.agent.core.runtime.MemoryChange;

/**
 * 对话响应中的本轮记忆变更视图。只暴露动作、规范化字段、中文标签和新值；
 * 删除/清空的 newValue 为 null，不回传旧值，也不暴露存储 key 或内部类。
 */
public record MemoryChangeDto(String action, String field, String label, String newValue) {

    public static MemoryChangeDto from(MemoryChange change) {
        if (change == null) {
            return null;
        }
        return new MemoryChangeDto(change.action(), change.field(), change.label(), change.newValue());
    }
}
