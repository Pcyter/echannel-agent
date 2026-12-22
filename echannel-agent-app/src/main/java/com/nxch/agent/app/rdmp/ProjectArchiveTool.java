package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.rdmp.RdmpDtos.ProjectView;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolResult;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 对话归档项目工具：调用 RDMP U04（POST /api/v1/projects/{id}/archive，幂等冻结）。
 * 写操作，需会话 allowedTools 显式授权；操作人由 X-User-Id 透传。
 */
@Component
public class ProjectArchiveTool implements AgentTool<ProjectArchiveTool.Input, ToolResult> {

    private final RdmpClient rdmpClient;

    public ProjectArchiveTool(RdmpClient rdmpClient) {
        this.rdmpClient = rdmpClient;
    }

    public record Input(Long id) {
    }

    @Override
    public String name() {
        return RdmpClient.TOOL_PROJECT_ARCHIVE;
    }

    @Override
    public String description() {
        return "归档（冻结）需求平台(RDMP)中已存在的项目，status 置为 0 且重复归档幂等。"
                + "必填参数：id。"
                + "仅在用户明确要求归档/冻结项目时调用；"
                + "不要用于创建项目或查询项目，也不要归档需求。";
    }

    @Override
    public Class<Input> inputType() {
        return Input.class;
    }

    @Override
    public Permission permission() {
        return Permission.WRITE;
    }

    @Override
    public ToolResult invoke(Input input, ToolContext ctx) {
        if (input == null || input.id() == null) {
            throw new ToolException(name(), "id 必填");
        }
        ProjectView view = rdmpClient.archiveProject(input.id(), ctx.userId());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", view.id());
        data.put("projectCode", view.projectCode());
        data.put("name", view.name());
        data.put("status", view.status());

        String summary = "已归档项目 %s（id=%d，status=%d，operator=%s）"
                .formatted(view.projectCode(), view.id(), view.status(), ctx.userId());
        boolean truncated = summary.getBytes(StandardCharsets.UTF_8).length > maxResultBytes();
        return new ToolResult(data, truncated, summary);
    }
}
