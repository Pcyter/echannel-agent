package com.nxch.agent.runtime.dialogue;

import io.agentscope.core.agent.RuntimeContext;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 授权载体随调用隔离，且不进入 AgentState。 */
class DialogueRunContextTest {

    @Test
    void authorizationContextIsIsolatedPerCallAndNotPartOfAgentState() {
        ToolRunRecorder firstRecorder = new ToolRunRecorder();
        RuntimeContext first = RuntimeContext.builder()
                .userId("u1")
                .sessionId("s1")
                .put(DialogueRunContext.class, new DialogueRunContext(
                        Set.of("rdmp_requirement_create"), null, firstRecorder, "u1", "s1", "task-1"))
                .put("X-Task-Id", "task-1")
                .build();
        RuntimeContext second = RuntimeContext.builder()
                .userId("u2")
                .sessionId("s1")
                .put(DialogueRunContext.class, new DialogueRunContext(
                        Set.of(), null, new ToolRunRecorder(), "u2", "s1", "task-2"))
                .put("X-Task-Id", "task-2")
                .build();

        assertThat(first.getUserId()).isEqualTo("u1");
        assertThat(first.getSessionId()).isEqualTo("s1");
        assertThat((Object) first.get("X-Task-Id")).isEqualTo("task-1");
        assertThat(DialogueRunContext.from(first).allowedTools()).containsExactly("rdmp_requirement_create");
        assertThat(DialogueRunContext.from(first).recorder()).isSameAs(firstRecorder);
        assertThat(DialogueRunContext.from(second).allowedTools()).isEmpty();
        assertThat(DialogueRunContext.from(second).userId()).isEqualTo("u2");
        assertThat((Object) DialogueRunContext.from(RuntimeContext.empty())).isNull();
        // 载体与追踪标识只存在于瞬态 extra，不写入 AgentState
        // 载体存于类型化属性表，字符串 extra 仅含追踪标识，均不进入 AgentState
        assertThat(first.getExtra().keySet()).containsExactly("X-Task-Id");
    }
}
