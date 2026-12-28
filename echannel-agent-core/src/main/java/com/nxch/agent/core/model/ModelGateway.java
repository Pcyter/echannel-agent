package com.nxch.agent.core.model;

import java.util.List;

/**
 * 模型调用端口。业务只依赖该接口，具体厂商与是否脱敏由装配层决定。
 */
public interface ModelGateway {

    ModelResponse chat(List<ModelMessage> messages, ModelOptions options);
}
