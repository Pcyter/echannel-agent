package com.nxch.agent.core.tool;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolRegistryTest {

    private final ToolRegistry registry = new ToolRegistry(List.of(new EchoTool()));

    @Test
    void registersTool() {
        assertThat(registry.names()).containsExactly("echo_tool");
        assertThat(registry.size()).isEqualTo(1);
    }

    @Test
    void rejectsUnknownTool() {
        assertThatThrownBy(() -> registry.require("rm_rf"))
                .isInstanceOf(ToolNotAllowedException.class)
                .hasMessageContaining("未注册");
    }

    @Test
    void rejectsToolOutsideAllowList() {
        assertThatThrownBy(() -> registry.require("echo_tool", Set.of("other"), Set.of(Permission.READ_ONLY)))
                .isInstanceOf(ToolNotAllowedException.class)
                .hasMessageContaining("授权");
    }

    @Test
    void rejectsToolWithWrongPermission() {
        assertThatThrownBy(() -> registry.require("echo_tool", Set.of("echo_tool"), Set.of(Permission.WRITE)))
                .isInstanceOf(ToolNotAllowedException.class)
                .hasMessageContaining("权限");
    }

    static class EchoTool implements AgentTool<String, ToolResult> {
        @Override
        public String name() {
            return "echo_tool";
        }

        @Override
        public String description() {
            return "回显输入，仅用于测试";
        }

        @Override
        public Class<String> inputType() {
            return String.class;
        }

        @Override
        public Permission permission() {
            return Permission.READ_ONLY;
        }

        @Override
        public ToolResult invoke(String input, ToolContext ctx) {
            return ToolResult.ok(input);
        }
    }
}
