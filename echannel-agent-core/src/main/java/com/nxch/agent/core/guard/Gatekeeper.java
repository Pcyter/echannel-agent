package com.nxch.agent.core.guard;

/**
 * 出网守门。模型调用前必须经过该接口，不允许任何旁路。
 */
public interface Gatekeeper {

    GateDecision inspect(String rawContent);

    /**
     * 带附加体积的守门：{@code extraBytes} 为不参与文本脱敏但需计入口径上限的载荷大小
     * （如附件/图片块字节数）。默认实现忽略附加体积，按纯文本口径处理。
     */
    default GateDecision inspect(String rawContent, int extraBytes) {
        return inspect(rawContent);
    }
}
