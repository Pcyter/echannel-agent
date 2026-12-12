package com.nxch.agent.core.guard;

public interface Masker {

    /**
     * 脱敏。返回对象中不得保留原文。
     */
    MaskedPayload mask(String content);
}
