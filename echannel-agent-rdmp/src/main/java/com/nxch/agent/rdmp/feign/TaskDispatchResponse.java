package com.nxch.agent.rdmp.feign;

/** FR-03-06 回调响应：只取需要的字段，与 app ApiResponse/TaskRunResponse 同构子集。 */
public record TaskDispatchResponse(
        int code,
        String message,
        Data data,
        String traceId
) {
    public record Data(String packageId, String summary, boolean degraded) {
    }

    /** 回调失败时的降级响应。 */
    public static TaskDispatchResponse degraded(String reason) {
        return new TaskDispatchResponse(-1, reason, null, "-");
    }
}
