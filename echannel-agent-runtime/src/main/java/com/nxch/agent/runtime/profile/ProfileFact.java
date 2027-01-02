package com.nxch.agent.runtime.profile;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;

/**
 * 单条用户画像事实。
 *
 * @param field 规范化字段名（{@link ProfileField#code()}）
 * @param value 字段值；tech_stack 以英文逗号连接的短列表字符串保存
 * @param source 来源，首期固定为用户明确表达
 * @param updatedAt 最近一次覆盖时间
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ProfileFact(String field, String value, ProfileSource source, Instant updatedAt) {

    public ProfileFact {
        if (field == null || field.isBlank()) {
            throw new IllegalArgumentException("画像字段不能为空");
        }
        if (value == null) {
            value = "";
        }
        source = source == null ? ProfileSource.EXPLICIT_USER : source;
        updatedAt = updatedAt == null ? Instant.now() : updatedAt;
    }

    public static ProfileFact explicit(String field, String value) {
        return new ProfileFact(field, value, ProfileSource.EXPLICIT_USER, Instant.now());
    }
}
