package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.rdmp.RdmpDtos.PageResult;
import com.nxch.agent.app.rdmp.RdmpDtos.ProjectDetail;
import com.nxch.agent.app.rdmp.RdmpDtos.ProjectView;
import com.nxch.agent.app.rdmp.RdmpDtos.RequirementDetail;
import com.nxch.agent.app.rdmp.RdmpDtos.RequirementView;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.model.ModelGateway;
import com.nxch.agent.model.ModelResponse;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;

class RequirementDialogueRuntimeTest {

    private static ToolContext ctx(String user) {
        return new ToolContext(user, "nxch", List.of("operator"), "local", "s1", "t1", "tr1");
    }

    private static RequirementView view(long id, String reqCode, String status, int version) {
        return new RequirementView(id, reqCode, 1L, "t", null, "FEATURE", "P2", status,
                "alice", "alice", "alice", LocalDate.now(), null, version, "alice", "alice", "-", "-");
    }

    private static ProjectView project(long id, String code, int status) {
        return new ProjectView(id, code, "演示项目", "desc", "alice", status, null, null);
    }

    private static ToolRegistry registry(RdmpClient client) {
        return new ToolRegistry(List.of(
                new RequirementQueryTool(client), new RequirementCreateTool(client), new RequirementApproveTool(client),
                new ProjectCreateTool(client), new ProjectQueryTool(client), new ProjectArchiveTool(client)));
    }

    private static AgentRequest request(String input, List<String> allowedTools) {
        return new AgentRequest("s", input, allowedTools, Map.of(), 8);
    }

    private static void modelReturns(ModelGateway gateway, String content) {
        Mockito.when(gateway.chat(any(), any())).thenReturn(ModelResponse.ok(content, 100, 30, "test"));
    }

    private static RequirementDialogueRuntime runtime(RdmpClient client, ModelGateway gateway) {
        ToolRegistry registry = registry(client);
        return new RequirementDialogueRuntime(registry, new LlmToolCallPlanner(gateway, registry));
    }

    @Test
    void allSixToolsExecuteWhenAuthorized() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(client.page(any(), isNull(), isNull(), isNull(), isNull(), anyInt(), anyInt()))
                .thenReturn(new PageResult<>(18, 1, 20, List.of(view(1, "REQ-1", "DRAFT", 1))));
        Mockito.when(client.create(any(), eq("alice"))).thenReturn(view(9, "REQ-C-0001", "DRAFT", 1));
        Mockito.when(client.detail(3L)).thenReturn(new RequirementDetail(view(3, "REQ-3", "REVIEWING", 4),
                null, null, null));
        Mockito.when(client.transition(eq(3L), any(), eq("alice")))
                .thenReturn(view(3, "REQ-3", "SCHEDULED", 5));
        Mockito.when(client.listProjects()).thenReturn(List.of(project(7L, "DEMO_1", 1)));
        Mockito.when(client.createProject(any(), eq("alice"))).thenReturn(project(8L, "DEMO_2", 1));
        Mockito.when(client.archiveProject(7L, "alice")).thenReturn(project(7L, "DEMO_1", 0));
        RequirementDialogueRuntime runtime = runtime(client, gateway);

        // READ_ONLY 默认放行
        modelReturns(gateway, "{\"tool\":\"rdmp_requirement_query\",\"arguments\":{}}");
        AgentReply reqQuery = runtime.invoke(request("查询需求", List.of()), ctx("alice"));
        assertThat(reqQuery.degraded()).isFalse();
        assertThat(reqQuery.confidence()).isEqualTo(Confidence.MEDIUM);
        assertThat(reqQuery.evidence().get(0).source()).isEqualTo("rdmp_requirement_query");
        assertThat(reqQuery.text()).contains("共 18 条");

        modelReturns(gateway, "{\"tool\":\"rdmp_project_query\",\"arguments\":{}}");
        AgentReply projQuery = runtime.invoke(request("有哪些项目", List.of()), ctx("alice"));
        assertThat(projQuery.degraded()).isFalse();
        assertThat(projQuery.text()).contains("共 1 个");

        // 4 个 WRITE 工具在显式授权后执行
        modelReturns(gateway, "{\"tool\":\"rdmp_requirement_create\",\"arguments\":{\"title\":\"登录失败重试\"}}");
        AgentReply reqCreate = runtime.invoke(request("新建需求", List.of("rdmp_requirement_create")), ctx("alice"));
        assertThat(reqCreate.degraded()).isFalse();
        assertThat(reqCreate.text()).contains("REQ-C-0001");
        Mockito.verify(client).create(any(), eq("alice"));

        modelReturns(gateway, "{\"tool\":\"rdmp_requirement_approve\",\"arguments\":{\"id\":3,\"remark\":\"同意\"}}");
        AgentReply reqApprove = runtime.invoke(request("审批需求 3", List.of("rdmp_requirement_approve")), ctx("alice"));
        assertThat(reqApprove.degraded()).isFalse();
        assertThat(reqApprove.text()).contains("SCHEDULED", "REQ-3");

        modelReturns(gateway, "{\"tool\":\"rdmp_project_create\",\"arguments\":{\"projectCode\":\"DEMO_2\",\"name\":\"演示项目\"}}");
        AgentReply projCreate = runtime.invoke(request("创建项目", List.of("rdmp_project_create")), ctx("alice"));
        assertThat(projCreate.degraded()).isFalse();
        assertThat(projCreate.text()).contains("DEMO_2");
        Mockito.verify(client).createProject(any(), eq("alice"));

        modelReturns(gateway, "{\"tool\":\"rdmp_project_archive\",\"arguments\":{\"id\":7}}");
        AgentReply projArchive = runtime.invoke(request("归档项目 7", List.of("rdmp_project_archive")), ctx("alice"));
        assertThat(projArchive.degraded()).isFalse();
        assertThat(projArchive.text()).contains("status=0");
        Mockito.verify(client).archiveProject(7L, "alice");
    }

    @Test
    void allFourWriteToolsRejectedWhenNotAuthorized() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        RequirementDialogueRuntime runtime = runtime(client, gateway);
        Map<String, String> calls = Map.of(
                "rdmp_requirement_create", "{\"tool\":\"rdmp_requirement_create\",\"arguments\":{\"title\":\"x\"}}",
                "rdmp_requirement_approve", "{\"tool\":\"rdmp_requirement_approve\",\"arguments\":{\"id\":3}}",
                "rdmp_project_create", "{\"tool\":\"rdmp_project_create\",\"arguments\":{\"projectCode\":\"DEMO_1\",\"name\":\"x\"}}",
                "rdmp_project_archive", "{\"tool\":\"rdmp_project_archive\",\"arguments\":{\"id\":7}}");

        calls.forEach((tool, json) -> {
            modelReturns(gateway, json);
            AgentReply reply = runtime.invoke(request("执行 " + tool, List.of()), ctx("alice"));
            assertThat(reply.degraded()).as(tool).isTrue();
            assertThat(reply.degradeReason()).as(tool).isEqualTo("ToolNotAllowed / 授权");
        });
        Mockito.verifyNoInteractions(client);
    }

    @Test
    void rejectsHallucinatedToolAndInvalidJson() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        RequirementDialogueRuntime runtime = runtime(client, gateway);

        modelReturns(gateway, "{\"tool\":\"rdmp_delete_everything\",\"arguments\":{}}");
        AgentReply hallucinated = runtime.invoke(request("删掉所有需求", List.of("rdmp_delete_everything")), ctx("alice"));
        assertThat(hallucinated.degraded()).isTrue();
        assertThat(hallucinated.degradeReason()).isEqualTo("ToolNotAllowed / 授权");

        modelReturns(gateway, "[MOCK] 模型通道为本地模拟，未调用真实大模型。");
        AgentReply mockText = runtime.invoke(request("查询需求", List.of()), ctx("alice"));
        assertThat(mockText.degraded()).isTrue();
        assertThat(mockText.degradeReason()).isEqualTo("ToolCallInvalid / 参数");

        modelReturns(gateway, "{\"tool\":\"rdmp_project_create\",\"arguments\":{\"projectCode\":\"DEMO_1\",\"name\":\"x\",\"deleted\":true}}");
        AgentReply badArgs = runtime.invoke(request("创建项目", List.of("rdmp_project_create")), ctx("alice"));
        assertThat(badArgs.degraded()).isTrue();
        assertThat(badArgs.degradeReason()).isEqualTo("ToolCallInvalid / 参数");
        Mockito.verifyNoInteractions(client);
    }

    @Test
    void modelDeclinesToolReturnsLowConfidenceClarification() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        modelReturns(gateway, "{\"tool\":null,\"reason\":\"缺少必填字段: projectCode\"}");
        AgentReply reply = runtime(client, gateway).invoke(request("帮我建个项目", List.of()), ctx("alice"));

        assertThat(reply.degraded()).isFalse();
        assertThat(reply.confidence()).isEqualTo(Confidence.LOW);
        assertThat(reply.text()).contains("缺少必填字段: projectCode");
        Mockito.verifyNoInteractions(client);
    }

    @Test
    void upstreamErrorCodesSurfaceInEvidence() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(client.createProject(any(), eq("alice")))
                .thenThrow(new ToolException("rdmp_project_create", "RDMP code=1004 项目编码重复 traceId=tr1"));
        modelReturns(gateway, "{\"tool\":\"rdmp_project_create\",\"arguments\":{\"projectCode\":\"DEMO_1\",\"name\":\"x\"}}");
        AgentReply reply = runtime(client, gateway).invoke(request("创建项目", List.of("rdmp_project_create")), ctx("alice"));

        assertThat(reply.degraded()).isTrue();
        assertThat(reply.text()).contains("1004");
        assertThat(reply.evidence().get(0).snippet()).contains("1004");
    }

    @Test
    void deterministicInputNeverBypassesModel() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        modelReturns(gateway, "{\"tool\":null,\"reason\":\"未调用工具\"}");
        AgentReply reply = runtime(client, gateway).invoke(
                request("新增需求 项目=1 标题:登录失败重试", List.of("rdmp_requirement_create")), ctx("alice"));

        assertThat(reply.confidence()).isEqualTo(Confidence.LOW);
        Mockito.verifyNoInteractions(client);
    }

    @Test
    void convergesInTwoRoundsWithGeneratedCodeAndRealUsage() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(client.createProject(any(), eq("alice"))).thenReturn(project(8L, "PROJ_TEST", 1));
        Mockito.when(gateway.chat(any(), any())).thenReturn(
                ModelResponse.ok("""
                        {"tool":null,"reason":"缺少必填字段","missing_fields":["projectCode"],
                         "used_context":"名称=测试项目"}
                        """, 60, 20, "test"),
                ModelResponse.ok("""
                        {"tool":"rdmp_project_create","arguments":{"projectCode":"__GENERATE__","name":"测试项目"}}
                        """, 70, 25, "test"));

        AgentReply reply = runtime(client, gateway).invoke(
                request("创建一个项目，名称为：测试项目，项目编码你来生成", List.of("rdmp_project_create")), ctx("alice"));

        assertThat(reply.degraded()).isFalse();
        assertThat(reply.confidence()).isEqualTo(Confidence.MEDIUM);
        assertThat(reply.text()).contains("思考轮次：2", "推导字段：projectCode=", "system-generated", "已用上下文");
        assertThat(reply.usage().promptTokens()).isEqualTo(130);
        assertThat(reply.usage().completionTokens()).isEqualTo(45);
        assertThat(reply.usage().model()).isEqualTo("test");
        Mockito.verify(client).createProject(any(), eq("alice"));
        Mockito.verify(gateway, Mockito.times(2)).chat(any(), any());
    }

    @Test
    void stopsWhenStateDoesNotChange() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        modelReturns(gateway, "{\"tool\":null,\"reason\":\"未调用工具\"}");

        AgentReply reply = runtime(client, gateway).invoke(request("随便聊聊", List.of()), ctx("alice"));

        assertThat(reply.confidence()).isEqualTo(Confidence.LOW);
        assertThat(reply.text()).contains("思考轮次：1", "待确认字段：无", "未调用工具");
        Mockito.verify(gateway, Mockito.times(1)).chat(any(), any());
    }

    @Test
    void stopsAtMaxRoundsWithExplicitTerminationReason() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        modelReturns(gateway, "{\"tool\":null,\"reason\":\"缺少必填字段\",\"missing_fields\":[\"projectCode\"]}");

        AgentReply reply = runtime(client, gateway).invoke(
                new AgentRequest("s", "项目编码你来生成", List.of(), Map.of(), 1), ctx("alice"));

        assertThat(reply.degraded()).isFalse();
        assertThat(reply.text()).contains("达到最大推理轮次 1", "思考轮次：1");
        Mockito.verifyNoInteractions(client);
    }

    @Test
    void derivedFieldsDoNotBypassWriteAuthorization() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        Mockito.when(gateway.chat(any(), any())).thenReturn(
                ModelResponse.ok("{\"tool\":null,\"reason\":\"缺少必填字段\",\"missing_fields\":[\"projectCode\"]}",
                        10, 5, "test"),
                ModelResponse.ok("{\"tool\":\"rdmp_project_create\",\"arguments\":{\"projectCode\":\"__GENERATE__\",\"name\":\"测试项目\"}}",
                        10, 5, "test"));

        AgentReply reply = runtime(client, gateway).invoke(
                request("创建项目，名称测试项目，项目编码你来生成", List.of()), ctx("alice"));

        assertThat(reply.degraded()).isTrue();
        assertThat(reply.degradeReason()).isEqualTo("ToolNotAllowed / 授权");
        Mockito.verifyNoInteractions(client);
    }

    @Test
    void clarificationListsPendingFieldsAndUsedContext() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        ModelGateway gateway = Mockito.mock(ModelGateway.class);
        modelReturns(gateway, "{\"tool\":null,\"reason\":\"缺少必填字段\",\"missing_fields\":[\"projectCode\"],\"used_context\":\"名称=测试项目\"}");

        AgentReply reply = runtime(client, gateway).invoke(
                request("创建一个项目，名称为：测试项目", List.of()), ctx("alice"));

        assertThat(reply.text()).contains("待确认字段：projectCode", "已用上下文", "名称=测试项目", "置信度：low");
        Mockito.verifyNoInteractions(client);
    }
}
