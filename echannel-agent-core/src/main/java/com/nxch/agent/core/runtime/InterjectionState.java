package com.nxch.agent.core.runtime;

/** 运行中插话的状态：已接收待合并 / 已并入上下文 / 因安全策略被拒 / 未及合并。 */
public enum InterjectionState {
    QUEUED,
    APPLIED,
    REJECTED,
    UNMERGED
}
