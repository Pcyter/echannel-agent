package com.nxch.agent.core.runtime;

import java.util.List;

/**
 * 追问信息：需要用户补充哪些字段（中文名），以及一句可直接展示的追问话术。
 *
 * @param fields 待确认字段的中文名，最多 3 项
 * @param prompt 一句话追问，已拼好字段清单
 */
public record Clarification(List<String> fields, String prompt) {

    public Clarification {
        fields = fields == null ? List.of() : List.copyOf(fields);
    }

    public boolean isEmpty() {
        return fields.isEmpty() && (prompt == null || prompt.isBlank());
    }
}
