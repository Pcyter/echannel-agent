package com.nxch.agent.core.runtime;

/**
 * 插话状态更新，用于回传 SSE 的 accepted / applied / rejected / unmerged。
 *
 * @param seq        服务端按轮分配的插话序号（从 1 开始）
 * @param input      已按安全策略脱敏后的插话文本
 * @param state      当前状态
 * @param checkpoint 合并检查点（MODEL_CALL_BOUNDARY / TOOL_RESULT_BOUNDARY）
 * @param reason     REJECTED / UNMERGED 的可读原因
 */
public record InterjectionUpdate(
        int seq,
        String input,
        InterjectionState state,
        String checkpoint,
        String reason
) {
}
