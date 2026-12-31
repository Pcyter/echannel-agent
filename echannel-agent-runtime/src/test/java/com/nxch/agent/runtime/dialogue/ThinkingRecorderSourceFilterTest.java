package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.runtime.ThinkingEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.AgentStartEvent;
import io.agentscope.core.event.ModelCallStartEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务 6.1 / design D8：按 {@code event.getSource()} 分级过滤子 Agent、Plan Mode 与沙箱事件。
 *
 * <p>用户可见阶段文案不得出现内部工具名、子 Agent 标识、shell 命令、沙箱路径或计划文件名；
 * 子 Agent 的结果事件不得覆盖主 Agent 的最终回复。</p>
 */
class ThinkingRecorderSourceFilterTest {

    private static final String CHILD_SOURCE = "s1/requirement-reviewer/s1-requirement-reviewer-1";

    @Test
    void delegatedEventsAreFoldedAndNeverLeakInternalDetails() {
        List<ThinkingEvent> pushed = new ArrayList<>();
        var recorder = new AgentScopeDialogueRuntime.ThinkingRecorder(pushed::add);

        recorder.accept(new ModelCallStartEvent("reply-main"));
        recorder.accept(new ToolCallStartEvent("reply-main", "tc-1", "rdmp_requirement_query"));
        // 子 Agent / Plan Mode / 沙箱转发事件：source 非空
        recorder.accept(new AgentStartEvent("reply-child", "s1", "requirement-reviewer")
                .withSource(CHILD_SOURCE));
        recorder.accept(new ToolCallStartEvent("reply-child", "tc-2", "execute")
                .withSource(CHILD_SOURCE));
        recorder.accept(new ToolCallStartEvent("reply-child", "tc-3", "plan_write")
                .withSource(CHILD_SOURCE));
        recorder.accept(new ToolResultStartEvent("reply-child", "tc-2", "execute", "idem-1", "child")
                .withSource(CHILD_SOURCE));
        recorder.accept(new AgentResultEvent("reply-child", "idem-child",
                Msg.builderForRole(MsgRole.ASSISTANT).textContent("子 Agent 内部结论").build())
                .withSource(CHILD_SOURCE));
        // 主 Agent 最终结果
        Msg mainResult = Msg.builderForRole(MsgRole.ASSISTANT)
                .textContent("结论：共 1 条需求 REQ-20261223-0001").build();
        recorder.accept(new AgentResultEvent("reply-main", "idem-main", mainResult));

        assertThat(recorder.result()).isSameAs(mainResult);
        List<String> steps = recorder.steps();
        String all = String.join("\n", steps);
        assertThat(steps).contains("理解你的需求", "查询需求", "正在核对需求信息");
        assertThat(all).doesNotContain("execute", "plan_write", "requirement-reviewer",
                "req-child", "s1-requirement-reviewer-1", "plans/PLAN.md",
                "sh -c", "/workspace/", "子 Agent 内部结论");
        assertThat(pushed).hasSize(steps.size());
    }

    @Test
    void unknownInternalToolNamesNeverReachUserSteps() {
        var recorder = new AgentScopeDialogueRuntime.ThinkingRecorder(null);
        for (String tool : List.of("read_file", "grep_files", "write_file", "edit_file",
                "plan_enter", "plan_exit", "todo_write", "agent_spawn", "session_search",
                "load_skill_through_path", "execute")) {
            recorder.accept(new ToolCallStartEvent("r", "t", tool));
        }
        String all = String.join("\n", recorder.steps());
        assertThat(all).doesNotContain("read_file", "grep_files", "write_file", "edit_file",
                "plan_enter", "plan_exit", "todo_write", "agent_spawn", "session_search",
                "load_skill_through_path", "execute");
        assertThat(all).contains("本次操作");
    }
}
