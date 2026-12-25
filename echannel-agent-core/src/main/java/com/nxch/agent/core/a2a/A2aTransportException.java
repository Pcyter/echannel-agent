package com.nxch.agent.core.a2a;

/**
 * A2A 传输或协议协商异常。对上层只暴露可读中文，不泄露内部异常类名。
 */
public class A2aTransportException extends RuntimeException {

    public A2aTransportException(String message) {
        super(message);
    }
}
