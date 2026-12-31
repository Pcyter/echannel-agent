package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import com.nxch.agent.core.tool.ToolResult;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.ToolCallParam;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthorizingAgentToolTest {

    record CreateInput(String title) {
    }

    private final ToolContext context = new ToolContext(
            "tester", "nxch", List.of("operator"), "beta", "s-1", "task-1", "trace-1");

    private AgentTool<CreateInput, ToolResult> createTool(Permission permission) {
        return new AgentTool<>() {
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
                return permission;
            }

            @Override
            public ToolResult invoke(CreateInput input, ToolContext ctx) {
                return ToolResult.ok(Map.of("id", "REQ-1"), "已新增需求：" + input.title());
            }
        };
    }

    @Test
    void readOnlyToolRunsWithoutAuthorization() {
        AuthorizingAgentTool tool = new AuthorizingAgentTool(createTool(Permission.READ_ONLY), Set.of(), context);

        tool.checkPermission();

        assertThat(tool.isReadOnly()).isTrue();
        assertThat(tool.getParameters()).containsEntry("type", "object");
    }

    @Test
    void writeToolWithoutAuthorizationIsRejected() {
        AuthorizingAgentTool tool = new AuthorizingAgentTool(createTool(Permission.WRITE), Set.of(), context);

        assertThatThrownBy(tool::checkPermission)
                .isInstanceOf(ToolNotAllowedException.class)
                .hasMessageContaining("allowedTools");
    }

    @Test
    void writeToolWithAuthorizationExecutes() {
        AuthorizingAgentTool tool = new AuthorizingAgentTool(
                createTool(Permission.WRITE), Set.of("rdmp_requirement_create"), context);

        Mono<ToolResultBlock> result = tool.callAsync(null);

        ToolResultBlock block = result.block();
        assertThat(block).isNotNull();
        assertThat(block.getOutput().toString()).contains("已新增需求");
    }

    @Test
    void unauthorizedWriteIsReportedWithoutRunningTheTool() {
        ToolRunRecorder recorder = new ToolRunRecorder();
        AuthorizingAgentTool tool = new AuthorizingAgentTool(createTool(Permission.WRITE), Set.of(), context, recorder);

        ToolResultBlock block = tool.callAsync(null).block();

        assertThat(block).isNotNull();
        assertThat(block.getOutput().toString()).contains("需要用户先授权");
        assertThat(recorder.anyDenied()).isTrue();
        assertThat(recorder.runs()).isEmpty();
    }

    @Test
    void sameWriteIsExecutedOnlyOnceWithinOneRequest() {
        ToolRunRecorder recorder = new ToolRunRecorder();
        AuthorizingAgentTool tool = new AuthorizingAgentTool(
                createTool(Permission.WRITE), Set.of("rdmp_requirement_create"), context, recorder);

        tool.callAsync(null).block();
        ToolResultBlock second = tool.callAsync(null).block();

        assertThat(second.getOutput().toString()).contains("已新增需求");
        assertThat(recorder.runs()).hasSize(1);
    }

    @Test
    void parametersAreDerivedFromTheInputRecord() {
        AuthorizingAgentTool tool = new AuthorizingAgentTool(createTool(Permission.WRITE), Set.of(), context);

        assertThat(tool.getParameters().toString()).contains("title").doesNotContain("required");
        assertThat(tool.getName()).isEqualTo("rdmp_requirement_create");
        assertThat(tool.getDescription()).isEqualTo("新建需求");
    }

    @Test
    void concurrentSessionsUseTheirOwnAuthorizationAndRecorder() {
        AuthorizingAgentTool tool = new AuthorizingAgentTool(createTool(Permission.WRITE));
        ToolRunRecorder allowedRecorder = new ToolRunRecorder();
        ToolRunRecorder deniedRecorder = new ToolRunRecorder();
        RuntimeContext allowedContext = RuntimeContext.builder()
                .userId("u1").sessionId("s1")
                .put(DialogueRunContext.class, new DialogueRunContext(
                        Set.of("rdmp_requirement_create"), context, allowedRecorder, "u1", "s1", "task-1"))
                .build();
        RuntimeContext deniedContext = RuntimeContext.builder()
                .userId("u2").sessionId("s1")
                .put(DialogueRunContext.class, new DialogueRunContext(
                        Set.of(), context, deniedRecorder, "u2", "s1", "task-2"))
                .build();

        ToolResultBlock allowed = tool.callAsync(ToolCallParam.builder()
                .input(Map.of("title", "需求A")).runtimeContext(allowedContext).build()).block();
        ToolResultBlock denied = tool.callAsync(ToolCallParam.builder()
                .input(Map.of("title", "需求B")).runtimeContext(deniedContext).build()).block();

        assertThat(allowed).isNotNull();
        assertThat(allowed.getOutput().toString()).contains("已新增需求");
        assertThat(denied).isNotNull();
        assertThat(denied.getOutput().toString()).contains("需要用户先授权");
        assertThat(allowedRecorder.runs()).hasSize(1);
        assertThat(deniedRecorder.runs()).isEmpty();
        assertThat(deniedRecorder.anyDenied()).isTrue();
    }
}
