package com.nxch.agent.model;

public record ModelOptions(int maxTokens, double temperature) {

    public static ModelOptions defaults() {
        return new ModelOptions(1024, 0.2);
    }
}
