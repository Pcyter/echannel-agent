package com.nxch.agent.core.model;

public class ModelInvocationException extends RuntimeException {

    private final String provider;

    public ModelInvocationException(String provider, String message, Throwable cause) {
        super(message, cause);
        this.provider = provider;
    }

    public String getProvider() {
        return provider;
    }
}
