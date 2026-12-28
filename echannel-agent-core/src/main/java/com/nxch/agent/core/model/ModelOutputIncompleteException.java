package com.nxch.agent.core.model;

import java.util.List;

/**
 * 模型输出不完整：内容被输出上限截断，或正常结束但内容为空。
 *
 * <p>为什么抛异常而不是返回空串：空串会被上层当成「模型没话说」，最终变成无法行动的兜底文案；
 * 这里明确区分「调用失败」，让运行时能把可读原因和下一步交给用户，也让日志能留住停止原因。</p>
 */
public class ModelOutputIncompleteException extends ModelInvocationException {

    public enum Reason {
        /** 达到输出上限被截断 */
        TRUNCATED,
        /** 正常结束但内容为空 */
        EMPTY
    }

    private final Reason reason;
    private final String stopReason;
    private final List<String> blockTypes;
    private final int inputTokens;
    private final int outputTokens;

    public ModelOutputIncompleteException(String provider, Reason reason, String stopReason,
                                         List<String> blockTypes, int inputTokens, int outputTokens) {
        super(provider, buildMessage(reason, stopReason, inputTokens, outputTokens), null);
        this.reason = reason;
        this.stopReason = stopReason;
        this.blockTypes = blockTypes == null ? List.of() : List.copyOf(blockTypes);
        this.inputTokens = inputTokens;
        this.outputTokens = outputTokens;
    }

    private static String buildMessage(Reason reason, String stopReason, int inputTokens, int outputTokens) {
        String kind = reason == Reason.TRUNCATED ? "输出被截断" : "输出为空";
        return kind + "（stop=" + (stopReason == null || stopReason.isBlank() ? "-" : stopReason)
                + " in=" + inputTokens + " out=" + outputTokens + "）";
    }

    public Reason getReason() {
        return reason;
    }

    public String getStopReason() {
        return stopReason;
    }

    public List<String> getBlockTypes() {
        return blockTypes;
    }

    public int getInputTokens() {
        return inputTokens;
    }

    public int getOutputTokens() {
        return outputTokens;
    }
}
