package com.nxch.agent.graph.workflow;

/**
 * 需求分析委托异常：消息为可直接展示给用户的中文原因，携带远端任务标识供排查与幂等恢复。
 */
public class A2aDelegationException extends RuntimeException {

    private final String taskId;

    public A2aDelegationException(String message, String taskId) {
        super(message);
        this.taskId = taskId == null ? "" : taskId;
    }

    public String taskId() {
        return taskId;
    }
}
