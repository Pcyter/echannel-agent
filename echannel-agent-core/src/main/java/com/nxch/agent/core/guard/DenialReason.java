package com.nxch.agent.core.guard;

/**
 * 出网拦截类别（D5）：不同类别对用户意味着不同的下一步，必须可区分。
 * 该枚举仅用于内部传递与文案选择，MUST NOT 直接出现在面向用户的文本里。
 */
public enum DenialReason {
    /** 载荷体积超过单次上限。 */
    OVERSIZED,
    /** 命中 L2 敏感信息（密钥 / 凭据类）。 */
    SENSITIVE,
    /** 其它未细分的拦截。 */
    OTHER;

    /**
     * 从守门 reject 的内部 reason 文案派生类别。DefaultGatekeeper 是 L2 与超限的唯一产出点，
     * 其 reason 文案稳定（「L2 数据禁止出网」「载荷超过上限」），可安全作为派生源；
     * 避免为此改动 {@code GateDecision} 的 record 契约。
     */
    public static DenialReason of(String reason) {
        if (reason == null) {
            return OTHER;
        }
        String r = reason;
        if (r.contains("L2") || r.contains("敏感") || r.contains("密钥")) {
            return SENSITIVE;
        }
        if (r.contains("超过上限") || r.contains("超限") || r.contains("上限")) {
            return OVERSIZED;
        }
        return OTHER;
    }
}
