package com.nxch.agent.core.model;

import java.util.List;

/**
 * 未经过守门的原始模型通道。只允许装配层引用，业务代码禁止注入。
 */
public interface RawModelGateway {

    ModelResponse chat(List<ModelMessage> messages, ModelOptions options);

    String provider();
}
