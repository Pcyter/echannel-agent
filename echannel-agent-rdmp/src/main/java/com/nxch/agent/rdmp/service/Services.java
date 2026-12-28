package com.nxch.agent.rdmp.service;

import com.nxch.agent.common.trace.TraceContext;

/**
 * 服务层共用小工具：操作人（BR-08 口径）、空串判断、乐观锁版本校验（1005）。
 * 只收「三处以上逐字重复且语义固定」的实现，避免各服务各写一份。
 */
final class Services {

    private Services() {
    }

    /** 操作人：X-User-Id 透传，缺省 anonymous。 */
    static String operator() {
        return TraceContext.userIdOr("anonymous");
    }

    static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    /** 乐观锁前置校验：请求版本必须等于当前版本，否则 1005。 */
    static void checkVersion(Integer expected, Integer actual) {
        if (expected == null || !expected.equals(actual)) {
            throw new BizException(1005, "数据已被他人修改，请刷新");
        }
    }
}
