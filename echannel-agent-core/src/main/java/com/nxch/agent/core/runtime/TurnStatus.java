package com.nxch.agent.core.runtime;

/**
 * 一次对话回复所处的阶段，供前端决定渲染方式（气泡、追问清单、需要授权提示等）。
 *
 * <p>只对外暴露四种：正常完成、需要补充信息、降级、仍在进行中（仅内部使用，
 * 达到轮次上限仍未收敛时也会返回它）。</p>
 */
public enum TurnStatus {
    IN_PROGRESS,
    NEEDS_CLARIFICATION,
    COMPLETED,
    DEGRADED,
    /** 用户主动停止或断连取消：不进入正常结果与幂等缓存。 */
    CANCELLED
}
