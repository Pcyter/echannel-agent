package com.nxch.agent.rdmp.service;

/** 带 HTTP 409 语义的乐观锁冲突（仅用户管理使用，不改既有需求 1005→400 契约）。 */
public class ConflictBizException extends BizException {

    public ConflictBizException(int code, String message) {
        super(code, message);
    }
}
