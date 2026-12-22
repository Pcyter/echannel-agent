package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.rdmp.RdmpDtos.CreateRequirementRequest;
import com.nxch.agent.app.rdmp.RdmpDtos.RequirementView;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolResult;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 对话新增需求工具：调用 RDMP U05（POST /api/v1/requirements）。
 * 写操作，需会话 allowedTools 显式授权；reporter 由 X-User-Id 透传。
 */
@Component
public class RequirementCreateTool implements AgentTool<RequirementCreateTool.Input, ToolResult> {

    private final RdmpClient rdmpClient;

    public RequirementCreateTool(RdmpClient rdmpClient) {
        this.rdmpClient = rdmpClient;
    }

    public record Input(
            Long projectId,
            String title,
            String description,
            String type,
            String priority,
            String owner,
            String reviewer,
            String expectDate) {
    }

    @Override
    public String name() {
        return RdmpClient.TOOL_CREATE;
    }

    @Override
    public String description() {
        return "在需求平台(RDMP)新建一个需求，返回编号(reqCode)与状态(DRAFT)。"
                + "必填参数：projectId、title。"
                + "仅在用户明确要求新增/创建需求时调用；"
                + "不要用于修改已有需求，也不要在用户只是查询时调用。";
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
        if (input == null || input.projectId() == null || input.title() == null || input.title().isBlank()) {
            throw new com.nxch.agent.core.tool.ToolException(name(), "projectId 与 title 必填");
        }
        CreateRequirementRequest body = new CreateRequirementRequest(
                input.projectId(), input.title().trim(), input.description(),
                input.type(), input.priority(), input.owner(), input.reviewer(),
                parseDate(input.expectDate()));
        RequirementView view = rdmpClient.create(body, ctx.userId());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", view.id());
        data.put("reqCode", view.reqCode());
        data.put("status", view.status());
        data.put("projectId", view.projectId());
        data.put("version", view.version());
        data.put("reporter", view.reporter());

        String summary = "已新增需求 %s（id=%d，status=%s，projectId=%d，reporter=%s）"
                .formatted(view.reqCode(), view.id(), view.status(), view.projectId(), view.reporter());
        boolean truncated = summary.getBytes(StandardCharsets.UTF_8).length > maxResultBytes();
        return new ToolResult(data, truncated, summary);
    }

    static LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(s.trim());
        } catch (RuntimeException e) {
            throw new com.nxch.agent.core.tool.ToolException("rdmp_date", "日期格式应为 yyyy-MM-dd: " + s);
        }
    }
}
