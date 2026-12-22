package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.rdmp.RdmpDtos.ProjectDetail;
import com.nxch.agent.app.rdmp.RdmpDtos.ProjectView;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolResult;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 对话查询项目工具：调用 RDMP U02（列表）或 U03（详情）。只读，默认放行。
 */
@Component
public class ProjectQueryTool implements AgentTool<ProjectQueryTool.Input, ToolResult> {

    private final RdmpClient rdmpClient;

    public ProjectQueryTool(RdmpClient rdmpClient) {
        this.rdmpClient = rdmpClient;
    }

    public record Input(Long id) {
    }

    @Override
    public String name() {
        return RdmpClient.TOOL_PROJECT_QUERY;
    }

    @Override
    public String description() {
        return "查询需求平台(RDMP)的项目列表或指定项目详情（含各状态需求数统计）。"
                + "必填参数：无（id 可选，传入查详情，不传查列表）。"
                + "适用于「有哪些项目/列出项目/查看项目详情」；"
                + "不要用于创建或归档项目，也不要在用户要求查询需求时调用。";
    }

    @Override
    public Class<Input> inputType() {
        return Input.class;
    }

    @Override
    public Permission permission() {
        return Permission.READ_ONLY;
    }

    @Override
    public ToolResult invoke(Input input, ToolContext ctx) {
        if (input != null && input.id() != null) {
            ProjectDetail detail = rdmpClient.projectDetail(input.id());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("id", detail.id());
            data.put("projectCode", detail.projectCode());
            data.put("name", detail.name());
            data.put("status", detail.status());
            data.put("owner", detail.owner());
            data.put("statusCounts", detail.statusCounts());
            String summary = "项目 %s（id=%d，name=%s，status=%d，状态分布=%s）"
                    .formatted(detail.projectCode(), detail.id(), detail.name(), detail.status(), detail.statusCounts());
            return result(data, summary);
        }
        List<ProjectView> projects = rdmpClient.listProjects();
        List<Map<String, Object>> items = new ArrayList<>();
        for (ProjectView p : projects) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", p.id());
            item.put("projectCode", p.projectCode());
            item.put("name", p.name());
            item.put("status", p.status());
            item.put("owner", p.owner());
            items.add(item);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("total", projects.size());
        data.put("projects", items.subList(0, Math.min(items.size(), 10)));
        String summary = "查询到项目共 %d 个，启用/归档状态见下".formatted(projects.size());
        return result(data, summary);
    }

    private static ToolResult result(Map<String, Object> data, String summary) {
        boolean truncated = summary.getBytes(StandardCharsets.UTF_8).length > 8 * 1024;
        return new ToolResult(data, truncated, summary);
    }
}
