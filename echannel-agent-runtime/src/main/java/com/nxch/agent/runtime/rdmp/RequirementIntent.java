package com.nxch.agent.runtime.rdmp;

import java.util.Map;

/**
 * 对话意图解析结果。kind=NONE 表示非需求管理意图，交由通用运行时处理。
 * slots 为原始槽位（字段别名 → 值），具体类型转换由运行时完成。
 */
public record RequirementIntent(Kind kind, Map<String, String> slots) {

    public enum Kind {
        CREATE, APPROVE, QUERY, NONE
    }

    public RequirementIntent {
        slots = slots == null ? Map.of() : Map.copyOf(slots);
    }

    public static RequirementIntent none() {
        return new RequirementIntent(Kind.NONE, Map.of());
    }

    public String get(String... aliases) {
        for (String alias : aliases) {
            String v = slots.get(alias);
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }
}
