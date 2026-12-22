package com.nxch.agent.app.rdmp;

import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.model.ModelGateway;
import com.nxch.agent.model.ModelMessage;
import com.nxch.agent.model.ModelOptions;
import com.nxch.agent.model.ModelResponse;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

class LlmToolCallPlannerTest {

    private static ToolRegistry registry() {
        RdmpClient dummy = Mockito.mock(RdmpClient.class);
        return new ToolRegistry(List.of(
                new RequirementQueryTool(dummy), new RequirementCreateTool(dummy), new RequirementApproveTool(dummy),
                new ProjectCreateTool(dummy), new ProjectQueryTool(dummy), new ProjectArchiveTool(dummy)));
    }

    @Test
    void promptContainsExactlySixRdmpTools() {
        LlmToolCallPlanner planner = new LlmToolCallPlanner(Mockito.mock(ModelGateway.class), registry());
        String prompt = planner.systemPrompt();
        assertThat(LlmToolCallPlanner.DIALOGUE_TOOLS).hasSize(6);
        LlmToolCallPlanner.DIALOGUE_TOOLS.forEach(tool -> assertThat(prompt).contains(tool));
        assertThat(prompt).contains("projectId:Long", "title:String", "id:Long", "projectCode:String");
        assertThat(prompt).contains("[WRITE]", "[READ_ONLY]");
    }

    @Test
    void registeredToolOutsideCatalogIsExcludedAndRejected() {
        RdmpClient dummy = Mockito.mock(RdmpClient.class);
        ToolRegistry all = new ToolRegistry(List.of(
                new RequirementQueryTool(dummy), new RequirementCreateTool(dummy), new RequirementApproveTool(dummy),
                new ProjectCreateTool(dummy), new ProjectQueryTool(dummy), new ProjectArchiveTool(dummy),
                new com.nxch.agent.tools.SummarizeLogTool()));
        LlmToolCallPlanner planner = new LlmToolCallPlanner(Mockito.mock(ModelGateway.class), all);

        assertThat(planner.systemPrompt()).doesNotContain("summarize_log");
        assertThatThrownBy(() -> planner.parse("{\"tool\":\"summarize_log\",\"arguments\":{}}"))
                .isInstanceOf(ToolNotAllowedException.class)
                .hasMessageContaining("不在对话工具目录内");
    }

    @Test
    void planSendsPromptAndUserInputThroughGuardedGateway() {
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(gateway.chat(any(), any())).thenReturn(ModelResponse.ok(
                "{\"tool\":null,\"reason\":\"仅咨询\"}", 50, 10, "test"));
        LlmToolCallPlanner planner = new LlmToolCallPlanner(gateway, registry());

        LlmToolCallPlanner.ToolCallPlan plan = planner.plan("今天天气怎么样");

        assertThat(plan.tool()).isNull();
        assertThat(plan.reason()).isEqualTo("仅咨询");
        Mockito.verify(gateway).chat(any(), eq(new ModelOptions(2048, 0.0)));
        Mockito.verify(gateway).chat(eq(List.of(
                ModelMessage.system(planner.systemPrompt()), ModelMessage.user("今天天气怎么样"))), any());
    }

    @Test
    void parseExtractsJsonFromCodeFenceAndSurroundingText() {
        LlmToolCallPlanner planner = new LlmToolCallPlanner(Mockito.mock(ModelGateway.class), registry());
        LlmToolCallPlanner.ToolCallPlan plan = planner.parse("""
                分析如下：
                ```json
                {"tool":"rdmp_requirement_approve","arguments":{"id":"34","remark":"同意 上线"}}
                ```
                以上。
                """);
        assertThat(plan.tool()).isEqualTo("rdmp_requirement_approve");
        assertThat(plan.arguments()).containsEntry("id", "34").containsEntry("remark", "同意 上线");
    }

    @Test
    void parseRejectsUnregisteredTool() {
        LlmToolCallPlanner planner = new LlmToolCallPlanner(Mockito.mock(ModelGateway.class), registry());
        assertThatThrownBy(() -> planner.parse("{\"tool\":\"rdmp_requirement_drop\",\"arguments\":{}}"))
                .isInstanceOf(ToolNotAllowedException.class)
                .hasMessageContaining("工具未注册");
    }

    @Test
    void bindInputRejectsUnknownFieldsAndCoercesNumbers() {
        RequirementCreateTool create = new RequirementCreateTool(Mockito.mock(RdmpClient.class));
        assertThatThrownBy(() -> LlmToolCallPlanner.bindInput(create,
                Map.of("title", "x", "deleted", true)))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("未知参数: deleted");

        // 项目标识已下线：projectId 不再是合法入参，模型若仍输出应被拒绝
        assertThatThrownBy(() -> LlmToolCallPlanner.bindInput(create,
                Map.of("projectId", 1, "title", "x")))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("未知参数: projectId");

        Object bound = LlmToolCallPlanner.bindInput(create,
                Map.of("title", "登录失败重试", "priority", "P1"));
        assertThat(bound).isInstanceOf(RequirementCreateTool.Input.class);
        RequirementCreateTool.Input input = (RequirementCreateTool.Input) bound;
        assertThat(input.title()).isEqualTo("登录失败重试");
        assertThat(input.priority()).isEqualTo("P1");
        assertThat(input.description()).isNull();
    }

    @Test
    void parseRejectsUnbalancedJson() {
        LlmToolCallPlanner planner = new LlmToolCallPlanner(Mockito.mock(ModelGateway.class), registry());
        assertThatThrownBy(() -> planner.parse("{\"tool\":\"rdmp_requirement_query\""))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("未闭合");
    }

    @Test
    void planWithUsageIncludesHistoryAndDoesNotDuplicateCurrentInput() {
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(gateway.chat(any(), any())).thenReturn(ModelResponse.ok(
                "{\"tool\":null,\"reason\":\"仅咨询\"}", 50, 10, "test"));
        LlmToolCallPlanner planner = new LlmToolCallPlanner(gateway, registry());
        List<ModelMessage> history = List.of(
                ModelMessage.user("创建一个项目，名称为：测试项目"),
                ModelMessage.assistant("已识别名称"),
                ModelMessage.user("项目编码你来生成"));

        planner.planWithUsage("项目编码你来生成", history, DialogueSlots.empty(), null, 10);

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<ModelMessage>> captured = org.mockito.ArgumentCaptor.forClass(List.class);
        Mockito.verify(gateway).chat(captured.capture(), any());
        assertThat(captured.getValue()).containsExactly(
                ModelMessage.system(planner.systemPrompt()),
                ModelMessage.user("创建一个项目，名称为：测试项目"),
                ModelMessage.assistant("已识别名称"),
                ModelMessage.user("项目编码你来生成"));
    }

    @Test
    void planWithUsageTruncatesHistoryToConfiguredLimit() {
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(gateway.chat(any(), any())).thenReturn(ModelResponse.ok(
                "{\"tool\":null,\"reason\":\"仅咨询\"}", 50, 10, "test"));
        LlmToolCallPlanner planner = new LlmToolCallPlanner(gateway, registry());
        List<ModelMessage> history = List.of(
                ModelMessage.user("m1"), ModelMessage.assistant("a1"), ModelMessage.user("m2"),
                ModelMessage.assistant("a2"), ModelMessage.user("m3"));

        planner.planWithUsage("当前输入", history, DialogueSlots.empty(), "系统反馈：缺字段", 3);

        @SuppressWarnings("unchecked")
        org.mockito.ArgumentCaptor<List<ModelMessage>> captured = org.mockito.ArgumentCaptor.forClass(List.class);
        Mockito.verify(gateway).chat(captured.capture(), any());
        assertThat(captured.getValue()).containsExactly(
                ModelMessage.system(planner.systemPrompt()),
                ModelMessage.user("m2"), ModelMessage.assistant("a2"), ModelMessage.user("m3"),
                ModelMessage.user("【系统反馈】系统反馈：缺字段"), ModelMessage.user("当前输入"));
    }

    @Test
    void parseReadsStructuredClarificationAndPromptDeclaresFieldPolicies() {
        LlmToolCallPlanner planner = new LlmToolCallPlanner(Mockito.mock(ModelGateway.class), registry());
        LlmToolCallPlanner.ToolCallPlan plan = planner.parse("""
                {"tool":null,"reason":"缺少必填字段",
                 "missing_fields":["projectCode"],"used_context":"已知名称=测试项目"}
                """);
        assertThat(plan.tool()).isNull();
        assertThat(plan.missingFields()).containsExactly("projectCode");
        assertThat(plan.usedContext()).isEqualTo("已知名称=测试项目");

        String prompt = planner.systemPrompt();
        assertThat(prompt).contains("projectCode = GENERABLE【可生成】");
        assertThat(prompt).contains("name = REQUIRED_USER【必须由用户提供】");
        assertThat(prompt).contains("__GENERATE__");
        assertThat(prompt).contains("会话历史中的指代");
    }
}
