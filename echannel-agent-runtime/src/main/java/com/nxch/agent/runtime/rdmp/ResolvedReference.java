package com.nxch.agent.runtime.rdmp;

/**
 * 解析出的需求实体：编码 ⇄ 数字标识统一后的目标。
 *
 * @param id      数字标识（上游流转接口使用）
 * @param reqCode 需求编码（REQ-YYYYMMDD-NNNN）
 * @param status  解析时的状态（预检用）
 * @param version 解析时的版本号（乐观锁用）
 * @param source  来源标记，恒为 {@code resolved}
 */
public record ResolvedReference(Long id, String reqCode, String status, Integer version, String source) {

    public static final String SOURCE = "resolved";

    public ResolvedReference {
        source = SOURCE;
    }
}
