package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.rdmp.RdmpDtos.CreateProjectRequest;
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
 * 对话新增项目工具：调用 RDMP U01（POST /api/v1/projects）。
 * 写操作，需会话 allowedTools 显式授权；owner 取 X-User-Id 之外的业务字段，操作人由上游透传。
 */
@Component
public class ProjectCreateTool implements AgentTool<ProjectCreateTool.Input, ToolResult> {

    private static final String CODE_PATTERN = "^[A-Z0-9_-]{1,32}$";

    private final RdmpClient rdmpClient;

    public ProjectCreateTool(RdmpClient rdmpClient) {
        this.rdmpClient = rdmpClient;
    }

    public record Input(String projectCode, String name, String description, String owner) {
    }

    @Override
    public String name() {
        return RdmpClient.TOOL_PROJECT_CREATE;
    }

    @Override
    public String description() {
        return "在需求平台(RDMP)新建一个项目，返回项目 id、projectCode 与状态(1=启用)。"
                + "必填参数：projectCode、name。"
                + "仅在用户明确要求新增/创建项目时调用；"
                + "不要用于创建需求，也不要在用户只是查询或归档项目时调用。";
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
        if (input == null || input.projectCode() == null || !input.projectCode().matches(CODE_PATTERN)) {
            throw new ToolException(name(), "projectCode 必填且须为大写字母/数字/中划线/下划线，长度≤32");
        }
        if (input.name() == null || input.name().isBlank()) {
            throw new ToolException(name(), "name 必填");
        }
        ProjectView view = rdmpClient.createProject(
                new CreateProjectRequest(input.projectCode().trim(), input.name().trim(),
                        input.description(), input.owner()), ctx.userId());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", view.id());
        data.put("projectCode", view.projectCode());
        data.put("name", view.name());
        data.put("status", view.status());
        data.put("owner", view.owner());

        String summary = "已新增项目 %s（id=%d，name=%s，status=%d，owner=%s）"
                .formatted(view.projectCode(), view.id(), view.name(), view.status(), view.owner());
        boolean truncated = summary.getBytes(StandardCharsets.UTF_8).length > maxResultBytes();
        return new ToolResult(data, truncated, summary);
    }
}
