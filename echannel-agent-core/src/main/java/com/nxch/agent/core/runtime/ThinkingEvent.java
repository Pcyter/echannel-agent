package com.nxch.agent.core.runtime;

/**
 * 一轮对话进行中的用户可见阶段进展。
 *
 * <p>只承载面向用户的中文摘要与顺序/耗时，不含模型原始推理、提示词或工具入参。</p>
 *
 * @param seq       本轮内的递增序号，从 1 开始
 * @param phase     阶段标识，如 UNDERSTAND / PLAN / ACT / OBSERVE / ANSWER
 * @param summary   面向用户的中文摘要
 * @param elapsedMs 自本轮开始起的耗时（毫秒），单调不减
 */
public record ThinkingEvent(int seq, String phase, String summary, long elapsedMs) {
}
