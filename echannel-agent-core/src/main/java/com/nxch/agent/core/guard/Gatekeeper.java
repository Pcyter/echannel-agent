package com.nxch.agent.core.guard;

/**
 * 出网守门。模型调用前必须经过该接口，不允许任何旁路。
 */
public interface Gatekeeper {

    GateDecision inspect(String rawContent);
}
