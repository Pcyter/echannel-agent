package com.nxch.agent.core.tool;

import java.time.Duration;

/**
 * Agent 工具契约。与具体 Agent 框架无关，框架适配层只负责把工具注册到框架。
 *
 * @param <I> 入参类型，必须是强类型，禁止 Map&lt;String,Object&gt;
 * @param <O> 出参类型
 */
public interface AgentTool<I, O> {

    /** 全局唯一名称，snake_case */
    String name();

    /** 给模型看的自然语言描述，必须写明「什么时候不要用」 */
    String description();

    /** 入参类型，用于参数绑定与校验 */
    Class<I> inputType();

    /** 权限级别，决定是否需要审批 */
    Permission permission();

    /** 单次执行超时，默认 10 秒 */
    default Duration timeout() {
        return Duration.ofSeconds(10);
    }

    /** 结果体积上限，超限必须截断，默认 8KB */
    default int maxResultBytes() {
        return 8 * 1024;
    }

    O invoke(I input, ToolContext ctx) throws ToolException;
}
