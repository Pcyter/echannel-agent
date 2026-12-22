package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.config.AgentProperties;
import com.nxch.agent.app.web.ChatController;
import com.nxch.agent.app.web.ChatRequest;
import com.nxch.agent.core.runtime.AgentRuntime;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.model.ModelGateway;
import com.nxch.agent.model.ModelMessage;
import com.nxch.agent.model.ModelResponse;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

/** 复现截图三轮对话：名称先行 -> 授权生成编码 -> 指代「之前提交过」。 */
class DialogueMemoryIntegrationTest {

    private static RdmpDtos.ProjectView project(String code) {
        return new RdmpDtos.ProjectView(8L, code, "测试项目", null, "anonymous", 1, null, null);
    }

    @Test
    void threeTurnDialogueRememberNameAndExecutesProjectCreation() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(client.createProject(any(), anyString())).thenAnswer(
                invocation -> project(String.valueOf(invocation.<RdmpDtos.CreateProjectRequest>getArgument(0).projectCode())));

        AtomicInteger call = new AtomicInteger();
        Mockito.when(gateway.chat(any(), any())).thenAnswer(invocation -> switch (call.incrementAndGet()) {
            case 1 -> ModelResponse.ok("""
                    {"tool":null,"arguments":{"name":"测试项目"},"missing_fields":["projectCode"],
                     "reason":"缺少必填字段","used_context":"名称=测试项目"}
                    """, 60, 20, "test");
            case 2 -> ModelResponse.ok("""
                    {"tool":null,"missing_fields":["projectCode"],"reason":"缺少必填字段"}
                    """, 60, 20, "test");
            default -> ModelResponse.ok("""
                    {"tool":"rdmp_project_create","arguments":{"projectCode":"__GENERATE__","name":"测试项目"}}
                    """, 70, 25, "test");
        });

        ToolRegistry registry = new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client), new RequirementApproveTool(client),
                new ProjectCreateTool(client), new ProjectQueryTool(client), new ProjectArchiveTool(client)));
        // 控制器与运行时共用同一个会话存储，才能跨轮继承历史与槽位
        InMemorySessionStore store = new InMemorySessionStore(120);
        AgentRuntime runtime = new RequirementDialogueRuntime(registry, new LlmToolCallPlanner(gateway, registry),
                store, new AgentProperties());
        ChatController controller = new ChatController(runtime, store, new AgentProperties());

        var turn1 = controller.chat(new ChatRequest("s", "创建一个项目，名称为：测试项目",
                List.of("rdmp_project_create"), 8)).data();
        assertThat(turn1.text()).contains("projectCode").doesNotContain("缺少必填字段: name");

        var turn2 = controller.chat(new ChatRequest("s", "项目编码你来生成",
                List.of("rdmp_project_create"), 8)).data();
        assertThat(turn2.text()).contains("结论：", "思考轮次：2", "system-generated");
        Mockito.verify(client, Mockito.times(1)).createProject(any(), anyString());

        var turn3 = controller.chat(new ChatRequest("s", "项目名称之前已经提交过了",
                List.of("rdmp_project_create"), 8)).data();
        assertThat(turn3.text()).contains("结论：").doesNotContain("无法判断意图");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ModelMessage>> captor = ArgumentCaptor.forClass(List.class);
        Mockito.verify(gateway, Mockito.atLeast(4)).chat(captor.capture(), any());
        assertThat(captor.getAllValues().get(captor.getAllValues().size() - 1))
                .extracting(ModelMessage::content)
                .anySatisfy(content -> assertThat(content).contains("测试项目"));
    }
}
