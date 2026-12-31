package com.nxch.agent.runtime.dialogue;

/** 沙箱后端不可达：诚实降级，不回退宿主 shell 执行。 */
public class SandboxUnavailableException extends RuntimeException {

    public SandboxUnavailableException(String message) {
        super(message);
    }

    public SandboxUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
