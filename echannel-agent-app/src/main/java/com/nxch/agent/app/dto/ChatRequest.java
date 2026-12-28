package com.nxch.agent.app.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record ChatRequest(
        @NotBlank(message = "sessionId 不能为空")
        String sessionId,

        @NotBlank(message = "input 不能为空")
        @Size(max = 20000, message = "input 不得超过 20000 字符")
        String input,

        List<String> allowedTools,

        Integer maxRounds
) {
    public ChatRequest {
        allowedTools = allowedTools == null ? List.of() : List.copyOf(allowedTools);
    }
}
