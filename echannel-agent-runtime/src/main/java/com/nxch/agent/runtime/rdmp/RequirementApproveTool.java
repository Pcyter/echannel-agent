package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.runtime.rdmp.RdmpDtos.RequirementDetail;
import com.nxch.agent.runtime.rdmp.RdmpDtos.RequirementView;
import com.nxch.agent.runtime.rdmp.RdmpDtos.TransitionRequest;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolResult;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 对话审批需求工具：REVIEWING→SCHEDULED（action=approve）。
 * version 缺省时经 U07 详情取回；写操作需 allowedTools 显式授权。
 */
@Component
@ConditionalOnProperty(name = "agent.runtime.mode", havingValue = "embedded", matchIfMissing = true)
public class RequirementApproveTool implements AgentTool<RequirementApproveTool.Input, ToolResult> {

    private final RdmpClient rdmpClient;

    public RequirementApproveTool(RdmpClient rdmpClient) {
        this.rdmpClient = rdmpClient;
    }

    public record Input(Long id, String remark, Integer version) {
    }

    @Override
    public String name() {
        return RdmpClient.TOOL_APPROVE;
    }

    @Override
    public String description() {
        return "审批需求平台(RDMP)中处于 REVIEWING 的需求，使其流转到 SCHEDULED。"
                + "必填参数：id。"
                + "仅在用户明确要求审批/通过时调用；"
                + "reviewer 软约束由上游校验，不要用于驳回(reject)或其他流转动作。";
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
        long id = input.id();
        Integer version = input.version();
        String before = "UNKNOWN";
        if (version == null) {
            RequirementDetail detail = rdmpClient.detail(id);
            if (detail == null || detail.requirement() == null) {
                throw new ToolException(name(), "需求不存在: " + id);
            }
            version = detail.requirement().version();
            before = detail.requirement().status();
        }
        RequirementView view = rdmpClient.transition(id, new TransitionRequest("approve", input.remark(), version),
                ctx.userId());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", view.id());
        data.put("reqCode", view.reqCode());
        data.put("status", view.status());
        data.put("version", view.version());
        data.put("before", before);

        String summary = "已审批需求 %s（id=%d，%s→%s，version=%d→%d）"
                .formatted(view.reqCode(), view.id(), before, view.status(), version, view.version());
        boolean truncated = summary.getBytes(StandardCharsets.UTF_8).length > maxResultBytes();
        return new ToolResult(data, truncated, summary);
    }
}
