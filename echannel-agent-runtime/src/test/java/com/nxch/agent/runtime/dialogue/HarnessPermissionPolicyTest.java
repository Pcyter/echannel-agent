package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolResult;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.tool.ToolCallParam;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 权限策略在计划模式退出与子 Agent 委派路径下均不放宽写授权。 */
class HarnessPermissionPolicyTest {

    private static boolean isDenied(PermissionContextState state, String tool) {
        List<PermissionRule> rules = state.getDenyRules().get(tool);
        return rules != null && rules.stream()
                .anyMatch(rule -> rule.behavior() == PermissionBehavior.DENY);
    }

    @Test
    void unauthorizedWritesAndHostExecuteAreDeniedByDefault() {
        PermissionContextState state = HarnessPermissionPolicy.forAllowedTools(Set.of());

        assertThat(state.getMode()).isEqualTo(PermissionMode.DONT_ASK);
        assertThat(isDenied(state, "execute")).isTrue();
        HarnessPermissionPolicy.WRITE_TOOLS.forEach(tool -> assertThat(isDenied(state, tool)).isTrue());
    }

    @Test
    void onlyExplicitlyAuthorizedWriteIsRemovedFromDeny() {
        PermissionContextState state = HarnessPermissionPolicy.forAllowedTools(
                Set.of("rdmp_requirement_create"));

        assertThat(isDenied(state, "rdmp_requirement_create")).isFalse();
        assertThat(isDenied(state, "rdmp_requirement_approve")).isTrue();
        assertThat(isDenied(state, "rdmp_requirement_reject")).isTrue();
        assertThat(isDenied(state, "execute")).isTrue();
    }

    @Test
    void delegatedSubAgentAndPostPlanExitStillRejectUnauthorizedWrite() {
        // 子 Agent 或计划模式退出后的新调用不携带写授权：即使共享同一工具实例也必须被拒
        AgentTool<CreateInput, ToolResult> delegate = new AgentTool<>() {
            @Override
            public String name() {
                return "rdmp_requirement_create";
            }

            @Override
            public String description() {
                return "新建需求";
            }

            @Override
            public Class<CreateInput> inputType() {
                return CreateInput.class;
            }

            @Override
            public Permission permission() {
                return Permission.WRITE;
            }

            @Override
            public ToolResult invoke(CreateInput input, ToolContext ctx) {
                return ToolResult.ok(Map.of("id", "REQ-1"), "已新增需求：" + input.title());
            }
        };
        AuthorizingAgentTool tool = new AuthorizingAgentTool(delegate);
        PermissionContextState state = HarnessPermissionPolicy.forAllowedTools(Set.of());
        ToolRunRecorder recorder = new ToolRunRecorder();
        RuntimeContext childContext = RuntimeContext.builder()
                .userId("u1").sessionId("s1")
                .put(DialogueRunContext.class, new DialogueRunContext(
                        Set.of(), null, recorder, "u1", "s1", "task-1"))
                .build();

        ToolResultBlock result = tool.callAsync(ToolCallParam.builder()
                .input(Map.of("title", "登录失败重试")).runtimeContext(childContext).build()).block();

        assertThat(isDenied(state, "rdmp_requirement_create")).isTrue();
        assertThat(result).isNotNull();
        assertThat(result.getOutput().toString()).contains("需要用户先授权");
        assertThat(recorder.anyDenied()).isTrue();
        assertThat(recorder.runs()).isEmpty();
    }

    record CreateInput(String title) {
    }
}
