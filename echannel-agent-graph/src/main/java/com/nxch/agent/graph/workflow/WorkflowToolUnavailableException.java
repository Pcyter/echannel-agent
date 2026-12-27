package com.nxch.agent.graph.workflow;

/**
 * 需求工具不可用异常：消息为可直接展示给用户的中文原因。
 *
 * <p>用于「当前工具实现与部署形态不匹配」这类问题（例如进程内桩实现被要求执行真实的
 * 既有需求评审）：流程把它原样带回界面，而不是被上层兜底文案覆盖成「暂不可用」，
 * 否则用户看到的永远是技术噪声，排查不到真正原因。</p>
 */
public class WorkflowToolUnavailableException extends RuntimeException {

    public WorkflowToolUnavailableException(String message) {
        super(message);
    }
}
