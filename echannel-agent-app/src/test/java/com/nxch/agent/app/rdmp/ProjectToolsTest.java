package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.rdmp.RdmpDtos.ProjectDetail;
import com.nxch.agent.app.rdmp.RdmpDtos.ProjectView;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolResult;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

class ProjectToolsTest {

    private static ToolContext ctx() {
        return new ToolContext("alice", "nxch", List.of("operator"), "local", "s1", "t1", "tr1");
    }

    private static ProjectView view(long id, String code, int status) {
        return new ProjectView(id, code, "演示项目", "desc", "alice", status, null, null);
    }

    @Test
    void createToolPermissionNameAndValidation() {
        ProjectCreateTool tool = new ProjectCreateTool(Mockito.mock(RdmpClient.class));
        assertThat(tool.name()).isEqualTo("rdmp_project_create");
        assertThat(tool.permission()).isEqualTo(Permission.WRITE);
        assertThat(tool.inputType()).isEqualTo(ProjectCreateTool.Input.class);
        assertThat(tool.description()).contains("不要用于创建需求");

        assertThatThrownBy(() -> tool.invoke(new ProjectCreateTool.Input("lower", "x", null, null), ctx()))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("projectCode");
        assertThatThrownBy(() -> tool.invoke(new ProjectCreateTool.Input("DEMO_1", " ", null, null), ctx()))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("name 必填");
    }

    @Test
    void createToolReturnsProjectViewSummary() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.createProject(any(), eq("alice"))).thenReturn(view(7L, "DEMO_1", 1));
        ToolResult result = new ProjectCreateTool(client).invoke(
                new ProjectCreateTool.Input("DEMO_1", "演示项目", "desc", "alice"), ctx());

        assertThat(result.summary()).contains("DEMO_1", "id=7", "status=1");
        assertThat(result.data()).isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) result.data();
        assertThat(data).containsEntry("projectCode", "DEMO_1");
    }

    @Test
    void queryToolSupportsListAndDetail() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.listProjects()).thenReturn(List.of(view(7L, "DEMO_1", 1), view(8L, "DEMO_2", 0)));
        Mockito.when(client.projectDetail(7L)).thenReturn(new ProjectDetail(
                7L, "DEMO_1", "演示项目", "desc", "alice", 1, null, null, Map.of("DRAFT", 2L)));
        ProjectQueryTool tool = new ProjectQueryTool(client);

        assertThat(tool.name()).isEqualTo("rdmp_project_query");
        assertThat(tool.permission()).isEqualTo(Permission.READ_ONLY);
        assertThat(tool.invoke(null, ctx()).summary()).contains("共 2 个");
        assertThat(tool.invoke(new ProjectQueryTool.Input(7L), ctx()).summary()).contains("DRAFT=2");
    }

    @Test
    void archiveToolRequiresIdAndReturnsFrozenStatus() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.archiveProject(7L, "alice")).thenReturn(view(7L, "DEMO_1", 0));
        ProjectArchiveTool tool = new ProjectArchiveTool(client);

        assertThat(tool.name()).isEqualTo("rdmp_project_archive");
        assertThat(tool.permission()).isEqualTo(Permission.WRITE);
        assertThatThrownBy(() -> tool.invoke(null, ctx()))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("id 必填");
        assertThat(tool.invoke(new ProjectArchiveTool.Input(7L), ctx()).summary()).contains("status=0");
    }

    @Test
    void upstreamErrorCodePropagates() {
        RdmpClient client = Mockito.mock(RdmpClient.class);
        Mockito.when(client.createProject(any(), eq("alice")))
                .thenThrow(new ToolException("rdmp_project_create", "RDMP code=1004 项目编码重复 traceId=tr1"));
        Mockito.when(client.archiveProject(99L, "alice"))
                .thenThrow(new ToolException("rdmp_project_archive", "RDMP code=1001 项目不存在 traceId=tr1"));

        assertThatThrownBy(() -> new ProjectCreateTool(client).invoke(
                new ProjectCreateTool.Input("DEMO_1", "演示项目", null, null), ctx()))
                .hasMessageContaining("1004");
        assertThatThrownBy(() -> new ProjectArchiveTool(client).invoke(new ProjectArchiveTool.Input(99L), ctx()))
                .hasMessageContaining("1001");
    }
}
